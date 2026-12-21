package ru.shturmanai.integration.geocoding;

import ru.shturmanai.exception.BusinessRuleException;
import ru.shturmanai.exception.ExternalServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DgisGeocodingClientTest {

    private DgisGeocodingClient client;

    @BeforeEach
    void setUp() {
        client = new DgisGeocodingClient(JsonMapper.builder().build(), "test-key", 3, 5, org.mockito.Mockito.mock(ru.shturmanai.service.provider.ProviderCallGate.class));
    }

    @Test
    @DisplayName("парсит город: region_type=city → координаты и таймзона")
    void parseCity() {
        String body = """
                {
                  "meta": {"code": 200},
                  "result": {
                    "items": [
                      {
                        "type": "adm_div",
                        "region_type": "city",
                        "name": "Москва",
                        "full_name": "Москва, Россия",
                        "point": [37.617698, 55.755864]
                      }
                    ],
                    "total": 1
                  }
                }""";
        GeocodeResult result = client.parseCityForTest(body, "Москва");
        assertThat(result.city()).isEqualTo("Москва");
        assertThat(result.latitude().intValue()).isEqualTo(55);
        assertThat(result.longitude().intValue()).isEqualTo(37);
        assertThat(result.timezone()).isEqualTo("Europe/Moscow");
    }

    @Test
    @DisplayName("предпочитает город, а не регион: region_type идёт первым")
    void prefersCityOverProvince() {
        String body = """
                {
                  "result": {
                    "items": [
                      {
                        "type": "adm_div",
                        "region_type": "province",
                        "name": "Московская область",
                        "full_name": "Московская область, Россия",
                        "point": [37.9, 55.8]
                      },
                      {
                        "type": "adm_div",
                        "region_type": "city",
                        "name": "Москва",
                        "full_name": "Москва, Россия",
                        "point": [37.617698, 55.755864]
                      }
                    ],
                    "total": 2
                  }
                }""";
        GeocodeResult result = client.parseCityForTest(body, "Москва");
        assertThat(result.city()).isEqualTo("Москва");
    }

    @Test
    @DisplayName("негородской объект используется как fallback")
    void nonCityFallback() {
        String body = """
                {
                  "result": {
                    "items": [
                      {
                        "type": "hydro",
                        "name": "Озеро Байкал",
                        "full_name": "Озеро Байкал, Россия",
                        "point": [108.2, 53.5]
                      }
                    ],
                    "total": 1
                  }
                }""";
        GeocodeResult result = client.parseCityForTest(body, "Байкал");
        assertThat(result.city()).isEqualTo("Озеро Байкал");
    }

    @Test
    @DisplayName("иностранный город → «Город не найден в России»")
    void foreignCityRejected() {
        String body = """
                {
                  "result": {
                    "items": [
                      {
                        "type": "adm_div",
                        "region_type": "city",
                        "name": "Алматы",
                        "full_name": "Алматы, Казахстан",
                        "point": [76.9, 43.2]
                      }
                    ],
                    "total": 1
                  }
                }""";
        assertThatThrownBy(() -> client.parseCityForTest(body, "Алматы"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("в России");
    }

    @Test
    @DisplayName("пустой результат → «Город не найден»")
    void emptyResult() {
        String body = """
                {"result": {"items": [], "total": 0}}""";
        assertThatThrownBy(() -> client.parseCityForTest(body, "Несуществбург"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("не найден");
    }

    @Test
    @DisplayName("meta.error invalidKey → ExternalServiceException про ключ")
    void invalidKeyError() {
        String body = """
                {
                  "meta": {"error": {"type": "invalidKey", "message": "Key is invalid"}},
                  "result": null
                }""";
        assertThatThrownBy(() -> client.parseCityForTest(body, "Москва"))
                .isInstanceOf(ExternalServiceException.class)
                .hasMessageContaining("ключ API");
    }

    @Test
    @DisplayName("парсит адрес (здание): точка в порядке [долгота, широта]")
    void parseAddress() {
        String body = """
                {
                  "result": {
                    "items": [
                      {
                        "type": "building",
                        "name": "Эрмитаж",
                        "full_address_name": "Дворцовая площадь, 2, Санкт-Петербург, Россия",
                        "point": [30.315868, 59.939098]
                      }
                    ],
                    "total": 1
                  }
                }""";
        GeocodeResult result = client.parseAddressForTest(body, "Эрмитаж");
        assertThat(result).isNotNull();
        assertThat(result.city()).isEqualTo("Эрмитаж");
        assertThat(result.latitude().intValue()).isEqualTo(59);
        assertThat(result.longitude().intValue()).isEqualTo(30);
    }

    @Test
    @DisplayName("адрес без точки → null")
    void addressWithoutPoint() {
        String body = """
                {
                  "result": {
                    "items": [{"type": "street", "name": "Тверская улица"}],
                    "total": 1
                  }
                }""";
        assertThat(client.parseAddressForTest(body, "Тверская улица")).isNull();
    }

    @Test
    @DisplayName("актуальный формат API: point объектом {lat, lon} — город")
    void parseCityWithObjectPoint() {
        String body = """
                {
                  "meta": {"code": 200},
                  "result": {
                    "items": [
                      {
                        "type": "adm_div",
                        "region_type": "city",
                        "name": "Москва",
                        "full_name": "Москва, Россия",
                        "point": {"lat": 55.755864, "lon": 37.617698}
                      }
                    ],
                    "total": 1
                  }
                }""";
        GeocodeResult result = client.parseCityForTest(body, "Москва");
        assertThat(result.city()).isEqualTo("Москва");
        assertThat(result.latitude().intValue()).isEqualTo(55);
        assertThat(result.longitude().intValue()).isEqualTo(37);
        assertThat(result.timezone()).isEqualTo("Europe/Moscow");
    }

    @Test
    @DisplayName("актуальный формат API: point объектом {lat, lon} — адрес здания")
    void parseAddressWithObjectPoint() {
        String body = """
                {
                  "result": {
                    "items": [
                      {
                        "type": "building",
                        "name": "улица Каретный Ряд, 3 ст1",
                        "full_address_name": "Москва, улица Каретный Ряд, 3 ст1",
                        "point": {"lat": 55.770784, "lon": 37.609256}
                      }
                    ],
                    "total": 1
                  }
                }""";
        GeocodeResult result = client.parseAddressForTest(body, "Каретный Ряд");
        assertThat(result).isNotNull();
        assertThat(result.latitude().intValue()).isEqualTo(55);
        assertThat(result.longitude().intValue()).isEqualTo(37);
    }

    @Test
    @DisplayName("point с неполными координатами → null")
    void objectPointWithMissingField() {
        String body = """
                {
                  "result": {
                    "items": [
                      {"type": "building", "name": "Дом без долготы", "point": {"lat": 55.77}}
                    ],
                    "total": 1
                  }
                }""";
        assertThat(client.parseAddressForTest(body, "Дом")).isNull();
    }
}
