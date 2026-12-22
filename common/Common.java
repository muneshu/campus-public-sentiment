package common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** 三个子系统共用的密码、时间和输入工具。 */
public final class Common {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private Common() {
    }

    public static long nowMs() {
        return System.currentTimeMillis();
    }

    public static String fmtTime(long milliseconds) {
        return Instant.ofEpochMilli(milliseconds)
                .atZone(ZoneId.systemDefault())
                .format(TIME_FORMATTER);
    }

    public static String toHex(byte[] data) {
        StringBuilder result = new StringBuilder(data.length * 2);
        for (byte value : data) {
            result.append(String.format("%02x", value & 0xff));
        }
        return result.toString();
    }

    public static byte[] fromHex(String text) {
        if (text.length() % 2 != 0) {
            throw new IllegalArgumentException("十六进制文本长度必须为偶数");
        }
        byte[] result = new byte[text.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(text.substring(i * 2, i * 2 + 2), 16);
        }
        return result;
    }

    /** 密码至少 8 位，且同时包含字母和数字。 */
    public static boolean passwordStrengthOk(String password) {
        if (password == null || password.length() < 8) {
            return false;
        }
        boolean hasLetter = false;
        boolean hasDigit = false;
        for (int i = 0; i < password.length(); i++) {
            hasLetter |= Character.isLetter(password.charAt(i));
            hasDigit |= Character.isDigit(password.charAt(i));
        }
        return hasLetter && hasDigit;
    }

    private static byte[] sha256(byte[] input, byte[] salt) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(input);
            digest.update(salt);
            return digest.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 Java 环境不支持 SHA-256", e);
        }
    }

    private static byte[] iteratedHash(String plain, byte[] salt, int iterations) {
        byte[] key = sha256(plain.getBytes(StandardCharsets.UTF_8), salt);
        for (int i = 1; i < iterations; i++) {
            key = sha256(key, salt);
        }
        return key;
    }

    /** 使用随机盐和 5000 次 SHA-256 迭代生成口令哈希，不保存明文密码。 */
    public static String hashPassword(String plain) {
        final int iterations = 5000;
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        byte[] hash = iteratedHash(plain, salt, iterations);
        return "pbkdf2$" + toHex(salt) + "$" + iterations + "$" + toHex(hash);
    }

    /** 使用 MessageDigest.isEqual 进行恒定时间比较。 */
    public static boolean verifyPassword(String plain, String stored) {
        try {
            String[] parts = stored.split("\\$", -1);
            if (parts.length != 4 || !"pbkdf2".equals(parts[0])) {
                return false;
            }
            byte[] salt = fromHex(parts[1]);
            int iterations = Integer.parseInt(parts[2]);
            byte[] expected = fromHex(parts[3]);
            byte[] actual = iteratedHash(plain, salt, iterations);
            return MessageDigest.isEqual(actual, expected);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
