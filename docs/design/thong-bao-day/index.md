# Thiết kế giao diện — Thông báo đẩy và Admin gửi thông báo (UNI-3290 / UNI-3294)

> Đợt: `UNI-3290` · Task: `D` (`UNI-3294`) · Đặc tả: `docs/specs/2026-12-13-thong-bao-day.md` (bản 7) · Plan: `docs/plans/2026-12-13-thong-bao-day.md` (bản 13)
> Token giao diện: `DESIGN.md` và `packages/ui/src/styles/tokens.css` (bộ phối màu mặc định `ocean-balanced` sáng/tối, font duy nhất `Be Vietnam Pro`, `tabular-nums` cho số, mã ngắn và ngày giờ `dd/MM/yyyy HH:mm` theo giờ Việt Nam `Asia/Ho_Chi_Minh`).

## Cách xem mock `.dc.html`

- Mở trực tiếp từng tệp `.dc.html` trên trình duyệt bất kỳ; thanh nổi góc dưới phải cho chuyển nhanh **Light / Dark** và **VI / EN** (tự ẩn khi truyền `?capture=1`).
- Tham số URL: `?theme=light|dark&lang=vi|en`.
- Mỗi màn vẽ đủ trạng thái chính và khối **Trạng thái khác & quy tắc hiển thị** (đang tải, rỗng, lỗi, 403, 404, 409).
- Dữ liệu trên mock đều là dữ liệu mẫu giả (`DE-0001`, `BD-0002`, tài khoản mẫu `*.@example.com`), không có dữ liệu thật và không hiển thị UUID.
- Mã thật dùng thành phần gốc của `@thi360/ui` (web), Jetpack Compose / Material 3 (Android), SwiftUI (iOS); không chép CSS tĩnh từ mock.

## Bảng ánh xạ tổng hợp (Mock → Task → ĐT → Ghi chú tương tác)

