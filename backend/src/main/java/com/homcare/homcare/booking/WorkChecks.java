package com.homcare.homcare.booking;

import com.homcare.homcare.booking.BookingStore.Booking;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Shared guard for technicians, the account API and manual dispatch. */
@Component
class WorkChecks {
    record Finished(Booking booking, BookingStatus target, Actor actor) {}

    private final JdbcClient db;
    WorkChecks(JdbcClient db) { this.db = db; }

    void beforeTransition(Booking b, BookingStatus next) {
        if (next == BookingStatus.CANCELLED && "PAID".equals(b.paymentStatus())) {
            throw BookingStore.conflict("ALREADY_PAID",
                    "Lịch đã thanh toán. Vui lòng liên hệ HomeCare để xử lý khoản đã thu trước khi hủy.");
        }
        if (next != BookingStatus.IN_PROGRESS && next != BookingStatus.COMPLETED) return;
        boolean start = next == BookingStatus.IN_PROGRESS;
        if (b.requiresPhotos()) {
            String kind = start ? "BEFORE" : "AFTER";
            int count = db.sql("""
                    SELECT COUNT(*) FROM hc_booking_attachments WHERE booking_id=? AND owner_id=? AND kind=?
                    """).params(b.id(), b.technician().id(), kind).query(Integer.class).single();
            if (count == 0) throw BookingStore.conflict("PHOTO_REQUIRED", start
                    ? "Thợ cần nộp ảnh hiện trạng trước khi bắt đầu." : "Thợ cần nộp ảnh kết quả trước khi hoàn tất.");
        }
        if ("SURVEY".equals(b.workKind()) && !start) {
            if (db.sql("SELECT COUNT(*) FROM hc_quotes WHERE booking_id=? AND status<>'SUPERSEDED'")
                    .param(b.id()).query(Integer.class).single() != 1) {
                throw BookingStore.conflict("QUOTE_REQUIRED", "Cần gửi báo giá trước khi hoàn tất khảo sát.");
            }
        }
        if ("REPAIR".equals(b.workKind())) {
            int approved = db.sql("""
                    SELECT COUNT(*) FROM hc_repair_bookings r JOIN hc_quotes q ON r.quote_id=q.id
                    WHERE r.repair_id=? AND q.status IN ('APPROVED','PARTIALLY_APPROVED') AND q.approved_vnd=?
                    """).params(b.id(), b.priceVnd()).query(Integer.class).single();
            if (approved != 1) throw BookingStore.conflict("QUOTE_REQUIRED", "Đơn sửa chưa có báo giá được duyệt.");
        }
        if ("REWORK".equals(b.workKind()) && (b.priceVnd() != 0 || db.sql("""
                SELECT COUNT(*) FROM hc_reworks r JOIN hc_complaints c ON r.complaint_id=c.id
                WHERE r.booking_id=? AND c.decision='APPROVED'
                """).param(b.id()).query(Integer.class).single() != 1)) {
            throw BookingStore.conflict("WARRANTY_REQUIRED", "Chưa có quyết định làm lại miễn phí.");
        }
        if ((!start || b.cashRequested()) && b.priceVnd() > 0 && "UNPAID".equals(b.paymentStatus())) {
            throw BookingStore.conflict("PAYMENT_REQUIRED",
                    "Cần xác nhận đã nhận tiền mặt hoặc chờ chuyển khoản trước khi tiếp tục.");
        }
    }
}
