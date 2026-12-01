# Kế hoạch: Sẵn sàng cho 1000 người thi cùng lúc (yêu cầu thay đổi của đợt UNI-2820)

> Trạng thái: đã duyệt 2026-11-29 · Bản: 5 · Đặc tả: `docs/specs/2026-11-29-chiu-tai-1000-nguoi-thi.md` bản 5 (khi vào repo: `docs/specs/2026-11-29-chiu-tai-1000-nguoi-thi.md`)
> Theo dõi: `UNI-2880`; chạy trong Run `run_f6abe361ea8c` của đợt `UNI-2820`. Kế hoạch này bổ sung cho `docs/plans/2026-11-26-app-hoc-vien-cong-thi.md` bản 9, không thay nó.

# Phần A: Thiết lập

## A1. Repo và nhánh

- Repo `cong-thi-360`, nhánh mặc định `main`, PR cuối của đợt nhắm `develop` (vẫn là PR `integration/app-hoc-vien-cong-thi` → `develop` của `UNI-2820`).
- Nhánh tích hợp: `integration/app-hoc-vien-cong-thi`, hiện ở `c73479a2` (gốc `develop` @ `4f2a30a7`). `origin/develop` ở `b2f94277`, đi trước 8 commit (storefront, câu chữ, `ExamService.java`, một dòng bố cục của `prepare-view.tsx`).
- Nhánh task: `feature/UNI-nnnn-<mô-tả-ngắn>`, tách từ nhánh tích hợp.

## A2. Cổng

| Cổng | Điều kiện | Trạng thái |
| --- | --- | --- |
| GP-1 | Người yêu cầu duyệt đặc tả và kế hoạch này; `scope_version` lên 10; hai tài liệu vào nhánh tích hợp qua PR tài liệu | Đạt 2026-11-29 (`P2-D-85`) |
| GP-2 | `origin/develop` được gộp vào nhánh tích hợp qua PR (Orchestrator), CI xanh, kiểm tra của các task đã nghiệm thu chạy lại đạt trên kết quả gộp | Chờ GP-1 |
| GP-3 | `AND-PLAYER` R3 (`UNI-2866`) đã gộp vào nhánh tích hợp | Đang chạy |
| GP-4 | Stack `thi360-perf` dựng xong trên `cty` và kịch bản chạy thử 20 người đạt (thuộc `PERF-1`) | Chờ |
| GP-5 | `cty` được kiểm có Node 22, pnpm, Playwright (Chromium, WebKit) và kết quả ghi vào `project-profile.md` (Orchestrator, trước khi giao `WEB-3` và `PERF-1`). Thiếu thì `WEB-3` chạy trên `local` khi không có lane Android đang chạy | Chờ GP-1 |

`QA` (`UNI-2873`) của kế hoạch gốc nhận thêm phụ thuộc cứng `PERF-QA`; cổng G4 không đổi.

## A3. Đợt chạy được làm gì

Như mục A3 của kế hoạch gốc: lane được commit, push nhánh task, mở PR vào nhánh tích hợp; chỉ Orchestrator gộp PR task; cập nhật issue UniAI tới `in_review`, không đặt `done`. Thêm: dựng và gỡ stack `thi360-perf` trên `cty`. Không chạm `thi360-demo-*`, cơ sở dữ liệu demo, `uniwork-*`, `engram*`, `global_nginx`. Không lane nào chạy stack Docker trên `bro`. Kịch bản tải không bao giờ nhắm vào `thi360.zone17.click` hay `admin.thi360.zone17.click`.

## A4. Theo dõi

| Task | Issue |
| --- | --- |
| `PERF-1` | `UNI-2881` |
| `PERF-2` | `UNI-2882` |
| `PERF-3A` | `UNI-2883` |
| `PERF-3B` | `UNI-2898` |
| `PERF-4` | `UNI-2884` |
| `PERF-5` | `UNI-2885` |
| `AND-NET` | `UNI-2887` |
| `WEB-3` | `UNI-2896` |
| `IOS-NET` | `UNI-2897` |
| `PERF-QA` | `UNI-2899` |

Bằng chứng mỗi task: `reports/<TASK>/<TASK>-evidence.json` trong thư mục Run, kiểm bằng `verify-evidence.mjs --strict`.

## A5. Môi trường

Lệnh kiểm tra, phiên bản công cụ, quy tắc cách ly: `project-profile.md` của Run. Riêng cho phần này:

- k6 bản ghim trong `perf/README.md`, chạy từ `local` tới nginx của `thi360-perf` trên `cty`.
- **Cửa sổ đo:** một lần đo N ≥ 200 chỉ chạy khi lane đo giữ cả `locks/perf-stack.lock` và `mvn.lock` trên `cty` (không Testcontainers nào chạy), và Orchestrator đã báo các lane trên `local` dừng Gradle và máy ảo. Thứ tự lấy khóa: `mvn.lock` trước, `perf-stack.lock` sau. Trước mỗi lần đo ghi RTT và băng thông `local` ↔ `cty`. Trong cửa sổ đo không có dev stack e2e nào chạy trên `cty`; dev stack của `WEB-3` dùng compose project riêng và không publish cổng trùng với `thi360-perf`. Lần chạy khói N ≤ 50 không cần cửa sổ đo.
- Roster (`P2-D-80`): Lead, Advisor, Worker `claude-opus-5-5` mức medium; Tester `claude-sonnet-5-5` mức high; Reviewer `claude-opus-5-5` mức xhigh; khởi chạy bằng Orca worker, không dùng `agy`. Riêng `devin-mac` (`P2-D-83`): phiên chạy qua `omp` với mô hình devin/claude tương ứng từng vai; kiểm tên mô hình và mô hình dự phòng trong log phiên trước khi giao việc.
- Máy: `PERF-1`, `PERF-2`, `PERF-5`, `PERF-QA` trên `cty` (lane đo); `PERF-3A`, `PERF-3B`, `PERF-4`, `WEB-3` trên `cty` (Testcontainers và e2e nối tiếp qua `mvn.lock`); `AND-NET` trên `local`; `IOS-NET` trên `devin-mac`.

## A6. Nghiệm thu chung

Như mục A6 của kế hoạch gốc: `worker-principles.md` sạch, Tester và Reviewer độc lập trên cùng SHA, `verify-evidence.mjs --strict` thoát 0, CI của PR xanh, bình luận `[agent]` trên issue. Thêm:

- Dữ liệu định danh, token, mật khẩu tài khoản tải không xuất hiện trong log hay báo cáo đo.
- Mỗi thư viện hay công cụ mới (`micrometer-registry-prometheus`, k6, thư viện test nếu có) nêu lý do trong thân PR, theo RULES mục 7.

# Phần B: Quy ước

## B1. Hợp đồng quyết trước

- Biến môi trường: `THI360_DB_POOL_MAX`, `THI360_DB_POOL_TIMEOUT`, `THI360_S3_POOL_MAX`, `THI360_S3_POOL_ACQUIRE_TIMEOUT`, `THI360_METRICS_PORT`; biến sinh đề giữ tên hiện có.
- Tên số đo riêng dùng tiền tố `thi360_`; danh sách ở hợp đồng `PERF-4`. Kịch bản k6 và bảng Grafana dùng đúng các tên đó.
- Tự thử lại (R-3): 3 lần, chờ 2, 4, 8 giây, lệch tối đa 20%, khóa idempotency mới mỗi lần, chỉ với lượt `ABORTED` vì `GENERATION_BUSY`, bộ đếm theo chuỗi. Ba client và k6 dùng cùng tham số.
- Header tài sản: đúng R-5 của đặc tả.
- Đích scrape của stack đo (tên dịch vụ và cổng do `PERF-1` chốt trong `perf/README.md` trước khi `PERF-4` viết `prometheus.yml`): hai API và worker (cổng số đo), Keycloak (`KC_METRICS_ENABLED`, cổng quản trị), `nginx-prometheus-exporter` (từ `stub_status`), cAdvisor cho CPU từng container.
- Giao diện `perf/`: compose của `PERF-1` gắn sẵn `perf/observability/prometheus.yml`, `perf/observability/alerts.yml`, `perf/observability/grafana/` (PERF-1 để sẵn tệp rỗng hợp lệ); `PERF-4` chỉ sửa trong `perf/observability/**`.

## B2. Tệp dùng chung và vùng dễ xung đột

| Tệp hoặc vùng | Task sở hữu | Task khác được |
| --- | --- | --- |
| `backend/src/main/resources/application.yml`, `.env.example` | Mỗi task một khối: `PERF-4` (`thi360.metrics`), `PERF-3A` (`thi360.s3` pool), `PERF-3B` (`thi360.attempt.assets`), `PERF-2` (`spring.datasource`, `thi360.attempt.generation`), `PERF-5` (`thi360.outbox`, worker đóng bài) | Không sửa khối của task khác |
| `backend/.../shared/storage/**`, `AttemptAsset*`, `AttemptSolutionAsset*`, `QuestionAssetContent*` | `PERF-3A`, rồi `PERF-3B` | Không |
| `AttemptDeadlineWorker.java`, `AttemptOverdueCloser.java`, `OutboxRelay.java`, `AttemptFinishedHandler.java`, `AttemptGradingService.java` | `PERF-4` (chỉ thêm lời gọi ghi số đo), rồi `PERF-5` | Không |
| `GenerationExecutor.java` | `PERF-4` (số đo) | Không |
| `backend/pom.xml` | `PERF-4` (thư viện registry) và `PERF-3A` (execution Failsafe cho test bộ nhớ), mỗi task một vùng | Task gộp sau rebase |
| Khối `server.tomcat.mbeanregistry` và `management.metrics` của `application.yml` | `PERF-4` | Không |
| `SecurityProperties` (mặc định giới hạn đăng nhập) | `PERF-2` | Không |
| `AttemptGenerationProperties.java` | `PERF-2` | Không |
| `perf/k6/**`, `perf/seed/**`, `perf/stack/**`, `perf/README.md` | `PERF-1` | `PERF-2`, sau khi `PERF-1` gộp, sửa trong `perf/stack/docker-compose.perf.yml` đúng hai chỗ: anchor `x-backend` (`depends_on`) và các biến `THI360_DB_POOL_*`, biến sinh đề trong `x-backend-env`; `PERF-5` thêm biến thể hết giờ dồn dưới `perf/k6/scenarios/` và `perf/seed/deadline-align.*` |
| `perf/observability/**` | `PERF-4` | Không |
| `perf/reports/**` | Mỗi task một tệp riêng | Không sửa tệp của task khác |
| `packages/api-client/openapi.json`, `contracts/mobile/openapi-mobile.json` | `PERF-3B` | Không |
| `apps/android/**/feature/player/**`, `feature/richcontent/**`, `feature/attachments/**` | `AND-PLAYER` R3 tới khi GP-3 đạt | `AND-NET` chỉ bắt đầu sau GP-3 |
| `e2e/tests/attempt-start-busy.spec.ts` | `WEB-3` | Không |
| `ARCHITECTURE.md`, `PROGRESS.md`, `TASK.md` | `PERF-QA` | Không |

