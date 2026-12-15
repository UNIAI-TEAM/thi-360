# ARCHITECTURE — Thi360

> Cập nhật: 16/12/2026 · Trạng thái: đã cập nhật hết đợt 3 (QA UNI-2744), đợt port cổng thi lên app học viên native (`UNI-2820` / `DOC-1` `UNI-2872`), phần chịu tải 1000 người thi (`UNI-2880` / `PERF-QA` `UNI-2899`), lô 2–4 AI cho học viên (`UNI-3087`), CR-1/CR-2/CR-3 phân tích luyện thi (`UNI-3148`, `UNI-3204`, `UNI-3214`), đợt giỏ hàng (`UNI-3215`: đơn nhiều dòng, hoàn một phần theo đơn vị, sổ tiền phân bổ theo dòng), đợt tự luận (`UNI-3223` / `UNI-3269`: tính năng AI `ESSAY_DRAFT`, bỏ `omitted`, tiêu chí theo tỷ trọng, quyền `GRADING.MANAGE` và vai trò `grader`, phân công/hạn chấm/thống kê/cài đặt, mở chấm lại có duyệt & phúc khảo, thông báo học viên, điểm sơ bộ máy chủ và giao diện học viên trên web `UNI-3263`, Android `UNI-3264`, iOS `UNI-3265`), và đợt tổng hợp 16/12/2026 (`UNI-3290` thông báo đẩy APNs/FCM & gửi thông báo quản trị; `UNI-3292` sự kiện thời gian thực SSE & `Thi360-Principal`; `UNI-3336` phạm vi vận hành nhóm hỗ trợ & lịch ngày nghỉ; `UNI-3337` chuẩn ảnh 20 MiB/50 MP & chỉnh vị trí hiển thị; `UNI-3361` tương thích API mobile & cập nhật app). Mục nào đổi thì sửa file này trong cùng PR.

## 1. Tổng quan

Một backend chia module (modular monolith), chạy hai vai trò từ cùng một codebase, phục vụ ba loại client.

```
 Web học viên (Next.js) ─┐   thi360.vn: landing, storefront, thanh toán, đăng nhập duy nhất, phòng thi & kết quả
 Web admin (Next.js) ────┼─ HTTPS / nginx ─► thi360-api (Spring Boot) ◄──► Keycloak (chỉ lo xác thực)
 App học viên (native) ──┘                        │
                                    ┌─────────────┼─────────────┐
                                PostgreSQL      Redis        MinIO/S3
                              (schema theo    (phiên, cache   (tệp import,
                               module, có      quyền, rate    ảnh/audio câu hỏi,
                               bảng outbox)    limit)         ảnh bìa, avatar)
                                    ▲
                             thi360-worker (cùng code, profile `worker`)
                             outbox relay, gửi thư, cấp tài khoản hàng loạt, nhật ký,
                             dọn tài sản/ảnh bìa/avatar, hết hạn đơn/querydr/đối soát VNPAY,
                             dọn/đóng lượt thi quá hạn & thử lại sinh đề, xử lý tác vụ AI (`AiTaskWorker`)
```

**App học viên** là hai app native riêng cho Android và iOS, chỉ phục vụ cổng thi và chỉ học viên đăng nhập được. Gồm khung điều hướng, xác thực và toàn bộ cổng thi (mục 5.9); đặc tả ở `docs/specs/2026-11-25-app-hoc-vien-khung-xac-thuc.md` (đợt khung) và `docs/specs/2026-11-26-app-hoc-vien-cong-thi.md` (đợt cổng thi), kế hoạch ở `docs/plans/2026-11-25-app-hoc-vien-khung-xac-thuc.md` và `docs/plans/2026-11-26-app-hoc-vien-cong-thi.md`.

**Vì sao gộp thay vì microservice như reap:** các luồng chính cần transaction qua nhiều module (thanh toán → cấp quyền → nhật ký; bắt đầu thi → giữ lượt → tạo snapshot). Trong một cơ sở dữ liệu đó là một transaction. Team nhỏ nên không vận hành Eureka, config server, Kafka. Khi cần chịu tải thì chạy thêm bản API và worker.

## 2. Công nghệ

| Lớp | Lựa chọn | Ghi chú |
|---|---|---|
| Backend | Java 21, Spring Boot 3.5, Spring Modulith, Spring Security, Spring Data JPA, Flyway, MapStruct, springdoc | Giữ Java để port được mã reap |
| Xác thực | Keycloak, realm `thi-360` | Giữ mật khẩu, phiên, bắt đổi mật khẩu; sau này cắm Google. **Không** giữ quyền nghiệp vụ |
| Phân quyền | Bảng `permission`, `role`, `role_permission`, `user_role`, `user_permission` trong schema `identity` | Kiểm tra bằng `@RequirePermission` ở máy chủ |
| Dữ liệu | PostgreSQL 16, Redis 7, MinIO | Mỗi module một schema |
| Bất đồng bộ | Bảng outbox trong PostgreSQL + worker | Chưa dùng Kafka |
| Gửi thư | `spring-boot-starter-mail`, `spring-boot-starter-thymeleaf` | Hàng thư `shared.email_message` + mẫu `vi`/`en` trên scheduler riêng |
| Xử lý ảnh | `net.coobird:thumbnailator`, `com.github.usefulness:webp-imageio` (`0.11.0`) | Đọc thu mẫu (`shared/storage/SubsampledImageDecoder`) trong giới hạn `ImageLimits` (20 MiB / 50 MP), xoay đúng EXIF và xóa metadata; ảnh đại diện (`AvatarImageProcessor`) lưu ảnh gốc PNG + bản 256×256 cắt theo `avatarFocus` ở `THI360_AVATAR_BUCKET`; ảnh bìa (`CoverImages`) thu cạnh dài tối đa 2560 px, lưu PNG (khi có trong suốt) hoặc JPEG 0,85 kèm `coverFocus` |
| File Excel | Apache POI | Cấp tài khoản hàng loạt, nhập/xuất danh mục, nhập câu hỏi |
| Đọc thời lượng audio | javazoom:jlayer (`1.0.1`) + đọc header RIFF WAV tự viết | `AudioDurationReader` (xuất `attempt/spi/AudioDurationPort`) đo thời lượng MP3 (đọc khung MPEG) và WAV trên máy chủ mà không giải mã âm thanh hay tạo tệp tạm, phục vụ giới hạn lượt nghe và thống kê giây âm thanh STT của module `ai` |
| Web | Next.js 16 (App Router), React 19, TypeScript, Tailwind CSS 4, TanStack Query, TanStack Table, react-hook-form + zod, next-intl, lucide-react, dnd-kit, `@tiptap/react` | Hai app riêng: `web-admin` (soạn nội dung/câu hỏi bằng Tiptap + MathLive), `web-student` (trình soạn bài tự luận bằng Tiptap) |
| UI kit | `packages/ui`: thành phần tự viết trên Radix UI + class-variance-authority, token theo `DESIGN.md`; `@thi360/ui/question`, `@thi360/ui/rich-text` (`katex` + `mhchem`) và `components/image-position` (ô tải + trình chỉnh vị trí ảnh nạp động) | Dùng chung giữa `web-admin` và `web-student`, **không dùng MUI** |
| Web kit | `packages/web-kit`: proxy `/api/[...path]`, ký/đọc cookie `thi360_ctx`, làm mới phiên, kiểm tra `callbackUrl`, cookie tùy chọn, `pickName`, và `src/realtime/` (hub SSE dùng `fetch` đọc theo luồng, Web Locks, BroadcastChannel, `DenialStore`) | Chia sẻ hạ tầng Next.js giữa hai web |
| Client API | `packages/api-client` sinh từ OpenAPI | Hai web dùng trực tiếp. App sinh client lúc build từ `contracts/mobile/openapi-mobile.json`, là bản lọc của cùng tài liệu OpenAPI (chỉ các thao tác app gọi, không có thao tác dùng tham số cookie); mã sinh cho app không commit |
| App Android | Kotlin, Jetpack Compose, Material 3; Android 8.0 (API 26) trở lên; client sinh bằng OpenAPI Generator (`kotlin`, `jvm-retrofit2`, `kotlinx_serialization`); bộ vẽ công thức RaTeX, Coil 3, Jsoup, AndroidX Browser | Hai bản `dev` và `demo`; phiên bản thư viện ghim ở `apps/android/gradle/libs.versions.toml` và khóa ở `apps/android/app/gradle.lockfile` |
| App iOS | Swift, SwiftUI; iOS 18 trở lên; dự án tạo bằng XcodeGen; client sinh bằng `swift-openapi-generator`; bộ vẽ công thức SwaTex, SwiftSoup | Hai scheme `Thi360Dev` và `Thi360Demo`; build trên máy macOS; phiên bản thư viện ghim ở `apps/ios/project.yml` và khóa ở `apps/ios/Thi360.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved` |
| Kiểm thử | JUnit 5, Testcontainers (PostgreSQL, Redis, Keycloak, MinIO), GreenMail, Vitest, Playwright (`e2e/`) | |
| Vận hành | Docker Compose (dev), nginx, GitHub Actions, Prometheus + Grafana, Sentry | Số đo Prometheus qua `micrometer-registry-prometheus` trên cổng riêng `THI360_METRICS_PORT` (mục 5.10); bảng Grafana và quy tắc cảnh báo ở `perf/observability/` |

## 3. Cấu trúc thư mục

```
thi-360/
├── PRD.md  ARCHITECTURE.md  DESIGN.md  RULES.md  TASK.md  PROGRESS.md  AGENTS.md
├── backend/
│   ├── pom.xml
│   └── src/
│       ├── main/java/vn/unicom/thi360/
│       │   ├── Thi360Application.java
│       │   ├── shared/        lỗi chuẩn, phân trang, idempotency, bảo mật dùng chung (`PrincipalTag`), outbox, `appversion/`, `appearance/`, `mail/`, `storage/` (`SubsampledImageDecoder`, `CoverImages`, `ImageLimits`), testapi/ (chỉ profile e2e)
│       │   ├── identity/      tài khoản, đăng ký/xác minh email, quên/đặt lại mật khẩu, ảnh đại diện, thiết bị push (`push/`), nhóm hỗ trợ (`supportgroup/`), phiên, đếm build app (`AppBuildCounter`), quyền, vai trò, cấp hàng loạt
│       │   ├── catalog/       danh mục dùng chung, tổ hợp, cấu trúc kiến thức
│       │   ├── classroom/     lớp học, thành viên và lịch sử lớp
│       │   ├── audit/         nhật ký thao tác bất biến
│       │   ├── questionbank/  ngân hàng câu hỏi 8 dạng, phiên bản, tài sản (ảnh/audio/tệp), nhập Excel
│       │   ├── exam/          10 kỳ thi, luật cấu trúc theo kỳ, mẫu, bài thi, kiểm tra sâu, phiên bản công bố, thông tin bán/ảnh bìa, bộ giải sinh đề
│       │   ├── commerce/      bảng chiếu storefront, khuyến mãi/voucher, bộ đề, đơn hàng, thanh toán VNPAY, hoàn tiền, đối soát, quyền dùng
│       │   ├── attempt/       chuẩn bị, bắt đầu, sinh đề nền, phiên làm bài duy nhất, audio giới hạn lượt, lưu câu trả lời, chấm tự động & vận hành chấm tự luận (phân công, hạn, chấm lại có duyệt, phúc khảo, thống kê, thông báo học viên), kết quả/xem lại, phân tích luyện thi và đề xuất bài thi thử
│       │   ├── support/       tiếp nhận phiếu hỗ trợ học viên, bàn xử lý, quy trình/SLA, lịch ngày nghỉ, bằng chứng, phiếu nội bộ lỗi câu hỏi và xem nguồn AI
│       │   ├── reporting/     sổ tiền mặt, sự kiện/fact chỉ số vận hành, snapshot và xuất báo cáo
│       │   ├── notification/  thông báo quản trị (`announcement/`) và hàng việc đẩy APNs/FCM (`push/`)
│       │   ├── realtime/      luồng sự kiện thời gian thực SSE (`/api/v1/me/events`, `/api/v1/admin/events`), Redis pub/sub, giới hạn suất và `realtime/spi/`
│       │   └── ai/            cấu hình nhà cung cấp AI (mã hóa khóa AES-256-GCM), thống kê token/giây âm thanh, lớp tác vụ thuê có token, bản chữ ảnh/audio, giải thích câu, nhận xét phân tích luyện thi và AI chấm nháp tự luận `ESSAY_DRAFT` (module đóng, không có `spi`)
│       ├── main/resources/db/migration/{shared,identity,catalog,classroom,audit,questionbank,exam,commerce,attempt,support,reporting,notification,ai}/
│       └── test/java/...
├── apps/
│   ├── web-admin/             Next.js, trang quản trị
│   ├── web-student/           Next.js, đầy đủ trang công khai, mua bài, làm bài, kết quả, lịch sử, hồ sơ & tài khoản
│   ├── android/               app học viên Android (Kotlin + Compose, API 26+)
│   └── ios/                   app học viên iOS (Swift + SwiftUI, iOS 18+, `project.yml` của XcodeGen)
├── packages/
│   ├── ui/                    token, thành phần giao diện, `@thi360/ui/question`, `@thi360/ui/rich-text`
│   ├── web-kit/               proxy, cookie `thi360_ctx`, làm mới phiên, điều hướng, `pickName` dùng chung cho hai web
│   ├── api-client/            sinh từ OpenAPI, không sửa tay
│   └── config/                eslint, tsconfig, tailwind preset
├── contracts/
│   └── mobile/                hợp đồng dùng chung giữa backend, web và hai app: `auth/`, `api/` (kèm `index.json`), `appearance/` (`tokens-thi360-green.json`, `status-colors.json`), `legal/`, `rich-text/` (kèm `web-renders/`), `baselines/` (các bản mốc & `allow.json`), `tools/` (`compat-mobile.mjs`, `legacy-decode.sh`), `openapi-mobile.json`
├── e2e/                       kiểm thử đầu-cuối Playwright (`@thi360/e2e`)
├── perf/                      đo tải: stack `thi360-perf` (`stack/`), dựng dữ liệu (`seed/`), kịch bản k6 (`k6/`), Prometheus/Grafana/cảnh báo (`observability/`), báo cáo đo (`reports/`); không phải cấu hình triển khai
├── infra/
│   ├── docker-compose.yml     postgres, redis, keycloak, minio, mailpit
│   ├── keycloak/              realm export `thi-360`
│   └── nginx/
├── docs/
│   ├── specs/                 đặc tả theo đợt (kèm `fixtures/formula-catalogue.json`, `fixtures/rich-text-samples.json`)
│   ├── plans/                 kế hoạch, mỗi task là một sub-issue UniAI
│   ├── design/                bản thiết kế theo màn (`app-hoc-vien/`: 110 màn Android và iOS, `thong-bao-day/`, `previews/`, `brand/`)
│   ├── legal/                 văn bản Điều kiện giao dịch chung và Chính sách bảo mật thông tin
│   ├── phat-hanh-app.md       quy trình phát hành app, bản mốc hợp đồng mobile và `legacy-decode.sh`
│   ├── van-hanh-phien-ban-app.md hướng dẫn đặt/bỏ bản tối thiểu và đọc thống kê Redis HLL
│   └── adr/                   quyết định kiến trúc
└── scripts/                   uniai.sh, hook git, `app-build-stats.lua`
```

**Bên trong một module backend**

```
identity/
├── api/            controller + DTO (lớp duy nhất module khác và client nhìn thấy qua HTTP)
├── application/    use case, transaction, kiểm tra quyền
├── domain/         entity, quy tắc nghiệp vụ, sự kiện
├── infrastructure/ repository JPA, client Keycloak, lưu file
└── spi/            interface module khác được phép gọi hoặc cài đặt
```

Module khác chỉ được dùng `spi/` và sự kiện đã công bố. Test `ApplicationModules.verify()` làm hỏng build nếu vi phạm.

## 4. Module và schema

