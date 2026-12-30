package com.homcare.homcare.booking;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import com.homcare.homcare.account.AccountService.Role;
import com.homcare.homcare.dispatch.PaymentChanged;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Truy cập đơn, lịch sử chuyển trạng thái và lịch làm việc của kỹ thuật viên.
 * Giờ được truyền dạng chuỗi rồi CAST sang TIME để chạy giống nhau trên SQL Server và H2.
 */
@Component
class BookingStore {
    record Person(String id, String fullName, String phone) {}

    /** Data needed to reserve a technician, including before a booking has an id. */
    interface Visit {
        String serviceId();
        String areaId();
        LocalDateTime startsAt();
        LocalDateTime endsAt();
    }

    record Booking(String id, BookingStatus status, String serviceId, String serviceName, String categoryCode,
                   String unit, long priceVnd, int durationMinutes, String addressId, String addressLabel,
                   String streetAddress, String areaId, String areaName, LocalDateTime startsAt,
                   LocalDateTime endsAt, String customerNote, String resultNote, Person customer,
                   Person technician, int revision, LocalDateTime createdAt, LocalDateTime updatedAt,
                   String workKind, int repairMinutes, boolean requiresPhotos, int photoCount,
                   String paymentStatus, boolean cashRequested, Long paidAmountVnd) implements Visit {
        boolean ownedBy(String customerId) {
            return customer.id().equals(customerId);
        }

        boolean assignedTo(String technicianId) {
            return technician != null && technician.id().equals(technicianId);
        }

        void requireCancellable() {
            if (!status.canMoveTo(BookingStatus.CANCELLED)) {
                throw conflict("INVALID_TRANSITION", "Đơn đang ở trạng thái " + status.label() + " nên không thể hủy.");
            }
        }
    }

    record Event(int seq, String action, BookingStatus fromStatus, BookingStatus toStatus, String actorName,
                 String actorRole, String technicianName, String reason, LocalDateTime at) {}

    record Page<T>(List<T> items, long total, int page, int size) {}

    record Detail(Booking booking, List<Event> history, boolean customerMayReschedule, boolean customerMayCancel) {
        Detail(Booking booking, List<Event> history, boolean withinChangeWindow) {
            this(booking, history, withinChangeWindow, withinChangeWindow && !"PAID".equals(booking.paymentStatus()));
        }
    }

    /** Dữ liệu chốt tại thời điểm đặt. */
    record NewBooking(String customerId, String serviceId, String serviceName, String categoryCode, String unit,
                      long priceVnd, int durationMinutes, String addressId, String addressLabel,
                      String streetAddress, String areaId, String areaName, LocalDateTime startsAt,
                      LocalDateTime endsAt, String customerNote, String workKind,
                      int repairMinutes, boolean requiresPhotos) implements Visit {}

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private static final String SELECT = """
            SELECT b.id, b.status, b.service_id, b.service_name, b.category_code, b.unit, b.price_vnd,
                   b.duration_minutes, b.address_id, b.address_label, b.street_address, b.area_id, b.area_name,
                   b.starts_on, b.starts_time, b.ends_on, b.ends_time, b.customer_note, b.result_note,
                   b.customer_id, c.full_name AS customer_name, c.phone AS customer_phone,
                   b.technician_id, t.full_name AS technician_name, t.phone AS technician_phone,
                   b.revision, b.created_ms, b.updated_ms, b.work_kind, b.repair_minutes, b.requires_photos,
                   CASE WHEN b.work_kind='REWORK' THEN 'FREE' ELSE COALESCE(p.status,'UNPAID') END AS payment_status,
                   CASE WHEN b.cash_requested_ms IS NOT NULL AND b.status <> 'CANCELLED'
                        AND COALESCE(p.status,'UNPAID')='UNPAID' THEN 1 ELSE 0 END AS cash_requested,
                   CASE WHEN p.status='PAID' THEN p.amount_vnd END AS paid_amount_vnd,
                   (SELECT COUNT(*) FROM hc_booking_attachments f WHERE f.booking_id=b.id AND f.complaint_id IS NULL) AS photo_count
            FROM hc_bookings b
            JOIN hc_accounts c ON c.id = b.customer_id
            LEFT JOIN hc_accounts t ON t.id = b.technician_id
            LEFT JOIN hc_booking_payment p ON p.booking_id = b.id
            """;

