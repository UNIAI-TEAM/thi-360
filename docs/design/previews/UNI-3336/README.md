# UNI-3336 · Thiết kế: nhóm hỗ trợ và phạm vi vận hành

Mock cho spec [`docs/specs/2026-12-14-pham-vi-van-hanh.md`](../../../specs/2026-12-14-pham-vi-van-hanh.md) (bản 0.5: bản 0.4 đã qua G1, cộng câu chữ giao diện và AC-23 theo D-7).

Bộ này chỉ có **bản sáng, tiếng Việt**, theo quyết định người dùng ngày 14/12/2026. Mỗi màn có một ảnh `*.png` và một file HTML tĩnh `*.html` cùng tên. HTML không có script, dùng chung `assets/app.css` và mở thẳng được bằng trình duyệt.

## Cách làm

Ảnh không vẽ tay. Mỗi màn là **component web-admin thật** (AppShell, menu, `UserDetailView`, `Incidents`, `UserRbacTab`, `UserHistoryTab`) chạy với dữ liệu giả. Phần mới ghép từ component có sẵn:

- `@thi360/ui`: `PageHeader`, `DetailHeader`, `Card`, `Table`/`ListCard`, `StatusChip`, `StatusFilterTabs`, `FormField`/`Input`, `Dialog`, `ConfirmDialog` (ô lý do), `ComboboxMenu`, `DropdownMenu`, `IconButton`, `Switch`, `Tooltip`;
- khuôn đã có: danh sách và chi tiết lớp học (`classes-list-view`, `class-detail-view`), hàng vai trò của `UserRbacTab`.

Không dùng `window.confirm`, không hiện UUID, không hiện mã `NH-` ở phần mới. Sandbox dựng ảnh chỉ dùng để chụp và không được commit.

Dữ liệu mẫu có năm nhóm. “Tiếp nhận chung” là nhóm tiếp nhận; “Chăm sóc khách hàng doanh nghiệp” đang tạm ngưng. Các tài khoản mẫu:

- người được gán: Nguyễn Minh Khoa (`khoa.nm`, vai trò Vận hành);
- tài khoản ngừng hoạt động: Lê Thị Hoa (`hoa.lt`);
- tài khoản đã xóa mềm: Đinh Văn Long (`long.dv`).

## Câu chữ: nhãn cũ → mới

Theo góp ý của người dùng ngày 14/12/2026: câu chữ phải tự nhiên, thân thiện, đúng cách phần mềm tiếng Việt vẫn nói. Không dùng “bớt”, “thôi thấy”, từ dịch máy hay giọng ra lệnh. Nút xác nhận nói đúng việc sẽ làm.

Nguyên tắc chung:

- Thao tác thành viên là **Thêm thành viên / Gỡ khỏi nhóm**, ở cả màn nhóm lẫn hồ sơ người dùng.
- Nhóm báo cáo dùng **Bật / Tắt**, khớp với công tắc trên màn.
- Trạng thái nhóm là **Đang hoạt động / Tạm ngưng**; thao tác là **Tạm ngưng nhóm / Mở lại nhóm** (người dùng chốt, D-8). Tiếng Anh: Active / Suspended, Suspend team / Reopen team. Trong bảng thành viên, trạng thái tài khoản là “Đang hoạt động” hoặc “Ngừng hoạt động”. Hồ sơ người dùng hiện dùng “Hoạt động” cho tài khoản đang hoạt động. Chip nhóm nằm cạnh tên nhóm, chip tài khoản nằm ở cột Tài khoản, nên hai trạng thái không lẫn nhau.
- Hệ quả viết theo dạng “sẽ xem được …” / “sẽ không còn xem được …”.
- Câu nhắc khi thiếu quyền chỉ ra quyền cần thêm, không chỉ nói “chưa được”.

Trong spec, “cấp/thu hồi” vẫn là thuật ngữ nghiệp vụ ở phần quy tắc, nhưng không xuất hiện làm nhãn trên giao diện.

