package ru.shturmanai.exception;

/**
 * Версия маршрута изменилась между запуском операции и применением результата
 * (ТЗ 5.0, ГТ-039, КА-033, каталог ошибок 15.2: ROUTE_CHANGED, HTTP 409).
 * Текущий маршрут остаётся без изменений.
 */
public class RouteChangedException extends RuntimeException {

    public RouteChangedException(String message) {
        super(message);
    }
}
