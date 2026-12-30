package com.homcare.homcare.booking;

import java.util.List;
import java.util.UUID;

import com.homcare.homcare.account.AccountService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

/** Reserve the worker in the booking transaction. Older queued orders can still be retried. */
@Service
class AutoAssignment {
    record Queued(String id, String bookingId, String requestedBy) {}
    record Attempt(String id, String outcome, String detail, String technicianId, long createdMs) {}
    record Overview(boolean enabled, List<Attempt> attempts) {}

    private static final Logger LOG = LoggerFactory.getLogger(AutoAssignment.class);
    private final JdbcClient db;
    private final BookingStore store;
    private final DispatchService dispatch;
    private final Notifications notifications;
    private final TransactionTemplate tx;

    AutoAssignment(JdbcClient db, BookingStore store, DispatchService dispatch, Notifications notifications,
                   PlatformTransactionManager transactions) {
        this.db = db;
        this.store = store;
        this.dispatch = dispatch;
        this.notifications = notifications;
        tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    String create(BookingStore.NewBooking visit, Actor customer) {
        // Take the calendar lock before writing events that another booking transaction might read.
        String technician = dispatch.reserveTechnician(visit, null);
        if (technician == null) throw AvailabilityService.slotUnavailable();
        String id = store.insert(visit, customer);
        confirm(enqueue(id, customer.id()), technician, customer);
        return id;
    }

    void reservePending(BookingStore.Booking booking, Actor customer) {
        String technician = dispatch.reserveTechnician(booking, booking.id());
        if (technician == null) throw AvailabilityService.slotUnavailable();
        confirm(enqueue(booking.id(), customer.id()), technician, customer);
    }

    private void confirm(Queued request, String technician, Actor actor) {
        var booking = store.lock(request.bookingId, b -> b.status() == BookingStatus.PENDING);
        dispatch.confirm(booking, new Actor(actor.id(), actor.role(), true), technician);
        finish(request, "ASSIGNED", "Đã chọn thợ phù hợp, ưu tiên người ít việc trong ngày.", technician);
    }

    private Queued enqueue(String order, String actor) {
        var request = new Queued(UUID.randomUUID().toString(), order, actor);
        db.sql("""
                INSERT INTO hc_auto_assignment_attempts(id,booking_id,requested_by,outcome,detail,created_ms)
                VALUES (?,?,?,'QUEUED',N'Đang tìm thợ',?)
                """).params(request.id, order, actor, System.currentTimeMillis()).update();
        return request;
    }

    @Scheduled(initialDelay = 30000, fixedDelay = 60000)
    public void resumeInterrupted() {
        db.sql("""
                SELECT id,booking_id,requested_by FROM hc_auto_assignment_attempts
                WHERE outcome='QUEUED' AND created_ms<? ORDER BY created_ms OFFSET 0 ROWS FETCH NEXT 50 ROWS ONLY
                """).param(System.currentTimeMillis() - 30000)
                .query((rs, i) -> new Queued(rs.getString(1), rs.getString(2), rs.getString(3)))
                .list().forEach(this::run);
    }

    private void run(Queued request) {
        try {
            tx.executeWithoutResult(status -> {
                var booking = store.lockCurrent(request.bookingId, b -> true);
                if (!db.sql("SELECT outcome FROM hc_auto_assignment_attempts WHERE id=?")
                        .param(request.id).query(String.class).single().equals("QUEUED")) return;
                if (booking.status() != BookingStatus.PENDING) {
                    finish(request, "SKIPPED", "Đơn không còn chờ phân công.", null);
                    return;
                }
                String technician = dispatch.reserveTechnician(booking, booking.id());
                if (technician == null) {
                    finish(request, "MANUAL", "Không còn thợ phù hợp. Cần điều phối thủ công.", null);
                    return;
                }
                var role = db.sql("SELECT account_role FROM hc_accounts WHERE id=?").param(request.requestedBy)
                        .query(String.class).single();
                confirm(request, technician, new Actor(request.requestedBy, AccountService.Role.valueOf(role)));
            });
        } catch (RuntimeException failure) {
            LOG.warn("Automatic assignment failed for {}", request.bookingId, failure);
            try {
                tx.executeWithoutResult(status -> finish(request, "FAILED",
                        "Chưa thể tự động phân công. Hãy thử lại hoặc giao thủ công.", null));
            } catch (RuntimeException deferred) {
                LOG.warn("Will recover queued assignment {}", request.id, deferred);
            }
        }
    }

    private void finish(Queued request, String outcome, String detail, String technician) {
        int changed = db.sql("""
                UPDATE hc_auto_assignment_attempts SET outcome=:state, detail=:detail, technician_id=:tech, finished_ms=:now
                WHERE id=:id AND outcome='QUEUED'
                """).param("state", outcome).param("detail", detail).param("tech", technician, java.sql.Types.VARCHAR)
                .param("now", System.currentTimeMillis()).param("id", request.id).update();
        if (changed == 1 && (outcome.equals("MANUAL") || outcome.equals("FAILED"))) {
            notifications.admins(request.id, "AUTO_FAILED", request.bookingId, detail);
        }
    }

    Overview overview(String id) {
        store.require(id, b -> true);
        var attempts = db.sql("""
                SELECT id,outcome,detail,technician_id,created_ms FROM hc_auto_assignment_attempts
                WHERE booking_id=? ORDER BY created_ms DESC,id
                """).param(id).query((rs, row) -> new Attempt(rs.getString(1), rs.getString(2),
                        rs.getString(3), rs.getString(4), rs.getLong(5))).list();
        return new Overview(true, attempts);
    }

    Overview retry(String id, String actor) {
        var order = store.require(id, b -> true);
        if (order.status() != BookingStatus.PENDING) {
            throw BookingStore.conflict("INVALID_TRANSITION", "Chỉ thử lại khi đơn còn chờ phân công.");
        }
        run(enqueue(id, actor));
        return overview(id);
    }
}

@RestController
@RequestMapping("/api/admin/bookings/{id}/auto-assign")
class AutoAssignmentController {
    private final AutoAssignment auto;
    AutoAssignmentController(AutoAssignment auto) { this.auto = auto; }

    @GetMapping
    AutoAssignment.Overview overview(@PathVariable UUID id) {
        return auto.overview(id.toString());
    }

    @PostMapping
    AutoAssignment.Overview retry(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id) {
        return auto.retry(id.toString(), login.accountId());
    }
}
