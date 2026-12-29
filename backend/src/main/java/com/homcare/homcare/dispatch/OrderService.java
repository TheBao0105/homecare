package com.homcare.homcare.dispatch;

import java.time.LocalDateTime;
import java.util.List;

import com.homcare.homcare.booking.BookingPolicy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What a customer sees about their own orders, and the one-time review of a completed order. */
@Service
class OrderService {
    record Review(int rating, String comment, LocalDateTime createdAt) {}

    record Order(String id, String serviceName, String areaName, String addressText, LocalDateTime startsAt,
                 LocalDateTime endsAt, BookingStatus status, String technicianName, long priceVnd,
                 String paymentStatus, Review review, boolean canReview, boolean canCancel) {}

    private final JdbcClient db;
    private final BookingHistory history;

    private final BookingPolicy policy;

    OrderService(JdbcClient db, BookingHistory history, BookingPolicy policy) {
        this.policy = policy;
        this.db = db;
        this.history = history;
    }

    List<Order> list(String customerId) {
        return db.sql("""
                SELECT b.id, b.service_name, b.area_name, b.street_address AS address_text, b.starts_on, b.starts_time,
                       b.duration_minutes, b.status, t.full_name AS technician_name, b.price_vnd,
                       COALESCE(p.status,'UNPAID') AS payment_status,
                       r.rating, r.comment, r.created_ms
                FROM hc_bookings b
                LEFT JOIN hc_accounts t ON t.id = b.technician_id
                LEFT JOIN hc_booking_payment p ON p.booking_id = b.id
                LEFT JOIN hc_booking_review r ON r.booking_id = b.id
                WHERE b.customer_id = ?
                ORDER BY b.starts_on DESC, b.starts_time DESC, b.id
                OFFSET 0 ROWS FETCH NEXT 100 ROWS ONLY
                """).param(customerId).query((rs, row) -> {
            var start = rs.getDate("starts_on").toLocalDate().atTime(rs.getTime("starts_time").toLocalTime());
            var status = BookingStatus.fromDatabase(rs.getString("status"));
            Review review = rs.getObject("rating") == null ? null : new Review(rs.getInt("rating"),
                    rs.getString("comment"), DispatchService.local(rs.getLong("created_ms")));
            return new Order(rs.getString("id"), rs.getString("service_name"), rs.getString("area_name"),
                    rs.getString("address_text"), start, start.plusMinutes(rs.getInt("duration_minutes")), status,
                    rs.getString("technician_name"), rs.getLong("price_vnd"), rs.getString("payment_status"),
                    review, status == BookingStatus.COMPLETED && review == null,
                    policy.customerMayCancel(com.homcare.homcare.booking.BookingStatus.valueOf(rs.getString("status")), start));
        }).list();
    }

    @Transactional
    void review(String customerId, String customerName, String bookingId, int rating, String comment) {
        // An order of another customer looks the same as a missing order.
        var status = db.sql("SELECT status FROM hc_bookings WHERE id=? AND customer_id=?")
                .params(bookingId, customerId).query(String.class).optional()
                .orElseThrow(() -> Problems.notFound("Không tìm thấy đơn."));
        if (!BookingStatus.COMPLETED.name().equals(status)) {
            throw Problems.conflict("BOOKING_NOT_COMPLETED", "Chỉ đánh giá được đơn đã hoàn thành.");
        }
        String text = comment == null || comment.isBlank() ? null : comment.strip();
        try {
            db.sql("""
                    INSERT INTO hc_booking_review(booking_id,customer_id,rating,comment,created_ms)
                    VALUES(?,?,?,?,?)
                    """).params(bookingId, customerId, rating, text, System.currentTimeMillis()).update();
        } catch (DuplicateKeyException exception) {
            throw Problems.conflict("ALREADY_REVIEWED", "Bạn đã đánh giá đơn này.");
        }
        history.record(bookingId, new BookingFlow.Actor(customerId, customerName), "REVIEWED",
                "Khách đánh giá " + rating + "/5 sao.");
    }
}
