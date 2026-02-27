package com.tokenapi.service.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-256-GCM 加解密工具（用于 UpstreamKey.keyValue 静态加密）。
 *
 * <h3>存储格式</h3>
 * <pre>{base64(iv)}:{base64(ciphertext+authTag)}</pre>
 *
 * <ul>
 *   <li>IV：随机 12 字节（96 bit），每次加密独立生成</li>
 *   <li>AuthTag：GCM 标准 128 bit，追加在密文尾部</li>
 *   <li>密钥：{@code token-api.aes.secret} 取 UTF-8 前 32 字节（AES-256）</li>
 * </ul>
 */
@Slf4j
@Component
public class AesUtil {

    private static final String  ALGORITHM     = "AES/GCM/NoPadding";
    private static final int     GCM_TAG_BIT   = 128;
    private static final int     IV_BYTE_LEN   = 12;

    @Value("${token-api.aes.secret:default-aes-key-must-be-32-bytes!!}")
    private String rawSecret;

    private final SecureRandom secureRandom = new SecureRandom();

    /**
     * 加密明文，返回 {@code base64(iv):base64(ciphertext)}。
     */
    public String encrypt(String plaintext) {
        try {
            byte[] iv = new byte[IV_BYTE_LEN];
            secureRandom.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, getKey(), new GCMParameterSpec(GCM_TAG_BIT, iv));
            byte[] cipherBytes = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            String ivB64         = Base64.getEncoder().encodeToString(iv);
            String ciphertextB64 = Base64.getEncoder().encodeToString(cipherBytes);
            return ivB64 + ":" + ciphertextB64;
        } catch (Exception e) {
            log.error("AES encrypt failed", e);
            throw new RuntimeException("加密失败", e);
        }
    }

    /**
     * 解密 {@code base64(iv):base64(ciphertext)} 格式密文，返回原始明文。
     */
    public String decrypt(String encrypted) {
        try {
            String[] parts = encrypted.split(":", 2);
            if (parts.length != 2) {
                throw new IllegalArgumentException("Invalid encrypted format");
            }
            byte[] iv          = Base64.getDecoder().decode(parts[0]);
            byte[] cipherBytes = Base64.getDecoder().decode(parts[1]);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, getKey(), new GCMParameterSpec(GCM_TAG_BIT, iv));
            byte[] plainBytes = cipher.doFinal(cipherBytes);
            return new String(plainBytes, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.error("AES decrypt failed", e);
            throw new RuntimeException("解密失败", e);
        }
    }

    /**
     * 判断字符串是否是已加密格式（包含 ":"，且两段均为合法 Base64）。
     * 用于兼容存量未加密数据：首次读取时判断，若未加密则原样返回。
     */
    public boolean isEncrypted(String value) {
        if (value == null || !value.contains(":")) return false;
        String[] parts = value.split(":", 2);
        try {
            Base64.getDecoder().decode(parts[0]);
            Base64.getDecoder().decode(parts[1]);
            return parts[0].length() == 16; // 12 字节 IV 的 base64 长度固定为 16
        } catch (Exception e) {
            return false;
        }
    }

    private SecretKey getKey() {
        // 取 UTF-8 字节，不足 32 字节则右补 0，超过则截断
        byte[] keyBytes = new byte[32];
        byte[] rawBytes = rawSecret.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(rawBytes, 0, keyBytes, 0, Math.min(rawBytes.length, 32));
        return new SecretKeySpec(keyBytes, "AES");
    }
}
