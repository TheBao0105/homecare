package com.homcare.homcare.demo;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Demo accounts for the three roles, a small catalog, a technician roster and orders in every state.
 * Runs only with the {@code demo} profile and can be repeated: each row is created once by its fixed id
 * or email. The shared password is for local demos only.
 */
@Component
@Profile("demo")
class DemoDataSeeder implements ApplicationRunner {
    static final String PASSWORD = "Demo@123456";
    static final String ADMIN_EMAIL = "admin@demo.homecare.test";
    static final String CUSTOMER_EMAIL = "khach@demo.homecare.test";
    static final String TECH1_EMAIL = "tho1@demo.homecare.test";
    static final String TECH2_EMAIL = "tho2@demo.homecare.test";

    private static final Logger LOG = LoggerFactory.getLogger(DemoDataSeeder.class);
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String ADMIN = "00000000-0000-4000-8000-0000000000a1";
    private static final String CUSTOMER = "00000000-0000-4000-8000-0000000000c1";
    private static final String TECH1 = "00000000-0000-4000-8000-0000000000e1";
    private static final String TECH2 = "00000000-0000-4000-8000-0000000000e2";
    private static final String AREA = "00000000-0000-4000-8000-000000000001";
    private static final String CLEANING = "00000000-0000-4000-8000-000000000011";
    private static final String AIRCON = "00000000-0000-4000-8000-000000000014";
    private static final String ADDRESS = "00000000-0000-4000-8000-0000000000d1";
    private static final String STREET = "12 Nguyễn Huệ, Quận 1";
    private static final String AREA_NAME = "Trung tâm TP.HCM";
    private static final String ADMIN_NAME = "Điều phối viên Demo";
    private static final String CUSTOMER_NAME = "Khách hàng Demo";

    private final JdbcClient db;
    private final PasswordEncoder encoder;

    DemoDataSeeder(JdbcClient db, PasswordEncoder encoder) {
        this.db = db;
        this.encoder = encoder;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        catalog();
        account(ADMIN, ADMIN_EMAIL, ADMIN_NAME, "0900000001", "ADMIN");
        account(CUSTOMER, CUSTOMER_EMAIL, CUSTOMER_NAME, "0900000002", "CUSTOMER");
        technician(TECH1, TECH1_EMAIL, "Thợ Minh", "0900000003");
        technician(TECH2, TECH2_EMAIL, "Thợ Lan", "0900000004");
        if (count("SELECT COUNT(*) FROM hc_customer_addresses WHERE id=?", ADDRESS) == 0) {
            db.sql("""
                    INSERT INTO hc_customer_addresses(id,customer_id,area_id,label,street_address,archived)
                    VALUES(?,?,?,?,?,0)
                    """).params(ADDRESS, CUSTOMER, AREA, "Nhà", STREET).update();
        }
        var today = LocalDate.now(VIETNAM);
        pending("00000000-0000-4000-8000-0000000000b1", CLEANING, today.plusDays(1), LocalTime.of(9, 0));
        pending("00000000-0000-4000-8000-0000000000b2", AIRCON, today.plusDays(1), LocalTime.of(14, 0));
        pending("00000000-0000-4000-8000-0000000000b3", CLEANING, today.plusDays(2), LocalTime.of(10, 0));
        assigned("00000000-0000-4000-8000-0000000000b4", CLEANING, today.plusDays(1), LocalTime.of(8, 0));
        completed("00000000-0000-4000-8000-0000000000b5", AIRCON, today.minusDays(1), LocalTime.of(9, 0), TECH1, true);
        completed("00000000-0000-4000-8000-0000000000b6", CLEANING, today.minusDays(2), LocalTime.of(13, 0), TECH2, false);
        LOG.info("Demo data is ready. Sign in with {}, {}, {} or {} using the shared demo password.",
                ADMIN_EMAIL, CUSTOMER_EMAIL, TECH1_EMAIL, TECH2_EMAIL);
    }

    private int count(String sql, Object param) {
        return db.sql(sql).param(param).query(Integer.class).single();
    }

    private void catalog() {
        db.sql("""
                INSERT INTO hc_service_areas(id,name,active)
                SELECT ?,?,1 WHERE NOT EXISTS (SELECT 1 FROM hc_service_areas WHERE id=?)
                """).params(AREA, AREA_NAME, AREA).update();
        service(CLEANING, "Vệ sinh nhà theo giờ",
                "Dọn bếp, lau sàn và vệ sinh phòng tắm cho căn hộ. Giá áp dụng cho một lượt 2 giờ.",
                250000, 120, "lượt");
        service(AIRCON, "Vệ sinh máy lạnh",
                "Làm sạch lưới lọc, dàn lạnh và kiểm tra đường thoát nước.", 180000, 60, "máy");
    }

    private void service(String id, String name, String description, long price, int minutes, String unit) {
        db.sql("""
                INSERT INTO hc_services(id,category_code,name,description,price_vnd,duration_minutes,active,unit)
                SELECT ?,'cleaning',?,?,?,?,1,? WHERE NOT EXISTS (SELECT 1 FROM hc_services WHERE id=?)
                """).params(id, name, description, price, minutes, unit, id).update();
    }

    private void account(String id, String email, String name, String phone, String role) {
        if (count("SELECT COUNT(*) FROM hc_accounts WHERE email=?", email) > 0) return;
        db.sql("""
                INSERT INTO hc_accounts(id,email,password_hash,full_name,phone,account_role,must_change_password)
                VALUES(?,?,?,?,?,?,0)
                """).params(id, email, encoder.encode(PASSWORD), name, phone, role).update();
    }

