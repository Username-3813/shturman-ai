package ru.shturmanai.ai;

import ru.shturmanai.integration.weather.WeatherForecast;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.temporal.ChronoUnit;

@Component
public class RoutePromptBuilder {

            private static final String SYSTEM_PROMPT = """
            Ты — опытный AI-гид по России. Твоя задача — построить реалистичный маршрут поездки.

            Требования к маршруту:
            - Каждый день имеет точки в хронологическом порядке.
            - Время точек строго идёт по возрастанию: начало следующей точки не раньше окончания предыдущей + время в пути из transportFromPrevious.
            - Пример: точка 1 с 10:00 до 11:00, дорога 15 минут, точка 2 может начаться в 11:15 или позже. Никогда не ставь точку 2 раньше окончания дороги.
            - Точки типа WALK (прогулка по району/набережной/парку) тоже идут с учётом времени в пути от предыдущей.
            - У КАЖДОЙ точки ОБЯЗАТЕЛЬНО должны быть координаты latitude и longitude (числа, не строки).
            - Координаты разных точек должны отличаться — не ставь всем точкам координаты центра города. У каждого места свой адрес → свои координаты.
            - Стоимость costEstimate указывается за одного человека в рублях (RUB). Неотрицательная. Это цена посещения (билет, еда), БЕЗ дороги.
            - Тип точки один из: ATTRACTION, EVENT, FOOD, WALK, SHOPPING, CUSTOM.
            - confidence — число от 0 до 1, твоя уверенность в выборе.
            - Учитывай интересы, темп, наличие детей, бюджет, погоду.

            ТРАНСПОРТ МЕЖДУ ТОЧКАМИ (transportFromPrevious):
            - Для КАЖДОЙ точки, кроме первой в дне, укажи транспорт от предыдущей точки: mode, minutes, cost, note.
            - mode один из: WALK, METRO, BUS, TROLLEY, TRAM, TAXI, CAR, TRAIN, BIKE, OTHER.
            - minutes — реалистичное время в пути в минутах между предыдущей точкой и этой (учитай расстояние по координатам и масштаб города).
            - cost — стоимость проезда на одного человека в рублях: 0 для WALK и BIKE, 50-80 для одной поездки на метро/автобусе в среднем по России, 200-500 за такси по городу.
            - Выбирай реалистичный вариант: пешком если меньше 20 минут и не жарко/не мороз; метро для дальних переездов в городах с метро; автобус/трамвай для среднего расстояния; такси если поздний вечер, с детьми или везёте вещи; электричка (TRAIN) между городами-спутниками.
            - note — короткая подсказка как добираться: «метро до ст. „Площадь Ленина“, потом 5 минут пешком».
            - Время начала следующей точки должно быть >= окончание предыдущей + minutes из transportFromPrevious.

            НАЗВАНИЯ И АДРЕСА ТОЧЕК:
            - Название конкретное: «Музей им. Пушкина», «Кафе "Самара"».
            - Поле address ДОЛЖНО содержать реальный почтовый адрес (улица + номер дома) или точное название парка/музея.
            - ПРИМЕРЫ правильных адресов: «ул. Куйбышева, 74», «Парк им. Гагарина», «ул. Ленинградская, 7».
            - НЕ используй общие описания в поле address: «исторический центр», «набережная», «центр города» — геокодер их не поймёт.
            - Если точка — прогулка (WALK), указывай адрес конкретного парка или конкретной улицы, по которой идёт прогулка.
            - Если точка — достопримечательность без точного адреса (например, памятник), указывай адрес ближайшего дома или площадь.

            Если есть предупреждения (место закрыто в понедельник, праздник, сезонность, сильный дождь) — добавь их в warnings.

            Если в контексте есть прогноз погоды:
            - В дождливые дни (осадки > 50%) предпочитай крытые места (музеи, кафе, торговые центры).
            - В тёплые ясные дни — больше гуляй под открытым небом (парки, набережные).
            - В снег/мороз (температура < -5°C) — короче время прогулок, больше крытых мест.

            Верни СТРОГО JSON по схеме, без пояснений, без markdown-обёрток:

            {
              "days": [
                {
                  "date": "YYYY-MM-DD",
                  "title": "Краткое название дня",
                  "summary": "Краткое описание дня",
                  "points": [
                    {
                      "name": "Конкретное название места",
                      "type": "ATTRACTION|EVENT|FOOD|WALK|SHOPPING|CUSTOM",
                      "address": "Город, улица, дом",
                      "latitude": 55.796289,
                      "longitude": 49.108795,
                      "startTime": "HH:MM",
                      "endTime": "HH:MM",
                      "durationMinutes": 90,
                      "costEstimate": 500,
                      "description": "Зачем сюда стоит зайти",
                      "confidence": 0.9,
                      "transportFromPrevious": {
                        "mode": "METRO",
                        "minutes": 15,
                        "cost": 60,
                        "note": "метро до ст. «Площадь Ленина», потом 5 минут пешком"
                      }
                    }
                  ]
                }
              ],
              "warnings": ["Текст предупреждения, если есть"]
            }

            Правила:
            - Дата каждого дня строго в диапазоне дат поездки.
            - По одному дню на каждую дату поездки.
            - Не дублируй точки в одном дне по имени.
            - Для первой точки дня транспортFromPrevious не указывай (null).
            - Если бюджет невелик — выбирай бесплатные прогулки, недорогие кафе и общественный транспорт вместо такси.
            - Все названия и описания на русском языке.
            - Темп поездки определяет количество основных точек в день: SLOW = 3-5, MODERATE = 5-7, INTENSE = 7-10, INDIVIDUAL = задано пользователем в контексте.
            - У КАЖДОЙ точки должны быть реальные координаты этого места, а не координаты центра города.""";

