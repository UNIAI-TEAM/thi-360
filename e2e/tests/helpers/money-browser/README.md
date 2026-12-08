# Kiểm luồng hoàn tiền trên trình duyệt

Từ thư mục `backend` trong checkout đã cài các gói web và Chromium của Playwright, chạy trên Docker local:

```powershell
$env:MONEY_BROWSER_STAGE = (Resolve-Path ..).Path
./mvnw.cmd -B -ntp "-Dtest=CashDestinationFieldsTest" "-Dit.test=OrdersDecisionBrowserIT" verify
```

Fixture Java tạo PostgreSQL, Redis, Keycloak và dữ liệu thử riêng; gateway thanh toán được giả lập. Nó mở ứng dụng quản trị tại một cổng loopback, chạy năm ca Chromium rồi đối chiếu quyết định, khoản hoàn và phiếu đã nối trong DB. Đặt `MONEY_BROWSER_RESULTS` nếu cần lưu báo cáo JSON vào tệp. Bộ backend thông thường bỏ qua fixture này khi không có `MONEY_BROWSER_STAGE`.