## B3. Quy tắc cả đợt

Không migration Flyway. Không đổi URL hay hợp đồng JSON của API. `/actuator/health` giữ nguyên trên cổng API. Mọi số đo trong báo cáo ghi kèm SHA, cấu hình máy, tệp tổng kết k6 gốc và ảnh chụp bảng Grafana.

# Phần C: Pipeline

## C1. Bảng phụ thuộc

Total weight: 54

| Task | Hard deps | Soft deps | Wave | Weight | Risk |
| --- | --- | --- | --- | --- | --- |
| PERF-1 | - | - | 1 | 8 | standard |
| PERF-3A | - | - | 1 | 7 | high |
| PERF-4 | - | - | 1 | 5 | high |
| WEB-3 | - | - | 1 | 3 | high |
| AND-NET | - | PERF-3B | 1 | 4 | high |
| IOS-NET | - | PERF-3B | 1 | 4 | high |
| PERF-3B | PERF-3A | - | 2 | 7 | high |
| PERF-2 | PERF-1, PERF-4 | - | 2 | 7 | high |
| PERF-5 | PERF-2 | - | 3 | 6 | high |
| PERF-QA | PERF-1, PERF-2, PERF-3A, PERF-3B, PERF-4, PERF-5, WEB-3, AND-NET, IOS-NET | - | 4 | 3 | standard |

Mọi task chờ GP-1 và GP-2; `AND-NET` chờ thêm GP-3; `PERF-2` chờ thêm GP-4. Tổng của kế hoạch này: 54 điểm (bản 5 thêm 1 điểm cho AC-57 ở `PERF-2`). Tổng của cả Run: 237 + 54 + 13 (yêu cầu thay đổi dấu điện tích) = 304 điểm.

## C2. Sơ đồ

```text
Sóng 1 ─ PERF-1 · PERF-3A · PERF-4 · WEB-3 · AND-NET · IOS-NET
Sóng 2 ─ PERF-3B ◄─ PERF-3A        PERF-2 ◄─ PERF-1, PERF-4
Sóng 3 ─ PERF-5 ◄─ PERF-2
Sóng 4 ─ PERF-QA ◄─ tất cả
Sau đó ─ QA (UNI-2873) của kế hoạch gốc ◄─ PERF-QA, AND-PLAYER R3
```

## C3. Đường găng và ưu tiên

- Đường găng: `PERF-1` → `PERF-2` → `PERF-5` → `PERF-QA` → `QA`.
- Bắt đầu trước: `PERF-1`, `PERF-4` (chặn sóng 2), `PERF-3A`.
- Số lane cùng lúc: `cty` tối đa 3 (một lane đo, hai lane backend hoặc web); `WEB-3` bắt đầu khi `cty` còn chỗ; `local` 1 lane Android; `devin-mac` 1.
- Ngân sách cửa sổ đo: mỗi lần đo N = 1000 dài khoảng 35 phút; tối thiểu 18 lần (`PERF-1` 2, `PERF-2` 4, `PERF-5` 6, `PERF-QA` 6), tức khoảng 10 giờ giữ `mvn.lock` trên `cty`. Orchestrator gom các cửa sổ đo thành khối liền nhau và báo trước cho các lane backend; lần đo nền của `PERF-1` chạy sau khi các lane backend nhả `mvn.lock`.

## C4. Phủ đặc tả

| ID đặc tả | Task |
| --- | --- |
| R-1 / AC-1, AC-2, AC-3, AC-4, AC-5, AC-6, AC-7, AC-8, AC-9 | PERF-1 |
| R-2 / AC-10, AC-11, AC-12, AC-55, AC-57 | PERF-2 |
| R-3 / AC-13, AC-14, AC-15, AC-16, AC-17, AC-18, AC-20 | WEB-3, AND-NET, IOS-NET |
| R-3 / AC-19 | AND-NET, IOS-NET |
| R-3 / AC-21 | PERF-1 (qua AC-7), PERF-QA |
| R-3 / AC-22 | PERF-2 |
| R-4 / AC-23, AC-24, AC-25, AC-26, AC-27, AC-28, AC-29 | PERF-3A |
| R-5 / AC-30, AC-31, AC-32, AC-33, AC-34 | PERF-3B |
| R-6 / AC-35, AC-36, AC-37, AC-38, AC-39, AC-40 | PERF-3B |
| R-7 / AC-41, AC-42, AC-43, AC-44, AC-45, AC-46 | PERF-4 (ảnh chụp của AC-46: PERF-QA) |
| R-8 / AC-47, AC-48, AC-49, AC-50, AC-56 | PERF-5 |
| R-8 / AC-51 | PERF-QA |
| R-9 / AC-52, AC-53 | AND-NET, IOS-NET |
| R-9 / AC-54 | PERF-3B |
| Mục 9 (ngưỡng) | PERF-QA |

# Phần D: Hợp đồng task

## PERF-1 · Kịch bản load test, môi trường đo và lần đo nền

**Spec:** R-1, AC-1, AC-2, AC-3, AC-4, AC-5, AC-6, AC-7, AC-8, AC-9; A-7

**Lane owner:** lead

**Domain shape:**

- Cấu hình kịch bản: `{ baseUrl, allowedHosts[], users, loginWindowSec, startWindowSec, examCode, bearerShare, rangeShare, scenario: 'standard' | 'deadline-burst' }`.
- Tổng kết: `{ sha, host, network: { rttMs, mbps }, steps: { <bước>: { count, errorsByStatus, p50, p95, p99 } }, generationBusy: { served, gaveUp }, startToInProgress, usesConsumedPerUser: { expected: 1, violations } }`.
- Nhịp client và nguồn: heartbeat 30 giây (`attempt-player/edit-session.ts:14`); lưu đáp án 800 ms, 2000 ms, vị trí 400 ms (`attempt-player/save-queue.ts:19-25`); màn chờ 1 giây (`preparing-screen.tsx:10-12`); giới hạn lưu 20 lần mỗi 10 giây, 429 kèm `Retry-After` (`AttemptSaveRateLimiter.java:51-52,80`); token 5 phút; gọi lại `state` 500 ms sau hạn (`attempt-player.tsx:985-994`).
- Dựng dữ liệu chỉ qua API quản trị, idempotent theo mã `perf-<n>` và mã bài thi: tài khoản bằng `POST /api/v1/admin/users` từng người (`mustChangePassword = false`; không dùng import XLSX để khỏi thêm thư viện); quyền dùng bằng `POST /api/v1/admin/classes`, `…/members`, `…/exam-assignments`, mỗi người 2 lượt; bài thi bằng chuỗi `admin/exams` → `structure/template` → `listing` → `check` → `publish` như `e2e/tests/helpers/attempt-fixtures.ts:204-281`; ảnh và audio tải qua API tài sản quản trị; số lượt còn lại đọc ở `attemptsLeft` của `prepare`. Tài khoản quản trị đầu tiên đến từ realm import của stack đo, mật khẩu lấy từ biến môi trường lúc dựng, không ghi vào repo.

**Deliverables:**

- `perf/k6/exam-session.js` và các mô-đun bước; `perf/seed/` (dựng dữ liệu của buổi thi chuẩn).
- `perf/stack/backend.Dockerfile`, `perf/stack/web-student.Dockerfile` (ảnh nền ghim bản; JRE có module `jdk.httpserver`; chỉ dùng cho stack đo, không phải cấu hình triển khai).
- Nguồn số đo của stack: Keycloak bật `KC_METRICS_ENABLED`, nginx có `stub_status` và `nginx-prometheus-exporter`, cAdvisor; mỗi thứ ghim bản và nêu lý do trong PR.
- `perf/stack/docker-compose.perf.yml` cho `thi360-perf`: nginx, một `web-student` (`next start` trên bản build), hai API, một worker, PostgreSQL, Redis, MinIO, Keycloak chạy `start`, Prometheus, Grafana; gắn sẵn `perf/observability/**`; cổng số đo không publish ra ngoài mạng của stack.
- `perf/README.md`: cách chạy, bản k6, danh sách cho phép, sai khác của môi trường đo (giới hạn đăng nhập theo IP).
- `perf/reports/2026-11-baseline.md` kèm tệp tổng kết gốc của các lần đo N = 1000.

**Owned paths:** `perf/k6/**`, `perf/seed/**`, `perf/stack/**`, `perf/README.md`, `perf/reports/2026-11-baseline.md`, tệp rỗng ban đầu dưới `perf/observability/`

**Out of scope:** sửa mã backend hay web; biến thể hết giờ dồn (`PERF-5`).

**Acceptance:**

