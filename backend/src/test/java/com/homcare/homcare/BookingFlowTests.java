package com.homcare.homcare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.homcare.homcare.booking.BookingPolicy;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Kiểm thử nghiệm thu phần 2: đặt lịch, phân công, chống trùng giờ, vòng đời đơn và quyền theo vai trò.
 */
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "homecare.sepay.mode=TEST", "homecare.sepay.enabled=false",
        "spring.datasource.url=${HOMECARE_TEST_DB_URL:jdbc:h2:mem:homecare-test;DB_CLOSE_DELAY=-1}",
        "spring.datasource.username=${HOMECARE_TEST_DB_USERNAME:sa}",
        "spring.datasource.password=${HOMECARE_TEST_DB_PASSWORD:}",
        "HOMECARE_ADMIN_EMAIL=administrator@example.test",
        "HOMECARE_ADMIN_PASSWORD=initial-admin-test-password",
        "spring.flyway.locations=classpath:db/migration,classpath:db/demo"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BookingFlowTests {
    private static final JsonMapper JSON = new JsonMapper();
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String PASSWORD = "customer-test-password";
    private static final String STAFF_PASSWORD = "staff-changed-password";
    private static final String ADMIN_EMAIL = "administrator@example.test";
    private static final String ADMIN_PASSWORD = "only-for-integration-tests";
    private static final String AREA = "00000000-0000-4000-8000-000000000001";

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;

    @MockitoSpyBean
    BookingPolicy policy;

    private Browser admin;
    private final LocalDate day = LocalDate.now(ZONE).plusDays(7);

    @BeforeAll
    void signInAdmin() throws Exception {
        if (jdbc.sql("SELECT must_change_password FROM hc_accounts WHERE email=?")
                .param(ADMIN_EMAIL).query(Integer.class).single() == 1) {
            var first = new Browser();
            assertThat(first.login(ADMIN_EMAIL, "initial-admin-test-password").statusCode()).isEqualTo(204);
            assertThat(first.change("PUT", "/account/password", Map.of("currentPassword",
                    "initial-admin-test-password", "newPassword", ADMIN_PASSWORD)).statusCode()).isEqualTo(204);
        }
        admin = new Browser();
        assertThat(admin.login(ADMIN_EMAIL, ADMIN_PASSWORD).statusCode()).isEqualTo(204);
    }

    @Test
    void customerBooksWithLockedInPriceAndRoleBoundaries() throws Exception {
        String service = createService(180000, 60);
        var tech = newTechnician(service);
        var customer = newCustomer();
        String address = addAddress(customer, AREA);

        var created = customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(9, 0), "Máy lạnh phòng ngủ"));
        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode detail = parse(created);
        String id = detail.get("booking").get("id").asString();
        assertThat(detail.get("booking").get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(detail.get("booking").get("technician").get("id").asString()).isEqualTo(tech.id);
        assertThat(detail.get("booking").get("paymentStatus").asString()).isEqualTo("UNPAID");
        assertThat(detail.get("booking").get("priceVnd").asLong()).isEqualTo(180000);
        assertThat(detail.get("booking").get("endsAt").asString()).startsWith(day + "T10:00");
        assertThat(detail.get("booking").get("customerNote").asString()).isEqualTo("Máy lạnh phòng ngủ");
        assertThat(detail.get("history").get(0).get("action").asString()).isEqualTo("CREATED");
        assertThat(detail.get("customerMayCancel").asBoolean()).isTrue();

        // Chặn gửi trùng, giờ lệch bước và ngoài giờ phục vụ.
        var duplicate = customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(9, 30), ""));
        assertThat(duplicate.statusCode()).isEqualTo(409);
        assertThat(duplicate.body()).contains("DUPLICATE_BOOKING");
        assertThat(customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(13, 5), ""))
                .statusCode()).isEqualTo(400);
        assertThat(customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(6, 30), ""))
                .statusCode()).isEqualTo(400);
        assertThat(customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(20, 30), ""))
                .statusCode()).isEqualTo(400);

        // Địa chỉ ngoài vùng phục vụ và địa chỉ của người khác bị từ chối ngay khi tạo đơn.
        String outside = addAddress(customer, "00000000-0000-4000-8000-000000000002");
        assertThat(customer.change("POST", "/bookings", booking(service, outside, 0, day.atTime(14, 0), ""))
                .statusCode()).isEqualTo(409);
        var other = newCustomer();
        assertThat(other.change("POST", "/bookings", booking(service, address, 0, day.atTime(14, 0), ""))
                .statusCode()).isEqualTo(404);
        assertThat(other.get("/bookings/" + id).statusCode()).isEqualTo(404);
        assertThat(other.change("POST", "/bookings/" + id + "/cancel", Map.of()).statusCode()).isEqualTo(404);

        // Admin đổi giá: đơn cũ giữ giá đã chốt, yêu cầu mới với phiên bản cũ phải xác nhận lại.
        var update = new HashMap<String, Object>(serviceInput(250000, 60));
        update.put("revision", 0);
        assertThat(admin.change("PUT", "/admin/services/" + service, update).statusCode()).isEqualTo(200);
        assertThat(parse(customer.get("/bookings/" + id)).get("booking").get("priceVnd").asLong()).isEqualTo(180000);
        assertThat(parse(admin.get("/admin/bookings/" + id)).get("booking").get("priceVnd").asLong()).isEqualTo(180000);
        var stale = customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(15, 0), ""));
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(parse(stale).get("service").get("priceVnd").asLong()).isEqualTo(250000);
        var fresh = customer.change("POST", "/bookings", booking(service, address, 1, day.atTime(15, 0), ""));
        assertThat(parse(fresh).get("booking").get("priceVnd").asLong()).isEqualTo(250000);

        var mine = parse(customer.get("/bookings?size=50"));
        assertThat(mine.get("total").asInt()).isEqualTo(2);
        assertThat(customer.get("/bookings?status=CONFIRMED").body()).contains(id);
        assertThat(customer.get("/bookings?status=COMPLETED").body()).doesNotContain(id);

        // Quyền theo vai trò.
        var guest = new Browser();
        assertThat(guest.get("/bookings").statusCode()).isEqualTo(401);
        assertThat(guest.get("/technician/jobs").statusCode()).isEqualTo(401);
        assertThat(guest.get("/admin/bookings").statusCode()).isEqualTo(401);
        assertThat(customer.get("/admin/bookings").statusCode()).isEqualTo(403);
        assertThat(customer.change("POST", "/admin/bookings/" + id + "/cancel", Map.of("reason", "x")).statusCode())
                .isEqualTo(403);
        assertThat(customer.get("/technician/jobs").statusCode()).isEqualTo(403);
        assertThat(admin.get("/bookings").statusCode()).isEqualTo(403);
        assertThat(tech.browser.get("/bookings").statusCode()).isEqualTo(403);
        assertThat(tech.browser.get("/admin/bookings").statusCode()).isEqualTo(403);
        assertThat(new Browser().send("POST", "/bookings", "{}", "application/json", false).statusCode())
                .isIn(401, 403);
    }

    @Test
    void systemAssignsAndOnlyAssignedTechnicianWorksTheJob() throws Exception {
        String service = createService(200000, 90);
        var tech = newTechnician(service);
        var customer = newCustomer();
        String address = addAddress(customer, AREA);
        String id = parse(customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(9, 0), "")))
                .get("booking").get("id").asString();

        var outsider = newTechnician(service);
        var candidates = parse(admin.get("/admin/bookings/" + id + "/candidates"));
        assertThat(candidates.size()).isOne();
        assertThat(candidates.get(0).get("available").asBoolean()).isTrue();
        assertThat(admin.get("/admin/bookings?status=CONFIRMED&date=" + day + "&areaId=" + AREA).body()).contains(id);

        var assigned = admin.get("/admin/bookings/" + id);
        assertThat(parse(assigned).get("booking").get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(parse(assigned).get("booking").get("technician").get("id").asString()).isEqualTo(tech.id);
        assertThat(admin.change("POST", "/admin/bookings/" + id + "/assign", Map.of("technicianId", outsider.id))
                .statusCode()).isEqualTo(409);
        // Lịch dùng chung của TV1 nhìn thấy đơn vừa phân công.
        assertThat(tech.browser.get("/account/assignments").body()).contains(id);
        assertThat(tech.browser.get("/technician/jobs").body()).contains(id);
        assertThat(outsider.browser.get("/technician/jobs").body()).doesNotContain(id);
        assertThat(outsider.browser.get("/technician/jobs/" + id).statusCode()).isEqualTo(404);
        assertThat(outsider.browser.change("POST", "/technician/jobs/" + id + "/start", null).statusCode()).isEqualTo(404);
        assertThat(parse(customer.get("/bookings/" + id)).get("booking").get("technician").get("fullName").asString())
                .isNotBlank();

        assertThat(tech.browser.change("POST", "/technician/jobs/" + id + "/complete", Map.of("resultNote", "Xong"))
                .statusCode()).isEqualTo(409);
        // Thợ được giao có thể bắt đầu ngay, dù lịch hẹn còn một tuần.
        var started = tech.browser.change("POST", "/technician/jobs/" + id + "/start", null);
        assertThat(started.statusCode()).isEqualTo(200);
        assertThat(parse(started).get("booking").get("status").asString()).isEqualTo("IN_PROGRESS");
        assertThat(parse(started).get("booking").get("startsAt").asString()).startsWith(day + "T09:00");
        assertThat(tech.browser.change("POST", "/technician/jobs/" + id + "/start", null).statusCode()).isEqualTo(409);
        assertThat(customer.change("POST", "/bookings/" + id + "/cancel", Map.of()).statusCode()).isEqualTo(409);

        assertThat(outsider.browser.change("POST", "/technician/jobs/" + id + "/complete",
                Map.of("resultNote", "Không phải đơn của tôi")).statusCode()).isEqualTo(404);
        assertThat(tech.browser.change("POST", "/technician/jobs/" + id + "/complete", Map.of("resultNote", " "))
                .statusCode()).isEqualTo(400);
        String payment = "/technician/jobs/" + id + "/payment";
        assertThat(outsider.browser.change("POST", payment, null).statusCode()).isEqualTo(404);
        assertThat(tech.browser.change("POST", "/technician/jobs/" + id + "/complete",
                Map.of("resultNote", "Xong")).body()).contains("PAYMENT_REQUIRED");
        assertThat(tech.browser.change("POST", payment, null).body()).contains("CASH_NOT_REQUESTED");
        requestCash(customer, id);
        requestCash(customer, id);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM hc_notifications WHERE booking_id=? AND recipient_id=? AND event_type='CASH_REQUESTED'")
                .params(id, tech.id()).query(Integer.class).single()).isOne();
        assertThat(ok(tech.browser.get("/technician/jobs/" + id)).get("booking").get("cashRequested").asBoolean()).isTrue();
        assertThat(tech.browser.change("POST", payment, null).statusCode()).isEqualTo(204);
        assertThat(customer.change("POST", "/bookings/" + id + "/cash-request", null).statusCode()).isEqualTo(409);
        assertThat(admin.change("POST", board(id) + "/payment", Map.of()).statusCode()).isEqualTo(409);
        var done = tech.browser.change("POST", "/technician/jobs/" + id + "/complete",
                Map.of("resultNote", "Đã vệ sinh dàn lạnh, máy chạy êm."));
        assertThat(done.statusCode()).isEqualTo(200);
        JsonNode finished = parse(customer.get("/bookings/" + id));
        assertThat(finished.get("booking").get("status").asString()).isEqualTo("COMPLETED");
        assertThat(finished.get("booking").get("resultNote").asString()).contains("dàn lạnh");
        var dispatched = ok(admin.get(board(id))).get("booking");
        assertThat(dispatched.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(dispatched.get("technicianNote").asString()).isEqualTo(finished.get("booking").get("resultNote").asString());
        var order = ok(customer.get("/account/orders?bookingId=" + id)).get(0);
        assertThat(order.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(order.get("canReview").asBoolean()).isTrue();
        assertThat(order.get("paymentStatus").asString()).isEqualTo("PAID");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM hc_notifications WHERE booking_id=? AND event_type='COMPLETED' AND recipient_id IN (SELECT id FROM hc_accounts WHERE account_role='ADMIN')")
                .param(id).query(Integer.class).single()).isPositive();
        assertThat(actions(finished)).containsExactly("CREATED", "ASSIGNED", "STARTED", "COMPLETED");
        assertThat(finished.get("history").get(1).get("actorRole").asString()).isEqualTo("SYSTEM");
        assertThat(calendarRows(id)).isZero();
        assertThat(tech.browser.get("/technician/jobs?scope=done").body()).contains(id);
        assertThat(tech.browser.get("/technician/jobs").body()).doesNotContain(id);
    }

    @Test
    void concurrentBookingsReserveTheOnlyTechnicianOnceAndCancellationFreesTheSlot() throws Exception {
        String service = configured(Map.of("autoAssign", false)); // Older clients can still send the old flag.
        var tech = newTechnician(service);
        var first = newCustomer();
        var second = newCustomer();
        var requests = Map.of(first, booking(service, addAddress(first, AREA), 0, day.atTime(9, 0), ""),
                second, booking(service, addAddress(second, AREA), 0, day.atTime(9, 30), ""));
        var responses = bookTogether(requests);
        var a = responses.get(first);
        var b = responses.get(second);
        assertThat(List.of(a.statusCode(), b.statusCode())).containsExactlyInAnyOrder(201, 409);
        var winner = a.statusCode() == 201 ? first : second;
        var loser = winner == first ? second : first;
        assertThat(responses.get(loser).body()).contains("SLOT_UNAVAILABLE");
        var saved = ok(responses.get(winner)).get("booking");
        assertThat(saved.get("technician").get("id").asString()).isEqualTo(tech.id);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM hc_bookings WHERE service_id=?")
                .param(service).query(Integer.class).single()).isOne();
        assertThat(ok(loser.get("/account/notifications")).get("total").asInt()).isZero();
        var id = saved.get("id").asString();
        assertThat(calendarRows(id)).isOne();
        ok(winner.change("POST", "/bookings/" + id + "/cancel", Map.of()));
        assertThat(calendarRows(id)).isZero();
        assertThat(ok(loser.change("POST", "/bookings", requests.get(loser))).get("booking")
                .get("technician").get("id").asString()).isEqualTo(tech.id);
    }

    @Test
    void concurrentBookingsUseDifferentTechniciansWhenBothAreAvailable() throws Exception {
        String service = createService(150000, 60);
        var one = newTechnician(service);
        var two = newTechnician(service);
        var first = newCustomer();
        var second = newCustomer();
        var start = day.atTime(9, 0);
        var responses = bookTogether(Map.of(
                first, booking(service, addAddress(first, AREA), 0, start, ""),
                second, booking(service, addAddress(second, AREA), 0, start, "")));
        var assigned = new ArrayList<String>();
        for (var response : responses.values()) {
            assertThat(response.statusCode()).isEqualTo(201);
            var job = ok(response).get("booking");
            assertThat(calendarRows(job.get("id").asString())).isOne();
            assigned.add(job.get("technician").get("id").asString());
        }
        assertThat(assigned).containsExactlyInAnyOrder(one.id, two.id);
    }

    private Map<Browser, HttpResponse<String>> bookTogether(Map<Browser, Map<String, Object>> requests)
            throws Exception {
        var ready = new CountDownLatch(requests.size());
        var go = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(requests.size());
        try {
            var results = new HashMap<Browser, Future<HttpResponse<String>>>();
            requests.forEach((customer, request) -> results.put(customer, pool.submit(() -> {
                ready.countDown();
                go.await();
                return customer.change("POST", "/bookings", request);
            })));
            ready.await();
            go.countDown();
            var responses = new HashMap<Browser, HttpResponse<String>>();
            for (var entry : results.entrySet()) responses.put(entry.getKey(), entry.getValue().get());
            return responses;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void reassignmentKeepsHistoryAndCancellationFollowsRules() throws Exception {
        String service = createService(300000, 60);
        var first = newTechnician(service);
        var customer = newCustomer();
        String address = addAddress(customer, AREA);
        String id = parse(customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(10, 0), "")))
                .get("booking").get("id").asString();
        var second = newTechnician(service);

        assertThat(admin.change("POST", "/admin/bookings/" + id + "/reassign", Map.of("technicianId", second.id))
                .statusCode()).isEqualTo(400);
        assertThat(admin.change("POST", "/admin/bookings/" + id + "/reassign",
                Map.of("technicianId", first.id, "reason", "Cùng người")).statusCode()).isEqualTo(400);
        var moved = admin.change("POST", "/admin/bookings/" + id + "/reassign",
                Map.of("technicianId", second.id, "reason", "Thợ cũ xin nghỉ đột xuất"));
        assertThat(moved.statusCode()).isEqualTo(200);
        JsonNode detail = parse(moved);
        assertThat(detail.get("booking").get("technician").get("id").asString()).isEqualTo(second.id);
        assertThat(actions(detail)).containsExactly("CREATED", "ASSIGNED", "REASSIGNED");
        assertThat(detail.get("history").get(2).get("reason").asString()).isEqualTo("Thợ cũ xin nghỉ đột xuất");
        assertThat(jdbc.sql("SELECT technician_id FROM hc_technician_assignment WHERE booking_id=?")
                .param(id).query(String.class).single()).isEqualTo(second.id);
        assertThat(first.browser.get("/technician/jobs/" + id).statusCode()).isEqualTo(404);
        assertThat(second.browser.get("/technician/jobs/" + id).statusCode()).isEqualTo(200);

        // Sát giờ hẹn thì khách không tự hủy được, admin vẫn hủy được khi có lý do.
        moveStart(id, LocalDateTime.now(ZONE).plusMinutes(60));
        assertThat(parse(customer.get("/bookings/" + id)).get("customerMayCancel").asBoolean()).isFalse();
        var late = customer.change("POST", "/bookings/" + id + "/cancel", Map.of());
        assertThat(late.statusCode()).isEqualTo(409);
        assertThat(late.body()).contains("CANCEL_TOO_LATE");
        assertThat(admin.change("POST", "/admin/bookings/" + id + "/cancel", Map.of()).statusCode()).isEqualTo(400);
        var cancelled = admin.change("POST", "/admin/bookings/" + id + "/cancel", Map.of("reason", "Khách gọi hủy"));
        assertThat(cancelled.statusCode()).isEqualTo(200);
        assertThat(actions(parse(cancelled))).endsWith("CANCELLED");
        assertThat(calendarRows(id)).isZero();
        assertThat(second.browser.change("POST", "/technician/jobs/" + id + "/start", null).statusCode()).isEqualTo(409);
        assertThat(admin.change("POST", "/admin/bookings/" + id + "/cancel", Map.of("reason", "Lần hai"))
                .statusCode()).isEqualTo(409);
    }

    private String configured(Map<String, Object> options) throws Exception {
        var input = new HashMap<>(serviceInput(150000, 60));
        input.putAll(options);
        return ok(admin.change("POST", "/admin/services", input)).get("id").asString();
    }

    private static JsonNode ok(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("%s %s", response.uri(), response.body()).isIn(200, 201);
        return parse(response);
    }

    private String request(Browser customer, String service, String address, int hour) throws Exception {
        return ok(customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(hour, 0), "")))
                .get("booking").get("id").asString();
    }

    private static String board(String id) { return "/admin/dispatch/bookings/" + id; }

    private void requestCash(Browser customer, String id) throws Exception {
        assertThat(customer.change("POST", "/bookings/" + id + "/cash-request", null).statusCode()).isEqualTo(204);
    }

    private void advance(String id, String status) throws Exception {
        ok(admin.change("POST", board(id) + "/status", Map.of("status", status)));
    }

    @Test
    void customerCanBookTheNextFreeSlotButNotAPastTime() throws Exception {
        doReturn(day.atTime(9, 14)).when(policy).now();
        String service = createService(180000, 60);
        newTechnician(service);
        var customer = newCustomer();
        String address = addAddress(customer, AREA);
        var rules = ok(customer.get("/bookings/rules"));
        assertThat(rules.get("leadMinutes").asInt()).isZero();
        assertThat(rules.get("cancelCutoffMinutes").asInt()).isEqualTo(120);
        var slots = ok(customer.get("/bookings/availability?serviceId=" + service
                + "&addressId=" + address + "&date=" + day)).get("slots");
        assertThat(slots.get(0).get("startsAt").asString()).startsWith(day + "T09:15");
        var past = customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(9, 0), ""));
        assertThat(past.statusCode()).isEqualTo(400);
        assertThat(past.body()).contains("Giờ hẹn đã qua");
        var created = customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(9, 15), ""));
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(parse(created).get("booking").get("startsAt").asString()).startsWith(day + "T09:15");
    }

    @Test
    void availabilityReflectsAbsenceLocationAndExistingAppointments() throws Exception {
        var service = createService(180000, 60);
        var customer = newCustomer();
        var address = addAddress(customer, AREA);
        String path = "/bookings/availability?serviceId=" + service + "&addressId=" + address + "&date=" + day;
        assertThat(ok(customer.get(path)).get("slots").size()).isZero();
        assertThat(customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(9, 0), ""))
                .body()).contains("SLOT_UNAVAILABLE");
        var tech = newTechnician(service);
        jdbc.sql("INSERT INTO hc_technician_leave VALUES(?,?,?,?)").params(tech.id, day, 540, 600).update();
        String available = ok(customer.get(path)).toString();
        assertThat(available).contains("T10:00", "T20:00").doesNotContain("T09:30", tech.id, "phone");
        assertThat(customer.change("POST", "/account/bookings", booking(service, address, 0, day.atTime(9, 0), ""))
                .statusCode()).isEqualTo(409);
        String id = request(customer, service, address, 10);
        assertThat(calendarRows(id)).isOne();
        var other = newCustomer();
        assertThat(other.get(path).statusCode()).isEqualTo(404);
        String otherPath = path.replace(address, addAddress(other, AREA));
        assertThat(ok(other.get(otherPath)).toString()).doesNotContain("T10:15");
        assertThat(ok(customer.get("/bookings/" + id + "/availability?date=" + day)).toString()).contains("T10:15");
        ok(customer.change("POST", "/bookings/" + id + "/cancel", Map.of()));
        assertThat(ok(other.get(otherPath)).toString()).contains("T10:15");
    }

    @Test
    void reschedulingIsAtomicPreservesTheOrderAndSendsOnePrivateNotice() throws Exception {
        String service = createService(120000, 60);
        var tech = newTechnician(service);
        var customer = newCustomer();
        String address = addAddress(customer, AREA);
        String id = request(customer, service, address, 9);
        String endpoint = "/bookings/" + id + "/reschedule";
        var assigned = ok(customer.get("/bookings/" + id));
        int revision = assigned.get("booking").get("revision").asInt();
        jdbc.sql("INSERT INTO hc_technician_leave VALUES(?,?,?,?)").params(tech.id, day, 660, 720).update();
        var bad = customer.change("POST", endpoint, Map.of("startsAt", day.atTime(11, 0).toString(), "expectedRevision", revision));
        assertThat(bad.statusCode()).isEqualTo(409);
        assertThat(customer.get("/bookings/" + id).body()).contains(day + "T09:00");
        var move = Map.of("startsAt", day.atTime(9, 15).toString(), "expectedRevision", revision);
        var other = newCustomer();
        assertThat(other.change("POST", endpoint, move).statusCode()).isEqualTo(404);
        var updated = ok(customer.change("POST", endpoint, move));
        assertThat(actions(updated)).containsExactly("CREATED", "ASSIGNED", "RESCHEDULED");
        assertThat(updated.get("booking").toString()).contains(tech.id, "CONFIRMED", "120000", day + "T09:15");
        assertThat(customer.change("POST", endpoint, move).statusCode()).isEqualTo(409);
        assertThat(calendarRows(id)).isEqualTo(1);
        assertThat(ok(admin.get(board(id))).get("history").toString()).contains("RESCHEDULED");
        String inbox = "/account/notifications";
        var messages = ok(customer.get(inbox));
        assertThat(messages.get("unread").asInt()).isEqualTo(3);
        assertThat(ok(tech.browser.get(inbox)).get("unread").asInt()).isEqualTo(2);
        String read = inbox + "/" + messages.get("items").get(0).get("id").asString() + "/read";
        assertThat(other.change("PATCH", read, null).statusCode()).isEqualTo(404);
        assertThat(customer.change("PATCH", read, null).statusCode()).isEqualTo(204);
        assertThat(customer.change("PATCH", read, null).statusCode()).isEqualTo(204);
        assertThat(ok(customer.get(inbox)).get("unread").asInt()).isEqualTo(2);
        assertThat(actions(ok(customer.change("POST", "/bookings/" + id + "/cancel", Map.of()))))
                .containsExactly("CREATED", "ASSIGNED", "RESCHEDULED", "CANCELLED");
    }

    @Test
    void existingAppointmentCanMoveButCannotGiveTheWorkerAnotherTrade() throws Exception {
        var service = createService(120000, 60);
        var otherService = createService(150000, 60);
        var tech = newTechnician(service);
        var customer = newCustomer();
        var address = addAddress(customer, AREA);
        var id = request(customer, service, address, 9);
        // Simulate a pre-migration appointment outside the retained specialty.
        jdbc.sql("UPDATE hc_technician_skill SET service_id=? WHERE technician_id=?")
                .params(otherService, tech.id).update();
        var path = "/bookings/" + id;
        var revision = ok(customer.get(path)).get("booking").get("revision").asInt();
        assertThat(ok(customer.get(path + "/availability?date=" + day)).toString()).contains("T11:00");
        var moved = ok(customer.change("POST", path + "/reschedule",
                Map.of("startsAt", day.atTime(11, 0).toString(), "expectedRevision", revision)));
        assertThat(moved.get("booking").get("technician").get("id").asString()).isEqualTo(tech.id);
        assertThat(customer.change("POST", "/bookings", booking(service, address, 0, day.atTime(13, 0), ""))
                .body()).contains("SLOT_UNAVAILABLE");
    }

    @Test
    void concurrentMoveWithTheSameRevisionCommitsOnlyOneSchedule() throws Exception {
        String service = configured(Map.of("autoAssign", true));
        newTechnician(service);
        var customer = newCustomer();
        String id = request(customer, service, addAddress(customer, AREA), 9);
        String path = "/bookings/" + id;
        int revision = ok(customer.get(path)).get("booking").get("revision").asInt();
        var pool = Executors.newFixedThreadPool(2);
        try {
            var go = new CountDownLatch(1);
            var codes = new ArrayList<Future<Integer>>();
            for (int hour : List.of(13,14)) {
                codes.add(pool.submit(() -> {
                    go.await();
                    return customer.change("POST", path + "/reschedule",
                            Map.of("startsAt", day.atTime(hour, 0).toString(), "expectedRevision", revision)).statusCode();
                }));
            }
            go.countDown();
            assertThat(List.of(codes.get(0).get(), codes.get(1).get())).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(calendarRows(id)).isOne();
        assertThat(actions(ok(customer.get(path)))).containsExactly("CREATED", "ASSIGNED", "RESCHEDULED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM hc_notifications WHERE booking_id=? AND event_type='RESCHEDULED' AND recipient_id=(SELECT customer_id FROM hc_bookings WHERE id=?)")
                .params(id, id).query(Integer.class).single()).isOne();
    }

    @Test
    void automaticAssignmentBalancesJobsAndManualRetryCannotDoubleBook() throws Exception {
        String service = configured(Map.of("autoAssign", true));
        var tech = newTechnician(service);
        var customer = newCustomer();
        String address = addAddress(customer, AREA);
        var first = request(customer, service, address, 9);
        assertThat(ok(customer.get("/bookings/" + first)).get("booking").toString()).contains("CONFIRMED", tech.id);
        var secondTech = newTechnician(service);
        String second = request(customer, service, address, 11);
        assertThat(ok(customer.get("/bookings/" + second)).get("booking").toString()).contains(secondTech.id);
        assertThat(admin.change("POST", "/admin/bookings/" + second + "/auto-assign", null).statusCode()).isEqualTo(409);
        assertThat(admin.change("POST", "/admin/bookings/" + second + "/assign",
                Map.of("technicianId", tech.id)).statusCode()).isEqualTo(409);
        assertThat(calendarRows(second)).isOne();
        assertThat(admin.get("/admin/bookings/" + first + "/auto-assign").body()).contains("ASSIGNED");
        assertThat(ok(customer.get("/bookings/" + first)).get("history").toString()).contains("SYSTEM");
    }

    private Map<String, Object> quote(int previous) {
        return Map.of("requestId", UUID.randomUUID(), "expectedVersion", previous, "items", List.of(
                Map.of("type", "LABOR", "description", "Công sửa", "unit", "lần", "quantity", 1, "unitPrice", 80000),
                Map.of("type", "PART", "description", "Linh kiện", "unit", "cái", "quantity", 2, "unitPrice", 100000)));
    }

    private Map<String, Object> choices(JsonNode quote, boolean labor, boolean part) {
        return Map.of("items", List.of(
                Map.of("itemId", quote.get("items").get(0).get("id").asString(), "approved", labor),
                Map.of("itemId", quote.get("items").get(1).get("id").asString(), "approved", part)));
    }

    @Test
    void surveyQuoteRevisionsApprovalAndRepairCollectOnlyApprovedCharges() throws Exception {
        var service = configured(Map.of("requiresQuote", true, "repairMinutes", 90, "autoAssign", true, "warrantyDays", 30));
        var worker = newTechnician(service);
        var customer = newCustomer();
        var survey = request(customer, service, addAddress(customer, AREA), 9);
        String order = "/bookings/" + survey;
        String path = "/technician/jobs/" + survey + "/quotes";
        assertThat(worker.browser.change("POST", path, quote(0)).statusCode()).isEqualTo(409);
        advance(survey, "IN_PROGRESS");
        assertThat(admin.change("POST", board(survey) + "/status", Map.of("status", "COMPLETED")).statusCode()).isEqualTo(409);
        var first = quote(0);
        var q1 = ok(worker.browser.change("POST", path, first)).get("quotes").get(0);
        assertThat(q1.get("totalVnd").asLong()).isEqualTo(280000);
        assertThat(ok(worker.browser.change("POST", path, first)).get("quotes").size()).isOne();
        var approve = choices(q1, true, false);
        var stranger = newCustomer();
        assertThat(stranger.change("POST", order + "/quotes/1/decision", approve).statusCode()).isEqualTo(404);
        ok(customer.change("POST", order + "/quotes/1/decision", approve));
        var q2 = ok(worker.browser.change("POST", path, quote(1))).get("quotes").get(0);
        assertThat(customer.change("POST", order + "/quotes/1/decision", approve).statusCode()).isEqualTo(409);
        assertThat(customer.change("POST", order + "/quotes/2/decision", approve).statusCode()).isEqualTo(400);
        var input = Map.of("version", 2, "startsAt", day.atTime(13, 0).toString());
        requestCash(customer, survey);
        ok(admin.change("POST", board(survey) + "/payment", Map.of()));
        advance(survey, "COMPLETED");
        assertThat(customer.change("POST", order + "/repair-booking", input).statusCode()).isEqualTo(409);
        var result = ok(customer.change("POST", order + "/quotes/2/decision", choices(q2, true, false)));
        assertThat(result.get("quotes").get(0).get("approvedVnd").asLong()).isEqualTo(80000);
        assertThat(result.toString()).contains("PARTIALLY_APPROVED", "SUPERSEDED");
        var repair = ok(customer.change("POST", order + "/repair-booking", input)).get("id").asString();
        assertThat(ok(customer.change("POST", order + "/repair-booking", input)).get("id").asString()).isEqualTo(repair);
        assertThat(worker.browser.change("POST", path, quote(2)).statusCode()).isEqualTo(409);
        var visit = ok(customer.get("/bookings/" + repair)).get("booking");
        assertThat(visit.get("priceVnd").asInt()).isEqualTo(80000);
        assertThat(visit.get("durationMinutes").asInt()).isEqualTo(90);
        assertThat(ok(worker.browser.get("/technician/jobs/" + repair + "/quotes")).get("quotes").get(0).get("items").size()).isOne();
        advance(repair, "IN_PROGRESS");
        requestCash(customer, repair);
        assertThat(admin.change("POST", board(repair) + "/payment", Map.of("amountVnd", 280000)).statusCode()).isEqualTo(409);
        ok(admin.change("POST", board(repair) + "/payment", Map.of()));
        ok(worker.browser.change("POST", "/technician/jobs/" + repair + "/complete", Map.of("resultNote", "Đã bàn giao")));
        assertThat(jdbc.sql("SELECT SUM(amount_vnd) FROM hc_booking_payment WHERE booking_id IN (?,?)")
                .params(survey, repair).query(Long.class).single()).isEqualTo(230000);
        assertThat(ok(customer.get(order + "/warranty")).toString()).contains("NOT_APPLICABLE");
        assertThat(ok(customer.get("/bookings/" + repair + "/warranty")).toString()).contains("ACTIVE");
    }

    @Test
    void invalidPricesAndRejectedQuotesCannotProduceARepair() throws Exception {
        String service = configured(Map.of("requiresQuote", true, "autoAssign", true));
        var tech = newTechnician(service);
        var customer = newCustomer();
        String id = request(customer, service, addAddress(customer, AREA), 9);
        String path = "/technician/jobs/" + id + "/quotes";
        advance(id, "IN_PROGRESS");
        for (int price : List.of(-1, 600000000)) {
            var invalid = Map.of("requestId", UUID.randomUUID(), "expectedVersion", 0, "items", List.of(
                    Map.of("type", "PART", "description", "Máy nén", "unit", "cái", "quantity", 2, "unitPrice", price)));
            assertThat(tech.browser.change("POST", path, invalid).statusCode()).isEqualTo(400);
        }
        var q = ok(tech.browser.change("POST", path, quote(0))).get("quotes").get(0);
        var result = ok(customer.change("POST", "/bookings/" + id + "/quotes/1/decision", choices(q, false, false)));
        assertThat(result.toString()).contains("REJECTED");
        requestCash(customer, id);
        ok(admin.change("POST", board(id) + "/payment", Map.of()));
        advance(id, "COMPLETED");
        assertThat(customer.change("POST", "/bookings/" + id + "/repair-booking",
                Map.of("version", 1, "startsAt", day.atTime(14,0).toString())).statusCode()).isEqualTo(409);
    }

    private static byte[] image() throws Exception {
        var bytes = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(4, 3, java.awt.image.BufferedImage.TYPE_INT_RGB),
                "png", bytes);
        return bytes.toByteArray();
    }

    @Test
    void photosArePrivateAndMandatoryOnAllWorkPaths() throws Exception {
        String service = configured(Map.of("requiresPhotos", true));
        var tech = newTechnician(service);
        var customer = newCustomer();
        var other = newCustomer();
        String upload = "/bookings/uploads";
        assertThat(customer.upload(upload, new byte[]{1, 2, 3}).statusCode()).isEqualTo(400);
        String photo = ok(customer.upload(upload, image())).get("id").asString();
        var body = new HashMap<>(booking(service, addAddress(other, AREA), 0, day.atTime(9, 0), ""));
        body.put("attachmentIds", List.of(photo));
        assertThat(other.change("POST", "/bookings", body).statusCode()).isEqualTo(409);
        body.put("addressId", addAddress(customer, AREA));
        String booking = ok(customer.change("POST", "/bookings", body)).get("booking").get("id").asString();
        String file = "/account/attachments/" + photo;
        assertThat(other.get(file).statusCode()).isEqualTo(404);
        assertThat(customer.change("DELETE", upload + "/" + photo, null).statusCode()).isEqualTo(404);
        assertThat(customer.get(file).headers().firstValue("Content-Type").orElse("")).isEqualTo("image/png");
        assertThat(admin.get(file).statusCode()).isEqualTo(200);
        var next = newTechnician(service);
        assertThat(tech.browser.get(file).statusCode()).isEqualTo(200);
        for (int i = 0; i < 5; i++) {
            ok(tech.browser.upload("/technician/jobs/" + booking + "/photos?kind=BEFORE", image()));
        }
        assertThat(tech.browser.upload("/technician/jobs/" + booking + "/photos?kind=BEFORE", image()).statusCode())
                .isEqualTo(400);
        ok(admin.change("POST", "/admin/bookings/" + booking + "/reassign",
                Map.of("technicianId", next.id, "reason", "Đổi ca")));
        assertThat(tech.browser.get(file).statusCode()).isEqualTo(404);
        assertThat(ok(tech.browser.get("/account/notifications")).toString()).contains("REVOKED").doesNotContain(booking);
        String proof = "/technician/jobs/" + booking + "/photos";
        assertThat(tech.browser.upload(proof + "?kind=BEFORE", image()).statusCode()).isEqualTo(404);
        assertThat(admin.change("POST", board(booking) + "/status", Map.of("status", "IN_PROGRESS"))
                .body()).contains("PHOTO_REQUIRED");
        assertThat(next.browser.upload(proof + "?kind=AFTER", image()).statusCode()).isEqualTo(409);
        ok(next.browser.upload(proof + "?kind=BEFORE", image()));
        advance(booking, "IN_PROGRESS");
        assertThat(next.browser.change("POST", "/account/jobs/" + booking + "/complete", Map.of("note", "Xong"))
                .body()).contains("PHOTO_REQUIRED");
        assertThat(admin.change("POST", board(booking) + "/status", Map.of("status", "COMPLETED"))
                .body()).contains("PHOTO_REQUIRED");
        ok(next.browser.upload(proof + "?kind=AFTER", image()));
        requestCash(customer, booking);
        ok(admin.change("POST", board(booking) + "/payment", Map.of()));
        advance(booking, "COMPLETED");
        var images = ok(customer.get("/bookings/" + booking + "/photos"));
        assertThat(images.size()).isEqualTo(8);
        assertThat(images.toString()).contains("CUSTOMER_REQUEST", "BEFORE", "AFTER");
    }

    @Test
    void complaintApprovalCreatesOneFreeVisitAndKeepsTheCoverageSnapshot() throws Exception {
        String service = configured(Map.of("warrantyDays", 7, "warrantyScope", "Công vệ sinh", "autoAssign", true));
        var tech = newTechnician(service);
        var customer = newCustomer();
        var other = newCustomer();
        String original = request(customer, service, addAddress(customer, AREA), 9);
        String path = "/bookings/" + original;
        String evidence = ok(customer.upload("/bookings/uploads", image())).get("id").asString();
        var input = Map.of("requestId", UUID.randomUUID(), "category", "QUALITY",
                "description", "Còn bụi", "attachmentIds", List.of(evidence));
        assertThat(customer.change("POST", path + "/complaints", input).statusCode()).isEqualTo(409);
        advance(original, "IN_PROGRESS");
        requestCash(customer, original);
        ok(admin.change("POST", board(original) + "/payment", Map.of()));
        advance(original, "COMPLETED");
        jdbc.sql("UPDATE hc_services SET warranty_days=0 WHERE id=?").param(service).update();
        assertThat(ok(customer.get(path + "/warranty")).toString()).contains("ACTIVE", "Công vệ sinh");
        assertThat(other.get(path + "/warranty").statusCode()).isEqualTo(404);
        assertThat(other.change("POST", path + "/complaints", input).statusCode()).isEqualTo(404);
        // A ticket opened on the last local calendar day remains eligible even if reviewed the next day.
        jdbc.sql("UPDATE hc_warranties SET expires_on=? WHERE booking_id=?").params(LocalDate.now(ZONE), original).update();
        String complaint = ok(customer.change("POST", path + "/complaints", input)).get("ticket").get("id").asString();
        assertThat(ok(customer.change("POST", path + "/complaints", input)).get("ticket").get("id").asString()).isEqualTo(complaint);
        assertThat(tech.browser.get("/account/attachments/" + evidence).statusCode()).isEqualTo(404);
        String endpoint = "/admin/complaints/" + complaint;
        assertThat(ok(admin.get(endpoint)).toString()).contains(evidence);
        assertThat(admin.get("/admin/complaints?status=OPEN").body()).contains(complaint);
        assertThat(customer.get(endpoint).statusCode()).isEqualTo(403);
        var close = Map.of("status", "CLOSED", "message", "Khách đã xác nhận.");
        assertThat(admin.change("PATCH", endpoint, close).statusCode()).isEqualTo(409);
        String privateNote = "Chỉ điều phối viên được biết";
        ok(admin.change("PATCH", endpoint, Map.of("status", "PROCESSING",
                "message", "Đang kiểm tra", "internalNote", privateNote)));
        assertThat(ok(admin.get(endpoint)).toString()).contains(privateNote);
        assertThat(ok(customer.get(path + "/complaints")).toString()).contains("Đang kiểm tra")
                .doesNotContain(privateNote, "internalNote");
        assertThat(ok(customer.change("POST", path + "/complaints", input)).toString()).doesNotContain(privateNote);
        var visit = Map.of("complaintId", complaint, "startsAt", day.atTime(14, 0).toString());
        assertThat(customer.change("POST", path + "/rework", visit).statusCode()).isEqualTo(409);
        var decision = Map.of("decision", "APPROVED", "reason", "Làm lại hạng mục vệ sinh");
        ok(admin.change("POST", endpoint + "/warranty-decision", decision));
        ok(admin.change("POST", endpoint + "/warranty-decision", decision));
        String rework = ok(customer.change("POST", path + "/rework", visit)).get("id").asString();
        assertThat(ok(customer.change("POST", path + "/rework", visit)).get("id").asString()).isEqualTo(rework);
        assertThat(admin.change("PATCH", endpoint, Map.of("status", "RESOLVED", "message", "Xong"))
                .statusCode()).isEqualTo(409);
        advance(rework, "IN_PROGRESS");
        advance(rework, "COMPLETED");
        assertThat(ok(admin.get(board(rework))).get("payment").get("status").asString()).isEqualTo("FREE");
        assertThat(ok(customer.get("/account/orders")).toString()).contains("FREE");
        assertThat(admin.change("POST", board(rework) + "/payment", Map.of("amountVnd", 1)).statusCode()).isEqualTo(409);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM hc_booking_payment WHERE booking_id=?").param(rework)
                .query(Integer.class).single()).isZero();
        assertThat(ok(customer.get("/bookings/" + rework + "/warranty")).get("originalId").asString()).isEqualTo(original);
        assertThat(ok(customer.get(path + "/warranty")).get("visits").size()).isOne();
        ok(admin.change("PATCH", endpoint, close));
        assertThat(ok(customer.get(path + "/complaints")).toString()).contains("RESOLVED", "CLOSED", "Đang kiểm tra");
        assertThat(ok(customer.get("/account/notifications")).toString())
                .contains("COMPLAINT_UPDATED", complaint).doesNotContain(privateNote);
    }

    @Test
    void expiredWarrantyDoesNotBlockComplaintsButDoesPreventFreeWork() throws Exception {
        String service = configured(Map.of("warrantyDays", 7, "autoAssign", true));
        newTechnician(service);
        var customer = newCustomer();
        String id = request(customer, service, addAddress(customer, AREA), 9);
        advance(id, "IN_PROGRESS");
        requestCash(customer, id);
        ok(admin.change("POST", board(id) + "/payment", Map.of()));
        advance(id, "COMPLETED");
        jdbc.sql("UPDATE hc_warranties SET issued_on=?, expires_on=? WHERE booking_id=?")
                .params(LocalDate.now(ZONE).minusDays(8), LocalDate.now(ZONE).minusDays(1), id).update();
        String path = "/bookings/" + id;
        assertThat(ok(customer.get(path + "/warranty")).toString()).contains("EXPIRED");
        var complaint = ok(customer.change("POST", path + "/complaints",
                Map.of("requestId", UUID.randomUUID(), "category", "QUALITY", "description", "Yêu cầu kiểm tra lại")));
        String endpoint = "/admin/complaints/" + complaint.get("ticket").get("id").asString() + "/warranty-decision";
        assertThat(admin.change("POST", endpoint, Map.of("decision", "APPROVED", "reason", "Kiểm tra"))
                .statusCode()).isEqualTo(409);
        ok(admin.change("POST", endpoint, Map.of("decision", "REJECTED", "reason", "Gửi sau thời hạn")));
        assertThat(ok(customer.get(path + "/complaints")).toString()).contains("REJECTED", "Gửi sau thời hạn");
    }

    @Test
    void legacyPendingOrdersCanRetryAfterRosterChanges() throws Exception {
        String service = createService(180000, 60);
        var worker = newTechnician(service);
        var customer = newCustomer();
        String id = request(customer, service, addAddress(customer, AREA), 9);
        // Reproduce an unassigned order created before automatic assignment became mandatory.
        jdbc.sql("DELETE FROM hc_technician_assignment WHERE booking_id=?").param(id).update();
        jdbc.sql("DELETE FROM hc_booking_events WHERE booking_id=? AND action='ASSIGNED'").param(id).update();
        jdbc.sql("DELETE FROM hc_auto_assignment_attempts WHERE booking_id=?").param(id).update();
        jdbc.sql("UPDATE hc_bookings SET status='PENDING',technician_id=NULL WHERE id=?").param(id).update();
        String move = "/bookings/" + id + "/reschedule";
        String auto = "/admin/bookings/" + id + "/auto-assign";
        assertThat(customer.change("POST", auto, null).statusCode()).isEqualTo(403);
        jdbc.sql("UPDATE hc_technician SET accepting=0 WHERE id=?").param(worker.id).update();
        assertThat(ok(admin.change("POST", auto, null)).toString()).contains("MANUAL");
        String needs = "/admin/dispatch/bookings?needsDispatch=true&date=" + day;
        assertThat(ok(admin.get(needs)).toString()).contains(id);
        assertThat(calendarRows(id)).isZero();
        jdbc.sql("UPDATE hc_technician SET accepting=1 WHERE id=?").param(worker.id).update();
        var pool = Executors.newFixedThreadPool(2);
        var go = new CountDownLatch(1);
        try {
            var retry = pool.submit(() -> { go.await(); return admin.change("POST", auto, null); });
            var manual = pool.submit(() -> { go.await(); return admin.change("POST", board(id) + "/assign",
                    Map.of("technicianId", worker.id)); });
            go.countDown();
            assertThat(retry.get().statusCode()).isIn(200,409);
            assertThat(manual.get().statusCode()).isIn(200,409);
        } finally {
            pool.shutdownNow();
        }
        var assigned = ok(customer.get("/bookings/" + id));
        assertThat(calendarRows(id)).isOne();
        assertThat(actions(assigned)).containsExactly("CREATED", "ASSIGNED");
        assertThat(ok(admin.get(needs)).toString()).doesNotContain(id);
        moveStart(id, LocalDateTime.now(ZONE).plusMinutes(45));
        assertThat(customer.change("POST", move, Map.of("startsAt", day.atTime(16,0).toString(),
                "expectedRevision", assigned.get("booking").get("revision").asInt())).statusCode()).isEqualTo(409);
    }

    @Test
    void cancellingAFreeVisitRetainsTheTicketAndAllowsAnIndependentClaim() throws Exception {
        String service = configured(Map.of("autoAssign", true, "warrantyDays", 7));
        newTechnician(service);
        var customer = newCustomer();
        var original = request(customer, service, addAddress(customer, AREA), 9);
        advance(original, "IN_PROGRESS");
        requestCash(customer, original);
        ok(admin.change("POST", board(original) + "/payment", Map.of()));
        advance(original, "COMPLETED");
        String order = "/bookings/" + original;
        for (int n = 0; n < 2; n++) {
            String ticket = ok(customer.change("POST", order + "/complaints",
                    Map.of("category", "QUALITY", "description", "Kiểm tra lại", "requestId", UUID.randomUUID())))
                    .get("ticket").get("id").asString();
            String path = "/admin/complaints/" + ticket;
            ok(admin.change("POST", path + "/warranty-decision", Map.of("decision", "APPROVED", "reason", "Làm lại")));
            var payload = Map.of("complaintId", ticket, "startsAt", day.atTime(14, 0).toString());
            String linked = ok(customer.change("POST", order + "/rework", payload)).get("id").asString();
            if (n == 0) {
                ok(customer.change("POST", "/bookings/" + linked + "/cancel", Map.of()));
                assertThat(ok(admin.get(path)).get("ticket").get("status").asString()).isEqualTo("PROCESSING");
                assertThat(ok(customer.change("POST", order + "/rework", payload)).get("id").asString()).isEqualTo(linked);
                ok(admin.change("PATCH", path, Map.of("status", "RESOLVED", "message", "Đã trao đổi với khách.")));
            } else {
                advance(linked, "IN_PROGRESS");
                advance(linked, "COMPLETED");
            }
            ok(admin.change("PATCH", path, Map.of("status", "CLOSED", "message", "Đã xác nhận kết quả.")));
        }
        var warranty = ok(customer.get(order + "/warranty"));
        assertThat(warranty.get("visits").size()).isEqualTo(2);
        assertThat(warranty.get("visits").toString()).contains("COMPLETED", "CANCELLED");
    }

    @Test
    void temporaryPhotosAreIdempotentSizeLimitedAndExpireSeparately() throws Exception {
        var customer = newCustomer();
        var other = newCustomer();
        String upload = "/bookings/uploads?requestId=" + UUID.randomUUID();
        String first = ok(customer.upload(upload, image())).get("id").asString();
        assertThat(ok(customer.upload(upload, image())).get("id").asString()).isEqualTo(first);
        assertThat(other.change("DELETE", "/bookings/uploads/" + first, null).statusCode()).isEqualTo(404);
        assertThat(customer.change("DELETE", "/bookings/uploads/" + first, null).statusCode()).isEqualTo(204);
        String active = ok(customer.upload("/bookings/uploads", image())).get("id").asString();
        String expired = ok(customer.upload("/bookings/uploads", image())).get("id").asString();
        jdbc.sql("UPDATE hc_booking_attachments SET created_ms=0 WHERE id=?").param(expired).update();
        assertThat(customer.get("/account/attachments/" + expired).statusCode()).isEqualTo(404);
        assertThat(customer.get("/account/attachments/" + active).statusCode()).isEqualTo(200);
        assertThat(customer.upload("/bookings/uploads", new byte[5*1024*1024+1]).statusCode()).isEqualTo(413);
    }

    // ---------- Dữ liệu thử ----------

    private record Technician(String id, Browser browser) {}

    private Map<String, Object> serviceInput(long price, int minutes) {
        return Map.of("categoryCode", "cleaning", "name", "Vệ sinh máy lạnh thử " + UUID.randomUUID(),
                "description", "Dịch vụ dùng cho kiểm thử đặt lịch", "priceVnd", price,
                "durationMinutes", minutes, "unit", "máy", "active", true);
    }

    private String createService(long price, int minutes) throws Exception {
        var response = admin.change("POST", "/admin/services", serviceInput(price, minutes));
        assertThat(response.statusCode()).isIn(200, 201);
        return parse(response).get("id").asString();
    }

    private Browser newCustomer() throws Exception {
        var browser = new Browser();
        String email = UUID.randomUUID() + "@example.test";
        assertThat(browser.change("POST", "/auth/register",
                Map.of("email", email, "fullName", "Khách thử nghiệm", "password", PASSWORD)).statusCode()).isEqualTo(201);
        assertThat(browser.login(email, PASSWORD).statusCode()).isEqualTo(204);
        return browser;
    }

    private String addAddress(Browser customer, String area) throws Exception {
        var response = customer.change("POST", "/account/addresses",
                Map.of("areaId", area, "label", "Nhà " + UUID.randomUUID().toString().substring(0, 6),
                        "streetAddress", "12 Lê Lợi"));
        assertThat(response.statusCode()).isEqualTo(201);
        return parse(response).get("id").asString();
    }

    /** Thợ có kỹ năng làm dịch vụ, phụ trách khu vực mẫu và có ca 07:00–21:00 vào ngày thử. */
    private Technician newTechnician(String service) throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        var input = new HashMap<String, Object>(Map.of("email", email, "fullName", "Thợ " + email.substring(0, 6),
                "password", PASSWORD));
        input.put("rules", Map.of("skills", List.of(service), "areas", List.of(AREA),
                "shifts", List.of(Map.of("weekday", day.getDayOfWeek().getValue(), "startMin", 420, "endMin", 1260)),
                "leaves", List.of()));
        var created = admin.change("POST", "/admin/technicians", input);
        assertThat(created.statusCode()).isEqualTo(201);
        var browser = new Browser();
        assertThat(browser.login(email, PASSWORD).statusCode()).isEqualTo(204);
        assertThat(browser.change("PUT", "/account/password",
                Map.of("currentPassword", PASSWORD, "newPassword", STAFF_PASSWORD)).statusCode()).isEqualTo(204);
        assertThat(browser.login(email, STAFF_PASSWORD).statusCode()).isEqualTo(204);
        return new Technician(parse(created).get("id").asString(), browser);
    }

    private Map<String, Object> booking(String service, String address, int revision, LocalDateTime start, String note) {
        return Map.of("serviceId", service, "addressId", address, "revision", revision,
                "startsAt", start.toString(), "note", note);
    }

    /** Dời giờ bắt đầu của đơn để thử các quy tắc phụ thuộc thời gian hiện tại. */
    private void moveStart(String id, LocalDateTime start) {
        var value = start.truncatedTo(ChronoUnit.MINUTES);
        jdbc.sql("UPDATE hc_bookings SET starts_on=?, starts_time=CAST(? AS TIME) WHERE id=?")
                .params(value.toLocalDate(), value.toLocalTime() + ":00", id).update();
    }

    private int calendarRows(String id) {
        return jdbc.sql("SELECT COUNT(*) FROM hc_technician_assignment WHERE booking_id=?")
                .param(id).query(Integer.class).single();
    }

    private static List<String> actions(JsonNode detail) {
        List<String> result = new ArrayList<>();
        detail.get("history").forEach(event -> result.add(event.get("action").asString()));
        return result;
    }

    private static String json(Object value) { return JSON.writeValueAsString(value); }

    private static JsonNode parse(HttpResponse<String> response) { return JSON.readTree(response.body()); }

    private final class Browser {
        private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();

        HttpResponse<String> upload(String path, byte[] file) throws Exception {
            assertThat(get("/auth/csrf").statusCode()).isEqualTo(204);
            String token = cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
                    .findFirst().orElseThrow().getValue();
            var body = HttpRequest.BodyPublishers.concat(
                    HttpRequest.BodyPublishers.ofString("--hcBoundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"image.png\"\r\nContent-Type: image/png\r\n\r\n"),
                    HttpRequest.BodyPublishers.ofByteArray(file),
                    HttpRequest.BodyPublishers.ofString("\r\n--hcBoundary--\r\n"));
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + path))
                    .header("X-XSRF-TOKEN", token).header("Content-Type", "multipart/form-data; boundary=hcBoundary")
                    .POST(body).build();
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }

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
