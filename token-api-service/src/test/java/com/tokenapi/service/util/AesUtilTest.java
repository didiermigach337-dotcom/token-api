package com.tokenapi.service.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.*;

/**
 * AesUtil 单元测试。
 * 不启动 Spring 上下文，通过 ReflectionTestUtils 注入配置值。
 */
class AesUtilTest {

    private AesUtil aesUtil;

    @BeforeEach
    void setUp() {
        aesUtil = new AesUtil();
        // 32 字节密钥（测试专用）
        ReflectionTestUtils.setField(aesUtil, "rawSecret", "test-aes-key-32bytes-for-testing!");
    }

    @Test
    void encrypt_thenDecrypt_shouldReturnOriginalText() {
        String plaintext = "sk-abc1234567890xyzXYZ";
        String encrypted = aesUtil.encrypt(plaintext);

        assertThat(encrypted).isNotEqualTo(plaintext);
        assertThat(encrypted).contains(":");  // 格式 base64(iv):base64(ciphertext)
        assertThat(aesUtil.decrypt(encrypted)).isEqualTo(plaintext);
    }

    @Test
    void encrypt_samePlaintext_shouldProduceDifferentCiphertext() {
        // 每次加密使用随机 IV，密文不同
        String enc1 = aesUtil.encrypt("same-api-key");
        String enc2 = aesUtil.encrypt("same-api-key");

        assertThat(enc1).isNotEqualTo(enc2);
        // 但解密后值相同
        assertThat(aesUtil.decrypt(enc1)).isEqualTo("same-api-key");
        assertThat(aesUtil.decrypt(enc2)).isEqualTo("same-api-key");
    }

    @Test
    void isEncrypted_shouldReturnTrue_forEncryptedString() {
        String encrypted = aesUtil.encrypt("some-key");
        assertThat(aesUtil.isEncrypted(encrypted)).isTrue();
    }

    @Test
    void isEncrypted_shouldReturnFalse_forPlaintext() {
        assertThat(aesUtil.isEncrypted("sk-plainapikey123")).isFalse();
        assertThat(aesUtil.isEncrypted("not:base64!!")).isFalse();
        assertThat(aesUtil.isEncrypted(null)).isFalse();
        assertThat(aesUtil.isEncrypted("")).isFalse();
    }

    @Test
    void decrypt_shouldHandleLongApiKey() {
        String longKey = "sk-" + "a".repeat(100);
        assertThat(aesUtil.decrypt(aesUtil.encrypt(longKey))).isEqualTo(longKey);
    }
}
