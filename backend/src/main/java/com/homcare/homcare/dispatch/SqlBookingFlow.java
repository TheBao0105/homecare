package com.homcare.homcare.dispatch;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import com.homcare.homcare.account.TechnicianService;
import org.springframework.context.annotation.Fallback;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Standalone stand-in for the TV2 booking engine. It follows the contract in the README: lock the
 * technician calendar, check the roster, check overlapping assignments, then write the order and the
 * {@code hc_technician_assignment} row in the same transaction.
 *
 * <p>It is a {@link Fallback} bean: as soon as TV2 registers its own {@link BookingFlow} bean, Spring injects
 * that one and this class is no longer used.
 */
@Service
@Fallback
class SqlBookingFlow implements BookingFlow {
    private final JdbcClient db;
    private final TechnicianService team;
    private final Bookings bookings;
    private final BookingHistory history;

    SqlBookingFlow(JdbcClient db, TechnicianService team, Bookings bookings, BookingHistory history) {
        this.db = db;
        this.team = team;
        this.bookings = bookings;
        this.history = history;
    }

    @Override
    public List<Suggestion> suggest(String bookingId) {
        var booking = bookings.require(bookingId);
        if (booking.status() != BookingStatus.PENDING && booking.status() != BookingStatus.ASSIGNED) {
            return List.of();
        }
        var out = new ArrayList<Suggestion>();
        for (var t : team.list("", true)) {
            if (!t.enabled() || t.id().equals(booking.technicianId())) continue;
            if (!eligible(t.id(), booking)) continue;
            out.add(new Suggestion(t.id(), t.fullName(), t.phone(), jobsOn(t.id(), booking.startsAt())));
        }
        out.sort(Comparator.comparingInt(Suggestion::jobsThatDay)
                .thenComparing(s -> s.fullName().toLowerCase(Locale.ROOT)));
        return out;
    }

    @Override
    @Transactional
    public void assign(String bookingId, String technicianId, Actor actor) {
        var booking = bookings.require(bookingId);
        if (booking.status() != BookingStatus.PENDING) {
            throw Problems.conflict("BOOKING_NOT_PENDING", "Đơn không còn ở trạng thái chờ phân công.");
        }
        team.lockCalendar(technicianId);
        requireEligible(technicianId, booking);
        int changed = db.sql("""
                UPDATE hc_bookings SET status='ASSIGNED', technician_id=?, revision=revision+1
                WHERE id=? AND status='PENDING'
                """).params(technicianId, bookingId).update();
        if (changed == 0) {
            throw Problems.conflict("BOOKING_NOT_PENDING", "Đơn vừa được xử lý ở nơi khác. Vui lòng tải lại.");
        }
        var end = booking.endsAt();
        db.sql("""
                INSERT INTO hc_technician_assignment(booking_id,technician_id,service_id,area_id,
                    starts_on,starts_time,ends_on,ends_time) VALUES(?,?,?,?,?,?,?,?)
                """).params(bookingId, technicianId, booking.serviceId(), booking.areaId(),
                booking.startsAt().toLocalDate(), booking.startsAt().toLocalTime(),
                end.toLocalDate(), end.toLocalTime()).update();
        history.record(bookingId, actor, "ASSIGNED", "Phân công " + name(technicianId) + ".");
    }

    @Override
    @Transactional
    public void reassign(String bookingId, String technicianId, String reason, Actor actor) {
        if (reason == null || reason.isBlank()) {
            throw Problems.badRequest("Cần nhập lý do đổi kỹ thuật viên.");
        }
        var booking = bookings.require(bookingId);
        if (booking.status() != BookingStatus.ASSIGNED || booking.technicianId() == null) {
            throw Problems.conflict("BOOKING_NOT_ASSIGNED", "Chỉ đổi người cho đơn đã phân công và chưa bắt đầu.");
        }
        String previous = booking.technicianId();
        if (previous.equals(technicianId)) {
            throw Problems.badRequest("Hãy chọn một kỹ thuật viên khác.");
        }
        // Lock both calendars in the same order everywhere so two reassignments cannot deadlock.
        for (String id : List.of(previous, technicianId).stream().sorted().toList()) {
            team.lockCalendar(id);
        }
        requireEligible(technicianId, booking);
        int changed = db.sql("""
                UPDATE hc_bookings SET technician_id=?, revision=revision+1
                WHERE id=? AND status='ASSIGNED' AND technician_id=?
                """).params(technicianId, bookingId, previous).update();
        if (changed == 0) {
            throw Problems.conflict("BOOKING_CHANGED", "Đơn vừa được cập nhật ở nơi khác. Vui lòng tải lại.");
        }
        db.sql("UPDATE hc_technician_assignment SET technician_id=? WHERE booking_id=?")
                .params(technicianId, bookingId).update();
        history.record(bookingId, actor, "REASSIGNED", "Đổi từ " + name(previous) + " sang "
                + name(technicianId) + ". Lý do: " + reason.strip());
    }

