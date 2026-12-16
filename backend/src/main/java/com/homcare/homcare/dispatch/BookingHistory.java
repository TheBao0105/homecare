package com.homcare.homcare.dispatch;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class BookingHistory {
    private final JdbcClient db;

    BookingHistory(JdbcClient db) {
        this.db = db;
    }

    public void record(String bookingId, BookingFlow.Actor actor, String action, String detail) {
        db.sql("""
                INSERT INTO hc_booking_history(id,booking_id,at_ms,actor_id,actor_name,action,detail)
                VALUES(?,?,?,?,?,?,?)
                """).params(UUID.randomUUID().toString(), bookingId, System.currentTimeMillis(),
                actor.id(), actor.name(), action, detail).update();
    }
}
