INSERT INTO hc_service_areas (id, name, active)
SELECT '00000000-0000-4000-8000-000000000001', N'Trung tâm TP.HCM', 1
WHERE NOT EXISTS (SELECT 1 FROM hc_service_areas WHERE id = '00000000-0000-4000-8000-000000000001');

INSERT INTO hc_services (id, category_code, name, description, price_vnd, duration_minutes, active, warranty_days, auto_assign)
SELECT '00000000-0000-4000-8000-000000000011', 'cleaning', N'Vệ sinh nhà theo giờ',
       N'Dọn bếp, lau sàn và vệ sinh phòng tắm cho căn hộ. Giá áp dụng cho một lượt 2 giờ.', 250000, 120, 1, 1, 1
WHERE NOT EXISTS (SELECT 1 FROM hc_services WHERE id = '00000000-0000-4000-8000-000000000011');

INSERT INTO hc_services (id, category_code, name, description, price_vnd, duration_minutes, active, requires_quote, auto_assign, requires_photos, warranty_days, warranty_scope)
SELECT '00000000-0000-4000-8000-000000000012', 'repair', N'Khảo sát và chẩn đoán máy lạnh',
       N'Kiểm tra tại nhà và tư vấn phương án xử lý. Chi phí linh kiện và sửa chữa được báo riêng.', 150000, 45, 1, 1, 1, 1, 30, N'Công sửa chữa máy lạnh đã duyệt'
WHERE NOT EXISTS (SELECT 1 FROM hc_services WHERE id = '00000000-0000-4000-8000-000000000012');

INSERT INTO hc_services (id, category_code, name, description, price_vnd, duration_minutes, active, auto_assign)
SELECT '00000000-0000-4000-8000-000000000013', 'maintenance', N'Bảo trì máy nước nóng',
       N'Kiểm tra thiết bị, vệ sinh và rà soát các kết nối trong phạm vi gói bảo trì định kỳ.', 290000, 60, 1, 1
WHERE NOT EXISTS (SELECT 1 FROM hc_services WHERE id = '00000000-0000-4000-8000-000000000013');

INSERT INTO hc_services (id, category_code, name, description, price_vnd, duration_minutes, unit, active,
                         requires_quote, repair_minutes, auto_assign, warranty_days, warranty_scope)
SELECT s.id, s.category_code, s.name, s.description, s.price_vnd, s.duration_minutes, s.unit, 1,
       s.requires_quote, s.repair_minutes, 1, s.warranty_days, s.warranty_scope
FROM (VALUES
    ('00000000-0000-4000-8000-000000000015', 'cleaning', N'Giặt sofa vải 3 chỗ',
     N'Hút bụi, xử lý vết bẩn và giặt hút đệm, tựa lưng, tay vịn. Áp dụng cho sofa vải tối đa 3 chỗ, không gồm sofa da.',
     390000, 90, N'bộ', 0, 90, 2, N'Vệ sinh lại vùng còn bám bẩn sau khi khô'),
    ('00000000-0000-4000-8000-000000000016', 'cleaning', N'Tổng vệ sinh căn hộ sau chuyển nhà',
     N'Lau tủ trống, kính mặt trong, sàn, bếp và tối đa 2 phòng tắm cho căn hộ trống đến 60 m². Không gồm vận chuyển phế thải.',
     790000, 240, N'căn hộ', 0, 90, 1, N'Vệ sinh bổ sung các khu vực bị bỏ sót'),
    ('00000000-0000-4000-8000-000000000017', 'maintenance', N'Bảo dưỡng máy giặt cửa trước',
     N'Vệ sinh lồng, gioăng cửa, khay bột giặt và lọc xả. Chạy thử chu trình cấp, xả và vắt cho máy đến 10 kg.',
     350000, 120, N'máy', 0, 90, 7, N'Kiểm tra lại đường cấp, xả và gioăng đã bảo dưỡng'),
    ('00000000-0000-4000-8000-000000000018', 'maintenance', N'Bảo trì máy lọc nước RO',
     N'Đo chất lượng nước, kiểm tra áp lực, súc rửa bình chứa và rà rò rỉ. Giá chưa gồm lõi lọc thay mới.',
     220000, 60, N'máy', 0, 90, 14, N'Độ kín các đầu nối đã bảo trì'),
    ('00000000-0000-4000-8000-000000000019', 'maintenance', N'Bảo dưỡng máy hút mùi bếp',
     N'Tẩy dầu mỡ lưới lọc và cánh quạt, làm sạch khoang hút, kiểm tra độ ồn và lực hút. Chưa gồm bộ lọc thay thế.',
     260000, 75, N'máy', 0, 90, 7, N'Kiểm tra độ rung và lắp lại lưới lọc'),
    ('00000000-0000-4000-8000-000000000020', 'repair', N'Khảo sát rò rỉ đường nước',
     N'Khoanh vùng điểm rò tại một bếp hoặc phòng tắm, kiểm tra van và đầu nối. Báo giá sửa chữa, vật tư riêng trước khi thi công.',
     120000, 45, N'lượt', 1, 90, 30, N'Điểm rò đã sửa theo báo giá được duyệt'),
    ('00000000-0000-4000-8000-000000000021', 'repair', N'Chẩn đoán tủ lạnh kém lạnh',
     N'Đo nhiệt độ hai ngăn, kiểm tra quạt, gioăng và bộ xả đá. Phí khảo sát chưa gồm công sửa hoặc linh kiện.',
     160000, 60, N'tủ', 1, 120, 60, N'Công sửa và linh kiện đã thay theo báo giá được duyệt'),
    ('00000000-0000-4000-8000-000000000022', 'repair', N'Thay vòi rửa chén',
     N'Tháo vòi cũ, lắp một vòi mới do khách chuẩn bị, kiểm tra độ kín và thử nước. Áp dụng cho vị trí lắp có sẵn.',
     190000, 60, N'vòi', 0, 90, 30, N'Độ kín của mối nối tại vị trí lắp vòi')
) AS s(id, category_code, name, description, price_vnd, duration_minutes, unit,
       requires_quote, repair_minutes, warranty_days, warranty_scope)
WHERE NOT EXISTS (SELECT 1 FROM hc_services existing WHERE existing.id = s.id);
