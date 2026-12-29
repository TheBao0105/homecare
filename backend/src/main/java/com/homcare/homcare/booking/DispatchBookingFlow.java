package com.homcare.homcare.booking;

import java.util.List;

import com.homcare.homcare.account.AccountService.Role;
import com.homcare.homcare.dispatch.BookingFlow;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** The dispatch board uses the same locks, transitions and audit trail as the booking API. */
@Service
@Transactional
class DispatchBookingFlow implements BookingFlow {
    private final DispatchService dispatch;
    private final BookingStore store;

    DispatchBookingFlow(DispatchService dispatch, BookingStore store) {
        this.dispatch = dispatch;
        this.store = store;
    }

    private static com.homcare.homcare.booking.Actor admin(BookingFlow.Actor actor) {
        return new com.homcare.homcare.booking.Actor(actor.id(), Role.ADMIN);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Suggestion> suggest(String id) {
        var status = store.require(id, b -> true).status();
        if (status != BookingStatus.PENDING && status != BookingStatus.CONFIRMED) return List.of();
        return dispatch.candidates(id).stream().filter(DispatchService.Candidate::available)
                .map(c -> new Suggestion(c.id(), c.fullName(), c.phone(), c.jobsThatDay())).toList();
    }

    @Override
    public void assign(String id, String technicianId, BookingFlow.Actor actor) {
        dispatch.assign(admin(actor), id, technicianId);
    }

    @Override
    public void reassign(String id, String technicianId, String reason, BookingFlow.Actor actor) {
        dispatch.reassign(admin(actor), id, technicianId, reason);
    }

    @Override
    public void advance(String id, com.homcare.homcare.dispatch.BookingStatus next,
                        String reason, BookingFlow.Actor actor) {
        switch (next) {
            case CANCELLED -> {
                if (reason == null || reason.isBlank()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cần nhập lý do hủy đơn.");
                }
                dispatch.cancel(admin(actor), id, reason);
            }
            case IN_PROGRESS, COMPLETED -> {
                var booking = store.lock(id, b -> true);
                boolean done = next == com.homcare.homcare.dispatch.BookingStatus.COMPLETED;
                store.transition(booking, done ? BookingStatus.COMPLETED : BookingStatus.IN_PROGRESS,
                        done ? "COMPLETED" : "STARTED", admin(actor),
                        booking.technician() == null ? null : booking.technician().id(), null);
                if (done) store.releaseCalendar(id);
            }
            default -> throw BookingStore.conflict("INVALID_TRANSITION", "Không thể chuyển trạng thái đơn.");
        }
    }
}
