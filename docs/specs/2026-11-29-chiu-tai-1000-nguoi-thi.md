# Đặc tả: Sẵn sàng cho 1000 người thi cùng lúc (yêu cầu thay đổi của đợt UNI-2820)

> Trạng thái: đã duyệt 2026-11-29 · Bản: 5 (thêm AC-57 theo `P2-D-95`, `UNI-2905`) · Tác giả: Orchestrator (Claude Fable 5.2) · Người rà soát: Claude Opus 5.5 mức xhigh
> Theo dõi: `UNI-2880` (con: `UNI-2881`, `UNI-2882`, `UNI-2883`, `UNI-2884`, `UNI-2885`, `UNI-2887`); chạy trong đợt `UNI-2820`, nhánh tích hợp `integration/app-hoc-vien-cong-thi`. Bản 5 thêm `UNI-2905`.
> Bản 3 sửa theo rà soát vòng 2 và các quyết định D-11, D-12. Bản 2 thay toàn bộ bản 1. Mã tiêu chí (AC) được đánh số lại; bảng đối chiếu ở cuối nhật ký rà soát.

## 1. Tóm tắt

Backend, proxy của web học viên và hai app chịu được một buổi thi 1000 người làm bài cùng lúc (kể cả đề HSA, QDA đầy đủ có phần tự chọn sau khi bắt đầu): đăng nhập dồn trước giờ thi, bắt đầu dồn trong hai phút, mở đề nhiều ảnh và audio, hết giờ đồng loạt. Người thi không phải bấm lại khi hàng chờ sinh đề đầy, ảnh không bị tải lại mỗi lần chuyển câu trên web, và đơn vị vận hành đọc được số đo của các điểm nghẽn trong lúc thi. Mọi con số được chứng minh bằng một kịch bản load test nằm trong repo, đi qua đúng đường mà trình duyệt đi.

## 2. Nguồn và thử nghiệm

| Nguồn | Bản / ngày / lệnh | Kết quả |
| --- | --- | --- |
| Rà soát kiến trúc theo mã | `develop` @ `4f2a30a7`, 2026-11-27 | Mô tả `UNI-2880` đến `UNI-2887`; chưa đo |
| Rà mã ảnh, audio, bắt đầu lượt trên hai app và web | `integration/app-hoc-vien-cong-thi` @ `c73479a2`, 2026-11-29 | Mục 4.5, 4.6 |
| Rà soát độc lập vòng 1 | `.thi360-dev/mobile-port/cr-perf/review-r1.md` (thư mục Run, ngoài repo), 2026-11-29 | Sửa mục 4.1, 4.3, 4.4; thêm 4.8, 4.9 |
| Quyết định của người yêu cầu | 2026-11-29 | D-1 đến D-8 |

Chưa có thử nghiệm đo tải: số đo nền là sản phẩm đầu tiên của R-1.

## 3. Phạm vi

- **Trong phạm vi:** kịch bản load test và báo cáo đo; cấu hình pool kết nối và sức chứa sinh đề; client tự thử lại khi hàng chờ sinh đề đầy (web, Android, iOS); phục vụ tài sản của lượt thi theo luồng, có cache cho ảnh và kiểm quyền rẻ; số đo Prometheus và bảng theo dõi; đóng bài và chấm điểm khi cả phòng hết giờ; kiểm rằng hai app tương thích với cách phục vụ tài sản mới.
- **Ngoài phạm vi:**
  - Cấu hình triển khai thật, sao lưu, dự phòng PostgreSQL và Redis (`UNI-2886`, D-3). Vì vậy "quy ước số bản API, worker, web" của `UNI-2882` chỉ là khuyến nghị trong báo cáo đo, không có tiêu chí.
  - Để nginx phục vụ byte qua `X-Accel-Redirect`; đổi kiến trúc; tài sản của web quản trị.
  - Đổi cách app giữ ảnh và audio, tệp mẫu "phản hồi 206" cho app (D-6: app không gửi `Range`).
  - Cho worker cùng nhận việc sinh đề (ý "xét" của `UNI-2882`): chỉ làm khi số đo của R-3 không đạt bằng cấu hình; khi đó báo người yêu cầu.
  - Giới hạn đăng nhập theo tài khoản hoặc theo danh sách IP của điểm thi (D-11 chỉ nâng mặc định theo IP).
  - Xóa bộ đệm trình duyệt khi đăng xuất bằng `Clear-Site-Data`: D-7 đã chấp nhận rủi ro; ghi thành việc theo dõi sau.
- **Không được đổi:** URL và hợp đồng JSON của API; các kiểm tra quyền hiện có của tài sản; luật hai lần nghe và chống tua của audio; hạn nộp tính ở máy chủ; không migration Flyway; hai app không ghi nội dung đề ra bộ đệm HTTP trên đĩa; `/actuator/health` trên cổng API.

## 4. Hiện trạng

### 4.1 Sinh đề

`GenerationExecutor` (`attempt/application/GenerationExecutor.java:35`) là một pool cố định `thi360.attempt.generation.threads` (mặc định 4), hàng chờ `queue-capacity` (32), `max-queue-wait` 60 giây (`application.yml:197-201`; mặc định và việc thay giá trị không dương bằng mặc định nằm ở `AttemptGenerationProperties.java:14-25`). Hai nơi nộp việc:

- **Bắt đầu lượt** (`AttemptStartService.java:497-505`): quá sức chứa thì lượt chuyển `ABORTED` với `GENERATION_BUSY`. `abortGeneration` trả quyền dùng (`entitlementPort.release`) trong cùng transaction đặt `ABORTED` (`AttemptStartService.java:704-766`); `AttemptGenerationFailureIT` khẳng định trạng thái `RELEASED`. Lần bắt đầu sau tạo lượt mới với mã mới.
- **Sinh phần sau khi thí sinh chọn** (`AttemptChoiceService.java:264-297`): quá sức chứa thì lượt không bị hủy; phần chuyển `GENERATION_FAILED` với lý do `GENERATION_BUSY` và `PartGenerationRetryWorker` (profile worker) tự thử lại sau 30 giây, 2 phút, 5 phút (cố định, không lệch ngẫu nhiên, tối đa 3 lần; hết thì người thi bấm thử lại). Phần chọn sau khi bắt đầu chỉ có ở đề phạm vi `FULL` của HSA và QDA (`AttemptPathResolver.java:356-369`).

