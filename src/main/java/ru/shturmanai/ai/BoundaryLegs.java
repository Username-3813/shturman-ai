package ru.shturmanai.ai;

import java.math.BigDecimal;

/** Граничный переезд — отдельная оценка, не посещение и не фиктивный объект каталога. */
public final class BoundaryLegs {
    private static final ServerRulesRouteBuilder PLANNER = new ServerRulesRouteBuilder();
    private BoundaryLegs() {}

    public record Estimate(String mode, int minutes, double walkingKm) {}

    public static Estimate estimate(TripLogistics.Position anchor, BigDecimal lat, BigDecimal lon, RoutePreferences prefs) {
        if (anchor == null) return new Estimate(null,0,0);
        if (lat==null || lon==null) throw new IllegalArgumentException("Для расчёта нужны координаты посещения");
        double km=PLANNER.haversineKm(anchor.latitude(),anchor.longitude(),lat,lon);
        var transport=PLANNER.preferredTransport(km,prefs);
        return new Estimate(transport.mode(),transport.minutes(),"WALK".equals(transport.mode())?km*1.3:0);
    }

    public static boolean fits(Estimate leg,int available,PacePolicy policy,RoutePreferences prefs,double walkingSoFar) {
        return leg.minutes()<=available && leg.minutes()<=policy.maxTransferMinutes()
                && (prefs==null || prefs.maxDailyWalkingKm()<=0 || walkingSoFar+leg.walkingKm()<=prefs.maxDailyWalkingKm());
    }
}