| # | Mock `.dc.html` | Ứng dụng | Task | ĐT đặc tả | Ghi chú tương tác & trạng thái |
|---|---|---|---|---|---|
| 1 | `W-Admin-AnnouncementList.dc.html` | Web Admin | T7 | ĐT 45, ĐT 49 | Menu mới `Gửi thông báo` (icon `Megaphone`) trong nhóm `Vận hành` (`ANNOUNCEMENT.VIEW`). Lọc theo trạng thái (`SCHEDULED`, `SENDING`, `SENT`, `CANCELLED`, `FAILED`), sắp mới tạo nhất trước, phân trang 20 dòng/trang (hình minh họa lược 5 dòng đại diện 5 trạng thái). Cột số người nhận ghi `(dự kiến)` khi chưa chốt. Bảng desktop (1280px) tự chuyển sang `ListCard` ở 390px. Nút Tạo/Sửa/Hủy chỉ hiện khi có `ANNOUNCEMENT.MODIFY` (và Sửa/Hủy chỉ cho `SCHEDULED`). Đủ trạng thái vẽ riêng: đang tải, rỗng, lỗi kèm Thử lại, danh sách chỉ xem (VIEW, ẩn nút Tạo/Sửa/Hủy), và 403 (`ForbiddenView`). |
| 2 | `W-Admin-AnnouncementForm.dc.html` | Web Admin | T7 | ĐT 19, ĐT 34, ĐT 36, ĐT 42, ĐT 49 | Dải cảnh báo màn hình khóa nguyên văn ĐT 19. Tiêu đề 1–80 và nội dung 1–500 (đếm code point Unicode động theo ngôn ngữ hiển thị sau cắt khoảng trắng, giữ xuống dòng). Liên kết tùy chọn và người nhận `BUYERS` (ô tìm sản phẩm độc lập) / `SELECTED` (1–200) dùng `Combobox`, hiện mã ngắn + tên hoặc tên + email, không UUID. Nhóm radio chọn kiểu người nhận và thời điểm (`NOW` / `SCHEDULED`, dùng thành phần `DateTimeField` với nhãn màn hình "Ngày và giờ hẹn" / "Scheduled date & time" theo giờ Việt Nam). Chế độ sửa gửi kèm `version`, vẽ riêng lỗi 400 `fieldErrors`, hai câu 409 nguyên văn ĐT 42 kèm Tải lại, đang tải, lỗi tải kèm Thử lại, 404 (dùng chung mẫu với Chi tiết), và 403 cho tài khoản chỉ có VIEW vào `/new` hoặc `/edit`. |
| 3 | `W-Admin-AnnouncementConfirm.dc.html` | Web Admin | T7 | ĐT 35, ĐT 38 | `ConfirmDialog` (không `window.confirm`) mở sau `POST /estimate`, hiện số người nhận dự kiến và giờ gửi theo giờ Việt Nam bất kể múi giờ trình duyệt. Khóa chống lặp `Idempotency-Key` sinh một lần theo phiên mở form: nếu lỗi mạng/không rõ kết quả, bấm `Thử lại` gửi lại đúng khóa và thân đã xác nhận, không ước tính lại; 200 và 201 đều là thành công. Kèm biến thể `ConfirmDialog` nguy hiểm khi hủy lịch gửi (`POST /cancel`) và cảnh báo khi ước tính 0 người nhận. |
| 4 | `W-Admin-AnnouncementDetail.dc.html` | Web Admin | T7 | ĐT 42, ĐT 46, ĐT 49 | `DetailHeader` theo đúng DTO `AnnouncementDetail` (B1.3: `createdByName`, `scheduledAt`, `startedAt?`, `status`, `version`; không vẽ giờ tạo, giờ hoàn tất hay người/giờ hủy ngoài DTO). Nút Sửa & Hủy lịch gửi chỉ hiện khi `SCHEDULED` + `ANNOUNCEMENT.MODIFY`. Nội dung giữ xuống dòng (`whitespace-pre-line`), liên kết sản phẩm (mã + tên), tham số người nhận (tên sản phẩm hoặc tên + email, không UUID). Số liệu chốt tách rõ đơn vị người (`recipientCount`, `recipientsWithoutDevice`) và đơn vị việc push (`accepted`, `pending`, `failed`). Đủ biến thể vẽ riêng: `SCHEDULED`, `SENDING`/`CANCELLED`/`FAILED`, hai cảnh báo 409 ĐT 42, đang tải (skeleton), lỗi tải kèm Thử lại, và 404 (dùng chung cho Chi tiết và Sửa). |
| 5 | `W-Admin-RolesAnnouncement.dc.html` | Web Admin | T7 | ĐT 48 | Ô chọn quyền (`ObjectPermissionPicker`) hiện đối tượng `Thông báo` / `Announcements` với hai mức `Chỉ xem` / `View only` và `Xem và sửa` / `View and modify` (chọn Sửa tự kéo theo Xem; hướng dẫn dùng "Chọn ô đầu hàng…"). Tab Quyền (`PermissionsTab`) hiện hai dòng `Xem thông báo đã gửi` (`ANNOUNCEMENT.VIEW`) và `Gửi thông báo` (`ANNOUNCEMENT.MODIFY`), mặc định cấp cho `SYSTEM_ADMIN` và `OPERATIONS`; bảng 1280px tự chuyển sang `ListCard` ở 390px. Kèm trạng thái Chỉ xem và khóa phạm vi `EXAM`. |
| 6 | `W-Student-BellAnnouncement.dc.html` | Web Học viên | T8 | ĐT 26, ĐT 30, ĐT 31, ĐT 32, D-13 | Chuông gửi `supports=ANNOUNCEMENT`, giữ nhịp poll 60 giây. Dòng `ANNOUNCEMENT` có nhãn nhỏ `Thông báo` / `Announcement`, tiêu đề, đoạn đầu trích trực tiếp từ nội dung đầy đủ (cắt 2 dòng tại chỗ hiển thị), thời gian `dd/MM/yyyy HH:mm`. Bấm mở `Dialog` chi tiết: nội dung đầy đủ giữ xuống dòng, chữ thuần không chạy HTML; đánh dấu đã đọc một lần (giảm badge 1, mở lại không gọi lại). Có `link` (EXAM hoặc BUNDLE) thì hiện nút `Xem bài thi` / `View exam` trỏ `/exams/{mã mã hóa}`; không `link` thì ẩn nút. Kèm trạng thái rỗng, đang tải, lỗi. |
| 7 | `A-PushPrime.dc.html` | App Android & iOS | T9, T10 | ĐT 14, §9 | Chỉ hiện trên iOS và Android 13+, đúng 1 lần theo bản cài, ngay sau đăng nhập/mở app khi đã qua mở khóa sinh trắc và đổi mật khẩu bắt buộc (không chồng màn). Câu giải thích nguyên văn ĐT 14 với hai nút `Bật thông báo` (gọi hộp quyền hệ điều hành) và `Để sau` (ghi `Deferred`, không tự hỏi lại). Android ≤ 12 bỏ qua màn này và tự đăng ký khi thông báo app đang bật. Ghi rõ vùng chạm `≥ 48dp / 44pt`, hỗ trợ phóng cỡ chữ 130%–200%. |
| 8 | `A-NotificationDetail.dc.html` | App Android & iOS | T9, T10 | ĐT 26, ĐT 28, ĐT 31, ĐT 32, §9 | Mở từ danh sách hoặc khi bấm push (sau đủ cổng phiên/sinh trắc/đổi mật khẩu). Hiện nhãn `Thông báo` / `Announcement`, tiêu đề, thời gian, nội dung đầy đủ chữ thuần giữ xuống dòng (khớp phần xem trước ở `A-NotificationsList`). Đánh dấu đã đọc một lần. Theo DTO B1.3, `link` chỉ có `type` + `code` (`Đề thi · DE-0001` hoặc `Bộ đề · BD-0002`, không có tên đề) kèm nút `Xem bài thi` mở `WEB_BASE_URL/exams/{mã mã hóa}` bằng trình duyệt ngoài; không `link` → ẩn nút. Nút quay lại có nhãn trợ năng `"Quay lại"` / `"Back"`. Kèm trạng thái biến thể `BUNDLE`, không liên kết, đang tải, lỗi mạng/quá thời gian ĐT 28 (giữ màn hiện tại + nút `Thử lại`), lỗi không mở được trình duyệt ĐT 32. Vùng chạm `≥ 48dp / 44pt`. |
| 9 | `A-NotificationsList.dc.html` | App Android & iOS | T9, T10 | ĐT 26, ĐT 27, ĐT 29, ĐT 30, ĐT 31, D-13 | Gọi API kèm `supports=ANNOUNCEMENT`, giữ poll 60 giây và tải lại ngay khi nhận push foreground. Phân biệt dòng `ANNOUNCEMENT` (nhãn `Thông báo` + đoạn đầu trích từ chính nội dung đầy đủ) và 4 loại hệ thống hiện có; có `Đọc tất cả` và `Xem thêm`. Bấm push trả 404 (của người khác hoặc không tồn tại) → mở danh sách kèm dải cảnh báo nguyên văn ĐT 27 (`Thông báo này không còn khả dụng`), không đánh dấu đọc. Đủ trạng thái rỗng, đang tải, lỗi + Thử lại; vùng chạm `≥ 48dp / 44pt`, nhãn nút quay lại `"Quay lại"` / `"Back"`. |
| 10 | `A-AccountNotifications.dc.html` | App Android & iOS | T9, T10 | R-3, ĐT 15, §9 | Giữ nguyên toàn bộ phần và thứ tự hiện có của từng nền tảng (`AccountScreen.kt`: Hồ sơ → Đơn của tôi → Hỗ trợ → Bảo mật [Đổi mật khẩu, Sinh trắc học] → Hiển thị [Ngôn ngữ, Giao diện] → Điều khoản & Chính sách bảo mật → Đăng xuất → Xóa tài khoản; `AccountView.swift`: giữ nhóm đầu Hỗ trợ → Hồ sơ → Đơn của tôi), chỉ chèn thêm dòng `Thông báo` / `Notifications` (`56dp ≥ 48dp / 44pt`) phía trên `Xóa tài khoản` để `Xóa tài khoản` luôn nằm cuối cùng (`AccountDeletionRowTests`). Vẽ đủ 4 trạng thái: Đã cấp (`Đang bật`), Đã chọn Để sau (`Chưa bật`), Bị từ chối / Tắt trong Cài đặt (`Đang tắt`), và bản build tắt push (`Không khả dụng`). |

