# Spec: Chuẩn ảnh và chỉnh vị trí hiển thị cho ảnh bìa, ảnh đại diện

> Trạng thái: đã duyệt G1 · Phiên bản: 0.5.1 · Người viết: agent (Claude Opus 5.5, zone17-builder) · Reviewer: omp `gptrelay/gpt-6.2-astra` (vòng 1), `gptrelay/gpt-6.3-astra` (vòng 2–3b)
> Theo dõi: UNI-3337 · Nhánh `docs/UNI-3337-image-crop-spec` · Gốc `origin/develop @ 79d483015`
> Bản 0.3 viết lại theo câu trả lời của người dùng cho Q-1 đến Q-6 (D-3 đến D-9): giữ ảnh gốc và lưu vị trí hiển thị, thay cho hướng cắt thật của bản 0.1–0.2.

## 1. Tóm tắt

Hiện nay ảnh bìa có tỉ lệ bất kỳ. Ở mỗi khung hiển thị, web học viên luôn lấy phần giữa ảnh, nên chữ và chủ thể hay bị mất. Ảnh đại diện thì luôn bị máy chủ cắt vuông ở giữa.

Sau đợt này:

- Mỗi ô tải ảnh trên web hiện chuẩn của loại ảnh đó: tỉ lệ khung (bằng tỉ lệ ảnh mặc định), định dạng, dung lượng tối đa 20 MB. App hiện tỉ lệ và định dạng; app tự thu ảnh trước khi gửi nên không nêu trần dung lượng (AC-52a).
- Ảnh tải lên được giữ nguyên khung, mặc định căn giữa. Nút **Điều chỉnh** mở trình chỉnh dùng chung: người dùng kéo ảnh để đặt phần hiện ra trong khung, xem trước ở mọi khung hiển thị thật, rồi lưu. Lúc nào cũng chỉnh lại được, không phải chọn lại tệp.
- Ảnh bìa hiện theo vị trí đã lưu ở mọi khung của web học viên.
- Ảnh đại diện hiện đúng vùng đã chọn ở web và ở cả hai app. App Android/iOS có thêm trình chỉnh ảnh đại diện.
- API mà app bản mốc dùng chỉ được cộng thêm trường tùy chọn.

## 2. Nguồn

| Nguồn | Phiên bản / ngày | Nội dung dùng |
| --- | --- | --- |
| Issue UNI-3337 | `uniai issue get UNI-3337 --output json`, rev 2 (14/12/2026) | Yêu cầu: quy định kích thước, tỉ lệ; kéo thả chọn vị trí hiển thị hoặc cắt |
| Câu trả lời Q-1 đến Q-6 | Người dùng, qua main session, 14/12/2026 (msg `msg_3577b8f51e8e`) | D-3 đến D-9, mục 12 |
| Quy tắc tương thích app mobile | `.thi360-dev/uni-3326-fix/compat.md` (14/12/2026) | Mốc hợp đồng develop @ `07e16daf4`; Android 1.0.1 (26121410), iOS 1.0.1 (202612141332) |
| Spec thương mại, E20 và TM 6.2 | `docs/specs/2026-11-16-thuong-mai-pbi-05-09.md:97`, `:355` | Luật ảnh đại diện và ảnh bìa hiện hành |
| Hợp đồng API của app | `contracts/mobile/openapi-mobile.json`; Android sinh client bằng openapi-generator `kotlin` + `kotlinx_serialization` (`apps/android/app/build.gradle.kts:151-185`) | Các operation và schema app đang giải mã |

## 3. Phạm vi

- **Trong phạm vi:**
  - Chuẩn cho ba loại ảnh: ảnh bìa bài thi, ảnh bìa bộ đề, ảnh đại diện. Chuẩn hiện ngay ở ô tải.
  - Giữ ảnh tải lên nguyên khung và lưu vị trí hiển thị.
  - Thành phần tải ảnh và trình chỉnh vị trí dùng chung trong `packages/ui`, dùng lại `FileDropzone`.
  - Gắn vào bốn ô trên web: ảnh bìa bài thi, ảnh bìa bộ đề, ảnh đại diện ở web-admin, ảnh đại diện ở web học viên.
  - Hiển thị ảnh bìa theo vị trí đã lưu ở mọi khung của web học viên và của web-admin.
  - Trình chỉnh ảnh đại diện trên app Android và iOS (D-7). Plan có thể tách thành issue con cho từng nền tảng.
  - Nâng giới hạn tệp lên 20 MB.
  - Khung xem trước thẻ ở màn Thông tin bán sửa cho đúng tỉ lệ thẻ cửa hàng.
- **Ngoài phạm vi:**
  - Thu phóng ảnh trong trình chỉnh. Trình chỉnh chỉ đặt vị trí; ảnh luôn phủ kín khung như hôm nay.
  - Xoay ảnh, bộ lọc màu.
  - Biến thể kích thước ảnh và `srcset` (D-8).
  - Ảnh chèn trong nội dung câu hỏi, tệp đính kèm hỗ trợ, tệp nhập Excel.
  - Đổi tỉ lệ các khung hiển thị đang có.
  - Hiển thị ảnh bìa trên app (hôm nay app không hiển thị ảnh bìa, mục 4.4).
- **Không được đổi:**
  - Request, response, mã lỗi, header bộ đệm của mọi operation app bản mốc gọi. Chỉ được thêm trường tùy chọn và thêm endpoint mới.
  - Ý nghĩa của `coverUrl` và `avatarUrl`: vẫn là URL của một ảnh. `avatarUrl` vẫn là ảnh vuông.
  - Giao diện của thẻ, trang chi tiết và "Bài thi của tôi" ở web học viên, ngoài vị trí ảnh trong khung.
  - Thẻ ảnh đại diện (`ProfileAvatarCard`): chỉ thêm nút **Điều chỉnh** và trình chỉnh. Nút tải, bố cục, cỡ ảnh, hộp thoại xóa giữ nguyên.
  - Quy tắc công bố: đổi ảnh bìa hoặc vị trí trên bài/bộ đề đã công bố chỉ hiện ở cửa hàng sau lần công bố kế tiếp, như đổi ảnh bìa hôm nay.

## 4. Hiện trạng

### 4.1 Các loại ảnh và luật máy chủ

| Loại ảnh | Endpoint | Luật máy chủ | Ảnh lưu | Ảnh phục vụ |
| --- | --- | --- | --- | --- |
| Ảnh bìa bài thi | `POST /api/v1/admin/exams/{examId}/cover`, cần `EXAM.MODIFY` (`ExamCoverController.java:36-46`) | jpg/png/webp theo chữ ký; ≤ 2 MB; ≤ 4.096 × 4.096 px; cạnh ngắn ≥ 480 px; phải giải mã trọn (`ExamCoverService.java:77-96`, `CoverImages.java:17-19`). Lỗi: 422 `EXAM_LISTING_INVALID` + `fieldErrors[file]` (`ExamCoverService.java:200-203`) | Nguyên byte gửi lên, cả EXIF, ở `exam-covers/{assetId}`; dòng `exam.exam_cover_asset` có `width`, `height` | Bản nháp: `GET /api/v1/admin/exams/{id}/cover/{assetId}` (`no-store`). Đã công bố: `GET /api/v1/public/storefront/covers/{assetId}`, `public, max-age=60` + ETag (`StorefrontPublicController.java:41`, `:93-105`) |
| Ảnh bìa bộ đề | `POST /api/v1/admin/bundles/covers`, cần `EXAM.MODIFY` (`BundleCoverController.java:28-38`) | Như ảnh bìa bài thi, dùng chung `CoverImages`. Lỗi: 422 `BUNDLE_COVER_INVALID` + `fieldErrors[file]` (`BundleCoverService.java:144-149`) | `bundle-covers/{assetId}`, bảng `commerce.bundle_cover_asset` | Như trên |
| Ảnh đại diện | `PUT /api/v1/me/avatar` (multipart `file`), `DELETE /api/v1/me/avatar` (`AvatarController.java:52-77`). App mobile gọi cả hai | jpg/png/webp; ≤ 5 MB (413); ≤ 4.096 px; không có kích thước tối thiểu (`AvatarImageProcessor.java:27-60`) | Chỉ lưu bản PNG 256 × 256 cắt vuông ở giữa (`:86-94`), bảng `identity.user_avatar` (`asset_id`, `object_key`). Ảnh gốc không giữ | `GET /api/v1/avatars/{assetId}`, `private, max-age=300`; URL nằm ở `MeResponse.avatarUrl`, `ProfileResponse.avatarUrl` |

Thông tin bán là bản làm việc, gửi lại toàn bộ bằng `PUT listing` có `expectedRevision` (`UpdateExamListingRequest.java`; `coverAssetId` null thì gỡ ảnh). Lúc công bố, thông tin bán được chụp vào phiên bản (`PublishedExamPort.Listing`, `PublishedExamPort.java:213-215`). `StorefrontProjector` dựng `coverUrl` từ bản chụp đó (`StorefrontProjector.java:121`), "Bài thi của tôi" đọc ảnh bìa từ thẻ ở bảng chiếu (`MyExamsService.java:386-399`, `metaFromProduct`) hoặc từ bản công bố (`:402-417`, `metaFromServing`); ảnh nhỏ nhóm bộ đề lấy `storefront_product.cover_asset_id` qua `ExamAccessReadRepository.java:42-49`, `:71-75`. Bộ đề có bản chụp riêng (`BundleSnapshot`, `BundleStorefrontProjector.java:198`).

Multipart của máy chủ nhận tối đa 21 MB mỗi tệp, 22 MB mỗi request (`application.yml:6-7`). Vượt mức này, `GlobalExceptionHandler` trả 413 `UPLOAD_TOO_LARGE` trước khi tới service. Ảnh đại diện quá 5 MB hiện trả 413 `AVATAR_TOO_LARGE` (`AvatarExceptionHandler.java:21-28`).

### 4.2 Ô tải ảnh hiện có

