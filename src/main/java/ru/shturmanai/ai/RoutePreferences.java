package ru.shturmanai.ai;

public record RoutePreferences(Pace pace, boolean withChildren, int maxDailyWalkingKm,
                               String transportPreference, PacePolicy pacePolicy) {

    /** Совместимость со старыми вызовами: политика вычисляется из темпа. */
    public RoutePreferences(Pace pace, boolean withChildren, int maxDailyWalkingKm) {
        this(pace, withChildren, maxDailyWalkingKm, null, PacePolicy.of(pace, null, null));
    }

    public Pace normalizedPace() {
        return pace == null ? Pace.MODERATE : pace.normalized();
    }
}