    private void technician(String id, String email, String name, String phone) {
        account(id, email, name, phone, "TECHNICIAN");
        if (count("SELECT COUNT(*) FROM hc_technician WHERE id=?", id) > 0) return;
        db.sql("INSERT INTO hc_technician(id,accepting) VALUES(?,1)").param(id).update();
        for (String skill : new String[] {CLEANING, AIRCON}) {
            db.sql("INSERT INTO hc_technician_skill VALUES(?,?)").params(id, skill).update();
        }
        db.sql("INSERT INTO hc_technician_area VALUES(?,?)").params(id, AREA).update();
        for (int weekday = 1; weekday <= 7; weekday++) {
            db.sql("INSERT INTO hc_technician_shift VALUES(?,?,?,?)").params(id, weekday, 8 * 60, 18 * 60).update();
        }
    }

    private record Service(String name, long price, int minutes) {}

    private boolean insertBooking(String id, String serviceId, LocalDate day, LocalTime time, String status,
                                  String technicianId, Long completedMs, long createdMs) {
        if (count("SELECT COUNT(*) FROM hc_bookings WHERE id=?", id) > 0) return false;
        var s = db.sql("SELECT name, price_vnd, duration_minutes FROM hc_services WHERE id=?").param(serviceId)
                .query((rs, row) -> new Service(rs.getString(1), rs.getLong(2), rs.getInt(3))).single();
        var end = day.atTime(time).plusMinutes(s.minutes());
        db.sql("""
                INSERT INTO hc_bookings(id,customer_id,service_id,area_id,service_name,price_vnd,duration_minutes,
                    street_address,area_name,starts_on,starts_time,status,technician_id,created_ms,updated_ms,
                    address_id,address_label,category_code,unit,ends_on,ends_time,customer_note,revision)
                SELECT ?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'Nhà',category_code,unit,?,?,'',0 FROM hc_services WHERE id=?
                """).params(id, CUSTOMER, serviceId, AREA, s.name(), s.price(), s.minutes(), STREET, AREA_NAME,
                day, time, status, technicianId, createdMs, completedMs == null ? createdMs : completedMs,
                ADDRESS, end.toLocalDate(), end.toLocalTime(), serviceId).update();
        event(id, 1, createdMs, "CREATED", null, "PENDING", null);
        return true;
    }

    private void pending(String id, String serviceId, LocalDate day, LocalTime time) {
        insertBooking(id, serviceId, day, time, "PENDING", null, null, System.currentTimeMillis() - 3_600_000L);
    }

    private void assigned(String id, String serviceId, LocalDate day, LocalTime time) {
        long created = System.currentTimeMillis() - 7_200_000L;
        if (!insertBooking(id, serviceId, day, time, "CONFIRMED", TECH1, null, created)) return;
        var start = day.atTime(time);
        int minutes = db.sql("SELECT duration_minutes FROM hc_bookings WHERE id=?").param(id)
                .query(Integer.class).single();
        var end = start.plusMinutes(minutes);
        db.sql("""
                INSERT INTO hc_technician_assignment(booking_id,technician_id,service_id,area_id,
                    starts_on,starts_time,ends_on,ends_time) VALUES(?,?,?,?,?,?,?,?)
                """).params(id, TECH1, serviceId, AREA, start.toLocalDate(), start.toLocalTime(),
                end.toLocalDate(), end.toLocalTime()).update();
        event(id, 2, created + 60_000L, "ASSIGNED", "PENDING", "CONFIRMED", TECH1);
    }

    private void completed(String id, String serviceId, LocalDate day, LocalTime time, String technicianId,
                           boolean paid) {
        long created = day.atTime(time).atZone(VIETNAM).toInstant().toEpochMilli() - 86_400_000L;
        long done = day.atTime(time).plusHours(2).atZone(VIETNAM).toInstant().toEpochMilli();
        if (!insertBooking(id, serviceId, day, time, "COMPLETED", technicianId, done, created)) return;
        event(id, 2, created + 60_000L, "ASSIGNED", "PENDING", "CONFIRMED", technicianId);
        event(id, 3, done - 3_600_000L, "STARTED", "CONFIRMED", "IN_PROGRESS", technicianId);
        event(id, 4, done, "COMPLETED", "IN_PROGRESS", "COMPLETED", technicianId);
        if (paid) {
            long price = db.sql("SELECT price_vnd FROM hc_bookings WHERE id=?").param(id).query(Long.class).single();
            db.sql("""
                    INSERT INTO hc_booking_payment(booking_id,status,amount_vnd,paid_ms,recorded_by)
                    VALUES(?,'PAID',?,?,?)
                    """).params(id, price, done + 600_000L, ADMIN).update();
            log(id, done + 600_000L, ADMIN, ADMIN_NAME, "PAID", "Ghi nhận đã thu tiền tại nhà.");
        }
    }

    private void event(String id, int seq, long at, String action, String from, String to, String technician) {
        db.sql("""
                INSERT INTO hc_booking_events(id, booking_id, seq, action, from_status, to_status,
                    actor_id, actor_role, technician_id, created_ms)
                VALUES(?,?,?,?,?,?,?,?,?,?)
                """).params(UUID.randomUUID().toString(), id, seq, action, from, to,
                seq == 1 ? CUSTOMER : ADMIN, seq == 1 ? "CUSTOMER" : "ADMIN", technician, at).update();
    }

    private void log(String bookingId, long at, String actorId, String actorName, String action, String detail) {
        db.sql("""
                INSERT INTO hc_booking_history(id,booking_id,at_ms,actor_id,actor_name,action,detail)
                VALUES(?,?,?,?,?,?,?)
                """).params(UUID.randomUUID().toString(), bookingId, at, actorId, actorName, action, detail).update();
    }
}
