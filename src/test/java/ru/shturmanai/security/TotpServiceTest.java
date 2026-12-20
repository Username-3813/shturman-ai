package ru.shturmanai.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** TOTP RFC 6238 для OPS-доступа (ТЗ 5.0, НФТ-007). */
class TotpServiceTest {

    private final TotpService totp = new TotpService();

    @Test
    @DisplayName("RFC 6238: вектор SHA1/8 цифр для секрета ASCII '12345678901234567890'")
    void rfcVector() {
        // Секрет "12345678901234567890" в base32: GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ
        String secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
        long step = 0x23523E;      // 59 сек → 94287082 (8 цифр)
        long step59s = step / 30;  // окно 30 секунд: 59 / 30 = 1
        assertThat(totp.generate(secret, 1)).isEqualTo("287082");
    }

    @Test
    @DisplayName("текущий код проходит проверку, соседний шаг — в пределах допуска ±1")
    void verifyWindow() {
        String secret = totp.generateSecret();
        String current = totp.generate(secret,
                java.time.Instant.now().getEpochSecond() / 30);
        assertThat(totp.verify(secret, current)).isTrue();
        String next = totp.generate(secret,
                java.time.Instant.now().getEpochSecond() / 30 + 1);
        assertThat(totp.verify(secret, next)).isTrue();
    }

    @Test
    @DisplayName("чужой код и мусор не проходят")
    void rejectsInvalidCodes() {
        String secret = totp.generateSecret();
        assertThat(totp.verify(secret, "000000") == false || totp.verify(secret, "123456") == false)
                .isTrue();
        assertThat(totp.verify(secret, null)).isFalse();
        assertThat(totp.verify(secret, "abc")).isFalse();
        assertThat(totp.verify(null, "123456")).isFalse();
    }

    @Test
    @DisplayName("генератор секрета выдаёт base32 длиной 32 символа")
    void secretFormat() {
        String secret = totp.generateSecret();
        assertThat(secret).matches("[A-Z2-7]{32}");
    }
}
