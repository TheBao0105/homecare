# HomeCare

HomeCare hỗ trợ khách hàng tìm dịch vụ vệ sinh, sửa chữa và bảo trì tại nhà. Repo gồm frontend Angular 21 và backend Spring Boot 4.2 chạy trên Java 17 trở lên. Backend mặc định dùng profile `sqlserver`. Tài khoản, địa chỉ và danh mục được lưu trong SQL Server qua các lần khởi động.

## Chuẩn bị SQL Server một lần trên mỗi máy

Backend kết nối `localhost:1433` bằng Windows Authentication. Live dùng database chính `HomeCare`, còn Test Mode và hồ sơ demo dùng `HomeCareTest`. Bật TCP/IP cho instance SQL Server và kiểm tra cổng trong SQL Server Configuration Manager. Tạo các database còn thiếu bằng PowerShell hoặc chạy câu SQL bên trong dấu nháy bằng SSMS.

```powershell
sqlcmd -S tcp:localhost,1433 -E -C -b -Q "IF DB_ID(N'HomeCare') IS NULL CREATE DATABASE [HomeCare]"
sqlcmd -S tcp:localhost,1433 -E -C -b -Q "IF DB_ID(N'HomeCareTest') IS NULL CREATE DATABASE [HomeCareTest]"
```

Tài khoản Windows chạy backend cần quyền áp dụng migration và đọc, ghi dữ liệu. Trên Windows x64, Maven tự tải DLL xác thực của Microsoft vào `backend/target/native` và cấu hình cho `spring-boot:run`. Nếu chạy từ IDE hoặc bằng `java -jar`, chạy `.\mvnw.cmd process-resources` trong `backend` trước và thêm tùy chọn JVM `-Djava.library.path=target/native` với thư mục làm việc là `backend`.

## Cập nhật database sau khi pull bản gộp migration

[V1__init_homecare.sql](backend/src/main/resources/db/migration/V1__init_homecare.sql) gộp 18 migration cũ đến V32, tạo 29 bảng nghiệp vụ và 3 nhóm dịch vụ. Dữ liệu demo vẫn nằm riêng trong `db/demo`. Flyway dùng bảng lịch sử mới `dbo.flyway_homecare_history` và giữ nguyên `dbo.flyway_schema_history` để đối chiếu.

**Trước lần chạy đầu sau khi pull**, dừng backend trên máy, mở PowerShell tại thư mục gốc và chạy `cd backend` rồi `.\mvnw.cmd clean` để bỏ các bản SQL cũ trong `target`. Nếu Windows báo khóa DLL, dừng cả phiên backend chạy trong IDE rồi chạy lại lệnh. Kiểm tra riêng từng database mà bạn sử dụng.