| Ô | File | Hiện trạng |
| --- | --- | --- |
| Ảnh bìa bài thi (màn Thông tin bán) | `apps/web-admin/src/features/exams/listing/listing-cover.tsx` | Nút "Chọn ảnh"/"Đổi ảnh"/"Bỏ ảnh", ảnh xem trước 16:9 rộng 192 px (`:125`), gợi ý ở `messages/vi.json:6181`. Trình duyệt kiểm loại tệp và ≤ 2 MB (`cover.ts:19-25`); lỗi máy chủ ánh xạ ở `cover.ts:27-54` |
| Xem trước thẻ (cột phải màn Thông tin bán) | `listing-aside.tsx:46-51` | Khung 16:9 ở cả nhánh có ảnh và nhánh mặc định, **trong khi thẻ cửa hàng thật là 2,05 : 1** |
| Ảnh bìa bộ đề | `features/bundles/components/bundle-form.tsx:984-990` | Dùng lại `ListingCover`, gợi ý ở `messages/vi.json:10974` |
| Ảnh đại diện (web-admin, web học viên) | `packages/ui/src/components/profile-avatar-card.tsx`, gọi từ `apps/web-admin/src/features/profile/admin-profile-view.tsx:133` và `apps/web-student/src/features/account/profile-view.tsx:195-201` | Nút "Tải ảnh lên" chọn tệp, kiểm ≤ 5 MB rồi gửi luôn. Gợi ý: "… tối đa 5 MB và 4.096 × 4.096 px. Ảnh được cắt vuông." (`apps/web-admin/src/messages/vi.json:3344`) |

`FileDropzone` (`packages/ui/src/components/file-dropzone.tsx`, UNI-3326) có kéo thả, nút chọn tệp, gợi ý gắn `aria-describedby` và trạng thái lỗi. Chưa ô ảnh nào dùng nó.

### 4.3 Khung hiển thị và ảnh mặc định

| Ảnh | Nơi hiển thị | Khung | Nguồn |
| --- | --- | --- | --- |
| Ảnh bìa bài thi, bộ đề | Thẻ cửa hàng (trang chủ, danh mục) | 2,05 : 1, `object-fit: cover`, hiện lấy giữa | `apps/web-student/src/features/storefront/product-cover.module.css:1-18` |
| | Đầu trang chi tiết bài thi, bộ đề | 16 : 6 (2,67 : 1), lấy giữa | `product-cover.module.css:20-22`; `exam-detail-view.tsx:194`, `bundle-detail-view.tsx:165` |
| | Thẻ "Bài thi của tôi" | 16 : 9, lấy giữa | `apps/web-student/src/components/student-workspace.css:6-7`; `my-exams/exam-cover.tsx` |
| | Ảnh nhỏ nhóm bộ đề ở "Bài thi của tôi" | 16 : 9, rộng 64 px (80 px từ `sm`) | `my-exams/my-exams-view.tsx:26-45` |
| | Web-admin: ô ảnh bìa; xem trước thẻ | 16 : 9 | `listing-cover.tsx:125`, `listing-aside.tsx:48` |
| | App Android/iOS | Không hiển thị | mục 4.4 |
| Ảnh đại diện | Web: thẻ hồ sơ 112 px, menu người dùng 32 px (học viên) và 30 px (admin), người xử lý ở hỗ trợ 28 px; hình tròn | 1 : 1 | `profile-avatar-card.tsx:148`, `student-user-menu.tsx:73`, `shell/user-menu.tsx:56`, `support/detail.tsx:594` |
| | App: Android 56 và 72 dp; iOS 36 pt (khung chính), 48 hoặc 56 pt (Tài khoản), 68 pt (Hồ sơ); hình tròn | 1 : 1 | `feature/account/AccountScreen.kt`, `ProfileScreen.kt`; `Shell/AdaptiveShellView.swift:130-136`, `Features/Account/AccountView.swift:214-220`, `ProfileSections.swift:236-239` |

**Ảnh mặc định khi chưa tải ảnh (cơ sở của chuẩn tỉ lệ, D-4):**

| Ảnh mặc định | Tỉ lệ đo được | Nguồn |
| --- | --- | --- |
| Bìa in sẵn của thẻ cửa hàng và trang chi tiết | SVG `viewBox="0 0 640 360"` = **16 : 9**, vẽ vào khung rộng hơn bằng `preserveAspectRatio="xMidYMid slice"` | `storefront/product-cover.tsx:75` |
| Bìa minh họa của thẻ "Bài thi của tôi" | SVG `viewBox="0 0 320 180"` = **16 : 9** | `my-exams/exam-cover.tsx:48` |
| Bìa mặc định ở web-admin | `aspect-video` = **16 : 9** | `listing-cover.tsx:91` |
| Ảnh nhỏ nhóm bộ đề khi không có ảnh | Biểu tượng gói trên ô vuông 40 px; khi có ảnh, ô là 16 : 9 | `my-exams-view.tsx:49-56`, `:33` |
| Ảnh đại diện khi không có ảnh | Chữ cái đầu trên hình tròn = **1 : 1** | `profile-avatar-card.tsx:151-157` |

Ở web học viên, các khung bìa hiện ảnh mặc định cả khi không có URL lẫn khi ảnh tải lỗi (`product-cover.tsx:90-111`, `exam-cover.tsx:33-58`, `my-exams-view.tsx:26-45`). Ô ảnh bìa ở web-admin và thẻ ảnh đại diện chỉ rẽ nhánh theo có URL hay không.

### 4.4 App mobile

- **Ảnh bìa:** không màn native nào vẽ ảnh bìa. Tìm `coverUrl`, `cover_url`, `storefront/covers` trong `apps/android/app/src/main` và `apps/ios/Thi360` không ra kết quả. "Bài thi của tôi" trên app dựng thẻ từ trạng thái và thông tin đề (`MyExamsScreen.kt:1210-1255`, `MyExamsAPI.swift:196-222`). Nút "Xem thêm bài thi" mở web (`MoreExamsLink.kt:14-25`, `MoreExamsLink.swift:37-50`).
- **Ảnh đại diện:**
  - Android: chọn từ thư viện (`PickVisualMedia`) hoặc chụp (`TakePicture`) (`ProfileScreen.kt:271`, `:279`). `AvatarImagePreparer.kt` thu ảnh về giới hạn rồi mã hóa JPEG. Gọi `replaceMyAvatar(part)` (`ProfileGateway.kt:119`).
  - iOS: `PhotosPicker` (`ProfileView.swift:117`) hoặc máy ảnh với `allowsEditing = false` (`AvatarImageView.swift:179`). `AvatarImagePreparer.swift` giới hạn 4.096 px và 5 MB. Gọi multipart qua `ProfileService.swift:79-91`.
  - Cả hai app **có** trình chọn ảnh nhưng **không có** trình cắt hay chỉnh vị trí. Hai app gửi ảnh nguyên khung, máy chủ cắt giữa.

## 5. Thuật ngữ

| Thuật ngữ | Nghĩa trong spec này |
| --- | --- |
| Ảnh gốc | Ảnh người dùng tải lên, giữ **nguyên khung** (không cắt). Máy chủ được xoay theo EXIF, bỏ siêu dữ liệu và thu nhỏ theo mục 7 trước khi lưu |
| Vị trí hiển thị | Cặp số `x`, `y` trong khoảng 0–1, nghĩa đúng như `object-position: x·100% y·100%` của CSS khi `object-fit: cover`. `0` là sát mép trái/trên, `0,5` là giữa, `1` là sát mép phải/dưới. Thiếu hoặc `null` thì bằng `0,5`, `0,5` |
| Khung chuẩn | Khung có tỉ lệ chuẩn của loại ảnh: 16:9 cho ảnh bìa, 1:1 cho ảnh đại diện |
| Khung hiển thị | Mỗi ô có tỉ lệ cố định nơi ảnh hiện ra (mục 4.3) |
| Trình chỉnh | Hộp thoại kéo ảnh để đặt vị trí hiển thị, có xem trước các khung hiển thị |

## 6. Hướng làm đã chốt

Người dùng chọn giữ ảnh gốc và lưu vị trí hiển thị (D-3), một vị trí dùng cho mọi khung (D-8). Cụ thể:

- **Ảnh bìa:** máy chủ phục vụ ảnh gốc. Mọi khung hiển thị trên web đặt `object-position` theo vị trí đã lưu. Vì cùng một cặp `x`, `y` áp cho mọi khung, phần hiện ra ở mỗi khung khác nhau nhưng cùng một cách căn. Ví dụ `y = 0`: mọi khung hiện phần trên cùng. Trình chỉnh cho xem trước đủ các khung để người dùng thấy trước kết quả.
- **Ảnh đại diện (giả định A-2, chờ G1):** mọi khung là hình tròn 1:1, chỉ có một tỉ lệ. Máy chủ giữ ảnh gốc cùng vị trí, rồi dựng bản vuông 256 px theo vị trí đó làm ảnh ở `avatarUrl`. Cách này là "tương đương object-position" mà main session cho phép. Nó cần thiết để app bản mốc (chỉ biết `avatarUrl`) vẫn hiện đúng vùng người dùng chọn trên web hay trên app mới.
- **Không thu phóng (giả định A-4, chờ G1):** ảnh luôn phủ kín khung như hôm nay. Ảnh có đúng tỉ lệ một khung thì ở khung đó không kéo được theo chiều nào. Ví dụ ảnh 16:9 ở khung 16:9: vị trí chỉ có tác dụng ở các khung rộng hơn (2,05 : 1 và 16 : 6), và người dùng kéo ở khung xem trước của các khung đó (R-2).
- **Bộ đệm:** byte ảnh bìa dưới một URL không bao giờ đổi. Vị trí nằm trong JSON sản phẩm (`public, max-age=60` kèm ETag theo nội dung). Sau lần công bố mới, một lần đọc lại JSON có thể còn nhận bản cũ trong tối đa 60 giây, như đổi ảnh bìa hôm nay. Trang đã mở sẵn chỉ thấy vị trí mới khi tải lại dữ liệu. Ảnh đại diện: mỗi lần đổi vị trí tạo bản vuông mới với `assetId` mới, nên `avatarUrl` mới không bị bộ đệm `max-age=300` của URL cũ giữ lại.

**Phép tính vị trí (dùng chung cho web, máy chủ và app).** Với một khung và một ảnh phủ kín khung (`object-fit: cover`), mỗi trục có độ dư `d = cỡ ảnh sau khi phủ − cỡ khung` (px màn hình):

