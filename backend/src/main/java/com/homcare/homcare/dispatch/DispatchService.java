package com.homcare.homcare.dispatch;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service("dispatchBoardService")
class DispatchService {
    static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final int MAX_PAGE_SIZE = 100;

    record Page(List<Bookings.Booking> items, long total) {}

    record Payment(String status, long amountVnd, LocalDateTime paidAt) {}

    record Review(int rating, String comment, LocalDateTime createdAt) {}

    record HistoryItem(LocalDateTime at, String actor, String action, String detail) {}

    record Detail(Bookings.Booking booking, List<BookingFlow.Suggestion> suggestions, Payment payment,
                  Review review, List<HistoryItem> history) {}

    private final JdbcClient db;
    private final Bookings bookings;
    private final BookingFlow flow;
    private final BookingHistory history;

    DispatchService(JdbcClient db, Bookings bookings, BookingFlow flow, BookingHistory history) {
        this.db = db;
        this.bookings = bookings;
        this.flow = flow;
        this.history = history;
    }

    BookingFlow.Actor actor(String accountId) {
        String name = db.sql("SELECT full_name FROM hc_accounts WHERE id=?").param(accountId)
                .query(String.class).optional().orElse("Điều phối viên");
        return new BookingFlow.Actor(accountId, name);
    }

    Page list(LocalDate date, String areaId, BookingStatus status, int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw Problems.badRequest("Phân trang không hợp lệ.");
        }
        var where = new StringBuilder(" WHERE 1=1");
        var params = new LinkedHashMap<String, Object>();
        if (date != null) {
            where.append(" AND b.starts_on = :date");
            params.put("date", date);
        }
        if (areaId != null && !areaId.isBlank()) {
            where.append(" AND b.area_id = :area");
            params.put("area", areaId);
        }
        if (status != null) {
            where.append(" AND b.status = :status");
            params.put("status", status.databaseValue());
        }
        long total = db.sql("SELECT COUNT(*) FROM hc_bookings b" + where).params(params)
                .query(Long.class).single();
        params.put("skip", (long) page * size);
        params.put("size", size);
        List<Bookings.Booking> items = db.sql(Bookings.SELECT + Bookings.FROM + where + """
                 ORDER BY b.starts_on, b.starts_time, b.id OFFSET :skip ROWS FETCH NEXT :size ROWS ONLY
                """).params(params).query(Bookings.MAPPER).list();
        return new Page(items, total);
    }

    Detail detail(String id) {
        var booking = bookings.require(id);
        var payment = db.sql("SELECT status, amount_vnd, paid_ms FROM hc_booking_payment WHERE booking_id=?")
                .param(id).query((rs, row) -> new Payment(rs.getString("status"), rs.getLong("amount_vnd"),
                        local(rs.getObject("paid_ms") == null ? null : rs.getLong("paid_ms"))))
                .optional().orElse(new Payment("UNPAID", booking.priceVnd(), null));
        var review = db.sql("SELECT rating, comment, created_ms FROM hc_booking_review WHERE booking_id=?")
                .param(id).query((rs, row) -> new Review(rs.getInt("rating"), rs.getString("comment"),
                        local(rs.getLong("created_ms")))).optional().orElse(null);
        var items = db.sql("""
                SELECT at_ms, actor_name, action, detail, id FROM hc_booking_history WHERE booking_id=?
                UNION ALL
                SELECT e.created_ms, a.full_name, e.action,
                       CASE e.action
                           WHEN 'CREATED' THEN N'Khách đặt lịch'
                           WHEN 'ASSIGNED' THEN CONCAT(N'Phân công ', t.full_name)
                           WHEN 'REASSIGNED' THEN CONCAT(N'Đổi sang ', t.full_name, N'. Lý do: ', e.reason)
                           WHEN 'STARTED' THEN N'Bắt đầu thực hiện'
                           WHEN 'COMPLETED' THEN N'Hoàn thành đơn'
                           WHEN 'CANCELLED' THEN CONCAT(N'Hủy đơn. Lý do: ', e.reason)
                           ELSE e.action
                       END, e.id
                FROM hc_booking_events e
                JOIN hc_accounts a ON a.id = e.actor_id
                LEFT JOIN hc_accounts t ON t.id = e.technician_id
                WHERE e.booking_id=? ORDER BY at_ms, id
                """).params(id, id).query((rs, row) -> new HistoryItem(local(rs.getLong("at_ms")),
                rs.getString("actor_name"), rs.getString("action"), rs.getString("detail"))).list();
        return new Detail(booking, flow.suggest(id), payment, review, items);
    }

    @Transactional
    void assign(String id, String technicianId, BookingFlow.Actor actor) {
        flow.assign(id, technicianId, actor);
    }

    @Transactional
    void reassign(String id, String technicianId, String reason, BookingFlow.Actor actor) {
        flow.reassign(id, technicianId, reason, actor);
    }

    @Transactional
    void advance(String id, BookingStatus next, String reason, BookingFlow.Actor actor) {
        flow.advance(id, next, reason, actor);
    }

    /** Records cash collected at the customer's home. Allowed once, and only for a completed order. */
    @Transactional
    void recordPayment(String id, Long amountVnd, BookingFlow.Actor actor) {
        var booking = bookings.require(id);
        if (booking.status() != BookingStatus.COMPLETED) {
            throw Problems.conflict("BOOKING_NOT_COMPLETED", "Chỉ ghi nhận tiền thu sau khi đơn hoàn thành.");
        }
        long amount = amountVnd == null ? booking.priceVnd() : amountVnd;
        long now = System.currentTimeMillis();
        int changed = db.sql("""
                UPDATE hc_booking_payment SET status='PAID', amount_vnd=?, paid_ms=?, recorded_by=?
                WHERE booking_id=? AND status='UNPAID'
                """).params(amount, now, actor.id(), id).update();
        if (changed == 0) {
            try {
                db.sql("""
                        INSERT INTO hc_booking_payment(booking_id,status,amount_vnd,paid_ms,recorded_by)
                        VALUES(?,?,?,?,?)
                        """).params(id, "PAID", amount, now, actor.id()).update();
            } catch (DuplicateKeyException exception) {
                throw Problems.conflict("ALREADY_PAID", "Đơn này đã được ghi nhận thanh toán.");
            }
        }
        history.record(id, actor, "PAID", "Ghi nhận đã thu "
                + String.format(Locale.forLanguageTag("vi-VN"), "%,d", amount) + " ₫ tại nhà.");
    }

    static LocalDateTime local(Long epochMs) {
        return epochMs == null ? null : LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMs), VIETNAM);
    }
}
