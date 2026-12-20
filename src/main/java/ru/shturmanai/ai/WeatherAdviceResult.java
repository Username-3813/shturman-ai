package ru.shturmanai.ai;

import java.util.List;

/**
 * Совет нейросети по погоде: вердикт и рекомендация на каждый день поездки.
 */
public record WeatherAdviceResult(List<DayAdvice> days, String general) {

    public record DayAdvice(String date, String verdict, String advice) {}
}
