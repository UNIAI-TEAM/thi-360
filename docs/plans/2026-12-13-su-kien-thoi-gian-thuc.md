# Plan: Kênh sự kiện thời gian thực (SSE) thay polling trên web và app

> Trạng thái: G2 đóng bởi review (vòng 7, 0 blocking); người dùng đã duyệt trước việc cook nhóm sớm · Phiên bản: 7.1 · Đặc tả: `docs/specs/2026-12-13-su-kien-thoi-gian-thuc.md` bản 9 (review đóng vòng 9, 0 blocking, commit `104fe0067`; D-5…D-9 người dùng duyệt).
> Theo dõi: issue `UNI-3292`. Sub-issue cho từng task mở sau G2. Chưa có G3 thì không mở lane, không viết mã; nhóm chờ (A1) còn cần G-base.
>
> **Cách đọc mã:** ở Phần A–C, `R-n`, `AC-n`, `D-n` là của đặc tả. Trong Phần D, `AC-n` là tiêu chí của task; tiêu chí của đặc tả viết `ĐT n`. `P-n` là quyết định kỹ thuật ở B6. `P1-nn` là mã finding review. Số `#n` là dòng của Phụ lục A trong đặc tả.
>
> **Ký hiệu đường dẫn:** `B/` = `backend/src/main/java/vn/unicom/thi360/`, `RT/` = `B/realtime/` (module mới), `R/` = `backend/src/main/resources/`, `TJ/` = `backend/src/test/java/vn/unicom/thi360/`, `TR/` = `backend/src/test/resources/`, `AC/` = `packages/api-client/src/`, `WK/` = `packages/web-kit/src/`, `WA/` = `apps/web-admin/src/`, `WS/` = `apps/web-student/src/`, `AND/` = `apps/android/app/src/main/java/vn/unicom/thi360/`, `ANDT/` = `apps/android/app/src/test/java/vn/unicom/thi360/`, `IOS/` = `apps/ios/Thi360/`, `IOST/` = `apps/ios/Thi360Tests/`, `DSN/` = `docs/design/su-kien-thoi-gian-thuc/`, `RUN/` = `D:/.Vietants_Project/.thi360-dev/sse/`. Số dòng đo trên `104fe0067`; sau khi UNI-3290 merge, lane tìm theo tên symbol, số dòng chỉ để tham khảo.

# Part A: Run setup

## A1. Repository and branches

- Kho `UNIAI-TEAM/thi-360`, nhánh đích PR cuối: `develop`.
- **Hai nhóm task (người dùng 2026-12-13: "chạy trước phần k xung đột đi. rồi chờ").** Plan thông báo đẩy `docs/plans/2026-12-13-thong-bao-day.md` (v13) đang cook trên `integration/thong-bao-day` và sở hữu trước các vùng ở B2.1. Đối chiếu B2.1 từng tệp:
  - **Nhóm chạy ngay** (không chạm vùng nào ở B2.1): D, T1 (module `realtime` phía backend, không tệp sinh, không hợp đồng mobile, không sửa `R/application.yml`), T3 (proxy, web-kit, nguồn `api-client`), T4 (bộ phân phối web), T6 (điểm phát `support`), T7 (điểm phát `commerce`, `identity`, `exam`, `audit`). T6, T7 chỉ phụ thuộc T1 và không có tệp nào trong B2.1 nên vào nhóm này.
  - **Nhóm chờ G-base** (chạm vùng chồng lấn): T13 (phần chồng lấn tách khỏi T1: bỏ `@Hidden`, `OPENAPI`, tệp sinh, path mobile thứ 70, fixture `me-events-*`), T2 (`MeNotificationController`, `StudentNotificationQuery`, YAML, `messages*`, hợp đồng), T5 (`JdbcStudentNotificationWriter`, `EssayGradingService`, `RegradeCaseService`), T8 (chuông web, `WS/messages`), T9 (`WA/messages`), T10 (Android), T11 (iOS), T12, QA.
- **Nhánh tích hợp:** `integration/su-kien-thoi-gian-thuc` tách từ `origin/develop` hiện tại (`49696bdb3` hoặc mới hơn) ngay sau G2/G3; SHA gốc ghi `RUN/run-manifest.json`. Khi PR cuối của UNI-3290 merge vào `develop`, Orchestrator merge `origin/develop` vào nhánh tích hợp **một lần** (không rebase), chạy lại các lệnh Test plan của task nhóm sớm đã merge mà diff merge chạm phạm vi, ghi SHA, rồi mới mở nhóm chờ.
- **Lane dùng chung:** trần 5 lane là chung cho run UNI-3290 và run này; run SSE chỉ dùng slot còn trống (Orchestrator đếm lane đang chạy của cả hai run trước khi mở lane mới, ghi số ở `RUN/integration-log.md`).
- Không task nhóm sớm nào được sửa tệp ở B2.1; Reviewer kiểm diff từng PR nhóm sớm: `git diff --name-only <integration_base_sha>...<head_sha>` giao với danh sách B2.1 và ba tệp sinh (`packages/api-client/{openapi.json,src/schema.d.ts}`, `contracts/mobile/openapi-mobile.json`) phải rỗng. Nhóm sớm không chạy `OPENAPI`, `GEN-CLEAN`, `pnpm --filter @thi360/api-client generate` hay lệnh nào ghi tệp sinh; T1 chỉ chạy `OPENAPI-CHECK` (chỉ đọc). T3 dùng đường dẫn luồng dạng chuỗi (không cần `schema.d.ts` mới); T1 để cấu hình kênh là mặc định trong record `@ConfigurationProperties`, không thêm khối YAML, và ẩn hai operation luồng bằng `@Hidden` tới T13.
- Tại G-base, trước khi mở nhóm chờ, Orchestrator đối chiếu B2.1 với diff PR cuối đã merge của UNI-3290 (`git diff --name-only <base-trước>..<merge>`); tệp chung phát sinh thêm thì ghi vào B2.1 bản kế, không tự gán.
- Nhánh task `feature/UNI-<sub-issue>-<tên-ngắn>` (hook lấy `Refs` từ tên nhánh, `RULES.md` §2). PR task vào nhánh tích hợp, squash. Cập nhật nhánh đã đẩy chỉ bằng `git merge`, không rebase, không `push --force` (`RULES.md` §7).
- `develop` đổi trong lúc run: ngoài lần merge ở G-base, Orchestrator merge `origin/develop` vào nhánh tích hợp ở mỗi cổng wave sau G-base và một lần trước PR cuối; xung đột ở tệp sinh thì chạy lại `OPENAPI`, không sửa tay; xung đột `pnpm-lock.yaml` thì chạy lại `pnpm install`, không sửa tay.
- **Không migration** (đặc tả §8). Không task nào thêm tệp dưới `R/db/migration/`.
- **Hàng merge** cho task đổi API (T13, rồi T2; T2 soft dep T13 và chỉ sửa các tệp chung sau khi T13 merge, C1): trước khi merge, merge đầu nhánh tích hợp vào nhánh task, chạy `OPENAPI`, commit tệp sinh của mình, chạy `GEN-CLEAN`, Reviewer xem delta, chạy `FIX-CERT` và `FIX-OLD`. Task khác không commit tệp sinh; T1 đánh dấu hai operation luồng `@Hidden` (springdoc) và chỉ chạy `OPENAPI-CHECK` (so bản xuất trong `backend/target` với bản đã commit, không chép, không sinh); T13 bỏ `@Hidden`, khai báo OpenAPI và commit tệp sinh.
- Orchestrator ghi SHA sau mỗi merge vào `RUN/integration-log.md`.

## A2. Gates

| Gate | Condition | State |
| --- | --- | --- |
| G1 | Đặc tả được duyệt | review đóng 2026-12-13 (bản 9, `104fe0067`); người dùng: "xong spec thì làm plan luôn nhé" |
| G2 | Vòng review plan đóng; `plan-lint --strict` exit 0 | người dùng 2026-12-13: plan đóng review là coi như đã duyệt |
| G-base | PR cuối của UNI-3290 (`integration/thong-bao-day`) đã merge vào `develop`; `origin/develop` đã merge một lần vào nhánh tích hợp; `MobileOpenApiExportIT` trên nhánh tích hợp ghim đúng 69 path. Chỉ chặn nhóm chờ (A1) | chờ |
| G3 | Người dùng cho lệnh bắt đầu; roster xác nhận; `RUN/project-profile.md` đã tạo; người dùng nói rõ quyền merge (A3) | lệnh bắt đầu nhóm sớm: người dùng 2026-12-13 ("chạy trước phần k xung đột đi. rồi chờ"); còn roster, `project-profile.md`, quyền merge |
| G-design | Người dùng duyệt bộ thiết kế trên đúng SHA đầu PR của task D (trước khi D merge); câu duyệt ghi `RUN/decisions.md` | chờ |

Không task nào mở trước G2 và G3. Nhóm chờ (T13, T2, T5, T8–T12, QA) thêm điều kiện G-base. Chỉ T8, T9 chờ D merge và G-design; App (T10, T11) không có giao diện mới.

## A3. What the run may do

`RUN/project-profile.md` do Orchestrator tạo trước G3, người dùng xác nhận ở G3. Quyền dưới đây chỉ có hiệu lực khi G3 ghi nhận:

- Lane: commit, đẩy nhánh task, mở PR vào nhánh tích hợp, bình luận `[agent]`, đặt sub-issue `in_progress` khi bắt đầu và `in_review` khi mở PR (`RULES.md` §2). Không đặt `done`.
- Orchestrator merge PR task vào nhánh tích hợp khi người dùng cho phép rõ ở G3, với điều kiện: trên SHA đầu PR mọi lệnh Test plan và Impact xanh (trừ dòng hoãn A6.8), `verify-evidence.mjs` exit 0, Reviewer clear. Không được phép thì gửi PR để người dùng merge.
- Không CI đầy đủ trong lane hay nhánh tích hợp. PR cuối vào `develop` do Orchestrator mở; CI đầy đủ do người dùng bấm; merge cuối và deploy demo cần ủy quyền riêng của người dùng.
- Khóa HMAC `THI360_PRINCIPAL_KEY`: không có giá trị nào trong `.env.example`, log, báo cáo. Chỉ khối profile `dev` và `test` của `R/application.yml` có giá trị mặc định cho máy dev (B3); không lane nào đọc `D:/.Vietants_Project/.thi360-dev/secrets/`.
- nginx demo nằm ngoài repo: run không sửa. PR cuối ghi đoạn cấu hình ở mục "Triển khai" để phiên chính áp khi deploy.
- `ARCHITECTURE.md`, `DESIGN.md` chỉ đề xuất trong PR cuối (`RULES.md` §7). Ngoài danh sách này phải hỏi.

## A4. Tracking

- Mỗi task một sub-issue của `UNI-3292`, tạo sau G2; mỗi lần dừng có bình luận `[agent]`.
- `RUN/run-manifest.json` ghi SHA gốc nhánh tích hợp, hai nhóm (`early`: D, T1, T3, T4, T6, T7; `after_gbase`: T13, T5, T2, T8, T9, T10, T11, T12, QA), việc tách T1 → T13 (phần chồng lấn: `@Hidden` được bỏ, `OPENAPI`, tệp sinh, 70 path, fixture `me-events-*`) và SHA merge `develop` tại G-base. `RUN/integration-log.md` ghi số lane đang chạy của cả hai run mỗi lần mở lane (A1).
- Gói bằng chứng `RUN/evidence/<task>-evidence.json`, log `RUN/logs/<task>/`, báo cáo `RUN/reports/<task>-report.md`. `PROGRESS.md`, `TASK.md` chỉ Orchestrator sửa ở cổng wave.

## A5. Environment

Node ≥ 22, pnpm 10, JDK 21, Docker (Testcontainers qua `TJ/AbstractIntegrationTest.java`, có Redis). Cài: `pnpm install --frozen-lockfile`. Backend IT chạy trên máy chính nếu có Docker, không thì `devin-ci-1`; không IT ở bro. Tên lệnh dùng trong Phần D (mỗi lệnh chỉ chạy đúng lớp/tệp/ca được nêu):

| Tên | Lệnh đầy đủ |
| --- | --- |
| `BE-COMPILE` | `cd backend && ./mvnw -o -q test-compile` (chạy trước mọi `BE-IT` của lane) |
| `BE-UT <X>` | `cd backend && rm -rf target/surefire-reports && ./mvnw -o -q test -Dtest=<X>`; `<X>` là danh sách lớp hoặc `Lớp#method`; đạt khi `target/surefire-reports/TEST-*.xml` có từng lớp với `tests > 0`, `skipped = 0` |
| `BE-IT <X>` | `cd backend && rm -rf target/failsafe-reports && ./mvnw -o -q verify -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=<X>`; `<X>` như trên; đạt như `BE-UT` với `target/failsafe-reports` |
| `BE-MOD` | `BE-UT ModularityTest` |
| `OPENAPI` | `BE-IT OpenApiExportIT,MobileOpenApiExportIT`; chép `backend/target/openapi.json` → `packages/api-client/openapi.json`, `backend/target/openapi-mobile.json` → `contracts/mobile/openapi-mobile.json`; `pnpm --filter @thi360/api-client generate` |
| `FIX-CERT <IT…>` | `BE-IT <IT…>,MobileOpenApiExportIT`, rồi `BE-UT MobileFixtureInventoryTest,MobileContractCompatTest` |
| `OPENAPI-CHECK` | chỉ đọc, cho nhóm sớm: `BE-IT OpenApiExportIT,MobileOpenApiExportIT`, rồi từ gốc repo `cmp backend/target/openapi.json packages/api-client/openapi.json && cmp backend/target/openapi-mobile.json contracts/mobile/openapi-mobile.json`; không chép, không `generate`, không ghi tệp nào ngoài `backend/target` |
| `GEN-CLEAN` | sau khi commit tệp sinh: chạy lại `OPENAPI`, rồi `git diff --exit-code -- packages/api-client contracts/mobile/openapi-mobile.json && test -z "$(git status --porcelain -- packages/api-client contracts/mobile)"` |
| `FIX-OLD [B]` | `B` mặc định = SHA nhánh tích hợp đã merge vào nhánh task lần cuối; QA truyền `gbase_merge_sha` của `RUN/run-manifest.json`; trượt nếu `B` bằng HEAD: `test "$B" != "$(git rev-parse HEAD)" && git diff --exit-code $B HEAD -- $(git ls-tree -r --name-only $B contracts/mobile/api \| grep -v '/index.json$')` |
| `PKG <pkg> <tệp…> [-t <ca>]` | `pnpm --filter <pkg> exec vitest run <tệp…> [-t "<ca>"]` (`@thi360/api-client`, `@thi360/web-kit`); chỉ liệt kê tệp, không thư mục `src` |
| `WA <tệp/thư mục…> [-t <ca>]` | `TZ=America/New_York pnpm --filter @thi360/web-admin exec vitest run <…> [-t "<ca>"]` |
| `WS <tệp/thư mục…> [-t <ca>]` | `pnpm --filter @thi360/web-student exec vitest run <…> [-t "<ca>"]` |
| `TYPES <pkg>` | `pnpm --filter <pkg> typecheck && pnpm --filter <pkg> lint` |
| `E2E <spec…>` | `pnpm --filter @thi360/e2e exec playwright test <spec…>` với cấu hình `e2e/playwright.config.ts` hiện có (backend profile `api,worker,dev,e2e`, khóa principal lấy mặc định của profile `dev`, B3); dữ liệu dựng trong spec qua API/fixture hiện có của `e2e/tests/helpers`, không đọc tệp ngoài checkout; spec có ca vượt 60 giây đặt `test.setTimeout` riêng |
| `WEB-SHOT <app> <case…>` | dev DB lane, dữ liệu dựng bằng helper của spec `E2E` tương ứng; chụp từng case bằng trình duyệt Orca ở {sáng, tối} × {vi, en} × {390, 1280}; lưu `RUN/evidence/<task>/shots/<case>-<theme>-<lang>-<width>.png`; trạng thái lỗi bằng chặn request API trong trình duyệt (403/404/503); kiểm nhãn trộn ngôn ngữ và không UUID |
| `AND-UT <mẫu>` | `cd apps/android && ANDROID_HOME="$(cygpath -w "$LOCALAPPDATA/Android/Sdk")" ./gradlew.bat :app:generateMobileOpenApiClient :app:testDevDebugUnitTest --tests '<mẫu>'`; nhiều lớp thì lặp `--tests '<mẫu>'` cho từng lớp, không dùng `*` cấp gói; đạt khi report XML có từng lớp, `tests > 0`, `skipped = 0` |
| `IOS-UT <Lớp[/method]…>` | trên `devin-mac-ci`, checkout `<sha>` (đường dẫn ở `RUN/common.md`): `cd apps/ios && xcodegen generate && xcodebuild test -project Thi360.xcodeproj -scheme Thi360Dev -configuration DevDebug -destination '<simulator ở RUN/common.md>' -resultBundlePath <RUN/logs/<task>/<sha8>-<n>.xcresult> -only-testing:Thi360Tests/<Lớp[/method]>…` (một `-only-testing` mỗi lớp); đạt khi `xcrun xcresulttool` liệt kê từng lớp/method với số ca > 0, 0 lỗi. Không dùng `devin-ci-mac.ps1 -Job ios-unit-test` (chạy cả target) |
| `PERF <spec>` | `perf/realtime/run.sh <sha> <ca>` (QC-5: stack, seed, harness của SHA cuối, sản phẩm của `<sha>`, `docker compose down -v` mỗi ca), trong đó chạy `pnpm --filter @thi360/e2e exec playwright test --config realtime-perf/playwright.config.ts <spec>` (tệp dưới `e2e/realtime-perf/`, dùng `@playwright/test` của gói `e2e`) |
| `SCAN-NONE <regex> <path…>` | chạy trên SHA đã commit (tệp chưa được Git theo dõi không được quét): `( S=$(git rev-parse HEAD); if git grep -l -I -E -e '<regex>' "$S" -- <path…>; then exit 1; else rc=$?; case $rc in 1) exit 0;; *) exit 2;; esac; fi )`; không khớp → 0, có khớp → 1 (chỉ in `SHA:tệp`), lỗi → 2. Mã nằm trong `if`/`else` của subshell nên `set -e` không dừng giữa chừng và lệnh sau vẫn chạy; script gọi nhiều lần thì bắt mã: `if SCAN-NONE …; then :; else rc=$?; …; fi` |

- **Kiểm `SCAN-NONE`** (một lần, Tester, dưới `set -e`, trên commit tạm không đẩy): tệp đã theo dõi chỉ có chuỗi dịch `t("denied")` → 0 và lệnh kế tiếp vẫn chạy; thêm `import { denied }` thật vào tệp đã theo dõi rồi commit → 1; regex hỏng → 2. D, T4, QA dùng đúng macro này, không thêm bộ quét khác.
- **Khóa kiểm thử:** mọi lệnh chạy lớp kế thừa `AbstractIntegrationTest` (mọi `BE-IT`, `OPENAPI`, `OPENAPI-CHECK`, `FIX-CERT`, và `BE-UT EndpointPermissionCoverageTest`) giữ khóa `D:/.Vietants_Project/cong-thi-360/.tmp-uniai/locks/it` (`mkdir` được mới chạy, `trap 'rmdir "$LOCK"' EXIT`). vitest giữ `.../locks/vitest-1` hoặc `vitest-2`. `E2E`, `PERF` giữ khóa `it`.
- **Chỉ vùng ảnh hưởng:** chạy đúng lệnh ở Test plan và Impact; không chạy toàn bộ backend, toàn kho web, toàn target Android/iOS, toàn bộ e2e. Biên nhận có tên từng lớp/tệp/ca, số ca > 0, skipped = 0, report mới tạo trong lần chạy; report chép sang `RUN/logs/<task>/` trước lần chạy kế.
- Tối đa 5 lane cùng lúc, mỗi wave ≤ 5 task. `local`: D, web; backend máy chính hoặc `devin-ci-1`; Android máy chính hoặc `cty`; iOS `devin-mac-ci`; bro tối đa 4 lane dev, không test nặng.

## A6. Acceptance common to every task

1. Mỗi `AC-n` của task có kiểm thử ở Test plan chạy trên `tested_sha`; `verify-evidence.mjs` exit 0.
2. **Đỏ trước.** Mỗi task high có ít nhất một ca đỏ trước, ghi ở Test plan dạng `red: <lệnh lọc đúng ca>`; làm trong chính lane:
   - Commit đầu của lane ("commit đỏ") chỉ gồm test mới, kiểu và chữ ký (thân rỗng hoặc hành vi cũ). Reviewer xem commit này chỉ gồm những thứ đó.
   - Ca `red:` theo **QC-4** (B1.6): assert một giá trị quan sát được ở cả commit đỏ lẫn đầu lane, đổi từ giá trị cũ sang giá trị mới; Test plan ghi `red: <lệnh lọc đúng ca> (cũ X → mới Y)`. Không đỏ vì hết giờ, lỗi biên dịch, thiếu bean hay thiếu tiền đề. Ca âm ("không phát", "không tới") là hồi quy, không bao giờ mang nhãn `red:`.
   - Không dùng chờ thời gian làm điều kiện: backend dùng `RecordingSignalSink` (T1) để đọc tín hiệu đã bàn giao sau commit một cách tất định; luồng thật dùng `RealtimeStreamClient` (T1) đọc tới khung kế với giới hạn đọc, hết giới hạn là lỗi hạ tầng chứ không phải điều kiện đỏ; web dùng `vi.useFakeTimers`; app dùng đồng hồ tiêm được.
   - Tester chạy riêng ca đó trên commit đỏ (đỏ ở đúng assert) và trên đầu lane (xanh).
   - Gói bằng chứng: `integration_base_sha` = SHA nhánh tích hợp lúc mở lane (nền thực); `base_sha` = SHA commit đỏ (nền thực + test/chữ ký, là SHA mà `verify-evidence.mjs` đòi ca đỏ thất bại); `red_first_required` = AC của ca `red:`; `failure_summary` = thông điệp assert.
3. Kiểm thử đang có chỉ đổi theo B4; không nới assert, không `@Disabled`/`skip`, không bỏ ca. Chỉ kỳ vọng **mâu thuẫn với một AC của đặc tả** mới được đổi, và phải có dòng ở B4 nêu đúng ca; không bao giờ sửa mã sản phẩm để chiều một test cũ.
4. Code theo `worker-principles.md`; **không mã chết**: hẹn giờ poll cũ thay bằng hub thì xóa; `deskErrorStatus`, `denied` bị thay bằng `getErrorStatus` có sẵn rồi xóa; **dùng lại trước** (B5); không thêm thư viện.
5. Màn web: đúng thiết kế đã duyệt ở `DSN/`; `vi` và `en`, không nhãn trộn ngôn ngữ; sáng/tối; 390/1280 px; không UUID; không `window.confirm/alert`.
6. Endpoint admin mới có `@RequirePermission`; `EndpointPermissionCoverageTest` giữ nguyên; quản trị viên nền tảng vượt mọi cổng quyền và phạm vi, có ca test.
7. Không sửa tay tệp sinh (`packages/api-client/openapi.json`, `packages/api-client/src/schema.d.ts`, `contracts/mobile/openapi-mobile.json`).
8. **Dòng hoãn:** mỗi dòng Impact hoãn ghi "(hoãn tới cổng wave N)", đúng một `[owner: <task>]` và đúng một lệnh; nhiều bên dùng thì tách nhiều dòng. Dòng hoãn không chặn merge của task sinh thay đổi; gói bằng chứng ghi `deferred_impacts`. Orchestrator không đóng cổng wave N khi còn dòng hoãn chưa xanh.
9. Không log token, `sid`, giá trị khóa HMAC, nội dung khung; khung SSE chỉ có chủ đề và một khóa. QA quét log bỏ trọn tham chiếu `${…}` rồi bắt phép gán còn lại dạng `THI360_PRINCIPAL_KEY=` lẫn `THI360_PRINCIPAL_KEY:` kèm giá trị, kể cả giá trị bắt đầu bằng `$` (QA AC-3).
10. Task chỉ ghi vào **Owned paths** của mình; B2.2 là bảng chủ ghi. Sửa thuần chữ ký constructor/import ở test của lớp mình đổi được phép khi test đó có tên trong Owned paths.
11. Hành vi khi kênh không khỏe giữ đúng hôm nay (đặc tả §3 "Must not change"): mỗi màn chuyển đổi có ca "kênh không khỏe" assert chu kỳ, điều kiện dừng, hạn, trần lượt, poll khi ẩn như trước.

# Part B: Conventions for this run

## B1. Foundational contracts decided first

### B1.1 Ranh giới module (P1-01)

| Phần | Module, gói | Lý do |
| --- | --- | --- |
| Hai endpoint luồng, sổ kênh, suất Redis, bộ hẹn giờ, gộp, pub/sub | module mới `realtime` (`RT/`) | Đặc tả §7 |
| Cổng phát, kiểu chủ đề, SPI kiểm quyền nhân viên, SPI đọc khóa | `RT/spi` (named interface) | `RULES.md` §4: module khác chỉ gọi qua `spi` |
| Kiểm người nhận hiện hành (học viên còn tư cách, nhân viên còn mã quyền) | `identity` (`B/identity/realtime/RecipientAccessAdapter.java`: điều kiện của `AttemptAccessGate.requireLearner` và `LiveOperationsAccess` theo `sid`, không dựa ngữ cảnh HTTP) | Đảo phụ thuộc: `realtime` không nhập `identity` (QC-1) |
| Điểm phát | module chủ bảng nguồn (`attempt`, `ai`, `support`, `commerce`, `identity`, `exam`, `audit`) | Module chủ biết khi nào giao dịch đổi dòng |
| Header `Thi360-Principal` | `B/shared/security` | Gắn cho mọi phản hồi đã xác thực |
| Read-all chủ dự kiến | `attempt` (`MeNotificationController`, `StudentNotificationQuery`) | Chủ API chuông |

Phụ thuộc một chiều: các module chủ (gồm `identity`) → `realtime.spi`; `realtime` → `shared.security` (`SessionStore`, `PermissionSet`, `CurrentUserAuthenticationToken`) và không module nghiệp vụ nào. Mã quyền trong `realtime` là tám hằng `public static final String` (biểu thức hằng) ở `RT/spi/StaffPermissionCodes` (`SUPPORT_VIEW = "SUPPORT.VIEW"`…); controller viết `@RequirePermission(anyOf = {StaffPermissionCodes.SUPPORT_VIEW, …, StaffPermissionCodes.AUDIT_VIEW})` vì Java không nhận một trường mảng làm giá trị annotation; `StaffPermissionCodes.ALL` (`List.of(...)`) chỉ dùng ngoài annotation. Test `TJ/realtime/StaffPermissionCodesTest` so từng chuỗi với `identity.spi.Permissions` và so tập `anyOf` đọc bằng reflection trên `AdminEventsController` với `ALL` (test không chịu ràng buộc Modulith). `BE-MOD` ở T1 và lại ở T7.

### B1.2 Hợp đồng HTTP

```text
GET /api/v1/me/events     operationId streamMyEvents     text/event-stream   chỉ phiên học viên (cookie hoặc Bearer)
GET /api/v1/admin/events  operationId streamAdminEvents  text/event-stream   MANAGE + @RequirePermission(anyOf = {tám hằng StaffPermissionCodes}:
                          SUPPORT.VIEW, ORDER.VIEW, GRADING.VIEW, GRADING.MODIFY, GRADING.MANAGE, USER.MODIFY, EXAM.VIEW, AUDIT.VIEW)
Thứ tự: 401 không phiên → 403 sai loại phiên (học viên ↔ quản trị; platform admin ở /me) → 403 thiếu quyền (admin)
        → 401 ACCESS_EXPIRED nếu exp đã xác minh ≤ now (trước khi cấp suất, P-4) → cấp suất → 200 + `ready`
Header 200 (T1): Content-Type text/event-stream; Cache-Control private, no-store; X-Accel-Buffering no
Header 200 (T2): Thi360-Principal (như mọi phản hồi đã xác thực)
Khung: event: <chủ đề>\ndata: {"key":"<khóa>"}\n\n   hoặc   data: {}
Điều khiển: ready | ping (25 s) | evicted | resync   (ready chỉ gửi khi suất còn là member lúc ghi; evicted chỉ khi ghi được, không thì đóng im)
POST /api/v1/me/notifications/read-all?supports=…&expectedPrincipal=<giá trị>   (P-3)
       → 204 | 409 PRINCIPAL_MISMATCH (không cập nhật) ; thiếu expectedPrincipal = như hôm nay
Mọi phản hồi đã xác thực (trừ GET công khai cache được): Thi360-Principal = base64url(HMAC-SHA256(key, realm + ":" + accountId))
```

T1 tạo hai operation luồng và ẩn bằng `@Hidden`; T13 (sau G-base) bỏ `@Hidden` và khai báo hai operation (không có header chủ); T2 thêm header chủ vào khai báo hai operation và read-all. Kênh học viên có trong hợp đồng mobile (path thứ 70); kênh nhân viên chỉ trong hợp đồng web. Mẫu mobile: `me-events-401.json`, `me-events-403.json` (T13), `me-notifications-read-all-409.json` (T2).

### B1.3 Kiểu dùng chung backend (T1 tạo, mọi task dùng)

```java
// realtime.spi
enum Topic { ATTEMPT("attempt"), PRACTICE_COMMENTARY("practice.commentary"), LEARNER_BELL("learner.bell"),
             SUPPORT_THREAD("support.thread"), SUPPORT_UPLOAD("support.upload"), DESK_TICKETS("desk.tickets"),
             ORDER_STATUS("order.status"), OPS_QUEUES("ops.queues"), ADMIN_IMPORT_BATCH("admin.import-batch"),
             ADMIN_EXAM_CHECK("admin.exam-check"), AUDIT_FEED("audit.feed") }
sealed interface Audience permits Audience.Owner, Audience.Staff {
  record Owner(UUID accountId, Realm realm, @Nullable ResourceRef resource) implements Audience {} // chủ đề học viên
  record Staff(Set<String> anyOfPermissionCodes, @Nullable ResourceRef resource) implements Audience {} // chủ đề nhân viên
}
record ResourceRef(String kind, String id) {}  // điều kiện đọc bổ sung của **thay đổi** này, do điểm phát chọn (QC-1); không ra khung
record Signal(Topic topic, @Nullable String key, Audience audience) {}       // key null = tín hiệu không khóa
interface RealtimePublisher { void afterCommit(Signal signal); }             // gọi trong giao dịch ghi (P-2)
interface RecipientAccess {                                                  // identity cài, kiểm hiện hành theo sid (không cache snapshot)
  boolean learnerActive(UUID accountId, String sessionId);                    // = AttemptAccessGate.requireLearner: snapshot phiên (realm, access EXAM) VÀ tài khoản hiện hành
  boolean staffHas(UUID principalId, String sessionId, String permissionCode); // = cổng của GET: snapshot phiên (SessionAuthzResolver, như RequirePermissionAspect) có mã
                                                                              //   VÀ OperationsAccess.requirePermission hiện hành; platform admin luôn true
  boolean staffChannelEligible(UUID principalId);                             // cho ping (QC-1 d): quyền hiện hành còn ít nhất một trong tám mã,
                                                                              //   không giao snapshot; platform admin luôn true
}
interface ResourceAccess { String kind(); boolean canRead(UUID principalId, Realm realm, String sessionId, String id); }
// chỉ cho thay đổi cần điều kiện hơn "đúng chủ/đúng mã": kind "ticket" (support: quyền đọc phiếu, không xét tệp bị giữ),
// "import-batch" (identity), "exam-check" (exam). Nháp hỗ trợ chưa gắn: Owner(người tải, resource = null).
// attempt, order.status, learner.bell, practice.commentary: chỉ Owner, không cần adapter
```

- Trên Redis: kênh pub/sub `thi360:rt:signal`, thân `{"t":"attempt","k":"…","o":"<accountId>","r":"APP"}`, `{"t":"support.thread","k":"…","o":"…","r":"APP","res":["ticket","…"]}` hoặc `{"t":"desk.tickets","p":["SUPPORT.VIEW"]}`; `{"resync":true}` khi máy phát đã bỏ tín hiệu (P-2); kênh `thi360:rt:evict` mang `channelId` bị thu hồi (P-12).
- Suất: ZSET `thi360:rt:slots:<realm>:<accountId>` với điểm là số thứ tự `INCR thi360:rt:slot-seq:<realm>:<accountId>` (mẫu `SessionStore` Lua `:40-55`), mỗi member là `channelId`; hash `thi360:rt:slot-exp:<realm>:<accountId>` giữ `channelId → hạn` (hạn = thời điểm đóng tối đa của kênh, đo bằng `TIME` của Redis). Ba khóa cùng đặt hạn sống `max-age + 1 phút` trong cùng script nên bộ đếm không hết trước tập (P-12).
- Trạng thái kênh: `OPENING → READY → CLOSED(reason)`, `reason ∈ {EXPIRED, SESSION_GONE, INELIGIBLE, EVICTED, STORE_ERROR, BUS_LOST, CLIENT_GONE, WRITE_STALLED}`.
- Kiểm thử (T1, thư mục test): `RecordingSignalSink` (bean test thay đường Redis, ghi tín hiệu đã bàn giao sau commit, đọc tất định) và `RealtimeStreamClient` (Java `HttpClient` trên server `RANDOM_PORT`, JWT thật qua `AbstractKeycloakIntegrationTest`).

### B1.4 Kiểu dùng chung web (T3, T4 tạo)

```ts
// AC/events.ts (T3)
type SseFrame = { event: string; key: string | null };
type StreamOpen =
  | { kind: "open"; principal: string; frames: AsyncIterable<SseFrame>; close(): void }
  | { kind: "rejected"; status: number; code: string | null }   // 401, 403, 5xx trước khung đầu
  | { kind: "mismatch" };                                        // Thi360-Principal khác giá trị đang giữ: không phân phối khung nào
// AC/principal.ts (T3)
interface PrincipalGuard { current(): string | null; epoch(): number; bind(value: string): void; reset(): void; // bind/reset tăng epoch (QC-3)
  middleware: Middleware; onMismatch(listener: () => void): () => void }
// WK/realtime (T4) — không nhập api-client, react-query; nhận hàm mở luồng tiêm vào
type OpenStream = (signal: AbortSignal) => Promise<StreamOpen>;   // hub đặt lại khi guard.epoch() đổi
type Health = { kind: "idle" } | { kind: "connecting" } | { kind: "healthy"; lastFrameAt: number }
  | { kind: "unhealthy"; reason: "error" | "eof" | "closed" | "silent" | "ready-timeout" | "evicted" | "forbidden" };
type SyncReason = "signal" | "ready" | "resync" | "visible" | "push";
interface RealtimeHub { subscribe(topic: Topic, key: string | null, onSync: (r: SyncReason[]) => void): () => void;
  health(): Health; onHealth(l: (h: Health) => void): () => void }
function createRealtimeHub(opts: { open: OpenStream; principal: () => string | null; clock?: Clock }): RealtimeHub
function effectiveInterval(base: number | false, health: Health): number | false   // khỏe: max(base, 60_000); không khỏe: base
function createSyncGate(load: (generation: number) => Promise<void>): { request(r: SyncReason): void; isCurrent(g: number): boolean; dispose(): void }
function createDeadlineDebt(opts): …   // nợ bù đặc tả AC-17
// WK/realtime/denial.ts (T4) — QC-2
function createDenialStore(): DenialStore; function isSessionLoss(e: { status?: number; code?: string | null }): boolean
// WK/realtime/react.ts (T4): useRealtimeSync(topic, key, onSync), useRealtimeInterval(base) — peer react (P-14)
```