| Chỗ hiện | Cũ | Mới |
|---|---|---|
| Trạng thái nhóm (chip, bộ lọc) | Đang dùng | Đang hoạt động |
| Trạng thái nhóm (chip, bộ lọc, chip ở hồ sơ) | Ngừng dùng | Tạm ngưng |
| Xác nhận tạm ngưng — tiêu đề | Ngừng dùng nhóm? | Tạm ngưng nhóm? |
| Xác nhận mở lại — tiêu đề | Dùng lại nhóm? | Mở lại nhóm? |
| Mô tả màn Nhóm hỗ trợ | Nhóm nhận phiếu và sự cố. Phiếu mới của học viên vào nhóm tiếp nhận. | Các nhóm xử lý phiếu hỗ trợ và sự cố. Phiếu mới của học viên sẽ vào nhóm tiếp nhận. |
| Mô tả mục menu | Nhóm nhận phiếu, nhóm tiếp nhận và thành viên. | Quản lý nhóm hỗ trợ, nhóm tiếp nhận và thành viên. |
| Ô tìm kiếm | Tên tiếng Việt hoặc tiếng Anh | Tìm theo tên nhóm (khớp cả tên tiếng Việt và tiếng Anh) |
| Cột Thành viên | Không có ai đang hoạt động · 2 đang hoạt động | Chưa có ai đang hoạt động · 2 người đang hoạt động |
| Menu thao tác dòng | Ngừng dùng | Tạm ngưng nhóm |
| Menu thao tác dòng | Dùng lại | Mở lại nhóm |
| Chú thích cuối bảng | Nhóm Ngừng dùng không nhận phiếu chuyển tới, sự cố hay thành viên mới; phiếu đang có trong nhóm vẫn xử lý được. | Nhóm đã tạm ngưng sẽ không nhận phiếu, sự cố hay thành viên mới; các phiếu đang có vẫn xử lý bình thường. |
| Lọc không ra kết quả | Không có nhóm khớp | Không tìm thấy nhóm nào |
| Lọc không ra kết quả | Thử tên khác, hoặc xóa bộ lọc để xem mọi nhóm. | Bạn có thể tìm tên khác hoặc xóa bộ lọc để xem tất cả nhóm. |
| Lỗi tải danh sách | Kiểm tra kết nối rồi thử lại. | Vui lòng kiểm tra kết nối mạng rồi thử lại. |
| Hộp thoại Thêm nhóm | Nhóm mới ở trạng thái Đang dùng. Thêm thành viên sau khi tạo. | Nhóm mới hoạt động ngay. Bạn có thể thêm thành viên sau khi tạo. |
| Hộp thoại Sửa tên nhóm | Đổi tên không đổi phiếu, thành viên hay lịch sử của nhóm. Nhật ký giữ tên cũ. | Đổi tên không ảnh hưởng tới phiếu, thành viên hay lịch sử của nhóm. Các dòng nhật ký cũ vẫn giữ tên trước đây. |
| Gợi ý ô tên | 1–80 ký tự, không trùng nhóm khác. | Tối đa 80 ký tự, không trùng tên nhóm khác. |
| Lỗi trùng tên | Tên này đã có nhóm khác dùng. Chọn tên khác. | Tên này đã được nhóm khác dùng. Vui lòng chọn tên khác. |
| Xác nhận tạm ngưng — mô tả | “{name}” sẽ không nhận phiếu chuyển tới, sự cố mới hay thành viên mới. Ai còn phạm vi nhóm và có quyền xử lý vẫn xử lý được các phiếu đang có trong nhóm. | Nhóm “{name}” sẽ không nhận thêm phiếu, sự cố hay thành viên mới. Thành viên có quyền xử lý phiếu vẫn xử lý tiếp được các phiếu đang có trong nhóm. |
| Xác nhận tạm ngưng — nút | Ngừng dùng | Tạm ngưng nhóm |
| Xác nhận mở lại — mô tả | “{name}” nhận lại phiếu chuyển tới, sự cố mới và thành viên mới. | Nhóm “{name}” sẽ nhận lại phiếu, sự cố và thành viên mới. |
| Xác nhận mở lại — nút | Dùng lại | Mở lại nhóm |
| Xác nhận đổi nhóm tiếp nhận — mô tả | Phiếu mới của học viên và phiếu xung đột câu hỏi sẽ vào “{name}” thay cho “{current}”. Phiếu đang có giữ nguyên nhóm. | Từ giờ, phiếu mới của học viên và phiếu xung đột câu hỏi sẽ vào nhóm “{name}” thay vì “{current}”. Các phiếu đang có vẫn ở nhóm cũ. |
| Gợi ý khi khóa tạm ngưng nhóm tiếp nhận | Đặt nhóm khác làm nhóm tiếp nhận trước khi ngừng dùng nhóm này. | Cần chọn nhóm tiếp nhận khác trước khi tạm ngưng nhóm này. |
| Xác nhận gỡ thành viên — tiêu đề | Bớt thành viên? | Gỡ khỏi nhóm? |
| Xác nhận gỡ thành viên — mô tả | {person} sẽ thôi thấy phiếu của nhóm “{name}” từ lần tải kế tiếp. Vai trò và quyền của người này giữ nguyên. | Từ lần tải dữ liệu tiếp theo, {person} sẽ không còn xem được phiếu của nhóm “{name}”, kể cả trên trang đang mở. Vai trò và quyền của người này không thay đổi. |
| Xác nhận gỡ thành viên — nút | Bớt khỏi nhóm | Gỡ khỏi nhóm |
| Xác nhận thêm thành viên — mô tả | {person} sẽ thấy phiếu của nhóm “{name}” từ lần tải kế tiếp, trong giới hạn quyền đang có. | {person} sẽ được thêm vào nhóm “{name}”. Người này xem được phiếu của nhóm khi có quyền Xem phiếu hỗ trợ. |
| Gợi ý ô lý do | 1–500 ký tự. Lý do được ghi vào nhật ký. | Tối đa 500 ký tự. Lý do sẽ được lưu vào nhật ký. |
| Liên kết quay lại | Về danh sách nhóm | Quay lại danh sách nhóm |
| Băng nhóm tạm ngưng | Nhóm đang Ngừng dùng: không nhận phiếu chuyển tới hay thành viên mới. Bạn vẫn bớt được thành viên. | Nhóm này đang tạm ngưng nên không nhận thêm phiếu hay thành viên mới. Bạn vẫn có thể gỡ thành viên khỏi nhóm. |
| Gợi ý nút Thêm thành viên bị khóa | Nhóm Ngừng dùng không nhận thành viên mới. | Nhóm đang tạm ngưng nên không thêm được thành viên. |
| Nút gỡ trên dòng (đọc màn hình) | Bớt {username} khỏi nhóm | Gỡ {username} khỏi nhóm |
| Nút gỡ trên dòng (gợi ý) | Bớt khỏi nhóm | Gỡ khỏi nhóm |
| Ghi chú dưới bảng thành viên | Thêm hoặc bớt ở đây là gán hoặc thu hồi nhóm trên hồ sơ người đó (tab Vai trò & quyền). | Thêm hoặc gỡ thành viên ở đây cũng cập nhật nhóm hỗ trợ trên hồ sơ của người đó (tab Vai trò & quyền). |
| Ghi chú chỉ xem (màn nhóm) | Bạn xem được thành viên. Để thêm hoặc bớt cần quyền Gán vai trò, quyền Xem phiếu hỗ trợ và chính nhóm này. | Bạn đang ở chế độ chỉ xem. Để thêm hoặc gỡ thành viên, bạn cần quyền Gán vai trò, quyền Xem phiếu hỗ trợ và được giao nhóm này. |
| Ô chọn người không có kết quả | Không có người phù hợp | Không tìm thấy người phù hợp |
| Nhóm chưa có thành viên | Thêm người để họ nhận phiếu của nhóm. | Bạn có thể thêm thành viên bằng nút Thêm thành viên. |
| Mô tả phần Phạm vi vận hành | Quyết định người này thấy phiếu của nhóm hỗ trợ nào và nhóm số liệu nào trong Báo cáo. Quyền chức năng nằm ở phần Vai trò và Quyền gán trực tiếp phía trên. | Chọn nhóm hỗ trợ và nhóm báo cáo mà người này được xem. Người này làm được gì vẫn do vai trò và quyền ở phía trên quyết định. |
| Chưa có nhóm hỗ trợ | Chưa được gán nhóm hỗ trợ nào. | Người này chưa thuộc nhóm hỗ trợ nào. |
| Nút gỡ nhóm (đọc màn hình) | Thu hồi nhóm {name} | Gỡ khỏi nhóm {name} |
| Nút gỡ nhóm (gợi ý) | Thu hồi | Gỡ khỏi nhóm |
| Gợi ý nhóm báo cáo Hỗ trợ | Yêu cầu đã nhận, đã xử lý | Số phiếu đã nhận và đã xử lý |
| Gợi ý nhóm báo cáo Giao dịch | Đơn hàng, tiền và lần cấp lượt | Đơn hàng, doanh thu và lượt đã cấp |
| Ghi chú thiếu quyền Xem phiếu hỗ trợ | Chưa xem được phiếu của nhóm cho tới khi có quyền Xem phiếu hỗ trợ. | Cần thêm quyền Xem phiếu hỗ trợ thì mới xem được phiếu của các nhóm này. |
| Ghi chú thiếu quyền Xử lý phiếu hỗ trợ | Chỉ xem, chưa xử lý được phiếu. | Hiện chỉ xem được phiếu. Cần thêm quyền Xử lý phiếu hỗ trợ để xử lý. |
| Ghi chú thiếu quyền Xem báo cáo | Chưa xem được báo cáo. | Cần thêm quyền Xem báo cáo thì mới xem được các nhóm này. |
| Ghi chú nhóm báo cáo Hỗ trợ | Kèm nhóm báo cáo Hỗ trợ: Báo cáo hiện số tổng hỗ trợ của các nhóm này. | Vì có nhóm báo cáo Hỗ trợ, trang Báo cáo sẽ hiện số liệu tổng của các nhóm hỗ trợ này. |
| Tài khoản ngừng hoạt động | Tài khoản đang ngừng hoạt động: chỉ thu hồi được, không cấp mới. | Tài khoản này đang ngừng hoạt động. Bạn chỉ có thể gỡ người này khỏi nhóm hỗ trợ hoặc tắt nhóm báo cáo. |
| Tài khoản đã xóa | Tài khoản đã xóa: chỉ thu hồi được, không cấp mới. | Tài khoản này đã bị xóa. Bạn chỉ có thể gỡ người này khỏi nhóm hỗ trợ hoặc tắt nhóm báo cáo. |
| Gợi ý nút Thêm nhóm bị khóa | Tài khoản ngừng hoạt động không nhận nhóm hỗ trợ hay nhóm báo cáo mới. | Chỉ có thể thêm nhóm cho tài khoản đang hoạt động. |
| Ghi chú chỉ xem (hồ sơ) | Bạn chỉ xem được. Để gán hoặc thu hồi cần quyền Gán vai trò, kèm quyền Xem phiếu hỗ trợ hoặc Xem báo cáo, và nhóm đó phải nằm trong phạm vi của bạn. | Bạn đang ở chế độ chỉ xem. Để thay đổi, bạn cần quyền Gán vai trò, kèm quyền Xem phiếu hỗ trợ hoặc Xem báo cáo, và nhóm đó phải thuộc phạm vi của bạn. |
| Ô chọn nhóm không còn nhóm | Không còn nhóm nào bạn gán được | Không còn nhóm nào để thêm |
| Xác nhận thêm nhóm hỗ trợ — tiêu đề | Gán nhóm hỗ trợ? | Thêm vào nhóm hỗ trợ? |
| Xác nhận thêm nhóm hỗ trợ — mô tả | {person} sẽ thấy phiếu của nhóm “{name}” từ lần tải kế tiếp. | {person} sẽ được thêm vào nhóm “{name}”. Người này xem được phiếu của nhóm khi có quyền Xem phiếu hỗ trợ. |
| Xác nhận thêm nhóm hỗ trợ — nút | Gán nhóm | Thêm vào nhóm |
| Xác nhận gỡ nhóm hỗ trợ — tiêu đề | Thu hồi nhóm hỗ trợ? | Gỡ khỏi nhóm hỗ trợ? |
| Xác nhận gỡ nhóm hỗ trợ — mô tả | {person} sẽ thôi thấy phiếu của nhóm “{name}” từ lần tải kế tiếp, kể cả trang đang mở. | Từ lần tải dữ liệu tiếp theo, {person} sẽ không còn xem được phiếu của nhóm “{name}”, kể cả trên trang đang mở. Vai trò và quyền của người này không thay đổi. |
| Xác nhận gỡ nhóm hỗ trợ — nút | Thu hồi | Gỡ khỏi nhóm |
| Xác nhận bật nhóm báo cáo — tiêu đề | Gán nhóm báo cáo? | Bật nhóm báo cáo? |
| Xác nhận bật nhóm báo cáo — mô tả | {person} sẽ thấy nhóm số liệu “{name}” trong Báo cáo. | {person} xem được số liệu “{name}” trong Báo cáo khi có quyền Xem báo cáo. |
| Xác nhận bật nhóm báo cáo — nút | Gán nhóm | Bật |
| Xác nhận tắt nhóm báo cáo — tiêu đề | Thu hồi nhóm báo cáo? | Tắt nhóm báo cáo? |
| Xác nhận tắt nhóm báo cáo — mô tả | {person} sẽ thôi thấy nhóm số liệu “{name}” trong Báo cáo. Tệp xuất đang chờ bị khóa. | {person} sẽ không còn xem được số liệu “{name}” hoặc tải tệp xuất của nhóm này, kể cả tệp đã tạo và tệp đang xử lý. |
| Xác nhận tắt nhóm báo cáo — nút | Thu hồi | Tắt |
| Lỗi nhóm vừa bị tạm ngưng | Nhóm này vừa bị ngừng dùng nên không gán được. Danh sách nhóm đã được tải lại. | Nhóm này vừa bị tạm ngưng nên không thêm được. Danh sách nhóm đã được cập nhật. |
| Lịch sử | Gán nhóm hỗ trợ | Thêm vào nhóm hỗ trợ |
| Lịch sử | Thu hồi nhóm hỗ trợ | Gỡ khỏi nhóm hỗ trợ |
| Lịch sử | Gán nhóm báo cáo | Bật nhóm báo cáo |
| Lịch sử | Thu hồi nhóm báo cáo | Tắt nhóm báo cáo |

