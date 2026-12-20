package ru.shturmanai.security;

import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;

/**
 * Одноразовые пароли по времени RFC 6238 для OPS-доступа (ТЗ 5.0, НФТ-007):
 * отдельная аутентификация, обязательный TOTP и allowlist IP.
 * Секрет хранится base32; окно 30 секунд с допуском ±1 шаг.
 */
@Service
public class TotpService {

    private static final int TIME_STEP_SECONDS = 30;
    private static final int CODE_DIGITS = 6;
    private static final int ALLOWED_DRIFT_STEPS = 1;

    /** Проверяет код для base32-секрета с допуском ±1 шаг (30 с). */
    public boolean verify(String base32Secret, String code) {
        if (base32Secret == null || base32Secret.isBlank()
                || code == null || !code.matches("\\d{" + CODE_DIGITS + "}")) {
            return false;
        }
        long currentStep = Instant.now().getEpochSecond() / TIME_STEP_SECONDS;
        for (int drift = -ALLOWED_DRIFT_STEPS; drift <= ALLOWED_DRIFT_STEPS; drift++) {
            String expected = generate(base32Secret, currentStep + drift);
            if (constantTimeEquals(expected, code)) {
                return true;
            }
        }
        return false;
    }

    /** Генерирует код для указанного шага времени. */
    public String generate(String base32Secret, long step) {
        byte[] key = decodeBase32(base32Secret);
        ByteBuffer buffer = ByteBuffer.allocate(8);
        buffer.putLong(step);
        Mac mac;
        try {
            mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HmacSHA1 недоступен", e);
        }
        byte[] hash = mac.doFinal(buffer.array());
        int offset = hash[hash.length - 1] & 0x0F;
        int binary = ((hash[offset] & 0x7F) << 24)
                | ((hash[offset + 1] & 0xFF) << 16)
                | ((hash[offset + 2] & 0xFF) << 8)
                | (hash[offset + 3] & 0xFF);
        int otp = binary % (int) Math.pow(10, CODE_DIGITS);
        return String.format("%0" + CODE_DIGITS + "d", otp);
    }

    /** Генерирует случайный base32-секрет для выдачи OPS-аккаунту. */
    public String generateSecret() {
        byte[] bytes = new byte[20];
        new java.security.SecureRandom().nextBytes(bytes);
        return encodeBase32(bytes);
    }

    /** Строит ссылку для приложения-аутентификатора (otpauth://). */
    public String otpauthUri(String secret, String account) {
        return "otpauth://totp/ShturmanAI-OPS:" + account
                + "?secret=" + secret + "&issuer=ShturmanAI&algorithm=SHA1&digits=" + CODE_DIGITS
                + "&period=" + TIME_STEP_SECONDS;
    }

    private static String encodeBase32(byte[] data) {
        final String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        StringBuilder result = new StringBuilder();
        int buffer = 0;
        int bits = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xFF);
            bits += 8;
            while (bits >= 5) {
                result.append(alphabet.charAt((buffer >>> (bits - 5)) & 0x1F));
                bits -= 5;
            }
        }
        if (bits > 0) {
            result.append(alphabet.charAt((buffer << (5 - bits)) & 0x1F));
        }
        return result.toString();
    }

    private static byte[] decodeBase32(String value) {
        final String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        String clean = value.trim().toUpperCase(java.util.Locale.ROOT).replace("=", "");
        int buffer = 0;
        int bits = 0;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (char c : clean.toCharArray()) {
            int idx = alphabet.indexOf(c);
            if (idx < 0) {
                throw new IllegalArgumentException("Секрет TOTP должен быть в base32");
            }
            buffer = (buffer << 5) | idx;
            bits += 5;
            if (bits >= 8) {
                out.write((buffer >>> (bits - 8)) & 0xFF);
                bits -= 8;
            }
        }
        return out.toByteArray();
    }

    private static boolean constantTimeEquals(String a, String b) {
        return java.security.MessageDigest.isEqual(
                a.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                b.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