| Module | Schema | Bảng chính | Đợt |
|---|---|---|---|
| `shared` | `shared` | `outbox_event`, `idempotency_key`, `system_setting` (cấu hình giao diện `appearance`, số ngày làm việc hạn chấm mặc định `grading.sla.workingDays`), `email_message` (hàng thư) | 1, 3, tự luận |
| `identity` | `identity` | Tài khoản & phân quyền: `user_account`, `user_identity`, `platform_admin`, `permission` (thêm `GRADING.MANAGE` bit 32, `ANNOUNCEMENT.VIEW` bit 33, `ANNOUNCEMENT.MODIFY` bit 34, `SUPPORT.MANAGE` bit 35, `REPORT.MANAGE` bit 36), `role` (thêm vai trò hệ thống `grader`), `role_permission`, `user_role`, `user_permission`; phạm vi & thiết bị: `support_group` (`V202612150200`), `push_device` (`V202612150120`); cấp hàng loạt: `import_batch`, `import_row`; đăng ký, đặt lại mật khẩu & ảnh đại diện: `email_code`, `password_reset_token`, `user_avatar` (thêm cột ảnh gốc & `avatarFocus` ở `V202612150320`), `avatar_object_cleanup`. Bỏ ủy nhiệm duyệt điểm và xác nhận hoàn tiền thủ công (`V202612150350`). `identity/spi` bổ sung `GraderDirectory`, `GraderCandidate`, `MaskIdentity`, `PushDeviceDirectory`, `SupportGroupDirectory` | 1, 3, tự luận, tổng hợp |
| `catalog` | `catalog` | `catalog_group`, `catalog_item`, `catalog_group_ref`, `catalog_item_ref`, `combination_version`, `combination_subject`, `catalog_import_preview`, `catalog_revision` | 1, 2 |
| `classroom` | `classroom` | `class_room`, `class_member`, `class_member_history` (module và schema tách riêng) | 1 |
| `audit` | `audit` | `audit_event` (chỉ ghi thêm, phân vùng theo quý), `audit_event_archive` (phân vùng theo năm) | 1 |
| `questionbank` | `questionbank` | Câu hỏi và phiên bản: `question`, `question_version`, `question_knowledge`, `question_tag`, `question_source_code_claim`; độ mới nguồn cho kiểm tra bài thi: `question_source_revision`; nơi dùng: `question_usage_ledger`; tài sản (ảnh, audio, tệp đính kèm, kiểm chữ ký tệp, giới hạn kích thước và tần suất): `question_asset`, `question_asset_ref`, `question_asset_pending_delete`; nhập từ Excel: `question_import`, `question_import_upload` | 2 |
| `exam` | `exam` | Bài thi và cấu trúc: `exam_kind_profile` (kèm cột `structure_rules`, mục 5.10; cập nhật ở `V202612150330`), `exam_template` (đã bỏ khái niệm `omitted`, đưa nhóm tự luận của 16 mẫu vào đề ở `V202612130100`), `exam` (xóa mềm `deleted_at`/`deleted_by` cho bài chưa từng công bố, chỉ mục duy nhất `code_normalized WHERE deleted_at IS NULL` để dùng lại mã, `UNI-3122`; thêm cột `ai_essay_draft` bật/tắt AI chấm nháp tự luận ở `V202612130300`), `exam_structure`, `exam_block_ref`; kiểm tra và kiểm tra sâu: `exam_check_run`, `exam_check_job`, `exam_check_unit`; phiên bản công bố: `exam_version` (thêm `cover_focus` ở `V202612150300`); thông tin bán & ảnh bìa: `exam_listing` (`cover_focus`), `exam_cover_asset`. Xuất thêm `exam/spi/ExamAiSettingsPort`; chỉ dùng `questionbank/spi` (`QuestionSourcePort`, `QuestionAttachmentPort`, `HtmlContentSanitizer`; `ExamQuestionUsageProvider` cài `QuestionUsageProvider`) và cổng ngược `exam/spi/ExamDeletionBlocker` (do `attempt` và `commerce` cài đặt để báo điều kiện chặn xóa) | 2, 3, tự luận, tổng hợp |
| `commerce` | `commerce` | Bảng chiếu & bộ đề: `storefront_product` (`cover_focus` ở `V202612150310`), `bundle` (`cover_focus`), `bundle_item`, `bundle_version`; khuyến mãi: `promotion` (có `min_eligible_subtotal_vnd` cho voucher và `per_user_limit` cho AUTO), `promotion_scope_item`, `promotion_audience`, `promotion_redemption` (có `units`), `promotion_change_log`; đơn hàng nhiều dòng, thanh toán, trả lại đơn vị, hoàn tiền & đối soát: `purchase_order` (chỉ giữ tổng, mã, trạng thái), `purchase_order_line`, `purchase_order_unit`, `purchase_order_item` (`order_line_id NOT NULL`), `payment`, `payment_event`, `order_history`, `order_line_return`, `order_line_return_unit`, `unit_refund_allocation`, `verified_refund_claim` (thêm `LINE_RETURN`), `refund_decision` (thêm đóng decision), `refund`, `reconciliation_report`; quyền sử dụng: `entitlement`, `entitlement_grant` (`PURCHASE` bắt buộc `order_line_id`), `entitlement_usage`. Cung cấp `commerce/spi` (`EntitlementPort`, `AttemptStatusProvider`) và feed sổ tiền/truy vết; dùng `exam/spi`, `catalog/spi`, `identity/spi` | 3, giỏ hàng (`UNI-3215`), tổng hợp |
| `attempt` | `attempt` | Lượt thi, phần, câu và nhật ký lượt: `attempt`, `attempt_part`, `attempt_item`, `attempt_event`; audio giới hạn lượt: `audio_asset_duration`, `attempt_audio_play`; vận hành chấm tự luận, phúc khảo & thông báo (`V202612130500`, mở rộng `ANNOUNCEMENT` ở `V202612150100`): `essay_grade` (thêm cột bất biến `round`, `regrade_case_id`, `sla_start_at`, `due_at`, `previous_final_id`, `ai_output_id`, `ai_points`, `matches_ai` được bảo vệ bằng trigger `trg_essay_grade_final_immutable`), `essay_ai_draft`, `essay_assignment`, `regrade_case`, `regrade_case_item`, `student_notification` (`announcement_id`); tái hiện phân tích luyện thi: `analysis_run`. Xuất `attempt/spi` gồm `AudioDurationPort` (MP3/WAV), `ExplanationSourcePort`, `PracticeAnalysisPort`, `EssayDraftSourcePort`, `EssayDraftSink`, `EssayPendingEvent`, `ManualRunGate`, `AnnouncementNotificationSink` (cùng DTO biên `EssayDraftSource`, `DraftResult`, `DraftAutoDecision`, `AnnouncementContent`…); dùng `commerce/spi`, `exam/spi`, `questionbank/spi`, `identity/spi`, `catalog/spi` | 3, AI lô 2–3, tự luận, tổng hợp |
| `support` | `support` | Tiếp nhận & bàn xử lý: `ticket` (học viên kênh `WEB`/`ANDROID`/`IOS` có `owner_id`; phiếu nội bộ kênh `SYSTEM` loại `QUESTION` có `owner_id = NULL`), `message`, `message_file`, `question_conflict`, `question_conflict_report`; luồng, SLA & lịch ngày nghỉ (`V202612150340`): `incident`, `workflow_change`, `channel_receipt`, `incident_membership_head`, `incident_membership_fact`, `refund_clock_evidence`, `ticket_outage_assessment`, `business_calendar_year`, `business_calendar_holiday`; bằng chứng: `evidence`, `evidence_erasure`, `evidence_hold`. Bỏ biến `THI360_OPERATIONS_INTAKE_QUEUEID` và mã nhóm `NH-`. Xuất `support/intake/spi` (`PublishedAiFeedback`, `QuestionConflictIntake`, `AiSourceReader`) | vận hành, AI lô 2, tổng hợp |
| `reporting` | `reporting` | Sổ tiền mặt: `cash_checkpoint`, `cash_order_history`, `cash_order_line`, `cash_movement`, `cash_line_allocation` (phân bổ thu/hoàn/đảo và số lượng theo từng dòng đơn, `ReportDictionary` `COMMERCE` `v9`); chỉ số vận hành: `metric_partition`, `metric_event_fact`, `metric_coverage`, `incident_membership_snapshot`, `incident_membership_snapshot_row`; báo cáo: `applied_snapshot`, `applied_order_line`, `export_job` | vận hành, giỏ hàng (`UNI-3215`) |
| `notification` | `notification` | Thông báo quản trị & hàng việc đẩy (`V202612150110`): `announcement`, `announcement_selected_user`, `announcement_recipient`, `push_job`. Kênh đẩy APNs (iOS) và FCM (Android) trong `PushChannelRegistry`/`PushDispatcher`, thử lại tối đa 5 lần trong 1 giờ; không hỗ trợ Web Push | push (`UNI-3290`) |
| `realtime` | *(không có bảng riêng; dùng Redis pub/sub & khóa suất)* | Luồng SSE `/api/v1/me/events` (`MeEventsController`) và `/api/v1/admin/events` (`AdminEventsController`), giới hạn 10 suất/tài khoản (`SlotStore`), `ping` 25 s, gộp tín hiệu 1 s / 5 s / 15 s (`Coalescer`). Xuất `realtime/spi` (`RealtimePublisher`, `Topic`, `Signal`, `Audience`, `RecipientAccess`, `ResourceAccess`, `StaffPermissionCodes`) | SSE (`UNI-3292`) |
| `ai` | `ai` | Cấu hình & kết nối: `config`, `connection`; vòng đời tác vụ & thuê việc: `task`, `task_wait`, `model_call`; kết quả & lượt mở xem: `output`, `media_text`, `output_view` (mở rộng CHECK `feature`/`usage_feature` thêm `ESSAY_DRAFT` ở `V202612130400`). Module đóng (`@ApplicationModule`, không có `spi`); xem mục 5.11–5.12 | AI lô 2–3, tự luận |

## 5. Luồng dữ liệu

### 5.1 Đăng nhập (web)

```
Trình duyệt ──POST /api/auth/login──► Next.js (route proxy) ──► thi360-api
                                                               │ 1. chuẩn hóa tên đăng nhập, kiểm tra chặn đăng nhập sai (Redis)
                                                               │ 2. đổi tên đăng nhập/mật khẩu lấy token ở Keycloak
                                                               │ 3. đọc identity.user_account: trạng thái, bắt đổi mật khẩu
                                                               │ 4. ghi phiên vào Redis, ghi audit LOGIN
Trình duyệt ◄── cookie HttpOnly (access, refresh) + XSRF + redirectTo ─┘
```

- Trình duyệt không bao giờ giữ token trong JavaScript.
- **Một nơi đăng nhập cho cả hai web** (spec mục 15): biểu mẫu đăng nhập chỉ có ở web học viên (tên miền chính). Cookie đặt cho tên miền cha (`THI360_COOKIE_DOMAIN`, ví dụ `.thi360.vn`) nên web admin (`admin.thi360.vn`) dùng chung phiên.
- Máy chủ trả `redirectTo`: `callbackUrl` nếu hợp lệ (đường dẫn tương đối hoặc tên miền trong danh sách cho phép), nếu không thì theo trường `access` của vai trò: có vai trò `MANAGE` → web admin, còn lại → `/home` của web học viên.
- Web admin không có trang đăng nhập: chưa đăng nhập thì chuyển về trang đăng nhập kèm `callbackUrl`; thiếu quyền thì hiện trang 403.
- Tài khoản `INACTIVE` hoặc đã xóa mềm bị từ chối ở bước 3, kể cả khi Keycloak trả token.
- Ngừng hoạt động tài khoản: vô hiệu ở Keycloak, xóa phiên trong Redis, request kế tiếp của phiên cũ nhận 401.

### 5.2 Kiểm tra quyền cho một request quản trị

```
Request ─► CookieAuthFilter (xác minh JWT bằng khóa công khai Keycloak)
        ─► SessionFilter: một lệnh MGET tới Redis lấy cả phiên lẫn authz:{userId}
              └─ authz:{userId} = { access, dãy bit quyền, ver }   (chưa có thì dựng bằng một câu SQL)
        ─► kiểm tra cổng quản trị: access == MANAGE
        ─► @RequirePermission("USER.MODIFY"): thử một bit trong dãy bit quyền
        ─► use case ─► PostgreSQL + outbox_event (cùng transaction)
```

- JWT chỉ dùng để biết **ai**. Quyền và `access` luôn đọc từ ảnh chụp của ứng dụng, không nằm trong token.
- Mỗi request thông thường: **một lần gọi Redis, không truy vấn cơ sở dữ liệu** cho phần xác thực và phân quyền.
- Khi đổi phân quyền, use case xóa `authz:{userId}` của các user liên quan, nên thay đổi có hiệu lực ở request kế tiếp (spec mục 5.7).
- `PLATFORM_ADMIN` (tài khoản realm `master`) có mọi quyền (dãy bit toàn 1) và không có trong danh sách user.
- Middleware của hai web dùng cookie `thi360_ctx` có chữ ký để điều hướng mà không gọi backend; cookie này không thay cho kiểm tra ở API.

### 5.3 Ghi nhật ký

```
Use case ──(cùng transaction)──► shared.outbox_event
thi360-worker ── đọc outbox (SELECT … FOR UPDATE SKIP LOCKED) ──► audit.audit_event
```

Thao tác nghiệp vụ và sự kiện nhật ký thành công hoặc thất bại cùng nhau. `audit_event` có trigger chặn `UPDATE` và `DELETE`.

**Phân vùng và lưu trữ:** `audit_event` phân vùng theo quý trên `occurred_at`; job tạo sẵn phân vùng quý kế tiếp. Phân vùng cũ hơn ngưỡng (mặc định 8 quý) được job lưu trữ chép sang `audit_event_archive` (phân vùng theo năm), đối chiếu số dòng rồi tách bỏ. Nhật ký lưu vĩnh viễn.

### 5.4 Cấp tài khoản hàng loạt

```
Upload file ─► lưu MinIO ─► import_batch(UPLOADED) ─► kiểm tra từng dòng ─► import_row + lỗi theo dòng
Admin xem trước ─► xác nhận (chỉ khi không còn lỗi dữ liệu) ─► import_batch(CONFIRMED)
Worker ─► tạo từng tài khoản (Keycloak + user_account), ghi kết quả từng dòng ─► file kết quả trên MinIO
```

Mỗi đợt có khóa idempotency; mỗi dòng có trạng thái riêng, nên chạy lại chỉ xử lý dòng chưa xong.

### 5.5 Danh mục cấp dữ liệu cho module khác

```
Module khác / web ─► GET /api/v1/catalog/options?group=SUBJECT ─► chỉ giá trị đang hoạt động của nhóm đang hoạt động (cache Redis)
Module khác ─► cài đặt CatalogUsageProvider ─► catalog hỏi "giá trị này đang được dùng ở đâu" trước khi cho ngừng hoặc xóa
```

### 5.6 Giao diện toàn hệ thống

```
Người có APPEARANCE.MODIFY ─► PUT /api/v1/admin/appearance ─► shared.system_setting('appearance') + audit, xóa cache
Mọi trang (kể cả đăng nhập, web học viên) ─► GET /api/v1/appearance (công khai, cache)
                                          ─► layout phía máy chủ của Next.js chèn biến CSS vào <html> ─► không nháy màu
```

Token trong `packages/ui` đều là biến CSS, nên đổi cấu hình không cần build lại.

App học viên dùng cùng cấu hình này qua một route của web học viên (mục 5.9); công thức suy ra màu chỉ nằm ở `packages/ui`.

### 5.7 Thương mại, VNPAY & Cấp quyền

- **Bảng chiếu storefront & idempotency:** khi bài thi công bố hoặc ngừng bán (`ExamPublished` / `ExamDiscontinued`), `OutboxRelay` đẩy sự kiện tới `StorefrontEventHandler` để cập nhật bảng chiếu `commerce.storefront_product` (đọc từ `PublishedExamPort.findServing` với `projection_hash`, không tin nội dung thô từ payload) và cập nhật trạng thái bộ đề (`UNAVAILABLE` nếu có bài ngừng bán). Các lệnh tạo đơn và tạo hoàn tiền dùng bean `IdempotentCommand` qua bảng `shared.idempotency_key`.
- **Giỏ hàng, báo giá và tạo đơn nhiều dòng (`UNI-3215`):** giỏ lưu ở trình duyệt (`localStorage`, đồng bộ nhiều tab qua Web Locks `thi360-cart:<userId>`); máy chủ không lưu giỏ mà báo giá qua `POST /api/v1/me/cart-quote` (`CartPricingEngine`, `QuoteFingerprint`, `Apportion`). Khi tạo đơn (`POST /api/v1/me/orders` với `lines[]`, `quoteFingerprint`, `expectedAmountDue`, `expectedAccountId`, `Idempotency-Key`), `OrderService.createOrderInTx` khóa theo thứ tự toàn cục: khóa tư vấn học viên (`pg_advisory_xact_lock`) → sản phẩm theo id → đơn chờ `PENDING_PAYMENT` duy nhất của học viên (`uq_purchase_order_pending_user`) → khuyến mãi theo id; báo giá lại dưới khóa (lệch dấu hoặc tổng trả `409 PRICE_CHANGED` kèm `CartQuote`); cùng dấu và còn hạn/dưới 99 lần thì tái dùng đơn chờ, khác thì chuyển đơn cũ sang `REPLACED` và nhả toàn bộ lượt giữ; ghi bất biến `purchase_order`, `purchase_order_line` (1–20 dòng), `purchase_order_unit` (1–10 đơn vị mỗi dòng, kiểm bằng trigger hoãn cuối giao dịch), `purchase_order_item` (`order_line_id NOT NULL`), giữ lượt (`promotion_redemption.units`), và cấp ngay khi tổng 0 đồng. Hoàn một phần trả lại đơn vị theo dòng (`order_line_return` / `order_line_return_unit` / `unit_refund_allocation`) thu hồi lượt rảnh của đúng dòng trước rồi đi qua chuỗi `verified_refund_claim(LINE_RETURN)` → `refund_decision` → `refund`.
- **Hai transaction tách nhau khi thanh toán:**
  - *Transaction 1* (`PaymentOutcomeApplier` trong `VnpayIpnService` hoặc luồng đơn 0 đồng ở `OrderService`): khóa hàng theo thứ tự toàn cục `purchase_order (ORDER BY id ASC) -> payment -> promotion`, áp dụng kết quả thanh toán (chuyển đơn sang `PAID`, xác nhận toàn bộ tập `promotion_redemption` của đơn sang `CONFIRMED`) rồi commit.
  - *Transaction 2* (`FulfillmentService.fulfill` với `PROPAGATION_REQUIRES_NEW`): chạy sau khi transaction 1 commit để khóa các `entitlement` theo `exam_id` tăng dần rồi ghi `entitlement_grant` (`order_line_id` bắt buộc cho `PURCHASE`, duy nhất theo `(order_line_id, exam_id)`) theo thứ tự `(vị trí dòng, exam_id)` để `seq` giữ FIFO ổn định, và chuyển đơn sang `FULFILLED`. Lỗi cấp quyền không làm mất trạng thái `PAID` hay khiến IPN trả lỗi; `FulfillmentRetryWorker` tự thử lại trong cửa sổ 30 phút (đơn vẫn ở `PAID` quá 30 phút được ghi nhận để vận hành rà soát/cấp quyền tay hoặc hoàn tiền).