Nếu transaction hủy lỗi (lỗi bị bắt, chỉ ghi log), lượt kẹt ở `STARTING` tới khi `AttemptStaleWorker` hủy với `STALE_STARTING` sau 2 phút.

### 4.2 Pool kết nối và luồng

`application.yml` không khai `spring.datasource.hikari.*`: pool 10 kết nối, chờ 30 giây; Tomcat 200 luồng. Một số đường giữ hai kết nối cùng lúc (`REQUIRES_NEW` lồng nhau: hủy vì bận, chấm điểm trong relay outbox; chú thích tại `AttemptStartService.java:388-394`). Compose dev cho Keycloak dùng chung máy PostgreSQL (`max_connections` 100).

### 4.3 Tài sản của lượt thi

- `GET /api/v1/me/attempts/{attemptId}/assets/{assetId}` trả `Cache-Control: private, no-store`, thân là `ByteArrayResource` của cả tệp (`AttemptAssetController.java:73-78`). `QuestionAssetContentAdapter.loadContent` đọc nguyên tệp từ `ObjectStorage.get` thành `byte[]`; `AudioDurationReader` dùng cùng port. `ObjectStorage` chỉ có `put`, `get`, `delete`, `exists`. Tài sản câu hỏi không mã hóa.
- **`Range` đã chạy:** vì thân là `Resource`, Spring MVC tự trả `Accept-Ranges: bytes`, 206 kèm `Content-Range`, 416 kèm `Content-Range: bytes */<độ dài>`, `Range` sai cú pháp trả 416 thân rỗng, `Range` nhiều đoạn trả 206 `multipart/byteranges`; tất cả cắt từ mảng byte trong bộ nhớ. Test hiện có: `AttemptAudioAssetIT.java:276-375`, `AttemptAssetIT.java:462-505`. Việc tự cắt này do Spring MVC làm cho mọi thân kiểu `Resource` có mã 200 khi request có `Range`, tới 100 đoạn mỗi request.
- **Kiểm quyền ảnh, tệp đính kèm:** mỗi request chạy `AttemptAssetService.isAssetAllowed` (`:228-289`): nạp mọi câu của mọi phần `OPEN` hoặc `CLOSED` của lượt, mọi snapshot câu hỏi (qua `NamedParameterJdbcTemplate`), rồi phân tích HTML. Phần chỉ đi `PENDING` → `OPEN` → `CLOSED`; câu của một phần và cờ `in_scope` không đổi sau khi sinh (`AttemptItem.java:126,143`). Hàm `collectStudentVisibleAssets` gom `assetId` vào một tập, không phân loại.
- **Audio:** có dòng `attempt_audio_play` cho cặp (lượt, tài sản) thì kiểm theo lượt nghe (đang phát, còn lease, phần còn mở). Chưa có dòng nào thì request đi qua `isAssetAllowed` và chỉ bị chặn bởi bước kiểm MIME `audio/*`, chạy sau khi đã nạp cả tệp (`AttemptAssetService.java:174-197`).
- `AttemptSolutionAssetController.java:65` phục vụ ảnh lời giải cùng kiểu.
- `S3ObjectStorage.java:56-65` dựng `S3Client` với HTTP client mặc định của SDK (tối đa 50 kết nối, chờ lấy kết nối 10 giây; cần xác nhận lúc làm).
- IT của lượt thi chạy với kho trong bộ nhớ (`application-test.yml:8-9`, `InMemoryObjectStorage`) và MockMvc; chỉ IT ảnh đại diện và import dùng MinIO thật.

### 4.4 Đóng bài và chấm điểm

- Đóng lượt quá hạn có hai nguồn. Phần lớn do request của client: mọi request qua `AttemptGuard` gọi `closeIfOverdue` (`AttemptGuard.java:72-75`), và web gọi lại `state` 500 ms sau khi đồng hồ về 0 (`attempt-player.tsx:985-994`). Phần còn lại do `AttemptDeadlineWorker` quét mỗi 10 giây, tuần tự, 200 lượt mỗi lô, 10 lô mỗi vòng (`:35-37,131`).
- Đóng lượt chỉ ghi sự kiện `attempt.finished` vào outbox (`AttemptLifecycleService.java:765-767`). Chấm điểm chạy sau, trên worker: `OutboxRelay` (`:75-108`, profile worker) lấy tối đa 200 sự kiện mỗi lần quét theo thứ tự tạo (`FOR UPDATE SKIP LOCKED`), xử lý lần lượt từng sự kiện, nghỉ 2 giây giữa hai lần quét; `AttemptFinishedHandler` gọi `AttemptGradingService` (`REQUIRES_NEW`, `:89-94`). Hàng chờ outbox dùng chung với các chủ đề khác.
- Hạn nộp nằm ở `attempt.deadline_at` và, cho từng phần đang mở, ở `attempt_part.deadline_at`; thời điểm có điểm ở `attempt.graded_at`, lỗi chấm ở `grading_error`; thời điểm nhận đáp án ở `attempt_item.answer_received_at`. Hạn chỉ tới client qua phản hồi `state`.
- `ARCHITECTURE.md:215` mô tả sai rằng chấm điểm chạy lúc đóng.

### 4.5 Client khi sinh đề bận

Cả ba client chỉ có nút thử lại do người bấm.

- Web: `apps/web-student/src/features/attempt-prepare/preparing-screen.tsx` hỏi trạng thái 1 giây một lần; sau 90 giây hiện trạng thái "đang bận" và hỏi 5 giây một lần; `ABORTED` thì hiện màn lỗi theo `attempt.abortReasons.*`. Bắt đầu lại tạo mã lượt mới: `prepare-view.tsx:237-275` đặt lượt chờ mới; trong màn làm bài, web chuyển sang `/attempts/{mã mới}` (`attempt-player.tsx:1569-1592`), component mount lại.
- Android: `feature/prepare/waiting/WaitingPoller.kt`, `WaitingRetry.kt`, `PrepareViewModel.retryFromWaiting()`; màn chờ trong màn làm bài là `AttemptWaitingScreen` gọi từ `feature/player/PlayerScreen.kt:421-438` với `onRestarted = onReplaceAttempt`.
- iOS: `Features/Prepare/Waiting/WaitingPoller.swift`, `WaitingRetry.swift`, `PrepareViewModel.swift`; `Features/Player/PlayerView.swift` dùng `AttemptWaitingView`.

