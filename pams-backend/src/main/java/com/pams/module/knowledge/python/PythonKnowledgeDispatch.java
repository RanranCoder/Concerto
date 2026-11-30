package com.pams.module.knowledge.python;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@Slf4j
@Profile("postgresql & !postgresql-candidate")
@ConditionalOnProperty(name = "pams.agent.kb.python.enabled", havingValue = "true")
class PythonKnowledgeDispatch {
    private static final String EXCHANGE = "concerto.knowledge.python.v1";
    private final JdbcTemplate db;
    private final RabbitTemplate broker;
    private final TransactionTemplate tx;
    private final PythonKnowledgeRebuild rebuild;
    private final ObjectMapper json = new ObjectMapper();

    PythonKnowledgeDispatch(JdbcTemplate db, RabbitTemplate broker, PlatformTransactionManager manager,
                            PythonKnowledgeRebuild rebuild) {
        this.db = db;
        this.broker = broker;
        this.tx = new TransactionTemplate(manager);
        this.rebuild = rebuild;
        broker.setMandatory(true);
    }

    @Bean
    static Declarables knowledgeTopology() {
        var exchange = new DirectExchange(EXCHANGE);
        var work = QueueBuilder.durable(EXCHANGE + ".work").quorum().withArgument("x-delivery-limit", -1)
                .deadLetterExchange(EXCHANGE).deadLetterRoutingKey("dead").build();
        var dead = QueueBuilder.durable(EXCHANGE + ".dead").quorum().build();
        return new Declarables(exchange, work, dead,
                BindingBuilder.bind(work).to(exchange).with("work"), BindingBuilder.bind(dead).to(exchange).with("dead"));
    }

    @Bean(defaultCandidate = false)
    static ThreadPoolTaskScheduler knowledgeDispatchScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("knowledge-index-");
        return scheduler;
    }

    @Scheduled(fixedDelay = 1000, initialDelay = 3000, scheduler = "knowledgeDispatchScheduler")
    void tick() {
        rebuild.recover();
        for (int sent = 0; sent < 10; sent++) {
            if (!Boolean.TRUE.equals(tx.execute(status -> publishOne()))) break;
        }
    }

    private boolean publishOne() {
        var delivery = db.query("""
                SELECT id,event_id,org_id,dispatch_version FROM kb_index_job
                WHERE status='QUEUED' AND publish_after<=clock_timestamp()
                ORDER BY publish_after,id LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (rs, row) -> new PythonKnowledgeRebuild.Delivery(rs.getObject(1, UUID.class),
                rs.getObject(2, UUID.class), rs.getLong(3), rs.getInt(4), 1)).stream().findFirst().orElse(null);
        if (delivery == null) return false;
        if (!rebuild.enabledFor(delivery.org_id())) {
            db.update("UPDATE kb_index_job SET status='FAILED', finished_at=clock_timestamp() WHERE id=?",
                    delivery.job_id());
            return true;
        }
        if (send(delivery)) {
            db.update("""
                    UPDATE kb_index_job SET published_at=clock_timestamp(),
                    publish_after=clock_timestamp()+interval '15 minutes' WHERE id=?
                    """, delivery.job_id());
            return true;
        }
        db.update("UPDATE kb_index_job SET publish_after=clock_timestamp()+interval '5 seconds' WHERE id=?",
                delivery.job_id());
        log.warn("Knowledge rebuild broker publication pending job={}", delivery.job_id());
        return false;
    }

    private boolean send(PythonKnowledgeRebuild.Delivery delivery) {
        var correlation = new CorrelationData(delivery.event_id().toString());
        try {
            var message = MessageBuilder.withBody(json.writeValueAsBytes(delivery))
                    .setContentType("application/json").setMessageId(correlation.getId())
                    .setDeliveryMode(MessageDeliveryMode.PERSISTENT).build();
            broker.send(EXCHANGE, "work", message, correlation);
            return correlation.getFuture().get(5, TimeUnit.SECONDS).ack() && correlation.getReturned() == null;
        } catch (AmqpException | TimeoutException | ExecutionException ex) {
            return false;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot encode knowledge rebuild delivery", ex);
        }
    }
}