- **Ma trận đếm BS 14 (khoản được tính):** chỉ mục duy nhất `uq_payment_counted_per_order` bảo đảm mỗi đơn chỉ có tối đa một `payment` `SUCCEEDED` với `is_duplicate = false`. Các ca thu thừa (`AFTER_COUNTED` / `REJECTED_AFTER_RECONCILE`), tiền về muộn trên lần đã `FAILED` (`late_success_review = PENDING`), đơn đã thay thế (`REPLACED`) và giao dịch treo `UNKNOWN` được ghi nhận nguyên trạng để `QueryDrWorker`, `OrderExpiryWorker`, `ReconciliationWorker` và màn quản trị xử lý đối soát/hoàn tiền.

### 5.8 Lượt thi, Sinh đề nền, Audio & Chấm điểm

- **Bắt đầu lượt & sinh đề nền (`AttemptStartService`):** giữ lượt trong Tx1 (`STARTING`, khóa `entitlement`), sinh đề ngoài database transaction qua `GenerationExecutor` (gọi `PaperSolverPort` trong hạn `THI360_EXAM_SOLVER_GENERATE_DEADLINE` và kiểm tra tệp audio), rồi lưu đề + đánh dấu dùng lượt trong Tx2 (`IN_PROGRESS`). Lỗi sinh đề hoặc quá hạn sẽ chuyển `ABORTED` và nhả lượt (`RELEASED`), hoặc được `AttemptStaleWorker` dọn sau `stale-starting-after`. Với phần chọn sau (`AWAITING_CHOICE`), `AttemptChoiceService` sinh bất đồng bộ (`GENERATING` → `OPEN`) và `PartGenerationRetryWorker` tự động thử lại khi kẹt/lỗi.
- **Phiên làm bài duy nhất & điều hướng:** `EditSessionService` (cài đặt `AttemptSessionChecker`) giữ khóa phiên soạn duy nhất (`edit_session_id`), hỗ trợ tiếp quản thiết bị (`claimSession`, trả `409 ATTEMPT_OPEN_ELSEWHERE` cho tab mới chưa tiếp quản và `409 ATTEMPT_SESSION_REVOKED` cho tab/thiết bị cũ bị thu hồi). `AttemptNavigationPolicy` quyết định chế độ điều hướng từ cấu hình `exam.navigation_mode` đã chụp vào `exam_version.config` (`SEQUENTIAL` chia từng phần tuần tự, `FREE` gộp một bài mở toàn bộ phần với đồng hồ chung; bài từ 2 phần trở lên với `timing = PER_PART` luôn giữ `SEQUENTIAL`; phiên bản cũ chưa có `navigationMode` lùi về quy tắc cũ `THPTQG` + `SHARED`/1 phần → `FREE`, kỳ khác → `SEQUENTIAL`). Ở profile `e2e`, `TestClockController` điều khiển `MutableClock` để kiểm thử đóng bài/phần theo hạn nộp.
- **Audio giới hạn lượt:** `AttemptAudioService` khóa dòng `attempt_audio_play` để giới hạn tối đa 2 lần nghe, đo thời lượng MP3 bằng `javazoom:jlayer` lưu ở `audio_asset_duration`, cấp lease (`attempt.audio.lease-duration`) và kiểm chống tua theo `seek-tolerance`.
- **Đóng lượt → outbox → chấm điểm:** lượt đóng khi: thí sinh nộp bài; quản trị đóng lượt lỗi (`AttemptAdminService`, `FAULT_CLOSED`); request bất kỳ của thí sinh đi qua `AttemptOverdueCloser.closeIfOverdue` khi đã quá hạn (web gọi lại `state` 500 ms sau khi đồng hồ về 0); hoặc `AttemptDeadlineWorker` (profile `worker`, quét 10 giây một lần, 200 lượt mỗi lô, tối đa 10 lô mỗi vòng, `FOR UPDATE SKIP LOCKED`). Mọi đường đi qua `AttemptLifecycleService`: trong cùng transaction đóng các phần đang mở, chuyển lượt sang `GRADING`, xác nhận dùng lượt (`entitlementPort.confirmUse`) và ghi một sự kiện `attempt.finished` vào `shared.outbox_event`. **Không chấm điểm lúc đóng.** Trên worker, `OutboxRelay` (`thi360.outbox.poll-delay`, mặc định 2 giây; tối đa 200 sự kiện mỗi lần quét; mỗi sự kiện một transaction `REQUIRES_NEW`, lấy theo thứ tự tạo bằng `FOR UPDATE SKIP LOCKED`, xử lý tuần tự, hàng chờ dùng chung với các chủ đề khác) gọi `AttemptFinishedHandler`, rồi `AttemptGradingService.gradeFinishedAttempt` chấm trong `REQUIRES_NEW` qua `ItemGrader` + `ExactRational` + `ScoreAggregator`. Chấm idempotent: lượt đã `SCORED`/`PENDING_REVIEW` thì bỏ qua, nên hai relay cùng thấy một sự kiện hay worker và request cùng đóng một lượt vẫn chỉ chấm một lần (`AttemptDeadlineRaceIT`). Câu tự động ra `CORRECT`/`PARTIAL`/`WRONG`/`BLANK`, câu Tự luận giữ `PENDING_REVIEW` đưa lượt sang `PENDING_REVIEW` (hoặc `SCORED` nếu không còn câu chờ chấm). Chấm lỗi thì relay thử lại sau 2, 4, 8, 16 giây; lần thứ 5 vẫn lỗi thì lượt sang `GRADING_ERROR`. Thời điểm có điểm ở `attempt.graded_at`. Hàng chờ chấm ẩn danh (`EssayGradingService` + `essay_grade`) giấu danh tính học viên; `AttemptSegmentResultBuilder` và `ScoreAggregator` tính điểm từng phân đoạn cho H-SCA/V-SAT và điểm luyện tập + 2 tiểu mục Tư duy khoa học cho V-ACT. Số đo khi cả phòng hết giờ ở `perf/reports/2026-11-final.md`; chỗ chậm nhất là relay tuần tự.
- **Sức chứa sinh đề và pool cơ sở dữ liệu:** `GenerationExecutor` là pool cố định `thi360.attempt.generation.threads` (mặc định 8), hàng chờ `queue-capacity` (256), `max-queue-wait` 60 giây. Quá sức chứa khi bắt đầu lượt thì lượt `ABORTED` với `GENERATION_BUSY` và nhả lượt dùng; khi sinh phần tự chọn thì phần `GENERATION_FAILED` và `PartGenerationRetryWorker` thử lại sau 30 giây, 2 phút, 5 phút. Pool cơ sở dữ liệu `THI360_DB_POOL_MAX` (20) và `THI360_DB_POOL_TIMEOUT` (30000 ms); công thức chọn cỡ ở `README.md`.
- **Client tự thử lại khi sinh đề bận:** lượt `ABORTED` với `abortReason = GENERATION_BUSY` (chỉ lý do đó) thì client tự gọi bắt đầu lại tối đa 3 lần, chờ 2, 4, 8 giây lệch tối đa 20%, mỗi lần một `Idempotency-Key` mới. Bộ đếm thuộc chuỗi bắt đầu từ lần người thi bấm và đi qua mọi mã lượt mới, nên màn chờ dựng lại cho mã lượt mới không đặt lại bộ đếm; hết 3 lần, lời gọi bắt đầu lỗi, rời luồng hay đăng xuất thì chuỗi dừng và hiện màn lỗi hiện có. Web: `apps/web-student/src/features/attempt-prepare/auto-retry.ts`; Android: `feature/prepare/waiting/AutoRetry.kt`; iOS: `Features/Prepare/Waiting/AutoRetry.swift` (app vào nền thì chuỗi dừng). Máy chủ chỉ trừ một lượt dùng cho cả chuỗi (`AttemptGenerationFailureIT`).
- **Phục vụ tài sản của lượt thi:** `AttemptAssetController` và `AttemptSolutionAssetController` đọc theo luồng từ kho (`ObjectStorage` đọc cả tệp hoặc một đoạn; `S3ObjectStorage` dùng pool `THI360_S3_POOL_MAX`, chờ `THI360_S3_POOL_ACQUIRE_TIMEOUT`, pool cạn thì trả 503), không nạp cả tệp vào bộ nhớ. `Range: bytes=a-b` trả 206 và chỉ đọc đoạn đó; ngoài độ dài hay sai cú pháp trả 416; nhiều đoạn trả 200 đủ thân. Kiểm quyền mỗi request: có lượt nghe audio thì đi nhánh audio; không thì kiểm tập tài sản của các phần đang thấy (`OPEN`/`CLOSED`), lưu ở Redis theo từng phần (`attempt:{attemptId}:part:{partId}:assets`, hết hạn cùng hạn của lượt cộng 1 giờ, 24 giờ khi lượt không có hạn) nên từ request thứ hai không nạp lại câu và snapshot; Redis lỗi, dữ liệu hỏng hay chậm quá 200 ms thì tính từ cơ sở dữ liệu, không bao giờ cho phép khi không tính được. MIME audio không có lượt nghe hợp lệ bị từ chối 404 trước khi đọc byte nào từ kho. Header cache (`AttemptAssetCachePolicy`): ảnh và tệp đính kèm của lượt `IN_PROGRESS` trả `private, max-age=S` (S = số giây tới hạn hiệu lực sớm nhất của các phần đang thấy có chứa tài sản, tối đa 3600; còn dưới 1 giây thì `no-store`), lượt đã kết thúc `private, max-age=300`; audio, ảnh lời giải và mọi phản hồi lỗi `private, no-store`.

### 5.9 App học viên: xác thực, cổng thi, hợp đồng và dữ liệu trên máy

Nguồn: đặc tả đợt khung `docs/specs/2026-11-25-app-hoc-vien-khung-xac-thuc.md` (R-3 đến R-14), đặc tả đợt cổng thi `docs/specs/2026-11-26-app-hoc-vien-cong-thi.md` và kế hoạch `docs/plans/2026-11-26-app-hoc-vien-cong-thi.md` (mục B1.1–B1.15).

```
App ──POST /api/v1/auth/mobile/login──► thi360-api
                                        │ 1. các bước của đăng nhập web (mục 5.1), đổi token ở client Keycloak `thi360-mobile`
                                        │ 2. tài khoản có vai trò `MANAGE` hoặc thuộc realm `master` → 403 `APP_STUDENT_ONLY`
                                        │ 3. ghi phiên vào Redis với kênh `MOBILE`, ghi audit LOGIN
App ◄── thân phản hồi: accessToken, refreshToken, accessExpiresIn, refreshExpiresIn, mustChangePassword ─┘
App ──mọi request sau đó: `Authorization: Bearer <accessToken>`──► thi360-api
```

