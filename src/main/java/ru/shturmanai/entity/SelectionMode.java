package ru.shturmanai.entity;

/**
 * Режим подбора мест задачи генерации (ТЗ 5.0, ГТ-065):
 * AI — отбор моделью из переданного списка; SERVER_RULES — серверный отбор
 * без ИИ с предупреждением AI_FALLBACK.
 */
public enum SelectionMode {
    AI,
    SERVER_RULES
}
