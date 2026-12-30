INSERT INTO hc_services (id,category_code,name,description,price_vnd,duration_minutes,active,unit,warranty_days,auto_assign)
SELECT '00000000-0000-4000-8000-000000000014','cleaning',N'Vệ sinh máy lạnh',
       N'Làm sạch lưới lọc, dàn lạnh và kiểm tra đường thoát nước.',180000,60,1,N'máy',7,1
WHERE NOT EXISTS (SELECT 1 FROM hc_services WHERE id='00000000-0000-4000-8000-000000000014');

INSERT INTO hc_service_areas (id,name,active)
SELECT '00000000-0000-4000-8000-000000000002',N'Ngoài vùng phục vụ',0
WHERE NOT EXISTS (SELECT 1 FROM hc_service_areas WHERE id='00000000-0000-4000-8000-000000000002');
