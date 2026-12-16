# HomeCare

HomeCare hỗ trợ khách hàng tìm dịch vụ vệ sinh, sửa chữa và bảo trì tại nhà. Repo gồm frontend Angular 21 và backend Spring Boot 4.2 chạy trên Java 17 trở lên. Backend mặc định dùng profile `sqlserver`. Tài khoản, địa chỉ và danh mục được lưu trong SQL Server qua các lần khởi động.

## Chuẩn bị SQL Server một lần trên mỗi máy

Mặc định backend kết nối `localhost:1433`, database `HomeCare`, bằng Windows Authentication. Bật TCP/IP cho instance SQL Server và kiểm tra cổng trong SQL Server Configuration Manager. Nếu chưa có database, chạy lệnh sau trong PowerShell hoặc chạy câu SQL bên trong dấu nháy bằng SSMS.

```powershell
sqlcmd -S tcp:localhost,1433 -E -C -b -Q "IF DB_ID(N'HomeCare') IS NULL CREATE DATABASE [HomeCare]"
```

Tài khoản Windows chạy backend cần quyền áp dụng migration và đọc, ghi dữ liệu. Trên Windows x64, Maven tự tải DLL xác thực của Microsoft vào `backend/target/native` và cấu hình cho `spring-boot:run`. Nếu chạy từ IDE hoặc bằng `java -jar`, chạy `.\mvnw.cmd process-resources` trong `backend` trước và thêm tùy chọn JVM `-Djava.library.path=target/native` với thư mục làm việc là `backend`.

## Chạy ứng dụng

Mở hai cửa sổ PowerShell tại thư mục gốc của repo. Chạy backend trong cửa sổ thứ nhất. Flyway tự tạo và cập nhật các bảng.

```powershell
cd backend
.\mvnw.cmd spring-boot:run
```

Chạy frontend trong cửa sổ thứ hai. Chỉ cần `npm ci` lần đầu hoặc khi thay đổi các gói phụ thuộc.

```powershell
cd frontend
npm ci
npm start
```

