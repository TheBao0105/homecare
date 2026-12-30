package com.homcare.homcare.dispatch;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URL;
import java.time.Duration;

import com.ngrok.Forwarder;
import com.ngrok.Http;
import com.ngrok.HttpBuilder;
import com.ngrok.Session;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

class SePayConfigTests {
    private ApplicationContextRunner backend() {
        return new ApplicationContextRunner()
                .withInitializer(context -> context.getEnvironment().getPropertySources()
                        .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues("HOMECARE_SEPAY_ENABLED=true",
                        "HOMECARE_SEPAY_ACCOUNT=0012345678", "HOMECARE_SEPAY_BANK=MBBank", "HOMECARE_SEPAY_VA=",
                        "HOMECARE_SEPAY_TEST_WEBHOOK_SECRET=test-key", "HOMECARE_SEPAY_LIVE_WEBHOOK_SECRET=live-key")
                .withUserConfiguration(SePayConfig.class);
    }

    @ParameterizedTest
    @EnumSource(SePayConfig.Mode.class)
    void opensOneRestrictedWebhookAndClosesItWithTheBackend(SePayConfig.Mode mode) throws Exception {
        var builder = mock(Session.Builder.class);
        var session = mock(Session.class);
        var http = new HttpBuilder(session);
        var tunnel = mock(Forwarder.Endpoint.class);
        when(builder.connect()).thenReturn(session);
        when(session.httpEndpoint()).thenReturn(http);
        when(session.forwardHttp(same(http), any(URL.class))).thenReturn(tunnel);
        try (var sdk = mockStatic(Session.class)) {
            sdk.when(() -> Session.withAuthtoken("test-token")).thenReturn(builder);
            backend().withUserConfiguration(SePayNgrok.class)
                    .withPropertyValues("HOMECARE_SEPAY_MODE=" + mode, "HOMECARE_SEPAY_NGROK_AUTHTOKEN=test-token",
                            "NGROK_AUTHTOKEN=other-account",
                            "HOMECARE_SEPAY_NGROK_DOMAIN=homecare.ngrok-free.dev", "local.server.port=8123")
                    .run(context -> {
                        var ready = new ApplicationReadyEvent(new SpringApplication(SePayConfig.class),
                                new String[0], context.getSourceApplicationContext(), Duration.ZERO);
                        context.publishEvent(ready);
                        context.publishEvent(ready);
                        verify(builder).connect();
                        verify(session).forwardHttp(same(http),
                                argThat(url -> url.toString().equals("http://127.0.0.1:8123")));
                        assertThat(http.getDomain()).contains("homecare.ngrok-free.dev");
                        assertThat(http.getScheme()).isEqualTo(Http.Scheme.HTTPS);
                        assertThat(http.getTrafficPolicy().orElseThrow()).contains(
                                "req.method != 'POST' || req.url.path != '/api/sepay/webhook'", "status_code: 404");
                    });
            verify(tunnel).close();
            verify(session).close();
        }
    }

    @Test
    void skipsNgrokWhenDisabledOrMissingDomainOrToken() {
        try (var sdk = mockStatic(Session.class)) {
            for (String setting : new String[] {"homecare.sepay.enabled=false",
                    "homecare.sepay.ngrok-domain=", "homecare.sepay.ngrok-domain=invalid.example",
                    "homecare.sepay.ngrok-authtoken="}) {
                backend().withUserConfiguration(SePayNgrok.class)
                        .withPropertyValues("NGROK_AUTHTOKEN=test-token", "local.server.port=8123",
                                "HOMECARE_SEPAY_NGROK_DOMAIN=homecare.ngrok-free.dev", setting)
                        .run(context -> context.publishEvent(new ApplicationReadyEvent(new SpringApplication(SePayConfig.class),
                                new String[0], context.getSourceApplicationContext(), Duration.ZERO)));
            }
            sdk.verifyNoInteractions();
        }
    }

    @Test
    void defaultsToTestWithSeparateDatabaseAndKey() {
        backend().run(context -> {
            var config = context.getBean(SePayConfig.class);
            assertThat(config.mode).isEqualTo(SePayConfig.Mode.TEST);
            assertThat(config.key.getEncoded()).isEqualTo("test-key".getBytes(UTF_8));
            assertThat(context.getEnvironment().getProperty("spring.datasource.url")).contains("databaseName=HomeCareTest;");
        });
    }

    @Test
    void liveEnvironmentSwitchesDatabaseAndKeyAndCreatesRealQrForSameAccount() {
        backend().withPropertyValues("HOMECARE_SEPAY_MODE=LIVE").run(context -> {
            var config = context.getBean(SePayConfig.class);
            assertThat(config.mode).isEqualTo(SePayConfig.Mode.LIVE);
            assertThat(config.key.getEncoded()).isEqualTo("live-key".getBytes(UTF_8));
            assertThat(context.getEnvironment().getProperty("spring.datasource.url")).contains("databaseName=HomeCare;");

            var bookings = mock(Bookings.class);
            var order = mock(Bookings.Booking.class);
            when(bookings.lockForPayment("id")).thenReturn(order);
            when(order.customerId()).thenReturn("owner");
            when(order.status()).thenReturn(BookingStatus.PENDING);
            when(order.paymentStatus()).thenReturn("UNPAID");
            when(order.priceVnd()).thenReturn(250000L);
            try (var source = new SingleConnectionDataSource("jdbc:h2:mem:", true)) {
                var db = JdbcClient.create(source);
                db.sql("CREATE TABLE hc_sepay_requests(booking_id VARCHAR(36), payment_code VARCHAR(14))").update();
                var qr = new SePayService(db, bookings, mock(DispatchService.class), config).checkout("owner", "id");
                assertThat(qr.mode()).isEqualTo(SePayConfig.Mode.LIVE);
                assertThat(qr.qrUrl()).contains("acc=0012345678&bank=MBBank&amount=250000&des=" + qr.content());
            }
        });
        backend().withPropertyValues("HOMECARE_SEPAY_MODE=TEST").run(context ->
                assertThat(context.getEnvironment().getProperty("spring.datasource.url")).contains("databaseName=HomeCareTest;"));
    }

    @Test
    void neverGuessesWhichModeOwnsALegacySecret() {
        backend().withPropertyValues("HOMECARE_SEPAY_WEBHOOK_SECRET=unknown-key",
                "HOMECARE_SEPAY_TEST_WEBHOOK_SECRET=", "HOMECARE_SEPAY_LIVE_WEBHOOK_SECRET=")
                .run(context -> assertThat(context.getBean(SePayConfig.class).enabled()).isFalse());
    }

    @Test
    void rejectsAmbiguousOrIncompleteSettings() {
        backend().withPropertyValues("HOMECARE_SEPAY_MODE=LIVE", "HOMECARE_SEPAY_LIVE_WEBHOOK_SECRET=")
                .run(context -> assertThat(context).hasFailed());
        backend().withPropertyValues("HOMECARE_SEPAY_TEST_WEBHOOK_SECRET=live-key")
                .run(context -> assertThat(context).hasFailed());
        backend().withPropertyValues("HOMECARE_SEPAY_MODE=invalid")
                .run(context -> assertThat(context).hasFailed());
        backend().withPropertyValues("HOMECARE_DB_URL=jdbc:h2:mem:same", "HOMECARE_LIVE_DB_URL=jdbc:h2:mem:same")
                .run(context -> assertThat(context).hasFailed());
        backend().withPropertyValues("spring.profiles.active=sqlserver,demo", "HOMECARE_SEPAY_MODE=LIVE")
                .run(context -> assertThat(context).hasFailed());
    }
}
