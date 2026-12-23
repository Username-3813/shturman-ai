package ru.shturmanai.integration.catalog;

import ru.shturmanai.exception.ExternalServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.data.Offset.offset;

class DgisCatalogClientTest {

    private DgisCatalogClient client;

    @BeforeEach
    void setUp() {
        client = new DgisCatalogClient(JsonMapper.builder().build(), "test-key", 12, 6, 50000, 3, 5, org.mockito.Mockito.mock(ru.shturmanai.service.provider.ProviderCallGate.class));
    }

    @Test
    @DisplayName("парсит место: point {lat,lon}, рейтинг, отзывы, рубрики, фото-объекты")
    void parsePlaceWithObjectPoint() {
        String body = """
                {
                  "meta": {"code": 200},
                  "result": {
                    "items": [
                      {
                        "id": "70000001029535674",
                        "name": "Казанский кремль",
                        "address_name": "ул. Кремлёвская, 1",
                        "type": "sight",
                        "rating": 4.7,
                        "reviews_count": 12543,
                        "point": {"lat": 55.796289, "lon": 49.108795},
                        "rubrics": [
                          {"alias": "muzei", "name": "Музеи"},
                          {"alias": "dostoprimechatelnosti", "name": "Достопримечательности"}
                        ],
                        "photos": [
                          {"is_main": true, "main_photo_url": "https://photo.example/1.jpg"},
                          {"main_photo_url": "https://photo.example/2.jpg"}
                        ]
                      }
                    ],
                    "total": 1
                  }
                }""";
        List<CatalogPlace> places = client.parseForTest(body);
        assertThat(places).hasSize(1);
        CatalogPlace place = places.get(0);
        assertThat(place.externalId()).isEqualTo("70000001029535674");
        assertThat(place.name()).isEqualTo("Казанский кремль");
        assertThat(place.address()).isEqualTo("ул. Кремлёвская, 1");
        assertThat(place.type()).isEqualTo("sight");
        assertThat(place.rating()).isEqualByComparingTo("4.7");
        assertThat(place.reviewsCount()).isEqualTo(12543);
        assertThat(place.latitude().doubleValue()).isEqualTo(55.796289, offset(1e-6));
        assertThat(place.longitude().doubleValue()).isEqualTo(49.108795, offset(1e-6));
        assertThat(place.rubrics()).containsExactly("Музеи", "Достопримечательности");
        assertThat(place.photos()).containsExactly("https://photo.example/1.jpg", "https://photo.example/2.jpg");
    }

    @Test
    void parsesOpeningHoursAndSpecialDatesFromProviderItem() {
        var place = client.parseForTest("""
                {"result":{"items":[{"id":"test","name":"Музей","type":"branch",
                "point":{"lat":55.79,"lon":49.10},
                "schedule":{"Mon":{"working_hours":[{"from":"10:00","to":"18:00"}]}},
                "schedule_special":[{"date":"2027-05-10","working_hours":[{"from":null,"to":null}]}]
                }]}}
                """).getFirst();
        assertThat(place.openingHours()).isNotNull();
        assertThat(CatalogOpeningHours.earliest(place.openingHours(), java.time.LocalDate.of(2027,5,10),
                540, 90, 1200)).isEqualTo(-1);
        assertThat(CatalogOpeningHours.earliest(place.openingHours(), java.time.LocalDate.of(2027,5,17),
                540, 90, 1200)).isEqualTo(600);
    }

    @Test
    @DisplayName("толерантно: point массивом [долгота, широта] и фото строками")
    void parsesLegacyArrayPointAndStringPhotos() {
        String body = """
                {
                  "result": {
                    "items": [
                      {
                        "name": "Кофейня",
                        "point": [49.12, 55.79],
                        "photos": ["https://photo.example/a.jpg", "https://photo.example/b.jpg"]
                      }
                    ],
                    "total": 1
                  }
                }""";
        List<CatalogPlace> places = client.parseForTest(body);
        assertThat(places).hasSize(1);
        CatalogPlace place = places.get(0);
        assertThat(place.latitude().doubleValue()).isEqualTo(55.79, offset(1e-6));
        assertThat(place.longitude().doubleValue()).isEqualTo(49.12, offset(1e-6));
        assertThat(place.photos()).containsExactly("https://photo.example/a.jpg", "https://photo.example/b.jpg");
        assertThat(place.rating()).isNull();
        assertThat(place.reviewsCount()).isNull();
        assertThat(place.rubrics()).isEmpty();
    }