### B1.5 Kiểu dùng chung app (T10, T11)

- Android `AND/core/realtime/`: `sealed interface Health`, `enum class SyncReason { SIGNAL, READY, RESYNC, FOREGROUND, PUSH }`, `RealtimeHub.subscribe(topic, key, onSync): Closeable`, `fun effectiveIntervalMillis(base: Long, health: Health): Long`.
- iOS `IOS/Core/Realtime/`: `enum Health`, `enum SyncReason`, `actor RealtimeHub` với `subscribe(topic:key:) -> AsyncStream<[SyncReason]>`, `func effectiveInterval(_ base: Duration, _ health: Health) -> Duration`.
- `effectiveInterval*` chỉ áp cho poll theo chu kỳ. #21–23 (lịch ngủ hữu hạn, hạn 60 giây) không qua hàm này: giữ lịch cũ cả khi khỏe, tín hiệu chỉ thêm đồng bộ (P-13).
- Quy tắc chung hai app và web (đặc tả AC-17, AC-19): (1) **Lượt ngay khi vào dự phòng** chỉ cho màn **đã giãn và đang hiện**; lịch hữu hạn #21–23 và màn chưa giãn không thêm GET; hiện lại không nhân đôi. (2) **Nợ bù ở hạn**: màn đã giãn tới hạn mà chưa ở trạng thái cuối thì gộp nợ thành **một GET bắt đầu từ hạn trở đi** và áp kết quả trước khi báo hết hạn; GET bắt đầu trước hạn (kể cả về sau hạn) **không** thay lượt bù; đã ở trạng thái cuối hoặc chưa từng giãn thì không thêm lượt. (3) Kết thúc sau nợ bù giữ đúng hành vi hiện có của từng màn (ví dụ iOS #13 không tự gán `.timeout`, #16 giữ `.timeout`).

### B1.6 Quy tắc chung (chốt sau hai vòng review)

Các vùng dưới đây sinh lỗi ở cả vòng 1 và vòng 2. Mỗi vùng chốt thành một quy tắc và một ca test chung; task chỉ đăng ký vào quy tắc, không tự viết biến thể riêng. Reviewer từ chối mọi cài đặt đi vòng quy tắc.