- AC-1: người ảo đi đủ các bước với nhịp thật — evidence: chạy 20 người, tổng kết có mọi bước với `count > 0`, có bước làm mới token và bước `state` sau hạn
- AC-2: audio tải một lần, một phần theo `Range` — evidence: tổng kết có `audio_full`, `audio_range`
- AC-3: request đi qua nginx và proxy; một phần dùng Bearer — evidence: log nginx của lần chạy khói, tổng kết tách `cookie` và `bearer`
- AC-4: tổng kết đủ trường — evidence: test lược đồ tổng kết
- AC-5: dựng dữ liệu qua API, chạy lại không trùng — evidence: chạy công cụ hai lần, số tài khoản và bài thi không đổi
- AC-6: từ chối đích ngoài danh sách cho phép — evidence: chạy với `baseUrl` là tên miền demo, thoát khác 0 trước khi gửi request
- AC-7: mỗi người ảo mất đúng một lượt dùng — evidence: `usesConsumedPerUser.violations = 0` trong tổng kết lần đo nền
- AC-8: báo cáo lần đo nền — evidence: `perf/reports/2026-11-baseline.md`
- AC-9: mỗi ngưỡng đo hai lần, máy yên — evidence: báo cáo có hai tệp tổng kết, độ lệch, và ghi nhận khóa cửa sổ đo

**Impact outside the task:**

- Dịch vụ khác trên `cty` (`docker ps`) → danh sách container ngoài `thi360-perf` trước và sau lần đo không đổi [owner: this task]
- Lane backend trên `cty` (Testcontainers) → cửa sổ đo giữ `mvn.lock`; không lần đo nào bắt đầu khi khóa đang bị giữ [owner: this task]
- CI của repo (thư mục mới `perf/`) → `pnpm lint` và các workflow hiện có xanh trên PR [owner: this task]

**Test plan:**

- AC-1, AC-2, AC-3: chạy khói, `k6 run -e USERS=20 perf/k6/exam-session.js` trên `thi360-perf`
- AC-4: `node --test perf/k6/summary.test.mjs`
- AC-5: `node perf/seed/seed.mjs --users 50` chạy hai lần, so số lượng qua API quản trị
- AC-6: `node --test perf/k6/guard.test.mjs` và một lần chạy thật với đích bị chặn
- AC-7, AC-8, AC-9: hai lần `k6 run -e USERS=1000 perf/k6/exam-session.js` trong cửa sổ đo
- Regression: `docker ps --format '{{.Names}}'` trước và sau trên `cty`; `pnpm lint`
- Test data: tài khoản `perf-<n>` trong realm của `thi360-perf`; mật khẩu sinh lúc chạy, không ghi vào repo hay báo cáo
- Not tested: phần cứng triển khai thật (D-3); điểm thi sau một IP (Q-5)

**Design / references:** `UNI-2881`; đặc tả mục 4.8, 4.9, 5.

## PERF-3A · Tài sản đọc theo luồng từ kho

**Spec:** R-4, AC-23, AC-24, AC-25, AC-26, AC-27, AC-28, AC-29; D-10

**Lane owner:** lead

**Domain shape:**

- `ObjectStorage` thêm hai phương thức `default`: `Optional<StoredObject> open(String key)` và `Optional<StoredObject> openRange(String key, long start, long endInclusive)`, cài mặc định dựa trên `get` để các bản giả không vỡ; `S3ObjectStorage` ghi đè bằng `GetObject` có `Range`. `StoredObject(InputStream content, long length, long totalLength)` là `Closeable`.
- `QuestionAssetContentPort` thêm `Optional<AssetMeta> findMeta(...)` (MIME, độ dài, tên; không đọc byte) và `Optional<StoredObject> open(..., ByteRange)`; `loadContent` giữ cho `AudioDurationReader`.
- Controller tự phân tích `Range` (một đoạn, nhiều đoạn, sai cú pháp, ngoài độ dài) và tự đặt mã 200, 206, 416 cùng `Content-Range`.
- Thân phản hồi **đồng bộ** và **không phải kiểu `Resource`** (Spring tự cắt `Range` cho mọi thân `Resource` có mã 200): một kiểu `AssetBody` với `HttpMessageConverter` riêng chép từ `StoredObject` ra response, hoặc controller ghi thẳng vào `HttpServletResponse`. Không dùng `StreamingResponseBody`, để MockMvc của các IT hiện có vẫn đọc được thân.
- Luồng tới kho chỉ mở khi bắt đầu ghi thân và được đóng trên mọi đường, kể cả lỗi trước khi ghi.

**Deliverables:**

- Đọc theo luồng cho `AttemptAssetController`, `AttemptSolutionAssetController`; 200, 206 một đoạn, 416, `Range` nhiều đoạn → 200.
- Cấu hình pool HTTP của `S3Client` (`THI360_S3_POOL_MAX`, `THI360_S3_POOL_ACQUIRE_TIMEOUT`); cạn pool → 503.
- Lớp nền IT mới cho tài sản dùng MinIO thật và cổng HTTP thật (theo mẫu `ImportBatchMinioIT`, `webEnvironment = RANDOM_PORT`).

**Owned paths:** `backend/src/main/java/vn/unicom/thi360/shared/storage/**`, `backend/src/main/java/vn/unicom/thi360/attempt/api/AttemptAssetController.java`, `AttemptSolutionAssetController.java`, `backend/src/main/java/vn/unicom/thi360/attempt/application/AttemptAsset*.java`, `AttemptSolutionAsset*.java`, `backend/src/main/java/vn/unicom/thi360/questionbank/spi/QuestionAssetContentPort.java`, `backend/src/main/java/vn/unicom/thi360/questionbank/application/QuestionAssetContentAdapter.java`, khối `thi360.s3` của `application.yml`, `.env.example` (biến pool kho), cấu hình execution Failsafe cho test bộ nhớ trong `backend/pom.xml`, test tương ứng dưới `backend/src/test/**`

**Out of scope:** header cache và bộ đệm quyền (`PERF-3B`); `AdminQuestionAssetController`; đổi `EncryptedObjectStorage`.

**Acceptance:**

- AC-23: 200 đủ thân, khớp từng byte — evidence: `AttemptAssetStreamingMinioIT`
- AC-24: 206 đúng đoạn, chỉ đọc đoạn đó — evidence: `AttemptAssetStreamingMinioIT` (lớp bọc `ObjectStorage` đếm byte đọc)
- AC-25: 416 ngoài độ dài; sai cú pháp → 416 thân rỗng; nhiều đoạn → 200 và số byte đọc từ kho bằng đúng cỡ tệp — evidence: `AttemptAssetStreamingMinioIT` (ca 8 đoạn); các ca 416 hiện có trong `AttemptAudioAssetIT`, `AttemptAssetIT` chạy không sửa assert
- AC-26: heap 256 MB phục vụ 50 × 20 MB — evidence: `AttemptAssetMemoryIT` trong execution Failsafe riêng với `-Xmx256m`; client của test đọc rồi bỏ thân
- AC-27: ngắt giữa chừng thì luồng đóng, kết nối trả về — evidence: `AttemptAssetStreamingMinioIT` (client đóng socket; đếm luồng đang mở bằng lớp bọc)
- AC-28: pool kho cấu hình được; cạn pool trả 503 — evidence: `S3PoolConfigIT` (pool 2, ba request giữ luồng)
- AC-29: client 200 KB mỗi giây nhận trọn 20 MB — evidence: `AttemptAssetStreamingMinioIT` (client đọc có giới hạn tốc độ)

**Impact outside the task:**

- Bản giả `ObjectStorage` trong test (`InMemoryObjectStorage`, `QuestionAttachmentAdapterTests`, `QuestionImportCleanupIT`) → biên dịch và chạy không sửa, nhờ phương thức `default` [owner: this task]
- `AudioDurationReader` (dùng `loadContent`) → test hiện có của nó [owner: this task]
- IT tài sản và audio hiện có (MockMvc, kho trong bộ nhớ) → kỳ vọng mã trả về, thân và header `Range` không đổi, trừ ca `Range` nhiều đoạn nếu có (ghi rõ trong PR); `PERF-3A` không đổi `Cache-Control` [owner: this task]
- Proxy web chuyển tiếp `Range`, 206 → `pnpm --filter @thi360/web-kit test`; e2e audio của web học viên [owner: this task]
- Tài sản web quản trị và nơi dùng `ObjectStorage.get` khác → `./mvnw -B -ntp verify` toàn bộ [owner: this task]
- Luật hai lần nghe (`AttemptAudioService`) → bộ IT audio hiện có [owner: this task]

**Test plan:**

- AC-23, AC-24, AC-25, AC-27, AC-29: `AttemptAssetStreamingMinioIT`, tích hợp với MinIO và cổng HTTP thật, `cd backend && ./mvnw -B -ntp verify -Dit.test=AttemptAssetStreamingMinioIT -Dtest=None -Dsurefire.failIfNoSpecifiedTests=false`
- AC-26: `AttemptAssetMemoryIT`, `cd backend && ./mvnw -B -ntp verify -Passet-memory-it`
- AC-28: `S3PoolConfigIT`, cùng dạng lệnh với `-Dit.test=S3PoolConfigIT`
- Regression: `cd backend && ./mvnw -B -ntp verify`; `pnpm --filter @thi360/web-kit test`; e2e web học viên phần audio và ảnh (Chromium trong CI, WebKit chạy tại lane)
- Risk tests: quyền của mọi ca từ chối hiện có trên đường đọc theo luồng; đóng luồng khi lỗi giữa chừng; red-first: AC-26 (mã hiện tại hết bộ nhớ), AC-24
- Test data: Testcontainers MinIO, tệp sinh trong test
- Not tested: Safari thật

**Design / references:** `UNI-2883`; đặc tả mục 4.3.

## PERF-3B · Cache ảnh và kiểm quyền tài sản rẻ

**Spec:** R-5, AC-30, AC-31, AC-32, AC-33, AC-34; R-6, AC-35, AC-36, AC-37, AC-38, AC-39, AC-40; R-9 AC-54; D-7

**Lane owner:** lead

**Domain shape:**

