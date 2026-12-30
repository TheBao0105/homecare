package com.homcare.homcare.booking;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

import com.homcare.homcare.account.AccountService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Writes participate in the caller's transaction. The event id is unique per recipient. */
@Service
class Notifications {
    record Item(String id, String type, String bookingId, String complaintId, String message, long createdMs, boolean read) {}
    record Inbox(List<Item> items, int unread, int total) {}

    private final JdbcClient db;

    Notifications(JdbcClient db) {
        this.db = db;
    }

    void send(String recipient, String event, String type, String booking, String message) {
        send(recipient, event, type, booking, message, null);
    }

    void send(String recipient, String event, String type, String booking, String message, String complaint) {
        if (recipient == null) return;
        db.sql("""
                INSERT INTO hc_notifications(id,recipient_id,event_key,event_type,booking_id,message,created_ms,complaint_id)
                SELECT :id,:recipient,:event,:type,:booking,:message,:now,:complaint
                WHERE NOT EXISTS (
                    SELECT 1 FROM hc_notifications
                    WHERE recipient_id=CAST(:recipient AS VARCHAR(36)) AND event_key=CAST(:event AS VARCHAR(130))
                )
                """).param("id", UUID.randomUUID().toString()).param("recipient", recipient).param("event", event)
                .param("type", type).param("booking", booking, java.sql.Types.VARCHAR)
                .param("complaint", complaint, java.sql.Types.VARCHAR)
                .param("message", message).param("now", System.currentTimeMillis()).update();
    }

    void admins(String event, String type, String booking, String message) {
        admins(event, type, booking, message, null);
    }

    void admins(String event, String type, String booking, String message, String complaint) {
        db.sql("SELECT id FROM hc_accounts WHERE account_role='ADMIN' AND enabled=1")
                .query(String.class).list().forEach(id -> send(id, event, type, booking, message, complaint));
    }

    void cashRequested(BookingStore.Booking booking, String technician) {
        String key = booking.id() + ":cash";
        String message = "Khách yêu cầu thanh toán tiền mặt · " + booking.serviceName()
                + ". Mở đơn để xác nhận sau khi nhận đủ tiền.";
        admins(key, "CASH_REQUESTED", booking.id(), message);
        send(technician, key, "CASH_REQUESTED", booking.id(), message);
    }

    void booking(BookingStore.Booking b, int seq, String action, AccountService.Role actorRole) {
        String event = b.id() + ":" + seq;
        String text = switch (action) {
            case "CREATED" -> "Đã tiếp nhận yêu cầu";
            case "ASSIGNED" -> "Đã phân công " + b.technician().fullName();
            case "REASSIGNED" -> "Đã đổi thợ sang " + b.technician().fullName();
            case "RESCHEDULED" -> "Đã đổi giờ hẹn";
            case "CANCELLED" -> "Đã hủy lịch";
            case "COMPLETED" -> "Đã hoàn thành";
            default -> null;
        };
        if (text == null) return;
        String message = text + " · " + b.serviceName() + " · "
                + b.startsAt().format(DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy"));
        if (b.cashRequested() && (action.equals("ASSIGNED") || action.equals("REASSIGNED"))) {
            cashRequested(b, b.technician().id());
        }
        send(b.customer().id(), event, action, b.id(), message);
        if (b.technician() != null) send(b.technician().id(), event, action, b.id(), message);
        if (!action.equals("ASSIGNED") && !(action.equals("COMPLETED") && actorRole == AccountService.Role.ADMIN)) {
            admins(event, action, b.id(), message);
        }
    }

    Inbox inbox(String recipient, int page, int size) {
        var items = db.sql("""
                SELECT n.id,n.event_type,n.booking_id,n.complaint_id,n.message,n.created_ms,n.read_ms FROM hc_notifications n
                WHERE n.recipient_id=? ORDER BY n.created_ms DESC, n.id
                OFFSET ? ROWS FETCH NEXT ? ROWS ONLY
                """).params(recipient, (long) page * size, size)
                .query((rs, row) -> new Item(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getLong(6), rs.getObject(7) != null)).list();
        return db.sql("""
                SELECT COUNT(*)-COUNT(read_ms), COUNT(*) FROM hc_notifications WHERE recipient_id=?
                """).param(recipient).query((rs, row) -> new Inbox(items, rs.getInt(1), rs.getInt(2))).single();
    }

    void revoke(String technicianId, String bookingId, String event) {
        db.sql("UPDATE hc_notifications SET booking_id=NULL WHERE recipient_id=? AND booking_id=?")
                .params(technicianId, bookingId).update();
        send(technicianId, event, "REVOKED", null,
                "Điều phối viên đã chuyển công việc " + bookingId.substring(0, 8) + " cho thợ khác.");
    }

    @Transactional
    public void read(String userId, UUID id) {
        if (db.sql("UPDATE hc_notifications SET read_ms=COALESCE(read_ms,?) WHERE id=? AND recipient_id=?")
                .params(System.currentTimeMillis(), id.toString(), userId).update() == 0) {
            throw BookingStore.notFound();
        }
    }
}

@RestController
@RequestMapping("/api/account/notifications")
class NotificationController {
    private final Notifications notifications;
    NotificationController(Notifications notifications) { this.notifications = notifications; }

    @GetMapping
    Notifications.Inbox list(@AuthenticationPrincipal AccountService.Login login,
                             @RequestParam(defaultValue = "0") @Min(0) int page,
                             @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return notifications.inbox(login.accountId(), page, size);
    }

    @PatchMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id) {
        notifications.read(login.accountId(), id);
    }
}
