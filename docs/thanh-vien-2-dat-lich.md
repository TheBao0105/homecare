# Thành viên 2 — Đặt lịch và công việc kỹ thuật viên

Tài liệu bàn giao phần 2: luồng đặt lịch của khách, vòng đời đơn, màn hình công việc của kỹ thuật viên và các API lõi cho màn hình điều phối của TV3.

## Phạm vi và nguyên tắc tích hợp

Phần 2 nằm trong các file riêng. Code của TV1 và TV3 giữ nguyên, trừ hai chỗ khai báo dùng chung ở frontend. Hai chỗ này chỉ được **thêm dòng**:

| File dùng chung | Thay đổi |
| --- | --- |
| `frontend/src/app/app.routes.ts` | Thêm 4 route `lich-hen`, `lich-hen/moi`, `lich-hen/:id`, `cong-viec`, dùng lại guard `access()` |
| `frontend/src/app/app.html` | Thêm link **Lịch hẹn** cho khách và **Công việc** cho kỹ thuật viên |

Backend dùng các điểm nối TV1 đã chừa sẵn:

- `BookingSelectionService.verify`: kiểm tra lại dịch vụ còn nhận đặt, phiên bản giá, địa chỉ thuộc khách và nằm trong vùng phục vụ ngay trong giao dịch tạo đơn.
- `TechnicianService.lockCalendar` và `availableByRoster`: khóa lịch thợ rồi kiểm tra kỹ năng, khu vực, ca làm và lịch nghỉ.
- Bảng `hc_technician_assignment`: TV2 ghi dòng lịch khi phân công, chuyển dòng khi đổi thợ, xóa dòng khi hủy hoặc hoàn thành. Màn hình quản trị của TV1 và `GET /api/account/assignments` đọc lịch này.
- `HOMECARE_BOOKING_PATH`: mặc định là `/lich-hen/moi`, khai báo trong `backend/src/main/resources/booking.properties`. Sau khi khách xác nhận địa chỉ ở `/dat-lich/:id`, trang sẽ chuyển sang màn hình chọn giờ. Biến môi trường cùng tên vẫn ghi đè được giá trị này.

Quyền cho API mới được khai báo trong chuỗi bảo mật riêng `BookingSecurityConfig`. Chuỗi này có `@Order(1)` và chỉ áp dụng cho `/api/bookings/**`, `/api/technician/jobs/**`, `/api/admin/bookings/**`, nên không cần sửa `SecurityConfig` của TV1. Chuỗi riêng vẫn dùng chung phiên đăng nhập, cookie CSRF, quy ước 401/403 và kiểm tra `session_version`.

## Danh sách file

| Vị trí | Nội dung |
| --- | --- |
| `backend/src/main/resources/db/migration/V5__booking_orders.sql` | Bảng `hc_bookings` (có ảnh chụp dịch vụ và địa chỉ) và `hc_booking_events` (lịch sử xử lý) |
| `backend/src/main/resources/booking.properties` | Quy tắc thời gian và `HOMECARE_BOOKING_PATH` mặc định |
| `backend/.../booking/BookingStatus.java` | Bảng chuyển trạng thái hợp lệ |
| `backend/.../booking/BookingPolicy.java` | Giờ phục vụ, thời gian đặt trước, hạn tự hủy, giờ được bắt đầu |
| `backend/.../booking/BookingStore.java` | Truy vấn SQL, ghi lịch sử, thao tác lịch thợ |
| `backend/.../booking/CustomerBookingService.java` + `CustomerBookingController.java` | API của khách |
| `backend/.../booking/TechnicianJobService.java` + `TechnicianJobController.java` | API của kỹ thuật viên |
| `backend/.../booking/DispatchService.java` + `DispatchController.java` | API điều phối cho TV3 |
| `backend/.../booking/BookingSecurityConfig.java` | Phân quyền cho các API trên |
| `backend/src/test/java/com/homcare/homcare/BookingFlowTests.java` | Kiểm thử tích hợp HTTP |
| `frontend/src/app/features/booking/` | Màn hình chọn giờ, lịch hẹn của khách, chi tiết đơn, công việc của thợ, kèm bài kiểm thử |