- Khóa Redis `attempt:{attemptId}:part:{partId}:assets` → tập `assetId` (không lưu loại); tính bằng đúng `collectStudentVisibleAssets(…, null, out)` trên các câu trong phạm vi của phần; bất biến; chỉ ghi khi phần ở `OPEN` hoặc `CLOSED`; TTL theo AC-40.
- Mỗi request: đọc lượt và các phần từ cơ sở dữ liệu → danh sách phần đang thấy → hợp các tập; thiếu tập nào thì tính tập đó từ cơ sở dữ liệu rồi ghi. Không có lệnh xóa khóa ở bất kỳ đâu.
- `CachePolicy = NoStore | PrivateMaxAge(seconds)`; hạn lấy từ phần sớm nhất trong các phần đang thấy có chứa tài sản.
- Thứ tự mỗi request: (1) có dòng `attempt_audio_play` thì đi nhánh audio như hiện nay; (2) không thì kiểm tập; (3) `findMeta`, MIME `audio/*` thì 404; (4) cuối cùng mới `open`.
- Truy cập bộ đệm có giới hạn 200 ms; lỗi hoặc quá hạn → đường cơ sở dữ liệu.

**Deliverables:**

- Header cache theo R-5; bộ đệm tập tài sản theo phần; kiểm MIME audio bằng `findMeta` trước khi đọc.
- Khối `thi360.attempt.assets` (`max-age` trần, TTL không hạn, hạn truy cập bộ đệm).
- OpenAPI web và mobile mô tả header, 206, 416 của endpoint tài sản.
- Tệp mẫu `contracts/mobile/api/attempts-detail-200-aborted-generation-busy.json`, có trong `index.json` và do một IT backend chứng nhận, để hai app dùng cho test tự thử lại.

**Owned paths:** `backend/src/main/java/vn/unicom/thi360/attempt/api/AttemptAssetController.java`, `backend/src/main/java/vn/unicom/thi360/attempt/application/AttemptAsset*.java`, khối `thi360.attempt.assets` của `application.yml`, `packages/api-client/openapi.json`, `contracts/mobile/openapi-mobile.json`, `contracts/mobile/api/attempts-detail-200-aborted-generation-busy.json`, `contracts/mobile/api/index.json`, test tương ứng dưới `backend/src/test/**` (gồm IT chứng nhận tệp mẫu)

**Out of scope:** ảnh lời giải (giữ `no-store`); xóa bộ đệm trình duyệt khi đăng xuất.

**Acceptance:**

- AC-30: lượt `IN_PROGRESS` trả `private, max-age=S` theo hạn sớm nhất, trần 3600 — evidence: `AttemptAssetCacheHeaderIT`
- AC-31: lượt đã kết thúc trả `max-age=300` — evidence: `AttemptAssetCacheHeaderIT`
- AC-32: audio và ảnh lời giải `no-store` — evidence: `AttemptAssetCacheHeaderIT`
- AC-33: hạn dưới 1 giây → `no-store` — evidence: `AttemptAssetCacheHeaderIT` (đồng hồ giả)
- AC-34: phản hồi lỗi không cho cache — evidence: `AttemptAssetCacheHeaderIT`
- AC-35: request thứ hai không gọi kho câu và snapshot — evidence: `AttemptAssetAuthzCacheIT` (`@MockitoSpyBean` trên `AttemptItemRepository` và `QuestionSourcePort`)
- AC-36: kỳ vọng cho phép hay từ chối của mọi ca hiện có giữ nguyên — evidence: `AttemptAssetIT`, `AttemptAudioAssetIT`; PR liệt kê từng dòng đã sửa, chỉ thuộc hai loại được phép (assert `Cache-Control` tại `AttemptAssetIT.java:97,113`; phần dựng `in_scope` tại `:373-380`, `:798-807`); `AttemptItemInScopeImmutableTest`
- AC-37: audio không có lượt nghe → 404 trước khi đọc byte — evidence: `AttemptAssetAuthzCacheIT` (lớp bọc `ObjectStorage` khẳng định `open` và `get` không được gọi), trên cả hai đường, gồm ca audio nhúng trong HTML đề
- AC-38: tập theo phần; phần vừa `OPEN` được phép ngay; phần `PENDING` không có tập — evidence: `AttemptAssetAuthzCacheIT` (lượt tính giờ theo phần)
- AC-39: bộ đệm lỗi, hỏng, quá 200 ms → tính từ cơ sở dữ liệu, không cho phép mù — evidence: `AttemptAssetAuthzCacheIT` với bean bộ đệm giả ném lỗi, trả rác, treo
- AC-40: TTL đúng — evidence: `AttemptAssetAuthzCacheIT` (đọc TTL)
- AC-54: OpenAPI mô tả header, 206, 416; lệch chỉ ở endpoint tài sản — evidence: test lệch OpenAPI hiện có và `git diff --stat` của hai tệp

**Impact outside the task:**

- Trình duyệt giữ ảnh qua proxy (`proxy.ts` giữ `Cache-Control`, ghi đè `no-store` khi vừa làm mới cookie) → e2e: chuyển câu rồi quay lại, ảnh không được tải lại từ mạng [owner: this task]
- Client sinh từ OpenAPI (`packages/api-client`, Android `generateMobileOpenApiClient`, iOS) → `pnpm --filter @thi360/api-client build`; biên dịch Android và iOS [owner: AND-NET] [owner: IOS-NET]
- `MobileFixtureInventoryTest`, `MobileAttemptFixturesIT`, `MobileAttemptContentFixturesIT` → tệp mẫu mới có trong `index.json` và có IT chứng nhận; máy chủ giả của hai app (`ContractFakeServer.kt`, `FakeAttemptServer.swift`) đọc `index.json` không vỡ [owner: this task] [owner: AND-NET] [owner: IOS-NET]
- Đặc tả cổng thi R-177, A-49 → ghi chú trong `ARCHITECTURE.md` [owner: PERF-QA]
- Bộ nhớ Redis thêm khóa theo phần → ước lượng cỡ trong PR; số đo Redis ở lần đo cuối [owner: PERF-QA]

**Test plan:**

- AC-30, AC-31, AC-32, AC-33, AC-34: `AttemptAssetCacheHeaderIT`, tích hợp, `cd backend && ./mvnw -B -ntp verify -Dit.test=AttemptAssetCacheHeaderIT -Dtest=None -Dsurefire.failIfNoSpecifiedTests=false`
- AC-35, AC-37, AC-38, AC-39, AC-40: `AttemptAssetAuthzCacheIT`, cùng dạng lệnh
- AC-36: `cd backend && ./mvnw -B -ntp verify -Dit.test='AttemptAssetIT,AttemptAudioAssetIT' -Dtest=None -Dsurefire.failIfNoSpecifiedTests=false`
- AC-54: `cd backend && ./mvnw -B -ntp verify` (bước kiểm lệch OpenAPI), `git diff --stat`
- Regression: `cd backend && ./mvnw -B -ntp verify`; e2e web học viên phần ảnh
- Risk tests: đua giữa mở phần và request tài sản (hai luồng); tài sản nằm ở hai phần; lượt của người khác trên đường có bộ đệm; red-first: AC-35, AC-37
- Test data: Testcontainers
- Not tested: nothing left out

**Design / references:** `UNI-2883`; đặc tả mục 4.3, 5.

## PERF-4 · Số đo Prometheus và bảng theo dõi

**Spec:** R-7, AC-41, AC-42, AC-43, AC-44, AC-45, AC-46; D-9

**Lane owner:** lead

**Domain shape:**

- Cổng số đo: một `com.sun.net.httpserver.HttpServer` (JDK) do một bean khởi tạo khi `thi360.metrics.port` có giá trị, dùng chung cho profile `api` và `worker`; handler kiểm đúng đường `/metrics` và phương thức `GET` rồi gọi `PrometheusMeterRegistry.scrape()`; đường khác 404, phương thức khác 405. Actuator không đổi.
- Số đo riêng: `thi360_generation_queue_size`, `thi360_generation_active`, `thi360_generation_rejected_total`, `thi360_generation_duration_seconds`, `thi360_attempt_closed_total{source="request|worker"}`, `thi360_attempt_close_lag_seconds`, `thi360_outbox_pending{topic}`, `thi360_outbox_oldest_age_seconds{topic}`, `thi360_grading_duration_seconds`, `thi360_s3_pool_leased`, `thi360_s3_pool_pending`. HTTP (histogram bật cho endpoint phòng thi và đăng nhập), Hikari, Tomcat, JVM, Lettuce dùng tên chuẩn của Micrometer; `MeterFilter` bỏ nhãn địa chỉ. Số luồng Tomcat đang bận cần `server.tomcat.mbeanregistry.enabled: true`; histogram bật bằng `management.metrics.distribution` hoặc `MeterFilter`.

**Deliverables:**

- `micrometer-registry-prometheus`; bean cổng số đo; số đo riêng; `MeterFilter`.
- `perf/observability/prometheus.yml`, `alerts.yml`, `grafana/exam.json`.

**Owned paths:** `backend/pom.xml` (thư viện registry), khối `thi360.metrics`, `server.tomcat.mbeanregistry`, `management.metrics` của `application.yml`, `.env.example` (`THI360_METRICS_PORT`), `backend/src/main/java/vn/unicom/thi360/shared/metrics/**`, lời gọi ghi số đo trong `GenerationExecutor.java`, `AttemptDeadlineWorker.java`, `AttemptOverdueCloser.java`, `OutboxRelay.java`, `AttemptGradingService.java`, `S3ObjectStorage.java` (chỉ gắn số đo pool, sau khi `PERF-3A` gộp hoặc qua `MetricPublisher` không đụng mã của 3A), test tương ứng, `perf/observability/**`

**Out of scope:** cảnh báo gửi ra kênh ngoài; số đo nghiệp vụ ngoài phòng thi; đổi `SecurityConfig`.

**Acceptance:**

