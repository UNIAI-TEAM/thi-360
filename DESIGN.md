# DESIGN — Thi360

> Cập nhật: 2026-12-10 (đã cập nhật hết đợt 3 · QA UNI-2744, đợt port cổng thi lên app học viên · UNI-2820 / DOC-1 UNI-2872, và lô 2 AI cho học viên · UNI-3087 / T17 UNI-3137) · Tham khảo phong cách: https://hsavnu.edu.vn (đã xem trang chủ, Thi thử, Khóa học, chi tiết khóa học, Tin tức, Đăng nhập). Số liệu dưới đây đo trực tiếp từ các trang đó.
>
> Chỉ tham khảo **phong cách**. Không dùng logo, tên, ảnh hay nội dung của HSA Education. Hai web dùng logo thi360.vn (09/12) ở `packages/ui/src/components/brand-logo.tsx`: `BrandLogo` là hình dấu (vòng xanh `#058AFC`, dấu tích cam `#FB7409`), `BrandWordmark` là logo chữ ngang 1946×490 vẽ thẳng bằng SVG, chữ "thi" màu `#071940` ở chế độ sáng và trắng ở chế độ tối (không lót nền); nền luôn tối như footer cổng học viên dùng `tone="onDark"` (chữ "thi" luôn trắng, không lót nền trắng, UNI-3160). Tài sản tĩnh của mỗi web: `public/logo.svg`, `public/logo.png` (700×700, nền trong suốt), favicon `src/app/icon.svg`, `src/app/apple-icon.png` (700×700, nền trắng); quy tắc logo và biểu tượng riêng của hai app native xem mục 11.

## 1. Phong cách

Sáng, sạch, thân thiện với học sinh. Nền trắng và xám rất nhạt, một màu xanh lá đậm làm chủ đạo, cam dùng tiết kiệm cho hành động "vào thi". Bo góc lớn, viền mảnh, bóng đổ nhẹ. Chữ Be Vietnam Pro, tiêu đề đậm.

- **Web học viên:** thoáng, có vùng hero nền xanh, thẻ bài thi có ảnh, nút lớn.
- **Web admin:** cùng token nhưng **dày hơn**: không có hero, bảng là thành phần chính, chiều cao điều khiển 36–40px, ít bóng đổ.

## 2. Màu sắc

### 2.1 Màu chủ đạo

Màu chủ đạo và màu nhấn đổi theo bộ phối màu đang áp dụng (mục 9; 18 bộ, mặc định **Biển Bắc Âu & Gỗ lũa** `ocean-balanced`). Giá trị dưới đây là của bộ mặc định; bảng đầy đủ 18 bộ và cách suy ra từng token ở mục 9.1.

| Token | Hex sáng (tối) | Dùng cho |
|---|---|---|
| `primary-50` | `#EAF5FF` (`#00293C`) | Nền mục đang chọn, nền chip, nền tab đang chọn |
| `primary-100` | `#CDE9FF` (`#00344C`) | Nền nút phụ màu chính, nền hero sáng |
| `primary-200` | `#A7D5F5` (`#00405B`) | Viền nút viền màu chính |
| `primary-500` | `#527F9C` | Điểm nhấn trong gradient |
| `primary-600` | `#386682` (`#6E9BB9`) | Viền thẻ/chip/ô đang chọn, thanh dọc, viền focus, chấm màu, đường và thanh số liệu của biểu đồ dashboard quản trị (đạt 3:1 với trắng). Không dùng màu ngoài bảng này (vd. tím) cho biểu đồ. Không dùng làm chữ hay nền nút có chữ |
| `primary-700` | `#1F506B` (`#8CB9D8`) | Chữ màu chính dưới 14px trên nền trắng |
| `primary-800` | `#003B55` (`#8CB9D8`) | Đầu tối của gradient, chữ trên nền màu chính nhạt |
| `primary-900` | `#00293C` (`#A7D5F5`) | Tiêu đề lớn trên nền sáng |
| `primary-text` | `#1F506B` (`#8CB9D8`) | **Chữ màu chính**: liên kết, tab/mục nav/trang đang chọn, nút nhạt, icon trên nền `primary-50/100/200`. Sáng: 7,86:1 trên `primary-50`, 6,90:1 trên `primary-100`, 7,75:1 trên `subtle`. Tối: 6,30:1 trên `primary-100` đến 8,86:1 trên nền trang |
| `primary-fill` | `#1F506B` (`#8CB9D8`) | **Nền hành động chính**: nút chính, chip lọc đang chọn, ô logo, checkbox/switch bật. Sáng: chữ trắng 8,68:1. Tối: nền sáng chữ tối 8,58:1 |
| `primary-fill-hover` | `#003B55` (`#A7D5F5`) | Nút chính khi hover: sáng thì đậm thêm một bậc, tối thì sáng thêm một bậc |
| `primary-fill-active` | `#00293C` (`#CDE9FF`) | Nút chính khi bấm: thêm một bậc nữa theo cùng chiều |
| `on-primary` | `#FFFFFF` (`#11181C`) | Chữ và icon trên `primary-fill` (nút chính, chip lọc đang chọn, ô logo, dấu tích, nút tròn của switch đang bật) |
| `on-danger` | `#FFFFFF` | Chữ trên nút nguy hiểm `danger-solid`, ở cả hai chế độ |
| `switch-thumb` | `#FFFFFF` | Nút tròn của switch khi tắt, ở cả hai chế độ |
| `image-plate` | `#FFFFFF` | Nền sau ảnh nằm giữa dòng chữ của nội dung câu (ảnh công thức nét đen, nền trong suốt) ở chế độ tối; hình trong `figure` không có nền này (UNI-3065) |

### 2.2 Màu nhấn

| Token | Hex | Dùng cho |
|---|---|---|
| `accent-500` | `#7B5734` (tối `#EEBD92`) | Nút hành động thi ("Vào thi ngay"), tối đa một nút trên mỗi thẻ. Đổi theo bộ phối màu |
| `on-accent` | `#FFFFFF` (tối `#472A0A`) | Chữ trên `accent-500` (sáng 6,45:1, tối 7,69:1). Mỗi bộ có cặp nền/chữ riêng do thiết kế cho |
| `accent-700` | `#513313` (tối `#E9BF9B`) | Chữ trên nền màu nhấn nhạt, nhãn nhóm |
| `amber-500` | `#F59E0B` | Sao đánh giá, cảnh báo |
| `yellow-400` | `#FFD836` | Nhãn "HOT", huy hiệu |

### 2.3 Màu trung tính

| Token | Hex | Dùng cho |
|---|---|---|
| `text` | `#11181C` | Chữ chính |
| `text-secondary` | `#3A3A42` | Chữ menu, nhãn nút phụ |
| `text-muted` | `#6B6B72` | Mô tả, chú thích |
| `text-placeholder` | `#A6A6AE` | Placeholder |
| `bg-page` | `#F7F8F9` | Nền trang |
| `bg-surface` | `#FFFFFF` | Thẻ, bảng, dialog |
| `bg-subtle` | `#F1F2F4` | Nền thanh tab, dòng bảng khi hover |
| `border` | `#E8E8EC` | Viền mặc định |
| `border-strong` | `#D4D4D8` | Viền khi hover |
| `border-primary` | `#DEEAF2` (tối `#30424E`) | Viền ô nhập trên nền màu chính nhạt |
| `scroll-shadow` | đen 14% (sáng), đen 50% (tối) | Bóng mờ báo vùng cuộn còn nội dung (lớp `scroll-shadows-y`, mục 5.13) |

### 2.4 Màu trạng thái

Trang tham khảo không có đủ bộ màu trạng thái cho trang quản trị, nên phần này là bổ sung.

| Trạng thái | Chữ | Nền | Ví dụ |
|---|---|---|---|
| Thành công | `#047857` | `#ECFDF5` | Hoạt động, Thành công |
| Cảnh báo | `#B45309` | `#FFFBEB` | Chưa kích hoạt, Đang xử lý |
| Lỗi / nguy hiểm | `#B91C1C` | `#FEF2F2` | Bị khóa, Thất bại, nút Xóa |
| Thông tin | `#0E7490` | `#ECFEFF` | Hệ thống, ghi chú |
| Trung tính | `#54545A` | `#F1F2F4` | Ngừng sử dụng, Nháp |

### 2.5 Gradient

| Tên | Giá trị | Dùng cho |
|---|---|---|
| `hero-dark` | `linear-gradient(115deg, primary-800, primary-600)` | Dải tiêu đề trang (web học viên) |
| `hero-light` | `radial-gradient(820px 480px at 90% -12%, primary-100 0, hero-tint 62%)` | Nền hero trang chủ, nửa trái trang đăng nhập |
| `badge-gold` | `linear-gradient(to bottom right, #FBBF24, #FFD836)` | Huy hiệu |

Web admin không dùng gradient, trừ trang đăng nhập.

## 3. Chữ

**Font:** Be Vietnam Pro (Google Fonts, có đủ dấu tiếng Việt), trọng lượng 400, 500, 600, 700. Dự phòng: `system-ui, sans-serif`. Số trong bảng dùng `font-variant-numeric: tabular-nums`.

| Token | Cỡ / dòng | Đậm | Dùng cho |
|---|---|---|---|
| `display` | 44 / 50 | 700 | Tiêu đề hero (chỉ web học viên) |
| `h1` | 30 / 38 | 700 | Tiêu đề trang |
| `h2` | 27 / 40 | 700 | Tiêu đề khối lớn (web học viên) |
| `h3` | 18 / 28 | 700 | Tiêu đề khối, tiêu đề dialog |
| `title` | 16 / 24 | 600 | Tiêu đề thẻ |
| `body` | 14 / 21 | 400 | Chữ mặc định |
| `label` | 14 / 20 | 500–600 | Nút, menu, nhãn trường |
| `caption` | 12.5 / 19 | 500 | Chip, chú thích |
| `overline` | 13 / 20, chữ hoa, giãn chữ 0.08em | 600 | Nhãn nhỏ phía trên tiêu đề khối |

Tiêu đề trang ở web admin dùng 22 / 30, đậm 700.

- Token cỡ chữ khai báo bằng `rem` để theo cỡ chữ người dùng đặt trong trình duyệt; không đặt cỡ chữ trên `html`.
- Ô nhập ở web học viên dùng chữ 16px trên màn hẹp và màn cảm ứng (lớp `touchFieldText`), để iOS không phóng to trang khi focus.
- **Chữ cách đều (`font-mono`):** chỉ dùng cho **mã định danh** (mã đơn hàng, mã bài thi/bộ đề/sản phẩm, mã voucher, mã giao dịch VNPAY, mã lượt thi/phiên, mã nút danh mục, mã tài khoản dạng `U000008`, mã màu hex, khóa cột tệp mẫu) và **ô mã kỹ thuật** (LaTeX, công thức hóa học, HTML ở trình soạn). Không dùng `font-mono` cho thời gian, số tiền, số lượng, số đếm (kể cả số trên chip và thẻ đối soát), phần trăm, tên đăng nhập hay nhãn chữ thường — những giá trị này dùng font giao diện mặc định kèm `tabular-nums` cho số và thời gian để thẳng cột, cỡ chữ khớp cột tương ứng (`body` cho số tiền/số lượng trong bảng, `caption` cho thời gian và dòng phụ).

## 4. Khoảng cách, bo góc, viền, bóng

- **Lưới khoảng cách:** bội số của 4px. Khoảng đệm trong thẻ 16–24px. Khoảng cách giữa các khối 24–32px (admin), 48–64px (web học viên).
- **Chiều rộng nội dung:** web học viên dùng chung một khung tối đa **1440px**, căn giữa, đệm ngang **16px** (`1rem`) dưới `640px` và **24px** (`1.5rem`) từ `640px` (vùng nội dung thực tối đa `1392px` ở cỡ chữ 16px), khai báo duy nhất ở `studentContainer` (`apps/web-student/src/lib/styles.ts`) và bộ biến `--student-container-max` / `--student-container-pad` / `--student-container-inner` (`apps/web-student/src/app/globals.css`), áp đồng nhất cho thanh đầu trang (`default`, `workspace`, `landing`), chân trang, trang chủ/danh mục (`--landing-width: var(--student-container-inner)`), không gian học viên (`StudentWorkspaceMain`: Bài thi của tôi, Lịch sử, Đơn của tôi, Hồ sơ), chi tiết bài thi/bộ đề, chuẩn bị và chờ sinh đề, kết quả, xem lại, thanh toán, chi tiết đơn (lưới thẻ dùng `auto-fill` để thẻ giữ bề rộng khi ít thẻ, không kéo giãn hết hàng). Ngoại lệ có chủ đích: trang đọc hoặc một thẻ hẹp giữ khung đọc riêng (pháp lý 880px, xoá tài khoản 720px, kết quả thanh toán và trang trả về app 760px); màn làm bài toàn màn hình (`/attempts/[id]`, `AttemptPlayer`), khung thẻ xác thực (`/login`, `/register`, quên/đặt lại/đổi mật khẩu, xác minh email — mục 5.12) và các thẻ trạng thái căn giữa (`StatusPage` / `StatusLayout`); admin giãn theo màn hình, lề 24px (16px dưới 640px, mục 5.8).
- **Viền:** 1px, màu `border`.

| Bo góc | Giá trị | Dùng cho |
|---|---|---|
| `radius-sm` | 8px | Mục menu, ô nhỏ |
| `radius-md` | 10px | Ô nhập, tab |
| `radius-lg` | 12px | Nút, thẻ, thanh lọc |
| `radius-xl` | 16px | Thẻ lớn, drawer |
| `radius-2xl` | 24px | Dialog, khung đăng nhập |
| `radius-full` | 9999px | Chip, huy hiệu, avatar |

| Bóng | Giá trị | Dùng cho |
|---|---|---|
| `shadow-xs` | `0 1px 2px rgba(0,0,0,.05)` | Thẻ tĩnh, ô nhập |
| `shadow-sm` | `0 1px 4px rgba(0,0,0,.10)` | Tab đang chọn |
| `shadow-md` | `0 6px 18px rgba(20,20,30,.12)` | Menu thả, popover |
| `shadow-lg` | `0 14px 34px rgba(20,20,30,.14)` | Thẻ khi hover (web học viên) |
| `shadow-xl` | `0 24px 60px rgba(20,20,30,.08)` | Dialog, khung đăng nhập |
| `shadow-primary` | `0 8px 20px rgba(5,150,105,.25)` | Nút chính cỡ lớn |

## 5. Thành phần

### 5.1 Nút

| Kiểu | Nền | Chữ | Viền | Dùng cho |
|---|---|---|---|---|
| Chính | `primary-fill`, hover `primary-fill-hover`, bấm `primary-fill-active` | `on-primary` (trắng) | không | Hành động chính của màn (một nút) |
| Phụ | trắng | `text-secondary` | `border` | Hủy, Quay lại, Đăng nhập |
| Viền xanh | trắng | `primary-800` | `primary-200` | Hành động phụ có nhấn |
| Nhạt | `primary-100`, hover `primary-200` | `primary-text`, hover `primary-800` | không | Hành động trong thẻ |
| Thi | `accent-500` | `on-accent` (`#1A1A1F`) | không | Bắt đầu / tiếp tục thi |
| Nguy hiểm | `#DC2626` | trắng | không | Xóa, Khóa (trong dialog xác nhận) |
| Chữ | trong suốt | `primary-text` | không | Liên kết trong dòng, "Xem tất cả →" |

- Cỡ: `sm` 36px, `md` 40px (mặc định), `lg` 48px, `xl` 52px (nút gửi ở trang đăng nhập).
- Bo góc 12px, chữ 14/20 đậm 600, đệm ngang 16px (`md`) hoặc 28px (`lg`).
- Icon lucide 16–18px đặt trước chữ; mũi tên đặt sau chữ.
- Đang xử lý (`loading`): hiện spinner, khóa nút, giữ nguyên chiều rộng **và giữ nguyên tên nút** (trình đọc màn hình đọc "đang xử lý" qua `aria-busy`, không đổi chữ).
- Vùng bấm tối thiểu 44×44px trên màn cảm ứng (`pointer-coarse:`), mở rộng bằng phần tử giả, không đổi kích thước nhìn thấy.

### 5.2 Ô nhập, chọn

- Cao 40px (admin) hoặc 48px (web học viên, trang đăng nhập); bo góc 10–12px; nền trắng; viền `border`.
- Focus: viền `primary-text` và vòng sáng `0 0 0 3px rgba(5,150,105,.15)`.
- **Kiểm tra khi rời ô** (`mode: "onTouched"`), không báo lỗi theo từng phím; lỗi biến mất ngay khi giá trị hợp lệ trở lại. `maxLength` lấy từ cùng schema với phần kiểm tra.
- Gửi biểu mẫu lỗi (cả lỗi do máy chủ trả về) thì **focus về ô sai đầu tiên** (`setError(..., { shouldFocus: true })`).
- Gợi ý cho trình duyệt và bàn phím điện thoại: `autoComplete` đúng nghĩa (`username`, `current-password`, `new-password`); ô tên đăng nhập `autoCapitalize="none"`, `autoCorrect="off"`, `spellCheck={false}`; `enterKeyHint` next/done. Ô nhập dữ liệu của **người khác** (admin tạo tài khoản) dùng `autoComplete="off"` để trình duyệt không điền thông tin của chính admin.
- Chọn một trong vài giá trị là **nhóm radio** có tên, không dùng `Tabs` cho việc chọn giá trị.
- **Danh sách dài lấy từ dữ liệu có ô lọc** (UNI-2878, 2026-11-27): danh mục, nhãn, năng lực, môn, lớp, bài thi, người dùng… không dùng menu dài phải cuộn tìm. `Select` tự có ô lọc khi danh sách dài hơn 10 mục (`searchable="auto"`, mặc định; `searchable={false}` để tắt); menu "chọn để thêm" (vd. Thêm nhãn) dùng `ComboboxMenu` thay `DropdownMenu`. Ô lọc ở trên cùng, nhận focus khi mở, chữ gợi ý "Lọc…"; lọc không phân biệt hoa thường và không dấu ("van ban" khớp "Văn bản"); ↑/↓ chuyển mục, Enter chọn, Esc đóng và focus về nút mở; không mục nào khớp thì hiện "Không có mục khớp". Danh sách ngắn cố định (trạng thái, mức độ NB/TH/VD/VDC, có/không) giữ `Select`/`DropdownMenu` thường. Ô đã chọn hiện đủ chữ, tên dài xuống dòng như `Select` thường, không cắt "…".
- **Danh sách mở ra phải gọn, không phủ kín màn**: phần danh sách cuộn bên trong, cao tối đa 20rem (khoảng 8 dòng); ô lọc cố định phía trên, không cuộn theo. Cả khung (menu, ô chọn, ô chọn có lọc) không vượt chỗ trống thật còn lại trên màn (trừ lề 8px) và chỉ thu nhỏ hơn 20rem khi chỗ trống ít hơn.
- Chọn tệp là **một điều khiển**: ô `input type="file"` ẩn nằm trong `label` làm vùng thả, có vòng focus; hiện đủ tên tệp và nút bỏ tệp.
- Nhãn đặt phía trên, 13/20 đậm 500, màu `text-secondary`. Có thể có icon dẫn đầu 16px màu `text-placeholder`.
- Lỗi: viền `danger` (`#B91C1C`), dòng lỗi 12.5px màu `danger` ngay dưới ô. Giữ nguyên dữ liệu người dùng đã nhập.

### 5.3 Chip và huy hiệu

- **Chip lọc:** dạng viên thuốc, cao 40px (web học viên) hoặc 32px (admin), viền `border`, có chấm màu 8px phía trước. Đang chọn: nền `primary-fill`, chữ `on-primary`.
- **Chip chỉ để đọc** (môn của một tổ hợp, nhãn trong bảng) dùng dạng tĩnh `Chip variant="tag"` với màu trung tính, không dùng chip lọc bấm được.
- **Chip nhỏ:** cao 32px, chữ 12.5px, nền `primary-50`, viền `primary-600`, chữ `primary-text`.
- **Chip trạng thái:** cao 24px, bo tròn, dùng cặp màu ở mục 2.4, có chấm màu.
- **Huy hiệu đếm:** viên thuốc, viền `border`, chữ `text-muted` (ví dụ "3 đề").

### 5.4 Thẻ

- Nền trắng, viền `border`, bo góc 12–16px, đệm 16–24px.
- Web học viên: thẻ bài thi có ảnh phía trên, tiêu đề 14/19 đậm 600 chữ hoa, dòng thông tin kèm icon, nút rộng hết thẻ. Hover dùng `shadow-lg`.
- Admin: thẻ chỉ dùng để gom nhóm, không có hiệu ứng hover.

### 5.5 Tab

Có ba kiểu, chọn theo việc tab làm gì chứ không theo hình dáng:

| Kiểu | Dùng khi | Thành phần (`packages/ui`) |
|---|---|---|
| Tab phân đoạn | Chuyển chế độ trong cùng một khối (đăng nhập/đăng ký, chế độ xem) | `Tabs variant="segmented"` |
| Tab nội dung | Đổi phần nội dung **trong cùng một trang**, không có đường dẫn riêng (các tab ở chi tiết tài khoản) | `Tabs variant="content"` |
| Tab điều hướng | Mỗi tab là **một trang con có đường dẫn riêng** (năm trang con của Phân quyền: `/rbac/roles`, `/rbac/permissions`, `/rbac/role-users`, `/rbac/users`, `/rbac/bulk-assign`) | `NavTabs` + `NavTab` bọc `<Link>` |

- **Tab phân đoạn:** thanh nền `bg-subtle` bo góc 12px, cao 48px; tab đang chọn nền trắng, `shadow-sm`, chữ `primary-text`.
- **Tab nội dung và tab điều hướng** trông giống nhau: tab đang chọn nền `primary-50`, chữ `primary-text`, bo góc 10px, cao 40px; tab khác chữ `#54545A`.
- **Dấu hiệu đang chọn (mọi kiểu):** ngoài màu phải có **gạch chân 2px** vẽ bằng `border` của phần tử giả `::after`, chỉ tồn tại ở tab đang chọn. Không dùng nền hay `box-shadow` làm dấu hiệu duy nhất (chế độ tương phản cao của hệ điều hành bỏ cả hai), không để viền trong suốt ở tab thường (chế độ đó tô lại thành gạch chân).
- **Độ đậm chữ không đổi theo trạng thái** (luôn 500): đổi độ đậm làm tab đổi bề rộng và đẩy các tab bên cạnh.
- **Tab điều hướng là liên kết, không phải `role="tablist"`:** nằm trong `<nav>` có tên, mục đang mở mang `aria-current="page"`. Nhờ vậy mở được ở tab trình duyệt mới và nút Back đúng nghĩa. Tiêu đề trang và thanh tab đặt ở `layout.tsx` của nhóm route để không dựng lại khi đổi trang con; phần nội dung đổi trang dùng hiệu ứng `animate-route-in` (mục 7).
- Thanh tab luôn **một hàng**; không đủ chỗ thì cuộn ngang ngay trong thanh, không xuống dòng (không truyền `flex-wrap`). Danh sách tab có đệm 4px bù bằng lề âm để vùng cuộn không cắt vòng focus, và thanh cuộn mảnh báo còn tab bị che (`NavTabs` và `TabsList` cùng mẫu).
- **Tab nội dung ghi vào `?tab=`** bằng `history.replaceState` để tải lại trang và gửi đường dẫn vẫn mở đúng tab; tab mặc định không ghi tham số.

### 5.6 Tiêu đề khối

Thanh dọc 4px màu `primary-600` (hoặc màu của nhóm) bên trái, tiêu đề `h3`, huy hiệu đếm, liên kết "Xem tất cả →" căn phải.

### 5.7 Thanh điều hướng (web học viên)

- Thanh trên cùng cao 32px, nền `primary-700`, chữ trắng 13px.
- Thanh menu cao 64px, nền trắng, viền dưới `border`; mục menu 14/20 đậm 500 màu `text-secondary`, mục đang chọn màu `primary-text`.
- **Khung không gian học viên (`app/(student)/layout.tsx`, `loading.tsx`, UNI-3116):** các trang điều hướng chính của học viên (`/home`, `/history`, `/account/orders`, `/account/profile`) dùng chung `StudentWorkspaceShell` (`StudentHeader variant="workspace"` + `StudentWorkspaceMain`) ở layout nhóm route, đọc phiên bằng `SESSION_QUERY_KEY` dùng chung với trang con; khi chuyển trang, thanh đầu trang giữ nguyên và `loading.tsx` chỉ hiện khung chờ (`Skeleton`) trong vùng nội dung. Các trang có vòng đời phiên riêng (`/account/support/**`), màn làm bài toàn màn hình (`/attempts/[id]`), trang công khai và trang dùng header `default` nằm ngoài nhóm.
- Footer nền `primary-fill`, chữ `on-primary`.

### 5.8 Khung trang admin

```
┌──────────┬───────────────────────────────────────────────┐
│ Logo     │ Breadcrumb                 🔔 ☀ 文  Avatar ▾  │  topbar 56px; ☀ chuyển sáng/tối, 文 chọn ngôn ngữ (theo từng người); menu avatar: Hồ sơ, Đổi mật khẩu, Đăng xuất
│          ├───────────────────────────────────────────────┤
│ Sidebar  │ Tiêu đề trang                 [Nút chính]     │
│ 248px    │ Thanh lọc (thẻ trắng, bo 12px)                │
│ nền      │ ┌───────────────────────────────────────────┐ │
│ trắng    │ │ Bảng                                      │ │
│          │ └───────────────────────────────────────────┘ │
│          │ Phân trang                                    │
└──────────┴───────────────────────────────────────────────┘
```

- Sidebar: mục cao 40px, bo góc 8px, icon lucide 18px; mục đang chọn nền `primary-50`, chữ và icon `primary-text`, đậm 600. Tên nhóm menu dùng kiểu `overline`.
- **Mục con của nhóm** (UNI-3064, 2026-12-07): mỗi mục con có icon lucide 16px riêng (lấy từ `icon` của mục trong `lib/navigation.ts`) đứng trước tên. Trong menu mở rộng chỉ có một đường dọc 1px `border-strong` chạy dưới icon nhóm, không có nhánh ngang nối từng mục. Danh sách nổi của chế độ biểu tượng không có đường kẻ.
- Nền vùng nội dung `bg-page`.
- **Phạm vi màn hình:** web admin dùng được từ 360px tới 1920px (điện thoại, tablet, máy tính; UNI-2586, 2026-11-15); máy tính vẫn là nơi dùng chính. Web học viên cũng từ 360px. Không màn nào được làm cả trang cuộn ngang: nội dung rộng (bảng) cuộn trong khung của nó (mục 5.9).
- **Từ 801px:** thanh menu mặc định rộng 64px, mở rộng thành 248px. Nhóm có nhiều mục mở danh sách nổi ở chế độ biểu tượng; nhóm chỉ có một mục dẫn thẳng đến trang. Hai nút ở chân menu điều khiển chiều rộng và thu/mở các nhóm theo quyền. Có tooltip, hỗ trợ bàn phím và giảm chuyển động.
- **Đến 800px:** nút menu trên header mở ngăn trái dùng cùng danh sách đã lọc theo quyền. Bấm liên kết, Esc hoặc nền mờ để đóng. Khi mở/đóng bằng bàn phím, focus đi vào ngăn và trở về nút mở.
- **Lề và cuộn:** header cao 56px. Nội dung cuộn bên dưới header, lề ngang 16px đến 800px, 32px từ 801px. Thanh công cụ dính vào mép trên của vùng cuộn; bảng rộng cuộn trong khung riêng.
- **Chuyển trang không dựng lại khung (UNI-3116):** `app/(shell)/layout.tsx` dựng `AppShell` đồng bộ, thanh bên không đặt `key` theo `pathname` (chỉ đóng flyout theo ngữ cảnh đường dẫn/chế độ), và nhóm `(shell)` cùng các đoạn có khung chờ riêng (`users`, `classes`, `questions`, `grading`, `catalog`, `attempts`, `rbac`) khai báo `loading.tsx` dùng skeleton nội dung nằm trong `#main` để `next/link` prefetch tới ranh giới chờ và giữ yên thanh bên/thanh trên khi đổi mục menu.
- **Thanh trên dưới 640px** phải vừa một hàng ở 360px: nút menu, breadcrumb chỉ còn trang hiện tại (`Breadcrumb collapseOnNarrow`, cắt bằng dấu ba chấm nếu vẫn dài), nút sáng/tối, nút ngôn ngữ, menu avatar chỉ còn avatar (tên đăng nhập hiện ở dòng đầu của menu). Từ 640px breadcrumb đủ các mục và menu avatar có tên đăng nhập kèm mũi tên.
- **Tiêu đề trang** (`PageHeader`): dưới 640px nút của màn xuống dưới tiêu đề và mô tả, căn trái, tự xuống dòng khi không đủ một hàng; từ 640px nút nằm cùng hàng với tiêu đề, căn phải. Màn chỉ truyền nút qua `actions`, không tự bọc thêm hàng.
- **Đầu trang màn chi tiết** (`DetailHeader`, UNI-2825, 2026-11-26): mọi màn đi vào từ danh sách chính của một mục menu (chi tiết, sửa, tạo mới) dùng cùng một mẫu, không màn nào tự dựng đầu trang:

  ```
  ← Danh sách khuyến mãi
  trừ 100%  ● Đang chạy  Tự động  Phiên bản #2         [Sửa] [Dừng] [Xóa]
  Khuyến mãi tự động · Cập nhật lúc: 09:43 26/11/2026
  (phần thêm nếu có: ghi chú khóa thao tác, dải thông tin <dl>)
  [Tab con nếu có, nằm ngoài đầu trang]
  ```

  - **Lối quay lại** luôn ở trên tiêu đề, bên trái: link chữ `text-secondary` có mũi tên `ArrowLeft`, ghi "Danh sách ‹mục›" (khóa `common.backTo.*`; Ngân hàng câu hỏi giữ đúng tên mục). Trang sửa quay về chi tiết ("Chi tiết ‹đối tượng›"), trang tạo quay về danh sách. Không đặt nút quay lại trong hàng nút.
  - **Tiêu đề** là tên đối tượng; chip trạng thái và thẻ loại nằm ngay cạnh tiêu đề. **Dòng phụ** là mã và thông tin chính, nối bằng " · ".
  - **Hàng nút** bên phải hàng tiêu đề (dưới 640px xuống dưới, căn trái như `PageHeader`): nút phụ trước, tối đa một nút chính, nút Xóa dạng `danger` đứng cuối (vẫn mở dialog xác nhận). Đây là ngoại lệ có chủ đích của mục 5.1 cho đầu trang chi tiết, theo màn chi tiết khuyến mãi.
  - **Đầu trang nằm trên nền trang, không đặt trong thẻ**, giống màn danh sách. Thẻ trắng chỉ dùng cho nội dung bên dưới.
  - Mọi màn chi tiết đặt mục cuối của breadcrumb (`useSetBreadcrumbLeaf`), nên mục menu trên thanh trên luôn là link về danh sách.
