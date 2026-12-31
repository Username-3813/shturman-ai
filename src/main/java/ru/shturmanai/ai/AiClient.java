package ru.shturmanai.ai;

import ru.shturmanai.integration.catalog.CatalogPlace;
import java.util.List;

public interface AiClient {

    /**
     * Выбирает ID из предоставленного каталога. Расписание строит сервер.
     * Сервис недоступен или ответ не получен: ExternalServiceException.
     */
    RouteGenerationResult generateRoute(RouteGenerationRequest request, List<CatalogPlace> candidates);
    /** Профиль передаётся только в памяти на время вызова. Старые провайдеры его не получают. */
    default RouteGenerationResult generateRoute(RouteGenerationRequest request,List<CatalogPlace> candidates,
                                                TravelerPreferences.RouteHints hints) {
        return generateRoute(request,candidates);
    }
    /** Strict date-scoped selection for full route generation. */
    default RouteGenerationResult generateDailySelection(RouteGenerationRequest request,
                    List<DailyCatalogSelection.Day> days, TravelerPreferences.RouteHints hints) {
        throw new ru.shturmanai.exception.ExternalServiceException("Дневной отбор недоступен");
    }
    /** Нормализация до создания поездки, без доступа к каталогу или маршрутам. */
    default TripPreparation.Extracted prepareTrip(TripPreparation.Fields fields,String message) {
        throw new ru.shturmanai.exception.ExternalServiceException("Диалог подготовки недоступен");
    }
    ChatResponse chat(ChatRequest request);
    default ChatResponse chat(ChatRequest request,TravelerPreferences preferences) {
        return chat(request);
    }

    /**
     * Генерирует чек-лист вещей для поездки с учётом погоды и состава группы.
     */
    PackingListResult generatePackingList(PackingGenerationRequest request);

    /**
     * Оценивает план поездки с точки зрения погоды и даёт советы на каждый день.
     */
    WeatherAdviceResult generateWeatherAdvice(WeatherAdviceRequest request);
}