- AC-41: API và worker xuất số đo trên `THI360_METRICS_PORT`; không đặt thì không mở cổng — evidence: `MetricsListenerIT` (hai ngữ cảnh: `api`, `worker`)
- AC-42: cổng số đo chỉ trả `GET /metrics` — evidence: `MetricsListenerIT` (`/api/v1/me`, `/actuator/health`, `/metrics/x`, `/metricsx`, `/` → 404; `POST /metrics` → 405)
- AC-43: cổng API không trả 200 cho `/actuator/prometheus`; `/actuator/health` giữ nguyên — evidence: `MetricsListenerIT`
- AC-44: đủ các nhóm số đo — evidence: `MetricsListenerIT` (tìm từng tên sau một lượt thi mẫu, có đóng lượt và chấm)
- AC-45: nhãn không chứa định danh — evidence: `MetricsListenerIT` (không nhãn nào khớp mẫu UUID, IPv4, tên máy Redis)
- AC-46: bảng và cảnh báo nạp được — evidence: `promtool check rules perf/observability/alerts.yml`; Grafana của `thi360-perf` nạp bảng không lỗi; Prometheus của `thi360-perf` thấy mọi đích `up == 1` (ảnh chụp đủ nhóm: `PERF-QA`)

**Impact outside the task:**

- Kiểm tra sức khỏe của e2e, CI, demo (`/actuator/health` trên cổng API) → không đổi; `e2e/playwright.config.ts` chạy nguyên [owner: this task]
- Bảo mật (`SecurityConfig`) → không sửa; IT bảo mật hiện có [owner: this task]
- Hiệu năng của các lời gọi ghi số đo trên đường nóng (lưu đáp án, heartbeat) → không thêm truy vấn; số đo outbox lấy bằng một câu đếm theo chu kỳ trên worker, không theo request [owner: this task]
- Stack demo → ghi vào `PROGRESS.md` rằng cổng số đo tắt khi chưa đặt biến [owner: PERF-QA]
- `S3ObjectStorage.java` cùng sở hữu với `PERF-3A` → gắn số đo qua `MetricPublisher` trong lớp cấu hình riêng; nếu buộc sửa tệp thì chờ `PERF-3A` gộp [owner: this task]

**Test plan:**

- AC-41, AC-42, AC-43, AC-44, AC-45: `MetricsListenerIT`, tích hợp, `cd backend && ./mvnw -B -ntp verify -Dit.test=MetricsListenerIT -Dtest=None -Dsurefire.failIfNoSpecifiedTests=false`
- AC-46: `promtool check rules perf/observability/alerts.yml`; nạp bảng trên `thi360-perf` (sau GP-4) hoặc trên một Grafana chạy tạm
- Regression: `cd backend && ./mvnw -B -ntp verify`
- Risk tests: cổng số đo không phục vụ đường nào khác; khởi động khi cổng đã bị chiếm thì dừng với thông báo rõ; red-first: AC-42, AC-43
- Test data: Testcontainers
- Not tested: nothing left out

**Design / references:** `UNI-2884`; đặc tả mục 4.4, 4.7.

## WEB-3 · Web học viên tự thử lại khi sinh đề bận

**Spec:** R-3, AC-13, AC-14, AC-15, AC-16, AC-17, AC-18, AC-20

**Lane owner:** lead

**Domain shape:**

- `AutoRetryChain = { used: 0..3 }`; hàm thuần `nextAutoRetry(chain, abortReason, random)` trả `{ kind: 'retry', delayMs, chain } | { kind: 'give-up' } | { kind: 'not-eligible' }`.
- Chuỗi sống ngoài component gắn với mã lượt: ở `prepare-view` cho luồng bắt đầu; ở màn làm bài, truyền qua lần chuyển trang sang mã lượt mới (trạng thái điều hướng hoặc kho cấp phiên của trang), không lưu vào `localStorage`.

**Deliverables:**

- Tự thử lại ở màn chờ sau khi bấm bắt đầu và màn chờ trong màn làm bài; hủy khi rời luồng hoặc đăng xuất.

**Owned paths:** `apps/web-student/src/features/attempt-prepare/**`, phần màn chờ và chuyển lượt trong `apps/web-student/src/features/attempt-player/**`, test tương ứng, `e2e/tests/attempt-start-busy.spec.ts`

**Out of scope:** đổi câu chữ, giao diện màn lỗi; phần ở `GENERATION_FAILED` (`part-choice-view.tsx`).

**Acceptance:**

- AC-13: `GENERATION_BUSY` thì tự bắt đầu lại, chờ 2, 4, 8 giây, màn chờ giữ trạng thái đang hiện — evidence: test đơn vị và thành phần với đồng hồ giả
- AC-14: chuỗi qua ba mã lượt vẫn dừng ở lần 3, kể cả khi component mount lại — evidence: test thành phần (ba mã lượt, mount lại)
- AC-15: hết 3 lần thì hiện màn lỗi; bấm thử lại mở chuỗi mới — evidence: test thành phần
- AC-16: lý do khác không tự thử lại — evidence: test đơn vị theo từng `abortReason`
- AC-17: lời gọi bắt đầu lỗi thì dừng và hiện lỗi bắt đầu hiện có — evidence: test thành phần (mạng, 409, 500)
- AC-18: rời luồng hoặc đăng xuất thì không còn lời gọi — evidence: test thành phần (unmount giữa lúc chờ)
- AC-20: mỗi lần gửi `Idempotency-Key` mới — evidence: e2e `attempt-start-busy` (chặn `start` và `state` bằng `page.route`: bận, bận, thành công; đúng 3 lời gọi với 3 khóa khác nhau)

**Impact outside the task:**

- Thử lại bằng nút và các lý do hủy khác (`preparing-screen.tsx`) → test hiện có của `attempt-prepare` chạy không sửa assert [owner: this task]
- Màn làm bài: chọn phần, sinh phần sau, chuyển lượt (`attempt-player.tsx:1569-1592`) → test hiện có của `attempt-player` [owner: this task]
- Bộ e2e dùng chung một backend → spec mới chỉ chặn route trong trình duyệt, không đổi cấu hình backend của bộ e2e [owner: this task]

**Test plan:**

- AC-13, AC-14, AC-15, AC-16, AC-17, AC-18: test đơn vị và thành phần, `pnpm --filter web-student test -- attempt-prepare attempt-player`
- AC-20: e2e, `pnpm --filter e2e exec playwright test attempt-start-busy`
- Regression: `pnpm --filter web-student test`, `pnpm --filter web-student typecheck`, `pnpm --filter web-student build`
- Risk tests: bấm thử lại bằng tay trong lúc chuỗi đang chờ không tạo hai lời gọi; red-first: AC-14, AC-15
- Test data: route giả trong Playwright; không cần ép backend bận
- Not tested: số lượt dùng bị trừ (kiểm bằng lần đo của `PERF-1`)

**Design / references:** đặc tả mục 4.5; `DESIGN.md` (không đổi).

## AND-NET · Android: tự thử lại và tương thích cách phục vụ tài sản mới

**Spec:** R-3 (AC-13, AC-14, AC-15, AC-16, AC-17, AC-18, AC-19, AC-20), R-9 (AC-52, AC-53)

**Lane owner:** lead

**Domain shape:**

- `AutoRetryPolicy(maxAttempts = 3, delays = [2s, 4s, 8s], jitter = 0.2)`; `AutoRetryChain` giữ ở tầng sống qua việc thay mã lượt (ViewModel của luồng bắt đầu; với màn làm bài, truyền qua `onReplaceAttempt` và tham số route); `WaitingRetry` thêm trạng thái `AutoRetrying(used)`.

**Deliverables:**

- Tự thử lại ở `feature/prepare/waiting` và ở nơi màn làm bài dùng `AttemptWaitingScreen`; hủy theo vòng đời; vào nền thì dừng.
- Test tương thích header mới cho ảnh và audio (test tự dựng phản hồi, không cần tệp mẫu mới).

**Owned paths:** `apps/android/app/src/main/java/vn/unicom/thi360/feature/prepare/**`; phần gọi `AttemptWaitingScreen` trong `feature/player/PlayerScreen.kt` và tham số chuyển lượt trong `shell/routes/AttemptRoutes.kt` (chỉ sau GP-3); test của `feature/prepare/**`; test mới dưới `feature/richcontent/assets/**` và `feature/attachments/**` (chỉ thêm test)

**Out of scope:** bộ đệm HTTP trên đĩa, phát audio theo `Range` (D-6); mọi thay đổi khác trong `feature/player/**`.

**Acceptance:**

- AC-13, AC-15, AC-16, AC-17, AC-18: như đặc tả — evidence: `WaitingAutoRetryTest`, `PrepareViewModelAutoRetryTest`
- AC-14: chuỗi qua ba mã lượt, kể cả qua `onReplaceAttempt`, dừng ở lần 3 — evidence: `AutoRetryChainTest`, `PlayerWaitingAutoRetryTest`
- AC-19: vào nền thì dừng; quay lại hiện màn lỗi có nút thử lại — evidence: `WaitingAutoRetryLifecycleTest`
- AC-20: bốn lời gọi bắt đầu với bốn khóa khác nhau khi ba lần bận rồi thành công — evidence: `StartCommandAutoRetryTest` (MockWebServer theo tệp mẫu `attempts-detail-200-aborted-generation-busy.json` của `PERF-3B`; trước khi `PERF-3B` gộp, test dựng phản hồi bằng cách đổi `abortReason` của tệp mẫu `aborted` hiện có như `WaitingScreenTest` đang làm)
- AC-52: `max-age` không làm app ghi đĩa; bộ đệm bộ nhớ vẫn bị xóa — evidence: `AttemptAssetSourceCacheHeaderTest`
- AC-53: luồng nghe audio không đổi với phản hồi mới — evidence: `AttemptAudioGatewayHeaderTest`

**Impact outside the task:**

- Thử lại bằng nút, các lý do hủy khác → `WaitingPollerTest`, `WaitingRetryTest`, `StartCommandTest` chạy không sửa assert [owner: this task]
- Màn làm bài và route lượt thi (`PlayerScreen.kt`, `AttemptRoutes.kt`) → bộ test `feature/player` và test điều hướng hiện có [owner: this task]
- Ảnh Roborazzi của màn chờ → không ảnh nào đổi [owner: this task]
- Client sinh từ OpenAPI mobile sau `PERF-3B` → `./gradlew :app:generateMobileOpenApiClient :app:assembleDevDebug` trên nhánh tích hợp đã có `PERF-3B` trước khi báo xong [owner: this task]

**Test plan:**