## Vòng đời đơn

```
PENDING ──phân công──▶ CONFIRMED ──bắt đầu──▶ IN_PROGRESS ──hoàn thành──▶ COMPLETED
   │                      │
   └──────hủy─────────────┴──hủy──▶ CANCELLED
```

| Thao tác | Ai làm | Điều kiện |
| --- | --- | --- |
| Tạo đơn | Khách | Dịch vụ còn nhận đặt, đúng `revision`, địa chỉ của mình và trong vùng phục vụ. Giờ chọn theo bước 15 phút, cách hiện tại ít nhất 2 giờ, tối đa 60 ngày, nằm gọn trong 07:00–21:00. Không trùng giờ với đơn đang mở khác tại cùng địa chỉ. |
| Phân công | Admin | Đơn `PENDING`, giờ hẹn chưa qua, thợ đủ điều kiện theo `availableByRoster` và không trùng lịch |
| Đổi thợ | Admin | Đơn `CONFIRMED`, bắt buộc có lý do, thợ mới khác thợ cũ và đủ điều kiện |
| Bắt đầu | Thợ được giao | Đơn `CONFIRMED`, sớm nhất 60 phút trước giờ hẹn |
| Hoàn thành | Thợ được giao | Đơn `IN_PROGRESS`, bắt buộc có ghi chú kết quả. Dòng lịch thợ được giải phóng. |
| Hủy | Khách | Đơn `PENDING`, hoặc `CONFIRMED` khi còn ít nhất 2 giờ trước giờ hẹn |
| Hủy | Admin | Đơn `PENDING` hoặc `CONFIRMED`, bắt buộc có lý do |

Mỗi thao tác ghi một dòng vào `hc_booking_events` gồm người thực hiện, vai trò, thời gian, thợ liên quan và lý do. Các giá trị thời gian có thể chỉnh trong `booking.properties`.

## Chống phân công trùng giờ

Mọi thao tác ghi đều chạy trong một giao dịch SQL Server theo thứ tự:

1. `UPDATE hc_bookings SET revision = revision + 1 WHERE id = ?` khóa dòng đơn. Hai admin thao tác cùng một đơn sẽ phải chạy lần lượt.
2. `TechnicianService.lockCalendar(thợ)` khóa dòng `hc_technician`. Hai yêu cầu phân công cho cùng một thợ sẽ chạy lần lượt, kể cả khi là hai đơn khác nhau.
3. Kiểm tra `availableByRoster` và tìm dòng `hc_technician_assignment` có khung giờ giao nhau (`start < end_khác AND end > start_khác`).
4. Ghi dòng lịch, cập nhật đơn sang `CONFIRMED`, ghi lịch sử rồi commit.

Yêu cầu thứ hai chỉ đọc lịch sau khi yêu cầu thứ nhất đã commit, nên sẽ thấy dòng lịch mới và nhận `409 SCHEDULE_CONFLICT`. Khi đổi thợ, hai mã thợ được khóa theo thứ tự tăng dần để tránh deadlock. Bài kiểm thử `overlappingAssignmentsRaceOnlyOneWinsAndCancellingFreesTheSlot` gửi hai yêu cầu song song và kiểm tra chỉ đúng một yêu cầu thành công.

## API

Lỗi trả về dạng `ProblemDetail` giống phần của TV1: thông báo tiếng Việt nằm trong `detail`, mã lỗi nghiệp vụ nằm trong `code`.

### Khách hàng (CUSTOMER)

| API | Mô tả |
| --- | --- |
| `GET /api/bookings/rules` | Giờ phục vụ, thời gian đặt trước, bước chọn giờ, hạn tự hủy |
| `POST /api/bookings` | Gửi `{serviceId, addressId, revision, startsAt: "2026-12-27T09:00", note}`. Trả `201` và chi tiết đơn. Nếu dịch vụ đã đổi, trả `409` kèm trường `service` mới. |
| `GET /api/bookings?status=&page=0&size=10` | Lịch sử đặt lịch của chính khách |
| `GET /api/bookings/{id}` | Chi tiết, lịch sử xử lý và `customerMayCancel` |
| `POST /api/bookings/{id}/cancel` | Gửi `{reason}` (không bắt buộc) |