### 4.6 Hai app với ảnh và audio

Hai app không dùng bộ đệm HTTP cho tài sản lượt thi (đặc tả cổng thi R-177, A-49).

- Ảnh: tải cả tệp qua client có xác thực, giữ trong bộ đệm bộ nhớ theo lượt (Android `AttemptAssetSource.kt` 16 MB, OkHttp không có bộ đệm đĩa; iOS `AttemptAssetSource.swift` 32 MB, phiên `ephemeral`, `urlCache = nil`). Xóa khi rời màn làm bài, đăng xuất, mở app.
- Audio: tải cả tệp một lần cho mỗi lượt nghe, phát từ bộ nhớ (Android `feature/attachments/gateway/AttemptAudioGateway.kt`, `feature/attachments/playback/InMemoryMediaDataSource.kt`; iOS `AVAudioPlayer(data:)`), không gửi `Range`.

### 4.7 Số đo

Actuator chỉ mở `health,info` trên cổng API (`application.yml:71-82`); `/actuator/health` được gọi bởi `e2e/playwright.config.ts:61`, `SecurityConfig.java:109-110`, `CookieAuthFilter.java:43` và script triển khai demo. `pom.xml` chưa có registry Prometheus. Profile worker đặt `spring.main.web-application-type: none` (`application.yml:265-271`): worker không có máy chủ web.

### 4.8 Đăng nhập

`POST /api/v1/auth/login` và `/auth/mobile/login` giới hạn 20 lần mỗi phút mỗi IP, `exempt-ips` không miễn được (`SecurityProperties.java:18-19`, `RateLimitFilter.java:131-132,164,360-367`). Realm không đặt `accessTokenLifespan`: token sống 5 phút. Compose dev chạy Keycloak bằng `start-dev`.

### 4.9 Đường đi của request

Trình duyệt → nginx → Next.js (`apps/web-student/src/app/api/[...path]/route.ts`, `packages/web-kit/src/proxy.ts`) → API. Proxy truyền thẳng thân phản hồi, chuyển tiếp `Range` và `Cache-Control`, tự làm mới token khi cookie hết hạn, chờ header tối đa 60 giây. App native gọi cùng đường với `Authorization: Bearer`.

## 5. Thuật ngữ

| Thuật ngữ | Nghĩa ở đây |
| --- | --- |
| Buổi thi chuẩn | N = 1000 người; đăng nhập rải đều trong 10 phút trước giờ thi; bắt đầu rải đều trong 120 giây; bài 15 phút, một phần, không phần tự chọn, 40 câu; 20 ảnh PNG/JPEG từ 100 đến 300 KB; 1 audio MP3 3 MB dài 3 phút; client theo nhịp ở R-1 |
| Biến thể hết giờ dồn | Buổi thi chuẩn, nhưng sau khi mọi lượt đã `IN_PROGRESS`, công cụ của môi trường đo dời hạn nộp của cả 1000 lượt (cả hạn của lượt lẫn hạn của các phần đang mở, trong một transaction) vào cùng một khoảng 10 giây bắt đầu ít nhất 60 giây sau lúc dời; mỗi người ảo đọc lại `state` một lần để nhận hạn mới |
| Biến thể chọn phần dồn | 1000 người làm một đề HSA phạm vi `FULL`; phần đầu hết giờ trong cùng một khoảng 120 giây, mọi người chọn phần ngay khi được chọn |
| Môi trường đo | Stack riêng `thi360-perf` trên máy `cty`: nginx, một bản `web-student` chạy bản build thật, hai bản API, một worker, PostgreSQL, Redis, MinIO, Keycloak chạy `start`, Prometheus, Grafana, nguồn số đo của Keycloak, nginx và CPU từng container. Ảnh container dựng riêng cho stack này, không phải cấu hình triển khai. Không phải demo |
| Hạn hiệu lực | Hạn nộp của phần (lượt tính giờ theo phần) hoặc của lượt (lượt dùng chung thời lượng) |
| Phần đang thấy | Phần ở `OPEN` hoặc `CLOSED` của lượt |
| Tập tài sản của phần | Các `assetId` mà `collectStudentVisibleAssets` gom được từ các câu trong phạm vi của một phần; bất biến sau khi phần được sinh |
| Chuỗi tự thử lại | Các lần bắt đầu lại do client tự phát ra kể từ một lần người thi bấm bắt đầu hoặc bấm thử lại, qua mọi mã lượt sinh ra trong chuỗi |

## 6. Yêu cầu

### R-1 Kịch bản load test trong repo