## Đối chiếu câu chữ đặc tả (AC-2)

| ĐT | Màn hình | Tiếng Việt (`vi`) | Tiếng Anh (`en`) |
|---|---|---|---|
| ĐT 14 | `A-PushPrime.dc.html` | `Bật thông báo để biết khi có điểm và tin mới` · nút `Bật thông báo` / `Để sau` | `Turn on notifications to know when scores and updates arrive` · buttons `Turn on notifications` / `Later` |
| ĐT 19 | `W-Admin-AnnouncementForm.dc.html` | `Nội dung này hiện trên màn hình khóa điện thoại. Không ghi điểm hay thông tin cá nhân` | `This content appears on phone lock screens. Do not include scores or personal information.` |
| ĐT 27 | `A-NotificationsList.dc.html` | `Thông báo này không còn khả dụng` | `This notification is no longer available` |
| ĐT 42 | `W-Admin-AnnouncementDetail.dc.html`, `W-Admin-AnnouncementForm.dc.html` | `Thông báo đã bắt đầu gửi` · `Thông báo đã thay đổi, tải lại` | `This announcement has already started sending` · `This announcement has changed, reload it` |
| ĐT 31, ĐT 32 | `W-Student-BellAnnouncement.dc.html`, `A-NotificationsList.dc.html`, `A-NotificationDetail.dc.html` | Nhãn `Thông báo` · Nút `Xem bài thi` | Badge `Announcement` · Button `View exam` |
| ĐT 48 | `W-Admin-RolesAnnouncement.dc.html` | Đối tượng `Thông báo` · `Xem thông báo đã gửi` · `Gửi thông báo` | Object `Announcements` · `View sent announcements` · `Send announcements` |