    private static final RowMapper<Booking> BOOKING = (rs, row) -> new Booking(
            rs.getString("id"), BookingStatus.valueOf(rs.getString("status")), rs.getString("service_id"),
            rs.getString("service_name"), rs.getString("category_code"), rs.getString("unit"),
            rs.getLong("price_vnd"), rs.getInt("duration_minutes"), rs.getString("address_id"),
            rs.getString("address_label"), rs.getString("street_address"), rs.getString("area_id"),
            rs.getString("area_name"), at(rs, "starts_on", "starts_time"), at(rs, "ends_on", "ends_time"),
            rs.getString("customer_note"), rs.getString("result_note"),
            new Person(rs.getString("customer_id"), rs.getString("customer_name"), rs.getString("customer_phone")),
            rs.getString("technician_id") == null ? null
                    : new Person(rs.getString("technician_id"), rs.getString("technician_name"),
                            rs.getString("technician_phone")),
            rs.getInt("revision"), fromMillis(rs.getLong("created_ms")), fromMillis(rs.getLong("updated_ms")),
            rs.getString("work_kind"), rs.getInt("repair_minutes"), rs.getBoolean("requires_photos"), rs.getInt("photo_count"),
            rs.getString("payment_status"), rs.getBoolean("cash_requested"), rs.getObject("paid_amount_vnd", Long.class));

    private final JdbcClient db;
    private final BookingPolicy policy;
    private final Notifications notifications;
    private final WorkChecks workChecks;
    private final ApplicationEventPublisher events;

    BookingStore(JdbcClient db, BookingPolicy policy, Notifications notifications, WorkChecks workChecks,
                 ApplicationEventPublisher events) {
        this.db = db;
        this.policy = policy;
        this.notifications = notifications;
        this.workChecks = workChecks;
        this.events = events;
    }

    // ---------- Đọc đơn ----------

    private Optional<Booking> find(String id) {
        // JDBC binds Strings as NVARCHAR on SQL Server. Cast the parameter so the VARCHAR primary key
        // stays seekable while two different booking rows are locked by competing assignments.
        if (id == null || id.length() > 36) return Optional.empty();
        return db.sql(SELECT + " WHERE b.id = CAST(:id AS VARCHAR(36))").param("id", id).query(BOOKING).optional();
    }

    /** Trả 404 cho cả đơn không tồn tại lẫn đơn người dùng không được xem. */
    Booking require(String id, Predicate<Booking> visible) {
        return find(id).filter(visible).orElseThrow(BookingStore::notFound);
    }

    Detail detail(Booking booking) {
        return new Detail(booking, history(booking.id()), policy.customerMayCancel(booking.status(), booking.startsAt()));
    }

    /**
     * Khóa dòng đơn tới cuối giao dịch. Hai thao tác trên cùng một đơn sẽ chạy lần lượt,
     * nên không thể phân công hai lần hoặc vừa hủy vừa bắt đầu cùng lúc.
     */
    Booking lock(String id, Predicate<Booking> visible) {
        if (id == null || id.length() > 36) throw notFound();
        int rows = db.sql("UPDATE hc_bookings SET revision = revision + 1 WHERE id = CAST(? AS VARCHAR(36))").param(id).update();
        if (rows == 0) throw notFound();
        return require(id, visible);
    }

    /** Serialize related writes without making a retry look like a booking edit. */
    Booking lockCurrent(String id, Predicate<Booking> visible) {
        if (db.sql("UPDATE hc_bookings SET revision=revision WHERE id=CAST(? AS VARCHAR(36))").param(id).update() == 0) throw notFound();
        return require(id, visible);
    }

