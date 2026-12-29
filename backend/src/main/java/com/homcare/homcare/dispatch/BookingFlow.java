package com.homcare.homcare.dispatch;

import java.util.List;

/**
 * Seam between the dispatch screen (TV3) and the booking engine (TV2).
 */
public interface BookingFlow {
    record Actor(String id, String name) {}

    record Suggestion(String technicianId, String fullName, String phone, int jobsThatDay) {}

    /** Technicians fit for the order's service, area and slot, best choice first. */
    List<Suggestion> suggest(String bookingId);

    /** PENDING to ASSIGNED. */
    void assign(String bookingId, String technicianId, Actor actor);

    /** ASSIGNED to ASSIGNED with another technician. The reason is stored in the order history. */
    void reassign(String bookingId, String technicianId, String reason, Actor actor);

    /** ASSIGNED to IN_PROGRESS to COMPLETED, or a pending or assigned order to CANCELLED. Releases the calendar row at the end. */
    void advance(String bookingId, BookingStatus next, String reason, Actor actor);
}