- AC-13, AC-14, AC-15, AC-16, AC-17, AC-18, AC-19, AC-20, AC-52, AC-53: `cd apps/android && ./gradlew :app:testDevDebugUnitTest --tests '*AutoRetry*' --tests '*CacheHeader*' --tests '*AudioGatewayHeader*'`
- Regression: `./gradlew :app:testDevDebugUnitTest :app:testDemoDebugUnitTest :app:lintDevDebug`
- Risk tests: bấm thử lại bằng tay trong lúc chuỗi đang chờ; xoay màn hình giữa chuỗi không đặt lại bộ đếm; red-first: AC-14, AC-15
- Test data: tệp mẫu hiện có trong `contracts/mobile/api/`
- Not tested: máy thật

**Design / references:** `UNI-2887`; đặc tả mục 4.5, 4.6.

## IOS-NET · iOS: tự thử lại và tương thích cách phục vụ tài sản mới

**Spec:** R-3 (AC-13, AC-14, AC-15, AC-16, AC-17, AC-18, AC-19, AC-20), R-9 (AC-52, AC-53)

**Lane owner:** lead

**Domain shape:**

- `AutoRetryPolicy(maxAttempts: 3, delays: [2, 4, 8], jitter: 0.2)`; `AutoRetryChain` do đối tượng sống qua việc thay mã lượt giữ; `WaitingRetry` thêm ca `.autoRetrying(used:)`.

**Deliverables:**

- Tự thử lại ở `Features/Prepare/Waiting` và nơi `PlayerView` dùng `AttemptWaitingView`; hủy khi view biến mất; vào nền thì dừng.
- Test tương thích header mới; các test đang giả phản hồi `private, no-store` có thêm ca `private, max-age`.

**Owned paths:** `apps/ios/Thi360/Features/Prepare/**`; phần dùng `AttemptWaitingView` trong `apps/ios/Thi360/Features/Player/PlayerView.swift`; test dưới `apps/ios/Thi360Tests/**` của Prepare, Player (màn chờ), RichContent assets và audio

**Out of scope:** `URLCache`, phát audio theo luồng (D-6).

**Acceptance:**

- AC-13, AC-15, AC-16, AC-17, AC-18: như đặc tả — evidence: `WaitingAutoRetryTests`, `PrepareViewModelAutoRetryTests`
- AC-14: chuỗi qua ba mã lượt dừng ở lần 3 — evidence: `AutoRetryChainTests`
- AC-19: vào nền thì dừng; quay lại hiện màn lỗi — evidence: `WaitingAutoRetryLifecycleTests`
- AC-20: bốn lời gọi với bốn khóa khác nhau — evidence: `StartCommandAutoRetryTests` (`URLProtocol` giả theo tệp mẫu `attempts-detail-200-aborted-generation-busy.json` của `PERF-3B`)
- AC-52: không ghi `URLCache`; bộ đệm bộ nhớ bị xóa như cũ — evidence: `AttemptAssetSourceCacheHeaderTests`
- AC-53: luồng nghe audio không đổi — evidence: `AttemptAudioHeaderTests`

**Impact outside the task:**

- Thử lại bằng nút, các lý do hủy khác → `WaitingPollerTests`, `WaitingRetryTests` chạy không sửa assert [owner: this task]
- Màn làm bài (`PlayerView.swift`) → bộ test Player hiện có [owner: this task]
- Ảnh chụp màn chờ → không ảnh nào đổi [owner: this task]
- Client sinh từ OpenAPI mobile sau `PERF-3B` → build scheme `Thi360Dev` trên nhánh tích hợp đã có `PERF-3B` trước khi báo xong [owner: this task]

**Test plan:**

- AC-13, AC-14, AC-15, AC-16, AC-17, AC-18, AC-19, AC-20, AC-52, AC-53: `cd apps/ios && xcodegen generate && xcodebuild test -project Thi360.xcodeproj -scheme Thi360Dev -derivedDataPath DerivedData -destination '<đích máy ảo theo project-profile.md>' -only-testing:Thi360Tests/WaitingAutoRetryTests -only-testing:Thi360Tests/PrepareViewModelAutoRetryTests -only-testing:Thi360Tests/AutoRetryChainTests -only-testing:Thi360Tests/WaitingAutoRetryLifecycleTests -only-testing:Thi360Tests/StartCommandAutoRetryTests -only-testing:Thi360Tests/AttemptAssetSourceCacheHeaderTests -only-testing:Thi360Tests/AttemptAudioHeaderTests`
- Regression: toàn bộ `xcodebuild test` của scheme `Thi360Dev` với cùng `-derivedDataPath` và `-destination`
- Risk tests: bấm thử lại bằng tay trong lúc chuỗi đang chờ; red-first: AC-14, AC-15
- Test data: tệp mẫu hiện có trong `contracts/mobile/api/`
- Not tested: máy thật

**Design / references:** đặc tả mục 4.5, 4.6; `hosts-devin-mac.md` của Run.

## PERF-2 · Pool kết nối và sức chứa sinh đề

**Spec:** R-2, AC-10, AC-11, AC-12, AC-55, AC-57; R-3 AC-22; D-11, D-12

**Lane owner:** lead

**Domain shape:**

- `spring.datasource.hikari.maximum-pool-size: ${THI360_DB_POOL_MAX:<mặc định>}`, `connection-timeout: ${THI360_DB_POOL_TIMEOUT:<mặc định>}`; lớp kiểm cấu hình lúc khởi động cho hai biến này. Mặc định của `threads`, `queue-capacity` sửa ở `AttemptGenerationProperties` và `application.yml`; hành vi thay giá trị không dương giữ nguyên. Mặc định `loginPerIpLimit` trong `SecurityProperties` từ 20 lên 100.

**Deliverables:**

- Cấu hình pool và kiểm lúc khởi động; mặc định sinh đề mới; mặc định giới hạn đăng nhập theo IP 100 lần mỗi phút.
- `perf/reports/2026-11-tuning.md`: các lần đo trước và sau, `hikaricp_connections_pending` ở pha bắt đầu, công thức tổng kết nối, khuyến nghị số bản API, worker, web.
- Mục cấu hình trong `README.md`, `.env.example`.
- Đồng bộ mã quyền an toàn khi nhiều tiến trình khởi động cùng lúc (`UNI-2905`). Trong giao dịch hiện có của `PermissionCatalogSync.sync()`, câu lệnh đầu tiên (trước `findAll()`) đặt `lock_timeout` 60 giây cho giao dịch (`set_config('lock_timeout', '60s', true)`), rồi lấy khóa tư vấn cấp giao dịch dạng hai khóa theo quy ước repo: `pg_advisory_xact_lock(hashtext('identity.permission_catalog'), hashtext('sync'))`, gọi kiểu `jdbc.query(sql, rs -> null)` như `ClassMemberLock`. Thử `pg_try_advisory_xact_lock` trước; nếu chưa được thì ghi một dòng log INFO "đang chờ tiến trình khác đồng bộ mã quyền" rồi mới gọi bản chờ. Giữ mức cô lập READ COMMITTED; không chuyển sang `@Transactional` trên `sync()` (lời tự gọi từ `afterSingletonsInstantiated()` đi vòng qua proxy). Giá trị khóa giữ nguyên qua mọi bản phát hành, ghi chú điều này trong mã. Không đổi nội dung danh mục quyền hay gán quyền.
- Stack đo: trong `perf/stack/docker-compose.perf.yml`, thay `depends_on: api-1 healthy` của anchor `x-backend` bằng đúng bốn điều kiện mà `api-1` đang chờ (`postgres`, `redis`, `minio` khỏe; `keycloak-init` xong), để ba tiến trình backend khởi động cùng lúc; sửa chú thích cạnh đó (Flyway tự khóa, trước đây chỉ `sync()` chưa an toàn).

**Owned paths:** khối `spring.datasource` và `thi360.attempt.generation` của `application.yml`, `.env.example` (biến pool cơ sở dữ liệu), `README.md` (mục cấu hình), gói mới `backend/src/main/java/vn/unicom/thi360/shared/config/**`, `backend/src/main/java/vn/unicom/thi360/attempt/application/AttemptGenerationProperties.java`, mặc định `loginPerIpLimit` trong `SecurityProperties.java` (đường dẫn theo gói bảo mật hiện có), test tương ứng, cấu hình pool cho profile test, `perf/reports/2026-11-tuning.md`, `backend/src/main/java/vn/unicom/thi360/identity/application/PermissionCatalogSync.java`, IT mới `backend/src/test/java/vn/unicom/thi360/identity/PermissionCatalogSyncConcurrencyIT.java`, và trong `perf/stack/docker-compose.perf.yml` sau khi `PERF-1` gộp: anchor `x-backend` (`depends_on`) cùng các biến pool và sinh đề trong `x-backend-env`

**Out of scope:** đổi thuật toán sinh đề; hàng chờ bền; cho worker nhận việc sinh đề; đổi danh mục quyền hay mô hình RBAC.

**Acceptance:**

- AC-10: biến môi trường vào đúng pool; mặc định ghi trong `.env.example` — evidence: `DataSourcePoolConfigIT`
- AC-11: giá trị không phải số dương thì dừng khởi động, thông báo nêu tên biến; biến sinh đề giữ hành vi cũ — evidence: `DataSourcePoolConfigTest` (ngữ cảnh khởi động lỗi), `GenerationExecutorTest` hiện có và `AttemptGenerationPropertiesTest` mới
- AC-12: tài liệu có công thức; báo cáo có `hikaricp_connections_pending` — evidence: `README.md`, `perf/reports/2026-11-tuning.md`
- AC-55: mặc định 100 lần mỗi phút mỗi IP; lần thứ 101 bị từ chối — evidence: `LoginRateLimitDefaultIT`
- AC-57: nhiều tiến trình khởi động cùng lúc trên cơ sở dữ liệu thiếu mã quyền đều thành công; bảng mã quyền và gán quyền của vai trò giống hệt một lần chạy đơn — evidence: `PermissionCatalogSyncConcurrencyIT` kèm log của lần chạy đỏ trên SHA gốc; một lần `up` của `thi360-perf` trên cơ sở dữ liệu trống, log cho thấy ba tiến trình vào Flyway trong cùng vài giây và đều khỏe
- AC-22: buổi thi chuẩn đạt ngưỡng sinh đề của mục 9 — evidence: hai tệp tổng kết k6 và số đo `thi360_generation_rejected_total` trong báo cáo

