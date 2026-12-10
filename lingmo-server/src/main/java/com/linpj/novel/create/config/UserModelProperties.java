package com.linpj.novel.create.config;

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
}