- Menu và nút chỉ hiện khi người dùng có quyền tương ứng.
- Menu chính đợt 1: **Tổng quan** (Bảng điều khiển) · **Người dùng** (Tài khoản, Lớp học) · **Nội dung** (Cấu hình chung) · **Hệ thống** (Phân quyền, Tùy chỉnh giao diện; Nhật ký là tab trong chi tiết tài khoản).
- Bổ sung qua đợt 2 & đợt 3 (`apps/web-admin/src/lib/navigation.ts`):
  - **Nội dung:** Ngân hàng câu hỏi (`/questions`, `QUESTION.VIEW`), Bài thi (`/exams`, `EXAM.VIEW`), **Chấm tự luận** (`/grading`, `GRADING.VIEW`), Cấu hình chung (`/catalog`, `CATALOG.VIEW`).
  - **Thương mại:** Khuyến mãi (`/promotions`, `PROMOTION.VIEW`), Đơn hàng (`/orders`, `ORDER.VIEW`), Bộ đề (`/bundles`, `EXAM.VIEW`).
  - **Học viên:** Lượt thi (`/attempts`, `ATTEMPT.VIEW`).
  - **Vận hành:** Hỗ trợ (`/support`, `SUPPORT.VIEW`, lọc theo phạm vi hàng được cấp), Báo cáo (`/reports`, `REPORT.VIEW`, lọc theo phạm vi).
  - **Hệ thống:** Nhật ký (`/audit`, `AUDIT.VIEW`, lọc theo phạm vi), Phân quyền (`/rbac`, `ROLE.VIEW`/`PERMISSION.VIEW`), Tùy chỉnh giao diện (`/appearance`, `APPEARANCE.MODIFY`), **Cấu hình AI** (`/ai-config`, `AI_CONFIG.MANAGE`, icon `Sparkles`, chỉ platform admin thấy và truy cập; mục 5.17).
  - Chức năng phụ vẫn là nút hoặc tab trong trang chi tiết: Cấp hàng loạt là nút trong Tài khoản; Vai trò, Quyền, Người dùng theo vai trò, Người dùng theo quyền, Gán hàng loạt là năm tab của Phân quyền (UNI-2892: tab Người dùng theo vai trò `?role=CODE` cùng bố cục hai khung với Người dùng theo quyền, cần `ROLE.VIEW` và `USER.VIEW`; số "Tài khoản đang giữ" ở tab Vai trò là liên kết sang tab này như cột "Tài khoản đang có" ở tab Quyền, số 0 chỉ là chữ; tên tài khoản dẫn tới `/users/[id]?tab=roles`); Thông tin bán (`/exams/[id]/listing`) là tab trong khung soạn bài thi; Hồ sơ học tập (`?tab=learning`) là tab trong chi tiết tài khoản (`/users/[id]`).

- **Trình soạn bài thi, hàng thao tác:** bước 2 dùng thanh công cụ dính đầu trong khung soạn; bước 1, 3, 4 dùng `EditorStepToolbar` (`sticky top-0`, viền, nền `surface/95` blur) đặt đầu vùng soạn, nên đi tiếp, lưu nháp, công bố không phải cuộn hết trang. Thứ tự nút: Quay lại → phụ (Lưu nháp và thoát, Kiểm tra) → chính. Nhãn nút chính viết "Tiếp tục: <bước sau>" kèm icon mũi tên, không ghi mũi tên trong chữ (UNI-2876).
- **Trang Tạo/Sửa câu hỏi:** cả đầu trang (`DetailHeader`) dính đầu khi cuộn (`sticky`, `top` âm bằng chiều cao lối quay lại để chỉ còn tiêu đề và hàng nút Đổi dạng câu, Dán từ Word, Hủy, Lưu nháp), nền trang có blur và đường kẻ dưới (UNI-2878).

### 5.9 Bảng (admin)

- Nằm trong thẻ trắng bo góc 12px. Hàng tiêu đề nền `#FAFAFB`, chữ 13px đậm 600 màu `text-muted`.
- Dòng cao 48px, viền dưới `border`, hover nền `bg-subtle`. Dòng đang chọn nền `primary-50`.
- **Bấm cả dòng mở chi tiết** (2026-12-08): mọi bảng mà dòng có liên kết sang trang chi tiết dùng prop `rowHref` của `Table` (hoặc helper `getClickableRowProps` trong `@thi360/ui` với bảng `<table>` tự viết; không lặp lại logic ở từng bảng). Chuột trái vào vùng trống hoặc ô chữ của dòng điều hướng như liên kết tên; Ctrl/Cmd+click hoặc chuột giữa mở tab mới (`noopener,noreferrer`). Bấm vào phần tử tương tác trong dòng (nút thao tác, liên kết khác, ô chọn, menu, ô nhập, chip có hành động) hoặc khi đang bôi chọn chữ thì không điều hướng. Không thêm `tabIndex` hay đổi vai trò của `<tr>`: liên kết tên hiện có giữ làm đích focus duy nhất cho bàn phím và trình đọc màn hình. Giao diện chỉ thêm `cursor-pointer` (và `hover:bg-subtle` nếu bảng tự viết chưa có hover); không áp cho dòng không có trang chi tiết.
- **Cột Thao tác ưu tiên nút icon, không dùng nút chữ** (chốt 2026-11-13). Mỗi nút là một icon lucide 18px trong vùng bấm 40–44px, căn phải, có **tooltip** hiện tên thao tác khi rê chuột hoặc khi người dùng đưa focus tới bằng phím điều hướng (Tab, mũi tên, Home/End), và có `aria-label` nêu rõ thao tác kèm đối tượng ("Sửa vai trò Vận hành").
- **Tooltip không tự mở khi focus bị trả về** (UNI-2588): đóng hộp thoại, ngăn hay menu thì focus về nút đã mở nó, nhưng tooltip của nút không hiện; sau khi bấm hoặc chạm cũng vậy. `Tooltip` của kit tự lo việc này (ghi nhớ thao tác gần nhất là phím điều hướng hay không), màn không phải làm gì thêm.
- Icon dùng thống nhất: bút chì = Sửa, thùng rác = Xóa, mắt = Xem/Chi tiết, hai mũi tên ngược chiều = Chuyển, người có dấu trừ = Loại khỏi lớp, vòng tròn có dấu trừ = Gỡ quyền. Thao tác nguy hiểm dùng màu `danger` (`#B91C1C`); thao tác bị khóa hiện mờ và tooltip nêu lý do.
- Tối đa ba icon trên một dòng; nhiều hơn thì gom phần còn lại vào menu "⋯".
- Phía trên bảng: tổng số bản ghi theo bộ lọc. Phía dưới: phân trang và chọn số dòng mỗi trang.
- Trạng thái rỗng: icon, một câu giải thích, nút hành động (nếu có quyền).
- **Đang tải:** khung chờ (`loading`) chỉ dùng cho **lần tải đầu**. Khi đổi bộ lọc, trang hoặc sắp xếp, bảng **giữ dữ liệu đang hiện**, làm mờ nhẹ và báo `aria-busy` (`refreshing`) cho tới khi dữ liệu mới về; không thay bằng khung chờ, để chiều cao bảng và vị trí cột không nhảy. Truy vấn danh sách dùng `placeholderData: keepPreviousWhileSameScope(queryKey)` (`apps/web-admin/src/lib/api/keep-previous.ts`): chỉ giữ khi tham số lọc đổi, đổi đối tượng (lớp khác, nhóm khác, quyền khác) thì hiện khung chờ như lần đầu.
- **Bảng rộng hơn khung:** cuộn ngang trong khung của bảng, không làm cả trang cuộn ngang. Thành phần `Table` tự biến khung thành vùng có tên, nhận focus bàn phím (vòng focus nằm trong khung) khi và chỉ khi bảng thực sự tràn.
  - Bảng tự viết trong `ScrollableTable` (web admin, bước cấu trúc bài thi): dòng nhắc "Bảng cuộn ngang" hiện khi và chỉ khi bảng thực sự tràn, ở mọi bề rộng (đo bằng `ResizeObserver`, không theo breakpoint màn hình).
  - Ô trải hết các cột chứa biểu mẫu (biểu mẫu sửa dòng mở ngay dưới dòng của bảng dòng lấy câu) không cuộn theo bảng: ô dùng `FRAME_WIDE_CELL` (`sticky start-0`, rộng `--table-frame-width` = phần nhìn thấy của khung), cùng cách với ô rỗng/lỗi của `Table`. Biểu mẫu luôn nằm gọn trong khung đọc được dù bảng đang cuộn tới đâu; bảng con rộng trong biểu mẫu (bảng 10 vị trí của Đọc hiểu) tự cuộn trong khung của nó.
- **Bảng nhiều cột:** ghim cột nhận diện (đầu) và cột Thao tác (cuối) bằng `stickyColumns={{ start: true, end: true }}`; ô ghim có nền đặc nên nội dung cuộn qua không lộ ra dưới. Cột ít quan trọng **ẩn theo bề rộng vùng chứa**: đặt `@container` lên phần tử cha của bảng, đánh dấu cột bằng `data-col` và ẩn bằng biến thể container. Chọn cột hiện theo bề rộng thẻ chứa bảng, không theo bề rộng màn hình, để không ô nào nằm dưới cột Thao tác.
  - Mỗi cột giữ bề rộng tối thiểu; tiêu đề cột tối đa hai dòng. Cột bị ẩn thì dữ liệu của nó hiện thành **dòng tóm tắt** (tối đa hai dòng) dưới tên ở cột đầu, bản đầy đủ có trong ngăn chi tiết.
  - Cột Thao tác chỉ ghim từ ngưỡng đủ rộng; dưới ngưỡng, bảng cuộn ngang trong khung (ở trên).
- **Bảng ở khung hẹp thành danh sách thẻ** (UNI-2587, 2026-11-15). Khi khung chứa bảng hẹp hơn ngưỡng, `Table` hiện danh sách thẻ thay cho bảng: truyền `cards={{ render, sortLabels }}` (mặc định ngưỡng 640px của khung, đổi bằng `breakpoint`). `Table` tự đo khung và chỉ dựng một trong hai dạng, nên nội dung không lặp trong DOM. Mọi bảng của web admin có dạng thẻ.
  - **Thành phần dùng chung** (`@thi360/ui`, `list-card.tsx`), không màn nào tự viết thẻ: `cards.render` trả về `ListCard` (`title`, `actions`, `caption`, `status`, `tags`, `meta`, `children` cho nội dung thêm như lý do lỗi). Tiêu đề là `ListCardTitleLink` (truyền `linkComponent={Link}` của `next/link`, như `Breadcrumb`) khi dòng có trang chi tiết, `ListCardTitleButton` khi chi tiết mở trong ngăn hoặc hộp thoại, hoặc chữ thường. Chip phân loại chỉ để đọc là `ListCardTag` (trung tính, cao 24px). Bảng tự viết bằng `<table>` (cột tệp mẫu, lỗi nhập Excel, tab Quyền, bảng giá trị kéo thả của Cấu hình chung) dùng `useCardMode(true, ngưỡng)` để đo khung, rồi `CardList` + `CardListItem` (+ `CardListSkeletonItem` khi tải) + `ListCard`.
  - **Bố cục một thẻ** (đệm 16px, các thẻ ngăn bằng đường kẻ, nằm trong thẻ trắng chứa bảng như cũ):
    1. Hàng đầu: **tiêu đề** (tên hoặc mã chính của dòng, đậm 600, tối đa hai dòng; là liên kết khi dòng có trang chi tiết) và bên phải là **thao tác** (nút "⋯" mở menu, hoặc tối đa hai nút icon).
    2. Dòng phụ chữ `caption` màu `text-muted`: định danh thứ hai (họ tên, mã, email).
    3. Hàng chip: chip trạng thái **luôn hiện** (kể cả Hoạt động), sau đó các chip phân loại (vai trò, nguồn, kiểu); tự xuống dòng.
    4. Nội dung thêm nếu có (lý do lỗi màu `danger`, số đếm), rồi thông tin thêm dạng "Nhãn: giá trị", nối bằng " · ", chữ `caption`.
  - **Cả thẻ bấm được** để mở chi tiết: liên kết tiêu đề có `after:absolute after:inset-0` (thẻ đã là `relative`), tên truy cập vẫn chỉ là tiêu đề; nút, menu, ô chọn trong thẻ có `relative z-1` để nằm trên vùng bấm đó. Thẻ không thêm nút "Xem"/"Chi tiết" riêng khi tiêu đề đã mở chi tiết (hai điểm dừng Tab cho một việc).
  - **Chọn dòng:** ô chọn ở đầu thẻ; ô "Chọn tất cả" có nhãn nhìn thấy được ở hàng trên danh sách. **Sắp xếp:** ô chọn "Sắp xếp theo" ở cùng hàng, mỗi cột sắp xếp được có "tăng dần"/"giảm dần" (tên cột lấy từ `header` chuỗi hoặc `meta.label`).
  - Tải, tải lại, rỗng, lỗi giống bảng: thẻ khung xương theo `loadingRows`, giữ thẻ cũ làm mờ khi tải lại.
  - **Chọn ngưỡng:** dạng thẻ khi khung không đủ chỗ cho các cột chính của bảng mà không cuộn ngang. Mặc định 640px; bảng nằm trong khung hẹp sẵn trên máy tính (cột phải của Cấu hình chung, cột phải của Người dùng theo quyền) chọn ngưỡng theo bề rộng khung đó. Giữa ngưỡng thẻ và bề rộng đủ cho mọi cột, bảng vẫn ẩn bớt cột phụ bằng `@max-[…]:[&_:is(th,td):has([data-col=x])]:hidden`.
  - Cột chữ có thể xuống dòng phải có bề rộng tối thiểu để bảng cuộn trong khung thay vì ép còn một chữ mỗi dòng. Thông báo rỗng và lỗi của bảng luôn nằm giữa phần nhìn thấy của khung.
- Khung chờ lần đầu có số dòng bằng số dòng mỗi trang (`loadingRows={pageSize}`). Cột chưa sắp xếp không mang `aria-sort="none"`.
- **Phân trang** tự xuống dòng khi không đủ một hàng.
- **Thanh thao tác hàng loạt** (khi có dòng được chọn) nằm trong chỗ **giữ sẵn** phía trên bảng, ẩn bằng `invisible` + `inert` khi chưa chọn, không chèn rồi gỡ khỏi DOM (bảng không nhảy). Thanh là `role="group"` có tên, không dùng `role="toolbar"`. Khung hẹp (dưới 40rem): hai hàng, hàng trên số dòng đã chọn, "Bỏ chọn" và nút trợ giúp chỉ có icon, hàng dưới các nút thao tác trên một hàng cuộn ngang; chiều cao chỗ giữ sẵn không đổi theo việc có chọn hay không.
- **Tìm kiếm trong danh sách** chờ người dùng ngừng gõ 300ms mới gửi; xóa ô tìm thì áp dụng ngay. Trong lúc chờ kết quả mới vẫn giữ kết quả cũ (mờ nhẹ, `aria-busy`).
- **Mất kết nối:** truy vấn bị tạm dừng vì offline thì hiện trạng thái "Không có kết nối" kèm nút Thử lại, không hiện dòng và tổng số của bộ lọc cũ như thể là kết quả mới.

- Bước 4 «Mở chỗ lỗi» giữ ID dòng và môn trong URL. Khi bước 2 đã vẽ bảng, đặt tiêu điểm và cuộn dòng (hoặc ô chuyên đề, vị trí câu con) vào vùng nhìn dưới thanh dính. Viền `warning` và nền `warning-bg` tắt sau vài giây hoặc khi bấm phím/chạm; cuộn tức thời, không nhấp nháy. Nếu dòng đã mất, báo ngay trong môn.

- Nhãn kiểm nguồn từng môn ở bước 2 (UNI-3062): danh sách Cấu trúc chỉ hiện nhãn, không có bảng nổi (bảng nổi che các dòng khác). Nhãn của môn đang mở kèm giải thích nằm ở đầu panel môn, cùng hàng và bên trái cụm "Đã phân bổ N/M câu" (`SectionCheckStatusSlot`). `HelpPopover` mở khi rê chuột, đưa tiêu điểm tới hoặc chạm nhãn; trình đọc màn hình đọc mô tả qua `aria-describedby`. Với nhãn cần xử lý, Tab tới liên kết «Mở bước 4»; Esc đóng và trả tiêu điểm về nhãn. Hộp dùng token `surface`, `text`, `border` và tự né mép màn hình. "Cần kiểm tra lại" và "Chưa hoàn tất" bắt nguồn từ kiểm nguồn chỉ hiện khi thẻ trình duyệt này đã chạy kiểm ở bước 4 và lần kiểm đó còn lỗi ở môn; "Chưa hoàn tất" do cấu hình thiếu ngay ở bước 2 và "Đã kiểm tra" hiện như cũ.

### 5.10 Dialog, drawer, thông báo

- **Dialog:** bo góc 24px, `shadow-xl`; nút căn phải, nút chính ở ngoài cùng bên phải. Ba cỡ của `DialogContent`: `md` 480px (biểu mẫu ngắn, xác nhận), `lg` 720px (bảng chọn, biểu mẫu vừa), `xl` 920px (biểu mẫu dài chia hai cột).
- **Biểu mẫu trong dialog phải hiện đủ mà không cuộn ở 1366×768 và 1280×720.** Một cột không đủ thì dùng cỡ `xl` và chia hai cột từ bề rộng `md`: cột trái là nhóm trường chính (ví dụ thông tin đăng nhập), cột phải là nhóm còn lại; thứ tự trong DOM (và thứ tự Tab) đi hết cột trái rồi sang cột phải; màn hình hẹp xếp lại một cột và cuộn trong dialog. Danh sách quy tắc dài (quy tắc mật khẩu) xếp hai cột (`PasswordField rulesColumns={2}`). Tiêu đề và hàng nút luôn dính mép trên/dưới, nút đóng (×) luôn bấm được.
- **Dialog xác nhận hành động nhạy cảm** (khóa, xóa, reset, ngừng sử dụng): nêu rõ đối tượng và số bản ghi bị ảnh hưởng (hàng loạt: nêu tối đa 5 tên rồi "và N khác"), có ô **lý do** khi quy tắc yêu cầu, nút xác nhận kiểu Nguy hiểm. Nút xác nhận **luôn bấm được**: bấm khi thiếu lý do thì ô lý do báo lỗi và nhận focus, không khóa nút (người dùng không biết vì sao nút bị khóa).
- **Lỗi của thao tác trong dialog hiện ngay trong dialog** (`ConfirmDialog error`, `role="alert"`), không bắn toast nằm sau lớp phủ.
- **Focus đầu tiên khi mở:** dialog biểu mẫu focus vào ô bắt buộc đầu tiên; ô đó còn đang tải dữ liệu thì focus vào chính dialog rồi chuyển sang ô khi dữ liệu về. Drawer chi tiết focus vào tab đang chọn.
- **Dialog có dữ liệu đã nhập** hỏi lại trước khi đóng bằng Esc, bấm ra ngoài hoặc Hủy.
- **Focus trả về** nút đã mở dialog/drawer: `Dialog` và `Drawer` của kit tự làm, không cần tự viết. Khi nút đó đã biến mất (dòng bị xóa, thanh chọn đã ẩn), chuyển focus có chủ đích tới một đích có tên (ô chọn tất cả, ô tìm kiếm, tiêu đề bước mới), không để focus rơi về `<body>`.
- **Drawer:** trượt từ phải, rộng 520px, dùng cho chi tiết (nơi đang dùng, lịch sử thay đổi); tiêu đề dính mép trên, hàng nút đặt trong `DrawerFooter` dính mép dưới, phần giữa cuộn. `DrawerContent side`: `right` (mặc định, chi tiết) hoặc `left` (ngăn menu điều hướng của admin đến 800px, mục 5.8); drawer trượt ra từ đúng cạnh đó (chỉ trong `motion-safe:`, hiệu ứng `drawer-in`/`drawer-out` và `drawer-in-left`/`drawer-out-left`) và bo góc 16px ở cạnh trong, phía nội dung trang.
- **Màn hẹp (dưới 640px):** dialog và drawer đệm 16px thay vì 24px; dialog rộng bằng cửa sổ trừ 32px. Hàng nút của `DialogFooter`/`DrawerFooter` xuống dòng khi không đủ chỗ, vẫn căn phải. Biểu mẫu hai cột của cỡ `xl` xếp một cột dưới 768px (`grid-cols-1 md:grid-cols-2`).
- **Toast:** góc trên phải, tự ẩn sau 4 giây; lỗi không tự ẩn. Toast có tông theo trạng thái (thành công, lỗi, cảnh báo, thông tin).

### 5.11 Bố cục hai khu vực (màn Cấu hình chung)

Trái 264px: danh sách nhóm trong thẻ trắng, có ô tìm kiếm; mỗi dòng cao 56px gồm ô icon 32px theo kiểu nhóm (danh sách, cây, tổ hợp), tên đậm 600, mã 12.5px `text-muted` ở dòng phụ, số giá trị căn phải; dòng đang chọn nền `primary-50` kèm thanh dọc 3px `primary-600`. Danh sách chia hai phần có tiêu đề kiểu `overline`: **Hệ thống** (kèm hình khóa) và **Tùy chỉnh**. Tiêu đề thẻ bên phải có chip loại: Hệ thống (nền `bg-subtle`, có hình khóa) hoặc Tùy chỉnh (nền `primary-50`). Phải: thẻ giá trị của nhóm đang chọn. Khi chưa chọn nhóm, khu vực phải hiện hướng dẫn và ẩn nút thêm.

**Nhóm kiểu cây** (spec mục 9.10): thẻ phải chia hai phần, cây ở giữa và ô chi tiết 340px có viền trái.

- **Màn hẹp:** khi thẻ chứa hẹp hơn 672px, hai khu vực xếp chồng và danh sách nhóm bên trái thay bằng **một ô chọn** "Danh mục đang xem" (nhóm Hệ thống trước), để thẻ giá trị nằm ngay dưới; từ 672px trở lên là danh sách 264px như trên. Bảng giá trị ở thẻ dưới 416px là danh sách thẻ (mục 5.9): cột đổi thứ tự (lên, tay kéo, xuống) ở đầu thẻ khi được sắp xếp; tiêu đề gồm chip mã (xuống dòng sau dấu `_`) và tên, bấm tên mở ngăn chi tiết; Sửa/Ngừng/Xóa trong menu "⋯"; dòng phụ là tên tiếng Anh (hoặc mã thi và các môn của tổ hợp); chip trạng thái rồi chip phiên bản; cuối cùng là giá trị.
- **Cây ở khung hẹp** (cây hẹp hơn 22rem): thụt 12px mỗi cấp thay vì 28px, tên một dòng riêng (tối đa hai dòng), mã, trạng thái, số nút xuống dòng thứ hai; nút "+" thêm cấp con ẩn đi, thao tác đó vẫn có trong menu "⋯".
- **Bàn phím trên cây** (`TreeView`): cả cây là **một điểm dừng Tab**, đi giữa các dòng bằng phím mũi tên; nút trong dòng không nằm trong thứ tự Tab. Shift+F10 hoặc phím menu mở thao tác của dòng (`onRowMenu`), có một dòng gợi ý nhìn thấy được nói điều này, đóng menu thì focus về lại dòng. Tên dòng đọc cả mã lẫn tên; tên dài xuống tối đa hai dòng.
- **Kéo thả** để sắp xếp: chỉ tay nắm mang `touch-none select-none` và vòng focus của kit (phần còn lại của dòng vẫn cuộn trang bằng cảm ứng); khi bật giảm chuyển động thì không có hiệu ứng trượt.

- Dòng của cây cao tối thiểu 44px, thụt 28px mỗi cấp, đường kẻ dọc 1px `border` nối cấp; nút mở/đóng 28px (mũi tên xoay 90° khi mở); mã trong ô nền `bg-subtle` bo 6px, chữ 12.5px đậm 600, không xuống dòng; số nút lá bên dưới căn phải, màu `text-muted`.
- Cấp phân biệt bằng chữ: cấp gốc 15px đậm 600, cấp giữa 14px đậm 500, nút lá 14px thường màu `#3A3A42`. Không gắn nhãn cấp trên từng dòng.
- Chỉ hiện chip trạng thái khi khác Hoạt động. Nút đã ngừng dùng chữ `text-muted`.
- Ô chi tiết: tên cấp kiểu `overline`, tiêu đề 18px, đường dẫn 12.5px, danh sách thông tin dạng nhãn trên, giá trị dưới; nút thao tác xếp dọc, nút xóa kiểu nguy hiểm ở cuối.

### 5.12 Trang đăng nhập

Khung giữa trang, bo góc 24px, `shadow-xl`, chia đôi: trái nền `hero-light` có logo, khẩu hiệu, ba ý chính; phải là biểu mẫu với tab phân đoạn, ô nhập cao 48px có icon, nút chính `xl`. Nút "Đăng nhập với Google" (kiểu Phụ, cao 48px) chỉ hiện khi tính năng được bật.

### 5.13 Quy ước dùng chung cho mọi màn

Các quy ước dưới đây rút từ đợt rà soát theo bộ hướng dẫn modern-web-guidance (2026-11-14). Màn mới và màn sửa đều áp dụng; đã có thành phần hoặc lớp tiện ích thì dùng lại, không tự viết bản khác.

- **Lỗi hiện cho người dùng (UNI-2889, 2026-11-27):** mọi lỗi khi gọi API hiện bằng câu tiếng Việt/tiếng Anh dễ hiểu qua next-intl, nói điều gì xảy ra và làm gì tiếp. Không hiện mã lỗi của máy chủ (`UPPER_SNAKE`), số HTTP ("412", "MÃ LỖI 500"), mã/ID nội bộ (quy tắc, nút cây), chuỗi thô của máy chủ hay câu mặc định tiếng Anh của thư viện kiểm tra dữ liệu. Mã chưa có câu dịch thì dùng câu chung của màn đó (kiểm tra `t.has(...)` trước khi gọi `t(...)`), không rơi về mã hay đường dẫn khóa. Trang lỗi dùng nhãn chữ ("Lỗi hệ thống", "Không có quyền", "Không tìm thấy") thay số; mã yêu cầu chỉ hiện ở dòng "Khi cần hỗ trợ, gửi kèm mã này: …".
- **Chữ dài:** tên, nhãn có thể dài thì cho xuống **tối đa hai dòng** (`line-clamp-2`), không cắt một dòng bằng dấu ba chấm khi người dùng không còn cách nào đọc đủ. Không dựa vào thuộc tính `title` để lộ phần bị cắt (bàn phím và màn hình cảm ứng không tới được). Chỉ cắt một dòng ở nơi chật cố định (ô bảng, mã) và khi nội dung đầy đủ có ở chỗ khác trên cùng màn hình.
- **Vùng cuộn dọc có chiều cao giới hạn** (danh sách chọn, cột bên): thêm lớp `scroll-shadows-y` lên chính phần tử cuộn để có bóng mờ báo còn nội dung ở phía còn cuộn được. Lớp này là CSS thuần (`packages/ui/src/styles/utilities.css`), màu lấy từ token `scroll-shadow`. Mục con trong vùng cuộn để nền trong suốt ở trạng thái thường.
- **Thanh cuộn của trang:** trang luôn giữ chỗ cho thanh cuộn dọc (`scrollbar-gutter: stable` trong `globals.css` của hai web), để nội dung dài/ngắn hay việc mở dialog không làm trang lệch ngang.
- **Bố cục nhiều cột chia theo bề rộng vùng chứa, không theo bề rộng màn hình:** từ 801px chiều rộng còn lại phụ thuộc thanh menu 64px/248px và hai lề 32px, đến 800px thì bằng màn hình trừ hai lề 16px (mục 5.8). Đặt `@container` lên khối chứa và dùng biến thể container của Tailwind (`@5xl:` …) cho các cột bên trong; chọn ngưỡng sao cho cột chứa bảng còn đủ rộng cho bảng của nó. Dưới ngưỡng thì xếp chồng.
- **Đường dẫn trang** viết bằng tiếng Anh, trùng tên thư mục feature và tên tài nguyên của API (`/users`, `/classes`, `/catalog`, `/rbac`, `/appearance`, `/login`, `/change-password`). Phần có nội dung và dữ liệu riêng là **trang con** (`/users/bulk-import`, `/rbac/roles`), không phải giá trị query. Query chỉ dùng cho bộ lọc và lựa chọn trong trang (`?permission=USER.VIEW`, `?group=SUBJECT`), tên và giá trị cũng không dùng tiếng Việt không dấu.
- **Trạng thái đang chọn, đang mở, lỗi** không truyền đạt chỉ bằng màu hay nền: luôn có thêm hình (gạch chân, thanh dọc, icon) hoặc chữ, vẽ bằng `border`/`outline` để còn thấy ở chế độ tương phản cao.

Bổ sung sau đợt nâng cấp các màn (UNI-2581, 2026-11-15):

- **Thanh lọc ở khung hẹp** (đặt `@container` lên thẻ lọc): ô tìm kiếm chiếm cả hàng; các ô chọn xếp hai cột (một cột khi thẻ hẹp hơn khoảng 300px); ô đánh dấu và nút Xóa bộ lọc chung một hàng tự xuống dòng. Từ bề rộng mà cả dải vừa một hàng, trở lại dải `flex-wrap` như trên máy tính. DOM và thứ tự Tab giống nhau ở mọi bề rộng. Hiện có hai bản: `FILTER_FORM`/`FILTER_SEARCH`/`FILTER_SELECT`/`FILTER_TOGGLES` (`features/users/components/list-filters.ts`, Tài khoản và Lớp học) và `FILTER_GRID` (`features/rbac/styles.ts`); màn mới dùng bản của Tài khoản, khi có màn thứ ba thì chuyển thành thành phần chung của kit.
- **Mã và định danh dài** (mã quyền, mã danh mục) xuống dòng ở bất kỳ ký tự nào (`wrap-anywhere`), không cắt bằng dấu ba chấm.
- **Lưới tự chia cột** dùng `minmax(min(X, 100%), 1fr)` để ô co lại khi vùng chứa hẹp hơn X, không tràn.
- **Thanh bước ở khung hẹp:** bước đang làm có tên và giãn ra, các bước khác chỉ còn số (tên vẫn có cho trình đọc màn hình).
- **Phần tử không tự truy vấn được chính nó:** `@container` đặt trên phần tử cha của khối cần đổi bố cục.

- **Vòng focus** luôn lấy từ `focusRing` / `focusRingInset` của kit (xuất từ `@thi360/ui`), không viết tay `focus-visible:ring-*`. Tắt viền ngoài bằng `outline-hidden`, không bằng `outline-none` (mục 8).
- **Thông báo cho trình đọc màn hình:** kết quả của thao tác không đồng bộ (số kết quả sau khi lọc/tìm, sắp xếp, số dòng chọn, kết quả kiểm tra tên đăng nhập, bắt đầu/kết thúc một tác vụ dài) đi qua **một** `LiveStatus` cho mỗi khu vực, luôn có mặt trong DOM, chỉ đổi `message`. Không làm bộ đếm tiến độ đọc lên từng bước.
- **Tiến độ** dùng `<progress>` gốc của trình duyệt, tô bằng token.
- **Mỗi trang có tiêu đề tab riêng** theo mẫu "‹trang› · Thi360" (trang chi tiết: "‹đối tượng› · ‹mục› · Thi360").
- **Một `<main>` mỗi trang.** Trang trạng thái (403, 404) hiện trong khung admin dùng `StatusPage embedded`; `EmptyState` chọn cấp tiêu đề bằng `headingLevel` cho đúng thứ bậc của trang.
- **Lỗi lưu dưới dạng mã hoặc khóa dịch**, dịch lúc hiển thị, để lỗi đang hiện đổi theo ngôn ngữ vừa chọn.
- **Nút bật/tắt** nêu trạng thái **một lần**: hoặc nhãn hành động đổi theo trạng thái ("Chuyển sang chế độ tối"), hoặc nhãn cố định kèm `aria-pressed`, không dùng cả hai. Thành phần chung dùng kiểu nhãn đổi theo trạng thái.
- **Vùng xem trước chỉ để nhìn** (xem trước giao diện) mang `inert` và `aria-hidden`, không nhận focus.
- **Trang đổi mật khẩu** mở từ menu tài khoản dùng `?source=account-menu` để hiện lối "Quay lại"; luồng bắt buộc đổi mật khẩu không có lối này.
- **Menu tài khoản** (nút avatar ở thanh trên, cả hai web) chỉ chứa thông tin tài khoản, Đổi mật khẩu và Đăng xuất; không lặp mục đã có trên thanh điều hướng (Bài thi của tôi, Trang quản trị khi đang ở web quản trị). Ngoại lệ: tài khoản quản trị ở web học viên không có thanh điều hướng nên menu giữ mục "Trang quản trị". **Web học viên (UNI-3149, 10/12):** thanh điều hướng gồm Bài thi của tôi, Lịch sử, Phân tích luyện thi (`/history/analysis`, mục riêng, không còn là tab trong Lịch sử), Đơn của tôi; **Hồ sơ** nằm trong menu tài khoản (mục đầu, chỉ học viên), kèm Hỗ trợ, Đổi mật khẩu, Đăng xuất. Mục đang chọn là mục có đường dẫn khớp dài nhất.

### 5.14 Màn đợt 2: Ngân hàng câu hỏi, Bài thi và Hàng chờ chấm (API thật)

Từ QA đợt 2 (UNI-2621) Ngân hàng câu hỏi, Nhập câu hỏi và Bài thi chạy trên API thật; tới đợt 3 (FA-4), Hàng chờ chấm (`/grading`) cũng đã nối API thật, toàn bộ cờ và lớp dữ liệu mẫu đã được gỡ bỏ hoàn toàn.

