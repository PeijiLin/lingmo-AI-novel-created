package com.linpj.novel.create.common.utils;

import com.linpj.novel.create.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 弱口令策略（DEF-05）：注册与改密共用，拒绝常见弱口令、纯数字、连续/重复模式、与用户名相同。
 */
class PasswordPolicyTest {

    @Test
    void acceptsStrongPasswords() {
        assertDoesNotThrow(() -> PasswordPolicy.requireAcceptable("zhangsan", "NewPass456!"));
        assertDoesNotThrow(() -> PasswordPolicy.requireAcceptable("alice", "mQ7!zR2p"));
        assertDoesNotThrow(() -> PasswordPolicy.requireAcceptable("bob", "灵墨2026x"));
        // 3 位连续不算模式（阈值 4+）
        assertDoesNotThrow(() -> PasswordPolicy.requireAcceptable("carol", "Has123!run"));
    }

    @Test
    void rejectsCommonWeakPasswords() {
        assertThrows(BusinessException.class, () -> PasswordPolicy.requireAcceptable("u1", "123456"));
        assertThrows(BusinessException.class, () -> PasswordPolicy.requireAcceptable("u1", "PASSWORD"));
        assertThrows(BusinessException.class, () -> PasswordPolicy.requireAcceptable("u1", "woaini1314"));
        assertThrows(BusinessException.class, () -> PasswordPolicy.requireAcceptable("u1", "1qaz2wsx"));
    }

    @Test
    void rejectsPureDigitsAndPatterns() {
        // 纯数字（生日/手机号）一律拒绝
        assertThrows(BusinessException.class, () -> PasswordPolicy.requireAcceptable("u1", "20261215"));
        // 4+ 连续升序 / 降序 / 重复
        assertThrows(BusinessException.class, () -> PasswordPolicy.requireAcceptable("u1", "abcd1234!"));
        assertThrows(BusinessException.class, () -> PasswordPolicy.requireAcceptable("u1", "Mk9876z!"));
        assertThrows(BusinessException.class, () -> PasswordPolicy.requireAcceptable("u1", "Qaaaa77!"));
    }

    @Test
    void rejectsPasswordSameAsAccount() {
        assertThrows(BusinessException.class, () -> PasswordPolicy.requireAcceptable("zhangsan", "Zhangsan#1"));
        assertThrows(BusinessException.class, () -> PasswordPolicy.requireAcceptable("zhangsan", "zhangsan"));
    }
}
