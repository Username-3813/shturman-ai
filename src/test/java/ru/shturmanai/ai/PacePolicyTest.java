package ru.shturmanai.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Проверки четырёх режимов темпа (ТЗ 5.0, 0.4, ГТ-050, V5-04). */
class PacePolicyTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    @DisplayName("базовые профили ГТ-050: 5/20/30, 7/10/45, 10/5/60")
    void baseProfiles() {
        assertThat(PacePolicy.of(Pace.SLOW, null, jsonMapper))
                .isEqualTo(new PacePolicy(5, 20, 30));
        assertThat(PacePolicy.of(Pace.MODERATE, null, jsonMapper))
                .isEqualTo(new PacePolicy(7, 10, 45));
        assertThat(PacePolicy.of(Pace.INTENSE, null, jsonMapper))
                .isEqualTo(new PacePolicy(10, 5, 60));
    }

    @Test
    @DisplayName("устаревшие значения ТЗ 4.x нормализуются: NORMAL → MODERATE, FAST → INTENSE")
    void legacyNormalization() {
        assertThat(Pace.NORMAL.normalized()).isEqualTo(Pace.MODERATE);
        assertThat(Pace.FAST.normalized()).isEqualTo(Pace.INTENSE);
        assertThat(PacePolicy.of(Pace.NORMAL, null, jsonMapper).maxPointsPerDay()).isEqualTo(7);
        assertThat(PacePolicy.of(Pace.FAST, null, jsonMapper).maxPointsPerDay()).isEqualTo(10);
    }

    @Test
    @DisplayName("индивидуальный темп берёт значения поездки в пределах профиля (V5-04)")
    void individualSettings() {
        String settings = new PacePolicy.IndividualSettings(4, 15, 50).toJson(jsonMapper);
        PacePolicy policy = PacePolicy.of(Pace.INDIVIDUAL, settings, jsonMapper);
        assertThat(policy.maxPointsPerDay()).isEqualTo(4);
        assertThat(policy.bufferMinutes()).isEqualTo(15);
        assertThat(policy.maxTransferMinutes()).isEqualTo(50);
    }

    @Test
    @DisplayName("индивидуальный темп обрезается до доступного профиля 1..14")
    void individualClamped() {
        String settings = new PacePolicy.IndividualSettings(50, -10, 500).toJson(jsonMapper);
        PacePolicy policy = PacePolicy.of(Pace.INDIVIDUAL, settings, jsonMapper);
        assertThat(policy.maxPointsPerDay()).isEqualTo(14);
        assertThat(policy.bufferMinutes()).isEqualTo(0);
        assertThat(policy.maxTransferMinutes()).isEqualTo(120);
    }

    @Test
    @DisplayName("некорректные настройки индивидуального темпа заменяются умеренными")
    void brokenSettingsFallBack() {
        PacePolicy policy = PacePolicy.of(Pace.INDIVIDUAL, "не json", jsonMapper);
        assertThat(policy).isEqualTo(PacePolicy.MODERATE);
        assertThat(PacePolicy.of(Pace.INDIVIDUAL, null, jsonMapper)).isEqualTo(PacePolicy.MODERATE);
    }

    @Test
    @DisplayName("запись и чтение настроек индивидуального темпа симметричны")
    void settingsRoundTrip() {
        PacePolicy.IndividualSettings settings = new PacePolicy.IndividualSettings(10, 5, 60)
                .clamped();
        String json = settings.toJson(jsonMapper);
        PacePolicy.IndividualSettings parsed = PacePolicy.IndividualSettings.parse(json, jsonMapper);
        assertThat(parsed).isEqualTo(settings);
        assertThat(new PacePolicy.IndividualSettings(null, null, null).isEmpty()).isTrue();
    }
}
