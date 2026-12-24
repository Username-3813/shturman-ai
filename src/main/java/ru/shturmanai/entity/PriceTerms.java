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
    private String reference;
    private LocalDate checkedOn;

    protected PriceTerms() {}
    public PriceTerms(Quality quality, Unit unit, BigDecimal childRate, String reference, LocalDate checkedOn) {
        this.quality=quality; this.unit=unit; this.childRate=childRate; this.reference=reference; this.checkedOn=checkedOn;
    }
    public static PriceTerms unknown() { return new PriceTerms(Quality.UNKNOWN,Unit.PER_PERSON,null,null,null); }
    public static PriceTerms approximate(Unit unit) { return new PriceTerms(Quality.APPROXIMATE,unit,null,null,null); }
    public static Unit transportUnit(TransportMode mode) { return mode==TransportMode.CAR || mode==TransportMode.TAXI?Unit.PER_GROUP:Unit.PER_PERSON; }
    public Quality getQuality() { return quality; }
    public Unit getUnit() { return unit; }
    public BigDecimal getChildRate() { return childRate; }
    public String getReference() { return reference; }
    public LocalDate getCheckedOn() { return checkedOn; }
    public PriceTerms copy() { return new PriceTerms(quality,unit,childRate,reference,checkedOn); }
}
