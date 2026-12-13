import http from 'k6/http';
import { check, sleep } from 'k6';

const baseUrl = __ENV.BASE_URL || 'http://localhost:8080';
const customerId = __ENV.CUSTOMER_ID || 'load-test-customer';
const thinkTime = Number(__ENV.THINK_TIME || 0.25);

export const options = {
  vus: Number(__ENV.VUS || 10),
  duration: __ENV.DURATION || '60s',
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<500'],
  },
};

export default function () {
  const idempotencyKey = `k6-${__VU}-${__ITER}-${Date.now()}`;
  const headers = {
    'Content-Type': 'application/json',
    'Idempotency-Key': idempotencyKey,
    'X-Customer-Id': customerId,
  };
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
    headers: { 'X-Customer-Id': customerId },
  });
  check(getResponse, {
    'get returns 200': (response) => response.status === 200,
    'get returns the created payment': (response) => response.json('id') === paymentId,
  });
  sleep(thinkTime);
}
