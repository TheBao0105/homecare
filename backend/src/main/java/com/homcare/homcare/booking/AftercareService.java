package com.homcare.homcare.booking;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homcare.homcare.account.AccountService;
import com.homcare.homcare.booking.BookingStore.Booking;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@Service
class AftercareService {
    enum Status { OPEN, PROCESSING, RESOLVED, CLOSED }
    enum Category { QUALITY, DAMAGE, BILLING, CONDUCT, OTHER }
    enum Decision { APPROVED, REJECTED }
    record Open(@NotNull UUID requestId, @NotNull Category category,
                @NotBlank @Size(max = 1500) String description, @Size(max = 5) List<@NotNull UUID> attachmentIds) {}
    record Update(@NotNull Status status, @NotBlank @Size(max = 1000) String message,
                  @Size(max = 1000) String internalNote) {}
    record Review(@NotNull Decision decision, @NotBlank @Size(max = 500) String reason,
                  @Size(max = 1000) String internalNote) {}
    record Rework(@NotNull UUID complaintId, @NotNull LocalDateTime startsAt) {}
    record Linked(String id) {}
    private record Policy(int days, String scope) {}
    record Coverage(String status, LocalDate issuedOn, LocalDate expiresOn, int days, String scope) {
        boolean validOn(long millis) {
            var day = Instant.ofEpochMilli(millis).atZone(BookingPolicy.ZONE).toLocalDate();
            return days > 0 && !day.isBefore(issuedOn) && !day.isAfter(expiresOn);
        }
    }
    record Visit(String id, String complaintId, LocalDateTime startsAt, String status, String resultNote) {}
    record Warranty(String originalId, Coverage coverage, List<Visit> visits) {}
    record Ticket(String id, String bookingId, String serviceName, String customerName, String category,
                  String description, Status status, String handler, String decision, String decisionReason,
                  String reworkId, String reworkStatus, long createdMs, long updatedMs) {}
    record Entry(int seq, String status, String author, String message, long createdMs,
                 @JsonInclude(JsonInclude.Include.NON_EMPTY) String internalNote) {}
    record Detail(Ticket ticket, List<Entry> history, List<PhotoService.Photo> evidence, boolean eligible) {}
    record Page(List<Ticket> items, int total) {}

    private final JdbcClient db;
    private final BookingStore store;
    private final CustomerBookingService bookings;
    private final Notifications notifications;
    private final PhotoService photos;
    private final BookingPolicy policy;

    AftercareService(JdbcClient db, BookingStore store, CustomerBookingService bookings,
                     Notifications notifications, PhotoService photos, BookingPolicy policy) {
        this.db = db;
        this.store = store;
        this.bookings = bookings;
        this.notifications = notifications;
        this.photos = photos;
        this.policy = policy;
    }

    private static final String TICKETS = """
            SELECT c.id,c.booking_id,b.service_name,u.full_name AS customer_name,c.category,c.description,c.status,
                   a.full_name AS handler,c.decision,c.decision_reason,r.booking_id AS rework_id,
                   v.status AS rework_status,c.created_ms,c.updated_ms
            FROM hc_complaints c JOIN hc_bookings b ON b.id=c.booking_id
            JOIN hc_accounts u ON b.customer_id=u.id
            LEFT JOIN hc_accounts a ON c.handler_id=a.id
            LEFT JOIN hc_reworks r ON r.complaint_id=c.id LEFT JOIN hc_bookings v ON v.id=r.booking_id
            """;
    private static final RowMapper<Ticket> TICKET = (rs, row) -> new Ticket(
            rs.getString("id"), rs.getString("booking_id"), rs.getString("service_name"),
            rs.getString("customer_name"), rs.getString("category"), rs.getString("description"),
            Status.valueOf(rs.getString("status")), rs.getString("handler"), rs.getString("decision"),
            rs.getString("decision_reason"), rs.getString("rework_id"), rs.getString("rework_status"),
            rs.getLong("created_ms"), rs.getLong("updated_ms"));