## Danh sách màn

Nhãn **Trước/Sau** đánh dấu màn đang có. Ảnh Trước là giao diện hiện hành (develop); ảnh Sau chỉ thêm phần mới, theo nguyên tắc “thêm là chỉ thêm”.

### 1. Danh sách nhóm hỗ trợ — `/support/groups` (mới)

| File | Nội dung | Spec |
|---|---|---|
| `01-danh-sach-nhom` | Mỗi dòng có:<br>- tên theo ngôn ngữ đang dùng, tên ngôn ngữ kia ở dòng phụ;<br>- chip Đang hoạt động/Tạm ngưng;<br>- nhãn “Nhóm tiếp nhận” cạnh tên;<br>- số thành viên **đang hoạt động** (tài khoản ngừng hoạt động không tính).<br>Bộ lọc trạng thái có số đếm; ô tìm khớp cả tên vi lẫn en. Mục menu “Nhóm hỗ trợ” nằm trong Vận hành và sáng đúng mục | R-1, R-3, R-4, AC-1, AC-10 |
| `01-danh-sach-nhom-dang-tai` | Đang tải: bảng hiện dòng khung xám, bộ lọc chưa có số đếm | R-3 (bốn trạng thái) |
| `01-danh-sach-nhom-thao-tac` | Menu “…” của một dòng có Đặt làm nhóm tiếp nhận và Tạm ngưng nhóm (hoặc Mở lại nhóm). Ở dòng nhóm tiếp nhận, cả hai mục bị khóa (ảnh không chụp dòng này). Nút bút chì là Sửa tên | R-2, R-3, AC-9 |
| `01-danh-sach-nhom-rong` | Không có nhóm nào khớp từ khóa, kèm nút Xóa bộ lọc. Danh sách không bao giờ rỗng hẳn vì luôn có nhóm tiếp nhận (R-2) | R-3 (bốn trạng thái) |
| `01-danh-sach-nhom-loi` | Lỗi tải, kèm nút Thử lại. Bộ lọc và dòng tổng không hiện số, vì chưa biết số nhóm | R-3 (bốn trạng thái) |
| `01-danh-sach-nhom-360px` | Khung 360 px: bảng chuyển thành thẻ | R-3 |
| `01-chi-co-quyen-quan-ly` | Người chỉ có `SUPPORT.MANAGE` (cộng `USER.VIEW`): menu có “Nhóm hỗ trợ”, không có mục hàng chờ “Hỗ trợ” | R-3, AC-10 |