- **Bảo vệ theo quyền:** các trang nằm sau `PermissionGate` (`features/session/permission-gate.tsx`) ở `layout.tsx`: `/questions` cần `QUESTION.VIEW`, `/exams` cần `EXAM.VIEW`, `/grading` cần `GRADING.VIEW`. Thiếu quyền thì hiện trang 403.
- **Dữ liệu:** giao diện chỉ gọi hook trong `features/<x>/queries.ts`; hook gọi `features/<x>/api.ts` qua `@thi360/api-client`, kiểu trong `types.ts` là bí danh của client; mọi lệnh ghi câu hỏi và cấu trúc gửi `expectedRevision` (lệch thì trả 412 `QUESTION_REVISION_CONFLICT` hoặc `EXAM_REVISION_CONFLICT`); kiểm thử đơn vị dùng client giả (`src/test/fake-api.ts`, dự án vitest `fake-client`).
- **Bốn trạng thái:** mỗi màn có đủ bốn trạng thái tải đầu, rỗng, lỗi, có dữ liệu (kèm trạng thái ngoại tuyến theo mục 5.9).
- **Mã quyền:** menu và trang dùng `QUESTION.VIEW`, `EXAM.VIEW`, `GRADING.VIEW`; các thao tác ghi kiểm tra theo `QUESTION.MODIFY`, `EXAM.MODIFY`, `EXAM.PUBLISH`, `GRADING.MODIFY` (backend trả 403 khi thiếu quyền).
- **Menu ⋯ danh sách Bài thi** (`/exams`, `ExamListRowActions`, `UNI-3122`): gồm các lối mở nhanh (Thông tin chung, Cấu trúc và ma trận, Thông tin bán, Kiểm tra và xem trước, Phiên bản và công bố), tiếp theo là đường ngăn cách và nhóm hành động nguy hiểm: **Ngừng bán** (hiện khi bài đang `PUBLISHED` và có `EXAM.PUBLISH`) và **Xóa bài thi** ở cuối cùng (hiện khi có `EXAM.MODIFY`). Bài chưa từng công bố và chưa phát sinh lượt thi học viên, đơn/mục đơn, giao lớp hay bộ đề (`deletable = true` từ danh sách) cho bấm mở `ConfirmDialog` kiểu nguy hiểm nêu tên + mã bài và "không hoàn tác", xóa xong báo toast và làm mới danh sách (chuyển focus về ô tìm kiếm). Bài không đủ điều kiện (`deletable = false`) vẫn hiện mục **Xóa bài thi** ở trạng thái tắt kèm dòng lý do ngắn (`deleteBlockReason`: vd. "Bài đã công bố, chỉ ngừng bán được", "Đã có lượt thi của học viên", "Đã có đơn hàng liên quan", "Đã giao cho lớp học", "Đang nằm trong bộ đề"). Mở đường dẫn `/exams/[id]` của bài đã xóa trả 404 và hiện trạng thái Không tìm thấy bài thi.
- **Trang soạn bài thi** `/exams/[id]` có khung chung `ExamEditorLayout` (tiêu đề, chip trạng thái, dải tóm tắt `<dl>`, `NavTabs` sáu trang con: `/exams/[id]`, `/structure`, `/scoring`, `/listing`, `/review`, `/versions`). Trang con đọc bài thi bằng `useExam(id)`.
- **Bước 3 Thiết lập điểm** (`/exams/[id]/scoring`, `UNI-3061` / `UNI-1744 v2`, `features/exams/scoring/`): biểu điểm của đề là nguồn điểm duy nhất theo mô hình **Mặc định loại đề + Ghi đè 3 tầng** (Loại đề → Môn trong đề → Phần của môn; không ghi đè cấp dòng/câu; câu chùm tính điểm trên từng câu hỏi con theo đúng dạng). `ExamScoringView` có đủ bốn trạng thái (đang tải `Skeleton`, lỗi, xung đột phiên bản 412, chỉ đọc khi thiếu `EXAM.MODIFY`). `ScoringEditor` dùng bố cục **3 cột** trên màn hình rộng (xếp dọc trên màn hẹp):
  - **Cột trái:** thẻ Tổng quan bài thi (loại đề, cách thiết lập `Theo từng môn` / `Theo phần`, số môn/phần, số dạng câu — chỉ xem từ bước 1–2) và danh sách môn/phần (mỗi mục hiện tổng điểm/thang `xanh`/`đỏ`, số câu, nhãn `Có ghi đè`, `Lệch thang`, `Cần rà soát`).
  - **Cột giữa, trên:** bảng Quy tắc mặc định của loại đề (chỉ liệt kê các dạng câu thực sự xuất hiện trong cấu trúc đề, tính cả phần tự chọn / các nhánh) kèm trạng thái dữ liệu 3 mức (`Chính thức` `success` / `Quy ước` `warning` / `Chưa xác định` `danger`), nhãn mẫu dùng lại (vd. `Đúng/Sai bậc thang BGD 2025` dùng chung THPTQG & SPT), số môn/phần đang dùng và đang ghi đè, nút `Sửa` mở `RuleEditorDrawer`.
  - **Cột giữa, dưới:** bảng điểm của môn/phần đang chọn có công tắc `Điểm mỗi câu` / `Tổng điểm phần` (nhập thẳng tổng phần, hệ thống tự chia đều cho số câu), cột Quy tắc hiện rõ nhãn `Kế thừa` (`neutral`) hoặc `Ghi đè` (`info`) kèm dòng so sánh `Mặc định: …`, nút `Đã kiểm tra` cho mục `Cần kiểm tra lại`, nút khôi phục từng mục; hàng chân bảng hiện tổng điểm so với thang (`xanh` khi khớp, `đỏ` kèm chênh lệch khi lệch). Bên dưới có khối mở rộng Band theo điểm (`ScoringSettingsCard`, điểm cuối là tổng chính xác không làm tròn) và Chấm thử cả bài (`ScoringTrialCard`).
  - **Cột phải:** Kiểm tra tự động (tổng điểm từng môn/phần khớp thang, số câu khớp bước 2, mọi dạng câu có quy tắc, đếm số quy tắc Quy ước / Chưa xác định, danh sách môn/phần lệch thang click để nhảy tới) và Thao tác nhanh (`Sao chép quy tắc sang môn/phần khác` mở `CopyUnitDialog` chọn nhiều đích, `Khôi phục toàn bộ về mặc định` mở `RestoreDialog` xem trước trước khi xác nhận, nút `Hoàn tất bước 3` khóa khi còn lệch thang hoặc thiếu quy tắc).
  - **Ngăn trượt Sửa quy tắc** (`RuleEditorDrawer`, `Drawer` từ `@thi360/ui`): phạm vi cố định theo nơi bấm `Sửa` và hiển thị bằng một dòng chữ chỉ đọc (`Phạm vi: Mặc định của loại đề …` khi bấm ở bảng Quy tắc mặc định, `Phạm vi: Chỉ phần …` khi bấm ở dòng của bảng điểm phần; không có radio chuyển phạm vi), chọn Mẫu dùng lại (kèm checkbox cập nhật đồng bộ toàn mẫu dùng lại khi sửa mặc định loại đề), phương thức chấm (`Điểm cố định`, `Bậc thang theo số ý đúng`, `Điểm đều mỗi ý`, `Đúng hết mới có điểm`, `Nhiều đáp án`, `Chấm tay`; không có tùy chọn làm tròn và đã bỏ `IRT`), khối Nhiều đáp án gồm bảng điểm tách riêng cho câu 2/3/4 đáp án đúng + nút `Chia đều theo tỷ lệ` + 2 chính sách xử lý chọn sai (`Trừ X điểm cho mỗi đáp án sai chọn thêm` với `0 < X ≤ điểm tối đa mỗi câu` và `Chọn bất kỳ đáp án sai nào → 0 điểm câu`; điểm câu luôn không âm, không còn phương án `Không trừ` hay công tắc chặn dưới 0), trạng thái dữ liệu & nguồn và dòng thông báo `Còn thiếu: …` khi chưa đủ tham số (không có khối `Xem thử chấm ngay`). Ô điểm `DecimalInput`: tối đa 4 chữ số lẻ, nhận phẩy hoặc chấm, ô trống là "chưa khai báo" khác 0.
  - **Bước Kiểm tra** có `ScoringReviewSummary` (bảng tổng điểm/thang từng môn/phần, số ghi đè, cảnh báo Quy ước/Chưa xác định, liên kết về bước 3); hộp thoại Công bố báo `EXAM_SCORING_INCOMPLETE` khi thiếu quy tắc hoặc còn `Cần kiểm tra lại`. Bước Cấu trúc không còn điều kiện Điểm/câu hay bảng điểm Đúng/Sai; nút tiếp của bước Cấu trúc là "Tiếp tục: Thiết lập điểm".
  - **Quyết định thiết kế đã đối chiếu nguồn (`UNI-1744 v2`, mục 9):** (1) Ghi đè 3 tầng `Phần của môn > Môn > Mặc định loại đề`, không có cấp nhóm/dòng/câu, đã bỏ hoàn toàn cấp `ROW` và code phục vụ cấp dòng (`doc` mục 4, 5.5; chốt người dùng 08/12); (2) SPT giữ nguyên thang tính từ phần thực làm V1 (`7` điểm mỗi môn, Hóa `8`, Ngữ văn Đọc hiểu `3`), không quy về 10 (`uninote-pbi04-cau-truc-sp2e-spt.md` mục 11–12, `old.md`); (3) Không có tùy chọn làm tròn (`1744-ba-decisions.md` mục 3); (4) H-SCA nhiều đáp án là `Chính thức`: đúng duy nhất 1 phương án = nửa điểm, đủ = tối đa, mọi trường hợp khác = 0 (`ZERO_QUESTION`, `1744-ba-decisions.md` mục 2); (5) SP2E Toán nhiều đáp án để `Chưa xác định` để người soạn tự nhập (`1744-ba-decisions.md` mục 2); (6) Trừ điểm khi sai mặc định `0` cho mọi loại đề (`doc` mục 5.5, `2026-11-16-mockup-7-ky-thi.md`, `1744-ba-decisions.md` mục 1 cho BCA `Chính thức`); (7) H-SCA Tiếng Anh dùng `BY_PART`: tách `Nghe` (35) và `Đọc` (40) thành hai phần tính và hiển thị điểm riêng, không gộp tổng hay quy đổi thành thang 10 chung (`uninote-pbi04-cau-truc-hsca.md`, `old.md`); (8) Trạng thái dữ liệu 3 mức (`Chính thức`/`Quy ước`/`Chưa xác định`) và giữ `Cần kiểm tra lại` chặn công bố (`doc` mục 3, `1744-ba-decisions.md` mục 7); (9) Bỏ hoàn toàn phương thức `IRT` (BA chốt 09/12): V-ACT dùng `FIXED_POINTS` 10 điểm/câu theo thang đã có (1.200 toàn bài: 600 / 300 / 300).
- **Chọn kiến thức (MAPID):** dùng `KnowledgePickerDialog` (`features/content/components`) cho mọi nơi chọn nút của cây Cấu trúc kiến thức; câu hỏi tick được từ cấp Kiến thức hoặc nút lá ở cấp cao hơn (`isAttachableKnowledge`, `UNI-2913`) và có một kiến thức chính, phạm vi khối của bài thi cho tick cả Chương và Bài (`selectableLevels`, `withPrimary={false}`). Nơi gọi giới hạn được cây: `withinNodeIds` chỉ giữ nhánh nằm trong các nút đó (tổ tiên hiện để dẫn đường, không tick được), `excludedNodeIds` ẩn nút cùng nhánh con; quy tắc MAPID của nhóm HSA dùng để chỉ hiện nút trong nguồn toàn môn và ẩn MAPID chỉ được ở nhóm khác (`UNI-2824`).

Quy ước rút ra khi làm các màn đợt 2 (UNI-2590), áp dụng cho mọi màn sau:

- **Tạo đối tượng có nhiều phần** (cấu trúc, phân bổ, nhiều quy tắc phụ thuộc nhau, ví dụ Tạo bài thi `/exams/new`) dùng **trang riêng**, không dùng hộp thoại: các khối đánh số theo thứ tự nhập, cột **Tóm tắt** bên phải dính khi cuộn (xuống dưới biểu mẫu khi khung hẹp) gồm các con số tính trực tiếp và danh sách "Cần xử lý" mà mỗi mục đưa focus tới ô lỗi. Hộp thoại chỉ cho biểu mẫu ngắn (mục 5.10).
- **Đổi lựa chọn nạp lại cấu trúc mẫu:** ở trang Tạo bài thi (bước 1), đổi kỳ thi, phạm vi, phần, môn hoặc cách dựng bài áp dụng và nạp lại bảng tổng quan từ mẫu mặc định ngay lập tức (không hiện dải xác nhận trong trang, UNI-3060 / 1769); ở Thông tin chung (lưu thay đổi phạm vi bài đã có) và bước Cấu trúc (`StructureVersionPicker`) vẫn dùng hộp thoại liệt kê các phần sẽ nạp lại (`ReloadStructureDialog`) trước khi ghi đè cấu trúc đã lưu.
- **Danh sách có trạng thái** (Ngân hàng câu hỏi): dải trạng thái kèm số lượng mỗi trạng thái đứng đầu thanh lọc; bộ lọc ít dùng gom vào "Bộ lọc khác"; bộ lọc đang áp dụng hiện thành chip "Đang lọc" bỏ được từng cái, kèm "Xóa tất cả bộ lọc". Mọi bộ lọc nằm trên URL.
- **Thanh lọc của mọi màn danh sách admin** (UNI-3056): cùng kiểu Ngân hàng câu hỏi. Bộ lọc chính (trạng thái) là dải `StatusFilterTabs` (`apps/web-admin/src/components/list-filter/status-filter-tabs.tsx`: radio thật có legend, nền `bg-subtle`, mục chọn nền `bg-surface` kèm gạch chân, số đếm khi API có) đứng đầu thẻ lọc; nhóm lọc khác là `Select` trong `FormField` cùng hàng với ô tìm, không có hàng chip lọc thứ hai (màn danh sách admin không dùng chip lọc viên thuốc của 5.3). Ô tìm kiếm rộng tối đa 300px khi khung rộng (`FILTER_SEARCH`), cả hàng khi khung hẹp.
- **Trang chi tiết có trang con** (câu hỏi: Nội dung, Xem trước, Nơi đang dùng, Lịch sử phiên bản; bài thi: năm trang con) dùng layout chung của đoạn đường dẫn (nhóm route như `questions/[id]/(detail)/layout.tsx`) và `NavTabs`; trang Sửa nằm ngoài nhóm để không có thanh tab.
- **Luồng nhiều bước** (Nhập câu hỏi từ tệp, Cấp tài khoản hàng loạt): đổi bước thì focus về tiêu đề bước; lỗi chặn bước tiếp hiện thành bảng tóm tắt lỗi nhận focus; báo cáo lỗi tải về là CSV tạo ở trình duyệt.
- **Cột của `Table` phải ổn định** (`useMemo` hoặc khai báo ngoài component): mảng `columns` mới ở mỗi lần render làm bảng dựng lại ô, mất focus và hỏng việc trả focus khi đóng hộp thoại. Trạng thái của dòng (đang chạy, đang chọn) đưa vào ô qua context hoặc dữ liệu dòng, không qua closure của `columns`.

Quy ước thêm ở đợt 7 kỳ thi và chấm tự luận (UNI-2599):

- **Câu chấm tay:** câu và khối dạng Tự luận mang nhãn "Chấm tay" (icon kèm chữ, không chỉ màu) ở mọi nơi hiện câu: soạn, chi tiết, khối của cấu trúc, xem trước, phiên bản. Lượt thi còn câu chưa chấm ghi "Chờ chấm" (tiếng Anh "Awaiting grading"; mã trạng thái là `PENDING_REVIEW`), có điểm tự luận rồi mới ghi "Đã chấm" (`SCORED` trên `web-student` `/result`, `/history` và tab Hồ sơ học tập admin; chip trạng thái `SCORED` trên bảng quản trị `/attempts` của `web-admin` ghi "Đã có điểm").
- **Chờ chuyên gia xác nhận:** số liệu chờ chuyên gia (số câu tổ hợp QDA, BCA do tổ hợp sinh hoặc mới sửa, năm cấu trúc khác năm ma trận) hiện chip trạng thái "Chờ chuyên gia xác nhận" kèm nút "Xác nhận"; xác nhận xong chip đổi thành "Chuyên gia đã xác nhận". Kiểm tra cấu hình chặn công bố khi còn mục chờ. Cách chia 17–17–16 của phương án Khoa học HSA đã có quy định (B10) nên không mang chip này.
- **Thời lượng chung:** bài dùng một thời lượng cho cả bài thì phần không có ô thời lượng; chỗ hiện thời lượng phần ghi chữ chỉ đọc "… phút, dùng chung cả bài", danh sách ghi "… phút chung".
- **Ô điểm tiêu chí chấm** (câu Tự luận): mỗi ô là một ô nhập số nhận dấu phẩy hoặc dấu chấm; dòng tổng chỉ cộng điểm tiêu chí. Từ `UNI-3061` câu hỏi không còn điểm: biểu mẫu, chi tiết, danh sách và nhập tệp không có ô/cột Điểm, bảng điểm Đúng/Sai, điểm ô trống hay điểm cặp; điểm đặt ở bước Thiết lập điểm của bài thi.
- **Chọn tệp:** không để lộ nút chọn tệp gốc của trình duyệt (chữ theo ngôn ngữ trình duyệt). Ẩn `input type="file"` bằng `sr-only` + `peer`, dùng `label` mang `buttonVariants` của kit làm nút, kèm dòng tên tệp đã chọn hoặc "Chưa chọn …"; vòng focus lấy từ `peer-focus-visible`.
- **Màn chấm** (`/grading/[attemptId]`): đề và bài làm bên trái, tiêu chí chấm bên phải, xếp chồng khi khung hẹp (`@4xl`); thanh câu hỏi có điểm tạm từng câu; hoàn tất chấm hỏi xác nhận trong trang và đưa focus tới ô thiếu điểm đầu tiên.

Quy ước thêm ở ma trận theo môn và bước 1 theo phạm vi (UNI-2613):

