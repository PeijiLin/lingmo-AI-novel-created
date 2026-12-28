package com.linpj.novel.create.module.user.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import com.linpj.novel.create.common.config.properties.UserModelProperties;

/**
 * 用户 API Key 的静态加密（AES-256-GCM）：每条密文带独立随机 nonce 前缀（Base64）。
 * 密钥缺失/非法时仅禁用本功能（isConfigured=false），不阻断应用启动。
 */
@Component
public class UserModelCrypto {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(UserModelCrypto.class);
    /** NONCEBYTES */
    private static final int NONCE_BYTES = 12;
    /** TAGBITS */
    private static final int TAG_BITS = 128;

    /** 键 */
    private final SecretKeySpec key;
    /** SecureRandom类 */
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public UserModelCrypto(UserModelProperties properties) {
        this(properties == null ? null : properties.getEncryptionKey());
    }

    /** 用户模型加密 */
    public UserModelCrypto(String base64Key) {
        SecretKeySpec parsed = null;
        if (base64Key != null && !base64Key.isBlank()) {
            try {
                byte[] raw = Base64.getDecoder().decode(base64Key.trim());
                if (raw.length == 32) {
                    parsed = new SecretKeySpec(raw, "AES");
                } else {
                    log.warn("NOVEL_USER_MODEL_ENCRYPTION_KEY 长度非法（需 Base64 编码的 32 字节），用户自配模型功能已禁用");
                }
            } catch (IllegalArgumentException e) {
                log.warn("NOVEL_USER_MODEL_ENCRYPTION_KEY 不是合法 Base64，用户自配模型功能已禁用");
            }
        }
        this.key = parsed;
    }

    public boolean isConfigured() {
        return key != null;
    }

    /** 确保Configured */
    private void requireConfigured() {
        if (key == null) {
            throw new IllegalStateException("用户自配模型未启用：服务端未配置 NOVEL_USER_MODEL_ENCRYPTION_KEY");
        }
    }

    /** 加密 */
    public String encrypt(String plaintext) {
        requireConfigured();
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] packed = new byte[nonce.length + encrypted.length];
            System.arraycopy(nonce, 0, packed, 0, nonce.length);
            System.arraycopy(encrypted, 0, packed, nonce.length, encrypted.length);
            return Base64.getEncoder().encodeToString(packed);
        } catch (Exception e) {
            throw new IllegalStateException("API Key 加密失败", e);
        }
    }

    /** 解密 */
    public String decrypt(String encoded) {
        requireConfigured();
        try {
            byte[] packed = Base64.getDecoder().decode(encoded);
            if (packed.length <= NONCE_BYTES) {
                throw new IllegalArgumentException("密文长度非法");
            }
            byte[] nonce = new byte[NONCE_BYTES];
            System.arraycopy(packed, 0, nonce, 0, NONCE_BYTES);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            byte[] plain = cipher.doFinal(packed, NONCE_BYTES, packed.length - NONCE_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("API Key 解密失败", e);
        }
    }

    /** 展示掩码：仅保留尾 4 位（不足 4 位全掩），永不回显可还原信息。 */
    public String mask(String apiKey) {
        if (apiKey == null || apiKey.length() <= 4) {
            return "••••";
        }
        return "••••" + apiKey.substring(apiKey.length() - 4);
    }
}