### 2. Thêm/sửa nhóm (mới)

| File | Nội dung | Spec |
|---|---|---|
| `02-them-nhom` | Hộp thoại có hai ô bắt buộc là tên tiếng Việt và tên tiếng Anh, tối đa 80 ký tự | R-1, AC-1 |
| `02-them-nhom-trung-ten` | Lỗi 409 `SUPPORT_GROUP_NAME_TAKEN` hiện ngay dưới ô tên bằng câu thân thiện | AC-2 |
| `02-sua-ten-nhom` | Sửa tên. Lời dẫn nói đổi tên không ảnh hưởng tới phiếu, thành viên hay lịch sử, và nhật ký cũ giữ tên trước đây | R-1, R-12, AC-35 |

### 3. Chi tiết nhóm và thành viên — `/support/groups/{id}` (mới)

| File | Nội dung | Spec |
|---|---|---|
| `03-chi-tiet-nhom` | Đầu trang có:<br>- tên, chip trạng thái, tên tiếng Anh;<br>- tổng số thành viên và số đang hoạt động;<br>- các nút Sửa tên / Đặt làm nhóm tiếp nhận / Tạm ngưng nhóm.<br>Bảng thành viên có họ tên (liên kết tới hồ sơ), tên đăng nhập, email đã che, trạng thái tài khoản và nút “Gỡ khỏi nhóm”. Breadcrumb kết thúc bằng tên nhóm | R-3, R-11 |
| `03-chon-nguoi-them` | “Thêm thành viên” mở ô chọn người có tìm kiếm, đang lọc theo “b”. Ô tìm theo tên, tên đăng nhập và email đã che. Ô chọn chỉ chào người dùng APP đang hoạt động và chưa ở trong nhóm, không chào chính người gán hay platform admin. Nút này chỉ hiện khi người gán thỏa R-6 với nhóm, tức có `USER.ASSIGN`, `SUPPORT.VIEW` và (`SUPPORT.MANAGE` hoặc chính nhóm này); platform admin luôn thấy | R-6, R-9, R-11, AC-39 |
| `03-nhom-tam-ngung` | Nhóm đã tạm ngưng có:<br>- dải thông báo;<br>- nút Thêm thành viên bị khóa, kèm tooltip;<br>- nút “Gỡ khỏi nhóm” vẫn dùng được;<br>- nút Mở lại nhóm | R-4, AC-12, AC-38 |
| `03-nhom-tiep-nhan` | Nhóm tiếp nhận: không có nút Đặt làm nhóm tiếp nhận; Tạm ngưng nhóm bị khóa, kèm tooltip “Cần chọn nhóm tiếp nhận khác trước…” | R-2, AC-9 |
| `03-chi-xem-thanh-vien` | Người có `SUPPORT.MANAGE` nhưng không có `USER.ASSIGN`: xem được thành viên, không có nút thêm/gỡ, chân bảng nói rõ quyền còn thiếu | AC-10, AC-33 |
| `03-nhom-chua-co-thanh-vien` | Nhóm chưa có ai | R-3 |
| `03-chi-tiet-nhom-360px` | Khung 360 px | R-3 |