    void requestCash(Booking booking) {
        db.sql("UPDATE hc_bookings SET cash_requested_ms=? WHERE id=?")
                .params(System.currentTimeMillis(), booking.id()).update();
        String technician = booking.technician() == null ? null : booking.technician().id();
        notifications.cashRequested(booking, technician);
        events.publishEvent(new PaymentChanged.Staff(booking.id(), technician));
        events.publishEvent(new PaymentChanged(booking.customer().id(), booking.id(), "CASH_REQUESTED"));
    }

    Page<Booking> customerPage(String customerId, BookingStatus status, int page, int size) {
        String where = " WHERE b.customer_id = :customer AND (:status = '' OR b.status = :status)";
        long total = db.sql("SELECT COUNT(*) FROM hc_bookings b" + where)
                .param("customer", customerId).param("status", name(status)).query(Long.class).single();
        List<Booking> items = db.sql(SELECT + where + """
                 ORDER BY b.starts_on DESC, b.starts_time DESC, b.id
                 OFFSET :skip ROWS FETCH NEXT :size ROWS ONLY
                """).param("customer", customerId).param("status", name(status))
                .param("skip", (long) page * size).param("size", size).query(BOOKING).list();
        return new Page<>(items, total, page, size);
    }

    List<Booking> technicianJobs(String technicianId, boolean finished) {
        String sql = finished
                ? SELECT + """
                   WHERE b.technician_id = :technician AND b.status = 'COMPLETED'
                   ORDER BY b.starts_on DESC, b.starts_time DESC, b.id
                   OFFSET 0 ROWS FETCH NEXT 50 ROWS ONLY
                  """
                : SELECT + """
                   WHERE b.technician_id = :technician AND b.status IN ('CONFIRMED', 'IN_PROGRESS')
                   ORDER BY b.starts_on, b.starts_time, b.id
                  """;
        return db.sql(sql).param("technician", technicianId).query(BOOKING).list();
    }

    Page<Booking> adminPage(BookingStatus status, LocalDate date, String areaId, String query, int page, int size) {
        String term = "%" + query.strip().toLowerCase(java.util.Locale.ROOT).replace("!", "!!")
                .replace("%", "!%").replace("_", "!_").replace("[", "![") + "%";
        String where = """
                 WHERE (:status = '' OR b.status = :status)
                   AND (:hasDate = 0 OR b.starts_on = :date)
                   AND (:area = '' OR b.area_id = :area)
                   AND (LOWER(c.full_name) LIKE :term ESCAPE '!' OR c.phone LIKE :term ESCAPE '!'
                        OR LOWER(b.service_name) LIKE :term ESCAPE '!' OR LOWER(b.street_address) LIKE :term ESCAPE '!')
                """;
        LocalDate day = date == null ? LocalDate.of(1900, 1, 1) : date;
        long total = db.sql("SELECT COUNT(*) FROM hc_bookings b JOIN hc_accounts c ON c.id = b.customer_id" + where)
                .param("status", name(status)).param("hasDate", date == null ? 0 : 1).param("date", day)
                .param("area", areaId == null ? "" : areaId).param("term", term)
                .query(Long.class).single();
        List<Booking> items = db.sql(SELECT + where + """
                 ORDER BY b.starts_on, b.starts_time, b.id
                 OFFSET :skip ROWS FETCH NEXT :size ROWS ONLY
                """).param("status", name(status)).param("hasDate", date == null ? 0 : 1).param("date", day)
                .param("area", areaId == null ? "" : areaId).param("term", term)
                .param("skip", (long) page * size).param("size", size).query(BOOKING).list();
        return new Page<>(items, total, page, size);
    }