- Ảnh được dời `−d × p` so với mép khung, với `p` là `x` (trục ngang) hoặc `y` (trục dọc).
- Kéo ảnh một đoạn `Δ` px thì `p_mới = clamp(p − Δ / d, 0, 1)` nếu `d > 0`. Nếu `d = 0`, trục đó giữ nguyên, không chia cho 0.
- Kéo trong một khung chỉ đổi trục có độ dư ở khung đó. Trục còn lại giữ giá trị đã đặt ở khung khác. Ví dụ ảnh 2:1: khung 16:9 dư ngang, khung 16:6 dư dọc. Đặt `x` ở khung 16:9 rồi đặt `y` ở khung 16:6 thì giữ được cả hai.
- Phím mũi tên dời **ảnh** theo hướng mũi tên. Ví dụ mũi tên phải làm ảnh sang phải, tức `x` giảm.
- Ảnh đại diện: trên ảnh gốc đã xoay theo EXIF, cỡ `W × H`, `s = min(W, H)`. Vùng vuông có góc trên trái `(round((W − s) × x), round((H − s) × y))`, cạnh `s`, rồi thu về 256 × 256.

## 7. Bảng chuẩn ảnh

| Loại ảnh | Tỉ lệ khung chuẩn | Tệp nhận | Ảnh gốc máy chủ lưu | Ảnh phục vụ |
| --- | --- | --- | --- | --- |
| Ảnh bìa bài thi, ảnh bìa bộ đề | **16 : 9** (bằng ảnh mặc định, mục 4.3). Ảnh khác tỉ lệ vẫn nhận | JPG, PNG, WEBP tĩnh; ≤ 20 MB; ≤ 50 triệu điểm ảnh; **không có cỡ tối thiểu** (bỏ luật cũ "cạnh ngắn ≥ 480 px", D-5) | Xoay theo EXIF, bỏ siêu dữ liệu, thu nhỏ để cạnh dài ≤ 2560 px (không phóng to; giả định A-5). Ảnh có thông tin trong suốt (PNG có kênh alpha hoặc khối `tRNS`, WEBP có cờ alpha; đọc ở phần đầu tệp) lưu PNG; còn lại JPEG chất lượng 0,85. Chọn định dạng tách khỏi cách thu nhỏ | Ảnh gốc đã lưu, kèm vị trí hiển thị trong JSON |
| Ảnh đại diện | **1 : 1**, hình tròn (bằng ảnh mặc định) | JPG, PNG, WEBP tĩnh; ≤ 20 MB; ≤ 50 triệu điểm ảnh; không có cỡ tối thiểu | Xoay theo EXIF, bỏ siêu dữ liệu, thu nhỏ để cạnh ngắn ≤ 1024 px **và** cạnh dài ≤ 4096 px (không phóng to; giả định A-5), PNG | PNG 256 × 256 dựng từ ảnh gốc theo vị trí. Mặc định căn giữa: cùng vùng hình học, cùng hướng, cùng định dạng và cỡ như hôm nay; điểm ảnh có thể lệch nhỏ do lấy mẫu hai lần |

Về các con số:

- **20 MB:** theo D-5, tức 20 × 1.048.576 = 20.971.520 byte. Áp cho mọi lối tải, kể cả `PUT /me/avatar` của app (trước là 5 MB). Đây là nới giới hạn, nên app bản mốc không bị ảnh hưởng: app đó tự thu ảnh về ≤ 5 MB trước khi gửi (`AvatarImagePreparer.kt:167-168`, `AvatarImagePreparer.swift:7-8`). Tệp từ 20 MiB + 1 byte tới 21 MB tới được service và bị từ chối theo mã nghiệp vụ. Tệp trên 21 MB bị tầng multipart từ chối 413 `UPLOAD_TOO_LARGE`. Proxy demo có thể chặn sớm hơn nữa (413 của nginx). Web coi cả ba trường hợp là "quá 20 MB".
- **50 triệu điểm ảnh:** thay cho luật "mỗi cạnh ≤ 4.096 px". Đủ cho ảnh điện thoại 48 MP (8064 × 6048 ≈ 48,8 triệu điểm ảnh). Máy chủ không được cấp bộ đệm điểm ảnh cỡ gốc khi cỡ gốc lớn hơn cỡ lưu: phải đọc thu mẫu tới gần cỡ lưu (một raster RGBA 8064 × 6048 ở cỡ gốc tốn khoảng 186 MiB). Yêu cầu này áp cho cả ba bộ giải mã JPEG, PNG, WEBP. Hiện `CoverImages.decodes` không thu mẫu WEBP (`CoverImages.java:76-85`), nên đường WEBP phải được đo trước khi chốt cách làm (ghi trong plan). Vượt ngưỡng thì dùng mã lỗi kích thước đang có (`DIMENSIONS_TOO_LARGE` cho ảnh bìa, `AVATAR_DIMENSIONS_EXCEEDED` cho ảnh đại diện).
- **2560 px cho ảnh bìa:** khung chi tiết rộng tới khoảng 800 px CSS. Ảnh dọc 3:4 phủ khung 16:9 rộng 800 px ở màn 2× cần rộng 1600 px, tức cạnh dài khoảng 2133 px. Không có ngưỡng tối thiểu hay khuyến nghị cứng (D-5).
- **Ảnh gốc ảnh đại diện, cạnh ngắn ≤ 1024 px và cạnh dài ≤ 4096 px:** vùng vuông có cạnh bằng cạnh ngắn, nên cạnh ngắn ≥ 256 px là đủ cho bản 256 px. Giới hạn theo cạnh ngắn (thay vì cạnh dài) giữ đủ chi tiết cho ảnh rất dài: ảnh 4096 × 512 được giữ nguyên, vùng vuông vẫn 512 px. Ảnh có cạnh ngắn dưới 256 px (ảnh nhỏ sẵn, hoặc ảnh rất dài bị thu theo trần cạnh dài, ví dụ 8192 × 256 thành 4096 × 128) thì vùng vuông được phóng lên 256 như hôm nay.
- **Làm tròn khi thu nhỏ (cả hai loại ảnh):** mỗi cạnh lưu tối thiểu 1 px, nên ảnh rất dài như 10000 × 1 vẫn lưu được (D-5 không có cỡ tối thiểu). Vùng vuông và mọi phép tính vị trí dùng kích thước thực đã lưu.

Các số trên đặt một lần làm hằng số: ở `packages/ui` cho web, ở `CoverImages` và `AvatarImageProcessor` cho máy chủ. Chữ gợi ý và test đều đọc từ đó.

## 8. Yêu cầu

### R-1 Chuẩn hiện ngay ở ô tải

- Nguồn: UNI-3337 ý 1; D-4, D-5
- Áp dụng cho: người có `EXAM.MODIFY` (ảnh bìa); mọi tài khoản đã đăng nhập (ảnh đại diện)
- Tiêu chí chấp nhận:
  - **AC-1** Cho người có `EXAM.MODIFY` ở màn Thông tin bán của bài thi chưa có ảnh bìa, ô ảnh bìa là `FileDropzone` có dòng gợi ý: "Ảnh hiện trong khung 16:9, giống ảnh mặc định. Ảnh khác tỉ lệ vẫn dùng được, bạn bấm Điều chỉnh để chọn phần muốn hiện. Nhận JPG, PNG hoặc WEBP, tối đa 20 MB." Câu "Không có ảnh thì thẻ dùng ảnh mặc định (chỉ là cảnh báo khi công bố)" giữ nguyên. Có bản tiếng Anh cùng nội dung. Gợi ý gắn với ô chọn tệp qua `aria-describedby`.
  - **AC-2** Form bộ đề hiện cùng gợi ý như AC-1 (trừ câu riêng về công bố bài thi).
  - **AC-3** Thẻ ảnh đại diện ở web-admin và web học viên ghi: "Ảnh hiện trong khung tròn. Nhận JPG, PNG hoặc WEBP, tối đa 20 MB. Tải lên xong, bạn bấm Điều chỉnh để chọn phần muốn hiện." (có bản tiếng Anh). Câu "Ảnh được cắt vuông" và giới hạn "5 MB, 4.096 × 4.096 px" không còn, ở cả gợi ý lẫn câu lỗi (`apps/web-admin/src/messages/vi.json:3338-3344`, `apps/web-student/src/messages/vi.json:56-59` và bản en). Mã lỗi và cách ánh xạ (`classifyProfileAvatarError`) giữ nguyên; chỉ đổi chữ.
  - **AC-4** Test so tỉ lệ và dung lượng trong chữ gợi ý vi/en với hằng số ở `packages/ui`. Đổi hằng số mà không đổi chữ thì test đỏ.

### R-2 Thành phần tải ảnh và trình chỉnh vị trí dùng chung

`packages/ui` có:

- (a) Ô tải ảnh dùng lại `FileDropzone`, kiểm tệp ở trình duyệt, hiện ảnh đang có trong khung chuẩn đúng vị trí đã lưu, có các nút **Điều chỉnh**, đổi ảnh, bỏ ảnh.
- (b) Trình chỉnh trong `Dialog` của `packages/ui`. Nó nhận URL ảnh, tỉ lệ khung chuẩn, hình khung (chữ nhật hoặc tròn), các khung xem trước, vị trí hiện tại. Bấm **Lưu** thì trả về vị trí mới.

Không thêm thư viện: kéo thả với `object-fit: cover` chỉ cần sự kiện con trỏ và một phép đổi px sang %.

