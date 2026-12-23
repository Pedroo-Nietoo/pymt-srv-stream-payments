package com.pedroonietoo.pymt_srv_stream_payments;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pedroonietoo.pymt_srv_stream_payments.application.events.EventEnvelope;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.ApplyPaymentStatusUseCase;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.CancelPaymentUseCase;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.CreatePaymentInput;
import com.pedroonietoo.pymt_srv_stream_payments.application.ports.in.CreatePaymentUseCase;
import com.pedroonietoo.pymt_srv_stream_payments.domain.events.PaymentStatusChangedEvent;
import com.pedroonietoo.pymt_srv_stream_payments.domain.exceptions.IdempotencyConflictException;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.Payment;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentMethod;
import com.pedroonietoo.pymt_srv_stream_payments.domain.models.PaymentStatus;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.messaging.OutboxClaimService;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.SpringDataPaymentRepository;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.PaymentMapper;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.OutboxStatus;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.outbox.SpringDataOutboxRepository;
import com.pedroonietoo.pymt_srv_stream_payments.infrastructure.adapters.out.persistence.inbox.SpringDataProcessedEventRepository;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.containers.wait.strategy.Wait;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=true",
        "app.outbox.enabled=false",
        "app.kafka.topics.payment-results=integration.payment-results",
        "spring.kafka.consumer.group-id=payment-state-projection-integration",
        "logging.level.root=WARN",
        "logging.level.com.pedroonietoo.pymt_srv_stream_payments=INFO",
        "logging.level.org.apache.kafka=WARN"
})
class PaymentEventFlowIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

    @Container
    static final GenericContainer<?> kafka = new GenericContainer<>(
            DockerImageName.parse("confluentinc/cp-kafka:7.6.0"))
            .withCreateContainerCmdModifier(command -> command.withHostConfig(
                    command.getHostConfig().withPortBindings(
                            new PortBinding(Ports.Binding.bindPort(19092), ExposedPort.tcp(9092)))))
            .withEnv("KAFKA_NODE_ID", "1")
            .withEnv("KAFKA_LISTENER_SECURITY_PROTOCOL_MAP", "CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT,PLAINTEXT_HOST:PLAINTEXT")
            .withEnv("KAFKA_ADVERTISED_LISTENERS", "PLAINTEXT://localhost:29092,PLAINTEXT_HOST://localhost:19092")
            .withEnv("KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR", "1")
            .withEnv("KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS", "0")
            .withEnv("KAFKA_TRANSACTION_STATE_LOG_MIN_ISR", "1")
            .withEnv("KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR", "1")
            .withEnv("KAFKA_PROCESS_ROLES", "broker,controller")
            .withEnv("KAFKA_CONTROLLER_QUORUM_VOTERS", "1@localhost:29093")
            .withEnv("KAFKA_LISTENERS", "PLAINTEXT://0.0.0.0:29092,CONTROLLER://0.0.0.0:29093,PLAINTEXT_HOST://0.0.0.0:9092")
            .withEnv("KAFKA_INTER_BROKER_LISTENER_NAME", "PLAINTEXT")
            .withEnv("KAFKA_CONTROLLER_LISTENER_NAMES", "CONTROLLER")
            .withEnv("KAFKA_LOG_DIRS", "/tmp/kraft-combined-logs")
            .withEnv("CLUSTER_ID", "MkU3OEVBNTcwNTJENDM2Qk")
            .waitingFor(Wait.forListeningPort().withStartupTimeout(Duration.ofMinutes(2)))
            .withExposedPorts(9092);

    @DynamicPropertySource
    static void registerContainerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.kafka.bootstrap-servers", () -> "localhost:19092");
    }

    @Autowired
    private CreatePaymentUseCase createPaymentUseCase;

    @Autowired
    private CancelPaymentUseCase cancelPaymentUseCase;

    @Autowired
    private ApplyPaymentStatusUseCase applyPaymentStatusUseCase;

    @Autowired
    private SpringDataPaymentRepository paymentRepository;

    @Autowired
    private SpringDataOutboxRepository outboxRepository;

    @Autowired
    private SpringDataProcessedEventRepository processedEventRepository;

    @Autowired
    private OutboxClaimService outboxClaimService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private org.springframework.core.env.Environment environment;

    @BeforeEach
    void cleanDatabase() {
        processedEventRepository.deleteAll();
        outboxRepository.deleteAll();
        paymentRepository.deleteAll();
    }

    @Test
    void shouldPersistPaymentAndOutboxAtomicallyAndScopeIdempotencyToCustomer() {
        var input = createInput("cust-a", "same-key", "25.00");
        Payment payment = createPaymentUseCase.execute(input);

        assertEquals(1, paymentRepository.count());
        assertEquals(1, outboxRepository.count());
        assertEquals(OutboxStatus.PENDING, outboxRepository.findAll().getFirst().getStatus());
        assertEquals(payment.getId().toString(), outboxRepository.findAll().getFirst().getAggregateId());

        Payment replay = createPaymentUseCase.execute(input);
        assertEquals(payment.getId(), replay.getId());
        assertEquals(1, outboxRepository.count());

        var conflictingInput = createInput("cust-a", "same-key", "26.00");
        assertThrows(IdempotencyConflictException.class,
                () -> createPaymentUseCase.execute(conflictingInput));
        Payment otherCustomer = createPaymentUseCase.execute(createInput("cust-b", "same-key", "25.00"));
        assertEquals(2, paymentRepository.count());
        assertEquals(2, outboxRepository.count());
        assertEquals("cust-b", otherCustomer.getCustomerId());
    }

    @Test
    void shouldClaimEachOutboxEventOnlyOnceUntilItsLeaseExpires() {
        createPaymentUseCase.execute(createInput("cust-a", "claim-key", "10.00"));

        var firstClaim = outboxClaimService.claimAvailable();
        var secondClaim = outboxClaimService.claimAvailable();

        assertEquals(1, firstClaim.size());
        assertEquals(OutboxStatus.PROCESSING, firstClaim.getFirst().getStatus());
        assertEquals(0, secondClaim.size());
    }

    @Test
    void shouldReclaimOutboxEventAfterClaimLeaseExpires() {
        createPaymentUseCase.execute(createInput("cust-a", "expired-lease-key", "10.00"));

        var firstClaim = outboxClaimService.claimAvailable();
        assertEquals(1, firstClaim.size());
        var claimedEvent = firstClaim.getFirst();
        assertEquals(OutboxStatus.PROCESSING, claimedEvent.getStatus());
        assertEquals(0, outboxClaimService.claimAvailable().size());

        java.time.Instant expiredAt = java.time.Instant.now().minusSeconds(10);
        jdbcTemplate.update(
                "UPDATE outbox_events SET claim_expires_at = ? WHERE id = ?",
                java.sql.Timestamp.from(expiredAt),
                claimedEvent.getId()
        );

        var reclaimed = outboxClaimService.claimAvailable();
        assertEquals(1, reclaimed.size());
        assertEquals(claimedEvent.getId(), reclaimed.getFirst().getId());
        assertEquals(OutboxStatus.PROCESSING, reclaimed.getFirst().getStatus());
        assertTrue(reclaimed.getFirst().getClaimExpiresAt().isAfter(java.time.Instant.now()));
    }

    @Test
    void shouldPreserveEventOrderWithinTheSamePaymentAggregate() {
        Payment payment = createPaymentUseCase.execute(createInput("cust-a", "ordered-key", "10.00"));
        cancelPaymentUseCase.execute(payment.getId(), "cust-a");

        var initiated = outboxRepository.findAll().stream()
                .filter(event -> event.getEventType().equals("PAYMENT_INITIATED"))
                .findFirst().orElseThrow();
        var cancellation = outboxRepository.findAll().stream()
                .filter(event -> event.getEventType().equals("PAYMENT_CANCELLATION_REQUESTED"))
                .findFirst().orElseThrow();

        jdbcTemplate.update("UPDATE outbox_events SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.from(java.time.Instant.parse("2025-01-01T00:00:00Z")), initiated.getId());
        jdbcTemplate.update("UPDATE outbox_events SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.from(java.time.Instant.parse("2025-01-01T00:00:01Z")), cancellation.getId());

        var firstClaim = outboxClaimService.claimAvailable();
        assertEquals(1, firstClaim.size());
        assertEquals(initiated.getId(), firstClaim.getFirst().getId());

        firstClaim.getFirst().markAsProcessed();
        outboxRepository.saveAndFlush(firstClaim.getFirst());

        var secondClaim = outboxClaimService.claimAvailable();
        assertEquals(1, secondClaim.size());
        assertEquals(cancellation.getId(), secondClaim.getFirst().getId());
    }

    @Test
    void shouldRejectStalePaymentUpdates() {
        Payment payment = createPaymentUseCase.execute(createInput("cust-a", "version-key", "10.00"));
        var staleCopy = PaymentMapper.toDomain(paymentRepository.findById(payment.getId()).orElseThrow());
        var currentCopy = PaymentMapper.toDomain(paymentRepository.findById(payment.getId()).orElseThrow());

        currentCopy.approve();
        var updatedEntity = paymentRepository.saveAndFlush(PaymentMapper.toJpaEntity(currentCopy));
        assertEquals(1L, updatedEntity.getVersion());

        staleCopy.fail("processor failure");
        var staleEntity = PaymentMapper.toJpaEntity(staleCopy);
        assertThrows(OptimisticLockingFailureException.class,
                () -> paymentRepository.saveAndFlush(staleEntity));
    }

    @Test
    void shouldResolveConcurrentRequestsWithTheSameIdempotencyKey() throws Exception {
        var input = createInput("cust-a", "concurrent-key", "10.00");
        var pool = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            var first = pool.submit(() -> executeTogether(input, ready, start));
            var second = pool.submit(() -> executeTogether(input, ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            assertEquals(first.get(15, TimeUnit.SECONDS).getId(), second.get(15, TimeUnit.SECONDS).getId());
            assertEquals(1, paymentRepository.count());
            assertEquals(1, outboxRepository.count());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void shouldConsumeKafkaResultAndDeduplicateItTransactionally() throws Exception {
        Payment payment = createPaymentUseCase.execute(createInput("cust-a", "result-key", "10.00"));
        try (AdminClient admin = AdminClient.create(java.util.Map.of(
                org.apache.kafka.clients.admin.AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG,
                environment.getProperty("spring.kafka.bootstrap-servers", "localhost:19092")))) {
            if (!admin.listTopics().names().get().contains("integration.payment-results")) {
                admin.createTopics(java.util.List.of(
                        new NewTopic("integration.payment-results", 1, (short) 1)
                )).all().get();
            }
            var event = EventEnvelope.v1(
                    "PAYMENT_STATUS_CHANGED",
                    "PAYMENT",
                    payment.getId().toString(),
                    new PaymentStatusChangedEvent(payment.getId(), PaymentStatus.APPROVED, null)
            );
            String message = objectMapper.writeValueAsString(event);

            kafkaTemplate.send("integration.payment-results", payment.getId().toString(), message).get();
            awaitConsumerOffset(admin, 1);
            assertEquals(PaymentStatus.APPROVED, paymentRepository.findById(payment.getId())
                    .orElseThrow().getStatus());

            kafkaTemplate.send("integration.payment-results", payment.getId().toString(), message).get();
            awaitConsumerOffset(admin, 2);
            assertEquals(1, processedEventRepository.count());
            assertEquals(PaymentStatus.APPROVED, paymentRepository.findById(payment.getId())
                    .orElseThrow().getStatus());
        }
    }

    private CreatePaymentInput createInput(String customerId, String idempotencyKey, String amount) {
        return new CreatePaymentInput(
                customerId,
                idempotencyKey,
                new BigDecimal(amount),
                "BRL",
                PaymentMethod.PIX
        );
    }

    private Payment executeTogether(
            CreatePaymentInput input,
            CountDownLatch ready,
            CountDownLatch start
    ) throws InterruptedException {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent test did not release its start barrier");
        }
        return createPaymentUseCase.execute(input);
    }

    private void awaitConsumerOffset(AdminClient admin, long expectedOffset) {
        Awaitility.await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            var offsets = admin.listConsumerGroupOffsets("payment-state-projection-integration")
                    .partitionsToOffsetAndMetadata().get();
            OffsetAndMetadata offset = offsets.get(new TopicPartition("integration.payment-results", 0));
            assertTrue(offset != null && offset.offset() >= expectedOffset);
        });
    }
}
