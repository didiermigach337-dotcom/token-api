package com.tokenapi.service.util;

import com.tokenapi.service.domain.entity.UpstreamKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.*;

/**
 * AesUtil 与 UpstreamKey 集成场景测试——验证加密后再解密的完整链路。
 */
class AesEncryptionIntegrationTest {

    private AesUtil aesUtil;

    @BeforeEach
    void setUp() {
        aesUtil = new AesUtil();
        ReflectionTestUtils.setField(aesUtil, "rawSecret", "prod-aes-key-32bytes-for-test!!");
    }

    @Test
    void upstreamKeyValue_encryptDecryptRoundTrip() {
        // 模拟 AdminKeyService.createKey() 存储流程
        String rawApiKey  = "sk-ant-api03-realkey12345";
        String encrypted  = aesUtil.encrypt(rawApiKey);

        // 模拟 KeySchedulerService.selectKey() 读取并解密
        assertThat(aesUtil.isEncrypted(encrypted)).isTrue();
        String decrypted = aesUtil.decrypt(encrypted);

        assertThat(decrypted).isEqualTo(rawApiKey);
    }

    @Test
    void legacyPlaintextKey_isEncryptedCheck_shouldReturnFalse() {
        // 存量未加密数据兼容性：isEncrypted() 返回 false，直接使用明文
        String legacy = "sk-ant-legacykey";
        assertThat(aesUtil.isEncrypted(legacy)).isFalse();
    }
}
