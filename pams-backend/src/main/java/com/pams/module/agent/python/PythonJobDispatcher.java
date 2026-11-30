package com.pams.module.agent.python;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pams.module.agent.core.ToolContext;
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
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@Profile("postgresql & !postgresql-candidate")
@ConditionalOnProperty(name = "pams.agent.python.enabled", havingValue = "true")
class PythonJobDispatcher {
    private static final String EXCHANGE = "concerto.agent.python.v1";
    private static final String MODEL_QUEUE = "concerto.agent.python.v2";
    private static final String KNOWLEDGE_QUEUE = "concerto.agent.python.knowledge.v1";
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(PythonJobDispatcher.class);
    private final JdbcTemplate db;
    private final RabbitTemplate broker;
    private final PythonAgentJobs jobs;
    private final TransactionTemplate transactions;
    private final ObjectMapper json = new ObjectMapper();
    private boolean topologyInitialized;

    record Pending(PythonJobContract.Delivery delivery, String route) {}

    PythonJobDispatcher(JdbcTemplate db, RabbitTemplate broker, PythonAgentJobs jobs,
                        org.springframework.transaction.PlatformTransactionManager manager) {
        this.db = db;
        this.broker = broker;
        this.jobs = jobs;
        this.transactions = new TransactionTemplate(manager);
        broker.setMandatory(true);
    }

    @Bean
    static Declarables pythonJobsTopology() {
        var exchange = new DirectExchange(EXCHANGE);
        var work = QueueBuilder.durable(EXCHANGE + ".work").quorum().withArgument("x-delivery-limit", -1)
                .deadLetterExchange(EXCHANGE).deadLetterRoutingKey("dead").build();
        var dead = QueueBuilder.durable(EXCHANGE + ".dead").quorum().build();
        var modelWork = QueueBuilder.durable(MODEL_QUEUE + ".work").quorum().withArgument("x-delivery-limit", -1)
                .deadLetterExchange(EXCHANGE).deadLetterRoutingKey("model.dead").build();
        var modelDead = QueueBuilder.durable(MODEL_QUEUE + ".dead").quorum().build();
        return new Declarables(exchange, work, dead, modelWork, modelDead,
                BindingBuilder.bind(work).to(exchange).with("work"), BindingBuilder.bind(dead).to(exchange).with("dead"),
                BindingBuilder.bind(modelWork).to(exchange).with("model.work"),
                BindingBuilder.bind(modelDead).to(exchange).with("model.dead"));
    }

    @Bean
    @ConditionalOnProperty(name = "pams.agent.python.kb-worker-enabled", havingValue = "true")
    static Declarables pythonKnowledgeAnswerTopology() {
        var exchange = new DirectExchange(EXCHANGE);
        var work = QueueBuilder.durable(KNOWLEDGE_QUEUE + ".work").quorum().withArgument("x-delivery-limit", -1)
                .deadLetterExchange(EXCHANGE).deadLetterRoutingKey("knowledge.dead").build();
        var dead = QueueBuilder.durable(KNOWLEDGE_QUEUE + ".dead").quorum().build();
        return new Declarables(work, dead, BindingBuilder.bind(work).to(exchange).with("knowledge.work"),
                BindingBuilder.bind(dead).to(exchange).with("knowledge.dead"));
    }

    @Bean(defaultCandidate = false)
    static ThreadPoolTaskScheduler pythonJobScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("agent-python-");
        return scheduler;
    }

    @Scheduled(fixedDelay = 5000, scheduler = "pythonJobScheduler")
    void initializeTopology() {
        if (topologyInitialized) return;
        try {
            // Opening the first channel lets Spring's RabbitAdmin declare both Worker topologies.
            broker.execute(channel -> null);
            topologyInitialized = true;
        } catch (AmqpException ex) {
            LOG.warn("Worker broker topology initialization is pending");
        }
    }

    @Scheduled(fixedDelay = 1000, initialDelay = 3000, scheduler = "pythonJobScheduler")
    void poll() {
        for (UUID id : jobs.due()) jobs.recover(id);
        for (int i = 0; i < 20; i++) {
            if (!Boolean.TRUE.equals(transactions.execute(tx -> publishNext()))) return;
        }
    }

    private boolean publishNext() {
        var pending = db.query("""
                SELECT d.event_id, d.job_id, d.dispatch_version, j.org_id, d.route, j.engine, j.input_version, j.mode
                FROM agent_python_dispatch d JOIN agent_python_job j ON j.id = d.job_id
                WHERE d.published_at IS NULL AND d.available_at <= clock_timestamp()
                    AND (d.route = 'dead' OR (j.status = 'QUEUED' AND j.dispatch_version = d.dispatch_version))
                ORDER BY d.available_at, d.event_id LIMIT 1 FOR UPDATE OF d SKIP LOCKED
                """, (rs, row) -> {
            UUID id = rs.getObject(2, UUID.class);
            boolean model = "MODEL".equals(rs.getString(6));
            String prefix = ToolContext.MODE_KB.equals(rs.getString(8)) ? "knowledge." : model ? "model." : "";
            return new Pending(new PythonJobContract.Delivery(rs.getObject(1, UUID.class), id, rs.getLong(3),
                    rs.getLong(4), model ? PythonJobContract.MODEL_TYPE : PythonJobContract.STUB_TYPE,
                    rs.getInt(7), id), prefix + rs.getString(5));
        }).stream().findFirst().orElse(null);
        if (pending == null) return false;
        UUID event = pending.delivery().event_id();
        if (send(pending)) {
            db.update("UPDATE agent_python_dispatch SET published_at = clock_timestamp() WHERE event_id = ?", event);
            return true;
        }
        db.update("""
                UPDATE agent_python_dispatch SET available_at = clock_timestamp() + interval '5 seconds'
                WHERE event_id = ?
                """, event);
        LOG.warn("Python agent dispatch pending after broker failure event={}", event);
        return false;
    }

    private boolean send(Pending pending) {
        String event = pending.delivery().event_id().toString();
        var correlation = new CorrelationData(event);
        try {
            var message = MessageBuilder.withBody(json.writeValueAsBytes(pending.delivery()))
                    .setContentType("application/json").setMessageId(event)
                    .setDeliveryMode(MessageDeliveryMode.PERSISTENT).build();
            broker.send(EXCHANGE, pending.route(), message, correlation);
            return correlation.getFuture().get(5, TimeUnit.SECONDS).ack() && correlation.getReturned() == null;
        } catch (AmqpException | ExecutionException | TimeoutException ex) {
            return false;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not encode worker delivery", ex);
        }
    }
}