- **API riêng cho app và tự xóa tài khoản (B1.15):** `POST /api/v1/auth/mobile/login`, `mobile/refresh`, `mobile/logout`, `mobile/register/verify`. Token trả trong thân phản hồi, không đặt cookie. Các endpoint cổng thi và tài khoản (`me`, hồ sơ, tự xóa tài khoản `GET /api/v1/me/account/deletion-check` và `POST /api/v1/me/account/deletion`, danh mục, đơn hàng, quyền sử dụng, chuẩn bị, lượt thi, audio, kết quả, xem lại) dùng chung với web qua `Authorization: Bearer` (miễn XSRF).
- **Kênh đăng nhập & thời hạn phiên:** bản ghi phiên ở Redis có `LoginChannel { WEB, MOBILE }`. Kênh quyết định client Keycloak dùng khi làm mới/đăng xuất, việc kiểm 403 `APP_STUDENT_ONLY` khi làm mới nếu tài khoản vừa được gán vai trò `MANAGE`, và cả đường dẫn trả về VNPAY. Client `thi360-mobile` dùng offline token (hết sau 7 ngày không dùng, tối đa 30 ngày; hạn 30 ngày ở Redis là lớp chặn thứ hai) và tính chung trong giới hạn 5 phiên của tài khoản. `mobile/login`, đăng ký và gửi lại mã đọc `Accept-Language` (`vi`/`en`) khi không có cookie `thi360_locale`.
- **Hợp đồng API mobile và bộ tệp mẫu (B1.1):** client của hai app được sinh lúc build từ `contracts/mobile/openapi-mobile.json` (bản lọc các thao tác app gọi, 73 đường dẫn / 83 thao tác sau đợt tổng hợp 16/12/2026 bổ sung push, SSE học viên, chỉnh ảnh đại diện và chính sách phiên bản app; không commit mã sinh ra; backend xuất và so bằng `backend/src/test/java/vn/unicom/thi360/MobileOpenApiExportIT.java` và kiểm tương thích với bản mốc qua `contracts/mobile/tools/compat-mobile.mjs` và `contracts/mobile/tools/legacy-decode.sh`). Mọi phản hồi thành công và mã lỗi có tệp mẫu JSON trong `contracts/mobile/api/` được lập chỉ mục tại `contracts/mobile/api/index.json`; hai app dùng trực tiếp các tệp mẫu này cho máy chủ giả và kiểm giải mã qua `ContractFixturesTest` (Android) và `ContractFixturesTests` (iOS). Giao diện app Android (`UNI-3264`) và iOS (`UNI-3265`) cho điểm sơ bộ AI, chuông thông báo, phúc khảo và nhịp hỏi lại kết quả tự luận đã có trong mã.
- **Phiên bản app và chịu dữ liệu lạ (`UNI-3361`):** mọi request app tới `/api/v1` gắn 3 header `Thi360-Platform`, `Thi360-App-Build`, `Thi360-App-Version` (`AppBuildHeaderParser`); máy chủ đếm học viên phân biệt theo ngày giờ Việt Nam trong Redis HyperLogLog (`AppBuildCounter`, khóa `thi360:app-build:*`, hết hạn 90 ngày, đọc bằng `scripts/app-build-stats.lua`) và phục vụ `GET /api/v1/public/app-versions/{platform}` công khai (`Cache-Control: no-store`); app chịu giá trị `enum`/biến thể lạ và chặn gửi ngược giá trị dự phòng lên máy chủ.
- **Liên kết trả về theo kênh của phiên và Trang dự phòng (B1.2):** `vnp_ReturnUrl` gắn với từng lần thanh toán (tạo đơn hoặc thanh toán tiếp) và chọn theo `LoginChannel` của phiên gọi lệnh đó: phiên `MOBILE` nhận `{web-url}/checkout/result/app`, phiên `WEB` giữ `{web-url}/checkout/result`. Web học viên phục vụ Trang dự phòng `apps/web-student/src/app/checkout/result/app/page.tsx` (xác minh giao dịch không cần đăng nhập và hướng dẫn quay lại app) và khai hai đường dẫn `/reset-password`, `/checkout/result/app` trong `apps/web-student/src/features/mobile/deep-links.ts` (`apps/web-student/src/app/.well-known/assetlinks.json/route.ts` và `apps/web-student/src/app/.well-known/apple-app-site-association/route.ts`, kèm `webcredentials` cho iOS). Android nhận qua App Links (`apps/android/app/src/main/AndroidManifest.xml`), iOS nhận qua phiên trình duyệt hệ thống / Associated Domains (`apps/ios/Thi360/Thi360.entitlements`); không dùng URL scheme riêng.
- **Điều hướng, trạng thái tải, màu và văn bản pháp lý (B1.3, B1.4, B1.5, B1.14):** các tuyến chia theo tệp tuyến từng nhóm (`CatalogRoutes`, `PaymentRoutes`, `MyExamsRoutes`, `AnalysisRoutes`, `PrepareRoutes`, `AttemptRoutes`, `ResultRoutes`, `ProfileRoutes`; tuyến `legal/{id}` khai ở `LegalRoutes` trên Android và `AppRouteView` trên iOS), mở màn khác qua tuyến; mọi màn tải dữ liệu dùng chung `LoadState` và `LoadStateView`. Màu thương hiệu/trung tính (`BrandPalette`) vẫn lấy từ route công khai `GET /mobile/appearance-tokens.json` (`apps/web-student/src/app/mobile/appearance-tokens.json/route.ts`, `ETag`, `304`, lỗi trả `503` thì giữ bảng màu đang dùng, không port `deriveTokens`); 8 màu trạng thái ở hai chế độ khai trong `contracts/mobile/appearance/status-colors.json` và đối chiếu tự động bởi `StatusPaletteTest` (Android) / `StatusPaletteTests` (iOS). Hai văn bản pháp lý dựng từ `docs/legal/` sang `contracts/mobile/legal/` và đóng gói lúc build vào hai app để mở ngoại tuyến qua `LegalDocumentView`.
- **Nội dung đề, bộ vẽ công thức và bộ mẫu đối chiếu (B1.6, B1.7, B1.8, B1.9):** nội dung đề, ngữ liệu, hướng dẫn và lời giải được dựng native qua `RichContentView` (không dùng WebView), tải ảnh và tệp lượt thi qua `AttemptAssetSource` có Bearer. Công thức vẽ bằng **RaTeX** trên Android (`RaTeXFormulaEngine`, phiên bản ghim ở `apps/android/gradle/libs.versions.toml`; test JVM dùng `SourceBoxFormulaEngine` thế chỗ còn phép kiểm vẽ thật chạy trên máy ảo) và **SwaTex** trên iOS (`SwaTexFormulaEngine`, phiên bản ghim ở `apps/ios/project.yml`). Thành phần câu hỏi dùng chung `QuestionView` và `QuestionSetView`, tệp đính kèm và trình phát audio giới hạn lượt không tua dùng `AttachmentsView` cùng `AttemptAudioPlayer` (Android) / `AttemptAudioPlayerView` (iOS), và bộ máy lượt thi dùng `AttemptEngine`. Bộ mẫu đối chiếu đặt tại `contracts/mobile/rich-text/` (`contracts/mobile/rich-text/formulas.json`, `contracts/mobile/rich-text/formula-exemptions.json`, `contracts/mobile/rich-text/web-renders/`, `contracts/mobile/rich-text/attempt-50.json`, `contracts/mobile/rich-text/essays.json`, `contracts/mobile/rich-text/word-count.json`), trong đó tệp công thức dựng từ danh mục `docs/specs/fixtures/formula-catalogue.json` của đặc tả và các mẫu có sẵn trong repo (`docs/specs/fixtures/rich-text-samples.json`, `apps/web-student/src/app/dev/question-kit/question-samples.json`), **không lấy từ cơ sở dữ liệu của bản demo** (D-27); so ảnh công thức thực hiện theo tờ ảnh của từng nhóm (225 nhóm danh mục và 1 tờ mẫu có sẵn cho mỗi nền tảng).
- **Dữ liệu trên máy gắn với tài khoản (B1.4, R-95, R-177):** token chỉ nằm trong kho bảo mật của hệ điều hành (Android: mã hóa bằng khóa trong Keystore; iOS: Keychain chỉ dùng trên máy đó) và mọi màn đọc chung một máy trạng thái phiên (`SignedOut`, `MustChangePassword`, `Active`, `Locked`). Dữ liệu bền vững trên máy (bản nháp câu trả lời, vị trí, `sessionId`, ngữ cảnh bắt đầu lượt, đơn đang chờ kết quả) chỉ ghi qua `AccountScopedStore` khóa theo `accountId` (lấy từ `GET /api/v1/me`) và loại khỏi bản sao lưu; danh sách đã tải chỉ giữ trong bộ nhớ phiên. Khi tài khoản đăng xuất hoặc tự xóa tài khoản, `SessionCleanup` xóa toàn bộ dữ liệu của tài khoản đó, xóa bộ đệm ảnh (`ImageLoader`) và xóa tệp tạm tài nguyên lượt thi (`AttemptAssetSource`); khi khởi động app, `SessionCleanup` dọn nốt dữ liệu của tài khoản đã đăng xuất bị ngắt giữa chừng và xóa toàn bộ tệp tạm tài nguyên lượt thi. Khi đã bật sinh trắc học, app tự khóa sau 5 phút rời app hoặc khi mở nguội.
- **Tài sản lượt thi trên app (R-177, A-49 của đặc tả cổng thi):** từ đợt chịu tải (`UNI-2880`), máy chủ trả `Cache-Control: private, max-age=…` cho ảnh và tệp đính kèm của lượt đang làm (mục 5.8) thay cho `no-store`, để trình duyệt giữ ảnh tới hạn của phần. Hai app không đổi cách giữ: không dùng bộ đệm HTTP trên đĩa cho tài sản lượt thi (Android: client OkHttp không gắn `Cache`; iOS: phiên `ephemeral`, `urlCache = nil`), ảnh giữ trong bộ đệm bộ nhớ theo lượt và bị xóa khi rời màn làm bài, đăng xuất, mở app; audio tải đủ thân 200 một lần mỗi lượt nghe, không gửi `Range`. R-177 và A-49 vẫn đúng ở phía app; chỉ header của máy chủ khác trước (`AttemptAssetSourceCacheHeaderTest`, `AttemptAudioGatewayHeaderTest` trên Android; `AttemptAssetSourceCacheHeaderTests`, `AttemptAudioHeaderTests` trên iOS).
- **AI cho học viên trên app native (giải thích câu, phân tích luyện thi và phản hồi AI — `UNI-3087`, R-12):** hai app dùng chung 6 thao tác AI/phân tích trong `contracts/mobile/openapi-mobile.json` (`GET/POST /api/v1/me/attempts/{attemptId}/ai-explanations`, `POST /api/v1/me/ai-outputs/{outputId}/view`, `GET /api/v1/me/practice-analysis`, `GET/POST /api/v1/me/practice-analysis/commentary`) với `AiBlockStateDto` (`discriminator` theo `kind`, đủ 10 trạng thái R-2) và header `Accept-Language` (`vi`/`en`).
  - *Khối AI dùng chung và giải thích trong xem lại:* Android tại `apps/android/.../feature/ai/` (`AiBlock`, `AiBlockState`, `AiText`, `AiFeedbackLink`, `AiRepository`), slot `LocalQuestionAfterSolution` trong `QuestionFrame.kt`, `ReviewAiController` tại `feature/result/review/` và `res/values{,-en}/strings_ai.xml`; iOS tại `apps/ios/Thi360/Features/AI/` (`AiBlockView`, `AiBlockState`, `AiText`, `AiFeedbackLink`, `AiAPI`), `Features/Result/Review/` và `Resources/AI.xcstrings`. Hiển thị đủ 10 trạng thái R-2 và 6 trạng thái riêng app (*Đang chấm*, *Đang phân tích*, *Chưa đủ dữ liệu*, *Chưa có quyền dùng AI*, *Tính năng AI tạm ngưng*, *Lỗi dịch vụ*); điểm/đáp án/lời giải luôn hiển thị khi AI đang xử lý hoặc lỗi; công thức vẽ bằng RaTeX (Android) / SwaTex (iOS) trên văn bản thuần tắt tự nhận dạng liên kết (`Linkify` / `dataDetectorTypes = []`); chặn race `GET`/`POST`, không tự thử lại 403/409, gọi `POST .../view` một lần khi mở nội dung (`P-10`), và dẫn *Báo nội dung AI chưa đúng* sang `SupportEditor` (loại `AI`, gắn sẵn `outputId`, kênh `ANDROID`/`IOS`).
  - *Tab Phân tích luyện thi và đề xuất bài thi thử:* Android tại `feature/analysis/` (`AnalysisScreen`, `AnalysisViewModel` giữ bộ lọc trong `SavedStateHandle`, biểu đồ Compose `Canvas` ở `AnalysisProgressChart`, `AnalysisTabsBar`, `shell/routes/AnalysisRoutes.kt`, `strings_analysis.xml`) và iOS tại `Features/Analysis/` (`AnalysisScreen`, `AnalysisViewModel`, biểu đồ Swift Charts ở `AnalysisProgressChartView`, `Shell/Routes/AnalysisRoutes.swift`, `Analysis.xcstrings`). Gắn thanh tab trong `HistoryScreen` (không tải phân tích khi chưa mở tab), thêm liên kết phân tích ở `ResultScreen` / `ResultView`, tái sử dụng khối AI dùng chung cho nhận xét theo quy tắc `P-12` (`POST` tối đa 1 lần mỗi `(scope, locale, fingerprint)` khi `Creatable` hoặc `Outdated{refresh: CREATE}`, bảo toàn bản cũ ở `Outdated{NONE}` khi gặp `403`), *Xem câu liên quan* định vị đúng câu qua `ResultRoutes`, và *Làm bài thi thử* mở màn Chuẩn bị theo `entitlementId` (không tạo lượt) hoặc danh mục mở bán `/?kind=<kỳ>`.

### 5.10 Số đo và đo tải

- **Cổng số đo riêng:** API và worker xuất số đo Prometheus qua máy chủ HTTP của JDK trên cổng `THI360_METRICS_PORT` (`shared/metrics/MetricsListener`), ngoài Spring MVC, Spring Security và actuator, vì worker chạy `web-application-type: none`. Không đặt biến thì không mở cổng. Cổng chỉ trả lời `GET /metrics` (đường khác 404, phương thức khác 405); cổng API vẫn chỉ mở `/actuator/health` và `/actuator/info`, `/actuator/prometheus` không bao giờ trả 200.
- **Nhóm số đo:** pool cơ sở dữ liệu (Hikari), pool kết nối tới kho (`thi360_s3_pool_*`), luồng Tomcat, độ trễ lệnh Redis, hàng chờ sinh đề (`thi360_generation_*`), histogram độ trễ và mã trả về theo endpoint phòng thi và đăng nhập (mốc khớp ngưỡng mục 9 của đặc tả chịu tải) với nhãn đường dẫn dạng mẫu, lượt đóng theo nguồn và độ trễ so với hạn (`thi360_attempt_closed_total`, `thi360_attempt_close_lag_seconds`), outbox theo chủ đề (`thi360_outbox_pending`, `thi360_outbox_oldest_age_seconds`), thời gian chấm (`thi360_grading_duration_seconds`), JVM. Nhãn không chứa mã người dùng, mã lượt, mã tài sản; `MeterFilters` bỏ nhãn địa chỉ và tên máy mà thư viện tự gắn (Lettuce, client HTTP).
- **Bảng và cảnh báo:** bảng Grafana `perf/observability/grafana/dashboards/exam.json`, quy tắc cảnh báo `perf/observability/alerts.yml` (pool cạn, hàng chờ sinh đề đầy, outbox ứ, tỉ lệ 5xx).
- **Đo tải:** `perf/` chứa stack đo `thi360-perf` (nginx, `web-student`, hai API, một worker profile `worker`, PostgreSQL, Redis, MinIO, Keycloak `start`, Prometheus, Grafana), công cụ dựng dữ liệu qua API quản trị và ba kịch bản k6 (buổi thi chuẩn, hết giờ dồn, chọn phần dồn). Kịch bản và công cụ từ chối đích ngoài danh sách cho phép, kể cả mọi tên miền demo. Báo cáo: `perf/reports/2026-11-baseline.md`, `2026-11-tuning.md`, `2026-11-deadline.md`, `2026-11-final.md`.

### 5.10 Luật cấu trúc theo kỳ thi (`structure_rules`)

Nguồn: đặc tả `docs/specs/2026-11-30-dang-de-tsa.md` (R-1 đến R-9), migration `exam/V202612020131__tsa_kind_profile.sql`.

```
exam.exam_kind_profile.structure_rules (jsonb, chỉ migration ghi; PUT hồ sơ kỳ không ghi, không xóa)
  ├─► ExamKindOption.structureRules (danh mục tham chiếu, `ContentReferenceService`) ─► web quản trị dựng form và luật tại ô
  ├─► PUT cấu trúc ─► KindSaveGate ─► KindStructureRuleSet (mức SAVE) ─► 422 EXAM_STRUCTURE_INVALID, fieldErrors[] theo mã luật
  ├─► kiểm tra toàn bài ─► ExamCheckRules ─► KindCheckRules (mức CHECK: chặn kiểm tra và công bố, không chặn sinh thử)
  └─► SolverInputBuilder (bộ lọc nguồn, chỉ tiêu "ít nhất N", bảng chuyên đề) và ExamCheckUnitFingerprint (đổi luật thì kết quả kiểm cũ hết hiệu lực)
```

- Kỳ có `structure_rules = null` giữ luật mặc định (tối đa 30 nhóm mỗi phần, mọi dạng câu, không giới hạn riêng); các kỳ `HSA` đến `VSAT` đều ở trường hợp này; hiện chỉ `TSA` có giá trị.
- Trường (`ExamKindStructureRules`): `maxBlocksPerPart`, `topicMatrixMaxRows`, `pointsPerQuestion`, `answerTypes`, `unitShapes` (số phương án, số mệnh đề cho phép theo dạng), `childDifficultyFullCoverage`, `rowDifficultyGateOnSave`, `positionRowSubjects`, `rowPercentSubjects`, `mapidUnresolvedAllowed`, `sections` (theo mã môn: `sets`, `setSize`, `numericAnswerMin`, `lockedCount` theo phạm vi).
- Chấm điểm không đọc `structure_rules`. Chấm trọn câu Đúng/Sai và Ghép đôi của TSA nằm ở `GradingPolicies.forKind` theo mã kỳ chụp ở lượt; giao diện biết cách trình bày qua đối tượng `ScoringPresentation` (`wholeItem`, `matchingLabel = DRAG_DROP`) của phản hồi lượt thi và làm thử, kỳ không có chính sách riêng thì không có đối tượng này.
- Bắt đầu lượt lỗi vì thiếu nguồn: `PaperGenerationException` mang chẩn đoán chỗ thiếu khi bộ sinh khoanh được; `AttemptStartService` ghi vào `attempt_event.data`, phản hồi bắt đầu lượt và trạng thái lượt có `shortage` (`AttemptShortage`: `partName`, `subjectName`, `rowNo`, `position`; không có id câu, nút hay đáp án). Hết hạn sinh đề (`GENERATION_TIMEOUT`) và lỗi hạ tầng không có `shortage`.

### 5.11 Module AI: cấu hình, lớp tác vụ, giải thích câu, chấm nháp tự luận và phiếu nội bộ lỗi câu hỏi

Nguồn: đặc tả `docs/specs/2026-12-09-ai-hoc-vien.md` (R-1 đến R-7, D-13, D-17, D-22, D-23), đặc tả tự luận `docs/specs/2026-12-11-tu-luan.md` (R-1, R-2, R-4), migration `ai/V202612100900__ai_module.sql`, `ai/V202612100910__ai_task_runtime.sql`, `ai/V202612130400__essay_draft_feature.sql`, `support/V202612101100__internal_question_ticket.sql`. Phần phân tích luyện thi (lô 3) xem mục 5.12; vận hành chấm tự luận, thông báo và phúc khảo xem mục 5.13; hợp đồng và giao diện app native (lô 4) xem mục 5.9.

**Ranh giới module và phụ thuộc**
- `ai` là module đóng (`@ApplicationModule` tại `vn.unicom.thi360.ai`), schema riêng `ai` (khai báo trong `spring.flyway.schemas`), gồm 5 gói `api`, `application`, `domain`, `infrastructure`, `provider` và **không có gói `spi`** vì không module nào gọi vào `ai`.
- Phụ thuộc thực tế của `ai`: `attempt.spi` (`ExplanationSourcePort`, `AudioDurationPort`, `PracticeAnalysisPort`, `EssayDraftSourcePort`, `EssayDraftSink`, `EssayPendingEvent`, `ManualRunGate`), `exam.spi` (`ExamAiSettingsPort`), `commerce.spi` (`EntitlementPort`), `questionbank.spi` (`QuestionAssetContentPort`, `QuestionType`), `identity.spi` (`Permissions`, `UserDirectory`, `GraderDirectory`, `MaskIdentity`), `audit.spi` (`AuditRecorder`, `AiTask`, `AiTaskRecorder`), `support.intake.spi` (`PublishedAiFeedback`, `QuestionConflictIntake`, `AiSourceReader`), và `shared` (`api`, `crypto`, `ids`, `outbox`, `security`, `web`).
- Chiều tích hợp với `attempt` cho tính năng chấm nháp tự luận đi một chiều `ai` → `attempt.spi`: `attempt` phát sự kiện outbox chủ đề `attempt.essay.pending` (`EssayPendingEvent`) và cài đặt `EssayDraftSourcePort` (`EssayDraftSourceAdapter`) cùng `EssayDraftSink` (`EssayDraftSinkAdapter`); `ai` đăng ký `EssayPendingHandler` trên `OutboxRelay` để nhận sự kiện, đọc nguồn qua `EssayDraftSourcePort` và ghi kết quả/trạng thái về `attempt.essay_ai_draft` qua `EssayDraftSink`. `attempt`, `exam` và `support` không phụ thuộc ngược vào `ai`.
- Chiều tích hợp với `support` đi qua ba interface do `support.intake.spi` khai báo: `ai.application.support` cài đặt `PublishedAiFeedback` (`AiPublishedFeedbackAdapter`) và `AiSourceReader` (`AiOutputSourceReader`), còn `support.intake` cài đặt `QuestionConflictIntake` (`QuestionConflictService`).