    @Test
    @DisplayName("объект без координат пропускается")
    void skipsItemsWithoutPoint() {
        String body = """
                {
                  "result": {
                    "items": [
                      {"name": "Без координат"},
                      {"name": "С координатами", "point": {"lat": 55.0, "lon": 49.0}}
                    ],
                    "total": 2
                  }
                }""";
        List<CatalogPlace> places = client.parseForTest(body);
        assertThat(places).hasSize(1);
        assertThat(places.get(0).name()).isEqualTo("С координатами");
    }

    @Test
    @DisplayName("координаты вне диапазона пропускаются")
    void skipsItemsWithInvalidCoords() {
        String body = """
                {
                  "result": {
                    "items": [
                      {"name": "Плохая широта", "point": {"lat": 123.0, "lon": 49.0}}
                    ],
                    "total": 1
                  }
                }""";
        assertThat(client.parseForTest(body)).isEmpty();
    }

    @Test
    @DisplayName("meta.error invalidKey → ExternalServiceException про ключ")
    void invalidKeyError() {
        String body = """
                {"meta": {"error": {"type": "invalidKey", "message": "Key is invalid"}}}""";
        assertThatThrownBy(() -> client.parseForTest(body))
                .isInstanceOf(ExternalServiceException.class)
                .hasMessageContaining("ключ API");
    }

    @Test
    @DisplayName("meta.error другой тип → ExternalServiceException «временно недоступен»")
    void otherMetaError() {
        String body = """
                {"meta": {"error": {"type": "badParam", "message": "Param is invalid"}}}""";
        assertThatThrownBy(() -> client.parseForTest(body))
                .isInstanceOf(ExternalServiceException.class)
                .hasMessageContaining("временно недоступен");
    }

    @Test
    @DisplayName("пустой результат → пустой список")
    void emptyResult() {
        String body = """
                {"result": {"items": [], "total": 0}}""";
        assertThat(client.parseForTest(body)).isEmpty();
    }

    @Test
    @DisplayName("сломанный JSON → ExternalServiceException")
    void brokenJson() {
        assertThatThrownBy(() -> client.parseForTest("not json at all"))
                .isInstanceOf(ExternalServiceException.class);
    }

    @Test
    @DisplayName("фото с посторонними полями и без http — отбрасываются")
    void photosWithForeignFieldsSkipped() {
        String body = """
                {
                  "result": {
                    "items": [
                      {
                        "name": "Место",
                        "point": {"lat": 55.0, "lon": 49.0},
                        "photos": [
                          {"main_photo_url": "https://p/ok.jpg"},
                          {"unknown_field": "https://p/skip.jpg"},
                          {"url": "javascript:alert(1)"},
                          {"href": "https://p/href.jpg"}
                        ]
                      }
                    ],
                    "total": 1
                  }
                }""";
        List<CatalogPlace> places = client.parseForTest(body);
        assertThat(places.get(0).photos()).containsExactly("https://p/ok.jpg", "https://p/href.jpg");
    }

    @Test
    @DisplayName("фото нескольких объектов объединяются и дедуплицируются")
    void photosMergesAndDedups() {
        String body = """
                {
                  "result": {
                    "items": [
                      {"name": "A", "point": {"lat": 55.0, "lon": 49.0},
                       "photos": [{"main_photo_url": "https://p/1.jpg"}, {"main_photo_url": "https://p/2.jpg"}]},
                      {"name": "B", "point": {"lat": 55.1, "lon": 49.1},
                       "photos": [{"main_photo_url": "https://p/1.jpg"}, {"main_photo_url": "https://p/3.jpg"}]}
                    ],
                    "total": 2
                  }
                }""";
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        for (CatalogPlace place : client.parseForTest(body)) {
            urls.addAll(place.photos());
        }
        assertThat(urls).containsExactly("https://p/1.jpg", "https://p/2.jpg", "https://p/3.jpg");
    }
}
