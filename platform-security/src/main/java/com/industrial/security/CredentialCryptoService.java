package com.industrial.security;

import com.industrial.common.exception.PlatformException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-256-GCM 凭证加解密服务，用于保护 DataSource 密码等敏感字段。
 */
@Component
public class CredentialCryptoService {
    private static final Logger log = LoggerFactory.getLogger(CredentialCryptoService.class);
    private static final String DEV_FALLBACK_KEY = "industrial-platform-dev-master-key-change-me";
    private static final String PREFIX = "ENC(v1:";
    private static final String SUFFIX = ")";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec keySpec;
    private final SecureRandom random = new SecureRandom();

    public CredentialCryptoService(String masterKey) {
        this(masterKey, false);
    }

    @Autowired
    public CredentialCryptoService(
        @Value("${platform.security.master-key:" + DEV_FALLBACK_KEY + "}") String masterKey,
        @Value("${platform.security.auth-enabled:false}") boolean authEnabled
    ) {
        if (masterKey == null || masterKey.isBlank() || DEV_FALLBACK_KEY.equals(masterKey)) {
            if (authEnabled) {
                throw new IllegalStateException("platform.security.master-key must be explicitly configured when auth-enabled=true");
            }
            log.warn("Using default development master-key; set PLATFORM_MASTER_KEY before production deployment.");
        }
        this.keySpec = deriveKey(masterKey == null || masterKey.isBlank() ? DEV_FALLBACK_KEY : masterKey);
    }

    public String encrypt(String plainText) {
        if (plainText == null || plainText.isBlank() || isEncrypted(plainText)) {
            return plainText;
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, new GCMParameterSpec(TAG_BITS, iv));
            byte[] cipherText = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));
            ByteBuffer buffer = ByteBuffer.allocate(iv.length + cipherText.length);
            buffer.put(iv);
            buffer.put(cipherText);
            return PREFIX + Base64.getEncoder().encodeToString(buffer.array()) + SUFFIX;
        } catch (Exception e) {
            throw new PlatformException("CRYPTO_ENCRYPT_ERROR", "Failed to encrypt credential", e);
        }
    }

    public String decrypt(String value) {
        if (!isEncrypted(value)) {
            return value;
        }
        try {
            String base64 = value.substring(PREFIX.length(), value.length() - SUFFIX.length());
            byte[] decoded = Base64.getDecoder().decode(base64);
            ByteBuffer buffer = ByteBuffer.wrap(decoded);
            byte[] iv = new byte[IV_LENGTH];
            buffer.get(iv);
            byte[] cipherText = new byte[buffer.remaining()];
            buffer.get(cipherText);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, keySpec, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new PlatformException("CRYPTO_DECRYPT_ERROR", "Failed to decrypt credential", e);
        }
    }

    public boolean isEncrypted(String value) {
        return value != null && value.startsWith(PREFIX) && value.endsWith(SUFFIX);
    }

    private static SecretKeySpec deriveKey(String secret) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(secret.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(hash, "AES");
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
