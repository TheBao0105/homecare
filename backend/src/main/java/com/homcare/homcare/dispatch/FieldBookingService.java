package com.homcare.homcare.dispatch;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import com.homcare.homcare.catalog.BookingSelectionService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Minimal booking commands: customer creates or cancels an order, technician starts and completes one. */
@Service
class FieldBookingService {
    private final JdbcClient db;
    private final BookingSelectionService selections;
    private final Bookings bookings;
    private final BookingFlow flow;
    private final BookingHistory history;

    FieldBookingService(JdbcClient db, BookingSelectionService selections, Bookings bookings, BookingFlow flow,
                        BookingHistory history) {
        this.db = db;
        this.selections = selections;
        this.bookings = bookings;
        this.flow = flow;
        this.history = history;
    }

    private BookingFlow.Actor actor(String accountId) {
        return new BookingFlow.Actor(accountId, db.sql("SELECT full_name FROM hc_accounts WHERE id=?")
                .param(accountId).query(String.class).optional().orElse("Người dùng"));
    }

    /** Re-checks the address and service, then stores a snapshot of name, price, duration and address. */
    @Transactional
    String create(String customerId, BookingSelectionService.Selection choice, LocalDateTime startsAt, String note) {
        if (startsAt.getSecond() != 0 || startsAt.getNano() != 0) {
            throw Problems.badRequest("Giờ hẹn chỉ gồm giờ và phút.");
        }
        if (startsAt.isBefore(LocalDateTime.now(DispatchService.VIETNAM).plusHours(1))) {
            throw Problems.badRequest("Hãy chọn giờ hẹn cách hiện tại ít nhất 1 giờ.");
        }
        var verified = selections.verify(customerId, choice);
        var service = verified.service();
        var address = verified.address();
        if (!startsAt.plusMinutes(service.durationMinutes()).toLocalDate().equals(startsAt.toLocalDate())) {
            throw Problems.badRequest("Lịch hẹn phải kết thúc trong cùng ngày.");
        }
        String id = UUID.randomUUID().toString();
        db.sql("""
                INSERT INTO hc_bookings(id,customer_id,service_id,area_id,service_name,price_vnd,duration_minutes,
                    address_text,area_name,starts_on,starts_time,status,created_ms,customer_note)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,'PENDING',?,?)
                """).params(id, customerId, service.id(), address.areaId(), service.name(), service.priceVnd(),
                service.durationMinutes(), address.streetAddress(), address.areaName(), startsAt.toLocalDate(),
                startsAt.toLocalTime(), System.currentTimeMillis(),
                note == null || note.isBlank() ? null : note.strip()).update();
        history.record(id, actor(customerId), "CREATED", "Khách đặt lịch " + service.name() + ".");
        return id;
    }

    @Transactional
    void cancelByCustomer(String customerId, String bookingId, String reason) {
        var booking = bookings.find(bookingId).filter(b -> b.customerId().equals(customerId))
                .orElseThrow(() -> Problems.notFound("Không tìm thấy đơn."));
        if (booking.status() != BookingStatus.PENDING && booking.status() != BookingStatus.ASSIGNED) {
            throw Problems.conflict("NOT_CANCELLABLE", "Chỉ hủy được đơn chưa bắt đầu thực hiện.");
        }
        flow.advance(bookingId, BookingStatus.CANCELLED,
                reason == null || reason.isBlank() ? "Khách hủy đơn." : reason, actor(customerId));
    }

    List<Bookings.Booking> jobs(String technicianId) {
        return db.sql(Bookings.SELECT + Bookings.FROM + """
                 WHERE b.technician_id = ? AND b.status IN ('ASSIGNED','IN_PROGRESS')
                 ORDER BY b.starts_on, b.starts_time, b.id
                """).param(technicianId).query(Bookings.MAPPER).list();
    }

    @Transactional
    void work(String technicianId, String bookingId, BookingStatus next, String note) {
        var booking = bookings.find(bookingId).filter(b -> technicianId.equals(b.technicianId()))
                .orElseThrow(() -> Problems.notFound("Không tìm thấy việc được giao."));
        if (next == BookingStatus.COMPLETED && note != null && !note.isBlank()) {
            db.sql("UPDATE hc_bookings SET technician_note=? WHERE id=?").params(note.strip(), booking.id()).update();
        }
        flow.advance(booking.id(), next, null, actor(technicianId));
    }
}
