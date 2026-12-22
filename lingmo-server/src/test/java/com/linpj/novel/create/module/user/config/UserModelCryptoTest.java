package com.linpj.novel.create.module.user.config;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class UserModelCryptoTest {

    private static String key32() {
        byte[] key = new byte[32];
        for (int i = 0; i < key.length; i++) {
            key[i] = (byte) (i + 1);
        }
        return Base64.getEncoder().encodeToString(key);
    }

    @Test
    void encryptDecryptRoundTrip() {
        var crypto = new UserModelCrypto(key32());
        assertTrue(crypto.isConfigured());
        String cipher = crypto.encrypt("sk-test-secret-1234");
        assertNotEquals("sk-test-secret-1234", cipher);
        assertEquals("sk-test-secret-1234", crypto.decrypt(cipher));
    }

    @Test
    void encryptUsesRandomNonce() {
        var crypto = new UserModelCrypto(key32());
        assertNotEquals(crypto.encrypt("same-plaintext"), crypto.encrypt("same-plaintext"));
    }

    @Test
    void tamperedCiphertextFailsToDecrypt() {
        var crypto = new UserModelCrypto(key32());
        String cipher = crypto.encrypt("sk-abc");
        byte[] raw = Base64.getDecoder().decode(cipher);
        raw[raw.length - 1] ^= 0x01;
        String tampered = Base64.getEncoder().encodeToString(raw);
        assertThrows(Exception.class, () -> crypto.decrypt(tampered));
    }

    @Test
    void blankKeyDisablesCrypto() {
        var crypto = new UserModelCrypto("");
        assertFalse(crypto.isConfigured());
        assertThrows(IllegalStateException.class, () -> crypto.encrypt("sk-x"));
        assertThrows(IllegalStateException.class, () -> crypto.decrypt("anything"));
    }

    @Test
    void invalidKeyDisablesCryptoInsteadOfFailingStartup() {
        var crypto = new UserModelCrypto("not-base64!!!");
        assertFalse(crypto.isConfigured());
    }

    @Test
    void maskShowsOnlyLastFour() {
        var crypto = new UserModelCrypto(key32());
        assertEquals("••••1234", crypto.mask("sk-abcdef1234"));
        assertEquals("••••", crypto.mask("ab"));
        assertEquals("••••", crypto.mask(null));
    }

    @Test
    void roundTripsUtf8Plaintext() {
        var crypto = new UserModelCrypto(key32());
        String plain = "sk-中文密钥-9";
        assertEquals(plain, crypto.decrypt(crypto.encrypt(plain)));
        assertTrue(crypto.encrypt(plain).getBytes(StandardCharsets.UTF_8).length > 0);
    }
}
