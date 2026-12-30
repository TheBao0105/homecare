package com.homcare.homcare.booking;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import com.homcare.homcare.account.TechnicianService;
import com.homcare.homcare.booking.BookingStore.Booking;
import com.homcare.homcare.booking.BookingStore.Detail;
import com.homcare.homcare.booking.BookingStore.Page;
import com.homcare.homcare.booking.BookingStore.Visit;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Gợi ý kỹ thuật viên, phân công, đổi người và hủy đơn.
 *
 * Đơn mới khóa lịch thợ trước khi ghi đơn. Với đơn đã có, khóa đơn trước khi thay đổi phân công.
 */
@Service
class DispatchService {
    record AssignRequest(@NotNull UUID technicianId) {}

    record ReassignRequest(@NotNull UUID technicianId, @NotBlank @Size(max = 500) String reason) {}

    record CancelRequest(@NotBlank @Size(max = 500) String reason) {}

    record Candidate(String id, String fullName, String phone, boolean available, String reason, int jobsThatDay) {}

    private final BookingStore store;
    private final BookingPolicy policy;
    private final TechnicianService team;
    private final JdbcClient db;
    private final Notifications notifications;

    DispatchService(BookingStore store, BookingPolicy policy, TechnicianService team, JdbcClient db,
                    Notifications notifications) {
        this.notifications = notifications;
        this.store = store;
        this.policy = policy;
        this.team = team;
        this.db = db;
    }

    @Transactional(readOnly = true)
    public Page<Booking> page(BookingStatus status, LocalDate date, String areaId, String query, int page, int size) {
        return store.adminPage(status, date, areaId, query, page, size);
    }

    @Transactional(readOnly = true)
    public Detail detail(String id) {
        return store.detail(store.require(id, b -> true));
    }

    /**
     * Thợ có kỹ năng làm dịch vụ và phụ trách khu vực của đơn, kèm lý do nếu chưa phân công được.
     * Người phù hợp xếp trước, ưu tiên người ít việc trong ngày.
     */
    @Transactional(readOnly = true)
    public List<Candidate> candidates(String bookingId) {
        Booking b = store.require(bookingId, x -> true);
        return candidates(b, bookingId, b.technician() == null ? null : b.technician().id());
    }

    private List<Candidate> candidates(Visit b, String bookingId, String currentTechnician) {
        List<String> ids = db.sql("""
                SELECT s.technician_id FROM hc_technician_skill s
                JOIN hc_technician_area a ON a.technician_id = s.technician_id AND a.area_id = :area
                WHERE s.service_id = :service
                """).param("area", b.areaId()).param("service", b.serviceId()).query(String.class).list();
        List<Candidate> result = new ArrayList<>();
        for (String id : ids) {
            if (id.equals(currentTechnician)) continue;
            var technician = team.detail(id);
            var profile = technician.profile();
            String reason = null;
            if (!profile.enabled() || !profile.accepting() || !"TECHNICIAN".equals(profile.role())) {
                reason = "Tạm ngừng nhận việc";
            } else if (!technician.rules().covers(b.serviceId(), b.areaId(), b.startsAt(), b.endsAt())) {
                reason = "Ngoài ca làm hoặc đang nghỉ";
            } else if (!store.calendarConflicts(id, b.startsAt(), b.endsAt(), bookingId).isEmpty()) {
                reason = "Trùng lịch với đơn khác";
            }
            result.add(new Candidate(id, profile.fullName(), profile.phone(), reason == null, reason,
                    store.jobsOn(id, b.startsAt().toLocalDate())));
        }
        result.sort(Comparator.comparing((Candidate c) -> !c.available())
                .thenComparingInt(Candidate::jobsThatDay)
                .thenComparing(Candidate::fullName).thenComparing(Candidate::id));
        return result;
    }

