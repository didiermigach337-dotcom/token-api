package com.tokenapi.service.config;

import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 队列、Exchange 和绑定关系定义。
 *
 * <p>命名规范：
 * <ul>
 *   <li>Exchange：{@code ai.tasks}</li>
 *   <li>Queue：{@code ai.tasks.{provider}.{priority}}</li>
 *   <li>DLX：{@code ai.tasks.dlx}</li>
 *   <li>DLQ：{@code ai.tasks.dead}</li>
 * </ul>
 */
@Configuration
public class RabbitMQConfig {

    // ── Exchange 名称常量 ─────────────────────────────────────────────────────
    public static final String EXCHANGE_AI_TASKS   = "ai.tasks";
    public static final String EXCHANGE_DLX        = "ai.tasks.dlx";

    // ── Queue 名称常量 ────────────────────────────────────────────────────────
    public static final String QUEUE_CLAUDE_PRIORITY = "ai.tasks.claude.priority";
    public static final String QUEUE_CLAUDE_NORMAL   = "ai.tasks.claude.normal";
    public static final String QUEUE_OPENAI_NORMAL   = "ai.tasks.openai.normal";
    public static final String QUEUE_GEMINI_NORMAL   = "ai.tasks.gemini.normal";
    public static final String QUEUE_DEAD            = "ai.tasks.dead";

    // ── Routing Key 常量 ──────────────────────────────────────────────────────
    public static final String RK_CLAUDE_PRIORITY = "claude.priority";
    public static final String RK_CLAUDE_NORMAL   = "claude.normal";
    public static final String RK_OPENAI_NORMAL   = "openai.normal";
    public static final String RK_GEMINI_NORMAL   = "gemini.normal";

    // ── Exchange ──────────────────────────────────────────────────────────────

    @Bean
    public DirectExchange aiTasksExchange() {
        return ExchangeBuilder.directExchange(EXCHANGE_AI_TASKS).durable(true).build();
    }

    @Bean
    public DirectExchange dlxExchange() {
        return ExchangeBuilder.directExchange(EXCHANGE_DLX).durable(true).build();
    }

    // ── Queues ────────────────────────────────────────────────────────────────

    @Bean
    public Queue claudePriorityQueue() {
        return QueueBuilder.durable(QUEUE_CLAUDE_PRIORITY)
                .withArgument("x-dead-letter-exchange", EXCHANGE_DLX)
                .withArgument("x-dead-letter-routing-key", "dead")
                .withArgument("x-message-ttl", 60_000)        // 60s 超时入 DLQ
                .withArgument("x-max-priority", 10)            // 优先级队列
                .build();
    }

    @Bean
    public Queue claudeNormalQueue() {
        return QueueBuilder.durable(QUEUE_CLAUDE_NORMAL)
                .withArgument("x-dead-letter-exchange", EXCHANGE_DLX)
                .withArgument("x-dead-letter-routing-key", "dead")
                .withArgument("x-message-ttl", 60_000)
                .build();
    }

    @Bean
    public Queue openaiNormalQueue() {
        return QueueBuilder.durable(QUEUE_OPENAI_NORMAL)
                .withArgument("x-dead-letter-exchange", EXCHANGE_DLX)
                .withArgument("x-dead-letter-routing-key", "dead")
                .withArgument("x-message-ttl", 60_000)
                .build();
    }

    @Bean
    public Queue geminiNormalQueue() {
        return QueueBuilder.durable(QUEUE_GEMINI_NORMAL)
                .withArgument("x-dead-letter-exchange", EXCHANGE_DLX)
                .withArgument("x-dead-letter-routing-key", "dead")
                .withArgument("x-message-ttl", 60_000)
                .build();
    }

    @Bean
    public Queue deadLetterQueue() {
        return QueueBuilder.durable(QUEUE_DEAD).build();
    }

    // ── Bindings ──────────────────────────────────────────────────────────────

    @Bean
    public Binding bindClaudePriority() {
        return BindingBuilder.bind(claudePriorityQueue())
                .to(aiTasksExchange()).with(RK_CLAUDE_PRIORITY);
    }

    @Bean
    public Binding bindClaudeNormal() {
        return BindingBuilder.bind(claudeNormalQueue())
                .to(aiTasksExchange()).with(RK_CLAUDE_NORMAL);
    }

    @Bean
    public Binding bindOpenaiNormal() {
        return BindingBuilder.bind(openaiNormalQueue())
                .to(aiTasksExchange()).with(RK_OPENAI_NORMAL);
    }

    @Bean
    public Binding bindGeminiNormal() {
        return BindingBuilder.bind(geminiNormalQueue())
                .to(aiTasksExchange()).with(RK_GEMINI_NORMAL);
    }

    @Bean
    public Binding bindDeadLetter() {
        return BindingBuilder.bind(deadLetterQueue())
                .to(dlxExchange()).with("dead");
    }

    // ── 消息序列化 ────────────────────────────────────────────────────────────

    @Bean
    public Jackson2JsonMessageConverter messageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(messageConverter());
        // 开启发布确认（防止消息丢失）
        template.setMandatory(true);
        return template;
    }

    /**
     * Consumer 容器配置：手动 ACK + prefetchCount=1（每个 Worker 同时只处理一条任务）。
     */
    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            ConnectionFactory connectionFactory) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(messageConverter());
        factory.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        factory.setPrefetchCount(1);
        return factory;
    }
}
