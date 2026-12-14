package org.eclipse.slm.common.messaging;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * RabbitMQ 4.3+ refuses transient non-exclusive queues by default (deprecated feature
 * {@code transient_nonexcl_queues}); with the former non-durable default queue every service using a listener failed
 * to start on the RabbitMQ of the stack (4.4.1).
 */
@Testcontainers
class GenericMessageListenerRabbitMqIT {

    private static final String EXCHANGE = "test.exchange";

    @Container
    private static final GenericContainer<?> RABBITMQ = new GenericContainer<>("rabbitmq:4.4.1-alpine")
            .withExposedPorts(5672)
            .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));

    private CachingConnectionFactory connectionFactory;

    enum TestEventType implements MessageEventType { CREATED }

    static class TestEvent extends AbstractEventMessage<TestEventType> {
        TestEvent() {
            super(EXCHANGE, "test", TestEventType.CREATED);
        }
    }

    static class TestListener extends GenericMessageListener<TestEvent> {
        TestListener(CachingConnectionFactory connectionFactory) {
            super(EXCHANGE, "test.*", connectionFactory, new RabbitTemplate(connectionFactory));
        }

        @Override
        protected void declareExchange(RabbitAdmin amqpAdmin) {
            amqpAdmin.declareExchange(new TopicExchange(EXCHANGE));
        }

        @Override
        public void onMessageReceived(TestEvent message) {
        }
    }

    @AfterEach
    void tearDown() {
        if (this.connectionFactory != null) {
            this.connectionFactory.destroy();
        }
    }

    @Test
    void defaultQueueIsAcceptedByRabbitMq4() throws Exception {
        this.connectionFactory = new CachingConnectionFactory(RABBITMQ.getHost(), RABBITMQ.getMappedPort(5672));
        this.connectionFactory.setUsername("guest");
        this.connectionFactory.setPassword("guest");

        var listener = new TestListener(this.connectionFactory);
        ReflectionTestUtils.setField(listener, "nameOfReceivingService", "test-service");
        try {
            listener.init();

            var queueName = EXCHANGE + ".test.*@test-service";
            var queueInfo = new RabbitAdmin(this.connectionFactory).getQueueInfo(queueName);
            assertNotNull(queueInfo, "queue " + queueName + " was not declared");
            assertEquals(1, queueInfo.getConsumerCount());
        } finally {
            listener.getMessageListenerContainer().stop();
        }
    }
}
