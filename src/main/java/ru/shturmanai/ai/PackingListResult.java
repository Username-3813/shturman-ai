package ru.shturmanai.ai;

import java.util.List;

/**
 * Чек-лист, сгенерированный нейросетью.
 */
public record PackingListResult(List<Item> items, List<String> warnings) {

    public record Item(String name, String category, int quantity, String reason) {}
}
