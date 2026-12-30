package com.homcare.homcare.dispatch;

/** A receipt or a booking transition changed what the checkout can display. */
public record PaymentChanged(String customerId, String bookingId, String status) {
    public record Staff(String bookingId, String technicianId) {}
}