    /** Runs in the same transaction on every completion path. A rework never creates new coverage. */
    @EventListener
    public void finished(WorkChecks.Finished event) {
        var b = event.booking();
        if ("REWORK".equals(b.workKind())) {
            String ticketId = db.sql("SELECT complaint_id FROM hc_reworks WHERE booking_id=?")
                    .param(b.id()).query(String.class).single();
            Ticket ticket = lock(ticketId);
            boolean completed = event.target() == BookingStatus.COMPLETED;
            String message = completed ? "Đã thực hiện lại dịch vụ miễn phí." : "Lịch làm lại đã hủy. Vui lòng liên hệ điều phối.";
            setStatus(ticket, completed ? Status.RESOLVED : Status.PROCESSING, event.actor().id(), message, null);
            if (!completed) notifications.admins(ticketId + ":cancelled", "REWORK_CANCELLED", ticket.bookingId(),
                    "Lịch bảo hành đã hủy. Vui lòng tiếp tục xử lý phiếu " + ticketId.substring(0, 8) + ".", ticketId);
            return;
        }
        if (event.target() != BookingStatus.COMPLETED) return;
        var issued = policy.now().toLocalDate();
        var service = db.sql("SELECT warranty_days,warranty_scope FROM hc_services WHERE id=?")
                .param(b.serviceId()).query((rs, row) -> new Policy(rs.getInt(1), rs.getString(2))).single();
        int days = "SURVEY".equals(b.workKind()) ? 0 : service.days();
        String scope = service.scope();
        if (scope.isBlank()) scope = b.serviceName();
        db.sql("""
                INSERT INTO hc_warranties(booking_id,issued_on,expires_on,warranty_days,warranty_scope)
                VALUES(?,?,?,?,?)
                """).params(b.id(), issued, issued.plusDays(days), days, days == 0 ? "" : scope).update();
    }

    private Coverage coverage(String booking) {
        var today = policy.now().toLocalDate();
        return db.sql("SELECT issued_on,expires_on,warranty_days,warranty_scope FROM hc_warranties WHERE booking_id=?")
                .param(booking).query((rs, row) -> {
                    LocalDate expires = rs.getDate(2).toLocalDate();
                    int days = rs.getInt(3);
                    String status = days == 0 ? "NOT_APPLICABLE" : today.isAfter(expires) ? "EXPIRED" : "ACTIVE";
                    return new Coverage(status, rs.getDate(1).toLocalDate(), expires, days, rs.getString(4));
                }).optional().orElse(new Coverage("UNKNOWN", null, null, 0, ""));
    }

    @Transactional(readOnly = true)
    public Warranty warranty(Actor actor, String id) {
        Booking b = store.require(id, actor::canView);
        String root = "REWORK".equals(b.workKind()) ? db.sql("""
                SELECT c.booking_id FROM hc_reworks r JOIN hc_complaints c ON r.complaint_id=c.id WHERE r.booking_id=?
                """).param(id).query(String.class).single() : id;
        store.require(root, actor::canView);
        var visits = db.sql("""
                SELECT b.id,c.id AS complaint_id,b.starts_on,b.starts_time,b.status,b.result_note
                FROM hc_complaints c JOIN hc_reworks r ON c.id=r.complaint_id JOIN hc_bookings b ON r.booking_id=b.id
                WHERE c.booking_id=? ORDER BY b.starts_on DESC,b.starts_time DESC,b.id
                """).param(root).query((rs, row) -> new Visit(rs.getString(1), rs.getString(2),
                        rs.getDate(3).toLocalDate().atTime(rs.getTime(4).toLocalTime()),
                        rs.getString(5), rs.getString(6))).list();
        return new Warranty(root, coverage(root), visits);
    }

    Page inbox(Status status, int page, int size) {
        String filter = status == null ? "" : status.name();
        int count = db.sql("SELECT COUNT(*) FROM hc_complaints WHERE (?='' OR status=?)")
                .params(filter, filter).query(Integer.class).single();
        var items = db.sql(TICKETS + """
                WHERE (?='' OR c.status=?) ORDER BY c.updated_ms DESC,c.id OFFSET ? ROWS FETCH NEXT ? ROWS ONLY
                """).params(filter, filter, (long) page * size, size).query(TICKET).list();
        return new Page(items, count);
    }

    List<Detail> forBooking(Actor actor, String id) {
        store.require(id, actor::canView);
        var coverage = coverage(id);
        return db.sql(TICKETS + " WHERE c.booking_id=? ORDER BY c.created_ms DESC,c.id")
                .param(id).query(TICKET).list().stream().map(t ->
                        detail(t, coverage, actor.role() == AccountService.Role.ADMIN)).toList();
    }

    private Ticket ticket(String id) {
        return db.sql(TICKETS + " WHERE c.id=?").param(id).query(TICKET).optional()
                .orElseThrow(BookingStore::notFound);
    }

