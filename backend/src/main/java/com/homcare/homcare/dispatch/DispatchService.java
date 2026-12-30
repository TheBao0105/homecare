package com.homcare.homcare.dispatch;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service("dispatchBoardService")
class DispatchService {
    static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final int MAX_PAGE_SIZE = 100;

    record Page(List<Bookings.Booking> items, long total) {}

    record Payment(String status, long amountVnd, LocalDateTime paidAt, String method, String sePayMode) {}

    record Review(int rating, String comment, LocalDateTime createdAt) {}

    record HistoryItem(LocalDateTime at, String actor, String action, String detail) {}

    record Detail(Bookings.Booking booking, List<BookingFlow.Suggestion> suggestions, Payment payment,
                  Review review, List<HistoryItem> history) {}

    private final JdbcClient db;
    private final Bookings bookings;
    private final BookingFlow flow;
    private final BookingHistory history;
    private final ApplicationEventPublisher events;

    DispatchService(JdbcClient db, Bookings bookings, BookingFlow flow, BookingHistory history,
                    ApplicationEventPublisher events) {
        this.db = db;
        this.bookings = bookings;
        this.flow = flow;
        this.history = history;
        this.events = events;
    }

    BookingFlow.Actor actor(String accountId) {
        String name = db.sql("SELECT full_name FROM hc_accounts WHERE id=?").param(accountId)
                .query(String.class).optional().orElse("Điều phối viên");
        return new BookingFlow.Actor(accountId, name);
    }

    Page list(LocalDate date, String areaId, BookingStatus status, boolean needsDispatch, int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw Problems.badRequest("Phân trang không hợp lệ.");
        }
        var where = new StringBuilder(" WHERE 1=1");
        if (needsDispatch) {
            where.append("""
                     AND b.status='PENDING' AND EXISTS (
                        SELECT 1 FROM hc_auto_assignment_attempts aa
                        WHERE aa.booking_id=b.id AND aa.outcome IN ('FAILED','MANUAL','SKIPPED')
                     )
                    """);
        }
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
        var payment = db.sql("""
                SELECT p.amount_vnd, p.paid_ms, sr.booking_id AS transfer_id, sr.sepay_mode
                FROM hc_booking_payment p
                LEFT JOIN hc_sepay_receipts sr ON sr.booking_id = p.booking_id
                WHERE p.booking_id=? AND p.status='PAID'
                """).param(id).query((rs, row) -> new Payment("PAID", rs.getLong("amount_vnd"),
                        local(rs.getObject("paid_ms", Long.class)), rs.getString("transfer_id") == null ? "CASH" : "SEPAY",
                        rs.getString("sepay_mode")))
                .optional().orElse(new Payment(booking.paymentStatus(), booking.priceVnd(), null, null, null));
        var review = db.sql("SELECT rating, comment, created_ms FROM hc_booking_review WHERE booking_id=?")
                .param(id).query((rs, row) -> new Review(rs.getInt("rating"), rs.getString("comment"),
                        local(rs.getLong("created_ms")))).optional().orElse(null);
        var items = db.sql("""
                SELECT at_ms, actor_name, action, detail, id FROM hc_booking_history WHERE booking_id=?
                UNION ALL
                SELECT e.created_ms, CASE WHEN e.actor_role='SYSTEM' THEN N'Hệ thống' ELSE a.full_name END, e.action,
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
                WHERE e.booking_id=?
                UNION ALL
                SELECT r.created_ms,c.full_name,'RESCHEDULED',r.reason,r.id
                FROM hc_booking_reschedules r JOIN hc_accounts c ON c.id=r.actor_id
                WHERE r.booking_id=? ORDER BY at_ms, id
                """).params(id, id, id).query((rs, row) -> new HistoryItem(local(rs.getLong("at_ms")),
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

    /** Cash and bank transfers share the same one-payment-per-order constraint. */
    @Transactional
    void recordPayment(String id, Long amountVnd, BookingFlow.Actor actor) {
        recordPayment(bookings.lockForPayment(id), amountVnd, actor, null);
    }

    @Transactional
    void collectForJob(String id, String technicianId) {
        var booking = bookings.lockForPayment(id);
        if (!technicianId.equals(booking.technicianId())) {
            throw Problems.notFound("Không tìm thấy công việc.");
        }
        recordPayment(booking, null, actor(technicianId), null);
    }

    @Transactional
    void recordSePay(String id, long amountVnd, long transactionId, SePayConfig.Mode mode) {
        String actor = mode == SePayConfig.Mode.TEST ? "SePay (mô phỏng)" : "SePay";
        recordPayment(bookings.lockForPayment(id), amountVnd, new BookingFlow.Actor(null, actor), transactionId);
    }

    private void recordPayment(Bookings.Booking booking, Long amountVnd, BookingFlow.Actor actor, Long sePayTransactionId) {
        String id = booking.id();
        if ("FREE".equals(booking.paymentStatus())) {
            throw Problems.conflict("FREE_REWORK", "Đơn bảo hành miễn phí không phát sinh khoản thu.");
        }
        if ("PAID".equals(booking.paymentStatus())) {
            throw Problems.conflict("ALREADY_PAID", "Đơn này đã được ghi nhận thanh toán.");
        }
        if (!booking.status().payable(booking.paymentStatus(), booking.priceVnd())) {
            throw Problems.conflict("NOT_PAYABLE", "Đơn đã hủy hoặc không phát sinh chi phí.");
        }
        if (sePayTransactionId == null && !booking.cashRequested()) {
            throw Problems.conflict("CASH_NOT_REQUESTED", "Khách chưa gửi yêu cầu thanh toán tiền mặt.");
        }
        long amount = amountVnd == null ? booking.priceVnd() : amountVnd;
        if (amount != booking.priceVnd() && (sePayTransactionId != null || "SURVEY".equals(booking.workKind())
                || "REPAIR".equals(booking.workKind()))) {
            throw Problems.conflict("AMOUNT_MISMATCH", "Số tiền thu phải khớp số tiền của đơn.");
        }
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
        String source = sePayTransactionId == null ? "tại nhà" : "qua SePay, giao dịch " + sePayTransactionId;
        history.record(id, actor, "PAID", "Ghi nhận đã thu "
                + String.format(Locale.forLanguageTag("vi-VN"), "%,d", amount) + " ₫ " + source + ".");
        events.publishEvent(new PaymentChanged.Staff(id, booking.technicianId()));
        events.publishEvent(new PaymentChanged(booking.customerId(), id, "PAID"));
    }

    static LocalDateTime local(Long epochMs) {
        return epochMs == null ? null : LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMs), VIETNAM);
    }
}
