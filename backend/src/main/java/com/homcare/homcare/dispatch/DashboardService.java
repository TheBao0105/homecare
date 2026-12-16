package com.homcare.homcare.dispatch;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class DashboardService {
    static final int MAX_DAYS = 366;

    /**
     * Pending orders count by their scheduled date. Completed orders count by completion date and
     * collected money counts by the day it was recorded, all in Vietnam time.
     */
    record Summary(LocalDate from, LocalDate to, long pendingOrders, long completedOrders, long collectedVnd) {}

    private final JdbcClient db;

    DashboardService(JdbcClient db) {
        this.db = db;
    }

    Summary summary(LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(DispatchService.VIETNAM);
        LocalDate end = to == null ? today : to;
        LocalDate start = from == null ? end.minusDays(6) : from;
        if (start.isAfter(end) || ChronoUnit.DAYS.between(start, end) >= MAX_DAYS) {
            throw Problems.badRequest("Khoảng ngày không hợp lệ. Tối đa " + MAX_DAYS + " ngày.");
        }
        long fromMs = start.atStartOfDay(DispatchService.VIETNAM).toInstant().toEpochMilli();
        long toMs = end.plusDays(1).atStartOfDay(DispatchService.VIETNAM).toInstant().toEpochMilli();
        long pending = db.sql("""
                SELECT COUNT(*) FROM hc_bookings WHERE status='PENDING' AND starts_on>=? AND starts_on<=?
                """).params(start, end).query(Long.class).single();
        long completed = db.sql("""
                SELECT COUNT(*) FROM hc_bookings WHERE status='COMPLETED' AND completed_ms>=? AND completed_ms<?
                """).params(fromMs, toMs).query(Long.class).single();
        long collected = db.sql("""
                SELECT COALESCE(SUM(amount_vnd),0) FROM hc_booking_payment
                WHERE status='PAID' AND paid_ms>=? AND paid_ms<?
                """).params(fromMs, toMs).query(Long.class).single();
        return new Summary(start, end, pending, completed, collected);
    }
}
