package com.pams.module.notification.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pams.common.BizException;
import com.pams.common.OrgContext;
import com.pams.module.notification.entity.NotificationType;
import com.pams.support.PostgresqlAcceptanceDatabase;
import java.net.ServerSocket;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Exchange;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageListener;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static com.pams.module.notification.service.NotificationRabbitWorker.DEAD_QUEUE;
import static com.pams.module.notification.service.NotificationRabbitWorker.WORK_QUEUE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Timeout(60)
@EnabledIfEnvironmentVariable(named = "PAMS_RABBIT_ACCEPTANCE", matches = "1")
class NotificationRabbitAcceptanceTest {
  @Autowired JdbcTemplate db;
  @Autowired NotificationDispatchStore store;
  @Autowired NotificationOutboxWorker outbox;
  @Autowired NotificationPipeline pipeline;
  @Autowired RabbitTemplate broker;
  @Autowired PlatformTransactionManager transactionManager;

  private final ObjectMapper json = new ObjectMapper();
  private RabbitAdmin admin;
  private NotificationRabbitWorker worker;

  @TestConfiguration
  static class DispatchConfiguration {
    @Bean
    NotificationDispatchStore notificationDispatchStore(JdbcTemplate db, PlatformTransactionManager manager) {
      return new NotificationDispatchStore(db, manager);
    }
  }

  @DynamicPropertySource
  static void connections(DynamicPropertyRegistry registry) {
    PostgresqlAcceptanceDatabase.register(registry);
    registry.add("spring.rabbitmq.host", () -> "127.0.0.1");
    registry.add("spring.rabbitmq.port", () -> System.getenv("PAMS_RABBIT_ACCEPTANCE_PORT"));
    registry.add("spring.rabbitmq.username", () -> System.getenv("PAMS_RABBIT_ACCEPTANCE_USER"));
    registry.add("spring.rabbitmq.password", () -> System.getenv("PAMS_RABBIT_ACCEPTANCE_PASSWORD"));
    registry.add("spring.rabbitmq.virtual-host", () -> "concerto_test");
    registry.add("spring.rabbitmq.publisher-confirm-type", () -> "correlated");
    registry.add("spring.rabbitmq.publisher-returns", () -> true);
  }

  @BeforeEach
  void declareTopology() {
    worker = new NotificationRabbitWorker(store, outbox, broker, 120);
    admin = new RabbitAdmin(broker);
    var topology = NotificationRabbitWorker.notificationRabbitTopology();
    topology.getDeclarablesByType(Exchange.class).forEach(admin::declareExchange);
    topology.getDeclarablesByType(Queue.class).forEach(admin::declareQueue);
    topology.getDeclarablesByType(Binding.class).forEach(admin::declareBinding);
  }