    @Transactional
    public Detail assign(Actor admin, String bookingId, String technicianId) {
        Booking b = store.lock(bookingId, x -> true);
        if (b.status() != BookingStatus.PENDING) {
            throw BookingStore.conflict("INVALID_TRANSITION", "Chỉ phân công được đơn đang chờ xác nhận.");
        }
        requireFuture(b);
        team.lockCalendar(technicianId);
        requireAvailable(b, technicianId);
        confirm(b, admin, technicianId);
        return detail(bookingId);
    }

    /** The booking and technician calendar are locked by the caller. */
    void confirm(Booking b, Actor actor, String technicianId) {
        store.holdCalendar(b, technicianId);
        store.setTechnician(b.id(), technicianId);
        store.transition(b, BookingStatus.CONFIRMED, actor, technicianId, null);
    }

    @Transactional
    public Detail reassign(Actor admin, String bookingId, String technicianId, String reason) {
        Booking b = store.lock(bookingId, x -> true);
        if (b.status() != BookingStatus.CONFIRMED || b.technician() == null) {
            throw BookingStore.conflict("INVALID_TRANSITION", "Chỉ đổi thợ cho đơn đã xác nhận và chưa bắt đầu.");
        }
        if (b.assignedTo(technicianId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Hãy chọn kỹ thuật viên khác người đang nhận đơn.");
        }
        requireFuture(b);
        // Khóa hai thợ theo cùng một thứ tự để hai lần đổi chéo không chờ nhau mãi.
        String previous = b.technician().id();
        for (String id : previous.compareTo(technicianId) < 0
                ? List.of(previous, technicianId) : List.of(technicianId, previous)) {
            team.lockCalendar(id);
        }
        requireAvailable(b, technicianId);
        store.moveCalendar(b.id(), technicianId);
        store.setTechnician(b.id(), technicianId);
        store.recordEvent(b.id(), "REASSIGNED", b.status(), b.status(), admin, technicianId, reason.strip());
        notifications.revoke(previous, bookingId, bookingId + ":revoke:" + b.revision());
        return detail(bookingId);
    }

    @Transactional
    public Detail cancel(Actor admin, String bookingId, String reason) {
        Booking b = store.lock(bookingId, x -> true);
        b.requireCancellable();
        store.transition(b, BookingStatus.CANCELLED, admin, null, reason.strip());
        return detail(bookingId);
    }

    /** Re-check availability after locking, since a competing request may have just taken the slot. */
    String reserveTechnician(Visit visit, String bookingId) {
        if (!visit.startsAt().isAfter(policy.now())) return null;
        for (Candidate candidate : candidates(visit, bookingId, null)) {
            if (!candidate.available()) break;
            String id = candidate.id();
            team.lockCalendar(id);
            if (team.availableByRoster(id, visit.serviceId(), visit.areaId(), visit.startsAt(), visit.endsAt())
                    && store.calendarConflicts(id, visit.startsAt(), visit.endsAt(), bookingId).isEmpty()) {
                return id;
            }
        }
        return null;
    }

    private void requireFuture(Booking b) {
        if (!b.startsAt().isAfter(policy.now())) {
            throw BookingStore.conflict("BOOKING_EXPIRED", "Đơn đã qua giờ hẹn. Hãy hủy hoặc liên hệ khách để đặt lại.");
        }
    }

    /** Gọi sau lockCalendar để kết quả kiểm tra không thay đổi tới khi giao dịch kết thúc. */
    private void requireAvailable(Booking b, String technicianId) {
        if (!team.availableByRoster(technicianId, b.serviceId(), b.areaId(), b.startsAt(), b.endsAt())) {
            throw BookingStore.conflict("TECHNICIAN_UNAVAILABLE",
                    "Kỹ thuật viên không có kỹ năng, khu vực hoặc ca làm phù hợp với đơn này.");
        }
        List<String> conflicts = store.calendarConflicts(technicianId, b.startsAt(), b.endsAt(), b.id());
        if (!conflicts.isEmpty()) {
            var error = BookingStore.conflict("SCHEDULE_CONFLICT", "Kỹ thuật viên đã có lịch trùng khung giờ này.");
            error.getBody().setProperty("details", conflicts);
            throw error;
        }
    }
}