| ID | Quy tắc | Cài một lần ở | Ca test chung (mọi task dùng) |
| --- | --- | --- | --- |
| QC-1 | **Người nhận = người GET được thay đổi đó, xét lúc ghi khung.** (a) Điều kiện nhận gắn với **thay đổi**, không với chuỗi khóa: điểm phát (biết ngữ nghĩa, ví dụ tệp nháp hay tệp đã gắn) dựng `Audience` gồm chủ hoặc tập mã quyền, cộng `ResourceRef` khi GET có điều kiện thêm; hai thay đổi trùng chuỗi khóa mang hai audience riêng, không phép OR theo nghĩa của khóa. (b) Trong một giao dịch, mỗi `(chủ đề, khóa, audience)` bàn giao đúng một lần (publisher gom trong một `TransactionSynchronization` của giao dịch); audience khác không bị gộp mất. (c) Gộp theo `(kênh, chủ đề, khóa)`; cửa sổ giữ tập audience đang chờ; khung (đầu hay cuối) ghi khi **ít nhất một** audience đang chờ qua kiểm hiện hành: `Owner` → đúng chủ **và** `RecipientAccess.learnerActive`; `Staff` → `RecipientAccess.staffHas` một mã trong tập (giao của snapshot phiên mà GET dùng **và** quyền hiện hành, đọc lại lúc ghi, không chụp lúc mở); có `resource` thì thêm `ResourceAccess.canRead`. Audience không qua không chiếm lượt khung đầu. (d) `ping` dùng kiểm hiện hành cho tư cách mở kênh, tách khỏi `staffHas` của khung (học viên `learnerActive`; nhân viên `RecipientAccess.staffChannelEligible` = quyền hiện hành còn một trong tám mã theo `OperationsAccess`, không giao snapshot; đặc tả AC-12), không xét hàng/phạm vi cho chủ đề không khóa | T1 (`RT/publish/AfterCommitPublisher`, `RT/channel/RecipientPolicy`, `B/identity/realtime/RecipientAccessAdapter`) | `AbstractRealtimeStreamIT.assertRecipients(write, topic, key, receivers, nonReceivers)`: bus Redis thật, `RealtimeStreamClient` thật; mỗi chủ đề gọi ít nhất một lần, có biến thể "mất tư cách/quyền giữa lúc xếp và lúc ghi" (khung không tới); lane có hai loại thay đổi cùng chủ đề (nháp/đã gắn) gọi cho mỗi loại và cho ca trùng chuỗi khóa. `SignalRoutingTest` thêm ca (b): một giao dịch ghi ba bảng cùng tín hiệu → một bàn giao |
| QC-2 | **Đơn vị là một lần gọi GET, không phải một query; nguồn bị từ chối thì dữ liệu của nguồn đó biến mất trước khi tới state hay cache hiển thị; 403 tài nguyên không bao giờ là mất phiên.** (a) Mỗi GET của màn dùng kênh có một `source = { gate, endpoint, resource }` (resource lấy từ khóa truy vấn hoặc khóa lượt thi/phiếu sẵn có) và được ghi nhận ngay tại lời gọi bằng `gatedFetch(source, call)` — trước mọi `catch`, lượt kiểm lại hay `setState`; query gộp nhiều GET (ví dụ chi tiết phiếu: phiếu, `/messages`, `/history`) ghi nhận từng GET riêng. (b) Đường không qua QueryCache (ref, state cục bộ) chỉ ghi state khi `store.accepts(source, generation)`. (c) Phía hiển thị: `useGatedQuery` loại phần dữ liệu thuộc nguồn bị từ chối; cổng ẩn cả nhóm; 5xx/mất mạng không đổi trạng thái; chỉ GET **bắt đầu sau** lần từ chối gần nhất của cổng và chính nguồn 2xx mới mở lại (P-15); store đặt lại khi có **phiên mới** (QC-3). (d) Mất phiên chỉ khi `isSessionLoss` (401 sau refresh bị từ chối thật, 403 có mã phiên `APP_STUDENT_ONLY`, `ATTEMPT_ACCESS_FORBIDDEN`, `ORIGIN_INVALID`); mọi nhánh 401/403 cục bộ (`revoke`, `handle…Unauthorized`, đọc phiên) dùng helper này và recovery của T3, lỗi refresh tạm không điều hướng, không đổi sang khách | T4 (`WK/realtime/denial.ts`: `DenialStore`, `gatedFetch`, `isSessionLoss`), T8/T9 (`useGatedQuery`, sổ `REALTIME_SOURCES` của app) | `realtime-sources.test.tsx` mỗi app: lặp **mọi** mục của `REALTIME_SOURCES` (mỗi mục là một GET, kèm cách đọc dữ liệu hiển thị của nó: hook, state hay DOM) qua chuỗi 200 → 403 → 503 → 200 muộn (bắt đầu trước 403) → 200 mới, chạy qua `queryFn`/hàm đọc thật kể cả khi GET kiểm lại còn treo; assert dữ liệu, số, tuổi, nhãn, quyền sửa, liên kết của nguồn ẩn từ 403 tới 200 mới, nguồn khác vẫn cập nhật; đối chứng 200 → 503 giữ; 401 thật vẫn mất phiên; 401 rồi refresh 503 không điều hướng. Thêm GET = thêm mục |
| QC-3 | **Mọi phản hồi gắn với một `sessionEpoch`; epoch chỉ tăng khi có phiên mới.** Phiên mới (phía client) = sự kiện quan sát được: đăng nhập hoặc đăng ký xác minh thành công ở tab này hoặc tab khác cùng origin, đổi tài khoản, hoặc phản hồi mang `Thi360-Principal` khác giá trị đang giữ; refresh (giữ hay đổi `sid`) không phải phiên mới vì web không quan sát được `sid` (cookie HttpOnly, XSRF đổi ở cả hai trường hợp) — kênh của `sid` cũ do máy chủ đóng ở `ping` (T1 AC-6), hub nối lại bình thường; không suy phiên từ XSRF, không thêm API; GET `/me` tái kiểm cùng phiên (ví dụ #33 mỗi 15 giây, `loadSession` định kỳ) chỉ **so** giá trị chủ, không `bind` lại. Mỗi request ghi epoch lúc gửi, phản hồi của epoch cũ bị bỏ (A → B → A không áp phản hồi của A đầu); hub đặt lại theo epoch, trạng thái "luồng 403" chờ phiên mới. Mọi client đã xác thực dựng qua factory của app (gắn guard): web (`WA/features/appearance/api.ts` chuyển sang factory) và iOS (cả `authenticatedClient`, client support và `makeAuthenticatedClient(leadingMiddlewares:)`); GET công khai cache được không so | T3 (`AC/principal.ts`), T8/T9 (factory app), T11 (ba đường client iOS) | `PKG @thi360/api-client src/principal.test.ts -t "session epoch"`: A → B → A, cùng chủ đăng nhập lại mở được, hai nhịp `/me` cùng phiên và refresh cùng tài khoản không đổi epoch và không mở lại luồng 403, phản hồi đang bay của epoch cũ bị bỏ; app native có ca tương đương ở T10/T11 |
| QC-4 | **Ca đỏ ghi giá trị cũ → mới, cả hai quan sát được thật.** Xem A6.2. Lệnh lọc đúng một ca; ca phải chạy tới assert ở commit đỏ bằng mã đã có trên nền hoặc thân rỗng/giá trị mặc định của chữ ký mới (danh sách rỗng, `null`, không gọi), không viết hành vi giả để tạo giá trị cũ; mỗi lane high chỉ cần **một** ca như vậy, ca cần router/luồng hoàn chỉnh là hồi quy | mọi task high | Tester chạy `red:` trên `base_sha` (đỏ đúng assert, thông điệp chứa giá trị cũ) và trên đầu lane (xanh) |
| QC-5 | **Một harness, một stack, hai nguồn sản phẩm; ghép mẫu theo thao tác.** (a) Mọi phép đo chạy bằng `perf/realtime/run.sh <sha> <ca>`, một mình trên stack đo cục bộ được phép xóa: dựng sản phẩm từ `<sha>`, stack, Dockerfile, nginx, seed, cấu hình, harness lấy từ SHA cuối; mỗi ca bắt đầu bằng `cd perf/stack && docker compose -p thi360-perf --env-file .env.perf -f docker-compose.perf.yml down -v` rồi `./up.sh --build` (lần đầu chưa có `.env.perf` thì `up.sh` khởi tạo trước), seed mới, kiểm số seed đầu ca; không sao chép `.env.perf` hay trạng thái máy. (b) Mẫu = **một thao tác** của kịch bản (gửi một thông báo, chấm xong một lượt, tạo một phiếu, một lần ghi đơn/nhật ký) × một tab; `commitAt` = mốc commit **cuối** của thao tác: mốc lớn nhất (theo giờ callback) có cùng chủ đề và mốc ghép trong khoảng [bắt đầu lời gọi, **ghi nguồn hoàn tất**]; "hoàn tất" đọc từ trạng thái sẵn có qua API admin hiện có (lần gửi đã ghi hết lô, điểm đã ghi, bản `audit_event` đã chèn, phiếu đã tạo), không phải lúc HTTP trả hay lúc UI đổi; thao tác kế trong cùng nhóm chỉ bắt đầu sau khi thao tác trước hoàn tất và theo nhịp đặc tả AC-23; không suy từ thứ tự mọi callback. (c) Mốc lấy giờ tại callback `afterCommit` nhưng ghi Redis qua cùng hàng đợi không chặn của P-2; một giao dịch một mốc mỗi `(chủ đề, khóa, audience)` (QC-1 b). (d) Độ trễ chỉ đo trên SHA cuối; tải đo trên cả hai SHA, không cần mốc | T1 (mốc), T12 (harness) | `PERF latency.spec.ts`: trước khi tính p95 kiểm mỗi mẫu có đúng một thao tác và ít nhất một mốc trong khoảng của nó; thiếu là trượt; ca kiểm gồm một phiếu có tin và tệp, một lượt chấm nhiều câu, một lô nhiều chủ, hai commit trong một cửa sổ gộp |

## B2. Shared files and conflict zones

### B2.1 Chồng lấn với UNI-3290

Mọi vùng dưới đây do plan UNI-3290 sửa trước. Cách xử lý chung: G-base (A1) tuần tự hóa hai run; lane SSE dựa trên mã đã merge của UNI-3290 và không viết lại phần của nó.

| Vùng | UNI-3290 (task) | UNI-3292 (task) | Cách tránh xung đột |
| --- | --- | --- | --- |
| `B/attempt/api/MeNotificationController.java`, `B/attempt/notification/StudentNotificationQuery.java` (read-all, `markRead`, `markAllRead`) | T1 thêm `supports` | T2 thêm `expectedPrincipal`, 409, phát `learner.bell` khi đánh dấu đã đọc | T2 viết trên chữ ký đã có `supports`; giữ ca `supports` của `MeNotificationApiIT` |
| `B/attempt/notification/JdbcStudentNotificationWriter.java`, cổng `AnnouncementNotificationSink` | T1 sở hữu bộ ghi và SPI; T6 chỉ gọi qua dispatch | T5 thêm lời gọi phát trong bộ ghi | Không đổi `StudentNotificationListener` hay chữ ký SPI của UNI-3290 |
| `TJ/attempt/notification/{MeNotificationApiIT,StudentNotificationWriterIT}.java` | T1 | T2 (`MeNotificationApiIT`), T5 (chỉ đọc `StudentNotificationWriterIT` làm hồi quy) | Thêm ca, không đổi ca cũ |
| `TJ/MobileOpenApiExportIT.java` (`hasSize`), `contracts/mobile/api/index.json`, `TJ/mobilecontract/MobileFixtureInventoryTest.java` | T1, T2 (67 → 69) | T13 (69 → 70), T2 (mẫu 409) | G-base kiểm nền 69; hàng merge A1 |
| `TJ/mobilecontract/MobileNotificationFixturesIT.java` (T1 push), `MobilePushDeviceFixturesIT.java` (T2 push) | T1, T2 | T2 ghi `MobileNotificationFixturesIT` (thêm mẫu 409); `MobilePushDeviceFixturesIT` không sửa; `FIX-OLD` chỉ so byte fixture thiết bị, không chạy IT đó | Thêm ca, không đổi ca cũ |
| Tệp sinh `packages/api-client/{openapi.json,src/schema.d.ts}`, `contracts/mobile/openapi-mobile.json` | T1, T2, T5 | T13, T2 | Chỉ `OPENAPI` của T13, T2, không sửa tay; nhóm sớm không ghi (chỉ `OPENAPI-CHECK`) |
| `B/shared/security/SessionStore.java` | T2 thêm `liveSessions` | T1 chỉ gọi `findSession`, `existsForUser` | SSE không sửa tệp này |
| `B/attempt/application/EssayGradingService.java`, `B/attempt/application/regrade/RegradeCaseService.java` | T1 (sửa chỗ gọi `record`) | T5 ghi tệp (chỉ thêm lời gọi phát nếu bộ quét chỉ ra) | Không đổi chỗ gọi `record` của UNI-3290; IT thông báo của UNI-3290 chạy lại (T5 Impact) |
| `R/application.yml`, `.env.example`, `TR/application-test.yml` | T1, T3, T4, T6 | T2 (`thi360.security.principal-key`, khối `dev`/`test`); T1 không sửa (mặc định trong record, A1) | Chỉ thêm khối của mình |
| `R/messages{,_vi,_en}.properties` | T1, T2, T5 | T2 (`PRINCIPAL_MISMATCH`) | Chỉ thêm khóa, cuối tệp |
| `WS/messages/{vi,en}.json`, `WA/messages/{vi,en}.json` | T7, T8 | T8, T9 (khóa trạng thái từ chối tại chỗ) | Chỉ thêm khóa |
| `WS/features/notifications/{api.ts,use-unread-count.ts,notification-bell.tsx}`, `notification-bell.test.tsx` | T8 | T8 (#17) | Giữ `supports=ANNOUNCEMENT` và hằng 60 giây của UNI-3290; chỉ thêm đăng ký nghe |
| Android `AND/feature/notifications/**` (`NotificationBellViewModel.kt`, `NotificationRepository.kt`), `AND/core/session/SessionManager.kt`, `AND/MainActivity.kt`, `AND/core/push/**` | T9 | T10 | Push foreground thành lý do `PUSH` qua hub; không đổi luồng push |
| `ANDT/feature/notifications/NotificationBellTest.kt`, `ANDT/core/network/ContractFixturesTest.kt`, `ANDT/core/push/Thi360MessagingServiceTest.kt` | T9 | T10 (ghi: hai tệp đầu, chỉ thêm ca; chạy lại: tệp thứ ba) | Thêm ca, không đổi ca cũ |
| iOS `IOS/Features/Notifications/**` (gồm `Data/NotificationsAPI.swift`), `IOS/Core/Session/SessionStore.swift`, `apps/ios/project.yml` | T10 | T11 | Như trên; delegate thông báo của UNI-3290 không đổi, T11 chỉ đăng ký lý do `PUSH` từ nơi delegate đã gọi tải lại |
| `IOS/Shell/AppRouter.swift` (`.onChange(of: scenePhase)` `:411`) | T10 (nếu nối push vào router) | T11 (thêm một lời báo active/nền cho hub) | Chỉ thêm một dòng trong khối `onChange` hiện có |
| `IOST/Session/ContractFixturesTests.swift` (`generatedOperationIds`), `IOST/Notifications/NotificationBellTests.swift` | T10 | T11 ghi (chỉ thêm ca) | Chỉ thêm |
| `IOST/Notifications/NotificationCenterDelegateTests.swift` | T10 | T11 chỉ chạy lại, không sửa delegate | — |
| `contracts/mobile/api/me-notifications-read-all-409.json` (thuộc glob `me-notifications-*` của UNI-3290) | không có tệp này | T2 tạo **mới** sau G-base | Tệp mới, không sửa fixture cũ; `FIX-OLD` giữ byte fixture cũ |
| `TJ/**/{EssayGradedNotificationIT,AppealFlowIT,StaffRegradeIT,EssayContractIT}.java` | sửa caller theo B4 của UNI-3290 | T5 chỉ chạy làm hồi quy | Không sửa |

Không chồng (không thuộc danh sách giao ở A1): nguồn `packages/api-client/src` trừ `schema.d.ts` (T3: `events.ts`, `principal.ts`, `admin-desk.ts`, `index.ts`), `packages/web-kit/**`, `WA/proxy.ts`, `WS/proxy.ts` và test (T3), query provider hai web, màn poll khác chuông, `perf/**`, `e2e/**`, `B/realtime/**`.

### B2.2 Bảng chủ ghi

| File or area | Owner task | Others may |
| --- | --- | --- |
| `DSN/**` | D | đọc |
| `RT/**`, `TJ/realtime/**` trừ `TJ/realtime/emit/**` | T1 | T13 sau khi T1 merge: bỏ `@Hidden` và khai báo OpenAPI trong `RT/api/{MeEventsController,AdminEventsController}.java`; T2 sau khi T13 merge: chỉ khai báo header chủ trong hai tệp đó và thêm ca vào `TJ/realtime/RealtimeStreamIT.java`; T5–T7: gọi `AbstractRealtimeStreamIT.assertRecipients` (đọc) |
| `B/identity/realtime/RecipientAccessAdapter.java`, `TJ/identity/realtime/RecipientAccessAdapterIT.java` | T1 | đọc |
| `B/support/realtime/TicketResourceAccess.java` | T6 | đọc |
| `B/shared/security/SessionFilter.java` (chỉ thêm thuộc tính request hạn access, P-4) | T1 | — |
| `TR/realtime/emit-catalog/<module>.tsv` | T1 tạo bảy tệp với dòng `pending` | T5 (`attempt`, `ai`), T6 (`support`), T7 (`commerce`, `identity`, `exam`, `audit`): mỗi task sửa tệp của mình, xóa dòng `pending` |
| `TJ/realtime/emit/**` | T5, T6, T7 (tên ở Phần D) | — |
| `B/shared/security/SecurityConfig.java` | T1 (dispatch ASYNC) | T2 (đăng ký `PrincipalHeaderFilter`; T2 hard dep T1) |
| `B/shared/security/{PrincipalTag,PrincipalHeaderFilter,PrincipalKeyProperties}.java` | T2 | đọc |
| `R/application.yml` | T2 (`thi360.security.principal-key` gốc và trong khối `dev`, `test`) | — (T1 không thêm khối YAML, A1) |
| `TR/application-test.yml` | T2 | — |
| `.env.example` | T2 | — |
| `B/attempt/api/MeNotificationController.java`, `B/attempt/notification/StudentNotificationQuery.java` | T2 | đọc |
| `B/attempt/notification/JdbcStudentNotificationWriter.java` | T5 | — |
| `TJ/MobileOpenApiExportIT.java`, `TJ/mobilecontract/**`, `contracts/mobile/api/index.json` | T13 (70 path, cặp 401/403 của `me-events` và tập chứng nhận của nó) | T2 sau khi T13 merge: assert header/tham số/409 trong `TJ/MobileOpenApiExportIT.java`, `TJ/mobilecontract/{MobileFixtureInventoryTest,MobileNotificationFixturesIT}.java`, mục 409 trong `index.json` |
| Tệp sinh | `OPENAPI` của T13, T2 | không sửa tay |
| Lớp ghi bảng nguồn `attempt` (trừ `StudentNotificationQuery`), `ai` | T5 | — |
| Lớp ghi bảng nguồn `support` | T6 | — |
| Lớp ghi bảng nguồn `commerce`, `identity` (`import_batch`), `exam` (`exam_check_job`), `audit` | T7 | — |
| `AC/{events,principal}.ts` và test; `AC/admin-desk.ts` (giữ mã lỗi 403); `AC/index.ts` (chỉ thêm export) | T3 | đọc |
| `WK/{proxy,session-refresh,client,navigation-session}.ts` và test | T3 | — |
| `WK/realtime/**` (gồm `denial.ts`), `packages/web-kit/package.json`, phần importer `packages/web-kit` của `pnpm-lock.yaml` | T4 | — |
| `WA/proxy.ts`, `WA/proxy.test.ts`, `WS/proxy.ts`, `WS/proxy.test.ts` | T3 | — |
| `B/shared/web/TraceIdFilter.java`, `TJ/shared/web/TraceIdFilterTests.java` | T1 | — |
| `WS/**` (danh sách ở T8, trừ `proxy.ts`, `proxy.test.ts`) | T8 | — |
| `WA/**` (danh sách ở T9, trừ `proxy.ts`, `proxy.test.ts`) | T9 | — |
| `apps/android/**` | T10 | — |
| `apps/ios/**` | T11 | — |
| `e2e/tests/realtime-student.spec.ts` / `e2e/tests/realtime-admin.spec.ts` | T8 / T9 | QA đọc |
| `perf/**`, `e2e/realtime-perf/**` | T12 | — |
| `RT/perf/**` (mốc commit cho đo), `RT/testsupport/RealtimeTestController.java` (profile `e2e`) | T1 | T12, T8, T9 dùng |

## B3. Generated code and run-wide rules

- Không migration, không bảng mới (đặc tả §8). Suất và pub/sub ở Redis, có hạn sống.
- **Hợp đồng mobile:** `TJ/MobileOpenApiExportIT.java` ghim tập path `MOBILE_OPERATIONS`; T13 thêm `/api/v1/me/events` → **70** (T1 giữ operation `@Hidden`), cập nhật allowlist và assert path; assert âm kênh nhân viên không có trong `openapi-mobile.json`.
- **Fixture mobile:** lane viết `contracts/mobile/api/<prefix>-<status>.json` từ phản hồi thật của IT và thêm mục `index.json`. `MobileFixtureCertifier` không đổi. Phản hồi 200 dạng luồng không có fixture: T10, T11 kiểm bằng khung thật.
- **Danh mục điểm phát** (`TR/realtime/emit-catalog/<module>.tsv`): mỗi dòng `lớp<TAB>phương thức<TAB>bảng<TAB>loại ghi<TAB>số lần<TAB>chủ đề|không phát<TAB>lý do`. Dòng `pending` làm bộ quét bỏ qua module đó; QA kiểm không còn dòng `pending`.
- **Khóa principal** (P-9, theo đúng mẫu `CtxProperties`): `PrincipalKeyProperties` (`@Validated`, `@NotBlank`, ≥ 32 byte UTF-8). `R/application.yml` gốc: `principal-key: ${THI360_PRINCIPAL_KEY:}` (thiếu → khởi động lỗi nêu tên thuộc tính, không in giá trị). Khối `on-profile: dev` và `on-profile: test`: `${THI360_PRINCIPAL_KEY:principal-dev-only-change-me-32b!!}` như `THI360_CTX_SECRET`. e2e (profile `api,worker,dev,e2e`) và IT (profile `test`) chạy không cần biến. `.env.example` chỉ ghi tên biến và chỉ dẫn ("bắt buộc ngoài dev/test, ≥ 32 byte ngẫu nhiên, cùng giá trị cho mọi tiến trình API và worker"), không ghi giá trị. `perf/stack` (profile `api`, `worker`): `up.sh` sinh giá trị khi tạo `.env.perf` lần đầu và **bổ sung** dòng còn thiếu vào `.env.perf` đã có, không in giá trị; cùng một giá trị cho hai API và worker. Demo đặt biến cho mọi tiến trình API và worker, cùng giá trị (PR cuối ghi). Quét cấu hình ở QA AC-3 nhận khối profile chỉ qua khóa `on-profile` ở đầu dòng (bỏ dòng chú thích) và chuẩn hóa dấu nháy quanh tên khóa.
- Đồng hồ: mọi hẹn giờ backend qua `Clock`/bộ hẹn giờ tiêm được; web qua `vi.useFakeTimers`; Android `TestScope`; iOS `Clock` tiêm được.

## B4. Existing tests: keep and change

| Test | Thay đổi được phép | Task |
| --- | --- | --- |
| `TJ/MobileOpenApiExportIT.java` | `hasSize(69→70)`, allowlist, assert path, assert kênh nhân viên vắng mặt, assert `operationId` trên `fullSpec` trước lọc (T13); thêm assert header, tham số, 409 (T2); ca cũ giữ | T13, rồi T2 |
| `TJ/mobilecontract/MobileFixtureInventoryTest.java`, `MobileNotificationFixturesIT.java` | Thêm prefix `me-events`, mẫu 409 read-all; fixture cũ không đổi byte | T13, rồi T2 |
| `TJ/EndpointPermissionCoverageTest.java`, `TJ/AdminApiForbiddenMatrixIT.java` | Không đổi assert; endpoint mới phải tự qua | T1 |
| `TJ/attempt/notification/MeNotificationApiIT.java` | Thêm ca `expectedPrincipal` và tín hiệu đánh dấu đã đọc; sửa constructor tự dựng `StudentNotificationQuery` (`:350`) nếu đổi; ca cũ giữ | T2 |
| `TJ/shared/web/TraceIdFilterTests.java` | Thêm ca dòng log mở kênh; ca cũ giữ | T1 |
| `TJ/audit/capture/OperationsDeliveryRoleIT.java` (tự dựng `AuditStoreRepository` `:84`), `TJ/commerce/payment/vnpay/QueryDrWorkerIT.java` (tự dựng `QueryDrClaimRepository` `:316`) | Chỉ thêm tham số `RealtimePublisher` (bản giả) vào constructor; không đổi assert | T7 |
| `TJ/ai/task/LeasedTaskWriterTest.java` (tự `new`) | Chỉ thêm tham số constructor nếu đổi; không đổi assert | T5 |
| IT khác của các lớp ghi bảng nguồn | Không đổi | T5, T6, T7 |
| `AC/admin-desk.test.ts` | Thêm ca `ORIGIN_INVALID` khác 403 tài nguyên và giữ kín nội dung lỗi; ca 409, ca không mã trong body, ca chỉ kiểm status giữ | T3 |
| `WA/proxy.test.ts` | Ca `:224-238` (trang `/users`, có refresh cookie, không `thi360_ctx`, refresh `ECONNREFUSED`): đổi tên và hai kỳ vọng 307 + `location` `/login` thành 503, không `location` (đặc tả AC-32); giữ kiểm không xóa cookie; thêm lượt phục hồi (refresh được → vào trang). Thêm ca đối chứng 401 thật; ca khác (401 thật, khách, route công khai, cookie sai chữ ký) giữ | T3 |
| `WS/proxy.test.ts` | Chỉ thêm ca refresh lỗi tạm → 503 rồi phục hồi, đối chứng 401 thật; ca cũ giữ | T3 |
| `TJ/attempt/application/AttemptGradingServiceTest.java` | Không đổi; chỉ chạy làm hồi quy chấm thuần (bàn giao tín hiệu kiểm ở `AttemptSignalsIT`) | T5 |
| `WK/proxy.test.ts`, `WK/session-refresh.test.ts`, `WK/client.test.ts` | Ca refresh lỗi tạm đổi từ "gửi tiếp nhận 401" / "dọn phiên" sang 503 và hồi phục (đặc tả AC-32). Ở `session-refresh.test.ts` (`:54,150-151,161,176,186`) được thêm trường `kind` vào object kỳ vọng `toEqual` của mọi ca, giữ nguyên `status`, cookie, số lần gọi; thiếu token, token quá dài, 403 mang `kind = "rejected"`, không thành lỗi mạng chỉ vì cùng `status: null`. Mọi ca khác giữ | T3 |
| `WA/providers/query-provider.test.tsx` (`:109-115`), `WS/providers/query-provider.test.tsx` (`:110-116`) | Ca "refresh 500 → logout" đổi thành "refresh 503/mất mạng → không logout, hồi phục"; ca "403 → `/forbidden`" chỉ còn cho mất tư cách thật, `ORIGIN_INVALID` và màn không dùng kênh; thêm ca 403 tại chỗ | T9, T8 |
| `WA/features/support/*.test.tsx`, `WA/features/audit/*.test.tsx`, `WA/features/dashboard/operations-queue.test.tsx` | Ca dùng `refetchInterval: 4000/15000` đổi sang hub giả; assert hành vi giữ | T9 |
| `WS/features/notifications/notification-bell.test.tsx`, `WS/features/support/thread.test.tsx` | Thêm ca tín hiệu và từ chối; ca cũ giữ | T8 |
| `WS/features/attempt-prepare/preparing-screen.test.tsx`, `WS/features/attempt-player/attempt-player.test.tsx`, `WS/features/attempt-result/result-polling.test.tsx`, `WS/features/practice-analysis/commentary-flow.test.tsx`, `WS/features/support/{workspace,submission}.test.*`, `WS/features/attempt-review/review-ai.test.tsx`, `WS/features/attempt-result/result-view.test.tsx`, `WS/features/attempt-player/attempt-submitted-view.test.tsx`, `WS/features/checkout/checkout-result-view.test.tsx`, `WS/features/session/session-switch.test.tsx` (mới) | Chỉ thêm ca (hub, QC-2, refresh tạm); ca cũ giữ | T8 |
| `WA/features/bulk-import/__tests__/bulk-import-flow.test.tsx`, `WA/features/exams/__tests__/deep-check.test.tsx`, `WA/features/support/notifications.test.tsx`, `WA/features/appearance/appearance.test.tsx` (nhóm `describe("appearance api client")`: ca lệch chủ cho PUT/reset), `WA/features/session/session.test.tsx`, `WA/features/session/__tests__/operation-entries.test.tsx` (#34 giữ 15 giây, không đăng ký hub), `WA/features/support/desk-scope.test.tsx` (ca gắn `ProfileSupportEntry`, `TicketReturn`), `WA/features/dashboard/operations-queue.test.tsx` | Chỉ thêm ca; ca cũ giữ | T9 |
| `ANDT/feature/attemptengine/{ForegroundTest,PartChoiceCommandTest}.kt`, `ANDT/feature/result/ResultScreenStatesTest.kt` | Không đổi; chạy lại | T10 |
| `IOST/**/{ForegroundTests,PartChoiceCommandTests,ResultScreenStatesTests}.swift` | Chỉ thêm ca qua caller thật (`AttemptEngine`, `ResultViewModel`); ca cũ giữ | T11 |
| `ANDT/core/network/ContractFixturesTest.kt` | Tự dò operation mới | T10 |
| `ANDT/feature/notifications/NotificationBellTest.kt`, `ANDT/feature/prepare/WaitingPollerTest.kt`, `ANDT/feature/player/ClosedGradingControllerTest.kt`, `ANDT/feature/result/GradingPollerTest.kt`, `ANDT/feature/result/review/ReviewAiTest.kt`, `ANDT/feature/analysis/AnalysisViewModelTest.kt`, `ANDT/feature/support/SupportEditorTest.kt` | Thêm ca hub; ca cũ (không hub = kênh không khỏe) giữ | T10 |
| `IOST/Session/ContractFixturesTests.swift` | Thêm `streamMyEvents` vào `generatedOperationIds`, nhánh 401/403 | T11 |
| `IOST/Notifications/NotificationBellTests.swift`, `IOST/Prepare/WaitingPollerTests.swift`, `IOST/Result/GradingPollerTests.swift`, `IOST/Player/ClosedGradingViewModelTests.swift`, `IOST/Result/ReviewAiTests.swift`, `IOST/Support/SupportFilePreviewTests.swift`, `IOST/Session/TokenRefreshTests.swift` (đường dẫn thư mục xác nhận ở commit đỏ) | Thêm ca hub; ca cũ giữ | T11 |

## B5. Dùng lại, thư viện, biến môi trường

- **Dùng lại backend:** `SseEmitter`; `spring-boot-starter-data-redis` (`RedisMessageListenerContainer`, `StringRedisTemplate`, Lua và số thứ tự `INCR` như `SessionStore`); `TransactionSynchronizationManager.registerSynchronization` (mẫu `AuthzSnapshotService`); `SessionStore.findSession`, `existsForUser`; `SessionAuthzResolver.resolve` (snapshot mà GET dùng) giao với kiểm hiện hành cho khung dữ liệu (QC-1); `OperationsAccess.requirePermission(Session, Permission)` (`LiveOperationsAccess:67-72`) và điều kiện `AttemptAccessGate.requireLearner` chỉ qua `RecipientAccessAdapter`; `@RequirePermission(anyOf)` (nhận chuỗi); `TraceIdFilter`; `CtxProperties` làm mẫu cho khóa; `AbstractKeycloakIntegrationTest` cho JWT thật.
- **Dùng lại web:** `openapi-fetch` middleware; `proxyApiRequest` đã chuyển thân theo luồng và giữ header phản hồi (`WK/proxy.ts:277-328`); `getErrorStatus` hiện có ở mỗi app (`WA/lib/api/query-client.ts:20-23`, `WS/providers/query-provider.tsx`) làm helper mã HTTP dùng chung (đọc `status` của mọi lớp lỗi); `apiErrorCode` (`WA/features/content/api-error.ts`); phần trình bày của `ForbiddenView` (`WA/features/session/forbidden-view.tsx`) và `StudentForbiddenView` (`WS/features/session/forbidden-view.tsx`); react-query `refetchInterval`, `invalidateQueries`.
- **Dùng lại app:** OkHttp client đã xác thực của `Thi360SessionStack` (đọc dòng từ `ResponseBody.source()`); `MainActivity.onStart/onStop` làm tín hiệu foreground (không thêm `lifecycle-process`); iOS `Client` đã có middleware Bearer/refresh/ràng buộc tài khoản (`MobileAPIClient.swift:120-135`), thân `HTTPBody` đọc theo luồng; `scenePhase` hiện có; `ConnectivityMonitor` hai app.
- **Thư viện:** không thêm. `packages/web-kit/package.json` thêm peer `react` (bản đã có trong workspace, 19.2.4) và cập nhật lockfile do pnpm sinh (P-14).
- **Biến máy chủ** (T2): `THI360_PRINCIPAL_KEY` → `thi360.security.principal-key` (B3). Cấu hình đo (T1): `thi360.realtime.perf-marks.enabled` mặc định `false`, chỉ `perf/stack` bật (QC-5). Cấu hình kênh (T1, mặc định trong record `@ConfigurationProperties`, không khối YAML; ghi đè bằng biến môi trường theo relaxed binding, vd `perf/stack` đặt `THI360_REALTIME_PERF_MARKS_ENABLED=true`): `thi360.realtime.ping=25s`, `max-age=30m`, `slots-per-account=10`, `windows: {default: 1s, desk.tickets: 5s, ops.queues: 15s, audit.feed: 15s}`, `publish-queue=10000`, `write-stall=5s`.

## B6. Quyết định kỹ thuật của plan

| ID | Quyết định | Vì sao |
| --- | --- | --- |
| P-1 | Nhóm không chồng lấn chạy ngay trên nhánh tích hợp tách từ `develop` hiện tại; nhóm chạm B2.1 chờ G-base (PR cuối UNI-3290 merge, `develop` merge một lần vào nhánh tích hợp); T1 tách phần hợp đồng thành T13 | Người dùng 2026-12-13 "chạy trước phần k xung đột đi. rồi chờ"; B2.1; trần 5 lane dùng chung |
| P-2 | Điểm phát gọi `RealtimePublisher.afterCommit` trong giao dịch ghi; cài đặt gom tín hiệu của giao dịch vào một `TransactionSynchronization` (khử trùng theo `(chủ đề, khóa, audience)`, QC-1 b); `afterCommit` chỉ `offer` vào hàng đợi giới hạn của máy (không chặn; đầy thì bỏ, đếm, log có giới hạn tần suất và đặt cờ `resync`); một luồng riêng lấy hàng đợi và publish Redis; khi cờ `resync` bật và hàng đợi có chỗ, luồng này publish `{"resync":true}` một lần, mọi máy gửi `resync` cho mọi kênh của mình. Không có giao dịch thì `offer` ngay | Rollback không phát; publish chậm không giữ luồng ghi hay lô (đặc tả AC-8); tín hiệu bị bỏ được bù bằng `resync` đúng nghĩa đặc tả AC-4; không thêm outbox (P1-11, P3-06, P3-08) |
| P-3 | Read-all nhận `expectedPrincipal` bằng tham số truy vấn | Cùng cách `supports`; proxy không cần thêm header (đặc tả AC-26) |
| P-4 | `SessionFilter` ghi `jwt.getExpiresAt()` đã xác minh vào thuộc tính request `thi360.accessExpiresAt` trước khi thay authentication; controller đọc thuộc tính này, kiểm trước khi gọi `SlotStore`. Đường `TestSecurity` không JWT không có thuộc tính → controller trả 401 (IT luồng dùng JWT thật) | Đặc tả AC-12; không lưu, không giải mã lại token (P1-02) |
| P-5 | Ghi khung trên một executor ghi giới hạn mỗi máy; mỗi kênh một hàng đợi theo khóa gộp; ghi quá `write-stall` thì đóng kênh đó `WRITE_STALLED` | Kênh kẹt không chặn kênh khác (đặc tả AC-25) |
| P-6 | Gộp trong bộ nhớ máy giữ kênh theo `(kênh, chủ đề, khóa)`; cửa sổ giữ tập audience đang chờ; khung (đầu hay cuối) ghi khi ít nhất một audience đang chờ qua kiểm hiện hành lúc ghi (QC-1) | Một nhân viên có cả quyền đơn và chấm nhận một khung đầu và một khung cuối cho `ops.queues`, không hai; gỡ quyền giữa cửa sổ không lọt khung (P1-11, P2-02) |
| P-7 | Mất đăng ký Redis: đóng mọi kênh của máy, cờ `busReady = false` chặn `ready` tới khi `RedisMessageListenerContainer` đăng ký lại | Đặc tả AC-10 |
| P-8 | Web: một luồng mỗi origin, bầu bằng `navigator.locks.request("thi360-rt", …)`, chuyển khung qua `BroadcastChannel("thi360-rt")` kèm giá trị chủ | Đặc tả AC-30, D-7 |
| P-9 | Khóa principal theo mẫu `CtxProperties`: bắt buộc ở profile chạy thật, mặc định chỉ trong khối `dev`, `test` | e2e, IT, CI chạy được không cần biến; không mặc định dùng ngoài dev/test (P1-09) |
| P-10 | Danh mục điểm phát chia theo module; bộ quét regex trên mã nguồn, không thêm thư viện phân tích cú pháp | Lane song song không đụng nhau; đặc tả AC-33 chỉ cam kết cú pháp quét được |
| P-11 | Không giao diện trạng thái kênh. Giao diện mới duy nhất là trạng thái từ chối tại chỗ trên web (đặc tả AC-20), thiết kế ở D | Đặc tả AC-22 |
| P-12 | Cấp suất trong một Lua: đọc `TIME` của Redis, xóa member có hạn đã qua (máy chết không `ZREM`), `INCR` số thứ tự, thêm kênh mới với hạn = thời điểm đóng tối đa, chọn các member cũ nhất vượt 10 (không bao giờ là member vừa thêm), xóa và trả danh sách, đặt lại hạn sống chung cho ZSET, hash hạn và bộ đếm. Máy mở publish từng `channelId` bị thu hồi lên `thi360:rt:evict`; máy giữ kênh đó gửi `evicted` nếu ghi được rồi đóng. Kênh chỉ gửi `ready` khi `ZSCORE` của mình còn lúc ghi; lỡ thông báo thì `ping` kế thấy member không còn và đóng. Mọi đường rút member (nhả, thu hồi, hết hạn) xóa cả field tương ứng trong hash hạn trong cùng script; nhả lặp an toàn | Không đẩy nhầm kênh mới, không giữ suất của máy chết, không phụ thuộc đồng hồ máy (P1-10, P2-18) |
| P-13 | #21–23 không qua `effectiveInterval`: giữ lịch/vòng ngủ cũ, không khởi động lại vòng; tín hiệu khớp khi GET cuối đang bay trả trạng thái chưa xong → đúng một lượt bù | Đặc tả AC-17 (P1-05) |
| P-14 | `WK/realtime` không nhập `@thi360/api-client` hay react-query: nhận `OpenStream`, hàm `principal()` tiêm vào; hook React dùng peer `react` | Không liên kết chéo gói mới; lockfile chỉ thêm peer đã có (P1-20) |
| P-15 | Trạng thái từ chối web theo QC-2 (`DenialStore` theo cổng và nguồn, số thế hệ GET) và QC-3 (đặt lại theo `sessionEpoch`) | Một cơ chế cho mọi nguồn dùng kênh; phản hồi cũ không mở lại cổng; đổi phiên không dùng trạng thái cũ (P1-08, P2-05, P2-06, P2-09) |
| P-16 | Tín hiệu `ai` cho nháp chấm tự luận phát từ phía `attempt`, chỉ ở nhánh **thực sự đổi** trạng thái nháp trong giao dịch: `EssayDraftSinkAdapter.markGenerating/markFailed/publish` khi có dòng đổi, tra hai bước trong module `attempt` (`AttemptItem.getAttemptId()` rồi `Attempt.getUserId()`, như `EssayDraftSourceAdapter`); nhánh trả sớm của sink và nhánh `LeasedTaskWriter` ghi `COMPLETED` khi `stillCurrent = false`/xung đột (không gọi `onPublished`) khai báo "không phát: không đổi trạng thái màn chờ" (đặc tả AC-5); `ai.task`/`ai.output` của `ESSAY_DRAFT` ở nhánh công bố khai báo "phát thay: sink `attempt` cùng giao dịch". Giải thích và nhận xét lấy chủ từ `ai.task.owner_id` (`TaskSpec.ownerId`), `attemptId` của giải thích từ `ExplanationContext.attemptId()` | Không SQL chéo schema, không mở rộng SPI, không phát thừa (P1-12, P3-11) |
| P-17 | Ca "mất một tín hiệu khi kênh vẫn khỏe" trong `E2E` dùng `POST /api/v1/test/realtime/drop {topic, count}` do `RT/testsupport/RealtimeTestController.java` cung cấp (`@TestApiController`, chỉ profile `e2e`, như `B/attempt/testsupport/E2eAudioFaultController.java`): bỏ `count` tín hiệu kế của chủ đề trước khi vào hàng đợi, không đặt cờ `resync`, `ping` vẫn chạy | Kiểm đúng lưới 60 giây mà không ngắt kênh; controller nằm trong module `realtime`, không đảo phụ thuộc; không có trong `OPENAPI` (P2-12, P3-19) |
| P-18 | Mốc đo (QC-5): khi `thi360.realtime.perf-marks.enabled=true`, mỗi bàn giao (một giao dịch × `(chủ đề, khóa, audience)`) mang `commitAt` lấy tại callback; luồng publish của P-2 đẩy `{chủ đề, mốc ghép, commitAt}` vào danh sách Redis `thi360:perf:marks` (không phải log, không chặn callback); mốc ghép = `accountId` với `Owner`, khóa với chủ đề có khóa, rỗng với chủ đề nhân viên không khóa; harness ghép theo thao tác (QC-5 b); chỉ dữ liệu seed giả | Ghép theo thao tác, không cần suy từng commit; phép đo không làm chậm lô; không thêm ID vào SSE, không log khóa (P2-07, P3-06) |

# Part C: Pipeline

## C1. Dependency table

Total weight: 117

| Task | Hard deps | Soft deps | Wave | Weight | Risk |
| --- | --- | --- | --- | --- | --- |
| D | G1, G2, G3 | - | 1 | 2 | standard |
| T1 | G1, G2, G3 | - | 1 | 12 | high |
| T3 | G1, G2, G3 | - | 1 | 7 | high |
| T4 | G1, G2, G3 | T3 | 1 | 9 | high |
| T6 | T1 | - | 2 | 8 | high |
| T7 | T1 | - | 2 | 6 | high |
| T13 | T1, G-base | - | 2 | 2 | high |
| T5 | T1, G-base | T2 | 2 | 9 | high |
| T2 | T1, G-base | T13 | 2 | 6 | high |
| T8 | T2, T3, T4, T5, T6, T7, D, G-design | - | 3 | 10 | high |
| T9 | T2, T3, T4, T5, T6, T7, D, G-design | - | 3 | 13 | high |
| T10 | T13, T2 | - | 3 | 11 | high |
| T11 | T13, T2 | - | 3 | 11 | high |
| T12 | T8, T9, T10, T11 | - | 4 | 6 | standard |
| QA | D, T1, T2, T3, T4, T5, T6, T7, T8, T9, T10, T11, T12, T13 | - | 5 | 5 | standard |

Hard: không bắt đầu khi chưa merge vào nhánh tích hợp. Soft: làm song song được, không gửi `worker_done` khi soft dep chưa merge. Nhóm chạy ngay (A1): D, T1, T3, T4, T6, T7; nhóm chờ G-base: T13, T5, T2, T8–T12, QA (T8–T12 chờ G-base qua T2, T5, T13). T13 là phần chồng lấn tách khỏi T1 (trọng số T1 14 → 12 + T13 2). T2 soft dep T13 vì cùng hai controller luồng, hợp đồng mobile và tệp sinh (P1-03; hàng merge A1): T2 làm trước phần riêng (filter, read-all, phát đã đọc, khóa), chỉ sửa hai controller, `TJ/mobilecontract/**`, `index.json` và tệp sinh sau khi T13 merge. T10, T11 hard dep T13 (`streamMyEvents` sinh được) và T2 (header, 409). T5 soft dep T2: danh mục `attempt` phải đếm hai điểm phát của T2 trong `StudentNotificationQuery` (P1-04). T4 dùng kiểu B1.4 của T3. T8, T9 chờ ba task phát vì lane kiểm "tín hiệu → tải lại" bằng backend thật (`E2E`); T8, T9 chờ T2 vì `E2E` cần header `Thi360-Principal` thật (T8 còn dùng tham số `expectedPrincipal` sinh).

## C2. Diagram

```text
                     ── nhóm chạy ngay ──                         ── nhóm chờ G-base ──
Wave 1 ─ D (thiết kế từ chối tại chỗ) · T1 (module realtime, @Hidden) · T3 (proxy, luồng fetch, so chủ)
         T4 (~T3) (bộ phân phối web)                                              [G-design trên PR của D]
Wave 2 ─ T6 ◄─ T1 (phát hỗ trợ)   T7 ◄─ T1 (đơn, lô, kiểm đề, nhật ký)
         ········ G-base: PR cuối UNI-3290 merge, merge develop một lần ········
         T13 ◄─ T1,G-base (OpenAPI, tệp sinh, 70 path)   T5 ◄─ T1,G-base (~T2) (phát attempt, ai, chuông)
         T2 ◄─ T1,G-base (~T13) (Thi360-Principal, read-all 409, phát đã đọc)
Wave 3 ─ T8 ◄─ T2,T3,T4,T5,T6,T7,D (web học viên)   T9 ◄─ T2,T3,T4,T5,T6,T7,D (web admin)
         T10 ◄─ T13,T2 (Android)                    T11 ◄─ T13,T2 (iOS)
Wave 4 ─ T12 ◄─ T8,T9,T10,T11 (perf, nginx, đo)
Wave 5 ─ QA ◄─ tất cả
```

## C3. Critical path and priorities

- Critical path (dài nhất theo hard deps, chỉ tính trọng số): T1 → T5 → T9 → T12 → QA (12 + 9 + 13 + 6 + 5 = 45). Đường khác: T1 → T6 → T9 → T12 → QA (44); T1 → T2 → T9 → T12 → QA (42, cộng T13 = 2 nếu T2 phải chờ T13 merge); T1 → T7 → T9 → T12 → QA (42); T1 → T13 → T10 (hoặc T11) → T12 → QA (36). Thời gian thực của nhóm chờ tùy lúc UNI-3290 merge (G-base); D và G-design chặn trực tiếp T8, T9.
- Start first: nhóm chạy ngay D, T1, T3, T4 khi có slot; T6, T7 khi T1 merge. Tại G-base mở T13, T5, T2 cùng lúc (T13 nhỏ, merge trước để T2 vào phần tệp chung và mở T10, T11).
- Mở task khi đủ hard deps **và** còn chỗ dưới trần 5 lane **chung với run UNI-3290** (A1); không vượt trần. Ưu tiên trước G-base: T1 → T3 → T4 → D → T6 → T7; sau G-base: T13 → T5 → T2. Wave 3: T8, T9 khi đủ hard deps và G-design; T10, T11 khi T13 và T2 merge.
- Khóa IT: trước G-base T1 → T6 → T7; sau G-base T13 → T5 → T2; hàng IT > 30 phút thì làm phần web/mobile trước.
- Max concurrent lanes: 5 (chung với run UNI-3290; run SSE chỉ dùng slot trống).

## C4. Spec coverage

| Spec ID | Task(s) |
| --- | --- |
| R-1 / AC-1, AC-2 | T1 |
| R-1 / AC-3 | T1 (dấu vết log); T13 (hợp đồng web và mobile) |
| R-2 / AC-4 | T1 |
| R-2 / AC-5 | T5 (`attempt`, `practice.commentary`, `learner.bell` khi chèn, `ops.queues` từ bảng chấm), T2 (`learner.bell` khi đánh dấu đã đọc), T6 (`support.thread`, `support.upload`, `desk.tickets`), T7 (`order.status`, `ops.queues` từ đơn, `admin.import-batch`, `admin.exam-check`, `audit.feed`); T1 (cổng phát, platform admin nhận mọi chủ đề nhân viên) |
| R-2 / AC-6 | T1 (QC-1: `RecipientPolicy`, `RecipientAccessAdapter`, `assertRecipients`); T5, T6, T7 (khung thật mỗi chủ đề, `ResourceAccess`) |
| R-2 / AC-7, AC-8 | T1 |
| R-2 / AC-29 | T6 |
| R-2 / AC-33 | T1 (bộ quét, fixture âm, ca `captureOfficialGrade`); T2, T5, T6, T7 (điểm phát, danh mục, IT); QA (không còn `pending`) |
| R-3 / AC-9, AC-10, AC-12, AC-13 | T1 |
| R-3 / AC-11 | T4 (lưới 60 giây); T8, T9 (`E2E` mất tín hiệu, đổi theo giờ, dữ liệu phụ); T10, T11 |
| R-4 / AC-14, AC-15, AC-16, AC-17 | T4 (web lõi); T8, T9 (màn web); T10, T11 (app) |
| R-4 / AC-18 | T2 (header, 409); T3 (so chủ web, luồng); T8, T9 (nguồn phiên web, hai origin); T10, T11 (app) |
| R-4 / AC-30 | T4 (đơn vị); T8 (`E2E` tab giữ treo, rời trang) |
| R-4 / AC-31 | T8 (web); T10, T11 (app, push là lý do đồng bộ) |
| R-5 / AC-19, AC-21, AC-22 | T4; T10, T11 |
| R-5 / AC-20 | D (thiết kế); T3 (giữ mã lỗi 403 ở `DeskHttpError`); T4 (`DenialStore`, `isSessionLoss`, QC-2); T8, T9 (sổ `REALTIME_SOURCES`, nhóm cổng, 400 cursor, 403 tại chỗ); T10, T11 (#15, #22, #23, #25 và lỗi phiên giữ hành vi hiện có) |
| R-5 / AC-32 | T3 (proxy 503, `createUnauthorizedRecovery`); T8, T9 (503 không dọn phiên); T10 (Android); T11 (iOS) |
| R-6 / AC-23, AC-24 | T12 (đo web); T10, T11 (ca app: khung thật, `ping` 25 giây) |
| R-6 / AC-25 | T1 |
| R-6 / AC-26 | T3 (proxy); T12 (`perf/stack/nginx.conf`, bằng chứng đủ chặng; đoạn nginx demo ở PR cuối) |
| R-6 / AC-27 | T10, T11 |
| AC-28 | không có trong đặc tả (số bị bỏ qua) |
| D-5 | T4, T10, T11 (`effectiveInterval`) |
| D-6 | T11 (#24 giữ poll, #25 HEAD 5 giây + HEAD khi có tín hiệu) |
| D-7 | T3 |
| D-8 | T1, T2, T5, T6, T7 |
| D-9 | T9 (#33, #34 không đổi); T1 (cửa sổ gộp, 10 suất) |

# Part D: Task contracts

## D · Thiết kế trạng thái từ chối tại chỗ trên hai web

**Spec:** ĐT 20 (403 tài nguyên tại chỗ, dữ liệu của nguồn bị từ chối ẩn), ĐT 22 (không có giao diện trạng thái kênh). Quy tắc người dùng: việc UI có thiết kế duyệt trước.

**Lane owner:** lead (focus: thiết kế theo `DESIGN.md`)

**Domain shape:**

- `ScreenSpec { id, app: WA|WS, states: [ok, denied-resource, denied-part, hidden-after-404, cursor-reset-error], theme: light|dark, lang: vi|en, width: 390|1280 }`; mock theo quy ước `docs/design/**/*.dc.html` hiện có.

**Deliverables:**

- 2 mock `.dc.html`:
  - `W-Admin-InlineDenied`: chi tiết phiếu khi cổng "xem phiếu" bị từ chối (thân, mã, nhãn breadcrumb, thao tác ẩn); chi tiết phiếu khi chỉ `/history` 404 (phiếu chỉ đọc); danh sách hàng phiếu và sự cố bị 403; dashboard mất `ORDER_VIEW` (phần đơn ẩn, phần chấm còn); chi tiết nhật ký bị 404; danh sách sau 400 cursor lỗi lần hai.
  - `W-Student-InlineDenied`: luồng hỗ trợ và kết quả bài bị 403/404 tại chỗ.
- Dùng lại phần trình bày của `ForbiddenView` (admin, `WA/features/session/forbidden-view.tsx`) và `StudentForbiddenView` (học viên, `WS/features/session/forbidden-view.tsx`), không kéo hành vi đổi tài khoản vào 403 tại chỗ, không thành phần mới; chữ vi/en cho từng trạng thái.
- 16 ảnh `DSN/previews/<mock>-<theme>-<lang>-<width>.png`; `DSN/index.md` (mock → ảnh → task → ĐT); ghi rõ "không có chỉ báo trạng thái kênh".

**Owned paths:** `DSN/**`.

**Out of scope:** mã sản phẩm; sửa `DESIGN.md`; app (không giao diện mới); màn không đổi.

**Acceptance:**

- AC-1: Đủ 18 tệp bắt buộc (2 mock + 16 ảnh), mỗi tệp được `index.md` nhắc; đổi tên một tệp thì lệnh đỏ — evidence: lệnh `node` ở Test plan.
- AC-2: Chữ vi/en không trộn ngôn ngữ; không UUID; trạng thái ẩn không lộ mã, tên, số của tài nguyên bị từ chối — evidence: `SCAN-NONE` UUID; bảng đối chiếu câu trong báo cáo lane.
- AC-3: Dùng token và khối có sẵn (`ForbiddenView`, `StudentForbiddenView`, `packages/ui`); sáng/tối đủ tương phản — evidence: Reviewer ký trong báo cáo lane.
- AC-4: Người dùng duyệt trên SHA đầu PR của D (G-design) — evidence: dòng `RUN/decisions.md` có SHA và lời duyệt.

**Impact outside the task:**

- none: chỉ thêm tệp dưới `docs/design/su-kien-thoi-gian-thuc/`; searched `docs/design/**`, `DESIGN.md` (không sửa).

**Test plan:**

- AC-1: `node -e "const fs=require('fs'),d='docs/design/su-kien-thoi-gian-thuc/';const m=['W-Admin-InlineDenied','W-Student-InlineDenied'],e=[];for(const n of m){e.push(n+'.dc.html');for(const t of ['light','dark'])for(const l of ['vi','en'])for(const x of [390,1280])e.push('previews/'+n+'-'+t+'-'+l+'-'+x+'.png')}const idx=fs.readFileSync(d+'index.md','utf8');const bad=e.filter(p=>!fs.existsSync(d+p)||!idx.includes(p));console.log(e.length,bad);process.exit(e.length===18&&bad.length===0?0:1)"`; Tester đổi tên tạm một ảnh, lệnh phải đỏ
- AC-2: `SCAN-NONE '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}' docs/design/su-kien-thoi-gian-thuc`; Reviewer đối chiếu câu
- AC-3: Reviewer xem từng ảnh (memory `thi360-ui-review-checks`)
- AC-4: kiểm dòng G-design trong `RUN/decisions.md`
- Test data: dữ liệu giả (mã phiếu `HT-0001`), không dữ liệu thật.
- Not tested: tương tác thật (T8, T9 kiểm).

**Design / references:** `DESIGN.md`; `WA/features/session/forbidden-view.tsx`; `WS/features/session/forbidden-view.tsx`.

## T1 · Module `realtime`: hai kênh, suất, vòng đời, gộp, Redis pub/sub, cổng phát, adapter quyền, bộ quét điểm phát

**Spec:** ĐT 1–4, ĐT 6 (lọc lúc gửi), ĐT 7, ĐT 8, ĐT 9, ĐT 10, ĐT 12, ĐT 13, ĐT 25, ĐT 33 (bộ quét); D-8, D-9.

**Lane owner:** lead (focus: backend Spring, Redis)

**Domain shape:**

- `Topic`, `Audience`, `Signal`, `RealtimePublisher`, `RecipientAccess`, `ResourceAccess`, `StaffPermissionCodes` (B1.1, B1.3) trong `RT/spi`; `RecipientPolicy` (QC-1) trong `RT/channel`.
- `Channel { id, Realm realm, UUID accountId, String sid, Instant accessExpiresAt, Instant closeAt, State state }`; `State = OPENING | READY | CLOSED(reason)` (B1.3).
- `SlotStore.acquire(realm, accountId, channelId, closeAt) -> List<channelId> evicted` (Lua P-12, dọn member hết hạn trong cùng script); `SlotStore.isMember(...)`; `SlotStore.release(realm, accountId, channelId)`.

**Deliverables:**

- `RT/api/MeEventsController`, `RT/api/AdminEventsController` theo B1.2 (header T1; hai operation `@Hidden` tới T13, A1); `@RequirePermission(anyOf = {tám hằng StaffPermissionCodes})` (B1.1).
- `B/shared/security/SessionFilter.java`: thuộc tính request hạn access (P-4).
- `RT/channel/ChannelRegistry` (`SseEmitter`, không giữ luồng xử lý), `RT/channel/Coalescer` (P-6, khóa `(kênh, chủ đề, khóa)`), `RT/channel/RecipientPolicy` (QC-1), `RT/channel/ChannelTimers` (`ScheduledExecutorService` riêng: `ping` 25 giây; mỗi `ping` kiểm `SessionStore.findSession` + chủ + tư cách hiện hành qua `RecipientAccess` (QC-1), member suất còn trong ZSET; đóng ở `min(30 phút, exp)`; kho phiên lỗi → `STORE_ERROR`), `RT/channel/FrameWriter` (P-5; `ready` chỉ khi còn member, P-12).
- `RT/bus/SignalBus` (`RedisMessageListenerContainer`, P-7, kênh `evict`), `RT/bus/SlotStore` (P-12), `RT/publish/AfterCommitPublisher` (P-2).
- Lọc lúc ghi theo QC-1 cho mọi khung, khung đầu và khung cuối của cửa sổ; platform admin qua mọi `Staff`, không qua `Owner` (không có tư cách học viên).
- `B/identity/realtime/RecipientAccessAdapter.java` (cài `RecipientAccess` cho khung dữ liệu bằng **giao** hai cổng mà GET thật đang qua, đọc lại lúc ghi: `learnerActive` = snapshot phiên `sid` (realm APP, access EXAM, như `SessionFilter` dựng `CurrentUser`) và tài khoản hiện hành (ACTIVE, chưa xóa, không platform admin, như `AttemptAccessGate.requireLearner`); `staffHas` = snapshot phiên có mã (`SessionAuthzResolver.resolve`, như `RequirePermissionAspect`) và `OperationsAccess.requirePermission` hiện hành như `LiveOperationsAccess:353-375`; `staffChannelEligible` cho `ping` chỉ đọc quyền hiện hành, một hàm boolean cho cả tám mã).
- `RT/perf/PerfMarkSink` (P-18, tắt mặc định) và `RT/testsupport/RealtimeTestController.java` (P-17, profile `e2e`).
- `SecurityConfig`: cho phép dispatch `ASYNC` cho hai path luồng. `TraceIdFilter`: một dòng log mỗi lần mở (được hay bị từ chối), không token, không `sid`.
- Bộ quét `TJ/realtime/EmitCatalogScanTest` + fixture âm `TJ/realtime/fixture/{UndeclaredWriter,ExtraCaptureCall}.java` + bảy tệp `TR/realtime/emit-catalog/*.tsv` có dòng `pending` (B3).
- Hỗ trợ test `TJ/realtime/support/{RecordingSignalSink,RealtimeStreamClient,AbstractRealtimeStreamIT}.java` (B1.3; `AbstractRealtimeStreamIT` = `AbstractKeycloakIntegrationTest` + `webEnvironment = RANDOM_PORT` + `assertRecipients` của QC-1).
- Cấu hình kênh (`ping`, cửa sổ gộp, `write-stall`, số suất) là giá trị mặc định trong record `@ConfigurationProperties("thi360.realtime")`; không sửa `R/application.yml`, `TR/application-test.yml` (A1); IT đặt giá trị thử qua `@SpringBootTest(properties = …)`. Hợp đồng OpenAPI, tệp sinh, fixture mobile: T13.

**Owned paths:** `RT/**`; `TJ/realtime/**` trừ `TJ/realtime/emit/**`; `TR/realtime/**` (tạo); `B/identity/realtime/RecipientAccessAdapter.java`; `TJ/identity/realtime/RecipientAccessAdapterIT.java`; `RT/testsupport/RealtimeTestController.java`; `B/shared/security/SessionFilter.java` (P-4); `B/shared/security/SecurityConfig.java` (dispatch ASYNC); `B/shared/web/TraceIdFilter.java` (dòng log mở kênh); `TJ/shared/web/TraceIdFilterTests.java`. Không tệp nào ở B2.1 (A1).

**Out of scope:** điểm phát trong module chủ (T2, T5, T6, T7); header `Thi360-Principal` (T2); khai báo OpenAPI, tệp sinh, path mobile 70, fixture `me-events-*` (T13); client.

**Acceptance:**

- AC-1: ĐT 1, ĐT 2 — ma trận: không phiên → 401 cả hai; học viên → 200 `/me`, 403 `/admin`; quản trị `MANAGE` có **từng** mã trong tám mã (mỗi lần một mã) → 200 `/admin`; `MANAGE` không mã nào → 403; platform admin → 200 `/admin`, 403 `/me` — evidence: `RealtimeAccessIT`.
- AC-2: ĐT 3, ĐT 4 — 200 có `Content-Type`, `Cache-Control`, `X-Accel-Buffering` đúng B1.2 (không assert header chủ); `ready` là khung đầu; khung chỉ `event` + `data` có tối đa một `key`; một dòng log mỗi lần mở, không chứa token, `sid` ; khi máy phát bỏ tín hiệu vì hàng đợi đầy, mọi kênh nhận đúng một `resync` với `data: {}` và không `id` (P-2) — evidence: `RealtimeStreamIT`, `TraceIdFilterTests`.
- AC-3: ĐT 6, ĐT 7 (QC-1) — `Owner` chỉ tới đúng chủ còn `learnerActive`; `Staff` chỉ tới phiên có mã trong **cả** snapshot phiên lẫn quyền hiện hành (gỡ quyền trong DB giữa cửa sổ 15 giây: khung cuối không tới; cấp/rút kiểm trực tiếp trên `RecipientAccessAdapterIT`: vừa cấp `USER.MODIFY` mà snapshot chưa có → `staffHas` false, snapshot cập nhật → true, quyền bị rút dù snapshot còn mã → false; ca gộp dùng chủ đề không khóa; cặp GET lô + khung `admin.import-batch` thật ở T7 AC-3); chủ đề có khóa qua `ResourceAccess`; platform admin nhận mọi chủ đề nhân viên; gộp: tín hiệu đầu gửi ngay, các tín hiệu sau trong 1/5/15 giây thành một khung lúc cửa sổ hết; `ops.queues` xen đơn (giây 0) / chấm (giây 1): người chỉ có `ORDER.VIEW` nhận khung đầu và khung cuối khi còn thay đổi của đơn đang chờ, người chỉ có quyền chấm nhận theo thay đổi chấm, người có cả hai nhận đúng một khung đầu ở giây 0 và một khung cuối ở giây 15, platform admin như người có cả hai; gỡ một quyền trước khung cuối → khung cuối vẫn tới nếu còn quyền với thay đổi đang chờ, gỡ cả hai → không tới; một giao dịch ghi ba bảng cùng `(chủ đề, khóa, audience)` → một bàn giao, hai audience khác nhau trong cùng giao dịch → hai; hai khóa độc lập — evidence: `SignalRoutingTest` (đồng hồ giả), `RealtimeRoutingIT`, `RecipientAccessAdapterIT`.
- AC-4: ĐT 8, ĐT 25 — publish Redis bị giữ chậm hoặc lỗi: giao dịch ghi commit và trả quyền cho caller trước khi publish xong, lô ghi kế commit bình thường; hàng đợi đầy: bỏ, đếm, đặt cờ `resync`, không ném; giữ một lần ghi tới kênh A bằng chốt: **trước khi thả chốt hoặc hết `write-stall`**, kênh B cùng máy nhận khung và lô ghi kế đã commit; sau đó kênh A đóng `WRITE_STALLED` — evidence: `SlowChannelIT`.
- AC-5: ĐT 9, ĐT 10 — tín hiệu phát từ kết nối Redis khác tới đúng kênh; mất đăng ký (`CLIENT KILL TYPE pubsub`): kênh của máy đóng, kênh mới không nhận `ready` tới khi đăng ký lại — evidence: `RedisBusIT`.
- AC-6: ĐT 12 — JWT thật qua filter: `exp` đã qua 5 giây → 401 `ACCESS_EXPIRED`, số suất không đổi, không `ready`; `exp` ngắn hơn 30 phút → đóng ở `exp`, dài hơn → đóng ở 30 phút; thu hồi phiên, đăng nhập mới đẩy phiên cũ, refresh đổi `sid` → đóng ở `ping` kế; mất tư cách hoặc mất mã quyền cuối trong DB trong khi snapshot phiên còn cache cũ → đóng ở `ping` kế; thay `ORDER.VIEW` bằng `USER.MODIFY` (snapshot còn `ORDER.VIEW`, hiện hành chỉ `USER.MODIFY`) → `staffHas` false với cả hai mã (snapshot thiếu `USER.MODIFY`, hiện hành thiếu `ORDER.VIEW`) nên không khung `ops.queues` nguồn đơn, còn `staffChannelEligible` true nên `ping` giữ kênh; GET và khung lô dương kiểm ở T7 AC-3 (`AdminJobSignalsIT`); còn mã khác → kênh còn nhưng chủ đề bị cấm không có khung; kho phiên lỗi → đóng, phiên không bị xóa — evidence: `ChannelLifecycleIT`, `RecipientAccessAdapterIT`.
- AC-7: ĐT 13 — hai registry trên một Redis, cùng phiên: 11 kết nối mở đồng thời → đúng 10 suất hợp lệ, kênh bị thu hồi là kênh cũ nhất theo số thứ tự, nhận `evicted` nếu ghi được rồi đóng; kênh đầu bị thu hồi khi còn `OPENING` không bao giờ nhận `ready`; kênh mới không bị đẩy; mất thông báo `evict` → đóng ở `ping` kế; đóng lặp không xóa nhầm member khác; member của máy chết (không `ZREM`) bị dọn khi qua hạn ở lần cấp kế; sau nhiều vòng mở/đóng, mở thứ 11 và chết máy, tập field của hash hạn bằng đúng tập member còn giữ; bộ đếm và hash hạn hết hạn cùng ZSET; phiên đăng nhập không đổi — evidence: `SlotStoreIT` (gọi thẳng Lua), `SlotLimitIT`.
- AC-8: ĐT 33 — bộ quét đếm điểm ghi (SQL `INSERT`/`UPDATE`/`DELETE`, `save*`/`delete*`/`@Modifying` của repository ánh xạ bảng nguồn, hàm khai báo tay); fixture âm báo thiếu; thêm một câu ghi vào lớp đã khai báo báo thiếu; thêm một lời gọi `captureOfficialGrade` báo thiếu (so số lần); dịch số dòng không đỏ — evidence: `EmitCatalogScanTest`.
- AC-9: Không lệch hợp đồng trước G-base — `StaffPermissionCodes` khớp `Permissions` và đúng tập `anyOf` trên annotation; hai operation luồng `@Hidden`: bản xuất trong `backend/target` trùng byte hai tệp đã commit, `MobileOpenApiExportIT` không sửa vẫn xanh; không ghi tệp sinh. Bằng chứng theo giai đoạn: chỉ áp trên SHA của T1, không lặp sau T13 — evidence: `StaffPermissionCodesTest`, `OPENAPI-CHECK`.
- AC-10: QC-5, P-17, P-18 — mốc đo tắt mặc định (không ghi Redis); bật thì mỗi bàn giao có đúng một mốc với giờ lấy tại callback, việc ghi mốc đi qua luồng publish (callback không chờ Redis), cả khi hàng đợi publish đang giữ; mốc không chứa nội dung khung; `/api/v1/test/realtime/drop` chỉ có ở profile `e2e`, không có trong `/v3/api-docs` (assert trong `RealtimeTestApiIT`), bỏ đúng `count` tín hiệu kế của chủ đề mà kênh vẫn nhận `ping` và không có `resync` — evidence: `PerfMarkSinkTest`, `RealtimeTestApiIT`.

**Impact outside the task:**

- Quyền endpoint admin (`EndpointPermissionCoverageTest`, `AdminApiForbiddenMatrixIT`) → `BE-UT EndpointPermissionCoverageTest`, `BE-IT AdminApiForbiddenMatrixIT` xanh [owner: this task]
- Ranh giới module, không vòng `identity ↔ realtime` (`ModularityTest`) → `BE-MOD` xanh [owner: this task]
- `SessionFilter`, chuỗi filter, dispatch ASYNC với request thường → `BE-IT RequirePermissionAnyOfIT,UploadLimitsIT`, `BE-UT LoggingConfigTests` xanh [owner: this task]
- Dòng log truy cập (`TraceIdFilter`) → `BE-UT TraceIdFilterTests` xanh [owner: this task]
- Hợp đồng hiện có không lệch (hai operation `@Hidden`) → `OPENAPI-CHECK` xanh, không ghi tệp sinh [owner: this task]
- Khởi động profile `worker` (bộ hẹn giờ kênh không phụ thuộc `worker`) → `BE-IT WorkerProfileStartupIT` xanh [owner: this task]

**Test plan:**

- AC-1: `RealtimeAccessIT`, IT, `BE-IT RealtimeAccessIT`
- AC-2: `RealtimeStreamIT` (`AbstractRealtimeStreamIT`), `BE-IT RealtimeStreamIT`; `BE-UT TraceIdFilterTests`
- AC-3: `SignalRoutingTest` (đơn vị, đồng hồ giả), `BE-UT SignalRoutingTest`; `BE-IT RealtimeRoutingIT,RecipientAccessAdapterIT`
- AC-4: `SlowChannelIT`, `BE-IT SlowChannelIT`
- AC-5: `RedisBusIT`, `BE-IT RedisBusIT`
- AC-6: `ChannelLifecycleIT` (`AbstractRealtimeStreamIT`), `BE-IT ChannelLifecycleIT,RecipientAccessAdapterIT`
- AC-7: `BE-IT SlotStoreIT,SlotLimitIT`
- AC-8: `EmitCatalogScanTest`, `BE-UT EmitCatalogScanTest`
- AC-9: `BE-UT StaffPermissionCodesTest`; `OPENAPI-CHECK`
- AC-10: `BE-UT PerfMarkSinkTest`; `BE-IT RealtimeTestApiIT`
- Regression: các lệnh ở Impact.
- Risk tests: ma trận quyền (AC-1), người nhận lúc ghi (AC-3), thu hồi phiên và hạn access (AC-6), suất đồng thời hai máy (AC-7), kênh kẹt và publish chậm (AC-4). Đỏ trước (red-first): `red: BE-UT 'EmitCatalogScanTest#negativeFixtureReported' (cũ tập thiếu rỗng → mới liệt kê UndeclaredWriter.save)`, `red: BE-IT 'SlotStoreIT#eleventhAcquireReturnsOldest' (cũ thân rỗng trả danh sách rỗng → mới [kênh cũ nhất])`. Ca cần endpoint/router hoàn chỉnh (`ChannelLifecycleIT`, `SignalRoutingTest#dualPermissionOneFirstOneTrailing`) là hồi quy (QC-4).
- Test data: tài khoản tạo trong IT; Redis Testcontainers; khóa IT A5.
- Not tested: hai máy API thật (IT dùng hai registry trên một Redis; T12 đo qua `perf/stack` hai API).

**Design / references:** đặc tả §6 R-1…R-3; `B/shared/security/SessionFilter.java:60-109`; `B/shared/security/SessionStore.java:40-55,334-414`; `B/shared/security/RequirePermission.java:23-27`; `B/attempt/application/AttemptAccessGate.java:26-37`; `B/identity/application/scope/LiveOperationsAccess.java:67-72,353-375`; `B/shared/testapi/TestApiPaths.java`.

## T13 · Hợp đồng hai luồng sau G-base: OpenAPI, tệp sinh, path mobile thứ 70, fixture `me-events`

**Spec:** ĐT 3 (phần hợp đồng web và mobile của hai luồng). Tách khỏi T1 vì chạm vùng B2.1 (A1, G-base).

**Lane owner:** lead (focus: backend hợp đồng)

**Domain shape:**

- Không kiểu mới. Khai báo OpenAPI cho `MeEventsController` (`streamMyEvents`) và `AdminEventsController` (`streamAdminEvents`) theo B1.2, chưa có header chủ (T2 thêm); nhóm mobile chỉ có `streamMyEvents`.

**Deliverables:**

- Bỏ `@Hidden` của T1 ở hai operation, thêm khai báo OpenAPI (B1.2).
- `TJ/MobileOpenApiExportIT.java`: trong `exportsFilteredMobileOpenApiJsonToTarget`, assert trên `fullSpec` **trước khi lọc** `operationId` của `GET /api/v1/me/events` = `streamMyEvents` và của `GET /api/v1/admin/events` = `streamAdminEvents`; trên đầu ra lọc: 69 → 70, allowlist, assert path, assert âm `streamAdminEvents` (B3, B4). Commit đỏ chỉ thêm assert `fullSpec`; allowlist và 70 ở commit xanh.
- Fixture `contracts/mobile/api/me-events-401.json`, `me-events-403.json` lấy từ phản hồi thật, mục `index.json`; `TJ/mobilecontract/RealtimeContractFixturesIT.java`; prefix `me-events` trong `MobileFixtureInventoryTest`.
- Tệp sinh qua `OPENAPI` theo hàng merge (A1).

**Owned paths:** `RT/api/{MeEventsController,AdminEventsController}.java` (chỉ annotation OpenAPI, B2.2); `TJ/MobileOpenApiExportIT.java`; `TJ/mobilecontract/MobileFixtureInventoryTest.java` (chỉ cặp `me-events-401/403`); `TJ/mobilecontract/RealtimeContractFixturesIT.java`; `contracts/mobile/api/{index.json,me-events-*}`; tệp sinh qua `OPENAPI`.

**Out of scope:** hành vi kênh (T1); header `Thi360-Principal`, tham số và mẫu 409 read-all (T2); client (T3, T10, T11).

**Acceptance:**

- AC-1: ĐT 3 — spec đầy đủ trước lọc có `streamMyEvents` và `streamAdminEvents`; `openapi-mobile.json` có `streamMyEvents`, không có `streamAdminEvents`, đúng 70 path; `/api/v1/test/realtime/drop` không có trong hai tệp; tệp sinh khớp sau khi chạy lại — evidence: `MobileOpenApiExportIT#exportsFilteredMobileOpenApiJsonToTarget`, `OPENAPI`, `GEN-CLEAN`.
- AC-2: ĐT 3 — fixture 401/403 lấy từ phản hồi thật được chứng nhận; fixture cũ (gồm của UNI-3290) không đổi byte — evidence: `FIX-CERT RealtimeContractFixturesIT`, `FIX-OLD`.

**Impact outside the task:**

- Hợp đồng mobile của UNI-3290 (69 path, fixture chuông, thiết bị) → `FIX-CERT MobileNotificationFixturesIT` xanh [owner: this task]
- Kiểu sinh của `@thi360/api-client` mà T3 dùng → `TYPES @thi360/api-client` xanh [owner: this task]
- Android đọc hợp đồng mới → `AND-UT 'vn.unicom.thi360.core.network.ContractFixturesTest'` (hoãn tới cổng wave 3) [owner: T10]
- iOS đọc hợp đồng mới → `IOS-UT ContractFixturesTests` (hoãn tới cổng wave 3) [owner: T11]

**Test plan:**

- AC-1: `BE-IT 'MobileOpenApiExportIT#exportsFilteredMobileOpenApiJsonToTarget'`; `OPENAPI` (chạy lại toàn lớp); `GEN-CLEAN`
- AC-2: `FIX-CERT RealtimeContractFixturesIT`; `FIX-OLD`
- Regression: các lệnh ở Impact.
- Risk tests: lệch hợp đồng mobile của UNI-3290 (AC-2, Impact). Đỏ trước (red-first): `red: BE-IT 'MobileOpenApiExportIT#exportsFilteredMobileOpenApiJsonToTarget' (cũ operationId của GET /api/v1/me/events trên fullSpec trước lọc: thiếu → mới streamMyEvents)`.
- Test data: tài khoản tạo trong IT; khóa IT A5.
- Not tested: giải mã phía app (T10, T11, dòng hoãn).

**Design / references:** B1.2, B3, B4; `TJ/MobileOpenApiExportIT.java`; `MobileFixtureCertifier` (không đổi).

## T2 · Header `Thi360-Principal`, read-all có chủ dự kiến, phát khi đánh dấu đã đọc

**Spec:** ĐT 18 (phía máy chủ: header, read-all 409), ĐT 26 (chủ dự kiến qua tham số), ĐT 5 và ĐT 33 (điểm ghi `markRead`, `markAllRead`).

**Lane owner:** lead (focus: backend bảo mật)

**Domain shape:**

- `record PrincipalTag(String value)`; `PrincipalTag.of(Realm realm, UUID accountId, byte[] key)` = base64url không đệm của HMAC-SHA256(`realm + ":" + accountId`).
- `PrincipalKeyProperties` theo mẫu `CtxProperties` (B3); `PrincipalHeaderFilter extends OncePerRequestFilter`, đặt sau `SessionFilter`; bỏ qua GET công khai cache được (`AppearanceController`, `StorefrontPublicController`).
- Read-all: `readAll(UUID userId, Set<Kind> supports, Optional<String> expectedPrincipal)` → `Ok(changedRows) | Mismatch`.

**Deliverables:**

- `B/shared/security/{PrincipalTag,PrincipalHeaderFilter,PrincipalKeyProperties}.java`; đăng ký trong `SecurityConfig`; khóa ở `R/application.yml` gốc và khối `dev`, `test` (B3); `.env.example` chỉ thêm tên biến và chỉ dẫn, không giá trị (B3).
- `MeNotificationController` read-all nhận `expectedPrincipal`; lệch → 409 `PRINCIPAL_MISMATCH` (vi/en), không cập nhật.
- `StudentNotificationQuery.markRead`, `markAllRead`: phát `Signal(LEARNER_BELL, null, Owner(userId, APP, null))` khi có dòng đổi.
- Header chủ khai báo ở hai operation luồng và read-all; tham số mới trong hai OpenAPI; fixture `me-notifications-read-all-409.json`.

**Owned paths:** `B/shared/security/{PrincipalTag,PrincipalHeaderFilter,PrincipalKeyProperties}.java`; `B/shared/security/SecurityConfig.java` (đăng ký filter); `RT/api/{MeEventsController,AdminEventsController}.java` (chỉ khai báo header chủ trong OpenAPI); `B/attempt/api/MeNotificationController.java`; `B/attempt/notification/StudentNotificationQuery.java`; `R/application.yml` (khóa principal); `TR/application-test.yml`; `R/messages{,_vi,_en}.properties` (khóa `PRINCIPAL_MISMATCH`, cuối tệp); `.env.example`; `TJ/shared/security/{PrincipalHeaderIT,PrincipalKeyConfigTest}.java`; `TJ/realtime/RealtimeStreamIT.java` (thêm ca header chủ); `TJ/attempt/notification/MeNotificationApiIT.java`; `TJ/mobilecontract/{MobileNotificationFixturesIT,MobileFixtureInventoryTest}.java` (mục 409; sau khi T13 merge, B2.2); `TJ/MobileOpenApiExportIT.java` (chỉ thêm assert header, tham số, 409; sau khi T13 merge); `contracts/mobile/api/{index.json,me-notifications-read-all-409.json}`; tệp sinh qua `OPENAPI`.

**Out of scope:** so chủ phía client (T3, T10, T11); danh mục `attempt.tsv` (T5 khai báo hai điểm phát của T2); `perf/stack` (T12).

**Acceptance:**

- AC-1: ĐT 18 — header có trên JSON 200, 204, 4xx sau xác thực và trên **cả hai luồng**; cùng tài khoản qua hai phiên và hai cấu hình máy cùng khóa → cùng giá trị; khác tài khoản hoặc realm → khác; giá trị không chứa UUID tài khoản — evidence: `PrincipalHeaderIT`, `RealtimeStreamIT`.
- AC-2: ĐT 18 — GET `AppearanceController`, `StorefrontPublicController` (`public, max-age=60`) không có header kể cả khi mang Bearer; request không phiên không có header — evidence: `PrincipalHeaderIT`.
- AC-3: ĐT 18 — read-all với `expectedPrincipal` khớp → 204; lệch → 409 `PRINCIPAL_MISMATCH`, mọi dòng giữ chưa đọc; thiếu tham số → như hôm nay (có và không `supports`) — evidence: `MeNotificationApiIT`.
- AC-4: ĐT 5 — đọc một tin chưa đọc, đọc cả lô có thay đổi → `learner.bell` tới đúng chủ sau commit; tin đã đọc, không dòng khớp `supports`, 409 sai chủ, rollback → không phát — evidence: `MeNotificationApiIT` (`RecordingSignalSink`).
- AC-5: Khóa: thiếu, rỗng, dưới 32 byte ở profile `api` và `worker` (không `dev`/`test`) → khởi động lỗi nêu tên thuộc tính; đầu ra lỗi và log không chứa chuỗi khóa thử; profile `dev`, `test` chạy không cần biến — evidence: `PrincipalKeyConfigTest` (bắt `OutputCaptureExtension`).
- AC-6: Hợp đồng: thêm assert vào `MobileOpenApiExportIT#exportsFilteredMobileOpenApiJsonToTarget` trên spec đầy đủ trước lọc và đầu ra lọc: header `Thi360-Principal` ở 200 của hai luồng (mobile: `streamMyEvents`) và read-all, tham số `expectedPrincipal`, phản hồi 409; fixture 409 được chứng nhận; fixture 401/403 của T13 vẫn chứng nhận sau khi T2 đổi filter; fixture cũ không đổi byte — evidence: `MobileOpenApiExportIT#exportsFilteredMobileOpenApiJsonToTarget`, `OPENAPI`, `FIX-CERT RealtimeContractFixturesIT,MobileNotificationFixturesIT`, `GEN-CLEAN`, `FIX-OLD`.

**Impact outside the task:**

- Mọi phản hồi đã xác thực đi qua filter mới (`SecurityConfig`) → `BE-IT RequirePermissionAnyOfIT,AdminApiForbiddenMatrixIT` xanh [owner: this task]
- Cache công khai (`AppearanceController`, `StorefrontPublicController`) → `BE-IT AppearanceApiIT,StorefrontPublicApiIT` xanh [owner: this task]
- Read-all và đánh dấu đã đọc của web và app cũ → ca cũ của `BE-IT MeNotificationApiIT,StudentNotificationWriterIT` xanh [owner: this task]
- Khởi động `worker,test` → `BE-IT WorkerProfileStartupIT` xanh [owner: this task]
- e2e khởi động backend profile `dev` không biến mới → `E2E e2e/tests/realtime-student.spec.ts` (hoãn tới cổng wave 3) [owner: T8]
- Web học viên so header trên phản hồi thật → `WS src/providers/query-provider.test.tsx src/features/session/session-switch.test.tsx` (hoãn tới cổng wave 3) [owner: T8]
- Web admin so header trên phản hồi thật → `WA src/providers/query-provider.test.tsx` (hoãn tới cổng wave 3) [owner: T9]
- Android so header và gửi tham số → `AND-UT 'vn.unicom.thi360.core.network.PrincipalInterceptorTest'` (hoãn tới cổng wave 3) [owner: T10]
- Android giải mã fixture 409 → `AND-UT 'vn.unicom.thi360.core.network.ContractFixturesTest'` (hoãn tới cổng wave 3) [owner: T10]
- iOS so header và gửi tham số → `IOS-UT PrincipalMiddlewareTests` (hoãn tới cổng wave 3) [owner: T11]
- iOS giải mã fixture 409 → `IOS-UT ContractFixturesTests` (hoãn tới cổng wave 3) [owner: T11]
- Danh mục `attempt` đếm hai điểm phát mới → `BE-UT EmitCatalogScanTest` (hoãn tới cổng wave 2) [owner: T5]

**Test plan:**

- AC-1: `PrincipalHeaderIT`, IT, `BE-IT PrincipalHeaderIT,RealtimeStreamIT`
- AC-2: `PrincipalHeaderIT#publicCachedNoHeader`, `BE-IT 'PrincipalHeaderIT#publicCachedNoHeader'`
- AC-3: `MeNotificationApiIT`, `BE-IT MeNotificationApiIT`
- AC-4: `MeNotificationApiIT` (ca tín hiệu), `BE-IT MeNotificationApiIT`
- AC-5: `PrincipalKeyConfigTest` (`ApplicationContextRunner`, không Docker), `BE-UT PrincipalKeyConfigTest`
- AC-6: `BE-IT 'MobileOpenApiExportIT#exportsFilteredMobileOpenApiJsonToTarget'`; `OPENAPI`; `FIX-CERT RealtimeContractFixturesIT,MobileNotificationFixturesIT`; `GEN-CLEAN`; `FIX-OLD`
- Regression: các lệnh ở Impact.
- Risk tests: rò định danh (AC-1), cache dùng chung (AC-2), ghi sai tài khoản (AC-3). Đỏ trước (red-first): `red: BE-IT 'MeNotificationApiIT#readAllMismatchKeepsUnread' (cũ 204, dòng đã đọc → mới 409, dòng chưa đọc)`, `red: BE-IT 'PrincipalHeaderIT#headerOnAuthenticatedJson' (cũ không header → mới có header)`, `red: BE-IT 'MeNotificationApiIT#markReadSignalsOwner' (cũ 0 tín hiệu → mới 1)`.
- Test data: tài khoản IT; khóa mặc định của profile `test`.
- Not tested: khóa thật của demo (ngoài repo).

**Design / references:** đặc tả AC-18, §7; `B/shared/security/CtxProperties.java`; `R/application.yml` khối `dev`, `test`; `B/attempt/notification/StudentNotificationQuery.java:33-42,83-124`.

## T3 · Proxy web, luồng `fetch`, so chủ, refresh lỗi tạm không đăng xuất, giữ mã lỗi 403

**Spec:** ĐT 18 (client web), ĐT 26 (proxy), ĐT 32 (proxy và phục hồi phía client), ĐT 20 (phân biệt 403 tài nguyên với `ORIGIN_INVALID`); D-7.

**Lane owner:** lead (focus: TypeScript, Next proxy)

**Domain shape:**

- `SseFrame`, `StreamOpen`, `PrincipalGuard` (B1.4).
- `RefreshOutcome = { kind: "refreshed"; … } | { kind: "rejected" } | { kind: "transient" }` trong `WK/session-refresh.ts`; `refreshSessionOnServer` giữ các trường `ok`, `cookieHeader`, `setCookies` cho `WK/navigation-session.ts:33-44` (thêm `kind`, không bỏ trường cũ). `NavigationSession` thêm `unavailable: boolean` (true khi `kind = "transient"`, khi đó `setCookies` rỗng).
- `DeskHttpError(status, code?: string)`: giữ `code` của `ApiError` cho mọi 4xx (không chỉ 409).

**Deliverables:**

- `AC/events.ts`: `openEventStream(client, path, { signal, guard })` đọc mã HTTP, mã lỗi và `Thi360-Principal` trước khung đầu, phân tích khung theo WHATWG (dòng `event`, `data`, chú thích, CRLF, ranh giới chunk giữa dòng và giữa ký tự UTF-8).
- `AC/principal.ts` (QC-3): middleware ghi `epoch` lúc gửi; phản hồi của epoch cũ hoặc header lệch → `onMismatch` (chỉ với lệch), bỏ phản hồi bằng `PrincipalMismatchError`; phản hồi không header không so; `bind`/`reset` tăng epoch kể cả cùng giá trị.
- `AC/admin-desk.ts`: `DeskHttpError` giữ mã lỗi 403/404 (`AuditHttpError` đã giữ `detail`).
- `WK/session-refresh.ts`, `WK/proxy.ts`: refresh **trước khi gửi** lỗi mạng/hết giờ/5xx → 503 `SESSION_REFRESH_UNAVAILABLE`, 0 lần gọi upstream; refresh **sau 401** lỗi tạm → 503, đúng 1 lần gọi upstream (lần đã 401), không gửi lại; refresh bị từ chối thật như hôm nay; luồng đi thẳng, `accept-encoding: identity` cho path luồng; hủy upstream khi tab đóng; timeout 60 giây chỉ chờ header.
- `WK/navigation-session.ts` chuyển tiếp `transient` thành `unavailable`; `WA/proxy.ts`, `WS/proxy.ts`: lượt điều hướng tới trang cần phiên mà `unavailable` → 503 (trang tĩnh ngắn song ngữ), không xóa cookie, không chuyển đăng nhập; khách không có refresh cookie, route công khai, `/login`, `/register` và từ chối thật giữ như hôm nay.
- `WK/client.ts` `createUnauthorizedRecovery`: refresh lỗi tạm (503, mất mạng) → không `clearSessionBestEffort`, không chuyển trang, cho lần sau thử lại; từ chối thật giữ đường cũ.

**Owned paths:** `AC/{events,principal}.ts` và test cùng tên; `AC/admin-desk.ts`, `AC/admin-desk.test.ts`; `AC/index.ts` (chỉ thêm export); `WK/{proxy,session-refresh,client,navigation-session}.ts` và test cùng tên; `WA/proxy.ts`, `WA/proxy.test.ts`, `WS/proxy.ts`, `WS/proxy.test.ts` (B2.2; không thuộc UNI-3290).

**Out of scope:** bộ phân phối, Web Locks (T4); nối vào app, đổi assert ở query provider (T8, T9); nginx (T12).

**Acceptance:**

- AC-1: ĐT 26 — upstream giả phát hai khung cách 2 giây: client nhận khung 1 trước khi khung 2 được phát; luồng quá 60 giây (đồng hồ giả) không bị cắt; client hủy → upstream nhận abort; giữ `Thi360-Principal`, cookie, refresh — evidence: `proxy.test.ts`.
- AC-2: ĐT 32 — refresh trước khi gửi lỗi mạng, hết giờ, 502/503 → 503, upstream 0 lần; 401 rồi refresh lỗi tạm → 503, upstream đúng 1 lần, không gửi lại; refresh 400/401 → như hôm nay — evidence: `proxy.test.ts`, `session-refresh.test.ts`.
- AC-3: ĐT 32 — `createUnauthorizedRecovery` với refresh lỗi 503 hoặc mất mạng: không dọn phiên, không chuyển đăng nhập, lần sau hồi phục; refresh 401 thật → đường cũ — evidence: `client.test.ts`.
- AC-4: ĐT 18, QC-3 — guard đã bind: phản hồi lệch gọi `onMismatch` và không tới caller; phản hồi không header đi qua; `openEventStream` với header lệch trả `{ kind: "mismatch" }` và không khung nào; luồng 401/403 → `rejected` kèm mã lỗi, trước khung đầu; A → B → A: phản hồi gửi ở epoch A đầu về sau `bind(A)` lần hai bị bỏ; cùng chủ `bind` lại thì epoch tăng — evidence: `principal.test.ts`, `events.test.ts`.
- AC-5: Bộ phân tích: CRLF, chú thích `:`, dòng bị cắt giữa chunk, ký tự nhiều byte bị cắt, `data` không phải JSON → bỏ khung đó và đọc tiếp — evidence: `events.test.ts`.
- AC-6: ĐT 20 — `DeskHttpError` từ phản hồi HTTP thật 403 có `code = "ORIGIN_INVALID"` và 403 tài nguyên có mã khác; hai lỗi phân biệt được; nội dung lỗi không ra ngoài lỗi (giữ kín `detail`) — evidence: `admin-desk.test.ts`.
- AC-7: ĐT 32 — điều hướng tới trang cần phiên khi `thi360_ctx` hết hạn, còn refresh cookie, refresh lỗi tạm (503, mất mạng, hết giờ) → 503, không `set-cookie` xóa, không chuyển `/login`; lượt sau refresh được → vào trang; refresh 401 thật → về đăng nhập như hôm nay; khách và route công khai không đổi — evidence: `navigation-session.test.ts`, `proxy.test.ts` của hai web.

**Impact outside the task:**

- Mọi request qua proxy hai web (`createProxyHandlers`) → `PKG @thi360/web-kit src/proxy.test.ts src/session-refresh.test.ts src/client.test.ts` xanh [owner: this task]
- Nạp phiên phía server (`navigation-session.ts`) → `PKG @thi360/web-kit src/navigation-session.test.ts` (tạo nếu chưa có) xanh [owner: this task]
- Bàn hỗ trợ dùng `DeskHttpError` → `PKG @thi360/api-client src/admin-desk.test.ts` xanh [owner: this task]
- Hai web biên dịch với export mới → `TYPES @thi360/web-admin`, `TYPES @thi360/web-student` xanh [owner: this task]
- Assert "refresh 500 → logout" trong query provider web admin → `WA src/providers/query-provider.test.tsx` (hoãn tới cổng wave 3) [owner: T9]
- Assert "refresh 500 → logout" trong query provider web học viên → `WS src/providers/query-provider.test.tsx` (hoãn tới cổng wave 3) [owner: T8]

**Test plan:**

- AC-1: `proxy.test.ts` (upstream giả bằng `ReadableStream`), `PKG @thi360/web-kit src/proxy.test.ts`
- AC-2: `PKG @thi360/web-kit src/proxy.test.ts src/session-refresh.test.ts`
- AC-3: `client.test.ts`, `PKG @thi360/web-kit src/client.test.ts`
- AC-4: `PKG @thi360/api-client src/principal.test.ts src/events.test.ts` (gồm ca chung QC-3 `-t "session epoch"`)
- AC-5: `PKG @thi360/api-client src/events.test.ts`
- AC-6: `admin-desk.test.ts` (phản hồi `Response` thật qua `openapi-fetch`), `PKG @thi360/api-client src/admin-desk.test.ts`
- AC-7: `PKG @thi360/web-kit src/navigation-session.test.ts`; `WA src/proxy.test.ts`; `WS src/proxy.test.ts`
- Regression: các lệnh ở Impact; `TYPES @thi360/api-client`, `TYPES @thi360/web-kit`.
- Risk tests: phân phối khung sai người (AC-4), dọn phiên nhầm (AC-2, AC-3). Đỏ trước (red-first): `red: PKG @thi360/web-kit src/proxy.test.ts -t "pre-send refresh 5xx returns 503 without upstream" (cũ: mã proxy hiện có gọi upstream 1 lần, trả 401 → mới 0 lần, 503)`. Hồi quy (QC-4): `client.test.ts -t "transient refresh keeps session"`, `events.test.ts -t "principal mismatch returns mismatch"`.
- Test data: `fetch` giả theo mẫu repo (không MSW).
- Not tested: nginx (T12 đo đủ chặng).

**Design / references:** `WK/proxy.ts:13,132-328`; `WK/client.ts:122-175`; `WK/navigation-session.ts:33-44`; `AC/admin-desk.ts:13-23`.

## T4 · Bộ phân phối web: một luồng mỗi origin, khỏe, lưới, dự phòng, đồng bộ

**Spec:** ĐT 14, ĐT 15, ĐT 16, ĐT 17, ĐT 19, ĐT 20 (`DenialStore`, QC-2), ĐT 21, ĐT 22, ĐT 30, ĐT 11 (lưới); D-5.

**Lane owner:** lead (focus: TypeScript, đồng thời)

**Domain shape:**

- `OpenStream`, `Health`, `SyncReason`, `RealtimeHub`, `createRealtimeHub`, `effectiveInterval`, `createSyncGate`, `createDeadlineDebt` (B1.4, P-14).
- Máy trạng thái nối lại: `Backoff = [5_000, 10_000, 30_000, 60_000…]`, một lịch tại một thời điểm; `evicted` → chờ ẩn rồi hiện; `forbidden` → chờ phiên mới (epoch tăng, QC-3).

**Deliverables:**

- `WK/realtime/hub.ts`, `leader.ts` (P-8), `health.ts` (`ready` trong 10 giây, im 60 giây), `schedule.ts` (`effectiveInterval`, lượt ngay khi chuyển dự phòng, nối lại theo `Backoff` khi origin còn tab hiện), `sync-gate.ts` (gộp lý do trước khi tải, đúng một lượt bù, số thế hệ để bỏ phản hồi cũ, ghi nợ khi tab ẩn), `deadline-debt.ts` (nợ bù đặc tả AC-17), `react.ts` (`RealtimeProvider`, `useRealtimeSync`, `useRealtimeInterval`), `index.ts`; export `./realtime` và peer `react` trong `package.json`; lockfile do `pnpm install` sinh.
- Thiếu `fetch` theo luồng, Web Locks hoặc BroadcastChannel → hub ở `unhealthy` vĩnh viễn, màn chỉ poll.
- `WK/realtime/denial.ts` (QC-2): `createDenialStore()` (cổng, nguồn = một GET, số thế hệ GET, đặt lại khi phiên mới), `gatedFetch(source, call)` (ghi nhận ngay tại lời gọi, trước mọi `catch`), `accepts(source, generation)` cho đường state cục bộ, và `isSessionLoss(error)` (401 sau refresh bị từ chối, 403 có mã phiên `APP_STUDENT_ONLY`, `ATTEMPT_ACCESS_FORBIDDEN`, `ORIGIN_INVALID`); hub đặt lại khi `epoch` đổi (QC-3), trạng thái 403 luồng chờ phiên mới.
- `package.json`: peer `react`, devDependency `@types/react` cùng phiên bản `packages/ui` đang dùng; lockfile do `pnpm install` sinh.

**Owned paths:** `WK/realtime/**` (gồm `denial.ts` và test); `packages/web-kit/package.json`; phần importer `packages/web-kit` của `pnpm-lock.yaml`.

**Out of scope:** từng màn (T8, T9); mở luồng và so chủ (T3, dùng qua `OpenStream`).

**Acceptance:**

- AC-1: ĐT 14, ĐT 15 — mở khi có màn nghe và tab hiện; đóng sau 60 giây mọi tab ẩn (không coi là lỗi); khỏe chỉ sau `ready` trong 10 giây; lỗi, EOF, đóng, im 60 giây → không khỏe — evidence: `hub.test.ts`, `health.test.ts`.
- AC-2: ĐT 16 — đồng bộ khi tín hiệu khớp chủ đề/khóa, tín hiệu không khóa, `ready`, `resync`, tab hiện lại; tab ẩn ghi nợ, hiện thì một lượt; đăng ký trước lượt đọc đầu; lý do đến khi đang tải → đúng một lượt bù; phản hồi của thế hệ cũ đến muộn không ghi đè; màn đã dừng không chạy lại; màn gắn vào kênh **đã khỏe** sau khi đọc từ cache (không có `ready` mới, chưa có khung kế) → đúng một GET — evidence: `sync-gate.test.ts`.
- AC-3: ĐT 17, D-5 — `effectiveInterval(base)` khỏe = `max(base, 60_000)`, base ≥ 60 giây giữ, `false` giữ `false`; nợ bù theo B1.5 (2): màn đã giãn tới hạn (119/120/121 giây) mà chưa ở trạng thái cuối → đúng một GET bắt đầu từ hạn trở đi, áp trước khi báo hết hạn, kể cả khi `ready` chậm; GET bắt đầu trước hạn và về sau hạn không thay lượt đó; màn chưa từng giãn như hôm nay — evidence: `schedule.test.ts`, `deadline-debt.test.ts`.
- AC-4: ĐT 19, ĐT 21, ĐT 22 — vào dự phòng: đóng luồng, mỗi màn đã giãn và đang hiện chạy ngay một lượt rồi theo chu kỳ cũ (B1.5 (1), lịch hữu hạn không thêm GET); nối lại sau 5, 10, 30, rồi mỗi 60 giây, một lịch, không thêm GET, không dời hẹn giờ poll; `evicted` → chỉ thử ở lần ẩn → hiện sau sự kiện; mở bị 403 → không nối tới khi có phiên mới; không ném lỗi ra giao diện; đăng xuất hoặc 401 thật khi lịch nối lại đã đặt → tiến đồng hồ quá backoff không mở luồng, không GET; `ready` hay tín hiệu tới trước hạn đã chọn không gây GET vì chờ quá hạn — evidence: `schedule.test.ts`, `hub.test.ts`.
- AC-5: ĐT 30 — hai tab giả lập: một luồng; tab theo chỉ nhận khung có chủ khớp; tab mới gia nhập nhận trạng thái và tuổi khung, không coi là `ready`; tab giữ treo → tab theo tự vào dự phòng sau 60 giây im; tab giữ rời trang → tab khác lấy khóa, mở luồng mới, mọi tab đồng bộ sau `ready`; thiếu API → chỉ poll — evidence: `leader.test.ts`.
- AC-6: Gói tự build: checkout sạch `pnpm install --frozen-lockfile` thành công; kiểu React có sẵn trong gói (typecheck cô lập qua); web-kit không nhập `@thi360/api-client`, `@tanstack/react-query` — evidence: lệnh ở Test plan.
- AC-7: ĐT 20, QC-2, QC-3 — `DenialStore`: 403/404 ẩn cả nhóm cổng; 5xx không đổi; 2xx của GET bắt đầu trước lần từ chối gần nhất không mở; 2xx của chính nguồn bắt đầu sau mới mở; `gatedFetch` ghi nhận trước khi `call` ném vào `catch` của người gọi; `accepts` từ chối ghi state của thế hệ cũ; phiên mới → store rỗng, đọc lại `/me` cùng phiên → không đổi; `isSessionLoss` đúng với 401 thật và ba mã phiên, sai với 403 tài nguyên, 404, 503; hub: luồng 403 rồi phiên mới cùng chủ → mở lại được, hai nhịp `/me` cùng phiên → không thử lại — evidence: `denial.test.ts`, `hub.test.ts`.

**Impact outside the task:**

- Gói `@thi360/web-kit` ở hai web (export mới, peer) → `TYPES @thi360/web-kit`, `TYPES @thi360/web-admin`, `TYPES @thi360/web-student` xanh [owner: this task]
- Test hiện có của web-kit dùng chung gói (export và `package.json` đổi) → `PKG @thi360/web-kit src/client.test.ts src/proxy.test.ts` xanh [owner: this task]
- Màn web học viên dùng hook và `isSessionLoss` → `WS src/providers/query-provider.test.tsx` (hoãn tới cổng wave 3) [owner: T8]
- Màn web admin dùng hook và `isSessionLoss` → `WA src/providers/query-provider.test.tsx` (hoãn tới cổng wave 3) [owner: T9]

**Test plan:**

- AC-1: `PKG @thi360/web-kit src/realtime/hub.test.ts src/realtime/health.test.ts`
- AC-2: `PKG @thi360/web-kit src/realtime/sync-gate.test.ts`
- AC-3: `PKG @thi360/web-kit src/realtime/schedule.test.ts src/realtime/deadline-debt.test.ts`
- AC-4: `PKG @thi360/web-kit src/realtime/schedule.test.ts src/realtime/hub.test.ts`
- AC-5: `PKG @thi360/web-kit src/realtime/leader.test.ts`
- AC-6: `git clean -xfd -n` xác nhận checkout sạch rồi `pnpm install --frozen-lockfile`; `TYPES @thi360/web-kit`; `SCAN-NONE "from ['\"](@thi360/api-client|@tanstack/react-query)" packages/web-kit/src/realtime`
- AC-7: `PKG @thi360/web-kit src/realtime/denial.test.ts src/realtime/hub.test.ts`
- Regression: các lệnh ở Impact.
- Risk tests: đồng thời nhiều tab (AC-5), một lượt bù (AC-2), biên hạn (AC-3), mở lại sai cổng (AC-7). Đỏ trước (red-first): `red: PKG @thi360/web-kit src/realtime/denial.test.ts -t "late 2xx started before denial stays hidden" (cũ: store thân rỗng cho mọi nguồn hiện → mới ẩn)`. Hồi quy (QC-4): `sync-gate.test.ts -t "reason during load triggers exactly one follow-up"`, `deadline-debt.test.ts -t "stretched screen reads once from deadline"`.
- Test data: `OpenStream` giả; Web Locks, BroadcastChannel giả trong test.
- Not tested: trình duyệt thật (T8 `E2E`).

**Design / references:** đặc tả AC-14…AC-17, AC-19, AC-20, AC-21, AC-30; D-5; `packages/ui/package.json:42-55`.

## T5 · Điểm phát `attempt`, `ai`, chuông khi chèn và `ops.queues` từ bảng chấm

**Spec:** ĐT 5 (dòng `attempt.*`, `ai.*`, `student_notification` khi chèn, `ops.queues` từ `attempt_item`, `essay_assignment`, `essay_grade`, `regrade_case`), ĐT 6 (người nhận học viên), ĐT 33 (danh mục `attempt`, `ai`).

**Lane owner:** lead (focus: backend attempt)

**Domain shape:**

- `Signal(ATTEMPT, attemptId, Owner(userId, APP, null))`; `Signal(PRACTICE_COMMENTARY, null, Owner(userId, APP, null))`; `Signal(LEARNER_BELL, null, Owner(userId, APP, null))`; `Signal(OPS_QUEUES, null, Staff({GRADING.VIEW, GRADING.MODIFY, GRADING.MANAGE}, null))`.
- Helper nội bộ `AttemptSignals` (module `attempt`), `AiSignals` (module `ai`); điểm ghi gọi helper.
- Nguồn chủ và khóa theo P-16.

**Deliverables:**

- Lời gọi phát ở mọi điểm ghi bảng nguồn của `attempt` và `ai` theo đặc tả AC-5: `PublishedScoreCorrections`, `EssayDraftSinkAdapter` (P-16), `JdbcStudentNotificationWriter` (chuông hệ thống và lô của UNI-3290), `LeasedTaskWriter` (giải thích, nhận xét), entity JPA `Attempt`, `AttemptItem`, `AttemptPart`, `EssayGrade`, `RegradeCase` và dịch vụ chấm/phúc khảo ghi chúng (`AttemptGradingService`, `EssayGradingService`, `RegradeCaseService` nếu bộ quét chỉ ra); cập nhật lô phát cho đúng khóa đã đổi; thu hồi lease thất bại không phát.
- Điểm miễn khai báo "không phát" kèm lý do: lưu đáp án/vị trí, heartbeat, nháp chấm với `attempt` (vẫn `ops.queues`), `ai.task`/`ai.output` của `ESSAY_DRAFT`.
- `TR/realtime/emit-catalog/{attempt,ai}.tsv` đầy đủ (gồm hai điểm phát T2 trong `StudentNotificationQuery`), xóa `pending`; khai báo tay `AttemptRepository.captureOfficialGrade`, cập nhật ngầm `attempt_item` trong `AttemptGradingService`.

**Owned paths:** lớp ghi bảng nguồn trong `B/attempt/**` trừ `StudentNotificationQuery.java`, `MeNotificationController.java` (chỉ thêm lời gọi phát và helper `AttemptSignals`), `B/ai/**` (chỉ thêm lời gọi phát và `AiSignals`); `TR/realtime/emit-catalog/{attempt,ai}.tsv`; `TJ/realtime/emit/{AttemptSignalsIT,AiSignalsIT,BellSignalsIT}.java`; `TJ/ai/task/LeasedTaskWriterTest.java` (chỉ constructor).

**Out of scope:** module khác; client; đổi logic nghiệp vụ; SPI của UNI-3290.

**Acceptance:**

- AC-1: ĐT 5 `attempt` — mỗi nhóm thay đổi (bắt đầu, đóng phần, nộp, chấm xong, công bố, sửa điểm, phúc khảo, bù `COMPENSATED`) phát `attempt` đúng chủ và `attemptId` sau commit; rollback, ghi 0 dòng, mất lease không phát; lưu đáp án đơn thuần không phát; chấm nhiều câu cùng lượt trong một giao dịch thật → đúng một bàn giao `attempt` sau commit, rollback → không bàn giao (QC-1 b) — evidence: `AttemptSignalsIT`.
- AC-2: ĐT 5 `ai` (P-16) — nháp chấm tự luận `markGenerating`/`publish`/`markFailed` khi thực sự đổi dòng phát `attempt` với `attemptId` (tra `AttemptItem.getAttemptId()` rồi `Attempt.getUserId()`, ≠ `itemId`) của đúng chủ; nhánh trả sớm của sink và đầu ra không còn hiện hành (`stillCurrent = false`, xung đột) không phát; giải thích AI xong phát `attempt` của lượt đó; nhận xét phân tích xong phát `practice.commentary` tới chủ; chủ khác không nhận — evidence: `AiSignalsIT`.
- AC-3: ĐT 5 `learner.bell` — ghi chuông hệ thống và lô thông báo admin phát một tín hiệu mỗi người nhận thực sự được chèn; lô có dòng trùng (`ON CONFLICT DO NOTHING`) xen dòng mới chỉ phát cho dòng mới; phát lỗi không làm lỗi lô — evidence: `BellSignalsIT`.
- AC-4: ĐT 5 `ops.queues` — câu chấm đổi trạng thái, giao chấm tự luận, lưu nháp chấm, phúc khảo phát `ops.queues` tới nhân viên có một trong ba quyền chấm — evidence: `AttemptSignalsIT`.
- AC-5: ĐT 33 — danh mục `attempt`, `ai` khớp đúng tập và số lần — evidence: `EmitCatalogScanTest`.
- AC-6: QC-1 khung thật — mỗi chủ đề `attempt`, `practice.commentary`, `learner.bell`, `ops.queues` (nguồn chấm) gọi `assertRecipients` một lần: đúng chủ/nhân viên nhận khung qua bus thật, người khác không; chủ mất tư cách học viên (khóa tài khoản) giữa lúc xếp và lúc ghi → không nhận — evidence: `AttemptSignalsIT`, `AiSignalsIT`, `BellSignalsIT`.

**Impact outside the task:**

- Chấm, công bố, phúc khảo (chỉ chạy, không sửa; B2.1) → `BE-IT EssayGradedNotificationIT,AppealFlowIT,StaffRegradeIT,EssayContractIT` xanh [owner: this task]
- Ghi chuông của UNI-3290 → `BE-IT StudentNotificationWriterIT,MeNotificationApiIT` xanh [owner: this task]
- Tác vụ AI (`LeasedTaskWriter`, nháp tự luận, nhận xét) → `BE-UT LeasedTaskWriterTest`, `BE-IT AiTaskRecoveryIT,AiTaskConcurrencyIT,EssayDraftReplayIT,EssayDraftLateResultIT,CommentaryPublishIT` xanh [owner: this task]
- Dịch vụ chấm thuần (`AttemptGradingService`, transaction manager giả) → `BE-UT AttemptGradingServiceTest` xanh, không sửa [owner: this task]
- Ranh giới module → `BE-MOD` xanh [owner: this task]

**Test plan:**

- AC-1: `AttemptSignalsIT` (`RecordingSignalSink`), `BE-COMPILE`, `BE-IT AttemptSignalsIT`
- AC-2: `AiSignalsIT`, `BE-IT AiSignalsIT`
- AC-3: `BellSignalsIT`, `BE-IT BellSignalsIT`
- AC-4: `AttemptSignalsIT`, `BE-IT AttemptSignalsIT`
- AC-5: `BE-UT EmitCatalogScanTest`
- AC-6: `BE-IT 'AttemptSignalsIT#realStreamRecipients','AiSignalsIT#realStreamRecipients','BellSignalsIT#realStreamRecipients'`
- Regression: các lệnh ở Impact. Hồi quy âm: `BellSignalsIT#conflictDoNothingEmitsNothing`, `AttemptSignalsIT#rollbackEmitsNothing`, `AttemptSignalsIT#lostLeaseEmitsNothing`.
- Risk tests: rollback, 0 dòng, mất lease không phát; lớp có cả điểm phát và miễn kiểm cả hai. Đỏ trước (red-first): `red: BE-IT 'AttemptSignalsIT#correctionPublishEmitsAfterCommitToOwner' (cũ 0 tín hiệu → mới 1 tín hiệu attempt đúng chủ)`, `red: BE-IT 'AiSignalsIT#essayDraftPublishSignalsAttemptOwner' (cũ 0 tín hiệu → mới 1 với attemptId)`.
- Test data: dữ liệu IT dựng bằng SQL như các IT attempt hiện có; khóa IT A5.
- Not tested: thời gian đầu-cuối (T12).

**Design / references:** đặc tả AC-5, AC-33; `B/attempt/application/essay/EssayDraftSinkAdapter.java:60-120`; `B/ai/application/explanation/ExplanationTaskSpec.java:77,124`; `B/ai/application/commentary/CommentaryTaskSpec.java:79`; `B/ai/application/task/LeasedTaskWriter.java`.

## T6 · Điểm phát hỗ trợ: `support.thread`, `support.upload`, `desk.tickets`

**Spec:** ĐT 5 (dòng `support.*`), ĐT 6, ĐT 29, ĐT 33 (danh mục `support`).

**Lane owner:** lead (focus: backend support)

**Domain shape:**

- `Signal(SUPPORT_THREAD, ticketId, Owner(ownerId, APP, ticketRef))`; tệp đã gắn `Signal(SUPPORT_UPLOAD, ticketId, Owner(ownerId, APP, ticketRef))`; tệp nháp chưa gắn `Signal(SUPPORT_UPLOAD, messageKey, Owner(uploaderId, APP, null))`; `Signal(DESK_TICKETS, null, Staff({SUPPORT.VIEW}, null))`; `ticketRef = new ResourceRef("ticket", ticketId)`.
- Quy tắc học viên thấy được: tin công khai, kết luận, bổ sung, trạng thái phiếu; không NOTE, không tệp NOTE, không phiếu SYSTEM không chủ.

**Deliverables:**

- Lời gọi phát ở `TicketIntake`, `TicketWorkflow`, `QuestionConflictService`, `EvidenceService`, `EvidencePrivacy`, `EvidenceRetention` và mọi điểm ghi `support.*` khác bộ quét tìm thấy; mọi ghi `support.*` phát `desk.tickets`.
- `B/support/realtime/TicketResourceAccess.java`: `ResourceAccess` kind `ticket` (người đọc được phiếu theo GET học viên hiện có; không xét tệp vừa bị giữ), kiểm theo `sid`, không dựa ngữ cảnh HTTP. Điểm phát chọn audience theo thay đổi (QC-1 a): tệp nháp chưa gắn → `Owner(người tải, resource = null)` khóa `messageKey`; tệp đã gắn, tin, trạng thái → `Owner(chủ phiếu, ticket)` khóa `ticketId`; mọi ghi `support.*` → thêm `Staff({SUPPORT.VIEW}, null)` cho `desk.tickets`. Tạo phiếu kèm tin đầu và tệp trong một giao dịch → mỗi chủ đề một bàn giao (QC-1 b).
- Ẩn/hiện do cách ly, giữ, gỡ giữ, xóa chủ: phát `support.thread` và `support.upload` theo quyền đọc phiếu.
- `TR/realtime/emit-catalog/support.tsv` đầy đủ, xóa `pending`.

**Owned paths:** lớp ghi bảng nguồn trong `B/support/**` (chỉ thêm lời gọi phát và helper `SupportSignals`); `B/support/realtime/TicketResourceAccess.java`; `TR/realtime/emit-catalog/support.tsv`; `TJ/realtime/emit/SupportSignalsIT.java`.

**Out of scope:** web; phân phối theo hàng hay người giao (đặc tả AC-6).

**Acceptance:**

- AC-1: ĐT 29 — tệp nháp chưa gắn: `support.upload` khóa `messageKey` chỉ tới người tải; tin công khai mới, kết luận, đổi trạng thái: `support.thread` khóa `ticketId` tới chủ — evidence: `SupportSignalsIT`.
- AC-2: ĐT 29 — tệp vừa bị giữ hoặc ẩn: chủ vẫn nhận `support.upload` và `support.thread`; thêm NOTE hoặc tệp NOTE: `desk.tickets` vẫn phát, học viên không nhận gì; phiếu SYSTEM không chủ: chỉ `desk.tickets` — evidence: `SupportSignalsIT`.
- AC-3: ĐT 5, ĐT 6 — mọi ghi `support.*` phát `desk.tickets` tới `SUPPORT.VIEW` bất kể hàng; platform admin nhận; ghi hỗ trợ rồi rollback, hoặc cập nhật 0 dòng → sink sau giao dịch không có `desk.tickets` lẫn `support.*` — evidence: `SupportSignalsIT`.
- AC-4: ĐT 33 — danh mục `support` khớp đúng tập và số lần — evidence: `EmitCatalogScanTest`.
- AC-5: QC-1 khung thật — `support.thread`, `support.upload`, `desk.tickets` mỗi chủ đề gọi `assertRecipients`: chủ phiếu nhận, học viên khác không, nhân viên `SUPPORT.VIEW` nhận `desk.tickets`; nháp chưa gắn (chưa có phiếu) tới người tải; nháp có `messageKey` trùng chuỗi `ticketId` của phiếu mà người tải đã mất quyền đọc: thay đổi phiếu không tới người đó, thay đổi nháp của chính người đó vẫn tới; chủ phiếu mất quyền đọc phiếu giữa lúc xếp và khung cuối → không nhận; tệp vừa bị giữ vẫn tới chủ; một phiếu tạo kèm tin và tệp → một khung `desk.tickets` — evidence: `SupportSignalsIT`, `RealtimeRoutingIT`.

**Impact outside the task:**

- Luồng phiếu, tin, sự kiện, giao dịch → `BE-IT SupportWorkflowEventIT,SupportEventTransactionIT` xanh [owner: this task]
- Bằng chứng, cách ly, thu hồi quyền đọc, dọn tệp → `BE-IT EvidenceReadRevocationIT,EvidenceRetentionIT` xanh [owner: this task]
- Ranh giới module → `BE-MOD` xanh [owner: this task]

**Test plan:**

- AC-1: `SupportSignalsIT` (`RecordingSignalSink`), `BE-COMPILE`, `BE-IT SupportSignalsIT`
- AC-2: `BE-IT SupportSignalsIT`
- AC-3: `BE-IT SupportSignalsIT`
- AC-4: `BE-UT EmitCatalogScanTest`
- AC-5: `BE-IT 'SupportSignalsIT#realStreamRecipients','SupportSignalsIT#draftKeyCollidesWithTicket',RealtimeRoutingIT`
- Regression: các lệnh ở Impact. Hồi quy âm: `SupportSignalsIT#noteNeverReachesLearner`, `SupportSignalsIT#rollbackEmitsNothing`, `SupportSignalsIT#zeroRowUpdateEmitsNothing`.
- Risk tests: ma trận riêng tư (NOTE, SYSTEM, nháp chỉ tới người tải). Đỏ trước (red-first): `red: BE-IT 'SupportSignalsIT#noteStillSignalsDesk' (cũ 0 tín hiệu desk.tickets → mới 1)`, `red: BE-IT 'SupportSignalsIT#heldFileStillSignalsOwner' (cũ 0 tín hiệu support.upload → mới 1)`.
- Test data: phiếu dựng qua API trong IT; khóa IT A5.
- Not tested: trùng chuỗi `messageKey`/`ticketId` (màn chỉ xác minh lại GET nó được gọi; T8, T11 kiểm phía client).

**Design / references:** đặc tả AC-5, AC-29; `B/support/intake/TicketIntake.java`; `B/support/workflow/TicketWorkflow.java`; `B/support/evidence/*`.

## T7 · Điểm phát đơn, lô nhập, kiểm đề, nhật ký

**Spec:** ĐT 5 (dòng `commerce.*`, `identity.import_batch`, `exam.exam_check_job`, `audit.audit_event`), ĐT 6 (chủ đề có khóa của nhân viên), ĐT 33 (danh mục `commerce`, `identity`, `exam`, `audit`).

**Lane owner:** lead (focus: backend nhiều module)

**Domain shape:**

- `Signal(ORDER_STATUS, orderCode, Owner(buyerId, APP, null))`; `Signal(OPS_QUEUES, null, Staff({ORDER.VIEW}, null))`; `Signal(ADMIN_IMPORT_BATCH, batchId, Staff({USER.MODIFY}, new ResourceRef("import-batch", batchId)))`; `Signal(ADMIN_EXAM_CHECK, jobId, Staff({EXAM.VIEW}, new ResourceRef("exam-check", jobId)))`; `Signal(AUDIT_FEED, null, Staff({AUDIT.VIEW}, null))`.
- `ResourceAccess` cho `ADMIN_IMPORT_BATCH` (trong `identity`) và `ADMIN_EXAM_CHECK` (trong `exam`), đúng điều kiện đọc của GET tương ứng.

**Deliverables:**

- Lời gọi phát ở điểm ghi `purchase_order`, `payment`, `refund` (`OrderExpiryRepository`, `QueryDrClaimRepository`, `AdminLateSuccessPaymentRepository`, entity `PurchaseOrder`, `Payment`, `Refund` và điểm khác bộ quét tìm thấy); `ImportBatchProcessorJob`, entity `ImportBatch` (không phát cho từng dòng nhập); `ExamCheckJobStore` (không phát `exam_check_run`); `ExamCheckRetentionJob` khai báo "không phát: job đã kết thúc, #31 đã dừng" (đặc tả AC-5), không thêm dependency; `AuditStoreRepository` chèn `audit_event` (chỉ khi `insertIdempotent` chèn thật). Miễn "không phát: chỉ dời lần hỏi kế" cho cập nhật chỉ đặt `next_query_at` của QueryDR (chuyển từ T5).
- Hai cài đặt `ResourceAccess`.
- `TR/realtime/emit-catalog/{commerce,identity,exam,audit}.tsv` đầy đủ, xóa `pending`.

**Owned paths:** lớp ghi bảng nguồn trong `B/commerce/**`, `B/identity/**` (chỉ `import_batch`), `B/exam/**` (chỉ `exam_check_job`), `B/audit/**` (chỉ chèn `audit_event`); `B/identity/realtime/ImportBatchKeyAccess.java`, `B/exam/realtime/ExamCheckKeyAccess.java`; `TR/realtime/emit-catalog/{commerce,identity,exam,audit}.tsv`; `TJ/realtime/emit/{OrderSignalsIT,AdminJobSignalsIT,AuditSignalsIT}.java`; `TJ/audit/capture/OperationsDeliveryRoleIT.java`, `TJ/commerce/payment/vnpay/QueryDrWorkerIT.java` (chỉ constructor, B4).

**Out of scope:** `attempt`, `support`; web admin.

**Acceptance:**

- AC-1: ĐT 5 `order.status` — đơn đổi trạng thái, thanh toán ghi nhận (kể cả thành công muộn, QueryDR) phát tới chủ đơn khóa mã đơn; người khác không nhận; rollback và cập nhật 0 dòng không phát; lượt QueryDR chỉ dời `next_query_at` → không `order.status`, không `ops.queues`; đổi trạng thái thật → đúng cặp `order.status` + `ops.queues` — evidence: `OrderSignalsIT`.
- AC-2: ĐT 5 `ops.queues` — đơn, thanh toán, hoàn tiền đổi phát tới nhân viên có `ORDER.VIEW` — evidence: `OrderSignalsIT`.
- AC-3: ĐT 5, ĐT 6 — lô nhập đổi trạng thái phát `admin.import-batch` tới nhân viên đọc được lô theo GET; kiểm đề đổi trạng thái job phát `admin.exam-check` khóa id job; thu hồi quyền rồi phát: không tới; ghi từng dòng nhập, ghi `exam_check_run` không phát; job đổi trạng thái rồi rollback → không bàn giao; nhân viên vừa được cấp `USER.MODIFY` mà snapshot chưa có → GET lô 403 và không khung `admin.import-batch`, snapshot cập nhật → GET 200 và nhận khung, quyền bị rút dù snapshot còn mã → không khung (chuyển từ T1) — evidence: `AdminJobSignalsIT`, `RealtimeRoutingIT` (ca thu hồi chạy lại sau khi T7 cài `ResourceAccess`).
- AC-4: ĐT 5 `audit.feed` — chèn `audit_event` phát tới `AUDIT.VIEW`; phát lại cùng khóa idempotent không chèn thì không phát; giao dịch chèn rồi rollback → không bàn giao; phát lỗi không làm lỗi giao dịch — evidence: `AuditSignalsIT`.
- AC-5: ĐT 33 — bốn danh mục khớp đúng tập và số lần — evidence: `EmitCatalogScanTest`.
- AC-6: QC-1 khung thật — `order.status`, `ops.queues` (nguồn đơn), `admin.import-batch`, `admin.exam-check`, `audit.feed` mỗi chủ đề gọi `assertRecipients`: đúng người nhận, người khác không, platform admin nhận chủ đề nhân viên; gỡ mã quyền giữa lúc xếp và lúc ghi → không nhận — evidence: `OrderSignalsIT`, `AdminJobSignalsIT`, `AuditSignalsIT`.

**Impact outside the task:**

- Thanh toán, QueryDR, chi tiết đơn → `BE-IT QueryDrWorkerIT,AdminOrderDetailIT` xanh [owner: this task]
- Hết hạn đơn (`OrderExpiryService` → `markExpired`), quyết định tiền về muộn (`LateSuccessReviewService` → hai UPDATE của `AdminLateSuccessPaymentRepository`) → `BE-IT 'OrderExpiryWorkerIT#ac17ExpiresUnpaidOrdersReleasesVoucherAndLeavesNonExpiredUntouched','LateSuccessReviewIT#acceptCountsPaymentAndFulfills+refundDecisionMakesExcess'` xanh [owner: this task]
- Nhập lô người dùng → `BE-IT ImportBatchAdminIT` xanh [owner: this task]
- Kiểm đề, dọn job (constructor `ExamCheckRetentionJob` không đổi) → `BE-IT ExamCheckCompletionIT,ExamCheckRetentionIT` xanh [owner: this task]
- Ghi nhật ký → `BE-IT OperationsDeliveryRoleIT` xanh [owner: this task]
- Ranh giới module sau khi `identity`, `exam` cài SPI → `BE-MOD` xanh [owner: this task]

**Test plan:**

- AC-1: `OrderSignalsIT` (`RecordingSignalSink`), `BE-COMPILE`, `BE-IT OrderSignalsIT`
- AC-2: `BE-IT OrderSignalsIT`
- AC-3: `BE-IT AdminJobSignalsIT,RealtimeRoutingIT`
- AC-4: `BE-IT AuditSignalsIT`
- AC-5: `BE-UT EmitCatalogScanTest`
- AC-6: `BE-IT 'OrderSignalsIT#realStreamRecipients','AdminJobSignalsIT#realStreamRecipients','AuditSignalsIT#realStreamRecipients'`
- Regression: các lệnh ở Impact.
- Risk tests: người nhận chủ đề có khóa (AC-3), đơn của người khác (AC-1), phát lại nhật ký (AC-4). Đỏ trước (red-first): `red: BE-IT 'OrderSignalsIT#paymentEmitsOnlyToBuyer' (cũ 0 tín hiệu → mới 1 tới người mua)`, `red: BE-IT 'AdminJobSignalsIT#importBatchKeyFollowsGetCondition' (cũ 0 tín hiệu → mới 1 khóa batchId)`.
- Test data: dữ liệu commerce dựng bằng SQL theo `TJ/commerce/admin/AdminOrderDetailIT.java` và `CommerceTestFixtures`; khóa IT A5.
- Not tested: VNPAY thật (đường QueryDR giả như IT hiện có).

**Design / references:** đặc tả AC-5, AC-6; `B/commerce/order/expiry/OrderExpiryRepository.java`; `B/identity/application/ImportBatchProcessorJob.java`; `B/exam/application/ExamCheckJobStore.java`; `B/audit/infrastructure/AuditStoreRepository.java:52`.

## T8 · Web học viên: nghe tín hiệu, chuông, nguồn phiên, lỗi tại chỗ

**Spec:** ĐT 11, ĐT 14–17, ĐT 18 (nguồn phiên web, hai origin), ĐT 19, ĐT 20 (phần web học viên), ĐT 22, ĐT 30 (trình duyệt thật), ĐT 31 (web), ĐT 32 (503 không dọn phiên); #1, #4, #5, #8, #11, #14, #17, #20, #21, #35.

**Lane owner:** lead (focus: web học viên)

**Domain shape:**

- Mỗi màn: `useRealtimeSync(topic, key, onSync)` + `refetchInterval: useRealtimeInterval(base)`; hạn chờ qua `createDeadlineDebt`; #21 qua lịch cũ + `createSyncGate` (P-13).
- QC-2: `WS/lib/realtime/gated-query.ts` (`useGatedQuery`, dùng `gatedFetch`/`accepts` của T4) và sổ `WS/lib/realtime/sources.ts` (`REALTIME_SOURCES`: mỗi GET của màn dùng kênh một mục `{ gate, endpoint, resource }`, resource lấy từ khóa truy vấn hoặc khóa lượt thi/phiếu sẵn có, kèm cách đọc dữ liệu hiển thị); #20 nhóm cổng "xem phiếu P" = GET phiếu + GET `/messages`; #8 cổng "kết quả bài A"; #11 cổng "lời giải lượt A"; #14 cổng "nhận xét"; #1, #4/#5 cổng "lượt thi A" theo `attemptId`.

**Deliverables:**

- `WS/providers/query-provider.tsx`: gắn `RealtimeProvider` (`open` = `openEventStream` của T3), `PrincipalGuard` (bind từ `/me`); 403 tài nguyên của query thuộc màn dùng kênh hiển thị tại chỗ theo `DSN/W-Student-InlineDenied`; đường chung giữ cho `ATTEMPT_ACCESS_FORBIDDEN`, `APP_STUDENT_ONLY`, `ORIGIN_INVALID`, 401 thật; refresh 503/mất mạng không dọn phiên (dùng `createUnauthorizedRecovery` của T3).
- Màn: `attempt-prepare/preparing-screen.tsx` (#1), `attempt-player/attempt-player.tsx` (#4, #5, giữ mốc client), `attempt-result/use-attempt-result-query.ts` (#8, #35, nợ bù), `attempt-review/explanations.ts` (#11), `practice-analysis/use-commentary.ts` (#14), `notifications/{use-unread-count.ts,notification-bell.tsx,api.ts}` (#17: chuông mở tải trang đầu, đóng đánh dấu cũ, lưới và dự phòng tải số kể cả khi số không đổi; read-all gửi `expectedPrincipal`; 204 cũ không áp), `support/thread.tsx` (#20: nhóm cổng, phản hồi cũ không mở lại), `checkout/checkout-result-view.tsx` (#21).
- QC-2 ở hỗ trợ: `features/support/submission.ts` (`isSessionDenial` và nhánh `revoke` trong middleware dùng `isSessionLoss`; 403 tài nguyên GET/HEAD không còn `revoke`), `features/support/workspace.tsx` (cache riêng `QueryCache.onError` dùng `isSessionLoss`; 403 tài nguyên đi qua `useGatedQuery`, không đổi workspace sang `expired`); ca kiểm chủ 401 hiện có (`workspace.test.tsx:12`) giữ. Marker phiên đổi trong lúc một GET đang bay (refresh cùng chủ cấp XSRF mới): `submission.ts` bỏ phản hồi cũ thay vì `revoke`/401, `workspace.tsx` chạy lại đường xác minh `/me` sẵn có trước khi hiện dữ liệu, kể cả khi trình duyệt không có `cookieStore`; không suy phiên mới hay xóa từ chối chỉ từ XSRF; chốt chặn replay của lệnh ghi, nháp, đổi người (`submission.test.ts:19-43`) giữ.
- QC-2 ở kết quả và nhận xét: `use-attempt-result-query.ts`, `use-commentary.ts` trả dữ liệu qua `useGatedQuery`, nên `attempt-result/result-view.tsx` và `attempt-player/attempt-submitted-view.tsx` không còn dựng nội dung từ cache khi nguồn bị từ chối (sửa view chỉ nếu view đọc cache ngoài hook).
- QC-2 ở đường không qua QueryCache: #1 `preparing-screen.tsx` (`pollStateRef`) và #4/#5 `attempt-player.tsx` (`reloadServerStateRef`, `attemptState` cục bộ) gọi GET qua `gatedFetch` với khóa lượt thi và chỉ ghi state khi `accepts`; lỗi không còn bị nuốt trước khi ghi nhận; heartbeat, lịch mốc client không đổi. `handleAttemptUnauthorized` (`attempt-player.tsx:1035-1058`) và `features/session/api.ts` (`loadSession`) dùng `isSessionLoss` + recovery của T3: refresh lỗi tạm không điều hướng đăng nhập, không đổi sang khách.
- Nguồn phiên: `features/auth/login-view.tsx`, `features/account/register-view.tsx`, `features/account/api.ts`, `features/session/**` phát tín hiệu đổi phiên cùng origin và bind giá trị chủ từ `/me` của phiên mới.
- `e2e/tests/realtime-student.spec.ts` (dữ liệu dựng qua `e2e/tests/helpers` hiện có; mất tín hiệu khi kênh khỏe qua `/api/v1/test/realtime/drop` của T1, P-17); khóa i18n mới trong `WS/messages/{vi,en}.json`.

**Owned paths:** `WS/providers/query-provider.tsx` và test; `WS/lib/api/client.ts`; `WS/lib/realtime/**` (`gated-query.ts`, `sources.ts`, `realtime-sources.test.tsx`); `WS/features/support/{submission.ts,workspace.tsx}` và test; `WS/features/attempt-result/result-view.tsx`, `WS/features/attempt-player/attempt-submitted-view.tsx` và test; các tệp màn liệt kê ở Deliverables và test cùng thư mục; `WS/features/attempt-prepare/preparing-screen.tsx`, `WS/features/attempt-player/attempt-player.tsx` và test; `WS/features/{auth/login-view.tsx,account/register-view.tsx,account/api.ts,session/**}`; khóa mới trong `WS/messages/{vi,en}.json`; `e2e/tests/realtime-student.spec.ts`.

**Out of scope:** web admin (T9); app; giao diện chỉ báo kênh (đặc tả AC-22).

**Acceptance:**

- AC-1: ĐT 16, ĐT 17 — mỗi màn #1, #4, #5, #8, #11, #14, #17, #20: kênh khỏe → chu kỳ 60 giây và tải ngay khi có tín hiệu khớp; kênh không khỏe → như hôm nay (A6.11); #5 giữ mốc client; #5 (`attempt-player`) giữ mốc đầu 0,5 giây, chỉ giãn nhịp lặp, tín hiệu không vượt hạn máy chủ; đăng xuất/401 thật rồi tiến quá backoff → màn không chạy lại — evidence: test màn tương ứng.
- AC-2: ĐT 17 — #21 giữ lịch 2 giây/60 giây cả khi khỏe; tín hiệu khi GET cuối đang bay trả trạng thái cũ → đúng một lượt bù, không tín hiệu thì không thêm GET; #8 nợ bù: kênh chỉ còn `ping` qua 120 giây → một lượt rồi mới báo; nền ở 119 giây, kết quả ở 120, hiện sau 120 khi `ready` chậm; #35 (nháp AI còn chờ) khi kênh khỏe: qua 120 giây không báo hết hạn GRADING, theo dõi chậm 60 giây; rơi về dự phòng không cấp lại hạn 120 giây; màn chỉ theo GRADING không áp #35 — evidence: `checkout-result-view.test.tsx`, `use-attempt-result-query.test.ts`.
- AC-3: ĐT 31 — chuông mở: tải số và trang đầu, bỏ trang sau đã lệch; chuông đóng: tải số, đánh dấu danh sách cũ; lưới và dự phòng vẫn chạy khi số không đổi; read-all gửi `expectedPrincipal`; 204 cũ đến sau lượt đồng bộ mới không ghi 0, tin đến sau còn chưa đọc; `supports=ANNOUNCEMENT` và hằng 60 giây giữ — evidence: `notification-bell.test.tsx`.
- AC-4: ĐT 20 #20 — phiếu 200 rồi `/messages` 404 → thân, mã, thao tác ẩn ngay; GET phiếu bắt đầu trước 404 trả 200 muộn không mở lại; lượt sau 503 vẫn ẩn; chỉ GET mới sau từ chối trả 200 mới hiện, tin nhắn chỉ hiện khi chính `/messages` 200; đổi tài khoản A → B cùng mã phiếu không dùng trạng thái của A; đối chứng 200 → 503 khi chưa bị từ chối giữ dữ liệu — evidence: `thread.test.tsx`.
- AC-5: ĐT 18 — đăng nhập hoặc xác minh đăng ký ở tab khác: tab cũ và trang công khai nạp phiên mới, giá trị chủ lấy từ `/me`; phản hồi lệch chủ: ẩn dữ liệu cũ, đóng kênh và lịch, tải lại theo phiên mới — evidence: `session-switch.test.tsx`.
- AC-6: ĐT 20, ĐT 32 — 403/404 tài nguyên trên màn dùng kênh hiện tại chỗ, không sang `/forbidden`, không refresh; `ATTEMPT_ACCESS_FORBIDDEN` qua đường chung; refresh 503/mất mạng không dọn phiên, giữ dữ liệu, hồi phục khi refresh lại được — evidence: `query-provider.test.tsx`, `WEB-SHOT @thi360/web-student inline-denied`.
- AC-8: ĐT 20, QC-2 ca chung — `realtime-sources.test.tsx` lặp mọi mục `REALTIME_SOURCES` (mỗi GET của #1, #4, #5, #8, #11, #14, #17, #20, #21; #11 kể cả trạng thái `Generating` còn nội dung lời giải cũ) qua chuỗi 200 → 403 → 503 → 200 muộn → 200 mới: dữ liệu, số, tuổi, liên kết ẩn từ 403 tới 200 mới, nguồn khác cùng màn vẫn cập nhật; đối chứng 200 → 503 giữ dữ liệu; hỗ trợ: phiếu hoặc `/messages` 403 qua adapter thật → cổng ẩn tại chỗ, header tài khoản còn, không `expired`, không refresh/điều hướng; 401 thật vẫn `expired`; `result-view` và `attempt-submitted-view` không hiện kết quả cũ khi nguồn bị 403; #1, #4/#5: 200 → 403 → 503, 200 cũ không ghi đè state, mất tư cách thật theo đường cũ; 401 rồi refresh 503/mất mạng không điều hướng, hồi phục được — evidence: `realtime-sources.test.tsx`, `workspace.test.tsx`, `submission.test.ts`, `result-view.test.tsx`, `attempt-submitted-view.test.tsx`, `preparing-screen.test.tsx`, `attempt-player.test.tsx`, `session-switch.test.tsx`.
- AC-7: ĐT 11, ĐT 14, ĐT 18, ĐT 19, ĐT 22, ĐT 30, ĐT 31, §9 — trình duyệt thật qua proxy: tín hiệu làm kết quả bài và luồng hỗ trợ đổi ≤ 3 giây; **mất một tín hiệu khi kênh vẫn khỏe** (`drop` P-17, `ping` vẫn tới) → thay đổi hiện trong một chu kỳ 60 giây + GET; hai tab cùng origin dùng một luồng; tab giữ khóa treo (không nhả Web Lock) → tab theo tự poll, không mở luồng thứ hai; tab giữ rời trang (nhả khóa) → đúng một luồng mới; hết màn nghe khi tab còn hiện → đóng luồng, nhả khóa; luồng lỗi **sau khi** tab theo đã nhận trạng thái khỏe → cả hai tab vào dự phòng; tab giữ đang ẩn còn tab theo hiện → luồng vẫn được nối lại (khóa chuyển hoặc tab giữ nối); xác minh đăng ký ở tab khác → tab cũ nạp phiên mới; hai origin: đổi cookie sang B khi luồng A còn phát, GET kế trả chủ B → dữ liệu và lịch của A bị xóa, nạp theo B, không khung A nào áp; GET đầu 503/treo/404 tại chỗ; ngắt luồng → poll cũ, lỗi liên tục không hiện ra giao diện; tab ẩn quá 60 giây đóng kênh; #8 kênh chỉ còn `ping` qua 120 giây đọc một lần trước khi báo, và nền ở 119 giây → hiện sau 120 khi `ready` chậm → một GET rồi mới báo; #17 read-all 204 cũ không ghi 0 và tin mới đến sau còn chưa đọc; #21 tín hiệu trong lúc GET cuối bay → một lượt bù — evidence: `E2E e2e/tests/realtime-student.spec.ts`.
- AC-9: ĐT 18, ĐT 20, QC-3 — workspace hỗ trợ không có sự kiện cookie: refresh cùng chủ A giữa lúc GET phiếu đang bay → phản hồi cũ bị bỏ, xác minh `/me` ra A, dữ liệu hiện, không `expired`; A → B → nạp phiên B, dữ liệu A không hiện; 401 thật → `expired` như hôm nay; ca chặn replay giữ — evidence: `workspace.test.tsx`, `submission.test.ts`.

**Impact outside the task:**

- Màn làm bài, kết quả, xem lại, phân tích → `WS src/features/attempt-prepare/preparing-screen.test.tsx src/features/attempt-prepare/auto-retry.test.ts src/features/attempt-player/attempt-player.test.tsx src/features/attempt-player/attempt-submitted-view.test.tsx src/features/attempt-player/waiting-auto-retry.test.tsx src/features/attempt-result/result-polling.test.tsx src/features/attempt-result/result-view.test.tsx src/features/attempt-review/review-ai.test.tsx src/features/practice-analysis/commentary-flow.test.tsx src/features/practice-analysis/analysis-states.test.tsx` xanh [owner: this task]
- Chuông của UNI-3290 → `WS src/features/notifications src/components/student-header.test.tsx` xanh [owner: this task]
- Hỗ trợ, thanh toán → `WS src/features/support/thread.test.tsx src/features/support/workspace.test.tsx src/features/support/submission.test.ts src/features/support/attachments.test.tsx src/features/checkout/checkout-result-view.test.tsx` xanh [owner: this task]
- Đăng nhập, đăng ký, phiên, provider → `WS src/features/auth/login-view.test.tsx src/features/account/register-view.test.tsx src/features/account/verify-email-view.test.tsx src/features/account/api.test.ts src/features/session src/providers/query-provider.test.tsx` xanh [owner: this task]
- Chuỗi i18n → `WS src/messages` xanh [owner: this task]
- Kiểu và lint → `TYPES @thi360/web-student` xanh [owner: this task]
- e2e giải thích AI hiện có (#11) → `E2E e2e/tests/attempt-ai-explanation.spec.ts` xanh [owner: this task]

**Test plan:**

- AC-1: test component từng màn với hub giả, `WS src/features/attempt-prepare/preparing-screen.test.tsx src/features/attempt-player/attempt-player.test.tsx src/features/attempt-result/result-polling.test.tsx src/features/attempt-review/review-ai.test.tsx src/features/practice-analysis/commentary-flow.test.tsx src/features/notifications/notification-bell.test.tsx src/features/support/thread.test.tsx`
- AC-2: `WS src/features/checkout/checkout-result-view.test.tsx src/features/attempt-result/use-attempt-result-query.test.ts src/features/attempt-result/result-polling.test.tsx` (`use-attempt-result-query.test.ts` là tệp mới)
- AC-3: `WS src/features/notifications/notification-bell.test.tsx`
- AC-4: `WS src/features/support/thread.test.tsx`
- AC-5: `WS src/features/session/session-switch.test.tsx`
- AC-6: `WS src/providers/query-provider.test.tsx`; `WEB-SHOT @thi360/web-student inline-denied`
- AC-8: `WS src/lib/realtime/realtime-sources.test.tsx src/features/attempt-review/review-ai.test.tsx src/features/support/workspace.test.tsx src/features/support/submission.test.ts src/features/attempt-result/result-view.test.tsx src/features/attempt-player/attempt-submitted-view.test.tsx src/features/attempt-prepare/preparing-screen.test.tsx src/features/attempt-player/attempt-player.test.tsx src/features/session/session-switch.test.tsx`
- AC-9: `WS src/features/support/workspace.test.tsx src/features/support/submission.test.ts`
- AC-7: `E2E e2e/tests/realtime-student.spec.ts` (ca > 60 giây có `test.setTimeout`)
- Regression: các lệnh ở Impact.
- Risk tests: read-all 204 cũ (AC-3), phản hồi cũ mở lại cổng (AC-4, AC-8), lệch chủ giữa tab và origin (AC-5, AC-7), biên hạn (AC-2). Đỏ trước (red-first): `red: WS src/features/notifications/notification-bell.test.tsx -t "stale read-all 204 does not zero badge" (cũ huy hiệu 0 → mới 1)`, `red: WS src/features/support/workspace.test.tsx -t "resource 403 keeps session" (cũ trạng thái expired → mới cổng ẩn, tài khoản còn)`.
- Test data: `fetch` giả trong vitest; `E2E` dựng dữ liệu bằng helper trong checkout.
- Not tested: tải 1.000 tài khoản (T12).

**Design / references:** `DSN/W-Student-InlineDenied.dc.html`; đặc tả Phụ lục A, §9; `WS/providers/query-provider.tsx:22-25,77-95`; `WS/features/support/thread.tsx:132-159`; `WS/features/support/submission.ts:13-25,49-50`; `WS/features/support/workspace.tsx:77-92`; `WS/features/attempt-result/result-view.tsx:597-604,751-784`.

## T9 · Web admin: nghe tín hiệu, từ chối theo nguồn GET và nhóm cổng

**Spec:** ĐT 11, ĐT 14–17, ĐT 18 (nguồn phiên web admin), ĐT 19, ĐT 20, ĐT 22, ĐT 32 (503); #26–#32; D-9 (#33, #34 không đổi).

**Lane owner:** lead (focus: web admin)

**Domain shape:**

- `GateKey = { gate: "ticket-view" | "ticket-edit" | "refund-clock" | "incident-view" | "audit-view" | "dash-orders" | "dash-grading" | "list-tickets" | "list-incidents" | "desk-notifications" | "import-batch" | "exam-check"; resource: string }`; nguồn theo QC-2 (a) = `{ gate, endpoint, resource }` — `queryKey` hiện có chỉ cấp phần `resource` (tài nguyên, bộ lọc), `endpoint` luôn riêng (GET phiếu và `/messages` cùng cổng `ticket-view` nhưng là hai nguồn; 200 của phiếu không mở `/messages` đã 404); chủ nằm ở `sessionEpoch` của store (QC-3), không trong khóa.
- `DenialStore` của T4 (QC-2), bọc bởi `WA/lib/api/gated-query.ts` (`useGatedQuery`) và sổ `WA/lib/api/realtime-sources.ts` (`REALTIME_SOURCES`: mỗi GET của #26–#32 một mục). Chi tiết phiếu (`detail.tsx:246-265`, một query ba GET): GET phiếu và `/messages` thuộc cổng `ticket-view`, `/history` thuộc cổng `ticket-edit`; mỗi GET ghi nhận bằng `gatedFetch` ngay tại lời gọi, trước `catch` và lượt kiểm lại; `useGatedQuery` loại phần thân, tin nhắn, lịch sử, `editable` theo nguồn bị từ chối.

**Deliverables:**

- `WA/lib/api/{gated-query.ts,realtime-sources.ts,query-client.ts}` (`getErrorStatus` giữ làm helper mã HTTP dùng chung; `handleApiError` dùng `isSessionLoss`, không còn gửi 403 tài nguyên của nguồn trong sổ tới `/forbidden`); `WA/providers/query-provider.tsx` (403 tài nguyên tại chỗ, không refresh/tải lại/điều hướng; refresh 503 không dọn phiên; gắn `RealtimeProvider`, `PrincipalGuard`); `WA/features/content/api-error.ts` (`apiErrorCode` đọc cả `code` của `DeskHttpError` và `detail.code` của `AuditHttpError`).
- QC-3: `WA/features/appearance/api.ts` dựng client đã xác thực qua factory `WA/lib/api/client.ts` (gắn guard) thay cho `createApiClient` trực tiếp; GET công khai không so.
- Bàn hỗ trợ (#26, #27): `features/support/{shared.tsx,queue.tsx,detail.tsx,incidents.tsx,incident.tsx,notifications.tsx,profile-entry.tsx,ticket-return.tsx,ai-source-drawer.tsx,outage-assessment-dialog.tsx}`: bỏ `refetchInterval: 4000` khỏi `scopeOptions`, mỗi consumer nghe `desk.tickets`; `deskErrorStatus`, `denied` thay bằng `getErrorStatus` + `DenialStore` rồi xóa.
- Nhật ký (#32): `features/audit/{shared.tsx,search.tsx,trace.tsx,detail.tsx,event-fields.tsx}`: tách `auditOptions` thành `auditFeedOptions` (nghe `audit.feed`, lưới 60 giây) và `auditSessionOptions` cho `/me` của #33 (giữ 15 giây, không nghe kênh).
- Dashboard (#28, #29), nhập lô (#30), kiểm đề (#31): `features/dashboard/{operations-queue.tsx,pending-cases.tsx}`, `features/bulk-import/components/bulk-import-batch-view.tsx`, `features/exams/review-queries.ts`; nhãn `features/shell/{breadcrumb-leaf.tsx,topbar.tsx}`. `features/support/notifications.tsx` (#27) không lấy số cũ khi nguồn bị từ chối (qua `useGatedQuery`).
- Hai danh sách #26 sau 400 cursor: bỏ cursor, giữ lọc, đọc trang đầu một lần; vẫn lỗi thì lỗi tại chỗ.
- Nguồn phiên `features/session/{api.ts,session-provider.tsx}` (QC-3): `bind` chỉ khi có phiên mới theo QC-3 (đăng nhập, đăng ký xác minh, đổi tài khoản, chủ khác); refresh cùng tài khoản không `bind`; `/me` của #33 và `loadSession` định kỳ chỉ so, không `bind`; #34 giữ poll 15 giây.
- `e2e/tests/realtime-admin.spec.ts`; khóa i18n mới trong `WA/messages/{vi,en}.json`.

**Owned paths:** `WA/lib/api/**`; `WA/providers/query-provider.tsx` và test; `WA/features/content/api-error.ts` và `api-error.test.ts` (mới); `WA/features/appearance/api.ts`; chỉ thêm ca (B4) ở `WA/features/appearance/appearance.test.tsx` (nhóm `appearance api client`), `WA/features/session/__tests__/operation-entries.test.tsx`, `WA/features/support/desk-scope.test.tsx`; các tệp màn liệt kê ở Deliverables và test cùng thư mục; chỉ thêm ca (B4) ở `WA/features/bulk-import/__tests__/bulk-import-flow.test.tsx`, `WA/features/exams/__tests__/deep-check.test.tsx`, `WA/features/session/session.test.tsx`; `WA/features/session/{api.ts,session-provider.tsx}`; khóa mới trong `WA/messages/{vi,en}.json`; `e2e/tests/realtime-admin.spec.ts`.

**Out of scope:** #33, #34 (D-9); web học viên; thêm hay đổi quyền; đổi import `getErrorStatus` ở màn khác (không cần, helper giữ nguyên chỗ).

**Acceptance:**

- AC-1: ĐT 16, ĐT 17 — #26–#32 ở mọi consumer (gồm `profile-entry`, `ticket-return`, `search`, `trace`, `event-fields`): kênh khỏe → 60 giây và tải khi có tín hiệu chủ đề; không khỏe → 4 giây/60 giây/2 giây/15 giây như hôm nay; #30, #31 giữ điều kiện dừng (404 #31 không thử lại, hai lần thử, khung đến muộn không chạy lại); #27 tăng thì invalidate hàng phiếu hoặc toast; #33 `/me` và #34 vẫn 15 giây, không đăng ký kênh (#34: `operation-entries.test.tsx`); ca AC-1 trong `trace-edges.test.tsx` phải gắn `Trace` với id hợp lệ để truy vấn thật sự chạy; `ProfileSupportEntry`, `TicketReturn` (consumer `scopeOptions`) có ca trong `desk-scope.test.tsx`: tín hiệu tải lại, khỏe 60 giây, không khỏe trở lại 4 giây — evidence: test màn tương ứng.
- AC-2: ĐT 20 nhóm cổng — hai lượt độc lập: lượt 1 phiếu 200 rồi `/messages` 404 → thân, mã, nhãn breadcrumb và thao tác ẩn ngay; lượt 2 phiếu 503 → vẫn ẩn (mã phiếu cũ không hiện trên nền); một GET phiếu bắt đầu trước 404 (giữ bằng promise treo của lượt khác, không phải của chính lượt 1) trả 200 muộn không mở lại; GET mới của cổng 200 thì hiện dữ liệu mới; tin nhắn chỉ hiện khi chính `/messages` 200; đổi A → B cùng mã (epoch mới) không dùng trạng thái của A — evidence: `detail.test.tsx`.
- AC-3: ĐT 20 nguồn riêng — `/history` 404 → lượt đó đọc lại phiếu 503 → lượt sau phiếu 200, lịch sử vẫn 404: phiếu chỉ đọc (`editable` ẩn), lịch sử cũ không hiện tới khi chính `/history` 200; sự cố và nhật ký 200 → 404 → 503 → 200: không hiện lại giữa 404 và 200; đối chứng 200 → 503 giữ dữ liệu; `AuditHttpError(404)` ẩn nhãn hành động ngay, kiểm qua `queryFn` thật, cả khi GET kiểm lại phiếu còn treo; `/messages` 404 rồi phiếu 200 không mở tin nhắn; kiểm nhãn, quyền sửa và dữ liệu tin nhắn — `detail.test.tsx`, `incident.test.tsx`, `audit/detail.test.tsx`.
- AC-8: QC-3 — hai nhịp `/me` của #33 cùng phiên và một lần refresh cùng tài khoản (XSRF đổi) không đổi epoch, không xóa trạng thái từ chối, không mở lại luồng 403; đăng nhập mới cùng chủ mở lại được — evidence: `session.test.tsx`, `query-provider.test.tsx`.
- AC-4: ĐT 20 — dashboard mất `ORDER_VIEW` (403 ở phần đơn): phần đơn ẩn, phần chấm vẫn cập nhật; phản hồi HTTP thật 403 `ORIGIN_INVALID` vẫn đường chung, 403 tài nguyên tại chỗ, không refresh, không tải lại; hai danh sách #26 sau 400 cursor đọc trang đầu một lần, lỗi lần hai tại chỗ, không lặp — evidence: `operations-queue.test.tsx`, `query-provider.test.tsx`, `queue.test.tsx`, `incidents.test.tsx`, `WEB-SHOT @thi360/web-admin inline-denied`.
- AC-5: ĐT 18, ĐT 32, QC-3 — phản hồi lệch chủ: ẩn dữ liệu cũ, đóng kênh, tải lại theo phiên mới; PUT/reset giao diện (`appearance`) cũng qua guard; refresh 503/mất mạng không dọn phiên, hồi phục — evidence: `query-provider.test.tsx`, `appearance.test.tsx` (nhóm `appearance api client`).
- AC-7: ĐT 20, QC-2 ca chung — `realtime-sources.test.tsx` lặp mọi mục `REALTIME_SOURCES` (hàng phiếu, sự cố, chi tiết, lịch sử, thông báo desk #27, dashboard hai phần, nhập lô #30, kiểm đề #31, nhật ký) qua chuỗi 200 → 403 → 503 → 200 muộn → 200 mới: dữ liệu, số, tuổi, liên kết ẩn từ 403 tới 200 mới; nguồn khác vẫn cập nhật; đối chứng 200 → 503; hai truy vấn cùng đường dẫn khác bộ lọc độc lập; #31 đã dừng không tự chạy lại — evidence: `realtime-sources.test.tsx`, `notifications.test.tsx`, `deep-check.test.tsx`, `bulk-import-flow.test.tsx`.
- AC-6: ĐT 11, ĐT 14, ĐT 19, ĐT 22, §9 — trình duyệt thật: phiếu mới tạo qua API hiện trên hàng phiếu ≤ 8 giây; nhật ký và dashboard đổi ≤ 18 giây; mất một tín hiệu khi kênh vẫn khỏe (`drop` P-17) → thay đổi hiện trong một chu kỳ 60 giây + GET; thay đổi chỉ do giờ (đồng hồ hoàn tiền, `TestClockController`) và dữ liệu phụ từ module khác hiện sau lưới; ngắt luồng → poll cũ, không lỗi hiện ra; platform admin thấy mọi màn — evidence: `E2E e2e/tests/realtime-admin.spec.ts`.

**Impact outside the task:**

- Bàn hỗ trợ (test của các consumer `scopeOptions`/`deskErrorStatus`/`denied`, không gồm `filters.test.ts` kiểm ngày) → `WA src/features/support/queue.test.tsx src/features/support/incidents.test.tsx src/features/support/notifications.test.tsx src/features/support/deadlines.test.tsx src/features/support/desk-scope.test.tsx src/features/support/outage-assessment.test.tsx src/features/support/source-action.test.tsx src/features/support/question-ticket.test.tsx src/features/support/journal-entry.test.tsx src/features/support/detail.test.tsx src/features/support/incident.test.tsx` xanh [owner: this task]
- Nhật ký (test consumer; không gồm `event-search.test.tsx` chỉ kiểm bộ lọc/ngày của `./query`) → `WA src/features/audit/desk-target.test.tsx src/features/audit/detail.test.tsx src/features/audit/event-fields.test.tsx src/features/audit/search-rows.test.tsx src/features/audit/trace-edges.test.tsx` xanh [owner: this task]
- Lịch #34 `/admin/operations/entries` giữ 15 giây, không đăng ký hub → `WA src/features/session/__tests__/operation-entries.test.tsx` xanh [owner: this task]
- Dashboard, nhập lô, kiểm đề → `WA src/features/dashboard/operations-queue.test.tsx src/features/dashboard/operations-dashboard.test.tsx src/features/dashboard/dashboard.test.tsx src/features/bulk-import/__tests__/bulk-import-flow.test.tsx src/features/exams/__tests__/deep-check.test.tsx src/features/exams/__tests__/review-api.test.ts` xanh [owner: this task]
- Lỗi chung, phiên, shell, mã lỗi nội dung, giao diện → `WA src/lib/api src/providers/query-provider.test.tsx src/features/session/session.test.tsx src/features/session/forbidden.test.tsx src/features/shell/shell.test.tsx src/features/content/api-error.test.ts` xanh (`api-error.test.ts` là tệp mới: phân loại mã từ phản hồi HTTP thật) [owner: this task]
- Client giao diện (`createAppearanceClient`: GET công khai không so chủ, PUT, POST reset, XSRF, 412/400) → `WA src/features/appearance/appearance.test.tsx -t "appearance api client"` xanh [owner: this task]
- Màn khác dùng `getErrorStatus`/`handleApiError` (helper không đổi chữ ký) → `TYPES @thi360/web-admin` xanh [owner: this task]
- Chuỗi i18n → `WA src/messages` xanh [owner: this task]
- e2e bàn hỗ trợ (ca thường, không đặt `DESK_BROWSER_CASE`, không bật `E2E_ISOLATED_FIXTURES`), dashboard hiện có → `E2E e2e/tests/admin-support-desk.spec.ts e2e/tests/admin-dashboard.spec.ts` xanh [owner: this task]

**Test plan:**

- AC-1: test component từng màn với hub giả, `WA src/features/support/queue.test.tsx src/features/support/incidents.test.tsx src/features/support/notifications.test.tsx src/features/support/deadlines.test.tsx src/features/support/desk-scope.test.tsx src/features/support/outage-assessment.test.tsx src/features/support/source-action.test.tsx src/features/support/question-ticket.test.tsx src/features/support/journal-entry.test.tsx src/features/support/detail.test.tsx src/features/support/incident.test.tsx src/features/dashboard/operations-queue.test.tsx src/features/dashboard/operations-dashboard.test.tsx src/features/bulk-import/__tests__/bulk-import-flow.test.tsx src/features/exams/__tests__/deep-check.test.tsx src/features/audit/desk-target.test.tsx src/features/audit/detail.test.tsx src/features/audit/event-fields.test.tsx src/features/audit/search-rows.test.tsx src/features/audit/trace-edges.test.tsx src/features/session/__tests__/operation-entries.test.tsx`
- AC-2: `WA src/features/support/detail.test.tsx src/lib/api/realtime-sources.test.tsx` (gồm ca phiếu 200 không mở `/messages` đã 404)
- AC-3: `WA src/features/support/detail.test.tsx src/features/support/incident.test.tsx src/features/audit/detail.test.tsx`
- AC-4: `WA src/features/dashboard/operations-queue.test.tsx src/providers/query-provider.test.tsx src/features/support/queue.test.tsx src/features/support/incidents.test.tsx`; `WEB-SHOT @thi360/web-admin inline-denied`
- AC-5: `WA src/providers/query-provider.test.tsx`; `WA src/features/appearance/appearance.test.tsx -t "appearance api client"`
- AC-8: `WA src/features/session/session.test.tsx src/providers/query-provider.test.tsx`
- AC-7: `WA src/lib/api/realtime-sources.test.tsx src/features/support/notifications.test.tsx src/features/exams/__tests__/deep-check.test.tsx src/features/bulk-import/__tests__/bulk-import-flow.test.tsx`
- AC-6: `E2E e2e/tests/realtime-admin.spec.ts`
- Regression: các lệnh ở Impact.
- Risk tests: nhóm cổng, phản hồi cũ, đổi chủ (AC-2, AC-3, AC-7); super admin vượt cổng (AC-6). Đỏ trước (red-first): `red: WA src/features/support/detail.test.tsx -t "messages 404 then ticket 503 keeps ticket hidden" (cũ mã phiếu hiện ở lượt 2 → mới ẩn)`, `red: WA src/lib/api/realtime-sources.test.tsx -t "late 2xx started before denial stays hidden" (cũ nguồn hiện → mới ẩn)`.
- Test data: `fetch` giả trong vitest; `E2E` dựng nhân viên mỗi nhóm một quyền và platform admin bằng helper trong checkout.
- Not tested: 10 tab đồng thời (T12).

**Design / references:** `DSN/W-Admin-InlineDenied.dc.html`; đặc tả AC-20, §9; `WA/features/support/shared.tsx:46-60`; `WA/features/support/detail.tsx:250-264`; `WA/features/support/notifications.tsx:40-60`; `WA/features/audit/shared.tsx:11-17,88-94`; `WA/features/appearance/api.ts:64-100`; `WA/lib/api/query-client.ts:20-48`.

## T10 · Android: kênh SSE, so chủ, lỗi tạm, bộ phân phối, các chỗ poll

**Spec:** ĐT 11, ĐT 14–17, ĐT 18 (app), ĐT 19, ĐT 21, ĐT 22, ĐT 23 (ca app), ĐT 27, ĐT 31 (push là lý do), ĐT 32 (Android); #2, #6, #9, #12, #15, #18, #22.

**Lane owner:** lead (focus: Kotlin, OkHttp, coroutine)

**Domain shape:**

- `Health`, `SyncReason`, `RealtimeHub`, `effectiveIntervalMillis` (B1.5).
- `SseReader(source: BufferedSource): Flow<SseFrame>`; `PrincipalStore` giữ giá trị gắn với lần nạp phiên; `PrincipalInterceptor` so mọi phản hồi.

**Deliverables:**

- `AND/core/realtime/**`: mở `GET /api/v1/me/events` bằng OkHttp client đã xác thực, đọc dòng từ `ResponseBody.source()`; foreground/background lấy từ `MainActivity.onStart/onStop` (đóng ngay khi `onStop`); nối lại 5/10/30/60 giây; `evicted`, 403.
- `AND/core/network/{PrincipalInterceptor.kt,TokenAuthenticator.kt}`, `AND/core/session/SessionManager.kt`: so chủ; khôi phục phiên có `accountId` thiếu giá trị chủ → `/me` trước khi mở kênh hay read-all; offline chưa mở, không xóa phiên; P1-06/AC-32: `TransientFailure`/`Offline` trả lỗi mạng cho lời gọi, không dọn phiên.
- Màn: `feature/prepare/waiting/WaitingPoller.kt` (#2), `feature/attemptengine/PartPolling.kt` (#6), `feature/result/GradingPoller.kt` + `feature/player/ClosedGradingController.kt` (#9), `feature/result/review/ReviewViewModel.kt` (#12), `feature/analysis/AnalysisViewModel.kt` (#15), `feature/notifications/NotificationBellViewModel.kt` (#18: push foreground là `PUSH`; kết quả read-all cũ không áp), `feature/notifications/NotificationRepository.kt` (read-all truyền `expectedPrincipal` từ `PrincipalStore` qua tham số sinh; thiếu chủ thì chưa gửi), `feature/support/SupportEditor.kt` (#22: lịch 1,5/3/5/8 giây giữ, không khởi động lại vòng; tín hiệu chỉ thêm đồng bộ, P-13).

**Owned paths:** `AND/core/realtime/**`; `AND/core/network/{PrincipalInterceptor.kt,TokenAuthenticator.kt,Thi360ApiFactory.kt}`; `AND/core/session/SessionManager.kt`; `AND/MainActivity.kt` (chỉ báo foreground cho hub); các tệp màn liệt kê ở Deliverables; `AND/core/push/**` (chỉ chuyển "tải lại số" sang hub); `ANDT/**` (lớp ở Test plan, B4).

**Out of scope:** giao diện mới (không có); iOS; luồng push của UNI-3290.

**Acceptance:**

- AC-1: ĐT 14, ĐT 15, ĐT 19, ĐT 21, ĐT 27 — mở khi foreground có màn nghe; `onStop` đóng ngay; khỏe sau `ready` 10 giây; lỗi/EOF/im 60 giây → dự phòng, lượt ngay chỉ cho màn đã giãn và đang hiện (B1.5 (1)), #22 không thêm GET; nối lại 5, 10, 30, 60 giây, không thêm GET, không dời hẹn giờ poll, hoãn khi nền; `evicted` → chỉ thử ở lần nền → foreground sau sự kiện; mở bị 403 → không nối tới khi phiên đổi; kênh đóng theo hạn access rồi nối qua refresh; `resync` → mọi màn đồng bộ một lần; khung sai khóa không tải; nhiều lý do khi GET đang bay → đúng một lượt bù; màn đã dừng nhận khung không chạy lại; không lỗi kênh trên UI — evidence: `RealtimeHubTest`.
- AC-2: ĐT 23 (app), ĐT 11, ĐT 32 — MockWebServer phát khung thật: tín hiệu `attempt` dẫn tới đúng GET của #9 và trạng thái UI của ViewModel đổi; `ping` 25 giây không bị read timeout 30 giây cắt; 401 lúc mở → đúng một lần refresh rồi một luồng khỏe; mất một tín hiệu khi kênh khỏe → thay đổi hiện ở lượt lưới 60 giây; không có lỗi kênh trên UI — evidence: `SseClientIntegrationTest`.
- AC-3: ĐT 16, ĐT 17 — #2, #6, #9, #12, #15, #18: khỏe → 60 giây + tín hiệu, gộp lý do, một lượt bù, phản hồi cũ không ghi đè; không khỏe → như hôm nay (#15 dừng sau lỗi); #9 nợ bù theo B1.5 (2): kênh chỉ còn `ping` qua 120 giây → một GET bắt đầu từ hạn trở đi trước khi báo; GET bắt đầu ở 119 trả GRADING lúc 121 **không** thay lượt bù, lượt bù trả điểm → hiện điểm, không `TimedOut`; nền ở 119 giây, hiện sau 120 khi `ready` chậm → một GET; đã trả điểm hoặc chưa từng giãn → không thêm lượt; #35 trên `GradingPoller` như web: nháp còn chờ qua 120 giây → chậm 60 giây, không báo hết hạn GRADING, dự phòng không cấp lại hạn; cache trước đăng ký vào kênh đã khỏe → đúng một GET; #6 `PartPolling` giữ mốc đầu 0,5 giây, chỉ giãn nhịp lặp; đăng xuất/401 thật rồi tiến quá backoff → hub và màn không mở/GET — evidence: `WaitingPollerTest`, `PartPollingTest` (lớp mới), `GradingPollerTest`, `ClosedGradingControllerTest`, `ReviewAiTest`, `AnalysisViewModelTest`.
- AC-4: ĐT 17 #22 — khỏe hay không khỏe đều giữ lịch 1,5 → 3 → 5 → 8 giây rồi dừng; tín hiệu khi GET cuối đang bay trả chưa xong → đúng một lượt bù; không tín hiệu → không thêm GET; 404 trả null, không đưa lại vào vòng — evidence: `SupportEditorTest`.
- AC-5: ĐT 18 — phản hồi lệch chủ: dữ liệu cũ ẩn, kênh đóng, phản hồi đang chờ bị bỏ; khôi phục phiên có `accountId` thiếu chủ: `/me` trước khi mở kênh; offline rồi online: mở sau khi có giá trị, phiên còn; đổi tài khoản đóng kênh cũ trước, phản hồi read-all đang chờ của tài khoản cũ không áp — evidence: `PrincipalInterceptorTest`, `SessionPrincipalRestoreTest`.
- AC-6: ĐT 32 — refresh `TransientFailure`/`Offline` → GET và luồng nhận `IOException` (lỗi mạng), không phản hồi HTTP 401 tới caller, phiên còn, hồi phục khi refresh được; từ chối thật → đường hiện có — evidence: `TokenAuthenticatorTest` (lớp mới).
- AC-7: ĐT 31 — push foreground là một lý do đồng bộ, gộp với tín hiệu (một GET); read-all giữ 204 trong khi tin mới làm số lên 1 rồi thả 204 cũ: huy hiệu còn 1 **và** tin mới còn chưa đọc trong danh sách (không bị đánh dấu cả danh sách); query read-all có cả `supports` và `expectedPrincipal`; thiếu chủ thì chưa gửi — evidence: `NotificationBellTest`, `NotificationRepositoryTest` (lớp mới).
- AC-8: Hợp đồng: `streamMyEvents`, tham số read-all sinh được; fixture 401/403/409 giải mã được — evidence: `ContractFixturesTest`.

**Impact outside the task:**

- Lớp mạng và phiên → `AND-UT 'vn.unicom.thi360.core.network.ContractFixturesTest'` `--tests 'vn.unicom.thi360.core.network.LogRedactionTest'` `--tests 'vn.unicom.thi360.core.network.PortalAuthCallTest'` `--tests 'vn.unicom.thi360.core.session.TokenRefreshTest'` `--tests 'vn.unicom.thi360.core.session.OfflineStartTest'` xanh [owner: this task]
- Caller của #6, #9 (khóa lượt thi, lịch nền) → `AND-UT 'vn.unicom.thi360.feature.attemptengine.ForegroundTest'` `--tests 'vn.unicom.thi360.feature.attemptengine.PartChoiceCommandTest'` `--tests 'vn.unicom.thi360.feature.result.ResultScreenStatesTest'` xanh [owner: this task]
- Push và chuông của UNI-3290 → `AND-UT 'vn.unicom.thi360.feature.notifications.NotificationBellTest'` `--tests 'vn.unicom.thi360.core.push.Thi360MessagingServiceTest'` xanh [owner: this task]
- Ảnh trạng thái giải thích #15 không đổi (không giao diện mới; chỉ phạm vi này) → `AND-UT 'vn.unicom.thi360.feature.analysis.AnalysisScreenshotTest.analysis_commentary_r2_states_*'` với `-Proborazzi.test.verify=true` xanh [owner: this task]

**Test plan:**

- AC-1: `AND-UT 'vn.unicom.thi360.core.realtime.RealtimeHubTest'`
- AC-2: `AND-UT 'vn.unicom.thi360.core.realtime.SseClientIntegrationTest'`
- AC-3: `AND-UT 'vn.unicom.thi360.core.realtime.RealtimeHubTest'`, `--tests 'vn.unicom.thi360.feature.prepare.WaitingPollerTest'`, `--tests 'vn.unicom.thi360.feature.attemptengine.PartPollingTest'`, `--tests 'vn.unicom.thi360.feature.result.GradingPollerTest'`, `--tests 'vn.unicom.thi360.feature.player.ClosedGradingControllerTest'`, `--tests 'vn.unicom.thi360.feature.result.review.ReviewAiTest'`, `--tests 'vn.unicom.thi360.feature.analysis.AnalysisViewModelTest'`
- AC-4: `AND-UT 'vn.unicom.thi360.feature.support.SupportEditorTest'`
- AC-5: `AND-UT 'vn.unicom.thi360.core.network.PrincipalInterceptorTest'`, `--tests 'vn.unicom.thi360.core.session.SessionPrincipalRestoreTest'`
- AC-6: `AND-UT 'vn.unicom.thi360.core.network.TokenAuthenticatorTest'`
- AC-7: `AND-UT 'vn.unicom.thi360.feature.notifications.NotificationBellTest'`, `--tests 'vn.unicom.thi360.feature.notifications.NotificationRepositoryTest'`
- AC-8: `AND-UT 'vn.unicom.thi360.core.network.ContractFixturesTest'`
- Regression: các lệnh ở Impact.
- Risk tests: dọn phiên nhầm (AC-6), sai người (AC-5), read-all cũ (AC-7), lịch #22 (AC-4). Đỏ trước (red-first): `red: AND-UT 'vn.unicom.thi360.core.network.TokenAuthenticatorTest.transientRefreshSurfacesNetworkError' (cũ caller nhận HTTP 401 → mới IOException, phiên còn)`, `red: AND-UT 'vn.unicom.thi360.feature.notifications.NotificationBellTest.staleReadAllDoesNotZeroBadge' (cũ huy hiệu 0 → mới 1)`.
- Test data: MockWebServer, fixture `contracts/mobile/api`.
- Not tested: thiết bị thật trên mạng di động.

**Design / references:** đặc tả AC-27, AC-32, Phụ lục A; `AND/MainActivity.kt:100-125`; `AND/core/session/SessionManager.kt:194-199,357-395`; `AND/feature/notifications/NotificationRepository.kt:41`; `AND/feature/support/SupportEditor.kt:151-178`.

## T11 · iOS: kênh SSE qua middleware, so chủ, bộ phân phối, các chỗ poll

**Spec:** ĐT 11, ĐT 14–17, ĐT 18 (app), ĐT 19, ĐT 21, ĐT 22, ĐT 23 (ca app), ĐT 27, ĐT 31 (push là lý do), ĐT 32 (iOS); D-6; #3, #7, #10, #13, #16, #19, #23, #25.

**Lane owner:** lead (focus: Swift concurrency)

**Domain shape:**

- `Health`, `SyncReason`, `RealtimeHub`, `effectiveInterval` (B1.5).
- `SSEParser` trên `HTTPBody`; `PrincipalStore`; `PrincipalMiddleware: ClientMiddleware`.

**Deliverables:**

- `IOS/Core/Realtime/**`: mở `streamMyEvents` bằng `Client` đã xác thực của `MobileAPIClient` (middleware Bearer/refresh/ràng buộc tài khoản), đọc thân theo luồng; mở khi `scenePhase` active, đóng khi vào nền (một lời báo trong `.onChange(of: scenePhase)` hiện có của `IOS/Shell/AppRouter.swift:411`); luồng dùng client `bound(to: account)` như nhánh support (`MobileAPIClient.swift:139`) để middleware Bearer/refresh kiểm đúng tài khoản trước và sau refresh; nối lại 5/10/30/60 giây; `evicted`, 403.
- `IOS/Core/Network/{PrincipalMiddleware.swift,MobileAPIClient.swift}`, `IOS/Core/Session/{SessionStore.swift,TokenRefresher.swift}`: `PrincipalMiddleware` gắn vào mọi client đã xác thực (`authenticatedClient` và client support); so chủ theo epoch nạp phiên (QC-3); khôi phục giá trị chủ từ `/me`; lỗi tạm không dọn phiên; thiếu chủ thì không gửi read-all.
- Màn: `Features/Prepare/Waiting/WaitingPoller.swift` (#3), `Features/AttemptEngine/PartPolling.swift` + caller `Features/AttemptEngine/AttemptEngine.swift` (#7: truyền `attemptId`, đăng ký/hủy nghe theo đúng lượt), `Features/Result/State/GradingPoller.swift` + caller `Features/Result/State/ResultViewModel.swift` + `Features/Player/ClosedGradingViewModel.swift` (#10: khóa `attemptId`, mô hình lịch không đổi), `Features/Result/Review/ReviewViewModel.swift` (#13: chưa giãn giữ 150 lượt, đã giãn mốc 300 giây, kết thúc như hiện có), `Features/Analysis/State/AnalysisViewModel.swift` (#16 như #13), `Features/Notifications/State/NotificationBellModel.swift`, `NotificationsViewModel.swift` (#19: push foreground là lý do; kết quả read-all cũ không áp), `Features/Notifications/Data/NotificationsAPI.swift` (read-all truyền `expectedPrincipal` qua tham số sinh), `Features/Support/SupportEditor.swift` (#23: lịch cũ, 404 giữ tệp cho nhịp sau, P-13), `Features/Support/SupportConversation.swift` (#25: giữ HEAD 5 giây, thêm HEAD ngay khi có tín hiệu `support.upload`, D-6). #24 không đổi.

**Owned paths:** `IOS/Core/Realtime/**`; `IOS/Core/Network/{PrincipalMiddleware.swift,MobileAPIClient.swift}`; `IOS/Core/Session/{SessionStore.swift,TokenRefresher.swift}`; các tệp màn liệt kê ở Deliverables; `IOST/**` (lớp ở Test plan, B4); `IOS/Features/AttemptEngine/AttemptEngine.swift`, `IOS/Features/Result/State/ResultViewModel.swift` (chỉ truyền khóa, đăng ký/hủy nghe); `IOS/Shell/AppRouter.swift` (một lời báo trong `onChange(of: scenePhase)`); `apps/ios/project.yml` (chỉ thêm tệp nguồn nếu cần).

**Out of scope:** giao diện mới (không có); #24 (D-6); delegate thông báo và luồng push của UNI-3290.

**Acceptance:**

- AC-1: ĐT 14, ĐT 15, ĐT 19, ĐT 21, ĐT 27 — mở khi active có màn nghe; nền đóng; khỏe sau `ready` 10 giây; lỗi/EOF/im 60 giây → dự phòng, lượt ngay chỉ cho màn đã giãn và đang hiện (B1.5 (1)), #23 không thêm GET; nối lại 5, 10, 30, 60 giây, không thêm GET, không dời hẹn giờ poll; `evicted` → chỉ thử sau lần nền → active; 403 không nối tới khi phiên đổi; đóng theo hạn access rồi nối; `resync` → mọi màn đồng bộ một lần; khung sai khóa không tải; nhiều lý do khi GET đang bay → một lượt bù; màn đã dừng nhận khung không chạy lại; không lỗi kênh trên UI — evidence: `RealtimeHubTests`.
- AC-2: ĐT 23 (app), ĐT 11, ĐT 32 — luồng qua client `bound(to:)`: 401 lúc mở → refresh rồi mở lại, chỉ một luồng khỏe; đổi người trong lúc refresh → luồng không mở cho người mới bằng token cũ; refresh lỗi tạm rồi hồi phục không dọn phiên; `URLProtocol` giả phát khung thật dẫn tới đúng GET của #10 và trạng thái hiển thị của ViewModel đổi; mất một tín hiệu khi kênh khỏe → thay đổi hiện ở lượt lưới; nền khi đang nối → không mở — evidence: `SSEClientTests`, `RealtimeHubTests`.
- AC-3: ĐT 16, ĐT 17 — #3, #7, #10, #13, #16, #19: khỏe → 60 giây + tín hiệu, gộp, một lượt bù; không khỏe → như hôm nay; #13, #16 chưa giãn giữ 150 lượt, đã giãn dùng mốc 300 giây từ đầu công việc, kênh chỉ còn `ping` qua 300 giây → một GET bù bắt đầu từ hạn rồi mới kết thúc; kết thúc giữ đúng hành vi hiện có (B1.5 (3)): #13 không tự gán `.timeout` (chỉ 5 lỗi liên tiếp mới `.providerUnavailable`), #16 giữ `.timeout`; lượt bù trả xong thì hiện, còn đang sinh thì #13 dừng như hôm nay, không cấp lại khi rớt kênh, lỗi liên tiếp chỉ đếm lượt thật; #10 nợ bù ở 120 giây, nền rồi hiện khi `ready` chậm → một GET; #35 trên `GradingPoller` như web; cache trước đăng ký vào kênh đã khỏe → đúng một GET; #7 `PartPolling` giữ mốc đầu 0,5 giây, chỉ giãn nhịp lặp; đăng xuất/401 thật rồi tiến quá backoff → hub và màn không mở/GET — evidence: `WaitingPollerTests`, `PartPollingTests` (lớp mới), `GradingPollerTests`, `ClosedGradingViewModelTests`, `ReviewAiTests`, `AnalysisCommentaryPollingTests` (lớp mới).
- AC-4: ĐT 17 #23 — giữ lịch cũ cả khi khỏe; tín hiệu khi GET cuối đang bay trả chưa xong → đúng một lượt bù; không tín hiệu → không thêm GET; 404 giữ tệp cho nhịp sau — evidence: `SupportEditorUploadPollTests`.
- AC-5: D-6 — #25 HEAD mỗi 5 giây như hôm nay và HEAD ngay khi có tín hiệu `support.upload` khớp; HEAD từ chối hoặc lỗi mạng → đóng bản xem như hôm nay; #24 không đổi — evidence: `SupportFilePreviewTests`.
- AC-6: ĐT 18, QC-3 — lệch chủ: ẩn dữ liệu, đóng kênh; khôi phục phiên có ID thiếu chủ: `/me` trước khi mở; offline → online chỉ mở sau `/me` đúng tài khoản, không xóa phiên; đổi tài khoản đóng kênh cũ trước, phản hồi read-all cũ không áp; thiếu chủ không gửi read-all — evidence: `PrincipalMiddlewareTests`, `SessionPrincipalRestoreTests`.
- AC-9: ĐT 16, ĐT 23 — qua caller thật: hai lượt A, B cùng chủ; khung `attempt` khóa A làm `AttemptEngine`/`ResultViewModel` của A gọi đúng GET và UI đổi, khung khóa B không tải A; rời màn hủy nghe, khung sau đó không tải lại; ba đường client (`authenticatedClient`, client support, `makeAuthenticatedClient`) đều bỏ phản hồi của epoch cũ — evidence: `PartChoiceCommandTests`, `ResultScreenStatesTests`, `ForegroundTests`, `PrincipalMiddlewareTests`.
- AC-7: ĐT 31 — push foreground là lý do đồng bộ, gộp với tín hiệu; read-all 204 cũ không làm huy hiệu về 0 và tin mới còn chưa đọc; request read-all có `supports` và `expectedPrincipal` — evidence: `NotificationBellTests`.
- AC-8: Hợp đồng: `streamMyEvents` trong `generatedOperationIds`; fixture 401/403/409 giải mã được — evidence: `ContractFixturesTests`.

**Impact outside the task:**

- Phiên và refresh → `IOS-UT TokenRefreshTests OfflineStartTests StudentOnlyFlowTests` xanh [owner: this task]
- Push và chuông của UNI-3290 → `IOS-UT NotificationBellTests NotificationCenterDelegateTests` xanh [owner: this task]
- Hàng đợi tệp hỗ trợ → `IOS-UT SupportChannelTests SupportReceiptTests` xanh [owner: this task]
- #24 (`IOS/Shell/Routes/SupportRoutes.swift`) không đổi → `git diff --exit-code <integration_base_sha của T11 trong gói bằng chứng> HEAD -- apps/ios/Thi360/Shell/Routes/SupportRoutes.swift` (QA chạy lại với cùng SHA đó) [owner: this task]

**Test plan:**

- AC-1: `IOS-UT RealtimeHubTests`
- AC-2: `IOS-UT SSEClientTests RealtimeHubTests`
- AC-3: `IOS-UT RealtimeHubTests WaitingPollerTests PartPollingTests GradingPollerTests ClosedGradingViewModelTests ReviewAiTests AnalysisCommentaryPollingTests` (`PartPollingTests`, `AnalysisCommentaryPollingTests` là lớp mới)
- AC-4: `IOS-UT SupportEditorUploadPollTests` (lớp mới)
- AC-5: `IOS-UT SupportFilePreviewTests`
- AC-6: `IOS-UT PrincipalMiddlewareTests SessionPrincipalRestoreTests`
- AC-7: `IOS-UT NotificationBellTests`
- AC-8: `IOS-UT ContractFixturesTests`
- AC-9: `IOS-UT PartChoiceCommandTests ResultScreenStatesTests ForegroundTests PrincipalMiddlewareTests`
- Regression: các lệnh ở Impact.
- Risk tests: sai người (AC-6), refresh qua luồng (AC-2), read-all cũ (AC-7), lịch #23 (AC-4), khóa lượt thi (AC-9). Đỏ trước (red-first): `red: IOS-UT NotificationBellTests/testStaleReadAllDoesNotZeroBadge (cũ: mã hiện có cho huy hiệu 0 → mới 1)`. Hồi quy (QC-4): `SSEClientTests/testExpiredAccessRefreshesOnce`.
- Test data: `URLProtocol` giả, fixture `contracts/mobile/api`.
- Not tested: thiết bị thật (simulator trên `devin-mac-ci`).

**Design / references:** đặc tả AC-27, AC-32, D-6; `IOS/Core/Network/MobileAPIClient.swift:96-135`; `IOS/Core/Network/NetworkMiddlewares.swift:140-166`; `IOS/Core/Session/SessionStore.swift:61-76`; `IOS/Features/Notifications/Data/NotificationsAPI.swift:143`; `IOS/Features/Support/SupportEditor.swift:534-563`. `IOS/Shell/AppRouter.swift:411-427`; `IOS/Features/Result/Review/ReviewViewModel.swift:420-451`.

## T12 · Bộ đo, nginx và bằng chứng đủ chặng

**Spec:** ĐT 23, ĐT 24, ĐT 26 (nginx, đủ chặng).

**Lane owner:** lead (focus: perf, hạ tầng)

**Domain shape:**

- `Scenario { name, durationMin, groups: [{ kind, count, screen }], operations: [{ at, topic, action, markKey? }] }` trong `perf/realtime/scenarios.json`; `Sample { operation, tab, startedAt, endedAt, commitAt, uiAt }`; `commitAt` = mốc commit cuối của thao tác (QC-5 b) lấy từ `thi360:perf:marks` của T1 (P-18): mốc lớn nhất cùng chủ đề và mốc ghép (`accountId` seed, khóa, hoặc rỗng với chủ đề nhân viên) trong `[startedAt, completedAt]`, `completedAt` = lúc harness thấy trạng thái hoàn tất sẵn có của công việc nguồn (gửi thông báo hết lô, điểm đã ghi, `audit_event` đã chèn qua outbox, phiếu đã tạo); không dùng giờ POST hay giờ nhận làm mốc. Nhịp thao tác theo ĐT 23: 50 phiếu cách nhau 6 giây trong 5 phút; 20 lần ghi mỗi nhóm dashboard/nhật ký cách nhau > 15 giây, mỗi lần đổi giá trị hiển thị; một đợt gộp mỗi nhóm (nhiều lần ghi trong 15 giây, giá trị cuối khác đầu).

**Deliverables:**

- `perf/realtime/run.sh <sha> <ca>` (QC-5 a): chạy một mình trên stack đo cục bộ được phép xóa; checkout `<sha>` vào thư mục tạm, chép `perf/stack` (trừ `.env.perf`), `perf/seed`, `perf/realtime`, `e2e/realtime-perf` của SHA cuối đè lên; `cd perf/stack` của checkout SHA cuối (giữ `.env.perf` đã khởi tạo, project `thi360-perf`), `docker compose -p thi360-perf --env-file .env.perf -f docker-compose.perf.yml down -v`, `./up.sh --build` với ngữ cảnh build trỏ vào nguồn sản phẩm của `<sha>`; seed mới cho đúng ca và kiểm số seed đầu ca; nguồn sản phẩm là thứ duy nhất khác giữa hai SHA.
- `perf/stack/docker-compose.perf.yml`: thêm web admin cùng mẫu web học viên; `THI360_PRINCIPAL_KEY` cho hai API và worker; `thi360.realtime.perf-marks.enabled=true` (bản nền không có thuộc tính này, bỏ qua vô hại); `perf/stack/up.sh`: sinh khóa khi tạo `.env.perf` và bổ sung dòng còn thiếu vào `.env.perf` đã có, không in giá trị; `perf/stack/nginx.conf`: path luồng `proxy_buffering off`, `proxy_read_timeout 75s`, không nén, không cắt kênh khỏe trước 30 phút.
- `e2e/realtime-perf/{playwright.config.ts,hops.spec.ts,latency.spec.ts,load.spec.ts}` (dùng `@playwright/test` của gói `e2e`):
  - ĐT 23 chuông: một lần gửi admin 10.000 người (UNI-3290) chạy qua nhiều lô, 1.000 tài khoản seed đang mở một tab đã `ready`, huy hiệu chưa chạm `99+`, có đích push hợp lệ > 0; mỗi tab khớp đúng mốc của `accountId` mình; báo cùng số đo AC-24, AC-43 của UNI-3290.
  - kết quả: 200 học viên cố định, worker chấm tạm dừng tới khi cả 200 trang hiện GRADING.
  - 10 tab hàng phiếu × 50 phiếu = 500 cặp; 5 dashboard × 20 lần ghi = 100 cặp; 5 nhật ký × 20 lần ghi = 100 cặp, ghi tuần tự trong nhóm; một đợt gộp mỗi nhóm đo từ mốc commit cuối của đợt.
  - ĐT 24: 30 phút, hai ca (ít đổi, dồn ghi) trên SHA `develop` trước run và SHA cuối qua `run.sh`; đếm tổng lượt đọc kể cả đồng bộ lại, theo nhóm, số kết nối riêng.
- Báo cáo `perf/reports/<ngày>-realtime.md` (bản sao ở `RUN/perf/`); đoạn cấu hình nginx demo cho mục "Triển khai" của PR cuối.

**Owned paths:** `perf/**`; `e2e/realtime-perf/**`.

**Out of scope:** nginx demo (ngoài repo); API sản phẩm mới; sửa mã sản phẩm (mốc đo do T1 giao; lỗi tìm thấy thì báo Orchestrator, task gốc sửa).

**Acceptance:**

- AC-1: ĐT 26 — qua đủ chặng (80 → web → 8081 → backend) cho cả hai web: `ready` tới trong hạn 10 giây của đặc tả (thời gian thực ghi làm số quan sát); khung không bị gom (hai khung cách 2 giây đến cách nhau ≥ 1,5 giây); phiên còn hạn đủ dài, kênh khỏe giữ qua ≥ 3 nhịp `ping` (> 60 giây) không bị proxy cắt trước hạn máy chủ; cookie và header `Thi360-Principal` qua được; read-all qua hai chặng: `supports` + chủ sai → 409, khớp → 204; đóng tab hủy upstream; chèn bộ gom đệm trước `ready` → dự phòng sau 10 giây, sau `ready` → sau 60 giây — evidence: `PERF hops.spec.ts`.
- AC-2: ĐT 23 — p95 ≤ 3 giây (chuông, kết quả), `desk.tickets` ≤ 8 giây, `ops.queues` và `audit.feed` ≤ 18 giây trên đúng tập mẫu cố định trước (1.000, 200, 500, 100, 100), mẫu ghép theo thao tác (QC-5 b); trước khi tính p95 kiểm mỗi mẫu có đúng một thao tác và ít nhất một mốc trong khoảng của nó, mẫu không đến hoặc không ghép được là trượt; ca kiểm ghép gồm một phiếu có tin và tệp (một mốc `desk.tickets`), một lượt chấm nhiều câu, một lô thông báo nhiều chủ, hai commit trong một cửa sổ gộp (đo từ commit cuối), POST gửi thông báo trả trước lô cuối, `audit_event` chèn sau phản hồi; **hai đợt gộp** (dashboard, nhật ký) assert riêng ngoài p95: đủ 5/5 tab tới giá trị cuối trong ≤ 18 giây từ commit cuối, một tab chậm (giây 22) làm trượt dù p95 đạt; trước khi chạy kiểm `scenarios.json` khớp nhịp ĐT 23 (50 phiếu cách 6 giây, trang đầu 20 dòng đúng lọc; 20 lần ghi mỗi nhóm cách > 15 giây); điều kiện đầu thiếu thì cả lượt không hợp lệ — evidence: `PERF latency.spec.ts` + báo cáo.
- AC-3: ĐT 24 — tổng lượt đọc của từng ca ở SHA cuối thấp hơn SHA trước run, cùng stack, seed và harness (`run.sh`), mỗi ca từ trạng thái đầu mới; báo theo nhóm, mốc ra/vào, số kết nối riêng; trước khi chạy kiểm cấu hình hai ca khớp ĐT 24 (số màn từng nhóm, lần chuyển màn, ca ít đổi mỗi phút một lần ghi mỗi nhóm, ca dồn ghi cộng 100 phiếu và 50 câu trong 60 giây); đếm từ trước khi mở tab, gồm lưới, tín hiệu, `ready`, bù, retry, phân trang, danh sách chuông, invalidate — evidence: `PERF load.spec.ts` trên hai SHA + báo cáo.

**Impact outside the task:**

- Bộ đo hiện có (`perf/k6`) → `node --test perf/k6/guard.test.mjs perf/k6/summary.test.mjs` xanh [owner: this task]
- Stack đo profile thật khởi động với biến mới, cả khi `.env.perf` cũ thiếu dòng → `perf/stack/up.sh --build` rồi `curl -fsS http://127.0.0.1:18361/actuator/health` (cổng 81 → API) xanh, `grep -c THI360_PRINCIPAL_KEY perf/stack/.env.perf` = 1 (chỉ đếm, không in) [owner: this task]
- Đoạn nginx demo → phiên chính áp khi deploy, ghi ở PR cuối [owner: QA]

**Test plan:**

- AC-1: `PERF hops.spec.ts` (qua `run.sh <SHA cuối> hops`)
- AC-2: `PERF latency.spec.ts` (qua `run.sh <SHA cuối> latency`)
- AC-3: `PERF load.spec.ts` qua `run.sh <SHA trước run> load-it-doi`, `run.sh <SHA trước run> load-don-ghi`, `run.sh <SHA cuối> load-it-doi`, `run.sh <SHA cuối> load-don-ghi`
- Regression: các lệnh ở Impact.
- Test data: seed `perf/seed` hiện có thêm tài khoản cố định (giả); điều kiện đầu ghi trong `scenarios.json`.
- Not tested: nginx demo thật (phiên chính kiểm sau deploy).

**Design / references:** đặc tả ĐT 23, ĐT 24, ĐT 26; `perf/stack/nginx.conf:68-104`; `perf/stack/docker-compose.perf.yml:167-189`; `perf/stack/up.sh:7-39`; `perf/README.md:41-42`; plan UNI-3290 v13 `AnnouncementFanOutPerfIT`.

## QA · Run acceptance

**Spec:** all

**Lane owner:** advisor

**Deliverables:**

- QA report (`RUN/qa-report.md`); sổ follow-up, test chập chờn, quyết định đóng; `verify-evidence.mjs` và `audit-lanes.mjs` qua; PR cuối `integration/su-kien-thoi-gian-thuc` → `develop` có mục "Triển khai" (biến `THI360_PRINCIPAL_KEY` cùng giá trị cho mọi tiến trình API và worker của demo, đoạn nginx demo của T12, không migration, không xóa dữ liệu).

**Owned paths:** `RUN/**`; không mã sản phẩm.

**Out of scope:** tính năng mới; full suite (người dùng bấm CI trên PR cuối).

**Acceptance:**

- AC-1: mọi tiêu chí đặc tả có bằng chứng xanh trên SHA tích hợp cuối — evidence: bảng tiêu chí trong QA report.
- AC-2: danh mục điểm phát đủ, không còn `pending`; bộ quét xanh — evidence: lệnh ở Test plan.
- AC-3: không mã chết, không thư viện mới, không UUID trên giao diện, không giá trị khóa trong repo hay log — evidence: lệnh ở Test plan.

**Impact outside the task:**

- none: chỉ chạy kiểm tra và viết tài liệu run; searched `RUN/`, PR body; không sửa mã.

**Test plan:**

- AC-1: lập **hợp không trùng** của mọi lệnh Test plan và Impact (kể cả dòng hoãn) của D và T1–T13, không gồm bước tạo đỏ trên `base_sha`; bằng chứng theo giai đoạn (T1 `OPENAPI-CHECK` với operation `@Hidden` và số path trước G-base, biên nhận G-design trên SHA PR của D) lấy từ gói bằng chứng đúng SHA của task, không đòi lại trên SHA cuối; trên SHA cuối chạy thêm `BE-IT 'MobileOpenApiExportIT#exportsFilteredMobileOpenApiJsonToTarget'`, `FIX-CERT RealtimeContractFixturesIT,MobileNotificationFixturesIT`, `GEN-CLEAN`, `FIX-OLD <gbase_merge_sha>`; chạy trên SHA cuối, đúng phạm vi, một lane IT tại một thời điểm; bằng chứng lane được dùng lại chỉ khi `tested_sha` bằng SHA cuối hoặc các tệp trong phạm vi lệnh không đổi (`git diff --quiet <tested_sha> <SHA cuối> -- <phạm vi>`) và báo cáo có đủ từng lớp/ca có tên trong lệnh (một tệp khác xanh không thay được tệp lọc hụt); `verify-evidence.mjs` trên gói QA
- AC-2: `SCAN-NONE '^pending' backend/src/test/resources/realtime/emit-catalog`; `BE-UT EmitCatalogScanTest`
- AC-3: `SCAN-NONE '\bdeskErrorStatus\b|\bdenied\s*\(|import[^;]*\bdenied\b' apps/web-admin/src/features/support` (chuỗi dịch `t("denied")` không khớp; Tester commit tạm một `import { denied }` vào tệp đã theo dõi rồi chạy trên SHA đó để thấy lệnh đỏ (A5)); `SCAN-NONE 'auditOptions\b' apps/web-admin/src`; `git diff origin/develop -- '**/package.json' '**/libs.versions.toml' apps/ios/project.yml backend/pom.xml` chỉ có peer `react` và devDependency `@types/react` của web-kit; xem ảnh `WEB-SHOT` của T8, T9 không có UUID; quét cấu hình khóa (P4-02, P5-02) bằng một lệnh `awk` đọc thẳng bốn tệp `.env.example`, `backend/src/main/resources/application.yml`, `backend/src/test/resources/application-test.yml`, `perf/stack/docker-compose.perf.yml` (mã sinh khóa trong `perf/stack/up.sh` không thuộc phép quét này): `awk -v want=4 'function flush(){ if (pend && prof !~ /^(dev|test)(,(dev|test))*$/) v += pend; pend = 0 } FNR == 1 { flush(); prof = ""; seen++ } /^---[[:space:]]*$/ { flush(); prof = ""; next } /^[[:space:]]*#/ { next } /^[[:space:]]*(spring\.config\.activate\.)?on-profile:/ { q = $0; sub(/^[^:]*:/, "", q); gsub(/["\047[:space:]]/, "", q); prof = q } { l = $0; sub(/^[[:space:]]*(-[[:space:]]+)?/, "", l); sub(/^["\047]/, "", l); if (match(l, /^(THI360_PRINCIPAL_KEY|principal-key)["\047]?[[:space:]]*[=:]/)) { r = substr(l, RLENGTH + 1); sub(/[[:space:]]+#.*$/, "", r); gsub(/^[[:space:]]+|[[:space:]]+$/, "", r); if (r ~ /^".*"$/) r = substr(r, 2, length(r) - 2); if (r == "") { if (FILENAME !~ /\.env\.example$/) v++ } else if (r ~ /^\$\{THI360_PRINCIPAL_KEY(:|:\?[^}]*)?\}$/) { } else if (r ~ /^\$\{THI360_PRINCIPAL_KEY:principal-dev-only[^}]*\}$/) { if (FILENAME ~ /application-test\.yml$/) { } else if (FILENAME ~ /application\.yml$/) pend++; else v++ } else v++ } } END { flush(); print v + 0; if (seen < want) exit 2; exit (v > 0) }' .env.example backend/src/main/resources/application.yml backend/src/test/resources/application-test.yml perf/stack/docker-compose.perf.yml` — tách tên và vế phải ở **dấu phân cách đầu tiên** sau tên, xét toàn vế phải; cho qua: `${THI360_PRINCIPAL_KEY}`, `${THI360_PRINCIPAL_KEY:}`, `${THI360_PRINCIPAL_KEY:?…}`; tên trống chỉ ở `.env.example`; mặc định `principal-dev-only…` chỉ trong tài liệu YAML có `on-profile` dev/test của `application.yml` và trong `application-test.yml`; còn lại là vi phạm. Chỉ in số vi phạm, không in dòng hay giá trị; đạt khi in `0` và exit 0; exit 1 = có vi phạm, exit 2 = thiếu/không đọc được tệp, đều trượt. Quét log: `( if L=$(grep -rlE 'principal-dev-only|THI360_PRINCIPAL_KEY' D:/.Vietants_Project/.thi360-dev/sse/logs D:/.Vietants_Project/.thi360-dev/sse/reports); then printf '%s\n' "$L" | xargs -d '\n' awk '{ l = $0; if (l ~ /principal-dev-only/) n++; gsub(/\$\{[^}]*\}/, "", l); if (l ~ /THI360_PRINCIPAL_KEY"?[[:space:]]*[:=][[:space:]]*"?[^"[:space:],;]/) n++ } END { print n + 0; exit (n > 0) }'; else rc=$?; case $rc in 1) echo 0; exit 0;; *) exit 2;; esac; fi )` — kiểm `principal-dev-only` trên dòng gốc; bỏ trọn mọi tham chiếu `${…}` rồi mới xét phép gán còn lại với cả `:` lẫn `=`; chỉ in số dòng vi phạm, không in dòng; đạt khi in `0` và exit 0; có vi phạm hoặc không đọc được thư mục → exit khác 0, trượt (mã bắt trong `if`/`else` của subshell nên `set -e` không dừng giữa chừng). Tester chạy trước cả hai lệnh trên một thư mục tạm dựng cùng đường dẫn tương đối, kiểm **cả số in ra lẫn mã thoát**: `${THI360_PRINCIPAL_KEY:}`, `${THI360_PRINCIPAL_KEY:?required}`, tên trống ở `.env.example`, mặc định dev-only trong khối `on-profile: dev` → `0`/exit 0; literal giả, literal kết thúc bằng `=` (`principal-key: abc=`), `${OTHER_KEY}`, fallback `placeholder`, mặc định dev-only ở khối gốc, vế phải trống trong `application.yml`, mặc định dev-only ở khối gốc kèm dòng chú thích `# on-profile: dev`, khóa có nháy `"principal-key": dummy` → đếm đúng số (mỗi ca 1)/exit 1; thiếu một tệp → exit 2; log giả chứa chuỗi thử, log giả `THI360_PRINCIPAL_KEY: fake` và thư mục thiếu → trượt; log chỉ có `THI360_PRINCIPAL_KEY=${…}` → qua; ba đối chứng P7-01: log chỉ có `${THI360_PRINCIPAL_KEY:}` → `0`, chỉ có `${THI360_PRINCIPAL_KEY:?required}` → `0`, `THI360_PRINCIPAL_KEY=$fake-<chuỗi giả ≥ 32 byte>` → `1` (trượt). Chuỗi thử trong đầu ra lỗi khởi động do `BE-UT PrincipalKeyConfigTest` kiểm.
- Full CI: người dùng bấm trên PR cuối; QA không chạy cả bộ.
- Not tested: nginx demo thật (sau deploy).

# Part E: Risks and escalation triggers

| Risk | Sign | Action (lane Advisor/Lead or Orchestrator) |
| --- | --- | --- |
| UNI-3290 chưa merge khi G2 xong | G-base chờ | Chạy nhóm sớm (D, T1, T3, T4, T6, T7) trong slot trống; nhóm chờ không mở; Reviewer chặn mọi PR nhóm sớm chạm B2.1 |
| `develop` đổi giữa run chạm tệp chung | Merge `develop` xung đột ở tệp sinh, `MobileOpenApiExportIT` | Chạy lại `OPENAPI`, cập nhật `hasSize` theo nền mới; Reviewer xem delta |
| Bộ quét bỏ sót dạng ghi | IT chủ đề thấy thay đổi mà danh mục không có | Thêm dạng vào danh mục khai báo tay (đặc tả AC-33), không thêm thư viện |
| Spring Security chặn dispatch ASYNC | Luồng đóng ngay sau `ready` với 403/500 | T1 sửa `SecurityConfig` theo dispatch type; ca `RealtimeStreamIT` |
| Vòng phụ thuộc module tái xuất hiện | `BE-MOD` đỏ sau T7 | Chuyển phần gọi về `realtime.spi`; không nhập `identity` từ `realtime` |
| Proxy Next hoặc nginx gom thân | Khung đến theo cụm, `ready` muộn | T3 kiểm `accept-encoding`, header chống gom; T12 kiểm nginx |
| Hàng đợi publish đầy | Đếm bỏ tăng | Màn vẫn có lưới 60 giây (đặc tả AC-11); báo Orchestrator, không chặn đường ghi |
| Mất đăng ký Redis lặp | Nhiều đóng `BUS_LOST` | Màn đã dự phòng (đặc tả AC-19); báo Orchestrator kiểm hạ tầng |
| Hai lần thử cùng giả định thất bại (2-strike) | Cùng test đỏ hai lần | Dừng, ghi giả định, kiểm trực tiếp, báo lane owner thay worker |
| Khóa IT nghẽn | Hàng chờ > 30 phút | Làm phần web/mobile trước; ưu tiên C3 |
| Mac CI ngủ hoặc hết quota | `IOS-UT` không chạy | Đánh thức theo memory `devin-mac-ci`; không chạy iOS ở máy khác |
| Lộ dữ liệu sau mất phạm vi trên web | Ca nhóm cổng đỏ | Dừng merge T8/T9; sửa theo `DenialStore`, không vá từng màn |
| Đo hiệu năng trượt | p95 vượt hoặc tổng request không giảm | T12 báo số liệu; Orchestrator hỏi người dùng trước khi đổi cửa sổ gộp hay chu kỳ |

# Review log

| Round | Date | Reviewer / Panel | Blocking | Should fix | Minor | Rejected (with reason) | Report |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 9 | 12 | 2 | 0 bác; P1-07 xử lý một phần bằng cách giữ `getErrorStatus` có sẵn làm helper dùng chung thay vì đổi import 43 tệp | `.thi360-dev/sse/reviews/p1-report.md` |
| 2 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 8 | 10 | 2 | 0 bác; gom các vùng lặp lỗi thành QC-1…QC-5 (B1.6) | `.thi360-dev/sse/reviews/p2-report.md` |
| 3 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 6 | 11 | 3 | 0 bác; mở rộng QC-1/2/3/5 thay vì vá từng task; QC-5 nới sang ghép theo thao tác | `.thi360-dev/sse/reviews/p3-report.md` |
| 4 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 2 | 8 | 3 | 0 bác hẳn; P4-02 bác một phần: fallback literal khác `principal-dev-only` (vd `:placeholder`) vẫn bị coi là khóa literal và báo đỏ | `.thi360-dev/sse/reviews/p4-report.md` |
| 5 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 2 | 8 | 2 | 0 bác; P5-03 chọn assert trong `MobileOpenApiExportIT` thay vì thêm lệnh đọc JSON riêng | `.thi360-dev/sse/reviews/p5-report.md` |
| 6 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 1 | 4 | 2 | 0 bác | `.thi360-dev/sse/reviews/p6-report.md` |
| 7 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 0 | 1 | 1 | 0 bác; sửa tại chỗ thành v7.1, không vòng tiếp | `.thi360-dev/sse/reviews/p7-report.md` |

### Xử lý review vòng 1 (v2)

| Finding | Kiểm trên code | Xử lý |
| --- | --- | --- |
| P1-01 | Đúng: `identity/package-info.java` là `@ApplicationModule`; `OperationsAccess` ở `identity.spi`; `ModularityTest` gọi `verify()` | B1.1, B1.3: `realtime` chỉ phụ thuộc `shared.security`; SPI `StaffAccess` do `identity` cài (`StaffAccessAdapter`, giao T1); mã quyền là chuỗi, có test so với `Permissions`; `BE-MOD` ở T1 và T7 |
| P1-02 | Đúng: `SessionFilter.java:102-106` thay bằng `CurrentUserAuthenticationToken`, mất `Jwt` | P-4: T1 sở hữu thêm thuộc tính request hạn access trong `SessionFilter`; IT luồng dùng JWT thật (`AbstractRealtimeStreamIT`) |
| P1-03 | Đúng: T1 AC-2 đòi header của T2; hai task cùng tệp chung | T1 chỉ assert header định dạng; T2 hard dep T1, assert header chủ trên cả hai luồng; wave tính lại |
| P1-04 | Đúng: `StudentNotificationQuery` UPDATE ở `markRead`, `markAllRead` | T2 phát `learner.bell` ở hai điểm này (đã sở hữu tệp); T5 soft dep T2 để khai báo trong danh mục; ca âm ở T2 AC-4 |
| P1-05 | Đúng: T10/T11 AC-3 ghi "khỏe → 60 giây" cho #22–23 | P-13; #22, #23 tách thành AC riêng giữ lịch cũ, một lượt bù, 404 theo từng nền tảng; B1.5 ghi rõ |
| P1-06 | Đúng: `WK/client.ts:155-163` dọn phiên khi refresh lỗi khác 401; hai test query provider ép logout khi 500; proxy có refresh trước và sau 401 | T3 sở hữu `client.ts`, `navigation-session.ts`; tách 0 lần/1 lần upstream; giữ trường cũ của `refreshSessionOnServer`; B4 cho đổi hai assert, T8/T9 chạy lại |
| P1-07 | Đúng một phần: `scopeOptions` và `auditOptions` có thêm consumer; `ai-source-drawer`, `outage-assessment-dialog` nhập helper cũ; `getErrorStatus` có 43 nơi dùng | Thêm đủ consumer vào T9; tách `auditFeedOptions`/`auditSessionOptions` để #33 giữ 15 giây; **giữ** `getErrorStatus` làm helper dùng chung (đã đọc `status` của mọi lớp lỗi), chỉ xóa `deskErrorStatus`, `denied`; bỏ `httpStatusOf` mới; QA quét symbol cũ |
| P1-08 | Đúng: khóa thiếu chủ, `allow` không phân biệt GET cũ; `thread.tsx` đọc hai nguồn | P-15: khóa có chủ, số thế hệ GET, store đặt lại khi đổi chủ; áp cả #20 (T8 AC-4) |
| P1-09 | Đúng: e2e chạy `api,worker,dev,e2e`, perf chạy `api`/`worker` | P-9, B3: theo mẫu `CtxProperties` — mặc định chỉ trong khối `dev`, `test`; perf sinh biến trong `up.sh`; dữ liệu e2e dựng trong checkout; `PrincipalKeyConfigTest` |
| P1-10 | Đúng: thời điểm mở có thể trùng; không nói cách báo máy khác | P-12: số thứ tự `INCR` như `SessionStore`, Lua không đẩy member vừa thêm, kênh `evict` trên bus, `ping` đối soát, `ZREM` đúng member; `SlotLimitIT` hai registry |
| P1-11 | Đúng | P-2: callback chỉ `offer` vào hàng đợi, luồng riêng publish; P-6: gộp theo audience, xét quyền lúc ghi cả khung cuối; bỏ ngưỡng 50 ms |
| P1-12 | Đúng: `EssayDraftTaskSpec` không có `attemptId`; `ExplanationTaskSpec:124` có | P-16: nháp tự luận phát từ `EssayDraftSinkAdapter` phía `attempt`; `ai.task` của `ESSAY_DRAFT` khai báo không phát; chủ từ `owner_id` |
| P1-13 | Đúng: hai ca âm xanh sẵn; `AbstractIntegrationTest` là MockMvc | A6.2: ca đỏ là ca dương; `RecordingSignalSink` tất định; `AbstractRealtimeStreamIT` cổng ngẫu nhiên + JWT thật; phân biệt `integration_base_sha`/`base_sha`; lệnh lọc đúng ca |
| P1-14 | Đúng: grep chỉ ra test đơn vị; ba IT tự dựng repository | Thay bằng lệnh IT cụ thể; giao `OperationsDeliveryRoleIT`, `QueryDrWorkerIT` (T7), `LeasedTaskWriterTest` (T5), `MeNotificationApiIT` (T2); `BE-COMPILE`; ca `captureOfficialGrade` trong T1; T7 AC-4 phát lại nhật ký không phát |
| P1-15 | Đúng: `DeskHttpError` chỉ giữ mã 409 | T3 giữ mã cho mọi 4xx; T9 `apiErrorCode` đọc cả `code` và `detail.code`; test với phản hồi HTTP thật |
| P1-16 | Đúng: `lifecycle-process` chỉ runtime; read-all ở `NotificationRepository.kt:41`, `NotificationsAPI.swift:143` | Android dùng `MainActivity.onStart/onStop`; thêm hai tệp read-all vào owned paths, truyền `expectedPrincipal` qua tham số sinh; ca thiếu chủ, đổi tài khoản khi đang chờ |
| P1-17 | Đúng | Ca §9 vào `E2E` T8 (mất tín hiệu, hai origin, tab giữ treo/rời, GET đầu lỗi) và T9 (đổi theo giờ, dữ liệu phụ); app thêm gộp, bù, reconnect không dời poll, 403, `evicted`, UI sau khung; `test.setTimeout` cho ca > 60 giây |
| P1-18 | Đúng: `devin-ci-mac.ps1` không nhận danh sách test; vài tên lớp không có | A5: `AND-UT` một `--tests` mỗi lớp; `IOS-UT` theo mẫu `xcodebuild -only-testing` của v13; tên lớp hiện có/mới ghi rõ; bỏ grep e2e chuông rỗng |
| P1-19 | Đúng | Spec đo dưới `e2e/realtime-perf/`, lệnh `PERF` với `up.sh --build`; `commitAt` từ log `afterCommit`; chốt 10.000/1.000, 200, 500/100/100; cùng harness hai SHA |
| P1-20 | Đúng: web-kit không khai báo React | P-14: hub nhận `OpenStream` tiêm vào, không nhập api-client/react-query; T4 sở hữu peer `react` và phần lockfile; kiểm `--frozen-lockfile` |
| P1-21 | Đúng | A6.8 mỗi dòng hoãn một owner, một lệnh; QA chạy hợp Test plan + Impact, quy tắc dùng lại bằng chứng cùng SHA; thêm kiểm UUID trên ảnh và giá trị khóa trong log |
| P1-22 | Đúng | B2.1 thêm `messages*`, `WA/WS messages`, `MeNotificationApiIT`, test chuông, `project.yml`, read-all native; ghi rõ T1 push sở hữu writer, T6 push chỉ gọi; delegate iOS chỉ giao hành vi; A1 đối chiếu diff PR push trước khi chia lane |
| P1-23 | Đúng | C3 sắp đường theo độ dài, đếm hard dep trực tiếp/bắc cầu, ghi rõ chỉ T8, T9 chờ D |

### Xử lý review vòng 2 (v3)

Các vùng lỗi qua hai vòng được chốt thành quy tắc chung ở B1.6: người nhận (P1-11, P2-02, P2-03, P2-10 → QC-1), từ chối web (P1-08, P2-05, P2-06 → QC-2), phiên web (P2-09 → QC-3), ca đỏ (P1-13, P2-11 → QC-4), đo (P1-19, P2-07, P2-08 → QC-5).

| Finding | Kiểm trên code | Xử lý |
| --- | --- | --- |
| P2-01 | Đúng: `RequirePermission.anyOf()` là `String[]`; Java không nhận trường mảng làm giá trị annotation | B1.1, B1.2, T1: tám hằng `static final String`, annotation liệt kê `{…}`; `StaffPermissionCodesTest` so tập annotation bằng reflection |
| P2-02 | Đúng: khóa gộp có audience tách cửa sổ `ops.queues` | QC-1, P-6: gộp theo `(kênh, chủ đề, khóa)`, cửa sổ giữ tập audience; T1 AC-3 ca hai quyền, red `dualPermissionOneFirstOneTrailing` |
| P2-03 | Đúng: `AttemptAccessGate.requireLearner:26-37` xét EXAM, ACTIVE, chưa xóa, không platform admin; `resolve` dùng cache | QC-1: `RecipientAccess` (identity cài, theo `sid`) thay `StaffAccess`; `TicketKeyAccess` (T6) cho chủ đề phiếu; `ping` dùng kiểm hiện hành; T1 AC-6 ca snapshot cũ |
| P2-04 | Đúng: `MobileFixtureInventoryTest` so tập tệp trên đĩa | B2.2: T1 chỉ cặp 401/403; T2 nhận inventory và mục 409 sau khi T1 merge; ngoại lệ T2 với hai controller và `RealtimeStreamIT` ghi rõ |
| P2-05 | Đúng: `submission.ts:22-23,49-50` và `workspace.tsx:89` coi 403 là mất phiên | QC-2: `isSessionLoss` thay `isSessionDenial`; T8 nhận hai tệp và test; AC-8 qua adapter thật, ca 401 cũ giữ |
| P2-06 | Đúng: `result-view`, `attempt-submitted-view`, `use-commentary`, `notifications.tsx` đọc cache khi lỗi; `GateKey` thiếu lô nhập/kiểm đề | QC-2: `useGatedQuery` + sổ `REALTIME_SOURCES` mỗi app, khóa nguồn = khóa truy vấn hiện có; một ca chung lặp mọi nguồn (T8 AC-8, T9 AC-7); thêm gate `desk-notifications`, `import-batch`, `exam-check` |
| P2-07 | Đúng: không có chủ tạo mốc, nhóm không khóa không ghép được | QC-5, P-18: T1 giao mốc commit vào danh sách Redis chỉ khi bật cấu hình đo, giờ lấy tại callback; ghép theo `accountId` seed/khóa/thứ tự ghi tuần tự; T1 AC-10 |
| P2-08 | Đúng: cổng health là 18361, `up.sh` chỉ sinh biến lần đầu, bản nền thiếu web admin/seed | QC-5: `perf/realtime/run.sh` dùng stack/seed/harness của SHA cuối cho cả hai SHA, `down -v` mỗi ca; health ở 18361; `up.sh` bổ sung dòng thiếu |
| P2-09 | Đúng: `appearance/api.ts:66` dựng `createApiClient` trực tiếp; cùng chủ cùng HMAC | QC-3: `sessionEpoch` tăng mỗi lần nạp phiên; hub chờ epoch mới; appearance qua factory; ca chung A → B → A |
| P2-10 | Đúng: sink chỉ chứng minh bàn giao | QC-1: `assertRecipients` khung thật mỗi chủ đề ở T5 AC-6, T6 AC-5, T7 AC-6; thêm ca tệp NOTE, lô trùng xen mới; sink giữ cho ca đỏ, rollback, 0 dòng. `resync` đã có ở T4 AC-2 (đồng bộ một lượt), không thêm replay |
| P2-11 | Đúng: các ca nêu xanh sẵn hoặc thiếu tiền đề; `TokenAuthenticator.kt:31-39` trả `null` | QC-4: mỗi `red:` ghi cũ → mới; `SlotLimitIT` → `SlotStoreIT` gọi thẳng Lua; T3 assert `kind`; T10 assert `IOException`; T9 hai lượt độc lập |
| P2-12 | Đúng: route trình duyệt không chặn được publish | P-17: `/api/v1/test/realtime/drop` trên khung test API có sẵn (profile `e2e`); T8 AC-7 thêm khóa treo, nhả khóa, hết màn nghe, hai origin xóa dữ liệu A, ca #8/#17/#21; T9 AC-6 dùng `drop` và `TestClockController` |
| P2-13 | Đúng: `scenePhase` toàn app ở `AppRouter.swift:411`; `authenticatedClient` không `bound(to:)` | T11 nhận một dòng trong `AppRouter.swift`; luồng dùng client `bound(to:)`; `PrincipalMiddleware` trên mọi client xác thực; thiếu chủ không gửi read-all; B2.1 thêm dòng |
| P2-14 | Đúng | T10 AC-2/3/7, T11 AC-2/3/5/7: 401 lúc mở một lần refresh, mất tín hiệu qua lưới, chỉ `ping` qua 120/300 giây, #13 đặt hết hạn, #25 lỗi mạng, read-all cũ giữ tin mới chưa đọc |
| P2-15 | Đúng: `WA src/features/exams` gồm 183 tệp; test session Android có sẵn; ca desk cần biến môi trường | Dòng hoãn web/app thành lệnh cụ thể; exams/bulk-import chỉ tệp liên quan; T4 bỏ `preferences/ctx/redirect`; thêm `TokenRefreshTest`, `OfflineStartTest`, `Thi360MessagingServiceTest`; ghi lớp mới; desk e2e ca thường; QA không chạy lại bước đỏ |
| P2-16 | Đúng | B3, A3: `.env.example` chỉ tên và chỉ dẫn; mọi tiến trình API và worker cùng giá trị; `up.sh` bổ sung không in; `PrincipalKeyConfigTest` bắt đầu ra; QA quét chỉ in tên tệp, thử trước với dữ liệu giả |
| P2-17 | Đúng: `t("denied")` ở `shared.tsx:343`; web-kit không có `@types/react` | QA quét định nghĩa/import/lời gọi, Tester thử đỏ; T4 thêm devDependency `@types/react` theo `packages/ui` |
| P2-18 | Đúng | P-12: hash hạn theo `TIME` của Redis, dọn member hết hạn trong script cấp, ba khóa cùng hạn sống; `ready` chỉ khi còn member; `evicted` chỉ khi ghi được; T1 AC-7 |
| P2-19 | Đúng | B2.1 thêm `EssayGradingService`, `RegradeCaseService`, test Android chuông/hợp đồng/push, `AppRouter.swift`; phân biệt ghi và chạy lại |
| P2-20 | Đúng | C3: mở khi đủ deps và còn chỗ, thứ tự ưu tiên; mô tả trễ D trực tiếp/gián tiếp; T9 hard dep T2 (không đổi wave, đường găng giữ 47); T12 AC-1 dùng hạn 10 giây của đặc tả, 1 giây thành số quan sát |

### Xử lý review vòng 3 (v4)

Ba quy tắc chung được mở rộng thay cho ngoại lệ từng task: QC-1 gắn điều kiện nhận với **thay đổi** (`ResourceRef` do điểm phát chọn) và khử trùng một bàn giao mỗi giao dịch; QC-2 lấy **một lần gọi GET** làm đơn vị, ghi nhận tại lời gọi, bao cả đường state cục bộ và mọi nhánh 401 cục bộ; QC-5 **nới** sang ghép mẫu theo thao tác (mốc commit cuối trong khoảng của lời gọi), vẫn đúng ngưỡng và cỡ mẫu của đặc tả AC-23. Thêm quy tắc nợ bù và lượt dự phòng chung ở B1.5.

| Finding | Kiểm trên code | Xử lý |
| --- | --- | --- |
| P3-01 | Đúng: câu T10 AC-3 ngược đặc tả AC-17; `GradingPoller.kt:218-225,332-365` | B1.5 (2) quy tắc nợ bù chung: một GET bắt đầu từ hạn trở đi, GET trước hạn **không** thay; T4, T10 dùng; ca 119/121 trả điểm |
| P3-02 | Đúng: `ReviewViewModel.swift:420-451` không gán `.timeout`, `AnalysisViewModel.swift:639-643` có | B1.5 (3): kết thúc giữ hành vi từng màn; T11 AC-3 bỏ câu "#13 đặt hết hạn" |
| P3-03 | Đúng: `PartPolling.swift` chỉ có `partId`, `GradingPoller.swift` chỉ có lịch; `AttemptEngine.swift`, `ResultViewModel.swift` giữ `attemptId` | T11 nhận hai caller (chỉ truyền khóa, đăng ký/hủy nghe); AC-9 qua caller thật với hai lượt |
| P3-04 | Đúng: `EvidenceService.java:205-251` kiểm người tải và `intent_key`, nháp chưa có phiếu | QC-1 (a): `Audience` mang `ResourceRef` do điểm phát chọn; `TopicKeyAccess` → `ResourceAccess` theo loại tài nguyên; nháp `Owner(người tải)`, đã gắn `Owner(chủ, ticket)`; không OR theo nghĩa khóa; T6 AC-5 ca trùng chuỗi |
| P3-05 | Đúng: `detail.tsx:246-265` một query ba GET, `/history` 404 bị bắt trong `queryFn` | QC-2 (a): đơn vị là một GET, `gatedFetch` ghi nhận tại lời gọi trước `catch`; `/history` thuộc cổng sửa; T9 AC-3 qua `queryFn` thật |
| P3-06 | Đúng: `TicketIntake` tạo phiếu và tin trong một giao dịch; `AttemptGradingService` nhiều điểm cùng `attempt` | QC-1 (b): một bàn giao mỗi `(chủ đề, khóa, audience)` mỗi giao dịch; QC-5 nới: ghép theo thao tác, mốc commit cuối trong khoảng lời gọi; mốc ghi Redis qua luồng publish không chặn (P-18) |
| P3-07 | Đúng | QC-4: giá trị cũ phải quan sát được trên mã nền hoặc thân rỗng; mỗi lane high một ca; T1 giữ `EmitCatalogScanTest`, `SlotStoreIT`; T3 ca proxy; T4 ca denial; T11 ca 204 cũ; ca khác thành hồi quy |
| P3-08 | Đúng | T1 AC-4 giữ A bằng chốt, B nhận và lô kế commit trước khi thả; P-2 thêm `resync` khi hàng đợi bỏ tín hiệu, T1 AC-2 đọc khung thật |
| P3-09 | Đúng: `preparing-screen.tsx:164-191`, `attempt-player.tsx:996-1001,1035-1058`, `session/api.ts:31-42` | QC-2 (b)(d): đường state cục bộ dùng `accepts`, nhánh 401 cục bộ dùng `isSessionLoss` + recovery T3; T8 nhận hai tệp, AC-8 thêm ca |
| P3-10 | Đúng: `/me` #33 mỗi 15 giây; `makeAuthenticatedClient` ở `MobileAPIClient.swift:128-134` | QC-3: epoch chỉ tăng khi phiên mới, `/me` tái kiểm chỉ so; ba đường client iOS; T4 AC-7, T9 AC-8, T11 AC-9 |
| P3-11 | Đúng: `LeasedTaskWriter.java:298-328`, sink có nhánh trả sớm | P-16: chỉ nhánh đổi dòng phát, tra hai bước `AttemptItem` → `Attempt`; nhánh khác miễn theo AC-5; T5 AC-2 |
| P3-12 | Đúng: `ExamCheckRetentionJob` chỉ xóa job đã kết thúc; `ExamCheckRetentionIT:35` tự `new` | Khai miễn "job đã kết thúc", không thêm dependency; Impact chạy lại `ExamCheckRetentionIT` |
| P3-13 | Đúng | Lệnh WS/WA chỉ liệt kê tệp liên quan; thêm `AttemptGradingServiceTest`, `EvidenceRetentionIT`, test caller Android/iOS; `api-error.test.ts` mới; B4 cho thêm ca ở các test đã nêu; QA không lấy tệp khác thay tệp lọc hụt |
| P3-14 | Đúng: compose không tên mặc định, project `thi360-perf` | QC-5 (a), T12: lệnh `down -v`/`up.sh` đầy đủ, chạy một mình, giữ `.env.perf`, kiểm seed đầu ca; `hops.spec.ts` thêm kênh dài > 60 giây, cookie/header, read-all 409/204 qua hai chặng |
| P3-15 | Đúng | QA quét gán literal, cho qua tham chiếu; đường dẫn run thật; mã thoát 2 là trượt; Tester thử bốn dữ liệu giả |
| P3-16 | Đúng | B1.5 (1) lượt dự phòng chỉ cho màn đã giãn đang hiện; T8 AC-7 thêm luồng lỗi sau khi tab theo khỏe, tab giữ ẩn, #8 nền 119, xác minh ở tab khác, #17 tin mới chưa đọc; T10/T11 AC-1 thêm `resync`, sai khóa, nhiều lý do, dừng rồi nhận khung, không lỗi trên UI |
| P3-17 | Đúng | P-12: mọi đường rút member xóa field hash; T1 AC-7 so tập field với tập member |
| P3-18 | Đúng | B2.1: hai service thuộc T1 push; tách `MobileNotificationFixturesIT`/`MobilePushDeviceFixturesIT`; `NotificationCenterDelegateTests` chỉ chạy lại; tách nguồn `api-client` với tệp sinh |
| P3-19 | Đúng | P-17: `RT/testsupport/RealtimeTestController.java` như `E2eAudioFaultController`; T1 AC-10 không có trong `OPENAPI` |
| P3-20 | Đúng | D, B5: `StudentForbiddenView` bên học viên; C3 "một số đường tiêu biểu", thêm T1→T2→T9 (44), không đếm QA |

### Xử lý review vòng 4 (v5)

| Finding | Kiểm trên code | Xử lý |
| --- | --- | --- |
| P4-01 | Đúng: GET lấy quyền từ snapshot phiên (`SessionAuthzResolver`, `RequirePermissionAspect`), không chỉ quyền hiện hành | B1.3 `RecipientAccess`: `learnerActive`, `staffHas` = giao snapshot phiên của GET và trạng thái hiện hành, đọc lại lúc ghi; QC-1 (c), (d); T1 deliverable adapter; T1 AC-3 thêm ca cấp mới chưa vào snapshot và rút quyền khi snapshot còn mã |
| P4-02 | Đúng: quét cũ đỏ với `${THI360_PRINCIPAL_KEY}` hợp lệ | QA AC-3: chỉ bốn tệp cấu hình, lệnh `git grep` + lọc tham chiếu, mã thoát rõ; Tester thử dữ liệu giả. Bác một phần: fallback literal khác `principal-dev-only` vẫn báo đỏ |
| P4-03 | Đúng | QC-5 (b): cửa sổ ghép mẫu kết thúc khi việc ghi nguồn xong, đọc trạng thái hoàn tất có sẵn qua API admin; thao tác kế chỉ bắt đầu sau đó; T12 nhịp ĐT 23 |
| P4-04 | Đúng | T12 AC-2: assert riêng từng đợt gộp (5/5 tab ≤ 18 giây, tab chậm 22 giây là trượt), audit chèn sau phản hồi, kiểm `scenarios.json` trước khi chạy; T12 AC-3 kiểm cấu hình hai ca với ĐT 24, đếm đọc từ trước khi mở tab |
| P4-05 | Đúng: web không thấy `sid` | QC-3: phiên mới = sự kiện quan sát được; refresh không phải phiên mới, máy chủ đóng kênh `sid` cũ ở `ping`; T9 dòng phiên, T9 AC-8 thêm ca refresh cùng tài khoản |
| P4-06 | Đúng | T9 nguồn = `{gate, endpoint, resource}`, queryKey chỉ cấp resource; T8 thêm #11 (`Generating` với nội dung cũ), lệnh test `review-ai.test.tsx`, `realtime-sources.test.tsx` |
| P4-07 | Đúng | B4 thêm các tệp test web có ca bắt buộc; T9 Owned paths cho thêm ca ở `__tests__` và `session.test.tsx` |
| P4-08 | Đúng | T3 hoãn chỉ `query-provider.test.tsx`; T9 Impact/AC-1 thêm `operations-queue.test.tsx`, `operations-dashboard.test.tsx`; T7 Impact chạy ca cụ thể `OrderExpiryWorkerIT`, `LateSuccessReviewIT` |
| P4-09 | Đúng | Miễn `next_query_at` chuyển sang T7; T7 AC-1 ca QueryDR chỉ dời `next_query_at` → không phát; AC-3, AC-4 thêm rollback → không bàn giao |
| P4-10 | Đúng | T4 AC-2 đọc cache trước khi gắn kênh khỏe → đúng một GET; T8 AC-2 #35 (`result-polling.test.tsx`, `use-attempt-result-query.test.ts` mới); T10, T11 AC-3 |
| P4-11 | Đúng | T11 #24 dùng `<integration_base_sha của T11 trong gói bằng chứng>`; QA chạy lại cùng SHA |
| P4-12 | Đúng | B2.1: `MobilePushDeviceFixturesIT` không sửa; `FIX-OLD` chỉ so byte fixture, không chạy IT đó |
| P4-13 | Đúng | Ví dụ `Signal` ở T2, T5, T6, T7 dùng `Owner(…, ResourceRef?)`/`Staff(…, ResourceRef?)` đúng B1.3 |
| G-base (người dùng) | B2.1 đối chiếu từng tệp | A1 hai nhóm: chạy ngay D, T1, T3, T4, T6, T7; chờ G-base T13, T5, T2, T8–T12, QA; nhánh tích hợp từ `develop` `49696bdb3`+, merge `develop` một lần ở G-base; T1 tách phần hợp đồng thành T13 (T1 dùng `@Hidden`, cấu hình mặc định trong record, không YAML); trần 5 lane chung hai run; A2, A4, B2.1, B2.2, B3, B4, P-1, C1–C4, Phần E cập nhật; 15 task, 5 wave, tổng 117, đường găng 45; T2 soft dep T13 |

### Xử lý review vòng 5 (v6)

| Finding | Kiểm trên code | Xử lý |
| --- | --- | --- |
| P5-01 | Đúng: `OPENAPI` chép hai JSON và chạy `generate` (`packages/api-client/package.json` ghi `src/schema.d.ts`) | Lệnh mới `OPENAPI-CHECK` chỉ đọc (`cmp` bản xuất `backend/target` với bản đã commit); T1 AC-9, Impact, Test plan chỉ dùng lệnh này; A1: nhóm sớm không chạy lệnh ghi tệp sinh, Reviewer so `git diff --name-only <integration_base_sha>...<head_sha>` với B2.1 và ba tệp sinh; phép so "chưa có operation" chỉ là bằng chứng giai đoạn của T1 |
| P5-02 | Đúng: `grep -c -v` in 0 thì exit 1; `principal-key: abc=` lọt | QA AC-3: một lệnh `awk` tách ở dấu phân cách đầu tiên, xét toàn vế phải, mặc định dev chỉ trong khối `on-profile` dev/test hoặc `application-test.yml`, tên trống chỉ ở `.env.example`; in số, exit 0/1/2; quét log bọc trong `if`; bộ giả kiểm cả số lẫn mã thoát |
| P5-03 | Đúng | QA lấy hợp D, T1–T13; bằng chứng giai đoạn theo SHA của task; SHA cuối chạy `MobileOpenApiExportIT#exportsFilteredMobileOpenApiJsonToTarget`, `FIX-CERT RealtimeContractFixturesIT,MobileNotificationFixturesIT`, `GEN-CLEAN`, `FIX-OLD <gbase_merge_sha>`; `FIX-OLD [B]` trượt khi `B` = HEAD; T2 AC-6 assert header/tham số/409 trên spec đầy đủ và đầu ra lọc |
| P5-04 | Đúng: `filterForMobile` chạy trước `hasSize` | T13 đỏ lọc đúng method, assert `operationId` trên `fullSpec` trước lọc (thiếu → `streamMyEvents`); allowlist và 70 ở commit xanh; `OPENAPI` chạy lại toàn lớp |
| P5-05 | Đúng: `SessionFilter` và `AuthzSnapshotService` là hai đường đọc | B1.3 thêm `staffChannelEligible` (quyền hiện hành, cho `ping`); QC-1 (d); T1 adapter; T1 AC-6 ca thay hai quyền không giao nhau, `BE-IT ChannelLifecycleIT,RecipientAccessAdapterIT` |
| P5-06 | Đúng: `ImportBatchKeyAccess` và điểm phát lô chỉ có ở T7 | T1 AC-3 kiểm cấp/rút trực tiếp trên adapter, ca gộp chủ đề không khóa; cặp GET lô + khung thật sang T7 AC-3 (`AdminJobSignalsIT`) |
| P5-07 | Đúng: `navigation-session.ts:38-40` biến `!ok` thành `claims: null`, hai `proxy.ts` chuyển login | T3: `NavigationSession.unavailable`, hai `proxy.ts` trả 503 cho trang cần phiên, không xóa cookie, không chuyển login; T3 sở hữu `proxy.ts`/`proxy.test.ts` hai web (B2.2, B4); AC-7 mới |
| P5-08 | Đúng | B4 cho T3 thêm ca `admin-desk.test.ts`; T3 AC-6 giữ kín nội dung lỗi; `AttemptGradingServiceTest` chỉ là hồi quy chấm thuần (B4), một bàn giao/rollback chuyển vào T5 AC-1 `AttemptSignalsIT` |
| P5-09 | Đúng | T6 AC-3 rollback/0 dòng không khung; T4 AC-4, T8 AC-1, T10 AC-3, T11 AC-3: đăng xuất/401 thật rồi quá backoff không mở/GET, trước hạn không GET, #6/#7 giữ mốc đầu 0,5 giây; T10/T11 AC-3 chạy thêm test hub |
| P5-10 | Đúng: `submission.ts` lệch marker → `revoke`, `cookieStore` tùy chọn | T8 deliverable QC-2 hỗ trợ: bỏ phản hồi cũ, xác minh `/me` sẵn có; AC-9 mới `workspace.test.tsx`, `submission.test.ts`; giữ chốt replay |
| P5-11 | Đúng | B2.1: nguồn T3 chuyển xuống dòng "không chồng"; thêm dòng fixture 409 mới và bốn IT hồi quy T5 chỉ chạy; B2.2 thêm `TraceIdFilter`; T6 `Staff({SUPPORT.VIEW}, null)`; T5 Impact ghi chỉ chạy |
| P5-12 | Đúng: `filters.test.ts` kiểm ngày | T9 Impact/AC-1 liệt kê test consumer, bỏ `filters.test.ts`; T10 ảnh lọc `analysis_commentary_r2_states_*`, ghi đúng phạm vi |

### Xử lý review vòng 6 (v7)

| Finding | Kiểm trên code | Xử lý |
| --- | --- | --- |
| P6-01 | Đúng: `WA/proxy.test.ts:224-238` đòi 307 `/login` khi refresh `ECONNREFUSED`; `session-refresh.test.ts` `toEqual` cả object | A6.3 thêm quy tắc chung: chỉ đổi kỳ vọng mâu thuẫn AC của đặc tả, có dòng B4, không sửa mã sản phẩm để chiều test cũ; B4 cho đổi ca 307 → 503 không `location` (giữ không xóa cookie, thêm phục hồi) và thêm `kind` vào object kỳ vọng `session-refresh.test.ts` |
| P6-02 | Đúng: `rc=$?` đứng trần thoát sớm dưới `set -e`; `git grep` không thấy tệp chưa theo dõi | A5 `SCAN-NONE`: subshell, mã bắt trong `if`/`else`, 0/1/2, chạy trên SHA đã commit; dòng kiểm một lần dưới `set -e`; D, T4, QA dùng chung; QA thử đỏ bằng commit tạm |
| P6-03 | Đúng: `actions.test.ts` chỉ kiểm server action | T9 B4, Owned paths, Impact, AC-5: `appearance.test.tsx -t "appearance api client"` |
| P6-04 | Đúng | T9 AC-1 thêm `operation-entries.test.tsx` (#34 giữ 15 giây, không hub), ca `ProfileSupportEntry`/`TicketReturn` ở `desk-scope.test.tsx`; nhật ký liệt kê test consumer, bỏ `event-search.test.tsx`, giữ `search-rows.test.tsx`; B4, Owned paths cập nhật |
| P6-05 | Đúng: chú thích `# on-profile: dev` và khóa có nháy lọt; log dạng `:` lọt | QA `awk`: bỏ dòng chú thích, `on-profile` neo đầu dòng, chuẩn hóa nháy quanh tên khóa; quét log nhận `:` và `=`, phân biệt tham chiếu `${…}`; thêm ba đối chứng giả; B3, A6.9 ghi rõ |
| P6-06 | Đúng | T8 AC-1: #6 → #5 (`attempt-player`) |
| P6-07 | Đúng: `order.status` là chủ đề học viên | T1 AC-6 bỏ `order.status`, dùng `ops.queues` nguồn đơn với `staffHas`/`staffChannelEligible`; dương ở T7 AC-3 |

### Xử lý review vòng 7 (v7.1)

Vòng 7: 0 blocking, 1 should fix, 1 minor; sửa tại chỗ, không có vòng review tiếp. G2 đóng bởi review; người dùng đã duyệt trước việc cook nhóm sớm.

| Finding | Kiểm trên code | Xử lý |
| --- | --- | --- |
| P7-01 | Đúng: mẫu khớp tên biến bên trong `${THI360_PRINCIPAL_KEY:}`; giá trị bắt đầu bằng `$` lọt | QA AC-3 và A6.9: bỏ trọn tham chiếu `${…}` rồi xét phép gán còn lại với `:` và `=`; giữ kiểm `principal-dev-only` trên dòng gốc; thêm ba đối chứng (0, 0, 1). Đã thử trên dữ liệu giả trong thư mục tạm: log sạch, hai tham chiếu, `=${…}`, vế phải trống → 0/exit 0; `$fake-…`, `: fake`, JSON, `=0abc`, dev-only → trượt; thiếu thư mục → exit 2 |
| P7-02 | Đúng | T9 Impact và lệnh AC-1 bỏ `question-entry.test.tsx`; AC-1 ghi ca `trace-edges.test.tsx` gắn `Trace` với id hợp lệ |
