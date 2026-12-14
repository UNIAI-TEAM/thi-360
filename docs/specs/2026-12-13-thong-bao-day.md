# Spec: Thông báo đẩy trên app và admin gửi thông báo

> Status: v3 đã duyệt G1 (2026-12-13, "spec cũng duyệt nhé"); v7 chỉ thêm quyết định D-12…D-14, không đổi AC (SSE chuyển sang UNI-3292) · Version: 7 · Author: Claude (Opus 5.5) · Reviewer: omp gptrelay gpt-6.3-astra
> Tracking: UNI-3290 · Đi cùng bản app 1.0.1 (UNI-3286 ảnh store, UNI-3288 màn khóa), phát hành sau khi CI full xanh.

## 1. Summary

Học viên dùng app iOS/Android nhận thông báo đẩy (push) cho mọi thông báo ở chuông. Bấm push thì mở đúng màn, nhưng chỉ khi người đang dùng app chính là người nhận. Admin có thêm mục **Gửi thông báo**: soạn tin, chọn người nhận, gửi ngay hoặc hẹn giờ. Tin hiện ở chuông trên web và app, đồng thời được đẩy xuống điện thoại. iOS gửi thẳng qua APNs; Android gửi qua FCM của project Firebase `thi360-app`.

## 2. Sources & empirical spikes