### 4. ConfirmDialog có ô lý do (mới)

| File | Nội dung | Spec |
|---|---|---|
| `04-xac-nhan-tam-ngung` | Tạm ngưng nhóm: nêu hệ quả và cho biết thành viên có quyền xử lý vẫn xử lý tiếp được phiếu đang có. Lý do không bắt buộc. Nút xác nhận là “Tạm ngưng nhóm” | R-3, R-4, R-12 |
| `04-xac-nhan-mo-lai` | Mở lại nhóm. Nút xác nhận là “Mở lại nhóm” | R-4 |
| `04-xac-nhan-doi-nhom-tiep-nhan` | Đổi nhóm tiếp nhận: nêu nhóm mới và nhóm cũ; phiếu đang có vẫn ở nhóm cũ. Lý do không bắt buộc | R-2, AC-7 |
| `04-xac-nhan-them-thanh-vien` | Thêm người vào nhóm. Lý do bắt buộc | R-6 (quy tắc chung), R-11, AC-32, AC-38 |
| `04-xac-nhan-go-khoi-nhom` | Gỡ khỏi nhóm. Lý do bắt buộc. Nút xác nhận là “Gỡ khỏi nhóm” | R-6, R-11, AC-32, AC-38 |
| `04-ly-do-trong` | Theo D-7 và `DESIGN.md` dòng 314, nút xác nhận **luôn bấm được**. Bấm khi chưa nhập lý do thì:<br>- ô lý do báo lỗi ngay tại chỗ, kèm câu “Vui lòng nhập lý do.”;<br>- hộp thoại vẫn mở và không gửi gì.<br>Lý do quá 500 ký tự cũng báo lỗi tại ô như vậy. Đây là hành vi hiện có của `ConfirmDialog` | R-6 (quy tắc chung), AC-23 |