- **Bước 1 Tạo bài thi** chọn Phạm vi bài thi (Toàn bài, Theo phần, Theo môn; kỳ thi chỉ có một phạm vi thì hiện một dòng chữ thay nhóm radio), rồi Phần thi (Theo phần) hoặc Môn (Theo môn), có Hướng dẫn làm bài (trình soạn `RichTextEditor`, không nhận ảnh, mục 5.15). Không có ô chọn mẫu hay năm: hệ thống nạp mẫu mới nhất và không hiện dòng "đã nạp mẫu", năm cấu trúc, năm ma trận, chip phiên bản hay hộp "Lưu ý của mẫu"; phiên bản năm chọn ở bước Cấu trúc. `TemplateNotes` chỉ còn cảnh báo năm cấu trúc khác năm ma trận (kèm ô xác nhận chuyên môn ở Thông tin chung). Tab Thông tin chung có lại bảng "Cấu trúc tổng quan" sửa được như bước 1, dựng từ cấu trúc đã lưu (`ExamOverviewTable`, cùng `validateOverview`): Lưu ghi cấu trúc trước (`PUT /exams/{id}/structure`, `expectedRevision` của cấu trúc) rồi mới ghi thông tin (`PATCH /exams/{id}`); PUT lỗi thì không gửi gì khác và giữ giá trị đã gõ, PATCH lỗi sau PUT thành công thì báo phần nào đã lưu. Bảng không tự đổi số câu của khối lấy câu hay ma trận (bước Cấu trúc báo lệch); mẫu khóa số câu thì ô số câu chỉ đọc; đang chờ xác nhận đổi phạm vi thì bảng hiện số của mẫu mới, chỉ đọc. Từ `UNI-3146` (uniworkos 1803), mục `3 Cấu trúc tổng quan` bỏ dòng phụ giải thích chung ("Số lấy từ mẫu mặc định / cấu trúc đã lưu…"), chỉ giữ ghi chú ngắn khi thật sự cần (bài ôn, xem trước đổi phạm vi, không có mẫu). Khi bài có từ 2 phần trở lên, đầu mục có công tắc `"Chia đề thành nhiều phần"` (`Switch` của `@thi360/ui`): bật = thi tuần tự từng phần (`SEQUENTIAL`, giữ đồng hồ theo phần hoặc đồng hồ chung mặc định của kỳ), tắt = gộp một bài (`FREE` + `SHARED`, một đồng hồ chung bằng tổng thời lượng các phần và ẩn cột thời lượng từng phần); mặc định giữ hành vi từng kỳ (`THPTQG` tắt, các kỳ khác bật), riêng `HSA FULL` và `QDA FULL` khóa bật kèm lý do vì có phần tự chọn mở sau khi bắt đầu làm bài.
- **Bước Cấu trúc:** ô "Phiên bản cấu trúc" (`StructureVersionPicker`) nằm trong thẻ tổng hợp, chỉ hiện khi có mẫu khớp bài; một phiên bản thì khóa ô. `SP2E`, `SPT` (UNI-2876) và `HSCA` (uniworkos 1762) không có khối này cùng ghi chú của mẫu: bài theo mẫu mặc định của kỳ. Khối "Ví dụ chấm" (`ScoringExamples`) chỉ còn ở `VSAT`. Mỗi phần có Quy tắc tham gia (làm tất cả, hoặc chọn k phương án), Số câu trên đề, Số câu phải làm (mặc định bằng số câu trên đề) và Điểm tối đa của phần để trống được.
- **Biểu mẫu theo môn (`subject-forms`):** `selection.ts` chọn dạng hiển thị theo thứ tự ưu tiên: bài `buildMode === "REVIEW"` (bài ôn theo môn, uniworkos 1771) tra biểu mẫu bằng mã kỳ giả `REVIEW_FORM_KIND` (`formKindCode`), luôn ra mục của Toán HSA (`MT`, khối `MatrixFormHsa`) cho mọi kỳ và mọi môn; đầu màn có `ReviewSettingsFields` (`[data-testid="review-settings"]`): Mục tiêu số câu (`SubjectTargetField`), Thời lượng (phút) và Thang điểm. Bước 1 của bài ôn không có bảng Cấu trúc tổng quan, không gửi thời lượng, thang điểm. Thời lượng chung (bài `SHARED`) và thang điểm là thông tin bài: `ExamStructureView` gửi `PATCH /exams/{id}` trước rồi `PUT` cấu trúc với revision mới, cùng một nút Lưu; bài `PER_PART` ghi thời lượng vào phần của bản nháp. Section thiếu hoặc ngoài bảng ánh xạ mở `MD` (`ExamStructureSubjectPanel` + `BlockEditor`, không hiện thông báo), cặp `(kindCode, subjectCode)` bị tắt mở `MD`, cặp đã bật kiểm tra `fitsForm` — không vừa thì lùi về `MD` kèm `FullFormNotice`, đạt hết mới mở biểu mẫu gọn (`MT` hoặc `DS`). `registry.ts` đăng ký 80 cặp chuẩn trên 10 kỳ thi (`HSA`/`QDA` mỗi loại 6 `MT` + 2 `DS`; `BCA` 7 `MT` + 1 `DS`; `VACT` 4 `MT`; `SP2E` 7 `MT` + 2 `DS`; `SPT` 10 `MT` + 2 `DS`; `THPTQG` 10 `MT` + 2 `DS`; `HSCA` 4 `MT` + 2 `DS`; `VSAT` 8 `DS`; `TSA` 5 `MT`; toàn bộ đang bật); tra theo đúng mã môn, không có alias (2026-12-07, UNI-3066: `TIN`, `GDKTPL`, `CNCN`, `CNNN` đã gộp vào `INFORMATICS`, `ECON_LAW`, `TECH_INDUSTRY`, `TECH_AGRICULTURE`). Lựa chọn biểu mẫu được ghim theo phiên tại `ExamStructureView` (`selectAllSubjectForms` sau `normalizeHsaParts`, giữ ở `pinnedForms`), chỉ tính lại khi mở/tải lại đề, bấm Hủy thay đổi (hoặc Bỏ thay đổi trong hộp thoại rời môn, `discardAll`) hoặc xác nhận đổi phiên bản cấu trúc (`StructureVersionPicker`). `raw-input-store.ts` giữ trạng thái đang gõ (số đang nhập dở, ô không hợp lệ); `hasUnsavedChanges = draftDirty || rawEntries.length > 0` (bài ôn: thêm thời lượng, thang điểm đã sửa chưa lưu) chi phối `beforeunload`, `useUnsavedChangesGuard`, hộp thoại rời môn (`ExamStructureLeaveDialog`), khóa nút Hủy thay đổi/Lưu và chặn refetch nền ghi đè bản nháp (chỉ `draftDirty` điều khiển `describeStructureChanges` và gửi `PUT`). Mọi thao tác Lưu, Lưu và chuyển, tự động lưu, Kiểm tra và Tiếp tục gọi `formBlockingIssues` quét toàn bộ môn `MT`/`DS` (kể cả môn đang đóng, trừ `DEFAULT`); khi có lỗi, `navigation.ts` (`formTarget` + `focusFormTarget`, dùng `ROW_TARGET_EVENT` để mở trình sửa dòng `DS`) điều hướng và đưa focus tới ô lỗi đầu tiên (nếu phát sinh từ hộp thoại rời môn thì chờ bấm "Ở lại" qua `pendingBlockedIssue`). Tên/chuỗi do người dùng hoặc mẫu đặt được bọc `ExamName` / `[data-exam-content]` (kèm `aria-labelledby` tại `labelBeforeName`/`richNodes` để tách khỏi nhãn giao diện).
- **Khung và tiêu đề khối cùng cấp ở bước 2 (`StructureSectionCard`, `UNI-3109`):** mọi khối cùng cấp trong bảng cấu hình môn ở bước 2 (cả `MT`, `DS` và `MD` trên cả 10 dạng đề và bài ôn) dùng chung một quy ước: **tiêu đề nằm trong khung thẻ** (`rounded-lg border border-border bg-surface overflow-hidden`, dải đầu `border-b border-border bg-subtle/40 px-4 py-3`) và **đánh số theo thứ tự hiển thị** bằng huy hiệu tròn `StepNumberBadge` (`bg-primary-subtle text-primary tabular-nums`, `aria-hidden="true"`). Cụ thể: `MT` gồm `1` Cấu trúc thành phần câu hỏi → `2` Phạm vi kiến thức (hoặc Phạm vi và chỉ tiêu chủ đề ở đề cũ) → `3` Khối lớp và độ khó (gồm hai thẻ con `3A` Khối lớp, `3B` Độ khó; riêng môn ẩn Khối lớp hoặc Khối lớp tùy chọn chưa bật thì gộp phẳng thành một thẻ `3` Độ khó kèm công tắc áp dụng và nút `+ Thêm điều kiện` nếu tùy chọn ngay trên dải đầu, không lặp tiêu đề hay viền lồng nhau); `DS` gồm `1` Các dòng lấy câu → `2` Phạm vi kiến thức → `3` Phân bổ đối chiếu (tùy chọn) (`<summary>` là dải đầu trong khung mang số `3`); `MD` gồm `1` Chỉ tiêu cấp môn → `2` Nhóm lấy câu. Các khối con nằm trong một khối đã đánh số (như bảng con của `1 Chỉ tiêu cấp môn` ở `MD`, hoặc `Nguồn chùm` của BCA Sử) không đánh số cấp ngoài.
- **Biểu mẫu Ma trận môn (`MT`, `[data-form-kind="MATRIX"]`):** dựng bởi `matrix-form.tsx` cho `HSA` (`TOAN`, `LY`, `HOA`, `SINH`, `SU`, `DIA`), `QDA`, `BCA` (`TOAN`, `SU`, `LY`, `HOA`, `SINH`, `DIA`, `ANH` từ uniworkos 1729 không khai khối lớp), `VACT` (`TOAN`, `VIETNAMESE`, `ANH` từ uniworkos 1766 không khai khối lớp, `SCIENTIFIC_THINKING` từ uniworkos 1767: hai mục Logic và phân tích số liệu, Suy luận khoa học, mỗi mục một dòng chùm cỡ cố định), `SP2E`/`SPT`/`THPTQG`/`HSCA` (mọi môn ngoài Văn, Anh dùng chung `MatrixForm` + `MatrixFormHsa` với `defaultEnforcement: "REQUIRED"` — không nhập %, không khóa theo mẫu — uniworkos 1760, 1761, 1769) và `TSA` (cả 5 môn `TOAN`, `VAN`, `LY`, `HOA`, `SINH` như Toán HSA, riêng Đọc hiểu `VAN` ẩn Khối lớp — uniworkos 1764; menu thêm dòng và ô đổi loại câu lọc theo `structureRules.answerTypes` của kỳ cộng `QUESTION_SET` nên không chào các dạng máy chủ từ chối — UNI-3060 / 1769). Biểu mẫu gồm: (a) `MatrixStructureBlock` (`[data-form-field="STRUCTURE"]`, không còn dải "Tóm tắt theo định dạng" dưới bảng từ UNI-3109; mỗi dòng `QUESTION_SET` có thêm ô chọn `Loại câu con` dùng chung `ChildAnswerTypeSelect` với `BlockEditor` và `RowEditor`, danh sách từ `CHILD_QUESTION_TYPES` lọc theo `rules.answerTypes` gồm Không giới hạn dạng / Một đáp án / Trả lời ngắn / Đúng/Sai, ghi vào `block.childAnswerType` và dọn thuộc tính không tương thích + đồng bộ `answerQuotas` — UNI-3110; `writeStructure` cập nhật theo `id` nhóm không tạo/xóa nhóm dù số câu về 0 và chỉ tính lại `answerQuotas` theo đúng dạng đã lưu khi sửa cấu trúc): với `HSA`/`QDA`/`BCA`/`SP2E`/`SPT`/`THPTQG`/`HSCA`/`TSA` (`twoColumns = false`), các ô sửa gồm `Trắc nghiệm`, `Số chùm` (cố định `setSize`), `Điền đáp án`, kèm `Trắc nghiệm đơn` tự tính chỉ đọc; với `V-ACT` (`twoColumns = true`), hiển thị hai cột `Số câu` và `Tỷ lệ (%)` cho `Trắc nghiệm đơn` và `Câu con trong chùm` linh hoạt (`setCount=null, setSize=null` ở `V-ACT` Toán), kèm `Trắc nghiệm (gồm câu con)` tự tính chỉ đọc; chỉ nhóm chùm ở `BCA:SU` có `MatrixSetSource` ("Nguồn chùm") chỉ chọn nhãn (áp chung mọi dòng chùm đang bật của mục; `VACT` đồng bộ không hiện `Nguồn chùm` như `HSA`/`QDA`/`BCA` các môn còn lại theo uniworkos 1766); bỏ giới hạn mẫu R-12 cho `HSA`/`QDA` Khoa học (uniworkos 1769); (b) `MatrixDistributionBlock` cho Khối lớp và Độ khó theo `defaultEnforcement` của từng kỳ thi (mọi kỳ đều mở công tắc `"Áp dụng khi sinh đề"` để đổi `"Bắt buộc"` ↔ `"Chỉ đối chiếu"`, chiều chưa khai hiện `"Chưa khai báo"`, uniworkos 1769; `HSA`/`QDA`/`SP2E`/`SPT`/`THPTQG`/`HSCA` mặc định `"REQUIRED"`, `BCA`/`VACT`/`TSA` mặc định `"REFERENCE"`; `VACT` có 2 cột `Số câu`/`Tỷ lệ (%)` lưu `unit: "PERCENT"` cùng `percentsAreComplete`/`apportionByPercent`; V-ACT Tiếng Anh ẩn hoàn toàn Khối lớp và không có nút thêm khối lớp, V-ACT Tiếng Việt và Tư duy khoa học ẩn hàng Khối lớp mặc định trừ khi đã khai, đang nhập dở `GRADE:` hoặc chọn `"Khối lớp"` từ `+ Thêm điều kiện`, còn V-ACT Toán hiện `"Liên lớp"` `GRADE_MIXED`). Mọi môn `MT` (kể cả Sử, Địa của HSA/QDA/BCA/SP2E/SPT/THPTQG — thống nhất cùng component, không còn tiêu đề riêng "Mạch kiến thức …" hay khối "Đã phân bổ MAPID", UNI-3109) nhúng cùng một `MapidSection` (`MapidModeField` `"Không giới hạn MAPID"` / `"Theo ma trận MAPID"`, `MapidRulesTable` `[data-testid="mapid-rules-table"]` và `MapidRuleDialog`), đặt `"Phạm vi nguồn"` dưới từng vai trò và chỉ lùi về `KnowledgeScopeField` + `TopicQuotaTable` (truyền `hideGrade` theo `entry.hideGrade`) khi `mapidViewMode(section) === null`.
- **Biểu mẫu Danh sách dòng lấy câu (`DS`, `[data-subject-form="ROWS"]`):** `row-list-form.tsx` phục vụ các môn Văn & Anh (`HSA`/`QDA`/`SP2E`/`SPT`/`THPTQG`/`HSCA`), Văn (`BCA`), và các môn của `VSAT`. Bảng gọn trong `ScrollableTable` gồm 5 cột (`Thứ tự`, `Tên` `min-w-44` kèm phụ đề dạng/badge/`AudioChip`/`LockReason`, `Số lượng` `[data-row-figures]` gồm số ý Đúng/Sai, thang điểm và icon khóa, `Điều kiện`, `Thao tác` nút `Sửa` mở `[data-form-row-editor]` bên dưới bảng với `aria-expanded` và trả focus qua `rAF`; dòng tự luận của `BCA:VAN`, `THPTQG:VAN` cũng mở để sửa). Dòng hỗ trợ tiêu đề đoạn (`[data-form-segment]`, `ExamName`), danh sách slot từng chùm (`[data-form-slots]`), `[data-template-facts]`, `BlockSwitches` (trộn nếu `shuffleEditable`, tạm bỏ qua luôn bật/tắt tự do theo mục Phương án tự chọn & mở khóa mẫu bên dưới), nhập `%` bằng `CountPercentInput` (`COUNT_OR_PERCENT` trên tổng số câu của phần cho `VSAT`, cho phép tổng < 100%, kiểm nguyên chùm; `SP2E`, `SPT`, `THPTQG`, `HSCA` chỉ nhập số câu như HSA, uniworkos 1760, 1761) và trình đơn `+ Thêm điều kiện` (`BlockConditions`: `TAGS`, `Độ khó`/`Khối lớp` khi không bị R-11 ẩn → `block.matrix`, `Điều kiện từng chùm` → `slots`, `Theo vị trí câu con` → `childConditions` cho sửa ở `SP2E:ANH` và `VSAT:ANH`). `RowSplitPanel` chỉ bật cho `HSCA:ANH`, ẩn khi `units < 2`: chia theo các phần tử nguyên dương có tổng bằng số đơn vị gốc, dòng con đầu giữ `id` và `templateGroupCode`, sao chép `shuffleUnits` (kể cả `false`) cùng thông số chấm/dạng/chùm và giữ nguyên `audioRequirement` cấp phần. Người soạn có thể thêm, nhân bản, xóa dòng tự do ở biểu mẫu `DS` (uniworkos 1769, giữ ít nhất một dòng); xóa dòng bỏ cả quy tắc MAPID và chỉ tiêu chủ đề chỉ gắn dòng đó, tổng số câu lệch báo ở phần "Đã phân bổ", không chặn xóa. **Không gắn sẵn điều kiện (`rowsPlain`, uniworkos 1759, 1761):** ở `SP2E`, `SPT`, `THPTQG`, `HSCA`, dòng thêm mới không có điểm mỗi câu hay điều kiện nào (người soạn tự thêm điều kiện điểm, thang báo đổi khi có điểm), dòng con khi tách (`HSCA:ANH`) không mang nhãn, phạm vi của dòng cha nhưng giữ điểm và cách chấm. Kỳ khác giữ quy tắc cũ (dòng mới lấy điểm của dòng đang tính cuối; dòng con chép điều kiện của dòng cha). Mẫu dạng danh sách dòng của `SP2E`, `SPT`, `THPTQG`, `HSCA` không còn nhãn ở dòng và từng chùm (migration `V202612071200`); điều kiện vị trí do khuôn đề đặt (`VSAT:ANH`) giữ nguyên.
- **Phân bổ đối chiếu (`ReferenceBlock`, `[data-reference-block]`):** đặt ở đáy biểu mẫu `DS` trong `<details>` mặc định đóng (focusRing trên `<summary>`, tự mở khi `visiblePercentIssues.length > 0`). Mức áp dụng theo `defaultEnforcement` của từng kỳ, mọi kỳ đều mở công tắc `"Áp dụng khi sinh đề"` để đổi `"Bắt buộc"` ↔ `"Chỉ đối chiếu"` (uniworkos 1769; chip `"Chưa khai báo"` đến khi có ít nhất 1 ô mới hiện `"Chỉ đối chiếu"`/`"Bắt buộc"` kèm công tắc): `HSA`, `QDA`, `SP2E`, `SPT`, `THPTQG`, `HSCA` mặc định `REQUIRED`, còn `BCA`, `VSAT` (và `VACT`, `TSA` ở `MT`) mặc định `REFERENCE`. Môn tính theo lệnh (`PROMPT`, như `VSAT:TOAN`) và bài đa môn dùng `examQuotas` khóa công tắc áp dụng với lý do `LockReason` (`promptBasis`/`multiSubject`), dùng số lệnh làm mẫu số và hiện `"Chưa phân loại: N lệnh"` khi cần. Ô `%` lưu `unit: "PERCENT"` và chặn lưu nếu tổng ≠ 100% (`MATRIX_PERCENT`). Với `VSAT` có hàng Khối lớp (R-10), `+ Thêm điều kiện` trong `ReferenceBlock` mở `CombinedPreview` để xem trước trước khi xác nhận chuyển `SEPARATE` → `COMBINED` ở mức phần (`PART_LEVEL`), còn nút `"Bỏ kết hợp"` trong `CombinedTable` mở `CombinedPreview` để chuyển ngược `COMBINED` → `SEPARATE`. Với các kỳ cho nhập tỷ lệ (`VSAT`), `ReferenceBlock` hiện `TopicQuotaTable` bên dưới `ReferenceQuotas` chỉ khi môn còn dữ liệu MAPID cũ. Theo R-11 (ẩn khối lớp cho `HSA:ANH`, `VACT:ANH`, `TSA:VAN`; `SP2E`/`SPT`/`THPTQG` ở `SU`, `DIA`, `ECON_LAW`, `ANH`; `VSAT` ở `DIA`, `ANH`, `VAN`), mọi biểu mẫu `MT`/`DS`, `TopicQuotaTable` (`hideGrade`), `ReferenceBlock`, `ReferenceQuotas` và `RowEditor` đều ẩn trường Khối lớp nhưng bảo toàn giá trị khối lớp đã lưu khi ghi (màn Review, Xem trước và `MD` vẫn hiển thị).
- **Độ khó hai mức (UNI-2915, R-16):** ô độ khó của dòng hiện "Còn lại N câu", ô độ khó của môn hiện "Các dòng đã chia N câu" (`difficulty-budget-cells.tsx`). Ở bảng khối lớp × độ khó, dòng phụ này nằm dưới tên cột và tự xuống dòng trong bề rộng cột đang có (`BudgetColumnNote`), không làm cột rộng ra. Giá trị làm vượt số của môn không ghi vào bản nháp: chữ đang gõ giữ ở `raw-input-store`, lỗi tại ô nêu mức, số của môn và số đã chia, chặn lưu. Dữ liệu lệch có sẵn nằm ở "Lỗi cần xử lý" với "Đến vị trí cần sửa". Áp cho `DS`, `MT`, `MD`, ở cả mức Bắt buộc và Chỉ đối chiếu.
- **Thêm, xóa dòng Ngữ văn (UNI-2915, R-17):** môn `VAN` của 8 kỳ trước TSA (trừ V-ACT; TSA theo mục "Quy ước thêm ở đợt TSA" bên dưới) có "Thêm dòng" dưới bảng và nút xóa ở từng dòng. Điều khiển không dùng được giữ chỗ bằng `aria-disabled` kèm lý do (dòng đang tính cuối cùng, dòng tạm bỏ qua, đủ 30 nhóm); phần chỉ có tự luận tạm bỏ qua không có nút. Số câu của môn, phần, bài và thứ tự câu tự cập nhật; gạt "Tạm bỏ qua" khi môn có dòng "Lấy phần còn lại" thì số câu của môn đổi đúng số câu của dòng bị gạt, dòng "Lấy phần còn lại" không đổi (ES-D-11); gạt chính dòng "Lấy phần còn lại" thì số câu của môn giữ nguyên (R2-21). Thang của bài đổi theo thì màn báo ngay trong vùng `aria-live`: "Thang điểm của bài đổi từ 50 thành 51 khi lưu."
- **Bộ chọn MAPID (UNI-2915, R-18):** mọi môn của 10 kỳ ở `MT`, `DS`, `MD` (năm môn TSA đi luồng `ROW_RULES`) dùng `MapidModeField`, `MapidRulesTable`, `MapidRuleDialog` ở mức môn (nhóm là dòng). `VAN`, `ANH` có thêm bảng quy tắc trong màn sửa từng dòng, hộp thoại khóa ở dòng đó và cây giới hạn trong môn. Đề cũ còn phạm vi hoặc chỉ tiêu MAPID kiểu cũ giữ trình sửa cũ kèm nút "Chuyển sang quy tắc MAPID"; không chuyển tương đương được thì nút tắt và nêu lý do; không tự chuyển (trừ sáu môn `MT` của HSA có từ trước). Chỉ tiêu mạch chỉ đối chiếu không gắn MAPID hiện chỉ đọc.
- **Trạng thái khóa và lý do (`LockReason`, `EnforcementControl`):** mọi điều khiển bị khóa trên biểu mẫu theo môn gắn text giải thích qua `aria-describedby` (`LockReason`: `rowHasConditions`, `rowNoSetSize`, `rowOmitted`, `promptBasis`, `multiSubject`; ở `RowSplitPanel` khóa theo thứ tự ưu tiên `rowOmitted` > `rowNoSetSize` > `rowHasConditions`; không còn các lý do khóa theo mẫu `templateTotal`, `rowCounts`, `answerType`, `omitted` — xem mục Phương án tự chọn bên dưới), bổ sung cho năm tình huống khóa của `MD` nêu ở các mục dưới đây.
- **Thông báo lùi `MD` và danh sách đầy đủ các trường hợp còn dùng `MD` (`ExamStructureSubjectPanel` + `BlockEditor`):** khi một cặp chuẩn bị `fitsForm` từ chối, giao diện ghim về `MD` cho phiên đó và hiện `FullFormNotice` (`[data-testid="full-form-notice"]`, `data-reason`) với nguyên văn: `"Môn này đang dùng thiết lập đầy đủ vì có thiết lập mà biểu mẫu gọn không hiển thị được."` Toàn bộ các trường hợp còn mở `MD`: (1) bài ôn có dữ liệu mà mục Toán HSA không vừa (`fitsForm` từ chối, kèm `FullFormNotice`); (2) cặp `(kindCode, subjectCode)` ngoài 80 cặp chuẩn + 4 alias (kỳ thi/môn do quản trị viên thêm mới hoặc mã CL cũ — mở `MD`, không hiện `FullFormNotice`); (3) cặp chuẩn còn lỗi `fitsForm` theo R-2 (mở `MD` kèm `FullFormNotice`): `COMBINED_MATRIX` (trừ `VSAT` cho phép `COMBINED` ở mức phần), `COUNT_NULL`, `PERCENT_ENTRY`, `COUNT_BASIS`, `GRADE_REQUIRED_HIDDEN`, `ROLE_DUPLICATE`, `ROLE_UNKNOWN`, `BLOCK_MATRIX`, `BLOCK_TOPIC_QUOTAS` (ngoài `HSA`), `POSITION_CONDITION`, `SET_CONDITION`, `BLOCK_SCOPE_OR_TAGS`, `ANSWER_QUOTAS_SHAPE`, `SET_SIZE_MISMATCH`, `LIMITS_VIOLATED`, `ROW_CONDITION_UNSUPPORTED` (`childConditions` ngoài `SP2E:ANH`/`VSAT:ANH`/`TSA:VAN` hoặc `byCompetency` khác rỗng trên `DS`).
- **Đã phân bổ và còn thiếu** đứng cạnh từng chỉ tiêu (cột "Đã phân bổ", "Còn thiếu"; thiếu hiện màu cảnh báo kèm số, không chỉ màu). Câu con của chùm trừ vào chỉ tiêu dạng trả lời theo dạng của câu con; nhóm chưa xác định dạng được ghi riêng ("nhóm chưa xác định dạng") và lấp phần chỉ tiêu còn thiếu. Chỉ tiêu của môn Khoa học (HSA): mẫu khai mặc định theo số câu (`COUNT`) ở mức 17 câu (2B H3), và ô khai dạng trả lời vẫn cho đổi đơn vị Số câu hoặc Phần trăm (`setUnit` quy đổi theo số câu của môn, máy chủ giữ nguyên đơn vị đã lưu); "khai theo số câu" là mặc định của mẫu, không phải việc giao diện cấm. Mức 16 câu chỉ là lựa chọn của Sinh thử khi admin chọn một môn của phương án chọn môn (ô chọn số câu của môn ở tab Xem trước); cách chia 17–17–16 trên đề của học viên do máy chủ quyết định lúc sinh đề (2B H3), không qua ô này. Nút chọn trường hợp 16/17 và gợi ý khai theo % của màn môn chỉ còn hiện khi môn chọn có số câu rỗng và `countsByPick` có nhiều giá trị khác nhau (dữ liệu cũ); mẫu và dữ liệu mẫu đều ghi 17 nên không hiện.
- **Phương án tự chọn (`SUBJECT_CHOICE` / `BRANCH` / `SUBJECT`, uniworkos 1769):** ở Bước 2, người soạn sửa trực tiếp số môn học viên chọn (`chooseSubjects`, mặc định nạp từ mẫu) và số câu các môn được chọn (`countsByPick`) trên thẻ `SubjectChoiceOptions` (bảng môn hiển thị chỉ đọc số câu theo mức cao nhất của `countsByPick`, và màn môn không hiện `SubjectTargetField` cho `SUBJECT_CHOICE` để tránh ghi đè đều mọi môn); còn nhánh `BRANCH` và `SUBJECT` sửa trực tiếp số câu từng môn trên `PartOptions` cũng như tại `SubjectTargetField` (`MT`/`DS`). Sửa số câu phần tự chọn ở Bước 1 / Thông tin chung lan xuống các phương án và đồng bộ `questionCountOnPaper`/`questionCountRequired` (chỉ áp khi không có `codeSource`). Không còn khóa theo mẫu đối với nhóm tạm bỏ qua (`omittedLocked`/`OMITTED_BLOCK_LOCKED`), phần viết H-SCA/V-SAT hay lệnh cấm công bố theo mẫu (`publishable = false`/`TEMPLATE_NOT_PUBLISHABLE`): mẫu chỉ là mặc định tham khảo cho cả 10 kỳ thi. Không liệt kê 10 tổ hợp, không có hộp thoại sinh tổ hợp; QDA, BCA giữ màn tổ hợp gắn từ danh mục.
- **Điểm tạm chờ BA** (spec mục 12: môn nhận 16 câu khi cả ba môn tự nhiên, tính nút con của MAPID) nằm ở hàm riêng (`subject-choice.ts`, `subject-matrix.ts`), không rải trong giao diện.

Quy ước thêm ở FE-3b (giao diện ngân hàng câu hỏi theo UniNote 2026-11-16):

- **Xem trước câu hỏi** (`features/questions/preview`, tab Xem trước và mục "Xem trước" của menu dòng): câu hiện như học viên thấy trong **khung web** (cửa sổ trình duyệt, nội dung tối đa `max-w-3xl`) hoặc **khung điện thoại** (360px, `w-90`), chuyển bằng `Tabs` kiểu `segmented`. Bề rộng nội dung đo bằng container query của khung (`@container`), không theo cửa sổ admin. Phương án giữ thứ tự gốc (đảo thứ tự chỉ có ở lượt thi).
- **Chấm thử:** nút "Chấm thử" mới hiện đáp án đúng và điểm; đổi đáp án sau khi chấm thì kết quả cũ ẩn tới lần chấm sau. Mỗi ý (ô trống, mệnh đề, cặp ghép, câu con) ghi Đúng, Sai hoặc Bỏ trống bằng chữ kèm icon, không chỉ màu; điểm hiển thị đúng giá trị với tối đa 4 chữ số thập phân, không đệm số 0 cuối, dấu thập phân theo ngôn ngữ (`UNI-3077`). Câu Tự luận không có điểm tự động: hiện "Chờ chấm" và bảng đối chiếu bài làm thử với hướng dẫn chấm, tiêu chí và bài mẫu.
- **Cột nhiều dòng của tệp nhập** (Lựa chọn, Lựa chọn phải, Đáp án, Cách chấm, Tiêu chí chấm): mỗi mục một dòng trong ô; thiếu đáp án chỉ cảnh báo (câu vào Nháp), tham chiếu sai hoặc cách chấm sai là lỗi chặn dòng.

Quy ước thêm ở cờ Giữ thứ tự phương án (UNI-2648; đặc tả `docs/specs/2026-11-17-giu-thu-tu-phuong-an.md`):

- **Khối phương án của trình soạn** (`question-editor-choice.tsx`, Trắc nghiệm 1 đáp án, Nhiều đáp án và câu con cùng dạng): dưới danh sách phương án có `Checkbox` "Giữ thứ tự phương án" (mặc định không chọn; chọn nghĩa là `shuffleOptions = false`) kèm dòng gợi ý `text-caption text-text-muted` thụt `ps-7` như ô "Dùng lại lựa chọn" của câu Ghép đôi. Đúng/Sai, Ghép đôi và các dạng khác không có ô này. Mở lại câu giữ nguyên trạng thái.
- **Cảnh báo dưới phương án:** mã `OPTION_REFERS_TO_OTHERS` của kiểm tra Sẵn sàng hiện ngay dưới phương án gây cảnh báo, khung `warning-bg` viền `warning/30` chữ `warning` kèm icon `TriangleAlert` (không chỉ màu) và nút `secondary` cỡ `sm` "Bật giữ thứ tự" bật cờ và báo qua vùng thông báo. Cảnh báo không chặn Sẵn sàng, tự ẩn khi cờ đã bật; trang sửa lấy danh sách cảnh báo một lần khi mở, nên cảnh báo mới chỉ cập nhật sau khi lưu và mở lại.
- **Tệp nhập:** cột tùy chọn "Giữ thứ tự phương án" nằm cuối bảng cột của tệp mẫu; bản xem trước dòng Trắc nghiệm hiện "Giữ thứ tự phương án: Có/Không", và dòng dạng khác có điền cột nhận cảnh báo `KEEP_OPTION_ORDER_IGNORED` (khung `warning`, như các cảnh báo dòng khác).

Quy ước thêm ở đợt 2B, bài thi bước 2, kiểm tra và sinh thử (UNI-2662 đến UNI-2665, UNI-2677; bản vẽ `docs/design/dot-2b/`):

- **Số thập phân do máy chủ tính:** chỉ tiêu và số câu (ví dụ 1,25 câu) hiện tối đa 2 chữ số thập phân, không đệm số 0 cuối, dấu phân cách theo ngôn ngữ (`DISPLAY_NUMBER_FORMAT`, `features/exams/display-number.ts`). Riêng **điểm** (tổng điểm, điểm phần/câu/ý, chấm thử, xem trước bài, kết quả, lịch sử, xem lại trên cả web admin, web học viên, Android và iOS; `UNI-3077`) hiển thị đúng giá trị với tối đa 4 chữ số thập phân, không đệm số 0 cuối, dấu thập phân theo ngôn ngữ (`SCORE_DISPLAY_FORMAT` / `formatDisplayScore` ở `web-admin`, `formatScore` ở `@thi360/ui/question`, `formatScoreValue` ở `web-student`, `ResultFormat.formatScore` ở Android và iOS; ví dụ 7 → `"7"`, 7,5 → `"7,5"`, 0,125 → `"0,125"`, 8/3 → `"2,6667"`). Không tự làm tròn bằng `toFixed`.
- **Bảng Yêu cầu / Thực tế / Chênh lệch** (tab Xem trước, `ExamPreviewCompliance`): Chênh lệch bằng Thực tế trừ Yêu cầu; âm viết bằng dấu trừ U+2212 (`−2`, không dùng dấu gạch nối), dương có `+`, bằng 0 không dấu; ba cột số căn phải. Cột Kết quả là `StatusChip` luôn có chữ: Đạt (`success`), "Lệch · tham khảo" (`warning`, không chặn), "Lệch · bắt buộc" (`danger`). Chỉ tiêu chủ đề ghi "ít nhất N" ở cột Yêu cầu, thực tế nhiều hơn vẫn là Đạt (K6). Dòng chỉ tiêu `REFERENCE` chưa gắn MAPID ghi "Chưa có dữ liệu đối chiếu" ở Thực tế và Chênh lệch, kèm chip trung tính "Chờ mapping", và không tính là lệch. Phạm vi áp dụng của "Chờ mapping": giao diện tra chỉ tiêu theo id trong **cấu trúc đang soạn** của bài (`useExamStructure` theo `examId`, `buildTopicQuotaIndex`), không theo cấu trúc của phiên bản đã công bố. Khi xem trước một phiên bản đã công bố, trạng thái chờ mapping phản ánh cấu trúc đang soạn: gắn hoặc xóa MAPID của chỉ tiêu đó ở bản nháp sau khi công bố làm chip hiện hoặc mất, kể cả với phiên bản cũ.
- **Khóa kèm lý do hiện thành chữ.** Điều khiển bị khóa vì luật (không vì thiếu quyền hay đang lưu) hiện lý do bằng chữ ngay cạnh nó, không để lý do chỉ ở tooltip. Cách gắn lý do vào điều khiển hiện có năm dạng, chưa thống nhất:
  - **Nút "Bắt buộc" của bảng phân bổ** khóa khi đơn vị đếm không phải câu hoặc chỉ tiêu trải nhiều môn: lý do là dòng `text-caption text-text-muted` dưới nhóm nút, nối với `fieldset` bằng `aria-describedby` (`EnforcementToggle`, `lockRequiredReason`).
  - **Số câu của màn môn** (`ExamStructureSubjectPanel`) khi mẫu khóa số câu: lý do là gợi ý của `FormField` (`countField.lockedHint`), nên được mô tả bằng `aria-describedby` do `FormField` cấp.
  - **Ô số câu của phần ở bước Cấu trúc** (`LockedCount`): ô `readonly` + `aria-readonly`, vẫn nằm trong thứ tự Tab, kèm icon khóa và chữ "Mẫu đã khóa số câu" ngay cạnh; chữ khóa là phần tử kề, không phải mô tả `aria-describedby` của ô (mô tả của ô vẫn là gợi ý `FormField`).
  - **Bảng số câu theo môn trong phần** không phải ô nhập: số câu là chữ tĩnh kèm icon khóa và chữ ẩn cho trình đọc màn hình ("Mẫu đã khóa số câu"), không nằm trong thứ tự Tab.
  - **Bước 1** (bảng tổng quan số câu): các ô số câu của bảng là `readonly` + `aria-readonly`, nền `subtle`, vẫn trong thứ tự Tab; lý do là một dòng chip có icon khóa phía trên bảng ("Mẫu đã khóa số câu"), không nối `aria-describedby` với từng ô (`aria-describedby` của ô chỉ dùng cho lỗi).
  Dạng nên dùng cho điều khiển mới: nối lý do bằng `aria-describedby` như hai dạng đầu. Ba dạng còn lại là hiện trạng của mã; nối thêm mô tả là việc của giao diện, không phải quy ước đã có.
- **Danh sách Cấu trúc (`ExamStructureList`), chữ phụ của mục** (số câu, thời lượng, "chọn N môn"): mục đang chọn (nền `primary-100`) dùng `text`, mục khác dùng `text-muted`; `text-muted` trên `primary-100` không đạt 4,5:1 (UNI-2949, D-90, D-91).
- **Huy hiệu trạng thái môn và phần** (`SECTION_STATE_TONES`): "Đã kiểm tra" (`success`), "Cần kiểm tra lại" (`warning`), "Chưa hoàn tất" (`danger`). Huy hiệu đặt cạnh tên môn hoặc phần, riêng danh sách Cấu trúc dùng bố cục dưới đây. Phần lấy trạng thái xấu nhất của các môn trong phần (`worstSectionState`).
- **Dòng môn trong danh sách Cấu trúc:** hàng đầu đặt tên môn bên trái (được xuống dòng), số câu bên phải cùng chân chữ với dòng đầu, rồi đến biểu tượng cảnh báo nếu có. Khi có nhãn trạng thái, đặt nhãn ở hàng riêng cách 4px, thẳng mép trái với tên; nền chọn và vạch trái phủ cả hai hàng. Dòng không có nhãn giữ một hàng.
- **Còn thay đổi chưa lưu ở bước Cấu trúc:** chuyển môn, phần, tab hoặc rời trang trong ứng dụng hiện hộp thoại ba nút (`ExamStructureLeaveDialog`, cỡ `md`): Ở lại (Phụ), Bỏ thay đổi (Nguy hiểm), Lưu và chuyển (Chính, `loading` khi lưu). Tiêu đề gọi tên mục đang mở, nội dung liệt kê thay đổi; lưu lỗi thì hộp thoại ở lại và hiện lỗi. Đóng tab hoặc tải lại trang dùng hộp thoại của trình duyệt (`beforeunload`).

Quy ước thêm ở đợt 2B bổ sung H-SCA, V-SAT và sinh thử (FE-6..8, FIX-AUDIO; UNI-2695, UNI-2696, UNI-2698):

- **Phần có điều kiện audio** (`audioRequirement` của môn): `REQUIRED` và `FORBIDDEN` đều hiện `StatusChip` kèm icon tai nghe (`AudioChip`, `block-row-metrics.tsx`; `info` "Có audio" / `neutral` "Không có audio"), cùng dòng ghi chú điều kiện ("Điều kiện audio đặt theo phần, không đổi ở từng dòng"). `ANY` hoặc bỏ trống là phần không phân biệt: không chip. Bảng nhóm của phần audio thêm cột audio, số lượng, tổng câu và nguồn khả dụng; nguồn khả dụng của từng nhóm được đếm với cùng điều kiện audio của môn (`blockAvailableInput`).
- **Nhóm tạm bỏ qua (`omitted`, chỉ Tự luận):** màn nhóm có công tắc "Tạm bỏ qua" dạng ô viền có nhãn + mô tả, nối `aria-labelledby`/`aria-describedby` (`block-switches.tsx`); bật nghĩa là nhóm không vào đề, không tính tổng câu/điểm, và khi kiểm tra cấu hình máy chủ bỏ qua nhóm đó (không đếm nguồn) — tắt mới đưa nhóm vào đề. Nhóm đang bỏ qua mang `Badge` "Tự luận – tạm bỏ qua" ở màn nhóm (`block-editor.tsx`) và hiện trong bảng tổng quan thành dòng chữ mờ `text-text-muted` có gạch đầu dòng và chú thích "tạm bỏ qua", các cột điểm, tỷ lệ, lệnh ghi "không tính" (`exam-overview-table.tsx`, `ExamOverviewRow` `kind = "omitted"`). Theo quy ước mở khóa mẫu (`uniworkos 1769`, xem mục **Phương án tự chọn** ở trên), không còn cờ `omittedLocked` hay mã lỗi `OMITTED_BLOCK_LOCKED`: ở **Bước 1 Phạm vi**, "Theo phần" chào đầy đủ mọi phần của mẫu kể cả phần viết đang `omitted`; ở **Bước 2 Cấu trúc**, công tắc "Tạm bỏ qua" luôn bật/tắt tự do để người soạn đưa nhóm viết vào đề hoặc bỏ qua tùy nhu cầu.
- **Hàng khóa của nhóm** (`fixed_block_counts`, bản vẽ `KhoaDong2B`): vùng nhóm hiện icon `Lock` + `StatusChip` trung tính "Mẫu đã khóa dòng" kèm hai dòng chữ ("Bài cả môn giữ nguyên dạng và số lượng của dòng theo mẫu…", "Nguồn câu, phạm vi kiến thức và chỉ tiêu trong dòng vẫn sửa được") theo đúng quy ước khóa kèm lý do ở trên; các ô số của nhóm khóa chỉ đọc.
- **Trình phát audio của đề thử** (`exam-preview-audio.tsx`, bản vẽ `SinhThuAudio2B`): nút riêng thay cho điều khiển gốc của trình duyệt (chữ điều khiển gốc đổi theo ngôn ngữ trình duyệt) — nút tròn Phát/Tạm dừng, hai nút "Lùi 5 giây"/"Tiến 5 giây", thanh vị trí `input[type=range]` (mũi tên, Home, End do trình duyệt xử lý), đồng hồ `mm:ss / mm:ss`, nút tắt tiếng, dòng tên tệp (nhiều tệp thì thêm "Tệp i/n · ", một tệp chỉ có tên). Mỗi tệp `audio/*` một trình phát xếp dọc (`PreviewAudioList`), tệp khác MIME không có trình phát; một lúc chỉ một trình phát chạy (phát tệp mới tạm dừng tệp đang chạy). Tệp không tua được — nhận biết bằng tín hiệu của trình duyệt: không có khoảng `seekable` nào có `end > start` (rỗng hay chỉ `[[0,0]]`, kể cả khi `duration` hữu hạn như 2,088 giây), `duration` không hữu hạn, hoặc sau khi tua vị trí thực lệch đích quá 0,3 giây — thì chỉ hai nút tua và thanh vị trí tắt kèm chú thích "Tệp này chỉ phát từ đầu" nối `aria-describedby`; Phát/Tạm dừng, đồng hồ và nút tắt tiếng vẫn dùng được. Client không đọc phản hồi Range của HTTP. Lỗi tệp hiện hộp `role=alert` ("Không phát được <tệp>. Đề thử vẫn xem được.") kèm nút "Thử lại"; phát/tạm dừng báo qua vùng `role=status` ẩn (`sr-only`) để trình đọc màn hình nghe được.
- **Phân đoạn hiển thị** (`displaySegments`, H40): đề thử có phân đoạn khai báo chia khối theo từng `<section>` một phân đoạn, tiêu đề `h4` gồm tên phân đoạn + "· câu a–b · N lệnh · M điểm" (`segmentRange`, `sliceBySegments`, `exam-preview-paper.tsx`); số câu trên đề là `firstNumber + fromPosition − 1` đến `firstNumber + toPosition − 1` (phần không đánh từ 1 thì cả hai đầu đều lệch, ví dụ phần `firstNumber = 10`). Câu được gán vào phân đoạn chứa vị trí của nó, không cần khớp khối. Chùm bị ranh giới cắt giữa chừng hiện ở cả hai phân đoạn: đề lặp lại ngữ liệu/tiêu đề chùm, mỗi phân đoạn chỉ liệt kê câu con của riêng nó (V-SAT Tiếng Anh hiện chung bài đọc ở cả phân đoạn I và II). Không đổi số câu. Phần không khai phân đoạn giữ nguyên cách hiện cũ, không tự suy phân đoạn. Phân đoạn chỉ để trình bày: không tham gia sinh đề, không đổi chấm.

Quy ước thêm ở đợt TSA (UNI-2921; đặc tả `docs/specs/2026-11-30-dang-de-tsa.md`, R-3 đến R-10, R-13):

