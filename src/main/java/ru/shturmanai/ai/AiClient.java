package ru.shturmanai.ai;

public interface AiClient {

    /**
     * Генерирует маршрут. Возвращает сырой JSON в формате пункта 10.3 ТЗ.
     * Сервис недоступен или ответ не получен: ExternalServiceException.
     */
    RouteGenerationResult generateRoute (RouteGenerationRequest request);
    ChatResponse chat(ChatRequest request);

    /**
     * Генерирует чек-лист вещей для поездки с учётом погоды и состава группы.
     */
    PackingListResult generatePackingList(PackingGenerationRequest request);

    /**
     * Оценивает план поездки с точки зрения погоды и даёт советы на каждый день.
     */
    WeatherAdviceResult generateWeatherAdvice(WeatherAdviceRequest request);
}