### 5. Phần “Phạm vi vận hành” ở tab Vai trò & quyền (màn đang có, chỉ thêm)

| File | Nội dung | Spec |
|---|---|---|
| `05-vai-tro-quyen-truoc` | **Trước**: tab hiện hành | — |
| `05-vai-tro-quyen-sau` | **Sau**: giữ nguyên mọi phần cũ, thêm thẻ “Phạm vi vận hành” ở cuối.<br>- Bên trái là Nhóm hỗ trợ: danh sách nhóm, chip “Nhóm tiếp nhận” hoặc “Tạm ngưng”, nút “Gỡ khỏi nhóm”, nút “Thêm nhóm”.<br>- Bên phải là Nhóm báo cáo: bốn nhóm, mỗi nhóm một công tắc Có/Không.<br>Có ghi chú tác dụng khi người này có nhóm báo cáo Hỗ trợ | R-7, R-9, AC-19, AC-21 |
| `05-chon-nhom-de-them` | “Thêm nhóm” mở ô chọn có tìm kiếm. Ô chỉ chào nhóm thỏa cả ba điều kiện:<br>- nhóm Đang hoạt động;<br>- nằm trong phạm vi của chính người gán (chỉ cấp nhóm mình có, R-6);<br>- người này chưa có.<br>Platform admin được chào mọi nhóm Đang hoạt động (R-10) | R-4, R-6, R-7, R-10, AC-12, AC-17 |
| `05-xac-nhan-them-nhom` | Thêm vào nhóm hỗ trợ. Lý do bắt buộc | R-6, AC-19 |
| `05-xac-nhan-them-nhom-loi` | Máy chủ trả 409 `SUPPORT_GROUP_INACTIVE` vì nhóm vừa bị tạm ngưng. Lỗi hiện ngay trong hộp thoại | AC-13 |
| `05-xac-nhan-go-nhom` | Gỡ khỏi nhóm hỗ trợ | AC-20 |
| `05-xac-nhan-nhom-bao-cao` | Bật nhóm báo cáo “Giao dịch và cấp lượt” | AC-21 |
| `05-tai-khoan-ngung-hoat-dong` | Tài khoản F (ngừng hoạt động) có:<br>- dải thông báo;<br>- “Thêm nhóm” và các công tắc đang tắt bị khóa;<br>- gỡ nhóm và tắt nhóm báo cáo vẫn dùng được | R-6, R-7, AC-24 (nhánh ngừng hoạt động) |
| `05-tai-khoan-da-xoa-truoc` | **Trước**: hồ sơ tài khoản đã xóa mềm chỉ có phần tóm tắt vai trò, không mount `UserRbacTab` | — |
| `05-tai-khoan-da-xoa-sau` | **Sau**: tài khoản G (đã xóa mềm). Thẻ “Phạm vi vận hành” vẫn hiện dưới phần tóm tắt, kèm dải thông báo. Gỡ nhóm và tắt nhóm báo cáo được, không thêm được nhóm mới. Thẻ bỏ lời dẫn và ghi chú tác dụng, vì tài khoản không còn dùng được | R-7, AC-24 (nhánh xóa mềm) |
| `05-khong-du-quyen` | Người chỉ có `USER.VIEW` (+ `AUDIT.VIEW`):<br>- thấy tên nhóm, không có nút thêm/gỡ;<br>- công tắc thay bằng chip Có/Không;<br>- dải nói rõ quyền cần có | R-9, AC-17, AC-29 |
| `05-ghi-chu-tac-dung` | Người được gán thiếu `SUPPORT.MODIFY` và `REPORT.VIEW`. Bảng Quyền hiệu lực khớp với điều đó, và phần phạm vi có ghi chú chỉ ra quyền cần thêm. Vẫn cho thêm nhóm | R-7 (A-5) |

