package com.homcare.homcare;

import static org.assertj.core.api.Assertions.assertThat;

import com.homcare.homcare.dispatch.Bookings;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(properties = {
        "homecare.sepay.mode=TEST", "homecare.sepay.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:homecare-demo-test;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "HOMECARE_ADMIN_EMAIL=",
        "HOMECARE_ADMIN_PASSWORD="
})
@ActiveProfiles("demo")
class DemoBookingTests {
    @Test
    void demoOrdersUseTheSharedSchema(@Autowired JdbcClient db, @Autowired Bookings bookings) {
        assertThat(db.sql("SELECT COUNT(*) FROM hc_bookings").query(Integer.class).single()).isEqualTo(6);
        assertThat(db.sql("SELECT COUNT(*) FROM hc_services WHERE active=1").query(Integer.class).single()).isEqualTo(12);
        assertThat(db.sql("SELECT COUNT(*) FROM hc_services WHERE auto_assign=1").query(Integer.class).single()).isEqualTo(12);
        assertThat(db.sql("""
                SELECT COUNT(k.service_id) FROM hc_technician t
                LEFT JOIN hc_technician_skill k ON t.id=k.technician_id GROUP BY t.id
                """).query(Integer.class).list()).hasSize(12).containsOnly(1);
        assertThat(db.sql("""
                SELECT COUNT(*) FROM hc_bookings b JOIN hc_technician_skill k
                  ON b.technician_id=k.technician_id AND b.service_id=k.service_id
                """).query(Integer.class).single()).isEqualTo(6);
        assertThat(db.sql("""
                SELECT COUNT(*) FROM hc_services s WHERE NOT EXISTS (
                    SELECT 1 FROM hc_technician_skill k JOIN hc_technician t ON k.technician_id=t.id
                    WHERE k.service_id=s.id AND t.accepting=1)
                """).query(Integer.class).single()).isZero();
        String prefix = "00000000-0000-4000-8000-0000000000b";
        assertThat(bookings.require(prefix + "4").status().name()).isEqualTo("ASSIGNED");
        assertThat(bookings.require(prefix + "5").paymentStatus()).isEqualTo("PAID");
        assertThat(bookings.require(prefix + "6").paymentStatus()).isEqualTo("UNPAID");
    }
}
