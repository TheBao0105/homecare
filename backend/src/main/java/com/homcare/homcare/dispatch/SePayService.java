package com.homcare.homcare.dispatch;

import java.security.SecureRandom;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class SePayService {
    record Checkout(String bookingId, SePayConfig.Mode mode, String bank, String account,
                    long amountVnd, String content, String qrUrl) {}
    record Transfer(long id, String gateway, String accountNumber, String subAccount, String type, String code,
                    long amount) {}

    private final JdbcClient db;
    private final Bookings bookings;
    private final DispatchService dispatch;
    private final SecureRandom random = new SecureRandom();
    private final SePayConfig config;

    SePayService(JdbcClient db, Bookings bookings, DispatchService dispatch, SePayConfig config) {
        this.db = db;
        this.bookings = bookings;
        this.dispatch = dispatch;
        this.config = config;
    }

    SePayConfig.Mode mode() {
        return config.mode;
    }

    boolean canPay(BookingStatus status, String payment, long price) {
        return config.enabled() && status.payable(payment, price);
    }

    @Transactional
    Checkout checkout(String customerId, String id) {
        var booking = bookings.lockForPayment(id);
        if (!customerId.equals(booking.customerId())) throw Problems.notFound("Không tìm thấy đơn.");
        if (!canPay(booking.status(), booking.paymentStatus(), booking.priceVnd())) {
            throw Problems.conflict("NOT_PAYABLE", "Đơn này không thể thanh toán qua SePay.");
        }
        String code = codeFor(id).orElseGet(() -> createCode(id));
        String recipient = config.va.isEmpty() ? config.account : config.va;
        String content = config.bank.equalsIgnoreCase("VietinBank") ? "SEVQR " + code : code;
        // A VietQR for a copied account would still transfer real money in a banking app.
        String qr = mode() == SePayConfig.Mode.LIVE
                ? "https://vietqr.app/img?acc=" + recipient + "&bank=" + config.bank
                    + "&amount=" + booking.priceVnd() + "&des=" + content.replace(" ", "%20") + "&template=compact"
                : null;
        return new Checkout(id, mode(), config.bank, recipient, booking.priceVnd(), content, qr);
    }

    private Optional<String> codeFor(String id) {
        return db.sql("SELECT payment_code FROM hc_sepay_requests WHERE booking_id=?")
                .param(id).query(String.class).optional();
    }

    private String createCode(String id) {
        String code = "HC" + random.nextLong(100_000_000_000L, 1_000_000_000_000L);
        try {
            db.sql("INSERT INTO hc_sepay_requests(booking_id,payment_code) VALUES(?,?)").params(id, code).update();
            return code;
        } catch (DuplicateKeyException concurrentRequest) {
            return codeFor(id).orElseThrow(() -> Problems.conflict("RETRY_QR", "Vui lòng tạo lại mã QR."));
        }
    }

    @Transactional
    void receive(Transfer transfer) {
        if (!config.enabled() || !config.bank.equalsIgnoreCase(transfer.gateway()) || !config.account.equals(transfer.accountNumber())
                || !config.va.equals(transfer.subAccount()) || !"in".equals(transfer.type()) || transfer.id() <= 0
                || transfer.amount() <= 0 || !transfer.code().matches("HC[0-9]{12}")) {
            throw Problems.badRequest("Giao dịch SePay không hợp lệ.");
        }
        String bookingId = db.sql("SELECT booking_id FROM hc_sepay_requests WHERE payment_code=?")
                .param(transfer.code()).query(String.class).optional()
                .orElseThrow(() -> Problems.notFound("Không tìm thấy mã thanh toán."));
        // Reserve the transfer and record the payment in one transaction. A mismatch rolls back both.
        try {
            db.sql("INSERT INTO hc_sepay_receipts(transaction_id,booking_id,sepay_mode) VALUES(?,?,?)")
                    .params(transfer.id(), bookingId, mode().name()).update();
        } catch (DuplicateKeyException duplicate) {
            if (db.sql("""
                    SELECT COUNT(*) FROM hc_sepay_receipts r JOIN hc_booking_payment p ON p.booking_id=r.booking_id
                    WHERE r.transaction_id=? AND r.booking_id=? AND p.amount_vnd=? AND p.status='PAID'
                      AND (r.sepay_mode=? OR r.sepay_mode IS NULL)
                    """).params(transfer.id(), bookingId, transfer.amount(), mode().name())
                    .query(Integer.class).single() == 1) return;
            throw Problems.conflict("DUPLICATE_PAYMENT", "Giao dịch hoặc đơn đã được ghi nhận.");
        }
        dispatch.recordSePay(bookingId, transfer.amount(), transfer.id(), mode());
    }
}
