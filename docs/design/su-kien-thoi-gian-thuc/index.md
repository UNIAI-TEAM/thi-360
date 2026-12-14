# Thiết kế trạng thái từ chối tại chỗ — Sự kiện thời gian thực (SSE · UNI-3309)

> Đợt: `UNI-3292` (Task D · `UNI-3309`) · Đặc tả: `docs/specs/2026-12-13-su-kien-thoi-gian-thuc.md` bản 9 (ĐT 20, ĐT 22) · Plan: `docs/plans/2026-12-13-su-kien-thoi-gian-thuc.md` bản 7.1 (§D, QC-2, P-11, T8, T9).

## Nguyên tắc chung

- **Không có chỉ báo trạng thái kênh** (ĐT 22, P-11): cả web quản trị và web học viên không hiển thị biểu tượng, chấm trạng thái, nhãn kết nối hay thông báo lỗi của kênh SSE trên thanh đầu trang, thanh bên hoặc trong màn nội dung.
- **Tái sử dụng khuôn sẵn có, không tạo thành phần mới:** dùng lại phần trình bày của `ForbiddenView` (`apps/web-admin/src/features/session/forbidden-view.tsx`) và `StudentForbiddenView` (`apps/web-student/src/features/session/forbidden-view.tsx`) dựa trên `StatusPage` (`embedded`) và các thành phần sẵn có của `packages/ui` (`Card`, `DetailHeader`, `NavTabs`, `StatusChip`, `Chip`, `Button`), token phối màu mặc định `ocean-balanced` (sáng/tối) và font `Be Vietnam Pro` (`tabular-nums` cho mã/số) theo `DESIGN.md`.
- **Không kéo hành vi đổi tài khoản vào 403/404 tài nguyên tại chỗ:** lỗi từ chối riêng tài nguyên không chuyển sang `/forbidden`, không gọi refresh phiên, không xóa phiên hiện tại và **không** có nút "Đăng nhập bằng tài khoản khác".
- **Không lộ dữ liệu tài nguyên bị từ chối (QC-2, ĐT 20):** khi một nguồn GET hoặc nhóm cổng bị từ chối (403, 404 che phạm vi, 400 cursor), toàn bộ thân, mã phiếu, tên bài thi, nhãn hành động trên breadcrumb, số đếm, tuổi hàng, quyền sửa (`editable`) và liên kết thuộc nguồn/cổng đó bị ẩn ngay cho đến khi chính nguồn GET mới sau thời điểm từ chối trả 2xx. Các nguồn còn quyền trên cùng màn (ví dụ phần chấm tự luận trên dashboard khi mất `ORDER_VIEW`, hoặc nội dung phiếu khi chỉ `/history` 404) vẫn hiển thị bình thường.
- **Dữ liệu giả:** mọi mã và tên tài khoản trong mock đều là dữ liệu mẫu (`HT-0001`, `ops.linh`, `minh.an`), không dùng UUID hay dữ liệu thật.

## Bảng ánh xạ mock → ảnh → task → ĐT