    List<Event> history(String bookingId) {
        return db.sql("""
                SELECT e.seq, e.action, e.from_status, e.to_status,
                       CASE WHEN e.actor_role='SYSTEM' THEN N'Hệ thống' ELSE a.full_name END AS actor_name, e.actor_role,
                       t.full_name AS technician_name, e.reason, e.created_ms
                FROM hc_booking_events e
                JOIN hc_accounts a ON a.id = e.actor_id
                LEFT JOIN hc_accounts t ON t.id = e.technician_id
                WHERE e.booking_id = CAST(? AS VARCHAR(36))
                UNION ALL
                SELECT r.seq,'RESCHEDULED',r.status,r.status,c.full_name,'CUSTOMER',t.full_name,r.reason,r.created_ms
                FROM hc_booking_reschedules r JOIN hc_accounts c ON c.id=r.actor_id
                LEFT JOIN hc_accounts t ON t.id=r.technician_id WHERE r.booking_id=CAST(? AS VARCHAR(36))
                ORDER BY seq
                """).params(bookingId, bookingId).query((rs, row) -> new Event(
                rs.getInt("seq"), rs.getString("action"),
                rs.getString("from_status") == null ? null : BookingStatus.valueOf(rs.getString("from_status")),
                BookingStatus.valueOf(rs.getString("to_status")), rs.getString("actor_name"),
                rs.getString("actor_role"), rs.getString("technician_name"), rs.getString("reason"),
                fromMillis(rs.getLong("created_ms")))).list();
    }

    /** Đơn còn mở của khách tại cùng địa chỉ và có khung giờ giao nhau, dùng để chặn gửi trùng. */
    boolean customerHasOverlap(String customerId, String addressId, LocalDateTime start, LocalDateTime end, String except) {
        return db.sql("""
                SELECT COUNT(*) FROM hc_bookings
                WHERE customer_id = :customer AND address_id = :address AND id <> :except
                  AND status IN ('PENDING', 'CONFIRMED', 'IN_PROGRESS')
                """ + OVERLAP).param("customer", customerId).param("address", addressId).param("except", except)
                .param("endOn", end.toLocalDate()).param("endTime", time(end))
                .param("startOn", start.toLocalDate()).param("startTime", time(start))
                .query(Integer.class).single() > 0;
    }

    // ---------- Ghi đơn và lịch sử ----------

    String insert(NewBooking b, Actor actor) {
        String id = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        db.sql("""
                INSERT INTO hc_bookings (id, customer_id, service_id, address_id, area_id, technician_id,
                    service_name, category_code, unit, price_vnd, duration_minutes, address_label, street_address,
                    area_name, starts_on, starts_time, ends_on, ends_time, customer_note, result_note, status,
                    revision, created_ms, updated_ms, work_kind, repair_minutes, requires_photos)
                VALUES (:id, :customer, :service, :address, :area, NULL, :serviceName, :category, :unit, :price,
                    :duration, :label, :street, :areaName, :startOn, CAST(:startTime AS TIME), :endOn,
                    CAST(:endTime AS TIME), :note, NULL, 'PENDING', 0, :now, :now, :kind, :repair, :photos)
                """).param("id", id).param("customer", b.customerId()).param("service", b.serviceId())
                .param("address", b.addressId()).param("area", b.areaId()).param("serviceName", b.serviceName())
                .param("category", b.categoryCode()).param("unit", b.unit()).param("price", b.priceVnd())
                .param("duration", b.durationMinutes()).param("label", b.addressLabel())
                .param("street", b.streetAddress()).param("areaName", b.areaName())
                .param("startOn", b.startsAt().toLocalDate()).param("startTime", time(b.startsAt()))
                .param("endOn", b.endsAt().toLocalDate()).param("endTime", time(b.endsAt()))
                .param("note", b.customerNote()).param("now", now).param("kind", b.workKind())
                .param("repair", b.repairMinutes()).param("photos", b.requiresPhotos() ? 1 : 0).update();
        recordEvent(id, BookingStatus.PENDING.action(), null, BookingStatus.PENDING, actor, null, null);
        return id;
    }