### Kỹ thuật viên (TECHNICIAN)

| API | Mô tả |
| --- | --- |
| `GET /api/technician/jobs?scope=active` | Đơn `CONFIRMED` và `IN_PROGRESS` được giao. Dùng `scope=done` để xem 50 đơn hoàn thành gần nhất. |
| `GET /api/technician/jobs/{id}` | Chi tiết, chỉ với đơn đang giao cho mình |
| `POST /api/technician/jobs/{id}/start` | Bắt đầu công việc |
| `POST /api/technician/jobs/{id}/complete` | Gửi `{resultNote}` để hoàn thành |

Đơn không thuộc thợ đang đăng nhập trả `404`.

### Điều phối (ADMIN), dành cho màn hình của TV3

| API | Mô tả |
| --- | --- |
| `GET /api/admin/bookings?status=&date=YYYY-MM-DD&areaId=&q=&page=0&size=20` | Danh sách đơn có lọc, sắp theo giờ hẹn gần nhất. `q` tìm theo tên hoặc số điện thoại khách, tên dịch vụ, địa chỉ. |
| `GET /api/admin/bookings/{id}` | Chi tiết và lịch sử |
| `GET /api/admin/bookings/{id}/candidates` | Thợ có kỹ năng và phụ trách khu vực của đơn, gồm `available`, `reason` (lý do chưa phân công được) và `jobsThatDay`. Người phù hợp và ít việc xếp trước. |
| `POST /api/admin/bookings/{id}/assign` | Gửi `{technicianId}` |
| `POST /api/admin/bookings/{id}/reassign` | Gửi `{technicianId, reason}` |
| `POST /api/admin/bookings/{id}/cancel` | Gửi `{reason}` |

Mã lỗi `409`: `INVALID_TRANSITION`, `SCHEDULE_CONFLICT` (trường `details` liệt kê các đơn đang trùng), `TECHNICIAN_UNAVAILABLE`, `BOOKING_EXPIRED`, `DUPLICATE_BOOKING`, `CANCEL_TOO_LATE`, `TOO_EARLY`.

Khi TV1 báo `ASSIGNMENT_CONFLICT` lúc admin đổi ca hoặc cho thợ nghỉ, dùng `reassign` cho từng đơn trong `details` rồi lưu lại hồ sơ thợ.

## Màn hình

| Đường dẫn | Vai trò | Nội dung |
| --- | --- | --- |
| `/lich-hen/moi?serviceId=&addressId=&revision=` | Khách | Chọn ngày, chọn giờ trong các khung hợp lệ, nhập ghi chú rồi gửi yêu cầu |
| `/lich-hen` | Khách | Lịch hẹn của tôi: lọc theo trạng thái, phân trang |
| `/lich-hen/:id` | Khách | Thông tin đã chốt, kỹ thuật viên, kết quả, lịch sử xử lý, hủy khi đủ điều kiện |
| `/cong-viec` | Kỹ thuật viên | Việc đang giao và việc đã hoàn thành. Có nút bắt đầu, hoàn thành và ô ghi kết quả. |

## Kiểm thử

```powershell
cd backend
.\mvnw.cmd clean verify

cd ..\frontend
npm test -- --watch=false
```

`BookingFlowTests` dùng cùng cấu hình H2 với `HomecareApplicationTests` và kiểm tra các tiêu chí nghiệm thu:

- Khách tạo được đơn.
- Địa chỉ ngoài vùng phục vụ hoặc của người khác bị từ chối.
- Admin đổi giá dịch vụ nhưng đơn cũ vẫn giữ giá đã chốt.
- Kỹ thuật viên chỉ thao tác được trên đơn được giao.
- Hai yêu cầu phân công chồng giờ chạy song song thì chỉ một yêu cầu thành công.
- Hủy đơn giải phóng khung giờ.
- Đổi thợ có ghi lý do.
- Quyền của từng vai trò được kiểm tra trên mọi API.
