package com.pams.module.notification.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

@Component
@Profile("postgresql & !postgresql-candidate & !test")
@ConditionalOnProperty(name = "pams.notification.rabbit-enabled", havingValue = "true")
class NotificationRabbitWorker {
  static final String EXCHANGE = "concerto.notification.v1";
  static final String WORK_QUEUE = EXCHANGE + ".work";
  static final String DEAD_QUEUE = EXCHANGE + ".dead";
  private static final Logger log = LoggerFactory.getLogger(NotificationRabbitWorker.class);

  private final NotificationDispatchStore store;
  private final NotificationOutboxWorker outbox;
  private final RabbitTemplate broker;
  private final int backlogAgeSeconds;
  private final ObjectMapper json = new ObjectMapper();

  NotificationRabbitWorker(NotificationDispatchStore store, NotificationOutboxWorker outbox,
      RabbitTemplate broker, @Value("${pams.notification.rabbit-backlog-seconds:120}") int backlogAgeSeconds) {
    this.store = store;
    this.outbox = outbox;
    this.broker = broker;
    this.backlogAgeSeconds = backlogAgeSeconds;
    broker.setMandatory(true);
  }

  @Bean
  static Declarables notificationRabbitTopology() {
    var exchange = new DirectExchange(EXCHANGE);
    var work = QueueBuilder.durable(WORK_QUEUE).quorum().withArgument("x-delivery-limit", -1).build();
    var dead = QueueBuilder.durable(DEAD_QUEUE).quorum().build();
    return new Declarables(exchange, work, dead,
        BindingBuilder.bind(work).to(exchange).with("work"),
        BindingBuilder.bind(dead).to(exchange).with("dead"));
  }

  @Bean(defaultCandidate = false)
  static ThreadPoolTaskScheduler notificationRabbitScheduler() {
    var scheduler = new ThreadPoolTaskScheduler();
    scheduler.setThreadNamePrefix("notification-rabbit-");
    return scheduler;
  }

  @Scheduled(fixedDelayString = "${pams.notification.rabbit-poll-ms:1000}", initialDelay = 3000,
      scheduler = "notificationRabbitScheduler")
  void dispatch() throws InterruptedException {
    store.recover();
    for (int count = 0; count < 50; count++) {
      var publication = store.claimPublication();
      if (publication == null) return;
      String error = publish(publication.event());
      store.finishPublication(publication, error);
      if (error != null) return;
    }
  }

  String publish(NotificationDispatchEvent event) throws InterruptedException {
    var correlation = new CorrelationData(event.eventId());
    String route = event.kind() == NotificationDispatchEvent.Kind.WORK ? "work" : "dead";
    try {
      Message message = MessageBuilder.withBody(json.writeValueAsBytes(event))
          .setContentType("application/json")
          .setMessageId(event.eventId())
          .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
          .build();
      broker.send(EXCHANGE, route, message, correlation);
      var confirmation = correlation.getFuture().get(5, TimeUnit.SECONDS);
      if (correlation.getReturned() != null) return "UNROUTABLE";
      return confirmation.isAck() ? null : "BROKER_NACK";
    } catch (AmqpException | ExecutionException | TimeoutException ex) {
      return ex.getClass().getSimpleName();
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException("Could not encode notification dispatch", ex);
    }
  }

  @RabbitListener(queues = WORK_QUEUE)
  void receive(Message message) throws InterruptedException {
    NotificationDispatchEvent event;
    try {
      event = json.readValue(message.getBody(), NotificationDispatchEvent.class);
    } catch (java.io.IOException ex) {
      throw new AmqpRejectAndDontRequeueException("Invalid notification dispatch JSON");
    }
    if (event == null || !event.validWork(message.getMessageProperties().getMessageId())) {
      throw new AmqpRejectAndDontRequeueException("Invalid notification dispatch reference");
    }
    try {
      var lease = store.claim(event);
      if (lease != null) {
        try {
          outbox.materializeDispatched(event, lease);
        } catch (RuntimeException ex) {
          store.fail(event, lease, ex.getClass().getSimpleName());
        }
      }
    } catch (RuntimeException ex) {
      // Leave the delivery uncommitted and pace redelivery while PostgreSQL is unavailable.
      Thread.sleep(1000);
      throw ex;
    }
  }

  @Scheduled(fixedDelay = 60000, initialDelay = 60000, scheduler = "notificationRabbitScheduler")
  void reportBacklog() {
    var backlog = store.backlog(backlogAgeSeconds);
    if (backlog.awaitingPublish() > 0 || backlog.awaitingClaim() > 0) {
      log.warn("Notification dispatch backlog ageSeconds={} awaitingPublish={} awaitingClaim={}",
          backlogAgeSeconds, backlog.awaitingPublish(), backlog.awaitingClaim());
    }
  }
}
