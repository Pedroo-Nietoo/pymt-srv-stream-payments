import http from 'k6/http';
import { check, sleep } from 'k6';
import { Gauge, Rate, Trend } from 'k6/metrics';

const baseUrl = __ENV.BASE_URL || 'http://localhost:8080';
const metricsUrl = __ENV.METRICS_URL || `${baseUrl}/actuator/prometheus`;
const customerId = __ENV.CUSTOMER_ID || 'load-test-customer';
const serviceToken = __ENV.SERVICE_AUTH_TOKEN || 'local-dev-service-token';
const thinkTime = Number(__ENV.THINK_TIME || 0.25);

const verifyOutboxDrain = (__ENV.VERIFY_OUTBOX_DRAIN || 'true').toLowerCase() !== 'false';
const drainTimeoutSeconds = Number(__ENV.DRAIN_TIMEOUT_SECONDS || 60);
const drainPollIntervalSeconds = Number(__ENV.DRAIN_POLL_INTERVAL_SECONDS || 1);

const outboxDrainDuration = new Trend('outbox_drain_duration_ms', true);
const outboxPendingAfterDrain = new Gauge('outbox_pending_after_drain');
const outboxProcessingAfterDrain = new Gauge('outbox_processing_after_drain');
const outboxFailedDelta = new Gauge('outbox_failed_delta');
const outboxPublishedDelta = new Gauge('outbox_published_delta');
const outboxDrained = new Rate('outbox_drained');

const thresholds = {
  http_req_failed: ['rate<0.01'],
  http_req_duration: ['p(95)<500'],
};

if (verifyOutboxDrain) {
  thresholds.outbox_drained = ['rate==1'];
}

export const options = {
  vus: Number(__ENV.VUS || 10),
  duration: __ENV.DURATION || '60s',
  teardownTimeout: `${Math.max(drainTimeoutSeconds + 15, 60)}s`,
  thresholds,
};

function buildPaymentHeaders(extraHeaders = {}) {
  const headers = { ...extraHeaders };
  if (serviceToken) {
    headers.Authorization = `Bearer ${serviceToken}`;
  }
  return headers;
}

function extractPrometheusMetric(body, metricName) {
  if (!body) {
    return null;
  }
  const lines = body.split('\n');
  let total = 0;
  let found = false;
  for (const rawLine of lines) {
    const line = rawLine.trim();
    if (!line || line.startsWith('#')) {
      continue;
    }
    if (line.startsWith(`${metricName} `) || line.startsWith(`${metricName}{`)) {
      const parts = line.split(/\s+/);
      const value = Number(parts[parts.length - 1]);
      if (!Number.isNaN(value)) {
        total += value;
        found = true;
      }
    }
  }
  return found ? total : null;
}

function fetchOutboxSnapshot() {
  const response = http.get(metricsUrl, {
    tags: { name: 'actuator_prometheus', phase: 'outbox_drain' },
  });
  if (response.status !== 200) {
    return {
      status: response.status,
      pending: null,
      processing: null,
      failed: null,
      oldestPendingAge: null,
      publishedTotal: null,
      failedAttemptsTotal: null,
    };
  }
  return {
    status: response.status,
    pending: extractPrometheusMetric(response.body, 'payments_outbox_pending'),
    processing: extractPrometheusMetric(response.body, 'payments_outbox_processing'),
    failed: extractPrometheusMetric(response.body, 'payments_outbox_failed'),
    oldestPendingAge: extractPrometheusMetric(response.body, 'payments_outbox_oldest_pending_age'),
    publishedTotal: extractPrometheusMetric(response.body, 'payments_outbox_published_total'),
    failedAttemptsTotal: extractPrometheusMetric(response.body, 'payments_outbox_failed_attempts_total'),
  };
}

export function setup() {
  if (!verifyOutboxDrain) {
    return { enabled: false };
  }
  const initial = fetchOutboxSnapshot();
  return {
    enabled: true,
    initialPublished: initial.publishedTotal,
    initialFailed: initial.failed,
    initialFailedAttempts: initial.failedAttemptsTotal,
  };
}