**Cấu hình AI, quyền nền tảng và nhà cung cấp**
- **Quyền `AI_CONFIG.MANAGE`** (`Permissions.AI_CONFIG_MANAGE`, bit 31, cờ `assignable = false` trong `identity.spi.Permission`): tách khỏi danh mục quyền gán được ở màn Phân quyền và API gán quyền; chỉ `PLATFORM_ADMIN` đi qua. Toàn bộ `AdminAiConfigController` (`/api/v1/admin/ai/**`) gắn `@RequirePermission(Permissions.AI_CONFIG_MANAGE)`:
  - `GET /api/v1/admin/ai/config` và `PUT /api/v1/admin/ai/config` (khóa lạc quan theo `version`, lệch trả 409 `VERSION_CONFLICT`; ghi sự kiện audit `AI_CONFIG_UPDATED` qua `AuditRecorder` chỉ chứa `hasKey` và `keyLast4`).
  - `POST /api/v1/admin/ai/config/models` (tải danh sách model theo giá trị form chưa lưu; riêng ElevenLabs trả danh sách gợi ý cố định cộng nhập tay).
  - `POST /api/v1/admin/ai/config/test` (kiểm tra kết nối model chính / ảnh mẫu / âm thanh mẫu theo giá trị form; không đổi cấu hình; ghi thống kê ở `ai.model_call` với `usage_feature = 'CONNECTION_TEST'`).
  - `GET /api/v1/admin/ai/usage?period=TODAY|D30|ALL` (tổng hợp số lời gọi, token vào/ra, số lời gọi không rõ token và giây âm thanh theo `usage_feature` và model trả về, ngày theo múi giờ ứng dụng).
- **Dữ liệu cấu hình và mã hóa khóa:** bảng `ai.config` (một dòng `id = 1`, `enabled`, `version`) và `ai.connection` (`role` ∈ `MAIN | VISION | STT`, `mode` ∈ `OWN | SHARED`, `provider` ∈ `OPENAI | ANTHROPIC | CUSTOM | ELEVENLABS`, `api_style` ∈ `CHAT_COMPLETIONS | RESPONSES`). Ràng buộc ở DB và `AiConfigValidator`: `MAIN` luôn `OWN`; `ELEVENLABS` chỉ ở `STT` + `OWN`; `ANTHROPIC` không ở `STT` (kể cả khi `STT` dùng chung với `MAIN` là `ANTHROPIC` → 400 `AI_STT_PROVIDER_UNSUPPORTED`); `api_style` chỉ có giá trị khi (`MAIN` hoặc `VISION` + `OWN`) và `provider` ∈ `OPENAI | CUSTOM`. Đổi kiểu nhà cung cấp hoặc `baseUrl` bắt buộc nhập lại khóa (thiếu → 400 `AI_KEY_REQUIRED`), không mang khóa cũ sang đích mới. Khóa API mã hóa AES-256-GCM qua `AiSecretCipher` (`shared.crypto.AesGcmText`) dùng khóa gốc từ biến môi trường `THI360_AI_ENC_KEY` (`thi360.ai.enc-key`), lưu ở `ai.connection.key_enc` cùng `key_last4`; kiểu miền `SecretKey` ẩn giá trị trong `toString()` (`"****"`).
- **Gọi nhà cung cấp (`ai.provider`):** `RestClientModelGateway` định tuyến qua `AdapterRegistry` tới `OpenAiChatAdapter` (`/chat/completions`), `OpenAiResponsesAdapter` (`/responses`), `AnthropicAdapter` (Messages), `OpenAiTranscriptionAdapter` (`/audio/transcriptions`), `ElevenLabsTranscriptionAdapter` (`/v1/speech-to-text`). `UsageReader` đọc token theo đúng API thực gọi; thời lượng tệp âm thanh đo trên máy chủ trước khi gửi qua `attempt.spi.AudioDurationPort` (`AudioDurationReader` đọc MP3 và WAV; định dạng khác ghi `audio_seconds = 0`, `audio_duration_unreadable = true`).

**Lớp tác vụ AI, thuê có token và thu hồi**

```
Request học viên ──► AiTaskService (kiểm tra quyền, tạo/đọc ai.task, trả AiBlockState ngay)
                          │ (không gọi model trong HTTP request)
thi360-worker ──► AiTaskWorker.Scheduler (thi360.ai.poll-delay, mặc định PT2S, tối đa 20 tác vụ/nhịp)
                    ├─ sweepStaleModelCalls(): đánh NO_RESPONSE lời gọi treo quá 2 × call-timeout
                    ├─ AiTaskRepository.claimNext(): SELECT … FOR UPDATE SKIP LOCKED
                    │    chọn REQUESTED (không vướng ai.task_wait) hoặc RUNNING quá lease_until
                    │    tăng lease_epoch, đặt lease_until = now() + thi360.ai.lease (30s)
                    ├─ heartbeat định kỳ (thi360.ai.heartbeat-interval, 10s): LeasedTaskWriter.renewLease
                    ├─ thiếu bản chữ media ─► LeasedTaskWriter.parkWaitingForSteps()
                    │    tạo bước IMAGE_DESCRIPTION/AUDIO_TRANSCRIPT (unique theo asset_id+digest+kind), ghi ai.task_wait
                    ├─ trước mỗi lần gọi (tối đa 3 lần): LeasedTaskWriter.reserveModelCall()
                    │    kiểm lease_epoch & calls_sent < 3, tăng calls_sent, gia hạn now()+call-timeout+lease, chèn ai.model_call
                    ├─ gọi model ngoài DB transaction (hạn thi360.ai.call-timeout, 60s)
                    └─ ghi kết quả model_call ─► kiểm schema + ContentGuard + stillCurrent
                         └─ LeasedTaskWriter.completeMainTask / completeMediaStep / failTask (đều ràng buộc lease_epoch)
```

- **Bảng dữ liệu:** `ai.task` (`UNIQUE (feature, result_key) WHERE state IN ('REQUESTED','RUNNING')`, `calls_sent` 0..3, `lease_epoch`, `lease_until`), `ai.task_wait` (PK `task_id, step_id`), `ai.model_call` (ghi mọi lời gọi model gồm cả kiểm tra kết nối và lần sai schema), `ai.output` (`UNIQUE (feature, result_key) WHERE published_at IS NOT NULL`, lưu vĩnh viễn không xóa; bản đến muộn khi `stillCurrent` sai hoặc đã có bản công bố vẫn lưu với `published_at = NULL`, không bao giờ hiển thị), `ai.media_text` (`UNIQUE (asset_id, content_digest, kind)` dùng chung toàn hệ thống không chứa dữ liệu học viên), `ai.output_view` (PK `owner_id, output_id`, ghi lần xem gần nhất).
- **Quy tắc thuê có token (`LeaseToken(taskId, epoch)`):** mọi thao tác ghi sau khi nhận việc đi qua `LeasedTaskWriter` với điều kiện `WHERE id = ? AND state = 'RUNNING' AND lease_epoch = ?`. Nếu cập nhật 0 dòng nghĩa là lượt thuê đã mất về tay worker khác, worker cũ dừng ngay không công bố hay lan truyền lỗi. Phản hồi của lượt thuê cũ chỉ được phép cập nhật đúng dòng `ai.model_call` của chính nó một lần (`WHERE id = ? AND finished_at IS NULL`, hoặc bổ sung `usage` một lần cho dòng đã bị quét `outcome = 'NO_RESPONSE' AND input_tokens IS NULL` ở `AiModelCallRepository.recordResult`).
- **Bước bản chữ và nhật ký `audit`:** bước `IMAGE_DESCRIPTION` và `AUDIO_TRANSCRIPT` cũng chạy trên `ai.task` theo cùng cơ chế thuê có token; khi bước xong thì lưu `ai.media_text` và xóa dòng chờ ở `ai.task_wait` để tác vụ chính được nhận lại; khi bước thất bại thì lan truyền cùng mã lỗi tới các tác vụ đang chờ. Chỉ tác vụ chính (`EXPLANATION`, `STRENGTH_WEAKNESS`, `ESSAY_DRAFT`) phát sự kiện qua `audit.spi.AiTaskRecorder` (`AiTask.Failure` gồm `TIMEOUT`, `PROVIDER_UNAVAILABLE`, `INVALID_RESULT`, `SOURCE_UNAVAILABLE`); bước bản chữ không phát `AiTask`.

**AI chấm nháp tự luận (`ESSAY_DRAFT`, `ai/application/essay/**`)**
- **Công tắc theo bài thi (`exam`):** cột `exam.exam.ai_essay_draft` (`V202612130300__essay_ai_draft_flag.sql`), mặc định `false`, bật/tắt qua `PATCH /api/v1/admin/exams/{id}/ai-essay-draft` (`@RequirePermission(Permissions.EXAM_MODIFY)`, ghi audit `EXAM_AI_ESSAY_DRAFT_CHANGED`, không làm bài cần kiểm tra hay công bố lại). Module `ai` đọc cờ hiện tại qua `exam.spi.ExamAiSettingsPort` (`ExamAiSettingsAdapter`).
- **Tự động xếp hàng sau chấm tự động:** khi `AttemptGradingService` hoàn tất chấm tự động cho lượt có câu tự luận `PENDING_REVIEW`, `attempt` ghi sự kiện outbox chủ đề `attempt.essay.pending` (`EssayPendingEvent`). `EssayPendingHandler` kiểm tra một lần cho từng câu: bật công tắc bài (`ExamAiSettingsPort`), cấu hình AI chính sẵn sàng (`ai.config`), khả năng đọc media (`EssayDraftMediaSupport`), rồi ghi bền quyết định tự động (`REQUESTED`, `SKIPPED_EXAM_OFF`, `SKIPPED_AI_PAUSED`, `SKIPPED_MEDIA`) qua `EssayDraftSink.recordAutoDecision` vào `attempt.essay_ai_draft` trước khi gửi tác vụ `TaskFeature.ESSAY_DRAFT` (`UsageFeature.ESSAY_DRAFT`, `AiTask.Feature.ESSAY_DRAFT`) qua `AiTaskService`. Giao lại sự kiện outbox không tạo tác vụ thứ hai kể cả khi lần đầu `FAILED`.
- **Chạy thủ công từ màn chấm:** `POST /api/v1/admin/grading/items/{itemId}/ai-draft/run` (`AdminEssayAiDraftController`, `@RequirePermission(Permissions.GRADING_MODIFY)`) đi qua `EssayDraftRunService`, kiểm tra quyền truy cập câu (`GradingAccessPolicy`), trạng thái `ManualRunGate` (trả `409 AI_DRAFT_NOT_RUNNABLE` nếu câu đã `FINAL`, đang chạy hoặc đã có kết quả), công tắc bài và AI hệ thống trước khi mở lại một tác vụ mới cùng khóa kết quả `EssayDraftKey`.
- **Thực thi, ẩn danh và kiểm định:** `EssayDraftTaskSpec` (`PROMPT_VERSION = 1`, `SCHEMA_VERSION = 1`) nạp câu và tiêu chí đã quy đổi trần (`RubricScale`) qua `EssayDraftSourcePort`, lấy họ tên/email/tên đăng nhập học viên qua `GraderDirectory.maskIdentity` và che nguyên văn bằng `IdentityMask` thành `[đã ẩn]` trong bài làm trước khi dựng prompt ở `EssayDraftPromptBuilder` (không kèm bất kỳ định danh học viên hay lượt thi nào). Đầu ra JSON (`criteria[]`, `points`, `summary`, `confidence ∈ HIGH|MEDIUM|LOW`) được kiểm tra bằng `EssayDraftSchemaValidator` (tập tiêu chí, trần quy đổi, bước điểm, tổng tiêu chí = `points`) và `ContentGuard`; hợp lệ thì công bố vào `ai.output` và đồng bộ sang `attempt.essay_ai_draft` qua `EssayDraftSink` (thất bại thì ghi mã lỗi sang `essay_ai_draft` để màn chấm hiển thị).

**Giải thích câu hỏi cho học viên**
- `GET /api/v1/me/attempts/{attemptId}/ai-explanations` (`ExplanationController` → `ExplanationService.listForAttempt`): kiểm tra tài khoản học viên và quyền xem lại qua `ExplanationSourcePort.loadAttempt`, trả `AttemptExplanationsResponse` (`{attemptId, locale, items: [{itemId, state: AiBlockStateDto}]}`) theo `Accept-Language` (`vi`/`en`); không bao giờ gọi model hay tạo tác vụ.
- `POST /api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}` (`ExplanationService.requestExplanation`): tạo mới hoặc thử lại tác vụ giải thích và trả ngay `AiBlockStateDto`. Kiểm tra quyền lợi `aiExplanation` của lượt qua `EntitlementPort` (thiếu → `403 AI_BENEFIT_NOT_INCLUDED`) và điều kiện tệp/model phụ (thiếu bản chữ mà model phụ chưa cấu hình hoặc tệp không hỗ trợ → `409 AI_MEDIA_NOT_SUPPORTED`).
- Khóa kết quả `ExplanationKey.resultKey` là SHA-256 của `(itemId, locale, outcome, canonicalGradingDetailJson, canonicalAnswerJson)`; khi kết quả chấm đổi, khóa đổi nên bản cũ không còn khớp. Payload gửi model (`ExplanationPromptBuilder`) chỉ gồm nội dung câu/phương án đã đảo/đáp án/bài làm/lời giải và bản chữ media, không kèm định danh học viên hay lượt thi. Kết quả model qua `ExplanationSchemaValidator` và `ContentGuard` (chặn HTML, URL, `javascript:`).
- Ghi nhận mở xem bản AI: `POST /api/v1/me/ai-outputs/{outputId}/view` (`AiOutputViewController` → `AiOutputViewService`) chỉ nhận bản đã công bố thuộc chính học viên (ngược lại 404) và upsert `ai.output_view`.

**Luồng phiếu nội bộ lỗi câu hỏi và nguồn AI (`support`)**
- Khi bản giải thích công bố có `contentConflict.present = true`, `ExplanationTaskSpec.onPublished` gọi `QuestionConflictIntake.report(...)` (`QuestionConflictService`) trong cùng transaction công bố của `LeasedTaskWriter.completeMainTask`.
- `QuestionConflictService` khử lặp toàn cục theo `output_id` (`support.question_conflict_report` PK `output_id`): nếu đã có phiếu mở cho `(question_id, question_version_no)` (`question_conflict_open_per_version`: `UNIQUE (question_id, question_version_no) WHERE open`) thì tăng `report_count`; nếu chưa có thì mở phiếu mới trong `support.ticket` với `owner_id = NULL`, `channel = 'SYSTEM'`, `category = 'QUESTION'`, `source_id = outputId`, `queue_id = thi360.operations.intake.queue-id`, chèn `support.question_conflict` và ghi audit `TICKET_RECEIVED` (`AuditActorType.SYSTEM`). Ràng buộc DB bảo đảm `channel = 'SYSTEM' ⇔ owner_id IS NULL` và `category = 'QUESTION' ⇔ channel = 'SYSTEM'`. Khi phiếu sang `RESOLVED`, trigger `support.sync_question_conflict_open` tự đặt `open = false`.
- API học viên giữ nguyên `SupportIntake.Category` (`ORDER`, `ATTEMPT`, `RESULT`, `AI`, `OTHER`), còn bàn xử lý dùng `SupportIntake.DeskCategory` (bổ sung `QUESTION`). Nhân viên hỗ trợ xem ngữ cảnh câu hỏi và nội dung bản AI đã công bố qua `GET /api/v1/admin/support/tickets/{id}/ai-source` (`SupportDeskController`, `@RequirePermission(Permissions.SUPPORT_VIEW)`, kiểm phạm vi hàng; platform admin qua mọi hàng), dữ liệu đọc qua `AiSourceReader` (`AiOutputSourceReader`). Luồng học viên phản hồi nội dung AI (loại `AI`) dùng `PublishedAiFeedback` (`AiPublishedFeedbackAdapter`) để xác nhận quyền sở hữu bản đã công bố và gợi ý các bản học viên đã mở gần nhất từ `ai.output_view`.

### 5.12 Phân tích luyện thi, đề xuất bài thi thử và nhận xét AI

Nguồn: đặc tả `docs/specs/2026-12-09-ai-hoc-vien.md` (R-8, R-9, R-10, R-11 phần A), migration `attempt/V202612101200__practice_analysis_run.sql`.

```
Web học viên (/history/analysis?kind=&subject=&range=)
  ├─► GET /api/v1/me/practice-analysis (không gọi AI)
  │     └─► attempt/analysis (PracticeAnalysisService → PracticeAnalysisEngine + PracticeSuggestionService)
  │           ├─ đọc attempt/attempt_item theo lô (idx_attempt_user_kind_valid_finished)
  │           ├─ CatalogLookup.ancestry (cây hiện tại) & PublishedExamPort.requiredGroups (mạch REQUIRED)
  │           ├─ EntitlementPort.preparableGrants (GrantStartWindowResolver, chỉ đọc)
  │           └─ lưu/tái dùng attempt.analysis_run (UNIQUE NULLS NOT DISTINCT theo rule_version + input_digest)
  └─► GET/POST /api/v1/me/practice-analysis/commentary
        └─► ai/application/commentary (CommentaryService → CommentaryTaskSpec dùng lại lớp tác vụ mục 5.11)
              ├─ đọc AnalysisBasis qua attempt/spi/PracticeAnalysisPort (không phụ thuộc ngược)
              ├─ chọn ≤ 10 câu căn cứ/mục (WRONG → PARTIAL → BLANK → CORRECT), chỉ dùng bản chữ có sẵn ở ai.media_text (0 lời gọi model phụ)
              └─ trả AiBlockState kèm fingerprint (P-12); GET không tạo tác vụ hay gọi model
```

