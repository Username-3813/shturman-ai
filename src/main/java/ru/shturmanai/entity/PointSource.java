package ru.shturmanai.entity;

/**
 * Происхождение точки маршрута. SERVER — точка создана серверным отбором
 * без ИИ в режиме SERVER_RULES (ГТ-065).
 */
public enum PointSource {
    AI,
    /** Серверный отбор без ИИ (ГТ-065). */
    SERVER,
    USER,
    EXTERNAL
}