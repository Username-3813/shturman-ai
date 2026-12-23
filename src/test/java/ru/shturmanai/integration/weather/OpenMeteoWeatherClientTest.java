package ru.shturmanai.integration.weather;

import ru.shturmanai.exception.ExternalServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenMeteoWeatherClientTest {

    private OpenMeteoWeatherClient client;

    @BeforeEach
    void setUp() {
        client = new OpenMeteoWeatherClient(JsonMapper.builder().build(), 3, 5, org.mockito.Mockito.mock(ru.shturmanai.service.provider.ProviderCallGate.class));
    }

    @Test
    @DisplayName("парсит daily-массив Open-Meteo в DayForecast")
    void parseForecast() {
        String body = """
                {
                  "latitude": 55.75,
                  "longitude": 37.61,
                  "timezone": "Europe/Moscow",
                  "daily": {
                    "time": ["2026-07-10", "2026-07-11", "2026-07-12"],
                    "temperature_2m_max": [28.3, 25.1, 19.9],
                    "temperature_2m_min": [17.2, 15.0, 12.4],
                    "precipitation_sum": [0.0, 4.5, null],
                    "precipitation_probability_max": [10, 80, null],
                    "wind_speed_10m_max": [11.3, 25.6, 8.1],
                    "weather_code": [0, 61, null]
                  }
                }""";
        WeatherForecast forecast = client.parse(body,
                LocalDate.of(2026, 7, 10), LocalDate.of(2026, 7, 12));

        assertThat(forecast.city()).isEqualTo("Open-Meteo");
        assertThat(forecast.days()).hasSize(3);

        WeatherForecast.DayForecast clear = forecast.days().get(0);
        assertThat(clear.date()).isEqualTo(LocalDate.of(2026, 7, 10));
        assertThat(clear.temperatureMin()).isEqualTo(new BigDecimal("17.2"));
        assertThat(clear.temperatureMax()).isEqualTo(new BigDecimal("28.3"));
        assertThat(clear.precipitationMm()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(clear.precipitationProb()).isEqualTo(10);
        assertThat(clear.windSpeedMax()).isEqualTo(new BigDecimal("11.3"));
        assertThat(clear.weatherCode()).isEqualTo(0);
        assertThat(clear.description()).isEqualTo("Ясно");

        WeatherForecast.DayForecast rain = forecast.days().get(1);
        assertThat(rain.description()).isEqualTo("Небольшой дождь");
        assertThat(rain.precipitationMm()).isEqualByComparingTo(new BigDecimal("4.5"));

        WeatherForecast.DayForecast unknown = forecast.days().get(2);
        assertThat(unknown.temperatureMax()).isEqualTo(new BigDecimal("19.9"));
        assertThat(unknown.precipitationProb()).isNull();
        assertThat(unknown.weatherCode()).isNull();
    }

    @Test
    @DisplayName("описание для неизвестного кода — безопасный fallback")
    void unknownCodeDescription() {
        String body = """
                {
                  "daily": {
                    "time": ["2026-07-10"],
                    "temperature_2m_max": [20.0],
                    "temperature_2m_min": [10.0],
                    "precipitation_sum": [0],
                    "precipitation_probability_max": [0],
                    "wind_speed_10m_max": [5],
                    "weather_code": [123]
                  }
                }""";
        WeatherForecast forecast = client.parse(body,
                LocalDate.of(2026, 7, 10), LocalDate.of(2026, 7, 10));
        assertThat(forecast.days().get(0).description()).isEqualTo("Переменная облачность");
    }

    @Test
    @DisplayName("ошибка сервиса (error:true) → ExternalServiceException")
    void errorResponse() {
        String body = """
                {"error": true, "reason": "Out of range"}""";
        assertThatThrownBy(() -> client.parse(body, LocalDate.now(), LocalDate.now().plusDays(1)))
                .isInstanceOf(ExternalServiceException.class);
    }

    @Test
    @DisplayName("пустой daily → прогноз без дней")
    void emptyDaily() {
        WeatherForecast forecast = client.parse(
                """
                {"daily": {"time": []}}""",
                LocalDate.now(), LocalDate.now().plusDays(2));
        assertThat(forecast.days()).isEmpty();
    }

    @Test
    @DisplayName("даты вне диапазона отсекаются")
    void filtersDatesOutsideRange() {
        String body = """
                {
                  "daily": {
                    "time": ["2026-07-09", "2026-07-10", "2026-07-13"],
                    "temperature_2m_max": [20.0, 21.0, 22.0],
                    "temperature_2m_min": [10.0, 11.0, 12.0],
                    "precipitation_sum": [0, 0, 0],
                    "precipitation_probability_max": [0, 0, 0],
                    "wind_speed_10m_max": [5, 5, 5],
                    "weather_code": [0, 0, 0]
                  }
                }""";
        WeatherForecast forecast = client.parse(body,
                LocalDate.of(2026, 7, 10), LocalDate.of(2026, 7, 11));
        List<WeatherForecast.DayForecast> days = forecast.days();
        assertThat(days).hasSize(1);
        assertThat(days.get(0).date()).isEqualTo(LocalDate.of(2026, 7, 10));
    }
    @Test
    void parsesHourlyWithExplicitLocalTimezoneAndMissingValues() {
        WeatherForecast forecast = client.parse("""
                {"timezone":"Europe/Moscow","hourly":{
                    "time":["2027-05-10T10:00","2027-05-10T11:00","2027-05-11T00:00"],
                    "temperature_2m":[18,19,20],"precipitation":[0,3,1],
                    "precipitation_probability":[null,90,50],"wind_speed_10m":[12,42,10],
                    "weather_code":[0,95,1]}}
                """,LocalDate.of(2027,5,10),LocalDate.of(2027,5,10));
        assertThat(forecast.timezone()).isEqualTo("Europe/Moscow");
        assertThat(forecast.hours()).hasSize(2);
        assertThat(forecast.hours().getFirst().precipitationProb()).isNull();
        assertThat(forecast.hours().getLast().time()).isEqualTo(java.time.LocalDateTime.of(2027,5,10,11,0));
        assertThat(forecast.hours().getLast().weatherCode()).isEqualTo(95);
        assertThat(forecast.hours().getLast().precipitation()).isEqualByComparingTo(new BigDecimal("3"));
    }

    @Test
    void ambiguousLocalHourIsNotUsed() {
        WeatherForecast forecast=client.parse("""
                {"timezone":"Europe/Moscow","hourly":{"time":["2027-05-10T10:00","2027-05-10T10:00"]}}
                """,LocalDate.of(2027,5,10),LocalDate.of(2027,5,10));
        assertThat(forecast.hours()).isEmpty();
    }

}
