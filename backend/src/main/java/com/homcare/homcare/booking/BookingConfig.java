package com.homcare.homcare.booking;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

/**
 * Nạp giá trị mặc định của module đặt lịch, gồm HOMECARE_BOOKING_PATH mà TV1 dùng để chuyển sang màn hình chọn giờ.
 * PropertySource có độ ưu tiên thấp nhất nên biến môi trường và application.properties vẫn ghi đè được.
 */
@Configuration(proxyBeanMethods = false)
@PropertySource(value = "classpath:booking.properties", encoding = "UTF-8")
class BookingConfig {
}
