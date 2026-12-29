package com.linpj.novel.create.common.gateway;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.client.reactive.JdkClientHttpConnector;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 全仓 LLM 调用共享的 JDK {@link HttpClient} 工厂。
 *
 * <p>JDK {@code HttpClient} 内部维护 selector 线程与连接池，且没有轻量的 {@code close()} 语义；
 * 每次构建 {@code ChatModel} 时新建实例会造成线程与连接泄漏。此处收敛为 JVM 级共享实例，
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
    private static final ConcurrentMap<Duration, HttpClient> CLIENTS_BY_CONNECT_TIMEOUT = new ConcurrentHashMap<>();

    private LlmHttpClients() {
    }

    /** 返回 JVM 共享的 JDK HttpClient 单例（建连超时 10s）。 */
    public static HttpClient shared() {
        return SHARED;
    }

    /** 按建连超时复用共享 HttpClient：默认 10s 直接返回单例，自定义建连超时按值缓存共享。 */
    public static HttpClient shared(Duration connectTimeout) {
        if (connectTimeout == null || DEFAULT_CONNECT_TIMEOUT.equals(connectTimeout)) {
            return SHARED;
        }
        return CLIENTS_BY_CONNECT_TIMEOUT.computeIfAbsent(connectTimeout,
                timeout -> HttpClient.newBuilder().connectTimeout(timeout).build());
    }

    /** 基于共享 HttpClient 创建轻量同步请求工厂，并按需设置读超时。 */
    public static JdkClientHttpRequestFactory requestFactory(Duration readTimeout) {
        return requestFactory(DEFAULT_CONNECT_TIMEOUT, readTimeout);
    }

    /** 基于共享 HttpClient（按建连超时复用）创建轻量同步请求工厂，并按需设置读超时。 */
    public static JdkClientHttpRequestFactory requestFactory(Duration connectTimeout, Duration readTimeout) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(shared(connectTimeout));
        if (readTimeout != null) {
            factory.setReadTimeout(readTimeout);
        }
        return factory;
    }

    /** 基于共享 HttpClient 创建轻量异步连接器，并按需设置读超时。 */
    public static JdkClientHttpConnector clientConnector(Duration readTimeout) {
        return clientConnector(DEFAULT_CONNECT_TIMEOUT, readTimeout);
    }

    /** 基于共享 HttpClient（按建连超时复用）创建轻量异步连接器，并按需设置读超时。 */
    public static JdkClientHttpConnector clientConnector(Duration connectTimeout, Duration readTimeout) {
        JdkClientHttpConnector connector = new JdkClientHttpConnector(shared(connectTimeout));
        if (readTimeout != null) {
            connector.setReadTimeout(readTimeout);
        }
        return connector;
    }
}
