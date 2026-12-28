package com.linpj.novel.create.common.utils;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;

import java.util.Locale;
import java.util.Set;

/**
 * 弱口令策略（DEF-05，2026-12-15 全流程测试修复）：注册与改密共用的密码强度校验。
 *
 * <p>拒绝四类弱口令：内置常见弱口令名单（大小写不敏感）、纯数字（生日/手机号面）、
 * 连续或重复模式（4 位及以上相邻序列/重复字符）、与用户名相同或包含用户名。
 * 策略刻意保持确定性、零依赖：不引入 zxcvbn 等外库，规则可单测锁定。
 *
 * <p>调用方：{@code UserInfoServiceImpl.verify}（注册）与 {@code changePassword}。
 * 找回重置走运维线下流程，不在此链路上；未来接邮件自助时复用本类。
 */
public final class PasswordPolicy {

    /** 常见弱口令名单（全小写比对）：泄露榜常客 + 键盘序 + 中文站常见 */
    private static final Set<String> WEAK_PASSWORDS = Set.of(
            "123456", "1234567", "12345678", "123456789", "1234567890",
            "111111", "111111111", "112233", "121212", "123123", "123321", "12341234", "12344321",
            "654321", "666666", "888888", "000000", "147258369", "987654321",
            "520520", "woaini", "woaini1314", "woaini520",
            "a123456", "123456a", "abc123", "abc123456", "aa123456", "qq123456",
            "password", "password1", "password123", "passwd", "passw0rd", "p@ssw0rd",
            "admin", "admin123", "administrator", "root",
            "qwerty", "qwerty123", "qwertyuiop", "1qaz2wsx", "1q2w3e4r", "qwe123", "123qwe",
            "zxcvbnm", "asdfghjkl",
            "letmein", "welcome", "iloveyou", "monkey", "dragon", "sunshine", "master", "superman",
            "test123", "test1234");

    /** 连续/重复模式的判定长度（≥4 视为模式；3 位如 "123" 不拦，避免误伤正常密码） */
    private static final int PATTERN_LENGTH = 4;

    private PasswordPolicy() {
    }

    /**
     * 校验新密码强度；不达标抛 PARAMS_ERROR。
     *
     * @param account  当前账号名（可空：改密链路一定有，注册链路也必有；空时跳过同名比对）
     * @param password 新密码
     */
    public static void requireAcceptable(String account, String password) {
        if (password == null || password.isBlank()) {
            return; // 空值由既有长度校验兜底
        }
        String normalized = password.strip().toLowerCase(Locale.ROOT);
        if (WEAK_PASSWORDS.contains(normalized)) {
            throw weak();
        }
        if (isAllDigits(normalized)) {
            throw weak();
        }
        if (hasRepeatedRun(normalized) || hasSequentialRun(normalized)) {
            throw weak();
        }
        if (account != null && !account.isBlank()) {
            String accountLower = account.strip().toLowerCase(Locale.ROOT);
            if (normalized.equals(accountLower)
                    || (accountLower.length() >= 4 && normalized.contains(accountLower))) {
                throw weak();
            }
        }
    }

    /** weak */
    private static BusinessException weak() {
        return new BusinessException(ErrorCode.PARAMS_ERROR,
                "密码过于简单：不能使用常见弱口令、纯数字、连续或重复字符，也不能与用户名相同");
    }

    /** 判断是否全部Digits */
    private static boolean isAllDigits(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    /** 同一字符连续出现 ≥4 次（aaaa / 1111） */
    private static boolean hasRepeatedRun(String value) {
        int run = 1;
        for (int i = 1; i < value.length(); i++) {
            if (value.charAt(i) == value.charAt(i - 1)) {
                run++;
                if (run >= PATTERN_LENGTH) {
                    return true;
                }
            } else {
                run = 1;
            }
        }
        return false;
    }

    /** 相邻字符步进 ±1 连续 ≥4 位（abcd / 4321 / 9876；字母与数字各自判，跨界不算） */
    private static boolean hasSequentialRun(String value) {
        for (int i = 1; i < value.length(); i++) {
            char prev = value.charAt(i - 1);
            char curr = value.charAt(i);
            int diff = curr - prev;
            if (diff != 1 && diff != -1) {
                continue;
            }
            if (!sameClass(prev, curr)) {
                continue;
            }
            int len = 2;
            int j = i + 1;
            while (j < value.length() && len < PATTERN_LENGTH) {
                char next = value.charAt(j);
                if (next - value.charAt(j - 1) != diff || !sameClass(next, value.charAt(j - 1))) {
                    break;
                }
                len++;
                j++;
            }
            if (len >= PATTERN_LENGTH) {
                return true;
            }
        }
        return false;
    }

    /** 相同Class */
    private static boolean sameClass(char a, char b) {
        boolean aDigit = a >= '0' && a <= '9';
        boolean bDigit = b >= '0' && b <= '9';
        boolean aLower = a >= 'a' && a <= 'z';
        boolean bLower = b >= 'b' && b <= 'z';
        return aDigit == bDigit || (aLower && bLower);
    }
}