| Tình trạng database | Việc cần làm |
| --- | --- |
| Database mới hoặc trống | [Chạy ứng dụng](#chạy-ứng-dụng) bình thường. Flyway tự chạy V1. |
| Đã có bản ghi V1 thành công trong `flyway_homecare_history` | Chạy bình thường. Không cần làm lại khi đổi máy nếu cùng kết nối đến database này. |
| Đã chạy đủ bộ cũ đến V32, chưa có bảng lịch sử mới | Sao lưu database và thực hiện bước ghi nhận V1 bên dưới **một lần**. |
| Còn thiếu phiên bản, từng chạy nhánh thử nghiệm hoặc không rõ nguồn gốc | Không ghi nhận V1. Giữ nguyên database cũ. Dùng [database trống khác](#đổi-kết-nối-sql-server) để chạy thử. Nếu cần tiếp tục dùng dữ liệu cũ, đối chiếu và nâng cấp cấu trúc còn thiếu trước khi chuyển. |

### Ghi nhận V1 cho database cũ đã đủ V32

Trong SSMS, chọn đúng database và kiểm tra bằng câu lệnh sau. Chỉ áp dụng cho database đã có `dbo.flyway_schema_history`.

```sql
SELECT DB_NAME() AS database_name, [version], script, success
FROM dbo.flyway_schema_history
WHERE [version] IS NOT NULL
ORDER BY installed_rank;
```

Kiểm tra có đủ **18 dòng thành công** từ V1 đến V5 và V20 đến V32, dòng cuối là `V32__cash_request.sql`. Nếu đã chỉnh bảng thủ công, đối chiếu thêm cấu trúc với file V1. Flyway ghi nhận mốc phiên bản mà không kiểm tra hay tạo bù cột thiếu.

Từ thư mục gốc, chạy lệnh dưới đây cho **đúng database vừa kiểm tra**. Mặc định `TEST` trỏ tới `HomeCareTest`. Nếu đang chuyển `HomeCare`, thay `TEST` bằng `LIVE`. Kiểm tra URL nếu máy có đặt biến kết nối riêng. Lệnh tắt SePay trong lần chạy này.

```powershell
cd backend
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--homecare.sepay.mode=TEST --homecare.sepay.enabled=false --spring.flyway.baseline-on-migrate=true --spring.flyway.baseline-version=1"
```

Khi ứng dụng khởi động xong, kiểm tra `SELECT [version], [type], success FROM dbo.flyway_homecare_history;` trong SSMS. Database cũ sẽ có dòng `1 / BASELINE / 1`, database khởi tạo mới có dòng `1 / SQL / 1`. Dừng bằng Ctrl+C rồi chạy lại bình thường. Không lưu tùy chọn `baseline-on-migrate` trong IDE hoặc cấu hình chung. Không xóa bảng lịch sử hay chạy thủ công file V1 trên database đã có dữ liệu.

**Khi thay đổi cấu trúc sau này**, thêm file `V2__ten_thay_doi.sql` trong `db/migration` và tiếp tục tăng số phiên bản. Giữ nguyên file V1 đã phát hành.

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

## Thanh toán SePay với cùng một số tài khoản

HomeCare mặc định chạy **TEST** và tắt SePay. Khách vẫn có thể chọn tiền mặt. Khi bật SePay, backend cần số tài khoản và khóa webhook đúng chế độ. Trang thanh toán không thể đổi chế độ.

| Chế độ | Database mặc định | Cách xác nhận |
| --- | --- | --- |
| Test Mode | `HomeCareTest` | Hiện hướng dẫn mô phỏng, không tạo QR ngân hàng. Chỉ nhận webhook Test. |
| Live | `HomeCare` | Hiện VietQR chuyển tiền thật. Chỉ nhận webhook Live. |

### Cấu hình lại sau khi pull code (dành cho thành viên nhóm)

**Chỉ cần thử đặt lịch và thu tiền mặt?** Chạy theo mục [Chạy ứng dụng](#chạy-ứng-dụng). Nếu máy đã cấu hình SePay trước đây, đặt `HOMECARE_SEPAY_MODE=TEST` và `HOMECARE_SEPAY_ENABLED=false` trước khi khởi động backend. Có thể bỏ qua các bước SePay và ngrok bên dưới.

**Cần thử chuyển khoản mô phỏng?** Nhóm chọn một máy nhận webhook Test. Nếu máy đó đã được thiết lập, người chạy chỉ cần kiểm tra lại biến môi trường và khởi động backend. Khi đổi máy, làm theo các bước sau.

1. Dừng backend trên máy cũ nếu dùng chung tên miền ngrok. Trên máy mới, chuẩn bị database `HomeCareTest` theo mục SQL Server ở đầu README. Đơn hàng trên máy cũ không tự chuyển sang máy mới.
2. Người quản lý SePay kiểm tra tài khoản nhận, mã thanh toán và webhook **Test** theo mục [Thiết lập một lần](#thiết-lập-một-lần). Nếu dùng tên miền mới, cập nhật URL webhook Test thành `https://<ten-mien-ngrok>/api/sepay/webhook`. Giữ nguyên webhook Live.
3. Người chạy backend dùng token ngrok có quyền mở tên miền đó và khóa HMAC của webhook **Test**. Nếu còn biến cũ `HOMECARE_SEPAY_WEBHOOK_SECRET`, bỏ biến này khỏi cấu hình chạy và thay bằng `HOMECARE_SEPAY_TEST_WEBHOOK_SECRET`. Không cần khóa Live để chạy Test. Trao đổi khóa qua kênh riêng, không ghi vào Git hoặc gửi ảnh chứa khóa lên nhóm.
4. Dừng backend đang chạy. Mở PowerShell tại thư mục gốc repo, chạy lần lượt các lệnh sau và nhập giá trị khi được hỏi. Nếu dùng ngân hàng khác MB, thay `MBBank` bằng mã ngân hàng đã cấu hình.

```powershell
cd backend
$env:HOMECARE_SEPAY_MODE = 'TEST'
$env:HOMECARE_SEPAY_ENABLED = 'true'
$env:HOMECARE_SEPAY_BANK = 'MBBank'
$env:HOMECARE_SEPAY_ACCOUNT = Read-Host 'Số tài khoản Test (giữ số 0 ở đầu)'
$env:HOMECARE_SEPAY_VA = Read-Host 'VA (nhấn Enter nếu không dùng)'
$env:HOMECARE_SEPAY_NGROK_DOMAIN = Read-Host 'Tên miền ngrok (không kèm https:// hoặc đường dẫn)'
$env:HOMECARE_SEPAY_TEST_WEBHOOK_SECRET = [System.Net.NetworkCredential]::new('', (Read-Host 'Khóa HMAC webhook Test' -AsSecureString)).Password
$env:HOMECARE_SEPAY_NGROK_AUTHTOKEN = [System.Net.NetworkCredential]::new('', (Read-Host 'Token ngrok' -AsSecureString)).Password
.\mvnw.cmd spring-boot:run
```

Các biến trên chỉ có hiệu lực trong phiên PowerShell hiện tại và các tiến trình khởi chạy từ đó. Nếu dùng IDE, đặt cùng các biến trong cấu hình chạy backend theo [application.properties](backend/src/main/resources/application.properties). Khi đổi giá trị, khởi động lại backend.

### Kiểm tra sau khi đổi máy

1. Chờ log **SePay TEST · Webhook đã kết nối**. Backend tự mở ngrok, không cần chạy thêm ngrok CLI.
2. Chạy frontend trên máy nhận webhook, đăng nhập khách hàng và tạo một đơn có phí. Mở **Đơn của tôi → Thanh toán → Mô phỏng SePay**. Gửi số tiền và nội dung thanh toán của đơn cho thành viên thao tác trên SePay Test.
3. [Mô phỏng giao dịch tiền vào](#thử-thanh-toán-và-chuyển-sang-live). Kiểm tra lịch sử webhook có HTTP 200 và đúng đơn trong HomeCare hiển thị **Đã thanh toán** kèm biên nhận mô phỏng. Không chuyển tiền thật.

| Hiện tượng | Cách kiểm tra |
| --- | --- |
| Đơn có phí chưa thanh toán chỉ có tiền mặt | Kiểm tra biến bật SePay, khóa Test và cửa sổ đã dùng để chạy backend. Lệnh chạy demo ở dưới đặt SePay về `false`. |
| Không thấy log kết nối ngrok | Kiểm tra tên miền, token, mạng và phiên ngrok trên máy cũ. |
| Webhook trả 404 | Kiểm tra SePay đã bật và webhook gửi POST đúng đường dẫn. Mở URL bằng trình duyệt dùng GET nên cũng trả 404. |
| Webhook trả 401 | Kiểm tra khóa HMAC đúng webhook Test và đồng bộ giờ hệ thống. Backend chỉ chấp nhận độ lệch tối đa 5 phút. |
| Đơn vẫn chưa thanh toán | Kiểm tra webhook trỏ đúng máy tạo đơn, ngân hàng, số tài khoản, VA, số tiền và mã `HC` gồm 12 chữ số sau tiền tố. |

### Thiết lập một lần

1. [Liên kết tài khoản MB với SePay Live](https://docs.sepay.vn/ket-noi-mb-api.html) và bật nhận giao dịch từ tài khoản chính nếu dùng trực tiếp STK. Trong SePay, vào **Test Mode → Tài khoản ngân hàng → Thêm tài khoản → [Sao chép từ Live](https://developer.sepay.vn/vi/tien-ich-khac/test-mode/tai-khoan-ngan-hang)**. Dùng cùng mã ngân hàng (mặc định `MBBank`), số tài khoản và VA nếu có.
2. Bật nhận diện mã thanh toán trong cả [Test](https://developer.sepay.vn/vi/tien-ich-khac/test-mode/cau-hinh) và [Live](https://developer.sepay.vn/vi/sepay-webhooks/cau-hinh-ma-thanh-toan). Đặt tiền tố `HC`, hậu tố **Số nguyên**, độ dài tối thiểu và tối đa đều bằng **12**.
3. Tạo [webhook Test](https://developer.sepay.vn/vi/tien-ich-khac/test-mode/tao-webhook) và [webhook Live](https://developer.sepay.vn/vi/sepay-webhooks/tao-webhook) cho đúng tài khoản, nhận **tiền vào**, lọc tiền tố `HC`, gửi POST JSON đến `https://<ten-mien-backend>/api/sepay/webhook`. Bật gửi lại khi lỗi và chọn [HMAC-SHA256](https://developer.sepay.vn/vi/sepay-webhooks/xac-thuc) với **hai Secret Key khác nhau**.
4. Đặt các biến môi trường dưới đây cho tài khoản chạy backend. Giữ số 0 đầu số tài khoản và giữ khóa, token ngoài Git.

| Biến môi trường | Giá trị |
| --- | --- |
| `HOMECARE_SEPAY_MODE` | `TEST` (mặc định) hoặc `LIVE`. Chế độ quyết định database kể cả khi SePay tắt. |
| `HOMECARE_SEPAY_ENABLED` | `true` để bật SePay. Mặc định là `false`. |
| `HOMECARE_SEPAY_BANK`, `HOMECARE_SEPAY_ACCOUNT`, `HOMECARE_SEPAY_VA` | Mã ngân hàng (mặc định `MBBank`), số tài khoản và VA nếu có. |
| `HOMECARE_SEPAY_TEST_WEBHOOK_SECRET` | Khóa HMAC của webhook Test. |
| `HOMECARE_SEPAY_LIVE_WEBHOOK_SECRET` | Khóa HMAC của webhook Live. Hai chế độ dùng hai khóa khác nhau. |
| `HOMECARE_SEPAY_NGROK_DOMAIN` | Tên miền cố định, ví dụ `homecare.ngrok-free.dev`. Để trống nếu tự quản lý kết nối. |
| `HOMECARE_SEPAY_NGROK_AUTHTOKEN` | Token ngrok riêng cho HomeCare. Nếu chưa đặt biến này, backend dùng `NGROK_AUTHTOKEN`. |
| `HOMECARE_DB_URL`, `HOMECARE_LIVE_DB_URL` | Hai URL SQL Server khác nhau, mặc định trỏ tới `HomeCareTest` và `HomeCare`. `HOMECARE_TEST_DB_URL` chỉ dành cho kiểm thử Maven. |

### Ngrok cho Test Mode và Live

Khi SePay được bật và có tên miền cùng token, backend dùng [thư viện ngrok cho Java](https://ngrok.com/download/java) để mở kết nối lúc Spring Boot sẵn sàng và đóng khi backend dừng. Đặt URL `https://<tên-miền-ngrok>/api/sepay/webhook` trên cả SePay Test và Live. Ngrok chỉ chuyển tiếp `POST /api/sepay/webhook`. Chờ **Webhook đã kết nối** trong log của backend.

Nếu đã chuyển tiền khi ngrok tắt, mở **SePay Live → Webhooks → Lịch sử gửi**, đối chiếu mã đơn, số tiền và tài khoản nhận rồi **Phát lại** đúng giao dịch HomeCare sau khi kết nối lại. Kiểm tra phản hồi 200 và biên nhận của đơn. Không chuyển tiền lần nữa.

Biên nhận SePay mới lưu chế độ tại thời điểm giao dịch. Biên nhận cũ chưa có thông tin này vẫn giữ nguyên trạng thái thanh toán và hiển thị cảnh báo cần đối chiếu.

### Thử thanh toán và chuyển sang Live

- **Test Mode** — Vào **Đơn của tôi → Thanh toán → Mô phỏng SePay**. Trong [Mô phỏng giao dịch](https://developer.sepay.vn/vi/tien-ich-khac/test-mode/mo-phong-giao-dich) của SePay, chọn tài khoản đã sao chép, **Tiền vào**, nhập đúng số tiền và nội dung của đơn rồi gửi giao dịch thử. Kiểm tra biên nhận mô phỏng. Nút **Gửi thử** của webhook dùng dữ liệu mẫu nên không khớp đơn. Không chuyển tiền bằng ứng dụng ngân hàng.
- **Live** — Đặt `HOMECARE_SEPAY_MODE=LIVE` và khởi động lại backend để dùng database chính `HomeCare`. Flyway tạo bảng khi kết nối lần đầu. Nếu database chưa có quản trị viên, [tạo Admin](#tạo-admin-một-lần). Nếu trước đây dùng `HomeCare` để thử nghiệm, kiểm tra các đơn chưa thanh toán vì mã QR trong Live có thể chuyển tiền thật. Để quay lại Test, đặt `HOMECARE_SEPAY_MODE=TEST` rồi khởi động lại backend.

Một backend chỉ xử lý **một chế độ tại một thời điểm**. Chuyển chế độ đổi toàn bộ database, bao gồm tài khoản và đơn hàng. Dữ liệu cũ vẫn ở database tương ứng. Đăng nhập lại sau khi chuyển. Nếu đang nhận tiền thật, hãy xử lý hết các đơn đang chờ chuyển khoản trước khi chuyển về Test. Khi cần chạy đồng thời, dùng hai backend và hai URL webhook riêng.

Live dùng [VietQR của SePay](https://developer.sepay.vn/vi/tien-ich-khac/tao-qr-code) với tài khoản thường hoặc VA chính thức. Chưa hỗ trợ VA theo nội dung `TKP`. Với VietinBank, mã QR tự thêm `SEVQR`. Khi mở QR, trình duyệt gửi ngân hàng, số tài khoản nhận, số tiền và nội dung chuyển khoản tới `vietqr.app`.

Chữ ký phải khớp JSON gốc và thời gian ký lệch tối đa 5 phút. Nếu tài khoản, mã hoặc số tiền sai, HomeCare không ghi nhận thu. Gửi lại cùng giao dịch chỉ ghi nhận một lần. Kiểm tra lịch sử gửi webhook và sao kê trước khi yêu cầu khách chuyển lại hoặc xác nhận thủ công.

## Tài khoản và phân quyền

Spring Security kiểm tra quyền tại backend. Tất cả vai trò dùng chung bảng `hc_accounts`. Mỗi người có thể xem danh mục, sửa hồ sơ và đổi mật khẩu của chính mình.

| Vai trò | Cách tạo tài khoản | Chức năng riêng |
| --- | --- | --- |
| ADMIN | Khởi tạo một lần khi database chưa có quản trị viên | Quản lý khách hàng, dịch vụ, khu vực và đội kỹ thuật tại `/quan-tri` |
| CUSTOMER | Khách hàng tự [đăng ký](http://localhost:4200/dang-ky) | Quản lý địa chỉ cá nhân, đặt lịch, thanh toán và xem biên nhận |
| TECHNICIAN | Admin vào **Quản trị → Kỹ thuật viên** để cấp tài khoản | Xem và cập nhật công việc được giao tại `/cong-viec` |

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

Database mới có ba nhóm dịch vụ. Admin có thể tự tạo khu vực và dịch vụ hoặc nạp 12 dịch vụ và hai khu vực mẫu sau khi Flyway chạy xong. Chạy lệnh sau từ thư mục gốc với cấu hình kết nối mặc định.

```powershell
sqlcmd -S tcp:localhost,1433 -E -C -b -d HomeCareTest -f 65001 -i backend/src/main/resources/db/demo/R__demo_catalog.sql,backend/src/main/resources/db/demo/R__member_one_services.sql
```

## Tài khoản demo cho ba vai trò

Hồ sơ `demo` tạo tài khoản mẫu cho cả ba vai trò, khu vực, 12 dịch vụ, 12 kỹ thuật viên và sáu đơn. Mỗi kỹ thuật viên phụ trách một dịch vụ và làm việc từ 08:00 đến 18:00 hằng ngày. Dữ liệu chỉ tạo một lần, chạy lại không nhân đôi. Chỉ dùng trên máy phát triển.

Dừng backend cũ nếu đang dùng cổng `8081`. Từ thư mục gốc, chạy các lệnh sau để biên dịch lại và nạp dữ liệu mẫu vào `HomeCareTest`. Nếu đã đặt `HOMECARE_DB_URL`, kiểm tra biến này trỏ đến database dành cho demo.

```powershell
cd backend
$env:SPRING_PROFILES_ACTIVE = 'sqlserver,demo'
$env:HOMECARE_SEPAY_MODE = 'TEST'
$env:HOMECARE_SEPAY_ENABLED = 'false'
.\mvnw.cmd clean spring-boot:run
```

Hãy liệt kê cả `sqlserver` khi đặt biến này, vì khi đã chọn hồ sơ thì Spring không còn dùng hồ sơ mặc định. Chạy frontend như trên rồi đăng nhập bằng mật khẩu chung `Demo@123456`.

| Vai trò | Email | Dùng để |
| --- | --- | --- |
| ADMIN (điều phối viên) | `admin@demo.homecare.test` | Điều phối, tổng quan, quản trị |
| CUSTOMER | `khach@demo.homecare.test` | Xem đơn của mình và gửi đánh giá |
| TECHNICIAN | `tho1@demo.homecare.test` đến `tho12@demo.homecare.test` | Xem công việc được giao tại `/cong-viec` |

Các đơn mẫu từ `00000000-0000-4000-8000-0000000000b1` đến `00000000-0000-4000-8000-0000000000b6` gồm bốn đơn đã phân công và hai đơn đã hoàn thành (một đã thu tiền, một chưa). Hồ sơ `demo` tự tạo admin demo nên có thể bỏ qua bước **Tạo Admin một lần**.

### Luồng đặt lịch và điều phối

- Chọn **Đặt lịch** trên thẻ dịch vụ hoặc trang chi tiết. Tại `/dat-lich/:id`, khách chọn địa chỉ đã lưu hoặc thêm địa chỉ tại chỗ, chọn giờ trống rồi xác nhận một lần. Khách có thể đặt ngay từ mốc 15 phút gần nhất còn trống trong ngày hoặc đặt trước tối đa 60 ngày.
- Hệ thống tự chọn thợ đúng dịch vụ, khu vực và ca làm, ưu tiên người còn trống và ít việc trong ngày. Nếu không còn thợ trống, khách chọn lại giờ. Admin có thể đổi người khi có thợ khác cùng dịch vụ.
- Đơn có phí mở ngay **Thanh toán** và hiển thị **Chưa thanh toán** cho đến khi hệ thống ghi nhận tiền. Khách có thể chuyển khoản QR khi SePay ở Live hoặc trả tiền mặt khi hoàn thành. Test Mode chỉ hiện hướng dẫn mô phỏng SePay. Phí khảo sát tách riêng với tiền sửa chữa theo báo giá đã duyệt. Đơn miễn phí mở thẳng chi tiết lịch hẹn.
- Khách có thể mở lại **Thanh toán** hoặc **Xem biên nhận** từ **Lịch hẹn** và **Đơn của tôi**. Trang thanh toán nhận cập nhật qua WebSocket và tải biên nhận khi backend ghi nhận tiền mặt hoặc chuyển khoản. Khi mất kết nối, trang tự kết nối lại và nhận trạng thái mới nhất. **Kiểm tra ngay** chỉ đọc trạng thái.
- Khách có thể đổi giờ hoặc hủy đơn đang chờ. Với đơn đã xác nhận, mặc định phải thao tác trước giờ hẹn ít nhất 2 giờ. Đơn đã trả trước vẫn được đổi giờ theo quy tắc này, nhưng cần liên hệ HomeCare để xử lý khoản tiền nếu muốn hủy. Sau khi hoàn thành, khách đánh giá tại **Đơn của tôi**.
- Kỹ thuật viên mở **Công việc** tại `/cong-viec`. Chỉ người được giao được bắt đầu và ghi kết quả công việc của mình. Các đường dẫn cũ `/chon-gio` và `/viec-cua-toi` dùng chung màn hình với luồng mới.
- Đơn chuyển từ `PENDING` sang `CONFIRMED`, `IN_PROGRESS` rồi `COMPLETED`. Chỉ đơn chưa thu tiền đang chờ hoặc đã xác nhận mới có thể chuyển sang `CANCELLED`. API điều phối và đơn của tôi hiển thị `CONFIRMED` dưới tên `ASSIGNED`.

### Chạy thử luồng nghiệm thu

1. Đăng nhập `admin@demo.homecare.test`, mở **Điều phối**. Bộ lọc mặc định là **Đã phân công**. Lọc thêm theo ngày hoặc khu vực nếu cần.
2. **Mở đơn** `00000000-0000-4000-8000-0000000000b1` và kiểm tra giờ hẹn, kỹ thuật viên đã nhận đơn và lịch sử phân công.
3. Khách mở **Đơn của tôi → Thanh toán → Tiền mặt**, nhấn **Thanh toán tiền mặt**. Admin hoặc thợ được giao mở thông báo và xác nhận sau khi nhận tiền. Nếu khách chuyển khoản, chờ SePay xác nhận. Chỉ chọn **Hoàn thành đơn** sau khi đã thực hiện dịch vụ và ghi nhận thanh toán.
4. Mở **Tổng quan** để xem số đơn chờ, số đơn hoàn thành và tổng tiền đã thu theo khoảng ngày.
5. Đăng nhập `khach@demo.homecare.test`, mở **Đơn của tôi**. Khách thấy kỹ thuật viên, trạng thái, thanh toán và gửi một đánh giá cho mỗi đơn đã hoàn thành.

## Đổi kết nối SQL Server

Nếu dùng cổng khác hoặc SQL Server Authentication, đặt các biến trong cửa sổ chạy backend và cửa sổ tạo Admin trước khi chạy Maven. Ví dụ dùng tài khoản SQL trên máy local.

```powershell
$env:HOMECARE_DB_URL = 'jdbc:sqlserver://localhost:1433;databaseName=HomeCareTest;encrypt=true;trustServerCertificate=true'
$env:HOMECARE_LIVE_DB_URL = 'jdbc:sqlserver://localhost:1433;databaseName=HomeCare;encrypt=true;trustServerCertificate=true'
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
| `features/catalog/` | Danh mục công khai, chi tiết dịch vụ và nút đặt lịch |
| `features/booking/` | Địa chỉ và giờ trống, lịch hẹn, báo giá và công việc của kỹ thuật viên |
| `features/catalog-admin/` | Quản lý khách hàng, dịch vụ, khu vực, hồ sơ thợ, kỹ năng, ca làm và lịch nghỉ |
| `features/dispatch/` | Màn hình điều phối `/dieu-phoi`: lọc đơn, kỹ thuật viên phù hợp, phân công, đổi người, thanh toán |
| `features/dashboard/` | Tổng quan `/tong-quan` theo khoảng ngày |
| `features/orders/` | Đơn của khách `/don-cua-toi`, thanh toán, biên nhận và đánh giá |

### Giao diện và bàn giao frontend

- Thanh điều hướng theo vai trò nằm trong `frontend/src/app/app.html`. Khai báo đường dẫn và quyền truy cập tại `app.routes.ts`, đồng thời kiểm tra quyền ở backend.
- Dùng lại biến màu trong `frontend/src/styles.css`. Nút `.button-gold` dành cho thao tác chính của khách hàng, `.button-primary` cho các biểu mẫu quản lý và `.button-outline` cho thao tác phụ. Các lớp `.panel`, `.field-row`, `.actions` và `.tabs` đã có bố cục cho điện thoại.
- Mỗi component Angular có tệp `.ts`, `.html` và `.css` riêng. Trang danh mục, chi tiết và đặt lịch dùng chung `hc-service-facts` để hiện giá, đơn vị và thời lượng.
- Trang đặt lịch và sổ địa chỉ dùng chung `hc-address-form`. Các liên kết cũ `/lich-hen/moi` và `/chon-gio` vẫn nhận thông tin dịch vụ, địa chỉ và phiên bản giá.

### Backend

Backend tổ chức controller theo nghiệp vụ. Các dịch vụ dùng Spring JDBC (`JdbcClient`) để truy vấn dữ liệu. Flyway quản lý lược đồ. `SecurityConfig` khai báo quyền truy cập API và `AccountStatusFilter` kiểm tra hiệu lực phiên.

| Package | Controller | Nghiệp vụ |
| --- | --- | --- |
| `account` | `AuthController` | Đăng ký, trạng thái phiên và token CSRF. Spring Security xử lý đăng nhập và đăng xuất. |
| `account` | `AccountController`, `AddressController` | Hồ sơ và địa chỉ |
| `account` | `AdminTechnicianController` | Cấp tài khoản, sửa hồ sơ, quản lý lịch và ngừng nhận việc |
| `account` | `AdminCustomerController` | Tìm kiếm, phân trang, khóa và mở khóa khách hàng |
| `catalog` | `CatalogController` | Tra cứu dịch vụ, nhóm và khu vực công khai |
| `catalog` | `AdminCatalogController` | Quản trị dịch vụ và khu vực. Dùng chung `CatalogService` với controller công khai. |
| `booking` | `CustomerBookingController`, `TechnicianJobController`, `DispatchController` | Giờ trống, đặt và đổi lịch, phân công, thực hiện và hủy đơn |
| `booking` | `PhotoController`, `QuoteController`, `AftercareController` | Ảnh công việc, báo giá, khiếu nại và bảo hành |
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
| `POST /api/bookings/{id}/cash-request` | Khách gửi yêu cầu thanh toán tiền mặt cho đơn của mình |
| `POST /api/technician/jobs/{id}/payment` | Thợ được phân công xác nhận đã nhận tiền mặt theo yêu cầu của khách |
| `POST /api/admin/dispatch/bookings/{id}/assign`, `/reassign`, `/status`, `/payment` | Admin phân công, đổi người kèm lý do, đổi trạng thái và ghi nhận tiền thu |
| `GET /api/admin/dashboard?from=&to=` | Admin xem tổng quan theo khoảng ngày |
| `GET /api/account/orders`, `POST /api/account/orders/{id}/review` | Khách chỉ xem và đánh giá đơn của mình. Dùng `?bookingId=...` để kiểm tra một đơn và lấy biên nhận khi đã thanh toán |
| WebSocket `/api/ws/payments/{id}` | Khách đăng nhập theo dõi đơn của mình. Server gửi trạng thái hiện tại khi kết nối và cập nhật sau khi lưu thanh toán, hoàn thành hoặc hủy đơn. Proxy phục vụ trang web cần hỗ trợ WebSocket trên đường dẫn này. |
| `GET /api/admin/customers?q=&enabled=&page=0&size=10` | Admin tìm khách hàng, bỏ tham số `enabled` để xem mọi trạng thái. Trang bắt đầu từ 0, tối đa 100 dòng mỗi trang |
| `PUT /api/admin/customers/{id}/status` | Admin gửi `{"enabled":false}` để khóa hoặc `{"enabled":true}` để mở khóa |

Khi sửa dịch vụ, gửi `revision` từ dữ liệu đã đọc. Thiếu phiên bản trả 400, phiên bản cũ trả 409. Khi chỉnh sửa kỹ thuật viên, có thể giữ hoặc gỡ khu vực tạm ngừng đã gán, không thể gán mới khu vực đó.

Khi gọi API ghi bằng công cụ ngoài trình duyệt, lấy `GET /api/auth/csrf` trước, giữ cookie phiên và gửi giá trị cookie `XSRF-TOKEN` trong header `X-XSRF-TOKEN`. Lấy token lại sau khi đăng nhập hoặc đăng xuất.

`SecurityConfig` từ chối mặc định các đường dẫn chưa được cấp quyền. Khi bổ sung API, khai báo quyền trong cấu hình này và kiểm tra quyền sở hữu dữ liệu tại backend. Phiên cũ bị hủy khi hệ thống phát hiện tài khoản bị khóa, đổi vai trò hoặc thay đổi `session_version`. API trả 401 khi cần đăng nhập lại, 403 khi sai quyền hoặc thiếu token CSRF hợp lệ.

### Tích hợp với luồng đặt lịch

Angular lấy giờ trống từ `GET /api/bookings/availability` theo dịch vụ, địa chỉ và ngày. Trang `/dat-lich/:id` gửi `POST /api/bookings` kèm `serviceId`, `addressId`, `revision` và `startsAt`. Ghi chú và ảnh là tùy chọn.

Backend lấy `customerId` từ phiên đăng nhập. Khi đặt lịch, `CatalogService.activeOffering(id)` và `AddressService.serviceableAddress(customerId, id)` kiểm tra lại dịch vụ và địa chỉ. Đơn lưu tên dịch vụ, giá, thời lượng và địa chỉ tại thời điểm đặt.

### Bàn giao chức năng thành viên 1

- Khi tạo đơn, `BookingSelectionService.verify` kiểm tra dịch vụ, địa chỉ và phiên bản giá trong cùng giao dịch. Nếu giá hoặc thời lượng thay đổi, lỗi 409 trả `service` mới để khách xem và xác nhận lại. `POST /api/account/booking-selection` và `HOMECARE_BOOKING_PATH` vẫn phục vụ các tích hợp cũ.
- Khách lấy danh sách khu vực để lưu địa chỉ qua `GET /api/account/addresses/areas`. Địa chỉ ở khu vực tạm ngừng vẫn lưu được. API bàn giao kiểm tra quyền sở hữu và trạng thái khu vực ngay khi xác nhận.
- Trong **Quản trị → Kỹ thuật viên**, admin tạo tài khoản và hồ sơ trong một giao dịch, chọn dịch vụ, khu vực, ca hằng tuần và lịch nghỉ. Khi sửa hồ sơ, gửi `revision` để phát hiện cập nhật đồng thời. Ngừng nhận việc cho phép thợ tiếp tục xem công việc cũ. Khóa tài khoản thu hồi cả phiên đang mở. Trường `details` trong lỗi `ASSIGNMENT_CONFLICT` liệt kê đơn cần điều phối lại.
- Khi phân công, `DispatchService` khóa lịch bằng `TechnicianService.lockCalendar(id)`, kiểm tra ca làm và các đơn trùng giờ rồi ghi `hc_technician_assignment` trong cùng giao dịch. Khi đổi người, hệ thống khóa hai mã thợ theo cùng thứ tự. Khi hoàn tất hoặc hủy, `BookingStore.transition` giải phóng khung giờ. Lịch dùng giờ Việt Nam và cho phép đơn tiếp theo bắt đầu ngay lúc đơn trước kết thúc.
- Hợp đồng OpenAPI có tại [frontend/public/homecare.openapi.json](frontend/public/homecare.openapi.json). Mở `/homecare.openapi.json` trên máy chủ Angular hoặc nhập tệp vào Postman.
- Dữ liệu mẫu có dịch vụ **Vệ sinh máy lạnh** và một khu vực ngoài vùng phục vụ để thử. [Nguồn ảnh phòng khách trên trang danh mục](https://www.pexels.com/photo/modern-room-interior-1571460/).

### Bàn giao chức năng thành viên 3

Phần điều phối, thanh toán, đánh giá và dashboard nằm trong package `com.homcare.homcare.dispatch`. Hợp đồng API ở [frontend/public/homecare.openapi.json](frontend/public/homecare.openapi.json).

**Dữ liệu chung**. Bản V1 tạo `hc_bookings`, `hc_booking_events` cùng các bảng thanh toán, đánh giá, lịch sử giao dịch và chỉ mục điều phối.

- Thanh toán độc lập với tiến độ dịch vụ. Khi chưa có dòng trong `hc_booking_payment`, đơn thường được coi là `UNPAID`, đơn bảo hành làm lại là `FREE`. Đơn có phí chưa hủy được trả trước qua SePay từ lúc đặt lịch khi webhook hợp lệ và khớp số tiền. Yêu cầu tiền mặt giữ trạng thái `UNPAID` và tạm khóa thao tác bắt đầu hoặc hoàn thành cho đến khi admin hoặc thợ được giao xác nhận đã thu tiền hoặc SePay ghi nhận chuyển khoản. Mỗi đơn chỉ được ghi nhận `PAID` một lần.
- Khóa chính `booking_id` của `hc_booking_review` bảo đảm mỗi đơn chỉ có một đánh giá. Chỉ chủ đơn mới đánh giá được và chỉ khi đơn đã hoàn thành. Đơn của người khác trả 404.
- Màn hình điều phối ghép lịch sử xử lý từ `hc_booking_events` với các lần thanh toán và đánh giá từ `hc_booking_history`.

**Kết nối với luồng đặt lịch**. `DispatchBookingFlow` triển khai `BookingFlow` bằng các dịch vụ đặt lịch chung. Hai API phân công dùng cùng khóa lịch và trả lỗi `SCHEDULE_CONFLICT` khi trùng giờ.

**Quy ước số liệu dashboard.** Khoảng ngày tính theo giờ Việt Nam, gồm cả hai đầu, tối đa 366 ngày, mặc định 7 ngày kết thúc hôm nay.

| Chỉ số | Cách tính |
| --- | --- |
| Đơn chờ | Đơn `PENDING` có ngày thực hiện trong khoảng |
| Đơn hoàn thành | Đơn `COMPLETED` có ngày hoàn thành trong khoảng |
| Tiền đã thu | Tổng số tiền `PAID` có ngày ghi nhận trong khoảng |

**Quyền.** `/api/admin/**` đã giới hạn cho ADMIN. Hai đường dẫn `/api/account/orders` mới được khai báo trong `SecurityConfig` cho CUSTOMER.

## Kiểm thử

Trong `backend`, chạy `.\mvnw.cmd clean verify`. H2 chỉ có trong bộ kiểm thử. Các bài kiểm thử HTTP mặc định dùng H2 trong RAM và không sử dụng `HOMECARE_DB_URL`.

Để kiểm thử với SQL Server, đặt `HOMECARE_TEST_DB_URL` trỏ tới **database kiểm thử riêng đã tạo sẵn** và dùng `HOMECARE_TEST_DB_USERNAME`, `HOMECARE_TEST_DB_PASSWORD` nếu đăng nhập bằng tài khoản SQL. Bộ kiểm thử tạo tài khoản quản trị với mật khẩu thử và nạp dữ liệu mẫu. Không trỏ các biến này tới database ứng dụng. Với Windows Authentication, chạy `.\mvnw.cmd test "-DargLine=-Djava.library.path=target/native"`.

Trong `frontend`, chạy `npm run build` và `npm test -- --watch=false`.