- Nguồn: brief mục 4; D-9
- Tiêu chí chấp nhận:
  - **AC-5** Cho ô đã có ảnh, khi bấm **Điều chỉnh**, trình chỉnh mở ra. Khung chính có tỉ lệ khung chuẩn, ảnh phủ kín khung ở vị trí hiện tại (chưa chỉnh thì căn giữa). Focus vào khung chính.
  - **AC-6** Kéo ảnh trong khung chính bằng chuột hoặc chạm thì ảnh di chuyển theo, chỉ theo chiều ảnh còn thừa so với khung. Ảnh không bao giờ để lộ nền: vị trí luôn trong 0–1.
  - **AC-7** *(Ảnh bìa)* Bên cạnh khung chính có ba khung xem trước có nhãn: "Thẻ cửa hàng" 2,05 : 1, "Đầu trang chi tiết" 16 : 6, "Bài thi của tôi" 16 : 9. Ba khung cập nhật ngay khi vị trí đổi. Kéo trong khung xem trước nào cũng đổi cùng một vị trí dùng chung (D-8). Nhờ vậy ảnh đúng 16:9 vẫn chỉnh được chiều dọc ở hai khung rộng.
  - **AC-8** *(Ảnh đại diện)* Khung chính là hình tròn trên nền vuông. Khu xem trước có hình tròn 112 px và 32 px.
  - **AC-9** Dưới các khung có thanh trượt cho từng trục mà ảnh còn dư ở ít nhất một khung: "Vị trí ngang", "Vị trí dọc" (`role="slider"`, `aria-valuemin` 0, `aria-valuemax` 100, `aria-valuenow`, `aria-valuetext` như "Ngang 30%"). Trục không dư ở khung nào thì không có thanh trượt. Phím trên thanh trượt: mũi tên 1%, `PageUp`/`PageDown` 10%, `Home`/`End` về 0/100. Khung chính và các khung xem trước cũng nhận focus và dời bằng phím mũi tên theo phép tính ở mục 6. Nút "Căn giữa" đưa vị trí về `0,5`, `0,5`. Thay đổi giá trị được trình đọc màn hình đọc lại. Cả hộp thoại dùng được không cần chuột.
  - **AC-10** Ảnh không dư theo trục nào ở mọi khung (ví dụ ảnh đại diện đã vuông): trình chỉnh ghi mô tả tĩnh "Ảnh đã vừa khung, không cần chỉnh thêm.", không có thanh trượt, không có nút "Căn giữa", không có thao tác kéo.
  - **AC-10a** Ảnh 2:1: kéo ngang ở khung 16:9 rồi kéo dọc ở khung 16:6, lưu, mở lại thì cả `x` lẫn `y` giữ đúng. Ảnh đúng 16:9: kéo trong khung chính không làm vị trí trôi.
  - **AC-11** Bấm **Lưu** thì trình chỉnh trả vị trí (làm tròn 3 chữ số thập phân) cho nơi gọi và đóng. Bấm **Hủy**, Esc hoặc ra ngoài thì vị trí giữ như trước khi mở, không gửi request nào, focus trở về nút **Điều chỉnh**.
  - **AC-12** Ảnh hiện ở trình chỉnh, ở ô tải và ở web học viên cùng một hướng. Ảnh tải mới đã được máy chủ xoay theo EXIF (R-5). Ảnh bìa cũ chưa xoay vẫn hiện đúng vì trình duyệt tự áp EXIF khi vẽ `<img>`. Kiểm bằng ảnh mẫu có dấu màu khác nhau ở bốn góc, EXIF hướng 1, 6, 8 và một hướng lật gương (2 hoặc 5): dấu (đặt trong phần ảnh luôn thấy được ở khung đang kiểm) ở trình chỉnh và ở thẻ web học viên nằm đúng góc mong đợi.
  - **AC-13** *(Từ chối ở trình duyệt)* Khi chọn tệp không phải JPG/PNG/WEBP (kể cả HEIC, GIF, PDF đổi đuôi), WEBP động (có khối `ANIM`), hoặc tệp lớn hơn 20 MB, ô không gửi gì và hiện lỗi `role="alert"` nêu tên tệp và lý do. Ảnh đang có giữ nguyên. Ảnh không đọc được kích thước ở trình duyệt thì vẫn gửi để máy chủ quyết định.
  - **AC-14** Mã của trình chỉnh chỉ tải khi trình chỉnh mở lần đầu (nạp động). Trang không có ô tải không tăng byte JS.

### R-3 Ảnh bìa bài thi và bộ đề

- Nguồn: UNI-3337; D-3, D-6, D-9
- Áp dụng cho: màn Thông tin bán (bài thi), form bộ đề; người có `EXAM.MODIFY`
- Tiêu chí chấp nhận:
  - **AC-15** Cho bài thi chưa có ảnh bìa, chọn hoặc thả tệp hợp lệ thì tệp được gửi tới `POST /api/v1/admin/exams/{examId}/cover`, ô hiện đang tải. Xong thì ô hiện ảnh căn giữa trong khung 16:9 cùng nút **Điều chỉnh**. Vị trí của ảnh mới là `null` (giữa). Ảnh và vị trí chỉ gắn vào bài khi bấm lưu Thông tin bán, như hôm nay.
  - **AC-16** Cho ô đã có ảnh (mới tải hoặc đã lưu từ trước, kể cả ảnh tải trước đợt này), bấm **Điều chỉnh**, kéo, bấm **Lưu** thì ô hiện ảnh theo vị trí mới và form có thay đổi chưa lưu. Lưu Thông tin bán thì `PUT listing` mang `coverFocus` mới. Mở lại màn thì ô và trình chỉnh hiện đúng vị trí đã lưu. Chỉnh lại được bao nhiêu lần cũng được, không phải chọn lại tệp.
  - **AC-17** Đổi ảnh (chọn tệp mới) thì vị trí về `null`. Bỏ ảnh thì `coverAssetId` và `coverFocus` cùng về `null`.
  - **AC-18** *(Lỗi tải lên)* Máy chủ từ chối (422 theo mã, 413 từ multipart hoặc proxy) hoặc mất mạng thì ô hiện lỗi `role="alert"`, ảnh và vị trí đang có giữ nguyên. Nếu máy chủ đã tạo asset nhưng mất phản hồi, asset đó chưa gắn vào bài và được dọn theo luật ảnh mồ côi hiện có.
  - **AC-19** *(Chỉ bài thi)* Cột xem trước thẻ ở màn Thông tin bán (`listing-aside.tsx:46-51`) dùng khung 2,05 : 1 ở cả nhánh có ảnh và nhánh mặc định, và áp vị trí đang chỉnh. Ô tải giữ khung 16:9.
  - **AC-20** Form bộ đề có cùng hành vi AC-15 đến AC-18, gửi tới `POST /api/v1/admin/bundles/covers` và lưu `coverFocus` cùng lệnh lưu bộ đề. Form bộ đề không thêm cột xem trước thẻ.
  - **AC-21** *(Chỉ xem)* Người có `EXAM.VIEW` nhưng không có `EXAM.MODIFY` (`ExamCoverController.java:49`, `BundleCoverController.java:49`), ở cả form bài thi và form bộ đề, thấy ảnh theo vị trí đã lưu, không có ô chọn và không có nút **Điều chỉnh**.
  - **AC-22** Sao chép bài thi chép cả ảnh bìa (như hôm nay) và vị trí. Bản sao hiện ảnh ở đúng vị trí của bài gốc.
  - **AC-23** Bài thi hoặc bộ đề đã công bố: đổi vị trí rồi lưu thì cửa hàng chưa đổi, cho tới lần công bố kế tiếp, giống đổi ảnh bìa hôm nay.

### R-4 Ảnh đại diện trên web

- Nguồn: UNI-3337; D-3, D-9
- Áp dụng cho: mọi tài khoản đã đăng nhập, ở web-admin và web học viên (qua `ProfileAvatarCard`)
- Tiêu chí chấp nhận:
  - **AC-24** Bấm "Tải ảnh lên" và chọn tệp hợp lệ thì tệp được gửi ngay tới `PUT /api/v1/me/avatar` qua `onUpload` có sẵn. Thẻ hiện ảnh mới (căn giữa) và nút **Điều chỉnh**.
  - **AC-25** Bấm **Điều chỉnh** thì trình chỉnh hình tròn mở với ảnh gốc (tải từ `avatarSourceUrl` của hồ sơ đang hiện) ở vị trí hiện tại. Tải ảnh gốc trả 404 thì đọc lại hồ sơ và không mở trình chỉnh với ảnh khác. Bấm **Lưu** thì gửi `PUT /api/v1/me/avatar/focus` (R-6). Trong lúc gửi, Esc, bấm ra ngoài, nút đóng, **Hủy** và **Lưu** không dùng được; nút **Lưu** hiện đang xử lý. Thành công thì hộp thoại đóng và thẻ hiện ảnh theo vị trí mới. Chỉ có một request dù bấm **Lưu** nhiều lần.
  - **AC-26** Tài khoản có ảnh đại diện từ trước đợt này (máy chủ không có ảnh gốc, `avatarSourceUrl` là `null`): không có nút **Điều chỉnh**; chú thích nhỏ "Để chỉnh vị trí, bạn hãy tải ảnh lên lại."
  - **AC-27** Ngoài nút **Điều chỉnh**, chú thích AC-26 và dòng gợi ý AC-3, thẻ giữ nguyên nút, bố cục, cỡ ảnh, hộp thoại xóa, cách hiện và vị trí thông báo lỗi. Chữ của câu lỗi được phép đổi theo AC-3 (bỏ ngưỡng cũ). Ở cả sáng và tối, ảnh chụp trước/sau chỉ khác ở các phần vừa liệt kê; câu lỗi nằm ngoài phần so ảnh và được kiểm bằng chữ theo AC-3.
  - **AC-28** *(Bị từ chối)* `PUT /me/avatar` trả 413 hoặc `AVATAR_*` thì thẻ hiện câu lỗi theo cách ánh xạ đang dùng (`classifyProfileAvatarError`, cùng mã thì cùng loại câu; chữ theo AC-3), ảnh hiện tại giữ nguyên. Lệnh đổi vị trí bị từ chối thì lỗi hiện trong trình chỉnh, vị trí giữ như trước.
  - **AC-29** *(Không rõ kết quả)* Lệnh tải ảnh hoặc đổi vị trí mất phản hồi (lỗi mạng, hết thời gian, 5xx): thẻ đọc lại hồ sơ trước khi báo gì. Với lệnh đổi vị trí, so `avatarSourceUrl` (mang `sourceId`) trước, rồi mới so vị trí:
    - Cùng `avatarSourceUrl`, `avatarFocus` bằng vị trí vừa gửi: coi là đã lưu.
    - Cùng `avatarSourceUrl`, `avatarFocus` bằng vị trí trước khi gửi, và vị trí đó khác vị trí vừa gửi: báo lỗi, giữ vị trí đang chỉnh, cho thử lại. (Nếu vị trí gửi trùng vị trí cũ thì dòng trên áp dụng: hồ sơ đã đúng vị trí đó, thẻ không kết luận request nào đã ghi.)
    - Cùng `avatarSourceUrl`, `avatarFocus` là vị trí thứ ba (thiết bị khác vừa chỉnh): hiện ảnh của hồ sơ, báo "Ảnh đại diện vừa được đổi ở nơi khác." Không tự gửi lại.
    - `avatarSourceUrl` khác hoặc `null` (ảnh đã bị thay hoặc xóa): như dòng trên. Không mở trình chỉnh với ảnh gốc mới thay cho ảnh đang chỉnh.
    - Lưu ý: có thể chính lệnh của mình đã lưu rồi thiết bị khác đổi tiếp. Thẻ chỉ báo trạng thái hồ sơ hiện tại, không khẳng định lệnh của mình thành công hay thất bại.
    Với lệnh tải ảnh: thẻ hiện đúng ảnh hồ sơ đang có, không khẳng định lần tải của mình đã thành công, và cho tải lại. Đọc lại hồ sơ cũng lỗi thì báo "Chưa rõ ảnh đã được lưu chưa." kèm nút "Tải lại trang", không coi URL cũ là ảnh hiện tại (khung ảnh hiện trạng thái chưa rõ) và ẩn **Điều chỉnh**, "Xóa ảnh" cho tới khi đọc lại được.