- Nguồn: `UNI-2881`.
- Tiêu chí chấp nhận:
  - **AC-1** Mỗi người ảo đi đủ các bước: đăng nhập trong pha đăng nhập; làm mới token theo hạn thật; `prepare`; `start`; hỏi `state` 1 giây một lần tới `IN_PROGRESS`, có tự thử lại theo R-3; tải đề và mọi ảnh; nhận phiên sửa; heartbeat 30 giây một lần; lưu đáp án và vị trí theo nhịp của `save-queue.ts`, gặp 429 thì chờ theo `Retry-After`; gọi lại `state` 500 ms sau hạn nộp; đọc kết quả.
  - **AC-2** Người ảo mở lượt nghe và tải audio một lần bằng `GET` đầy đủ; một phần số người (tham số) tải theo `Range` như trình duyệt.
  - **AC-3** Mọi request đi qua nginx và proxy `/api/**` của `web-student` bằng cookie như trình duyệt; một phần số người (tham số) dùng `Authorization: Bearer` như app.
  - **AC-4** Tệp tổng kết có: tỉ lệ lỗi theo bước và theo mã trả về (tách 502, 504); số `GENERATION_BUSY` máy chủ trả và số người ảo bỏ cuộc; p50/p95/p99 phía client của từng bước; thời gian từ lần bấm bắt đầu đầu tiên tới `IN_PROGRESS`; RTT và băng thông đo được giữa máy chạy k6 và môi trường đo.
  - **AC-5** Công cụ dựng dữ liệu tạo N tài khoản học viên, quyền dùng (mỗi người 2 lượt) và bài thi mẫu của buổi thi chuẩn qua API quản trị (không ghi thẳng cơ sở dữ liệu), không cần thao tác tay; chạy lại không tạo trùng.
  - **AC-6** *(Từ chối)* Kịch bản và mọi công cụ đi kèm từ chối chạy khi đích là tên miền demo hoặc không nằm trong danh sách cho phép của môi trường đo, và báo lý do trước khi gửi request nào.
  - **AC-7** Sau buổi đo, mỗi người ảo đã vào được bài mất đúng một lượt dùng (đọc số lượt còn lại qua API), kể cả người đã gặp `GENERATION_BUSY`.
  - **AC-8** Báo cáo lần đo nền N = 1000 trên cấu hình hiện tại: cấu hình máy, số bản chạy, p95 đăng nhập và CPU của Keycloak trong pha đăng nhập, CPU của tiến trình `web-student`, mọi sai khác của môi trường đo so với cấu hình mặc định (gồm giới hạn đăng nhập theo IP đã nâng).
  - **AC-9** *(Điều kiện đo)* Mỗi phép đo dùng để kết luận một ngưỡng chạy ít nhất hai lần, lấy trung vị và ghi độ lệch; trong lúc đo, máy chạy k6 và `cty` không chạy việc nặng khác.

### R-2 Pool kết nối và giới hạn đăng nhập

- Nguồn: `UNI-2882`, D-11.
- Tiêu chí chấp nhận:
  - **AC-10** Đặt `THI360_DB_POOL_MAX` và `THI360_DB_POOL_TIMEOUT` thì pool nhận đúng giá trị; không đặt thì dùng mặc định ghi trong `.env.example`.
  - **AC-11** *(Giới hạn)* Hai biến trên nhận giá trị không phải số dương thì ứng dụng dừng khởi động với thông báo nêu tên biến. Các biến sinh đề giữ hành vi hiện có (giá trị không dương được thay bằng mặc định).
  - **AC-12** Tài liệu cấu hình nêu công thức: (số bản API + số bản worker) × pool + pool của Keycloak khi chung máy + dự phòng ≤ `max_connections`; và pool mỗi bản ≥ số luồng sinh đề + 2 × số request đồng thời dự kiến giữ kết nối. Báo cáo đo ghi `hikaricp_connections_pending` ở pha bắt đầu.

  - **AC-55** Giới hạn đăng nhập theo IP có mặc định 100 lần mỗi phút (trước là 20), vẫn đặt được bằng biến hiện có; lần thứ 101 trong một phút từ cùng IP bị từ chối như hiện nay.
  - **AC-57** Nhiều tiến trình backend khởi động cùng lúc trên một cơ sở dữ liệu chưa có đủ mã quyền (cơ sở dữ liệu mới, hoặc bản phát hành thêm mã quyền) đều khởi động thành công; sau đó bảng mã quyền và bảng gán quyền của vai trò giống hệt kết quả khi một tiến trình chạy một mình trên cùng trạng thái đầu. Hiện trạng và nguồn: `UNI-2905`; `PermissionCatalogSync.sync()` (`identity/application/PermissionCatalogSync.java:121-183`) đọc hết mã quyền rồi insert trong một giao dịch không khóa, nên tiến trình đến sau dừng lúc khởi động vì trùng ràng buộc `permission_code_key` (`V202611131500__create_identity_authz_tables.sql`). Phát hiện khi `PERF-1` dựng môi trường đo hai bản API cộng worker; log ở thư mục Run trên `cty`, `reports/PERF-1/logs/tester-r1/step3-api-*-fail.log`. Quyết định `P2-D-95` của người yêu cầu: "đưa 2905 vào đợt này, gắn vào PERF-2". Ảnh hưởng: khởi động của mọi môi trường đi qua một khóa tư vấn ngắn khi đồng bộ mã quyền.

### R-3 Sinh đề không bắt người thi bấm lại

- Nguồn: `UNI-2882`, D-2, D-5.
- Áp dụng: web học viên, app Android, app iOS; màn chờ sau khi bấm bắt đầu và màn chờ trong màn làm bài. Chỉ cho lượt `ABORTED`; phần ở `GENERATION_FAILED` giữ cơ chế thử lại của máy chủ và nút thử lại hiện có.
- Tiêu chí chấp nhận:
  - **AC-13** Khi lượt chuyển `ABORTED` với `abortReason = GENERATION_BUSY`, client tự gọi bắt đầu lại, tối đa 3 lần trong một chuỗi, chờ 2, 4, 8 giây trước mỗi lần (lệch ngẫu nhiên tối đa 20%). Trong lúc đó màn chờ giữ nguyên trạng thái đang hiện, không hiện màn lỗi.
  - **AC-14** Bộ đếm thuộc về chuỗi, không thuộc về lượt: một chuỗi đi qua ba mã lượt khác nhau vẫn dừng ở lần thứ 3, kể cả khi màn hình được dựng lại cho mã lượt mới.
  - **AC-15** Sau lần tự thử lại thứ 3 vẫn `GENERATION_BUSY` thì hiện màn lỗi hiện có; bấm nút thử lại mở một chuỗi mới.
  - **AC-16** *(Từ chối)* Mọi `abortReason` khác (`GENERATION_TIMEOUT`, `GENERATION_FAILED`, `STALE_STARTING`, lỗi audio) không tự thử lại.
  - **AC-17** *(Từ chối)* Lời gọi bắt đầu trong chuỗi trả lỗi (mạng, 4xx, 5xx) thì chuỗi dừng và hiện thông báo lỗi bắt đầu hiện có.
  - **AC-18** Người thi rời luồng bắt đầu hoặc đăng xuất thì chuỗi dừng; không lời gọi bắt đầu nào phát ra sau đó.
  - **AC-19** *(Chỉ app)* App vào nền thì chuỗi dừng; khi quay lại, app không tự chạy tiếp mà hiện màn lỗi hiện có với nút thử lại.
  - **AC-20** Mỗi lần tự thử lại gửi `Idempotency-Key` mới và không dùng lại mã lượt đã hủy.
  - **AC-21** Phía máy chủ, một chuỗi có k lần `GENERATION_BUSY` rồi thành công chỉ trừ một lượt dùng (bằng chứng đã có: `AttemptGenerationFailureIT`; bằng chứng đầu cuối: AC-7).
  - **AC-22** Mặc định mới của số luồng và cỡ hàng chờ sinh đề làm buổi thi chuẩn đạt ngưỡng sinh đề của mục 9.

