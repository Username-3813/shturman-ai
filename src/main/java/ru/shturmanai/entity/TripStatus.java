package ru.shturmanai.entity;

public enum TripStatus {
    DRAFT,
    PLANNING,
    READY,
    ACTIVE,
    COMPLETED,
    CANCELED,
    ARCHIVED;

    public boolean isRouteEditable() {
        return this == DRAFT || this == PLANNING || this == READY || this == ACTIVE;
    }
}