### R-5 Máy chủ nhận và lưu ảnh gốc

- Nguồn: D-3, D-5, D-6; brief mục 4
- Áp dụng cho: `ExamCoverService.upload`, `BundleCoverService.upload`, `AvatarService.replace` (`PUT /me/avatar`)
- Tiêu chí chấp nhận:
  - **AC-30** Ảnh bìa JPEG 4032 × 3024, 12 MB, EXIF hướng 6, có GPS: cả hai endpoint trả 201 `{assetId, url}` như hiện nay. Ảnh lưu là JPEG 1920 × 2560 (đã xoay, cạnh dài 2560), không còn EXIF. Dòng asset ghi `width` 1920, `height` 2560. Ảnh nhỏ hơn 2560 px không bị phóng to.
  - **AC-31** Ảnh bìa có thông tin trong suốt (PNG có kênh alpha, PNG bảng màu có `tRNS`, WEBP có cờ alpha) được lưu PNG có kênh alpha. Ảnh không có thông tin trong suốt được lưu JPEG chất lượng 0,85. Không cam kết giữ từng điểm ảnh khi thu nhỏ; chỉ cam kết vùng trong suốt đủ lớn vẫn trong suốt. Kiểm bằng ba mẫu 5120 × 2880 (PNG RGBA, PNG bảng màu `tRNS`, WEBP alpha), mỗi mẫu có một ô trong suốt hoàn toàn 256 × 256 ở góc trên trái, phần còn lại đục: bản lưu là PNG 2560 × 1440; điểm giữa ô góc (64, 64) có alpha 0; điểm giữa ảnh có alpha 255. Ảnh JPEG và PNG RGB không `tRNS` lưu JPEG.
  - **AC-32** *(Từ chối)* Ảnh bìa tới được service mà rỗng, quá 20.971.520 byte, sai chữ ký, là WEBP động, quá 50 triệu điểm ảnh, hoặc không giải mã trọn, thì trả 422 với `fieldErrors[{field: "file", code}]` bằng các mã đang có (`EMPTY`, `TOO_LARGE`, `UNSUPPORTED_TYPE`, `DIMENSIONS_TOO_LARGE`, `CORRUPT`). Mã `DIMENSIONS_TOO_SMALL` không còn được trả (D-5). Ảnh 640 × 360 và 479 × 479 hợp lệ được nhận. Tệp vượt trần multipart (21 MB) nhận 413 `UPLOAD_TOO_LARGE` như hôm nay. Ảnh động dùng mã `UNSUPPORTED_TYPE`. Mã ngoài cùng giữ như hôm nay của từng endpoint: `EXAM_LISTING_INVALID` cho bài thi, `BUNDLE_COVER_INVALID` cho bộ đề. Không tệp nào được ghi vào kho, không có dòng asset, không có audit.
  - **AC-33** Thứ tự kiểm ảnh bìa: rỗng → quá 20 MiB → sai chữ ký → quá 50 triệu điểm ảnh → ảnh động → không giải mã trọn. Mỗi luật có test dùng ảnh chỉ vi phạm đúng luật đó, ở biên hai phía (20 MiB và 20 MiB + 1 byte qua multipart thật; 22 MiB nhận 413; 50.000.000 và 50.000.001 điểm ảnh). Các test hiện dùng biên 2 MB, 4.096 px và 480 px (`BundleCoverServiceTest.java:106-116`, `ExamCoverApiIT.java`, `BundleCoverIT.java`) được sửa theo luật mới.
  - **AC-34** Ảnh đại diện: `PUT /me/avatar` nhận tệp tới 20 MiB và 50 triệu điểm ảnh. Máy chủ lưu ảnh gốc (PNG, đã xoay theo EXIF, không siêu dữ liệu, cỡ theo mục 7) và vị trí `null`, rồi dựng bản PNG 256 × 256 căn giữa ở `avatarUrl`. Bản căn giữa có cùng vùng hình học, hướng, định dạng và cỡ như kết quả trước đợt này (không cam kết trùng từng điểm ảnh). Kiểm bằng ảnh 8:1 có vạch ở trái, giữa, phải với vị trí 0; 0,5; 1. Response 200 `ProfileResponse` như cũ, có thêm các trường tùy chọn ở R-6.
  - **AC-35** *(Từ chối, ảnh đại diện)* Quá 20 MiB trả 413 (`AVATAR_TOO_LARGE` khi tới service, `UPLOAD_TOO_LARGE` khi vượt trần multipart), như hôm nay. Quá 50 triệu điểm ảnh trả `AVATAR_DIMENSIONS_EXCEEDED`. Tệp không đọc được, kể cả WEBP động gửi thẳng, trả `AVATAR_INVALID_IMAGE`. Không có mã lỗi mới trên `PUT /me/avatar`.
  - **AC-35a** Các assertion về giới hạn cũ của ảnh đại diện được thay theo luật mới: lỗi ở 4097 × 4096 và 5 MiB + 1 (`AvatarImageProcessorTests.java:46-58`, `:77-86`), 413 cho 6 MiB và trần cạnh cũ (`AvatarMinioIT.java:166-168`, `:188-192`). Test mới: tệp hợp lệ 6 MiB và 4097 × 4096 thành công; 20 MiB + 1 trả 413; trên 50 triệu điểm ảnh trả lỗi kích thước; tệp chỉ có phần đầu hợp lệ trả `AVATAR_INVALID_IMAGE`. Test về giao thức, quyền, PNG và dọn ảnh giữ nguyên.
  - **AC-36** Máy chủ không cấp raster cỡ gốc khi cỡ gốc lớn hơn cỡ lưu, với cả JPEG, PNG và WEBP tĩnh, ở cả hai cỡ lưu (ảnh bìa, ảnh đại diện). Bằng chứng theo từng bộ giải mã: ảnh 48 MP mỗi loại, đo cỡ raster được cấp (không chỉ xem kết quả trả về). Thêm ca ảnh vừa trên cỡ lưu và tệp hỏng ở cuối luồng.
  - **AC-37** Dọn ảnh đại diện theo cơ chế `avatar_object_cleanup` hiện có:
    - Đổi vị trí: chỉ dọn bản 256 px cũ, ảnh gốc giữ nguyên.
    - Thay ảnh, xóa ảnh, xóa tài khoản: dọn cả ảnh gốc lẫn bản 256 px.
    - Ghi đối tượng thứ hai hoặc ghi DB lỗi: đối tượng đã ghi được đưa vào hàng dọn, không để lại tệp mồ côi.
    - Đổi vị trí hai lần liên tiếp vẫn dựng từ đúng ảnh gốc.

### R-6 Lưu vị trí và trả về qua API (chỉ cộng thêm)

- Nguồn: D-3, D-7, D-8; `compat.md`
- Tiêu chí chấp nhận:
  - **AC-38** API quản trị ảnh bìa:
    - `UpdateExamListingRequest`, `ExamListingResponse`, request tạo/sửa bộ đề và `BundleDetailResponse` có thêm trường tùy chọn `coverFocus: {x, y} | null`.
    - Thiếu hoặc `null` thì bằng giữa. `x`, `y` ngoài khoảng 0–1 thì trả 422 với `fieldErrors[{field: "coverFocus", code: "OUT_OF_RANGE"}]`, cùng mã ngoài cùng của lệnh lưu tương ứng.
    - Có `coverFocus` mà `coverAssetId` là `null` thì vị trí bị bỏ, lưu `null`.
    - Thay đổi vị trí được ghi vào audit hiện có của lệnh lưu thông tin bán / bộ đề.
  - **AC-39** Bản chụp lúc công bố (thông tin bán, bộ đề) và bảng chiếu mang theo vị trí. Các response đọc của web học viên có thêm trường tùy chọn `coverFocus: {x, y} | null` đặt cạnh `coverUrl`: `ProductCard`, `ProductDetail`, `MyExamCard`, `MyExamBundleRef`. `null` khi không có ảnh hoặc ảnh căn giữa.
  - **AC-40** Ảnh đại diện:
    - `MeResponse` và `ProfileResponse` có thêm hai trường tùy chọn, nullable:
      - `avatarFocus: {x, y}`;
      - `avatarSourceUrl`: URL ảnh gốc dạng `/api/v1/me/avatar/source/{sourceId}`, chỉ chủ tài khoản đọc được; `null` khi không có ảnh hoặc ảnh từ trước đợt này. `sourceId` là mã mới cho mỗi lần tải ảnh, giữ nguyên qua các lần đổi vị trí, không bao giờ dùng lại. Vì vậy hai ảnh gốc khác nhau luôn có URL khác nhau.
    - Thêm `GET /api/v1/me/avatar/source/{sourceId}`: trả ảnh gốc của chính người gọi nếu `sourceId` đúng là ảnh gốc hiện tại, `private, no-store`. `sourceId` cũ (ảnh đã thay hoặc xóa), của người khác, hoặc không có ảnh gốc thì 404; không bao giờ trả byte của ảnh gốc khác. Không có đường đọc ảnh gốc của người khác. `GET /api/v1/avatars/{assetId}` không phục vụ ảnh gốc.
    - Thêm `PUT /api/v1/me/avatar/focus` với thân `{assetId, x, y}`, trong đó `assetId` là `avatarAssetId` mà người dùng đang chỉnh:
      - Máy chủ dựng bản 256 px mới từ ảnh gốc theo vị trí, đặt `avatarAssetId` mới, dọn bản cũ, ghi audit `AVATAR_FOCUS_CHANGED`, trả 200 `ProfileResponse`.
      - Kiểm `assetId` dưới khóa dòng `user_avatar`. `assetId` không còn là ảnh hiện tại: 409 `AVATAR_CHANGED`. Hai lệnh cùng `assetId` gửi đồng thời thì chỉ một thành công, lệnh kia nhận 409.
      - Không có ảnh gốc: 409 `AVATAR_SOURCE_MISSING`.
      - Vị trí ngoài 0–1: 422 `fieldErrors[{field: "x"|"y", code: "OUT_OF_RANGE"}]`.
    - Mã lỗi mới chỉ có trên endpoint mới.
  - **AC-40a** *(Hai thiết bị)* Test máy chủ và test trình chỉnh (web, app) có các ca: (a) A mất phản hồi khi lưu P, B thay ảnh rồi đặt cùng P: A không báo đã lưu; (b) cùng ảnh gốc, B đặt Q: A báo đã đổi ở nơi khác; (c) B xóa ảnh: A thấy hồ sơ không ảnh; (d) `GET` ảnh gốc với `sourceId` cũ sau khi thay: 404, không trả ảnh mới; (e) đổi vị trí hai lần: `sourceId` giữ nguyên, `avatarAssetId` đổi mỗi lần. Không ca nào ghi đè thay đổi của thiết bị kia.
  - **AC-41** *(Thay đổi của nhánh)* Diff `packages/api-client/openapi.json` của nhánh với gốc nhánh chỉ gồm: các trường tùy chọn ở AC-38, AC-39, AC-40; endpoint mới ở AC-40; và mô tả mới của hai endpoint tải ảnh bìa và của `PUT /me/avatar` (giới hạn 20 MB).
  - **AC-42** *(Hợp đồng app)* Mọi operation hai app bản mốc gọi (gồm `/api/v1/auth/mobile/**`, `/api/v1/me/**`, `/api/v1/public/**`, `/api/v1/avatars/**`) cùng toàn bộ schema chúng tham chiếu qua `$ref`, so với mốc `07e16daf4`:
    - Chỉ cho phép trường tùy chọn mới, endpoint mới, và phần mô tả (`summary`, `description`) đã liệt kê ở AC-41.
    - Schema, kiểu, trường bắt buộc, status và mã lỗi so chặt, không được đổi.
    - Chênh lệch đã có trước nhánh (ví dụ `name`, `label` ở `contracts/mobile/openapi-mobile.json:1623`, `:6524` tại `79d483015`) được ghi riêng, không tính cho UNI-3337.
    - Test hợp đồng giải mã `ProfileResponse`, `MeResponse`, `ProductCard`, `ProductDetail`, `MyExamCard`, `MyExamBundleRef` có trường mới bằng client sinh từ `contracts/mobile/openapi-mobile.json` của bản mốc (Android) và bằng model của iOS bản mốc. Tất cả giải mã không lỗi.
  - **AC-43** Client gửi như app bản mốc một ảnh 300 × 900 (JPEG ≤ 5 MiB, ba dải màu ngang bằng nhau). Đọc `avatarUrl` (có xác thực) được PNG 256 × 256, `private, max-age=300`. Lấy mẫu nhiều điểm trong ô vuông, tránh vùng biên JPEG: mọi điểm mang màu dải giữa, tức cắt giữa và không bị kéo giãn. Thêm một mẫu ảnh nằm ngang 900 × 300 với ba dải dọc. Các test hiện có về giao thức, quyền và PNG vẫn xanh; các assertion về giới hạn cũ thay theo AC-35a.
  - **AC-44** Với ảnh 300 × 900 ở AC-43: `y = 0` thì bản 256 px chỉ chứa dải trên, `y = 1` thì chỉ chứa dải dưới (lấy mẫu nhiều điểm như AC-43). Kiểm tay trên hai bản app mốc sau khi tải lại hồ sơ: ảnh hiện đúng vùng đã chọn.