### R-4 Tài sản đọc theo luồng từ kho

Hành vi `Range` nhìn từ client giữ nguyên, trừ `Range` nhiều đoạn; cái đổi là máy chủ không nạp cả tệp vào bộ nhớ.

- Nguồn: `UNI-2883`.
- Áp dụng: tài sản lượt thi và ảnh lời giải.
- Tiêu chí chấp nhận:
  - **AC-23** `GET` không có `Range` trả 200 đủ thân, `Content-Length` đúng, `Accept-Ranges: bytes`; nội dung khớp từng byte.
  - **AC-24** `Range: bytes=a-b` hợp lệ trả 206 với `Content-Range`, `Content-Length` và đúng đoạn byte; máy chủ chỉ đọc đoạn đó từ kho.
  - **AC-25** *(Giới hạn)* `Range` ngoài độ dài trả 416 với `Content-Range: bytes */<độ dài>`; `Range` sai cú pháp trả 416 thân rỗng (như hiện nay). `Range` nhiều đoạn trả 200 đủ thân: đổi có chủ ý so với 206 `multipart/byteranges` hiện nay, vì không client nào của hệ thống gửi nhiều đoạn và mỗi đoạn sẽ là một lần đọc kho. Một request không bao giờ làm máy chủ đọc từ kho nhiều hơn cỡ tệp.
  - **AC-26** Một tiến trình giới hạn heap 256 MB phục vụ xong 50 request đồng thời cho một tệp 20 MB mà không hết bộ nhớ.
  - **AC-27** Client ngắt kết nối giữa chừng thì luồng đọc từ kho được đóng và kết nối tới kho được trả về pool.
  - **AC-28** Cỡ pool kết nối tới kho và thời gian chờ lấy kết nối đặt được bằng biến môi trường; khi pool cạn, request trả 503 trong thời gian chờ đó, không treo.
  - **AC-29** Một tệp audio 20 MB gửi tới client nhận 200 KB mỗi giây được gửi trọn, không bị cắt giữa chừng.

### R-5 Ảnh và tệp đính kèm được trình duyệt giữ lại trong thời gian làm bài

- Nguồn: `UNI-2883`, D-7.
- Tiêu chí chấp nhận:
  - **AC-30** Ảnh và tệp đính kèm của lượt `IN_PROGRESS` trả `Cache-Control: private, max-age=S`; S là số giây tới hạn hiệu lực sớm nhất trong các phần đang thấy có chứa tài sản, không quá 3600; không có hạn thì S = 3600.
  - **AC-31** Ảnh và tệp đính kèm của lượt đã kết thúc trả `private, max-age=300`.
  - **AC-32** Audio và ảnh lời giải luôn trả `private, no-store`.
  - **AC-33** *(Giới hạn)* Hạn hiệu lực còn dưới 1 giây hoặc đã qua mà request vẫn hợp lệ thì trả `private, no-store`.
  - **AC-34** Phản hồi lỗi (401, 404, 416, 503) của tài sản không mang header cho phép cache.

### R-6 Kiểm quyền tài sản không nạp lại cả đề

- Nguồn: `UNI-2883`.
- Tiêu chí chấp nhận:
  - **AC-35** Từ request thứ hai cho ảnh hoặc tệp đính kèm của cùng một phần, máy chủ không gọi kho câu của lượt và không nạp snapshot câu hỏi. Quyền sở hữu lượt, trạng thái lượt và trạng thái từng phần vẫn đọc từ cơ sở dữ liệu ở mỗi request.
  - **AC-36** Kết quả cho phép hay từ chối giống hiện nay trên mọi ca của bộ test hiện có (lượt của người khác, phần chưa mở, câu ngoài phạm vi, tài sản chỉ có trong lời giải). Trong các test đó chỉ được sửa: (a) assert `Cache-Control` theo R-5; (b) phần dựng dữ liệu của các test đổi `in_scope` sau khi lượt đã phục vụ tài sản (dựng trước request đầu, hoặc dùng lượt mới). Có test khẳng định `in_scope` bất biến sau khi sinh.
  - **AC-37** *(Từ chối)* Tài sản có MIME audio mà không có lượt nghe hợp lệ trả 404, và việc từ chối được quyết định trước khi đọc byte nào từ kho, trên cả đường có bộ đệm lẫn đường cơ sở dữ liệu, kể cả khi audio được nhúng trong HTML đề hay để làm đính kèm. Thứ tự mỗi request: có lượt nghe thì đi nhánh audio như hiện nay; không thì kiểm tập; rồi kiểm MIME; cuối cùng mới mở luồng.
  - **AC-38** Bộ đệm lưu theo từng phần và chỉ được ghi cho phần đang thấy; mỗi request lấy hợp của các tập thuộc đúng các phần đang thấy lúc đó. Phần vừa chuyển `OPEN` thì tài sản của nó được phép ngay ở request kế tiếp; không request nào được phép nhờ tập của phần còn `PENDING`.
  - **AC-39** *(Từ chối)* Đọc hoặc ghi bộ đệm lỗi, dữ liệu hỏng, hoặc quá 200 ms thì máy chủ tính quyền từ cơ sở dữ liệu như hiện nay; không bao giờ cho phép khi không tính được. (Redis hỏng hoàn toàn đã làm hỏng bước xác thực phiên, nằm ngoài tiêu chí này.)
  - **AC-40** Khóa bộ đệm có hạn: hạn của lượt cộng 1 giờ; lượt không có hạn dùng giá trị cấu hình (mặc định 24 giờ).

### R-7 Số đo cho buổi thi

