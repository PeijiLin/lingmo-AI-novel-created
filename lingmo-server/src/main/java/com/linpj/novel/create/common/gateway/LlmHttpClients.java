package com.linpj.novel.create.common.gateway;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.client.reactive.JdkClientHttpConnector;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * 全仓 LLM 调用共享的 JDK {@link HttpClient} 工厂。
 *
 * <p>JDK {@code HttpClient} 内部维护 selector 线程与连接池，且没有轻量的 {@code close()} 语义；
 * 每次构建 {@code ChatModel} 时新建实例会造成线程与连接泄漏。此处收敛为 JVM 级单例，
 * 每次仅创建轻量的 {@link JdkClientHttpRequestFactory} / {@link JdkClientHttpConnector} 承载各自读超时。
 */
public final class LlmHttpClients {

    /** 默认建连超时。 */
    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);
    /** 默认流水线/异源/用户模型读超时。 */
    public static final Duration DEFAULT_PIPELINE_READ_TIMEOUT = Duration.ofSeconds(90);

    private static final HttpClient SHARED = HttpClient.newBuilder()
            .connectTimeout(DEFAULT_CONNECT_TIMEOUT)
            .build();

    private LlmHttpClients() {
    }

    /** 返回 JVM 共享的 JDK HttpClient 单例（建连超时 10s）。 */
    public static HttpClient shared() {
        return SHARED;
    }

    /** 基于共享 HttpClient 创建轻量同步请求工厂，并按需设置读超时。 */
    public static JdkClientHttpRequestFactory requestFactory(Duration readTimeout) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(shared());
        if (readTimeout != null) {
            factory.setReadTimeout(readTimeout);
        }
        return factory;
    }

    /** 基于共享 HttpClient 创建轻量异步连接器，并按需设置读超时。 */
    public static JdkClientHttpConnector clientConnector(Duration readTimeout) {
        JdkClientHttpConnector connector = new JdkClientHttpConnector(shared());
        if (readTimeout != null) {
            connector.setReadTimeout(readTimeout);
        }
        return connector;
    }
}