### R-7 Hiển thị theo vị trí ở web

- Nguồn: D-3, D-8
- Tiêu chí chấp nhận:
  - **AC-45** Ở web học viên, bốn khung ảnh bìa (thẻ cửa hàng, đầu trang chi tiết, thẻ "Bài thi của tôi", ảnh nhỏ nhóm bộ đề) đặt `object-position` theo `coverFocus`; không có thì giữ giữa như hôm nay. Ảnh mặc định, khung, bo góc, chiều cao và xử lý ảnh lỗi không đổi.
  - **AC-46** Ảnh mẫu 4:3 có dấu ở mép trên và mép dưới, lưu `y = 0`: cả bốn khung hiện dấu mép trên, không hiện dấu mép dưới. Lưu `y = 1` thì ngược lại. Không lưu vị trí thì hiện như hôm nay (giữa).
  - **AC-47** Ở web-admin, ô ảnh bìa và cột xem trước thẻ áp cùng `coverFocus`.

### R-8 Trình chỉnh ảnh đại diện trên app Android và iOS

- Nguồn: D-7
- Áp dụng cho: bản app mới (sau 1.0.1). Hai bản mốc giữ hành vi cũ (R-6).
- Tiêu chí chấp nhận:
  - **AC-48** Ở màn Hồ sơ, khi hồ sơ có `avatarSourceUrl` (ngay sau khi tải, hay bất cứ lúc nào sau đó, kể cả sau khi mở lại app), có nút **Điều chỉnh**. Bấm vào thì mở màn chỉnh: ảnh gốc (tải từ `avatarSourceUrl`, có Bearer) trong khung tròn, đặt sẵn đúng `avatarFocus` đã lưu (thiếu thì giữa), kéo bằng một ngón để dời, nút "Căn giữa", **Lưu** và **Hủy**. **Hủy** hoặc nút quay lại không ghi gì. Tải ảnh gốc lỗi thì ở lại màn Hồ sơ, báo "Chưa tải được ảnh để chỉnh." kèm nút "Thử lại", không mở màn chỉnh với ảnh trống.
  - **AC-49** **Lưu** gửi `PUT /api/v1/me/avatar/focus` với `assetId` hiện tại. Trong lúc gửi, nút khóa, hiện đang xử lý, và nút quay lại không thoát màn. Thành công thì về màn Hồ sơ với ảnh mới. `AVATAR_CHANGED`: đóng màn chỉnh, tải lại hồ sơ, báo "Ảnh đại diện vừa được đổi ở nơi khác nên vị trí chưa được lưu. Bạn hãy chỉnh lại trên ảnh hiện tại." `AVATAR_SOURCE_MISSING`: tải lại hồ sơ, ẩn nút **Điều chỉnh**, báo "Không còn ảnh gốc để chỉnh. Bạn hãy tải ảnh lên lại." Mất phản hồi: đọc lại hồ sơ và xử lý như AC-29 (đối chiếu ảnh gốc và vị trí, không coi việc `avatarAssetId` đổi là mình đã lưu thành công). Đọc lại cũng lỗi thì báo "Chưa rõ ảnh đã được lưu chưa." kèm nút "Thử lại" (đọc lại hồ sơ).
  - **AC-50** `avatarSourceUrl` là `null` (ảnh cũ, hoặc tài khoản chưa có ảnh): không có nút **Điều chỉnh**.
  - **AC-51** TalkBack (Android) và VoiceOver (iOS) đọc được khung chỉnh có nhãn, có các thao tác "Dời ảnh lên", "Dời ảnh xuống", "Dời ảnh sang trái", "Dời ảnh sang phải" (chỉ cho trục còn dư), có giá trị hiện tại ("Ngang 30%, dọc 50%"). Mọi chữ có tiếng Việt và tiếng Anh. Màn chỉnh đúng ở chế độ sáng và tối. Vùng bấm ≥ 48 dp / 44 pt.
  - **AC-52** App mới đọc hồ sơ không có trường `avatarSourceUrl` (máy chủ chưa có tính năng) thì ẩn nút **Điều chỉnh**, không crash. Đây là trường hợp khác với `GET` ảnh gốc trả 404. Khi `GET` trả 404, app đọc lại hồ sơ như web (AC-25) và không tự mở ảnh khác:
    - Hồ sơ có `avatarSourceUrl` mới: báo "Ảnh đại diện vừa được đổi ở nơi khác.", giữ nút **Điều chỉnh** cho lần mở sau.
    - Hồ sơ còn ảnh nhưng `avatarSourceUrl` là `null`: ẩn nút **Điều chỉnh**, báo "Không còn ảnh gốc để chỉnh. Bạn hãy tải ảnh lên lại."
    - Hồ sơ không còn ảnh: hiện hồ sơ không ảnh.
    Thực tế máy chủ được triển khai trước bản app này.
  - **AC-52a** Gợi ý và câu lỗi về ảnh đại diện trên app mới bỏ "5 MB" và "4.096 px", ghi "Ảnh hiện trong khung tròn. Nhận JPG, PNG hoặc WEBP. Tải lên xong, bạn bấm Điều chỉnh để chọn phần muốn hiện." (vi/en). App không nêu trần dung lượng: bộ chuẩn bị ảnh vẫn tự thu ảnh về ≤ 5 MB và ≤ 4.096 px trước khi gửi, nên người dùng chọn ảnh lớn vẫn được. 20 MiB là trần của tệp gửi lên máy chủ, không phải trần tệp chọn trên app. Chọn ảnh 6 MiB trên từng nền tảng thì tải lên thành công. Mã lỗi giữ cách ánh xạ cũ. Bản mốc không đổi.

### R-9 Ngôn ngữ, giao diện sáng/tối, bàn phím, hộp thoại (web)

- Nguồn: brief mục 4; `DESIGN.md` §5.10; `RULES.md` §5
- Tiêu chí chấp nhận:
  - **AC-53** Mọi chữ của ô tải và trình chỉnh (nhãn, gợi ý, lỗi, nhãn khung xem trước, `aria-*`) có ở cả vi và en. Không có chữ viết cứng. Không trộn hai thứ tiếng trong một nhãn.
  - **AC-54** Trình chỉnh dùng token của `DESIGN.md` cho lớp phủ, viền khung, tay nắm, ở cả sáng và tối. Không có mã màu viết cứng. Có ảnh chụp ở cả hai giao diện.
  - **AC-55** Trình chỉnh là `Dialog` cỡ `lg`. Hiện đủ, không cuộn, ở 1366 × 768 và 1280 × 720. Ở màn 360 px, các khung xem trước xếp dưới khung chính, cuộn trong hộp thoại, nút vẫn bấm được. Không dùng `window.confirm`, `alert` hay `prompt`. Hủy không hỏi lại (A-3).
  - **AC-56** Thao tác chạm có vùng bấm ≥ 44 px (`pointer-coarse`). Khi người dùng bật giảm chuyển động, không có hiệu ứng chuyển động.

## 9. Ảnh hưởng tới phần đang có

