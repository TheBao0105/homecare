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

    TechnicianJobService(BookingStore store) {
        this.store = store;
    }

    @Transactional(readOnly = true)
    public List<Booking> jobs(Actor technician, boolean finished) {
        return store.technicianJobs(technician.id(), finished);
    }

    @Transactional(readOnly = true)
    public Detail detail(Actor technician, String id) {
        var booking = store.require(id, b -> b.assignedTo(technician.id()));
        return new Detail(booking, store.history(id), false);
    }

    @Transactional
    public Detail start(Actor technician, String id) {
        Booking b = store.lock(id, x -> x.assignedTo(technician.id()));
        store.transition(b, BookingStatus.IN_PROGRESS, technician, technician.id(), null);
        return detail(technician, id);
    }

    @Transactional
    public Detail complete(Actor technician, String id, String resultNote) {
        Booking b = store.lock(id, x -> x.assignedTo(technician.id()));
        store.transition(b, BookingStatus.COMPLETED, technician, technician.id(), null);
        store.setResultNote(b.id(), resultNote.strip());
        return detail(technician, id);
    }
}