**Impact outside the task:**

- Bộ IT backend (nhiều ngữ cảnh Spring, mỗi ngữ cảnh một pool; Testcontainers PostgreSQL 100 kết nối) → `./mvnw -B -ntp verify` toàn bộ không có "too many clients"; pool nhỏ cho profile test [owner: this task]
- Stack dev (`infra/docker-compose.yml`, Keycloak chung máy PostgreSQL) và e2e → mặc định mới với hai bản không vượt 100 kết nối theo công thức; e2e chạy xanh trong CI [owner: this task]
- Stack demo → ghi chú trong `PROGRESS.md` [owner: PERF-QA]
- Bộ nhớ khi sinh đề song song nhiều hơn → heap trong lần đo ghi vào báo cáo [owner: this task]
- Giới hạn đăng nhập trong bộ e2e (`e2e/playwright.config.ts:70-73` đang tự nâng) và các IT giới hạn tốc độ hiện có → chạy xanh; IT nào khẳng định mặc định 20 thì sửa theo AC-55 và ghi rõ trong PR [owner: this task]
- Chống dò mật khẩu: giới hạn theo IP nới 5 lần → ghi vào `PROGRESS.md` và `ARCHITECTURE.md` rằng đây là quyết định D-11 [owner: PERF-QA]
- Khởi động của mọi môi trường (dev, e2e, CI, demo một tiến trình `api,worker`) đi qua `PermissionCatalogSync` → thời gian khởi động không đổi đáng kể, khóa tư vấn được nhả khi giao dịch kết thúc kể cả khi lỗi; toàn bộ IT của `identity` và bộ e2e chạy không sửa assert [owner: this task]
- Quyền của người dùng đang có → IT khẳng định chạy `sync()` hai lần liên tiếp và chạy song song cho cùng tập dòng như một lần chạy đơn [owner: this task]
- Lượt kẹt `STARTING` khi transaction hủy lỗi vì cạn pool (đặc tả mục 4.1) → báo cáo ghi số lượt `STALE_STARTING` của lần đo; phải bằng 0 [owner: this task]

**Test plan:**

- AC-10: `DataSourcePoolConfigIT`, `cd backend && ./mvnw -B -ntp verify -Dit.test=DataSourcePoolConfigIT -Dtest=None -Dsurefire.failIfNoSpecifiedTests=false`
- AC-11: `DataSourcePoolConfigTest`, `cd backend && ./mvnw -B -ntp test -Dtest='DataSourcePoolConfigTest,AttemptGenerationPropertiesTest'`
- AC-12: đọc `README.md`; kiểm báo cáo có số đo pending
- AC-55: `LoginRateLimitDefaultIT`, `cd backend && ./mvnw -B -ntp verify -Dit.test=LoginRateLimitDefaultIT -Dtest=None -Dsurefire.failIfNoSpecifiedTests=false`
- AC-57: `backend/src/test/java/vn/unicom/thi360/identity/PermissionCatalogSyncConcurrencyIT.java`, ép hai giao dịch chồng nhau một cách tất định: (1) xóa `user_permission`, `role_permission`, `permission` của vài mã chỉ vai trò hệ thống giữ, lưu tập gán trước khi xóa; (2) một kết nối "cổng" riêng (lấy thẳng từ `DataSource` hoặc `DriverManager`, tắt autocommit) chạy `LOCK TABLE identity.permission IN ACCESS EXCLUSIVE MODE`; (3) hai luồng cùng gọi `sync()`; trên kết nối cổng hỏi `pg_locks` tới khi có hai khóa chưa được cấp (hạn 10 giây) rồi commit; (4) kiểm: hai `Future` xong không lỗi trong 30 giây, mỗi mã một dòng đúng `bit_index`, tập gán của vai trò hệ thống bằng tập đã lưu, và đã thấy ít nhất một khóa `advisory` đang chờ (tự kiểm rằng chính khóa đã xếp hàng hai giao dịch). Pool test cần ít nhất 3 kết nối cho IT này. Lệnh: `cd backend && ./mvnw -B -ntp verify -Dit.test=PermissionCatalogSyncConcurrencyIT -Dtest=None -Dsurefire.failIfNoSpecifiedTests=false`; và `perf/stack` dựng lại từ cơ sở dữ liệu trống với ba tiến trình cùng lúc
- Risk tests: đăng nhập web và mobile cùng dùng một bộ đếm theo IP như hiện nay; một kết nối khác giữ khóa tư vấn rồi bị `pg_terminate_backend` thì `sync()` vẫn xong; hết `lock_timeout` thì khởi động dừng với lỗi nêu rõ đang chờ khóa đồng bộ mã quyền (hạn chờ đặt được qua một thuộc tính để test không phải chờ 60 giây); red-first: AC-55, AC-57
- AC-22: hai lần `k6 run -e USERS=1000 perf/k6/exam-session.js` trong cửa sổ đo
- Regression: `cd backend && ./mvnw -B -ntp verify`
- Test data: dữ liệu của `PERF-1`
- Not tested: phần cứng triển khai thật (D-3)

**Design / references:** `UNI-2882`; `perf/reports/2026-11-baseline.md`.

## PERF-5 · Hết giờ đồng loạt: đóng bài, outbox, chấm điểm

**Spec:** R-8, AC-47, AC-48, AC-49, AC-50, AC-56; D-13

**Lane owner:** lead

**Domain shape:**

- Không đổi máy trạng thái của lượt. Ba truy vấn chỉ đọc, đặt tên trong `perf/seed/queries/`: `late-answers.sql` (số `attempt_item` có `answer_received_at` sau hạn hiệu lực theo `timing`), `grading-lag.sql` (`max(graded_at − deadline_at)` trên các lượt kết thúc vì hết giờ), `ungraded.sql` (lượt đã kết thúc mà `graded_at` rỗng hoặc có `grading_error`).
- Biến thể hết giờ dồn: `perf/seed/deadline-align` dời hạn nộp của các lượt `IN_PROGRESS` thuộc tài khoản `perf-*` vào một khoảng 10 giây, bằng SQL trên cơ sở dữ liệu của `thi360-perf`: cập nhật cả `attempt.attempt.deadline_at` lẫn `attempt.attempt_part.deadline_at` của các phần `OPEN` trong một transaction; khoảng đích bắt đầu ít nhất 60 giây sau lúc commit và được in ra; sau đó mỗi người ảo gọi `state` một lần để nhận hạn mới. Công cụ từ chối chạy nếu máy đích không nằm trong danh sách cho phép.
- Nếu phải sửa, thứ tự phương án: (1) giảm `thi360.outbox` `poll-delay` và tăng cỡ lô; (2) relay xử lý song song có giới hạn, mỗi sự kiện vẫn một transaction với `SKIP LOCKED`; (3) worker đóng bài theo lô song song có giới hạn. Mỗi phương án đo lại trước khi sang phương án sau.

**Deliverables:**

- `perf/k6/scenarios/deadline-burst.js`, `perf/seed/deadline-align.*`.
- `perf/k6/scenarios/choice-burst.js` và dữ liệu đề HSA phạm vi `FULL` trong `perf/seed/` (thêm tệp mới, không sửa tệp của `PERF-1`).
- `perf/reports/2026-11-deadline.md`: số đo buổi thi chuẩn và biến thể hết giờ dồn, trên cấu hình của `PERF-2`.
- Nếu số đo không đạt: sửa theo thứ tự trên, kèm test đua.

**Owned paths:** `backend/src/main/java/vn/unicom/thi360/attempt/application/AttemptDeadlineWorker.java`, `AttemptOverdueCloser.java`, `AttemptFinishedHandler.java`, `AttemptGradingService.java`, `backend/src/main/java/vn/unicom/thi360/shared/outbox/OutboxRelay.java`, khối `thi360.outbox` và cấu hình worker đóng bài trong `application.yml`, test tương ứng, `perf/k6/scenarios/deadline-burst.js`, `perf/k6/scenarios/choice-burst.js`, `perf/seed/deadline-align.*`, `perf/seed/hsa-full.*`, `perf/seed/queries/**`, `backend/src/main/java/vn/unicom/thi360/attempt/application/PartGenerationRetryWorker.java` (chỉ khi AC-56 không đạt), `perf/reports/2026-11-deadline.md`

**Out of scope:** đổi cách tính điểm; tách hàng chờ chấm riêng khỏi outbox (nếu ba phương án trên không đủ thì báo `decision_required`).

**Acceptance:**

- AC-47: `late-answers.sql` = 0; `grading-lag.sql` ≤ 120 giây; `ungraded.sql` = 0, ở cả hai kịch bản — evidence: kết quả ba truy vấn và tổng kết k6 trong báo cáo
- AC-56: biến thể chọn phần dồn: không ai phải bấm thử lại, 99% phần `OPEN` trong 60 giây; không đạt thì thêm độ lệch ngẫu nhiên cho mốc thử lại rồi đo lại — evidence: hai tệp tổng kết k6 của `choice-burst` trong báo cáo; `PartGenerationRetryJitterTest` nếu có sửa mã
- AC-48: worker và request cùng đóng thì chấm đúng một lần; không lượt kẹt — evidence: `AttemptDeadlineRaceIT`; truy vấn đếm lượt chưa có điểm sau lần đo bằng 0
- AC-49: p95 heartbeat của lượt chưa hết giờ ≤ 1 giây trong lúc đóng dồn — evidence: Prometheus trong báo cáo
- AC-50: số đo đã đạt thì không đổi mã — evidence: báo cáo ghi quyết định kèm số đo; `git diff --stat <base>..HEAD -- backend/src/main` rỗng khi không sửa

**Impact outside the task:**