| Phần bị ảnh hưởng | Ở đâu | Thay đổi | Yêu cầu |
| --- | --- | --- | --- |
| Ô ảnh bìa bài thi | `apps/web-admin/src/features/exams/listing/listing-cover.tsx`, `cover.ts` | Dùng ô tải mới (`FileDropzone`), nút **Điều chỉnh**, giới hạn 20 MB, gợi ý mới | R-1, R-2, R-3 |
| Xem trước thẻ | `listing-aside.tsx:46-51` | Khung 2,05 : 1, áp vị trí | R-3, R-7 |
| Form thông tin bán, form bộ đề | `listing-form.tsx`, `features/bundles/components/bundle-form.tsx` | Gửi `coverFocus` | R-3, R-6 |
| Thẻ ảnh đại diện | `packages/ui/src/components/profile-avatar-card.tsx` | Thêm nút **Điều chỉnh**, trình chỉnh, giới hạn 20 MB | R-4 |
| Hồ sơ admin, hồ sơ học viên | `admin-profile-view.tsx`, `apps/web-student/src/features/account/profile-view.tsx` | Truyền chữ và hàm đổi vị trí | R-4 |
| Thành phần mới | `packages/ui` (ô tải, trình chỉnh, hằng số chuẩn, chữ vi/en) | Mới, dùng lại `FileDropzone`, `Dialog` | R-2 |
| Khung bìa web học viên | `storefront/product-cover.tsx`, `my-exams/exam-cover.tsx`, `my-exams/my-exams-view.tsx` | Thêm `object-position` từ `coverFocus`. CSS khung không đổi | R-7 |
| Kiểu dữ liệu web học viên | `features/storefront/types.ts`, `features/my-exams/api.ts` | Thêm `coverFocus` tùy chọn | R-7 |
| Chữ dịch | `apps/web-admin/src/messages/{vi,en}.json` (gồm `:3338-3344`, `:6181-6188`, `:10974`), `apps/web-student/src/messages/{vi,en}.json` (gồm `:56-59`), chữ của `packages/ui` | Gợi ý, nút, lỗi mới; bỏ ngưỡng cũ | R-1, R-9 |
| Kiểm và chuẩn hóa ảnh | `shared/storage/CoverImages.java`, `ExamCoverService`, `BundleCoverService`, `identity/application/AvatarImageProcessor`, `AvatarService` | 20 MB, 50 triệu điểm ảnh, đọc thu mẫu, xoay theo EXIF, bỏ siêu dữ liệu, thu về cỡ lưu | R-5 |
| Dữ liệu | `exam.exam_listing`, `commerce.bundle`, bản chụp công bố, `commerce.storefront_product`, `identity.user_avatar` | Thêm cột vị trí; `user_avatar` thêm ảnh gốc | R-6 |
| Thông tin bán, bộ đề, bảng chiếu, bài của tôi, sao chép | `StorefrontProjector`, `BundleStorefrontProjector`, `MyExamsService`, `ExamAccessReadRepository` (ảnh nhóm bộ đề), luồng sao chép bài thi (`ExamCoverService.stageCopy`) | Mang vị trí theo `coverAssetId` | R-3, R-6 |
| Ảnh đại diện | `AvatarController`, `AvatarService`, `MeResponse`, `ProfileResponse`, `avatar_object_cleanup` | Endpoint mới, trường mới, dọn ảnh gốc | R-5, R-6 |
| OpenAPI và mã sinh | `packages/api-client`; `contracts/mobile/openapi-mobile.json` (bản cho app mới) | Trường tùy chọn và endpoint mới | R-6 |
| App Android | `feature/account/ProfileScreen.kt`, `ProfileGateway.kt`, `ProfileModels.kt:11-12` (ánh xạ hồ sơ), màn chỉnh mới, `res/values*/strings_profile.xml` (vi/en, dòng 19-23) | Trình chỉnh, đọc `avatarSourceUrl`/`avatarFocus`, gọi endpoint mới, chữ mới | R-8 |
| App iOS | `Features/Account/ProfileView.swift`, `ProfileService.swift`, `AccountModels.swift:9-10`, `:40-41` (model hồ sơ), màn chỉnh mới, `Resources/Profile.xcstrings` (dòng 373, 407, 435-441) | Như Android | R-8 |
| Giới hạn tải ở reverse proxy demo | nginx dùng chung trên demo (`client_max_body_size`) | Phải nhận ≥ 21 MB; kiểm khi triển khai | R-5 |
| Tài liệu | `DESIGN.md` (ô tải ảnh, trình chỉnh), `ARCHITECTURE.md` (luật ảnh, vị trí hiển thị) | Ghi thêm | R-2, R-5 |

## 10. Dữ liệu và chuyển đổi

- Cột mới, đều nullable (`null` = giữa):
  - vị trí ảnh bìa ở `exam_listing` và `bundle`;
  - vị trí trong bản chụp thông tin bán khi công bố và trong bản chụp bộ đề;
  - vị trí ở `storefront_product`;
  - ảnh gốc (`source_object_key`) và vị trí (`focus_x`, `focus_y`) ở `identity.user_avatar`.
- Ảnh bìa đang có trên demo không bị đụng tới. Vị trí `null` nên hiện như hôm nay. **Điều chỉnh** dùng được ngay, vì máy chủ vẫn giữ nguyên ảnh đã tải.
- Ảnh đại diện đang có không có ảnh gốc, nên không chỉnh được cho tới khi tải lại (AC-26, AC-50).
- Hệ thống chưa có production: migration gọn, không cần đường chuyển dữ liệu cũ.
- Quay lui:
  - Bỏ đọc các cột vị trí (hiện giữa như cũ), bỏ endpoint đổi vị trí, đưa giới hạn về 2 MB / 5 MB / 4.096 px / 480 px.
  - Trước khi chạy lại mã cũ: đưa mọi ảnh gốc ảnh đại diện vào hàng dọn và đặt `source_object_key`, `focus_x`, `focus_y` về `null`. Mã cũ không biết ảnh gốc nên sẽ không dọn nó.
  - Khi nâng lại, ảnh đại diện từ thời gian quay lui không có ảnh gốc (AC-26, AC-50). Không phục hồi ảnh gốc cũ.
  - Trước khi chạy lại mã cũ: đặt vị trí ảnh bìa về `null` ở bản làm việc (`exam_listing`, `bundle`) và ở `storefront_product`. Mã cũ đổi `cover_asset_id` mà không biết cột vị trí (`Bundle.java:164`, `StorefrontProductRepository.java:50`, `:78`), nên nếu giữ lại, ảnh mới có thể nhận vị trí của ảnh cũ khi nâng lại.
  - Bản chụp công bố (thông tin bán, bộ đề) không sửa: mỗi bản chụp ghi ảnh bìa và vị trí cùng lúc nên luôn khớp nhau. Bản chụp do mã cũ tạo không có vị trí, đọc là `null`.
  - Khi nâng lại, ảnh bìa ở bản làm việc và bảng chiếu hiện giữa cho tới khi người dùng chỉnh lại hoặc công bố lại. Một bản chụp công bố cũ vẫn giữ vị trí của chính ảnh bìa trong bản chụp đó. Nếu bảng chiếu được dựng lại từ bản chụp ấy, vị trí đó quay lại, và điều này đúng vì cùng ảnh. Cam kết duy nhất: không ảnh bìa nào hiện theo vị trí của ảnh có ID khác.
  - Kiểm: trong thời gian quay lui, đổi, gỡ và giữ nguyên ảnh bìa ở cả bài thi và bộ đề. Nâng lại, đọc form, thẻ cửa hàng và ảnh nhóm, trước và sau khi dựng lại bảng chiếu. Ảnh khác ID không nhận vị trí cũ. Ảnh giữ nguyên có thể hiện giữa hoặc theo vị trí trong bản chụp của chính nó.

## 11. Yêu cầu phi chức năng

| Loại | Yêu cầu | Cách kiểm |
| --- | --- | --- |
| Riêng tư | Ảnh tải lên từ đợt này được máy chủ bỏ EXIF (GPS, thiết bị) trước khi lưu. Ảnh bìa đã có trên demo vẫn giữ nguyên byte cho tới khi được thay | IT: tải JPEG có GPS qua endpoint, đọc lại byte từ kho, không còn khối EXIF |
| Quyền | Ảnh gốc ảnh đại diện chỉ chủ tài khoản đọc được. Endpoint đổi vị trí chỉ đổi ảnh của chính người gọi | IT: tài khoản khác đọc ảnh gốc nhận 404; endpoint đổi vị trí không nhận tham số người dùng |
| Hiệu năng | Thêm cột vị trí không làm truy vấn bảng chiếu chậm thêm (không join mới). Trình chỉnh nạp động, ≤ 15 KB gzip. Kéo không có tác vụ dài (chỉ đổi `object-position`, không dựng lại ảnh) | Báo cáo kích thước gói Next build trước/sau; test e2e kéo 1 giây không có tác vụ dài > 50 ms |
| Bộ nhớ máy chủ | Xử lý ảnh 48 MP trong heap 512 MiB (AC-36) | Test như AC-36 |
| Truy cập | Bàn phím, nhãn, focus theo AC-9, AC-11, AC-51, AC-55, AC-56 | Test thành phần (Testing Library); axe trong e2e; kiểm tay TalkBack, VoiceOver |
| Trình duyệt | Chrome, Edge, Firefox, Safari (macOS, iOS) bản mới nhất và bản trước | e2e Playwright: Chromium, Firefox, WebKit cho trình chỉnh và AC-12. Safari iOS kiểm tay trên máy thật |
| Tương thích app | Hai bản mốc hoạt động như trước | AC-42, AC-43, AC-44; kiểm tay trên hai bản mốc |

## 12. Quyết định