- **Kỳ thứ 10 ở bước 1 và form theo môn:** TSA có ba phạm vi (Toàn bài, Theo phần, Theo môn). Năm cặp `TSA` mở form `DS` với thao tác dòng đầy đủ (`rowsEditable = "FULL"`: thêm, nhân bản, xóa, đổi thứ tự dòng) và mục tiêu số câu của môn nhập riêng; danh sách dạng câu lấy theo luật của kỳ (`structureRules.answerTypes`). Luật chặn lưu ở form (`formBlockingIssues`) có cho Toán, Đọc hiểu, Khoa học và danh sách chỉ tiêu dạng, kiểm cùng vi phạm và cùng mã nghiệp vụ với máy chủ (BE spec mục 5.5), lỗi hiện ngay tại chỗ; riêng tỷ lệ quá một chữ số thập phân mang mã client `PERCENT_DECIMALS` (máy chủ trả `STRUCTURE_FIELD_INVALID`), và vùng soạn đổi đơn vị đang mở chặn lưu qua số gõ dở `MATRIX_UNIT` / `ANSWER_QUOTA_UNIT`. Lỗi 422 của máy chủ hiện báo chung theo `UNI-2983`. Điểm cắm theo cặp ở `kind-panels.ts`: danh sách chỉ tiêu dạng (`AnswerQuotas`) và đơn vị ma trận (`MatrixUnit`) dùng chung năm cặp, luật của danh sách nối sau luật riêng của môn (D-127); vì vậy ở Khoa học, lỗi đầu tiên form báo có thể khác lỗi đầu tiên máy chủ báo (máy chủ kiểm chỉ tiêu dạng trước giới hạn chùm và bảng chuyên đề; thứ tự đủ của máy chủ ở `scienceIssues`, dùng cho kiểm thử hợp đồng).
- **Tên dạng "Kéo thả":** ở form cấu trúc của bài TSA, nhãn dạng Ghép đôi của dòng là "Kéo thả" / "Drag and drop" (khóa `exams.tsa.rows.matchingLabel` của `web-admin`, dùng ở `row-list-form.tsx`, `row-editor.tsx`, form Toán, Đọc hiểu và danh sách chỉ tiêu dạng). Nhãn trên chính câu hỏi không dùng khóa này mà đi theo `scoringPresentation` của máy chủ (`UNI-2956`): `QuestionFrame` (`@thi360/ui/question`) nhận `scoring` (`QuestionScoringPresentation`); khi `matchingLabel = "DRAG_DROP"` chip dạng của câu Ghép đôi là `question.drag.typeLabel` ("Kéo thả" / "Drag and drop"). Với dạng nằm trong `wholeItem` (TSA: Đúng/Sai, Ghép đôi), khung câu hiện ghi chú `[data-whole-item-note]` "Đúng trọn câu mới được điểm" (`question.wholeItem.note`) và bảng xem lại bỏ cột điểm từng ý/cặp. Dùng ở làm bài và xem lại của web học viên, đề làm thử và bảng kết quả làm thử của web admin (`extractTrialScoring`, `trial-paper-view.tsx`, `trial-result-view.tsx`); màn chuẩn bị lượt hiện thêm một dòng `attempt.tsa.prepare.wholeItemNote` liệt kê các dạng chấm trọn câu và đổi nhãn định dạng Ghép đôi thành "Kéo thả". Ngân hàng câu hỏi và các kỳ khác vẫn ghi "Ghép đôi" / "Matching", dù cách thao tác ở mọi kỳ đều là kéo thả (mục 5.16).
- **Toán (`TSA:TOAN`, `tsa/math`):** nhóm chọn cách thiết lập "Theo vị trí của mẫu" / "Theo phân bổ tùy chỉnh" (`layoutMode`); đổi cách hai chiều đều qua hộp xác nhận nêu các quy tắc MAPID riêng của dòng sẽ bị bỏ. Theo vị trí: bảng tổng chỉ đọc tính từ các dòng, bảng dòng có nhãn chuyên đề và chip "Chờ mapping (k/n mã)"; màn sửa dòng liệt kê mã chưa giải kèm "Chọn nút thay" và "Xóa mã". Tùy chỉnh: công tắc "Số câu / Tỷ lệ %" của các dòng, đổi đơn vị giữ số (quy đổi, không xóa), ô tỷ lệ hiện số câu sau quy đổi, dòng trạng thái "Tỷ lệ dòng X / 100 %" kèm Thiếu/Vượt; ô tỷ lệ nhận tối đa một chữ số thập phân.
- **Đổi đơn vị ma trận (`tsa/matrix-unit`):** đường đổi đơn vị duy nhất của ma trận môn và ma trận dòng ở năm cặp TSA: hộp xác nhận, vùng nhập lại hiện số quy đổi và mẫu số trước khi Áp dụng, Hủy giữ số cũ; khi vùng này đang mở thì không lưu được và có cảnh báo rời trang.
- **Đọc hiểu (`TSA:VAN`, `tsa/reading`):** chọn cách khai chùm (cỡ cố định, cỡ linh hoạt, chùm trong khoảng qua `tsa/set-fields`); đổi cách khai không tự xóa điều kiện vị trí. Bảng vị trí có cột Kỹ năng, Dạng trả lời, Độ khó, MAPID và dòng chú thích "Câu con thứ n của bài đọc phải là câu kỹ năng ở vị trí n."; nút "Bỏ mọi điều kiện vị trí" qua hộp xác nhận; tổng chỉ đọc theo dạng và độ khó ở đầu môn.
- **Khoa học (`TSA:LY`, `TSA:HOA`, `TSA:SINH`, `tsa/science`):** đầu bảng dòng (`ScienceSectionHeader`, `[data-tsa-science-header]`) hiện giới hạn của môn đọc từ `structureRules.sections` (tổng số chùm, cỡ chùm, số câu điền định lượng tối thiểu), số chùm các dòng hiện cho và lỗi tổng số chùm cả môn (`KIND_SET_COUNT` gắn `blocks`). Màn sửa dòng (`ScienceRowPanel`, `[data-tsa-science-row]`, chỉ ở dòng chùm) chọn cách khai chùm "Cỡ cố định" / "Chùm trong khoảng" / "Chỉ nhập tổng câu con" và hiện lỗi cấp dòng tại ô (`science-limits.ts`): ở môn có giới hạn, dòng chỉ nhập tổng bị chặn (`SET_SHAPE_REQUIRED`), cùng `KIND_SET_SIZE`, `KIND_SET_COUNT` của dòng, `SET_RANGE_INVALID`, `SET_TOTAL_UNSPLITTABLE`. `TOPIC_MATRIX_LIMIT` hiện dưới bảng chuyên đề. `KIND_SECTION_COUNT_LOCKED` chặn lưu khi số câu của môn lệch số cố định của phạm vi (`lockedCount`); ô mục tiêu khi đó là chữ tĩnh (`SubjectTargetField`), nên lỗi này không hiện tại ô mà báo khi bấm lưu. Dòng còn điều kiện vị trí câu con thì hiện số điều kiện và nút "Bỏ mọi điều kiện vị trí" qua hộp xác nhận, vì môn Khoa học không dùng điều kiện này.
- **Bảng chuyên đề × độ khó (`TopicMatrixTable`, `[data-tsa-topic-matrix]`):** đặt sau khối phân bổ lớp × độ khó của ba môn Khoa học. Mỗi dòng (`data-form-field="topicMatrix:<rowId>"`) có tên, khối lớp, MAPID ("Chọn MAPID"), một ô số theo từng độ khó và mức "Bắt buộc" / "Chỉ đối chiếu"; ô 0 là "–" (không ràng buộc, không lưu), dòng mới mặc định Bắt buộc, cuối bảng ghi "n/giới hạn dòng" theo `topicMatrixMaxRows`. Mã chưa giải hiện chip "Chờ mapping (p/t mã)" với "Chọn nút thay" và "Xóa mã" (dòng giữ số và mức). Dòng Bắt buộc không còn MAPID nào hiện "Dòng chuyên đề cần ít nhất một MAPID"; khi môn "Theo ma trận MAPID", dòng Bắt buộc không có mã nào giao với nguồn MAPID của môn hiện "Không mã nào của dòng giao với nguồn MAPID của môn" ngay tại dòng (như `TOPIC_MATRIX_SOURCE_CONFLICT`, không dùng ngân hàng, không chặn lưu).
- **Danh sách chỉ tiêu dạng (`AnswerQuotaEditor`, `[data-tsa-answer-quotas]`, cả năm cặp TSA):** đặt dưới bảng dòng. Mỗi mục (`[data-answer-quota-item]`) có dạng, tập định dạng (chỉ với Trả lời ngắn; để trống là mọi định dạng), "Đúng" / "Ít nhất", số hoặc tỷ lệ và số câu quy đổi cạnh ô ("= n câu", "≥ n câu"); mục Trả lời ngắn, Ít nhất, chỉ định dạng số mang nhãn "Điền định lượng". Đổi đơn vị chỉ qua vùng soạn riêng: hộp xác nhận, nhập lại và xem số quy đổi, Áp dụng hoặc Hủy; vùng này đang mở thì không lưu được (`ANSWER_QUOTA_UNIT`) và có cảnh báo rời trang. Lỗi của danh sách (`answerQuotaIssues`) theo thứ tự của máy chủ: giá trị mục, dạng không được phép (`KIND_ANSWER_TYPE_NOT_ALLOWED`), `ANSWER_QUOTA_DUPLICATE` hoặc tổng (`ANSWER_QUOTA_TOTAL_MISMATCH`, `PERCENT_TOTAL_INVALID`), rồi `NUMERIC_ANSWER_REQUIRED`.
- **Liên kết "Mở chỗ lỗi" của bước 4:** câu lỗi của bài TSA do máy chủ viết theo đơn vị (môn, dòng, vị trí, dòng chuyên đề) và hiện theo ngôn ngữ giao diện; tên do người soạn đặt nằm trong `data-exam-content`. `ExamStructureView` và `navigation.ts` nhận `?field=childConditions:<n>` (mở hàng vị trí câu con, khớp `data-form-field` ở `reading-positions-table.tsx`) và `?field=topicMatrix:<rowId>` (mở dòng bảng chuyên đề, khớp `data-form-field` ở `topic-matrix-table.tsx`).
- **Xem trước đề TSA:** bài TSA có từ hai phần thì có thẻ chuyển phần (Toán / Đọc hiểu / Khoa học), chuyển thẻ không sinh lại đề; các kỳ khác và bài TSA một phần giữ màn cũ (D-119). Câu con của chùm Đọc hiểu có nhãn kỹ năng lấy từ `childConditions[].label` (D-100). Hàng bảng chuyên đề ghi tên dòng · mức và là mức tối thiểu. Nhãn chỉ tiêu dạng dựng từ dạng và định dạng ("Trả lời ngắn · Số nguyên"). Nút sinh lại là nút chung "Sinh đề thử mới" (D-120), giữ tên và chiều rộng khi đang sinh (mục 5.1).
- **Ghi chú của mẫu** (`expertNote`) hiện trong `data-exam-content`: nhãn dịch theo ngôn ngữ, nội dung ghi chú giữ nguyên chữ của mẫu.

### 5.15 Editor and preview (rich text)

Trình soạn và khung xem nội dung HTML (UNI-2617, mở rộng ở UNI-2638): `RichTextEditor` và `RichTextView` ở `components/rich-text`, dùng cho Hướng dẫn làm bài của bài thi, nội dung, phương án, ngữ liệu và lời giải của câu hỏi. Đặc tả: `docs/specs/2026-11-17-trinh-soan-noi-dung.md`; bản vẽ: `docs/design/dot-2/SoanThao*.dc.html`.

- **Khung soạn** dùng token của ô nhập (mục 5.2): viền `border`, focus `primary-text`; có lỗi thì viền `danger` và `aria-invalid`, kèm dòng lỗi của `FormField`. Nhãn đi qua `aria-label` của vùng soạn vì `label for` không gắn được vào vùng `contenteditable`. Chiều cao tối thiểu 7rem, tối đa 28rem rồi cuộn trong khung.
- **Thanh công cụ** nằm trên khung soạn (`role="toolbar"`, tên "Định dạng nội dung"), nút icon lucide 18px kèm `aria-label` và tooltip (`IconButton`). Thứ tự: **Hoàn tác, Làm lại**; nhóm **Văn bản** (Đậm, Nghiêng, Gạch chân, Gạch ngang, Chỉ số dưới, Chỉ số trên, Danh sách chấm, Danh sách số); nhóm **Chèn** lấy từ registry `insert/registry.ts` rồi lọc theo `fieldContext` (Công thức, Hóa học, Ký hiệu, Bảng, Hình, Đoạn trích; thêm Gạch chân đánh nhãn ở đề bài câu Trắc nghiệm 1 đáp án, Chỗ trống ở ngữ liệu câu chùm). Sơ đồ lai chỉ có trong menu `/`; "Dán từ Word" là nút của form soạn câu, không phải của thanh công cụ. Nút không dùng được (không có gì để hoàn tác, định dạng bị schema chặn) mang `aria-disabled` nhưng vẫn focus được. Khi khung hẹp (đo ở 390px) các nhóm nút xuống dòng trong thanh (không cuộn ngang, trang không tràn ngang).
- **Phím trên thanh công cụ** (roving tabindex): cả thanh là **một điểm dừng Tab**; mũi tên trái/phải đi giữa các nút và quấn quanh hai đầu, Home/End về nút đầu/cuối, Tab rời thanh vào vùng soạn. Nút định dạng và nút Chèn là nút bật/tắt nên có `aria-pressed` (đang bật là `true`); Hoàn tác và Làm lại là nút hành động, không có `aria-pressed`; nút Chèn bật khi node hoặc mark đang chọn thuộc mục đó (bấm lúc này mở lại hộp để sửa, không chèn mới).
- **Khối atom trong vùng soạn** (bảng số liệu, sơ đồ lai, hình có chú thích, đoạn trích): công thức bên trong (`span.math-inline`, `span.math-block`, `\ce{…}`) được dựng bằng KaTeX + mhchem như ở `RichTextView` (cùng `math-render.ts`), công thức lỗi hiện mã nguồn trong khung `math-error`. Chỉ DOM của node view đổi; thuộc tính `html` và HTML phát ra giữ nguyên chữ LaTeX gốc.
- **`fieldContext`:** prop của `RichTextEditor` (`stem-single-choice`, `set-passage`, `instructions`, `default`) quyết định mục Chèn nào hiện; nơi gọi truyền theo ô (đề bài Trắc nghiệm 1 đáp án, ngữ liệu câu chùm, Hướng dẫn làm bài của bài thi). `allowImages={false}` luôn bỏ mục Hình.
- **Menu `/`:** gõ `/` ở đầu dòng hoặc sau khoảng trắng mở danh sách các mục của registry (cùng bộ lọc `fieldContext`, thêm Sơ đồ lai) có ô lọc; mỗi mục có tên và một dòng mô tả. Esc đóng, Enter chọn, mũi tên di chuyển. Gõ `$…$` ra công thức cùng dòng, `$$…$$` ra công thức khối, `\$` giữ ký tự `$`.
- **Khung "đang chọn":** chọn một node hoặc mark có mục trong registry thì hiện một dải ngay dưới thanh công cụ (nền `subtle`, viền dưới `border`) do mục đó khai báo (`selectionPanel`); công thức có ô mã LaTeX sửa trực tiếp, Trong dòng/Dòng riêng, Sửa, Xóa công thức. Nhấp đúp node, bấm nút cùng loại trên thanh công cụ hoặc nút Sửa trong khung đều mở lại hộp của mục (`openForSelection`).
- **Hộp chèn** dùng chung `InsertDialogShell` (`Dialog` của kit, tiêu đề, mô tả, Hủy/Chèn; rộng 980–1020px ở màn rộng, toàn màn dưới 640px) và `SymbolGrid` (nút 40×40, `aria-label` có ở cả hai ngôn ngữ). "Dùng gần đây" lưu theo từng người ở `localStorage`, mọi lỗi lưu trữ bị bỏ qua. Mục chưa có hộp thật hiện hộp tạm "Đang làm". Mỗi hộp một tiểu mục dưới đây; lane làm hộp nào thì chỉ sửa tiểu mục của hộp đó.
- **Cảnh báo công thức:** công thức có dấu mở hoặc đóng không khớp hiện dòng chữ màu `warning` ("Công thức có dấu mở hoặc đóng không khớp", `role="alert"`) ngay dưới khung soạn; chỉ cảnh báo, không chặn nhập hay lưu.
- **Khung xem:** nơi chỉ đọc HTML (xem trước đề, chi tiết câu hỏi) dùng `RichTextView`, không bao giờ `dangerouslySetInnerHTML` trực tiếp; view lọc lại theo cùng danh sách cho phép rồi dựng công thức bằng KaTeX sau khi trang đã gắn vào trình duyệt. Xem trước đề của bài thi hiển thị đoạn dẫn của chùm, nội dung câu, phương án và lời giải bằng `RichTextView`; tiêu chí chấm, đáp án ngắn và các nhãn là chữ thuần nên giữ thẻ văn bản.

#### 5.15.1 Hộp Công thức toán

Bản vẽ `SoanThaoCongThucToan`; lưu thành `span.math-inline` hoặc `span.math-block`.

- **Bố cục:** hai cột trên màn rộng (3 : 2, cột phải ngăn bằng viền trái), một cột dưới 1024px; hộp rộng 1000px, toàn màn dưới 640px (`InsertDialogShell`). Cột trái: hàng tab nhóm mẫu (`Tabs` kiểu `content`, tám tab: Thường dùng, Phân số/căn, Mũ/chỉ số, Giới hạn/tích phân, Hệ/ma trận, Hình học/vectơ, Tập hợp/logic, Hy Lạp; tự cuộn ngang khi hẹp), lưới nút mẫu, ô "Soạn trực quan", ô "Mã LaTeX". Cột phải: "Xem trước" kèm nút Trong dòng/Dòng riêng, "Dùng gần đây", dòng ghi chú cuối.
- **Lưới nút mẫu:** 8 cột ở màn rộng (6 ở màn vừa, 4 ở màn hẹp), nút cao 56px, viền `border`, nền `surface`, rê chuột `subtle` + `border-strong`; mặt nút là chính công thức dựng bằng KaTeX, ô giữ chỗ là ô vuông rỗng; mỗi nút có `aria-label` và tooltip vi/en. Không dùng `SymbolGrid` (nút 40×40 không đủ chỗ cho giới hạn, tích phân, ma trận). Lưới tắt khi ô soạn trực quan chưa tải xong.
- **Ô soạn trực quan:** `mathlive` (chỉ tải khi mở hộp), cao tối thiểu 150px, chữ 28px, viền `border`, focus `primary-text` + vòng 3px như ô nhập; bàn phím ảo và trình đơn riêng của mathlive tắt (nút mẫu thay bàn phím). Gợi ý phím một dòng dưới ô (Tab, `/`, `^`, `_`); tải lỗi thì ô ẩn lời gợi ý và hiện thông báo, ô mã LaTeX vẫn dùng được.
- **Khoảng cách trong công thức (UNI-2878):** LaTeX bỏ dấu cách gõ thường, nên góc phải trên ô soạn trực quan có hai nút chữ nhỏ (cao 24px, chữ caption, viền `border`, chữ `text-muted`): "Dấu cách" chèn `\ `, "Cách rộng" chèn `\quad` để tách hai công thức đặt cạnh nhau. Không đặt khoảng cách thành ô trong lưới mẫu (mặt nút trống, khó hiểu). Mũ và chỉ số giữ nhiều chữ số (`smartSuperscript` tắt); → để ra khỏi mũ, ghi trong gợi ý phím.
- **Ô mã LaTeX:** `Textarea` hai dòng, chữ mono, đồng bộ hai chiều với ô trực quan. Nhãn trạng thái (`StatusChip`) ở góc phải nhãn ô: Hợp lệ (success), Lỗi cú pháp (danger), Còn ô giữ chỗ (warning), trống thì không nhãn. Dưới ô là một dòng chữ `danger` nêu lý do ("Thiếu dấu đóng", "Lệnh không hỗ trợ: \…", "Công thức chưa dựng được", hoặc nhắc điền ô giữ chỗ). Chèn tắt khi lỗi, trống hoặc còn ô giữ chỗ; mở lại để sửa đổi nhãn nút thành "Cập nhật công thức".
- **Xem trước:** nền `subtle`, bo 12px; đặt công thức vào câu đang soạn, tối đa 80 ký tự chữ mỗi bên điểm chèn; Dòng riêng căn giữa trên một dòng.
- **Dùng gần đây:** tối đa 8 công thức của người dùng (`localStorage`), nút cao 44px, bấm để chèn vào ô trực quan; không có phiên hoặc lỗi lưu trữ thì mục này không hiện.
- **Khung "Công thức đang chọn":** ô mã LaTeX sửa trực tiếp (viền `danger` khi không dựng được), nút Sửa mở hộp này, Trong dòng/Dòng riêng (đổi kiểu mà công thức vẫn được chọn, khung không biến mất), Xóa công thức (`danger`) ở mép phải.

#### 5.15.2 Hộp Công thức hóa học

Ô "Gõ nhanh" theo cú pháp mhchem: chuỗi gõ chính là nội dung `\ce{…}`, không có bộ chuyển đổi. Bốn nhóm nút `SymbolGrid` (Mũi tên, Trạng thái, Điện tích, Khác: ΔrH°, nồng độ `[ ]`, liên kết đôi/ba, đồng vị) chèn đoạn mhchem tại con trỏ của ô Gõ nhanh; riêng nút ΔrH° ghi LaTeX `\Delta_r H^\circ_{298} = ` vào ô "Ghi sau phương trình" vì đó là công thức riêng. Ô Gõ nhanh là nguồn duy nhất, giữ cả điều kiện `[trên][dưới]` của mọi mũi tên. Mỗi mũi tên có một cặp ô "Trên/Dưới mũi tên" (từ 2 mũi tên ghi "Mũi tên n (→/⇌…)"), đọc từ chuỗi và chỉ ghi lại đúng nhóm của mũi tên đó; chưa có mũi tên thì cặp ô bị khóa kèm gợi ý "Gõ mũi tên trước" (UNI-2878). "Quy tắc gõ" hiện ba quy tắc chính và dòng nhắc viết hoa đúng ký hiệu nguyên tố; phần còn lại (mũi tên, khí, kết tủa, điều kiện, hệ số, ngoặc, muối ngậm nước, trạng thái) nằm trong mục thu gọn "Xem thêm cách gõ", mỗi ví dụ kèm kết quả dựng bằng `FormulaSpan`. Dấu điện tích (`+`/`−`) của công thức `\ce`/`\pu` mang lớp `math-charge-sign` (`markChargeSigns` sau KaTeX, cả trong điều kiện trên/dưới mũi tên) cho nét dày bằng chính màu chữ, tối thiểu 0,5px, để không nhạt hơn chữ số ở cỡ chỉ số trên. "Ghi sau phương trình" (LaTeX) là một công thức cùng dòng riêng đặt sau phương trình cách một khoảng trắng; phương trình ở dạng Dòng riêng thì ghi sau nằm ở đoạn ngay dưới. Trong dòng / Dòng riêng như hộp toán, mặc định Trong dòng. Xem trước dựng bằng `renderMath` (KaTeX + mhchem); phương trình hoặc ghi sau không dựng được thì ô báo lỗi (`role="alert"`, `aria-invalid`) và Chèn tắt. Dùng gần đây (danh sách `chemistry`, theo người dùng) lưu nội dung `\ce{…}` kèm điều kiện. Mở lại (công thức `\ce{…}` đang chọn): hộp tự đọc node đang chọn, nạp nguyên chuỗi vào ô Gõ nhanh và điều kiện của từng mũi tên vào đúng cặp ô, "Ghi sau" để trống (công thức riêng đứng nguyên), nút chính đổi thành "Cập nhật công thức" và thay đúng node đó. Chọn công thức toán thường rồi chèn hóa học thì chèn sau nó, không thay nó (bản vẽ `SoanThaoHoaHoc`).

#### 5.15.3 Hộp Ký hiệu và đơn vị

Ô tìm ở đầu hộp, rồi các nhóm `SymbolGrid` theo thứ tự bản vẽ: Dùng gần đây (chỉ khi đã dùng), Chữ Hy Lạp, Toán tử và quan hệ, Mũi tên, Đơn vị đo, Sinh học, Phiên âm IPA; mỗi nút 40×40 có `aria-label` là tên ký hiệu ở ngôn ngữ đang dùng. Ô tìm không phân biệt hoa/thường và dấu, khớp tên ở cả tiếng Việt lẫn tiếng Anh ("omega", "độ C", "mũi tên") và chính ký tự; khi đang tìm chỉ hiện nhóm còn ký hiệu khớp, không có thì hiện "Không có ký hiệu nào khớp". Bấm ký hiệu chèn chữ Unicode thường vào con trỏ (thay vùng chọn chữ; đang chọn một node thì chèn sau node đó); đơn vị m/s², W/m² và mục sinh học F₁, F₂, Xᴬ, Xᵃ chèn bằng `sup`/`sub` thật, chữ gõ tiếp sau đó không thừa kế chỉ số. Hộp không đóng và không lấy focus khỏi hộp sau mỗi lần bấm; nút Đóng ở chân hộp. Dùng gần đây lưu id ký hiệu (danh sách `symbols`, theo người dùng). Ký hiệu là chữ thường nên không có khung "đang chọn" và không mở lại (bản vẽ `SoanThaoKyHieu`).

#### 5.15.4 Hộp Bảng số liệu

Bản vẽ `SoanThaoBang`. Hàng trên: Tên bảng và Đơn vị (hai cột từ `sm`); hàng nút `role="toolbar"` (Thêm hàng, Thêm cột, Xóa hàng, Xóa cột, Gộp ô, Tách ô; nút `secondary` cỡ `sm`) rồi ba `Checkbox` "Hàng đầu là tiêu đề", "Cột đầu là tiêu đề", "Căn phải cột số"; lưới ô là một `table` có tên, mỗi ô là `Input` không viền và không bo (ô tiêu đề nền `subtle`, chữ đậm; ô trong vùng chọn nhiều ô nền `primary-50`), cuộn trong khung viền `border`; dưới lưới là ô Nguồn và các dòng gợi ý (dán từ Excel, chọn nhiều ô, giới hạn). Thêm/xóa hàng cột tác động lên ô đang chọn; Thêm hàng/cột tắt ở 30 hàng, 15 cột; dán vượt giới hạn thì cắt phần thừa và báo bằng dòng `role="status"` màu `warning`. Enter trong ô xuống ô dưới, không gửi biểu mẫu; mũi tên đổi ô (trái/phải chỉ khi con trỏ ở mép chữ); chọn nhiều ô bằng Shift+bấm hoặc Alt+Shift+mũi tên rồi Gộp ô; vùng gộp không vắt qua ranh giới hàng/cột tiêu đề. Ô chứa định dạng nội tuyến (`sub`, `sup`, công thức) hiện mã HTML của ô bằng chữ đơn cách (`font-mono`) để sửa mà không mất định dạng. Ghi chú đơn vị và nguồn lưu `p.figure-note`/`p.figure-source` bắt đầu bằng nhãn "Đơn vị:" và "Nguồn:" (hoặc "Unit:" và "Source:") của ngôn ngữ người soạn. Nút chính là Chèn bảng (Cập nhật bảng khi mở lại bảng đang chọn), tắt khi bảng chưa có chữ nào.

#### 5.15.5 Hộp Hình

Hộp hai cột (bản vẽ `SoanThaoHinh`): trái là Xem trước (ảnh theo độ rộng đã chọn, chú thích) cùng nút Chọn ảnh / Thay ảnh và Xóa ảnh, dòng "Nhận PNG, JPG, WebP." và lỗi tải lên (413, 422, 429...) ngay dưới; phải là Mô tả thay thế (bắt buộc, có dấu `*` và câu hướng dẫn cho trình đọc màn hình), Chú thích dưới hình, Nguồn, Độ rộng (`Tabs` kiểu `segmented`: Nhỏ / Vừa / Rộng hết khung) và ô "Cho phép học viên phóng to hình khi thi" (`Checkbox`). Nút Chèn hình tắt khi chưa có ảnh, đang tải lên hoặc mô tả trống; mở lại một hình đang chọn thì nút là Cập nhật hình. Ảnh tải qua `POST /question-assets` (nút Hình trên thanh công cụ không còn tải thẳng); lưu thành `figure.image` với `data-width` và `data-zoom`, dòng nguồn `p.figure-source` bắt đầu bằng "Nguồn: ". Không có ở ô `allowImages={false}`; dán hoặc thả tệp ảnh vào vùng soạn vẫn tải thẳng.

#### 5.15.6 Hộp Đoạn trích

Bản vẽ `SoanThaoDoanTrich`, hai cột từ `lg` (một cột ở màn hẹp). Trái: nhóm radio "Kiểu đoạn trích" (Thơ, Văn xuôi, Tư liệu; chọn một giá trị nên là nhóm radio, mục 5.2), Nội dung (`Textarea`, bắt buộc, có dấu `*`), hai `Checkbox` "Giữ nguyên ngắt dòng" và "Đánh số dòng, 5 dòng một lần" (tắt khi không phải Thơ), Tác giả, Tác phẩm, Ghi chú nguồn. Phải: Xem trước dựng bằng chính `RichTextView` (cột số dòng bên trái, chỉ hiện số 5, 10, 15…, đếm liên tục qua các khổ) kèm câu "Văn xuôi và tư liệu lịch sử dùng cùng khối này, không ngắt dòng và không đánh số." Dòng trống tách khổ hoặc đoạn; thơ giữ ngắt dòng thì mỗi dòng là một `br`, tắt thì mỗi khổ là một dòng liền. Chú thích cuối là `footer` dạng "(Tác giả, <cite>Tác phẩm</cite>)", ghi chú nguồn là `p.figure-source`. Nút chính là Chèn đoạn trích (Cập nhật đoạn trích khi mở lại), tắt khi nội dung trống.

#### 5.15.7 Gạch chân đánh nhãn và Chỗ trống

Bản vẽ `SoanThaoTiengAnh`; chỉ có ở `fieldContext` `stem-single-choice` (gạch chân) và `set-passage` (chỗ trống).

- **Hộp Gạch chân đánh nhãn:** hiện cụm đang chọn (gạch chân) và nhóm nút nhãn A–H (ô 40×40, radio ẩn, đang chọn viền `primary-600` nền `primary-50`). Nhãn mặc định là chữ kế tiếp chưa dùng, câu dưới nhóm nút nói rõ; nhãn mà cụm khác đang dùng bị khóa (đọc là "{nhãn}, đã dùng ở cụm khác") vì hai cụm cùng nhãn chặn Sẵn sàng; hết A–H thì báo và tắt nút. Chưa bôi đen (hoặc vùng chọn trải nhiều đoạn) thì nút chính tắt kèm hướng dẫn. Mở lại trên cụm đã gạch: giữ nhãn, nút chính là Đổi nhãn, có Bỏ gạch chân. Gạch chân thường trong vùng chọn bị thay bằng nhãn.
- **Khung "Cụm đang chọn: nhãn C"** (dải `subtle` dưới thanh công cụ như khung công thức): Đổi nhãn mở lại hộp, Bỏ gạch chân gỡ nhãn khỏi cả cụm.
- **Phương án tự lấy** (Trắc nghiệm 1 đáp án, `question-editor-choice.tsx`): ô chọn "Phương án tự lấy theo các cụm gạch chân" hiện khi đề bài có cụm đánh nhãn; không lưu thành trường. Bật khi tạo cụm thứ hai trong câu mới; mở câu đã lưu thì bật chỉ khi mọi phương án đúng chữ của cụm cùng nhãn. Bật: phương án n lấy chữ thuần của nhãn n, hiện dạng khung `subtle` kèm icon khóa "theo cụm gạch chân" thay cho ô soạn, theo kịp khi sửa cụm; dòng `warning` dưới danh sách nêu nhãn thiếu hoặc thừa. Nhiều đáp án không có ô này.
- **Hộp Chỗ trống:** chèn `span.blank` gắn câu con đầu tiên chưa có chỗ trống, kèm xem trước "(số) ____" theo thứ tự câu con (1, 2, 3… ở Ngân hàng); hết câu con trống thì báo "Thêm câu con trước" và tắt nút. Mở lại trên chỗ trống đang chọn: danh sách radio các câu con còn trống (kể cả câu con của chính nó) và Xóa chỗ trống. Chip chỗ trống là hộp nét đứt màu `info` (như `rich-text.css`).
- **Câu chùm** (`question-editor-set.tsx`): bảng "Chỗ trống và câu con" (chỗ trống, câu con · dạng, đáp án, nút Sửa mở câu con) ở đầu khối câu con; chỗ trống trỏ tới câu con không có hoặc trùng số hiện chữ `danger`. Đổi thứ tự hoặc xóa câu con thì ngữ liệu tự đánh lại `data-blank` và báo qua vùng thông báo. Ở Ngân hàng (soạn, chi tiết, so sánh phiên bản, xem trước câu lẻ) chỗ trống đánh số 1, 2, 3…; khi dựng câu chùm trong đề thi (xem trước, làm thử, làm bài, xem lại trên web và app) chỗ trống thứ n hiện đúng `displayNo` của câu con thứ n (thiếu câu con tương ứng thì lấy `displayNo` câu con đầu + n − 1).