  @Test
  void recoversBrokerFailureUnroutableMessagesAndInterruptedConsumers() throws Exception {
    String operation = UUID.randomUUID().toString();
    new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
      record(operation);
      tx.setRollbackOnly();
    });
    assertThat(count("SELECT COUNT(*) FROM notification WHERE event_key=?", "agent:" + operation)).isZero();

    long message = record(operation);
    long job = job(message);
    assertThat(count("SELECT COUNT(*) FROM notification_dispatch WHERE job_id=?", job)).isEqualTo(1);
    assertThat(state(job)).isEqualTo("QUEUED");
    outbox.tick();
    assertThat(inbox(message)).isZero();

    int closedPort;
    try (var socket = new ServerSocket(0)) {
      closedPort = socket.getLocalPort();
    }
    var disconnected = new CachingConnectionFactory("127.0.0.1", closedPort);
    try {
      new NotificationRabbitWorker(store, outbox, new RabbitTemplate(disconnected), 120).dispatch();
    } finally {
      disconnected.destroy();
    }
    assertThat(count("SELECT COUNT(*) FROM notification_dispatch WHERE job_id=? AND published_at IS NULL AND last_error IS NOT NULL", job))
        .isEqualTo(1);
    db.update("UPDATE notification_outbox SET next_attempt_at=clock_timestamp()-interval '3 minutes' WHERE id=?", job);
    assertThat(store.backlog(120).awaitingPublish()).isPositive();

    Binding workBinding = NotificationRabbitWorker.notificationRabbitTopology().getDeclarablesByType(Binding.class).stream()
        .filter(binding -> binding.getDestination().equals(WORK_QUEUE)).findFirst().orElseThrow();
    admin.removeBinding(workBinding);
    try {
      makeDue(job);
      worker.dispatch();
      assertThat(count("SELECT COUNT(*) FROM notification_dispatch WHERE job_id=? AND published_at IS NULL AND last_error='UNROUTABLE'", job))
          .isEqualTo(1);
    } finally {
      admin.declareBinding(workBinding);
    }

    makeDue(job);
    worker.dispatch();
    assertThat(count("SELECT COUNT(*) FROM notification_dispatch WHERE job_id=? AND published_at IS NOT NULL", job)).isEqualTo(1);
    db.update("UPDATE notification_dispatch SET published_at=clock_timestamp()-interval '3 minutes' WHERE job_id=?", job);
    assertThat(store.backlog(120).awaitingClaim()).isPositive();
    Message firstDelivery = broker.receive(WORK_QUEUE, 5000);
    var first = event(firstDelivery);
    var interrupted = store.claim(first);
    assertThat(interrupted).isNotNull();
    worker.receive(firstDelivery);
    assertThat(inbox(message)).isZero();

    db.update("UPDATE notification_outbox SET lease_until=clock_timestamp()-interval '1 second' WHERE id=?", job);
    outbox.materializeDispatched(first, interrupted);
    assertThat(inbox(message)).isZero();
    store.recover();
    assertThat(version(job)).isEqualTo(2);
    assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE id=? AND next_attempt_at>clock_timestamp()+interval '20 seconds'", job))
        .isEqualTo(1);
    store.fail(first, interrupted, "LATE_FAILURE");
    assertThat(version(job)).isEqualTo(2);

    makeDue(job);
    worker.dispatch();
    assertThat(worker.publish(NotificationDispatchEvent.create(1, job, 2, NotificationDispatchEvent.Kind.WORK))).isNull();
    var consumed = new CountDownLatch(2);
    var listener = new SimpleMessageListenerContainer(broker.getConnectionFactory());
    try {
      listener.setQueueNames(WORK_QUEUE);
      listener.setPrefetchCount(1);
      listener.setMessageListener((MessageListener) delivery -> {
        try {
          worker.receive(delivery);
          consumed.countDown();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(e);
        }
      });
      listener.start();
      assertThat(consumed.await(10, TimeUnit.SECONDS)).isTrue();
    } finally {
      listener.destroy();
    }
    assertThat(admin.getQueueInfo(WORK_QUEUE).getMessageCount()).isZero();
    assertThat(state(job)).isEqualTo("COMPLETED");
    assertThat(inbox(message)).isEqualTo(1);
    assertThat(count("SELECT COUNT(*) FROM notification_delivery WHERE message_id=?", message)).isEqualTo(1);
  }

  @Test
  void mergesLegacyWorkAndReplaysDeadAndMissingDispatchesByVersion() throws Exception {
    long message = record(UUID.randomUUID().toString());
    long job = job(message);
    db.update("DELETE FROM notification_dispatch WHERE job_id=?", job);
    db.update("UPDATE notification_outbox SET status='PENDING',dispatch_version=0 WHERE id=?", job);
    worker.dispatch();
    var first = event(broker.receive(WORK_QUEUE, 5000));
    assertThat(first.version()).isEqualTo(1);

    var tx = new TransactionTemplate(transactionManager);
    assertThatThrownBy(() -> tx.execute(status -> store.replay(99, job, true))).isInstanceOf(BizException.class);
    int redispatchedAttempts = tx.execute(status -> store.replay(1, job, true));
    assertThat(redispatchedAttempts).isZero();
    assertThat(store.claim(first)).isNull();

    for (int attempt = 1; attempt <= 4; attempt++) {
      makeDue(job);
      var dispatch = NotificationDispatchEvent.create(1, job, version(job), NotificationDispatchEvent.Kind.WORK);
      var lease = store.claim(dispatch);
      assertThat(lease.attempt()).isEqualTo(attempt);
      store.fail(dispatch, lease, "INJECTED_FAILURE");
    }
    assertThat(state(job)).isEqualTo("DEAD");
    worker.dispatch();
    var dead = event(broker.receive(DEAD_QUEUE, 5000));
    assertThat(dead.kind()).isEqualTo(NotificationDispatchEvent.Kind.DEAD);
    assertThat(dead.version()).isEqualTo(version(job));
    int deadAttempts = tx.execute(status -> store.replay(1, job, false));
    assertThat(deadAttempts).isEqualTo(4);
    worker.dispatch();
    worker.receive(broker.receive(WORK_QUEUE, 5000));
    assertThat(state(job)).isEqualTo("COMPLETED");
    assertThat(inbox(message)).isEqualTo(1);
    assertThat(count("SELECT COUNT(*) FROM notification_dispatch WHERE job_id=? AND kind='DEAD' AND published_at IS NOT NULL", job))
        .isEqualTo(1);
  }

  private NotificationDispatchEvent event(Message delivery) throws Exception {
    assertThat(delivery).isNotNull();
    var event = json.readValue(delivery.getBody(), NotificationDispatchEvent.class);
    assertThat(delivery.getMessageProperties().getMessageId()).isEqualTo(event.eventId());
    return event;
  }

  private long record(String operation) {
    OrgContext.set(1L);
    try {
      long user = count("SELECT id FROM sys_user WHERE org_id=1 AND username='teacher'");
      return pipeline.recordFrozen(NotificationType.SYSTEM, "消息队列通知", "测试入箱",
          user, List.of(user), operation).getId();
    } finally {
      OrgContext.clear();
    }
  }

  private void makeDue(long job) {
    db.update("UPDATE notification_outbox SET next_attempt_at=clock_timestamp()-interval '1 second' WHERE id=?", job);
    db.update("UPDATE notification_dispatch SET next_publish_at=clock_timestamp()-interval '1 second' WHERE job_id=?", job);
  }

  private long job(long message) {
    return count("SELECT id FROM notification_outbox WHERE message_id=?", message);
  }

  private long version(long job) {
    return count("SELECT dispatch_version FROM notification_outbox WHERE id=?", job);
  }

  private String state(long job) {
    return db.queryForObject("SELECT status FROM notification_outbox WHERE id=?", String.class, job);
  }

  private long inbox(long message) {
    return count("SELECT COUNT(*) FROM notification_inbox WHERE message_id=?", message);
  }

  private long count(String query, Object... parameters) {
    return db.queryForObject(query, Long.class, parameters);
  }
}