| ID | Quyết định | Ai chốt, khi nào | Nguyên văn | Thay cho |
| --- | --- | --- | --- | --- |
| D-1 | API app mobile chỉ đổi kiểu cộng thêm; mốc develop @ `07e16daf4` | Người dùng, 14/12/2026 | "mọi thay đổi không được làm hỏng hai bản app mobile mới nhất, tính làm mốc" (`compat.md`) | — |
| D-2 | Phạm vi: chuẩn kích thước/tỉ lệ, cùng trình kéo thả chọn vị trí hoặc cắt | Người dùng, 14/12/2026 | "cần: 1. quy định kích thước và tỉ lệ ảnh; 2. trình kéo thả để chọn vị trí hiển thị (tiêu điểm) hoặc cắt ảnh" (UNI-3337) | — |
| D-3 | Giữ ảnh gốc, lưu vị trí hiển thị, hiển thị bằng `object-position` (hoặc tương đương) | Người dùng, 14/12/2026 (Q-1) | "lưu tiêu điểm" | Hướng cắt thật, bản 0.1–0.2 |
| D-4 | Tỉ lệ chuẩn = tỉ lệ ảnh mặc định đang dùng khi chưa tải ảnh: 16:9 ảnh bìa, 1:1 ảnh đại diện | Người dùng, 14/12/2026 (Q-2) | "theo mấy ảnh default sẵn nếu không upload ấy" | — |
| D-5 | Chuẩn chỉ là tỉ lệ khung, không có ngưỡng điểm ảnh tối thiểu hay khuyến nghị cứng; tệp ≤ 20 MB | Người dùng, 14/12/2026 (Q-3) | "kích thước t nói là tỉ lệ để khớp với các ảnh khi hiển thị thôi, còn dung lượng thì khoảng 20MB đi" | Ngưỡng 960 × 540 của bản 0.1–0.2 |
| D-6 | Vì giữ ảnh gốc, **Điều chỉnh** lúc nào cũng chỉnh lại được | Người dùng, 14/12/2026 (Q-4) | "câu này theo q1 nhỉ" | — |
| D-7 | App Android/iOS có thêm trình chỉnh ảnh đại diện; API chỉ thêm trường tùy chọn; bản trên store vẫn hiển thị bình thường | Người dùng, 14/12/2026 (Q-5) | "có" | — |
| D-8 | Không biến thể kích thước; một ảnh, một vị trí dùng cho mọi khung | Người dùng, 14/12/2026 (Q-6) | "nếu các ảnh chung 1 dài x rộng thì lưu 1 cái là được" | — |
| D-9 | Luồng: tải lên → mặc định căn giữa → nút **Điều chỉnh** → kéo thả đặt vị trí trong khung → lưu | Người dùng, 14/12/2026 (qua main session) | "tải ảnh lên → hiển thị mặc định (căn giữa) khi người dùng chưa kéo vị trí → có nút Điều chỉnh → mở trình chỉnh sửa kéo thả để đặt vị trí ảnh trong khung chọn → lưu" | — |

## 13. Giả định cần xác nhận

| ID | Giả định | Vì sao thấy an toàn | Đã xác nhận |
| --- | --- | --- | --- |
| A-1 | *(Bỏ ở bản 0.4)* Luật "cạnh ngắn ≥ 480 px" bị bỏ theo đúng D-5 ("không có ngưỡng pixel tối thiểu"). Ảnh nhỏ có thể mờ trên cửa hàng; người dùng muốn giữ một ngưỡng thì phải chốt lại thay cho D-5 | — | — |
| A-2 | Ảnh đại diện hiển thị bằng bản vuông máy chủ dựng theo vị trí, thay vì để client đặt `object-position` | Mọi khung ảnh đại diện đều 1:1. App bản mốc chỉ đọc `avatarUrl`, nên chỉ cách này cho app cũ hiện đúng vùng đã chọn | Chưa |
| A-3 | Hủy trình chỉnh không hỏi lại | Không mất gì: vị trí cũ còn nguyên, chỉnh lại lúc nào cũng được | Chưa |
| A-4 | Không thu phóng, không xoay. Đây là thu hẹp so với brief mục 4 ("kéo thả và zoom"), cần người dùng xác nhận | Luồng D-9 người dùng chốt chỉ nói kéo thả đặt vị trí. Ảnh tự xoay theo EXIF | Chưa |
| A-5 | Ảnh gốc ảnh bìa được máy chủ thu nhỏ còn cạnh dài ≤ 2560 px. Ảnh gốc ảnh đại diện thu nhỏ còn cạnh ngắn ≤ 1024 px và cạnh dài ≤ 4096 px. Mỗi cạnh lưu tối thiểu 1 px. "Giữ ảnh gốc" nghĩa là giữ nguyên khung, không giữ nguyên byte của tệp 20 MB. Bản 256 px căn giữa không trùng từng điểm ảnh với bản trước đợt này | Học viên không phải tải ảnh 20 MB. Mọi vị trí vẫn chỉnh được vì khung còn nguyên. Với ảnh tỉ lệ thường (tới 4:1) có cạnh ngắn ≥ 256 px, vùng vuông còn ≥ 256 px; ảnh rất dài có thể phải phóng | Chưa |
| A-6 | Không nhận ảnh động (GIF, WEBP động) | Ảnh động không có trong yêu cầu | Chưa |
| A-7 | Ô ảnh bìa chưa có ảnh đổi từ nút "Chọn ảnh" sang `FileDropzone` (kéo thả) | Brief yêu cầu dùng lại `FileDropzone`; thay đổi nằm trong ô thuộc phạm vi | Chưa |
| A-8 | Khung xem trước thẻ ở màn Thông tin bán đổi từ 16:9 sang 2,05 : 1 | Brief yêu cầu xem trước ở khung thật | Chưa |
| A-9 | Tách trình chỉnh trên app thành hai issue con (Android, iOS), ra cùng bản app sau 1.0.1; máy chủ triển khai trước | D-7 cho phép tách; bản app cần duyệt store riêng | Chưa |

## 14. Câu hỏi mở

Không còn câu hỏi chặn. Các giả định ở mục 13 được xác nhận cùng lúc duyệt G1.

## Nhật ký review

| Vòng | Ngày | Reviewer | Chặn | Nên sửa | Nhỏ | Bác bỏ (lý do) | Báo cáo |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Bản 0.5.1 (câu chữ, sau G1) | 2026-12-14 | review cùng bộ thiết kế | — | — | — | — | Đổi câu chữ UI theo góp ý người dùng (thân thiện, không ra lệnh, để nút nói hành động): AC-1, AC-3, AC-10, AC-26, AC-29, AC-48, AC-49, AC-51, AC-52, AC-52a. Làm rõ trình bày theo review thiết kế vòng 2: AC-10 không có nút Căn giữa; AC-29 khi đọc lại lỗi thì không hiện ảnh cũ như ảnh hiện tại, ẩn Điều chỉnh/Xóa ảnh, nút Tải lại trang; AC-48 lỗi tải ảnh gốc ở lại Hồ sơ; AC-49 đóng màn chỉnh khi `AVATAR_CHANGED`. Bảng cũ → mới ở `docs/design/previews/UNI-3337/README.md`. Không đổi API hay phạm vi |
| 3c (xác nhận lại, bản 0.5) | 2026-12-14 | omp `gptrelay/gpt-6.3-astra` medium | 0 | 1 | 1 | 0 | `.thi360-dev/image-crop/reviews/round3c-report.md`. **VERDICT: pass**, 13/13 mục cũ resolved. Đã sửa luôn S3c-1 (404 khi mở trình chỉnh trên app đọc lại hồ sơ, ba nhánh kết quả) và S3c-2 (thứ tự hai phép so vị trí ở AC-29) |
| 3b (xác nhận, bản 0.5) | 2026-12-14 | omp `gptrelay/gpt-6.3-astra` medium | 1 | 2 | 1 | 0 | `.thi360-dev/image-crop/reviews/round3b-report.md`. Bản 0.5 lúc đó thiếu một nhóm sửa do lỗi ghi file (S3-1 phần URL và bảng đối chiếu, S3-5, S3-6). Bản 0.5 hiện tại có đủ nhóm sửa đó và giới hạn lời hứa căn giữa sau quay lui cho dữ liệu đã đặt `null` (S3b-2) |
| 3 (delta, bản 0.4, vòng cuối) | 2026-12-14 | omp `gptrelay/gpt-6.3-astra` medium | 2 | 3 | 1 | 0 | `.thi360-dev/image-crop/reviews/round3-report.md`. S2: 9 resolved, 6 partially. Bản 0.5 sửa hết 6 finding: `sourceId` bất biến trong `avatarSourceUrl` và bảng đối chiếu khi mất phản hồi, AC-40a hai thiết bị (S3-1); quay lui đặt vị trí ảnh bìa về `null` ở bản làm việc và bảng chiếu (S3-2); làm tròn tối thiểu 1 px, sửa A-5 (S3-3); định dạng theo thông tin trong suốt gồm `tRNS`, bỏ hứa giữ từng điểm, mẫu kiểm cụ thể (S3-4); tách chữ câu lỗi khỏi so ảnh, chuẩn ô tải trên app (S3-5); sửa dẫn `MyExamsService` và OpenAPI (S3-6); nhãn A-5 ở mục 7 (S2-14). Lượt xác nhận 3b theo yêu cầu phiên chính |
| 2 (full, bản 0.3) | 2026-12-14 | omp `gptrelay/gpt-6.3-astra` medium | 4 | 8 | 3 | 0 | `.thi360-dev/image-crop/reviews/round2-report.md`. Bản 0.4 sửa hết 15 finding: bỏ ngưỡng 480 theo D-5 (S2-1), cam kết vùng hình học thay vì trùng điểm ảnh và đổi cỡ ảnh gốc ảnh đại diện (S2-2), thay test giới hạn cũ (S2-3), tách 413 multipart (S2-4), bằng chứng thu mẫu theo bộ giải mã và luật alpha theo phần đầu tệp (S2-5), so API cho phép mô tả và mẫu ảnh nhiều điểm (S2-6), luồng mở lại và kết quả không rõ trên app (S2-7), chữ app và web (S2-8), phép tính vị trí theo trục (S2-9), thanh trượt có vai trò (S2-10), phạm vi form bộ đề (S2-11), dọn ảnh gốc và quay lui (S2-12), tham chiếu và bộ đệm (S2-13), nhãn giả định ở mục 6 (S2-14), câu AC-27 (S2-15). S1-12 và S1-15 đóng cùng S2-6 và S2-13 |
| 1 (full, bản 0.1) | 2026-12-14 | omp `gptrelay/gpt-6.2-astra` high | 5 | 8 | 3 | 0 | `.thi360-dev/image-crop/reviews/round1-report.md`. Bản 0.2 sửa hết 16 finding. Bản 0.3 viết lại theo D-3, nên các finding chỉ đúng cho hướng cắt thật (S1-2, S1-6, S1-7, S1-9, S1-11, S1-16) không còn áp dụng. Các finding vẫn áp dụng đã đưa vào 0.3: S1-1 (mã lỗi bộ đề, AC-32), S1-3 (tách phép so API, AC-41, AC-42), S1-4 (trạng thái đang gửi, AC-25), S1-5 (khoanh vùng sửa ở web học viên, mục 9), S1-8 (ảnh mẫu EXIF, AC-12), S1-10 (ảnh động, A-6), S1-12 (kiểm nội dung ảnh đại diện, AC-43, AC-44), S1-13 (không rõ kết quả, AC-29), S1-14 (tham chiếu), S1-15 (bộ đệm, mục 6) |