| Mock | Task triển khai | Đặc tả (ĐT) & Quy tắc | Các trạng thái thể hiện | Ảnh xem trước (16 ảnh) |
| --- | --- | --- | --- | --- |
| [W-Admin-InlineDenied.dc.html](W-Admin-InlineDenied.dc.html) | T9 (`apps/web-admin`) | ĐT 20, ĐT 22, QC-2, P-11 | 1. Chi tiết phiếu — cổng "xem phiếu" bị từ chối (403/404: ẩn thân, mã, breadcrumb leaf, thao tác).<br>2. Chi tiết phiếu — chỉ `/history` 404 (phiếu `HT-0001` chỉ đọc, ẩn thao tác sửa `editable`, khối lịch sử ẩn tại chỗ).<br>3. Danh sách hàng phiếu và sự cố bị 403 (giữ khung và `SupportNavTabs`, ẩn bảng và bộ đếm).<br>4. Bảng điều khiển mất `ORDER_VIEW` (phần đơn ẩn tại chỗ, phần chấm tự luận vẫn hoạt động).<br>5. Chi tiết nhật ký bị 404 (ẩn nhãn hành động trên breadcrumb và toàn bộ chi tiết).<br>6. Danh sách hỗ trợ sau 400 cursor lỗi lần hai (giữ bộ lọc, bỏ cursor, dừng tự lặp, ẩn trang cũ). | `previews/W-Admin-InlineDenied-light-vi-390.png`<br>`previews/W-Admin-InlineDenied-light-vi-1280.png`<br>`previews/W-Admin-InlineDenied-light-en-390.png`<br>`previews/W-Admin-InlineDenied-light-en-1280.png`<br>`previews/W-Admin-InlineDenied-dark-vi-390.png`<br>`previews/W-Admin-InlineDenied-dark-vi-1280.png`<br>`previews/W-Admin-InlineDenied-dark-en-390.png`<br>`previews/W-Admin-InlineDenied-dark-en-1280.png` |
| [W-Student-InlineDenied.dc.html](W-Student-InlineDenied.dc.html) | T8 (`apps/web-student`) | ĐT 20, ĐT 22, QC-2, P-11 | 1. Luồng hỗ trợ — cổng xem phiếu bị từ chối tại chỗ (403/404: giữ thanh đầu trang phiên đang đăng nhập, ẩn mã, tiêu đề, trao đổi và khung gửi).<br>2. Luồng hỗ trợ — riêng nguồn `/messages` bị từ chối (giữ đầu phiếu `HT-0001`, ẩn danh sách tin nhắn và khung gửi bổ sung).<br>3. Kết quả lượt thi — bị 403 tài nguyên và 404 tại chỗ (giữ thanh đầu trang và lối về Lịch sử luyện thi, ẩn điểm số, tên bài thi và nút xem lại/phúc khảo). | `previews/W-Student-InlineDenied-light-vi-390.png`<br>`previews/W-Student-InlineDenied-light-vi-1280.png`<br>`previews/W-Student-InlineDenied-light-en-390.png`<br>`previews/W-Student-InlineDenied-light-en-1280.png`<br>`previews/W-Student-InlineDenied-dark-vi-390.png`<br>`previews/W-Student-InlineDenied-dark-vi-1280.png`<br>`previews/W-Student-InlineDenied-dark-en-390.png`<br>`previews/W-Student-InlineDenied-dark-en-1280.png` |

## Ghi chú triển khai cho T8 và T9

- **Web quản trị (T9):**
  - Màn chi tiết phiếu (`apps/web-admin/src/features/support/detail.tsx`): khi cổng `ticket-view` bị từ chối, truyền `null` cho `useSetBreadcrumbLeaf` để xóa mã phiếu khỏi breadcrumb và dựng `StatusPage embedded` (bỏ nút đổi tài khoản). Khi chỉ `/history` bị từ chối (`ticket-edit`), đặt `editable = false`, hiển thị chip `Chỉ đọc`, ẩn các thao tác sửa và dựng khối từ chối gọn trong thẻ `Lịch sử xử lý`.
  - Màn danh sách hỗ trợ và sự cố (`queue.tsx`, `incidents.tsx`): giữ nguyên `PageHeader` và `SupportNavTabs`; khi 403 hiển thị khối từ chối tại chỗ thay cho bảng/bộ đếm; khi lỗi lần hai sau 400 cursor giữ thanh lọc, xóa cursor, hiển thị khối lỗi phân trang kèm nút `Tải lại trang đầu` và `Xóa bộ lọc`.
  - Màn dashboard (`operations-queue.tsx`): khi nguồn đơn hàng (`dash-orders`) bị 403, ẩn mọi dòng và số liệu đơn hàng, giữ nguyên dòng chấm tự luận (`dash-grading`) và hiển thị khối thông báo gọn thay phần đơn hàng.
  - Màn chi tiết nhật ký (`apps/web-admin/src/features/audit/detail.tsx`): khi 404/403, truyền `null` cho `useSetBreadcrumbLeaf` và dựng `StatusPage embedded` trung tính kèm lối về `Danh sách nhật ký`.
- **Web học viên (T8):**
  - Luồng hỗ trợ (`apps/web-student/src/features/support/thread.tsx`, `workspace.tsx`): 403/404 tài nguyên không đổi workspace sang `expired`; giữ header tài khoản, ẩn toàn bộ nội dung/mã/khung gửi khi cổng xem phiếu bị từ chối, hoặc ẩn riêng khung tin nhắn và khung gửi bổ sung khi chỉ `/messages` chưa 2xx.
  - Kết quả lượt thi (`apps/web-student/src/features/attempt-result/result-view.tsx`): 403 tài nguyên dùng `StatusPage embedded` với icon `Lock` (không nút đổi tài khoản); 404 giữ `StatusPage embedded` với icon `SearchX` và khóa `result.notFound.*` hiện có; cả hai ẩn toàn bộ điểm và bài thi cũ khỏi hiển thị.

## Xem trực tiếp tệp mock

Mở trực tiếp hai tệp `.dc.html` bằng trình duyệt. Có thể truyền tham số query `?theme=light|dark&lang=vi|en` (thêm `&capture=1` để ẩn thanh chuyển đổi khi chụp ảnh).
