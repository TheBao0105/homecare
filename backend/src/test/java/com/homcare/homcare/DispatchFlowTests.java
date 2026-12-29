package com.homcare.homcare;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Dispatch, home payment, review and dashboard, driven through the HTTP API like a real browser. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${HOMECARE_TEST_DB_URL:jdbc:h2:mem:homecare-test;DB_CLOSE_DELAY=-1}",
        "spring.datasource.username=${HOMECARE_TEST_DB_USERNAME:sa}",
        "spring.datasource.password=${HOMECARE_TEST_DB_PASSWORD:}",
        "HOMECARE_ADMIN_EMAIL=administrator@example.test",
        "HOMECARE_ADMIN_PASSWORD=initial-admin-test-password",
        "homecare.booking.start-early-minutes=5760", // Allow the worker test to run before its future slot.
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
    void dispatcherAssignsTracksCollectsPaymentAndCustomerReviewsOnce() throws Exception {
        var admin = new Browser();
        assertThat(admin.login(ADMIN_EMAIL, ADMIN_PASSWORD).statusCode()).isEqualTo(204);
        var customer = new Browser();
        register(customer);
        String tech1 = technician(admin);
        String tech2 = technician(admin);
        String first = booking(customer, LocalTime.of(9, 0));
        String overlapping = booking(customer, LocalTime.of(10, 0));

        // The board lists the pending order and the customer sees it as still waiting.
        var board = admin.get(BOARD + "?status=PENDING&date=" + DAY + "&areaId=" + AREA);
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

        // Assignment takes effect once and blocks overlapping work for the same technician.
        var assigned = admin.change("POST", BOARD + "/" + first + "/assign", Map.of("technicianId", tech1));
        assertThat(assigned.statusCode()).isEqualTo(200);
        assertThat(parse(assigned).get("booking").get("status").asString()).isEqualTo("ASSIGNED");
        assertThat(assignmentOwner(first)).isEqualTo(tech1);
        assertThat(admin.get(BOARD + "?status=ASSIGNED&date=" + DAY).body()).contains(first);
        assertThat(customer.get("/bookings/" + first).body()).contains("CONFIRMED", "ASSIGNED");
        assertThat(admin.change("POST", BOARD + "/" + first + "/assign", Map.of("technicianId", tech2))
                .statusCode()).isEqualTo(409);
        var competing = admin.get(BOARD + "/" + overlapping).body();
        assertThat(competing).contains(tech2).doesNotContain(tech1);
        var blocked = admin.change("POST", BOARD + "/" + overlapping + "/assign", Map.of("technicianId", tech1));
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

        // Money and reviews only follow a completed order.
        String payment = BOARD + "/" + first + "/payment";
        String status = BOARD + "/" + first + "/status";
        String review = "/account/orders/" + first + "/review";
        assertThat(admin.change("POST", payment, Map.of()).statusCode()).isEqualTo(409);
        assertThat(customer.change("POST", review, Map.of("rating", 5)).statusCode()).isEqualTo(409);
        assertThat(admin.change("POST", status, Map.of("status", "COMPLETED")).statusCode()).isEqualTo(409);
        assertThat(admin.change("POST", status, Map.of("status", "IN_PROGRESS")).statusCode()).isEqualTo(200);
        assertThat(admin.change("POST", reassign, Map.of("technicianId", tech1, "reason", "Quá muộn"))
                .statusCode()).isEqualTo(409);
        assertThat(admin.change("POST", status, Map.of("status", "COMPLETED")).statusCode()).isEqualTo(200);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM hc_technician_assignment WHERE booking_id=?").param(first)
                .query(Integer.class).single()).isZero();

        // Payment is its own state, recorded once.
        assertThat(parse(admin.get(BOARD + "/" + first)).get("payment").get("status").asString())
                .isEqualTo("UNPAID");
        var paid = admin.change("POST", payment, Map.of());
        assertThat(paid.statusCode()).isEqualTo(200);
        assertThat(parse(paid).get("payment").get("status").asString()).isEqualTo("PAID");
        assertThat(parse(paid).get("payment").get("amountVnd").asInt()).isEqualTo(250000);
        assertThat(admin.change("POST", payment, Map.of()).statusCode()).isEqualTo(409);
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

    @Test
    void customerBooksTechnicianWorksAndCancelFreesTheSlot() throws Exception {
        var admin = new Browser();
        assertThat(admin.login(ADMIN_EMAIL, ADMIN_PASSWORD).statusCode()).isEqualTo(204);
        var customer = new Browser();
        register(customer);
        String tech = technician(admin);
        String techEmail = jdbc.sql("SELECT email FROM hc_accounts WHERE id=?").param(tech).query(String.class).single();
        jdbc.sql("UPDATE hc_accounts SET must_change_password=0 WHERE id=?").param(tech).update();
        var worker = new Browser();
        assertThat(worker.login(techEmail, PASSWORD).statusCode()).isEqualTo(204);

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

        // Only the assigned technician can work the order.
        assertThat(worker.change("POST", "/account/jobs/" + id + "/start", null).statusCode()).isEqualTo(404);
        assertThat(admin.change("POST", BOARD + "/" + id + "/assign", Map.of("technicianId", tech)).statusCode())
                .isEqualTo(200);
        assertThat(worker.get("/account/jobs").body()).contains(id, "Có chó");
        assertThat(customer.get("/account/jobs").statusCode()).isEqualTo(403);
        assertThat(worker.change("POST", "/account/jobs/" + id + "/complete", Map.of()).statusCode()).isEqualTo(409);
        assertThat(worker.change("POST", "/account/jobs/" + id + "/start", null).statusCode()).isEqualTo(204);
        assertThat(customer.change("POST", "/account/orders/" + id + "/cancel", Map.of()).statusCode()).isEqualTo(409);
        assertThat(worker.change("POST", "/account/jobs/" + id + "/complete", Map.of("note", "Đã xong")).statusCode())
                .isEqualTo(204);
        assertThat(admin.get(BOARD + "/" + id).body()).contains("Đã xong", "COMPLETED");
        assertThat(customer.get("/bookings/" + id).body()).contains("Đã xong", "COMPLETED", "STARTED");
        assertThat(admin.change("POST", BOARD + "/" + id + "/payment", Map.of()).statusCode()).isEqualTo(200);
        assertThat(customer.get("/account/orders").body()).contains("\"paymentStatus\":\"PAID\"");

        // Cancelling an assigned order releases the technician's time slot.
        var second = customer.change("POST", "/account/bookings", request);
        String secondId = parse(second).get("id").asString();
        assertThat(admin.change("POST", BOARD + "/" + secondId + "/assign", Map.of("technicianId", tech))
                .statusCode()).isEqualTo(200);
        assertThat(customer.change("POST", "/account/orders/" + secondId + "/cancel", Map.of()).statusCode())
                .isEqualTo(204);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM hc_technician_assignment WHERE booking_id=?").param(secondId)
                .query(Integer.class).single()).isZero();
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