| Source | Version / date | Saved copy or result |
| --- | --- | --- |
| UNI-3290 và các quyết định của người dùng trong phiên làm việc | 2026-12-13 | Mục 10 (D-1…D-14) |
| Khảo sát mã: chuông, API thông báo, xác thực mobile, app, commerce, phân quyền | khảo sát ở develop `8ee20fb79`, đối chiếu lại ở `2d8dab5b4` (2026-12-13) | Mục 4 |
| Tài liệu APNs: [aps-environment](https://developer.apple.com/documentation/bundleresources/entitlements/aps-environment), [gửi yêu cầu](https://developer.apple.com/documentation/usernotifications/sending-notification-requests-to-apns), [mã phản hồi](https://developer.apple.com/documentation/usernotifications/handling-notification-responses-from-apns) | 2026-12-13 | Dùng cho R-2, R-4 |
| Tài liệu FCM: [mã lỗi HTTP v1](https://firebase.google.com/docs/cloud-messaging/error-codes), [cài đặt Android](https://firebase.google.com/docs/android/setup) | 2026-12-13 | Dùng cho R-2, R-4, §9 |

Cấu hình bên ngoài repo (không phải bằng chứng mã): khóa APNs "Thi360 APNs" (Key ID `6XB37SHNKG`, Team `XJAM488A6D`, Team Scoped, Sandbox & Production); app Android `vn.unicom.thi360` đã đăng ký trong Firebase `thi360-app`; service account `firebase-adminsdk-fbsvc@thi360-app`. Cả ba tệp nằm ngoài repo.

Spec không cần spike. APNs HTTP/2 (JWT ES256) và FCM HTTP v1 (OAuth2 từ service account) là API ổn định. Plan chọn thư viện.

## 3. Scope

- **In scope:**
  - Đăng ký và hủy thiết bị nhận push trên app iOS và Android; xin quyền thông báo.
  - Push cho mọi thông báo ở chuông: 4 loại hệ thống hiện có và loại mới "thông báo của admin".
  - Bấm push thì mở đúng màn, có kiểm tra chủ.
  - Admin "Gửi thông báo": soạn, chọn người nhận, gửi ngay hoặc hẹn giờ, sửa hoặc hủy lịch hẹn, xem lịch sử và số liệu.
  - Chuông web học viên và app hiển thị thông báo admin.
  - Hai quyền mới.
- **Out of scope:**
  - Gửi lặp theo chu kỳ, A/B test, đo lượt mở hoặc lượt bấm.
  - Giờ yên lặng, Web Push, email hoặc SMS cho thông báo admin.
  - Học viên tự chọn tắt từng loại; học viên tắt hẳn bằng cài đặt hệ điều hành.
  - Gửi theo lớp học.
  - Thu hồi push đã giao cho APNs/FCM.
- **Must not change:**
  - Cách tạo 4 loại thông báo hệ thống: điều kiện, `source_key`, payload. Payload vẫn là nguồn của chuông và của trạng thái phúc khảo (`AttemptAppealStatusQuery`).
  - Client cũ (app 1.0.0, web chưa cập nhật) gọi API thông báo như hiện tại vẫn nhận đúng dữ liệu như hiện tại (R-6/AC-30).
  - Chuông vẫn poll số chưa đọc như cũ; push là kênh bổ sung. Cập nhật tức thì bằng SSE (D-14) thuộc UNI-3292, spec riêng.
  - Luồng đăng nhập, đăng xuất, khóa sinh trắc.

## 4. Current state

- **Bảng thông báo:** `attempt.student_notification` (`backend/src/main/resources/db/migration/attempt/V202612130500__essay_operations.sql:130-147`). `kind` bị CHECK giới hạn 4 giá trị, `attempt_id NOT NULL`, `source_key NOT NULL UNIQUE`.
- **Ghi:** chỉ `JdbcStudentNotificationWriter` INSERT (`attempt/notification/JdbcStudentNotificationWriter.java:21-54`): `MANDATORY`, `ON CONFLICT (source_key) DO NOTHING`, bỏ qua số dòng insert, không phát sự kiện, bắt buộc `attemptId` khác null. Bên gọi: `EssayGradingService.java:663-669,735-744`, `RegradeCaseService.java:480-490,609-620`. Đánh dấu đã đọc là UPDATE ở `StudentNotificationQuery.java:32-43`; audit đọc gọi `row.attemptId().toString()` (`:82-103`).
- **Mô hình:** `StudentNotification.java:33-34,56-60`, `NotificationView.java:18-23` bắt buộc `attemptId`. `StudentNotificationView.java:9-17` để `kind` là String với `allowableValues` 4 giá trị; enum nội bộ ở `StudentNotificationWriter.java:8-12`.
- **Payload chứa dữ liệu nhạy cảm:** điểm, chênh lệch điểm (`EssayGradingService.java:765-772,889-899`), lý do từ chối phúc khảo do người xử lý gõ (`RegradeCaseService.java:480-489`). Web hiển thị các trường này (`apps/web-student/src/features/notifications/format.ts:52-86,105-111`).
- **API:** `MeNotificationController` (`attempt/api/MeNotificationController.java:28,41-77`): list, unread-count, `{id}/read`, read-all. Lấy theo `(id, user)` ở `StudentNotificationRepository.java:17`. Hợp đồng OpenAPI bắt buộc `attemptId` và chỉ có 4 loại (`contracts/mobile/openapi-mobile.json:6659-6687`, `packages/api-client/openapi.json:23378-23407`). Xuất mobile có allowlist `MobileOpenApiExportIT.java:146-149`; mẫu ở `MobileNotificationFixturesIT.java:38-50` và `contracts/mobile/api/index.json:1331-1374`; kiểu web sinh ở `packages/api-client/src/schema.d.ts`.
- **Web học viên:** chuông ở `apps/web-student/src/features/notifications/notification-bell.tsx`. Dựng link kết quả ở dòng 248, Link ở 259. Chỉ poll số chưa đọc khi trang hiển thị (`use-unread-count.ts:26-35`); danh sách tải khi mở chuông.
- **App:**
  - Chuông poll số chưa đọc khi foreground: Android `NotificationBellViewModel.kt:291`, iOS `NotificationBellModel.swift:30`.
  - Model chỉ biết 4 loại, `attemptId` không tùy chọn: iOS `Features/Notifications/Domain/NotificationModels.swift:4-21,97-128`; Android `NotificationsScreen.kt:291-306`.
  - Bấm luôn mở kết quả: Android `MyExamsRoutes.kt:275-284`, iOS `NotificationsRoutes.swift:30-32`.
  - Bộ định tuyến link giữ link chờ qua khóa/đăng xuất rồi chạy khi active: iOS `Shell/Routes/InboundLinkRouter.swift:56-63,104-128`, Android `shell/routes/InboundLinkRouter.kt:103-110,124-144`.
  - Đăng xuất dọn cục bộ trước khi gọi mạng: Android `core/session/SessionManager.kt:479-513`, iOS `Core/Session/SessionStore.swift:270-295`.
  - Chưa có mã push: không Firebase, không `POST_NOTIFICATIONS`, không `aps-environment`, không `UNUserNotificationCenter`.
  - Bundle id/applicationId `vn.unicom.thi360` cho mọi flavor. iOS có Dev/Demo × Debug/Release (`apps/ios/project.yml:12-15,49-52,81`). Phiên bản mặc định trong repo: Android `0.1.0`, iOS `1.0.0`.
- **Phiên mobile:** lưu ở `SessionStore` theo `sid`, xoay `sid` khi refresh. `logoutMobile` đối chiếu phiên và chủ (`identity/application/AuthService.java:773-829`); route logout công khai, chỉ nhận refresh token.
- **Khóa/xóa tài khoản:** `UserAdminService.java:862-867,1176-1180` (khóa đơn/lô), `:1280-1295` (xóa), `AccountSelfDeletionService.java:210` (tự xóa).
- **Hạ tầng bất đồng bộ:** outbox giao dịch `shared/outbox` (`OutboxPublisher.java:32-38`, `OutboxRelay.java:28-31,138-205`), at-least-once (`OutboxHandler.java:6-14`), fixed delay mặc định `PT2S`, 200 việc/lô, tối đa 5 lần, lưu thông điệp ngoại lệ vào DB. Mẫu nhận việc `FOR UPDATE SKIP LOCKED` ở `EmailMessageStore.java:60-72`. Không có ShedLock.
- **Phân quyền:** enum `Permission` kết thúc ở bit 32 (`identity/spi/Permission.java:271-301`). `PermissionCatalogSync.java:79-112` cấp mặc định khi tạo quyền mới, không cấp lại quyền đã bị gỡ; operations hiện không có `EXAM_VIEW`. `PermissionSetNormalizer.java:32-46,97-105` tự thêm VIEW khi có quyền phụ thuộc. Super admin qua mọi kiểm tra mã quyền (`RequirePermissionAspect.java:102-107`). Trang Vai trò dùng `apps/web-admin/src/features/rbac/messages.ts`, `PermissionObject.java`, `Permissions.java`.
- **Người mua:** đã có `GET /api/v1/admin/exams/{id}/buyers` (quyền `ORDER_VIEW`, `commerce/admin/api/AdminOrderController.java:48,139-151`; truy vấn `AdminOrderQueryRepository.java:538-567,610-622`, đơn `PAID/FULFILLED`). Chưa có truy vấn tương đương cho bộ đề. Dòng đơn có `exam_id` hoặc `bundle_id` (`commerce/V202612111800__order_lines_and_units.sql:3-29`); mua bộ đề cấp quyền theo từng đề (`FulfillmentService.java:199-206,330-348`).
- **Ngôn ngữ:** `identity.user_account.preferred_locale NOT NULL DEFAULT 'vi'` (`identity/V202611191253__add_user_preferred_locale.sql`).

## 5. Terms

| Term | Meaning here |
| --- | --- |
| Thông báo | Một dòng ở chuông của một học viên. |
| Thông báo hệ thống | 4 loại hiện có, do hệ thống tạo khi có điểm hoặc phúc khảo. Luôn gắn một bài làm. |
| Thông báo admin | Loại mới `ANNOUNCEMENT`, sinh ra từ một lần gửi. Không gắn bài làm. |
| Lần gửi | Bản tin admin soạn, kèm cách chọn người nhận và thời điểm gửi. |
| Tập người nhận | Danh sách tài khoản được chốt một lần khi lần gửi bắt đầu chạy. Sau đó không tính lại. |
| Bản cài | Một lần cài app trên một máy. App tự sinh mã bản cài ngẫu nhiên và giữ đến khi gỡ app. |
| Đăng ký push | Liên kết giữa một bản cài, tài khoản đang đăng nhập, phiên mobile, push token và môi trường. Mỗi bản cài có tối đa một đăng ký còn hiệu lực. Mỗi lần đổi chủ, token hoặc môi trường tạo một phiên bản mới. |
| Việc push | Một lần giao một thông báo tới một phiên bản đăng ký. Có trạng thái và số lần thử riêng. |
| Môi trường APNs | `development` hoặc `production`, theo entitlement `aps-environment` của bản app đã ký, không theo cách build. |

## 6. Requirements

### R-1 Đăng ký thiết bị nhận push

App gửi đăng ký lên máy chủ khi có đủ: phiên học viên hợp lệ, quyền thông báo đã cấp, và push token.

- Acceptance criteria:
  - **AC-1** Học viên đăng nhập trên iPhone, đã cấp quyền. App gửi mã bản cài, `platform=IOS`, token và môi trường APNs đọc từ entitlement của bản đang chạy. Máy chủ lưu một đăng ký cho bản cài đó, gắn tài khoản và phiên mobile hiện tại.
  - **AC-2** Gửi lại cùng mã bản cài, token, môi trường, tài khoản **và cùng phiên** khi đăng ký còn hiệu lực: không tạo bản ghi mới, chỉ cập nhật thời điểm thấy gần nhất. Đăng ký lại sau khi đăng ký đã bị vô hiệu (tắt rồi bật quyền, đăng xuất rồi đăng nhập lại) hoặc với phiên mới: gắn phiên hiện tại, bật lại hiệu lực, tăng phiên bản. Refresh đổi `sid` trong cùng phiên logic: liên kết được chuyển sang `sid` mới trước khi `sid` cũ bị xóa, đăng ký không mất hiệu lực.
  - **AC-3** Cùng bản cài, đăng nhập tài khoản B sau A: đăng ký chuyển sang B trong một thao tác nguyên tử, phiên bản tăng. A không nhận push trên máy này nữa.
  - **AC-4** Cùng bản cài, token đổi: đăng ký thay token, phiên bản tăng. Token cũ không được gửi nữa. Máy thứ hai của cùng tài khoản không bị ảnh hưởng.
  - **AC-5** Một token đang thuộc bản cài khác được đăng ký cho bản cài này (cài lại app): đăng ký cũ giữ token đó bị vô hiệu.
  - **AC-6** *(Từ chối)* Không có phiên: 401. Phiên không phải học viên (admin, platform admin): 403. Không lưu gì.
  - **AC-7** *(Giới hạn)* Token rỗng hoặc dài hơn 4096 ký tự; mã bản cài sai định dạng; `platform` ngoài `IOS`/`ANDROID`; iOS thiếu môi trường; Android gửi kèm môi trường APNs: 400 kèm `fieldErrors`, không lưu.

### R-2 Kết thúc đăng ký

Push chỉ đi tới đăng ký còn hiệu lực, có phiên mobile còn sống, của tài khoản đang hoạt động.

- Acceptance criteria:
  - **AC-8** Đăng xuất trên app: app gọi hủy đăng ký (theo mã bản cài, bằng phiên hiện tại) **trước** khi dọn phiên cục bộ. Sau đó máy không nhận push của tài khoản này nữa.
  - **AC-9** Hủy đăng ký chỉ có tác dụng với đăng ký của chính người gọi, đúng bản cài, **đúng phiên bản hiện hành mà app đang giữ**. Gọi lặp trả 204. Yêu cầu hủy đến trễ mang phiên bản cũ (sau khi đã đăng ký lại) trả 204, không đụng phiên bản mới. Gọi cho bản cài của người khác trả 204 nhưng không đổi gì.
  - **AC-10** Đăng xuất khi mất mạng: phiên trên máy chủ không bị thu hồi. Push tiếp tục tới máy này cho đến khi phiên mobile đó hết hạn hoặc bị thu hồi, hoặc bản cài đăng ký lại cho người khác. Trước mỗi lần gửi (kể cả lần thử lại), máy chủ kiểm tra phiên còn sống; phiên đã hết thì vô hiệu đăng ký, không gửi. Đăng xuất bằng refresh token (`/auth/mobile/logout`) cũng vô hiệu đăng ký gắn với phiên đó.
  - **AC-11** Khóa tài khoản (đơn, lô) hoặc xóa tài khoản (admin xóa, tự xóa): mọi đăng ký của tài khoản bị vô hiệu trong cùng giao dịch. Việc push đang chờ không được gửi. Mở khóa tài khoản không tự khôi phục đăng ký; app đăng ký lại khi đăng nhập.
  - **AC-12** Nhà cung cấp báo token hỏng: chỉ vô hiệu **đúng phiên bản đăng ký** đã gửi. Nếu phiên bản đã đổi trong lúc chờ (đăng ký lại, đổi chủ), không đụng phiên bản mới. Phân loại theo cặp HTTP + `reason`. Coi là token hỏng: APNs 410 (`Unregistered`, `ExpiredToken`), APNs 400 `BadDeviceToken` khi đã gửi đúng máy chủ theo môi trường đăng ký; FCM `UNREGISTERED`, FCM `INVALID_ARGUMENT` chỉ khi chi tiết lỗi chỉ vào trường token.
  - **AC-13** Lỗi cấu hình, quyền hoặc topic của kênh không xóa đăng ký nào: APNs 403 (`InvalidProviderToken`, `ExpiredProviderToken`, …), APNs 400 `BadTopic` / `DeviceTokenNotForTopic` / `TopicDisallowed`, FCM `SENDER_ID_MISMATCH` hoặc lỗi xác thực service account, lỗi payload. Việc đó thất bại cuối với lý do đã chuẩn hóa, có log cảnh báo theo kênh.

### R-3 Xin quyền thông báo

| Trạng thái | iOS | Android 13+ | Android ≤ 12 |
| --- | --- | --- | --- |
| Chưa từng hỏi trên bản cài | Hiện màn giải thích (AC-14) | Hiện màn giải thích (AC-14) | Không cần hỏi. Đăng ký nếu thông báo của app đang bật |
| Đã cấp | Đăng ký, không hỏi | Đăng ký, không hỏi | Như trên |
| Bấm "Để sau" | Không tự hỏi lại. Bật từ Tài khoản → Thông báo | Như iOS | — |
| Hệ điều hành từ chối, hoặc tắt trong Cài đặt | Không đăng ký. Hủy đăng ký nếu đang có. Dòng "Thông báo" mở Cài đặt của app | Như iOS | Tắt thông báo app: như iOS |

- Acceptance criteria:
  - **AC-14** Chỉ trên iOS và Android 13+, khi quyền thông báo chưa được quyết định và chưa hỏi trên bản cài này: lần đầu, ngay khi app mở xong và học viên đã đăng nhập (vừa đăng nhập, hoặc mở app với phiên có sẵn), sau bước mở khóa sinh trắc nếu có: app hiện màn giải thích "Bật thông báo để biết khi có điểm và tin mới" với hai nút "Bật thông báo" và "Để sau". Bấm "Bật thông báo" thì hiện hộp xin quyền của hệ điều hành. Màn này không chồng lên hộp sinh trắc hoặc màn đổi mật khẩu bắt buộc. Việc "đã hỏi" được nhớ theo bản cài, không theo tài khoản.
  - **AC-15** Mỗi lần app trở lại foreground, app đọc lại trạng thái quyền. Quyền vừa được cấp ngoài app thì đăng ký. Quyền vừa bị tắt thì hủy đăng ký. Không tự hiện lại màn giải thích.
  - **AC-16** Token về trước khi có phiên (mở app chưa đăng nhập): giữ token cục bộ, đăng ký sau khi đăng nhập. Đổi tài khoản: AC-3.

### R-4 Gửi push

Mọi thông báo vừa được ghi (loại hệ thống lẫn thông báo admin) đều sinh việc push cho từng đăng ký còn hiệu lực của người nhận, trong cùng giao dịch ghi thông báo.

- Acceptance criteria:
  - **AC-17** Chỉ thông báo **thực sự được insert** mới sinh việc. Ghi trùng `source_key`: không sinh việc. Giao dịch rollback: không có việc, không có push.
  - **AC-18** Nội dung push của loại hệ thống lấy từ mẫu cố định theo loại và ngôn ngữ (bảng dưới), theo `preferred_locale` của học viên (không có thì `vi`). Không có điểm, chênh lệch điểm, lý do từ chối. Phần dữ liệu ẩn của push chỉ gồm mã thông báo và loại; không có `attemptId`, điểm, email.

    | Loại | Tiêu đề vi | Nội dung vi | Tiêu đề en | Nội dung en |
    | --- | --- | --- | --- | --- |
    | ESSAY_GRADED | Đã có điểm bài tự luận | {tên đề} | Essay scored | {exam name} |
    | ESSAY_REGRADED | Điểm bài tự luận đã được cập nhật | {tên đề} | Essay score updated | {exam name} |
    | APPEAL_APPROVED | Phúc khảo đã có kết quả | {tên đề} | Appeal result ready | {exam name} |
    | APPEAL_REJECTED | Phúc khảo đã có kết quả | {tên đề} | Appeal result ready | {exam name} |

    APPEAL_APPROVED và APPEAL_REJECTED cố ý dùng chung chữ để màn hình khóa không lộ kết quả.
  - **AC-19** Push của thông báo admin: tiêu đề và nội dung đúng như admin nhập (D-9). Form soạn ghi rõ "Nội dung này hiện trên màn hình khóa điện thoại. Không ghi điểm hay thông tin cá nhân".
  - **AC-20** Một việc gửi tối đa 5 lần **kể cả lần đầu**, trong 1 giờ từ khi tạo việc, giãn cách tăng dần. Có `Retry-After` thì không gửi lại sớm hơn. Hết lần hoặc hết giờ thì việc thất bại cuối, ghi log. Chỉ lỗi tạm thời (5xx, 429, timeout, mất kết nối) mới thử lại.
  - **AC-21** Một việc đã được nhà cung cấp chấp nhận thì không gửi lại. Việc của máy khác lỗi không làm gửi lại máy đã thành công. Mọi lần gửi của cùng một thông báo dùng mã thông báo làm định danh hiển thị: iOS `apns-collapse-id`, Android `android.notification.tag` (hoặc cùng định danh khi app tự hiển thị), để mục cùng mã còn đang hiện được thay thế. Không dùng FCM `collapse_key`. Không cam kết thiết bị hiện đúng một lần khi timeout sau lúc nhà cung cấp đã nhận.
  - **AC-22** Học viên không có đăng ký nào: không sinh việc. Thông báo vẫn có ở chuông. Lỗi push không bao giờ làm mất hay rollback thông báo ở chuông.
  - **AC-23** Máy chủ gửi iOS tới máy chủ APNs đúng với môi trường đã đăng ký (`development` → sandbox, `production` → production), topic `vn.unicom.thi360`, không thử chéo môi trường.
  - **AC-24** Thời gian (khi APNs/FCM bình thường, tải ≤ 10.000 người nhận một lần gửi): với mỗi dòng chuông (của cả hai nguồn, hệ thống và admin) có ít nhất một đăng ký còn đủ điều kiện, yêu cầu push đầu tiên được gửi tới nhà cung cấp trong ≤ 60 giây kể từ lúc giao dịch ghi dòng đó commit. Dòng không có đích thì không đo. Spec không cam kết thời điểm máy hiện banner (máy offline, Focus, tắt kênh).

### R-5 Bấm push mở đúng màn

- Acceptance criteria:
  - **AC-25** App chỉ giữ **mã thông báo** đang chờ, không giữ link dựng sẵn. Chỉ xử lý khi đủ điều kiện: phiên hợp lệ, đã mở khóa sinh trắc, đã xong đổi mật khẩu bắt buộc. Khi đó app tải thông báo theo `(mã, người đang đăng nhập)`.
  - **AC-26** Thông báo thuộc người đang đăng nhập: loại hệ thống mở màn kết quả bài đó; thông báo admin mở màn chi tiết (AC-31). Thông báo được đánh dấu đã đọc một lần, số chưa đọc giảm một. Mở lại tin đã đọc không giảm thêm.
  - **AC-27** Không tồn tại, hoặc thuộc người khác (B đang đăng nhập bấm tin cũ của A, hoặc phiên hết rồi đăng nhập tài khoản khác): API trả 404 như nhau. App không điều hướng, không đánh dấu, mở danh sách thông báo kèm câu "Thông báo này không còn khả dụng".
  - **AC-28** Bấm nhiều push trong lúc app đang khóa hoặc đang ở màn đăng nhập: chỉ xử lý push bấm **sau cùng**. Hủy sinh trắc rồi đăng xuất: bỏ mã đang chờ. Lỗi mạng khi tải: báo lỗi có nút thử lại, không điều hướng.
  - **AC-29** App đang foreground khi nhận push: đề nghị hiển thị banner khi hệ điều hành và kênh thông báo cho phép (iOS và Android). Độc lập với banner, số chưa đọc ở chuông tải lại ngay khi nhận tin, không chờ lần poll kế tiếp.

### R-6 Thông báo admin ở chuông và tương thích client cũ

- Acceptance criteria:
  - **AC-30** Client cũ (gọi API không kèm khai báo hỗ trợ loại mới) nhận danh sách, số chưa đọc và kết quả đọc tất cả **chỉ tính 4 loại hệ thống**, đúng hợp đồng hiện tại (`attemptId` luôn có). Client mới (web học viên, app 1.0.1) khai báo hỗ trợ `ANNOUNCEMENT` thì nhận cả năm loại. Plan chọn cơ chế khai báo (tham số hoặc header). Hợp đồng mới mô tả theo loại: loại hệ thống có `attemptId` và `payload` như cũ; `ANNOUNCEMENT` có `title`, `body`, `link` (tùy chọn) và không có `attemptId`.
  - **AC-31** Chuông web và app hiển thị thông báo admin với nhãn nhỏ "Thông báo", tiêu đề, và đoạn đầu nội dung. Bấm mở màn hoặc hộp chi tiết: tiêu đề, nội dung đầy đủ (chữ thuần, giữ xuống dòng, không chạy markup), thời gian. Đánh dấu đã đọc theo AC-26.
  - **AC-32** Thông báo có liên kết sản phẩm thì màn chi tiết có nút "Xem bài thi". Web mở `/exams/{mã đã mã hóa}` cho cả đề lẫn bộ đề (cùng route hiện có). App mở trang đó trên web bằng trình duyệt, URL dựng từ địa chỉ web của môi trường và mã đã mã hóa, không nhận URL tùy ý. Sản phẩm đã ngừng bán thì trang web tự báo như hiện nay. Không mở được trình duyệt thì báo lỗi.
  - **AC-33** API lấy một thông báo theo mã (cho AC-25) có trong cả hợp đồng web lẫn tập mobile.

### R-7 Admin soạn thông báo

Mục mới "Gửi thông báo" trong nhóm Vận hành của admin.

- Acceptance criteria:
  - **AC-34** Form gồm:
    - **Tiêu đề:** bắt buộc, sau khi cắt khoảng trắng hai đầu dài 1–80 ký tự (đếm theo code point Unicode).
    - **Nội dung:** bắt buộc, 1–500 ký tự cùng cách đếm, chữ thuần, giữ xuống dòng.
    - **Liên kết:** không bắt buộc. Một đề hoặc bộ đề đang bán, chọn bằng ô tìm theo tên hoặc mã.
    - **Người nhận:** đúng một trong ba: "Tất cả học viên"; "Học viên đã mua sản phẩm" (một đề hoặc bộ đề, ô tìm); "Chọn tài khoản" (tìm theo tên hoặc email, 1–200 tài khoản học viên, không trùng, hiện tên và email, không hiện id).
    - **Thời điểm:** "Gửi ngay" hoặc "Hẹn giờ" (ngày giờ theo giờ Việt Nam, trong khoảng `(bây giờ, bây giờ + 30 ngày]` theo đồng hồ máy chủ).
  - **AC-35** Trước khi tạo, ConfirmDialog nêu số người nhận dự kiến (tính theo AC-37 tại thời điểm xem) và thời điểm gửi.
  - **AC-36** *(Từ chối)* API áp đúng các quy tắc của form, kể cả khi gọi thẳng. Sai thì 400 kèm `fieldErrors` theo ô, không tạo lần gửi, không sinh việc. Các ca: thiếu hoặc vượt độ dài; chuỗi chỉ có khoảng trắng; giờ hẹn ngoài khoảng; sản phẩm liên kết hoặc sản phẩm lọc không tồn tại hoặc không bán; danh sách chọn rỗng, quá 200, có tài khoản không phải học viên hoặc không hoạt động; gửi kèm nhiều kiểu người nhận.
  - **AC-37** Định nghĩa nhóm người nhận (dùng chung cho ước tính và khi chốt):
    - Mọi nhóm chỉ gồm tài khoản học viên đang hoạt động (không khóa, không xóa), mỗi người một lần.
    - "Tất cả học viên": mọi tài khoản như trên.
    - "Đã mua đề X": có dòng đơn mua trực tiếp đề X, **hoặc** dòng đơn mua một bộ đề chứa X, trong đơn `PAID`/`FULFILLED`, và dòng đó chưa bị hoàn tiền toàn bộ. Quyền từ lớp học không tính. Đã dùng hết lượt vẫn tính.
    - "Đã mua bộ đề Y": có dòng đơn mua bộ Y với cùng điều kiện.
    - "Chọn tài khoản": các tài khoản được chọn mà lúc chốt vẫn hoạt động. Tài khoản đã khóa hoặc xóa bị bỏ qua.
  - **AC-38** Tạo lần gửi có khóa chống lặp do form sinh. Với khóa đã dùng của chính người tạo, máy chủ so yêu cầu (đã chuẩn hóa) với **yêu cầu tạo ban đầu** trước mọi kiểm tra phụ thuộc thời điểm: giống thì trả lại đúng lần gửi đã tạo (kể cả khi đã quá giờ hẹn hoặc lần gửi đã được sửa sau đó), không ghi audit tạo lần hai; khác thì 409. Chỉ khóa mới mới kiểm giờ hẹn và người nhận theo hiện tại.

### R-8 Chạy lần gửi

- Acceptance criteria:
  - **AC-39** Trạng thái lần gửi: `SCHEDULED` → `SENDING` → `SENT`; `SCHEDULED` → `CANCELLED`; `SCHEDULED` → `FAILED` khi giao dịch chốt tập thất bại hẳn (ghi sau rollback, chỉ khi vẫn đúng trạng thái và phiên bản, không ghi đè sửa/hủy vừa thắng); `SENDING` → `FAILED` khi lỗi hẳn sau lúc đã chốt, giữ tập đã chốt và số dòng đã ghi. "Gửi ngay" là `SCHEDULED` với hạn bằng lúc tạo. Lỗi push không làm lần gửi `FAILED`.
  - **AC-40** Khi đến hạn, lần gửi chuyển sang `SENDING` và chốt tập người nhận trong cùng một giao dịch, lưu bền. Sau đó ghi chuông theo lô, mỗi người nhận đúng một thông báo (ràng buộc duy nhất `(lần gửi, học viên)` ở DB). Việc push của mỗi dòng được sinh trong cùng giao dịch với dòng đó.
  - **AC-41** Máy chủ dừng hoặc khởi động lại giữa chừng, hoặc chạy nhiều bản: tiếp tục đúng tập đã chốt, không tính lại, không ai nhận hai lần, không ai bị bỏ sót. Lần gửi về `SENT` khi mọi người trong tập đã có thông báo.
  - **AC-42** Sửa toàn bộ nội dung, người nhận, giờ hẹn hoặc hủy chỉ áp dụng khi lần gửi đang `SCHEDULED`, kèm phiên bản đang xem. Tranh chấp với việc chạy: chỉ một bên thắng. Sửa hoặc hủy thắng thì không có dòng hay việc nào. Việc chạy thắng thì sửa/hủy nhận 409 "Thông báo đã bắt đầu gửi". Phiên bản cũ thì 409 "Thông báo đã thay đổi, tải lại".
  - **AC-43** Thời gian: lần gửi bắt đầu (chốt tập) không sớm hơn giờ hẹn và không muộn quá 60 giây sau giờ hẹn hoặc sau lúc tạo (gửi ngay). Với 10.000 người nhận, mọi dòng chuông đọc được qua API trong 5 phút kể từ lúc bắt đầu. Trong lúc gửi, API danh sách và chi tiết lần gửi của admin trả lời trong ≤ 1 giây (p95) ở bài đo này.
  - **AC-44** Tập chốt rỗng (ví dụ không còn ai mua): lần gửi về `SENT` với 0 người nhận.

### R-9 Lịch sử gửi

- Acceptance criteria:
  - **AC-45** Danh sách lần gửi sắp theo thời điểm tạo, mới nhất trước, phân trang 20 dòng. Mỗi dòng: tiêu đề, kiểu người nhận, số người nhận (dự kiến nếu chưa chốt, thực tế nếu đã chốt), trạng thái, giờ hẹn hoặc giờ gửi, người tạo (tên). Lọc theo trạng thái. Có trạng thái rỗng, đang tải, lỗi.
  - **AC-46** Trang chi tiết: nội dung, liên kết, kiểu và tham số người nhận (tên sản phẩm; tài khoản đã chọn: tên + email), số người nhận đã chốt, số thông báo đã tạo, và số liệu push theo việc: nhà cung cấp đã nhận, đang chờ, thất bại cuối, số người nhận không có thiết bị. Mã không tồn tại thì trang 404. Việc không còn được phép gửi (đăng ký bị vô hiệu, tài khoản bị khóa, kênh tắt vì thiếu cấu hình) kết thúc ở "thất bại cuối" với lý do đã chuẩn hóa, không tăng số lần thử nếu chưa gọi nhà cung cấp; kênh tắt thì việc chờ tối đa theo hạn 1 giờ của AC-20. Sau hạn: đã nhận + đang chờ + thất bại cuối = tổng việc.
  - **AC-47** Tạo, sửa, hủy lần gửi ghi audit trong cùng giao dịch: người làm, thời điểm, trước/sau. Audit không chứa push token.

### R-10 Quyền

- Acceptance criteria:
  - **AC-48** Hai quyền mới: "Xem thông báo đã gửi" (VIEW) và "Gửi thông báo" (MODIFY). MODIFY tự kéo theo VIEW (theo bộ chuẩn hóa hiện có). Cả hai hiện ở trang Vai trò với tên vi/en, mặc định cấp cho `system_admin` và `operations`. Gỡ quyền rồi khởi động lại thì không tự cấp lại.
  - **AC-49** Ma trận:

    | Người dùng | Menu "Gửi thông báo" | Danh sách, chi tiết | Tạo, sửa, hủy; ô tìm tài khoản và sản phẩm; ước tính người nhận |
    | --- | --- | --- | --- |
    | Không quyền | Ẩn; vào URL thì trang 403 | API 403 | API 403 |
    | Chỉ VIEW | Hiện | Được | Ẩn nút; API 403 |
    | MODIFY | Hiện | Được | Được |
    | Super admin | Hiện | Được | Được |

    Ô tìm tài khoản và sản phẩm trong form là API riêng của mục này, chỉ cần MODIFY (không đòi quyền xem người dùng hay xem đề). API trả mã tài khoản ổn định + tên + email cho tài khoản học viên đang hoạt động (form gửi và lưu theo mã tài khoản, giao diện chỉ hiện tên và email; đổi email sau khi chọn không làm đổi người nhận), và tên + mã cho sản phẩm đang bán. Mỗi endpoint admin có `@RequirePermission`.

## 7. Effect on what exists

| What is affected | Where | How it changes | Requirement |
| --- | --- | --- | --- |
| Bảng thông báo học viên | migration Flyway mới trong schema `attempt` | Thêm `ANNOUNCEMENT` vào CHECK. `attempt_id` cho phép NULL. Thêm tham chiếu lần gửi. Ràng buộc: loại hệ thống có attempt, không có lần gửi; ANNOUNCEMENT ngược lại. Duy nhất `(lần gửi, user)` | R-6, R-8 |
| Mô hình thông báo | `StudentNotification`, `NotificationView`, `StudentNotificationView`, enum `StudentNotificationWriter.Kind` | `attemptId` tùy chọn theo loại; thêm `title`/`body`/`link` | R-6 |
| Bộ ghi thông báo | `JdbcStudentNotificationWriter` | Dùng kết quả insert: chỉ khi có dòng mới thì sinh việc push với mã dòng đó | R-4 |
| Đọc và audit đọc | `StudentNotificationQuery`, `StudentNotificationRepository` | Lọc theo khai báo client (AC-30); audit theo mã thông báo, không cần attempt; thêm lấy một thông báo | R-5, R-6 |
| API học viên | `MeNotificationController` | Khai báo hỗ trợ loại mới; `GET /me/notifications/{id}` | R-5, R-6 |
| API thiết bị (mới) | `/api/v1/me/push-devices` | Đăng ký (PUT theo mã bản cài), hủy (DELETE) | R-1, R-2 |
| API admin (mới) | `/api/v1/admin/announcements` | Danh sách, chi tiết, tạo (khóa chống lặp), sửa, hủy (có phiên bản), ước tính người nhận, tìm tài khoản, tìm sản phẩm | R-7…R-10 |
| Truy vấn người nhận | SPI của commerce (người mua đề/bộ) và identity (học viên hoạt động); module thông báo không đọc chéo schema | Thêm SPI mới; tái dùng logic truy vấn người mua đề hiện có | R-7 |
| Hàng đợi việc push và worker | bảng việc mới; worker `@Scheduled` + `SKIP LOCKED` | Trạng thái và số lần thử theo việc; kiểm tra đăng ký + phiên trước mỗi lần gửi | R-4 |
| Worker lần gửi | worker hẹn giờ | Chốt tập, ghi chuông theo lô, tiếp tục sau sự cố | R-8 |
| Kênh APNs, FCM | adapter mới trong `shared` | Gửi, phân loại phản hồi (AC-12/13/20) | R-4 |
| Đăng xuất và refresh mobile | `AuthService.logoutMobile`, luồng refresh (`AuthService`, `SessionStore` khi xoay `sid`) | Đăng xuất: vô hiệu đăng ký gắn phiên. Refresh đổi `sid`: chuyển liên kết sang `sid` mới | R-2 |
| Khóa và xóa tài khoản | `UserAdminService` (khóa đơn/lô, xóa), `AccountSelfDeletionService` | Vô hiệu đăng ký trong cùng giao dịch | R-2 |
| Phân quyền | `Permission` (bit 33, 34), `Permissions`, `PermissionObject`, `PermissionCatalogSync`, `messages*.properties`, `web-admin/src/features/rbac/messages.ts` | Hai quyền mới, mặc định cho 2 vai trò | R-10 |
| Hợp đồng | `packages/api-client/openapi.json` + `schema.d.ts` (sinh lại), `contracts/mobile/openapi-mobile.json` + allowlist `MobileOpenApiExportIT` + mẫu `MobileNotificationFixturesIT` / `contracts/mobile/api/index.json` | Thêm API thiết bị, lấy một thông báo, loại mới. API admin chỉ ở bản web | R-1, R-5, R-6 |
| Chuông web học viên | `features/notifications/*` | Khai báo hỗ trợ; hiển thị và hộp chi tiết cho ANNOUNCEMENT | R-6 |
| Admin web | `lib/navigation.ts`, route guard, mục mới, `messages/{vi,en}.json` | Danh sách, form, chi tiết | R-7…R-10 |
| App Android | Gradle (plugin google-services, firebase-messaging), manifest (`POST_NOTIFICATIONS`, service, kênh thông báo), `feature/notifications` (model 5 loại, màn chi tiết), shell (xử lý bấm push, mã đang chờ), `SessionManager` (hủy trước khi dọn), Tài khoản (dòng Thông báo), màn giải thích | Như R-1…R-6 | R-1…R-6 |
| App iOS | entitlements (`aps-environment` theo cấu hình ký), `Thi360AppDelegate` (token, bấm push), `Features/Notifications` (model 5 loại, màn chi tiết), `InboundLinkRouter`, `SessionStore` (hủy trước khi dọn), Tài khoản, màn giải thích | Như R-1…R-6 | R-1…R-6 |
| Cấu hình máy chủ | `application.yml`, `.env.example` (biến không có giá trị thật), `.env` demo | Biến cho APNs (key id, team id, đường dẫn .p8, topic) và FCM (đường dẫn service account). Thiếu biến thì kênh đó tắt, có cảnh báo, không chặn khởi động | R-4 |
| Build Android | CI Android, máy dev | `google-services.json` lấy từ ngoài repo (secret CI hoặc đường dẫn cục bộ). Thiếu tệp thì build vẫn qua, push tắt | R-1 |
| Bản app 1.0.1 | iOS, Android | Phát hành cùng UNI-3286, UNI-3288 theo D-2/D-6. Điều kiện: full CI xanh và đã merge; build ký có số phiên bản 1.0.1; không phải một phần của plan cook | D-2, D-6 |

## 8. Data and migration

- **Bảng mới:**
  - Đăng ký push: mã bản cài (duy nhất), tài khoản, phiên mobile, nền tảng, token (duy nhất trong các đăng ký còn hiệu lực), môi trường APNs, ngôn ngữ app, phiên bản app, phiên bản đăng ký, hiệu lực, thời điểm tạo và thấy gần nhất.
  - Lần gửi: tiêu đề, nội dung, liên kết, kiểu và tham số người nhận, giờ hẹn, trạng thái, phiên bản, khóa chống lặp (duy nhất theo người tạo), người tạo, thời điểm.
  - Tài khoản được chọn của lần gửi.
  - Tập người nhận đã chốt.
  - Việc push: thông báo, phiên bản đăng ký, trạng thái, số lần thử, lần thử kế tiếp, kết quả cuối (mã lỗi đã chuẩn hóa, không chứa token).
- **Bảng thông báo học viên:** theo mục 7. Dòng hiện có không đổi.
- Chưa có production. Migration làm gọn, không thiết kế chuyển đổi dữ liệu cũ.

## 9. Non-functional requirements

| Kind | Requirement | How it is checked |
| --- | --- | --- |
| Bí mật | Khóa APNs và service account FCM: chỉ máy chủ đọc, từ đường dẫn trong `.env`, tệp quyền 600, không vào repo, image hay app. `google-services.json` (cấu hình client): không vào repo công khai, cấp cho build từ ngoài. Thay khóa bằng cách đổi tệp rồi khởi động lại. | Review + quét repo và gói app; build sạch dev/demo |
| Token | Push token lưu trong bảng đăng ký, không chép vào outbox, audit, log, thông điệp lỗi hay phản hồi API admin. Log dùng mã đăng ký và mã thông báo, không dùng token hay phần của token. | Test log khi nhà cung cấp lỗi (dữ liệu giả) |
| Quyền riêng tư | Push hệ thống theo mẫu AC-18. Push chỉ đi tới đăng ký còn hiệu lực của đúng người nhận. | AC-18, R-2 |
| Hiệu năng | AC-24, AC-43. | IT với dữ liệu sinh + đo |
| Độ tin cậy | AC-21, AC-40–42. | IT dừng giữa chừng, hai worker |
| Ngôn ngữ | Câu chữ mới có vi/en. Push hệ thống theo `preferred_locale`. | Test i18n |
| Trợ năng | Màn giải thích, màn chi tiết thông báo, nút mới: vùng chạm ≥ 44pt/48dp, có nhãn cho trình đọc màn hình. | Test a11y hiện có |

## 10. Decisions

| ID | Decision | Decided by, when | In their words | Supersedes |
| --- | --- | --- | --- | --- |
| D-1 | iOS dùng APNs trực tiếp; Android dùng FCM project `thi360-app` | Người dùng, 2026-12-13 | "apple dùng của apple, còn firebase dùng …/project/thi360-app" | — |
| D-2 | Push đi chung bản 1.0.1, không tách đợt sau | Người dùng, 2026-12-13 | "đưa noti này là cùng 1 đợt luôn chứ. k chia đợt sau" | Đề xuất 1.1.0 |
| D-3 | Mọi thông báo ở chuông đều được đẩy | UNI-3290, 2026-12-13 | Issue: "mọi thông báo ở chuông đều được đẩy" | — |
| D-4 | Có chức năng admin soạn và gửi, có hẹn giờ, liên kết tùy chọn, lịch sử | Người dùng, 2026-12-13 | "Làm luôn, có hẹn giờ" | — |
| D-5 | Khóa APNs riêng "Thi360 APNs", Team Scoped, Sandbox & Production | Claude, 2026-12-13 (người dùng: "thao tác tạo đi") | — | — |
| D-6 | Phát hành store chỉ sau khi CI full xanh và đã merge; build mang số phiên bản 1.0.1 | Người dùng, 2026-12-13 | "phải chờ ci xanh hết… đỡ mất công build 2 lần" | — |
| D-7 | Hỏi quyền thông báo lần đầu ngay sau khi mở app và đăng nhập xong | Người dùng, 2026-12-13 | "hỏi lần đầu ngay lúc mở và đăng nhập xong" | Giả định "hỏi khi vào Bài thi của tôi" |
| D-8 | "Đã mua" chỉ tính mua (tiền hoặc voucher), không tính quyền từ lớp học | Người dùng xác nhận giả định, 2026-12-13 | "ok, 5 giả định push đồng ý hết" | — |
| D-9 | Push không có điểm; tin admin một ngôn ngữ, hiện nguyên văn kể cả trên push | Người dùng xác nhận giả định, 2026-12-13 | như D-8 | — |
| D-10 | Quyền mặc định cho `system_admin` và `operations`; hẹn giờ tối đa 30 ngày | Người dùng xác nhận giả định, 2026-12-13 | như D-8 | — |
| D-11 | Chi tiết "đã mua" (bộ chứa đề tính cho đề; hoàn toàn bộ dòng thì không tính; hết lượt vẫn tính), nội dung push mẫu cố định, gửi tối đa 5 lần kể cả lần đầu trong 1 giờ từ khi tạo việc (AC-20), phạm vi liên kết = đề hoặc bộ đề | Claude, 2026-12-13, sau review vòng 1 | — | — |
| D-12 | Không làm Web Push (thông báo hệ thống qua trình duyệt) | Người dùng, 2026-12-13 | "à thế thì k cần. t tưởng là làm cái real time cho cái quả chuông trên web" | Bản nháp v4–v5 R-11 (bỏ, lưu ở `.thi360-dev/push/reviews/spec-v5-webpush-dropped.md`) |
| D-13 | Chuông giữ chu kỳ poll 60 giây trong đợt này | Người dùng, 2026-12-13 | "thôi chưa cần làm" (đề xuất giãn poll 5 phút) | — |
| D-14 | SSE cho mọi chỗ đang poll (web học viên, web admin, Android, iOS) làm cùng đợt, lỗi thì quay về poll; tách thành UNI-3292 với spec riêng | Người dùng, 2026-12-13 | "ok làm SSE luôn đợt này. nếu SSE lỗi thì fallback polling." — "tất cả những chỗ nào đang dùng polling thì thêm sse vào" — "cả web và app, web admin và học viên" | R-11 bản nháp v4–v6 (chuyển sang spec UNI-3292) |

## 11. Assumptions to confirm

| Assumption | Why it seemed safe | Confirmed |
| --- | --- | --- |
| D-11: "đã mua đề X" gồm cả người mua bộ đề chứa X; dòng đã hoàn toàn bộ thì không tính; đã hết lượt vẫn tính | Admin nhắm "những ai có bài X" | có — người dùng duyệt spec 2026-12-13 |
| AC-18: hai loại phúc khảo dùng chung chữ trên push | Không lộ kết quả ở màn hình khóa | có — người dùng duyệt spec 2026-12-13 |

## 12. Open questions

Hai mục ở §11 được hỏi tại G1. Chúng chỉ chặn AC-37 và AC-18; phần còn lại không bị chặn.

## Review log

| Round | Date | Reviewer / Panel | Blocking | Should fix | Minor | Rejected (with reason) | Report |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 9 | 9 | 2 | S1-04 phần "tin admin chỉ báo có tin mới": giữ nguyên văn theo D-9, thêm cảnh báo trong form (AC-19) | `.thi360-dev/push/reviews/r1-report.md` |
| 2 | 2026-12-13 | omp gptrelay gpt-6.3-astra (delta) | 4 | 6 | 2 | — (tất cả đã sửa ở v3) | `.thi360-dev/push/reviews/r2-report.md` |
| 3 | 2026-12-13 | omp gptrelay gpt-6.3-astra (delta v4: R-11 SSE) | 4 | 7 | 2 | — (tất cả đã sửa ở v5; R5-11 chọn chỉ kênh WEB) | `.thi360-dev/push/reviews/r5-report.md` |
| 4 | 2026-12-13 | omp gptrelay gpt-6.3-astra (delta v5) | 2 | 5 | 1 | — (tất cả đã sửa ở v6) | `.thi360-dev/push/reviews/r6-report.md` |
| 5 | 2026-12-13 | omp gptrelay gpt-6.3-astra (delta v6, xác nhận) | 1 | 4 | 1 | Chuyển nguyên R-11 và R7-01…06 sang spec UNI-3292 | `.thi360-dev/push/reviews/r7-report.md` |
