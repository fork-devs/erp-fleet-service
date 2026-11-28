package com.erp.fleet.domain.model;

public enum AppointmentStatus {
    SCHEDULED,
    CONFIRMED,
    IN_PROGRESS,
    COMPLETED,
    CANCELLED;

    public boolean isActive() {
        return this == SCHEDULED || this == CONFIRMED || this == IN_PROGRESS;
    }

    public static AppointmentStatus fromString(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        String normalized = value.trim().toUpperCase();
        return switch (normalized) {
            case "PENDING" -> SCHEDULED;
            case "CANCELED" -> CANCELLED;
            default -> AppointmentStatus.valueOf(normalized);
        };
    }
}