- Các chủ đề outbox khác (audit đăng nhập, mail) dùng chung relay → IT outbox hiện có; thứ tự xử lý trong một chủ đề không đổi nếu có handler dựa vào thứ tự (kiểm khi bắt đầu lane, ghi kết quả vào PR) [owner: this task]
- Kết quả, lịch sử, trả quyền dùng sau khi đóng → bộ IT đóng lượt, chấm điểm và kết quả hiện có [owner: this task]
- Lưu đáp án sát hạn (`AnswerService`) → IT từ chối `time-up` hiện có [owner: this task]
- Pool kết nối khi relay chạy song song (mỗi sự kiện có thể giữ hai kết nối) → công thức của `PERF-2` được cập nhật trong `README.md` nếu đổi số luồng relay [owner: this task]
- Thử lại sinh phần (`PartGenerationRetryWorker`, nút thử lại ở `part-choice-view.tsx`) → IT sinh phần và thử lại hiện có chạy không sửa assert, trừ assert về mốc thời gian cố định nếu thêm độ lệch (ghi rõ trong PR) [owner: this task]
- `deadline-align` ghi thẳng cơ sở dữ liệu → chỉ chạy trên `thi360-perf`; test từ chối đích khác [owner: this task]

**Test plan:**

- AC-47, AC-49: `k6 run -e USERS=1000 perf/k6/exam-session.js` và `k6 run -e USERS=1000 perf/k6/scenarios/deadline-burst.js`, mỗi kịch bản hai lần trong cửa sổ đo
- AC-56: `k6 run -e USERS=1000 perf/k6/scenarios/choice-burst.js` hai lần trong cửa sổ đo; nếu sửa mã: `cd backend && ./mvnw -B -ntp test -Dtest=PartGenerationRetryJitterTest`
- AC-48: `AttemptDeadlineRaceIT`, `cd backend && ./mvnw -B -ntp verify -Dit.test=AttemptDeadlineRaceIT -Dtest=None -Dsurefire.failIfNoSpecifiedTests=false`
- AC-50: đối chiếu số đo với ngưỡng trong báo cáo; `git diff --stat`
- Regression: `cd backend && ./mvnw -B -ntp verify`; `node --test perf/seed/deadline-align.test.mjs` (từ chối đích ngoài danh sách)
- Risk tests: đua worker với heartbeat và với nộp bài; hai relay cùng lấy một sự kiện; sự kiện chấm lỗi được thử lại và không chấm hai lần; red-first: AC-48 khi có sửa mã
- Test data: dữ liệu của `PERF-1`
- Not tested: phần cứng triển khai thật (D-3)

**Design / references:** `UNI-2885`; đặc tả mục 4.4.

## PERF-QA · Lần đo cuối và tài liệu

**Spec:** mục 9 của đặc tả; AC-21, AC-46 (ảnh chụp), AC-51; mọi AC

**Lane owner:** advisor

**Deliverables:**

- `perf/reports/2026-11-final.md`: hai lần đo N = 1000 trên SHA cuối của nhánh tích hợp cho buổi thi chuẩn, biến thể hết giờ dồn và biến thể chọn phần dồn; so với lần đo nền; từng ngưỡng mục 9 đạt hay không; ảnh chụp bảng Grafana đủ các nhóm số đo.
- `ARCHITECTURE.md`: sửa luồng đóng lượt → outbox → chấm điểm (dòng 215), thêm phục vụ tài sản, số đo, tự thử lại, ghi chú cho R-177 và A-49 của đặc tả cổng thi.
- `PROGRESS.md`, `TASK.md`: gồm hai ghi chú cho stack demo (biến pool, cổng số đo tắt khi chưa đặt biến) và các việc theo dõi sau (giới hạn đăng nhập theo tài khoản hoặc theo điểm thi, kết quả của Q-7, `Clear-Site-Data`).
- Gỡ stack `thi360-perf`, dọn volume và dữ liệu đo trên `cty`, nhả mọi khóa.

**Owned paths:** `perf/reports/2026-11-final.md`, `ARCHITECTURE.md`, `PROGRESS.md`, `TASK.md`

**Out of scope:** tính năng mới; sửa mã sản phẩm (lỗi tìm thấy trả về lane sở hữu).

**Acceptance:**

- QA-1: mọi tiêu chí của đặc tả có bằng chứng đạt trên SHA cuối — evidence: bảng nghiệm thu trong báo cáo
- QA-2: mọi ngưỡng mục 9 đạt; ngưỡng không đạt được nêu rõ kèm số đo và gửi người yêu cầu quyết định trước khi nghiệm thu — evidence: `perf/reports/2026-11-final.md`
- QA-3: mọi dòng ảnh hưởng của các task trên đạt trên SHA cuối — evidence: lệnh hồi quy của từng task
- AC-21: mỗi người ảo mất đúng một lượt dùng — evidence: `usesConsumedPerUser.violations = 0` trong tổng kết lần đo cuối
- AC-46: mọi nhóm số đo hiện số liệu trên bảng — evidence: ảnh chụp trong báo cáo
- AC-51: `ARCHITECTURE.md` đúng luồng chấm điểm — evidence: đối chiếu với `OutboxRelay`, `AttemptFinishedHandler`

**Impact outside the task:**

- Lane khác đang dùng `cty` khi gỡ stack → chỉ gỡ compose project `thi360-perf`; `docker ps` trước và sau; không xóa volume ngoài project [owner: this task]
- Nơi tham chiếu `ARCHITECTURE.md` mục 5.8, 8 trong `docs/` → tìm bằng `grep` và sửa liên kết gãy nếu có [owner: this task]

**Test plan:**

- QA-1: đi từng AC của đặc tả, `verify-evidence.mjs --strict` trên gói bằng chứng
- QA-2, AC-21, AC-46: `k6 run -e USERS=1000 perf/k6/exam-session.js` và `perf/k6/scenarios/deadline-burst.js`, mỗi kịch bản hai lần trong cửa sổ đo
- QA-3: `cd backend && ./mvnw -B -ntp verify`; `pnpm --filter web-student test`; bộ test đơn vị Android và iOS
- AC-51: đọc đối chiếu
- Regression: `docker ps --format '{{.Names}}'` trước và sau khi gỡ stack
- Not tested: phần cứng triển khai thật (D-3)

# Phần E: Rủi ro và ngưỡng báo lên

| Rủi ro | Dấu hiệu | Xử lý |
| --- | --- | --- |
| Gộp `develop` vào nhánh tích hợp (GP-2) xung đột | PR gộp có xung đột ngoài tài liệu và `prepare-view.tsx` | Orchestrator dừng, giao một lane gỡ xung đột có Tester và Reviewer; không ép |
| Phần cứng `cty` hoặc đường mạng `local` ↔ `cty` không đủ | k6 hoặc máy chủ bão hòa CPU trước khi backend lỗi; RTT cao, băng thông thấp | Lead `PERF-1` báo `decision_required`: chuyển k6 sang máy cùng mạng, hoặc đề nghị chỉnh ngưỡng |
| Bộ đệm quyền tài sản mở lỗ hổng | Bất kỳ ca từ chối nào của AC-36, AC-37 đổi kết quả | Chặn gộp `PERF-3B`; Reviewer soi riêng đường bộ đệm lỗi và phần vừa mở |
| Đọc theo luồng làm cạn pool kho | 503 tài sản trong lần đo; `thi360_s3_pool_pending` tăng | `PERF-3A` tăng mặc định pool; `PERF-QA` ghi vào báo cáo |
| Pool lớn làm IT hết kết nối | "too many clients" trong Failsafe | `PERF-2` đặt pool nhỏ cho profile test |
| Sửa relay outbox gây chấm hai lần hoặc đảo thứ tự chủ đề khác | `AttemptDeadlineRaceIT` hoặc IT outbox đỏ | Lùi về phương án (1); báo Orchestrator |
| Ngưỡng mục 9 không đạt sau cả ba phương án của `PERF-5` | Số đo trong báo cáo | `decision_required` gửi người yêu cầu: nới ngưỡng, thêm bản worker, hoặc tách sang đợt sau |
| `AND-NET` đụng vùng `AND-PLAYER` R3 | Sửa `feature/player/**` trước GP-3 | Chờ GP-3 |
| Bộ đếm tự thử lại bị đặt lại khi đổi mã lượt | Test AC-14 đỏ | Giữ chuỗi ở tầng trên; không nghiệm thu khi AC-14 chưa có test đỏ trước |
| Kéo dài đợt, PR cuối lớn thêm | Sóng 3 chưa xong sau 3 ngày | Orchestrator báo người yêu cầu phương án tách `PERF-5` sang đợt sau |

# Nhật ký rà soát

| Vòng | Ngày | Người rà soát | Chặn | Nên sửa | Nhỏ | Bác (kèm lý do) | Báo cáo |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 2 | 2026-11-29 | Claude Opus 5.5 xhigh (delta) | 0 | 7 | 8 | Không bác phát hiện nào (`PERF-2` nhận thêm AC-55 theo D-11, trọng số 5 → 6, rủi ro `high`) | `.thi360-dev/mobile-port/cr-perf/review-r2.md` (thư mục Run, ngoài repo) |
| 1 | 2026-11-29 | Claude Opus 5.5 xhigh | 0 | 9 | 4 | P1-3 phần "chuyển lane WEB-3 sang local": đặt ở `cty` vì `local` dành cho lane Android và máy chạy k6. Mọi phát hiện khác được nhận (PERF-3 tách thành 3A, 3B; trọng số 38 → 51) | `.thi360-dev/mobile-port/cr-perf/review-r1.md` (thư mục Run, ngoài repo) |
| 3 | 2026-11-29 | Claude Opus 5.5 xhigh (delta bản 5) | 0 | 4 | 5 | Không bác phát hiện nào. Thêm AC-57 (`UNI-2905`) vào `PERF-2`, trọng số 6 → 7, theo `P2-D-95`; đã sửa P3-1 (IT tất định, tự kiểm), P3-2 (`depends_on`), P3-3 (`lock_timeout`, log), P3-4, P3-5 (Owned paths, B2), S3-1, S3-2 | `.thi360-dev/mobile-port/cr-perf/review-r3.md` (thư mục Run, ngoài repo) |