## Danh sách đầy đủ 64 ảnh xem trước

### Web (6 màn × 8 ảnh = 48 ảnh)

#### 1. `W-Admin-AnnouncementList.dc.html` (T7 · ĐT 45, ĐT 49)
- `previews/W-Admin-AnnouncementList-light-vi-390.png`
- `previews/W-Admin-AnnouncementList-light-vi-1280.png`
- `previews/W-Admin-AnnouncementList-light-en-390.png`
- `previews/W-Admin-AnnouncementList-light-en-1280.png`
- `previews/W-Admin-AnnouncementList-dark-vi-390.png`
- `previews/W-Admin-AnnouncementList-dark-vi-1280.png`
- `previews/W-Admin-AnnouncementList-dark-en-390.png`
- `previews/W-Admin-AnnouncementList-dark-en-1280.png`

#### 2. `W-Admin-AnnouncementForm.dc.html` (T7 · ĐT 19, ĐT 34, ĐT 42, ĐT 49)
- `previews/W-Admin-AnnouncementForm-light-vi-390.png`
- `previews/W-Admin-AnnouncementForm-light-vi-1280.png`
- `previews/W-Admin-AnnouncementForm-light-en-390.png`
- `previews/W-Admin-AnnouncementForm-light-en-1280.png`
- `previews/W-Admin-AnnouncementForm-dark-vi-390.png`
- `previews/W-Admin-AnnouncementForm-dark-vi-1280.png`
- `previews/W-Admin-AnnouncementForm-dark-en-390.png`
- `previews/W-Admin-AnnouncementForm-dark-en-1280.png`

#### 3. `W-Admin-AnnouncementConfirm.dc.html` (T7 · ĐT 35, ĐT 38)
- `previews/W-Admin-AnnouncementConfirm-light-vi-390.png`
- `previews/W-Admin-AnnouncementConfirm-light-vi-1280.png`
- `previews/W-Admin-AnnouncementConfirm-light-en-390.png`
- `previews/W-Admin-AnnouncementConfirm-light-en-1280.png`
- `previews/W-Admin-AnnouncementConfirm-dark-vi-390.png`
- `previews/W-Admin-AnnouncementConfirm-dark-vi-1280.png`
- `previews/W-Admin-AnnouncementConfirm-dark-en-390.png`
- `previews/W-Admin-AnnouncementConfirm-dark-en-1280.png`