**Số liệu, nhãn, tiến bộ và tái hiện (`attempt/analysis/**`)**
- **Tách ranh giới module (P-5):** toàn bộ tính toán số liệu, nhãn, tiến bộ và đề xuất bài thi thử thuộc module `attempt` (`attempt/analysis/{api,application,domain,infrastructure,suggestion}`), không phụ thuộc `ai`. `attempt` xuất `attempt/spi/PracticeAnalysisPort` (kiểu biên `AnalysisScope`, `AnalysisBasis`, `FocusTarget`, `StrengthTarget`, `BasisItem`, `LabelSummary`, `StrandSummary`) để module `ai` đọc căn cứ.
- **Lõi tính toán thuần (`attempt/analysis/domain/`):** chỉ nhận lượt hợp lệ (`SCORED`, `PENDING_REVIEW`, `fault_flag IS NULL`), tách biệt hai khái niệm:
  - *Số liệu theo lượt và tiến bộ (`AttemptMetrics`, `ProgressCalculator`):* tính mọi lượt trong khoảng (`D30`, `D90`, `ALL`, mốc `00:00 Asia/Ho_Chi_Minh`, mặc định kỳ có lượt hợp lệ gần nhất và `D90`); lượt chỉ có câu bỏ trống hoặc chưa chấm hiện `"—"` và không vẽ điểm trên biểu đồ; mốc tiến bộ đặt tại lượt làm đổi nhãn tính trên dữ liệu tích luỹ đến lượt đó.
  - *Mẫu xét nhãn (`LabelSample`, `StrandResolver`, `LabelRules`, `Wilson`, `FocusList`):* khử lặp mỗi `question_id` theo lần trả lời hợp lệ đầu tiên trên toàn lịch sử kỳ thi theo thứ tự ổn định `(answeredAt, attemptFinishedAt, itemId)`, sau đó mới lọc khoảng thời gian; dồn `issued_mapid_ids` lên cấp Chương/Bài theo cây kiến thức hiện tại (`CatalogLookup.ancestry`). Ngưỡng nhãn D10: chủ đề ≥ 25 câu khác nhau qua ≥ 2 lượt đóng góp; môn ≥ 45 câu qua ≥ 3 lượt và mọi mạch chính ≥ 5 câu (mạch chính gộp các nhóm `REQUIRED` qua `PublishedExamPort.requiredGroups` từ mọi phiên bản đề đã làm trong phạm vi; khi không có `REQUIRED` rơi về các Chương chiếm ≥ 10% mẫu môn — so sánh số nguyên `10 * c >= N` trên toàn mẫu môn, `coverageUnknown` tính trước khi lọc). Nhãn tính bằng khoảng tin cậy Wilson 95% (`z = 1,959964`, so sánh trước khi làm tròn): `STRENGTH` (`lower ≥ 0,70`), `NEEDS_WORK` (`upper ≤ 0,60`), `NEUTRAL`, `NOT_ENOUGH`, `NO_DATA`. *Nên ôn gì trước?* trần 3 mục, xếp `wilsonUpper` tăng dần.
- **Tái hiện (`attempt.analysis_run`):** lưu `rule_version`, `input_digest` (SHA-256), `thresholds`, `exam_versions`, `strands`, `basis_items`, `labels` với ràng buộc `uq_analysis_run_repro UNIQUE NULLS NOT DISTINCT (owner_id, exam_kind_code, subject_item_id, range_code, rule_version, input_digest)`; cùng dữ liệu tái sử dụng bản ghi cũ, không chèn trùng. Chỉ mục bán phần `idx_attempt_user_kind_valid_finished` tăng tốc truy vấn lô (≤ 1 giây cho 200 lượt / 10.000 câu).

**Đề xuất bài thi thử (`attempt/analysis/suggestion/**`)**
- Gắn trường phẳng `suggestions` (`kind = "EXAMS"` gồm tối đa 3 bài hoặc `kind = "STOREFRONT"` kèm `storefrontKind`) vào từng mục *Nên ôn gì trước?* trong `GET /api/v1/me/practice-analysis`.
- `EntitlementPort.preparableGrants(ownerId)` / `preparableGrant(ownerId, examId)` (`commerce/spi/EntitlementPort.java`, cài ở `EntitlementPortImpl`) chạy `@Transactional(readOnly = true)` và dùng đúng `GrantStartWindowResolver` + thứ tự tiêu thụ (`CLASS` trước `PURCHASE`) như luồng chuẩn bị làm bài, loại bỏ grant thu hồi, hoàn tiền, quá hạn, hết lượt hoặc ngoài cửa sổ.
- `TopicEvidence` giao các đường làm bài theo tổ hợp của grant trên phiên bản đang phục vụ (`PublishedExamPort.findServing` + `requiredGroups` + `CatalogLookup.ancestry`): mục cấp môn chỉ cần đường làm bài có môn đó; mục cấp chủ đề đòi hỏi một nhóm `REQUIRED` mà mọi nút nằm trong cây con của nút Bài (loại `REFERENCE`, cấp Chương, gộp nhiều Bài). `PracticeSuggestionRanker` xếp `SUBJECT`/`PART` trước `FULL`, ít lượt hợp lệ toàn thời gian (`attemptsTaken`) hơn trước, rồi theo tên, tối đa 3 bài. Gọi API không tạo lượt, không giữ lượt; liên kết mở `/prepare/{entitlementId}` hoặc `/?kind=<kỳ thi>`.

**Nhận xét AI cho phân tích (`ai/application/commentary/**` & `CommentaryController`)**
- Endpoint `GET /api/v1/me/practice-analysis/commentary` và `POST /api/v1/me/practice-analysis/commentary` (`?kind=&subjectItemId=&range=`), đọc ngôn ngữ `vi`/`en` từ `Accept-Language`. `GET` không bao giờ gọi model hay tạo tác vụ; `POST` kiểm quyền lợi `strengthWeakness` trên ít nhất 1 lượt hợp lệ trong phạm vi (thiếu → `403 AI_BENEFIT_NOT_INCLUDED`).
- `CommentaryTaskSpec` cài đặt `TaskSpec` của lớp tác vụ mục 5.11 (thuê có token `lease_epoch`, tối đa 3 lần gọi, thống kê `usage_feature = 'ANALYSIS'`, chạy qua cả Chat Completions lẫn Responses theo cấu hình model chính), `requiredMedia` luôn rỗng nên **không bao giờ gọi model phụ**.
- `BasisSelection` và `CommentaryQuestionLoader` chọn tối đa 10 câu căn cứ mỗi mục theo bậc `WRONG → PARTIAL → BLANK → CORRECT` (mới hơn trước, hoà chọn `itemId` nhỏ hơn); câu có tệp chỉ được chọn khi mọi tệp đã có bản chữ trong `ai.media_text`, ngược lại bậc sau lấp chỗ. Dấu vân dữ liệu (`fingerprint`) là SHA-256 trên toàn bộ số liệu, nhãn, phiên bản đề, danh sách câu căn cứ và khoá bản chữ media gửi model; khóa kết quả là `scope_key + ":" + fingerprint`.
- `CommentarySchemaValidator` kết hợp `ContentGuard` kiểm schema v1, khớp `targetId` với đúng tập *Cần củng cố* / *Thế mạnh* hệ thống và khớp mọi con số trong `evidence` với đúng mục đó (sai → `INVALID_RESULT`). `CommentaryTaskSpec` kiểm khớp dấu vân ở cả `loadContext` (tránh gọi model thừa & lỗ hổng ABA) và `stillCurrent` (bản đến muộn lưu `published_at = NULL`, không bao giờ công bố).
- Quy tắc hiển thị P-12 (`CommentaryService`): có bản đúng `fingerprint` → `Ready`; tác vụ đang chạy/lỗi → `Generating`/`Failed` kèm `showablePrevious` (bản công bố gần nhất cùng `scope_key` mà mọi `cited_items` còn trong tập câu căn cứ hợp lệ và lượt còn xem lại được); chỉ có `showablePrevious` → `Outdated{previous, refresh: CREATE|NONE}` (`CREATE` khi còn quyền tạo và AI bật); không có bản an toàn → `Creatable` / `NoBenefit` / `Paused`.

**Giao diện web học viên (`apps/web-student`)**
- Route `/history/analysis` (`src/app/(student)/history/analysis/page.tsx`) chia sẻ thanh `NavTabs` (*Lịch sử làm bài | Phân tích luyện thi*) với `/history` (`features/attempt-history/history-view.tsx`); đồng bộ bộ lọc `?kind=&subject=&range=` lên URL.
- Tính năng `features/practice-analysis/**`: hiển thị *Nên ôn gì trước?*, *Thế mạnh của bạn*, biểu đồ *Tiến bộ* kèm mốc đổi nhãn và lượt `"—"` (`score-trend.tsx`), *Chi tiết thống kê* (bảng desktop / thẻ mobile), dùng lại `AiBlock`/`AiText`/`recordAiOutputView` của `features/ai/`. Hook `useCommentary` tự gửi `POST` đúng một lần cho mỗi `(scope, locale, fingerprint)` khi `Creatable` hoặc `Outdated{refresh: "CREATE"}`, hỏi lại khi `Generating`, và ghi lượt xem `POST /api/v1/me/ai-outputs/{id}/view` khi mở nội dung.
- Liên kết từ màn kết quả (`features/attempt-result/result-view.tsx`, chỉ thêm liên kết trong khối Tổng điểm cho lượt `SCORED`/`PENDING_REVIEW`) trỏ thẳng `/history/analysis?kind=...&subject=...`; nút *Xem câu liên quan* mở `/attempts/{id}/review#item-{itemId}` theo neo câu của màn xem lại; *Làm bài thi thử* mở `/prepare/{entitlementId}` hoặc `/?kind=<kỳ thi>`.

**CR-1 (UNI-3148, đặc tả v17 R-14…R-23, `RULE_VERSION = 2`)**
- **Mức năng lực 6 bậc (R-14, `CompetencyLevel.of`):** `EXCELLENT`/`GOOD`/`FAIR`/`AVERAGE`/`WEAK`/`VERY_WEAK`/`NOT_ENOUGH` theo `p = CORRECT ÷ mẫu xét nhãn` (PARTIAL tính 0), kèm khoảng Wilson 95% trên CORRECT; phạm vi bài thi không kèm khoảng. Mức là mô tả, tính độc lập với nhãn Wilson; chỉ nhãn quyết định *Nên ôn gì trước?* và *Thế mạnh của bạn* (D-25).
- **Phạm vi mới:** *Dạng câu* (`QuestionTypeStats`, có nhãn Wilson nhưng không vào hai danh sách), *Kỳ thi* (Toàn kỳ thi có mức tính trên mẫu gộp các môn, không lấy trung bình), *Bài thi* (một lượt, xem dưới).
- **Mức độ khó (R-18, `DifficultyStats`):** bảng NB, TH, VD, VDC, *Chưa gán* theo `level_item_id` **hiện tại** của câu, đọc qua SPI `questionbank/spi/QuestionLevelLookup` (cài ở `QuestionLevelLookupAdapter`, `attempt` không đọc bảng `questionbank`). Mức độ hiện tại nằm trong `input_digest`, nên admin đổi mức câu sẽ ghi `analysis_run` mới và đổi dấu vân nhận xét. Không gắn nhãn Wilson theo mức độ khó.
- **Ổn định và xu hướng (R-19, `StabilityTrendCalculator`):** độ lệch chuẩn tổng thể (≥ 3 lượt: `STEADY`/`VARIABLE`/`ERRATIC`) và Δ nửa sau − nửa đầu (≥ 4 lượt, lẻ bỏ lượt giữa: `IMPROVING`/`FLAT`/`DECLINING`), đơn vị điểm %; `stdDevPoints`, `deltaPoints` vắng mặt khi `NOT_ENOUGH`.
- **Luyện tiếp (R-20, `PracticePlanCalculator`):** mỗi mục *Cần củng cố* có 10 câu mới, mức độ khó đề xuất (mức thấp nhất có ≥ 3 câu và tỷ lệ < 0,65, nếu không thì mức ngay trên) và tối đa 2 dạng câu *Cần củng cố* cùng môn. Phần thiếu dữ liệu (R-23) do client dựng từ `missing` của R-8, không có trường `fillGap` riêng.
- **Đánh giá lượt này (R-17, `AttemptEvaluation.compute`, `ExamLevelCalculator`):** `GET /api/v1/me/attempts/{id}/result` có thêm `evaluation` (`AttemptEvaluationView`: mức bài thi, tỷ lệ, số câu đúng, đúng một phần, sai, bỏ trống, chờ chấm, `questionTypeStats[]`, `difficultyStats[]`) do `AttemptResultService` dựng; không có nhãn, không có khoảng. `ForbiddenKeysAssert` cho phép đúng các khoá `$.evaluation.correct`, `$.evaluation.questionTypeStats[].correct`, `$.evaluation.difficultyStats[].correct` (số nguyên) và `$.evaluation.difficultyStats[].levelItemId` (chuỗi hoặc null).
- **Nhận xét AI v2 (R-21, `PROMPT_VERSION = 2`):** `CommentaryContextBuilder` dựng `CommentaryContext` (mức, dạng câu, mức độ khó, ổn định/xu hướng, Luyện tiếp; tên hiển thị qua `CommentaryDisplayNames`), `CommentaryPromptBuilder` dựng prompt, `CommentarySchemaValidator` kiểm schema v2. Đổi phiên bản prompt làm khoá kết quả đổi, bản cũ hết hiệu lực theo R-10.
- **Giao diện (web, Android, iOS):** chip mức một màu trung tính (`LevelChip` trên web), bảng *Theo dạng câu* / *Theo mức độ khó*, khối *Đánh giá lượt này* trên màn kết quả (`attempt-evaluation-section.tsx`), hai dòng ổn định/xu hướng dưới *Tiến bộ*. Phần *Chưa đủ dữ liệu* trình bày gọn theo R-23 (`DESIGN.md` mục 5.18).

**CR-2 (UNI-3204, đặc tả v20 R-24, D-30, `RULE_VERSION = 3`)**
- **Tách cổng mức khỏi cổng nhãn (Sửa A):** mức năng lực cấp môn (`R-14`, `LabelRules.isSubjectLevelEligible`) chỉ đòi ≥ 45 câu khác nhau và ≥ 3 lượt đóng góp trên mẫu R-8, không kiểm mạch chính hay `coverageUnknown`; mức toàn kỳ thi (`R-16`, `ExamLevelCalculator`) đòi ≥ 1 môn có lượt, tổng mẫu > 0, mọi môn đã luyện có mức và không có môn bắt buộc `UNPRACTICED`. Nhãn Wilson, `practiceStatus`, *Nên ôn gì trước?*, *Thế mạnh*, `PracticePlanCalculator` và R-23 giữ nguyên cổng nhãn.
- **Lọc mạch theo Chương ≥ 10% (Sửa B):** khi một môn không có nhóm `REQUIRED` trong phạm vi (`Strand.Source.CHAPTER`), chỉ giữ các Chương có `10 * c >= N` (mẫu số là toàn bộ mẫu môn kể cả câu không MAPID) ở cả `StrandResolver` lẫn `ProgressCalculator.SubjectTracker`. `coverageUnknown` tính trước khi lọc. Nhóm `REQUIRED` không áp ngưỡng 10% và không trộn với Chương.
- **Phiên bản & prompt AI:** nâng `LabelRules.RULE_VERSION = 3` và lưu `thresholds.chapterStrandMinShare = 0.10` vào `attempt.analysis_run` (không thêm cột/bảng, không đổi OpenAPI). `CommentaryPromptBuilder` (vi/en) cho phép `summary` nêu mức năng lực đã đánh giá kể cả khi `scopeLabel.code = NOT_ENOUGH`, vẫn nêu phần thiếu nhãn và không kết luận nhãn khi chưa đủ.