#### 5.15.8 Hộp Sơ đồ lai

Lưới thế hệ, mỗi hàng một thế hệ: P (chọn ♂/♀/Không ghi và kiểu gen cho từng bên, dấu × giữa hai bên), G (giao tử hai bên), F₁ (tỉ lệ kiểu gen và tỉ lệ kiểu hình tùy chọn); "Thêm thế hệ" thêm F₂, F₃…, từ F₂ trở đi có nút xóa thế hệ. Chữ trong ô là chữ thường; `_` và `^` tạo chỉ số dưới/trên (`F_1`, `X^A`, nhiều ký tự thì `_{12}`), hai nút Chỉ số dưới/Chỉ số trên chèn `_`/`^` tại con trỏ ô đang gõ. Xem trước hiện từng hàng dạng "P: …". Lưu thành `figure.cross` đúng mẫu `cross-diagram`: hai bên của P cách nhau ` × `, hai bên của G và tỉ lệ kiểu gen/kiểu hình của một thế hệ cách nhau ` ; ` trong cùng một ô; hàng P và G chỉ có khi có chữ, thế hệ con tính đến thế hệ cuối có chữ. Mở lại (chọn sơ đồ trong nội dung, node `crossDiagram`): hộp tự đọc node đang chọn, đọc ngược các hàng P, G, F<n> về lưới, nút chính đổi thành "Cập nhật sơ đồ lai" và sửa đúng node đó; hàng có nhãn khác P/G/F<n> bị bỏ và thẻ lạ trong ô chỉ giữ chữ. Chèn mới: con trỏ nằm trong ô bảng hay mục danh sách thì sơ đồ vào sau khối cấp đầu chứa nó, đang chọn một node khác thì vào ngay sau node đó (bản vẽ `SoanThaoSinhHoc`).

#### 5.15.9 Dán từ Word

Hộp riêng (`insert/word/`) mở từ nút "Dán từ Word" của form soạn câu hoặc khi dán nội dung Word vào ô đề bài; `onRichPaste` nhận `clipboardData` trước bước lọc HTML (bản vẽ `SoanThaoDanTuWord`). Dùng `InsertDialogShell` (rộng 980–1020px, toàn màn dưới 640px), không có hàng nút Hủy/Chèn của khung: chân hộp là `DialogFooter` riêng.

- **Mở hộp.** Nội dung dán đã là HTML Word (namespace `urn:schemas-microsoft-com:office:word` hoặc meta Generator) thì hộp mở thẳng ở bước xem lại; bấm nút ở đầu form thì hộp mở ở **vùng dán** (khung nét đứt `bg-subtle`, `border-border-strong`, `role="textbox"`, Ctrl+V) và dòng cảnh báo `warning` khi nội dung dán không phải từ Word. HTML không phải Word luôn đi đường dán cũ của ô.
- **Thanh tóm tắt** ba `StatusChip` có chữ (không chỉ màu): `success` "N công thức đã đổi đúng", `warning` "N công thức đã tự sửa, chờ xác nhận", `danger` "N công thức cần gõ lại" (gồm ảnh công thức và công thức có phần tử Word ngoài tập con); dưới là dòng `caption` liệt kê bốn lỗi tự sửa được.
- **Hai cột** (`lg` trở lên; dưới đó xếp dọc): trái "Nội dung đã dán" trong khung `border-border` `surface`, các phần Đề bài / Phương án (A. đậm + nội dung) / Lời giải tiêu đề `overline`; công thức dựng bằng KaTeX + mhchem; **chỗ tự sửa chờ xác nhận có nền `warning-bg` và viền `warning`**, ảnh công thức là viên `danger-bg` "ảnh công thức", công thức đã gõ lại nền `success-bg`, công thức đã bỏ gạch ngang. Ô chọn "Tách theo nhãn A., B., C., D. và “Lời giải”" ở đầu cột (mặc định bật với Trắc nghiệm 1 đáp án và Nhiều đáp án, ẩn với dạng khác). Phải: "Chỗ cần xem lại" kèm ô "Chỉ hiện mục chưa xử lý" (mặc định bật), mỗi mục một thẻ `rounded-xl` đánh số, tên ô (Đề bài, Phương án A, Lời giải), `StatusChip` trạng thái. Mục tự sửa có "Sau khi đổi từ Word" → "Đã sửa thành", lý do, nút **Chấp nhận** (`soft`, dấu ✓) và **Sửa tay** (ô LaTeX có xem trước; Enter lưu, không gửi cả hộp). Mục cần gõ lại có lý do, chữ ngay trước chỗ đó, nút **Gõ lại công thức** (mở hộp công thức toán, chèn đúng chỗ) và **Bỏ** (hỏi xác nhận). Dưới là danh sách "Ảnh chưa đưa vào" (ảnh thường không đọc được từ clipboard).
- **Chân hộp.** Dòng ghi chú `caption` ("Mục chưa xử lý vẫn được đánh dấu sau khi đưa vào biểu mẫu"; khi còn công thức cần gõ lại thì đổi thành lý do khóa nút), nút Hủy (`secondary`), **Chấp nhận mọi chỗ tự sửa** (`soft`, tắt khi không còn chỗ chờ), **Đưa vào biểu mẫu** (`primary`, **tắt khi còn công thức cần gõ lại chưa xử lý**).
- **Sau khi đưa vào biểu mẫu.** Ô trống thì điền, ô đã có nội dung thì `ConfirmDialog` hỏi ghi đè kèm danh sách ô. Chỗ tự sửa chưa Chấp nhận vẫn được đánh dấu trong ô bằng decoration của ProseMirror (cùng nền `warning-bg`, viền `warning`, `title` giải thích); dấu không vào HTML, mất khi tải lại trang, tự mất khi người soạn sửa công thức, và không chặn lưu.
- **Số nối xem trước với thẻ.** Mỗi chỗ cần xem lại có một số thứ tự cố định (theo thứ tự trong nội dung, không đổi khi lọc "Chỉ hiện mục chưa xử lý"): viên tròn 20px chữ 11px đậm, nền `warning` (chỗ tự sửa chờ xác nhận) hoặc `danger` (ảnh công thức chưa xử lý), chữ `surface` để đủ tương phản ở cả hai chế độ; hiện cạnh chỗ đó trong xem trước và ở đầu thẻ tương ứng (thẻ đã xử lý dùng viên trung tính). Chip "đã đổi đúng" có biểu tượng dấu tích (lucide `Check`, 14px, nét 2.6) thay cho chấm.
- **Dấu trong ô soạn** dùng cờ `!` của Tailwind (`bg-warning-bg!`, `outline-2!`, `outline-warning!`) vì `.rich-text-editor-content .rich-text-math` đặt nền và viền chip công thức bằng hai lớp và sẽ che dấu nếu không ép; viền `warning` 2px (tương phản ≥ 3:1 ở cả hai chế độ), chữ vẫn `text` trên `warning-bg` (≥ 4.5:1). Sau khi dán xong, focus chuyển tới tiêu đề "Chỗ cần xem lại" thay vì để rơi về khung hộp.

### 5.16 Thành phần và màn hình Đợt 3 (Thương mại, Bộ đề, Màn làm bài, Chấm tự luận & Làm thử)

- **Bộ thành phần câu hỏi dùng chung (`@thi360/ui/question`, `packages/ui/src/question/`):**
  - `Question` hỗ trợ 8 dạng câu hỏi ở cả hai chế độ `answer` (làm bài) và `review` (xem lại chỉ đọc): Trắc nghiệm 1 đáp án (`SingleChoiceQuestion`), Nhiều đáp án (`MultipleChoiceQuestion`), Đúng/Sai (`TrueFalseQuestion`), Trả lời ngắn (`ShortAnswerQuestion`), Điền khuyết (`ClozeQuestion`), Ghép đôi (`MatchingQuestion`), Tự luận (`EssayQuestion`: `wordLimit` là số chữ tối thiểu kèm bộ đếm `role="status"` theo `countWords` và cảnh báo không chặn nộp; có thể gắn trình soạn Tiptap qua `renderEditor`), Câu chùm (`QuestionSet`).
  - `QuestionFrame`: hỗ trợ `headingLevel` `1..6`, đánh số câu liên tục suốt bài, vùng nội dung đề gắn `data-exam-content`, cờ đánh dấu xem lại, chip `Chấm tay`, `OutcomeChip` và `ReviewPoints`.
  - `SymbolInputBar`: thanh chèn ký tự/ion/mũi tên (`DEFAULT_ION_SYMBOLS`, `shouldShowSymbolInput`) cho câu trả lời ngắn hóa học/toán trên thiết bị di động và máy tính.
  - `SegmentHeader` (`apps/web-student/src/features/attempt-player/segments/segment-header.tsx`): tiêu đề phân đoạn hiển thị `displaySegments` cho H-SCA, V-SAT (tên phân đoạn, khoảng câu, số lệnh, điểm tối đa; không có đồng hồ riêng theo phân đoạn).
  - `AttemptAudioPlayer` & `createTrialAudioAdapter`: phát audio tối đa 2 lần (`maxPlays`), không tua/không tạm dừng/không đổi tốc độ ở lượt thật; đồng bộ adapter cục bộ (`createTrialAudioAdapter`) cho màn Sinh thử / Làm thử admin.
  - `RichTextView` (`@thi360/ui/rich-text`, KaTeX + mhchem nạp động khi cần) được đưa về `packages/ui` dùng chung giữa `web-admin` và `web-student`.
  - **Ghép đôi kéo thả** (`MatchingQuestion` với `matchUi = "drag"`, `matching-drag.tsx`, `@dnd-kit/core`; UNI-2943, UNI-2950; đặc tả TSA R-14). Dùng ở màn làm bài của web học viên (`attempt-player.tsx`), xem trước câu (`question-player.tsx`) và làm thử đề (`trial-paper-view.tsx`) của web quản trị; màn xem đề tĩnh và bảng xem lại giữ nguyên. `matchUi = "select"` (ô chọn ở mỗi mục trái) vẫn là mặc định của thành phần và chỉ còn ở trang thử `/dev/question-kit`.
    - **Bố cục theo khung chứa** (`@container`, ngưỡng 640 px của khung chứa): hẹp thì một cột, khay lựa chọn nằm trên và ghim (`sticky`) ở mép trên vùng cuộn, cao tối đa `38dvh`, tự cuộn dọc kèm `scroll-shadows-y`; rộng thì hai cột, mục trái `3fr` bên trái, khay `2fr` ghim bên phải. Thẻ, nhãn và ô thả tự xuống dòng (`wrap-break-word`).
    - **Khay:** mỗi lựa chọn là một thẻ (`min-h-11`, `coarseTarget`, viền `border`, nền `surface`) có tay nắm `GripVertical` (ẩn khi khóa), chữ cái `a, b, c…` theo `optionOrder` và nội dung đầy đủ qua `MatchOptionContent`. Khi `reuseRight = false`, thẻ đã ghép rời khay và để lại ô giữ chỗ viền nét đứt, nên thứ tự các thẻ còn lại không đổi; `reuseRight = true` thì thẻ luôn ở lại khay.
    - **Ô thả** (`data-matching-slot`): mỗi mục trái là một thẻ gồm số thứ tự, nội dung mục và ô thả. Khung chứa từ 960 px trở lên thì nội dung và ô thả nằm cùng hàng, ô thả rộng tối đa `min(50%, 18rem)`; hẹp hơn thì nội dung ở trên, ô thả rộng hết thẻ ở dưới, để chữ của mục không bị ép thành cột hẹp. Ô trống viền nét đứt `border-border-strong`, chữ chờ "Kéo lựa chọn vào đây" màu `text-text-secondary` (không dùng `text-placeholder`, vì không đạt 4,5:1); đang cầm thẻ thì ô sẵn sàng đổi viền `border-primary-600` nền `primary-50`. Ô đã ghép hiện thẻ và nút bỏ ghép đứng cạnh (không lồng nút trong nút).
    - **Thao tác:** kéo thả bằng chuột hoặc ngón tay (cảm ứng giữ 150 ms trước khi kéo), bấm thẻ rồi bấm ô, hoặc bàn phím (Enter/Space cầm và đặt, mũi tên hoặc Tab tới ô, Esc hủy, Delete/Backspace bỏ ghép). Thẻ đang cầm có viền `primary-600`, nền `primary-50`, `aria-pressed="true"` và nhãn chữ "Đang cầm"; cầm thẻ từ ô thì khay hiện nút "Trả về khay". Khi đang kéo, thẻ gốc mờ `opacity-40`, `DragOverlay` vẽ thẻ nổi có bóng `shadow-lg` và giữ đủ công thức, ảnh. Đặt vào ô đã có thẻ: thẻ cũ về khay hoặc hai thẻ đổi chỗ, trong một thay đổi giá trị.
    - **Khóa** (`locked`: phần đã đóng, hết giờ, chỉ đọc): khay có huy hiệu "Đã khóa" kèm icon `Lock`; thẻ, ô và nút bỏ ghép bị tắt, giá trị giữ nguyên; thao tác cầm hoặc kéo dở bị hủy, thẻ về chỗ cũ.
    - **Trình đọc màn hình:** mỗi lần cầm, đặt, đổi chỗ, bỏ ghép, hủy phát một câu ngắn qua `LiveStatus` (`aria-live="polite"`), trong đó đặt, đổi chỗ và bỏ ghép kèm bộ đếm "Đã ghép d/n mục"; bộ đếm nhìn thấy không mang `role="status"` để không đọc hai lần.
- **Màn hình học viên & công khai (`apps/web-student`):**
  - Trang giới thiệu (`/`), Danh mục (`/` mục `#exams`, lọc theo kỳ thi/hình thức gồm Bộ đề/môn, nhãn `"Bài ôn"` cho `REVIEW`), Chi tiết sản phẩm/bộ đề (`/exams/[code]`, `ExamGoneView` cho HTTP/API `410 PRODUCT_DISCONTINUED`, `BundleUnavailableView` cho trạng thái `UNAVAILABLE` của bộ đề), Thanh toán (`/checkout/[code]` áp dụng voucher, luồng đơn 0 đồng, `/checkout/result`), Bài thi của tôi (`/home`, `groupMyExams` nhóm thẻ theo bộ chống trùng và dẫn chiếu tới bộ chính), Đơn của tôi (`/account/orders`, `/account/orders/[code]`), Hồ sơ & tài khoản (`/register`, `/verify-email`, `/forgot-password`, `/reset-password`, `/account/profile`).
    - **Dải thẻ danh mục cuộn vòng** (UNI-2888, 2026-11-27): không có thanh phân trang. Dải bắt đầu từ trang trên URL; còn cách mép phải khoảng hai thẻ thì tự tải trang kế theo đúng điều kiện lọc và nối vào cuối (thẻ khung tải ở cuối dải chỉ hiện khi đang tải; lỗi thì thẻ báo lỗi có nút Tải lại). Đã tải hết thì đi tiếp (nút →, phím →, kéo chuột vượt mép cuối) vòng về thẻ đầu; ← ở đầu dải nhảy tới cuối. Dòng tóm tắt đếm số thẻ đã hiện trên tổng.
    - **Chân thẻ danh mục cùng nhịp (chưa mua và đã mua):** mọi thẻ bài thi (`ProductCard`) dùng chung `<footer>` hai hàng cố định đáy (`mt-auto`, vạch kẻ `border-strong` phía trên) để các thẻ trong cùng hàng/carousel thẳng hàng đáy và chiều cao đều nhau. Hàng trên là hàng thông tin: bên trái là giá (`ProductPrice` cho thẻ chưa mua/hết lượt) hoặc `StatusChip` quyền sở hữu (`AccessStatus`: `"Đã mua · Còn N lượt"` tông `success` cho `CAN_START`, `"Đang làm dở"` / `"Đang làm dở · Còn N lượt"` tông `info` cho `IN_PROGRESS` — không ghép số lượt vào chữ nút), bên phải là liên kết `"Xem chi tiết ↗"` giữ cùng vị trí ở mọi trạng thái. Hàng dưới là hành động (`AccessAction`): thẻ chưa mua có một nút rộng hết hàng; thẻ đã mua có nút chính `"Vào bài thi"` / `"Tiếp tục"` dùng `Button variant="primary"` (đúng token màu sáng/tối) và nút phụ `"Mua thêm lượt"` dùng `Button variant="outline"`, xếp hai cột đều nhau trên một hàng khi đủ chỗ (`repeat(auto-fit, minmax(min(9.75rem, 100%), 1fr))`) và tự xếp dọc không vỡ chữ, không tràn trên màn hẹp hoặc cỡ chữ lớn. Trang chi tiết (`BuyPanel`, `variant="detail"`) giữ dòng số lượt/ghi chú và hai nút xếp dọc cùng `variant="primary"` cho nút chính.
    - **Bề rộng thẻ và căn giữa** (UNI-2888): bề rộng thẻ chia theo bề ngang dải (container query, ngưỡng 42/61/80/100rem cho 2,25/3,25/4,25/5,25 thẻ), nên luôn lộ khoảng 1/4 thẻ kế ở mép phải; thẻ không hẹp dưới khoảng 18rem. Ít bài, vừa một hàng thì dải căn giữa (`justify-content: safe center`) và ẩn nút ←/→, dòng gợi ý kéo.
    - **Ô khuyến mãi trong giá** (UNI-2888): có khuyến mãi tự động thì `ProductPrice` là ô nền `warning-bg` viền `warning`: dòng đầu biểu tượng nhãn + tên chương trình (lý do được giảm), dòng giữa giá cuối + chip `-n%` nền `danger-solid` + giá gốc gạch ngang, dòng cuối "Kết thúc dd/MM". Dùng chung ở thẻ danh mục và khung mua trang chi tiết. Nhãn `-n%` trên bìa (`DiscountBadge`) là điểm nổi nhất thẻ: nền vàng, chữ `text-title` đậm, biểu tượng phần trăm, viền trắng 2px và bóng vàng; có ở cả bìa mặc định và góc trên phải ảnh bìa riêng.
    - **Thẻ "Bài thi của tôi"** (`/home`, `MyExamCard`, `ExamCover`, `.workspace-shelf`): thẻ dọc trong lưới `auto-fill` (`repeat(auto-fill, minmax(min(17.5rem, 100%), 1fr))`, 1 cột ở 360px, 2 cột ở 768px, 4 cột ở 1440px, thẻ cùng hàng cao bằng nhau). Đầu thẻ là vùng ảnh bìa tỉ lệ 16:9 full bề ngang, bo hai góc trên theo thẻ (`overflow-clip rounded-xl`); có `coverUrl` thì hiển thị ảnh `object-cover`, không có (hoặc ảnh lỗi) thì dùng bìa minh họa SVG ngang theo 4 nhóm màu token `data-ink` (mã kỳ thi lớn + hình vẽ); `StatusChip` trạng thái (`Có thể bắt đầu` / `Đang làm` / `Hết lượt`) đặt nổi góc trên-phải ảnh kèm viền sáng tách nền. Thân thẻ xếp theo thứ tự: (a) tên kỳ thi dạng chữ `caption` màu `text-muted`, một dòng cắt `…` kèm `title` đầy đủ, không để trong chip; (b) tiêu đề bài (`data-exam-content`) cỡ `title` tối đa hai dòng (`line-clamp-2`); (c) một dòng thông tin `caption` `text-muted` gộp hình thức, phạm vi/môn (`PART` bọc `data-exam-content`), số câu và thời lượng mỗi lượt nối bằng ` · `, tự xuống dòng, không chip; (d) hàng nhãn nhỏ tối đa hai nhãn: nguồn (tên lớp kèm icon `Users` hoặc "Đã mua") và "Bài ôn" nếu là `REVIEW`. Chân thẻ (`<footer>` có `mt-auto`, ngăn bằng một vạch `border-t`) gồm hàng chính trái "Lượt còn lại N", phải duy nhất một nút chính (`Bắt đầu` / `Tiếp tục` / `Mua lại`); hàng phụ (`Xem kết quả`, `Lịch sử`, `Mua thêm lượt` và các ghi chú hết lượt/ngừng bán/đơn chờ) chỉ render khi có nội dung, không để vạch kẻ hay khung trống. Thẻ `CheckingExamCard` giữ bố cục ngang riêng phía trên danh sách.
  - **Màn chuẩn bị không sinh được đề** (UNI-2952): ba thông điệp tách biệt (đề thiếu câu, kèm chỗ thiếu tới mức biết được: phần, môn, dòng, vị trí; quá thời gian; lỗi chung), câu "Lượt của bạn không bị trừ." và nút Thử lại. Vùng lý do là `role="alert"` có tên truy cập; tên phần, môn trong `data-exam-content`. Chuỗi dưới `attempt.shortage`.
  - **Màn chuẩn bị và làm bài (`/prepare/[entitlementId]`, `/attempts/[id]`):** `PrepareView` / `PreparingScreen` và `AttemptPlayer`, `QuestionNav` (gồm cụm phân đoạn `displaySegments`, bộ lọc tất cả/chưa làm/đánh dấu), đồng hồ theo phần hoặc chung (`server-clock.ts`), `PartNavigation` chuyển phần tuần tự `SEQUENTIAL` (ngoại lệ `THPTQG` chuyển tự do `FREE` giữa các phần theo BS 4), `PartChoiceView` chọn phần sau & chờ sinh đề nền (`STARTING`/`GENERATING`), lưu bản nháp IndexedDB ngoại tuyến (`attempt-draft/db.ts`, `AttemptSaveQueue`) & đồng bộ khi nối lại, hộp thoại tiếp quản phiên (`TakeoverDialog` / `SessionEvictedView`) và chế độ chỉ xem ở tab thứ hai (`ReadonlyTabBanner` / `AttemptTabLock`).
    - **Đầu trang dính của màn làm bài** (UNI-2826, 2026-11-26): hàng điều khiển không bao giờ xuống dòng: đồng hồ, trạng thái lưu, Hoàn thành phần hoặc Nộp bài, nút thu gọn (44px trên màn cảm ứng). Dưới 640px hàng này đứng đầu, rộng hết hàng; trạng thái lưu chỉ còn biểu tượng (chữ cho trình đọc màn hình và `title`). Từ 640px tên bài (hoặc chip phần đang làm khi thu gọn) bên trái, điều khiển bên phải.
      - **Mở:** thêm tên bài (dưới 640px) và dải phần thi cuộn ngang, không hiện thanh cuộn, tự đưa phần đang làm vào tầm nhìn.
      - **Thu gọn:** chỉ còn hàng điều khiển (dưới 640px ẩn chip phần).
      - **Dưới 1024px:** thanh "đã trả lời · danh sách câu" của `QuestionNav` gắn vào đầu trang (portal vào `[data-attempt-question-bar-slot]`), nên luôn thấy khi cuộn; từ 1024px cột danh sách câu bên phải dính như cũ.
      - Chiều cao đầu trang chỉ đổi theo khoảng bề rộng và trạng thái thu gọn, không đổi theo độ dài chữ.
    - **Màn hình sau khi nộp bài** (`AttemptSubmittedView`, UNI-1777): đặt trong khung điều hướng học viên (`StudentHeader variant="workspace"`), phía trên thẻ có liên kết quay lại "← Bài thi của tôi" (`/home`). Thẻ lớn bo góc 16px chia hai tầng: tầng trên nền chuyển sắc từ `surface` sang `success-bg` gồm biểu tượng dấu tích xanh, tiêu đề ("Nộp bài thành công" / lý do hết giờ), phụ đề "Bài làm của bạn đã được ghi nhận.", nút chính "Xem kết quả →" và nút phụ "Về Bài thi của tôi", bên phải (từ `md`) là hình minh họa SVG inline phiếu trắc nghiệm dùng hoàn toàn biến token; tầng dưới trên nền `surface` gồm hàng tên bài (`data-exam-content`), dòng thông tin "Kỳ thi · Môn/Phạm vi · Lần n" cùng `StatusChip` trạng thái chấm (`SCORED`/`GRADING`/`PENDING_REVIEW`/`GRADING_ERROR`), và hàng 3 chỉ số (`<dl>`, 1 cột trên màn hẹp, 3 cột từ `sm`): Nộp lúc (`HH:mm · dd/MM/yyyy`), Thời gian làm bài, Đã trả lời (`x/y câu`; thiếu dữ liệu hiện `—`).
  - **Màn kết quả, xem lại và lịch sử (`/attempts/[id]/result`, `/attempts/[id]/review`, `/history`):** nhãn `"Chờ chấm"` (`PENDING_REVIEW`) khi còn tự luận chưa chấm, `"Đã chấm"` (`SCORED` trên `web-student`, còn `"Đã có điểm"` là nhãn chip trạng thái của `web-admin` `/attempts`), trạng thái `"Đúng một phần"` (`PARTIAL`), `SegmentBreakdownSection` cho H-SCA/V-SAT (bảng trên màn rộng, `CardList` trên khung hẹp), hiển thị kết quả V-ACT (`"Điểm luyện tập"` trên thang điểm cấu hình như `1.200` + 4 thành phần + `ThinkingSubsections` tách riêng tiểu mục 12/18 câu Tư duy khoa học), tải ảnh lời giải qua endpoint bảo vệ (`/api/v1/me/attempts/{attemptId}/solution-assets/{assetId}`).
- **Màn hình quản trị Đợt 3 (`apps/web-admin`):**
  - Tab Thông tin bán (`/exams/[id]/listing`, `ExamListingView`; nút Người mua (cần `ORDER.VIEW`) gắn lên hàng tiêu đề khung soạn qua `ExamEditorActions`, cạnh Lịch sử phiên bản + ảnh bìa + cảnh báo chấm tay `MANUAL_GRADING_REQUIRED`), Khuyến mãi (`/promotions`), Bộ đề (`/bundles`), Đơn hàng, người mua, hoàn tiền & đối soát (`/orders`, `/orders/[code]`, `/orders/buyers`, `OrderAttentionStrip` 6 loại gồm khoản thu thừa `DUPLICATE_UNREFUNDED` & thanh toán báo thành công muộn `LATE_SUCCESS_PENDING`), Hồ sơ học tập (`/users/[id]?tab=learning`, `LearningProfileTab` nối Quyền sử dụng và Lịch sử lượt thi).
  - Chấm tự luận, Vận hành lượt & Làm thử: `GradingListView` (bộ lọc + số đếm theo trạng thái), `GradingItemView` (chấm ẩn danh, tiêu chí chấm, đếm chữ, lưu nháp/hoàn tất/mở lại), `AttemptListView` / `AttemptDetailView` (tra cứu lượt, chấm lại `GRADING_ERROR`, đánh dấu hỏng `FAULT_CLOSED`, cấp bù 1 lượt với `ATTEMPT.COMPENSATE`), `PreviewTrialView` ("Làm thử như học viên" tại `/exams/[id]/preview/[previewId]/try`, từ màn Sinh thử trong `/exams/[id]/review`, dùng chung `@thi360/ui/question` + `AttemptAudioPlayer` cho mọi kỳ thi).

### 5.17 Thành phần AI và màn quản trị AI (lô 2)

Ghi lại các thành phần đã gộp trên nhánh cho màn Cấu hình AI (đối chiếu D-01), khối AI dùng chung và bảng trạng thái giải thích (đối chiếu D-06), cùng phần phiếu nội bộ lỗi câu hỏi và ngăn xem nguồn AI ở bàn hỗ trợ. Phần tab Phân tích luyện thi (lô 3) và app native (lô 4) cập nhật ở các lô sau.

- **Menu và màn Cấu hình AI (`apps/web-admin/src/app/(shell)/ai-config/page.tsx`, `apps/web-admin/src/features/ai-config/`, đối chiếu D-01):**
  - **Lối vào và bảo vệ quyền:** mục **Cấu hình AI** (`/ai-config`, icon `Sparkles`) trong nhóm **Hệ thống** (`apps/web-admin/src/lib/navigation.ts`), chỉ hiện khi có quyền `AI_CONFIG.MANAGE` (không liệt kê ở màn Phân quyền vì `assignable = false`; chỉ platform admin truy cập). `AiConfigView` kiểm tra `can("AI_CONFIG.MANAGE")` và phản hồi 403 để hiển thị `ForbiddenView`.
  - **Bố cục hai khu vực (`AiConfigView`):** xếp dọc trên màn hẹp, xếp ngang từ `lg` với cột điều hướng trái `272px` (`Card`) và khung nội dung phải co giãn (`min-w-0 flex-1`). Cột trái chia hai nhóm tiêu đề `overline`: **Kết nối model** (`Model chính` icon `Cpu`, `Đọc ảnh` icon `ImageIcon`, `Chuyển giọng nói` icon `Mic` — mỗi mục có dòng tóm tắt nhà cung cấp/chế độ/model và `StatusChip` Bật/Tắt) và **Theo dõi** (`Thống kê token` icon `BarChart3`, tóm tắt kỳ + số lời gọi và `Badge` `tabular-nums` tổng token vào).
  - **Bốn trạng thái chuẩn:** đang tải (`AiConfigSkeleton` với `role="status"`), rỗng chưa cấu hình (dải thông tin `info-bg` / `info` nhắc thiết lập ban đầu), lỗi tải (`EmptyState` có nút Thử lại), có dữ liệu (biểu mẫu kèm dải cảnh báo xung đột phiên bản 409 `warning-bg` có nút Tải lại, dải lỗi chung `danger-bg` `role="alert"` và `LiveStatus`).
  - **Biểu mẫu kết nối (`ConnectionPanel`):** công tắc `Switch` bật/tắt AI (ở `MAIN`) hoặc bật/tắt kết nối phụ (`VISION`, `STT`); khối phụ chọn chế độ *Dùng chung kết nối của model chính* (`SHARED`, hiện dòng tóm tắt kế thừa nhà cung cấp, chuẩn API cho `VISION`, URL và 4 ký tự cuối của khóa) hoặc *Kết nối riêng* (`OWN`). Chọn nhà cung cấp (`OPENAI`, `ANTHROPIC`, `CUSTOM`; riêng `STT` là `OPENAI`, `CUSTOM`, `ELEVENLABS`, không có `ANTHROPIC` và cảnh báo xung đột nếu `STT` dùng chung khi `MAIN` là `ANTHROPIC`). Ô **Chuẩn API** (`CHAT_COMPLETIONS` / `RESPONSES`) chỉ hiện cho `MAIN` và `VISION` kết nối riêng kiểu `OPENAI`/`CUSTOM` (ẩn ở `STT` và `ANTHROPIC`). Ô **Khóa API** chỉ hiện 4 ký tự cuối đã lưu; đổi kiểu nhà cung cấp hoặc `Base URL` yêu cầu nhập khóa mới. Ô **Model** dùng `Select` sau khi bấm *Tải danh sách* hoặc chuyển sang nhập tay (riêng `ELEVENLABS` luôn kèm gợi ý `scribe_v2`, `scribe_v1`). Nút *Kiểm tra kết nối* hiển thị kết quả ngay trong thẻ (thành công kèm độ trễ, model trả về; lỗi kèm mã HTTP/mã nhà cung cấp). Chân thẻ hiện phiên bản, thời điểm cập nhật và cặp nút *Hủy thay đổi* / *Lưu*.
  - **Thống kê token (`UsagePanel`):** thanh `Tabs variant="content"` chọn kỳ (`TODAY`, `D30`, `ALL`), lưới 4 thẻ số liệu (`grid-cols-2 md:grid-cols-4`, `tabular-nums`: Số lời gọi, Token vào, Token ra, Âm thanh kèm `StatusChip` `warning` nếu có tệp không đọc được thời lượng), `Table` dùng chung (tự chuyển `ListCard` ở `breakpoint: 520`, đủ trạng thái `loading`/`refreshing`/`empty`/`error`; cột model dùng `font-mono`, các cột số căn phải `tabular-nums`, lời gọi thiếu `usage` ghi nhãn "không rõ token" kèm ghi chú số lời gọi) và dải tổng kết cuối bảng.