Mở [HomeCare](http://localhost:4200). Angular chuyển yêu cầu `/api/**` đến Spring Boot ở cổng `8081`. Mỗi máy dùng một database riêng nếu kết nối tới `localhost`.

## Tài khoản và phân quyền

Spring Security kiểm tra quyền tại backend. Tất cả vai trò dùng chung bảng `hc_accounts`. Mỗi người có thể xem danh mục, sửa hồ sơ và đổi mật khẩu của chính mình.

| Vai trò | Cách tạo tài khoản | Chức năng riêng |
| --- | --- | --- |
| ADMIN | Khởi tạo một lần khi database chưa có quản trị viên | Quản lý khách hàng, dịch vụ, khu vực và đội kỹ thuật tại `/quan-tri` |
| CUSTOMER | Khách hàng tự [đăng ký](http://localhost:4200/dang-ky) | Quản lý địa chỉ cá nhân, chọn dịch vụ và xác nhận địa chỉ đặt lịch |
| TECHNICIAN | Admin vào **Quản trị → Kỹ thuật viên** để cấp tài khoản | Xem công việc được giao cho mình tại `/tai-khoan` |

### Đăng nhập và quản lý tài khoản

Admin và kỹ thuật viên mới phải thay mật khẩu được cấp ngay lần đăng nhập đầu tiên. Trong thời gian chờ đổi mật khẩu, tài khoản có thể xem thông tin phiên, đổi mật khẩu, đăng xuất và sử dụng các trang công khai. Sau khi đổi, đăng nhập lại để sử dụng các quyền theo vai trò. Khách hàng tự đặt mật khẩu khi đăng ký.

Sau 5 lần sai mật khẩu liên tiếp, hệ thống tạm ngừng đăng nhập cho tài khoản đó trong 15 phút. Đăng nhập thành công hoặc đổi mật khẩu sẽ xóa bộ đếm. Nếu đã qua 15 phút từ lần sai cuối, lần sai tiếp theo được tính lại từ đầu. Hệ thống lưu bộ đếm trong SQL Server. Các lần thử khi đang bị tạm khóa không kéo dài thời gian chờ.

Trong **Quản trị → Khách hàng**, tìm theo họ tên, email hoặc số điện thoại, chọn trạng thái rồi nhấn **Tìm kiếm**. Mỗi trang hiển thị tối đa 10 khách hàng. Khi Admin xác nhận khóa, các phiên cũ mất hiệu lực và khách hàng cần được Admin mở khóa trước khi đăng nhập lại. Việc mở khóa không khôi phục phiên cũ hoặc bỏ qua thời gian chờ do nhập sai mật khẩu.

### Đổi mật khẩu cá nhân

Trong [Tài khoản](http://localhost:4200/tai-khoan), mở **Đổi mật khẩu** bên dưới hồ sơ. Nhập mật khẩu hiện tại, mật khẩu mới và xác nhận. Mật khẩu mới phải khác mật khẩu hiện tại, dài ít nhất 10 ký tự và tối đa 72 byte UTF-8. Sau khi cập nhật, hệ thống đăng xuất trên mọi thiết bị. Đăng nhập lại bằng mật khẩu mới.

## Tạo Admin một lần

Khi backend đang chạy, mở **một cửa sổ PowerShell mới** tại thư mục gốc. Lệnh sau chạy thêm một phiên backend tạm trên cổng trống, cùng kết nối tới database đang dùng. Nhập mật khẩu trực tiếp trong PowerShell, dài ít nhất 10 ký tự và tối đa 72 byte UTF-8.

```powershell
cd backend
$env:HOMECARE_ADMIN_EMAIL = Read-Host 'Email quản trị'
$env:HOMECARE_ADMIN_PASSWORD = [System.Net.NetworkCredential]::new('', (Read-Host 'Mật khẩu quản trị' -AsSecureString)).Password
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--server.port=0 --server.address=127.0.0.1"
```

Sau khi thấy `Started HomecareApplication`, đăng nhập tại [HomeCare](http://localhost:4200) bằng email và mật khẩu vừa đặt. Khi đăng nhập thành công, nhấn Ctrl+C trong cửa sổ tạm rồi đóng cửa sổ đó để xóa các biến khỏi phiên PowerShell. Những lần sau chỉ cần chạy ứng dụng như trên. Khi khởi động lại, bạn có thể phải đăng nhập lại vì phiên đăng nhập lưu trong RAM.

Chọn email chưa có tài khoản. Nếu đã có Admin, kể cả Admin đang bị khóa, `AdminBootstrap` bỏ qua bước khởi tạo dù biến email thay đổi. Khởi động lại không đặt lại mật khẩu hay cấp thêm quyền.

## Dữ liệu mẫu trên máy phát triển

Database mới có ba nhóm dịch vụ. Admin có thể tự tạo khu vực và dịch vụ hoặc nạp bốn dịch vụ và hai khu vực mẫu sau khi Flyway chạy xong. Chạy lệnh sau từ thư mục gốc với cấu hình kết nối mặc định.

```powershell
sqlcmd -S tcp:localhost,1433 -E -C -b -d HomeCare -f 65001 -i backend/src/main/resources/db/demo/R__demo_catalog.sql,backend/src/main/resources/db/demo/R__member_one_services.sql
```

## Tài khoản demo cho ba vai trò

Hồ sơ `demo` tạo tài khoản mẫu cho cả ba vai trò, khu vực, hai dịch vụ, hai kỹ thuật viên có ca làm 08:00–18:00 mỗi ngày và sáu đơn ở đủ trạng thái. Dữ liệu chỉ tạo một lần, chạy lại không nhân đôi. Chỉ dùng trên máy phát triển.

```powershell
cd backend
$env:SPRING_PROFILES_ACTIVE = 'sqlserver,demo'
.\mvnw.cmd spring-boot:run
```

Hãy liệt kê cả `sqlserver` khi đặt biến này, vì khi đã chọn hồ sơ thì Spring không còn dùng hồ sơ mặc định. Chạy frontend như trên rồi đăng nhập bằng mật khẩu chung `Demo@123456`.

| Vai trò | Email | Dùng để |
| --- | --- | --- |
| ADMIN (điều phối viên) | `admin@demo.homecare.test` | Điều phối, tổng quan, quản trị |
| CUSTOMER | `khach@demo.homecare.test` | Xem đơn của mình và gửi đánh giá |
| TECHNICIAN | `tho1@demo.homecare.test`, `tho2@demo.homecare.test` | Xem công việc được giao tại `/tai-khoan` |

Các đơn mẫu có mã `DEMO-0001` đến `DEMO-0006`: ba đơn chờ, một đơn đã phân công cho `tho1`, hai đơn đã hoàn thành (một đã thu tiền, một chưa). Hồ sơ `demo` tự tạo admin demo nên bước **Tạo Admin một lần** ở trên không còn cần thiết, và `AdminBootstrap` sẽ bỏ qua.

### Luồng đặt lịch tối thiểu (thay TV2 để chương trình chạy được)

Để chạy được từ đầu đến cuối, repo có thêm bản tối thiểu của luồng đặt lịch. TV2 có thể thay thế từng phần.

- Sau khi khách xác nhận dịch vụ và địa chỉ, Angular chuyển tới `/chon-gio` (biến `HOMECARE_BOOKING_PATH`, mặc định `/chon-gio`). Khách chọn giờ, nhập ghi chú và gửi `POST /api/account/bookings`. Backend kiểm tra lại địa chỉ và dịch vụ, tính giờ kết thúc từ thời lượng, lưu tên dịch vụ, giá và địa chỉ tại thời điểm đặt. Giờ hẹn phải cách hiện tại ít nhất 1 giờ và kết thúc trong cùng ngày.
- Khách hủy đơn chưa bắt đầu bằng `POST /api/account/orders/{id}/cancel`. Việc hủy giải phóng khung giờ của thợ.
- Kỹ thuật viên xem việc tại `/viec-cua-toi` (`GET /api/account/jobs`), bấm bắt đầu và hoàn thành kèm ghi chú (`POST /api/account/jobs/{id}/start`, `/complete`). Chỉ thao tác được trên đơn được giao cho mình.
- Vòng đời: `PENDING` (chờ xác nhận) → `ASSIGNED` (đã xác nhận, đã có thợ) → `IN_PROGRESS` → `COMPLETED`, cùng nhánh `CANCELLED`. Mỗi lần chuyển trạng thái ghi người thực hiện, thời gian và lý do vào lịch sử đơn. Migration `V21` thêm hai cột ghi chú.
- Chống phân công trùng giờ dùng `TechnicianService.lockCalendar` trong giao dịch, nên với hai yêu cầu chồng lấn chỉ một yêu cầu thành công. Bộ kiểm thử hiện chỉ kiểm tra trùng giờ tuần tự, chưa có kiểm thử đồng thời.

### Chạy thử luồng nghiệm thu

1. Đăng nhập `admin@demo.homecare.test`, mở **Điều phối**. Bộ lọc mặc định là trạng thái **Chờ xử lý**. Lọc thêm theo ngày hoặc khu vực nếu cần.
2. **Mở đơn** `DEMO-0001`. Màn hình hiện khoảng giờ dự kiến, kỹ thuật viên phù hợp và kết quả phân công. Nhấn **Phân công** ở một kỹ thuật viên.
3. Nhấn **Bắt đầu thực hiện**, sau đó **Hoàn thành đơn**. Với đơn đã hoàn thành, nhập số tiền và nhấn **Ghi nhận đã thu**. Trạng thái thanh toán chuyển từ `UNPAID` sang `PAID`.
4. Để thử đổi người, mở `DEMO-0004`, chọn lý do, nhập ghi chú và chọn người khác. Lý do hiện trong **Lịch sử đơn**.
5. Mở **Tổng quan** để xem số đơn chờ, số đơn hoàn thành và tổng tiền đã thu theo khoảng ngày.
6. Đăng nhập `khach@demo.homecare.test`, mở **Đơn của tôi**. Khách thấy kỹ thuật viên, trạng thái, thanh toán và gửi một đánh giá cho mỗi đơn đã hoàn thành.

## Đổi kết nối SQL Server

Nếu dùng cổng khác hoặc SQL Server Authentication, đặt các biến trong cửa sổ chạy backend và cửa sổ tạo Admin trước khi chạy Maven. Ví dụ dùng tài khoản SQL trên máy local.

```powershell
$env:HOMECARE_DB_URL = 'jdbc:sqlserver://localhost:1433;databaseName=HomeCare;encrypt=true;trustServerCertificate=true'
$env:HOMECARE_DB_USERNAME = Read-Host 'SQL Server login'
$env:HOMECARE_DB_PASSWORD = [System.Net.NetworkCredential]::new('', (Read-Host 'SQL Server password' -AsSecureString)).Password
```

Với Windows Authentication, thêm `;integratedSecurity=true` vào URL và bỏ hai biến tài khoản SQL. Chỉ dùng `trustServerCertificate=true` trên máy local với chứng chỉ tự ký. Khi triển khai, dùng chứng chỉ đáng tin cậy và bỏ tùy chọn này.

Khi triển khai frontend và backend, phục vụ cùng origin, chuyển `/api/**` đến Spring Boot, đặt `HOMECARE_SECURE_COOKIE=true` sau HTTPS và cấu hình fallback về `index.html` cho các URL Angular.

## Tổ chức mã nguồn

| Thư mục Angular trong `frontend/src/app` | Nghiệp vụ |
| --- | --- |
| `core/` | HTTP client, thông tin phiên và kiểu dữ liệu dùng chung |
| `features/auth/` | Đăng ký và đăng nhập |
| `features/account/` | Hồ sơ và sổ địa chỉ |
| `features/catalog/` | Danh mục công khai, chi tiết dịch vụ và bước chuẩn bị đặt |
| `features/catalog-admin/` | Quản lý khách hàng, dịch vụ, khu vực, hồ sơ thợ, kỹ năng, ca làm và lịch nghỉ |
| `features/dispatch/` | Màn hình điều phối `/dieu-phoi`: lọc đơn, kỹ thuật viên phù hợp, phân công, đổi người, thanh toán |
| `features/dashboard/` | Tổng quan `/tong-quan` theo khoảng ngày |
| `features/orders/` | Đơn của khách `/don-cua-toi` và đánh giá |

### Giao diện và bàn giao frontend

- Thanh điều hướng theo vai trò nằm trong `frontend/src/app/app.html`. Khai báo đường dẫn và quyền truy cập tại `app.routes.ts`, đồng thời kiểm tra quyền ở backend.
- Dùng lại biến màu trong `frontend/src/styles.css`. Nút `.button-gold` dành cho thao tác chính của khách hàng, `.button-primary` cho các biểu mẫu quản lý và `.button-outline` cho thao tác phụ. Các lớp `.panel`, `.field-row`, `.actions` và `.tabs` đã có bố cục cho điện thoại.
- Trang danh mục dùng `features/catalog/catalog.html` và `catalog.css`. Danh sách lấy từ API. Thành phần `hc-service-facts` hiển thị giá, đơn vị và thời lượng thống nhất trên các trang danh mục, chi tiết và chọn địa chỉ.
- Khi chưa cấu hình `HOMECARE_BOOKING_PATH`, trang chọn địa chỉ chỉ xác nhận lựa chọn. Xem phần **Bàn giao chức năng thành viên 1** bên dưới để nối màn hình chọn giờ.

### Backend

Backend tổ chức controller theo nghiệp vụ.

| Package | Controller | Nghiệp vụ |
| --- | --- | --- |
| `account` | `AuthController` | Đăng ký, trạng thái phiên và token CSRF. Spring Security xử lý đăng nhập và đăng xuất. |
| `account` | `AccountController`, `AddressController` | Hồ sơ và địa chỉ |
| `account` | `AdminTechnicianController` | Cấp tài khoản, sửa hồ sơ, quản lý lịch và ngừng nhận việc |
| `account` | `AdminCustomerController` | Tìm kiếm, phân trang, khóa và mở khóa khách hàng |
| `catalog` | `CatalogController` | Tra cứu dịch vụ, nhóm và khu vực công khai |
| `catalog` | `AdminCatalogController` | Quản trị dịch vụ và khu vực. Dùng chung `CatalogService` với controller công khai. |
| `dispatch` | `AdminDispatchController` | Danh sách đơn, chi tiết, phân công, đổi người, đổi trạng thái và ghi nhận tiền thu |
| `dispatch` | `AdminDashboardController` | Số đơn chờ, đơn hoàn thành và tiền đã thu theo khoảng ngày |
| `dispatch` | `AccountOrderController` | Khách xem đơn của mình và gửi đánh giá |
| `demo` | `DemoDataSeeder` | Dữ liệu demo, chỉ chạy với hồ sơ `demo` |

## Phạm vi tài khoản và danh mục

| API | Quyền |
| --- | --- |
| `GET /api/categories`, `GET /api/areas`, `GET /api/services?category=&q=`, `GET /api/services/{id}` | Công khai, trả danh mục và khu vực đang hoạt động |
| `GET /api/auth/csrf`, `POST /api/auth/register`, `POST /api/auth/login` | Khách. Login nhận form URL encoded gồm `email` và `password`. Đăng ký luôn tạo vai trò khách hàng. |
| `GET /api/auth/me`, `POST /api/auth/logout` | Đã đăng nhập. `me` trả thêm `mustChangePassword` |
| `PUT /api/account/profile` | Tài khoản đã hoàn tất đổi mật khẩu lần đầu nếu được yêu cầu |
| `PUT /api/account/password` | Tất cả vai trò đã đăng nhập. Gửi `currentPassword` và `newPassword`. Thành công trả 204 và thu hồi mọi phiên của tài khoản. |
| `GET/POST /api/account/addresses`, `GET/PUT/DELETE /api/account/addresses/{id}` | Khách hàng và chỉ với địa chỉ của chính mình |
| `GET /api/account/addresses/areas`, `POST /api/account/booking-selection` | Khách hàng chọn dịch vụ và địa chỉ của mình |
| `GET /api/account/assignments` | Kỹ thuật viên chỉ xem công việc của mình |
| `GET/POST /api/admin/services`, `GET/POST /api/admin/areas` và `PUT` với `/{id}` | Quản trị viên |
| `GET/POST /api/admin/technicians`, `GET/PUT /api/admin/technicians/{id}` | Quản trị viên quản lý đội kỹ thuật |
| `GET /api/admin/dispatch/bookings?date=&areaId=&status=&page=0&size=20`, `GET /api/admin/dispatch/bookings/{id}` | Admin xem danh sách và chi tiết đơn |
| `POST /api/admin/dispatch/bookings/{id}/assign`, `/reassign`, `/status`, `/payment` | Admin phân công, đổi người kèm lý do, đổi trạng thái và ghi nhận tiền thu |
| `GET /api/admin/dashboard?from=&to=` | Admin xem tổng quan theo khoảng ngày |
| `GET /api/account/orders`, `POST /api/account/orders/{id}/review` | Khách hàng, chỉ với đơn của chính mình |
| `GET /api/admin/customers?q=&enabled=&page=0&size=10` | Admin tìm khách hàng, bỏ tham số `enabled` để xem mọi trạng thái. Trang bắt đầu từ 0, tối đa 100 dòng mỗi trang |
| `PUT /api/admin/customers/{id}/status` | Admin gửi `{"enabled":false}` để khóa hoặc `{"enabled":true}` để mở khóa |

Khi sửa dịch vụ, gửi `revision` từ dữ liệu đã đọc. Thiếu phiên bản trả 400, phiên bản cũ trả 409. Khi chỉnh sửa kỹ thuật viên, có thể giữ hoặc gỡ khu vực tạm ngừng đã gán, không thể gán mới khu vực đó.

Khi gọi API ghi bằng công cụ ngoài trình duyệt, lấy `GET /api/auth/csrf` trước, giữ cookie phiên và gửi giá trị cookie `XSRF-TOKEN` trong header `X-XSRF-TOKEN`. Lấy token lại sau khi đăng nhập hoặc đăng xuất.

`SecurityConfig` từ chối mặc định các đường dẫn chưa được cấp quyền. Khi bổ sung API, khai báo quyền trong cấu hình này và kiểm tra quyền sở hữu dữ liệu tại backend. Phiên cũ bị hủy khi hệ thống phát hiện tài khoản bị khóa, đổi vai trò hoặc thay đổi `session_version`. API trả 401 khi cần đăng nhập lại, 403 khi sai quyền hoặc thiếu token CSRF hợp lệ.

### Tích hợp với luồng đặt lịch

Angular đã có màn hình `/dat-lich/:id` hiển thị dịch vụ và cho chọn địa chỉ hợp lệ. Phần đặt lịch tiếp nhận `serviceId` và `addressId` ở bước này. Chức năng chọn khung giờ và tạo đơn thuộc module đặt lịch.

Backend có `CatalogService.activeOffering(id)` và `AddressService.serviceableAddress(customerId, id)` để kiểm tra lại dữ liệu tại thời điểm đặt. Lấy `customerId` từ phiên đã xác thực và lưu ảnh chụp tên dịch vụ, giá, thời lượng và địa chỉ vào đơn. Migration `V3` bổ sung lịch thợ. Migration `V4` bổ sung chính sách đăng nhập và giữ nguyên mật khẩu của tài khoản hiện có. Migration tiếp theo của TV1 và TV2 dùng `V5` trở đi. Phần điều phối của TV3 dùng `V20` để không trùng số. Cấu hình quyền riêng cho API nghiệp vụ mới khi tích hợp.

### Bàn giao chức năng thành viên 1

- Angular giữ trang `/dat-lich/:id` và xác nhận bằng `POST /api/account/booking-selection` với `serviceId`, `addressId`, `revision`. Thành công trả `service` và `address`. Khi dịch vụ đổi giá, lỗi 409 trả trường `service` mới để khách xác nhận lại. TV2 gọi `BookingSelectionService.verify` trong giao dịch tạo đơn và lưu bản chụp. Khi TV2 bàn giao màn hình chọn giờ, đặt biến tùy chọn `HOMECARE_BOOKING_PATH` thành đường dẫn nội bộ của màn hình đó. Angular sẽ chuyển `serviceId`, `addressId` và `revision` đã xác minh tới màn hình mới.
- Khách lấy danh sách khu vực để lưu địa chỉ qua `GET /api/account/addresses/areas`. Địa chỉ ở khu vực tạm ngừng vẫn lưu được. API bàn giao kiểm tra quyền sở hữu và trạng thái khu vực ngay khi xác nhận.
- Trong **Quản trị → Kỹ thuật viên**, admin tạo tài khoản và hồ sơ trong một giao dịch, chọn dịch vụ, khu vực, ca hằng tuần và lịch nghỉ. Khi sửa hồ sơ, gửi `revision` để phát hiện cập nhật đồng thời. Ngừng nhận việc cho phép thợ tiếp tục xem công việc cũ. Khóa tài khoản thu hồi cả phiên đang mở. Trường `details` trong lỗi `ASSIGNMENT_CONFLICT` liệt kê đơn cần điều phối lại.
- TV2 gọi `TechnicianService.lockCalendar(id)` trong giao dịch phân công, kiểm tra `availableByRoster`, kiểm tra các đơn có khoảng thời gian giao nhau, sau đó ghi dòng `hc_technician_assignment` cùng giao dịch tạo đơn. Khi đổi người, khóa hai mã thợ theo cùng thứ tự rồi chuyển dòng lịch. Khi hoàn tất hoặc hủy, bỏ dòng lịch đang giữ. Mỗi dòng dùng ngày và giờ địa phương Việt Nam, gồm điểm bắt đầu và loại điểm kết thúc. TV1 đọc lịch này ở màn hình quản trị và qua `GET /api/account/assignments` cho chính thợ đăng nhập.
- Hợp đồng OpenAPI có tại [frontend/public/homecare.openapi.json](frontend/public/homecare.openapi.json). Mở `/homecare.openapi.json` trên máy chủ Angular hoặc nhập tệp vào Postman.
- Dữ liệu mẫu có dịch vụ **Vệ sinh máy lạnh** và một khu vực ngoài vùng phục vụ để thử. [Nguồn ảnh phòng khách trên trang danh mục](https://www.pexels.com/photo/modern-room-interior-1571460/).

### Bàn giao chức năng thành viên 3

Phần điều phối, thanh toán, đánh giá và dashboard nằm trong package `com.homcare.homcare.dispatch`. Hợp đồng API ở [frontend/public/homecare.openapi.json](frontend/public/homecare.openapi.json).

**Dữ liệu (migration `V20`).** Bốn bảng: `hc_bookings`, `hc_booking_payment`, `hc_booking_review`, `hc_booking_history`.

- `hc_bookings` là bảng đơn tối thiểu mà màn hình điều phối đọc, gồm bản chụp tên dịch vụ, giá, thời lượng và địa chỉ. TV2 sở hữu luồng đặt lịch nên có thể mở rộng bảng này bằng `ALTER TABLE` ở migration của mình, nhưng hãy giữ nguyên các cột hiện có hoặc sửa `Bookings.java` cho khớp. Nếu TV2 đã có bảng đơn riêng, đổi `Bookings` và `V20` theo bảng đó.
- Trạng thái đơn: `PENDING`, `ASSIGNED`, `IN_PROGRESS`, `COMPLETED`, `CANCELLED`.
- Thanh toán có trạng thái riêng `UNPAID` hoặc `PAID` trong `hc_booking_payment`. Thiếu dòng nghĩa là `UNPAID`. Chỉ ghi nhận `PAID` khi đơn đã `COMPLETED`, chỉ một lần, số tiền mặc định bằng giá đơn.
- Khóa chính `booking_id` của `hc_booking_review` bảo đảm mỗi đơn chỉ có một đánh giá. Chỉ chủ đơn mới đánh giá được và chỉ khi đơn đã hoàn thành. Đơn của người khác trả 404.
- Mọi bước phân công, đổi người, đổi trạng thái, thu tiền và đánh giá ghi một dòng vào `hc_booking_history`. Lý do đổi người và lý do hủy nằm trong cột `detail`.
- Nếu dev đã áp dụng `V20` rồi mới lấy `V5`–`V19` của nhóm khác, Flyway sẽ báo migration chưa áp dụng ở thứ tự cũ. Tạo lại database local, hoặc đặt tạm `spring.flyway.out-of-order=true` cho máy phát triển.

**Điểm nối với TV2: interface `BookingFlow`.** Màn hình điều phối gọi `BookingFlow` để gợi ý thợ, phân công, đổi người và chuyển trạng thái. Hiện `SqlBookingFlow` làm bản thay thế chạy độc lập, theo đúng quy tắc ở phần bàn giao của TV1: khóa `TechnicianService.lockCalendar`, kiểm tra `availableByRoster`, kiểm tra đơn giao nhau, rồi ghi `hc_technician_assignment` cùng giao dịch. Khi đổi người, khóa hai mã thợ theo thứ tự cố định. Khi hoàn thành hoặc hủy, bỏ dòng lịch. Bean này có `@Fallback`, nên TV2 chỉ cần đăng ký một bean `BookingFlow` của mình, không phải sửa gì ở frontend hay controller. Lỗi nghiệp vụ trả 409 kèm `code` như `TECHNICIAN_UNAVAILABLE`, `BOOKING_NOT_PENDING`, `BOOKING_NOT_ASSIGNED`, `INVALID_TRANSITION`.

**Quy ước số liệu dashboard.** Khoảng ngày tính theo giờ Việt Nam, gồm cả hai đầu, tối đa 366 ngày, mặc định 7 ngày kết thúc hôm nay.

| Chỉ số | Cách tính |
| --- | --- |
| Đơn chờ | Đơn `PENDING` có ngày thực hiện trong khoảng |
| Đơn hoàn thành | Đơn `COMPLETED` có ngày hoàn thành trong khoảng |
| Tiền đã thu | Tổng số tiền `PAID` có ngày ghi nhận trong khoảng |

**Quyền.** `/api/admin/**` đã giới hạn cho ADMIN. Hai đường dẫn `/api/account/orders` mới được khai báo trong `SecurityConfig` cho CUSTOMER.

**CI.** [.github/workflows/ci.yml](.github/workflows/ci.yml) chạy khi mở hoặc cập nhật pull request và khi đẩy lên `main`. Job backend chạy `./mvnw clean verify` với Java 17 trên H2. Job frontend chạy `npm ci`, `npm run build` và `npm test -- --watch=false` với Node 22. Trong GitHub, bật **Require status checks** cho hai job này ở nhánh `main` nếu muốn chặn merge khi build lỗi.

## Kiểm thử

Trong `backend`, chạy `.\mvnw.cmd clean verify`. H2 chỉ có trong bộ kiểm thử. Các bài kiểm thử HTTP mặc định dùng H2 trong RAM và không sử dụng `HOMECARE_DB_URL`.

Để kiểm thử với SQL Server, đặt `HOMECARE_TEST_DB_URL` trỏ tới **database kiểm thử riêng đã tạo sẵn** và dùng `HOMECARE_TEST_DB_USERNAME`, `HOMECARE_TEST_DB_PASSWORD` nếu đăng nhập bằng tài khoản SQL. Bộ kiểm thử tạo tài khoản quản trị với mật khẩu thử và nạp dữ liệu mẫu. Không trỏ các biến này tới database ứng dụng. Với Windows Authentication, chạy `.\mvnw.cmd test "-DargLine=-Djava.library.path=target/native"`.

Trong `frontend`, chạy `npm run build` và `npm test -- --watch=false`.