### 6. Dòng sự kiện ở tab Lịch sử (màn đang có, chỉ thêm)

| File | Nội dung | Spec |
|---|---|---|
| `06-lich-su-truoc` | **Trước**: tab hiện hành | — |
| `06-lich-su-sau` | **Sau**: thêm các dòng “Thêm vào nhóm hỗ trợ”, “Gỡ khỏi nhóm hỗ trợ”, “Bật nhóm báo cáo”.<br>- Tên nhóm (tên lúc ghi) ở dòng phụ dưới hành động.<br>- Người thực hiện và lý do ở các cột sẵn có.<br>- Không có UUID | R-12, AC-34 |

### 7. Tên nhóm thay mã `NH-` (màn đang có, chỉ đổi nhãn)

Màn Sự cố đại diện cho mọi chỗ ở R-5: cột “Nhóm xử lý” và ô chọn nhóm khi tạo sự cố. Ảnh Trước/Sau ở đây cũng cho thấy mục menu mới “Nhóm hỗ trợ” trong Vận hành.

| File | Nội dung | Spec |
|---|---|---|
| `07-su-co-truoc` | **Trước**: cột nhóm hiện “Nhóm hỗ trợ NH-3F2A1C”, “Nhóm tiếp nhận mặc định” | — |
| `07-su-co-sau` | **Sau**: cột hiện “Hỗ trợ thanh toán”, “Tiếp nhận chung”… | R-5, AC-15 |
| `07-tao-su-co-chon-nhom-truoc` | **Trước**: ô chọn nhóm khi tạo sự cố hiện mã, không có ô tìm | — |
| `07-tao-su-co-chon-nhom-sau` | **Sau**: ô chọn hiện tên nhóm và chỉ chào nhóm Đang hoạt động. Ô luôn có tìm kiếm; ảnh chụp lúc gõ “thanh” chỉ còn “Hỗ trợ thanh toán” | R-4, R-5, R-9 |