**CR-3 (UNI-3214, đặc tả v25 R-25, D-31, `PROMPT_VERSION = 3`)**
- **Chế độ sơ bộ theo cổng nhãn (`PreliminarySelection`, `PracticeAnalysisPort.AnalysisBasis`):** phạm vi có ≥ 1 lượt hợp lệ nhưng chưa qua cổng nhãn (trang môn `scopeLabel = NOT_ENOUGH`, hoặc Toàn kỳ thi không có môn nào qua cổng nhãn) chạy ở chế độ `PRELIMINARY`, vẫn giữ các mục `focusTargets`/`strengthTargets` đã chọn (nếu có) và không đổi số liệu, nhãn, mức hay `RULE_VERSION`. Ở cả hai chế độ `PRELIMINARY` và `STANDARD`, `attempt` chọn tất định các mục sơ bộ `preliminaryTargets` từ các đơn vị chưa đủ có ≥ 3 câu trong mẫu R-8 (không trùng *Nên ôn*/*Thế mạnh*, tối đa 3 `LOWER` theo tỷ lệ tăng dần rồi tối đa 2 `HIGHER` theo tỷ lệ giảm dần, kèm tối đa 5 câu căn cứ theo R-10) và danh sách `missingUnits` khi `PRELIMINARY`.
- **Payload, kiểm định & hậu xử lý (`ai/application/commentary/**`):** nâng `CommentaryOutput.PROMPT_VERSION = 3`, đưa `mode`, `preliminaryTargets` và `missingUnits` vào payload và dấu vân dữ liệu (khoá đổi theo R-10, bản cũ giữ nguyên chế độ lúc tạo nếu được hiện làm bản trước theo R-2). `CommentarySchemaValidator` kiểm `preliminaryNotes` khớp 1–1 với `preliminaryTargets` (số trong `observation`/`nextAction` phải thuộc số thống kê của mục, thứ tự câu căn cứ hoặc văn bản câu căn cứ của chính mục đó) và yêu cầu `notEnoughData` khi `PRELIMINARY`; sau khi hợp lệ, máy chủ sắp lại thứ tự note theo `preliminaryTargets`, tự dựng `targetName`/`evidence` (vi/en theo khoảng thời gian) và gắn `preliminary = true` ở chế độ sơ bộ.

### 5.13 Vận hành chấm tự luận, thông báo học viên và phúc khảo (UNI-3223)

Nguồn: đặc tả `docs/specs/2026-12-11-tu-luan.md` (R-3, R-6, R-7, R-9…R-15), migration `identity/V202612130200__grader_role.sql`, `exam/V202612130100__essay_groups_in_templates.sql`, `exam/V202612130300__essay_ai_draft_flag.sql`, `ai/V202612130400__essay_draft_feature.sql`, `attempt/V202612130500__essay_operations.sql`.

- **Quyền `GRADING.MANAGE`, vai trò `grader` và chính sách truy cập (`GradingAccessPolicy`):**
  - `identity.spi.Permission` bổ sung `GRADING_MANAGE` (`Permissions.GRADING_MANAGE`, bit `32`, `Access.MANAGE`, gán được ở màn Phân quyền; mặc định gắn cho `system_admin` và `content_admin` qua `PermissionCatalogSync`). Migration `V202612130200__grader_role.sql` tạo vai trò hệ thống `grader` (*Người chấm*, `id = 00000000-0000-7000-8000-000000000005`, `access = MANAGE`) gồm hai quyền `GRADING.VIEW` và `GRADING.MODIFY`.
  - Ba endpoint đọc của `AdminGradingController` (`GET /api/v1/admin/grading/items`, `/counts`, `/{itemId}`) mở bằng `@RequirePermission(anyOf = {GRADING.VIEW, GRADING.MODIFY, GRADING.MANAGE})`; các thao tác chấm (`claim`, `PUT` lưu nháp, `finalize`), chạy AI thủ công (`POST .../ai-draft/run`) và gửi yêu cầu mở chấm lại (`POST /regrade-requests`) cần `GRADING.MODIFY`; các thao tác quản lý (phân công, đổi hạn, danh sách người chấm, duyệt/từ chối mở chấm lại & phúc khảo, thống kê, cài đặt) cần `GRADING.MANAGE`.
  - `GradingAccessPolicy` quyết định mức truy cập câu (`GRADABLE`, `READ_ONLY`, `HIDDEN`): người chỉ có `GRADING.VIEW`/`GRADING.MODIFY` chỉ thấy và chấm các câu chưa giao hoặc giao cho chính mình (`withinPersonalScope`); người có `GRADING.MANAGE` xem được toàn bộ hàng chờ (chỉ chấm được câu trong phạm vi cá nhân trừ khi cũng là super admin); **`PLATFORM_ADMIN` vượt mọi cổng quyền và giới hạn phân công** (`ItemAccess.GRADABLE`), nhưng vẫn tuân các luật dữ liệu (phiên bản lạc quan, trạng thái lượt, bước điểm). `GraderDirectoryService` (`identity/spi/GraderDirectory`) lọc danh sách người chấm đủ điều kiện (`ACTIVE`, có `GRADING.MODIFY`).
- **Tiêu chí theo tỷ trọng, điểm sơ bộ máy chủ & bỏ `omitted`:**
  - `RubricScale` và `EssayCriteriaRules` (`attempt/domain/grading/`) quy đổi điểm tiêu chí ở ngân hàng (tỷ trọng) sang điểm tối đa `max_i` theo `attempt_item.points_max` bằng phép phần dư lớn nhất (đơn vị `0,01` nếu `points_max` là bội của `0,01`, ngược lại `0,0001`), dùng thống nhất tại màn chấm, luật chốt `EssayGradingService`, AI chấm nháp (`EssayDraftSourceAdapter`), điểm sơ bộ và màn xem lại.
  - `PreliminaryScore` (`attempt/application/result/`) dựng trường chỉ đọc `preliminary` và cờ `essayAiPending` cho `GET /api/v1/me/attempts/{id}/result` và `/review` (`AttemptResultService`, `AttemptReviewSupport`) từ `attempt.essay_ai_draft` khi câu chờ chấm có AI nháp `READY` và `confidence ≠ LOW`; tính tổng sơ bộ qua đúng `ScoreAggregator` (kể cả `LINEAR`) mà không ghi vào `raw_score`/`display_score`/`graded_at` và hoàn toàn cách ly với báo cáo/phân tích luyện thi.
  - Khái niệm `omitted` ("Tạm bỏ qua" nhóm tự luận) và các mã `OMITTED_GROUPS_PRESENT`, `SCALE_INCLUDES_EXCLUDED_PART` đã bị gỡ khỏi mô hình, bộ giải, biểu điểm, storefront, chuẩn bị thi và hợp đồng API; migration `V202612130100__essay_groups_in_templates.sql` đưa 16 mẫu có nhóm tự luận bỏ qua vào đề thật (nâng `max_score` cho `SP2E_VAN_OLD` và `VSAT_SUBJECT_VAN`).
- **Phân công, hạn chấm, cài đặt & thống kê:**
  - Khi câu tự luận vào hàng chờ lần đầu, `FirstRoundAssignmentListener` mở bản ghi `attempt.essay_assignment` (`round = FIRST`) với hạn chấm tính bằng `WorkingDayDeadline` (Thứ Hai–Thứ Sáu theo `Asia/Ho_Chi_Minh`) theo số ngày làm việc mặc định trong `GradingSettingsService` (`shared.system_setting`, khóa `grading.sla.workingDays`, mặc định `3`, phạm vi `1..30`; đọc/sửa qua `GET/PUT /api/v1/admin/grading/settings`, ghi audit `GRADING_SETTINGS_CHANGED`).
  - `AdminGradingAssignmentController` (`EssayAssignmentService`) cung cấp `PUT /api/v1/admin/grading/assignments` (giao/bỏ giao hàng loạt kèm đổi hạn tùy chọn, giữ nguyên bản nháp hiện có theo A-9, ghi audit `ESSAY_ASSIGNED`/`ESSAY_UNASSIGNED`), `PUT /api/v1/admin/grading/items/{itemId}/due` (đổi hạn với khóa lạc quan `version`, ghi audit `ESSAY_DUE_CHANGED`), và `GET /api/v1/admin/grading/graders`.
  - Khi chốt (`finalize`), các cột bất biến trên `attempt.essay_grade` (`round`, `regrade_case_id`, `sla_start_at`, `due_at`, `previous_final_id`, `ai_output_id`, `ai_points`, `matches_ai`) được ghi cố định và bảo vệ bằng trigger `trg_essay_grade_final_immutable`. `AdminGradingStatsController` (`GET /api/v1/admin/grading/stats`, `GradingStatsQuery`) tổng hợp tồn đọng, trung vị thời gian chấm, tỷ lệ đúng hạn, độ khớp AI, chênh lệch điểm, số liệu phúc khảo và bảng theo từng người chấm.
- **Mở chấm lại có duyệt & phúc khảo (`RegradeCaseService`):**
  - Endpoint `POST /api/v1/admin/grading/items/{itemId}/reopen` cũ đã bị xóa. Mọi lần mở chấm lại đều đi qua bảng `attempt.regrade_case` + `attempt.regrade_case_item`:
    - Chỉ mục duy nhất bán phần `uq_regrade_case_open_attempt` bảo đảm mỗi lượt có tối đa 1 việc chấm lại đang mở (`PENDING`/`SUBMITTED`/`APPROVED`) tính chung nhân viên và phúc khảo.
    - Ràng buộc `chk_regrade_case_decider` cấm người gửi tự duyệt, trừ trường hợp `PLATFORM_ADMIN` ghi cờ `self_approved = true`.
    - Nhân viên có `GRADING.MODIFY` gửi yêu cầu tại `POST /api/v1/admin/grading/regrade-requests` (`AdminRegradeRequestController`, audit `ESSAY_REOPEN_REQUESTED`); quản lý có `GRADING.MANAGE` xem và quyết định tại `GET /regrade-requests` và `POST /regrade-requests/{id}/decision` (audit `ESSAY_REOPEN_APPROVED` / `ESSAY_REOPEN_REJECTED` + `ESSAY_REOPENED`).
    - Học viên gửi phúc khảo tại `POST /api/v1/me/attempts/{attemptId}/appeals` (`MeAppealController`, bắt buộc `Idempotency-Key` qua `uq_regrade_case_idempotency`, audit `APPEAL_SUBMITTED`); `AppealWindow` kiểm tra tối đa 3 lần và cửa sổ 7 ngày tính từ mốc có điểm chính thức đầu tiên bất biến hoặc mốc có kết quả phúc khảo liền trước; quản lý xử lý ẩn danh tại `GET /api/v1/admin/grading/appeals` và `POST /appeals/{id}/decision` (`AdminAppealController`, audit `APPEAL_APPROVED` / `APPEAL_REJECTED`).
    - Duyệt chạy nguyên tử dưới khóa dòng lượt: đối chiếu `base_final_id` từng câu (lệch → `409 REGRADE_BASIS_CHANGED`), mở bản nháp mới điền sẵn điểm cũ giao cho `regrader_id` kèm hạn vòng mới, đưa lượt sang `PENDING_REVIEW` với `regrading = true`; khi mọi câu trong đợt chốt xong, `EssayGradingService` đóng đợt (`RESOLVED`, ghi audit `APPEAL_RESOLVED` nếu là phúc khảo) và đưa lượt về `SCORED`.
- **Thông báo học viên trong ứng dụng (`attempt.student_notification`, `/api/v1/me/notifications`):**
  - `JdbcStudentNotificationWriter` (`StudentNotificationWriter`) ghi 4 loại thông báo hệ thống (`ESSAY_GRADED`, `ESSAY_REGRADED`, `APPEAL_APPROVED`, `APPEAL_REJECTED`) với `source_key UNIQUE`, và `JdbcAnnouncementNotificationSink` (`AnnouncementNotificationSink`) ghi loại quản trị `ANNOUNCEMENT` (`announcement_id`, duy nhất theo `(announcement_id, user_id)`) trong cùng transaction nghiệp vụ, đồng thời xếp việc push nếu tài khoản có thiết bị đang hoạt động (không gửi email).
  - `MeNotificationController` (`StudentNotificationQuery`) cung cấp 5 endpoint: `GET /api/v1/me/notifications` (phân trang tối đa 50 mục, mới nhất trước, nhận tùy chọn `supports=ANNOUNCEMENT`), `GET /api/v1/me/notifications/unread-count` (nhận `supports`), `GET /api/v1/me/notifications/{id}` (chi tiết một thông báo, 404 nếu không thuộc học viên), `POST /api/v1/me/notifications/{id}/read` (audit `STUDENT_NOTIFICATION_READ`), và `POST /api/v1/me/notifications/read-all` (audit `STUDENT_NOTIFICATION_READ_ALL`, nhận tùy chọn `expectedPrincipal`, trả 409 khi lệch chủ).

### 5.14 Phiên bản API, mở `/v2` và gỡ thao tác cũ (`UNI-3361`)

- **Giữ `/api/v1` và nguyên tắc chỉ thêm:** mọi API tiếp tục phục vụ dưới `/api/v1` theo nguyên tắc chỉ thêm; cổng `contracts/mobile/tools/compat-mobile.mjs` trong CI backend so `contracts/mobile/openapi-mobile.json` với mọi bản mốc ở `contracts/mobile/baselines/` và chặn mọi thay đổi phá vỡ.
- **Mở `/v2` theo từng thao tác:** chỉ mở đường dẫn `/api/v2/...` cho **từng thao tác riêng lẻ** khi không thể đáp ứng bằng cách chỉ thêm. Thao tác `/v1` tương ứng được đánh dấu `deprecated` trong OpenAPI và giữ nguyên hành vi cho tới khi đủ điều kiện gỡ.
- **Bốn điều kiện bắt buộc để gỡ một thao tác `/v1`:** chỉ được gỡ khi thỏa mãn đồng thời cả bốn điều kiện:
  1. **Hết bản mốc tham chiếu:** không còn bản mốc nào trong `contracts/mobile/baselines/` dùng thao tác đó (mỗi bản mốc chỉ được bỏ riêng sau khi người dùng đồng ý; tăng bản tối thiểu không tự bỏ bản mốc nào).
  2. **Bản tối thiểu đã vượt qua:** bản tối thiểu (`minimumBuild`) cao hơn mọi số build còn gọi thao tác đó theo hồ sơ phát hành.
  3. **Lưu lượng bản cũ dưới ngưỡng:** lấy số học viên phân biệt thuộc **ít nhất một** trong các nhóm: các số build còn gọi thao tác đó, hoặc nhóm không rõ phiên bản. Trong **30 ngày gần nhất**, con số này phải **dưới 1 %** tổng số học viên phân biệt dùng app (một người thuộc nhiều nhóm chỉ tính một lần). Vì đây là số ước lượng, kết quả nằm trong khoảng từ `0,9 %` tới `1,1 %` phải chờ và đo lại. Thiếu số liệu của bất kỳ ngày nào trong cửa sổ 30 ngày, hoặc không có học viên nào dùng app, đều coi là chưa đạt. Số liệu đo bằng `scripts/app-build-stats.lua` theo hướng dẫn tại `docs/van-hanh-phien-ban-app.md`; quy trình quản lý bản mốc xem `docs/phat-hanh-app.md`.
  4. **An toàn cho lượt thi đang làm:** với thao tác cần cho lượt thi đang làm (làm mới phiên, đọc lượt, giữ phiên làm bài, lưu đáp án, audio, chuyển hoặc tạo lại phần, nộp bài), phải chặn bắt đầu lượt mới qua đường cũ trước; chỉ gỡ khi mọi lượt còn mở hoặc còn làm tiếp được đều không cần thao tác cũ để hoàn tất — bất kể lượt bắt đầu trên web hay app, tính cả lượt có thể được app cũ tiếp quản, lượt đang tạo đề và lượt chờ thử lại. Không chứng minh được thì giữ đường cũ.
- **Phản hồi sau khi gỡ (`410 APP_UPDATE_REQUIRED`):** sau khi gỡ, đường dẫn cũ trả HTTP `410` với mã lỗi `APP_UPDATE_REQUIRED` kèm câu nhắc cập nhật (bản app có cơ chế yêu cầu cập nhật nhận mã này sẽ hiện màn yêu cầu cập nhật theo luật không ngắt lượt thi đang làm). Vì app `1.0.1` không hiểu mã `APP_UPDATE_REQUIRED` (tùy thao tác, học viên thấy lỗi chung hoặc không thấy gì), **không được gỡ bất kỳ thao tác nào khi `1.0.1` còn là bản mốc**.

### 5.15 Thông báo đẩy và sự kiện thời gian thực (`UNI-3290`, `UNI-3292`)

- **Thông báo đẩy (APNs/FCM):** chỉ phục vụ app di động (`403 PUSH_MOBILE_ONLY` với Web Push trong `MePushDeviceController`, D-12). Đăng ký qua `PUT/DELETE /api/v1/me/push-devices/{installationId}` gắn tài khoản và phiên Redis; trước mỗi lần gửi kiểm tra phiên còn sống; `PushDispatcher` thử lại lỗi tạm tối đa 5 lần trong 1 giờ; lỗi cấu hình kênh (`CHANNEL_CONFIG`) không xóa đăng ký. Cấu hình qua 5 biến `THI360_PUSH_*` (thiếu biến thì kênh ở trạng thái `NOT_CONFIGURED`, không chặn khởi động). Trên iOS, `THI360_APS_ENVIRONMENT` cấp đồng thời entitlement `aps-environment` và khóa `Thi360APSEnvironment` trong `Info.plist` (ngoại lệ Q-8; bắt buộc đối chiếu bằng `codesign`/`PlistBuddy` trước phát hành theo `docs/phat-hanh-app.md`).
- **Sự kiện thời gian thực (SSE):** hai luồng `GET /api/v1/me/events` (`MeEventsController`, học viên) và `GET /api/v1/admin/events` (`AdminEventsController`, quản trị có quyền đọc), giới hạn `10` suất/tài khoản trên Redis (`SlotStore`), đóng ở `min(30 phút, exp)`, khung chỉ mang `event` + `data: {"key"}` không kèm dữ liệu nghiệp vụ, `ping` mỗi `25 s`, gộp tín hiệu (`Coalescer`) `1 s` mặc định / `5 s` (`desk.tickets`) / `15 s` (`ops.queues`, `audit.feed`), truyền liên nút qua Redis pub/sub (`RedisSignalTransport`). Mọi điểm ghi bảng nguồn được khóa cơ học bởi `EmitCatalogScanTest`.
- **Chống trộn phiên và dự phòng trên client:** phản hồi xác thực gắn header HMAC-SHA256 `Thi360-Principal` (`PrincipalTag`, dùng khóa `THI360_PRINCIPAL_KEY` chung mọi tiến trình API và worker); client đối chiếu chủ theo `sessionEpoch` và ghi `DenialStore` tại chỗ khi gặp 403/404 tài nguyên. Web mở 1 luồng/origin bằng `fetch` đọc theo luồng (không dùng `EventSource`, D-7) qua Web Locks + BroadcastChannel; khi mất kênh tự về lưới an toàn 60 s / chu kỳ dự phòng (D-5 `effectiveInterval`, D-9 `#33/#34` giữ 15 s; trên iOS `#24` giữ poll và `#25` gọi `HEAD` ngay khi có tín hiệu, D-6).

### 5.16 Phạm vi vận hành và chuẩn ảnh (`UNI-3336`, `UNI-3337`)

- **Nhóm hỗ trợ và lịch ngày nghỉ:** quản trị trực tiếp trong `identity.support_group` (`SupportGroupAdminController` / `SupportGroupAdministration`, tên song ngữ vi/en, trạng thái `ACTIVE`/`INACTIVE`, luôn có đúng một nhóm tiếp nhận đang hoạt động là *"Tiếp nhận chung"* thay cho biến `THI360_OPERATIONS_INTAKE_QUEUEID`). Phân quyền tách `SUPPORT.MANAGE` (quản lý nhóm hỗ trợ và lịch ngày nghỉ `support.business_calendar_*`), `REPORT.MANAGE` (cấp/thu hồi nhóm báo cáo) và `USER.ASSIGN` (gán thành viên trong phạm vi mình có).
- **Chuẩn ảnh và chỉnh vị trí hiển thị:** ảnh bìa và ảnh đại diện nhận JPG/PNG/WEBP tĩnh tối đa `20 MiB`, `50 MP` (`ImageLimits`), đọc thu mẫu (`SubsampledImageDecoder`) trong heap 512 MiB, xoay đúng EXIF và xóa metadata. Ảnh bìa (`CoverImages`, cạnh dài tối đa `2560 px`, PNG giữ alpha hoặc JPEG `0,85`) lưu `coverFocus` `{x, y}` áp dụng `object-position` trên web; ảnh đại diện (`AvatarImageProcessor`, ảnh gốc giới hạn cạnh ngắn `1024 px` / cạnh dài `4096 px`) lưu ảnh gốc PNG (`GET /api/v1/me/avatar/source/{sourceId}`) và cắt lại bản `256×256` khi gọi `PUT /api/v1/me/avatar/focus`, giúp app cũ tự nhận ảnh đã cắt mới mà không đổi hợp đồng.

## 6. Đồng bộ với Keycloak

Keycloak có hai realm:

| Realm | Chứa | Ứng dụng làm gì với nó |
|---|---|---|
| `thi-360` | Mọi tài khoản Thi360 (học viên, quản trị viên) | Tạo, vô hiệu, xóa user qua service account; xác thực đăng nhập |
| `master` | Chỉ tài khoản `PLATFORM_ADMIN` (realm role `PLATFORM_ADMIN`) | Chỉ xác thực đăng nhập. Không tạo, không sửa |

Realm `thi-360` có client `thi360-api` cho web; đợt app học viên thêm client `thi360-mobile` cho app (mục 5.9).

Backend chấp nhận token của cả hai nguồn phát hành; token của `master` phải có role `PLATFORM_ADMIN`. Khi đăng nhập, máy chủ chọn realm theo việc tên đăng nhập có trong `user_account` hay không (spec mục 15.1a).

`identity.user_account` là nguồn dữ liệu nghiệp vụ của realm `thi-360`; `id` trùng với `sub` của Keycloak. `PLATFORM_ADMIN` không có dòng trong `user_account`.

- **Tạo:** ghi `user_account` trạng thái `PROVISIONING` → tạo user ở Keycloak → cập nhật trạng thái. Job đối soát xử lý bản ghi kẹt ở `PROVISIONING`.
- **Ngừng hoạt động:** đổi trạng thái trong `user_account`, vô hiệu user ở Keycloak, thu hồi phiên.
- **Xóa mềm** (chỉ khi không có giao dịch): đặt `deleted_at`, **xóa user ở Keycloak** để giải phóng tên đăng nhập và email. Tính duy nhất trong `user_account` dùng chỉ mục có điều kiện `WHERE deleted_at IS NULL`.
- **Không** truy vấn trực tiếp bảng của Keycloak (reap làm vậy, không port sang).

## 7. Quyết định kiến trúc

| # | Quyết định | Lý do |
|---|---|---|
| A1 | Modular monolith + worker, không microservice | Transaction qua module, team nhỏ |
| A2 | Keycloak chỉ xác thực; quyền do ứng dụng giữ | Cần quyền chi tiết, vai trò tự tạo, hiệu lực tức thì |
| A3 | Outbox trong PostgreSQL thay Kafka | Đủ cho tải ban đầu, ít hạ tầng |
| A4 | Một UI kit Tailwind dùng cho cả admin và học viên | Một phong cách theo `DESIGN.md`; màn của reap (MUI) chỉ port luồng và logic |
| A5 | Không đa tenant | Thi360 là một sản phẩm, một đơn vị vận hành |
| A6 | Bảng `user_identity` có từ đầu dù chưa bật Google | Bật Google sau không phải đổi mô hình dữ liệu |
| A7 | Giao diện là cấu hình toàn hệ thống lưu ở máy chủ, áp bằng biến CSS | Giữ khả năng tùy chỉnh như reap mà không phụ thuộc MUI |
| A8 | Nhật ký phân vùng theo quý, lưu trữ theo năm | Lưu vĩnh viễn nhưng bảng chính vẫn gọn |
| A10 | Hai realm: `thi-360` cho mọi tài khoản ứng dụng, `master` chỉ cho `PLATFORM_ADMIN` | Người khởi tạo tách khỏi dữ liệu người dùng; đánh đổi là backend phải xác thực với hai realm |
| A11 | App học viên là hai app native riêng (Kotlin + Compose, Swift + SwiftUI), thay cho khung đa nền tảng dùng chung một codebase ghi trước đây | Người yêu cầu chốt 2026-11-25 để dễ tùy biến theo từng nền tảng, kể cả tablet và màn hình gập; đánh đổi là hai codebase giao diện, bù bằng hợp đồng chung ở `contracts/mobile/` và client sinh từ OpenAPI |
| A12 | App dùng API đăng nhập riêng trả token trong thân, client Keycloak riêng `thi360-mobile` với offline token | Phiên app sống 7 ngày không dùng, tối đa 30 ngày, mà không đổi thời hạn phiên của web; đánh đổi là backend giữ hai kênh đăng nhập |
| A13 | Bảng màu của app do một route của web học viên suy ra, app không port công thức màu | Một nơi tính màu cho mọi client; đánh đổi là app cần web học viên chạy để nhận màu mới, khi không có thì giữ bảng đang dùng |
| A9 | Hai web trên hai tên miền, một nơi đăng nhập, cookie phiên dùng chung tên miền cha | Người dùng đăng nhập một lần; đánh đổi là hai web không còn tách phiên, bù bằng `HttpOnly`, XSRF, kiểm tra `Origin` cho API quản trị, CSP |
| A14 | Số đo Prometheus qua cổng nghe riêng `THI360_METRICS_PORT` (máy chủ HTTP của JDK), không qua actuator hay cổng quản trị | Worker chạy không có máy chủ web; cổng API không lộ số đo. Đánh đổi là một cổng nữa phải giữ trong mạng nội bộ (đặc tả chịu tải D-9) |
| A15 | Ảnh và tệp đính kèm của lượt đang làm được trình duyệt giữ (`private, max-age` tới hạn của phần, tối đa 1 giờ); kiểm quyền tài sản dùng tập tài sản theo phần trên Redis | Buổi thi 1000 người không tải lại ảnh mỗi lần chuyển câu và không nạp lại cả đề mỗi request. Đánh đổi: ảnh đề nằm trong bộ đệm riêng của trình duyệt tới hạn của phần; chưa xóa bằng `Clear-Site-Data` khi đăng xuất (đặc tả chịu tải D-7) |
| A16 | Module `ai` đóng không có `spi`, chạy worker thuê có token (`lease_epoch`) tách khỏi HTTP request; khóa API nhà cung cấp AI mã hóa AES-256-GCM lưu trong DB với khóa gốc `THI360_AI_ENC_KEY` (ngoại lệ D-13) | Cho phép đổi nhà cung cấp/model động ở runtime chỉ bởi platform admin mà không deploy lại; tránh treo luồng web, chống trùng tác vụ và chống worker chậm ghi đè kết quả. Đánh đổi: cần quản lý biến môi trường `THI360_AI_ENC_KEY` trước khi triển khai và bảo trì bộ quét lời gọi treo |

## 8. Bảo mật

- Mọi endpoint dưới `/api/v1/admin/**` bắt buộc có `@RequirePermission`; có test quét và làm hỏng build nếu thiếu.
- Cookie `HttpOnly`, `Secure`, `SameSite=Lax`; kiểm tra XSRF cho request ghi.
- **Chống lộ đáp án, nguồn đề & IDOR:**
  - `ForbiddenKeysAssert` quét đệ quy payload JSON lúc làm bài (`correct`, `answers`, `pairs`, `scoreTable`, `solution`, `gradingGuide`, `rubric`, `sampleAnswer`, `statements[].points`, `statements[].answer`, MAPID, độ khó…) và trên bảng chiếu storefront (`commerce.storefront_product`).
  - Mọi endpoint `/api/v1/me/**` (đơn hàng, quyền sử dụng, lượt thi, kết quả, xem lại, tài sản) kiểm tra quyền sở hữu trước và trả `404` cho cả tài nguyên không tồn tại lẫn thuộc người dùng khác; tải ảnh lời giải (`/api/v1/me/attempts/{attemptId}/solution-assets/{assetId}`) chỉ mở cho lượt ở trạng thái `SCORED` hoặc `PENDING_REVIEW` và chỉ trả ảnh thuộc lời giải của câu đang hiển thị trong `/review` (ẩn câu đang chờ chấm và câu ngoài phạm vi).
- **Giới hạn tần suất (`RateLimitFilter` & `VoucherQuoteRateLimiter`):** áp dụng theo IP trên Redis cho đăng nhập (mặc định 100 lần mỗi phút mỗi IP, `THI360_SECURITY_RATELIMIT_LOGINPERIPLIMIT`; `exempt-ips` không miễn đăng nhập), tải tệp nhập Excel, `GET`/`HEAD /api/v1/public/**` (120 req/phút; miễn cho IP/CIDR trong `THI360_SECURITY_RATELIMIT_EXEMPTIPS`; luôn miễn `/api/v1/public/payments/vnpay/ipn` để không mất IPN), cửa sổ trượt đăng ký (`THI360_REGISTER_IP_HOUR_LIMIT` / `THI360_REGISTER_IP_DAY_LIMIT`), quên/đặt lại mật khẩu (`THI360_FORGOT_PER_IP_LIMIT` / `THI360_RESET_PER_IP_LIMIT`), và giới hạn báo giá kèm mã voucher theo tài khoản trên Redis (`VoucherQuoteRateLimiter`: `THI360_VOUCHER_QUOTE_MINUTE_LIMIT` / `THI360_VOUCHER_QUOTE_DAY_LIMIT`).
- `callbackUrl` sau đăng nhập chỉ được là đường dẫn tương đối hoặc URL thuộc `THI360_WEB_URL`, `THI360_ADMIN_URL`; trường hợp khác bị bỏ qua (chống chuyển hướng tới trang giả mạo).
- API quản trị (`/api/v1/admin/**`) chỉ nhận request ghi có `Origin` là `THI360_ADMIN_URL`.
- **Tài sản lượt thi và số đo:** mọi kiểm tra quyền tài sản giữ nguyên khi có bộ đệm tập tài sản (không bao giờ cho phép khi không tính được quyền; audio không có lượt nghe hợp lệ bị từ chối trước khi đọc kho); ảnh đề chỉ được giữ ở bộ đệm `private`, không lâu hơn hạn của phần; phản hồi lỗi luôn `no-store` (mục 5.8). Cổng số đo `THI360_METRICS_PORT` không được công bố ra ngoài mạng nội bộ; nhãn số đo không có dữ liệu định danh (mục 5.10).
- **Băm mã nhạy cảm & chốt chặn môi trường thật:**
  - Mã OTP xác minh email và mã đặt lại mật khẩu chỉ lưu dạng HMAC-SHA256 dùng pepper phía máy chủ (`THI360_TOKEN_PEPPER` qua `TokenPepperProperties`, bắt buộc ngoài `dev`/`test`/`e2e`); không ghi mật khẩu, token, link reset vào log hay nhật ký.
  - `/api/v1/test/**` chỉ đăng ký khi bật profile `e2e` (tắt thì `TestApiAbsentSecurityConfig` trả `404` trước chuỗi xác thực) và `E2eProfileGuard` chặn khởi động nếu `e2e` đi cùng `prod` (lưu ý `E2eProfileGuard` và `VnpayModeStartupGuard` chỉ kích hoạt chốt chặn môi trường thật khi profile `prod` được bật).
  - Trang giả lập `/mock-vnpay` chỉ mở khi `THI360_VNPAY_MODE=MOCK` trong `(dev | test | e2e) & !prod` (`MockVnpayPageCondition`); `VnpayModeStartupGuard`, `VnpayRealModeStartupGuard` và `DevEmailCodeGuard` chặn cấu hình thử nghiệm lọt sang môi trường thật (khi bật profile `prod`).
- **App học viên:** API mobile từ chối tài khoản có vai trò `MANAGE` và tài khoản realm `master` bằng 403 `APP_STUDENT_ONLY` (kể cả khi làm mới phiên nếu tài khoản được gán vai trò quản trị); `mobile/login` dùng chung chính sách chặn đăng nhập sai và giới hạn tần suất với `/auth/login`, `mobile/register/verify` dùng chung giới hạn tần suất nhóm đăng ký với `/auth/register/verify`; token và dữ liệu gắn tài khoản trên máy loại khỏi bản sao lưu và được dọn qua `SessionCleanup`; log bản `demo` che token, mật khẩu, mã OTP, mã voucher, tham số `vnp_*`, `X-Attempt-Session` và nội dung câu trả lời.
- **Module AI, Chấm tự luận & Phân tích luyện thi:** `AI_CONFIG.MANAGE` (`assignable = false`) không gán được cho vai trò hay tài khoản ứng dụng, chỉ `PLATFORM_ADMIN` thao tác được `/api/v1/admin/ai/**`. Khóa API nhà cung cấp AI mã hóa AES-256-GCM bằng `THI360_AI_ENC_KEY` lưu tại `ai.connection.key_enc` (ngoại lệ D-13 ghi ở `RULES.md` §3), không xuất hiện trong phản hồi API, log, audit hay thông báo lỗi; đổi kiểu nhà cung cấp hoặc `baseUrl` buộc nhập khóa mới để tránh rò khóa sang đích khác. Payload gửi model không chứa định danh học viên hay lượt thi; riêng `ESSAY_DRAFT` còn ẩn họ tên, email, tên đăng nhập của chính học viên trong bài làm bằng `IdentityMask` thành `[đã ẩn]` trước khi gọi model. Đầu ra AI lọc qua `ContentGuard` chặn HTML/URL/`javascript:`, `CommentarySchemaValidator` kiểm khớp mục/số liệu và `EssayDraftSchemaValidator` kiểm tiêu chí/trần quy đổi; endpoint `/api/v1/me/attempts/{attemptId}/ai-explanations/**`, `/api/v1/me/practice-analysis`, `/api/v1/me/practice-analysis/commentary`, `/api/v1/me/ai-outputs/{outputId}/view`, `/api/v1/me/notifications/**` và `/api/v1/me/attempts/{attemptId}/appeals` khóa phạm vi theo học viên hiện tại (`AttemptAccessGate.requireLearner()`) và trả 404 với tài nguyên của người khác; toàn bộ API chấm tự luận kiểm quyền ở máy chủ theo `GRADING.VIEW`/`GRADING.MODIFY`/`GRADING.MANAGE` và `GradingAccessPolicy`, ẩn danh học viên trên hàng chờ/chi tiết/duyệt/phúc khảo; `GET /api/v1/admin/support/tickets/{id}/ai-source` kiểm `SUPPORT.VIEW` và phạm vi hàng xử lý.
- Bí mật nằm trong biến môi trường, không commit (`.env` nằm trong `.gitignore`, có `.env.example`), trừ ngoại lệ D-13 cho khóa API nhà cung cấp AI đã mã hóa bằng `THI360_AI_ENC_KEY`.
