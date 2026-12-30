package ru.shturmanai.ai;

import ru.shturmanai.entity.BudgetArticleKind;
import ru.shturmanai.entity.RoutePoint;
import java.time.Duration;
import java.time.LocalTime;

/** Бронь закрепляет уже имеющийся слот, не подменяет расписание поставщика. */
public record BookingWindow(LocalTime start, LocalTime end, Long previousPointId) {
    public static BookingWindow of(RoutePoint point, RoutePoint previous, BudgetArticleKind article) {
        if (point == null || article == null)
            throw new IllegalArgumentException("Укажи точку и статью");
        if (point.getStartTime() == null || point.getEndTime() == null
                || !point.getEndTime().isAfter(point.getStartTime()))
            throw new IllegalArgumentException("Сначала запланируй время посещения");
        if (article == BudgetArticleKind.VISIT)
            return new BookingWindow(point.getStartTime(), point.getEndTime(), null);
        // Время отправления транспорта неизвестно: защищаем всё окно между посещениями.
        if (previous == null || previous.getId() == null || previous.getEndTime() == null
                || point.getOrderIndex() != previous.getOrderIndex() + 1
                || !java.util.Objects.equals(previous.getDayPlanId(), point.getDayPlanId())
                || point.getTransportMode() == null || point.getTransportMode() == TransportMode.WALK
                || point.getTransportMinutes() == null || point.getTransportMinutes() < 1
                || Duration.between(previous.getEndTime(), point.getStartTime()).toMinutes() < point.getTransportMinutes())
            throw new IllegalArgumentException("Нужен существующий переезд между двумя посещениями с подходящим временем");
        return new BookingWindow(previous.getEndTime(), point.getStartTime(), previous.getId());
    }
}