- Nguồn: `UNI-2884`.
- Tiêu chí chấp nhận:
  - **AC-41** Tiến trình API và tiến trình worker xuất số đo dạng Prometheus qua một cổng nghe riêng `THI360_METRICS_PORT`, không qua Spring MVC và không qua actuator. Không đặt biến thì không mở cổng.
  - **AC-42** *(Từ chối)* Cổng số đo chỉ trả lời `GET /metrics` (đúng đường đó); mọi đường khác, kể cả `/api/**`, `/metrics/x`, `/`, trả 404; phương thức khác `GET` trên `/metrics` trả 405.
  - **AC-43** *(Từ chối)* Cổng API không bao giờ trả 200 cho `/actuator/prometheus` (ẩn danh 401, đã đăng nhập kể cả quản trị 404). `/actuator/health` trên cổng API giữ nguyên.
  - **AC-44** Có các nhóm số đo: pool cơ sở dữ liệu (đang dùng, đang chờ, thời gian chờ); pool kết nối tới kho; luồng Tomcat đang bận; Redis (độ trễ lệnh); hàng chờ sinh đề (đang chờ, đang chạy, bị từ chối, thời gian sinh); độ trễ dạng histogram và mã trả về theo endpoint phòng thi (bắt đầu, trạng thái, lưu đáp án, heartbeat, tài sản, nộp bài, đăng nhập) với nhãn đường dẫn dạng mẫu; số lượt đóng theo nguồn (request hay worker) và độ trễ so với hạn; outbox (số sự kiện đang chờ và tuổi của sự kiện cũ nhất theo chủ đề); thời gian chấm một lượt; JVM.
  - **AC-45** Nhãn của số đo không chứa mã người dùng, mã lượt, mã tài sản, địa chỉ IP hay tên máy; nhãn địa chỉ của thư viện (ví dụ Redis) bị lọc bỏ.
  - **AC-46** Repo có tệp bảng Grafana và tệp quy tắc cảnh báo (pool cạn, hàng chờ sinh đề đầy, outbox ứ, tỉ lệ 5xx). Trong lần đo cuối, mọi nhóm của AC-44 hiện số liệu trên bảng, có ảnh chụp kèm báo cáo. Số đo của Keycloak, nginx và CPU từng container trong môi trường đo lấy từ các nguồn của stack đo; Prometheus thấy mọi đích ở trạng thái lên.

### R-8 Hết giờ đồng loạt

- Nguồn: `UNI-2885`.
- Tiêu chí chấp nhận:
  - **AC-47** Trong buổi thi chuẩn và trong biến thể hết giờ dồn, ba truy vấn trên cơ sở dữ liệu của buổi đo đạt: (a) số `attempt_item` có `answer_received_at` sau hạn hiệu lực bằng 0; (b) `max(graded_at − deadline_at)` trên các lượt kết thúc vì hết giờ nằm trong ngưỡng mục 9; (c) số lượt đã kết thúc mà `graded_at` rỗng hoặc có `grading_error` bằng 0.
  - **AC-48** Worker và request của thí sinh cùng đóng một lượt thì lượt được chấm đúng một lần; không lượt nào kẹt ở `IN_PROGRESS` hay ở trạng thái chờ chấm.
  - **AC-49** Trong lúc đóng dồn, độ trễ heartbeat và đọc trạng thái của các lượt chưa hết giờ nằm trong ngưỡng mục 9.
  - **AC-50** *(Điều kiện)* Nếu số đo trên cấu hình của R-2 và R-3 đã đạt AC-47 và AC-49 thì không đổi mã đóng bài, outbox hay chấm điểm; bằng chứng là số đo.
  - **AC-56** Trong biến thể chọn phần dồn, không người ảo nào phải bấm thử lại bằng tay, và 99% người có phần đã chọn ở `OPEN` trong 60 giây kể từ lúc chọn. Nếu số đo trên cấu hình của R-2 và R-3 đã đạt thì không đổi mã; nếu không đạt, các mốc tự thử lại sinh phần của máy chủ được lệch ngẫu nhiên và đo lại.
  - **AC-51** `ARCHITECTURE.md` mô tả đúng luồng đóng lượt → outbox → chấm điểm.

### R-9 Hai app tương thích với cách phục vụ mới

- Nguồn: `UNI-2887`, D-6.
- Tiêu chí chấp nhận:
  - **AC-52** Với phản hồi ảnh mang `Cache-Control: private, max-age=…`, app Android và iOS vẫn không ghi gì vào bộ đệm HTTP trên đĩa và vẫn xóa bộ đệm bộ nhớ khi rời màn làm bài, đăng xuất, mở app.
  - **AC-53** Luồng nghe audio của hai app (tải đủ thân 200, phát từ bộ nhớ, hai lần nghe, chống tua) chạy không đổi với phản hồi của máy chủ mới.
  - **AC-54** OpenAPI của web và của mobile mô tả `Cache-Control`, 206, 416 của endpoint tài sản; phần lệch sau khi sinh lại chỉ nằm ở endpoint đó.

## 7. Ảnh hưởng tới phần đang có

