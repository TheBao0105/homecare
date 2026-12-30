package com.homcare.homcare.dispatch;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Read model of hc_bookings shared by the dispatch board, the customer view and the dispatch flow. */
@Component
public class Bookings {
    public record Booking(String id, String customerId, String customerName, String customerPhone,
                          String serviceId, String serviceName, String areaId, String areaName,
                          String addressText, LocalDateTime startsAt, LocalDateTime endsAt,
                          int durationMinutes, BookingStatus status, String technicianId,
                          String technicianName, long priceVnd, String paymentStatus, boolean cashRequested, int revision, String customerNote,
                          String technicianNote, String workKind, boolean requiresPhotos, int photoCount) {}

    static final String SELECT = """
            SELECT b.id, b.customer_id, c.full_name AS customer_name, c.phone AS customer_phone,
                   b.service_id, b.service_name, b.area_id, b.area_name, b.street_address AS address_text,
                   b.starts_on, b.starts_time, b.duration_minutes, b.status, b.technician_id,
                   t.full_name AS technician_name, b.price_vnd,
                   CASE WHEN b.work_kind='REWORK' THEN 'FREE' ELSE COALESCE(p.status,'UNPAID') END AS payment_status,
                   CASE WHEN b.cash_requested_ms IS NOT NULL AND b.status <> 'CANCELLED'
                        AND COALESCE(p.status,'UNPAID')='UNPAID' THEN 1 ELSE 0 END AS cash_requested, b.revision,
                   b.customer_note, b.result_note AS technician_note, b.work_kind, b.requires_photos,
                   (SELECT COUNT(*) FROM hc_booking_attachments f WHERE f.booking_id=b.id AND f.complaint_id IS NULL) AS photo_count
            """;
    static final String FROM = """
            FROM hc_bookings b
            JOIN hc_accounts c ON c.id = b.customer_id
            LEFT JOIN hc_accounts t ON t.id = b.technician_id
            LEFT JOIN hc_booking_payment p ON p.booking_id = b.id
            """;

    static final RowMapper<Booking> MAPPER = (rs, row) -> {
        LocalDateTime start = rs.getDate("starts_on").toLocalDate().atTime(rs.getTime("starts_time").toLocalTime());
        int minutes = rs.getInt("duration_minutes");
        return new Booking(rs.getString("id"), rs.getString("customer_id"), rs.getString("customer_name"),
                rs.getString("customer_phone"), rs.getString("service_id"), rs.getString("service_name"),
                rs.getString("area_id"), rs.getString("area_name"), rs.getString("address_text"),
                start, start.plusMinutes(minutes), minutes, BookingStatus.fromDatabase(rs.getString("status")),
                rs.getString("technician_id"), rs.getString("technician_name"), rs.getLong("price_vnd"),
                rs.getString("payment_status"), rs.getBoolean("cash_requested"), rs.getInt("revision"), rs.getString("customer_note"),
                rs.getString("technician_note"), rs.getString("work_kind"), rs.getBoolean("requires_photos"),
                rs.getInt("photo_count"));
    };

    private final JdbcClient db;

    Bookings(JdbcClient db) {
        this.db = db;
    }

    public List<Booking> jobs(String technicianId) {
        return db.sql(Bookings.SELECT + Bookings.FROM + """
                 WHERE b.technician_id = ? AND b.status IN ('CONFIRMED','IN_PROGRESS')
                 ORDER BY b.starts_on, b.starts_time, b.id
                """).param(technicianId).query(Bookings.MAPPER).list();
    }

    public Optional<Booking> find(String id) {
        return db.sql(SELECT + FROM + " WHERE b.id = ?").param(id).query(MAPPER).optional();
    }

    /** Serialize payment with cancellation and assignment without invalidating a reschedule form. */
    Booking lockForPayment(String id) {
        if (id.length() > 36 || db.sql("UPDATE hc_bookings SET revision=revision WHERE id=CAST(? AS VARCHAR(36))")
                .param(id).update() != 1) throw Problems.notFound("Không tìm thấy đơn.");
        return require(id);
    }

    public Booking require(String id) {
        return find(id).orElseThrow(() -> Problems.notFound("Không tìm thấy đơn."));
    }
}
