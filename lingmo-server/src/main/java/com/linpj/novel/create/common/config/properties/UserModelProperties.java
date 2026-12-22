package com.linpj.novel.create.common.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 用户自配大模型配置（novel.user-model.*）：
 * - encryption-key 未配置时自配功能整体禁用（应用照常启动，保存接口明确报错）；
 * - allow-private-base-url 默认 false：用户填写的接口地址不得指向内网私有地址
 *   （SSRF 防护），管理员确需放行局域网中转站时才开启。
 */
@Component
@ConfigurationProperties(prefix = "novel.user-model")
public class UserModelProperties {

    /** AES-256 密钥（Base64 编码的 32 字节），经环境变量 NOVEL_USER_MODEL_ENCRYPTION_KEY 注入 */
    private String encryptionKey;

    /** 是否允许 baseUrl 指向 RFC1918 私有地址（默认 false，SSRF 防线） */
    private boolean allowPrivateBaseUrl = false;

    /**
     * 是否允许 baseUrl 指向本机回环（127.0.0.1/localhost）。
     * DEF-04（2026-12-15 测试）：默认 false——测试连接可探测后端主机回环端口，
     * 属已认证 SSRF 面；确需本地模型（如 Ollama）时管理员显式开启，
     * 且仅放行 loopback-allowed-ports 白名单端口。
     */
    private boolean allowLoopbackBaseUrl = false;

    /** 回环放行时的端口白名单（默认 11434 = Ollama） */
    private java.util.List<Integer> loopbackAllowedPorts = java.util.List.of(11434);

    public String getEncryptionKey() {
        return encryptionKey;
    }

    public void setEncryptionKey(String encryptionKey) {
        this.encryptionKey = encryptionKey;
    }

    public boolean isAllowPrivateBaseUrl() {
        return allowPrivateBaseUrl;
    }

    public void setAllowPrivateBaseUrl(boolean allowPrivateBaseUrl) {
        this.allowPrivateBaseUrl = allowPrivateBaseUrl;
    }

    public boolean isAllowLoopbackBaseUrl() {
        return allowLoopbackBaseUrl;
    }

    public void setAllowLoopbackBaseUrl(boolean allowLoopbackBaseUrl) {
        this.allowLoopbackBaseUrl = allowLoopbackBaseUrl;
    }

    public java.util.List<Integer> getLoopbackAllowedPorts() {
        return loopbackAllowedPorts;
    }

    public void setLoopbackAllowedPorts(java.util.List<Integer> loopbackAllowedPorts) {
        this.loopbackAllowedPorts = loopbackAllowedPorts == null
                ? java.util.List.of() : java.util.List.copyOf(loopbackAllowedPorts);
    }
}
