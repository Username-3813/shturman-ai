package ru.shturmanai.ai;

/**
 * Способ передвижения между точками маршрута.
 * Значения приходят от нейросети в поле transportFromPrevious.mode.
 */
public enum TransportMode {
    WALK,
    METRO,
    BUS,
    TROLLEY,
    TRAM,
    TAXI,
    CAR,
    TRAIN,
    BIKE,
    OTHER
}