## Đã chốt, plan không chọn lại

1. **Ô chọn có tìm kiếm là bắt buộc**, theo R-5 và R-9. Áp cho mọi ô chọn nhóm (chuyển phiếu, tạo sự cố, thêm nhóm ở hồ sơ) và cho ô chọn người ở màn nhóm, dù danh sách dài hay ngắn.
2. **Ô tìm trong danh sách nhóm và mọi ô chọn nhóm khớp cả tên vi lẫn tên en** (R-5).
3. **Nút xác nhận của `ConfirmDialog` luôn bấm được.** Lỗi lý do hiện tại ô lý do (D-7, AC-23).
4. **Lý do của thao tác trên nhóm** (tạm ngưng, mở lại, đặt tiếp nhận) không bắt buộc, theo R-12: lý do chỉ bắt buộc khi cấp/thu hồi. Ô lý do vẫn hiện, và lý do vẫn được ghi vào audit.

## Plan chọn cách làm

1. **Ô chọn người tìm ở máy chủ.** Mock dùng `ComboboxMenu`, vốn chỉ lọc tại chỗ. Plan chọn một trong hai cách, không viết picker mới:
   - tái dùng `features/grading/components/async-search-picker.tsx` (đã tìm theo máy chủ, có debounce);
   - thêm chế độ tìm theo máy chủ vào `ComboboxMenu`.
2. **Ô chọn nhóm ở màn Sự cố** hiện là `Select`, chỉ tự chuyển sang `Combobox` có tìm kiếm khi danh sách dài. Plan chọn cách bật tìm kiếm luôn, ví dụ truyền `searchable` hoặc dùng `Combobox` trực tiếp.

## Ghi chú hiện trạng, ngoài phạm vi thiết kế

- Ở bảng “Quyền hiệu lực”, tên quyền `SUPPORT.*`, `REPORT.*`, `ATTEMPT.*` lấy thẳng từ máy chủ, vì `KNOWN_PERMISSION_CODES` trong `features/rbac/messages.ts` chưa có các mã này. Giao diện tiếng Anh vì vậy hiện tên tiếng Việt. Khi thêm `SUPPORT.MANAGE` (R-8), nên thêm luôn các mã này cùng bản dịch.
- Thuật ngữ tiếng Anh hiện có của web-admin là “support team”, không phải “support group”. Bản en sau này nên dùng cùng thuật ngữ.
- Ở `04-ly-do-trong`, một dòng mờ hiện sát dưới hàng nút. Dòng này do thanh nút dính đáy của `ConfirmDialog` hiện hành gây ra và đã có từ vòng 1, không thuộc thiết kế này.