    private Ticket lock(String id) {
        if (db.sql("UPDATE hc_complaints SET updated_ms=updated_ms WHERE id=?").param(id).update() == 0)
            throw BookingStore.notFound();
        return ticket(id);
    }

    Detail detail(String id, boolean admin) {
        Ticket t = ticket(id);
        return detail(t, coverage(t.bookingId), admin);
    }

    private Detail detail(Ticket t, Coverage coverage, boolean admin) {
        List<Entry> entries = db.sql("""
                SELECT h.seq,h.status,a.full_name,h.message,h.created_ms,
                    CASE WHEN ?=1 THEN h.internal_note ELSE NULL END AS internal_note
                FROM hc_complaint_history h
                JOIN hc_accounts a ON a.id=h.actor_id WHERE h.complaint_id=? ORDER BY h.seq
                """).params(admin ? 1 : 0, t.id).query((rs, i) -> new Entry(rs.getInt(1), rs.getString(2),
                        rs.getString(3), rs.getString(4), rs.getLong(5), rs.getString(6))).list();
        return new Detail(t, entries, photos.evidence(t.id), coverage.validOn(t.createdMs));
    }

    @Transactional
    public Detail open(Actor actor, String booking, Open input) {
        Booking b = store.lockCurrent(booking, actor::canView);
        if (b.status() != BookingStatus.COMPLETED) {
            throw BookingStore.conflict("NOT_COMPLETED", "Chỉ gửi khiếu nại sau khi đơn hoàn tất.");
        }
        var duplicate = db.sql("SELECT id FROM hc_complaints WHERE booking_id=? AND request_id=?")
                .params(booking, input.requestId.toString()).query(String.class).optional();
        if (duplicate.isPresent()) return detail(duplicate.get(), false);
        long now = System.currentTimeMillis();
        String id = UUID.randomUUID().toString();
        db.sql("""
                INSERT INTO hc_complaints(id,booking_id,request_id,category,description,status,created_ms,updated_ms)
                VALUES(?,?,?,?,?,'OPEN',?,?)
                """).params(id, booking, input.requestId.toString(), input.category.name(),
                        input.description.strip(), now, now).update();
        photos.attach(actor.id(), input.attachmentIds, booking, id);
        addEntry(id, Status.OPEN, actor.id(), "Đã gửi yêu cầu xử lý.", null);
        notifications.admins(id, "COMPLAINT_OPEN", booking, "Khiếu nại mới · " + b.serviceName(), id);
        return detail(id, false);
    }

    private int addEntry(String id, Status state, String actor, String message, String internalNote) {
        int seq = db.sql("SELECT COALESCE(MAX(seq),0)+1 FROM hc_complaint_history WHERE complaint_id=?")
                .param(id).query(Integer.class).single();
        db.sql("""
                INSERT INTO hc_complaint_history(id,complaint_id,seq,status,actor_id,message,created_ms,internal_note)
                VALUES(?,?,?,?,?,?,?,?)
                """).params(UUID.randomUUID().toString(), id, seq, state.name(), actor, message,
                        System.currentTimeMillis(), internalNote == null ? "" : internalNote.strip()).update();
        return seq;
    }

    private void setStatus(Ticket t, Status state, String actor, String message, String internalNote) {
        db.sql("UPDATE hc_complaints SET status=?,handler_id=COALESCE(handler_id,?),updated_ms=? WHERE id=?")
                .params(state.name(), actor, System.currentTimeMillis(), t.id).update();
        int seq = addEntry(t.id, state, actor, message, internalNote);
        var b = store.require(t.bookingId, row -> true);
        notifications.send(b.customer().id(), t.id + ":" + seq, "COMPLAINT_UPDATED", t.bookingId,
                "Cập nhật khiếu nại · " + b.serviceName() + " · " + message.substring(0, Math.min(140, message.length())), t.id);
    }

    @Transactional
    public Detail respond(String actor, String id, Update update) {
        var t = lock(id);
        boolean allowed = switch (t.status) {
            case OPEN -> update.status == Status.PROCESSING;
            case PROCESSING -> update.status == Status.PROCESSING
                    || (update.status == Status.RESOLVED && (!"APPROVED".equals(t.decision) || "CANCELLED".equals(t.reworkStatus)));
            case RESOLVED -> update.status == Status.CLOSED;
            case CLOSED -> false;
        };
        if (!allowed) throw BookingStore.conflict("COMPLAINT_STATE",
                "Cần xử lý đúng trình tự và hoàn tất đơn bảo hành trước khi đóng phiếu.");
        setStatus(t, update.status, actor, update.message.strip(), update.internalNote);
        return detail(id, true);
    }

