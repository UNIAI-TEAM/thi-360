# PDF dùng cho ca chọn/gỡ tệp trên iPhone Duo

`CoordinatedFixture.swift` là điểm vào của **ứng dụng cấp tệp chỉ dùng trong test**; không thêm nó vào target Thi360 hoặc Thi360UITests. File Sharing và mở tài liệu tại chỗ phải bật trên ứng dụng fixture; tên hiển thị là `UNI3010 Files`. Đóng gói bản sao nguyên byte của `contracts/mobile/evidence/sample.pdf` dưới tên `UNI3010-proof.pdf`.

Trên một Duo đã cấp riêng cho lượt kiểm, bắt đầu với thư mục Documents mới của fixture. Mở ứng dụng fixture, kiểm `Library/Application Support/fixture-coordination.json` ghi `verified`. Mở lại và kiểm trạng thái `reused`; hai lần phải cùng tệp, cùng nội dung 327 byte. Sau đó mở trình chọn hệ thống từ màn hỗ trợ để chọn và gỡ đúng PDF. Việc cấp tệp thành công chưa chứng minh việc chọn, tải lên hay gỡ thành công. Khôi phục fixture sau lượt chạy.

Bộ UI test nhận dạng simulator qua trường `DeviceType` cuối của `SIMULATOR_VERSION_INFO`. Với host không cung cấp trường này, bộ điều phối cần kiểm `deviceTypeIdentifier` cho đúng UDID bằng `xcrun simctl list devices -j`, rồi truyền chính giá trị đó qua `TEST_RUNNER_HT_PICKER_DEVICE_TYPE` khi gọi `xcodebuild`. Chỉ giá trị `com.apple.CoreSimulator.SimDeviceType.iPhone-Duo` trên idiom `.phone` kích hoạt nhánh Duo; tên máy do người dùng đặt không phải loại máy.