    @Override
    @Transactional
    public void advance(String bookingId, BookingStatus next, String reason, Actor actor) {
        var booking = bookings.require(bookingId);
        var from = booking.status();
        boolean allowed = switch (next) {
            case IN_PROGRESS -> from == BookingStatus.ASSIGNED;
            case COMPLETED -> from == BookingStatus.IN_PROGRESS;
            case CANCELLED -> from == BookingStatus.PENDING || from == BookingStatus.ASSIGNED
                    || from == BookingStatus.IN_PROGRESS;
            default -> false;
        };
        if (!allowed) {
            throw Problems.conflict("INVALID_TRANSITION", "Không thể chuyển đơn từ " + from + " sang " + next + ".");
        }
        if (next == BookingStatus.CANCELLED && (reason == null || reason.isBlank())) {
            throw Problems.badRequest("Cần nhập lý do hủy đơn.");
        }
        int changed = db.sql("UPDATE hc_bookings SET status=?, revision=revision+1 WHERE id=? AND status=?")
                .params(next.name(), bookingId, from.name()).update();
        if (changed == 0) {
            throw Problems.conflict("BOOKING_CHANGED", "Đơn vừa được cập nhật ở nơi khác. Vui lòng tải lại.");
        }
        if (next == BookingStatus.COMPLETED) {
            db.sql("UPDATE hc_bookings SET completed_ms=? WHERE id=?")
                    .params(System.currentTimeMillis(), bookingId).update();
        }
        if (next == BookingStatus.COMPLETED || next == BookingStatus.CANCELLED) {
            db.sql("DELETE FROM hc_technician_assignment WHERE booking_id=?").param(bookingId).update();
        }
        String detail = switch (next) {
            case IN_PROGRESS -> "Bắt đầu thực hiện.";
            case COMPLETED -> "Hoàn thành đơn.";
            default -> "Hủy đơn. Lý do: " + reason.strip();
        };
        history.record(bookingId, actor, next.name(), detail);
    }

    private boolean eligible(String technicianId, Bookings.Booking booking) {
        return team.availableByRoster(technicianId, booking.serviceId(), booking.areaId(),
                booking.startsAt(), booking.endsAt())
                && !overlaps(technicianId, booking.startsAt(), booking.endsAt(), booking.id());
    }

    private void requireEligible(String technicianId, Bookings.Booking booking) {
        if (!eligible(technicianId, booking)) {
            throw Problems.conflict("TECHNICIAN_UNAVAILABLE",
                    "Kỹ thuật viên không phù hợp hoặc đã có việc trong khoảng giờ này.");
        }
    }

    private boolean overlaps(String technicianId, LocalDateTime start, LocalDateTime end, String ignoredBooking) {
        return db.sql("""
                SELECT starts_on, starts_time, ends_on, ends_time FROM hc_technician_assignment
                WHERE technician_id=? AND booking_id<>? AND ends_on>=? AND starts_on<=?
                """).params(technicianId, ignoredBooking, start.toLocalDate(), end.toLocalDate())
                .query((rs, row) -> new LocalDateTime[] {
                        rs.getDate("starts_on").toLocalDate().atTime(rs.getTime("starts_time").toLocalTime()),
                        rs.getDate("ends_on").toLocalDate().atTime(rs.getTime("ends_time").toLocalTime())})
                .list().stream().anyMatch(slot -> slot[0].isBefore(end) && slot[1].isAfter(start));
    }

    private int jobsOn(String technicianId, LocalDateTime when) {
        return db.sql("SELECT COUNT(*) FROM hc_technician_assignment WHERE technician_id=? AND starts_on=?")
                .params(technicianId, when.toLocalDate()).query(Integer.class).single();
    }

    private String name(String accountId) {
        return db.sql("SELECT full_name FROM hc_accounts WHERE id=?").param(accountId)
                .query(String.class).optional().orElse(accountId);
    }
}
