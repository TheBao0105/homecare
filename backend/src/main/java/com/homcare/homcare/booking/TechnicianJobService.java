package com.homcare.homcare.booking;

import java.util.List;

import com.homcare.homcare.booking.BookingStore.Booking;
import com.homcare.homcare.booking.BookingStore.Detail;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Kỹ thuật viên chỉ xem và thao tác trên đơn đang được giao cho chính mình. */
@Service
class TechnicianJobService {
    record CompleteRequest(@NotBlank @Size(max = 1000) String resultNote) {}

    private final BookingStore store;
    private final BookingPolicy policy;

    TechnicianJobService(BookingStore store, BookingPolicy policy) {
        this.store = store;
        this.policy = policy;
    }

    @Transactional(readOnly = true)
    public List<Booking> jobs(Actor technician, boolean finished) {
        return store.technicianJobs(technician.id(), finished);
    }

    @Transactional(readOnly = true)
    public Detail detail(Actor technician, String id) {
        return detail(store.require(id, b -> b.assignedTo(technician.id())));
    }

    @Transactional
    public Detail start(Actor technician, String id) {
        Booking b = store.lock(id, x -> x.assignedTo(technician.id()));
        if (b.status() == BookingStatus.CONFIRMED && !policy.technicianMayStart(b.startsAt())) {
            throw BookingStore.conflict("TOO_EARLY", "Chỉ được bắt đầu sớm nhất "
                    + BookingPolicy.describe(policy.startEarlyMinutes()) + " trước giờ hẹn.");
        }
        store.transition(b, BookingStatus.IN_PROGRESS, "STARTED", technician, technician.id(), null);
        return detail(store.require(id, x -> true));
    }

    @Transactional
    public Detail complete(Actor technician, String id, String resultNote) {
        Booking b = store.lock(id, x -> x.assignedTo(technician.id()));
        store.transition(b, BookingStatus.COMPLETED, "COMPLETED", technician, technician.id(), null);
        store.setResultNote(b.id(), resultNote.strip());
        // Hoàn tất thì trả lại khung giờ đang giữ trong lịch thợ.
        store.releaseCalendar(b.id());
        return detail(store.require(id, x -> true));
    }

    private Detail detail(Booking b) {
        return new Detail(b, store.history(b.id()), false);
    }
}