    /**
     * Chuyển trạng thái theo bảng hợp lệ của BookingStatus và ghi một dòng lịch sử.
     * Gọi sau lock() trong cùng giao dịch.
     */
    void transition(Booking b, BookingStatus target, Actor actor, String technicianId, String reason) {
        if (!b.status().canMoveTo(target)) {
            throw conflict("INVALID_TRANSITION", "Đơn đang ở trạng thái " + b.status().label()
                    + " nên không thể chuyển sang " + target.label() + ".");
        }
        workChecks.beforeTransition(b, target);
        db.sql("UPDATE hc_bookings SET status = ?, updated_ms = ? WHERE id = CAST(? AS VARCHAR(36))")
                .params(target.name(), System.currentTimeMillis(), b.id()).update();
        recordEvent(b.id(), target.action(), b.status(), target, actor, technicianId, reason);
        if (target == BookingStatus.COMPLETED || target == BookingStatus.CANCELLED) {
            releaseCalendar(b.id());
            events.publishEvent(new WorkChecks.Finished(b, target, actor));
            events.publishEvent(new PaymentChanged(b.customer().id(), b.id(), target.name()));
        }
    }

    void setTechnician(String bookingId, String technicianId) {
        db.sql("UPDATE hc_bookings SET technician_id = ?, updated_ms = ? WHERE id = CAST(? AS VARCHAR(36))")
                .params(technicianId, System.currentTimeMillis(), bookingId).update();
    }

    void setResultNote(String bookingId, String note) {
        db.sql("UPDATE hc_bookings SET result_note = ?, updated_ms = ? WHERE id = CAST(? AS VARCHAR(36))")
                .params(note, System.currentTimeMillis(), bookingId).update();
    }

    void recordEvent(String bookingId, String action, BookingStatus from, BookingStatus to, Actor actor,
                     String technicianId, String reason) {
        // Số thứ tự an toàn vì mọi thao tác ghi đều đã khóa dòng đơn trước đó.
        int seq = nextSeq(bookingId);
        db.sql("""
                INSERT INTO hc_booking_events (id, booking_id, seq, action, from_status, to_status, actor_id,
                    actor_role, technician_id, reason, created_ms)
                VALUES (:id, :booking, :seq, :action, :from, :to, :actor, :role, :technician, :reason, :now)
                """).param("id", UUID.randomUUID().toString()).param("booking", bookingId).param("seq", seq)
                .param("action", action).param("from", from == null ? null : from.name(), java.sql.Types.VARCHAR)
                .param("to", to.name()).param("actor", actor.id()).param("role", actor.automatic() ? "SYSTEM" : actor.role().name())
                .param("technician", technicianId, java.sql.Types.VARCHAR)
                .param("reason", reason, java.sql.Types.NVARCHAR)
                .param("now", System.currentTimeMillis()).update();
        notifications.booking(require(bookingId, b -> true), seq, action, actor.role());
    }

    private int nextSeq(String id) {
        return db.sql("""
                SELECT COALESCE(MAX(seq), 0) + 1 FROM (
                    SELECT seq FROM hc_booking_events WHERE booking_id=CAST(? AS VARCHAR(36))
                    UNION ALL SELECT seq FROM hc_booking_reschedules WHERE booking_id=CAST(? AS VARCHAR(36))
                ) e
                """).params(id, id).query(Integer.class).single();
    }

    Booking reschedule(Booking b, LocalDateTime start, LocalDateTime end, String reason) {
        long now = System.currentTimeMillis();
        db.sql("""
                UPDATE hc_bookings SET starts_on=?, starts_time=CAST(? AS TIME), ends_on=?, ends_time=CAST(? AS TIME),
                    updated_ms=? WHERE id=CAST(? AS VARCHAR(36))
                """).params(start.toLocalDate(), time(start), end.toLocalDate(), time(end), now, b.id()).update();
        var updated = require(b.id(), row -> true);
        if (b.technician() != null) {
            releaseCalendar(b.id());
            holdCalendar(updated, b.technician().id());
        }
        var format = DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy");
        String summary = b.startsAt().format(format) + " → " + start.format(format)
                + (reason == null || reason.isBlank() ? "" : " · " + reason.strip());
        int seq = nextSeq(b.id());
        db.sql("""
                INSERT INTO hc_booking_reschedules(id,booking_id,seq,actor_id,status,technician_id,
                    previous_start,new_start,reason,created_ms)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                """).params(UUID.randomUUID().toString(), b.id(), seq, b.customer().id(), b.status().name(),
                        b.technician() == null ? null : b.technician().id(), b.startsAt().toString(), start.toString(),
                        summary, now).update();
        notifications.booking(updated, seq, "RESCHEDULED", Role.CUSTOMER);
        return updated;
    }