export default function () {
  const idempotencyKey = `k6-${__VU}-${__ITER}-${Date.now()}`;
  const headers = buildPaymentHeaders({
    'Content-Type': 'application/json',
    'Idempotency-Key': idempotencyKey,
    'X-Customer-Id': customerId,
  });
  const payload = JSON.stringify({
    amount: '12.34',
    currency: 'BRL',
    method: 'PIX',
  });

  const createResponse = http.post(`${baseUrl}/v1/payments`, payload, { headers });
  const accepted = check(createResponse, {
    'create returns 202': (response) => response.status === 202,
    'create includes payment ID': (response) => Boolean(response.json('id')),
    'create includes Location': (response) => Boolean(response.headers.Location),
  });

  if (!accepted) {
    sleep(thinkTime);
    return;
  }

  const paymentId = createResponse.json('id');
  const getResponse = http.get(`${baseUrl}/v1/payments/${paymentId}`, {
    headers: buildPaymentHeaders({ 'X-Customer-Id': customerId }),
  });
  check(getResponse, {
    'get returns 200': (response) => response.status === 200,
    'get returns the created payment': (response) => response.json('id') === paymentId,
  });
  sleep(thinkTime);
}

export function teardown(data) {
  if (!verifyOutboxDrain || (data && data.enabled === false)) {
    return;
  }

  const drainStartMs = Date.now();
  const deadlineMs = drainStartMs + drainTimeoutSeconds * 1000;
  let snapshot = fetchOutboxSnapshot();

  while (
    !(snapshot.status === 200 && snapshot.pending === 0 && snapshot.processing === 0) &&
    Date.now() < deadlineMs
  ) {
    sleep(drainPollIntervalSeconds);
    snapshot = fetchOutboxSnapshot();
  }

  const drainDurationMs = Date.now() - drainStartMs;
  const newFailed =
    snapshot.failed !== null && data && data.initialFailed !== null
      ? Math.max(0, snapshot.failed - data.initialFailed)
      : snapshot.failed;
  const publishedDelta =
    snapshot.publishedTotal !== null && data && data.initialPublished !== null
      ? Math.max(0, snapshot.publishedTotal - data.initialPublished)
      : snapshot.publishedTotal;
  const newFailedAttempts =
    snapshot.failedAttemptsTotal !== null && data && data.initialFailedAttempts !== null
      ? Math.max(0, snapshot.failedAttemptsTotal - data.initialFailedAttempts)
      : snapshot.failedAttemptsTotal;

  outboxDrainDuration.add(drainDurationMs);
  if (snapshot.pending !== null) {
    outboxPendingAfterDrain.add(snapshot.pending);
  }
  if (snapshot.processing !== null) {
    outboxProcessingAfterDrain.add(snapshot.processing);
  }
  if (newFailed !== null) {
    outboxFailedDelta.add(newFailed);
  }
  if (publishedDelta !== null) {
    outboxPublishedDelta.add(publishedDelta);
  }

  const drained =
    snapshot.status === 200 &&
    snapshot.pending === 0 &&
    snapshot.processing === 0 &&
    newFailed === 0;
  outboxDrained.add(drained ? 1 : 0);

  check(snapshot, {
    'outbox metrics endpoint reachable': (s) => s.status === 200,
    'outbox pending drained to zero': (s) => s.pending === 0,
    'outbox processing drained to zero': (s) => s.processing === 0,
    'outbox has no new failed events': () => newFailed === 0,
  });

  console.log(
    `[outbox-drain] drained=${drained} durationMs=${drainDurationMs} ` +
      `pending=${snapshot.pending} processing=${snapshot.processing} ` +
      `publishedDelta=${publishedDelta} newFailed=${newFailed} ` +
      `newFailedAttempts=${newFailedAttempts} oldestPendingAgeSec=${snapshot.oldestPendingAge}`
  );
}