| Phần bị ảnh hưởng | Ở đâu | Đổi thế nào | Yêu cầu |
| --- | --- | --- | --- |
| Tải tài sản lượt thi | `AttemptAssetController`, `AttemptAssetService`, `questionbank/spi/QuestionAssetContentPort`, `questionbank/application/QuestionAssetContentAdapter` | Trả luồng thay cho `byte[]`; header cache theo loại; kiểm MIME audio trước khi đọc | R-4, R-5, R-6 |
| Đọc độ dài audio | `AudioDurationReader` (dùng `loadContent`) | Giữ đường đọc cả tệp hoặc chuyển sang luồng; hành vi không đổi | R-4 |
| Ảnh lời giải | `AttemptSolutionAssetController`, `AttemptSolutionAssetService` | Trả luồng; header giữ nguyên | R-4 |
| Kho lưu trữ | `ObjectStorage`, `S3ObjectStorage`; ba bản giả trong test (`InMemoryObjectStorage`, `QuestionAttachmentAdapterTests`, `QuestionImportCleanupIT`); `EncryptedObjectStorage` bọc một `ObjectStorage` | Thêm đọc theo luồng và theo đoạn bằng phương thức mặc định dựa trên `get`; bản S3 ghi đè; cấu hình pool | R-4 |
| Tài sản web quản trị | `AdminQuestionAssetController` | Không đổi | — |
| Proxy của web | `packages/web-kit/src/proxy.ts` | Không đổi mã; kiểm chuyển tiếp `Range`, `Content-Length`, `Cache-Control` và chịu tải | R-1, R-4, R-5 |
| Trình phát audio web | `packages/ui/src/question/audio-player/audio-player.tsx` | Không đổi mã; kiểm phát và phát tiếp | R-4 |
| Màn chờ web | `attempt-prepare/**`, màn chờ trong `attempt-player/**` | Tự thử lại, bộ đếm theo chuỗi | R-3 |
| Màn chờ Android | `feature/prepare/**`, nơi gọi `AttemptWaitingScreen` trong `feature/player/PlayerScreen.kt`, `shell/routes/AttemptRoutes.kt` | Tự thử lại, bộ đếm theo chuỗi | R-3 |
| Màn chờ iOS | `Features/Prepare/**`, nơi dùng `AttemptWaitingView` trong `Features/Player/PlayerView.swift` | Tự thử lại, bộ đếm theo chuỗi | R-3 |
| Cấu hình | `application.yml`, `.env.example`, `README.md`, `AttemptGenerationProperties` | Biến pool cơ sở dữ liệu, pool kho, mặc định sinh đề, cổng số đo | R-2, R-3, R-4, R-7 |
| Số đo | `pom.xml`, gói số đo mới, `GenerationExecutor`, `AttemptDeadlineWorker`, `AttemptOverdueCloser`, `OutboxRelay`, `AttemptGradingService` (chỉ thêm lời gọi ghi số đo) | Thêm số đo | R-7 |
| Đóng bài, outbox, chấm điểm | `AttemptDeadlineWorker`, `AttemptOverdueCloser`, `OutboxRelay`, `AttemptFinishedHandler`, `AttemptGradingService`, cấu hình `thi360.outbox.*` | Chỉ đổi nếu số đo không đạt | R-8 |
| OpenAPI | `packages/api-client/openapi.json`, `contracts/mobile/openapi-mobile.json` | Thêm mô tả header, 206, 416 | R-9 |
| Đặc tả cổng thi | `docs/specs/2026-11-26-app-hoc-vien-cong-thi.md` R-177, A-49 | Vẫn đúng ở phía app; ghi chú rằng máy chủ không còn trả `no-store` cho ảnh | R-5 |
| Giới hạn đăng nhập | `RateLimitFilter`, biến `THI360_SECURITY_RATELIMIT_LOGINPERIPLIMIT` | Không đổi mã; môi trường đo nâng giới hạn, ghi là sai khác | R-1 |
| Tài liệu kiến trúc | `ARCHITECTURE.md` mục 5.8, 8, dòng 215 | Sửa luồng chấm điểm; thêm phục vụ tài sản, số đo, tự thử lại | R-3 đến R-8 |

## 8. Dữ liệu và migration

Không đổi lược đồ, không migration. Dữ liệu mới chỉ là khóa Redis của tập tài sản theo phần, tự hết hạn (AC-40). Lùi lại: gỡ bản mới là đủ.

## 9. Yêu cầu phi chức năng

Ngưỡng áp cho buổi thi chuẩn trên môi trường đo. Độ trễ lấy từ histogram phía máy chủ (Prometheus) làm số đo chính; số đo phía k6 dùng cho tỉ lệ lỗi và luồng đầu cuối. Mỗi ngưỡng kết luận theo AC-9.

| Loại | Yêu cầu | Cách kiểm |
| --- | --- | --- |
| Sinh đề | Không người ảo nào bỏ cuộc vì `GENERATION_BUSY`; số lượt bị trả `GENERATION_BUSY` không quá 1% số lần bắt đầu (D-12); 99% người sang `IN_PROGRESS` trong 60 giây kể từ lần bấm đầu | Tổng kết k6, `thi360_generation_rejected_total` |
| Lỗi | Tỉ lệ 5xx (gồm 502, 504 của proxy) dưới 0,1%; không lỗi hết thời gian chờ kết nối cơ sở dữ liệu hay kho | Tổng kết k6, log, số đo pool |
| Độ trễ | p95 phía máy chủ: lưu đáp án ≤ 500 ms; heartbeat ≤ 300 ms; tài sản ảnh ≤ 800 ms; đăng nhập ≤ 2 giây trong pha đăng nhập | Prometheus |
| Proxy | Phần chậm thêm do proxy của lưu đáp án, đo trong stack bằng thời gian request của nginx so với thời gian phía API, có p95 ≤ 200 ms | Log nginx, Prometheus |
| Chọn phần | Biến thể chọn phần dồn: không ai phải bấm thử lại; 99% người có phần ở `OPEN` trong 60 giây kể từ lúc chọn | Tổng kết k6, cơ sở dữ liệu của môi trường đo |
| Hết giờ | `max(thời điểm có điểm − hạn nộp)` ≤ 120 giây, cả buổi thi chuẩn lẫn biến thể hết giờ dồn; trong khoảng đó p95 heartbeat của lượt chưa hết giờ ≤ 1 giây | Truy vấn cơ sở dữ liệu của môi trường đo, Prometheus |
| Bảo mật | Mọi kiểm tra quyền của tài sản giữ nguyên; cổng số đo không công bố ra ngoài mạng nội bộ của stack; nhãn số đo không có dữ liệu định danh | AC-36, AC-37, AC-42, AC-45 |
| Bảo mật | Ảnh đề được trình duyệt giữ không lâu hơn hạn hiệu lực và chỉ ở bộ đệm riêng | AC-30, AC-33 |
| Tương thích | Audio phát và phát tiếp từ vị trí đã nghe trên Chrome (CI) và WebKit của Playwright (chạy tại lane, không trong CI); hai app không đổi hành vi lưu trữ | e2e, AC-52, AC-53 |

## 10. Quyết định