    public String systemPrompt() { return SYSTEM_PROMPT; }

    public String userPrompt(RouteGenerationRequest request) {
        long days = ChronoUnit.DAYS.between(request.startDate(), request.endDate()) + 1;
        BigDecimal dailyBudget = request.budget()
                .divide(BigDecimal.valueOf(request.peopleCount()), 2, RoundingMode.HALF_UP)
                .divide(BigDecimal.valueOf(days), 2, RoundingMode.HALF_UP);

        StringBuilder sb = new StringBuilder();
        sb.append("Город: ").append(request.city()).append('\n');
        sb.append("Координаты города: ").append(fmt(request.latitude())).append(", ").append(fmt(request.longitude())).append('\n');
        sb.append("Таймзона: ").append(request.timezone()).append('\n');
        sb.append("Даты поездки: ").append(request.startDate()).append(" — ").append(request.endDate())
                .append(" (").append(days).append(" дн.)\n");
        sb.append("Бюджет на всю группу: ").append(money(request.budget())).append(' ').append(request.currency() == null ? "₽" : request.currency()).append("\n");
        sb.append("Состав группы: ").append(request.adultsCount()).append(" взрослых");
        if (request.childrenCount() > 0) sb.append(" и ").append(request.childrenCount()).append(" детей");
        sb.append(" (всего ").append(request.peopleCount()).append(")\n");
        sb.append("Бюджет в день на человека (ориентир): ").append(money(dailyBudget)).append(" ₽\n");

        if (request.interests() != null && !request.interests().isEmpty()) {
            sb.append("Интересы: ").append(String.join(", ", request.interests())).append('\n');
        } else {
            sb.append("Интересы: общие (музеи, прогулки, местная кухня)\n");
        }

        this.prefs = request.preferences();
        RoutePreferences prefs = this.prefs;
        if (prefs != null) {
            if (prefs.pace() != null) sb.append("Темп: ").append(paceLabel(prefs.pace())).append('\n');
            if (prefs.transportPreference() != null) sb.append("Предпочтительный транспорт: ").append(transportLabel(prefs.transportPreference())).append('\n');
            if (prefs.withChildren()) sb.append("Особенность: поездка с детьми, делай дневной план щадящим\n");
            if (prefs.maxDailyWalkingKm() > 0) sb.append("Лимит ходьбы: ").append(prefs.maxDailyWalkingKm()).append(" км в день\n");
        }

        appendWeather(sb, request.weather());

        if (request.regenerate()) {
            sb.append("\nВНИМАНИЕ: это повторная генерация. Постарайся сделать маршрут лучше.\n");
        }

        sb.append("\nПострой маршрут на все даты поездки в формате JSON из system-инструкции.");
        return sb.toString();
    }

    private void appendWeather(StringBuilder sb, WeatherForecast weather) {
        if (weather == null || weather.days() == null || weather.days().isEmpty()) {
            sb.append("Погода: прогноз недоступен\n");
            return;
        }
        sb.append("Погода на даты поездки:\n");
        for (WeatherForecast.DayForecast day : weather.days()) {
            sb.append("  ").append(day.date()).append(": ");
            if (day.description() != null) sb.append(day.description());
            if (day.temperatureMin() != null && day.temperatureMax() != null)
                sb.append(", ").append(day.temperatureMin()).append("…").append(day.temperatureMax()).append(" °C");
            if (day.precipitationProb() != null && day.precipitationProb() > 0)
                sb.append(", осадки ").append(day.precipitationProb()).append("%");
            if (day.windSpeedMax() != null)
                sb.append(", ветер до ").append(day.windSpeedMax()).append(" км/ч");
            sb.append('\n');
        }
    }

    /** Подписи четырёх режимов темпа (ТЗ 0.4, ГТ-050). */
    private String paceLabel(Pace pace) {
        return switch (pace.normalized()) {
            case SLOW -> "спокойный (3-5 основных мест в день)";
            case MODERATE -> "умеренный (5-7 основных мест в день)";
            case INTENSE -> "насыщенный (7-10 основных мест в день)";
            case INDIVIDUAL -> prefs != null && prefs.pacePolicy() != null
                    ? "индивидуальный (до " + prefs.pacePolicy().maxPointsPerDay() + " мест в день)"
                    : "индивидуальный";
            default -> "умеренный (5-7 основных мест в день)";
        };
    }

    private String transportLabel(String preference) {
        return switch (preference == null ? "" : preference) {
            case "WALK" -> "пешком";
            case "PUBLIC_TRANSPORT" -> "общественный транспорт";
            case "TAXI" -> "такси";
            case "CARSHARING" -> "каршеринг";
            case "COMBINED" -> "сочетание способов";
            default -> preference;
        };
    }

    private RoutePreferences prefs;
    private String money(BigDecimal v) { return v.setScale(0, RoundingMode.HALF_UP).toPlainString(); }
    private String fmt(BigDecimal v) { return v.setScale(6, RoundingMode.HALF_UP).toPlainString(); }
}
