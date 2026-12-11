# HomeCare

HomeCare hỗ trợ khách hàng tìm dịch vụ vệ sinh, sửa chữa và bảo trì tại nhà. Repo gồm frontend Angular 21 và backend Spring Boot 4.2 chạy trên Java 17. SQL Server lưu dữ liệu khi dùng profile `sqlserver`.

## Chạy thử trên máy

Mở hai cửa sổ PowerShell ở thư mục gốc của repo. Chạy backend và nhập mật khẩu khi được hỏi nếu muốn mở màn hình quản trị. Bỏ hai dòng biến quản trị nếu chỉ thử chức năng khách hàng.

```powershell
cd backend
$env:HOMECARE_ADMIN_EMAIL = 'admin@example.test'
$env:HOMECARE_ADMIN_PASSWORD = [System.Net.NetworkCredential]::new('', (Read-Host 'Mật khẩu quản trị, ít nhất 10 ký tự' -AsSecureString)).Password
.\mvnw.cmd spring-boot:run
```

```powershell
cd frontend
npm ci
npm start
```

Mở [HomeCare](http://localhost:4200). Angular chuyển yêu cầu `/api/**` đến Spring Boot ở cổng `8081`. Profile mặc định dùng H2 trong bộ nhớ, có dịch vụ và khu vực mẫu. Tài khoản, địa chỉ và thay đổi quản trị trong chế độ này tồn tại đến khi backend dừng.

## Dùng SQL Server

Tạo một cơ sở dữ liệu trống riêng cho HomeCare. Tài khoản kết nối cần quyền áp dụng Flyway migration và đọc, ghi các bảng của ứng dụng. Ví dụ dưới đây dùng SQL Server local trên cổng `1433` với tài khoản SQL đã được cấp quyền.

```powershell
$env:SPRING_PROFILES_ACTIVE = 'sqlserver'
$env:HOMECARE_DB_URL = 'jdbc:sqlserver://localhost:1433;databaseName=HomeCare;encrypt=true;trustServerCertificate=true'
$env:HOMECARE_DB_USERNAME = Read-Host 'SQL Server login'
$env:HOMECARE_DB_PASSWORD = [System.Net.NetworkCredential]::new('', (Read-Host 'SQL Server password' -AsSecureString)).Password
```

Nếu kết nối bằng Windows Authentication, đặt [thư viện native của Microsoft JDBC Driver](https://learn.microsoft.com/sql/connect/jdbc/building-the-connection-url#connecting-using-integrated-authentication-on-windows) đúng phiên bản với driver vào thư mục trên `PATH` hoặc `java.library.path`. Dùng URL có thêm `integratedSecurity=true` và bỏ hai biến tài khoản SQL. `trustServerCertificate=true` phù hợp cho máy local dùng chứng chỉ tự ký. Khi triển khai, dùng chứng chỉ đáng tin cậy và bỏ tùy chọn này.

Đặt hai biến tài khoản quản trị rồi chạy backend như phần trên. Flyway tự áp dụng migration. SQL Server có sẵn ba nhóm dịch vụ. Admin cần tạo ít nhất một khu vực đang phục vụ và một dịch vụ đang nhận đặt để thử luồng khách hàng. Biến quản trị chỉ tạo tài khoản đầu tiên theo email đã chọn. Khởi động lại với mật khẩu khác không đổi mật khẩu của tài khoản đã tạo.

Khi triển khai frontend và backend, phục vụ cùng origin, chuyển `/api/**` đến Spring Boot, đặt `HOMECARE_SECURE_COOKIE=true` sau HTTPS và cấu hình fallback về `index.html` cho các URL Angular.

## Tổ chức mã nguồn

| Thư mục Angular trong `frontend/src/app` | Nghiệp vụ |
| --- | --- |
| `core/` | HTTP client, thông tin phiên và kiểu dữ liệu dùng chung |
| `features/auth/` | Đăng ký và đăng nhập |
| `features/account/` | Hồ sơ và sổ địa chỉ |
| `features/catalog/` | Danh mục công khai, chi tiết dịch vụ và bước chuẩn bị đặt |
| `features/catalog-admin/` | Quản lý dịch vụ, khu vực và cấp tài khoản kỹ thuật viên |

Backend tổ chức controller theo nghiệp vụ.

| Package | Controller | Nghiệp vụ |
| --- | --- | --- |
| `account` | `AuthController` | Đăng ký, trạng thái phiên và token CSRF. Spring Security xử lý đăng nhập và đăng xuất. |
| `account` | `AccountController`, `AddressController` | Hồ sơ và địa chỉ |
| `account` | `AdminTechnicianController` | Cấp và xem tài khoản kỹ thuật viên |
| `catalog` | `CatalogController` | Tra cứu dịch vụ, nhóm và khu vực công khai |
| `catalog` | `AdminCatalogController` | Quản trị dịch vụ và khu vực. Dùng chung `CatalogService` với controller công khai. |

## Phạm vi tài khoản và danh mục

| API | Quyền |
| --- | --- |
| `GET /api/categories`, `GET /api/areas`, `GET /api/services?category=&q=`, `GET /api/services/{id}` | Công khai, trả danh mục và khu vực đang hoạt động |
| `GET /api/auth/csrf`, `POST /api/auth/register`, `POST /api/auth/login` | Khách. Login nhận form URL encoded gồm `email` và `password`. Đăng ký luôn tạo vai trò khách hàng. |
| `GET /api/auth/me`, `PUT /api/account/profile`, `POST /api/auth/logout` | Đã đăng nhập |
| `GET/POST /api/account/addresses`, `PUT/DELETE /api/account/addresses/{id}` | Khách hàng và chỉ với địa chỉ của chính mình |
| `GET/POST /api/admin/services`, `GET/POST /api/admin/areas` và `PUT` với `/{id}` | Quản trị viên |
| `GET/POST /api/admin/technicians` | Quản trị viên cấp và xem tài khoản kỹ thuật viên |

Khi gọi API ghi bằng công cụ ngoài trình duyệt, lấy `GET /api/auth/csrf` trước, giữ cookie phiên và gửi giá trị cookie `XSRF-TOKEN` trong header `X-XSRF-TOKEN`. Lấy token lại sau khi đăng nhập hoặc đăng xuất.

### Tích hợp với luồng đặt lịch

Angular đã có màn hình `/dat-lich/:id` hiển thị dịch vụ và cho chọn địa chỉ hợp lệ. Phần đặt lịch tiếp nhận `serviceId` và `addressId` ở bước này. Chức năng chọn khung giờ và tạo đơn thuộc module đặt lịch.

Backend có `CatalogService.activeOffering(id)` và `AddressService.serviceableAddress(customerId, id)` để kiểm tra lại dữ liệu tại thời điểm đặt. Lấy `customerId` từ phiên đã xác thực và lưu ảnh chụp tên dịch vụ, giá, thời lượng và địa chỉ vào đơn. Các migration tiếp theo dùng phiên bản từ `V3`. Cấu hình quyền riêng cho API nghiệp vụ mới khi tích hợp.

## Kiểm thử

Trong `backend`, chạy `.\mvnw.cmd clean verify`. Bộ kiểm thử HTTP chạy bằng H2 mặc định. Có thể chạy với profile `sqlserver` và một database kiểm thử riêng. Bộ kiểm thử tạo dữ liệu riêng và nạp thêm dữ liệu mẫu, vì vậy hãy cấp cho nó một cơ sở dữ liệu test.

Trong `frontend`, chạy `npm run build` và `npm test -- --watch=false`.