- **Khối AI dùng chung web học viên và trạng thái giải thích (`apps/web-student/src/features/ai/`, đối chiếu D-06):**
  - **Thành phần:** `AiBlock` (`ai-block.tsx`), `AiText` (`ai-text.tsx`), `AiFeedbackLink` (`ai-feedback-link.tsx`), kiểu hợp nhất phân biệt `AiBlockState` (`types.ts`) và `recordAiOutputView` (`api.ts`).
  - **Khung `AiBlock`:** dựng từ `Card` (`border-border-strong bg-surface`), `LiveStatus` phát thông báo trạng thái cho trình đọc màn hình, tiêu đề `h4` kèm icon `Sparkles` màu `primary-text`, khe `headerAction` (cho nút thu gọn/mở ở màn tích hợp). Khi khối đang mở và có bản hiển thị (`displayedAiOutput`), `AiBlock` tự gọi `onOpen(outputId)` đúng một lần cho mỗi `outputId` trong phiên để ghi nhận lượt mở xem (`POST /api/v1/me/ai-outputs/{outputId}/view`).
  - **10 trạng thái hiển thị của `AiBlockState`:**

| Trạng thái (`kind`) | Hiển thị trong `AiBlock` |
|---|---|
| `Hidden`, `NoBenefit`, `MediaUnsupported` | Không render khối (`return null`) |
| `Creatable` | Dòng gợi ý + nút `Button variant="soft" size="sm"` tạo nội dung AI (`onCreate`) |
| `Generating` (chưa có `previous`) | Vùng `aria-busy="true"`, icon `LoaderCircle` xoay (`motion-reduce:animate-[spin_6s_linear_infinite]`), chữ `"Đang tạo…"` và 3 thanh `Skeleton` |
| `Generating` (có `previous`) | Hiện bản cũ + chip `info-bg`/`info` `"Đang cập nhật"` kèm spinner ở đầu khối |
| `Failed` (chưa có `previous`) | Hộp `danger-bg` viền `danger/30` chữ `danger` kèm icon `AlertCircle` (`"Lỗi dịch vụ"`) + nút `secondary` `"Thử lại"` (`onRetry`) |
| `Failed` (có `previous`) | Hiện bản cũ + chip `danger-bg`/`danger` `"Không cập nhật được"` ở đầu khối + nút `secondary` `"Thử lại"` |
| `Ready` | Hiện nội dung bản AI hiện tại qua `renderContent(output)` |
| `Outdated` | Hiện `previous`; khi `refresh = "CREATE"` kèm chip `info` `"Đang cập nhật"` ở đầu khối; khi `refresh = "NONE"` chỉ hiện bản cũ |
| `Paused` | Tiêu đề `"Tính năng AI tạm ngưng"` và dòng phụ `"Chưa có bản nội dung AI."`, không có nút tạo |
| `NotEnoughData` | Tiêu đề `"Chưa đủ dữ liệu"` kèm danh sách gạch đầu dòng `reasons` |

  - **Nội dung văn bản thuần + công thức (`AiText`):** tách văn bản thuần và công thức `\(...\)` / `\[...\]` bằng `parseAiTextSegments`, dựng công thức bằng `renderMath` (`@thi360/ui/rich-text`, KaTeX), **không** dùng `dangerouslySetInnerHTML`; công thức khối dùng `block overflow-x-auto`.
  - **Cảnh báo rà soát, dấu thời gian và liên kết báo:** khi `output.underReview === true`, hiện dải `warning-bg` viền `warning/40` chữ `warning` kèm icon `Info` (`"Nội dung câu này đang được kiểm tra lại"`). Chân khối (ngăn bằng `border-t border-border`) gồm thẻ `<time>` định dạng `Bản ngày dd/MM/yyyy · HH:mm` theo `APP_TIME_ZONE` (`tabular-nums`, `formatAiTimestamp`) và liên kết `AiFeedbackLink` (`"Báo nội dung AI chưa đúng"`, icon `Flag`, vùng bấm tối thiểu `min-h-11`, `focusRing`, trỏ tới luồng tạo phiếu hỗ trợ loại `AI` qua `composeLink("AI", outputId, from)`).

- **Bàn xử lý hỗ trợ web admin: phiếu nội bộ lỗi câu hỏi và ngăn xem nguồn AI (`apps/web-admin/src/features/support/`):**
  - Bộ lọc và danh sách (`filters.ts`, `queue.tsx`): bổ sung loại `QUESTION` (*Lỗi câu hỏi*) và kênh `SYSTEM`; phiếu nội bộ không có chủ phiếu hiển thị `—`.
  - Chi tiết phiếu (`detail.tsx`): phiếu `QUESTION` hiện `QuestionConflictPanel` (`Card` + `SectionTitle` kèm số lần báo, danh sách `<dl>` mã câu hỏi `font-mono`, phiên bản, số lần báo `tabular-nums`, mô tả từ AI và nút `"Mở bản AI"` kèm `Badge` `outputId`).
  - Ngăn trượt `AiSourceDrawer` (`ai-source-drawer.tsx`, `Drawer` rộng tối đa `600px` từ `sm`): dùng chung cho phiếu loại `AI` (`variant="ai"`) và `QUESTION` (`variant="question"`), tải `GET /api/v1/admin/support/tickets/{id}/ai-source`; đủ bốn trạng thái (`Skeleton` khi tải, `EmptyState` khi rỗng hoặc lỗi 403/404/chung kèm nút Thử lại, có dữ liệu); hiện `Badge` tính năng/ngôn ngữ, thời điểm công bố (`EventTime`), khối `QuestionContextSection` (bọc `data-exam-content`, dùng `RichTextView`/`SafeMathText`, `OutcomeChip`, `OutcomeGlyph`) và nội dung AI dạng văn bản thuần + KaTeX (`SafeMathText`).

## 6. Icon và hình ảnh

- Icon: **lucide-react**, nét 1.75–2px, 16px trong nút, 18px trong menu, 20px độc lập.
- Ô icon: vuông 32–40px bo góc 10px, nền `primary-50`, icon `primary-text`.
- Ảnh thẻ bài thi tỉ lệ 16:9, bo hai góc trên theo thẻ.

## 7. Chuyển động

Đặc tả đầy đủ (bảng số, lý do, cách kiểm): `docs/specs/2026-12-09-chuyen-dong.md` (UNI-3089). Luật chung cho web, Android, iOS:

- **Không cắt cứng** khi hai trạng thái liên quan về không gian (mở rộng/thu gọn, tab, menu, thông báo xếp chồng → danh sách): luôn có chuyển tiếp.
- **Ba lò xo, không thêm:** `snappy` (response 0,30 s, ζ 0,82) cho vật nhỏ đổi vị trí; `smooth` (0,42 s, ζ 1) cho vật lớn và đổi kích thước; `bouncy` (0,35 s, ζ 0,62) chỉ khi thả nút và dấu hiệu thành công. Web: `var(--ease-spring-*)` + `var(--duration-spring-*)`; iOS `.spring(response:dampingFraction:)`; Android `spring(dampingRatio, stiffness)` (stiffness 439/224/322). Không viết số trong component.
- **Mỗi thành phần một động từ** (bảng mục 3 của đặc tả): nút nhấn xuống (scale 0,97), tab trượt sang, công tắc lật qua, menu mở ra từ chỗ bấm, dialog nổi lên, drawer trượt vào, khối mở rộng mở ra, toast xếp chồng rồi mở thành danh sách.
- **Thoát nhanh hơn vào** (`--ease-in`, khoảng 60–70% thời lượng vào), không nảy.
- **Màn làm bài giữ yên:** chọn đáp án đổi màu 100 ms, không nảy; đồng hồ không hiệu ứng; chuyển câu chỉ hiện dần 150 ms.
- **Không:** kính mờ, phát sáng, thị sai, pháo giấy, lặp vô hạn (trừ spinner, khung xương), animate `width/top/left` trên vùng lớn, chặn bấm trong lúc chạy hiệu ứng.

- Chuyển trạng thái màu, viền, bóng: 150ms `ease-out`.
- Dialog và drawer: vào theo lò xo `smooth` (500 ms); thoát dialog 150 ms, drawer 200 ms, `--ease-in`.
- Đổi trang con trong nhóm tab điều hướng: nội dung mới hiện dần và trượt lên 4px trong 200ms `ease-out` (`animate-route-in`, khai báo ở `tokens.css`); tiêu đề trang và thanh tab đứng yên. Không chuyển focus bằng mã: focus ở lại liên kết vừa bấm.
- Bảng đang tải lại: phần thân mờ còn 60% trong 150ms, không đổi kích thước.
- Trạng thái chấm đổi khi đang mở màn (màn "Nộp bài thành công", UNI-3145): màn tự hỏi lại kết quả mỗi 3 giây, tối đa 2 phút (dùng chung `useAttemptResultQuery` với màn kết quả). Khi thấy "Đang chấm" chuyển sang trạng thái khác: chip trạng thái bật lên theo `bouncy` (`student-success-pop`, dấu hiệu thành công; không áp cho lỗi chấm), dòng phụ đổi chữ trong vùng `aria-live="polite"`, điểm tổng hiện dần rồi đếm lên (`AnimatedScore`). Mở lại màn khi đã chấm thì không chạy hiệu ứng. Không tự chuyển trang.
- Tôn trọng `prefers-reduced-motion`: mọi hiệu ứng trên kèm `motion-reduce:animate-none` / `motion-reduce:transition-none`. Riêng phần tử có hiệu ứng gắn với `data-[state=…]` (dialog, drawer, menu) thì viết `motion-safe:data-[state=open]:animate-*`, không viết `motion-reduce:animate-none` (biến thể theo trạng thái thắng và hiệu ứng vẫn chạy). Spinner của nút đang xử lý quay chậm lại (6 giây một vòng) thay vì dừng hẳn, để vẫn thấy là đang chạy.
- **Thành phần và hook dùng chung trên web (`@thi360/ui`):** `ExpandablePanel` + `CollapsibleChevron` (khối mở rộng chiều cao và mũi tên xoay đồng nhịp), `useSlidingTabIndicator` + lớp `tab-indicator-motion` (vạch/nền trượt cho tab và thanh bên), `usePrefersReducedMotion` / `prefersReducedMotion` (đọc giảm chuyển động trong JS), `useListFlip` (FLIP dồn chỗ danh sách); màn mới tái dùng thay vì tự viết lại.

## 8. Truy cập và ngôn ngữ

- Độ tương phản: mọi chữ trên nền đặc hoặc nền nhạt phải đạt AA (4,5:1) ở cả hai chế độ sáng/tối; `packages/ui/src/styles/tokens.test.ts` liệt kê từng cặp và kiểm. Chữ màu chính dùng `primary-text`, nền nút chính dùng `primary-fill`, không dùng `primary-600` cho hai việc này. Không dùng `text-muted` cho chữ dưới 12px.
- **Quyết định 2026-11-13 (UNI-2559, M.Trường chọn phương án 2 và màu nhấn A):** bản trước giữ `primary-600` làm nền nút chính để đúng trang tham khảo, nhưng đo thực tế chữ trắng trên `#059669` chỉ 3,77:1, chữ `primary-600` trên `primary-50/100` chỉ 3,58/3,43:1 và chữ trắng trên `#F59223` chỉ 2,33:1, đều dưới AA cho chữ 14px. Đổi thành: chữ màu chính và nền nút chính `#047857` (5,21/4,99:1 trên nền nhạt, 5,48:1 với chữ trắng), hover `#065F46`, bấm `#064E3B`; chữ trên nút nhấn `#1A1A1F` (7,44:1), nền `#F59223` giữ nguyên; chữ lỗi `#B91C1C` (nền `#FEF2F2` 5,9:1; `#DC2626` chỉ 4,41:1). Bảng token dưới đây thắng các bản vẽ `docs/design/*.dc.html` ở những màu này. (Từ UNI-2966 bộ xanh lá này không còn; màu chính và màu nhấn theo 18 bộ ở mục 9.1.)
- **Thành phần không phải chữ đạt 3:1** (WCAG 1.4.11; quyết định 2026-11-15, UNI-2562): nền nút chính, checkbox/switch đang bật, viền thẻ/chip/ô đang chọn đạt 3:1 với nền trang, nền thẻ và nền phụ ở cả hai chế độ. Từ UNI-2966 màu nút chính, chữ trên nút, `primary-600` của 18 bộ lấy đúng tệp thiết kế (mục 9.1): chế độ tối mọi bộ là nền sáng chữ tối `#11181C`. Mục menu đang mở đã có thanh dọc màu `primary-text` nên không phụ thuộc nền `primary-50`. `tokens.test.ts`, `palettes.source.test.ts` và `mobile-tokens.test.ts` kiểm các cặp này.
- Mọi điều khiển dùng được bằng bàn phím, có vòng focus nhìn thấy được. Nút chỉ có icon phải có `aria-label`. Tắt viền ngoài mặc định bằng `outline-hidden` (ở chế độ tương phản cao vẫn còn viền), **không dùng `outline-none`**.
- Vùng bấm tối thiểu 44×44px trên màn cảm ứng (mục 5.1).
- Không truyền đạt trạng thái chỉ bằng màu: chip trạng thái luôn có chữ.
- Ngôn ngữ mặc định tiếng Việt, có thêm tiếng Anh (quyết định 2026-11-14). Thanh trên cùng có hai nút icon 36px ngay bên trái avatar: chuyển sáng/tối (mặt trời khi đang sáng, mặt trăng khi đang tối) và chọn ngôn ngữ (icon dịch, mở danh sách Tiếng Việt / English); cả hai có `aria-label` và tooltip, lưu theo từng người bằng cookie. Trang đăng nhập và landing có hai nút này ở góc trên phải. Chuỗi hiển thị nằm trong file dịch (`next-intl`), hai tệp `vi.json` và `en.json` cùng bộ khóa. Ngày `dd/MM/yyyy`, số dùng dấu chấm phân tách nghìn.
- Chỉ chữ giao diện là song ngữ. Nội dung đề (câu hỏi, tên bài, tên phần, mục, nhóm, phân đoạn lấy từ mẫu hoặc do admin gõ) hiện đúng như đã lưu, kể cả khi giao diện ở tiếng Anh (quyết định 2026-11-19). Vùng hiện nội dung đề gắn `data-exam-content` để phép kiểm lẫn ngôn ngữ bỏ qua. Tên lấy từ danh mục dùng chung (kỳ thi, môn…) vẫn song ngữ: giao diện tiếng Anh hiện tên tiếng Anh nếu có, chưa có thì tên tiếng Việt (`pickName`).
- Cách dùng `data-exam-content` (FS-4): gắn trên phần tử bao nội dung do người soạn hoặc người học nhập (đề bài, phương án, ngữ liệu, gợi ý `inputHint`, câu trả lời hiện lại), không gắn trên nhãn giao diện và không bọc cả màn. Thành phần của `@thi360/ui/question` đã gắn sẵn; màn dùng `RichTextView` cho nội dung đề tự bọc. `auditMixedLanguage` của `e2e/tests/helpers/visual-matrix.ts` bỏ qua cả cây con của thuộc tính này (trang `en` có chữ Việt có dấu, trang `vi` có từ giao diện tiếng Anh, ở ngoài vùng đó là lỗi); phép kiểm tương phản và tràn ngang vẫn tính cả vùng này.

## 9. Tùy chỉnh giao diện

Giữ bộ cấu hình giao diện như reap, áp dụng **toàn hệ thống** (web admin và web học viên dùng chung một cấu hình). Chi tiết ở spec mục 13.

- **Lối vào:** một mục trong **menu chính** của trang quản trị (nhóm "Hệ thống" → "Tùy chỉnh giao diện"), chỉ hiện với người có quyền `APPEARANCE.MODIFY`. Không đặt trong menu avatar và **không dùng nút nổi** ở mép màn hình như reap.
- **Trang tùy chỉnh** (UNI-2966, dựng đúng tệp thiết kế `man-tuy-chinh-giao-dien-admin-18-bo.html`): hai cột, trái 3 phần là các thẻ tùy chọn, phải 2 phần là Xem trước; `flex-wrap` với cơ sở 540px và 360px nên màn hẹp tự xếp một cột.

| Thẻ | Nội dung |
|---|---|
| Chế độ mặc định | Radio Sáng / Tối. Đổi chỉ cập nhật bản nháp và vùng xem trước |
| Bộ phối màu | 4 tab `Tương phản ấm – lạnh`, `Chuyển sắc đồng điệu`, `Đồng tông tối giản`, `Tất cả (18)` (`role=tablist`, ←/→ vòng, Home/End; chấm ở tab chứa bộ đang chọn); mở ở tab đầu. Dưới tab là câu giải thích nhóm. Lưới thẻ 1/2/3 cột (≥600px 2, ≥1200px 3); mỗi thẻ là nút `aria-pressed`: ô "Aa" tô màu nút chính và màu nhấn theo chế độ đang nháp, tên bộ, huy hiệu Mặc định, dòng mã `fill · accent`; thẻ đang chọn có dấu ✓. Tab Tất cả chia 3 khối có tiêu đề nhóm |
| Tự tùy chỉnh | Thẻ riêng dưới thẻ Bộ phối màu. Bấm khi đang ở một bộ có sẵn luôn chép `scale[600]` và màu nhấn Sáng của bộ đang chọn vào hai ô Màu chính, Màu nhấn (ô màu + ô mã `#RRGGBB`); báo lỗi định dạng sau khi rời ô; cảnh báo tương phản hoặc dòng "Hai màu dùng được" |
| Xem trước | Phụ đề `{bộ} · chế độ {mode}`; dải màu chính đủ 10 bậc 50–900; hộp xem trước (logo, tiêu đề, chữ phụ, liên kết, Nút chính / Nút phụ / Vào thi ngay, mục menu đang chọn, chip Hoạt động / Lỗi, ô nhập); thẻ bài thi cổng học viên (dải hero chuyển sắc, `-20%`, Mua bài thi, Vào bài thi; hai nút cùng một hàng khi đủ chỗ, màn 390px xếp hai hàng để không cắt chữ, lệch tệp thiết kế có chủ ý, D-68: lòng thẻ 241–256px, hai nút cần khoảng 255px ở vi và 285px ở en); bảng tương phản 3 dòng; chú thích nhãn trạng thái giữ màu và mỗi lần lưu ghi nhật ký |

- **Người chưa tự chọn sáng/tối** dùng chế độ mặc định ở trên (cài sẵn: **Sáng**). Không tự theo chế độ sáng/tối của hệ điều hành (`prefers-color-scheme`); người dùng đổi bằng nút sáng/tối ở thanh trên, lựa chọn lưu bằng cookie (quyết định 2026-11-15, S-09).

Không có tùy chọn bố cục và kích thước: sidebar, toolbar, bo góc, chiều cao điều khiển cố định theo tài liệu này.

- Thanh dưới cùng: **Khôi phục mặc định** (kiểu Phụ) và **Lưu và áp dụng** (kiểu Chính). Thay đổi chưa lưu chỉ hiện ở vùng xem trước.
- Khi màu tự chọn làm chữ khó đọc (tương phản dưới 4,5:1), hiện cảnh báo ngay cạnh ô chọn màu; hệ thống tự chọn màu chữ đọc được trên nền màu chính (mục 9.1).
- Vì màu đổi được, thành phần **chỉ dùng token** (`primary-text`, `primary-fill`, `text`, `border`…), không viết mã màu. Chế độ tối định nghĩa lại các token trung tính; không viết kiểu riêng cho chế độ tối trong thành phần.

### 9.1 Bộ phối màu và cách suy token

Nguồn sự thật: hai tệp thiết kế UNI-2966 (`phoi-mau-sau-khi-ra-9d2e.html`, `man-tuy-chinh-giao-dien-admin-18-bo.html`). Dữ liệu sinh một lần vào `packages/ui/src/theme/palettes.ts` (`PRESET_PALETTES`), kiểm từng ký tự với oracle `packages/ui/src/theme/__fixtures__/palette-source.json` bằng `palettes.source.test.ts`. Tên vi/en của bộ ở `messages` web quản trị (`appearance.presets.<id>`).

18 bộ = 6 tông gốc (`ocean`, `navy`, `mint`, `rose`, `lavender`, `amber`) × 3 nhóm, mã `<tông>-<nhóm>`. Ba bộ cùng tông dùng chung dải màu chính 50–900 và bậc nút; chỉ khác màu nhấn:

| Nhóm | Tên (vi / en) | Quy tắc màu nhấn |
|---|---|---|
| `balanced` | Tương phản ấm – lạnh / Warm–Cool Contrast | M3 Complement (C=24) |
| `harmonious` | Chuyển sắc đồng điệu / Analogous Harmony | M3 Tertiary (+60°, C=24) |
| `tonal` | Đồng tông tối giản / Minimal Tonal | M3 Secondary Tonal (cùng tông, C=16) |

| Mã | Tên | Nút chính Sáng / Tối | Chữ màu chính Sáng | Màu nhấn Sáng (nền · chữ) | Màu nhấn Tối (nền · chữ) |
|---|---|---|---|---|---|
| `ocean-balanced` | Biển Bắc Âu & Gỗ lũa | `#1F506B` / `#8CB9D8` | `#1F506B` | `#7B5734` · `#FFFFFF` | `#EEBD92` · `#472A0A` |
| `navy-balanced` | Hải quân trầm & Đất nung | `#133870` / `#92B0F1` | `#133870` | `#775930` · `#FFFFFF` | `#E7C08E` · `#432C06` |
| `mint-balanced` | Lục bạc hà & Gỗ hồng | `#15803D` / `#86EFAC` | `#14532A` ¹ | `#82524B` · `#FFFFFF` | `#F5B8AF` · `#4C2520` |
| `rose-balanced` | Hồng mận & Rêu xô thơm | `#C92866` / `#F482A9` | `#A91F54` ¹ | `#496547` · `#FFFFFF` | `#B0CFAA` · `#1C361C` |
| `lavender-balanced` | Tím oải hương & Đồng trầm | `#6D43DE` / `#C7B4FA` | `#6D43DE` | `#6A5E2F` · `#FFFFFF` | `#D7C68D` · `#3A3005` |
| `amber-balanced` | Vàng hổ phách & Xanh đá | `#9B5A0E` / `#FFC464` | `#9B5A0E` | `#3F6375` · `#FFFFFF` | `#A7CCE0` · `#0A3445` |
| `ocean-harmonious` | Biển Bắc Âu & Mây chiều | `#1F506B` / `#8CB9D8` | `#1F506B` | `#62597C` · `#FFFFFF` | `#CCC1E9` · `#342B4B` |
| `navy-harmonious` | Hải quân trầm & Tím mận | `#133870` / `#92B0F1` | `#133870` | `#715574` · `#FFFFFF` | `#DEBCDF` · `#402843` |
| `mint-harmonious` | Lục bạc hà & Lam vịnh | `#15803D` / `#86EFAC` | `#14532A` ¹ | `#39656D` · `#FFFFFF` | `#A1CED7` · `#00363D` |
| `rose-harmonious` | Hồng mận & Nâu mật | `#C92866` / `#F482A9` | `#A91F54` ¹ | `#7C5734` · `#FFFFFF` | `#EEBD93` · `#47290B` |
| `lavender-harmonious` | Tím oải hương & Hồng khói | `#6D43DE` / `#C7B4FA` | `#6D43DE` | `#7E525F` · `#FFFFFF` | `#F0B8C6` · `#4A2531` |
| `amber-harmonious` | Vàng hổ phách & Rêu ô-liu | `#9B5A0E` / `#FFC464` | `#9B5A0E` | `#56633B` · `#FFFFFF` | `#BDCC9C` · `#293411` |
| `ocean-tonal` | Biển Bắc Âu · Đồng tông | `#1F506B` / `#8CB9D8` | `#1F506B` | `#D2E5F5` · `#0B1D29` | `#374955` · `#D2E5F5` |
| `navy-tonal` | Hải quân trầm · Đồng tông | `#133870` / `#92B0F1` | `#133870` | `#DBE2F9` · `#141B2C` | `#3F4759` · `#DBE2F9` |
| `mint-tonal` | Lục bạc hà · Đồng tông | `#15803D` / `#86EFAC` | `#14532A` ¹ | `#D4E8D1` · `#0F1F11` | `#394B3A` · `#D4E8D1` |
| `rose-tonal` | Hồng mận · Đồng tông | `#C92866` / `#F482A9` | `#A91F54` ¹ | `#FFD9E1` · `#2B151B` | `#5B3F46` · `#FFD9E1` |
| `lavender-tonal` | Tím oải hương · Đồng tông | `#6D43DE` / `#C7B4FA` | `#6D43DE` | `#E9DEF8` · `#1E192B` | `#4A4358` · `#E9DEF8` |
| `amber-tonal` | Vàng hổ phách · Đồng tông | `#9B5A0E` / `#FFC464` | `#9B5A0E` | `#FEDDBD` · `#281805` | `#58432C` · `#FEDDBD` |

¹ Lệch thiết kế có chủ ý (D-61, người yêu cầu chọn): thiết kế cho `#15803D` (Lục bạc hà) và `#C92866` (Hồng mận), chỉ 4,48:1 trên `subtle` và 4,31:1 trên `primary-100`. Giữ cơ chế chọn bậc của thiết kế nhưng xét thêm các nền chữ thật sự nằm trên (bậc 100, `page`, `subtle`), ra bậc 900 và 800. Oracle giữ giá trị gốc (`primaryText`) và ghi lệch ở trường `adjusted`.

**Token của bộ có sẵn** (theo `resolveTokens` của tệp màn):

| Biến | Sáng | Tối |
|---|---|---|
| `primary-fill` | `scale[lightStep]` | `scale[darkStep]` |
| `primary-fill-hover` | `scale[lightStep + 100]` (chặn 900) | `scale[darkStep − 100]` (chặn 200) |
| `primary-fill-active` | một bậc nữa theo chiều hover | một bậc nữa theo chiều hover |
| `on-primary` | `#FFFFFF` | `#11181C` |
| `primary-text`, `link` | bậc đầu trong 700/800/900 đạt 4,5:1 trên trắng, bậc 50, bậc 100, `page`, `subtle` | `scale[300]` |
| `primary-50` / `100` / `200` | `scale[50/100/200]` | `darkPrimary50/100/200` của bộ |
| `primary-600` | bậc đầu trong 600/700/800 đạt 3:1 với trắng | `scale[400]` |
| `primary-900` | `scale[900]` | `scale[200]` |
| hero (`h1 → h2`) | `scale[lightStep + 100]` → `primary-fill` | `darkPrimary100` → `darkPrimary200` |
| `accent-500`, `on-accent` | cặp Sáng của bộ | cặp Tối của bộ |
| `primary-500`, `primary-700/800`, `accent-700`, `border-primary`, `hero-tint`, `shadow-primary`, `focus-ring` | thiết kế không nêu, hệ thống suy ra từ dải màu (`resolveThemeTokens`, `scale.ts`) | như Sáng |
| trung tính, trạng thái | không đổi theo bộ (nhãn trạng thái giữ màu) | không đổi theo bộ |

**Tự tùy chỉnh:** dải 50–900 sinh bằng `buildCustomScale` của tệp màn (OKLCH, kẹp từng kênh sRGB; màu chọn nằm ở bậc 600; `buildScale` trong `scale.ts` trùng từng ký tự). Sáng: nút `scale[700]`, hover `scale[800]`, chữ màu chính `scale[800]`, chữ trên nút trắng nếu đạt 4,5:1, không thì `#11181C`. Tối: nút `scale[300]`, hover `scale[200]`, chữ trên nút `#11181C`, chữ màu chính `scale[300]`, `primary-50` `#13202B`, hero `#162634 → #243D52`. Màu nhấn là màu chọn, chữ trên nút nhấn chọn như chữ trên nút chính.

**Dự phòng của Tự tùy chỉnh** (D-59, D-60): công thức thiết kế là mặc định; chỉ ở màu mà thiết kế cho cặp chữ–nền dưới 4,5:1 mới đổi, mọi màu khác ra đúng thiết kế. Số ca đo trên lưới 4096 màu (mỗi kênh bước 17), test ghim số này:

| Ca | Dự phòng | Số màu |
|---|---|---|
| Tối, chữ `#11181C` trên nút `scale[300]` không đạt | nút lên `scale[200]` | 1 (quét mịn gần đen: 7) |
| Sáng, chữ màu chính `scale[800]` không đạt trên trắng, bậc 50, bậc 100, `page` hoặc `subtle` | lên `scale[900]` | 186 |
| Tối, chữ màu chính `scale[300]` không đạt trên `surface`, `page`, `subtle`, `primary-50` hoặc `primary-100` | lên `scale[200]` | 5 |
| Chữ trên nút nhấn: trắng và `#11181C` đều không đạt | chữ `#000000` | 238 mỗi chế độ |
| Sáng, chữ trên nút chính: trắng và `#11181C` đều không đạt | chữ `#000000` | 264 |
| Sáng, chữ trên nút không đạt trên hover `scale[800]` | hover và bấm đổi chiều (nhạt dần) | 1357 |

## 10. Cài đặt token

Token khai báo một lần trong `packages/ui/src/styles/tokens.css` bằng `@theme` của Tailwind 4, hai app cùng nhập. Không viết mã màu trực tiếp trong thành phần. Giá trị dưới đây là bảng màu mặc định; cấu hình giao diện đang áp dụng ghi đè các biến này trên thẻ `<html>` khi render.

```css
@theme {
  --font-sans: "Be Vietnam Pro", system-ui, sans-serif;
  --color-primary-50: #EAF5FF;
  --color-primary-100: #CDE9FF;
  --color-primary-200: #A7D5F5;
  --color-primary-500: #527F9C;
  --color-primary-600: #386682;
  --color-primary-700: #1F506B;
  --color-primary-800: #003B55;
  --color-primary-900: #00293C;
  --color-primary-text: #1F506B;
  --color-primary-fill: #1F506B;
  --color-primary-fill-hover: #003B55;
  --color-primary-fill-active: #00293C;
  --color-on-primary: #FFFFFF;
  --color-accent-500: #7B5734;
  --color-accent-700: #513313;
  --color-on-accent: #FFFFFF;
  --color-text: #11181C;
  --color-text-secondary: #3A3A42;
  --color-text-muted: #6B6B72;
  --color-page: #F7F8F9;
  --color-subtle: #F1F2F4;
  --color-border: #E8E8EC;
  --color-danger: #B91C1C;
  --radius-md: 10px;
  --radius-lg: 12px;
  --radius-xl: 16px;
  --radius-2xl: 24px;
}
```

## 11. App học viên

Quy ước giao diện cho hai ứng dụng native dành riêng cho học viên cổng thi Thi360 (đợt khung và xác thực `UNI-2785` và đợt cổng thi `UNI-2820`). Nguồn ràng buộc: đặc tả đợt khung `docs/specs/2026-11-25-app-hoc-vien-khung-xac-thuc.md`, đặc tả đợt cổng thi `docs/specs/2026-11-26-app-hoc-vien-cong-thi.md`, kế hoạch `docs/plans/2026-11-26-app-hoc-vien-cong-thi.md` (mục B1) và bản thiết kế đã duyệt tại `docs/design/app-hoc-vien/README.md`.

### 11.1 Thành phần gốc theo nền tảng và bản thiết kế tham chiếu

- **Android (`apps/android/`):** Kotlin + Jetpack Compose + Material 3; hỗ trợ từ Android 8.0 (API 26); định danh `vn.unicom.thi360`, tên hiển thị `Thi360`.
- **iOS (`apps/ios/`):** Swift + SwiftUI theo kiểu iOS thuần; hỗ trợ từ iOS 18.0; định danh `vn.unicom.thi360`, tên hiển thị `Thi360`.
- **Bản thiết kế tham chiếu:** 110 màn `*.dc.html` (28 màn khung và xác thực + 82 màn cổng thi) trong `docs/design/app-hoc-vien/` (bảng ánh xạ từng màn theo yêu cầu nằm ở `docs/design/app-hoc-vien/README.md`). Hai tệp `m3.css` và `ios.css` chỉ dùng để xem bản vẽ, **không** chép style sang mã thật; mỗi app dùng thành phần gốc của hệ điều hành.
- **Đặc tả thắng bản vẽ khi có khác biệt:** nền, bề mặt, viền và chữ trung tính dùng đúng token trung tính của web ở từng chế độ (AC-78 của đặc tả khung, quyết định D-21), không dùng sắc xanh nhạt mặc định của bản vẽ Android hay nền xám của bản vẽ iOS; không dùng nền gradient. Các chỗ bản vẽ khác đặc tả của đợt 2 ghi trong `docs/design/app-hoc-vien/README.md` (bao gồm `ProfileEmail` mở ngay trong khối Email của màn Hồ sơ theo ĐT 681).
- **Màn và trạng thái chưa vẽ nhưng bắt buộc theo đặc tả (R-5, R-11, R-13, R-181):** màn chọn ngôn ngữ, hai màn văn bản pháp lý `LegalDocumentView` (vẽ từ `contracts/mobile/legal/`), hộp xác nhận đăng xuất, bản giao diện tiếng Anh, bốn trạng thái chuẩn của `LoadStateView` (đang tải, rỗng, lỗi kèm nút "Thử lại", mất kết nối — khi mất mạng các mục cài đặt trên máy và văn bản pháp lý đóng gói sẵn vẫn dùng được), màn chờ thất bại, thanh đầu thu gọn, chế độ khóa của câu hỏi, ảnh đang tải và ảnh lỗi.

