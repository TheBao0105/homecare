package com.homcare.homcare;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Dispatch, home payment, review and dashboard, driven through the HTTP API like a real browser. */
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${HOMECARE_TEST_DB_URL:jdbc:h2:mem:homecare-test;DB_CLOSE_DELAY=-1}",
        "spring.datasource.username=${HOMECARE_TEST_DB_USERNAME:sa}",
        "spring.datasource.password=${HOMECARE_TEST_DB_PASSWORD:}",
        "HOMECARE_ADMIN_EMAIL=administrator@example.test",
        "HOMECARE_ADMIN_PASSWORD=initial-admin-test-password",
        "homecare.sepay.enabled=true", "homecare.sepay.bank=MBBank", "homecare.sepay.account=0012345678",
        "homecare.sepay.va=", "homecare.sepay.mode=TEST", "homecare.sepay.ngrok-domain=",
        "homecare.sepay.test-webhook-secret=test-only-hmac-key", "homecare.sepay.live-webhook-secret=other-mode-key",
        "spring.flyway.locations=classpath:db/migration,classpath:db/demo"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DispatchFlowTests {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String PASSWORD = "customer-test-password";
    private static final String ADMIN_EMAIL = "administrator@example.test";
    private static final String ADMIN_PASSWORD = "only-for-integration-tests";
    private static final String AREA = "00000000-0000-4000-8000-000000000001";
    private static final String SERVICE = "00000000-0000-4000-8000-000000000011";
    private static final LocalDate DAY = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(3);
    private static final String BOARD = "/admin/dispatch/bookings";

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;

    @BeforeAll
    void activateInitialAdmin() throws Exception {
        if (jdbc.sql("SELECT must_change_password FROM hc_accounts WHERE email=?").param(ADMIN_EMAIL)
                .query(Integer.class).single() == 1) {
            var first = new Browser();
            assertThat(first.login(ADMIN_EMAIL, "initial-admin-test-password").statusCode()).isEqualTo(204);
            assertThat(first.change("PUT", "/account/password", Map.of("currentPassword",
                    "initial-admin-test-password", "newPassword", ADMIN_PASSWORD)).statusCode()).isEqualTo(204);
        }
    }

    @Test
    void dispatchTracksAutomaticAssignmentsCollectsPaymentAndCustomerReviewsOnce() throws Exception {
        var admin = new Browser();
        assertThat(admin.login(ADMIN_EMAIL, ADMIN_PASSWORD).statusCode()).isEqualTo(204);
        var customer = new Browser();
        register(customer);
        technician(admin);
        technician(admin);
        String first = booking(customer, LocalTime.of(9, 0));
        String overlapping = booking(customer, LocalTime.of(10, 0));

        String tech1 = assignmentOwner(first);
        String otherWorker = assignmentOwner(overlapping);
        assertThat(otherWorker).isNotEqualTo(tech1);
        String tech2 = technician(admin);
        var board = admin.get(BOARD + "?status=ASSIGNED&date=" + DAY + "&areaId=" + AREA);
        assertThat(board.statusCode()).isEqualTo(200);
        assertThat(board.body()).contains(first, overlapping);
        assertThat(admin.get(BOARD + "?status=COMPLETED&date=" + DAY).body()).doesNotContain(first);
        assertThat(admin.get(BOARD + "?size=0").statusCode()).isEqualTo(400);
        assertThat(admin.get(BOARD + "?status=NOPE").statusCode()).isEqualTo(400);
        assertThat(customer.get(BOARD).statusCode()).isEqualTo(403);
        assertThat(customer.get("/account/orders").body()).contains(first);

        // Opening the order shows who fits and the expected window.
        var detail = admin.get(BOARD + "/" + first);
        assertThat(detail.statusCode()).isEqualTo(200);
        assertThat(detail.body()).contains(tech1, tech2, DAY + "T09:00", DAY + "T11:00");
        assertThat(admin.get(BOARD + "/missing-order").statusCode()).isEqualTo(404);

        assertThat(parse(detail).get("booking").get("status").asString()).isEqualTo("ASSIGNED");
        assertThat(customer.get("/bookings/" + first).body()).contains("CONFIRMED", "ASSIGNED", "SYSTEM");
        assertThat(admin.change("POST", BOARD + "/" + first + "/assign", Map.of("technicianId", tech2))
                .statusCode()).isEqualTo(409);
        var blocked = admin.change("POST", BOARD + "/" + overlapping + "/reassign",
                Map.of("technicianId", tech1, "reason", "Đổi người"));
        assertThat(blocked.statusCode()).isEqualTo(409);
        assertThat(blocked.body()).contains("SCHEDULE_CONFLICT");

        // Changing technician needs a reason, which lands in the order history.
        String reassign = BOARD + "/" + first + "/reassign";
        assertThat(admin.change("POST", reassign, Map.of("technicianId", tech2)).statusCode()).isEqualTo(400);
        assertThat(admin.change("POST", reassign, Map.of("technicianId", tech2, "reason", " ")).statusCode())
                .isEqualTo(400);
        assertThat(admin.change("POST", reassign, Map.of("technicianId", tech1, "reason", "Giống người cũ"))
                .statusCode()).isEqualTo(400);
        var changed = admin.change("POST", reassign, Map.of("technicianId", tech2, "reason", "Thợ nghỉ ốm"));
        assertThat(changed.statusCode()).isEqualTo(200);
        assertThat(changed.body()).contains("Thợ nghỉ ốm", "REASSIGNED");
        assertThat(assignmentOwner(first)).isEqualTo(tech2);

        // Cash follows start, and completion requires payment.
        String payment = BOARD + "/" + first + "/payment";
        String status = BOARD + "/" + first + "/status";
        String review = "/account/orders/" + first + "/review";
        assertThat(admin.change("POST", payment, Map.of()).statusCode()).isEqualTo(409);
        assertThat(customer.change("POST", review, Map.of("rating", 5)).statusCode()).isEqualTo(409);
        assertThat(admin.change("POST", status, Map.of("status", "COMPLETED")).statusCode()).isEqualTo(409);
        assertThat(admin.change("POST", status, Map.of("status", "IN_PROGRESS")).statusCode()).isEqualTo(200);
        assertThat(admin.change("POST", reassign, Map.of("technicianId", tech1, "reason", "Quá muộn"))
                .statusCode()).isEqualTo(409);
        assertThat(admin.change("POST", status, Map.of("status", "COMPLETED")).statusCode()).isEqualTo(409);

        // Payment is its own state, recorded once.
        assertThat(parse(admin.get(BOARD + "/" + first)).get("payment").get("status").asString())
                .isEqualTo("UNPAID");
        assertThat(admin.change("POST", payment, Map.of("amountVnd", 0)).statusCode()).isEqualTo(400);
        assertThat(admin.change("POST", payment, Map.of()).body()).contains("CASH_NOT_REQUESTED");
        assertThat(customer.change("POST", "/bookings/" + first + "/cash-request", null).statusCode()).isEqualTo(204);
        var paid = admin.change("POST", payment, Map.of());
        assertThat(paid.statusCode()).isEqualTo(200);
        assertThat(parse(paid).get("payment").get("status").asString()).isEqualTo("PAID");
        assertThat(parse(paid).get("payment").get("amountVnd").asInt()).isEqualTo(250000);
        assertThat(admin.change("POST", payment, Map.of()).statusCode()).isEqualTo(409);
        assertThat(admin.change("POST", status, Map.of("status", "COMPLETED")).statusCode()).isEqualTo(200);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM hc_technician_assignment WHERE booking_id=?").param(first)
                .query(Integer.class).single()).isZero();
        assertThat(parse(customer.get("/account/orders")).get(0).get("id").asString()).isEqualTo(overlapping);
        var selected = parse(customer.get("/account/orders?bookingId=" + overlapping));
        assertThat(selected.size()).isEqualTo(1);
        assertThat(selected.get(0).get("id").asString()).isEqualTo(overlapping);
        assertThat(customer.get("/account/orders").body()).contains("\"paymentStatus\":\"PAID\"");

        // The customer reviews their own order exactly once.
        assertThat(customer.change("POST", review, Map.of("rating", 6)).statusCode()).isEqualTo(400);
        assertThat(customer.change("POST", review, Map.of("rating", 0)).statusCode()).isEqualTo(400);
        var stranger = new Browser();
        register(stranger);
        assertThat(stranger.change("POST", review, Map.of("rating", 5)).statusCode()).isEqualTo(404);
        assertThat(admin.change("POST", review, Map.of("rating", 5)).statusCode()).isEqualTo(403);
        assertThat(customer.change("POST", review, Map.of("rating", 5, "comment", "Làm rất tốt"))
                .statusCode()).isEqualTo(201);
        assertThat(customer.change("POST", review, Map.of("rating", 1)).statusCode()).isEqualTo(409);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM hc_booking_review WHERE booking_id=?").param(first)
                .query(Integer.class).single()).isEqualTo(1);
        assertThat(admin.get(BOARD + "/" + first).body()).contains("Làm rất tốt");

        // Cancelling needs a reason and frees the technician's calendar.
        String cancel = BOARD + "/" + overlapping + "/status";
        assertThat(admin.change("POST", cancel, Map.of("status", "CANCELLED")).statusCode()).isEqualTo(400);
        assertThat(admin.change("POST", cancel, Map.of("status", "CANCELLED", "reason", "Khách đổi lịch"))
                .statusCode()).isEqualTo(200);
        assertThat(customer.get("/account/orders").body()).contains("CANCELLED");

        // The dashboard sums the day's results. Other tests may add rows, so compare with lower bounds.
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        var summary = admin.get("/admin/dashboard?from=" + today.minusDays(1) + "&to=" + today.plusDays(1));
        assertThat(summary.statusCode()).isEqualTo(200);
        assertThat(parse(summary).get("completedOrders").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(parse(summary).get("collectedVnd").asInt()).isGreaterThanOrEqualTo(250000);
        assertThat(admin.get("/admin/dashboard?from=" + today.plusDays(1) + "&to=" + today).statusCode())
                .isEqualTo(400);
        assertThat(admin.get("/admin/dashboard").statusCode()).isEqualTo(200);
        assertThat(customer.get("/admin/dashboard").statusCode()).isEqualTo(403);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void customerBooksTechnicianWorksAndCancelFreesTheSlot(boolean technicianPage) throws Exception {
        var admin = new Browser();
        assertThat(admin.login(ADMIN_EMAIL, ADMIN_PASSWORD).statusCode()).isEqualTo(204);
        var customer = new Browser();
        register(customer);
        technician(admin);

        var address = customer.change("POST", "/account/addresses",
                Map.of("areaId", AREA, "label", "Nhà", "streetAddress", "1 Lê Lợi"));
        assertThat(address.statusCode()).isEqualTo(201);
        int revision = parse(customer.get("/services/" + SERVICE)).get("revision").asInt();
        var request = new HashMap<String, Object>(Map.of("serviceId", SERVICE,
                "addressId", parse(address).get("id").asString(), "revision", revision,
                "startsAt", DAY.atTime(9, 0).toString(), "note", "Có chó"));
        var past = new HashMap<String, Object>(request);
        past.put("startsAt", "2020-01-01T09:00");
        assertThat(customer.change("POST", "/account/bookings", past).statusCode()).isEqualTo(400);
        assertThat(admin.change("POST", "/account/bookings", request).statusCode()).isEqualTo(403);
        var created = customer.change("POST", "/account/bookings", request);
        assertThat(created.statusCode()).isEqualTo(201);
        String id = parse(created).get("id").asString();
        assertThat(customer.get("/account/orders").body()).contains(id, "\"priceVnd\":250000");

        // The worker receives the job without any action by the dispatcher.
        String tech = assignmentOwner(id);
        String techEmail = jdbc.sql("SELECT email FROM hc_accounts WHERE id=?").param(tech).query(String.class).single();
        jdbc.sql("UPDATE hc_accounts SET must_change_password=0 WHERE id=?").param(tech).update();
        var worker = new Browser();
        assertThat(worker.login(techEmail, PASSWORD).statusCode()).isEqualTo(204);
        assertThat(worker.get("/account/jobs").body()).contains(id, "Có chó");
        assertThat(customer.get("/account/jobs").statusCode()).isEqualTo(403);
        var stranger = new Browser();
        register(stranger);
        assertThat(new Browser().get("/ws/booking-completions").statusCode()).isEqualTo(401);
        try (var board = new SocketFeed(admin, "booking-completions");
             var orders = new SocketFeed(customer, "booking-completions");
             var jobs = new SocketFeed(worker, "booking-completions");
             var unrelated = new SocketFeed(stranger, "booking-completions")) {
            for (var feed : List.of(board, orders, jobs, unrelated)) assertThat(feed.next()).isEqualTo("READY");
            assertThat(worker.change("POST", "/account/jobs/" + id + "/complete", Map.of()).statusCode()).isEqualTo(409);
            assertThat(worker.change("POST", "/account/jobs/" + id + "/start", null).statusCode()).isEqualTo(204);
            assertThat(customer.change("POST", "/account/orders/" + id + "/cancel", Map.of()).statusCode()).isEqualTo(409);
            assertThat(board.messages).isEmpty();
            try (var feed = new SocketFeed(customer, "payments/" + id)) {
                assertThat(feed.next()).isEqualTo("IN_PROGRESS");
                String requestCash = "/bookings/" + id + "/cash-request";
                assertThat(stranger.change("POST", requestCash, null).statusCode()).isEqualTo(404);
                assertThat(worker.change("POST", requestCash, null).statusCode()).isEqualTo(403);
                assertThat(customer.change("POST", requestCash, null).statusCode()).isEqualTo(204);
                assertThat(feed.next()).isEqualTo("CASH_REQUESTED");
                for (var staff : List.of(board, jobs)) assertThat(staff.next()).isEqualTo(id);
                assertThat(customer.get("/account/orders?bookingId=" + id).body())
                        .contains("\"cashRequested\":true", "\"paymentStatus\":\"UNPAID\"");
                assertThat(parse(admin.get(BOARD + "/" + id)).get("booking").get("cashRequested").asBoolean()).isTrue();
                var cash = admin.change("POST", BOARD + "/" + id + "/payment", Map.of("amountVnd", 245000));
                assertThat(cash.statusCode()).isEqualTo(200);
                assertThat(parse(cash).get("payment").get("method").asString()).isEqualTo("CASH");
                assertThat(feed.next()).isEqualTo("PAID");
            }
            for (var staff : List.of(board, jobs)) assertThat(staff.next()).isEqualTo(id);
            var before = parse(admin.get("/admin/dashboard"));
            String endpoint = (technicianPage ? "/technician/jobs/" : "/account/jobs/") + id + "/complete";
            var result = worker.change("POST", endpoint, Map.of(technicianPage ? "resultNote" : "note", "Đã xong"));
            assertThat(result.statusCode()).isEqualTo(technicianPage ? 200 : 204);
            for (var feed : List.of(board, orders, jobs)) assertThat(feed.next()).isEqualTo(id);
            assertThat(unrelated.messages.poll(200, TimeUnit.MILLISECONDS)).isNull();
            var after = parse(admin.get("/admin/dashboard"));
            assertThat(after.get("completedOrders").asInt()).isEqualTo(before.get("completedOrders").asInt() + 1);
            assertThat(after.get("collectedVnd")).isEqualTo(before.get("collectedVnd"));
        }
        assertThat(admin.get(BOARD + "/" + id).body()).contains("Đã xong", "COMPLETED");
        assertThat(customer.get("/bookings/" + id).body()).contains("Đã xong", "COMPLETED", "STARTED");
        var paidOrder = parse(customer.get("/account/orders?bookingId=" + id)).get(0);
        assertThat(paidOrder.get("priceVnd").asInt()).isEqualTo(250000);
        assertThat(paidOrder.get("receipt").get("amountVnd").asInt()).isEqualTo(245000);
        assertThat(paidOrder.get("receipt").get("method").asString()).isEqualTo("CASH");
        assertThat(paidOrder.get("receipt").get("paidAt").asString()).isNotBlank();
        assertThat(customer.get("/account/orders").body()).contains("\"paymentStatus\":\"PAID\"");

        // Cancelling an assigned order releases the technician's time slot.
        var second = customer.change("POST", "/account/bookings", request);
        String secondId = parse(second).get("id").asString();
        assertThat(assignmentOwner(secondId)).isNotBlank();
        assertThat(customer.change("POST", "/account/orders/" + secondId + "/cancel", Map.of()).statusCode())
                .isEqualTo(204);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM hc_technician_assignment WHERE booking_id=?").param(secondId)
                .query(Integer.class).single()).isZero();
    }

    @Test
    void requestedCashBlocksStartUntilAdminConfirms() throws Exception {
        var admin = new Browser();
        assertThat(admin.login(ADMIN_EMAIL, ADMIN_PASSWORD).statusCode()).isEqualTo(204);
        var customer = new Browser();
        register(customer);
        technician(admin);
        String id = booking(customer, LocalTime.of(8, 0));
        String path = BOARD + "/" + id;
        var start = Map.of("status", "IN_PROGRESS");
        assertThat(customer.change("POST", "/bookings/" + id + "/cash-request", null).statusCode()).isEqualTo(204);
        assertThat(admin.change("POST", path + "/status", start).body()).contains("PAYMENT_REQUIRED");
        assertThat(admin.change("POST", path + "/payment", Map.of()).statusCode()).isEqualTo(200);
        assertThat(customer.get("/account/orders?bookingId=" + id).body())
                .contains("\"cashRequested\":false", "\"paymentStatus\":\"PAID\"");
        assertThat(admin.change("POST", path + "/status", start).statusCode()).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void sePayCreditsTheOwnersOrderOnceBeforeOrDuringWork(boolean prepaid) throws Exception {
        var admin = new Browser();
        assertThat(admin.login(ADMIN_EMAIL, ADMIN_PASSWORD).statusCode()).isEqualTo(204);
        var customer = new Browser();
        register(customer);
        var stranger = new Browser();
        register(stranger);
        technician(admin);
        String id = booking(customer, LocalTime.of(8, 0));
        String order = "/account/orders?bookingId=" + id;
        String checkout = "/account/orders/" + id + "/sepay";
        String path = BOARD + "/" + id;
        assertThat(stranger.get(order).body()).isEqualTo("[]");
        assertThat(admin.get(order).statusCode()).isEqualTo(403);
        assertThat(new Browser().get(order).statusCode()).isEqualTo(401);
        assertThat(customer.get(order).body()).contains("\"canPaySePay\":true", "\"canCancel\":true");
        assertThat(admin.change("POST", path + "/payment", Map.of()).statusCode()).isEqualTo(409);
        if (!prepaid) {
            assertThat(assignmentOwner(id)).isNotBlank();
            assertThat(admin.change("POST", path + "/status", Map.of("status", "IN_PROGRESS")).statusCode()).isEqualTo(200);
        }
        assertThat(stranger.change("POST", checkout, null).statusCode()).isEqualTo(404);
        assertThat(customer.send("POST", checkout, null, null, false).statusCode()).isEqualTo(403);
        assertThat(customer.get("/account/orders").body()).contains("\"canPaySePay\":true");
        assertThat(customer.get(order).body()).contains("\"canPaySePay\":true", "\"paymentStatus\":\"UNPAID\"");
        var qr = customer.change("POST", checkout, null);
        assertThat(qr.statusCode()).isEqualTo(200);
        String code = parse(qr).get("content").asString();
        assertThat(code).matches("HC[0-9]{12}");
        assertThat(parse(qr).get("mode").asString()).isEqualTo("TEST");
        assertThat(parse(qr).get("qrUrl").isNull()).isTrue();
        assertThat(parse(qr).get("account").asString()).isEqualTo("0012345678");
        assertThat(qr.body()).doesNotContain("vietqr.app", "test-only-hmac-key", "other-mode-key");
        assertThat(customer.change("POST", checkout, null).body()).isEqualTo(qr.body());
        assertThat(parse(customer.get(order)).get(0).get("receipt").isNull()).isTrue();

        assertThat(new Browser().get("/ws/payments/" + id).statusCode()).isEqualTo(401);
        assertThat(admin.get("/ws/payments/" + id).statusCode()).isEqualTo(403);
        try (var other = new SocketFeed(stranger, "payments/" + id)) {
            assertThat(other.next()).isEqualTo("CLOSE:1008");
        }
        long now = Instant.now().getEpochSecond();
        long tx = java.util.concurrent.ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        String body = """
                {"id": %d, "gateway":"MBBank", "accountNumber":"0012345678", "subAccount":null, "transferType":"in",
                 "code":"%s", "content":"Chuyển khoản %s", "transferAmount":250000}
                """.formatted(tx, code, code);
        assertThat(webhook(body, now, "other-mode-key").statusCode()).isEqualTo(401);
        assertThat(webhook(body, now - 360, "test-only-hmac-key").statusCode()).isEqualTo(401);
        assertThat(webhook(body.replace("0012345678", "12345678"), now, "test-only-hmac-key").statusCode()).isEqualTo(400);
        assertThat(webhook(body.replace("null", "\"OTHER\""), now, "test-only-hmac-key").statusCode()).isEqualTo(400);
        assertThat(webhook(body.replace("\"in\"", "\"out\""), now, "test-only-hmac-key").statusCode()).isEqualTo(400);
        try (var feed = new SocketFeed(customer, "payments/" + id); var secondTab = new SocketFeed(customer, "payments/" + id)) {
            assertThat(feed.next()).isEqualTo(prepaid ? "ASSIGNED" : "IN_PROGRESS");
            assertThat(secondTab.next()).isEqualTo(prepaid ? "ASSIGNED" : "IN_PROGRESS");
            assertThat(webhook(body.replace("250000", "249999"), now, "test-only-hmac-key").statusCode()).isEqualTo(409);
            assertThat(customer.get("/account/orders").body()).contains("\"paymentStatus\":\"UNPAID\"");
            assertThat(feed.messages).isEmpty();
            for (int attempt = 0; attempt < 2; attempt++) {
                var response = webhook(body, now, "test-only-hmac-key");
                assertThat(response.statusCode()).isEqualTo(200);
                assertThat(parse(response).get("success").asBoolean()).isTrue();
            }
            assertThat(feed.next()).isEqualTo("PAID");
            assertThat(secondTab.next()).isEqualTo("PAID");
            assertThat(feed.messages.poll(200, TimeUnit.MILLISECONDS)).isNull();
        }
        try (var reconnected = new SocketFeed(customer, "payments/" + id)) {
            assertThat(reconnected.next()).isEqualTo("PAID");
        }
        assertThat(admin.get(path).body()).contains("qua SePay, giao dịch " + tx, "\"method\":\"SEPAY\"",
                "\"sePayMode\":\"TEST\"", "SePay (mô phỏng)");
        var received = parse(customer.get(order)).get(0);
        assertThat(received.get("sePayMode").asString()).isEqualTo("TEST");
        assertThat(received.get("receipt").get("method").asString()).isEqualTo("SEPAY");
        assertThat(received.get("receipt").get("sePayMode").asString()).isEqualTo("TEST");
        assertThat(received.get("receipt").get("amountVnd").asInt()).isEqualTo(250000);
        assertThat(received.get("canPaySePay").asBoolean()).isFalse();
        assertThat(received.get("canCancel").asBoolean()).isFalse();
        if (prepaid) {
            var detail = parse(customer.get("/bookings/" + id));
            assertThat(detail.get("customerMayCancel").asBoolean()).isFalse();
            assertThat(detail.get("customerMayReschedule").asBoolean()).isTrue();
            assertThat(detail.get("booking").get("status").asString()).isEqualTo("CONFIRMED");
            assertThat(detail.get("booking").get("paymentStatus").asString()).isEqualTo("PAID");
            assertThat(customer.change("POST", "/bookings/" + id + "/cancel", Map.of()).statusCode()).isEqualTo(409);
            assertThat(admin.change("POST", path + "/status",
                    Map.of("status", "CANCELLED", "reason", "Lịch đã trả trước")).statusCode()).isEqualTo(409);
            var moved = customer.change("POST", "/bookings/" + id + "/reschedule",
                    Map.of("startsAt", DAY.atTime(9, 0).toString(),
                            "expectedRevision", detail.get("booking").get("revision").asInt()));
            assertThat(moved.statusCode()).isEqualTo(200);
            var rescheduled = parse(moved).get("booking");
            assertThat(rescheduled.get("startsAt").asString()).startsWith(DAY + "T09:00");
            assertThat(rescheduled.get("paymentStatus").asString()).isEqualTo("PAID");
            assertThat(parse(customer.get(order)).get(0).get("receipt")).isEqualTo(received.get("receipt"));
            assertThat(assignmentOwner(id)).isNotBlank();
            for (String status : List.of("IN_PROGRESS", "COMPLETED")) {
                assertThat(admin.change("POST", path + "/status", Map.of("status", status)).statusCode()).isEqualTo(200);
            }
        } else {
            assertThat(admin.change("POST", path + "/status", Map.of("status", "COMPLETED")).statusCode()).isEqualTo(200);
        }
        assertThat(stranger.get(order).body()).isEqualTo("[]");
        assertThat(customer.get("/account/orders").body()).contains("\"paymentStatus\":\"PAID\"", "\"canPaySePay\":false");
        assertThat(customer.change("POST", checkout, null).statusCode()).isEqualTo(409);
        assertThat(admin.change("POST", path + "/payment", Map.of()).statusCode()).isEqualTo(409);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM hc_booking_history WHERE booking_id=? AND action='PAID'")
                .param(id).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void cancelledOrderRejectsNewQrAndLateTransfer() throws Exception {
        var admin = new Browser();
        admin.login(ADMIN_EMAIL, ADMIN_PASSWORD);
        technician(admin);
        var customer = new Browser();
        register(customer);
        String id = booking(customer, LocalTime.of(8, 0));
        String path = "/account/orders/" + id;
        String code = parse(customer.change("POST", path + "/sepay", null)).get("content").asString();
        try (var feed = new SocketFeed(customer, "payments/" + id)) {
            assertThat(feed.next()).isEqualTo("ASSIGNED");
            assertThat(customer.change("POST", path + "/cancel", Map.of()).statusCode()).isEqualTo(204);
            assertThat(feed.next()).isEqualTo("CANCELLED");
        }
        assertThat(customer.change("POST", path + "/sepay", null).statusCode()).isEqualTo(409);
        String body = """
                {"id": 984001, "gateway":"MBBank", "accountNumber":"0012345678", "transferType":"in",
                 "code":"%s", "transferAmount":250000}
                """.formatted(code);
        assertThat(webhook(body, Instant.now().getEpochSecond(), "test-only-hmac-key").statusCode()).isEqualTo(409);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM hc_sepay_receipts WHERE booking_id=?").param(id)
                .query(Integer.class).single()).isZero();
    }

    private HttpResponse<String> webhook(String body, long timestamp, String key) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] signature = mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8));
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/sepay/webhook"))
                .header("Content-Type", "application/json")
                .header("X-SePay-Timestamp", Long.toString(timestamp))
                .header("X-SePay-Signature", "sha256=" + HexFormat.of().formatHex(signature))
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private String assignmentOwner(String bookingId) {
        return jdbc.sql("SELECT technician_id FROM hc_technician_assignment WHERE booking_id=?").param(bookingId)
                .query(String.class).single();
    }

    private String register(Browser browser) throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        var created = browser.change("POST", "/auth/register",
                Map.of("email", email, "fullName", "Khách thử nghiệm", "password", PASSWORD));
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(browser.login(email, PASSWORD).statusCode()).isEqualTo(204);
        return parse(created).get("id").asString();
    }

    private String technician(Browser admin) throws Exception {
        var shift = Map.of("weekday", DAY.getDayOfWeek().getValue(), "startMin", 480, "endMin", 720);
        var input = new HashMap<String, Object>(Map.of("email", UUID.randomUUID() + "@example.test",
                "fullName", "Thợ thử nghiệm", "password", PASSWORD));
        input.put("rules", Map.of("skills", List.of(SERVICE), "areas", List.of(AREA),
                "shifts", List.of(shift), "leaves", List.of()));
        var created = admin.change("POST", "/admin/technicians", input);
        assertThat(created.statusCode()).isEqualTo(201);
        return parse(created).get("id").asString();
    }

    private String booking(Browser customer, LocalTime time) throws Exception {
        var address = customer.change("POST", "/account/addresses",
                Map.of("areaId", AREA, "label", "Nhà " + time, "streetAddress", "12 Nguyễn Huệ " + time));
        assertThat(address.statusCode()).isEqualTo(201);
        int revision = parse(customer.get("/services/" + SERVICE)).get("revision").asInt();
        var created = customer.change("POST", "/bookings", Map.of("serviceId", SERVICE,
                "addressId", parse(address).get("id").asString(), "revision", revision,
                "startsAt", DAY.atTime(time).toString()));
        assertThat(created.statusCode()).isEqualTo(201);
        return parse(created).get("booking").get("id").asString();
    }

    private static String json(Object value) {
        return JSON.writeValueAsString(value);
    }

    private static JsonNode parse(HttpResponse<String> response) {
        return JSON.readTree(response.body());
    }

    private final class SocketFeed implements WebSocket.Listener, AutoCloseable {
        private final LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();
        private final WebSocket socket;

        SocketFeed(Browser browser, String path) throws Exception {
            socket = browser.client.newWebSocketBuilder()
                    .header("Origin", "http://127.0.0.1:" + port)
                    .buildAsync(URI.create("ws://127.0.0.1:" + port + "/api/ws/" + path), this)
                    .get(5, TimeUnit.SECONDS);
        }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence text, boolean last) {
            messages.add(text.toString());
            socket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket socket, int status, String reason) {
            messages.add("CLOSE:" + status);
            return null;
        }

        String next() throws InterruptedException {
            return messages.poll(5, TimeUnit.SECONDS);
        }

        @Override
        public void close() {
            if (!socket.isInputClosed() && !socket.isOutputClosed()) {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "").join();
            }
        }
    }

    private final class Browser {
        private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();

        HttpResponse<String> get(String path) throws Exception {
            return send("GET", path, null, null, false);
        }

        HttpResponse<String> change(String method, String path, Object body) throws Exception {
            return send(method, path, body == null ? null : json(body), "application/json", true);
        }

        HttpResponse<String> login(String email, String password) throws Exception {
            String form = "email=" + URLEncoder.encode(email, StandardCharsets.UTF_8)
                    + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8);
            return send("POST", "/auth/login", form, "application/x-www-form-urlencoded", true);
        }

        HttpResponse<String> send(String method, String path, String body, String contentType, boolean csrf)
                throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + path));
            if (contentType != null) request.header("Content-Type", contentType);
            if (csrf) {
                assertThat(get("/auth/csrf").statusCode()).isEqualTo(204);
                String token = cookies.getCookieStore().getCookies().stream()
                        .filter(cookie -> cookie.getName().equals("XSRF-TOKEN")).findFirst().orElseThrow().getValue();
                request.header("X-XSRF-TOKEN", token);
            }
            request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
