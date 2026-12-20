package ru.shturmanai.integration.geocoding;

import java.math.BigDecimal;

public record GeocodeResult(String city, BigDecimal latitude, BigDecimal longitude, String timezone) {
}