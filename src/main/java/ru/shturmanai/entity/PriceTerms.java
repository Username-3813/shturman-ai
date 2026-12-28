package ru.shturmanai.entity;

import jakarta.persistence.*;
import ru.shturmanai.ai.TransportMode;
import java.math.BigDecimal;
import java.time.LocalDate;

/** Достоверность отдельно от источника. CONFIRMED MANUAL — подтверждение владельцем, не проверка провайдера. */
@Embeddable
public class PriceTerms {
    public enum Quality { UNKNOWN, APPROXIMATE, CONFIRMED }
    public enum Unit { PER_PERSON, PER_GROUP }
    @Enumerated(EnumType.STRING)
    private Quality quality;
    @Enumerated(EnumType.STRING)
    private Unit unit;
    private BigDecimal childRate;
    @Column(columnDefinition="TEXT")
    private String ageRatesJson;
    private static final tools.jackson.databind.json.JsonMapper JSON=tools.jackson.databind.json.JsonMapper.builder().build();
    private String reference;
    private LocalDate checkedOn;

    protected PriceTerms() {}
    public PriceTerms(Quality quality, Unit unit, BigDecimal childRate, String reference, LocalDate checkedOn) {
        this(quality,unit,childRate,reference,checkedOn,java.util.List.of());
    }
    public PriceTerms(Quality quality, Unit unit, BigDecimal childRate, String reference, LocalDate checkedOn,java.util.List<AgeRate> ageRates) {
        var checked=AgeRate.checked(ageRates);
        if(!checked.isEmpty() && (quality==Quality.UNKNOWN || unit!=Unit.PER_PERSON || childRate!=null))
            throw new IllegalArgumentException("Возрастные ставки допустимы только отдельно от общей детской ставки");
        this.quality=quality; this.unit=unit; this.childRate=childRate; this.reference=reference; this.checkedOn=checkedOn;
        this.ageRatesJson=checked.isEmpty()?null:JSON.writeValueAsString(checked);
    }
    public static PriceTerms unknown() { return new PriceTerms(Quality.UNKNOWN,Unit.PER_PERSON,null,null,null); }
    public static PriceTerms approximate(Unit unit) { return new PriceTerms(Quality.APPROXIMATE,unit,null,null,null); }
    public static Unit transportUnit(TransportMode mode) { return mode==TransportMode.CAR || mode==TransportMode.TAXI?Unit.PER_GROUP:Unit.PER_PERSON; }
    public Quality getQuality() { return quality; }
    public Unit getUnit() { return unit; }
    public BigDecimal getChildRate() { return childRate; }
    public String getReference() { return reference; }
    public LocalDate getCheckedOn() { return checkedOn; }
    public java.util.List<AgeRate> getAgeRates() {
        return ageRatesJson==null?java.util.List.of():JSON.readValue(ageRatesJson,new tools.jackson.core.type.TypeReference<java.util.List<AgeRate>>(){});
    }
    public PriceTerms copy() { return new PriceTerms(quality,unit,childRate,reference,checkedOn,getAgeRates()); }
}