### 11.2 Nguồn màu, bảng `Palette`, màu trạng thái và chế độ sáng/tối

- **Nguồn màu duy nhất (R-12 đợt khung, B1.4, D-36):** route công khai của web học viên `GET {THI360_WEB_URL}/mobile/appearance-tokens.json` (`apps/web-student/src/app/mobile/appearance-tokens.json/route.ts`). Route đọc `GET /api/v1/appearance` và chạy `resolveThemeTokens` (mục 9.1) qua `packages/ui/src/theme/mobile-tokens.ts`; **không** port công thức suy ra màu sang Kotlin hay Swift.
  - Phản hồi `200` gồm: `version`, `mode` (`"light"` | `"dark"`), `presetId`, `light` (`Palette`), `dark` (`Palette`).
  - Bộ đệm và chu kỳ cập nhật: `ETag` theo `version`, `Cache-Control: no-cache`, trả `304 Not Modified` khi `If-None-Match` khớp. App nạp lại khi mở app hoặc đưa app từ nền trở lại sau ít nhất **60 giây**, áp ngay ở mọi màn khi `version` đổi mà không cần đăng nhập lại.
  - Xử lý lỗi: route trả `503` khi backend lỗi hoặc khi `presetId` không có trong danh sách bộ màu của web; khi gặp `503`, lỗi mạng hoặc JSON sai hình, app giữ bảng màu đang dùng và không rơi về mặc định một cách im lặng.
- **Bảng `Palette` (17 màu định dạng `#RRGGBB`, đọc qua đối tượng `BrandPalette` trong app):**

| Nhóm | Trường trong `Palette` | Token web tương ứng | Quy tắc giá trị |
|---|---|---|---|
| Thương hiệu (7 màu) | `primaryFill` | `primary-fill` | Trùng `resolveThemeTokens` cho 18 bộ cố định và `custom` ở cả sáng và tối |
| Thương hiệu | `onPrimary` | `on-primary` | Trùng `resolveThemeTokens` (sáng/tối) |
| Thương hiệu | `primaryText` | `primary-text` | Trùng `resolveThemeTokens` (sáng/tối) |
| Thương hiệu | `primaryContainer` | `primary-50` | Trùng `resolveThemeTokens` (sáng/tối) |
| Thương hiệu | `primaryContainerStrong` | `primary-100` | Trùng `resolveThemeTokens` (sáng/tối) |
| Thương hiệu | `accent` | `accent-500` | Trùng `resolveThemeTokens` (sáng/tối) |
| Thương hiệu | `onAccent` | `on-accent` | Trùng `resolveThemeTokens` (sáng/tối) |
| Trung tính (8 màu) | `bgPage` | `bg-page` (`--color-page`) | Sáng `#F7F8F9` (mục 2.3) · Tối `#0F1418` (`packages/ui/src/styles/tokens.css`), không đổi theo bộ màu |
| Trung tính | `bgSurface` | `bg-surface` (`--color-surface`) | Sáng `#FFFFFF` · Tối `#171D22`, không đổi theo bộ màu |
| Trung tính | `bgSubtle` | `bg-subtle` (`--color-subtle`) | Sáng `#F1F2F4` · Tối `#1E262C`, không đổi theo bộ màu |
| Trung tính | `text` | `text` (`--color-text`) | Sáng `#11181C` · Tối `#E6EAED`, không đổi theo bộ màu |
| Trung tính | `textSecondary` | `text-secondary` (`--color-text-secondary`) | Sáng `#3A3A42` · Tối `#C5CCD2`, không đổi theo bộ màu |
| Trung tính | `textMuted` | `text-muted` (`--color-text-muted`) | Sáng `#6B6B72` · Tối `#A9B2BA`, không đổi theo bộ màu |
| Trung tính | `border` | `border` (`--color-border`) | Sáng `#E8E8EC` · Tối `#2A3238`, không đổi theo bộ màu |
| Trung tính | `borderStrong` | `border-strong` (`--color-border-strong`) | Sáng `#D4D4D8` · Tối `#3A444C`, không đổi theo bộ màu |
| Lỗi / nguy hiểm (2 màu) | `dangerText` | `danger` (`--color-danger`) | Sáng `#B91C1C` · Tối `#F87171` |
| Lỗi / nguy hiểm | `dangerBg` | `danger-bg` (`--color-danger-bg`) | Sáng `#FEF2F2` · Tối `#2E1517` |

- **Bảng 8 màu trạng thái (`StatusPalette` — R-6, B1.5, D-29):** khai báo cố định theo chế độ sáng/tối, trùng từng giá trị trong `contracts/mobile/appearance/status-colors.json` (và khớp `packages/ui/src/styles/tokens.css`; đối chiếu tự động bởi `packages/ui/src/theme/status-colors.test.ts`, `StatusPaletteTest` trên Android và `StatusPaletteTests` trên iOS):

| Trường trong `StatusPalette` | Token web tương ứng | Chế độ sáng (`light`) | Chế độ tối (`dark`) | Dùng cho |
|---|---|---|---|---|
| `success` | `--color-success` | `#047857` | `#34d399` | Chữ/icon thành công, đáp án đúng, phần đã hoàn thành |
| `successBg` | `--color-success-bg` | `#ecfdf5` | `#0f2a21` | Nền chip/thẻ trạng thái thành công |
| `warning` | `--color-warning` | `#b45309` | `#fbbf24` | Cảnh báo thời gian, nút cờ đánh dấu trên khung câu, câu chờ chấm |
| `warningBg` | `--color-warning-bg` | `#fffbeb` | `#2b2210` | Nền cảnh báo, khung công thức lỗi |
| `info` | `--color-info` | `#0e7490` | `#22d3ee` | Thông tin, chip chỗ trống trong ngữ liệu |
| `infoBg` | `--color-info-bg` | `#ecfeff` | `#0f2a30` | Nền thông tin, nền chip chỗ trống |
| `dangerSolid` | `--color-danger-solid` | `#dc2626` | `#dc2626` | Nền ô câu đã trả lời được đánh dấu trong bảng câu hỏi (D-29) |
| `onDanger` | `--color-on-danger` | `#ffffff` | `#ffffff` | Chữ trên nền `dangerSolid` |

- **Độ tương phản (mục 8, R-6):** chữ đạt tối thiểu **4,5:1** (WCAG AA, gồm cả `onDanger` trên `dangerSolid` và các cặp màu trạng thái trên nền tương ứng) và thành phần không phải chữ đạt tối thiểu **3:1** (WCAG 1.4.11) với cả 18 bộ cố định và cấu hình `custom` ở hai chế độ sáng/tối, kiểm tĩnh trên cùng tập cặp chữ–nền của `packages/ui/src/styles/tokens.test.ts`.
- **Mặc định và ngoại tuyến:** lần mở đầu tiên chưa lấy được cấu hình từ máy chủ dùng bộ mặc định `thi360-green` chế độ `light` (khớp tệp hợp đồng `contracts/mobile/appearance/tokens-thi360-green.json`). Máy chủ đổi mặc định sang `ocean-balanced` từ UNI-2966 (hợp đồng `tokens-ocean-balanced.json`); bảng đóng gói trong app chưa đổi, là việc tiếp theo của app. Khi mất mạng ở các lần sau, app giữ bảng màu đã lưu gần nhất trên máy.
- **Chế độ sáng/tối:** người dùng chưa tự chọn trên máy (`AppPreferences.themeMode` trống) dùng `mode` của cấu hình admin, **không theo chế độ sáng/tối của hệ điều hành**. Khi người dùng chọn Sáng hoặc Tối trong mục Tài khoản, lựa chọn `AppPreferences.themeMode` ghi đè `mode` của admin, lưu trên máy và giữ nguyên qua các lần tắt app và đăng xuất (như cookie `thi360_theme` trên web).

### 11.3 Khung điều hướng và bố cục theo bề rộng

- **Bốn mục sau đăng nhập (R-1):** **Trang chủ** (danh mục và chi tiết bài thi/bộ đề), **Bài thi của tôi** (bài đã mua, gom theo bộ, lối vào chuẩn bị/tiếp tục thi/kết quả), **Lịch sử** (lịch sử lượt thi, bộ lọc, kết quả và xem lại) và **Tài khoản** (hồ sơ, đơn của tôi, đổi mật khẩu, hai văn bản pháp lý, xóa tài khoản, ngôn ngữ, giao diện, sinh trắc học).
- **Màn làm bài toàn màn (R-1, B1.3):** tuyến `attempt/{attemptId}` che thanh điều hướng dưới, thanh bên và sidebar; rời màn làm bài thì thanh điều hướng hiển thị lại. Trên iOS màn này nằm trong `ZStack` gốc (không dùng `fullScreenCover` hay `sheet`) để vẫn nằm sau màn khóa và lớp che riêng tư.
- **Quy tắc đáp ứng (R-1, B1.3):** kiểu điều hướng và số cột phụ thuộc bề rộng cửa sổ khả dụng / size class, không phụ thuộc tên máy. Các màn cặp danh sách–chi tiết dùng `ListDetailLayout`, các màn trải hai nửa trên màn rộng dùng `TwoColumnLayout`. Xoay máy, gập/mở máy hoặc đổi kích thước cửa sổ giữ nguyên màn hiện tại, mục đang chọn, vị trí cuộn và dữ liệu đang nhập dở. Khi chạy chia đôi màn hình ở bề rộng hẹp, bố cục tự lùi về 1 cột kèm thanh điều hướng dưới.

| Nền tảng | Bề rộng cửa sổ / size class | Thanh điều hướng | Bố cục nội dung |
|---|---|---|---|
| Android | `< 600dp` (bề rộng hẹp, gồm chia đôi hẹp) | Thanh điều hướng dưới (bottom bar) | 1 cột |
| Android | `600dp` đến `< 840dp` | Thanh điều hướng bên trái (navigation rail) | 1 cột |
| Android | `>= 840dp` (màn hình gập mở, tablet) | Thanh điều hướng bên trái (navigation rail) | 2 cột danh sách–chi tiết (Danh mục, Tài khoản mặc định mở Hồ sơ, Xem lại); màn làm bài hỗ trợ 3 cột liền nhau trên màn gập mở (`A-Fold-Player`, D-9) |
| iOS | `horizontalSizeClass == compact` (iPhone, màn ngoài iPhone Duo, iPad chia đôi hẹp) | Thanh tab dưới (tab bar) | 1 cột |
| iOS (iPad) | `horizontalSizeClass == regular` | Sidebar bên trái | 2 cột (sidebar trái + vùng nội dung / danh sách–chi tiết bên phải) |
| iOS (iPhone `regular` / iPhone Duo mở) | `regular × regular` (đo trên simulator Xcode 27.1: màn trong `669×951pt`, ngang `951×669pt`; màn ngoài `466×678pt` compact) | Hai nửa; thanh tab nằm ở nửa trái | Nửa trái hiện mục gốc kèm thanh tab, nửa phải hiện màn con/chi tiết; màn Bài thi của tôi, Lịch sử dùng `TwoColumnLayout`; màn làm bài đặt danh sách câu và ngữ liệu ở nửa trái, thanh đầu và câu hỏi ở nửa phải (`I-Duo-Open-Player`, D-9) |

- **Lề ngang màn nội dung (UNI-1778):** mọi màn nội dung sau đăng nhập dùng chung một lề ngang: 16pt khi `compact`, 20pt khi `regular` hoặc khung hai cột (iOS `ScreenSpacing.horizontalPadding`). Màn làm bài giữ bố cục riêng.
- **Ma trận kích thước kiểm thử tương thích (đặc tả mục 9):** mỗi kích thước kiểm ở cả chế độ sáng và tối; không tràn ngang, không cắt nội dung:
  - **Android:** `360×640dp`, `412×915dp`, màn hình gập mở `840×720dp`, tablet `1280×800dp`.
  - **iOS:** iPhone `390×844pt`, iPad `1180×820pt` và `820×1180pt`, iPhone Duo màn ngoài `466×678pt` và màn trong `669×951pt` (`951×669pt` khi cạnh dài nằm ngang).

### 11.4 Quy tắc xoay màn hình

- **Khóa chiều dọc:** áp dụng cho điện thoại — Android có bề rộng nhỏ nhất (`sw`) `< 600dp`; iPhone có bề rộng `compact`, kể cả màn ngoài iPhone Duo (áp dụng cho mọi màn, kể cả màn làm bài).
- **Xoay tự do cả hai chiều:** áp dụng cho tablet Android (`sw >= 600dp`), iPad, màn hình gập Android khi mở và màn trong iPhone Duo.

### 11.5 Ngôn ngữ

- **Mặc định tiếng Việt (`vi`)** ở lần mở đầu tiên, bất kể ngôn ngữ hệ điều hành.
- **Song ngữ `vi` / `en` cùng bộ khóa (R-7, B1.10):**
  - Android: cặp tệp `strings_<nhóm>.xml` trong `apps/android/app/src/main/res/values/` và `apps/android/app/src/main/res/values-en/` (`strings_common.xml`, `strings_shell.xml`, `strings_login.xml`, `strings_recovery.xml`, `strings_account.xml`, `strings_legal.xml`, `strings_catalog.xml`, `strings_payment.xml`, `strings_myexams.xml`, `strings_profile.xml`, `strings_prepare.xml`, `strings_richcontent.xml`, `strings_question.xml`, `strings_player.xml`, `strings_attachments.xml`, `strings_result.xml`), kiểm bởi `StringKeyParityTest`.
  - iOS: các String Catalog `*.xcstrings` trong `apps/ios/Thi360/Resources/` (`Common.xcstrings`, `Shell.xcstrings`, `Auth.xcstrings`, `Recovery.xcstrings`, `Account.xcstrings`, `InfoPlist.xcstrings`, `Legal.xcstrings`, `Catalog.xcstrings`, `Payment.xcstrings`, `MyExams.xcstrings`, `Profile.xcstrings`, `Prepare.xcstrings`, `RichContent.xcstrings`, `Question.xcstrings`, `Player.xcstrings`, `Attachments.xcstrings`, `Result.xcstrings`), kiểm bởi `StringCatalogParityTests`.
  - Không lẫn ngôn ngữ trên mọi màn; tên bài thi và nội dung đề giữ nguyên theo dữ liệu máy chủ trả về.
- **Đổi tức thì và lưu bền:** đổi tại màn Đăng nhập hoặc mục Tài khoản (`AppPreferences.locale`), chữ giao diện đổi ngay, lưu trên máy và giữ qua lần tắt app và đăng xuất.
- **Câu chữ và thông báo lỗi:** câu chữ giữ đường dẫn khóa và câu chữ của web (`apps/web-student/src/messages/vi.json`, `apps/web-student/src/messages/en.json`, `packages/ui/src/messages/ui-strings.ts`). Tên sinh trắc học theo thiết bị: Android ghi `"vân tay hoặc khuôn mặt"`; iOS ghi `"Face ID"` hoặc `"Touch ID"` đúng loại phần cứng. Mã lỗi máy chủ chưa định nghĩa hiện câu chung thân thiện của màn đó, không lộ mã kỹ thuật.

### 11.6 Truy cập, vùng bấm và cỡ chữ

- **Vùng bấm tối thiểu (đặc tả mục 9):** `48dp` trên Android và `44pt` trên iOS.
- **Trình đọc màn hình:** mọi điều khiển có nhãn rõ ràng cho **TalkBack** (Android) và **VoiceOver** (iOS), thứ tự đọc theo thứ tự nhìn; không truyền đạt trạng thái chỉ bằng màu.
- **Phóng cỡ chữ hệ thống:** mức `130%` không cắt hay chồng chữ; mức `200%` mọi màn vẫn cuộn được và dùng được.
- **Che nội dung khi khóa sinh trắc học (R-8):** màn khóa che hoàn toàn nội dung app (kể cả câu hỏi, câu trả lời, đơn hàng, hồ sơ), và ảnh xem trước trong trình chuyển ứng dụng không để lộ nội dung bên trong.

### 11.7 Biểu tượng và logo của app (R-179, B1.14, UNI-3088)

Hai web dùng `BrandLogo` / `BrandWordmark` (`packages/ui/src/components/brand-logo.tsx`); hai app native theo các quy tắc dưới đây. Logo nguồn là bộ logo thi360.vn (hình dấu vòng xanh `#058AFC` với dấu tích cam `#FB7409`; logo đầy đủ có chữ "thi" màu `#071940` ở chế độ sáng, trắng ở chế độ tối).

- **Thành phần dùng chung `BrandMark`:** mọi màn trong app hiện logo dùng `BrandMark` (`apps/android/app/src/main/java/vn/unicom/thi360/core/brand/BrandMark.kt` trên Android, `apps/ios/Thi360/Core/Brand/BrandMark.swift` trên iOS). Mặc định là **logo đầy đủ** (hình dấu kèm chữ "thi360.vn"), cao bằng `markSize` (tối đa `96`), rộng theo tỉ lệ `1946:490`; bản sáng hay bản tối đi theo chế độ giao diện của app (Android đọc `Thi360Theme.themeMode`, iOS dùng biến thể "Dark" của asset). Thanh trên cùng của khung app trên Android chỉ dùng hình dấu (`showName = false`).
- **Giữ màu gốc của logo:** logo luôn hiển thị đúng màu gốc, **không** tô màu theo bảng màu cấu hình giao diện của admin (`BrandPalette`).
- **Biểu tượng app:** là hình dấu trên nền trắng — Android dùng biểu tượng thích ứng (lớp trước nằm gọn trong vùng an toàn đường kính `66dp` của khung `108dp`, nền trắng); iOS dùng ảnh `1024×1024` không có vùng trong suốt.
- **Đường dẫn tệp nguồn và tệp trong hai app:**
  - **Tệp nguồn:** `docs/design/app-hoc-vien/brand/thi360-icon.png` (700×700, nền trong suốt, nguồn dựng bitmap hình dấu cho hai app), `docs/design/app-hoc-vien/brand/thi360-icon.svg`, `docs/design/app-hoc-vien/brand/thi360-wordmark.png` (logo đầy đủ bản sáng).
  - **Android:** logo đầy đủ ở `apps/android/app/src/main/res/drawable/ic_brand_logo_full.xml` (sáng) và `ic_brand_logo_full_dark.xml` (tối), vector; hình dấu ở `apps/android/app/src/main/res/drawable-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_brand_mark.png`; biểu tượng thích ứng ở `apps/android/app/src/main/res/mipmap-anydpi/ic_launcher.xml`, `ic_launcher_round.xml`, `apps/android/app/src/main/res/drawable/ic_launcher_background.xml` và lớp trước `apps/android/app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher_foreground.png` (dựng bằng task Gradle `:app:generateBrandBitmaps`).
  - **iOS:** logo đầy đủ ở `apps/ios/Thi360/Resources/Assets.xcassets/BrandLogoFull.imageset/` (`logo-full.svg` sáng, `logo-full-dark.svg` tối, giữ dạng vector); biểu tượng app ở `apps/ios/Thi360/Resources/Assets.xcassets/AppIcon.appiconset/AppIcon.png` (dựng bằng `apps/ios/tools/make-brand-images.swift`).

### 11.8 Nội dung đề và thành phần câu hỏi trên app (R-106 đến R-142, B1.6, B1.7)

- **Dựng native, không dùng WebView:** nội dung đề, phương án, ngữ liệu, hướng dẫn và lời giải vẽ qua `RichContentView` (`apps/android/app/src/main/java/vn/unicom/thi360/feature/richcontent/ui/RichContentView.kt`, `apps/ios/Thi360/Features/RichContent/View/RichContentView.swift`). Công thức toán và hóa học (`\ce{…}`, `\pu{…}`) vẽ bằng **RaTeX** trên Android (`RaTeXFormulaEngine`, khai báo phiên bản ở `apps/android/gradle/libs.versions.toml`) và **SwaTex** trên iOS (`SwaTexFormulaEngine`, khai báo phiên bản ở `apps/ios/project.yml`). Công thức không vẽ được rơi về khung cảnh báo dùng `warning` / `warningBg` kèm mã nguồn.
- **Bảng và công thức rộng cuộn trong khung riêng (R-108, R-115):** bảng (`figure.data-table`, `figure.cross`, bảng thường) và công thức (công thức dòng dài hơn cột hoặc công thức khối rộng hơn cột) cuộn ngang trong khung riêng của chính nó; không ngắt một công thức dòng ra nhiều dòng; phần còn lại của tờ đề đứng yên và cả trang không bao giờ cuộn ngang. Công thức dòng nằm cùng đường chân chữ với văn bản xung quanh.
- **Phóng to ảnh (R-110):** ảnh trong `figure.image[data-zoom="true"]` bấm mở xem toàn màn hình, hỗ trợ chụm hai ngón phóng to tối đa `4×` và kéo di chuyển, đóng bằng nút đóng hoặc cử chỉ quay lại và giữ nguyên vị trí cuộn của tờ đề. Ảnh có `data-zoom="false"` hoặc nằm ngoài `figure.image` không mở phóng to. Ảnh giữ nguyên màu gốc ở cả sáng và tối.
- **Màu đầu bảng và cỡ chữ ở hai chế độ (R-113):** màu chữ, viền bảng (`borderStrong`), đoạn trích (`bgSubtle`), chip chỗ trống (`info` / `infoBg`) và khung cảnh báo (`warning` / `warningBg`) đi theo token của chế độ đang dùng. Riêng nền ô tiêu đề bảng (`th`) dùng màu đầu bảng cố định trùng `--color-table-head` của web (`packages/ui/src/styles/tokens.css`, khai báo trong `apps/android/app/src/main/java/vn/unicom/thi360/feature/richcontent/ui/RichContentTheme.kt` và `apps/ios/Thi360/Features/RichContent/View/RichContentTheme.swift`): sáng `#fafafb`, tối `#1a2126`. Cỡ chữ và công thức phóng cùng tỉ lệ theo cỡ chữ hệ thống (tới `200%`), giữ độ tương phản chữ trên nền tối thiểu `4,5:1`.
- **Thành phần câu hỏi và trình phát audio (R-118 đến R-134):** `QuestionView` và `QuestionSetView` dùng chung cho màn làm bài và màn xem lại ở ba chế độ (`Answering`, `Locked`, `Review`). Tệp đính kèm và audio nằm ở khe `AttachmentsView`; trình phát audio (`AttemptAudioPlayer` trên Android, `AttemptAudioPlayerView` trên iOS) hiển thị một nút chính (`Nghe` / `Đang phát…` / `Phát lại`), nhãn lượt nghe còn lại theo chính sách máy chủ (hiện tối đa 2 lượt), thời gian `mm:ss / mm:ss` và thanh tiến độ chỉ xem (không nhận chạm): **không tua, không tạm dừng, không đổi tốc độ (tốc độ luôn cố định `1×`)**, kể cả trên điều khiển phát của hệ điều hành, màn khóa và tai nghe Bluetooth (R-133, R-134).

### 11.9 Danh sách màn mới theo bảng tuyến (B1.3)

Mỗi nhóm tuyến dưới đây đối chiếu trực tiếp tới thành phần hiện có trên nhánh tích hợp và bản vẽ `*.dc.html` trong `docs/design/app-hoc-vien/`:

| Tuyến (B1.3) | Màn Android | Màn iOS | Bản vẽ trong `docs/design/app-hoc-vien/` |
|---|---|---|---|
| `CatalogRoutes`: `catalog`, `product/{code}` | `CatalogScreen`, `ProductDetailScreen` (`ExamDetailScreen`, `BundleDetailScreen`) | `CatalogHomeView`, `ProductDetailScreen` (`ExamDetailView`, `BundleDetailView`) | `docs/design/app-hoc-vien/A-Catalog.dc.html`, `docs/design/app-hoc-vien/I-Catalog.dc.html`, `docs/design/app-hoc-vien/A-CatalogFilter.dc.html`, `docs/design/app-hoc-vien/I-CatalogFilter.dc.html`, `docs/design/app-hoc-vien/A-ExamDetail.dc.html`, `docs/design/app-hoc-vien/I-ExamDetail.dc.html`, `docs/design/app-hoc-vien/A-BundleDetail.dc.html`, `docs/design/app-hoc-vien/I-BundleDetail.dc.html`, `docs/design/app-hoc-vien/A-Tablet-Catalog.dc.html`, `docs/design/app-hoc-vien/I-Pad-Catalog.dc.html` |
| `PaymentRoutes`: `checkout/{code}`, `payment-result`, `orders`, `order/{orderCode}` | `CheckoutScreen`, `PaymentResultScreen`, `OrdersScreen`, `OrderDetailScreen` | `CheckoutView`, `PaymentResultView`, `OrdersView`, `OrderDetailView` | `docs/design/app-hoc-vien/A-Checkout.dc.html`, `docs/design/app-hoc-vien/I-Checkout.dc.html`, `docs/design/app-hoc-vien/A-PayResult.dc.html`, `docs/design/app-hoc-vien/I-PayResult.dc.html`, `docs/design/app-hoc-vien/A-Orders.dc.html`, `docs/design/app-hoc-vien/I-Orders.dc.html`, `docs/design/app-hoc-vien/A-OrderDetail.dc.html`, `docs/design/app-hoc-vien/I-OrderDetail.dc.html` |
| `MyExamsRoutes`: `my-exams`, `history` | `MyExamsScreen`, `HistoryScreen` | `MyExamsScreen`, `HistoryScreen` | `docs/design/app-hoc-vien/A-MyExams.dc.html`, `docs/design/app-hoc-vien/I-MyExams.dc.html`, `docs/design/app-hoc-vien/A-History.dc.html`, `docs/design/app-hoc-vien/I-History.dc.html`, `docs/design/app-hoc-vien/A-HistoryFilter.dc.html`, `docs/design/app-hoc-vien/I-HistoryFilter.dc.html`, `docs/design/app-hoc-vien/A-Fold-MyExams.dc.html`, `docs/design/app-hoc-vien/I-Duo-Open-MyExams.dc.html` |
| `PrepareRoutes`: `prepare/{entitlementId}` | `PrepareScreen`, `AttemptWaitingScreen` | `PrepareView`, `AttemptWaitingView` | `docs/design/app-hoc-vien/A-Prepare.dc.html`, `docs/design/app-hoc-vien/I-Prepare.dc.html`, `docs/design/app-hoc-vien/A-Starting.dc.html`, `docs/design/app-hoc-vien/I-Starting.dc.html` |
| `AttemptRoutes`: `attempt/{attemptId}` | `PlayerScreen` (nhúng `AttemptWaitingScreen`; dùng `QuestionView`, `QuestionSetView`, `RichContentView`, `AttachmentsView`, `AttemptAudioPlayer`) | `PlayerView` (nhúng `AttemptWaitingView`; dùng `QuestionView`, `QuestionSetView`, `RichContentView`, `AttachmentsView`, `AttemptAudioPlayerView`) | `docs/design/app-hoc-vien/A-PartChoice.dc.html`, `docs/design/app-hoc-vien/I-PartChoice.dc.html`, `docs/design/app-hoc-vien/A-Player.dc.html`, `docs/design/app-hoc-vien/I-Player.dc.html`, `docs/design/app-hoc-vien/A-PlayerNav.dc.html`, `docs/design/app-hoc-vien/I-PlayerNav.dc.html`, `docs/design/app-hoc-vien/A-PlayerDialogs.dc.html`, `docs/design/app-hoc-vien/I-PlayerDialogs.dc.html`, `docs/design/app-hoc-vien/A-Fold-Player.dc.html`, `docs/design/app-hoc-vien/A-Tablet-Player.dc.html`, `docs/design/app-hoc-vien/I-Pad-Player.dc.html`, `docs/design/app-hoc-vien/I-Duo-Open-Player.dc.html`; dạng câu: `docs/design/app-hoc-vien/A-Q-Choice.dc.html`, `docs/design/app-hoc-vien/I-Q-Choice.dc.html`, `docs/design/app-hoc-vien/A-Q-TrueFalse.dc.html`, `docs/design/app-hoc-vien/I-Q-TrueFalse.dc.html`, `docs/design/app-hoc-vien/A-Q-ShortAnswer.dc.html`, `docs/design/app-hoc-vien/I-Q-ShortAnswer.dc.html`, `docs/design/app-hoc-vien/A-Q-Cloze.dc.html`, `docs/design/app-hoc-vien/I-Q-Cloze.dc.html`, `docs/design/app-hoc-vien/A-Q-Matching.dc.html`, `docs/design/app-hoc-vien/I-Q-Matching.dc.html`, `docs/design/app-hoc-vien/A-Q-Essay.dc.html`, `docs/design/app-hoc-vien/I-Q-Essay.dc.html`, `docs/design/app-hoc-vien/A-Q-Audio.dc.html`, `docs/design/app-hoc-vien/I-Q-Audio.dc.html`, `docs/design/app-hoc-vien/A-Q-Set.dc.html`, `docs/design/app-hoc-vien/I-Q-Set.dc.html`, `docs/design/app-hoc-vien/A-Q-Rich.dc.html`, `docs/design/app-hoc-vien/I-Q-Rich.dc.html`, `docs/design/app-hoc-vien/A-Q-Review.dc.html`, `docs/design/app-hoc-vien/I-Q-Review.dc.html` |
| `ResultRoutes`: `result/{attemptId}`, `review/{attemptId}` | `ResultScreen`, `ReviewScreen` | `ResultView`, `ReviewView` | `docs/design/app-hoc-vien/A-Result.dc.html`, `docs/design/app-hoc-vien/I-Result.dc.html`, `docs/design/app-hoc-vien/A-ResultBreakdown.dc.html`, `docs/design/app-hoc-vien/I-ResultBreakdown.dc.html`, `docs/design/app-hoc-vien/A-Review.dc.html`, `docs/design/app-hoc-vien/I-Review.dc.html`, `docs/design/app-hoc-vien/A-Tablet-Review.dc.html`, `docs/design/app-hoc-vien/I-Pad-Review.dc.html` |
| `ProfileRoutes`: `profile`, `profile/verify-email`, `account/delete`; tuyến `legal/{id}` (Android `LegalRoutes`, iOS `AppRouteView`) | `AccountScreen`, `ProfileScreen`, `VerifyEmailScreen`, `DeleteAccountScreen`, `LegalDocumentView` | `AccountView`, `ProfileView`, `VerifyEmailView`, `DeleteAccountView`, `LegalDocumentView` | `docs/design/app-hoc-vien/A-AccountV2.dc.html`, `docs/design/app-hoc-vien/I-AccountV2.dc.html`, `docs/design/app-hoc-vien/A-Profile.dc.html`, `docs/design/app-hoc-vien/I-Profile.dc.html`, `docs/design/app-hoc-vien/A-ProfileEmail.dc.html`, `docs/design/app-hoc-vien/I-ProfileEmail.dc.html` (chỉ tham khảo bố cục; app mở biểu mẫu ngay trong khối Email của màn Hồ sơ theo ĐT 681), `docs/design/app-hoc-vien/A-VerifyEmail.dc.html`, `docs/design/app-hoc-vien/I-VerifyEmail.dc.html`, `docs/design/app-hoc-vien/A-Fold-Profile.dc.html`, `docs/design/app-hoc-vien/I-Pad-Profile.dc.html`, `docs/design/app-hoc-vien/A-DeleteAccount.dc.html`, `docs/design/app-hoc-vien/I-DeleteAccount.dc.html` (hai màn `legal/{id}` vẽ từ `contracts/mobile/legal/`, chưa vẽ bản vẽ riêng) |