#### 4. `W-Admin-AnnouncementDetail.dc.html` (T7 · ĐT 42, ĐT 46)
- `previews/W-Admin-AnnouncementDetail-light-vi-390.png`
- `previews/W-Admin-AnnouncementDetail-light-vi-1280.png`
- `previews/W-Admin-AnnouncementDetail-light-en-390.png`
- `previews/W-Admin-AnnouncementDetail-light-en-1280.png`
- `previews/W-Admin-AnnouncementDetail-dark-vi-390.png`
- `previews/W-Admin-AnnouncementDetail-dark-vi-1280.png`
- `previews/W-Admin-AnnouncementDetail-dark-en-390.png`
- `previews/W-Admin-AnnouncementDetail-dark-en-1280.png`

#### 5. `W-Admin-RolesAnnouncement.dc.html` (T7 · ĐT 48)
- `previews/W-Admin-RolesAnnouncement-light-vi-390.png`
- `previews/W-Admin-RolesAnnouncement-light-vi-1280.png`
- `previews/W-Admin-RolesAnnouncement-light-en-390.png`
- `previews/W-Admin-RolesAnnouncement-light-en-1280.png`
- `previews/W-Admin-RolesAnnouncement-dark-vi-390.png`
- `previews/W-Admin-RolesAnnouncement-dark-vi-1280.png`
- `previews/W-Admin-RolesAnnouncement-dark-en-390.png`
- `previews/W-Admin-RolesAnnouncement-dark-en-1280.png`

#### 6. `W-Student-BellAnnouncement.dc.html` (T8 · ĐT 26, ĐT 30–32, D-13)
- `previews/W-Student-BellAnnouncement-light-vi-390.png`
- `previews/W-Student-BellAnnouncement-light-vi-1280.png`
- `previews/W-Student-BellAnnouncement-light-en-390.png`
- `previews/W-Student-BellAnnouncement-light-en-1280.png`
- `previews/W-Student-BellAnnouncement-dark-vi-390.png`
- `previews/W-Student-BellAnnouncement-dark-vi-1280.png`
- `previews/W-Student-BellAnnouncement-dark-en-390.png`
- `previews/W-Student-BellAnnouncement-dark-en-1280.png`

### App iOS & Android (4 màn × 4 ảnh = 16 ảnh)

#### 7. `A-PushPrime.dc.html` (T9, T10 · ĐT 14, §9)
- `previews/A-PushPrime-light-vi.png`
- `previews/A-PushPrime-light-en.png`
- `previews/A-PushPrime-dark-vi.png`
- `previews/A-PushPrime-dark-en.png`

#### 8. `A-NotificationDetail.dc.html` (T9, T10 · ĐT 26, ĐT 28, ĐT 31, ĐT 32)
- `previews/A-NotificationDetail-light-vi.png`
- `previews/A-NotificationDetail-light-en.png`
- `previews/A-NotificationDetail-dark-vi.png`
- `previews/A-NotificationDetail-dark-en.png`

#### 9. `A-NotificationsList.dc.html` (T9, T10 · ĐT 26, ĐT 27, ĐT 30, ĐT 31, D-13)
- `previews/A-NotificationsList-light-vi.png`
- `previews/A-NotificationsList-light-en.png`
- `previews/A-NotificationsList-dark-vi.png`
- `previews/A-NotificationsList-dark-en.png`

#### 10. `A-AccountNotifications.dc.html` (T9, T10 · R-3, ĐT 15, §9)
- `previews/A-AccountNotifications-light-vi.png`
- `previews/A-AccountNotifications-light-en.png`
- `previews/A-AccountNotifications-dark-vi.png`
- `previews/A-AccountNotifications-dark-en.png`