| ID | Quyết định | Ai, khi nào | Nguyên văn | Thay thế |
| --- | --- | --- | --- | --- |
| D-1 | Gộp `UNI-2881`–`UNI-2885`, `UNI-2887` vào đợt `UNI-2820` | Người yêu cầu, 2026-11-29 | "hãy điều phối tiếp, đồng thời gộp làm luôn các issue trên trong đợt này" | — |
| D-2 | Hàng chờ sinh đề đầy thì client tự thử lại một số lần | Người yêu cầu, 2026-11-29 | "2882: trong hàng chờ thì client tự thử lại 1 số lần" | Câu hỏi mở của `UNI-2882` |
| D-3 | Không làm cấu hình triển khai thật trong đợt này | Người yêu cầu, 2026-11-29 | "2886: chưa cần" | — |
| D-4 | `UNI-2887` được làm trong đợt này | Người yêu cầu, 2026-11-29 | "2887: gộp cả vào làm" | — |
| D-5 | Tự thử lại 3 lần, chờ 2, 4, 8 giây | Người yêu cầu, 2026-11-29 | "1 được" | — |
| D-6 | Hai app giữ nguyên cách tải ảnh, audio; `UNI-2887` còn tự thử lại và kiểm tương thích | Người yêu cầu, 2026-11-29 | "2 ok" | Mô tả cũ của `UNI-2887` |
| D-7 | Trình duyệt được giữ ảnh đề tới hạn của phần, tối đa 1 giờ | Người yêu cầu, 2026-11-29 | "3 cho client giữ" | — |
| D-8 | Môi trường đo trên `cty`, bài 15 phút, ngưỡng mục 9 | Người yêu cầu, 2026-11-29 | "4 được" | — |
| D-11 | Giới hạn đăng nhập theo IP nâng mặc định từ 20 lên 100 lần mỗi phút | Người yêu cầu, 2026-11-29 | "1 nâng lên 100" | Q-5 |
| D-12 | Ngưỡng sinh đề: không ai bỏ cuộc và không quá 1% lần bắt đầu bị trả `GENERATION_BUSY` | Người yêu cầu, 2026-11-29 | "2 ok" | Tiêu chí "0 lượt `GENERATION_BUSY`" của `UNI-2880`, `UNI-2882`; Q-6 |
| D-13 | Đo cả đỉnh "cả phòng chọn phần cùng lúc" trên đề HSA đầy đủ trong đợt này | Người yêu cầu, 2026-11-29 | "2 có" | Q-7 |
| D-14 | Duyệt đặc tả và kế hoạch (GP-1) | Người yêu cầu, 2026-11-29 | "1 duyệt, 2 có, làm đi" | — |
| D-9 | Số đo xuất qua cổng nghe riêng, không dời actuator sang cổng quản trị và không cho worker chạy máy chủ web | Tác giả (quyết định kỹ thuật), 2026-11-29 | — | AC-30, AC-31 của bản 1 |
| D-10 | `Range` nhiều đoạn trả 200 đủ thân; controller tự xử lý `Range`, thân không phải kiểu `Resource` | Tác giả (quyết định kỹ thuật), 2026-11-29 | — | — |

## 11. Giả định cần xác nhận

| Giả định | Vì sao thấy an toàn | Đã xác nhận |
| --- | --- | --- |
| A-6 Tiêu chí "không có lượt nào bị `GENERATION_BUSY`" được nới theo D-12 | — | Rồi, 2026-11-29 (D-12) |
| A-7 Môi trường đo đặt giới hạn đăng nhập theo IP cao hơn mặc định mới (1000 người trong 10 phút từ một máy là đúng 100 lần mỗi phút, sát ngưỡng) | Chỉ là cấu hình của stack đo, ghi rõ trong báo cáo | Tác giả tự quyết; nêu trong báo cáo đo |

## 12. Câu hỏi mở

| ID | Câu hỏi | Khuyến nghị | Chủ | Chặn |
| --- | --- | --- | --- | --- |
| Q-5 | Điểm thi sau một IP | Đã trả lời: D-11 | Đã trả lời | — |
| Q-6 | Ngưỡng `GENERATION_BUSY` | Đã trả lời: D-12 | Đã trả lời | — |
| Q-7 | Đề phạm vi `FULL` của HSA và QDA có phần tự chọn sau khi bắt đầu; cả phòng chọn phần gần như cùng lúc là một đỉnh sinh đề nữa, cùng cỡ đỉnh bắt đầu, và máy chủ chỉ tự thử lại sau 30 giây, 2 phút, 5 phút. Có cần chứng minh 1000 người chọn phần cùng lúc trong đợt này không? | Đã trả lời: D-13 | Đã trả lời | — |

## Nhật ký rà soát

| Vòng | Ngày | Người rà soát | Chặn | Nên sửa | Nhỏ | Bác (kèm lý do) | Báo cáo |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | 2026-11-29 | Claude Opus 5.5 xhigh | 4 | 22 | 9 | S1-21 (`Clear-Site-Data` khi đăng xuất): không làm trong đợt này, D-7 đã chấp nhận rủi ro, ghi thành việc theo dõi sau. S1-9 phần "chọn phần đồng loạt": đưa ra ngoài phạm vi kèm lý do. Mọi phát hiện khác được nhận | `.thi360-dev/mobile-port/cr-perf/review-r1.md` (thư mục Run, ngoài repo) |

| 2 | 2026-11-29 | Claude Opus 5.5 xhigh (delta) | 0 | 7 | 8 | Không bác phát hiện nào. S2-1 chuyển thành Q-7 cho người yêu cầu | `.thi360-dev/mobile-port/cr-perf/review-r2.md` (thư mục Run, ngoài repo) |

Đối chiếu mã tiêu chí bản 1 → bản 2: AC-1..6 → AC-1..9; AC-7, 8 → AC-10..12; AC-9..14 → AC-13..22; AC-15..19 → AC-23..29; AC-20..24 → AC-30..34; AC-25..29 → AC-35..40; AC-30..34 → AC-41..46; AC-35..38 → AC-47..51; AC-39..41 → AC-52..54.
- Bản 5 (2026-11-29): thêm AC-57 vào R-2 theo quyết định `P2-D-95` của người yêu cầu ("đưa 2905 vào đợt này, gắn vào PERF-2"); rà soát delta ở `.thi360-dev/mobile-port/cr-perf/review-r3.md` (thư mục Run, ngoài repo).
