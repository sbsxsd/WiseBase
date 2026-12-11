package com.wisebase.common.modelconfig;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * API Key 加解密：可逆、随机 IV（同明文密文不同）、空白视为未配置。
 */
class ApiKeyCipherTest {

    private final ApiKeyCipher cipher = new ApiKeyCipher("wisebase-admin-api-key-secret-32b");

    @Test
    void encryptDecryptRoundTrip() {
        String plain = "sk-abcdef1234567890";
        String encrypted = cipher.encrypt(plain);

        assertNotEquals(plain, encrypted);
        assertEquals(plain, cipher.decrypt(encrypted));
    }

    @Test
    void sameInputProducesDifferentCipherText() {
        // 随机 IV：同一明文两次加密结果不同，避免密文比对泄露信息
        String a = cipher.encrypt("same-key");
        String b = cipher.encrypt("same-key");
        assertNotEquals(a, b);
        assertEquals("same-key", cipher.decrypt(a));
        assertEquals("same-key", cipher.decrypt(b));
    }

    @Test
    void blankOrNullTreatedAsNotConfigured() {
        assertNull(cipher.encrypt(null));
        assertNull(cipher.encrypt("   "));
        assertNull(cipher.decrypt(null));
        assertFalse(cipher.encrypt("x").isBlank());
    }
}
