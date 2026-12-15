# Vận hành phiên bản app (UNI-3361)

Tài liệu này hướng dẫn đặt hoặc bỏ phiên bản tối thiểu / khuyên dùng của app học viên và đọc thống kê phiên bản đang dùng từ Redis.

## 1. Cấu hình phiên bản tối thiểu và khuyên dùng

Máy chủ đọc bốn biến môi trường (mặc định để trống ở mọi môi trường — không yêu cầu, không nhắc cập nhật):

| Biến môi trường | Ý nghĩa |
| --- | --- |
| `THI360_APP_ANDROID_MINIMUM_BUILD` | Số `versionCode` tối thiểu của Android; nhỏ hơn số này hiện màn yêu cầu cập nhật |
| `THI360_APP_ANDROID_RECOMMENDED_BUILD` | Số `versionCode` khuyên dùng của Android; từ tối thiểu tới nhỏ hơn số này hiện hộp nhắc |
| `THI360_APP_IOS_MINIMUM_BUILD` | Số `CFBundleVersion` tối thiểu của iOS (hỗ trợ 64 bit) |
| `THI360_APP_IOS_RECOMMENDED_BUILD` | Số `CFBundleVersion` khuyên dùng của iOS (hỗ trợ 64 bit) |

Quy tắc kiểm tra lúc khởi động API:

- Mỗi nền tảng phải đặt **đủ cả hai số** hoặc **cùng để trống**.
- Mỗi số phải là số nguyên dương 64 bit (`1` đến `9223372036854775807`).
- `MINIMUM_BUILD <= RECOMMENDED_BUILD` (hai số bằng nhau được phép: không hiện hộp nhắc, chỉ yêu cầu cập nhật với bản cũ hơn).
- Nếu cấu hình sai, tiến trình API từ chối khởi động và in rõ tên biến lỗi trong log khởi động.

## 2. Đặt hoặc tăng phiên bản

1. Cập nhật cặp biến môi trường tương ứng của nền tảng trên môi trường triển khai (chỉ thực hiện khi đã có phê duyệt triển khai).
2. Khởi động lại dịch vụ API (`thi360-api`).
3. Kiểm tra lại endpoint công khai:

```bash
curl -sS https://<api-host>/api/v1/public/app-versions/ANDROID
curl -sS https://<api-host>/api/v1/public/app-versions/IOS
```

Kết quả mong đợi: HTTP `200`, header `Cache-Control: no-store`, thân JSON `{"minimumBuild": ..., "recommendedBuild": ...}`.

## 3. Bỏ yêu cầu hoặc quay lui

1. Xoá hoặc đặt rỗng cả hai biến `THI360_APP_<PLATFORM>_MINIMUM_BUILD` và `THI360_APP_<PLATFORM>_RECOMMENDED_BUILD` của nền tảng cần quay lui.
2. Khởi động lại dịch vụ API (`thi360-api`).
3. Xác nhận `GET /api/v1/public/app-versions/<PLATFORM>` trả `{"minimumBuild": null, "recommendedBuild": null}`.

Khi học viên mở lại hoặc quay lại app, lần kiểm tra phiên bản kế tiếp sẽ tự đóng màn yêu cầu cập nhật trên cùng bản build.

## 4. Đọc thống kê phiên bản app đang dùng

Máy chủ đếm học viên dùng app sau khi đăng nhập, xác minh đăng ký hoặc làm mới phiên thành công bằng HyperLogLog trong Redis theo ngày giờ Việt Nam (`Asia/Ho_Chi_Minh`):

- Khoá tập nhóm ngày: `thi360:app-build:<YYYY-MM-DD>`
- Khoá đếm học viên phân biệt: `thi360:app-build:<YYYY-MM-DD>:<android|ios|unknown>:<build|unknown>`
- Không lưu danh sách mã học viên, IP hay kiểu máy; mọi khoá tự hết hạn sau 90 ngày tính từ ngày của khoá và không bị kéo dài khi có lượt mới.
- Trần tối đa 200 build khác nhau mỗi nền tảng mỗi ngày; build vượt trần được gộp vào nhóm không rõ (`<platform>:unknown`).

### Lệnh đọc thống kê

```bash
redis-cli -h <redis-host> -p <redis-port> --raw \
  --eval scripts/app-build-stats.lua , <từ-ngày> <đến-ngày>
```

Ví dụ đọc 30 ngày gần nhất:

```bash
redis-cli -h localhost -p 63790 --raw \
  --eval scripts/app-build-stats.lua , 2026-11-16 2026-12-15
```

### Lệnh kiểm tra tỷ lệ người dùng bản cũ + nhóm không rõ (điều kiện gỡ API cũ)

Truyền thêm danh sách các build còn gọi thao tác cũ (`android:<build>` / `ios:<build>`):

```bash
redis-cli -h localhost -p 63790 --raw \
  --eval scripts/app-build-stats.lua , 2026-11-16 2026-12-15 android:26121410 ios:202612141332
```

### Ý nghĩa kết quả JSON

- `fromDate`, `toDate`: khoảng ngày đã truy vấn (giờ Việt Nam, bao gồm cả hai đầu).
- `requestedDays`: tổng số ngày trong khoảng.
- `daysWithData`: số ngày thực tế có dữ liệu trong Redis. Nếu `daysWithData < requestedDays` hoặc `totalDistinct == 0`, chưa đủ điều kiện gỡ API cũ.
- `totalDistinct`: tổng số học viên phân biệt dùng app trong khoảng ngày (một học viên dùng nhiều build hoặc nhiều ngày chỉ tính 1 lần).
- `unknownDistinct`: số học viên phân biệt ở nhóm không rõ phiên bản (thiếu, sai hoặc lặp header `Thi360-Platform` / `Thi360-App-Build` / `Thi360-App-Version`, hoặc vượt trần 200 build/ngày). Nhóm này tách riêng và không được coi là đã cập nhật.
- `builds`: danh sách `{"platform", "build", "distinctUsers"}` cho từng bản build hợp lệ.
- `selectedBuilds`: danh sách build cũ đã truyền vào.
- `selectedWithUnknownDistinct`: số học viên phân biệt thuộc **ít nhất một** trong các build đã truyền vào **hoặc** nhóm không rõ phiên bản (mỗi người chỉ tính 1 lần).

**Lưu ý sai số:** HyperLogLog có sai số chuẩn khoảng 1 %. Khi tỷ lệ `selectedWithUnknownDistinct / totalDistinct` nằm trong khoảng `0,9 %` đến `1,1 %`, cần chờ thêm và đo lại trước khi quyết định gỡ API cũ.

**Giới hạn bảo vệ Redis:** Script giới hạn tối đa **90 ngày** (khớp thời hạn lưu khoá) và **13.000 khoá HLL** mỗi lần gọi (đủ cho 30 ngày ngay cả khi chạm trần 200 build/nền tảng/ngày). Nên chạy lệnh vào khung giờ thấp điểm; nếu gặp lỗi vượt trần khoá khi truy vấn khoảng dài hơn 30 ngày, hãy chia thành các khoảng ngày ngắn hơn. **Lưu ý:** không được cộng số học `totalDistinct` (hay `unknownDistinct`, `selectedWithUnknownDistinct`) giữa các khoảng ngày tách rời vì một học viên hoạt động ở nhiều khoảng con sẽ bị đếm trùng; chỉ đọc tỷ lệ trên từng khoảng ngày liên tục.
