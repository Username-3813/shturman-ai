package ru.shturmanai.integration.weather;

import java.math.BigDecimal;
import java.time.LocalDate;

public interface WeatherClient {
    WeatherForecast getForecast(BigDecimal latitude, BigDecimal longitude,
                                 LocalDate startDate, LocalDate endDate);
}
