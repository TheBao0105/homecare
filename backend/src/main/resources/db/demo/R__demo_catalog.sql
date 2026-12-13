INSERT INTO hc_service_areas (id, name, active)
SELECT '00000000-0000-4000-8000-000000000001', N'Trung tâm TP.HCM', 1
WHERE NOT EXISTS (SELECT 1 FROM hc_service_areas WHERE id = '00000000-0000-4000-8000-000000000001');

INSERT INTO hc_services (id, category_code, name, description, price_vnd, duration_minutes, active)
SELECT '00000000-0000-4000-8000-000000000011', 'cleaning', N'Vệ sinh nhà theo giờ',
       N'Dọn bếp, lau sàn và vệ sinh phòng tắm cho căn hộ. Giá áp dụng cho một lượt 2 giờ.', 250000, 120, 1
WHERE NOT EXISTS (SELECT 1 FROM hc_services WHERE id = '00000000-0000-4000-8000-000000000011');

INSERT INTO hc_services (id, category_code, name, description, price_vnd, duration_minutes, active)
SELECT '00000000-0000-4000-8000-000000000012', 'repair', N'Khảo sát và chẩn đoán máy lạnh',
       N'Kiểm tra tại nhà và tư vấn phương án xử lý. Chi phí linh kiện và sửa chữa được báo riêng.', 150000, 45, 1
WHERE NOT EXISTS (SELECT 1 FROM hc_services WHERE id = '00000000-0000-4000-8000-000000000012');

INSERT INTO hc_services (id, category_code, name, description, price_vnd, duration_minutes, active)
SELECT '00000000-0000-4000-8000-000000000013', 'maintenance', N'Bảo trì máy nước nóng',
       N'Kiểm tra thiết bị, vệ sinh và rà soát các kết nối trong phạm vi gói bảo trì định kỳ.', 290000, 60, 1
WHERE NOT EXISTS (SELECT 1 FROM hc_services WHERE id = '00000000-0000-4000-8000-000000000013');
