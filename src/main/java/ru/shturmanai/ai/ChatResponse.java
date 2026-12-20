package ru.shturmanai.ai;

import java.math.BigDecimal;
import java.util.List;

public record ChatResponse(String reply, List<PointChange> changes) {

    /**
     * Изменение точки. Поля со значением null остаются без изменений.
     * Дорога от предыдущей точки: removeTransport = true убирает участок,
     * transportMode (с обязательными transportMinutes) заменяет участок целиком,
     * а transportMinutes/transportCost/transportNote без mode правят существующий участок.
     */
    public record PointChange(
            Long pointId,
            String name,
            String type,
            String address,
            BigDecimal costEstimate,
            String description,
            String transportMode,
            Integer transportMinutes,
            BigDecimal transportCost,
            String transportNote,
            Boolean removeTransport
    ) {
    }
}