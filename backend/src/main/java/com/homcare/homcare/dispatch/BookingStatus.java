package com.homcare.homcare.dispatch;

public enum BookingStatus {
    PENDING, ASSIGNED, IN_PROGRESS, COMPLETED, CANCELLED;

    public static BookingStatus fromDatabase(String value) {
        return "CONFIRMED".equals(value) ? ASSIGNED : valueOf(value);
    }

    String databaseValue() {
        return this == ASSIGNED ? "CONFIRMED" : name();
    }
}
