package com.wisebase.auth.service;

import com.wisebase.auth.dto.RegisterRequest;
import com.wisebase.common.exception.BusinessException;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SEC-10 密码策略回归：字节上限（BCrypt 72 字节截断）与最小长度（DTO 校验层）。
 */
class AuthServicePasswordPolicyTest {

    private final AuthService authService = new AuthService(null, null, null, null);
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void asciiPasswordAt72BytesPasses() {
        assertDoesNotThrow(() -> authService.validatePassword("a".repeat(72)));
    }

    @Test
    void asciiPasswordAt73BytesRejected() {
        assertThrows(BusinessException.class, () -> authService.validatePassword("a".repeat(73)));
    }

    @Test
    void chinesePasswordBeyond72BytesRejected() {
        // UTF-8 中文每字 3 字节：24 字 = 72 字节（通过），25 字 = 75 字节（拒绝）
        assertDoesNotThrow(() -> authService.validatePassword("密".repeat(24)));
        assertThrows(BusinessException.class, () -> authService.validatePassword("密".repeat(25)));
    }

    @Test
    void dtoRejectsShortPassword() {
        RegisterRequest request = new RegisterRequest();
        request.setUsername("tester");
        request.setPassword("short9pass".substring(0, 9)); // 9 位
        var violations = validator.validate(request);
        assertTrue(violations.stream().anyMatch(v -> v.getPropertyPath().toString().equals("password")),
                "9 位密码必须被 DTO @Size(min=10) 拦截");
    }

    @Test
    void dtoAcceptsCompliantPassword() {
        RegisterRequest request = new RegisterRequest();
        request.setUsername("tester");
        request.setPassword("longEnough10");
        assertTrue(validator.validate(request).isEmpty());
    }
}
