package ru.shturmanai.dto.request;

import ru.shturmanai.entity.PriceTerms;
import java.math.BigDecimal;
import java.time.LocalDate;

/** Только ручное действие владельца. Источник CONFIRMED проверен владельцем, не сервером. */
public record UpdatePriceRequest(Long expectedRouteVersion,PriceTerms.Quality quality,PriceTerms.Unit unit,
                                 BigDecimal amount,BigDecimal childRate,String reference,LocalDate checkedOn) {}
