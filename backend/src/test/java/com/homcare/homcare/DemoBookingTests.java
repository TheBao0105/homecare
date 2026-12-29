package com.homcare.homcare;

import static org.assertj.core.api.Assertions.assertThat;

import com.homcare.homcare.dispatch.Bookings;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(properties = {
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
        String prefix = "00000000-0000-4000-8000-0000000000b";
        assertThat(bookings.require(prefix + "4").status().name()).isEqualTo("ASSIGNED");
        assertThat(bookings.require(prefix + "5").paymentStatus()).isEqualTo("PAID");
        assertThat(bookings.require(prefix + "6").paymentStatus()).isEqualTo("UNPAID");
    }
}