    // ---------- Lịch kỹ thuật viên (hc_technician_assignment) ----------

    private static final String OVERLAP = """
              AND (starts_on < :endOn OR (starts_on = :endOn AND starts_time < CAST(:endTime AS TIME)))
              AND (ends_on > :startOn OR (ends_on = :startOn AND ends_time > CAST(:startTime AS TIME)))
            """;

    /** Mã các đơn của thợ có khung giờ giao với [start, end). Gọi sau TechnicianService.lockCalendar. */
    List<String> calendarConflicts(String technicianId, LocalDateTime start, LocalDateTime end, String exceptBooking) {
        return db.sql("""
                SELECT booking_id FROM hc_technician_assignment
                WHERE technician_id = :technician AND booking_id <> :except
                """ + OVERLAP + " ORDER BY starts_on, starts_time")
                .param("technician", technicianId).param("except", exceptBooking == null ? "" : exceptBooking)
                .param("endOn", end.toLocalDate()).param("endTime", time(end))
                .param("startOn", start.toLocalDate()).param("startTime", time(start))
                .query(String.class).list();
    }

    int jobsOn(String technicianId, LocalDate day) {
        return db.sql("SELECT COUNT(*) FROM hc_technician_assignment WHERE technician_id = ? AND starts_on = ?")
                .params(technicianId, day).query(Integer.class).single();
    }

    void holdCalendar(Booking b, String technicianId) {
        db.sql("""
                INSERT INTO hc_technician_assignment
                    (booking_id, technician_id, service_id, area_id, starts_on, starts_time, ends_on, ends_time)
                VALUES (:booking, :technician, :service, :area, :startOn, CAST(:startTime AS TIME),
                    :endOn, CAST(:endTime AS TIME))
                """).param("booking", b.id()).param("technician", technicianId).param("service", b.serviceId())
                .param("area", b.areaId()).param("startOn", b.startsAt().toLocalDate())
                .param("startTime", time(b.startsAt())).param("endOn", b.endsAt().toLocalDate())
                .param("endTime", time(b.endsAt())).update();
    }

    void moveCalendar(String bookingId, String technicianId) {
        int rows = db.sql("UPDATE hc_technician_assignment SET technician_id = ? WHERE booking_id = ?")
                .params(technicianId, bookingId).update();
        if (rows != 1) throw new IllegalStateException("Đơn " + bookingId + " không có dòng lịch để chuyển.");
    }

    private void releaseCalendar(String bookingId) {
        db.sql("DELETE FROM hc_technician_assignment WHERE booking_id = ?").param(bookingId).update();
    }

    // ---------- Tiện ích ----------

    static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn đặt lịch.");
    }

    static ResponseStatusException conflict(String code, String message) {
        var error = new ResponseStatusException(HttpStatus.CONFLICT, message);
        error.getBody().setProperty("code", code);
        return error;
    }

    private static String name(BookingStatus status) {
        return status == null ? "" : status.name();
    }

    private static String time(LocalDateTime value) {
        return value.toLocalTime().format(TIME);
    }

    private static LocalDateTime at(ResultSet rs, String day, String time) throws SQLException {
        return rs.getDate(day).toLocalDate().atTime(rs.getTime(time).toLocalTime());
    }

    private static LocalDateTime fromMillis(long ms) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), BookingPolicy.ZONE);
    }
}