    @Transactional
    public Detail decide(String actor, String id, Review review) {
        var t = lock(id);
        if (review.decision.name().equals(t.decision)) return detail(id, true);
        if (t.decision != null || t.status == Status.CLOSED || t.status == Status.RESOLVED) {
            throw BookingStore.conflict("ALREADY_DECIDED", "Phiếu này đã được xét duyệt.");
        }
        boolean approved = review.decision == Decision.APPROVED;
        if (approved && !coverage(t.bookingId).validOn(t.createdMs)) {
            throw BookingStore.conflict("NO_COVERAGE", "Đơn không có bảo hành hợp lệ vào ngày gửi phiếu.");
        }
        db.sql("UPDATE hc_complaints SET decision=?,decision_reason=? WHERE id=?")
                .params(review.decision.name(), review.reason.strip(), t.id).update();
        setStatus(t, Status.PROCESSING, actor,
                (approved ? "Chấp thuận làm lại miễn phí. " : "Từ chối bảo hành. ") + review.reason.strip(), review.internalNote);
        return detail(id, true);
    }

    @Transactional
    public Linked rework(Actor actor, String booking, Rework request) {
        Booking original = store.require(booking, actor::canView);
        Ticket t = lock(request.complaintId.toString());
        if (!t.bookingId.equals(booking)) throw BookingStore.notFound();
        if (t.reworkId != null) return new Linked(t.reworkId);
        if (t.status != Status.PROCESSING || !"APPROVED".equals(t.decision)
                || !coverage(booking).validOn(t.createdMs)) {
            throw BookingStore.conflict("NOT_APPROVED", "Chỉ đặt lịch sau khi bảo hành được duyệt.");
        }
        String note = "Làm lại miễn phí · " + t.decisionReason;
        String id = bookings.followUp(actor, original, request.startsAt, "REWORK", 0,
                note.substring(0, Math.min(500, note.length())));
        db.sql("INSERT INTO hc_reworks(complaint_id,booking_id) VALUES(?,?)").params(t.id, id).update();
        addEntry(t.id, t.status, actor.id(), "Đã đặt lịch làm lại miễn phí.", null);
        return new Linked(id);
    }
}

@RestController
class AftercareController {
    private final AftercareService service;
    AftercareController(AftercareService service) { this.service = service; }

    @PostMapping("/api/bookings/{id}/complaints")
    AftercareService.Detail open(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id,
                                 @Valid @RequestBody AftercareService.Open body) {
        return service.open(Actor.of(login), id.toString(), body);
    }

    @GetMapping({"/api/bookings/{id}/complaints", "/api/admin/bookings/{id}/complaints"})
    List<AftercareService.Detail> list(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id) {
        return service.forBooking(Actor.of(login), id.toString());
    }

    @GetMapping("/api/admin/complaints")
    AftercareService.Page inbox(@RequestParam(required = false) AftercareService.Status status,
                                @RequestParam(defaultValue = "0") @Min(0) int page,
                                @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.inbox(status, page, size);
    }

    @GetMapping("/api/admin/complaints/{id}")
    AftercareService.Detail detail(@PathVariable UUID id) {
        return service.detail(id.toString(), true);
    }

    @PatchMapping("/api/admin/complaints/{id}")
    AftercareService.Detail respond(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id,
                                    @Valid @RequestBody AftercareService.Update body) {
        return service.respond(login.accountId(), id.toString(), body);
    }

    @PostMapping("/api/admin/complaints/{id}/warranty-decision")
    AftercareService.Detail decide(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id,
                                   @Valid @RequestBody AftercareService.Review body) {
        return service.decide(login.accountId(), id.toString(), body);
    }

    @PostMapping("/api/bookings/{id}/rework")
    AftercareService.Linked rework(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id,
                                   @Valid @RequestBody AftercareService.Rework body) {
        return service.rework(Actor.of(login), id.toString(), body);
    }

    @GetMapping({"/api/bookings/{id}/warranty","/api/admin/bookings/{id}/warranty"})
    AftercareService.Warranty warranty(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id) {
        return service.warranty(Actor.of(login), id.toString());
    }
}
