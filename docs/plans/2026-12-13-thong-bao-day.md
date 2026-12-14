# Plan: Thông báo đẩy trên app và admin gửi thông báo

> Trạng thái: nháp · Phiên bản: 13 · Đặc tả: `docs/specs/2026-12-13-thong-bao-day.md` bản 7 (bản 3 duyệt G1 2026-12-13; bản 4–7 chỉ thêm D-12 "không làm Web Push", D-13 "chuông poll 60 giây", D-14 "SSE tách sang UNI-3292"; AC-1…AC-49 không đổi). SSE không thuộc plan này.
> Theo dõi: issue cha `UNI-3290`. Sub-issue cho từng task mở sau G2. Chưa có G3 thì không mở lane, không viết mã.
>
> **Cách đọc mã:** ở Phần A–C, `R-n`, `AC-n`, `D-n` là của đặc tả. Trong Phần D, `AC-n` là tiêu chí của task; tiêu chí của đặc tả viết `ĐT n`. `P-n` là quyết định kỹ thuật ở B6. `P1-nn` … `P12-nn` là mã finding review; bảng review vòng cũ là lịch sử, hướng dẫn hiện hành nằm ở Phần A–D.
>
> **Ký hiệu đường dẫn:** `B/` = `backend/src/main/java/vn/unicom/thi360/`, `N/` = `B/notification/` (module mới), `M/` = `backend/src/main/resources/db/migration/`, `R/` = `backend/src/main/resources/`, `TJ/` = `backend/src/test/java/vn/unicom/thi360/`, `WA/` = `apps/web-admin/src/`, `WS/` = `apps/web-student/src/`, `AND/` = `apps/android/app/src/main/java/vn/unicom/thi360/`, `ANDT/` = `apps/android/app/src/test/java/vn/unicom/thi360/`, `ANDR/` = `apps/android/app/src/main/res/`, `IOS/` = `apps/ios/Thi360/`, `IOST/` = `apps/ios/Thi360Tests/`, `DSN/` = `docs/design/thong-bao-day/`, `RUN/` = `D:/.Vietants_Project/.thi360-dev/push/`. Số dòng đo trên `96fdf9c60`.

# Part A: Run setup

## A1. Repository and branches

- Kho `UNIAI-TEAM/thi-360`, nhánh đích PR cuối: `develop`. Nhánh tích hợp `feature/UNI-3290-push` tách từ `origin/develop` lúc G3; SHA gốc ghi ở `RUN/run-manifest.json`.
- Nhánh task `feature/UNI-<sub-issue>-<tên-ngắn>` (hook lấy `Refs` từ tên nhánh, `RULES.md` §2). PR task vào nhánh tích hợp, squash. Cập nhật nhánh đã đẩy chỉ bằng `git merge`, không rebase, không `push --force` (`RULES.md` §7).
- **Migration giữ chỗ** (một `shared.flyway_schema_history`, `R/application.yml:25-43`): T1 `M/attempt/V202612140100__student_notification_announcement.sql`, T1 `M/notification/V202612140110__notification_module.sql`, T2 `M/identity/V202612140120__push_device.sql`. Lúc G3 Orchestrator kiểm ba số lớn hơn mọi migration trên `develop`; nếu không, đổi cả ba, giữ thứ tự, ghi `RUN/common.md`. Không task nào khác thêm migration.
- **Hàng merge** chỉ áp cho task đổi API (T1, T2, T5): trước khi merge, merge đầu nhánh tích hợp vào nhánh task, chạy `OPENAPI`, commit tệp sinh của mình, chạy `GEN-CLEAN`, Reviewer xem delta (T1, T2 thêm `FIX-CERT`, `FIX-OLD`). **T1 merge trước T2** (hai task cùng sửa `MobileOpenApiExportIT`, `index.json`); số path 68 của T1 là bằng chứng trung gian, sau T2 là 69 và QA chỉ kiểm 69. T5 chỉ commit đầu ra web; `contracts/mobile/openapi-mobile.json` sau `OPENAPI` phải không đổi (`git diff --exit-code`), khác thì dừng và báo. Task khác không commit tệp sinh; QA chỉ chạy lại để so.
- Orchestrator tích hợp phần chỉ-thêm-khối (`R/application.yml`, `messages*.properties`) và ghi SHA sau mỗi merge vào `RUN/integration-log.md`.

## A2. Gates

| Gate | Condition | State |
| --- | --- | --- |
| G1 | Đặc tả được người dùng duyệt | đạt 2026-12-13 (bản 3; bản 7 chỉ ghi D-12…D-14) |
| G2 | Người dùng duyệt plan này; `plan-lint --strict` exit 0; vòng review đóng; Q-1…Q-10 (cuối Part E) | Q-1…Q-10 đã duyệt 2026-12-13 theo mặc định (`RUN/decisions-q.md`); chờ duyệt plan |
| G3 | Người dùng cho lệnh bắt đầu; roster xác nhận; SHA gốc và ba số migration đã kiểm; `RUN/project-profile.md` đã tạo; người dùng nói rõ quyền merge (A3) | chờ |
| G-design | Người dùng duyệt bộ thiết kế trên đúng SHA đầu PR của task D (trước khi D merge); câu duyệt ghi `RUN/decisions.md` | chờ |

Không task nào mở trước G3. Task UI (T7, T8, T9, T10) chờ D merge **và** G-design. T4, T5 không chờ thiết kế.

## A3. What the run may do

`RUN/project-profile.md` do Orchestrator tạo trước G3, người dùng xác nhận ở G3. Quyền dưới đây chỉ có hiệu lực khi G3 ghi nhận:

- Lane: commit, đẩy nhánh task, mở PR vào nhánh tích hợp, bình luận `[agent]`, đặt sub-issue `in_progress` khi bắt đầu và `in_review` khi mở PR (`RULES.md` §2). Không đặt `done`.
- Orchestrator merge PR task vào nhánh tích hợp **chỉ khi người dùng cho phép rõ ở G3**; điều kiện: trên SHA đầu PR mọi lệnh Test plan và Impact xanh (trừ dòng hoãn A6.8), `verify-evidence.mjs` exit 0, Reviewer clear. Không được phép thì gửi PR để người dùng merge.
- Không CI đầy đủ trong lane hay nhánh tích hợp. PR cuối vào `develop`: Orchestrator mở; CI đầy đủ do người dùng bấm; merge cuối và deploy demo cần ủy quyền riêng của người dùng.
- Khoá APNs `.p8`, service account FCM, `google-services.json`: không lane nào đọc, chép, in, commit. Test dùng khoá giả tự sinh. Lộ khoá thì dừng, báo người dùng thu hồi và thay khoá; không viết lại lịch sử nhánh đã đẩy.
- Không phát hành app 1.0.1; `ARCHITECTURE.md`, `DESIGN.md` chỉ đề xuất trong PR cuối (`RULES.md` §7). Ngoài danh sách này phải hỏi.

## A4. Tracking

- Mỗi task một sub-issue của `UNI-3290`, tạo sau G2; mỗi lần dừng có bình luận `[agent]`.
- Gói bằng chứng `RUN/evidence/<task>-evidence.json`, log `RUN/logs/<task>/`, báo cáo `RUN/reports/<task>-report.md`. `PROGRESS.md`, `TASK.md` chỉ Orchestrator sửa ở cổng wave.

## A5. Environment

Node ≥ 22, pnpm 10, JDK 21, Docker (Testcontainers qua `TJ/AbstractIntegrationTest.java`). Cài: `pnpm install --frozen-lockfile`. Backend chạy trên máy POSIX (`cty` qua Git Bash hoặc máy Devin theo `RUN/common.md`; không IT ở bro). Tên lệnh dùng trong Phần D:

| Tên | Lệnh đầy đủ |
| --- | --- |
| `BE-COMPILE` | `cd backend && ./mvnw -o -q test-compile` |
| `BE-UT <X>` | `cd backend && rm -rf target/surefire-reports && ./mvnw -o -q test -Dtest=<X>`; đạt khi `target/surefire-reports/TEST-*.xml` có **từng** lớp `<X>` với `tests > 0`, `skipped = 0` |
| `BE-IT <X>` | `cd backend && rm -rf target/failsafe-reports && ./mvnw -o -q verify -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=<X>`; đạt khi `target/failsafe-reports/TEST-*.xml` có từng lớp `<X>` với `tests > 0`, `skipped = 0` |
| `BE-PERF <X>` | như `BE-IT <X>` thêm `-Dgroups=perf` |
| `BE-MOD` | `BE-UT ModularityTest` |
| `OPENAPI` | `BE-IT OpenApiExportIT,MobileOpenApiExportIT`; chép `backend/target/openapi.json` → `packages/api-client/openapi.json`, `backend/target/openapi-mobile.json` → `contracts/mobile/openapi-mobile.json`; `pnpm --filter @thi360/api-client generate` |
| `FIX-CERT <IT…>` | `BE-IT <IT…>,MobileOpenApiExportIT`, rồi `BE-UT MobileFixtureInventoryTest,MobileContractCompatTest` (chứng nhận ngữ nghĩa hiện có: so cấu trúc và mọi giá trị tĩnh, bỏ giá trị trường động; inventory hai chiều fixture ↔ `index.json`) |
| `GEN-CLEAN` | sau khi commit tệp sinh: chạy lại `OPENAPI`, rồi `git diff --exit-code -- packages/api-client contracts/mobile/openapi-mobile.json && test -z "$(git status --porcelain -- packages/api-client contracts/mobile)"` (đầu ra `OPENAPI` tất định; fixture không do máy sinh, xem B3) |
| `FIX-OLD` | `B` = SHA nhánh tích hợp đã merge vào nhánh task **lần cuối** (với T2 là SHA đã có T1, theo hàng merge A1): `git diff --exit-code $B HEAD -- $(git ls-tree -r --name-only $B contracts/mobile/api \| grep -v '/index.json$')` (mọi fixture có ở `B`, gồm fixture của task trước, giữ nguyên byte; `index.json` được phép thêm mục). Tester thử trên một commit tạm ở nhánh nháp riêng (không push, xoá sau; nhánh task không bị sửa): sửa một UUID động trong một fixture cũ, commit, chạy lệnh → đỏ dù `FIX-CERT` xanh. QA chạy lệnh hai lần trên HEAD cuối: `B` = mốc của T1 và `B` = mốc của T2 (hai SHA lấy từ `RUN/integration-log.md`) |
| `WA <path…>` | `TZ=America/New_York pnpm --filter @thi360/web-admin exec vitest run <path…>` (múi giờ khác Việt Nam có chủ ý; test dùng đồng hồ giả, không phụ thuộc ngày chạy) |
| `WS <path…>` | `pnpm --filter @thi360/web-student exec vitest run <path…>` |
| `TYPES <pkg>` | `pnpm --filter <pkg> typecheck && pnpm --filter <pkg> lint` |
| `WEB-SHOT <app> <seed> <case…>` | dev DB lane áp `RUN/seed/<seed>.sql` (dữ liệu test, không thêm API sản phẩm); `pnpm --filter <app> dev` trỏ backend lane; chụp từng case (route + thao tác + tài khoản ghi trong seed) bằng trình duyệt Orca ở {sáng, tối} × {vi, en} × {390, 1280}; lưu `RUN/evidence/<task>/shots/<case>-<state>-<theme>-<lang>-<width>.png`; trạng thái rỗng dùng tài khoản seed không có dữ liệu; trạng thái tải/lỗi bằng chặn request API trong trình duyệt (treo hoặc trả 500); kiểm nhãn trộn ngôn ngữ |
| `AND-UT <X>` | `cd apps/android && env -u THI360_GOOGLE_SERVICES_JSON ./gradlew :app:generateMobileOpenApiClient :app:testDevDebugUnitTest --tests '<X>'` |
| `AND-SHOT-REC <X>` | `cd apps/android && env -u THI360_GOOGLE_SERVICES_JSON ./gradlew :app:testDevDebugUnitTest --tests '<X>' -Proborazzi.test.record=true`, rồi cùng `<X>` với `-Proborazzi.test.verify=true`. `<X>` chỉ được là lớp ảnh mới hoặc method được B4 cho ghi lại; báo cáo lane có ảnh trước/sau của mọi tệp ảnh đổi, Reviewer đối chiếu `DSN/` |
| `AND-SHOT-VERIFY <X>` | `cd apps/android && env -u THI360_GOOGLE_SERVICES_JSON ./gradlew :app:testDevDebugUnitTest --tests '<X>' -Proborazzi.test.verify=true` (không record) |
| `AND-ENV` | Tiền điều kiện chung của **mọi** lệnh Android (lane và QA): `! grep -q '^thi360.googleServicesJson' ~/.gradle/gradle.properties` (chỉ kiểm có khoá, không in giá trị) và lệnh Gradle chạy dưới `env -u THI360_GOOGLE_SERVICES_JSON`; chỉ lượt 4 của `AND-BUILD` cấp `$T/gia.json`. Gradle không bao giờ đọc tệp Firebase thật của máy |
| `AND-BUILD` | `set -o pipefail; cd apps/android` trước tiên; mọi lệnh dưới đây dừng ngay khi lỗi (`|| exit 1`) trước khi chép gì. Tiền điều kiện: `AND-ENV`. Đầu vào trong một thư mục tạm, đường dẫn tuyệt đối: `T=$(mktemp -d)`; `printf '{' > "$T/hong.json"`; `printf '%s' '{"project_info":{"project_number":"000000000000","project_id":"thi360-gia"},"client":[{"client_info":{"mobilesdk_app_id":"1:000000000000:android:0000000000000000","android_client_info":{"package_name":"vn.unicom.thi360"}},"api_key":[{"current_key":"gia-khong-phai-khoa"}]}]}' > "$T/gia.json"` (một client vì hai flavor cùng `applicationId`, `app/build.gradle.kts:49`; giá trị giả, không lấy từ máy). Bốn lượt, mỗi lượt một lệnh: `<env> ./gradlew <P> :app:assembleDevDebug :app:assembleDemoDebug :app:processDevDebugMainManifest :app:testDevDebugUnitTest --tests 'vn.unicom.thi360.core.push.Firebase*' --rerun 2>&1 \| tee "$T/pass<n>.log"` với (1) `env -u THI360_GOOGLE_SERVICES_JSON`, không `-P`; (2) như (1), `-Pthi360.googleServicesJson=$T/khong-co.json` (trước lượt: `test ! -e "$T/khong-co.json"`); (3) như (1), `-Pthi360.googleServicesJson=$T/hong.json` (trước lượt: `test -s "$T/hong.json"`); (4) `THI360_GOOGLE_SERVICES_JSON=$T/gia.json`, không `-P`. Gradle mỗi lượt phải thoát 0 (nhờ `pipefail`), XML `Firebase*` mới tạo, hai APK mới; log phải có đúng một dòng `thi360.push: disabled (missing-config)`, `(missing-file)`, `(parse-error)` và `thi360.push: enabled` theo thứ tự lượt; lượt 4 `FirebaseConfigTest` assert đúng `project_id`, `mobilesdk_app_id`, `current_key` giả. Sau mỗi lượt chép APK sang `RUN/evidence/T9/apk-pass<n>/`, report test và log sang `RUN/logs/T9/build-pass<n>/` |
| `IOS-UT <Lớp[/method]…>` | trên `devin-mac-ci`, checkout `<sha>` (đường dẫn ở `RUN/common.md`): `cd apps/ios && xcodegen generate && xcodebuild test -project Thi360.xcodeproj -scheme Thi360Dev -configuration DevDebug -destination '<simulator ở RUN/common.md>' -resultBundlePath <RUN/logs/<task>/<sha8>-<n>.xcresult> -only-testing:Thi360Tests/<Lớp[/method]>…`; đạt khi `xcrun xcresulttool` liệt kê từng lớp/method với số ca > 0, 0 lỗi. Không dùng selector `.github/scripts/ios-test-scope.mjs` trong lane (Q-9) |
| `IOS-BUILD4` | trên `devin-mac-ci`, checkout `<sha>` (đường dẫn ở `RUN/common.md`): `cd apps/ios && xcodegen generate`; với (`Thi360Dev`,`DevDebug`), (`Thi360Dev`,`DevRelease`), (`Thi360Demo`,`DemoDebug`), (`Thi360Demo`,`DemoRelease`): `xcodebuild build -project Thi360.xcodeproj -scheme <s> -configuration <c> -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO` và `/usr/libexec/PlistBuddy -c 'Print :Thi360APSEnvironment' <app>/Info.plist`; giữ bốn `.app` trong `RUN/evidence/T10/app-<c>/` cho QA quét |
| `SCAN-NONE <regex> <path…>` | `git grep -l -I -E -e "<regex>" -- <path…> > "$T/hits"; rc=$?; case $rc in 1) exit 0;; 0) cat "$T/hits"; exit 1;; *) exit 2;; esac` (chỉ in tên tệp; chỉ quét tệp đã track) |
| `SCAN-PKG <tệp-hoặc-thư-mục…>` | với từng mục: APK → `d=$(mktemp -d); unzip -q "$f" -d "$d" \|\| exit 2`; thư mục `.app` → `test -d "$f" -a -r "$f" \|\| exit 2; d="$f"`. (a) tên cấm: `find "$d" \( -name '*.p8' -o -name 'google-services.json' \) -print > "$T/names" \|\| exit 2; [ -s "$T/names" ] && { cat "$T/names"; exit 1; }`; (b) nội dung: `grep -r -l -a -E -e "$PEM" "$d" > "$T/hits"; rc=$?; case $rc in 0) cat "$T/hits"; exit 1;; 1) ;; *) exit 2;; esac`. Hết các mục thì `exit 0`. Mã thoát: 0 sạch, 1 thấy (chỉ in tên tệp), 2 lỗi đọc/giải nén/duyệt cây |

- **Mẫu khoá riêng** cho quét (mọi lệnh quét đặt `T=$(mktemp -d)` trước): `PEM='-{5}BEGIN [A-Z ]*PRIVATE KEY-{5}'` (chuỗi mẫu không tự khớp vì có `{5}`; luôn truyền sau `-e`). Kiểm tên tệp cấm đã track: `( git ls-files -- '*.p8' '*google-services.json' > "$T/tracked" \|\| exit 2; if [ -s "$T/tracked" ]; then cat "$T/tracked"; exit 1; fi; exit 0 )`. Trước lần quét đầu, Tester thử trong một repo git tạm (`git init`, commit tệp mẫu) và trên gói giả: sạch → 0; mốc PEM giả đã commit → 1 (`SCAN-NONE`); tệp tên `google-services.json` không chứa PEM → 1 (`SCAN-PKG` và lệnh `git ls-files`); APK giả có `assets/google-services.json` → 1 (`SCAN-PKG`); APK cắt cụt → 2; thư mục con không đọc được → 2. Không dùng khoá thật, không in nội dung.
- **Khoá kiểm thử:** mọi lệnh chạy lớp kế thừa `AbstractIntegrationTest` (mọi `BE-IT`, `BE-PERF`, `OPENAPI`, `FIX-*`, và các `BE-UT` của `PermissionCatalogSyncTest`, `OutboxRelayTests`, `EndpointPermissionCoverageTest`) giữ khoá `D:/.Vietants_Project/cong-thi-360/.tmp-uniai/locks/it` (`mkdir` được mới chạy, `trap 'rmdir "$LOCK"' EXIT`). vitest giữ `.../locks/vitest-1` hoặc `vitest-2`. `BE-UT` thuần (không Testcontainers) không cần khoá.
- **Chỉ vùng ảnh hưởng:** chạy đúng lệnh ở Test plan và Impact; không chạy toàn bộ backend, toàn kho web, toàn target Android/iOS. Biên nhận có tên từng lớp/tệp, số ca > 0, skipped = 0, report mới tạo trong lần chạy; report được chép sang `RUN/logs/<task>/` trước lần chạy kế (các lệnh A5 xoá report cũ).
- Tối đa 5 lane cùng lúc, mỗi wave ≤ 5 task. `local`: D, web; backend `cty`/Devin; Android `cty`; iOS `devin-mac-ci`.

## A6. Acceptance common to every task

1. Mỗi `AC-n` của task có kiểm thử ở Test plan chạy trên `tested_sha`; `verify-evidence.mjs` exit 0.
2. **Đỏ trước (P-15).** Mỗi task high có ít nhất một ca đỏ trước, ghi ở Test plan dạng `red: <Lớp#method>`; làm trong **chính lane**, không PR riêng, không merge bản rỗng:
   - Commit đầu của lane ("commit đỏ"): migration, kiểu, chữ ký SPI/API, thân rỗng hoặc hành vi cũ giữ nguyên (không cố ý viết sai), chỉnh kiểu tối thiểu để consumer biên dịch được, và các test mới. Reviewer xem commit này chỉ gồm những thứ đó.
   - Ca `red:` tự dựng tiền đề bằng SQL/fixture (không dựa vào hàm còn rỗng khác), gọi hành vi một lần đồng bộ (ví dụ `runOnce()` của worker), assert kết quả nghiệp vụ; không dùng latch/timeout làm điều kiện đỏ. Tester chạy riêng ca đó trên commit đỏ (đỏ ở đúng assert ghi trong Test plan, không phải lỗi biên dịch/NPE/thiếu bảng) và trên đầu lane (xanh); mọi ca khác chỉ phải xanh ở đầu lane.
   - Gói bằng chứng: `base_sha` = SHA commit đỏ (khớp `verify-evidence.mjs`), `integration_base_sha` = SHA nhánh tích hợp lúc mở lane, `red_first_required` = AC của ca `red:`, `failure_summary` = thông điệp assert. iOS chạy ca đỏ bằng `IOS-UT <Lớp/method>` trên ref tạm `red/<task>` (không cần selector).
3. Kiểm thử đang có chỉ đổi theo B4; không nới assert, không `@Disabled`, không bỏ ca.
4. Code theo `worker-principles.md`; không mã chết; **dùng lại trước** (B5); không thêm thư viện ngoài B5.
5. Màn web: đúng thiết kế đã duyệt ở `DSN/`; đủ trạng thái rỗng/tải/lỗi/không quyền; `vi` và `en`; sáng/tối; 390/1280 px; token `DESIGN.md`, thành phần `packages/ui`; không UUID; ô chọn bản ghi có sẵn là ô tìm; xác nhận bằng `ConfirmDialog`.
6. Endpoint admin mới có `@RequirePermission`, audit trong cùng giao dịch (`RULES.md` §4 "Nhật ký"), có trong OpenAPI; quản trị viên nền tảng vượt mọi cổng quyền, có ca test.
7. Không sửa tay tệp sinh (`packages/api-client/openapi.json`, `packages/api-client/src/schema.d.ts`, `contracts/mobile/openapi-mobile.json`). Fixture mobile theo B3.
8. **Dòng hoãn:** dòng Impact ghi "(hoãn tới cổng wave N)" kèm `[owner: <task>]` không chặn merge của task sinh thay đổi; gói bằng chứng ghi `deferred_impacts: [{check, owner, gate}]`. Orchestrator không đóng cổng wave N khi còn dòng hoãn chưa xanh trên một SHA nhánh tích hợp có cả bên sinh và bên dùng.
9. Màn app: đúng `DSN/`; Android và iOS cùng hành vi; `vi`/`en`; sáng/tối; vùng chạm ≥ 48dp/44pt, có nhãn trợ năng.
10. Token, khoá, đường dẫn tệp bí mật không có trong log, audit, outbox, phản hồi, thông điệp lỗi, fixture. Test chỉ dùng token mốc `test-token-<uuid>`.
11. Task chỉ ghi vào **Owned paths** của mình; B2 là bảng chủ ghi.

# Part B: Conventions for this run

## B1. Foundational contracts decided first

### B1.1 Ranh giới module (P-1)

| Phần | Module, gói | Lý do |
| --- | --- | --- |
| Bảng thông báo học viên, ghi, đọc, API `/me/notifications/**` | `attempt` (`B/attempt/notification`, `B/attempt/api/MeNotificationController.java`) | 4 loại hệ thống vẫn tạo ở `attempt` |
| Đăng ký push (bảng, `/me/push-devices`, vòng đời theo phiên mobile, tài khoản) | `identity` (`B/identity/push/**`, `identity.push_device`) | Phiên, đăng xuất, refresh, khoá, xoá đều ở `identity` |
| Hàng việc push, worker, lần gửi admin, API admin | module mới `notification` (`N/`, schema `notification`) | Đặc tả §7 |
| Kênh APNs, FCM Android | `B/shared/push/**` | Mẫu `B/shared/mail/**` |

Phụ thuộc: `notification` → `attempt.spi`, `identity.spi`, `commerce.spi`, `audit.spi`, `shared`. `attempt` khai báo `attempt.spi.StudentNotificationListener`, `notification` cài (đảo phụ thuộc). Mỗi câu SQL chỉ chạm bảng của module chứa nó; gọi chéo module qua SPI trong cùng giao dịch Spring. `BE-MOD` kiểm phụ thuộc Java; Reviewer kiểm tên schema trong SQL.

### B1.2 Lược đồ (T1 cho `attempt`, `notification`; T2 cho `identity`)

Mọi cột trạng thái, nền tảng, khoá là `NOT NULL` trừ khi ghi `NULL`.

| Bảng | Nội dung | ĐT |
| --- | --- | --- |
| `attempt.student_notification` (T1) | `kind` CHECK thêm `ANNOUNCEMENT`; `attempt_id` thành `NULL`; thêm `announcement_id uuid NULL`; CHECK `(kind = 'ANNOUNCEMENT') = (announcement_id IS NOT NULL)` và `(kind = 'ANNOUNCEMENT') = (attempt_id IS NULL)`; unique `(announcement_id, user_id) WHERE announcement_id IS NOT NULL`. `source_key` giữ unique (`ANNOUNCEMENT:<announcementId>:<userId>`). Nội dung ANNOUNCEMENT trong `payload` `{"title","body","link":{"type","code"}?}` | 30, 40 |
| `notification.push_job` (T1) | `id`, `notification_id`, `user_id`, `announcement_id NULL`, `registration_id`, `registration_version int`, `platform CHECK IN ('IOS','ANDROID')`, `status CHECK IN ('PENDING','ACCEPTED','FAILED')`, `attempts smallint DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5)`, `created_at` (= `now()` của giao dịch ghi chuông), `deadline_at` (= `created_at + 1 giờ`), `next_attempt_at`, `claim_token uuid NULL`, `lease_until NULL`, `final_reason NULL CHECK IN (B1.5)`; CHECK `(claim_token IS NULL) = (lease_until IS NULL)`; CHECK `(status = 'FAILED') = (final_reason IS NOT NULL)`; CHECK `status = 'PENDING' OR claim_token IS NULL`; unique `(notification_id, registration_id, registration_version)`; chỉ mục `(next_attempt_at) WHERE status = 'PENDING'`, `(notification_id)`. Không cột token | 17, 20, 21, 46 |
| `notification.announcement` (T1) | `id`, `title CHECK (char_length BETWEEN 1 AND 80)`, `body CHECK (1..500)`, `link_product_type NULL CHECK IN ('EXAM','BUNDLE')`, `link_product_id NULL`, `link_product_code NULL`, `link_product_name NULL` (CHECK bốn cột cùng NULL hoặc cùng có; mã/tên liên kết là ảnh chụp lúc tạo/sửa), `audience_type CHECK IN ('ALL_STUDENTS','BUYERS','SELECTED')`, `audience_product_type NULL`, `audience_product_id NULL` (CHECK hai cột cùng NULL hoặc cùng có, và có ⇔ `BUYERS`; tên sản phẩm lọc không chụp, chi tiết đọc tên hiện tại qua `findAny`), `timing_mode CHECK IN ('NOW','SCHEDULED')`, `scheduled_at`, `status CHECK IN ('SCHEDULED','SENDING','SENT','CANCELLED','FAILED')`, `version int DEFAULT 0`, `estimated_count int`, `recipient_count int NULL`, `failure_code NULL`, `idempotency_key`, `created_by`, `created_at`, `updated_by NULL`, `updated_at NULL`, `started_at NULL`, `finished_at NULL`, `cancelled_by NULL`, `cancelled_at NULL`; unique `(created_by, idempotency_key)`; chỉ mục `(status, scheduled_at) WHERE status IN ('SCHEDULED','SENDING')`, `(created_at DESC, id DESC)`. `*_product_id` = `exam_id` (EXAM) hoặc `bundle_id` (BUNDLE), không phải `storefront_product.id` | 34, 38, 39, 45 |
| `notification.announcement_selected_user` | `announcement_id` FK `ON DELETE CASCADE`, `user_id`, `position smallint`, PK `(announcement_id, user_id)` | 34, 46 |
| `notification.announcement_recipient` | `announcement_id` FK, `user_id`, `notification_id NULL`, PK `(announcement_id, user_id)`; chỉ mục `(announcement_id) WHERE notification_id IS NULL`, `(notification_id)` | 40, 41, 44, 46 |
| `identity.push_device` (T2) | `id`, `installation_id uuid UNIQUE`, `user_id` FK `identity.user_account`, `session_id text` (sid mobile), `platform CHECK IN ('IOS','ANDROID')`, `token text CHECK (char_length BETWEEN 1 AND 4096)`, `token_digest bytea` (SHA-256 UTF-8, 32 byte), `apns_environment NULL CHECK IN ('development','production')`, CHECK `(platform = 'IOS') = (apns_environment IS NOT NULL)`, `app_locale NULL`, `app_version NULL`, `registration_version int DEFAULT 1`, `client_sequence bigint CHECK (client_sequence >= 1)` (số thứ tự mọi lệnh ghi PUT và DELETE do app cấp theo bản cài, P-9), `active boolean`, `inactive_reason NULL CHECK IN ('UNREGISTERED','LOGOUT','SESSION_ENDED','ACCOUNT_LOCKED','ACCOUNT_DELETED','TOKEN_INVALID','TOKEN_MOVED')`, CHECK `active = (inactive_reason IS NULL)`, `created_at`, `last_seen_at`, `updated_at`; unique `(token_digest) WHERE active`; chỉ mục `(token_digest)` (tìm cả dòng inactive còn lưu digest, P-9); chỉ mục `(user_id) WHERE active`, `(session_id) WHERE active` | 1–5, 9–12 |
| `R/application.yml` `spring.flyway.schemas` | thêm `notification` (T1) | — |

### B1.3 Hợp đồng HTTP

**Học viên — thông báo (T1).** Tham số truy vấn lặp được `supports` (P-2), giá trị biết: `ANNOUNCEMENT`, giá trị lạ bỏ qua; có ở `GET /api/v1/me/notifications`, `GET …/unread-count`, `POST …/read-all`. Thiếu `supports=ANNOUNCEMENT` thì ba endpoint chỉ tính 4 loại hệ thống (ĐT 30).

```text
StudentNotificationView = oneOf, discriminator "kind", mapping tường minh (mẫu B/attempt/domain/AnswerValue.java):
  ESSAY_GRADED|ESSAY_REGRADED|APPEAL_APPROVED|APPEAL_REJECTED → SystemNotificationView
      id, kind, attemptId (bắt buộc), payload, createdAt, readAt?      ← y hệt hình dạng cũ
  ANNOUNCEMENT → AnnouncementNotificationView
      id, kind, title, body, link? {type: EXAM|BUNDLE, code}, createdAt, readAt?   (không attemptId, không payload)
GET /api/v1/me/notifications/{id} → 200 StudentNotificationView | 404 NOT_FOUND (không có hoặc của người khác: cùng status, code, message)
```

`POST /{id}/read` không đổi; đọc ANNOUNCEMENT lần đầu audit với `announcementId`, đọc lại không audit.

**Học viên — thiết bị (T2).** Chỉ phiên học viên kênh `MOBILE` (P-3).

```text
PUT    /api/v1/me/push-devices/{installationId}     body { sequence: int64 ≥ 1, platform: IOS|ANDROID, token: 1..4096 code point,
                                                           apnsEnvironment?: development|production, appVersion?: ≤32, appLocale?: vi|en }
       → 200 { registrationVersion } | 409 PUSH_DEVICE_STALE (sequence nhỏ hơn số đã lưu, hoặc bằng mà thân khác, hoặc dòng của bản cài này đã mất chính token đó cho bản cài khác — `TOKEN_MOVED`, P-9 bất biến token; hoặc PUT có thể đổi trạng thái đã được nhận quá 10 s, đo sau khi giữ khoá chung, P-16; bản phát lại y hệt được miễn)
DELETE /api/v1/me/push-devices/{installationId}?registrationVersion=<int>&sequence=<int64> → 204 mọi yêu cầu hợp lệ đã xác thực, kể cả không khớp
Thứ tự kiểm (cả hai method): 401 không phiên → 403 không phải học viên (admin, platform admin) → 403 PUSH_MOBILE_ONLY (phiên web học viên)
                             → 400 fieldErrors (installationId | platform | token | apnsEnvironment | registrationVersion | sequence; DELETE thiếu `sequence` → 400)
                             → (PUT) 401 SESSION_REVOKED nếu tài khoản không ACTIVE hoặc phiên đã hết khi kiểm dưới khoá (P-9)
Luật: IOS bắt buộc apnsEnvironment; ANDROID gửi kèm → 400 (ĐT 7). `sequence` là số thứ tự **mọi lệnh ghi** (PUT và DELETE) của bản cài: app tăng số (lưu cùng mã bản cài, P-8) trước mỗi lệnh mới; gửi lại vì mất phản hồi dùng lại đúng số và thân cũ. DELETE chỉ có tác dụng khi đúng chủ, bản cài, `registrationVersion` **và** `sequence` lớn hơn số đã lưu (khi đó lưu số này); sai/lặp/cũ vẫn 204, không đổi gì.
```

**Admin — lần gửi (T5).** VIEW = `ANNOUNCEMENT.VIEW`, MODIFY = `ANNOUNCEMENT.MODIFY`.

```text
GET  /api/v1/admin/announcements?status=&page=&size=20          VIEW   → 200 Page<AnnouncementSummary>
GET  /api/v1/admin/announcements/{id}                           VIEW   → 200 AnnouncementDetail | 404
POST /api/v1/admin/announcements   Idempotency-Key              MODIFY → 201 (lần đầu) | 200 (gửi lại cùng khoá + cùng thân) | 400 | 409 IDEMPOTENCY_KEY_REUSED
PUT  /api/v1/admin/announcements/{id}  body Request + version   MODIFY → 200 | 409 ANNOUNCEMENT_ALREADY_STARTED | 409 ANNOUNCEMENT_STALE | 400
POST /api/v1/admin/announcements/{id}/cancel  body {version}    MODIFY → 200 | 409 (như trên)
POST /api/v1/admin/announcements/estimate     body {audience}   MODIFY → 200 {count}
GET  /api/v1/admin/announcements/student-options?q=&limit=20    MODIFY → 200 [{userId, fullName, email}]
GET  /api/v1/admin/announcements/product-options?q=&limit=20    MODIFY → 200 [{type, productId, code, name}]

AnnouncementRequest { title, body, link?: {type, productId}, audience: {type, product?: {type, productId}, userIds?: [uuid]},
                      timing: {mode: NOW|SCHEDULED, scheduledAt?} }
AnnouncementSummary { id, title, audienceType, recipientCount, recipientCountIsEstimate, status, scheduledAt, startedAt?, createdByName }
AnnouncementDetail  = Summary + { body, link?: {type, productId, code, name}, audienceProduct?: {type, productId, code, name},
                      selectedUsers?: [{userId, fullName, email}], timing: {mode, scheduledAt}, notificationsCreated,
                      push: {accepted, pending, failed, recipientsWithoutDevice}, version }
```

PUT/cancel: 409 (trạng thái, rồi phiên bản) kiểm **trước** 400 động. `id`, `userId`, `productId` là khoá máy để sửa, giao diện không hiện. Chuỗi 409 vi/en: "Thông báo đã bắt đầu gửi" / "This announcement has already started sending"; "Thông báo đã thay đổi, tải lại" / "This announcement has changed, reload it".

### B1.4 Gói push trên dây (T3)

- Dữ liệu ẩn: `notificationId`, `kind` (ĐT 18).
- APNs: `apns-push-type: alert`, `apns-topic: vn.unicom.thi360`, `apns-priority: 10`, `apns-collapse-id: <notificationId>`; thân `{"aps":{"alert":{"title","body"},"sound":"default"},"notificationId","kind"}`; host sandbox khi `development`, production khi `production`; không `apns-expiration` (Q-4).
- FCM HTTP v1: `message.token`, `message.notification {title, body}`, `message.data {notificationId, kind}`, `message.android {priority: HIGH, notification {tag: <notificationId>, channel_id: "thi360_notifications"}}`; không `collapse_key`, không `ttl`. SDK FCM (phiên bản khoá trong `apps/android/gradle/libs.versions.toml`) hiện banner nền bằng cặp `(tag, id = 0)`; app hiện foreground bằng đúng cặp `(notificationId, 0)` để hai đường thay thế nhau (T9).
- Kênh Android `thi360_notifications` (T9). Không Web Push (D-12).

### B1.5 Trạng thái và lý do

```text
Announcement: SCHEDULED → SENDING → SENT | SCHEDULED → CANCELLED | SCHEDULED → FAILED | SENDING → FAILED (P-14)
PushJob:      PENDING → ACCEPTED | PENDING → FAILED(final_reason)
final_reason: REGISTRATION_CHANGED | REGISTRATION_INACTIVE | SESSION_ENDED | ACCOUNT_INACTIVE | TOKEN_INVALID
              | CHANNEL_CONFIG | CHANNEL_DISABLED | PAYLOAD_REJECTED | RETRIES_EXHAUSTED | DEADLINE_EXCEEDED
PushOutcome (T3, chỉ khi đã gọi endpoint push): Accepted | Retry(retryAfter?) | TokenInvalid | Failed(CHANNEL_CONFIG|PAYLOAD_REJECTED)
ChannelState (T3, trước khi lấy việc): READY | NOT_CONFIGURED | CONFIG_ERROR | TEMPORARILY_UNAVAILABLE
Delivery (T2): Deliverable(token, platform, apnsEnvironment, locale) | Undeliverable(REGISTRATION_CHANGED|REGISTRATION_INACTIVE|SESSION_ENDED|ACCOUNT_INACTIVE)
```

- **Phân loại** (T3, một bảng chung): 2xx → `Accepted`; tập token hỏng đúng ĐT 12 → `TokenInvalid`; 5xx, 429, timeout, lỗi kết nối → `Retry`; tập cấu hình đúng ĐT 13 (APNs 403 mọi reason, 400 `BadTopic`/`DeviceTokenNotForTopic`/`TopicDisallowed`/`MissingTopic`, 400 `BadCertificate*`; FCM `SENDER_ID_MISMATCH`, 401, 403) → `Failed(CHANNEL_CONFIG)`; mọi 4xx khác (gồm APNs 413, FCM `INVALID_ARGUMENT` không chỉ riêng `message.token`) → `Failed(PAYLOAD_REJECTED)`, không vô hiệu token.
- **Thứ tự `Undeliverable`:** (1) không có dòng hoặc phiên bản khác → `REGISTRATION_CHANGED`; (2) dòng inactive: `ACCOUNT_*` → `ACCOUNT_INACTIVE`, `LOGOUT`/`SESSION_ENDED` → `SESSION_ENDED`, còn lại → `REGISTRATION_INACTIVE`; (3) tài khoản không `ACTIVE` → `ACCOUNT_INACTIVE`; (4) phiên chết (kiểm Redis trong giao dịch gửi; dòng được vô hiệu sau commit, P-13) → `SESSION_ENDED`.
- **Thử lại** (T4): lần thứ k (k = 2…5) không sớm hơn `max(15 s × 4^(k−2), Retry-After)` sau lần trước (15 s, 1 ph, 4 ph, 16 ph); lần kế rơi sau `deadline_at` → `DEADLINE_EXCEEDED` (trừ kênh `NOT_CONFIGURED` → `CHANNEL_DISABLED`, P-13 bước 8); hết 5 lần → `RETRIES_EXHAUSTED`.
- **Lần thử** (ĐT 20, ĐT 46) = một lượt đã ghi bền (`attempts + 1`, chỉ khi `attempts < 5`) ngay trước một yêu cầu tới endpoint push. `Undeliverable`, kênh không `READY` không tăng `attempts` (giữ số cũ, không đặt lại). Tiến trình chết giữa lúc ghi lượt và lúc gửi làm mất một lượt không có yêu cầu; vì vậy số yêu cầu thật ≤ `attempts` ≤ 5.

### B1.6 Cổng SPI mới

```java
// attempt.spi (T1)
interface StudentNotificationListener { void onInserted(List<InsertedNotification> rows); } // gọi trong cùng giao dịch ghi chuông (P-10)
record InsertedNotification(UUID notificationId, UUID userId, UUID announcementId /* null với loại hệ thống */) {}
interface AnnouncementNotificationSink { Map<UUID, UUID> insert(UUID announcementId, AnnouncementContent c, List<UUID> userIds); } // userId → notificationId, gồm dòng đã có
record AnnouncementContent(String title, String body, ProductLink link) {}  record ProductLink(String type, String code) {}
interface NotificationPushContentPort { Map<UUID, PushContent> find(Collection<UUID> notificationIds); }
sealed interface PushContent permits SystemPush /*(userId, kind, examName)*/, AnnouncementPush /*(userId, title, body)*/ {}
// identity.spi (T2)
interface PushDeviceDirectory {
  List<PushTarget> activeTargets(Collection<UUID> userIds);                        // (registrationId, version, userId, platform)
  Map<RegistrationRef, Delivery> resolveForSend(Collection<RegistrationRef> refs);  // B1.5; chỉ đọc (FOR SHARE OF d), không ghi, không khoá user
  void invalidateRejectedToken(RegistrationRef ref);                                // WHERE id AND registration_version AND active
  void invalidateIfSessionEnded(Collection<RegistrationRef> refs);                  // sau commit giao dịch gửi: khoá user, đọc lại, kiểm Redis lại (P-9, P-13)
}
// identity.spi (T5): StudentDirectory { countActiveStudents; activeStudentIdsAfter(after, limit); retainActiveStudents(ids);
//                     searchActiveStudents(q, limit); findStudents(ids) }. Tên người tạo: identity.spi.UserDirectory.findByIds (đã có).
// commerce.spi (T5): ProductAudiencePort { findOnSale(type, id); findAny(type, id); searchOnSale(q, limit); buyerIds(type, id) }
// shared.push (T3)
interface PushChannel { Platform platform(); ChannelState prepare(); CompletableFuture<PushOutcome> send(PushMessage m); }
record PushMessage(String token, String apnsEnvironment, UUID notificationId, String kind, String title, String body) {}
```

"Học viên đang hoạt động" (P-4): realm `APP`, `status = ACTIVE`, `deleted_at IS NULL`, quyền hiệu lực `Access.EXAM`, không vai trò quản trị (vị từ `is_manage` của `AuthzSnapshotService`). "Đã mua" (ĐT 37, D-11): đơn `PAID`/`FULFILLED`; đề X = có `purchase_order_item.exam_id = X` (đề lẻ hoặc trong bộ) mà dòng của item chưa hoàn toàn bộ; bộ Y = dòng `product_type = 'BUNDLE' AND bundle_id = Y` chưa hoàn toàn bộ. "Hoàn toàn bộ" = tổng đơn vị thuộc yêu cầu trả lại `COMPLETED` (cộng dồn) bằng `quantity` (Q-2). Quyền từ lớp học không tính. SQL do `commerce` viết trong `ProductAudienceAdapter` (không gọi `AdminOrderQueryRepository.findExamBuyers` từ `notification`).

## B2. Shared files and conflict zones

| File or area | Owner task | Others may |
| --- | --- | --- |
| `DSN/**` | D | đọc |
| Ba migration A1 | T1 (hai tệp), T2 (một tệp) | đọc |
| `R/application.yml` | T1 (`flyway.schemas`) | T3 (`thi360.push`), T4 (`thi360.push.worker`), T6 (`thi360.announcement`): chỉ thêm khối của mình |
| `backend/src/test/resources/application-test.yml` | T4 (`thi360.push.worker.scheduling-enabled: false`) | T6 (`thi360.announcement.scheduling-enabled: false`): chỉ thêm khối của mình, cuối tệp |
| `.env.example` | T3 | — |
| `R/messages{,_vi,_en}.properties` | T1 (`permission.ANNOUNCEMENT.*`, `permission.object.ANNOUNCEMENT`) | T2 (`push.device.*`), T5 (`announcement.*`): chỉ thêm khoá, cuối tệp |
| `B/identity/spi/{Permission,Permissions,PermissionObject}.java`, `B/identity/application/PermissionCatalogSync.java` | T1 | — |
| `B/attempt/notification/**`, `B/attempt/api/{MeNotificationController,StudentNotificationView,SystemNotificationView,AnnouncementNotificationView}.java`, `B/attempt/spi/{StudentNotificationListener,InsertedNotification,AnnouncementNotificationSink,AnnouncementContent,ProductLink,NotificationPushContentPort,PushContent}.java` | T1 | đọc |
| `TJ/mobilecontract/MobileFixtureInventoryTest.java`, `TJ/MobileOpenApiExportIT.java`, `contracts/mobile/api/index.json` | T1 | T2 thêm phần thiết bị sau khi T1 merge (A1) |
| `contracts/mobile/api/me-notifications-*` / `me-push-devices-*` | T1 / T2 | — |
| `B/identity/push/**`, `B/identity/spi/{PushDeviceDirectory,PushTarget,RegistrationRef,Delivery}.java`, `B/identity/application/{AuthService,UserAdminService,AccountSelfDeletionService}.java`, `B/shared/security/SessionStore.java` (chỉ thêm hàm lô `liveSessions`, P-9) | T2 | đọc |
| `B/identity/spi/{StudentDirectory,StudentOption}.java`, `B/identity/infrastructure/JdbcStudentDirectory.java`, `B/commerce/spi/{ProductAudiencePort,SaleProduct}.java`, `B/commerce/admin/infrastructure/ProductAudienceAdapter.java` | T5 | đọc |
| `B/shared/push/**` | T3 | đọc |
| `N/package-info.java` | T1 | — |
| `N/push/**` | T4 | đọc |
| `N/announcement/**` trừ `dispatch/` | T5 | T6 thêm phương thức chuyển trạng thái vào `N/announcement/domain/Announcement*.java` (T5 đã merge) |
| `N/announcement/dispatch/**` | T6 | — |
| Tệp sinh (`packages/api-client/{openapi.json,src/schema.d.ts}`, `contracts/mobile/openapi-mobile.json`) | `OPENAPI` của T1, T2, T5 | không sửa tay; hàng merge A1 |
| `WA/features/rbac/messages.ts`, `WA/features/rbac/__tests__/**`, `WA/features/announcements/**`, `WA/app/(shell)/announcements/**`, `WA/lib/navigation{,.test}.ts`, khoá `rbac.*ANNOUNCEMENT*`, `announcements.*`, `nav.items.announcements` trong `WA/messages/{vi,en}.json` | T7 | — |
| `WS/features/notifications/**`, khoá `notifications.*` trong `WS/messages/{vi,en}.json` | T8 | — |
| `apps/android/**` | T9 | — |
| `apps/ios/**` | T10 | — |
| `RUN/seed/**` | T7 (`announcements.sql`), T8 (`bell.sql`) | QA đọc |
| `ARCHITECTURE.md`, `DESIGN.md` | QA (đề xuất) | — |

## B3. Migrations, generated code and run-wide rules

- Chỉ migration mới; chưa có production nên không thiết kế chuyển đổi dữ liệu cũ; dòng chuông hiện có thoả CHECK mới.
- Hibernate `ddl-auto: validate`: T1 không tạo entity cho `notification.*` (T4, T5 tạo).
- **Hợp đồng mobile:** `TJ/MobileOpenApiExportIT.java` ghim tập path `MOBILE_OPERATIONS` (`:89` `hasSize(67)`, `:96-103`), allowlist `:841-844` và assert `:146-149`. T1 thêm path `GET /api/v1/me/notifications/{id}` → **68**; T2 thêm path `/api/v1/me/push-devices/{installationId}` (PUT, DELETE) → **69**; cập nhật cả ba chỗ. Kiểm trường cấm (`:214-220`) chuyển sang từng nhánh oneOf (`SystemNotificationView`, `AnnouncementNotificationView`) và kiểm `discriminator.mapping` đủ 5 kind.
- **Fixture mobile:** theo cách đang dùng ở repo: lane viết tệp `contracts/mobile/api/<prefix>-<status>[-<variant>].json` từ phản hồi thật của IT (trường động thay bằng hằng `00000000-0000-4000-8000-00000000000n`, `2026-01-01T00:00:00Z`; 204 là tệp rỗng như `me-notifications-read-204.json`) và thêm mục `index.json` (`file`, `operationId`, `method`, `path`, `status`, `variant`) đúng như OpenAPI. `MobileFixtureCertifier` **không đổi**: IT chứng nhận ngữ nghĩa (cấu trúc và mọi giá trị tĩnh khớp phản hồi thật); `MobileFixtureInventoryTest` kiểm hai chiều tệp ↔ `index.json`. Prefix mới: `me-notifications-get` (T1), `me-push-devices-put`, `me-push-devices-delete` (T2). Không thêm bộ sinh fixture.
- Bí mật: máy chủ đọc đường dẫn từ biến môi trường (B5); thiếu → kênh `NOT_CONFIGURED`, một cảnh báo lúc khởi động, không chặn khởi động.
- Đồng hồ: so giờ hẹn bằng `Clock` máy chủ; giờ Việt Nam chỉ ở giao diện.

## B4. Existing tests: keep and change

| Test | Thay đổi được phép | Task |
| --- | --- | --- |
| `TJ/.../MeNotificationApiIT.java` | Giữ ca cũ (không `supports`); thêm ca `supports=ANNOUNCEMENT` | T1 |
| `TJ/.../StudentNotificationWriterIT.java` | Chữ ký `record` trả kết quả insert; giữ ca chống trùng | T1 |
| `EssayGradedNotificationIT`, `AppealFlowIT`, `StaffRegradeIT`, `EssayContractIT`, `EssayOperationsSchemaIT` | Không đổi assert; chỉ sửa chỗ gọi nếu chữ ký đổi | T1 |
| `TJ/mobilecontract/MobileNotificationFixturesIT.java`, `MobileFixtureInventoryTest.java` | Thêm fixture và prefix; `MobileFixtureCertifier.java` không đổi; fixture cũ không đổi byte | T1, rồi T2 |
| `TJ/MobileOpenApiExportIT.java` | `hasSize(67→68→69)`, allowlist, assert path, kiểm trường cấm theo nhánh (B3) | T1, rồi T2 |
| `TJ/identity/PermissionCatalogSyncTest.java` | Tập quyền ghim của `system_admin` (`:150-176`) và `operations` (`:286-292`) thêm đúng hai mã `ANNOUNCEMENT.*`; giữ ca gỡ rồi đồng bộ không cấp lại | T1 |
| `Wave3PermissionsTests.java` | Thêm ca bit 33, 34 | T1 |
| `WA/features/rbac/__tests__/object-permission-picker.test.tsx`, `permissions-tab-cards.test.tsx` | Thêm ca đối tượng "Thông báo"/"Announcements" và hai tên quyền vi/en | T7 |
| `MobileSessionRevocationIT`, `MobileAuthIT`, `UserAccountAdminIT`, `AccountSelfDeletionIT` | Không đổi; hồi quy. T2 viết helper riêng `TJ/identity/push/PushDeviceTestSupport.java` | T2 |
| `TJ/identity/application/StudentLearningProviderTests.java` (dựng `UserAdminService` `:313`), `TJ/identity/ExpiredTokenLogoutIT.java` (dựng `AuthService` `:119-134`) | Chỉ thêm tham số constructor mới (bean giả của `PushDeviceService`) nếu T2 đổi constructor; không đổi assert | T2 |
| `ANDT/feature/notifications/{NotificationBellTest,NotificationNavigationTest}.kt`, `ANDT/core/session/LogoutWipesAccountDataTest.kt`, `ANDT/shell/InboundLinkRouterTest.kt`, `ANDT/core/storage/BackupRulesTest.kt`, `ANDT/core/network/ContractFixturesTest.kt` | Thêm ca; ca cũ giữ assert | T9 |
| Ảnh dựng danh sách Tài khoản: `AccountAndLockScreenshotTest.account_*`, `ProfileScreenshotTest.account_twopane_profile_*`, `ProfileScreenshotTest.delete_account_ready_warnings_840x720_light`, `ProfileScreenshotTest.delete_account_blocked_840x720_dark` (cùng dùng danh sách trái `AccountScreen.kt:589-706`) | Chỉ các method này được ghi lại bằng `AND-SHOT-REC`, và chỉ khi khác biệt là dòng "Thông báo" theo `DSN/A-AccountNotifications`; mọi ảnh khác của hai lớp không đổi byte | T9 |
| `ANDT/ManifestTest.kt` (`:92-109`, tập quyền khai báo ở manifest nguồn) | Tập đúng bốn quyền INTERNET, ACCESS_NETWORK_STATE, CAMERA, POST_NOTIFICATIONS (vẫn `assertEquals`); giữ kiểm FileProvider | T9 |
| `IOST/Notifications/NotificationBellTests.swift`, `IOST/Base/InboundLinkRouterTests.swift`, `IOST/Base/LogoutWipesAccountDataTests.swift`, `IOST/Session/ContractFixturesTests.swift` (operation `:9-85`, `:179-185`, giải mã `:553-698`) | Thêm ca, 3 operation mới, nhánh 200/204/404 | T10 |
| `IOST/Recovery/EntitlementsTests.swift` (`:22-26`) | Đúng tập `{associated-domains, aps-environment}`; giữ kiểm domains; thêm `aps-environment = $(THI360_APS_ENVIRONMENT)` | T10 |
| `IOST/Account/AccountDeletionRowTests.swift` (`:9-57`, dòng xoá tài khoản ở cuối danh sách) | Không đổi assert; dòng "Thông báo" chèn phía trên nên dòng xoá vẫn cuối | T10 |
| `WS/features/notifications/notification-bell.test.tsx` | Thêm ca ANNOUNCEMENT; ca cũ giữ | T8 |

## B5. Dùng lại, thư viện, biến môi trường

- **Dùng lại:** mẫu `B/shared/mail/{EmailMessageStore,MailWorker,MailSchedulerRegistrar,MailRetrySchedule}.java` (giữ chỗ `SKIP LOCKED` + `claim_token`, bộ lập lịch riêng); `IdempotentCommand`/`IdempotencyService`; `AuditRecorder`; `@RequirePermission` + `PermissionCatalogSync` + `PermissionSetNormalizer`; `SessionStore.existsForUser` (`B/shared/security/SessionStore.java:407`); `CurrentUserProvider.getCurrentSessionId()`, `requireLoginChannel()` (`:23,35`); `identity.spi.UserDirectory.findByIds`; web `Combobox`, `ConfirmDialog`, `Dialog`, `DateTimeField`, `isoToVietnamDateTimeLocal`/`vietnamDateTimeLocalToIso`, `ForbiddenView`, ô tìm debounce của `WA/features/promotions/components/promotion-target-pickers.tsx`; test web giả `fetch` theo mẫu repo (không MSW); dữ liệu commerce trong IT dựng bằng SQL theo `TJ/commerce/admin/AdminOrderDetailIT.java:282-295` và `CommerceTestFixtures`.
- **Thư viện (P-5):** backend không thêm (JDK `HttpClient` + `nimbus-jose-jwt` đã có). Android thêm `firebase-messaging` qua Firebase BoM (khoá theo `apps/android/app/build.gradle.kts:25-27`, `gradle.lockfile`), không plugin google-services (P-6, Q-7). Web, iOS không thêm.
- **Biến máy chủ** (T3, `.env.example` chỉ tên): `THI360_PUSH_APNS_KEY_ID`, `THI360_PUSH_APNS_TEAM_ID`, `THI360_PUSH_APNS_KEY_PATH`, `THI360_PUSH_APNS_TOPIC` (mặc định `vn.unicom.thi360`), `THI360_PUSH_FCM_SERVICE_ACCOUNT_PATH`.
- **Biến build Android** (T9): `THI360_GOOGLE_SERVICES_JSON` hoặc `-Pthi360.googleServicesJson`.

## B6. Quyết định kỹ thuật của plan

| ID | Quyết định | Vì sao |
| --- | --- | --- |
| P-1 | Ranh giới module B1.1; SQL của bảng nào nằm ở module đó | Không vòng phụ thuộc, không SQL xuyên schema |
| P-2 | Client khai báo loại mới bằng tham số `supports` | Client sinh (Kotlin, Swift, TS) truyền tham số dễ (ĐT 30) |
| P-3 | `/me/push-devices` chỉ nhận phiên học viên kênh `MOBILE`; thứ tự kiểm B1.3 (quyền trước, rồi kênh, rồi validate, rồi khoá/phiên) | D-12; đăng ký phải gắn phiên mobile để ĐT 10 kiểm được; platform admin không bị 401 do tra `user_account` APP |
| P-4 | Định nghĩa "học viên đang hoạt động", "đã mua" cuối B1.6; cùng một hàm cho ước tính và chốt tập | ĐT 37 |
| P-5 | Không thêm thư viện backend | `RULES.md` §7 |
| P-6 | Android không dùng plugin google-services: Gradle đọc JSON ngoài repo thành `BuildConfig.FIREBASE_*` và `PUSH_ENABLED`; khởi tạo `FirebaseApp` thủ công một lần; manifest gỡ `com.google.firebase.provider.FirebaseInitProvider` (`tools:node="remove"`); tắt thì không khởi tạo, không lấy token, không PUT, không hỏi quyền | Đặc tả §7 bắt thiếu tệp vẫn build; plugin đòi tệp. Lệch chữ "plugin" ở bảng §7 → Q-7 |
| P-7 | iOS: một build setting `THI360_APS_ENVIRONMENT` (Debug → `development`, Release → `production`) cấp cho **cả** entitlement `aps-environment` trong `Thi360.entitlements` và khoá `Thi360APSEnvironment` trong `Thi360/Resources/Info-Dev.plist`, `Info-Demo.plist` (hai tệp `INFOPLIST_FILE` thật ở `apps/ios/Config/{Dev,Demo}.xcconfig:3`); app đọc khoá Info.plist; thiếu/lạ → không PUT, log `aps_environment_unknown`. iOS không có API công khai đọc entitlement của chính app lúc chạy, nên đây là **ngoại lệ chữ "từ entitlement" của ĐT 1, đã duyệt ở Q-8**. Điều kiện kèm: trước khi phát hành bất kỳ bản ký nào (development hay distribution, kể cả ký lại với cấu hình khác tên build), người ký chạy `codesign -d --entitlements - <app>` và `PlistBuddy` trên cùng `.app`; hai giá trị lệch hoặc thiếu thì **không phát hành bản đó**. Bước này ngoài run, ghi ở mục "Triển khai" của PR cuối; simulator không chứng minh ĐT 1 | Không đọc hồ sơ cài đặt; một nguồn cho hai giá trị; bản ký được chặn nếu lệch |
| P-8 | Mã bản cài và cờ "đã hỏi": UUID ngẫu nhiên, không sao lưu. Android: `SharedPreferences` riêng, loại khỏi `backup_rules.xml` và `data_extraction_rules.xml`. iOS: tệp Application Support `isExcludedFromBackup = true` (không dùng Keychain cho mã bản cài; tệp bị xoá khi gỡ app, nên cài lại sinh mã mới). Lệnh ghi chưa rõ kết quả (PUT mất phản hồi, ý định hủy) lưu cùng kho theo bản cài, gắn sid của phiên đã gửi: Android mã hoá bằng `AndroidKeystoreTokenCipher` (`AND/core/storage`) trước khi ghi vào `SharedPreferences` đã loại khỏi sao lưu; iOS mục Keychain `kSecAttrAccessibleWhenUnlockedThisDeviceOnly` như `KeychainTokenStore` (`IOS/Core/Storage/TokenStore.swift:107`); không log token. Mục Keychain còn sót sau khi gỡ/cài lại mang mã bản cài cũ: khác mã hiện tại → xoá, không gửi | Định nghĩa "Bản cài" (đặc tả §5) |
| P-9 | **Đăng ký tuần tự, thứ tự khoá cố định:** khoá chung `push-device-put` (chỉ PUT) → hàng `identity.user_account` → khoá tư vấn `push-user:<userId>` (`pg_advisory_xact_lock`). PUT: khoá chung, `SELECT status FROM identity.user_account WHERE id = ? FOR SHARE`, rồi khoá user. Khoá/xoá tài khoản giữ đúng thứ tự mã hiện có: `FOR UPDATE` hàng tài khoản (`UserAdminService.java:855-867,1154-1180`, `AccountSelfDeletionService.java:174,210`) rồi khoá user. DELETE, refresh mobile xoay sid, logout mobile, `invalidateIfSessionEnded` (chạy sau commit giao dịch gửi, khi worker đã nhả khoá dòng, P-13) chỉ lấy khoá user và không khoá hàng tài khoản sau đó. Worker push khoá các dòng `push_device` của lô bằng `FOR SHARE OF d ORDER BY d.id` (P-13). **Mọi câu khoá nhiều dòng `push_device` khoá theo `id` tăng:** PUT (sau khoá user) khoá trước các dòng hiện có sẽ sửa (dòng của bản cài, mọi dòng còn lưu digest kể cả inactive) bằng một `SELECT … FOR UPDATE ORDER BY id` rồi mới nhả digest và upsert; `invalidateAllForUser`, logout, refresh, `invalidateIfSessionEnded` cũng `SELECT … FOR UPDATE ORDER BY id` trước UPDATE. Hai bên cùng thứ tự nên không có chu trình chờ giữa dòng thiết bị; nếu PostgreSQL vẫn trả `40P01`/`40001` cho giao dịch của worker thì worker rollback trước I/O (P-13 bước 3), app không thấy lỗi. Không đường nào lấy ngược thứ tự, nên không có chu trình chờ (cả với FK `KEY SHARE` khi PUT chèn dòng: PUT đã giữ `FOR SHARE` trước). PUT, sau khi đủ khoá: (1) tài khoản `ACTIVE` và phiên sống (hàm lô `SessionStore.liveSessions`, cùng quy tắc với `existsForUser`: hash có, thuộc ZSET của user, đúng user và realm), sai → 401; (2) `client_sequence` đã lưu > `sequence` → 409 `PUSH_DEVICE_STALE`; bằng: dòng active, cùng sid và **thân chuẩn hoá** (`platform`, `token`, `apnsEnvironment`, `appVersion`, `appLocale`; thiếu = NULL) khớp dòng → 200 trả phiên bản đã lưu, không đổi dòng nào (bản phát lại, **miễn** kiểm tuổi), khác → 409; (2a) **kiểm tuổi P-16**, chỉ cho PUT có thể đổi trạng thái (không phải bản phát lại ở (2)): `now − receivedAt > 10 s`, `now` đọc tại bước này, tức sau khi đã giữ khoá chung (và khoá user) → 409, không đổi dòng nào; (2b) DELETE dưới khoá user: `UPDATE … SET active = false, inactive_reason = 'UNREGISTERED', client_sequence = :seq WHERE installation_id AND user_id AND registration_version = :v AND client_sequence < :seq AND active`; DELETE cũ đến sau PUT bật lại (số lớn hơn) cập nhật 0 dòng; (2c) **bất biến token:** một dòng đã mất digest X vì bản cài khác nhận X thì **không bao giờ** nhận lại X bằng PUT. Cài đặt: dòng của bản cài mang `inactive_reason = 'TOKEN_MOVED'` và `token_digest` bằng digest của PUT → 409 `PUSH_DEVICE_STALE`, không đổi dòng nào, bất kể X hiện active ở đâu hay không (kéo theo: X đang active ở bản cài khác thì mọi dòng khác còn lưu X đều đã mang dấu này); (3) khi một bản cài nhận X: **mọi** dòng khác còn lưu X, active hoặc inactive, → `active = false, inactive_reason = 'TOKEN_MOVED'` (đã khoá ở bước khoá trước theo `id` tăng). Các lệnh vô hiệu khác (DELETE, logout, refresh, khoá/xoá tài khoản, `invalidateIfSessionEnded`) chỉ chạm dòng active nên không xoá dấu; dấu chỉ mất khi chính bản cài đó đăng ký token khác (khi đó PUT muộn mang X đã thua theo `sequence`). Bản cài chưa từng mất X bật lại bình thường. Không chặn ca hợp lệ: gỡ rồi cài lại sinh mã bản cài mới (P-8: mã ở `SharedPreferences`/tệp Application Support, không ở Keychain, bị xoá khi gỡ app), nên máy cài lại là dòng mới, chưa từng mất X; nếu mã bản cài còn giữ qua lần cài lại thì đó là cùng một dòng, không phải bản cài khác. Lý do bất biến: `sequence` chỉ so được trong một bản cài, phiên sống (`SessionStore.java:407-414`) không cho biết ai đang giữ X; (4) upsert theo `installation_id` (dòng mới v1; cùng user+token+môi trường+sid và active: cập nhật `last_seen_at`, `client_sequence`, `app_version`, `app_locale`, không tăng phiên bản; khác: v+1). Refresh: khi sid đổi (`SessionStore.refreshSession` chỉ xoay khi sid khác, `:469-475`), dưới khoá user `UPDATE session_id = :new WHERE user_id AND session_id = :old AND active`, rồi Lua xoay; Lua false → rollback. Sid không đổi → không đụng `push_device`. Lua đúng mà commit lỗi: Redis đã mang sid mới, dòng giữ sid cũ → lần gửi kế `SESSION_ENDED`; client nhận lỗi refresh và đi luồng phục hồi phiên hiện có; khi có phiên mới thì PUT (T9, T10) | Một thứ tự khoá cho mọi đường; không khoá theo token/bản cài; thứ tự giữa hai chủ do `sequence` quyết định (P3-03, P3-04, P4-01, P4-02, P4-08, P6-01, P7-02, P7-03, P8-01, P9-01, P10-01, P11-01, P12-01) |
| P-10 | Lập việc push **trong cùng giao dịch** ghi chuông: bộ ghi gọi `StudentNotificationListener.onInserted` cho dòng vừa insert; `notification` đọc `activeTargets` và chèn `push_job` bằng SQL thường. Không savepoint, không bảng dấu, không đối soát. Lỗi CSDL khi chèn việc làm cả giao dịch lỗi như mọi lỗi CSDL khác; "lỗi push" ở ĐT 22 là lỗi gửi/kênh/đăng ký sau khi việc đã có; lỗi SQL khi chèn việc làm rollback cả dòng chuông (luồng chấm/phúc khảo trả lỗi như mọi lỗi CSDL; lô của lần gửi admin: lỗi tạm thì worker chạy lại, lỗi hẳn thì lần gửi `FAILED` theo P-14) — đã duyệt ở Q-6 | Đúng chữ R-4 và ĐT 40 "trong cùng giao dịch"; chuông và việc không bao giờ lệch nhau, số liệu ĐT 46 đếm thẳng từ `push_job` (P2-01, P2-02) |
| P-11 | Nội dung push render lúc gửi từ `NotificationPushContentPort` + `Deliverable.locale` (`preferred_locale`, mặc định `vi`, đọc theo lô trong `resolveForSend`) | `UserDirectory.findByIds` không có locale |
| P-12 | `estimated_count` lưu lúc tạo/sửa; danh sách đọc cột này | ĐT 43 |
| P-13 | **Bất biến gửi** (một quy tắc cho mọi đường của worker; mọi chỗ khác trong plan quy về đây): chỉ gọi `send()` khi, với `t = Clock.instant()` đọc ngay trước lời gọi, (i) việc vừa được CAS lượt **trong chính lô này** và commit đó là thao tác cuối trước `send()` (giữa commit và `send()` không chờ khoá, Redis, CSDL hay suất); (ii) `t + 15 s ≤ lease_until` (đủ hạn I/O 10 s và 5 s ghi kết quả); (iii) `t < deadline_at`. Sai một điều → bỏ việc đó: không HTTP, không ghi gì (lượt đã ghi mất, B1.5), suất trả lại; việc được lấy lại sau hạn giữ hoặc kết thúc ở quét. Mọi thao tác có thể chờ (dọn SID chết, ghi kết quả, log) chạy sau khi đã phát mọi `send()` của lô. **Vòng:** (1) `prepare()` từng nền tảng: `NOT_CONFIGURED` → không lấy việc; `CONFIG_ERROR` → việc `PENDING` chưa giữ của nền tảng đó → `FAILED CHANNEL_CONFIG`, không tăng `attempts`, log cảnh báo; `TEMPORARILY_UNAVAILABLE` → bỏ nền tảng này vòng này. (2) `READY`: lấy suất trước (`Semaphore` 64, không chặn), rồi giữ đúng số việc bằng số suất có, chia đều hai nền tảng, `ORDER BY next_attempt_at`; câu lấy (`FOR UPDATE SKIP LOCKED` ngay trong câu chọn, như `EmailMessageStore.java:63-72`) chỉ chọn `PENDING`, `next_attempt_at <= :now`, `deadline_at > :now`, `attempts < 5`, không còn claim hiệu lực (`claim_token IS NULL OR lease_until < :now`), đặt `claim_token`, `lease_until = :now + 30 s`; suất thừa trả ngay. (3) Một giao dịch ngắn cho lô: `resolveForSend(refs)` (`FOR SHARE OF d ORDER BY d.id`, chỉ đọc, P-9) và kiểm Redis; `Undeliverable` → `FAILED`, không tăng `attempts`; phiên chết → `SESSION_ENDED`, ref vào danh sách dọn; rồi `now = Clock.instant()` (không dùng `now()` của PostgreSQL; `EmailMessageStore.java:101-108` cũng nhận `Instant`) và CAS `attempts + 1, next_attempt_at = :now + delay(attempts + 1) WHERE claim_token AND lease_until > :now AND deadline_at > :now AND status = 'PENDING' AND attempts < 5` (0 dòng → bỏ). `40P01`/`40001` trong giao dịch này → rollback, nhả giữ cả lô (`claim_token = NULL`), trả suất, không tăng lượt. (4) Commit; với từng việc đã CAS: kiểm bất biến, phát `send()` không chặn (hạn I/O 10 s) và gắn xử lý kết quả. (5) Sau khi đã phát hết: `invalidateIfSessionEnded(danh sách dọn)` (P-9; lỗi chỉ log, lần sau lại thấy phiên chết). (6) Kết quả: CAS theo `claim_token`; lỗi CSDL → ghi lại (giữ kết quả trong bộ nhớ, không gọi lại HTTP) tới `lease_until − 5 s`; CAS thất bại → bỏ kết quả, không vô hiệu token; xong trả suất. (7) Ngủ `poll-delay` chỉ khi còn suất mà câu lấy trả 0 việc; hết suất thì chờ một suất được trả, không ngủ; còn việc và còn suất thì vòng tiếp chạy ngay. (8) Quét chỉ chạm việc không còn giữ (`claim_token IS NULL OR lease_until < :now`): quá `deadline_at` → `CHANNEL_DISABLED` nếu kênh nền tảng đó đang `NOT_CONFIGURED`, còn lại `DEADLINE_EXCEEDED`; `attempts = 5` → `RETRIES_EXHAUSTED`; còn lại nhả giữ. Mỗi kết thúc `FAILED` ghi một dòng log (mã việc, nền tảng, lý do, số lượt; không token). **Điểm cho phép gửi** là commit ở (3) (ĐT 10, ĐT 11 "trước mỗi lần gửi"); bất biến bảo đảm không gửi từ quyết định đã cũ. Đổi chủ, vô hiệu, khoá tài khoản đã commit trước (3) luôn được thấy; đang chạy thì chờ khoá dòng tới khi (3) commit; không giữ khoá qua HTTP. Ca chung kiểm bất biến: T4 AC-9. Giới hạn đã duyệt (Q-10): nhà cung cấp đã nhận nhưng không ghi được kết quả trước khi hết thời hạn giữ → việc có thể được gửi lại, mỗi lần mất kết quả tốn một lượt, tối đa tới hết 5 lượt/1 giờ; lượt lấy lại không sớm hơn `next_attempt_at` đã ghi lúc CAS | Lượt và yêu cầu theo B1.5 (lượt ghi bền trước yêu cầu; số yêu cầu ≤ lượt); không nghỉ khi còn việc (P3-10); không tự khoá (P6-01); một bất biến thay cho vá từng khe (P7-01, P7-08) |
| P-14 | **Lần gửi:** `startDue` chốt tập trong giao dịch `REPEATABLE READ`; tập rỗng → `SENT`, `recipient_count = 0`, `finished_at` ngay trong giao dịch đó (ĐT 44). Mỗi vòng worker xử lý một lô ≤ 500 người cho **mỗi** lần gửi `SENDING` còn người thiếu (cũ nhất trước, `FOR UPDATE SKIP LOCKED` theo từng lần gửi), sau đó chốt các lần gửi `SCHEDULED` đến hạn; còn việc thì không nghỉ. `deliverBatch` khoá dòng lần gửi, ghi lô, `NOT EXISTS` người thiếu → `SENT`. Lỗi: SQLState `40001`, `40P01`, `55P03`, `57014`, lớp `08` là tạm thời — rollback, vòng sau làm lại, không đếm. Mỗi lô thành công tăng `version` của lần gửi (lúc `SENDING` không còn sửa/hủy nên `version` rảnh làm mốc tiến độ). Lỗi khác là **lỗi hẳn**: giao dịch mới `UPDATE … SET status = 'FAILED', failure_code WHERE id AND status = 'SENDING' AND version = :v` (`:v` đọc khi bắt đầu lô; worker khác đã ghi lô thành công thì 0 dòng, không dừng nhầm) (giữ `recipient_count` và dòng đã ghi), hoặc khi chốt `… WHERE status = 'SCHEDULED' AND version = :v` (ĐT 39) | Không bộ đếm lỗi; dùng `version` có sẵn làm mốc (P3-05, P4-06) |
| P-15 | Đỏ trước theo A6.2: commit đỏ trong lane, mỗi task high một vài ca `red:` tất định | Không merge hành vi sai lên nhánh tích hợp (P2-07, P3-07) |
| P-16 | **Giới hạn tuổi yêu cầu PUT** (quyết định của điều phối vòng 11, thay cho xác nhận bằng mã một lần): filter đầu vào `PushRequestReceivedFilter` (`OncePerRequestFilter`, `Ordered.HIGHEST_PRECEDENCE`, chỉ `/api/v1/me/push-devices/*`) ghi `receivedAt` bằng `Clock` của server vào thuộc tính request; tuổi đo **sau khi đã lấy được khoá chung** `push-device-put` (thời gian chờ khoá tính vào tuổi), tại P-9 bước (2a): nếu `now − receivedAt > 10 s` → 409 `PUSH_DEVICE_STALE`, không đổi dòng nào. **Bản phát lại được miễn:** P-9 bước (2) chạy trước; PUT cùng bản cài, cùng `sequence`, khớp năm trường đã lưu và cùng phiên chỉ trả lại phiên bản đã lưu, không đổi dòng nào, nên không thể chuyển X; vì vậy giới hạn tuổi chỉ áp cho PUT có thể đổi trạng thái. Nhờ đó app đang khôi phục PUT chưa rõ kết quả để hủy (P6-02) luôn lấy được phiên bản (v1, hoặc v2 nếu PUT đổi token đã tạo v2 — app phát lại đúng PUT đó) dù bản phát lại bị giữ quá 10 s. App coi như lỗi stale hiện có: bỏ lệnh, lần bật quyền / khởi động lạnh / về foreground sau thấy chưa có đăng ký cho phiên này thì PUT với `sequence` mới (T9, T10). **Không áp cho DELETE:** đặc tả ĐT 9 buộc DELETE đến trễ trả 204; DELETE không thể chuyển X; bỏ ngầm một DELETE cũ sẽ để đăng ký active trong khi app tin đã hủy; DELETE vẫn có chặn phiên bản + `sequence` (P-9 2b). **Giới hạn còn lại:** một lần chuyển X hợp lệ diễn ra trong vòng 10 s kể từ khi PUT cũ được nhận vẫn có thể bị PUT cũ vượt; gỡ app, cài lại, đăng nhập rồi đăng ký trong 10 s là không thực tế | PUT đầu tiên của bản cài cũ (chưa có dòng, chưa có dấu) bị giữ phía máy chủ không thể vượt một lần chuyển X hợp lệ (P11-01); không thêm bảng, khoá hay bước xác nhận; miễn cho bản phát lại để không mất phiên bản cần hủy (P12-01) |

# Part C: Pipeline

## C1. Dependency table

Total weight: 88

| Task | Hard deps | Soft deps | Wave | Weight | Risk |
| --- | --- | --- | --- | --- | --- |
| D | G1, G2, G3 | - | 1 | 4 | standard |
| T1 | G1, G2, G3 | - | 1 | 9 | high |
| T2 | G1, G2, G3 | T1 | 1 | 10 | high |
| T3 | G1, G2, G3 | - | 1 | 5 | high |
| T4 | T1, T2, T3 | - | 2 | 8 | high |
| T5 | T1 | - | 2 | 9 | high |
| T8 | T1, D, G-design | - | 2 | 4 | standard |
| T9 | T1, T2, D, G-design | T3 | 2 | 10 | high |
| T10 | T1, T2, D, G-design | T3 | 2 | 9 | high |
| T6 | T4, T5 | - | 3 | 8 | high |
| T7 | T1, T5, D, G-design | - | 3 | 7 | high |
| QA | D, T1, T2, T3, T4, T5, T6, T7, T8, T9, T10 | - | 4 | 5 | standard |

Hard: không bắt đầu khi chưa merge vào nhánh tích hợp. Soft: làm song song được; T2 không merge trước T1 (tệp hợp đồng mobile dùng chung, A1); T9, T10 không gửi `worker_done` khi T3 chưa merge.

## C2. Diagram

```text
Wave 1 ─ D (thiết kế UI) · T1 (lược đồ, 5 loại, supports, GET {id}, SPI attempt, quyền backend, fixture)
         T2 (~T1) (đăng ký thiết bị, vòng đời phiên) · T3 (kênh APNs, FCM)          [G-design trên PR của D]
Wave 2 ─ T4 ◄─ T1,T2,T3 (hàng việc + worker)   T5 ◄─ T1 (API admin)   T8 ◄─ T1,D (chuông web)
         T9 ◄─ T1,T2,D (~T3) (Android)          T10 ◄─ T1,T2,D (~T3) (iOS)
Wave 3 ─ T6 ◄─ T4,T5 (chạy lần gửi, đo tải)     T7 ◄─ T1,T5,D (web admin + nhãn quyền)
Wave 4 ─ QA ◄─ tất cả
```

## C3. Critical path and priorities

- Critical path: T2 → T4 → T6 → QA (10 + 8 + 8 + 5 = 31) và T1 → T5 → T6 → QA (9 + 9 + 8 + 5 = 31). Kế (theo C1): T1 → T5 → T7 → QA (30); T2 → T9 → QA (25); T2 → T10 → QA (24). T7–T10 còn chờ D và G-design; G-design trễ thì các đường này dài thêm đúng khoảng trễ.
- Wave 1 bốn lane; D ở `local` để G-design xong trước khi T8–T10 cần. Wave 2 năm lane: T4, T5 mở ngay; T8, T9, T10 khi D merge. Wave 3: T6 khi T4 và T5 merge; T7 khi T5 merge.
- Khoá IT: ưu tiên T1 → T2 → T4 → T5 → T6; hàng IT > 30 phút thì mở lane web/mobile.
- Cổng wave 2 đóng khi mọi dòng hoãn của T1 (A6.8) xanh trên SHA có T8, T9, T10.
- Max concurrent lanes: 5.

## C4. Spec coverage

| Spec ID | Task(s) |
| --- | --- |
| R-1 / AC-1 | T2; T9; T10 (môi trường từ build setting qua Info.plist, ngoại lệ Q-8; gọi `registerForRemoteNotifications`); QA (bước đối chiếu bản ký trong "Triển khai") |
| R-1 / AC-2, AC-3, AC-4, AC-5 | T2 (máy chủ, P-9); T9, T10 (gửi lại, đổi tài khoản, token mới) |
| R-1 / AC-6, AC-7 | T2 |
| R-2 / AC-8 | T9, T10 (hủy trước khi dọn); T2 |
| R-2 / AC-9 | T2 |
| R-2 / AC-10 | T2 (logout, kiểm phiên dưới khoá); T4 (kiểm trước mỗi lần gửi, P-13); T9, T10 |
| R-2 / AC-11 | T2 (vô hiệu cùng giao dịch, khoá user); T4 |
| R-2 / AC-12 | T3 (phân loại); T2 (vô hiệu theo phiên bản); T4 (chỉ sau CAS kết quả) |
| R-2 / AC-13 | T3; T4 |
| R-3 / AC-14, AC-15, AC-16 | T9, T10 |
| R-4 / AC-17 | T1 (bộ ghi chỉ báo dòng thật sự insert); T4 (lập việc cùng giao dịch) |
| R-4 / AC-18 | T4 (mẫu); T2 (locale); T1 (cổng nội dung); T3 (khoá dữ liệu trên dây) |
| R-4 / AC-19 | T4; T7 (câu cảnh báo) |
| R-4 / AC-20 | T3 (tạm thời, `Retry-After`); T4 (5 lần, 1 giờ) |
| R-4 / AC-21 | T3 (`apns-collapse-id`, `android.notification.tag`); T4 (CAS kết quả); T9 |
| R-4 / AC-22 | T4 (không đăng ký → không việc; lỗi gửi không đụng chuông; lỗi SQL chèn việc rollback cả dòng, Q-6); T6 (lô admin chạy lại); T1 |
| R-4 / AC-23 | T3; T10 |
| R-4 / AC-24 | T4, T6 (`BE-PERF`); QA |
| R-5 / AC-25, AC-26, AC-28, AC-29 | T9, T10 |
| R-5 / AC-27 | T1 (404 như nhau); T9, T10 |
| R-6 / AC-30 | T1; T8, T9, T10 |
| R-6 / AC-31, AC-32 | T8, T9, T10; T5 (chụp mã sản phẩm); T6 (ghi `link`) |
| R-6 / AC-33 | T1 |
| R-7 / AC-34 | T5; T7 |
| R-7 / AC-35 | T7; T5 |
| R-7 / AC-36 | T5 |
| R-7 / AC-37 | T5; T6 |
| R-7 / AC-38 | T5; T7 |
| R-8 / AC-39, AC-40, AC-41, AC-43, AC-44 | T6 (AC-40 cùng giao dịch qua P-10 của T4) |
| R-8 / AC-42 | T5; T6; T7 |
| R-9 / AC-45 | T5; T7 |
| R-9 / AC-46 | T5 (đếm từ `push_job`); T4 (lý do, lần thử); T7 |
| R-9 / AC-47 | T5 |
| R-10 / AC-48 | T1 (quyền backend); T7 AC-6 (nhãn quyền trang Vai trò) |
| R-10 / AC-49 | T5 (API); T7 (menu, route, nút) |
| D-12 (không Web Push) | T2 (403 `PUSH_MOBILE_ONLY`); T3 (không phần `webpush`) |
| D-13 (chuông poll 60 giây) | T8; T9, T10 (giữ hằng 60 giây, push foreground chỉ thêm tải lại ngay) |
| §7 cấu hình máy chủ, `.env.example` | T3 |
| §7 build Android không có `google-services.json` | T9 |
| §8 dữ liệu và migration | T1, T2 |
| §9 bí mật, token | T2, T3, T4, T9, T10; QA |
| §9 hiệu năng, độ tin cậy | T4, T6, QA |
| §9 ngôn ngữ, trợ năng | D, T4, T7, T8, T9, T10 |
| Đề xuất `ARCHITECTURE.md`, `DESIGN.md` (`RULES.md` §7) | QA |

# Part D: Task contracts

## D · Thiết kế mọi màn UI của đợt

**Spec:** R-3 (ĐT 14), R-5 (ĐT 25–28), R-6 (ĐT 31, ĐT 32), R-7 (ĐT 34, ĐT 35), R-8 (ĐT 42), R-9 (ĐT 45, ĐT 46), R-10 (ĐT 49), §9 ngôn ngữ, trợ năng. Quy tắc người dùng: mọi việc UI có thiết kế duyệt trước.

**Lane owner:** lead (focus: thiết kế theo `DESIGN.md`)

**Domain shape:**

- `ScreenSpec { id, app: WA|WS|AND|IOS, states, theme: light|dark, lang: vi|en, width?: 390|1280 }`; mock theo quy ước `docs/design/app-hoc-vien/*.dc.html`.

**Deliverables:**

- 10 mock: web `W-Admin-AnnouncementList`, `W-Admin-AnnouncementForm`, `W-Admin-AnnouncementConfirm`, `W-Admin-AnnouncementDetail`, `W-Admin-RolesAnnouncement` (dòng "Thông báo" trong ô chọn quyền và hai thẻ quyền ở trang Vai trò), `W-Student-BellAnnouncement`; app `A-PushPrime`, `A-NotificationDetail`, `A-NotificationsList`, `A-AccountNotifications` (`.dc.html`). Mỗi mock vẽ đủ trạng thái (rỗng, tải, lỗi, không quyền, 409, 404 ở màn có).
- 64 ảnh `DSN/previews/<mock>-<theme>-<lang>[-<width>].png` (web 6 × 8, app 4 × 4).
- `DSN/index.md`: mock → ảnh → task → ĐT; ghi chú tương tác.

**Owned paths:** `DSN/**`.

**Out of scope:** mã sản phẩm; sửa `DESIGN.md`; màn không đổi.

**Acceptance:**

- AC-1: Đủ 74 tệp bắt buộc theo danh sách cố định ở Test plan (10 mock + 64 ảnh), mỗi tệp được `index.md` nhắc; đổi tên một tệp thì lệnh đỏ — evidence: lệnh `node` ở Test plan.
- AC-2: Chữ trên mock đúng câu đặc tả (ĐT 14, ĐT 19, ĐT 27, ĐT 42) cả vi/en; không trộn ngôn ngữ; không UUID — evidence: `SCAN-NONE` UUID; bảng đối chiếu câu trong báo cáo lane.
- AC-3: Token, thành phần `DESIGN.md`/`packages/ui`; vùng chạm ghi trên mock app; sáng/tối đủ tương phản — evidence: Reviewer ký trong báo cáo lane.
- AC-4: Người dùng duyệt trên SHA đầu PR của D trước khi merge (G-design) — evidence: dòng `RUN/decisions.md` có SHA và lời duyệt.

**Impact outside the task:**

- none: chỉ thêm tệp dưới `docs/design/thong-bao-day/`; searched `docs/design/**` và `DESIGN.md` (không sửa).

**Test plan:**

- AC-1: `node -e "const fs=require('fs'),d='docs/design/thong-bao-day/';const w=['W-Admin-AnnouncementList','W-Admin-AnnouncementForm','W-Admin-AnnouncementConfirm','W-Admin-AnnouncementDetail','W-Admin-RolesAnnouncement','W-Student-BellAnnouncement'],a=['A-PushPrime','A-NotificationDetail','A-NotificationsList','A-AccountNotifications'],e=[];for(const n of [...w,...a]){e.push(n+'.dc.html');for(const t of ['light','dark'])for(const l of ['vi','en'])if(w.includes(n))for(const x of [390,1280])e.push('previews/'+n+'-'+t+'-'+l+'-'+x+'.png');else e.push('previews/'+n+'-'+t+'-'+l+'.png')}const idx=fs.readFileSync(d+'index.md','utf8');const bad=e.filter(p=>!fs.existsSync(d+p)||!idx.includes(p));console.log(e.length,bad);process.exit(e.length===74&&bad.length===0?0:1)"`; Tester đổi tên tạm một ảnh, lệnh phải đỏ
- AC-2: `SCAN-NONE '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}' docs/design/thong-bao-day`; Reviewer đối chiếu câu
- AC-3: Reviewer xem từng ảnh (memory `thi360-ui-review-checks`)
- AC-4: kiểm dòng G-design trong `RUN/decisions.md`
- Test data: dữ liệu mẫu giả (mã đề `DE-0001`), không dữ liệu thật.
- Not tested: tương tác thật (task UI kiểm).

**Design / references:** `DESIGN.md`; `docs/design/app-hoc-vien/*.dc.html`.

## T1 · Lược đồ thông báo, 5 loại, `supports`, lấy một thông báo, SPI attempt, quyền backend

**Spec:** R-6 (ĐT 30, ĐT 33; máy chủ của ĐT 27), R-4 (ĐT 17 phần bộ ghi, ĐT 18 phần cổng nội dung), R-10 (ĐT 48), §8.

**Lane owner:** lead (focus: backend + hợp đồng)

**Domain shape:**

- Lược đồ B1.2 (`attempt.student_notification`, bốn bảng `notification.*`); `StudentNotificationWriter.Kind` thêm `ANNOUNCEMENT`.
- `NotificationView` sealed `SystemNotification | AnnouncementNotification`; API oneOf B1.3.
- `StudentNotificationWriter.record(...)` trả `Optional<UUID>`, gọi listener cho dòng mới trong cùng giao dịch (P-10); SPI `attempt.spi` B1.6; `Permission.ANNOUNCEMENT_VIEW` (bit 33), `ANNOUNCEMENT_MODIFY` (bit 34), `PermissionObject.ANNOUNCEMENT`.

**Deliverables:**

- Hai migration B1.2; `flyway.schemas` thêm `notification`; `N/package-info.java`.
- `JdbcStudentNotificationWriter`: `INSERT … ON CONFLICT (source_key) DO NOTHING RETURNING id`; có id thì gọi mọi bean `StudentNotificationListener` đang có (inject `List<StudentNotificationListener>`, **được phép rỗng**: ở T1 ứng dụng chạy không có listener nào; T4 thêm đúng một). Listener ghi nhận của test chỉ khai báo trong `@TestConfiguration` của IT cần nó, không vào mã chạy. Bên gọi `EssayGradingService`, `RegradeCaseService` giữ hành vi.
- `AnnouncementNotificationSink`: insert lô, `ON CONFLICT DO NOTHING RETURNING`, listener cho dòng mới, trả map gồm dòng đã có.
- `NotificationPushContentPort`: chỉ `kind`, `examName`, `userId` hoặc `title`, `body`, `userId`.
- Query/repository lọc `supports`; `get(userId, id)`; audit đọc lần đầu theo mã thông báo (ANNOUNCEMENT ghi `announcementId`; không gọi `attemptId().toString()` khi null, `StudentNotificationQuery.java:82-103`).
- Controller: `supports`, `GET /{id}`; schema oneOf có `discriminator.mapping`; `OPENAPI`; `MobileOpenApiExportIT` lên 68 path (B3); prefix `me-notifications-get`; fixture theo B3: `me-notifications-list-200-with-announcement`, `me-notifications-get-200-system`, `me-notifications-get-200-announcement`, `me-notifications-get-404-not-found`, `me-notifications-unread-200-with-announcement` (`.json`).
- Quyền backend: `Permission`, `Permissions`, `PermissionObject.ANNOUNCEMENT("ANNOUNCEMENT", "Thông báo")`, `PermissionCatalogSync.SYSTEM_ROLE_DEFAULTS` cho `system_admin`, `operations`; khoá `permission.ANNOUNCEMENT.{VIEW,MODIFY}.{name,description}` và `permission.object.ANNOUNCEMENT` (tên nhóm, `PermissionQueryService.java:421-453` tra khoá này) vi/en. Nhãn web ở T7.

**Owned paths:** hai migration T1; `R/application.yml` (`flyway.schemas`); `N/package-info.java`; `B/attempt/notification/**`; `B/attempt/api/{MeNotificationController,StudentNotificationView,SystemNotificationView,AnnouncementNotificationView}.java`; `B/attempt/spi/{StudentNotificationListener,InsertedNotification,AnnouncementNotificationSink,AnnouncementContent,ProductLink,NotificationPushContentPort,PushContent}.java`; `B/attempt/application/EssayGradingService.java`, `B/attempt/application/regrade/RegradeCaseService.java` (chỉ chỗ gọi `record`); `B/identity/spi/{Permission,Permissions,PermissionObject}.java`; `B/identity/application/PermissionCatalogSync.java`; `R/messages{,_vi,_en}.properties` (`permission.ANNOUNCEMENT.*`, `permission.object.ANNOUNCEMENT`); tệp sinh; `contracts/mobile/api/me-notifications-*`, `contracts/mobile/api/index.json`; `TJ/MobileOpenApiExportIT.java`; `TJ/mobilecontract/{MobileNotificationFixturesIT,MobileFixtureInventoryTest}.java`; `TJ/attempt/notification/**` (dữ liệu học viên/lượt thi chèn bằng SQL trong test); `TJ/identity/{PermissionCatalogSyncTest,Wave3PermissionsTests,AnnouncementPermissionIT}.java`; các test B4 của T1.

**Out of scope:** cài listener thật (T4); entity `notification.*` (T4, T5); giao diện và nhãn quyền web (T7–T10); consumer client (A6.8).

**Acceptance:**

- AC-1: Migration áp trên CSDL trống và có dòng cũ; CHECK từ chối ANNOUNCEMENT có `attempt_id`, hệ thống thiếu `attempt_id`, ANNOUNCEMENT thiếu `announcement_id`, trùng `(announcement_id, user_id)`; bảng `notification.*` từ chối NULL ở cột bắt buộc, nửa cặp liên kết/sản phẩm lọc, `BUYERS` thiếu sản phẩm, tiêu đề 81 code point (80 emoji đạt), `FAILED` thiếu lý do, `ACCEPTED` có lý do, `claim_token` có mà `lease_until` không — evidence: `StudentNotificationAnnouncementSchemaIT`, `NotificationModuleSchemaIT`.
- AC-2: ĐT 30 (đỏ trước) — hai nhóm dữ liệu riêng, mỗi method tự dựng: (a) học viên có 2 dòng hệ thống + 1 ANNOUNCEMENT, gọi không `supports`: list đúng 2 mã dòng hệ thống, mỗi dòng có `attemptId`, không dòng nào `kind = ANNOUNCEMENT`; unread 2; read-all rồi kiểm từng dòng: 2 dòng hệ thống đã đọc, ANNOUNCEMENT chưa đọc. (b) dữ liệu mới cùng dạng, gọi có `supports`: list 3, unread 3, read-all đánh dấu cả 3. Phân trang 25 dòng hỗn hợp đúng thứ tự. Phép so fixture 4 dòng giữ ở `MobileNotificationFixturesIT` (không đổi) — evidence: `MeNotificationCompatIT`, `MobileNotificationFixturesIT`.
- AC-3: ĐT 33, ĐT 27 — `GET /{id}` của mình trả đúng biến thể, không đánh dấu đọc; của người khác và không tồn tại: 404 cùng status, `code`, `message`; `POST /{id}/read` ANNOUNCEMENT hai lần: một audit có `announcementId` — evidence: `MeNotificationGetIT`.
- AC-4: ĐT 17 — trùng `source_key`: không gọi listener, trả rỗng; dòng mới: listener một lần với `(id, userId, null)`; giao dịch ngoài rollback: không dòng, listener ghi nhận (ghi bảng test cùng giao dịch) không còn gì; ứng dụng không có listener nào vẫn ghi chuông bình thường — evidence: `StudentNotificationWriterIT`.
- AC-5: Sink 3 người → map 3; lần hai 2 cũ + 1 mới → listener nhận 1, map 3 khoá; bảng tổng 4 dòng — evidence: `AnnouncementNotificationSinkIT`.
- AC-6: ĐT 18 cổng — payload có `score`, `rejectReason`: kết quả chỉ `kind`, `examName`, `userId` — evidence: `NotificationPushContentPortIT`.
- AC-7: ĐT 48 (đỏ trước) — CSDL mới: hai quyền bit 33, 34, tên quyền và tên nhóm (`groupName`) vi/en như mẫu `Wave3PermissionsTests.java:85-106`, tập chín mã wave cũ không đổi; `system_admin`, `operations` có cả hai (tập ghim +2); gỡ MODIFY khỏi `operations` rồi đồng bộ: không cấp lại; gán MODIFY một mình → bộ chuẩn hoá thêm VIEW — evidence: `AnnouncementPermissionIT`, `PermissionCatalogSyncTest`, `Wave3PermissionsTests`.
- AC-8: Hợp đồng — oneOf có mapping 5 kind, kiểm trường cấm theo nhánh; `supports`; `GET /{id}`; 68 path (trung gian, A1); năm fixture mới được chứng nhận, inventory hai chiều; fixture cũ không đổi byte (`FIX-OLD`); `GEN-CLEAN` sạch — evidence: `OPENAPI`, `FIX-CERT MobileNotificationFixturesIT`, `FIX-OLD`, `GEN-CLEAN`.

**Impact outside the task:**

- Bốn luồng tạo thông báo hệ thống → `BE-IT EssayGradedNotificationIT,AppealFlowIT,StaffRegradeIT,EssayContractIT` xanh [owner: this task]
- Phúc khảo đọc payload (`AttemptAppealStatusQuery`) → `BE-IT AppealFlowIT,AppealWindowIT` xanh [owner: this task]
- Lược đồ tự luận → `BE-IT EssayOperationsSchemaIT` xanh [owner: this task]
- API chuông hiện có → `BE-IT MeNotificationApiIT` xanh [owner: this task]
- Ranh giới module → `BE-MOD` xanh [owner: this task]
- Ma trận quyền cũ → `BE-IT GradingPermissionMatrixIT` xanh [owner: this task]
- Web học viên dùng kiểu sinh cũ (`WS/features/notifications/api.ts:7,56-59`, `notification-bell.tsx:248`) → `TYPES @thi360/web-student` (hoãn tới cổng wave 2) [owner: T8]
- Web admin dùng kiểu sinh → `TYPES @thi360/web-admin` xanh [owner: this task]
- Android model sinh cũ (`NotificationsScreen.kt:292-306`, `ContractFixturesTest.kt:582-585`) → `AND-UT 'vn.unicom.thi360.core.network.ContractFixturesTest'` (hoãn tới cổng wave 2) [owner: T9]
- iOS `kindPayload` (`NotificationModels.swift:10`), `IOST/Session/ContractFixturesTests.swift` → `IOS-UT ContractFixturesTests NotificationBellTests` (hoãn tới cổng wave 2; T1 không chạy iOS, chỉ ghi dòng hoãn) [owner: T10]

**Test plan:**

- AC-1: `StudentNotificationAnnouncementSchemaIT`, `NotificationModuleSchemaIT`, IT, `BE-IT StudentNotificationAnnouncementSchemaIT,NotificationModuleSchemaIT`
- AC-2: `MeNotificationCompatIT`, `MobileNotificationFixturesIT`, IT, `BE-IT MeNotificationCompatIT,MobileNotificationFixturesIT`; red: `MeNotificationCompatIT#withoutSupportsUnreadCountsSystemOnly` (unread-count không `supports` với 2 dòng hệ thống + 1 ANNOUNCEMENT chèn bằng SQL; truy vấn đếm không map DTO; commit đỏ: chưa lọc → assert "2" nhận 3). Mapper hai nhánh (`NotificationView` hiện bắt `attemptId` khác null) thuộc commit sau, không là tiền đề của ca đỏ
- AC-3: `MeNotificationGetIT`, IT, `BE-IT MeNotificationGetIT`
- AC-4: `StudentNotificationWriterIT`, IT, `BE-IT StudentNotificationWriterIT`
- AC-5: `AnnouncementNotificationSinkIT`, IT, `BE-IT AnnouncementNotificationSinkIT`
- AC-6: `NotificationPushContentPortIT`, IT, `BE-IT NotificationPushContentPortIT`
- AC-7: `AnnouncementPermissionIT`, IT, `BE-IT AnnouncementPermissionIT`; `BE-UT PermissionCatalogSyncTest` (dưới khoá IT); `BE-UT Wave3PermissionsTests`; red: `AnnouncementPermissionIT#freshDatabaseGrantsDefaults` (commit đỏ: mã quyền có, `SYSTEM_ROLE_DEFAULTS` chưa đổi → assert "`operations` có `ANNOUNCEMENT.MODIFY`" đỏ)
- AC-8: `OPENAPI`; `FIX-CERT MobileNotificationFixturesIT`; `FIX-OLD`; `GEN-CLEAN`
- Regression (trên T1 chưa có T4, ứng dụng không listener): `BE-COMPILE`; `BE-MOD`; `BE-IT EssayGradedNotificationIT,AppealFlowIT,AppealWindowIT,StaffRegradeIT,EssayContractIT,EssayOperationsSchemaIT,MeNotificationApiIT,GradingPermissionMatrixIT`; `TYPES @thi360/web-admin`. Dòng hoãn ghi biên nhận hiện tại vào `deferred_impacts`.
- Risk tests: đỏ trước hai ca `red:` ở AC-2, AC-7. Tương thích ngược: AC-2. Replay: AC-4, AC-5.
- Test data: Testcontainers; học viên, lượt thi chèn bằng SQL trong test; listener test tạo bảng test.
- Not tested: client (T8–T10); lập việc thật (T4).

**Design / references:** đặc tả §4, R-6; `B/attempt/domain/AnswerValue.java`; `TJ/mobilecontract/MobileFixtureCertifier.java:47-111` (chỉ đọc), `MobileFixtureInventoryTest.java:240-250,326-329`; `TJ/MobileOpenApiExportIT.java:89-103,146-149,214-220,835-846`.

## T2 · Đăng ký thiết bị push (mobile) và vòng đời theo phiên, tài khoản

**Spec:** R-1 (ĐT 1–7), R-2 (ĐT 8 máy chủ, ĐT 9, ĐT 10 logout/kiểm phiên, ĐT 11, ĐT 12 vô hiệu theo phiên bản), R-4 (ĐT 18 locale), §8, §9, D-12.

**Lane owner:** lead (focus: identity, phiên, đồng thời)

**Domain shape:**

- Bảng `identity.push_device` (B1.2); entity `PushDevice`.
- `PushDeviceService`: `register`, `unregister`, `rotateSession(userId, oldSid, newSid, BooleanSupplier luaRotation)`, `invalidateBySession(userId, sid)`, `invalidateAllForUser(userId, reason)`; `PushDeviceLocks` (khoá chung PUT + khoá user, P-9).
- `PushDeviceDirectory` (B1.6), `Delivery` sealed có `locale`.

**Deliverables:**

- Migration T2; `B/identity/push/{api,application,domain,infrastructure}`; `MePushDeviceController` (thứ tự kiểm B1.3); `PushRequestReceivedFilter` (P-16).
- PUT, DELETE, refresh, logout theo P-9 (gồm khoá nhiều dòng theo `id` tăng và so thân chuẩn hoá). Refresh mobile `AuthService.refreshMobile` (`B/identity/application/AuthService.java:698-771`, xoay `:766`) bọc trong `rotateSession`; `logoutMobile` (`:774-835`) gọi `invalidateBySession` cho `oldSid`, `newSid` dưới khoá user. Luồng web (`refresh` `:607-680`, `logout` `:838-`) không đổi.
- Khoá đơn (`UserAdminService.java:862-867`), khoá lô (`:1176-1180`), `softDeleteAndPublish` (`:1280-1295`, dùng cho admin xoá và `AccountSelfDeletionService.java:210`): `invalidateAllForUser` dưới khoá user, cùng giao dịch, sau khi cập nhật `user_account`.
- `resolveForSend`: một truy vấn lô nối `identity.user_account` (trạng thái, `preferred_locale`); kiểm phiên bằng hàm lô mới `SessionStore.liveSessions(Collection<SessionRef>)` (pipeline cùng script `FIND_SESSION_SCRIPT`, cùng điều kiện user/realm với `existsForUser`; không định nghĩa "phiên sống" thứ hai); chỉ đọc (`FOR SHARE OF d ORDER BY d.id`), phiên chết → `SESSION_ENDED`, không ghi. `invalidateIfSessionEnded(refs)` (P-9, gọi sau commit giao dịch gửi): giao dịch mới, khoá user, đọc lại id/phiên bản/active/sid, kiểm Redis lại, bỏ qua nếu dòng đã đổi hoặc phiên sống, còn lại vô hiệu `SESSION_ENDED` kèm audit.
- Audit cùng giao dịch: `PUSH_DEVICE_REGISTERED` (khi phiên bản tăng), `PUSH_DEVICE_UNREGISTERED`, `PUSH_DEVICE_INVALIDATED`; trường: mã đăng ký, bản cài, nền tảng, phiên bản, lý do; không token, không digest.
- Khoá lỗi `push.device.*`; `OPENAPI`; `MobileOpenApiExportIT` 69 path; prefix `me-push-devices-put`, `-delete`; fixture theo B3 sau khi T1 merge: `me-push-devices-put-200`, `-put-400-token`, `-put-400-apns-environment`, `-put-403-not-student`, `-put-409-stale`, `me-push-devices-delete-204` (tệp rỗng).

**Owned paths:** migration T2; `B/identity/push/**`; `B/identity/spi/{PushDeviceDirectory,PushTarget,RegistrationRef,Delivery}.java`; `B/identity/application/{AuthService,UserAdminService,AccountSelfDeletionService}.java` (điểm gọi trên); `B/shared/security/SessionStore.java` (chỉ thêm `liveSessions`); `R/messages{,_vi,_en}.properties` (`push.device.*`); tệp sinh; `contracts/mobile/api/me-push-devices-*`, `contracts/mobile/api/index.json`, `TJ/MobileOpenApiExportIT.java`, `TJ/mobilecontract/MobileFixtureInventoryTest.java` (phần thiết bị, sau T1); `TJ/mobilecontract/MobilePushDeviceFixturesIT.java`; `TJ/identity/push/**`; `TJ/identity/application/StudentLearningProviderTests.java`, `TJ/identity/ExpiredTokenLogoutIT.java` (B4).

**Out of scope:** hàng việc, gửi (T4); phân loại (T3); app (T9, T10); Web Push (D-12).

**Acceptance:**

- AC-1: ĐT 1 — PUT iOS + `development`: một dòng gắn user, sid mobile, v1; PUT Android: một dòng — evidence: `PushDeviceRegistrationIT`.
- AC-2: ĐT 2 — PUT lặp y hệt (cùng `sequence`): 200, phiên bản giữ; PUT mới (`sequence` lớn hơn) cùng nội dung: phiên bản giữ, `last_seen_at` đổi; sau DELETE: active, v+1; từ phiên mới: sid mới, v+1; PUT số mới chỉ đổi `appVersion` hoặc `appLocale`: 200, phiên bản giữ, dòng mang giá trị mới; gửi lại y hệt số đó: 200 cùng phiên bản; cùng số mà đổi metadata: 409; DELETE với phiên bản vừa trả vẫn hủy được — evidence: `PushDeviceRegistrationIT`.
- AC-3: ĐT 3, ĐT 4 — B đăng nhập sau A cùng bản cài: chủ B, v+1, `activeTargets([A])` không còn; đổi token: v+1, máy kia của A không đổi — evidence: `PushDeviceRegistrationIT`.
- AC-4: ĐT 5 — I2 **chưa có dòng** lấy token X của I1: I1 `TOKEN_MOVED`, I2 active v1; hai PUT đồng thời cùng X từ I1, I2 (hai user khác nhau; hai kết nối cùng tới trước khoá chung rồi thả **trong 10 s**): cả hai 200 nối đuôi, đúng một active, bên vào khoá sau giữ X (giới hạn còn lại của P-16); **PUT đầu tiên của bản cài cũ quá tuổi (P-16):** I1 của A chưa có dòng, PUT I1(1, X) bị giữ trước khoá chung, `MutableClock` đẩy quá 10 s kể từ `receivedAt`, I2 của B PUT(1, X) commit, thả I1 → 409 `PUSH_DEVICE_STALE`, không có dòng I1, I2 vẫn active giữ X, `activeTargets([A])` không có X; đối chứng cài lại hợp lệ: I1 active giữ X, I2 PUT(1, X) mới → 200, I1 `TOKEN_MOVED`, I2 giữ X; **thời gian chờ khoá tính vào tuổi** (hai kết nối): I2 giữ khoá chung sau khi ghi X, chưa commit; I1 (chưa có dòng) qua filter và bắt đầu chờ chính khoá đó khi tuổi < 10 s, xác nhận I1 đang chờ bằng `pg_blocking_pids` của backend I1 chứa backend I2; đẩy `MutableClock` qua mốc 10 s rồi cho I2 commit → I1 409, không tạo dòng I1, X vẫn thuộc I2; **bản phát lại được miễn:** PUT I1(1, X) đã commit v1, bản phát lại y hệt (cùng số, thân, phiên) bị giữ trước khoá chung quá 10 s → 200 trả v1, không đổi dòng nào (`updated_at`, `last_seen_at` giữ nguyên); PUT bị giữ đúng 10 s vẫn được xử lý, DELETE bị giữ quá 10 s vẫn theo ĐT 9 (204, chặn phiên bản + `sequence`); đổi chéo: A (I1, X) xin Y trong lúc B (I2, Y) xin X, hai user khác nhau, hai kết nối cùng tới trước khoá rồi thả: cả hai 200 trong 10 s, không `40P01`, I1 giữ Y, I2 giữ X, mỗi token một dòng active, phiên bản đúng; hai PUT đồng thời cùng bản cài mới: một dòng; chuyển token trong lúc một giao dịch giả worker (`resolveForSend` thật, giữ `FOR SHARE` cả I1 và I2 bằng latch) đang mở: I1 giữ X, I2 giữ Y, PUT của I2 xin X → cả hai tiến triển trong 10 s, PUT 200, không `40P01` trả cho app, lần resolve sau thấy I1 `TOKEN_MOVED`; **PUT muộn của bản cài cũ (bất biến token P-9)**, ma trận 2 × 2: I1 của A giữ X (v1, số 5, phiên A sống), A tắt quyền gửi DELETE(v1, 6) — nhánh DELETE bị mất (I1 vẫn active) / DELETE đã commit (I1 `UNREGISTERED`); A bật lại, PUT(7, X) của I1 bị giữ trước khoá chung; I2 của B PUT(1, X) commit (I1 thành `TOKEN_MOVED` ở cả hai nhánh); rồi I2 vẫn active / **B đăng xuất trên I2** (DELETE(v1, 2) của B commit, không còn dòng active giữ X); thả I1: cả bốn ô 409 `PUSH_DEVICE_STALE`, I1 vẫn `TOKEN_MOVED`, I2 không đổi, `activeTargets([A])` không có X; I1 PUT token khác Y sau đó: 200; đối chứng không có lần chuyển sang I2 (nhánh DELETE đã commit): PUT(7, X) bật lại I1, 200; logout/khoá tài khoản sau đó không đổi dấu `TOKEN_MOVED` của dòng inactive; ca đổi chéo X/Y và bật lại sau DELETE vẫn xanh; token 4096 ký tự khó nén lưu được, 4097 bị 400 — evidence: `PushDeviceConcurrencyIT`, `PushDeviceRegistrationIT`.
- AC-5: ĐT 6, ĐT 7, P-3 — thứ tự B1.3 cho PUT và DELETE: không phiên 401; admin và platform admin 403 (không 401); phiên web học viên 403 `PUSH_MOBILE_ONLY`; các ca 400 (token rỗng/4097, `installationId` sai, `platform` lạ hoặc `WEB`, iOS thiếu môi trường, Android có môi trường, `registrationVersion` thiếu/sai, `sequence` thiếu/0) đúng khoá `fieldErrors`, khớp OpenAPI; không dòng nào lưu — evidence: `PushDeviceValidationIT`.
- AC-6: ĐT 9 (đỏ trước) — dòng active dựng bằng SQL; DELETE đúng phiên bản: inactive; lặp: 204; phiên bản cũ sau đăng ký lại: 204, dòng mới vẫn active; bản cài người khác: 204, không đổi; **DELETE cũ đến sau khi bật lại**: active v1 `sequence` 5, DELETE(v1, 6) bị giữ, PUT(7) bật lại cùng phiên/token commit (vẫn v1), rồi DELETE tới: 204, dòng vẫn active; thứ tự ngược (DELETE thắng trước rồi PUT(7)): kết thúc active v2; **PUT mất phản hồi rồi DELETE**: active v1, PUT đổi token (số 8) commit thành v2, DELETE(v1, 9): 204, v2 vẫn active; PUT(8) gửi lại y hệt: 200 v2; DELETE(v2, 10): inactive; DELETE hiện hành (v, số mới) vẫn hủy được — evidence: `PushDeviceUnregisterIT`.
- AC-7: ĐT 10, ĐT 18 locale — `/auth/mobile/logout`: dòng của phiên đó `LOGOUT`; phiên bị xoá khỏi Redis: `resolveForSend` → `SESSION_ENDED`, không ghi dòng nào; `invalidateIfSessionEnded` sau đó → dòng inactive `SESSION_ENDED`, có audit; PUT của phiên mới cùng bản cài commit giữa hai bước (dòng đổi sid, phiên bản) → bước sau không đổi dòng; sid còn sống lại khi kiểm lần hai → bỏ qua; `liveSessions` cho ba ca: hash còn nhưng mất khỏi ZSET của user → chết; hash của user khác → chết; phiên sống → sống; phiên còn: `Deliverable` có token và `locale` (`en`/mặc định `vi`) — evidence: `PushDeviceSessionIT`.
- AC-8: ĐT 2, ĐT 3 thứ tự — (a) refresh qua API thật khi sid **không đổi** (đường `confirmActive`, như `MobileSessionLifetimeIT`): phiên vẫn sống, dòng giữ `session_id`, phiên bản không đổi; (b) xoay **sid khác nhau** có kiểm soát: helper T2 tạo hai sid, gọi `PushDeviceService.rotateSession` với `SessionStore.refreshSession` thật (PostgreSQL + Redis), dừng **sau** Lua thành công, **trước** commit: Redis không còn sid cũ, có sid mới; nhánh commit → dòng mang sid mới, lần gửi kế `Deliverable`; nhánh ép rollback → dòng giữ sid cũ, lần gửi kế `SESSION_ENDED`, đăng nhập lại bằng thông tin client nhận được rồi PUT (`sequence` mới) → active với sid mới; (c) PUT dừng sau khi giữ khoá user, xoay chạy: xoay chờ khoá user, cuối cùng dòng mang sid mới; (d) Lua trả false: rollback, dòng giữ sid cũ; (e) **PUT cũ đến muộn:** A PUT (`sequence` 5) bị giữ ở máy khách, B đăng nhập cùng bản cài và PUT (`sequence` 6) commit, rồi PUT của A tới (phiên A còn sống): 409 `PUSH_DEVICE_STALE`, dòng vẫn của B, lần gửi kế tới token B — evidence: `PushDeviceSessionIT`, `PushDeviceConcurrencyIT`.
- AC-9: ĐT 10, ĐT 11 (đỏ trước) — logout và PUT đồng thời (cả hai thứ tự): không dòng active gắn phiên đã xoá; khoá đơn, khoá lô, admin xoá, tự xoá: mọi dòng inactive cùng giao dịch; rollback khoá thì vẫn active; bản cài **chưa có dòng**, PUT dừng sau kiểm phiên (đã giữ `FOR SHARE` và khoá user), khoá đơn / khoá lô / tự xoá chạy rồi PUT được thả: PUT 200, giao dịch khoá chờ rồi vô hiệu dòng, không `40P01`, cuối cùng không dòng active; thứ tự ngược (giao dịch khoá đã giữ `FOR UPDATE` trước): PUT chờ rồi 401, không dòng active; không đặt rào chờ cả hai cùng qua một khoá; mở khoá không bật lại; A đăng xuất sau khi bản cài đã chuyển cho B không đụng dòng của B — evidence: `PushDeviceAccountLifecycleIT`.
- AC-10: ĐT 12 — `invalidateRejectedToken(v1)` khi dòng ở v2: không đổi; đúng v1: `TOKEN_INVALID` — evidence: `PushDeviceDirectoryIT`.
- AC-11: §9, `RULES.md` §4 — log, audit/outbox, lỗi, phản hồi của mọi ca không chứa token mốc hay digest; đúng ba loại audit; rollback không để audit — evidence: `PushDeviceTokenLeakIT`, `PushDeviceAuditIT`.
- AC-12: Hợp đồng — PUT/DELETE trong bản web và mobile, 69 path; sáu fixture được chứng nhận; fixture T1 không đổi, fixture cũ không đổi (`FIX-OLD`); `GEN-CLEAN` — evidence: `OPENAPI`, `FIX-CERT MobilePushDeviceFixturesIT,MobileNotificationFixturesIT`, `GEN-CLEAN`.

**Impact outside the task:**

- Đăng nhập, refresh, đăng xuất mobile → `BE-IT MobileAuthIT,MobileSessionLifetimeIT,MobileSessionRevocationIT,ExpiredTokenLogoutIT` xanh [owner: this task]
- Luồng web dùng chung `AuthService` (không đổi hành vi) → `BE-IT SessionIT,AuthRedirectAndLogoutCookieIT` xanh [owner: this task]
- Khoá, xoá tài khoản → `BE-IT UserAccountAdminIT,AccountSelfDeletionIT`; `BE-UT StudentLearningProviderTests` xanh [owner: this task]
- Ranh giới module → `BE-MOD` xanh [owner: this task]
- Hợp đồng mobile dùng chung với T1 → sau khi merge nhánh tích hợp: `OPENAPI`, `FIX-CERT MobileNotificationFixturesIT,MobilePushDeviceFixturesIT` [owner: this task]

**Test plan:**

- AC-1: `PushDeviceRegistrationIT`, IT, `BE-IT PushDeviceRegistrationIT`
- AC-2: `PushDeviceRegistrationIT`, IT, `BE-IT PushDeviceRegistrationIT,PushDeviceUnregisterIT`
- AC-3: `PushDeviceRegistrationIT`, IT, `BE-IT PushDeviceRegistrationIT`
- AC-4: `PushDeviceConcurrencyIT`, `PushDeviceRegistrationIT`, IT (rào hai kết nối trước khoá, hạn 10 s, lặp 20 lần), `BE-IT PushDeviceConcurrencyIT,PushDeviceRegistrationIT`
- AC-5: `PushDeviceValidationIT`, IT, `BE-IT PushDeviceValidationIT`
- AC-6: `PushDeviceUnregisterIT`, IT, `BE-IT PushDeviceUnregisterIT`; red: `PushDeviceUnregisterIT#deleteMatchingVersionDeactivates` (commit đỏ: `unregister` rỗng → assert "dòng inactive" đỏ)
- AC-7: `PushDeviceSessionIT`, IT, `BE-IT PushDeviceSessionIT`
- AC-8: `PushDeviceSessionIT`, `PushDeviceConcurrencyIT`, IT (helper hai sid, latch sau Lua trong spy `SessionStore`, ép rollback bằng `TransactionSynchronization`), `BE-IT PushDeviceSessionIT,PushDeviceConcurrencyIT,MobileAuthIT`
- AC-9: `PushDeviceAccountLifecycleIT`, IT, `BE-IT PushDeviceAccountLifecycleIT`; red: `PushDeviceAccountLifecycleIT#lockDeactivatesDevices` (dòng active dựng bằng SQL; commit đỏ: `invalidateAllForUser` rỗng → assert "dòng inactive `ACCOUNT_LOCKED`" đỏ)
- AC-10: `PushDeviceDirectoryIT`, IT, `BE-IT PushDeviceDirectoryIT`
- AC-11: `PushDeviceTokenLeakIT`, `PushDeviceAuditIT`, IT (`OutputCaptureExtension`, truy vấn audit/outbox), `BE-IT PushDeviceTokenLeakIT,PushDeviceAuditIT`
- AC-12: `OPENAPI`; `FIX-CERT MobilePushDeviceFixturesIT,MobileNotificationFixturesIT`; `FIX-OLD`; `GEN-CLEAN`
- Regression: `BE-COMPILE`; `BE-MOD`; các lệnh ở Impact.
- Risk tests: đỏ trước (A6.2), hai ca `red:` ở AC-6, AC-9. Đồng thời: AC-4, AC-8, AC-9; thứ tự commit: AC-6, AC-8(e); ma trận quyền: AC-5.
- Test data: Testcontainers (Postgres, Redis, Keycloak); học viên qua `PushDeviceTestSupport`; token mốc.
- Not tested: token thật.

**Design / references:** đặc tả §4, R-1, R-2; `B/shared/security/SessionStore.java:176-247,403-414`.

## T3 · Kênh APNs và FCM Android trong `shared`

**Spec:** R-4 (ĐT 18 khoá dữ liệu trên dây, ĐT 20 phân loại tạm thời và `Retry-After`, ĐT 21 định danh hiển thị, ĐT 23), R-2 (ĐT 12, ĐT 13 phân loại), §7 cấu hình máy chủ, §9, D-12.

**Lane owner:** lead (focus: HTTP/2, phân loại lỗi)

**Domain shape:**

- `PushChannel`, `PushMessage`, `PushOutcome`, `ChannelState` (B1.5, B1.6); `PushResponseClassifier` hàm thuần `(platform, http, reason/details, retryAfter) → PushOutcome`.
- `ApnsJwtSigner` (ES256, cache 50 phút), `FcmAccessTokenProvider` (JWT RS256 → endpoint OAuth, cache tới hạn − 5 phút); cả hai chạy trong `prepare()`.

**Deliverables:**

- `B/shared/push/{PushChannel,PushMessage,PushOutcome,ChannelState,PushProperties,PushConfiguration,ApnsPushChannel,ApnsJwtSigner,FcmPushChannel,FcmAccessTokenProvider,PushResponseClassifier}.java`.
- Dựng yêu cầu đúng B1.4; APNs chọn host theo môi trường, không thử chéo; FCM project id từ service account.
- `prepare()`: thiếu biến/tệp → `NOT_CONFIGURED`; khoá đọc không được, ký JWT lỗi, OAuth trả 400/401 → `CONFIG_ERROR` (cảnh báo theo kênh); OAuth không tới được, 5xx, timeout → `TEMPORARILY_UNAVAILABLE`.
- Bảng phân loại B1.5; `Retry-After` dạng giây và ngày HTTP, âm/không đọc được → bỏ.
- Log cảnh báo chuẩn hoá (kênh, mã thông báo, HTTP, reason), không token, không thân. `.env.example` thêm 5 tên biến; khối `thi360.push` (base URL ghi đè được để test).

**Owned paths:** `B/shared/push/**`; `R/application.yml` (khối `thi360.push`, trừ `worker`); `.env.example`; `TJ/shared/push/**`.

**Out of scope:** hàng việc, thử lại (T4); đọc token (T2); khoá thật; ALPN/TLS thật.

**Acceptance:**

- AC-1: ĐT 12, ĐT 13, ĐT 20 (đỏ trước) — bảng phân loại B1.5 đủ từng dòng cho hai nền tảng: APNs 410 `Unregistered`/`ExpiredToken` và 400 `BadDeviceToken` → `TokenInvalid` (410 với reason khác → `PAYLOAD_REJECTED`); 403, `BadTopic`… → `CHANNEL_CONFIG`; 413, 404, 405, reason lạ → `PAYLOAD_REJECTED`; 429, 5xx, timeout, kết nối → `Retry`; FCM `UNREGISTERED` → `TokenInvalid`; `INVALID_ARGUMENT` chỉ `message.token` → `TokenInvalid`, chỉ `message.android.notification.title`/không chi tiết/lẫn → `PAYLOAD_REJECTED`; `SENDER_ID_MISMATCH`, 401, 403 → `CHANNEL_CONFIG` — evidence: `PushResponseClassifierTest`.
- AC-2: ĐT 18, ĐT 21, ĐT 23 — APNs tới máy chủ giả: header B1.4, JWT ES256 kiểm được bằng khoá công khai test, đi HTTP/2 (Tomcat nhúng h2c, `request.getProtocol() = "HTTP/2.0"`), `development`/`production` tới hai host giả khác nhau, thân chỉ có `aps`, `notificationId`, `kind`; FCM: `android.notification.tag`, `channel_id`, `data` chỉ `notificationId`, `kind`, không `webpush`, `apns`, `collapse_key`; tiếng Việt và emoji nguyên văn — evidence: `ApnsPushChannelIT`, `FcmPushChannelIT`.
- AC-3: ĐT 20 — 503 `Retry-After: 120`, 429 ngày HTTP → `Retry` đúng thời lượng; treo quá hạn I/O → `Retry` — evidence: `ApnsPushChannelIT`, `FcmPushChannelIT`.
- AC-4: ĐT 13 — `prepare()`: thiếu cấu hình → `NOT_CONFIGURED`; OAuth 400/401 hoặc khoá hỏng → `CONFIG_ERROR`, endpoint push nhận 0 yêu cầu; OAuth không tới được → `TEMPORARILY_UNAVAILABLE`; token OAuth lấy một lần cho nhiều yêu cầu (đếm riêng hai endpoint) — evidence: `FcmPushChannelIT`, `ApnsPushChannelIT`.
- AC-5: §7, §9 — thiếu biến: ứng dụng khởi động, một cảnh báo; log mọi ca không chứa token mốc, nội dung khoá, đường dẫn khoá; `.env.example` đủ 5 tên, không giá trị — evidence: `PushConfigurationTest`, `PushLogRedactionIT`, `EnvExampleTest`.

**Impact outside the task:**

- Khởi động khi không có biến push → `BE-IT OpenApiExportIT` xanh [owner: this task]
- Khối cấu hình dùng chung → `BE-UT PushConfigurationTest` [owner: this task]

**Test plan:**

- AC-1: `PushResponseClassifierTest`, unit (bảng tham số), `BE-UT PushResponseClassifierTest`; red: `PushResponseClassifierTest#apns410UnregisteredIsTokenInvalid` (commit đỏ: classifier trả `Retry` mọi lúc → assert `TokenInvalid` đỏ)
- AC-2: `ApnsPushChannelIT`, `FcmPushChannelIT`, IT với máy chủ giả, khoá sinh trong test, `BE-IT ApnsPushChannelIT,FcmPushChannelIT`
- AC-3: `ApnsPushChannelIT`, `FcmPushChannelIT`, `BE-IT ApnsPushChannelIT,FcmPushChannelIT`
- AC-4: `FcmPushChannelIT`, `ApnsPushChannelIT`, `BE-IT FcmPushChannelIT,ApnsPushChannelIT`
- AC-5: `PushConfigurationTest`, `EnvExampleTest`, unit, `BE-UT PushConfigurationTest,EnvExampleTest`; `PushLogRedactionIT`, `BE-IT PushLogRedactionIT`
- Regression: `BE-COMPILE`; `BE-MOD`; `BE-IT OpenApiExportIT`.
- Risk tests: đỏ trước (A6.2), một ca `red:` ở AC-1. Biên: token 4096 ký tự đi nguyên.
- Test data: khoá, service account giả sinh bằng `KeyPairGenerator`.
- Not tested: APNs/FCM thật, ALPN/TLS thật (mục "Triển khai" của PR cuối).

**Design / references:** đặc tả §2 (APNs, FCM); `B/shared/mail/{SmtpMailTransport,MailFailure}.java`.

## T4 · Hàng việc push và worker gửi

**Spec:** R-4 (ĐT 17–24), R-2 (ĐT 10 kiểm trước mỗi lần gửi, ĐT 11, ĐT 12, ĐT 13 áp dụng), R-9 (ĐT 46 lý do, lần thử), D-3, D-9.

**Lane owner:** lead (focus: worker, đồng thời)

**Domain shape:**

- Entity `PushJob`; `PushJobStore` (lấy theo suất, CAS lần thử, CAS kết quả, quét).
- `PushJobEnqueuer implements StudentNotificationListener` (P-10); `PushDispatcher` (P-13); `PushTemplates.render(kind, locale, examName)` theo bảng ĐT 18.

**Deliverables:**

- `N/push/**`: entity, store, enqueuer (`@Component` không gắn profile, có cả khi chỉ chạy `api`), dispatcher có `runOnce()` (một vòng đồng bộ, dùng cho test), `PushWorker` (`@Profile("worker")`, bộ lập lịch riêng như `MailSchedulerRegistrar`, `thi360.push.worker.poll-delay` 2 s theo P-13 (chỉ khi còn suất mà không có việc), cờ `thi360.push.worker.scheduling-enabled` mặc định `true`; `backend/src/test/resources/application-test.yml` đặt `false` như `thi360.reporting.export.scheduling-enabled` (`:8-11`); chỉ `PushThroughputPerfIT` bật lại bằng `@TestPropertySource`, kèm `@DirtiesContext(classMode = AFTER_CLASS)`), `PushRetrySchedule` (B1.5), `PushTemplates` vi/en; số đo `thi360_push_jobs_total{platform,outcome}`, `thi360_push_pending`.
- Enqueue: `activeTargets(userIds)` → insert lô `push_job` (`ON CONFLICT DO NOTHING`, `deadline_at = now() + 1 giờ` của giao dịch).
- Vòng gửi, áp kết quả, quét: đúng P-13. `Accepted` → `ACCEPTED`; `TokenInvalid` → CAS kết quả rồi `invalidateRejectedToken`, `FAILED TOKEN_INVALID`; `Failed(r)` → `FAILED r` (+ cảnh báo với `CHANNEL_CONFIG`); `Retry` → lịch B1.5 hoặc `RETRIES_EXHAUSTED`/`DEADLINE_EXCEEDED`.
- ANNOUNCEMENT nguyên văn (ĐT 19); hệ thống theo mẫu với `Deliverable.locale`.
- Khối `thi360.push.worker`.

**Owned paths:** `N/push/**`; `R/application.yml` (khối `thi360.push.worker`); `backend/src/test/resources/application-test.yml` (khoá `thi360.push.worker.scheduling-enabled`); `TJ/notification/push/**`.

**Out of scope:** kênh HTTP (T3); đăng ký (T2); bộ ghi (T1); lần gửi (T5, T6).

**Acceptance:**

- AC-1: ĐT 17, ĐT 22, ĐT 40 (đỏ trước) — ngữ cảnh ứng dụng chỉ `api` (`PushEnqueueIT` dùng `@ActiveProfiles(value = {"api", "test"}, inheritProfiles = false)`, assert không có bean `PushWorker`) có đúng một `StudentNotificationListener` là enqueuer; chấm điểm ra `ESSAY_GRADED` cho học viên 2 đăng ký: đúng 2 việc, commit cùng dòng chuông; ghi lại cùng `source_key`: không việc mới; không đăng ký: 0 việc, chuông có dòng; kênh giả lỗi mọi lần: chuông và lần gửi admin không đổi; **câu chèn việc thất bại** (spy store ném `DataIntegrityViolationException` sau khi chèn việc đầu): không dòng chuông, không việc nào, luồng chấm trả lỗi; chấm lại sau đó: đúng 1 dòng, 2 việc (Q-6) — evidence: `PushEnqueueIT`.
- AC-2: ĐT 18, ĐT 19 — bốn loại × vi/en theo bảng (gồm `ESSAY_REGRADED`); trong cùng lô học viên `vi`, `en`, mặc định; không điểm, `rejectReason`, `attemptId`, email; ANNOUNCEMENT nguyên văn — evidence: `PushTemplatesTest`, `PushContentIT`.
- AC-3: ĐT 10, ĐT 11 (đỏ trước) — đăng ký active, phiên không còn trong Redis, kênh `READY`, `runOnce()`: `FAILED SESSION_ENDED`, `attempts` giữ 0; sau ca PUT muộn của T2 AC-4, cho cả bốn ô (DELETE mất / đã commit × I2 còn active / B đã đăng xuất), tạo tin mới cho A (và cho B khi I2 còn active): kênh giả không nhận tin nào của A trên X; sau ca PUT quá tuổi của T2 AC-4 (I1 bị 409, I2 giữ X), tạo tin cho A và B: kênh giả chỉ nhận tin của B trên X; cùng một lô một sid chết và một sid sống (PostgreSQL + Redis thật, không mock SPI): `runOnce()` kết thúc trong 10 s, việc chết `FAILED SESSION_ENDED` với 0 yêu cầu, đăng ký cũ inactive sau bước sau commit, việc sống được gửi; PUT của phiên mới cùng bản cài commit giữa commit giao dịch gửi và `invalidateIfSessionEnded` (latch) → đăng ký mới không bị vô hiệu; việc lỗi tạm lần 1, rồi phiên bị xoá: `runOnce()` kế không gọi kênh, `SESSION_ENDED`, `attempts = 1`; tài khoản bị khoá: `ACCOUNT_INACTIVE`, `attempts = 1`; dừng dispatcher sau khi giữ việc, trước giao dịch resolve + CAS (latch), rồi lần lượt: B nhận bản cài cùng token và commit → 0 yêu cầu, `REGISTRATION_CHANGED`, `attempts` không tăng, đăng ký của B không bị vô hiệu; khoá tài khoản A commit → 0 yêu cầu, `ACCOUNT_INACTIVE`; PUT của B bắt đầu **trong lúc** giao dịch resolve + CAS đang giữ khoá dòng → PUT chờ tới khi worker commit (yêu cầu đó đã được cho phép, P-13) — evidence: `PushDispatchIT`, `PushDispatchConcurrencyIT`.
- AC-4: ĐT 12, ĐT 13, ĐT 46 — `TokenInvalid` cho việc v1 khi đăng ký đã v2: v2 active, `FAILED TOKEN_INVALID`; push trả 401/403: 1 lần thử, `CHANNEL_CONFIG`, không vô hiệu đăng ký; kênh `CONFIG_ERROR` ở `prepare()`: việc `CHANNEL_CONFIG`, 0 lần thử, endpoint push nhận 0 yêu cầu; `TEMPORARILY_UNAVAILABLE`: việc giữ `PENDING`, 0 lần thử; `NOT_CONFIGURED`: chờ tới hạn rồi `CHANNEL_DISABLED`, 0 lần thử; xuyên adapter thật (T3) → worker → DB, đếm riêng hai endpoint — evidence: `PushDispatchIT`.
- AC-5: ĐT 20 — kênh luôn `Retry`: đúng 5 yêu cầu rồi `RETRIES_EXHAUSTED`, một dòng log kết thúc; khoảng cách không nhỏ hơn lịch; `Retry-After` 30 phút sau lần 3: không gọi sớm; lần kế vượt hạn: `DEADLINE_EXCEEDED`, log; chết sau khi kênh giả **đã nhận** yêu cầu thứ 5: quét sau hạn giữ → `RETRIES_EXHAUSTED`, tổng 5 yêu cầu; chết sau CAS lượt 5, **trước** I/O: quét → `RETRIES_EXHAUSTED`, tổng 4 yêu cầu; việc `attempts = 5` không bao giờ được CAS thêm (không lỗi CHECK, không yêu cầu thứ 6); một `Retry` rồi phiên mất / kênh `CONFIG_ERROR`: `FAILED`, `attempts` giữ 1; việc đang giữ không bị quét — evidence: `PushRetryIT`.
- AC-6: ĐT 21 — hai worker trên 1.000 việc: mỗi việc đúng một yêu cầu; worker A giữ việc (latch trong kênh giả, `MutableClock` đẩy qua `lease_until`), B lấy lại và gửi: phản hồi muộn của A không ghi được (claim khác), không vô hiệu token; `Accepted` mà hai lần ghi kết quả đầu bị ép lỗi tạm: lần ba ghi được, tổng 1 yêu cầu, không gọi lại HTTP; mất kết quả **hai lần liên tiếp** (ghi lỗi tới hết hạn giữ): mỗi lần lấy lại không sớm hơn `next_attempt_at` đã ghi lúc CAS (qua hạn giữ nhưng chưa đủ giãn cách thì chưa gửi), lần ba lưu được `ACCEPTED`, tổng 3 yêu cầu, không yêu cầu nào sau khi đã lưu (giới hạn Q-10); 64 yêu cầu đang bay (latch kênh giả), trả một suất → lô kế được lấy không chờ `poll-delay` (< 2 s); ghi kết quả lỗi tạm tới giây 20 sau CAS, worker B ở giây 16 không lấy lại việc đó (claim còn hiệu lực dù `next_attempt_at` đã qua); cùng một thông báo, máy A `Accepted` một lần, máy B `Retry` tới hết hạn: A không bị gửi lại, số liệu từ 1/1/0 thành 1/0/1 — evidence: `PushDispatchConcurrencyIT`, `PushRetryIT`, `PushDispatchIT`.
- AC-7: ĐT 24 — `BE-PERF` qua bộ lập lịch thật, hai kênh giả (iOS, Android) trễ 20 ms: 10.000 dòng chuông hệ thống, 12.000 đăng ký chia hai nền tảng, thêm 500 việc thử lại đến hạn giữa chừng; giờ commit từng dòng lấy bằng `TransactionSynchronization.afterCommit` của listener test, giờ yêu cầu đầu tiên theo `notificationId` ở kênh giả; mỗi dòng có đích ≤ 60 s (p100); thiếu mẫu nào là đỏ; in p50/p95/max theo nền tảng; chạy một mình trong một lệnh, context có lịch đóng sau lớp — evidence: `PushThroughputPerfIT`.
- AC-8: ĐT 46, §9 — mọi `FAILED` có lý do trong tập, `ACCEPTED` không; `attempts` chỉ tăng ở CAS ngay trước yêu cầu tới endpoint push (B1.5) và không bị đặt lại; log, số đo, bảng không token — evidence: `PushDispatchIT`, `PushLogNoTokenIT`.
- AC-9: ĐT 10, ĐT 20, ĐT 21, ĐT 24 — **bất biến gửi P-13** (giữ nguyên), một lớp tham số hoá qua các điểm worker A có thể chờ; B chạy một vòng `runOnce()` trên kết nối riêng, kết quả kiểm theo trạng thái dòng; không chờ tín hiệu "B đã gửi" khi A còn giữ khoá ghi. (a) trước giao dịch resolve và (b) trong `resolveForSend` (spy SPI chờ khoá/Redis; A chưa khoá dòng việc): đẩy `MutableClock` qua `lease_until` và tới `next_attempt_at`, B lấy lại và gửi (1 yêu cầu), thả A: CAS của A 0 dòng, A không phát, claim của B không bị ghi đè; lặp với đồng hồ qua `deadline_at`: B không lấy (câu lấy có `deadline_at > :now`), quét của B kết thúc việc; sau vòng B kiểm trạng thái cuối `FAILED DEADLINE_EXCEEDED`, `claim_token IS NULL`, A không phát, tổng 0. (c) sau CAS, trước commit (spy `PushJobStore`; A giữ khoá ghi dòng việc): đẩy đồng hồ qua `lease_until − 15 s`, B chạy một vòng và bỏ qua dòng đang khoá (`SKIP LOCKED`, 0 yêu cầu); thả A commit trước: A kiểm bất biến, không phát; sau đó đẩy qua `lease_until` và tới `next_attempt_at` đã ghi rồi cho B chạy lại: còn hạn gửi → đúng 1 yêu cầu của B; đã qua `deadline_at` → tổng 0, việc `FAILED DEADLINE_EXCEEDED`. (c2) kiểm riêng `SKIP LOCKED` (không chạy quét, không chờ B gửi): A giữ khoá ghi sau CAS; đồng hồ đã qua `lease_until`, việc của A còn hạn và tới `next_attempt_at`; **sau khi** A đã giữ khoá, tạo một việc đối chứng cùng nền tảng; theo dữ liệu đã commit chỉ có đúng hai việc đủ điều kiện; gọi trực tiếp câu lấy của `PushJobStore` trên kết nối B với **hai suất** trước khi thả A: trong 5 s B trả về đúng một ID là việc đối chứng (bỏ `SKIP LOCKED` thì B phải chờ khoá của A và ca đỏ). (d) trong `invalidateIfSessionEnded` (latch), lô một SID chết và một SID sống: việc sống đã phát `send()` và lưu `ACCEPTED` khi bước dọn vẫn bị chặn; B chạy một vòng, không gửi; tổng đúng 1 yêu cầu. (e) giữ **sau** khi CAS kết quả `ACCEPTED` đã commit (trước khi trả suất), đẩy qua `lease_until`, B chạy một vòng: không yêu cầu thêm, tổng 1; ca cố ý làm mất kết quả (ghi lỗi tới hết hạn giữ) thuộc AC-6 và giới hạn Q-10, không thuộc ca này. Mọi nhánh: không yêu cầu nào sau khi `ACCEPTED` đã lưu hay sau `deadline_at`. `40P01` giả ở (b): lô nhả giữ, `attempts` không đổi, 0 yêu cầu, vòng sau gửi được. Điểm chờ dựng bằng spy trên bean thật và kênh giả, không thêm hook vào mã sản phẩm — evidence: `PushSendInvariantIT`.

**Impact outside the task:**

- Bốn luồng tạo thông báo hệ thống giờ có listener thật → `BE-IT EssayGradedNotificationIT,AppealFlowIT,StaffRegradeIT` xanh [owner: this task]
- Bộ lập lịch dùng chung với thư, outbox → `BE-IT PushWorkerIT,MailWorkerIT`; `BE-UT OutboxRelayTests` (dưới khoá IT) xanh [owner: this task]
- Ranh giới module → `BE-MOD` xanh [owner: this task]

**Test plan:**

- AC-1: `PushEnqueueIT`, IT, `BE-IT PushEnqueueIT`; red: `PushEnqueueIT#gradingCreatesOneJobPerActiveDevice` (đăng ký dựng bằng SQL; commit đỏ: enqueuer là bean rỗng → assert "2 việc" nhận 0)
- AC-2: `PushTemplatesTest`, unit, `BE-UT PushTemplatesTest`; `PushContentIT`, IT, `BE-IT PushContentIT`
- AC-3: `PushDispatchIT`, `PushDispatchConcurrencyIT`, IT, `BE-IT PushDispatchIT,PushDispatchConcurrencyIT,PushDeviceSessionIT,PushDeviceConcurrencyIT`; red: `PushDispatchIT#sessionEndedFailsWithoutAttempt` (việc + đăng ký dựng bằng SQL, phiên không có trong Redis, kênh giả ở `READY`; gọi `runOnce()`; commit đỏ: `runOnce()` rỗng → assert "`FAILED SESSION_ENDED`, `attempts = 0`" đỏ)
- AC-4: `PushDispatchIT`, IT (máy chủ giả của T3 cho cả OAuth và push), `BE-IT PushDispatchIT`
- AC-5: `PushRetryIT`, `PushDispatchIT`, IT (`MutableClock`, `OutputCaptureExtension`), `BE-IT PushRetryIT,PushDispatchIT`
- AC-6: `PushDispatchConcurrencyIT`, IT (hai dispatcher, latch, `MutableClock`), `BE-IT PushDispatchConcurrencyIT,PushRetryIT,PushDispatchIT`
- AC-7: `PushThroughputPerfIT`, perf, `BE-PERF PushThroughputPerfIT`
- AC-8: `PushDispatchIT`, `PushLogNoTokenIT`, IT, `BE-IT PushDispatchIT,PushLogNoTokenIT`
- AC-9: `PushSendInvariantIT`, IT (PostgreSQL + Redis thật, hai dispatcher trên hai kết nối thật, `MutableClock`, spy; số yêu cầu và trạng thái cuối kiểm theo từng nhánh (a)–(e), (c2) hạn 5 s cho câu lấy), `BE-IT PushSendInvariantIT,PushDispatchConcurrencyIT,PushRetryIT`
- Regression: `BE-COMPILE`; `BE-MOD`; các lệnh ở Impact.
- Risk tests: đỏ trước (A6.2), hai ca `red:` ở AC-1, AC-3. Đồng thời: AC-3, AC-6, AC-9 (bất biến gửi); replay: AC-1; lỗi SQL lập việc: AC-1.
- Test data: Testcontainers; kênh giả (bean test, đếm, kịch bản, latch); đăng ký qua `PushDeviceService` thật; phiên tạo bằng helper T2.
- Not tested: APNs/FCM thật; banner trên máy.

**Design / references:** `B/shared/mail/EmailMessageStore.java:59-110`; B1.5, P-10, P-13.

## T5 · API admin "Gửi thông báo"

**Spec:** R-7 (ĐT 34 máy chủ, ĐT 35 ước tính, ĐT 36, ĐT 37, ĐT 38), R-8 (ĐT 42 sửa/hủy), R-9 (ĐT 45, ĐT 46, ĐT 47), R-10 (ĐT 49 API), D-4, D-8, D-10, D-11.

**Lane owner:** lead (focus: backend admin)

**Domain shape:**

- Entity `Announcement` (+ `AnnouncementSelectedUser`); `Audience` sealed `AllStudents | Buyers(type, productId) | Selected(userIds)`; `Timing` sealed `Now | Scheduled(Instant)`.
- `AudienceResolver.estimate`, `AudienceResolver.resolve` (một định nghĩa P-4; T6 dùng `resolve`).
- SPI `StudentDirectory`, `ProductAudiencePort` (B1.6).

**Deliverables:**

- `N/announcement/{api,application,domain,infrastructure}`: 8 endpoint B1.3.
- Tạo qua `IdempotentCommand` (`announcement.create`): **mọi kiểm hợp lệ chạy trong supplier**; supplier trả UUID và đặt cờ request-scope `created = true`; controller trả 201 khi cờ bật, 200 khi không (lần gửi lại), luôn đọc lại `AnnouncementDetail` theo UUID ở trạng thái hiện tại. Digest trên thân chuẩn hoá (cắt khoảng trắng Unicode `\p{IsWhite_Space}` hai đầu, sắp `userIds`, NOW không kèm giờ). Gửi lại không chạy kiểm phụ thuộc thời điểm, không audit lần hai.
- Validator: code point sau cắt (tiêu đề 1–80, nội dung 1–500); giờ hẹn trong `(now, now + 30 ngày]`; NOW → `scheduled_at = now`, `timing_mode = NOW`; sản phẩm liên kết/lọc đang bán lúc tạo/sửa (Q-3); 1–200 tài khoản không trùng, đều là học viên đang hoạt động; đúng một kiểu người nhận.
- Sửa/hủy: `UPDATE … WHERE id AND status = 'SCHEDULED' AND version = ?`; 0 dòng → 409 theo B1.3 (kiểm trước validator động); lưu `estimated_count`, chụp mã/tên **sản phẩm liên kết** (B1.2); sản phẩm lọc chỉ lưu loại + mã máy, chi tiết đọc tên hiện tại qua `findAny`.
- Danh sách, chi tiết theo B1.3; `createdByName` từ `UserDirectory.findByIds` theo lô (có quản trị viên nền tảng); số liệu push đếm trên `push_job` nối `announcement_recipient` theo `notification_id` (cùng schema): `accepted`/`pending`/`failed` = số việc theo trạng thái; `recipientsWithoutDevice` = người có `notification_id` mà 0 việc.
- Audit cùng giao dịch cho tạo, sửa, hủy: người, giờ, trước/sau (tiêu đề, nội dung, liên kết, kiểu người nhận, sản phẩm lọc, danh sách `userId`, giờ hẹn, trạng thái); không token, không gói push.
- `JdbcStudentDirectory` (P-4; tìm tên hoặc email không phân biệt hoa thường); `ProductAudienceAdapter` (tìm sản phẩm đang bán theo tên hoặc mã; người mua theo P-4, SQL riêng của `commerce`). Khoá lỗi `announcement.*`; `OPENAPI` (bản web).

**Owned paths:** `N/announcement/**` (trừ `dispatch/`); `B/identity/spi/{StudentDirectory,StudentOption}.java`; `B/identity/infrastructure/JdbcStudentDirectory.java`; `B/commerce/spi/{ProductAudiencePort,SaleProduct}.java`; `B/commerce/admin/infrastructure/ProductAudienceAdapter.java`; `R/messages{,_vi,_en}.properties` (`announcement.*`); tệp sinh web; `TJ/notification/announcement/**` (trừ `dispatch/`); `TJ/commerce/admin/ProductAudienceAdapterIT.java`; `TJ/identity/JdbcStudentDirectoryIT.java`.

**Out of scope:** chạy lần gửi (T6); giao diện (T7).

**Acceptance:**

- AC-1: ĐT 34, ĐT 36 — 400 đúng ô, không dòng, không audit: tiêu đề thiếu/trắng (gồm U+00A0, U+3000)/81 (80 emoji đạt); nội dung thiếu/trắng/501 (500 đạt); giờ hẹn ≤ now, > now + 30 ngày (đúng 30 ngày đạt); sản phẩm liên kết/lọc không có hoặc ngừng bán; danh sách rỗng, 201 (200 và 1 đạt), trùng, có admin, có tài khoản khoá; hai kiểu cùng lúc; NOW đạt — evidence: `AnnouncementValidationIT`.
- AC-2: ĐT 37 (đỏ trước) — A mua X lẻ; B mua bộ Y chứa X; C hoàn toàn bộ; D đơn chưa trả; E có X qua lớp; F mua X bị khoá; G hết lượt; H admin có đơn; I voucher 100%; J mua 2 hoàn 1; K trả lại `PROCESSING`, L `WAITING_MANUAL`, M `CANCELLED`/`REVERSED`; N hai đơn (một hoàn hết); O mua 2 hoàn 1 + 1 ở hai yêu cầu `COMPLETED`. "Đã mua X" = {A, B, G, I, J, K, L, M, N}; "Đã mua Y" = {B}; "Tất cả" không gồm F, H; `POST /estimate` qua HTTP trả đúng kích thước tập `resolve` cho cả ba kiểu; tài khoản SELECTED bị khoá hoặc **xoá mềm** sau ước tính không còn trong `resolve`; tìm tài khoản theo tên và email, sản phẩm theo tên và mã — evidence: `AudienceResolverIT`, `ProductAudienceAdapterIT`, `JdbcStudentDirectoryIT`.
- AC-3: ĐT 38 — lần đầu 201; cùng khoá + cùng thân (`userIds` đổi thứ tự) gửi lại sau khi giờ hẹn qua, sau sửa, sau hủy, sau khi một tài khoản bị khoá, sau khi sản phẩm ngừng bán: 200, cùng `id`, `version` và `status` hiện tại, một audit tạo; cùng khoá khác thân: 409; thiếu khoá: 400; người tạo khác không đụng nhau; đồng thời cùng thân: một lần gửi; đồng thời khác thân: một 201, một 409 — evidence: `AnnouncementIdempotencyIT`.
- AC-4: ĐT 42 — sửa toàn bộ (gồm chuyển sang NOW) và hủy khi `SCHEDULED` đúng phiên bản: 200, v+1, audit; phiên bản cũ: 409 `ANNOUNCEMENT_STALE` (kể cả khi giờ hẹn cũng sai); `SENDING`/`SENT`: 409 `ANNOUNCEMENT_ALREADY_STARTED`; sản phẩm ngừng bán: 400 — evidence: `AnnouncementEditCancelIT`.
- AC-5: ĐT 45, ĐT 46 — 25 lần gửi: trang 1 có 20, mới nhất trước, lọc trạng thái, "dự kiến" khi chưa chốt, tên người tạo (gồm platform admin); chi tiết có khoá máy, tên, mã, email, `timing.mode` đúng sau khi sửa sang NOW; số liệu (dữ liệu chèn: 3 nhận, 2 chờ, 1 thất bại, 1 người 0 việc) = 3/2/1/1; tổng ba số = tổng việc; mã không có → 404; đổi email tài khoản đã chọn: chi tiết hiện email mới — evidence: `AnnouncementQueryIT`.
- AC-6: ĐT 47 — audit tạo/sửa/hủy đủ trường; không token; rollback không để audit — evidence: `AnnouncementAuditIT`.
- AC-7: ĐT 49 — 8 endpoint × {không quyền 403, chỉ VIEW (list/detail 200, còn lại 403), MODIFY 2xx, platform admin 2xx}; ô tìm chỉ trả học viên đang hoạt động, sản phẩm đang bán; MODIFY không cần `USER.VIEW`, `EXAM.VIEW` — evidence: `AnnouncementPermissionMatrixIT`, `EndpointPermissionCoverageTest`.

**Impact outside the task:**

- Truy vấn người mua hiện có (`GET /api/v1/admin/exams/{id}/buyers`) không bị sửa → `BE-IT BuyersIT` xanh [owner: this task]
- Ranh giới module → `BE-MOD` xanh [owner: this task]
- Kiểu web sinh lại → `TYPES @thi360/web-admin` xanh [owner: this task]

**Test plan:**

- AC-1: `AnnouncementValidationIT`, IT, `BE-IT AnnouncementValidationIT`
- AC-2: `AudienceResolverIT`, `ProductAudienceAdapterIT`, `JdbcStudentDirectoryIT`, IT (đơn, bộ, trả lại dựng bằng SQL theo `AdminOrderDetailIT`), `BE-IT AudienceResolverIT,ProductAudienceAdapterIT,JdbcStudentDirectoryIT`; red: `AudienceResolverIT#buyersOfExamFollowsCompletedReturns` (commit đỏ: `resolve` trả rỗng → assert tập {A, B, G, I, J, K, L, M, N} đỏ)
- AC-3: `AnnouncementIdempotencyIT`, IT, `BE-IT AnnouncementIdempotencyIT`
- AC-4: `AnnouncementEditCancelIT`, IT, `BE-IT AnnouncementEditCancelIT`
- AC-5: `AnnouncementQueryIT`, IT, `BE-IT AnnouncementQueryIT`
- AC-6: `AnnouncementAuditIT`, IT, `BE-IT AnnouncementAuditIT`
- AC-7: `AnnouncementPermissionMatrixIT`, IT, `BE-IT AnnouncementPermissionMatrixIT`; `BE-UT EndpointPermissionCoverageTest` (dưới khoá IT)
- Regression: `BE-COMPILE`; `BE-MOD`; `BE-IT BuyersIT`; `OPENAPI`, rồi `git diff --exit-code -- contracts/mobile/openapi-mobile.json` (mobile không đổi); commit `packages/api-client/**`; `GEN-CLEAN`; `TYPES @thi360/web-admin`.
- Risk tests: đỏ trước (A6.2), một ca `red:` ở AC-2. Đồng thời: AC-3; quyền: AC-7.
- Test data: Testcontainers; sản phẩm mã riêng mỗi IT.
- Not tested: giao diện (T7); chạy lần gửi (T6).

**Design / references:** `B/shared/idempotency/IdempotentCommand.java:27-33,129-142`, `IdempotencyService.java:81-98`; `M/commerce/V202612111800__order_lines_and_units.sql:3-16,172-173,251-263`.

## T6 · Chạy lần gửi: hẹn giờ, chốt tập, ghi chuông theo lô, tiếp tục sau sự cố

**Spec:** R-8 (ĐT 39, ĐT 40, ĐT 41, ĐT 42 phía chạy, ĐT 43, ĐT 44), R-4 (ĐT 24 cho dòng của lần gửi), R-6 (ĐT 32 ghi `link`).

**Lane owner:** lead (focus: worker, đồng thời, tải)

**Domain shape:**

- `AnnouncementDispatcher.startDue()`, `deliverBatch(id)`, `runOnce()` (một vòng đồng bộ: một lô cho mỗi lần gửi `SENDING` còn thiếu, rồi chốt các lần gửi đến hạn), theo P-14.

**Deliverables:**

- `N/announcement/dispatch/**`: dispatcher, `AnnouncementWorker` (`@Profile("worker")`, bộ lập lịch riêng gọi `runOnce()`, nghỉ `thi360.announcement.poll-delay` 5 s chỉ khi vòng trước không có việc, cờ `thi360.announcement.scheduling-enabled` mặc định `true`, `backend/src/test/resources/application-test.yml` đặt `false`; `AnnouncementFanOutPerfIT` bật cờ này và cờ push của T4 bằng `@TestPropertySource`, kèm `@DirtiesContext(classMode = AFTER_CLASS)`); phương thức chuyển trạng thái trong `N/announcement/domain/Announcement.java`.
- `startDue`: `status = SENDING`, `version + 1`, `started_at`; `AudienceResolver.resolve` (keyset) → chèn `announcement_recipient` lô 1.000, `recipient_count`; tập rỗng → `SENT` ngay trong giao dịch này.
- `deliverBatch`: P-14; payload ANNOUNCEMENT `title`, `body`, `link {type, code}` từ cột chụp (sản phẩm ngừng bán sau khi tạo vẫn chạy, Q-3); việc push sinh qua listener (P-10).
- Khối `thi360.announcement`.

**Owned paths:** `N/announcement/dispatch/**`; `N/announcement/domain/Announcement*.java` (chỉ thêm phương thức chuyển trạng thái); `R/application.yml` (khối `thi360.announcement`); `backend/src/test/resources/application-test.yml` (khoá `thi360.announcement.scheduling-enabled`); `TJ/notification/announcement/dispatch/**`.

**Out of scope:** API admin (T5), worker push (T4); gửi lặp.

**Acceptance:**

- AC-1: ĐT 39, ĐT 40, ĐT 44, ĐT 32 (đỏ trước) — "Gửi ngay" 3 người, gọi `runOnce()` hai lần: `SCHEDULED → SENDING → SENT`, tập 3, 3 dòng, mỗi dòng có việc cho mỗi đăng ký trong cùng giao dịch; dòng có `link.code` đã chụp; tập rỗng → `SENT` 0 ngay trong `runOnce()` đầu, khởi động lại sau commit đó không còn gì để làm; sản phẩm liên kết và sản phẩm lọc ngừng bán sau khi tạo: vẫn chốt đúng người theo giao dịch mua, `link.code` giữ mã chụp; kiểu SELECTED hai người, một người bị xoá mềm sau ước tính: chỉ người còn lại có dòng và việc; không chạy trước `scheduled_at`, chạy ở vòng đầu sau đó — evidence: `AnnouncementDispatchIT`.
- AC-2: ĐT 41 — 1.200 người, lỗi giả ở lô 2, rồi một worker **mới** (không truyền id) tìm lại lần gửi `SENDING` và hoàn tất: mỗi người đúng một dòng, tập không đổi dù có người mua mới sau khi chốt; hai worker song song: không trùng, không sót; worker A giữ khoá lần gửi (latch) rồi rollback; B bỏ qua lần gửi đó ở vòng bị giữ (`SKIP LOCKED`), lấy lại ở vòng sau: B không đặt `SENT` khi còn người thiếu — evidence: `AnnouncementResumeIT`, `AnnouncementDispatchConcurrencyIT`.
- AC-3: ĐT 37, ĐT 41 — kết nối test mua/khoá tài khoản ngay sau trang 1 của `resolve` (latch trong SPI test): tập bằng ảnh chụp lúc bắt đầu giao dịch; `40001` từ sửa đồng thời → không `FAILED`, vòng sau chạy với phiên bản mới — evidence: `AnnouncementDispatchConcurrencyIT`.
- AC-4: ĐT 42 — latch trong `startDue` **sau khi đọc dòng, trước khi ghi `SENDING`**: (a) sửa chạy lúc đó: sửa chờ khoá dòng rồi nhận 409 `ANNOUNCEMENT_ALREADY_STARTED`, tập theo nội dung cũ; (b) sửa giữ khoá dòng trước (latch trong giao dịch sửa), `startDue` chạy: `SKIP LOCKED` bỏ qua, vòng sau (nhả khoá) chạy với phiên bản mới hoặc không chạy nếu giờ hẹn mới ở tương lai; (c) hủy thắng: `CANCELLED`, 0 người, 0 dòng, 0 việc — evidence: `AnnouncementEditRaceIT`.
- AC-5: ĐT 39 lỗi — chốt lỗi hẳn: `FAILED` chỉ khi vẫn `SCHEDULED` cùng phiên bản (sửa thắng trước thì không ghi đè); lô gặp lỗi hẳn (spy ném lỗi SQLState `23514`) khi chưa ai tiến lên: `SENDING → FAILED` với `failure_code`, giữ `recipient_count` và dòng đã ghi; A gặp lỗi hẳn và rollback, B ghi thành công một lô (còn người thiếu), rồi lệnh ghi lỗi trễ của A chạy: 0 dòng, lần gửi vẫn `SENDING` và đi tới `SENT`; lỗi tạm (`40001`, `55P03`) ép 10 lần liên tiếp: vẫn `SENDING`, rồi hoàn tất `SENT`; câu chèn việc push lỗi tạm làm rollback cả lô, vòng sau ghi lại đủ, không trùng (Q-6); kênh push lỗi không làm lần gửi `FAILED` — evidence: `AnnouncementFailureIT`.
- AC-6: ĐT 43, ĐT 24 — `BE-PERF` 10.000 học viên có đăng ký và phiên sống (tạo bằng helper T2), hai kênh giả 20 ms, worker và bộ lập lịch thật, hai lần gửi chạy chồng nhau (lần thứ hai hẹn giờ đến hạn khi lần đầu đang gửi, cả hai phải chốt ≤ 60 s); hai kịch bản NOW và hẹn giờ: chốt không sớm hơn hạn và ≤ 60 s sau hạn/lúc tạo; mọi dòng đọc được qua `GET /me/notifications?supports=ANNOUNCEMENT` của **chính chủ** trong 5 phút; mỗi dòng có đích: yêu cầu push đầu ≤ 60 s sau commit (giờ commit theo `afterCommit`); trong `SENDING`, p95 `GET /admin/announcements` và `/{id}` ≤ 1 s (50 lần mỗi endpoint); in max từng nguồn; chạy một mình trong một lệnh, không gộp với `PushThroughputPerfIT` — evidence: `AnnouncementFanOutPerfIT`.

**Impact outside the task:**

- Worker push nhận việc từ dòng ANNOUNCEMENT → `BE-IT PushEnqueueIT,PushDispatchIT` xanh [owner: this task]
- API admin đọc khi đang gửi → `BE-IT AnnouncementQueryIT,AnnouncementEditCancelIT` xanh [owner: this task]
- Ranh giới module → `BE-MOD` xanh [owner: this task]

**Test plan:**

- AC-1: `AnnouncementDispatchIT`, IT, `BE-IT AnnouncementDispatchIT`; red: `AnnouncementDispatchIT#sendNowDeliversToAllAndMarksSent` (dữ liệu dựng bằng SQL; gọi `runOnce()` hai lần như AC-1; commit đỏ: `runOnce()` rỗng → assert "`SENT`, 3 dòng" đỏ)
- AC-2: `AnnouncementResumeIT`, `AnnouncementDispatchConcurrencyIT`, IT (hai worker, latch, hạn 30 s), `BE-IT AnnouncementResumeIT,AnnouncementDispatchConcurrencyIT`
- AC-3: `AnnouncementDispatchConcurrencyIT`, IT, `BE-IT AnnouncementDispatchConcurrencyIT`
- AC-4: `AnnouncementEditRaceIT`, IT, `BE-IT AnnouncementEditRaceIT`
- AC-5: `AnnouncementFailureIT`, `AnnouncementResumeIT`, IT, `BE-IT AnnouncementFailureIT,AnnouncementResumeIT`
- AC-6: `AnnouncementFanOutPerfIT`, perf, `BE-PERF AnnouncementFanOutPerfIT`
- Regression: `BE-COMPILE`; `BE-MOD`; các lệnh ở Impact.
- Risk tests: đỏ trước (A6.2), một ca `red:` ở AC-1. Đồng thời: AC-2, AC-3, AC-4.
- Test data: Testcontainers; học viên sinh lô bằng SQL; đơn mua bằng SQL theo `AdminOrderDetailIT`; kênh giả của T4.
- Not tested: nhiều máy chủ thật (hai worker cùng CSDL).

**Design / references:** B1.5, P-14; `AttemptDeadlineWorker`.

## T7 · Web admin "Gửi thông báo" và nhãn quyền ở trang Vai trò

**Spec:** R-7 (ĐT 34 form, ĐT 35, ĐT 38 khoá do form sinh), R-4 (ĐT 19 câu cảnh báo), R-8 (ĐT 42 màn), R-9 (ĐT 45, ĐT 46 màn), R-10 (ĐT 48 nhãn quyền trang Vai trò, ĐT 49 menu, route, nút, lối tắt).

**Lane owner:** lead (focus: web admin)

**Domain shape:**

- zod `announcementFormSchema` phản chiếu `AnnouncementRequest` (cắt khoảng trắng Unicode như máy chủ, đếm code point); `toFormValues(detail)` dùng khoá máy của chi tiết.
- TanStack `announcementKeys.{list,detail,studentOptions,productOptions,estimate}`; `pendingCreate` giữ khoá + thân đã xác nhận.

**Deliverables:**

- `WA/app/(shell)/announcements/{page.tsx,new/page.tsx,[id]/page.tsx,[id]/edit/page.tsx}`; `WA/features/announcements/**` theo `DSN/W-Admin-*`.
- Menu `announcements` nhóm `operations` (`ANNOUNCEMENT.VIEW`, lucide `Megaphone`); URL không quyền (gồm `new`, `edit` với chỉ VIEW) → `ForbiddenView`.
- Danh sách, form tạo/sửa, chi tiết theo B1.3 và `DSN/W-Admin-*`: câu cảnh báo ĐT 19 nguyên văn vi/en; ô tìm sản phẩm và tài khoản (tên + email, ≤ 200); `DateTimeField` nhập giờ Việt Nam, đổi sang instant bằng `vietnamDateTimeLocalToIso`; form không tự chặn khoảng giờ theo đồng hồ máy khách (máy chủ quyết định, 400 `fieldErrors.timing` hiện dưới ô giờ); `ConfirmDialog` hiện giờ Việt Nam bất kể múi giờ máy.
- Tạo: bấm Tạo → `estimate` → `ConfirmDialog` (số dự kiến, thời điểm) → xác nhận gửi `POST` với `Idempotency-Key` sinh một lần cho lần mở form; lỗi mạng/không rõ kết quả → "Thử lại" gửi **lại đúng khoá và thân đã xác nhận**, không ước tính lại, không mở lại hộp; 200 và 201 đều là thành công.
- Sửa: `PUT` kèm `version`, ID lấy từ chi tiết; 409 hiện đúng câu và nút tải lại; 404 → trang không tìm thấy.
- Trang Vai trò: `WA/features/rbac/messages.ts` (`KNOWN_OBJECT_CODES`, `KNOWN_PERMISSION_CODES`), khoá `rbac.objects.ANNOUNCEMENT`, `rbac.permissions.ANNOUNCEMENT_{VIEW,MODIFY}.{name,shortName}` vi/en ("Thông báo"/"Announcements"; "Xem thông báo đã gửi"/"View sent announcements"; "Gửi thông báo"/"Send announcements") theo `DSN/W-Admin-RolesAnnouncement`.
- Khoá `announcements.*`, `nav.items.announcements`; seed `RUN/seed/announcements.sql` (mỗi trạng thái một lần gửi, đặt thẳng `SENDING`/`SENT`/`FAILED`; tài khoản MODIFY, VIEW-only, không quyền; ảnh chụp với backend không bật profile `worker` để trạng thái đứng yên; danh sách rỗng chụp bằng chặn request trả trang rỗng; 409 tạo bằng một lần sửa thứ hai ở tab khác).

**Owned paths:** `WA/app/(shell)/announcements/**`; `WA/features/announcements/**`; `WA/features/rbac/messages.ts`; `WA/features/rbac/__tests__/{object-permission-picker,permissions-tab-cards}.test.tsx`; `WA/lib/navigation.ts`; `WA/lib/navigation.test.ts`; khoá `announcements.*`, `nav.items.announcements`, `rbac.*ANNOUNCEMENT*` trong `WA/messages/{vi,en}.json`; `RUN/seed/announcements.sql`.

**Out of scope:** API (T5); quyền backend (T1).

**Acceptance:**

- AC-1: ĐT 34, ĐT 19 — đồng hồ giả `2026-12-13T00:00:00Z`; form chặn tiêu đề 81 (80 emoji đạt), chỉ U+00A0, nội dung 501, danh sách rỗng/201; câu cảnh báo vi/en; không UUID; với `TZ=America/New_York`: nhập `2026-12-20 08:00` (giờ Việt Nam) gửi `2026-12-20T01:00:00Z`, hộp xác nhận hiện lại `08:00`; đồng hồ máy khách lệch 2 ngày vẫn gửi được, máy chủ trả 400 giờ hẹn thì lỗi hiện dưới ô giờ — evidence: `announcement-form.test.tsx`.
- AC-2: ĐT 35, ĐT 38 — Tạo mở `ConfirmDialog` với số từ `estimate` và thời điểm; xác nhận gửi `POST` có khoá; lỗi mạng rồi "Thử lại": cùng khoá, cùng thân, không gọi `estimate` lần hai; phản hồi 201 lần đầu và 200 sau "Thử lại" đều là thành công, cùng điều hướng tới chi tiết; không `window.confirm` — evidence: `announcement-create-flow.test.tsx`.
- AC-3: ĐT 45 — cột, "dự kiến", lọc, phân trang; rỗng, tải, lỗi — evidence: `announcement-list.test.tsx`.
- AC-4: ĐT 46, ĐT 42 (đỏ trước) — số liệu push; Sửa/Hủy chỉ khi `SCHEDULED`; sửa chỉ tiêu đề của lần gửi có liên kết, kiểu "Đã mua", và kiểu "Tài khoản chọn" 25 người (phản hồi ô tìm cố định 20 kết quả): `PUT` giữ đúng `productId`, 25 `userIds`, `version`; hủy gửi `version`; hai câu 409; 404 — evidence: `announcement-detail.test.tsx`.
- AC-5: ĐT 49 — không quyền: menu ẩn, URL `ForbiddenView`; chỉ VIEW: menu hiện, nút ẩn, `new`/`edit` → `ForbiddenView`; MODIFY, platform admin: đủ; lối tắt dashboard (sinh từ `NAVIGATION`, `dashboard-view.tsx:45-52`, nhánh không vào OperationsDashboard): dùng `NAVIGATION` thật với phiên chỉ có `ANNOUNCEMENT.VIEW` → có mục Thông báo, nhãn và mô tả vi/en; không quyền → không có; mục cũ không đổi — evidence: `announcement-permissions.test.tsx`, `navigation.test.ts`.
- AC-6: ĐT 48 nhãn — ô chọn quyền hiện đối tượng "Thông báo"/"Announcements" với mức Xem/Sửa, chọn Sửa tự kéo Xem; thẻ quyền hiện hai tên vi/en — evidence: `object-permission-picker.test.tsx`, `permissions-tab-cards.test.tsx`.
- AC-7: Khớp `DSN/W-Admin-*`; đủ ma trận — evidence: `WEB-SHOT @thi360/web-admin announcements` các case: danh sách có dữ liệu, danh sách rỗng (chặn request trả trang rỗng), đang tải, lỗi, form tạo, `ConfirmDialog`, chi tiết mỗi trạng thái, sửa, 409, 403 (VIEW vào `new`), 404, trang Vai trò.

**Impact outside the task:**

- Menu admin dùng chung → `WA src/lib/navigation.test.ts` xanh [owner: this task]
- Tệp chữ (cặp khoá) → `WA src/messages` xanh [owner: this task]
- Trang Vai trò hiện có → `WA src/features/rbac/__tests__/object-permission-picker.test.tsx src/features/rbac/__tests__/permissions-tab-cards.test.tsx` xanh [owner: this task]
- Shell và dashboard dùng `NAVIGATION` → `WA src/features/shell/shell.test.tsx src/features/dashboard/dashboard.test.tsx` xanh [owner: this task]
- Kiểu sinh → `TYPES @thi360/web-admin` xanh [owner: this task]

**Test plan:**

- AC-1: `announcement-form.test.tsx`, component, `WA src/features/announcements/__tests__/announcement-form.test.tsx`
- AC-2: `announcement-create-flow.test.tsx`, component (giả `fetch` theo mẫu repo), `WA src/features/announcements/__tests__/announcement-create-flow.test.tsx`
- AC-3: `announcement-list.test.tsx`, `WA src/features/announcements/__tests__/announcement-list.test.tsx`
- AC-4: `announcement-detail.test.tsx`, component (kiểm payload `PUT` thật qua `fetch` giả, ô tìm chỉ trả 20, giữ `version`, liên kết và `productId` của kiểu "Đã mua" ở ca riêng), `WA src/features/announcements/__tests__/announcement-detail.test.tsx`; red: `WA src/features/announcements/__tests__/announcement-detail.test.tsx -t 'toFormValues keeps 25 selected users'` (test thuần: chi tiết SELECTED 25 mã cố định → `toFormValues(detail)` → đúng tập 25; commit đỏ: `toFormValues` trả mặc định rỗng → assert đỏ)
- AC-5: `announcement-permissions.test.tsx`, `navigation.test.ts`, `WA src/features/announcements/__tests__/announcement-permissions.test.tsx src/lib/navigation.test.ts` (`dashboard.test.tsx` dùng cây giả, chỉ chạy như hồi quy, không sửa)
- AC-6: `WA src/features/rbac/__tests__/object-permission-picker.test.tsx src/features/rbac/__tests__/permissions-tab-cards.test.tsx`
- AC-7: `WEB-SHOT @thi360/web-admin announcements …` (seed `RUN/seed/announcements.sql`); `WA src/messages`
- Regression: `WA src/lib/navigation.test.ts src/messages src/features/rbac/__tests__/object-permission-picker.test.tsx src/features/rbac/__tests__/permissions-tab-cards.test.tsx src/features/shell/shell.test.tsx src/features/dashboard/dashboard.test.tsx`; `TYPES @thi360/web-admin`.
- Risk tests: đỏ trước (A6.2), một ca `red:` ở AC-4. Thử lại cùng khoá: AC-2. Quyền: AC-5 ba mức + platform admin.
- Test data: giả `fetch` theo B1.3; seed SQL cho ảnh.
- Not tested: chạy lần gửi thật (T6); lưu DB (T5 IT).

**Design / references:** `DSN/W-Admin-AnnouncementList.dc.html`, `DSN/W-Admin-AnnouncementForm.dc.html`, `DSN/W-Admin-AnnouncementConfirm.dc.html`, `DSN/W-Admin-AnnouncementDetail.dc.html`, `DSN/W-Admin-RolesAnnouncement.dc.html`; `WA/features/rbac/components/object-permission-picker.tsx:52-68,347,374`; `permissions-tab.tsx:350-362`.

## T8 · Chuông web học viên hiển thị thông báo admin

**Spec:** R-6 (ĐT 30 khai báo, ĐT 31, ĐT 32 phần web), R-5 (ĐT 26 trên web), D-13.

**Lane owner:** lead (focus: web học viên)

**Domain shape:**

- Kiểu `StudentNotificationView` sinh (union theo `kind`); `formatNotificationCopy` nhánh `ANNOUNCEMENT`; kiểu cục bộ trong `api.ts` viết lại theo union.

**Deliverables:**

- `WS/features/notifications/api.ts`, `use-unread-count.ts`: `supports=ANNOUNCEMENT` ở list, unread-count, read-all; giữ `UNREAD_COUNT_POLL_INTERVAL_MS = 60_000` (D-13).
- `notification-bell.tsx` theo `DSN/W-Student-BellAnnouncement`: dòng ANNOUNCEMENT (nhãn, tiêu đề, đoạn đầu 2 dòng, thời gian); hộp chi tiết (`Dialog`, `whitespace-pre-line`); "Xem bài thi" → `/exams/${encodeURIComponent(code)}` cho cả EXAM và BUNDLE; mở hộp gọi `read` một lần khi chưa đọc; dòng hệ thống giữ link kết quả.
- `format.ts`; khoá `notifications.*` vi/en; seed `RUN/seed/bell.sql` (chèn thẳng `attempt.student_notification`: một dòng hệ thống, một ANNOUNCEMENT EXAM, một BUNDLE).

**Owned paths:** `WS/features/notifications/**`; khoá `notifications.*` trong `WS/messages/{vi,en}.json`; `RUN/seed/bell.sql`.

**Out of scope:** Web Push (D-12); SSE (UNI-3292); app; `/exams/[code]`.

**Acceptance:**

- AC-1: ĐT 30, D-13 — mọi lời gọi chuông có `supports=ANNOUNCEMENT`; hằng poll là 60.000 và hook dùng hằng đó khi không truyền tham số — evidence: `notification-bell.test.tsx`.
- AC-2: ĐT 31 — dòng: nhãn, tiêu đề, đoạn đầu, thời gian; hộp: nội dung đầy đủ giữ xuống dòng; `<b>x</b>` nguyên văn — evidence: `notification-bell.test.tsx`.
- AC-3: ĐT 32 — có `link` (EXAM và BUNDLE; mã có `/`, khoảng trắng, `#`) thì nút trỏ đúng URL mã hoá; không `link` thì không nút — evidence: `notification-bell.test.tsx`.
- AC-4: ĐT 26 — mở tin chưa đọc gọi `read` một lần, số chưa đọc giảm một; mở lại không gọi — evidence: `notification-bell.test.tsx`.
- AC-5: Khớp `DSN/W-Student-BellAnnouncement`; đủ ma trận — evidence: `WEB-SHOT @thi360/web-student bell` (chuông đóng, mở có ba dòng, hộp chi tiết, rỗng với tài khoản seed không có thông báo, lỗi tải).

**Impact outside the task:**

- Dòng hệ thống trên chuông → `WS src/features/notifications` ca cũ xanh [owner: this task]
- Vị trí và ẩn/hiện chuông trong header → `WS src/components/student-header.test.tsx` xanh [owner: this task]
- Kiểu sinh mới (dòng hoãn của T1) → `TYPES @thi360/web-student` xanh [owner: this task]

**Test plan:**

- AC-1: `notification-bell.test.tsx`, component, `WS src/features/notifications`
- AC-2: `notification-bell.test.tsx`, `WS src/features/notifications`
- AC-3: `notification-bell.test.tsx`, `WS src/features/notifications`
- AC-4: `notification-bell.test.tsx`, `WS src/features/notifications`
- AC-5: `WEB-SHOT @thi360/web-student bell …` (seed `RUN/seed/bell.sql`); `WS src/messages`
- Regression: `WS src/features/notifications src/messages src/components/student-header.test.tsx`; `TYPES @thi360/web-student`.
- Risk tests: chèn markup (AC-2); mã hoá (AC-3); đọc không lặp (AC-4).
- Test data: giả `fetch` theo fixture `contracts/mobile/api/me-notifications-*` của T1.
- Not tested: sản phẩm ngừng bán (không đổi).

**Design / references:** `DSN/W-Student-BellAnnouncement.dc.html`; `WS/features/notifications/format.ts:52-111`.

## T9 · App Android: push FCM, đăng ký, xin quyền, mở đúng màn, thông báo admin

**Spec:** R-1 (ĐT 1–5 phía app), R-2 (ĐT 8, ĐT 10 phía app), R-3 (ĐT 14–16), R-4 (ĐT 21 tag khi app tự hiện), R-5 (ĐT 25–29), R-6 (ĐT 30–32), §7 build Android, §9, D-13.

**Lane owner:** lead (focus: Android)

**Domain shape:**

- `InstallationIdStore` (P-8), `PushPermissionState` (`NotDetermined | Granted | Deferred | Denied`), `PushRegistrationCoordinator` (một hàng đợi tuần tự theo bản cài; kết quả của phiên cũ bị bỏ khi phiên đổi; lệnh chưa rõ kết quả lưu bền theo P-8 và được nạp lại trước mọi quyết định PUT/DELETE khi khởi động).
- `PendingNotificationTap` (chỉ `notificationId`, cái sau cùng thắng); `NotificationItem` sealed `System | Announcement`.

**Deliverables:**

- Gradle theo P-6 (`BuildConfig.FIREBASE_*`, `PUSH_ENABLED`; không có cấu hình / tệp không có / JSON hỏng → tắt, một dòng Gradle `thi360.push: disabled (missing-config|missing-file|parse-error)`; hợp lệ → `thi360.push: enabled`; không in nội dung tệp); manifest gỡ `FirebaseInitProvider`, thêm `POST_NOTIFICATIONS`, `Thi360MessagingService` (`onNewToken` → PUT; `onMessageReceived` foreground → tự hiện `NotificationCompat` bằng cặp `(tag = notificationId, id = 0)` như banner nền của SDK (B1.4), `PendingIntent` riêng theo `notificationId` (requestCode khác nhau, extras mang mã), kênh `thi360_notifications`, tải lại số chưa đọc ngay); tạo kênh lúc khởi động; loại kho mã bản cài khỏi hai XML sao lưu.
- `AND/core/push/**`: `FirebaseInitializer`; coordinator: khi bật và có quyền, mỗi khởi động lạnh và về foreground lấy token hiện tại (`FirebaseMessaging.getToken`) và PUT khi token khác, **phiên khác** (sau đăng nhập/phục hồi phiên) hoặc chưa có đăng ký cho phiên này; mỗi lệnh ghi mới (PUT hoặc DELETE) tăng `sequence` lưu cùng mã bản cài (B1.3), gửi lại vì mất phản hồi dùng lại số cũ; 409 `PUSH_DEVICE_STALE` → bỏ (đã có PUT mới hơn, hoặc yêu cầu quá tuổi P-16); lần bật quyền / khởi động lạnh / về foreground sau, chưa có đăng ký cho phiên này → PUT với `sequence` mới; đổi tài khoản → PUT; quyền vừa tắt → DELETE. PUT chưa rõ kết quả (mất phản hồi) được giữ trong hàng đợi; khi cần DELETE mà còn PUT chưa rõ (kể cả PUT đầu tiên chưa có phiên bản): gửi lại PUT đó cùng số, cùng thân, cùng phiên để biết phiên bản, rồi DELETE với số mới; mất mạng thì giữ ý định hủy khi phiên còn; logout không chờ quá 5 s; không phát lại lệnh của phiên A bằng phiên B. Lệnh chưa rõ kết quả lưu bền (P-8) nên áp dụng cả sau khi app bị đóng và mở lại cùng phiên.
- Màn giải thích (Android 13+) theo `DSN/A-PushPrime`; Android ≤ 12 không hỏi, đăng ký nếu thông báo app bật.
- `SessionManager` (`AND/core/session/SessionManager.kt:479-513`): DELETE (chờ ≤ 5 s, qua hàng đợi coordinator) trước khi dọn cục bộ; giữ mã bản cài và cờ.
- `InboundLinkRouter`, `MainActivity`: giữ `notificationId` qua khởi động lạnh, khoá, đăng nhập lại, đổi mật khẩu bắt buộc; `GET /me/notifications/{id}` chỉ sau đủ cổng; hệ thống → kết quả đúng `attemptId` (`MyExamsRoutes.kt:275-284`), ANNOUNCEMENT → chi tiết đúng tin (đánh dấu đọc một lần, mở lại không đánh dấu nữa); 404 (của người khác/không có) → danh sách thông báo + câu ĐT 27, không đánh dấu; lỗi mạng/timeout → **giữ màn hiện tại**, báo lỗi + "Thử lại" gọi lại GET (ĐT 28).
- `AND/feature/notifications/**` (`supports`, dòng, `AnnouncementDetailScreen` theo `DSN/A-NotificationDetail`; "Xem bài thi" mở `WEB_BASE_URL/exams/<mã mã hoá>`, lỗi → báo); `AccountScreen` dòng "Thông báo" theo `DSN/A-AccountNotifications`.
- Chuỗi vi/en; `apps/android/README.md` cách cấp biến (không giá trị).

**Owned paths:** `apps/android/app/build.gradle.kts`; `apps/android/gradle/libs.versions.toml`; `apps/android/app/gradle.lockfile`; `apps/android/app/src/main/AndroidManifest.xml`; `ANDR/xml/{backup_rules,data_extraction_rules}.xml`; `AND/MainActivity.kt`; `AND/Thi360Application.kt`; `AND/core/push/**`; `AND/core/session/SessionManager.kt`; `AND/feature/notifications/**`; `AND/feature/account/**`; `AND/shell/**`; `ANDR/values{,-en}/strings_{notifications,account,push}.xml`; `ANDT/**` (lớp ở Test plan, B4); `apps/android/app/src/test/snapshots/**` (ảnh của lớp mới và đúng các method B4 cho ghi lại); `ANDT/ManifestTest.kt` (B4); `apps/android/README.md`.

**Out of scope:** iOS; phát hành; tệp Firebase thật.

**Acceptance:**

- AC-1: §7, §9 — `AND-BUILD` lượt 1 (không biến), 2 (đường dẫn không có), 3 (JSON hỏng): build qua, manifest hợp nhất không có `FirebaseInitProvider`, `PUSH_ENABLED = false`, `FirebaseInitializer` không gọi SDK, coordinator không lấy token/PUT/hỏi quyền; lượt 4 (chỉ biến môi trường, JSON giả): `BuildConfig` đúng giá trị tệp giả, khởi tạo đúng một lần — dòng log Gradle đúng lý do từng lượt; APK lượt 4 không chứa `google-services.json` hay tệp JSON đầu vào; dev và demo đều build — evidence: `AND-BUILD` (`FirebaseConfigTest`, `FirebaseInitializerTest` mỗi lượt).
- AC-2: ĐT 1–4, ĐT 16 — có phiên + quyền + token → PUT `ANDROID` không môi trường, lưu phiên bản; khởi động lạnh, token sẵn có nhưng chưa có đăng ký cho phiên này → lấy token hiện tại, PUT; khởi động lạnh đã có đăng ký cùng phiên và cùng token → không PUT; token về trước phiên → PUT sau đăng nhập; đổi tài khoản → PUT cùng mã bản cài; `onNewToken` → PUT; phục hồi phiên sau khi refresh lỗi (phiên mới) → PUT dù token không đổi; PUT mất phản hồi → gửi lại cùng `sequence`; 409 → không thử lại; tắt quyền → DELETE(số n) hết thời gian chờ, bật lại → PUT(số n+1), không dùng lại số của DELETE; PUT của A đang bay khi đổi sang B → bỏ kết quả, B PUT sau khi DELETE của A xong (hàng đợi); đang v1, PUT đổi token mất phản hồi rồi tắt quyền → máy chủ giả nhận PUT gửi lại cùng số rồi DELETE(v2, số mới); PUT đầu tiên mất phản hồi rồi tắt quyền → như vậy; dựng lại coordinator từ kho (mô phỏng app bị đóng) sau PUT mất phản hồi, quyền tắt khi mở lại cùng phiên → gửi lại PUT, lấy đúng phiên bản rồi DELETE; nếu kho mang sid A mà phiên hiện tại là B → bỏ lệnh A, B PUT mới; kho không chứa token dạng rõ; mất phản hồi PUT(1) → tắt quyền → phát lại bị máy chủ giả giữ quá 10 s vẫn nhận 200 v1 (bản phát lại miễn tuổi, P-16) → DELETE(v1, số mới) → máy chủ giả ghi dòng inactive; PUT đổi token đã tạo v2 mà mất phản hồi → phát lại đúng PUT đó → v2 → DELETE(v2, số mới) — evidence: `PushRegistrationCoordinatorTest`.
- AC-3: ĐT 8, ĐT 10 (đỏ trước) — đăng xuất (đăng ký đã có dựng sẵn trong kho): DELETE tới máy chủ giả trong khi kho phiên còn nguyên (kiểm lúc DELETE đang chờ); sau phản hồi hoặc 5 s thì đã dọn; mã bản cài, cờ còn; mất mạng cả DELETE lẫn logout: vẫn dọn cục bộ sau 5 s, không giả định máy chủ đã thu hồi (phía máy chủ: phiên còn sống thì việc vẫn gửi, hết phiên thì dừng — T2 AC-7, T4 AC-3) — evidence: `LogoutUnregistersPushTest`, `LogoutWipesAccountDataTest`.
- AC-4: ĐT 14, ĐT 15 — Android 13+: màn giải thích sau mở khoá/đổi mật khẩu, không chồng, một lần trên bản cài (cả khi mở app với phiên sẵn lẫn vừa đăng nhập); "Bật thông báo" gọi adapter quyền thật; "Để sau" → `Deferred`, không tự hỏi lại; bật từ Tài khoản khi `Deferred` → hộp quyền; `Denied` → mở Cài đặt; foreground sau khi cấp → PUT, sau khi tắt → DELETE; Android 12 bật → đăng ký, tắt → không — evidence: `PushPermissionFlowTest`.
- AC-5: ĐT 25–28 — mã thông báo đi vào qua extras của intent khởi động lạnh và qua `onNewIntent` (activity `singleTop`, `AndroidManifest.xml:39-46`), giữ qua màn khoá, đăng nhập, đổi mật khẩu; bấm 3 push lúc khoá → chỉ cái sau cùng; hai mục app dựng cùng hiện, bấm từng mục → đúng mã của mục đó; không GET trước đủ cổng; push hệ thống → màn kết quả đúng `attemptId`; ANNOUNCEMENT → chi tiết đúng tin; với **mỗi loại**: mở thành công rồi bấm lại cùng push → đúng đích, tổng một `POST read`, badge chỉ giảm một; 404 → danh sách + câu ĐT 27, không `POST read`; timeout → giữ màn hiện tại, báo lỗi + Thử lại (gọi lại GET), không điều hướng, không `POST read`; hủy sinh trắc rồi đăng xuất → bỏ mã; phản hồi của A tới sau khi sang B → bỏ — evidence: `NotificationTapRoutingTest`, `InboundLinkRouterTest`.
- AC-6: ĐT 21, ĐT 29, D-13 — foreground: tự hiện cặp `(notificationId, 0)`; mục SDK dựng sẵn với cùng cặp rồi tin foreground cùng mã → còn một mục; mã khác → hai mục, `PendingIntent` mỗi mục mang đúng mã; tải lại số chưa đọc ngay; banner bị chặn vẫn tải lại; `DEFAULT_POLL_INTERVAL_MILLIS = 60_000` và ViewModel dùng hằng này khi không truyền; push chen giữa không đổi nhịp — evidence: `Thi360MessagingServiceTest`, `NotificationBellTest`.
- AC-7: ĐT 26, ĐT 30–32 — `supports` ở ba lời gọi; bấm dòng ANNOUNCEMENT trong danh sách rồi mở lại: một `POST read`, badge giảm một; dòng (nhãn, đoạn đầu) và chi tiết ANNOUNCEMENT (nhãn, đoạn đầu, thời gian, xuống dòng, markup nguyên văn); "Xem bài thi" cho EXAM và BUNDLE với mã khó; không trình duyệt → báo lỗi; hợp đồng mới giải mã được — evidence: `AnnouncementDetailScreenTest`, `NotificationBellTest`, `ContractFixturesTest`.
- AC-8: Dòng "Thông báo" 4 trạng thái; chuỗi vi/en đủ cặp; vùng chạm ≥ 48dp và `contentDescription` (semantics); ảnh mới khớp `DSN/` — evidence: `AccountNotificationRowTest`, `PushAccessibilityTest`, `StringKeyParityTest`, `AND-SHOT-REC 'vn.unicom.thi360.core.push.PushScreenshotTest'`.
- AC-9: P-8 — kho mã bản cài bị loại khỏi cả hai quy tắc sao lưu — evidence: `BackupRulesTest`.

**Impact outside the task:**

- Chuông, danh sách hiện có → `AND-UT 'vn.unicom.thi360.feature.notifications.*'` xanh [owner: this task]
- Phiên, đăng xuất, xoá tài khoản → `AND-UT 'vn.unicom.thi360.core.session.*'` xanh [owner: this task]
- Định tuyến link vào → `AND-UT 'vn.unicom.thi360.shell.*'` xanh [owner: this task]
- Tài khoản → `AND-UT 'vn.unicom.thi360.feature.account.AccountScreenTest'`, `AND-UT 'vn.unicom.thi360.feature.account.AccountEntryTest'` xanh [owner: this task]
- Hợp đồng sinh lại (dòng hoãn của T1) → `AND-UT 'vn.unicom.thi360.core.network.ContractFixturesTest'` xanh [owner: this task]
- Sao lưu → `AND-UT 'vn.unicom.thi360.core.storage.BackupRulesTest'` xanh [owner: this task]
- Quyền khai báo ở manifest nguồn → `AND-UT 'vn.unicom.thi360.ManifestTest'` xanh với tập bốn quyền (B4) [owner: this task]
- Ảnh chuông và vỏ app (không đổi) → `AND-SHOT-VERIFY 'vn.unicom.thi360.feature.result.ResultScreenshotTest.notifications_bell_*'`, `AND-SHOT-VERIFY 'vn.unicom.thi360.ShellScreenshotTest'` [owner: this task]
- Ảnh dựng danh sách Tài khoản (đổi có chủ ý, B4) → `AND-SHOT-REC` riêng các method B4 cho phép (`AccountAndLockScreenshotTest.account_*`, `ProfileScreenshotTest.account_twopane_profile_*`, `ProfileScreenshotTest.delete_account_ready_warnings_840x720_light`, `ProfileScreenshotTest.delete_account_blocked_840x720_dark`), rồi `AND-SHOT-VERIFY 'vn.unicom.thi360.feature.account.AccountAndLockScreenshotTest'`, `AND-SHOT-VERIFY 'vn.unicom.thi360.feature.account.ProfileScreenshotTest'`; mọi ảnh khác của hai lớp không đổi byte [owner: this task]

**Test plan:**

- AC-1: `AND-BUILD`
- AC-2: `PushRegistrationCoordinatorTest`, unit, `AND-UT 'vn.unicom.thi360.core.push.PushRegistrationCoordinatorTest'`
- AC-3: `LogoutUnregistersPushTest`, `LogoutWipesAccountDataTest`, unit (`MockWebServer` trì hoãn), `AND-UT 'vn.unicom.thi360.core.session.*'`; red: `LogoutUnregistersPushTest#deleteSentBeforeWipe`, chạy trên cả hai SHA bằng `AND-UT 'vn.unicom.thi360.core.session.LogoutUnregistersPushTest.deleteSentBeforeWipe'` (chờ `logout()` hoàn tất rồi đếm DELETE máy chủ giả đã nhận; commit đỏ: logout chưa gọi DELETE → assert "1 DELETE" nhận 0, không dùng timeout làm chữ ký đỏ); bộ package chỉ chạy ở đầu lane
- AC-4: `PushPermissionFlowTest`, Robolectric (`sdk = [32, 34]`), `AND-UT 'vn.unicom.thi360.core.push.PushPermissionFlowTest'`
- AC-5: `NotificationTapRoutingTest`, `InboundLinkRouterTest`, `AND-UT 'vn.unicom.thi360.shell.*'`
- AC-6: `Thi360MessagingServiceTest`, `AND-UT 'vn.unicom.thi360.core.push.Thi360MessagingServiceTest'`; `NotificationBellTest`, `AND-UT 'vn.unicom.thi360.feature.notifications.NotificationBellTest'`
- AC-7: `AnnouncementDetailScreenTest`, `NotificationBellTest`, `AND-UT 'vn.unicom.thi360.feature.notifications.*'`; `AND-UT 'vn.unicom.thi360.core.network.ContractFixturesTest'`
- AC-8: `AND-UT 'vn.unicom.thi360.feature.account.AccountNotificationRowTest'`; `AND-UT 'vn.unicom.thi360.core.push.PushAccessibilityTest'`; `AND-UT 'vn.unicom.thi360.StringKeyParityTest'`; `AND-SHOT-REC 'vn.unicom.thi360.core.push.PushScreenshotTest'`
- AC-9: `AND-UT 'vn.unicom.thi360.core.storage.BackupRulesTest'`
- Regression: từng dòng Impact; `AND-UT 'vn.unicom.thi360.shell.NoPurchaseSurfaceTest'`.
- Risk tests: đỏ trước (A6.2), một ca `red:` ở AC-3 (commit đỏ được chỉnh kiểu tối thiểu để consumer oneOf biên dịch, A6.2).
- Test data: fixture `contracts/mobile/api/*` của T1, T2; JSON Firebase giả chỉ là `$T/gia.json` do `AND-BUILD` tạo (A5); các test luồng (AC-2…AC-6, kể cả ca đỏ AC-3) tiêm trạng thái bật và token giả qua adapter, không phụ thuộc cấu hình build; ba lượt tắt của `AND-BUILD` kiểm không gọi SDK; mọi lệnh Android theo `AND-ENV`.
- Not tested: push thật (cần tệp thật; sau deploy).

**Design / references:** `DSN/A-PushPrime.dc.html`, `DSN/A-NotificationDetail.dc.html`, `DSN/A-NotificationsList.dc.html`, `DSN/A-AccountNotifications.dc.html`; `AND/shell/routes/InboundLinkRouter.kt:103-144`; `NotificationBellViewModel.kt:54,97,291`.

## T10 · App iOS: push APNs, đăng ký, xin quyền, mở đúng màn, thông báo admin

**Spec:** R-1 (ĐT 1–5 phía app), R-2 (ĐT 8, ĐT 10 phía app), R-3 (ĐT 14–16), R-4 (ĐT 23), R-5 (ĐT 25–29), R-6 (ĐT 30–32), §9, D-13.

**Lane owner:** lead (focus: iOS)

**Domain shape:**

- `InstallationIdStore` (P-8), `APSEnvironment` (đọc Info.plist, P-7), `PushPermissionState`, `PushRegistrationCoordinator` (hàng đợi tuần tự như T9, lệnh chưa rõ kết quả lưu Keychain theo P-8).
- `PendingNotificationTap`; `StudentNotification` enum `.system(...)`, `.announcement(...)`.

**Deliverables:**

- `apps/ios/project.yml` + `Config/*.xcconfig`: `THI360_APS_ENVIRONMENT` (DevDebug/DemoDebug `development`, DevRelease/DemoRelease `production`) cấp cho `aps-environment` trong `Thi360.entitlements` và `Thi360APSEnvironment` trong `Thi360/Resources/Info-Dev.plist`, `Info-Demo.plist` (P-7).
- `IOS/Core/Push/**`: kho mã bản cài, `APSEnvironment`, trạng thái quyền, coordinator, `NotificationCenterDelegate` (`willPresent` → `[.banner, .list, .sound]` + tải lại số chưa đọc; `didReceive` → `PendingNotificationTap`).
- Đăng ký APNs: khi quyền `authorized`/`provisional` (mỗi khởi động và về foreground, và ngay sau khi người dùng cấp), gọi `UIApplication.shared.registerForRemoteNotifications()` trên main actor; delegate gắn từ `Thi360AppDelegate` (`IOS/Shell/OrientationPolicy.swift`) sống suốt vòng đời app; `didRegister…` (token hex thường) → coordinator PUT; `didFailToRegister…` → log, không PUT.
- Màn giải thích theo `DSN/A-PushPrime`; `SessionStore.swift` (`:270-295`) DELETE trước khi dọn (≤ 5 s); router (404 → danh sách + câu; lỗi mạng → giữ màn, Thử lại), chi tiết, dòng Tài khoản (đặt trên dòng xoá tài khoản), `sequence` và PUT khi phiên đổi như T9, theo dữ kiện iOS.
- Chuỗi vi/en `IOS/Resources/{Notifications,Account,Push}.xcstrings`; ≥ 44pt, nhãn trợ năng.

**Owned paths:** `apps/ios/project.yml`; `apps/ios/Config/**`; `apps/ios/Thi360/Thi360.entitlements`; `apps/ios/Thi360/Resources/{Info-Dev,Info-Demo}.plist`; `IOS/App/**`; `IOS/Shell/**`; `IOS/Core/Push/**`; `IOS/Core/Session/SessionStore.swift`; `IOS/Features/Notifications/**`; `IOS/Features/Account/**`; `IOS/Resources/{Notifications,Account,Push}.xcstrings`; `IOST/**` (lớp ở Test plan, B4).

**Out of scope:** Android; sửa selector `.github/scripts/ios-test-scope.mjs` (Q-9); ký, phát hành; khoá APNs; kiểm entitlement bản ký (trước phát hành, ngoài run).

**Acceptance:**

- AC-1: ĐT 1, ĐT 23, P-7 (ngoại lệ Q-8) — Info.plist `development`/`production` → PUT mang đúng giá trị; thiếu/lạ → không PUT, log `aps_environment_unknown`; quyền đã cấp lúc khởi động → gọi `registerForRemoteNotifications` (adapter ghi nhận) → callback token → PUT `IOS`; `didFailToRegister` → không PUT. Bài này chứng minh app dùng đúng giá trị đóng gói; khớp với entitlement bản ký là bước P-7 trước phát hành, không phải bằng chứng của lane — evidence: `APSEnvironmentTests`, `PushRegistrationCoordinatorTests`, `PushPermissionFlowTests`.
- AC-2: Entitlement và cấu hình — `EntitlementsTests` đúng tập hai khoá; `IOS-BUILD4` bốn `BUILD SUCCEEDED`, DevDebug/DemoDebug `development`, DevRelease/DemoRelease `production`, `PlistBuddy` trên Info.plist của từng `.app` in cùng giá trị — evidence: `EntitlementsTests`, `IOS-BUILD4`.
- AC-3: ĐT 2–4, ĐT 16 — như T9 AC-2 với dữ kiện iOS (token đổi qua `didRegister…`); hàng đợi tuần tự khi đổi tài khoản; phiên mới → PUT; mất phản hồi → cùng `sequence`; 409 → bỏ; DELETE hết thời gian chờ rồi bật lại → PUT số mới; hai thứ tự PUT mất phản hồi rồi tắt quyền như T9 AC-2; hai tiền đề khởi động lạnh như T9 AC-2; dựng lại coordinator từ Keychain sau PUT mất phản hồi như T9 AC-2; hai ca phát lại quá tuổi rồi DELETE (v1, v2) như T9 AC-2 — evidence: `PushRegistrationCoordinatorTests`.
- AC-4: ĐT 8, ĐT 10 (đỏ trước) — đăng ký đã có dựng sẵn trong kho; DELETE tới `URLProtocol` giả trong khi kho phiên còn nguyên; sau phản hồi hoặc 5 s thì dọn; mã bản cài, cờ còn; mất mạng cả DELETE lẫn logout: vẫn dọn cục bộ sau 5 s — evidence: `LogoutUnregistersPushTests`.
- AC-5: ĐT 14, ĐT 15 — màn giải thích sau mở khoá/đổi mật khẩu, không chồng, một lần (phiên sẵn và vừa đăng nhập); nút gọi adapter `requestAuthorization`, cấp → `registerForRemoteNotifications`; "Để sau" không tự hỏi lại, bật từ Tài khoản; `denied` → không đăng ký, dòng mở Cài đặt; foreground sau khi cấp → đăng ký + PUT, sau khi tắt → DELETE — evidence: `PushPermissionFlowTests`.
- AC-6: ĐT 25–28 — như T9 AC-5: tap đi qua `UNUserNotificationCenterDelegate.didReceive` thật (cả khởi động lạnh lẫn đang chạy); chỉ cái sau cùng; GET sau đủ cổng (khởi động lạnh từ push, đăng nhập lại, đổi mật khẩu); hệ thống → kết quả đúng `attemptId`; ANNOUNCEMENT → chi tiết đúng tin; mỗi loại mở thành công rồi bấm lại → đúng đích, tổng một `POST read`, badge chỉ giảm một; 404 → danh sách + câu ĐT 27, không `POST read`; timeout → giữ màn, lỗi + Thử lại GET, không điều hướng; phản hồi tài khoản cũ → bỏ — evidence: `NotificationTapRoutingTests`, `InboundLinkRouterTests`.
- AC-7: ĐT 29, D-13 — `willPresent` trả `[.banner, .list, .sound]` và tải lại số chưa đọc; banner tắt vẫn tải lại; `NotificationBellModel.pollInterval = .seconds(60)` là mặc định đang dùng — evidence: `NotificationCenterDelegateTests`, `NotificationBellTests`.
- AC-8: ĐT 26, ĐT 30–32 — `supports` ở ba lời gọi; bấm dòng ANNOUNCEMENT trong danh sách rồi mở lại: một `POST read`, badge giảm một; dòng và chi tiết ANNOUNCEMENT (chữ thuần, markup nguyên văn, giữ xuống dòng, thời gian); "Xem bài thi" EXAM/BUNDLE mã khó; `UIApplication.open` lỗi → báo; ba operation và nhánh 200/204/404 trong fixture test — evidence: `AnnouncementDetailViewTests`, `NotificationBellTests`, `ContractFixturesTests`.
- AC-9: Dòng "Thông báo" theo trạng thái, nằm trên dòng xoá tài khoản; vi/en đủ cặp; ≥ 44pt, nhãn trợ năng; ảnh sáng/tối khớp `DSN/` — evidence: `AccountNotificationRowTests`, `PushAccessibilityTests`, `StringCatalogParityTests`, `PushSnapshotTests`.
- AC-10: P-8 — tệp Application Support `isExcludedFromBackup = true`; đăng xuất không xoá; cài mới cấp mã mới — evidence: `InstallationIdStoreTests`.

**Impact outside the task:**

- Chuông, danh sách → `IOS-UT` (`NotificationBellTests`) xanh [owner: this task]
- Phiên, đăng xuất → `IOS-UT` (`LogoutWipesAccountDataTests`, `SessionCleanupTests`) xanh [owner: this task]
- Định tuyến, khoá → `IOS-UT` (`InboundLinkRouterTests`, `OrientationPolicyTests`) xanh [owner: this task]
- Hợp đồng (dòng hoãn của T1) → `IOS-UT` (`ContractFixturesTests`, `ResultSnapshotTests`) xanh [owner: this task]
- Tài khoản → `IOS-UT` (`AccountViewTests`, `AccountEntryTests`, `AccountDeletionRowTests`, `AccountTwoPaneTests`, `ProfileSnapshotTests`) xanh [owner: this task]
- `project.yml`/entitlement → `IOS-BUILD4`; `IOS-UT` (`EntitlementsTests`, `BundleInfoTests`, `EnvironmentConfigTests`) xanh [owner: this task]

**Test plan:**

- AC-1: `APSEnvironmentTests`, `PushRegistrationCoordinatorTests`, `PushPermissionFlowTests`, `IOS-UT`
- AC-2: `EntitlementsTests`, `IOS-UT`; `IOS-BUILD4`
- AC-3: `PushRegistrationCoordinatorTests`, `IOS-UT`
- AC-4: `LogoutUnregistersPushTests`, `IOS-UT`; red: `IOS-UT LogoutUnregistersPushTests/testDeleteSentBeforeWipe` trên ref `red/T10` (commit đỏ: logout chưa gọi DELETE → assert "1 DELETE" nhận 0)
- AC-5: `PushPermissionFlowTests`, `IOS-UT`
- AC-6: `NotificationTapRoutingTests`, `InboundLinkRouterTests`, `IOS-UT`
- AC-7: `NotificationCenterDelegateTests`, `NotificationBellTests`, `IOS-UT`
- AC-8: `AnnouncementDetailViewTests`, `NotificationBellTests`, `ContractFixturesTests`, `IOS-UT`
- AC-9: `AccountNotificationRowTests`, `PushAccessibilityTests`, `StringCatalogParityTests`, `PushSnapshotTests`, `IOS-UT`
- AC-10: `InstallationIdStoreTests`, `IOS-UT`
- Regression: các lệnh ở Impact; `IOS-BUILD4`.
- Risk tests: đỏ trước (A6.2), một ca `red:` ở AC-4 (commit đỏ được chỉnh kiểu tối thiểu để consumer oneOf biên dịch, A6.2).
- Test data: fixture `contracts/mobile/api/*`; giá trị Info.plist giả cấp qua bộ đọc tiêm được trong test.
- Not tested: push thật, entitlement bản ký (trước phát hành).

**Design / references:** `DSN/A-*.dc.html`; `IOS/Shell/Routes/InboundLinkRouter.swift:56-128`; `IOST/Recovery/EntitlementsTests.swift:22-26`; `apps/ios/Config/{Dev,Demo}.xcconfig:3`; `IOST/Account/AccountDeletionRowTests.swift:9-57`; `IOS/Features/Notifications/State/NotificationBellModel.swift:30,46`.

## QA · Run acceptance

**Spec:** all

**Lane owner:** advisor

**Deliverables:**

- `RUN/qa-report.md` (bảng nghiệm thu theo C4), `RUN/qa-final-commands.md`; sổ phát sinh; `verify-evidence.mjs`, `audit-lanes.mjs` đạt; PR cuối sẵn sàng.
- Quét ảnh toàn đợt (qa-qc §4): web admin, chuông web theo seed của T7, T8 trên SHA cuối; ảnh app từ lane.
- Đề xuất `ARCHITECTURE.md` (module `notification`, `identity.push_device`, luồng push, lần gửi) và `DESIGN.md` (màn mới) trong PR cuối.
- Mục "Triển khai" của PR cuối: 5 biến máy chủ + tệp bí mật (quyền 600, người triển khai kiểm), `THI360_GOOGLE_SERVICES_JSON` cho CI Android, kiểm push thật trên iPhone/Android, bước bắt buộc trước mọi bản iOS ký: `codesign -d --entitlements - <app>` so với `PlistBuddy -c 'Print :Thi360APSEnvironment'` trên cùng `.app`, lệch/thiếu thì không phát hành (P-7, Q-8).

**Owned paths:** `RUN/**`; `ARCHITECTURE.md`, `DESIGN.md` (đề xuất); không sửa mã sản phẩm.

**Out of scope:** tính năng mới; phát hành; demo; CI đầy đủ.

**Acceptance:**

- AC-1: Mọi tiêu chí đặc tả (C4) có bằng chứng xanh trên SHA cuối, trừ ĐT 1 phần entitlement bản ký (ghi rõ là bước trước phát hành, Q-8); không còn dòng hoãn — evidence: `qa-report.md`.
- AC-2: Mọi lệnh `qa-final-commands.md` xanh trên SHA cuối. Tệp này là **hợp** mọi lệnh ở Test plan và Impact của các task (bỏ trùng, gộp lớp cùng lệnh), chạy trên SHA cuối; không record ảnh (chỉ `AND-SHOT-VERIFY`), không chạy cả target; QA chạy `OPENAPI` + `GEN-CLEAN` chỉ để so, không commit — evidence: biên nhận.
- AC-3: `PushThroughputPerfIT`, `AnnouncementFanOutPerfIT` đạt ngưỡng ĐT 24, ĐT 43 trên SHA cuối — evidence: số đo.
- AC-4: §9 — không `.p8`, `google-services.json`, vật liệu khoá riêng trong repo, APK dev/demo, bốn `.app` simulator; log lane và report test không chứa token mốc ngoài tệp dữ liệu đầu vào đã liệt kê — evidence: lệnh quét ở Test plan (năm ca thử của A5).

**Impact outside the task:**

- none: chỉ kiểm và viết tài liệu QA; searched `git diff --name-only <base>..feature/UNI-3290-push`, không sửa mã sản phẩm.

**Test plan:**

- AC-1: duyệt C4; `node C:/Users/minht/.claude/skills/zone17-builder/scripts/verify-evidence.mjs <packet>` cho mọi gói
- AC-2: `qa-final-commands.md` = hợp lệnh Test plan + Impact của D, T1…T10 (gồm `BE-COMPILE`, `BE-MOD`, mọi `BE-IT`/`BE-UT` đã nêu, `OPENAPI`, `GEN-CLEAN`, `FIX-OLD` hai lần (mốc T1, mốc T2, A5), `FIX-CERT MobileNotificationFixturesIT,MobilePushDeviceFixturesIT`, `WA`/`WS` đã nêu, `TYPES @thi360/web-admin`, `TYPES @thi360/web-student`, `AND-UT`/`AND-SHOT-VERIFY` đã nêu, `AND-BUILD` (mọi lệnh Android theo `AND-ENV`), `IOS-UT` với hợp các lớp iOS đã nêu, `IOS-BUILD4`)
- AC-3: `BE-PERF PushThroughputPerfIT`, rồi lệnh riêng `BE-PERF AnnouncementFanOutPerfIT` (hai lệnh, không gộp)
- AC-4: `SCAN-NONE "$PEM" .`; lệnh `git ls-files` tên cấm ở A5; `SCAN-PKG` trên hai APK (dev, demo) của `AND-BUILD` lượt 1 **và** lượt 4 (đã chép riêng, A5) và bốn `.app` của `IOS-BUILD4`; `grep -r -l -E -e 'test-token-[0-9a-f-]{36}' D:/.Vietants_Project/.thi360-dev/push/logs; [ $? -eq 1 ]` (trừ tệp đầu vào liệt kê trong `qa-report.md`; report test đã được chép vào thư mục này, A5)
- Not tested: push thật, bản ký, image máy chủ (sau deploy, người triển khai).

# Part E: Risks and escalation triggers

| Risk | Sign | Action |
| --- | --- | --- |
| oneOf sinh model hỏng ở Kotlin/Swift | `ContractFixturesTest(s)` không biên dịch | Theo mẫu `AnswerValue`; vẫn hỏng thì T1 báo Orchestrator, không đổi hình dạng `SystemNotificationView` |
| Dòng hoãn của T1 đỏ lâu | Cổng wave 2 không đóng | Ưu tiên T8/T9/T10 sửa consumer trước |
| Khoá tư vấn làm chậm refresh hoặc PUT | IT mobile auth chậm rõ; PUT chờ khoá chung > 1 s | Khoá user chỉ khi có xoay sid; khoá chung chỉ cho PUT (hiếm); báo kèm số đo, không bỏ khoá |
| Kiểm phiên trước mỗi lần gửi chậm | `PushThroughputPerfIT` > 60 s | Pipeline Redis theo lô; khoá chỉ khi phiên chết; báo Orchestrator |
| Lập việc trong cùng giao dịch làm chậm chấm điểm/lần gửi | IT chấm điểm hoặc `AnnouncementFanOutPerfIT` chậm | Chèn lô một câu; báo Orchestrator, không tách giao dịch khi chưa hỏi (Q-6) |
| Chốt 10.000 người trong `REPEATABLE READ` chậm | Chốt > 60 s | Lô 1.000, keyset; báo Orchestrator |
| Đua sửa/hủy với chạy lọt cả hai | `AnnouncementEditRaceIT` đỏ | Mọi chuyển trạng thái qua `UPDATE … WHERE status AND version` |
| `LogoutWipesAccountDataTest` xoá mã bản cài | T9 AC-3 đỏ | Kho riêng ngoài danh sách dọn |
| Firebase BoM kéo diff khoá rộng | Lockfile đổi lớn | Chỉ thêm dòng cần; báo nếu kéo nâng thư viện khác |
| Hàng IT dài | Chờ khoá > 30 phút | Ưu tiên đường găng, mở lane web/mobile |
| Thiết kế D chưa duyệt | G-design trễ | T4, T5 vẫn chạy; T8/T9/T10 chờ |
| Selector iOS fallback ở CI cuối | Job iOS của CI cuối chạy rộng | Theo Q-9; lane không phụ thuộc selector |

**Quyết định G2** — người dùng đã duyệt cả mười câu theo mặc định ngày 2026-12-13; lời gốc ở `RUN/decisions-q.md`. Giữ làm hồ sơ quyết định:

- **Q-1** (đã duyệt) Phiên web học viên gọi `/me/push-devices`: 403 `PUSH_MOBILE_ONLY` cho cả PUT và DELETE (cần phiên mobile để kiểm ĐT 10; D-12); chưa xác thực 401; admin, platform admin 403. Người dùng: "Giữ hết mặc định".
- **Q-2** (đã duyệt) "Hoàn toàn bộ" (ĐT 37): chỉ đơn vị thuộc yêu cầu trả lại `COMPLETED` (cộng dồn) mới tính; `PROCESSING`, `WAITING_MANUAL`, `CANCELLED`, `REVERSED` không tính; không dùng `holds`. Người dùng: "Đồng ý".
- **Q-3** (đã duyệt) Sản phẩm ngừng bán sau khi tạo, trước giờ chạy: vẫn chạy, chốt người theo giao dịch mua, liên kết giữ mã đã chụp; sửa khi sản phẩm đã ngừng bán bị từ chối. Người dùng: "Đồng ý" (vẫn gửi đúng giờ cho người đã mua; không sửa khi sản phẩm ngừng bán).
- **Q-4** (đã duyệt) Không đặt thời hạn sống ở APNs/FCM; "1 giờ" là hạn máy chủ thử gửi; tin có thể đến muộn sau offline hoặc đổi tài khoản, không thu hồi. Người dùng: "Giữ hết mặc định".
- **Q-5** (đã duyệt) Gửi lại cùng khoá chống lặp: trả lần gửi đó ở trạng thái hiện tại, 200; lần đầu 201; khác thân 409; không audit lại. Người dùng: "Giữ hết mặc định".
- **Q-6** (đã duyệt) Việc push được chèn **trong cùng giao dịch** ghi chuông (R-4, ĐT 40). Mặc định hiểu "lỗi push" ở ĐT 22 là lỗi gửi, kênh, đăng ký **sau khi việc đã có** — các lỗi này không bao giờ đụng chuông. Hệ quả: nếu CSDL từ chối chính câu chèn việc thì cả giao dịch rollback, dòng chuông cũng không được ghi; luồng chấm điểm/phúc khảo trả lỗi như mọi lỗi CSDL khác (người chấm thao tác lại), lô của lần gửi admin: lỗi tạm thì worker chạy lại, lỗi hẳn thì lần gửi `FAILED` (P-14). Người dùng: "Chấp nhận".
- **Q-7** (đã duyệt) Bảng §7 ghi "plugin google-services"; P-6 không dùng plugin, khởi tạo thủ công từ JSON ngoài repo (thiếu tệp vẫn build, đặc tả §7). Mặc định: giữ P-6, ghi như ngoại lệ có chủ đích với chữ "plugin" (reviewer vòng 3 chấp nhận); cả hai cách đều phải qua bốn lượt `AND-BUILD`. Người dùng: "Giữ hết mặc định".
- **Q-8** (đã duyệt) ĐT 1 ghi "môi trường APNs đọc từ entitlement của bản đang chạy". iOS không có API công khai đọc entitlement của chính app, nên mặc định: app đọc khoá Info.plist do **cùng build setting** với entitlement cấp (P-7), kèm bước bắt buộc trước mọi bản ký: đối chiếu `codesign` với Info.plist trên cùng `.app`, lệch hoặc thiếu thì không phát hành bản đó. Người dùng: "Đồng ý".
- **Q-9** (đã duyệt) Lane iOS chạy test bằng `xcodebuild -only-testing` với danh sách lớp cụ thể, không sửa selector `.github/scripts/ios-test-scope.mjs`. Vì đợt này đổi `openapi-mobile.json`, `project.yml`, entitlement, selector hiện có sẽ **fallback** sang job iOS rộng ở CI cuối (hành vi đã thiết kế sẵn của selector). Mặc định: chấp nhận job rộng đó một lần ở CI cuối do người dùng bấm; không mở rộng selector trong đợt này. Người dùng: "Chấp nhận một lần".
- **Q-10** (đã duyệt) Giới hạn của ĐT 21: nếu nhà cung cấp đã nhận một push nhưng máy chủ không ghi được kết quả trước khi hết thời hạn giữ việc (CSDL hỏng suốt 30 s hoặc tiến trình chết đúng lúc), việc được lấy lại và có thể gửi lại; máy hiện đè nhờ cùng `apns-collapse-id`/`tag` nhưng có thể rung thêm. Mỗi lần mất kết quả tốn một lượt, nên trường hợp xấu nhất lặp tới hết ngân sách 5 lượt/1 giờ; lượt lấy lại không sớm hơn giãn cách đã ghi. Một khi `ACCEPTED` đã lưu thì không gửi lại. Không thêm cơ chế ghi trước khi gửi. Người dùng: "ok Q-10 chấp nhận luôn" (duyệt trên bản v5 ghi "gửi lại một lần"; v6 chỉ nói đúng trần lặp theo P5-04, không đổi hành vi). Người dùng xác nhận lại theo con số đúng (tối đa 5 lần gửi lặp trong 1 giờ khi liên tục mất kết quả): "Vẫn chấp nhận".

# Review log

| Round | Date | Reviewer / Panel | Blocking | Should fix | Minor | Rejected (with reason) | Report |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | 2026-12-13 | Phản biện độc lập vòng 1 trên plan v1 | 12 | 10 | 2 | 0 | `D:/.Vietants_Project/.thi360-dev/push/reviews/p1-report.md` |
| 2 | 2026-12-13 | Phản biện độc lập vòng 2 trên plan v2 | 14 | 10 | 2 | 0 (P2-14 sửa bằng cách khác đề nghị; xem bảng) | `D:/.Vietants_Project/.thi360-dev/push/reviews/p2-report.md` |
| 3 | 2026-12-13 | Phản biện độc lập vòng 3 trên plan v3 | 8 | 8 | 2 | 0 (P3-16 xử lý bằng cách bỏ sửa selector thay vì mở rộng; xem bảng) | `D:/.Vietants_Project/.thi360-dev/push/reviews/p3-report.md` |
| 4 | 2026-12-13 | Phản biện độc lập vòng 4 trên plan v4 | 5 | 8 | 2 | 0 | `D:/.Vietants_Project/.thi360-dev/push/reviews/p4-report.md` |
| 5 | 2026-12-13 | Phản biện độc lập vòng 5 trên plan v5 | 2 | 7 | 2 | 0 | `D:/.Vietants_Project/.thi360-dev/push/reviews/p5-report.md` |
| 6 | 2026-12-13 | Phản biện độc lập vòng 6 trên plan v6 | 1 | 5 | 2 | 0 | `D:/.Vietants_Project/.thi360-dev/push/reviews/p6-report.md` |
| 7 | 2026-12-13 | Phản biện độc lập vòng 7 trên plan v7 | 1 | 5 | 2 | 0 | `D:/.Vietants_Project/.thi360-dev/push/reviews/p7-report.md` |
| 8 | 2026-12-13 | Phản biện độc lập vòng 8 trên plan v8 | 2 | 0 | 0 | 0 | `D:/.Vietants_Project/.thi360-dev/push/reviews/p8-report.md` |
| 9 | 2026-12-13 | Phản biện phần thay đổi của plan v9 | 1 | 2 | 0 | 0 | `D:/.Vietants_Project/.thi360-dev/push/reviews/p9-report.md` |
| 10 | 2026-12-13 | Phản biện phần thay đổi của plan v10 | 1 | 1 | 0 | 0 | `D:/.Vietants_Project/.thi360-dev/push/reviews/p10-report.md` |
| 11 | 2026-12-13 | Phản biện phần thay đổi của plan v11 | 1 | 0 | 0 | 0 | `D:/.Vietants_Project/.thi360-dev/push/reviews/p11-report.md` |
| 12 | 2026-12-13 | Phản biện phần thay đổi của plan v12 | 1 | 1 | 0 | 0 | `D:/.Vietants_Project/.thi360-dev/push/reviews/p12-report.md` |

**Vòng 1 (v1 → v2), tình trạng ở v3.** Mọi finding đã kiểm trên `96fdf9c60`.

| Finding | Xử lý (vị trí ở v3) |
| --- | --- |
| P1-01 | Locale trong `Deliverable` (P-11, T2 AC-7, T4 AC-2) |
| P1-02 | Thay khoá dòng bằng khoá tư vấn theo user (P-9, T2 AC-8, AC-9) — xem P2-04; v4: khoá chung PUT + số thứ tự, P3-03/04 |
| P1-03 | `token_digest` + unique khi active (B1.2); thứ tự ghi sửa ở P2-03 |
| P1-04 | Worker theo suất, lease, CAS (P-13, T4) — hoàn thiện ở P2-05 |
| P1-05 | v3 bỏ savepoint, dấu và đối soát; lập việc cùng giao dịch (P-10, Q-6) — xem P2-01, P2-02 |
| P1-06 | `REPEATABLE READ`, khoá lần gửi, `NOT EXISTS` (P-14, T6) |
| P1-07 | Khoá máy trong chi tiết, `productId` = `exam_id`/`bundle_id` (B1.2, B1.3, T7 AC-4) |
| P1-08 | Nâng `high`; đỏ trước đổi sang commit đỏ trong lane (A6.2, P-15) — xem P2-07 |
| P1-09 | Chữ ký đỏ theo kết quả quan sát, latch/clock điều khiển (Phần D) |
| P1-10 | Dòng hoãn có `deferred_impacts`, chặn cổng wave 2 (A6.8, C3) |
| P1-11 | `EntitlementsTests`, `IOS-BUILD4`, selector cụ thể (B4, T10) — path sửa ở P2-11; v4: bỏ sửa selector, P3-16 |
| P1-12 | Bộ sinh `write=missing`, prefix, tên khớp mẫu (B3); v4: bỏ bộ sinh, giữ chứng nhận ngữ nghĩa, P3-11 |
| P1-13 | Migration giữ chỗ, T1 trước T2, merge không force (A1) |
| P1-14 | Tên lớp test đúng (`OutboxRelayTests`, `BuyersIT`, `MailWorkerIT`, `navigation.test.ts`); helper riêng T2 |
| P1-15 | `AND-BUILD` ba lượt, ảnh tách mới/verify (A5, T9) — hoàn thiện ở P2-12, P2-18; Q-7; v4: bốn lượt, P3-13 |
| P1-16 | P-8 iOS tệp không sao lưu; P-7 thay ở P2-14 |
| P1-17 | Dữ kiện riêng iOS, ca chuyển phiên, badge, PUT đang bay (T9, T10) |
| P1-18 | Thứ tự `Undeliverable`, chỉ FAILED có lý do, audit nội dung admin (B1.5, T5) |
| P1-19 | Bảng phân loại một nơi (B1.5), HTTP/2 h2c (T3) |
| P1-20 | `SCAN-NONE` theo mã thoát, quét nội dung artifact (A5, QA); v4: `SCAN-PKG`, P3-08 |
| P1-21 | Không MSW; `BE-IT` không giấu lớp sai tên, kiểm XML từng lớp (A5) |
| P1-22 | Nhánh `feature/UNI-…`, `in_review` khi mở PR, quyền merge ở G3 (A1, A3) |
| P1-23 | 204 cho yêu cầu hợp lệ; 400/401/403 cả hai method (B1.3) |
| P1-24 | Supplier trả UUID, đọc lại theo UUID (T5) — cờ 201/200 ở P2-22 |

**Vòng 2 (v2 → v3).** Hướng chung: bỏ cơ chế thay vì chồng thêm. Mọi finding đã đối chiếu code thật.

| Finding | Kiểm chứng | Cách xử lý trong v3 |
| --- | --- | --- |
| P2-01 | Đúng: `push_enqueue_retry` thuộc `notification` nhưng do bộ ghi `attempt` ghi | **Bỏ** savepoint, bảng dấu, đối soát. Lập việc trong cùng giao dịch qua listener (P-10, khớp chữ R-4 "trong cùng giao dịch ghi thông báo" và ĐT 40); SQL mỗi bảng ở module của nó (P-1) |
| P2-02 | Đúng: dấu theo thông báo làm sai đơn vị đếm ĐT 46; `targetsAsOf` không tái tạo đích cũ | Hết dấu thì hết vấn đề: chuông và việc commit cùng lúc; số liệu đếm thẳng từ `push_job` (T5 AC-5); bỏ `version_since`, `targetsAsOf`. Q-6 đổi thành câu xác nhận cách hiểu |
| P2-03 | Đúng: insert bản cài mới active trước khi nhả token cũ đụng unique digest | P-9: khoá tư vấn `push-token` rồi vô hiệu chủ cũ **trước** upsert; bỏ thử lại 23505; T2 AC-4 thêm I2 chưa có dòng và đổi chéo; v4: khoá chung PUT, P3-03 |
| P2-04 | Đúng: `FOR SHARE` không chặn refresh/logout khi chưa có dòng; Lua và DB không chung giao dịch | P-9: một khoá `push-user` cho PUT/refresh/logout/khoá/`resolveForSend`; kiểm phiên dưới khoá; lỗi commit sau Lua → tự lành bằng PUT lại (ghi rõ); quyền kiểm trước tra tài khoản (B1.3); T2 AC-8, AC-9 kiểm DB và lần gửi kế; v4: số thứ tự PUT, P3-04 |
| P2-05 | Đúng: CAS lần thử không xét deadline; quét có thể chạm việc đang bay; ghi lỗi sau Accepted có thể gửi lại; `k = 0` quay vòng | P-13: CAS có `deadline_at > now`; quét chỉ việc không còn giữ; thử ghi kết quả 3 lần; chờ suất; điểm cho phép gửi định nghĩa rõ; T4 AC-3, AC-5, AC-6 |
| P2-06 | Đúng: OAuth 400/401 tốn lần thử dù endpoint push nhận 0; mọi `NotSent` bị lên lịch lại | Bỏ `NotSent`; `prepare()` trả `ChannelState` trước khi lấy việc (B1.5, T3 AC-4); lần thử chỉ tính khi gọi endpoint push; T4 AC-4 đi xuyên adapter |
| P2-07 | Đúng: PR khung merge hành vi sai lên nhánh tích hợp | **Bỏ** PR khung; commit đỏ trong lane, thân rỗng, không merge riêng (A6.2, P-15); `red_first_required` chỉ cho AC đánh dấu; `verify-evidence.mjs` chỉ cảnh báo khi `high` không có đỏ nên không cần ngoại lệ; v4: ca `red:` tất định, P3-07 |
| P2-08 | Đúng: nhiều chữ ký đỏ không tất định | Đỏ trên thân rỗng là tất định; chữ ký là thông điệp assert; ca đồng thời dùng latch đặt đúng chỗ (sau đọc, trước CAS) và `MutableClock`; T6 AC-4 ép đổi giữa đọc và ghi; T7 AC-4 cố định phản hồi ô tìm; iOS dùng ref tạm `red/<task>`; v4: P3-07 |
| P2-09 | Đúng: `PermissionCatalogSyncTest` ghim tập quyền; picker hiện `levelView`/`levelModify` và tên đối tượng, tên quyền ở thẻ quyền | B4 cho thêm đúng hai mã vào tập ghim; nhãn web chuyển sang T7 sau D (T7 AC-6, D thêm `W-Admin-RolesAnnouncement`); T1 chỉ backend |
| P2-10 | Đúng: `MobileOpenApiExportIT:89` ghim 67 path; kiểm trường cấm có thể xanh rỗng với oneOf | B3, B4: 68 (T1), 69 (T2), kiểm theo nhánh và mapping; soft dep T2 → T1 (C1) |
| P2-11 | Đúng: `ContractFixturesTests` ở `IOST/Session/`, router test ở `IOST/Base/`; selector fallback với entitlement/xcconfig/router | Sửa path (B4, T10); selector ánh xạ đúng đường T10 sở hữu, giữ fallback cho thay đổi khác (T10 AC-11); T1 chỉ ghi dòng hoãn iOS; v4: bỏ sửa selector, P3-16 |
| P2-12 | Đúng: không có lớp `feature.notifications.*Screenshot*`; ảnh chuông ở `ResultScreenshotTest.notifications_bell_*`; alias cũ luôn record | Tách `AND-SHOT-NEW`/`AND-SHOT-VERIFY` (A5); verify chuông và vỏ app; cho ghi lại riêng `account_*` có ảnh trước/sau (B4, T9 Impact) |
| P2-13 | Đúng: T7, T8 cần dữ liệu ANNOUNCEMENT/mọi trạng thái trước khi T6 có | Seed SQL test `RUN/seed/*.sql` áp vào dev DB lane (không API sản phẩm); `WEB-SHOT` ghi seed, case, trạng thái (A5, T7 AC-7, T8 AC-5) |
| P2-14 | Đúng: thiếu `registerForRemoteNotifications`; hồ sơ không phải entitlement | Thêm lệnh đăng ký và vòng đời delegate (T10); **khác đề nghị**: không đọc hồ sơ mà dùng một build setting cho cả entitlement và Info.plist (P-7), đối chiếu bản ký trước phát hành ở mục "Triển khai" — đơn giản hơn, cùng nguồn nên không lệch |
| P2-15 | Đúng: kiểm D chỉ dò liên kết có trong index | D AC-1 dùng danh sách cố định 74 tệp, thử đỏ bằng đổi tên; G-design duyệt trên SHA PR D trước merge (A2) |
| P2-16 | Đúng: chạy lại `write=missing` là no-op; index cần nguồn method/path | Tái lập bằng `FIX-CERT` (chế độ so byte) và `GEN-CLEAN`; index lấy từ OpenAPI theo `operationId` (B3); chỉ T1, T2, T5 chạy bộ sinh (A1); v4: bỏ bộ sinh, P3-11 |
| P2-17 | Đúng: plan tự chứa chuỗi khớp mẫu PEM; pipeline che lỗi; log bị lọc hẹp | Mẫu `-{5}BEGIN …-{5}` không tự khớp; `SCAN-ART` kiểm đọc được và `pipefail`; quét APK và `.app`; log theo đường dẫn thật; thử ba nhánh (A5, QA AC-5); lộ khoá không viết lại lịch sử (A3); v4: P3-08 |
| P2-18 | Đúng: lượt thiếu cấu hình chưa chạy test; `FirebaseInitProvider` có thể tự khởi tạo; thiếu `cd`; chưa lấy token khi khởi động lạnh | `AND-BUILD` có `cd`, mỗi lượt chạy cả hai test và kiểm manifest hợp nhất; P-6 gỡ provider; `-P` đè cấu hình người dùng; T9 AC-2 lấy token khi khởi động |
| P2-19 | Đúng: `PermissionCatalogSyncTest`, `OutboxRelayTests` dùng Testcontainers; hai test dựng trực tiếp `AuthService`/`UserAdminService` | Khoá IT theo lớp dùng hạ tầng (A5); T2 sở hữu và chạy `StudentLearningProviderTests`, `ExpiredTokenLogoutIT`; dòng web vô danh thay bằng tên lớp thật; xoá report cũ trước khi chạy |
| P2-20 | Đúng: thiếu ca thành công xuyên luồng, EXAM/BUNDLE, phiên sẵn/vừa đăng nhập, Deferred bật từ Tài khoản, ≤ 12, hằng poll mặc định, ảnh iOS | Bổ sung vào T9 AC-4…AC-7, T10 AC-5…AC-9 (`PushSnapshotTests`), T8 AC-1, AC-3 |
| P2-21 | Đúng: không có helper trả lại đơn vị; `findExamBuyers` không lọc hoàn và gọi chéo biên; thiếu nguồn tên người tạo và `timing.mode` | Dữ liệu bằng SQL theo `AdminOrderDetailIT`; SQL người mua riêng trong `commerce`; `UserDirectory.findByIds` cho tên; cột `timing_mode` (B1.2); thêm ca O, tìm theo tên/mã/email (T5 AC-2, AC-5) |
| P2-22 | Đúng: `IdempotencyService` không có cờ 201/200; ước tính lại có thể chặn gửi lại; `strip()` khác `.trim()` | Kiểm hợp lệ trong supplier, cờ request-scope (T5); form giữ khoá + thân đã xác nhận, không ước tính lại (T7 AC-2); một quy tắc cắt `\p{IsWhite_Space}`; 409 trước 400 động (B1.3) |
| P2-23 | Đúng: ba mốc hạn khác nhau; đo theo giờ insert; resume chưa tìm lại `SENDING` | `deadline_at = created_at + 1 giờ` của giao dịch (B1.2); đo commit bằng `afterCommit`; worker lấy cả `SENDING` (P-14); `AnnouncementResumeIT` không truyền id; perf NOW và hẹn giờ (T4 AC-7, T6 AC-6) |
| P2-24 | Đúng: `CHECK IN` không loại NULL; nửa cặp lọt; lỗi lô cũ cộng sai | NOT NULL và CHECK cặp (B1.2, T1 AC-1); CAS `failure_count = :seen`, đặt lại khi lô thành công, 5 lô liên tiếp (P-14, T6 AC-5); v4: bỏ bộ đếm lỗi, P3-05 |
| P2-25 | Đúng | G2 ghi Q-1…Q-7; P-6 trỏ Q-7 |
| P2-26 | Đúng | Bỏ vết Web trong T3, T4; audit dẫn `RULES.md` §4; "Bản cài" dẫn đặc tả §5 |

**Vòng 3 (v3 → v4).** Tiếp tục bỏ cơ chế thay vì chồng thêm. Mọi finding đã đối chiếu code thật.

| Finding | Kiểm chứng | Cách xử lý trong v4 |
| --- | --- | --- |
| P3-01 | Đúng: T1 đòi bean listener bắt buộc nhưng triển khai thật ở T4; exporter và IT dựng context thật | Bộ ghi inject danh sách listener **được phép rỗng**; recorder chỉ trong `@TestConfiguration` của IT cần; T4 AC-1 kiểm đúng một enqueuer, không gắn profile (T1, T4) |
| P3-02 | Đúng: `me-notifications-list-200.json` có 4 kind, `totalItems: 4`; certifier so độ dài mảng | T1 AC-2 assert trực tiếp trên hai nhóm dữ liệu riêng; phép so fixture 4 dòng để nguyên ở `MobileNotificationFixturesIT` |
| P3-03 | Đúng: hai bộ khoá không giao nhau vẫn chờ chéo khoá hàng khi đổi chéo token | **Bỏ** khoá token và khoá bản cài; PUT giữ một khoá chung `push-device-put` rồi khoá user (P-9). PUT hiếm nên tuần tự hoá rẻ; T2 AC-4 thêm ca đổi chéo hai user |
| P3-04 | Đúng: PUT cũ của A đến sau PUT của B vẫn qua kiểm phiên; app không có phiên mới khi commit refresh lỗi | Thêm `sequence` do app cấp theo bản cài, từ chối số cũ bằng 409 `PUSH_DEVICE_STALE` dưới khoá (B1.3, P-9); refresh lỗi → luồng phục hồi phiên hiện có, app PUT khi phiên đổi (T9, T10); T2 AC-8(e)(f), AC-9 tách hai thứ tự khoá |
| P3-05 | Đúng: tập rỗng không về `SENT`; CAS `seen` khớp nhầm sau lô thành công | Tập rỗng → `SENT` trong giao dịch chốt; **bỏ** `failure_count`: lỗi tạm theo SQLState làm lại không đếm, lỗi khác là lỗi hẳn → `FAILED` ngay (P-14, B1.2, T6 AC-1, AC-5) |
| P3-06 | Đúng: ĐT 1 nói entitlement bản chạy; Info.plist thật là `Resources/Info-Dev.plist`, `Info-Demo.plist` | Sửa đường dẫn; ghi rõ là ngoại lệ chờ duyệt Q-8, kèm bước đối chiếu `codesign` bắt buộc trước mọi bản ký (P-7, QA "Triển khai"); lane không tuyên bố simulator chứng minh ĐT 1 |
| P3-07 | Đúng: thân rỗng không chạm latch; T3 `Retry` làm hàng 429 xanh; T10 delta rỗng ép fallback | Mỗi task high một vài ca `red:` cụ thể, tự dựng tiền đề bằng SQL, gọi `runOnce()` đồng bộ, assert nghiệp vụ (A6.2); T3 chọn 410 `Unregistered`; iOS chạy ca đỏ bằng `xcodebuild -only-testing`, không qua selector |
| P3-08 | Đúng: mẫu bắt đầu bằng `-` thiếu `-e`; mã thoát producer bị che; APK lượt 1 bị ghi đè; tên tệp cấm không bị kiểm | `-e` ở mọi grep; `SCAN-PKG` giải nén vào thư mục tạm (hỏng → 2), kiểm tên rồi nội dung; chép APK và report sau mỗi lượt; năm ca thử (A5, QA AC-4) |
| P3-09 | Đúng: chưa có ca câu chèn việc thất bại | T4 AC-1 ép lỗi chèn việc sau khi chèn một phần: rollback cả dòng, chấm lại không trùng; T6 AC-5 lô admin chạy lại; Q-6 nêu hệ quả rõ |
| P3-10 | Đúng: CAS lượt trước HTTP; ghi Accepted lỗi 3 lần; nghỉ 2 s sau mỗi vòng | Định nghĩa lần thử = lượt ghi bền, yêu cầu thật ≤ lượt ≤ 5 (B1.5); T4 AC-5 tách chết trước/sau I/O; ghi kết quả thử lại tới hết lease không gọi lại HTTP; chỉ nghỉ khi vòng rỗng, chia đều hai nền tảng, lần gửi admin xử lý mỗi lần một lô (P-13, P-14); perf hai kênh, việc thử lại đến hạn, hai lần gửi chồng nhau |
| P3-11 | Đúng: certifier so ngữ nghĩa, không so byte; tái lập bộ sinh không chứng minh được | **Bỏ** bộ sinh fixture: lane viết fixture như cách repo đang làm (204 là tệp rỗng), certifier không đổi, inventory hai chiều; `GEN-CLEAN` chỉ cho đầu ra `OPENAPI` (B3, A5) |
| P3-12 | Đúng: `ProfileScreenshotTest` dựng cùng danh sách Tài khoản | B4 cho ghi lại đúng sáu method đó khi khác biệt là dòng mới; T9 verify cả lớp; iOS thêm `AccountDeletionRowTests` vào Impact |
| P3-13 | Đúng: lượt 3 thiếu lệnh tạo JSON; không lượt JSON hỏng; không lượt chỉ biến môi trường | `AND-BUILD` bốn lượt có lệnh tạo đầu vào, lượt JSON hỏng, lượt chỉ biến môi trường; kiểm khoá trong `gradle.properties` không in giá trị |
| P3-14 | Đúng: 404 và lỗi mạng bị gộp; thiếu ca mở lại | Tách: 404 → danh sách, lỗi mạng → giữ màn + Thử lại; mỗi loại mở lại chỉ một `POST read` (T9 AC-5, T10 AC-6, AC-8) |
| P3-15 | Đúng: sản phẩm lọc không chụp tên; chưa có ca chạy sau ngừng bán, giờ VN, body 500 | Ghi rõ link dùng mã chụp, tên sản phẩm lọc đọc hiện tại; T6 AC-1 ngừng bán sau tạo; T5 AC-1 body thiếu/500, AC-2 `/estimate` qua HTTP; T7 AC-1 `TZ` khác, AC-2 201 và 200 |
| P3-16 | Đúng: T10 kiểm delta tới SHA QA; `IOS-SCOPE` không thất bại khi fallback; selector kiểm path API | Xử lý gọn hơn đề nghị: **bỏ** sửa selector và `IOS-SCOPE`; `IOS-UT` gọi `xcodebuild -only-testing` với lớp cụ thể; CI cuối fallback theo thiết kế (Q-9). QA chạy hợp mọi lệnh Test plan + Impact, không record ảnh; A1 nói rõ QA chỉ chạy bộ sinh để so |
| P3-17 | Đúng | Header dẫn đặc tả bản 7, D-14 → UNI-3292; **gỡ** mọi chỗ chừa cho SSE (theo điều phối); C4 ĐT 48 thêm T7 AC-6; bốn bảng `notification.*`; bỏ "như v2" |
| P3-18 | Đúng | D AC-1 giữ "đủ 74 tệp bắt buộc" (lệnh hiện tại kiểm đúng thế); `WEB-SHOT` ghi cách tạo rỗng/tải/lỗi, seed đặt thẳng trạng thái, backend không bật `worker` khi chụp |

**Vòng 4 (v4 → v5).** Không thêm cơ chế mới; sửa thứ tự và bằng chứng trên cơ chế đã có. Mọi finding đã đối chiếu code thật.

| Finding | Kiểm chứng | Cách xử lý trong v5 |
| --- | --- | --- |
| P4-01 | Đúng: `UserAdminService.java:855-867` khoá hàng tài khoản rồi mới vô hiệu; PUT chèn dòng cần `KEY SHARE` trên cùng hàng | Một thứ tự khoá cho mọi đường: khoá chung PUT → hàng tài khoản → khoá user; PUT đọc tài khoản `FOR SHARE` trước khoá user (P-9); T2 AC-9 ép xen kẽ cả hai thứ tự, không `40P01` |
| P4-02 | Đúng: `SessionStore.refreshSession` (`:469-475`) chỉ xoay khi sid khác; refresh token do Keycloak cấp | T2 AC-8 tách: refresh thật khi sid không đổi; xoay hai sid khác nhau bằng helper với `refreshSession` thật, dừng sau Lua trước commit, kiểm cả commit và rollback; bỏ suy luận về hiệu lực refresh token (P-9) |
| P4-03 | Đúng: `ManifestTest.kt:92-109` so đúng tập ba quyền | B4 cho T9 đổi thành tập bốn quyền (vẫn `assertEquals`); Impact T9 thêm `ManifestTest` |
| P4-04 | Đúng: lệnh tạo tệp chạy trước `cd`; một `applicationId` `vn.unicom.thi360` (`build.gradle.kts:49`) | `AND-BUILD`: `cd` trước, thư mục tạm đường dẫn tuyệt đối, kiểm tiền đề từng lượt, JSON giả một client, `--rerun`, log Gradle ghi đúng lý do từng lượt |
| P4-05 | Đúng: commit đỏ không có đường sửa hợp lệ để quan sát `PUT` | Ca đỏ T7 là test thuần `toFormValues` với 25 mã; test component `PUT` thật vẫn bắt buộc ở đầu lane |
| P4-06 | Đúng: lệnh ghi lỗi trễ chỉ xét status | Mỗi lô thành công tăng `version`; ghi lỗi hẳn so `version` đã đọc (P-14); T6 AC-5 ép A lỗi trễ sau khi B tiến lên; T6 AC-2 sửa "B chờ" thành bỏ qua theo `SKIP LOCKED` |
| P4-07 | Đúng: CAS thiếu `attempts < 5`; "0 lần thử" mơ hồ; giới hạn ĐT 21 bị ghi như đã duyệt | CAS thêm `attempts < 5`; quét kết thúc việc hết hạn giữ có `attempts = 5` hoặc quá hạn, có log; "không tăng `attempts`" thay "0 lần thử"; giới hạn mất kết quả đưa thành Q-10 |
| P4-08 | Đúng: `existsForUser` dùng script tìm phiên có kiểm ZSET; chưa có hàm lô | T2 thêm `SessionStore.liveSessions` dùng cùng script và điều kiện (B2, P-9); T2 AC-7 kiểm ba ca hash/ZSET/chủ |
| P4-09 | Đúng | T9 AC-5 kiểm extras khởi động lạnh và `onNewIntent`; T10 AC-6 qua delegate thật; logout mất mạng cả hai yêu cầu; bấm từ danh sách rồi mở lại (T9 AC-3, AC-7; T10 AC-4, AC-8) |
| P4-10 | Đúng: mã thoát của `find`/`git ls-files` bị bỏ; `git grep` chỉ thấy tệp đã track | `SCAN-NONE`, `SCAN-PKG`, lệnh tên cấm lưu danh sách và mã thoát riêng (0/1/2); ca thử chạy trong repo git tạm và gói giả |
| P4-11 | Đúng: mốc ngày sẽ trôi khỏi cửa sổ; danh sách admin toàn cục nên đổi tài khoản không ra rỗng | `WA` đặt `TZ`, test dùng đồng hồ giả; form không chặn theo đồng hồ máy khách, 400 của máy chủ hiện dưới ô giờ; rỗng chụp bằng chặn request; 409 bằng lần sửa thứ hai |
| P4-12 | Đúng | 68 là bằng chứng trung gian, QA kiểm 69 (A1); `FIX-OLD` so byte fixture cũ với `integration_base_sha`; T5 chỉ commit đầu ra web, mobile phải không đổi |
| P4-13 | Đúng: lối tắt dashboard sinh từ `NAVIGATION` (`dashboard-view.tsx:52`); header học viên có test vị trí chuông | T7 khoanh lệnh vào hai test quyền, shell, dashboard, navigation và kiểm lối tắt; T8 thêm `student-header.test.tsx`; T9 sửa mô tả ảnh được ghi |
| P4-14 | Đúng | C2 bỏ "bộ sinh fixture"; T7 Spec ghi ĐT 48; chú giải có P3/P4 và ghi bảng vòng cũ là lịch sử |
| P4-15 | Đúng: constructor ở `StudentLearningProviderTests.java:313` | Sửa dẫn chiếu; C3 ghi đường T2→T9 25, T2→T10 24 và phụ thuộc G-design |

**Vòng 5 (v5 → v6).** Không thêm cơ chế; dùng lại `sequence`, `next_attempt_at`, khoá dòng có sẵn. Mọi finding đã đối chiếu code thật.

| Finding | Kiểm chứng | Cách xử lý trong v6 |
| --- | --- | --- |
| P5-01 | Đúng: ĐT 9 chỉ ràng buộc phiên bản; PUT bật lại cùng phiên/token giữ v1 nên DELETE cũ vẫn khớp | `sequence` áp cho **mọi lệnh ghi**; DELETE mang `sequence`, chỉ có tác dụng khi lớn hơn số đã lưu (B1.3, P-9); T2 AC-6 ép cả hai thứ tự; T9/T10 không dùng lại số của DELETE khi bật lại |
| P5-02 | Đúng: CAS chỉ đọc `push_job`, không thấy đổi chủ đã commit sau bước resolve | Gộp resolve và CAS vào **một giao dịch ngắn**, resolve đọc dòng `push_device` `FOR SHARE` qua SPI identity; điểm cho phép gửi là commit của giao dịch đó (P-13, P-9); T4 AC-3 ép đổi chủ, khoá tài khoản, PUT đang chạy |
| P5-03 | Đúng: `NotificationView.java:21` bắt `attemptId` khác null nên list sẽ lỗi trước assert | Ca đỏ T1 chuyển sang unread-count (không map DTO) |
| P5-04 | Đúng: mất kết quả nhiều lần không chỉ "một lần"; nhả giữ không cập nhật mốc | CAS ghi `next_attempt_at = now + delay(k+1)`; Q-10 nói đúng trần 5 lượt/1 giờ; T4 AC-6 mất hai kết quả liên tiếp |
| P5-05 | Đúng: `tee` che mã thoát Gradle; JSON giả chưa có lệnh ở A5 | `set -o pipefail`, lệnh `printf` JSON giả đầy đủ trường ngay trong A5, một nguồn `$T/gia.json`; lượt 4 assert giá trị giả |
| P5-06 | Đúng: `[ -s ] && exit 1` trả 1 khi sạch | Subshell kết thúc bằng `if … exit 1; fi; exit 0`; `SCAN-PKG` kết thúc `exit 0` |
| P5-07 | Đúng: mốc mở lane của T2 có thể chưa có fixture T1; certifier bỏ qua trường động | `FIX-OLD` dùng SHA tích hợp merge vào nhánh **lần cuối** (với T2 đã có T1); thử đổi UUID động phải đỏ |
| P5-08 | Đúng: `PermissionQueryService.java:421-453` tra `permission.object.<group>` | T1 thêm khoá `permission.object.ANNOUNCEMENT` vi/en; T1 AC-7 kiểm `groupName` |
| P5-09 | Đúng | T4 AC-6 thêm cùng thông báo hai máy (A nhận, B hết hạn), số liệu 1/1/0 → 1/0/1; T5 AC-2 và T6 AC-1 thêm xoá mềm sau ước tính |
| P5-10 | Đúng: `dashboard.test.tsx` dùng cây giả, ngoài Owned | Ca lối tắt đặt trong `announcement-permissions.test.tsx` với `NAVIGATION` thật; `dashboard.test.tsx` chỉ là hồi quy |
| P5-11 | Đúng | T2 trỏ AC-8(e); ca đỏ T4 chuyển sang AC-3; ca đỏ T6 ghi hai `runOnce()` |

**Vòng 6 (v6 → v7).** Không thêm cơ chế; chỉ tách bước vô hiệu ra sau commit, dùng lại `Clock`, hàng đợi coordinator, cờ lịch theo mẫu `application-test.yml`. Mọi finding đã đối chiếu code thật.

| Finding | Kết luận | Sửa |
| --- | --- | --- |
| P6-01 | Đúng: giao dịch gửi giữ `FOR SHARE` dòng thiết bị rồi mở giao dịch mới cần khoá chính dòng đó → tự kẹt | `resolveForSend` chỉ đọc (`FOR SHARE OF d`), trả `SESSION_ENDED`; SPI mới `invalidateIfSessionEnded` chạy sau commit (khoá user, đọc lại, kiểm Redis lại, bỏ qua nếu đã đổi/sống, audit cùng UPDATE); sửa P-9, P-13, B1.5, B1.6, T2 AC-7, T4 AC-3 (lô sid chết + sống, PUT chen giữa hai bước, PostgreSQL + Redis thật) |
| P6-02 | Đúng: PUT mất phản hồi rồi tắt quyền thì DELETE dùng phiên bản cũ, 204 mà không hủy | Không nới server; coordinator giữ PUT chưa rõ, gửi lại cùng số/thân/phiên để biết phiên bản rồi DELETE số mới; T2 AC-6 thêm ca máy chủ; T9 AC-2, T10 AC-3 thêm hai thứ tự |
| P6-03 | Đúng: 0 việc vì hết suất bị ngủ 2 s; câu lấy chưa loại claim còn hiệu lực | Chỉ ngủ khi còn suất mà không có việc, hết suất thì chờ suất; câu lấy yêu cầu tới hạn, `attempts < 5`, không claim hiệu lực; T4 AC-6 thêm hai ca |
| P6-04 | Đúng: mốc thời gian lấy trước khi chờ khoá/Redis có thể cũ | `now = Clock.instant()` sau resolve, ngay trước CAS, dùng cho lease/deadline/lịch; không dùng `now()` của PostgreSQL; T4 AC-6 thêm ca đẩy đồng hồ trước CAS |
| P6-05 | Đúng: `AbstractIntegrationTest` bật `worker`; "cờ tắt" chưa định nghĩa; QA gộp hai bài perf | Cờ `*.scheduling-enabled` mặc định `true`, `application-test.yml` đặt `false` (mẫu `:8-11`, T4 và T6 sở hữu khoá của mình, thêm vào B2); perf bật lại bằng `@TestPropertySource` + `@DirtiesContext`; `PushEnqueueIT` chỉ `api`; QA chạy hai lệnh `BE-PERF` riêng |
| P6-06 | Đúng: test luồng Android không có cấu hình bật; kỳ vọng khởi động lạnh mâu thuẫn | Test luồng tiêm trạng thái bật và token giả (kể cả ca đỏ); ba lượt tắt kiểm không gọi SDK; khởi động lạnh tách hai tiền đề (chưa đăng ký → PUT; đã đăng ký cùng phiên, token → không PUT) |
| P6-07 | Đúng | B2 thêm `permission.object.ANNOUNCEMENT`; T9 dữ liệu dùng `$T/gia.json`; chú thích `client_sequence` nói mọi lệnh ghi; dòng cách đọc mã tới P6 |
| P6-08 | Đúng: sửa working tree không làm `FIX-OLD` đỏ; QA thiếu mốc chung | Thử âm trên commit tạm ở nhánh nháp riêng; QA chạy `FIX-OLD` hai lần với mốc T1 và mốc T2 |

**Vòng 7 (v7 → v8).** Theo yêu cầu, rà lại toàn bộ đường đi của worker theo một nguyên tắc và ghi thành **một bất biến** ở đầu P-13 (không HTTP khi đã quá hạn giữ/hạn gửi, không HTTP từ quyết định cũ; mọi bước có thể chờ chạy sau khi đã phát `send()`), kèm một ca chung T4 AC-9 thay cho các ca vá khe ở AC-3, AC-6. Không thêm cơ chế: dùng lại `Clock`, khoá dòng, kho bảo mật có sẵn của app.

| Finding | Kết luận | Sửa |
| --- | --- | --- |
| P7-01 | Đúng: dọn SID chết chạy trước `send()` nên A có thể gửi từ quyết định cũ sau khi B đã lưu `ACCEPTED` | Bất biến gửi P-13 (kiểm `t + 15 s ≤ lease_until`, `t < deadline_at` ngay trước `send()`, không chờ gì giữa commit và `send()`); dọn SID chết (bước 5) sau khi phát hết; ca chung `PushSendInvariantIT` qua năm điểm chờ |
| P7-02 | Đúng: khoá chia sẻ nhiều dòng và PUT sửa hai dòng có thể chờ chéo | Mọi câu khoá nhiều dòng `push_device` theo `id` tăng (worker `FOR SHARE ORDER BY id`, PUT khoá trước hai dòng sẽ sửa); worker gặp `40P01`/`40001` thì rollback, nhả giữ trước I/O; T2 AC-4 thêm ca chuyển token trong lúc resolve |
| P7-03 | Đúng: PUT số mới chỉ đổi metadata không được lưu nên bản gửi lại bị 409 | PUT được chấp nhận cập nhật cả `app_version`, `app_locale` (không tăng phiên bản); so thân chuẩn hoá năm trường trong đúng phiên; T2 AC-2 thêm ca |
| P7-04 | Đúng: hàng đợi chỉ trong bộ nhớ mất khi app bị đóng | Lệnh chưa rõ kết quả lưu bền theo P-8 (Android mã hoá bằng `AndroidKeystoreTokenCipher`, iOS Keychain `ThisDeviceOnly`), nạp lại trước mọi quyết định; T9 AC-2, T10 AC-3 thêm ca dựng lại coordinator |
| P7-05 | Đúng: Android thay thế theo cặp `(tag, id)` | Foreground dùng cặp `(notificationId, 0)` như SDK, `PendingIntent` riêng theo mã; T9 AC-5, AC-6 thêm ca một mục/hai mục và bấm từng mục |
| P7-06 | Đúng: QA chỉ quét APK nhánh tắt; lệnh Android khác không bỏ biến môi trường | Tiền điều kiện chung `AND-ENV` cho mọi lệnh Android; QA quét APK lượt 1 và lượt 4; thử âm APK giả có `assets/google-services.json`; T9 AC-1 kiểm APK lượt 4 |
| P7-07 | Đúng | Ca đỏ Android ghi lệnh riêng `AND-UT '…LogoutUnregistersPushTest.deleteSentBeforeWipe'` cho cả hai SHA, đếm DELETE sau khi `logout()` xong |
| P7-08 | Đúng | Quét ưu tiên `CHANNEL_DISABLED` khi kênh `NOT_CONFIGURED` (P-13 bước 8, B1.5); cột lý do trỏ định nghĩa lượt về B1.5 |

**Vòng 8 (v8 → v9).** Không thêm cơ chế; bất biến đầu P-13 giữ nguyên. Đã kiểm: chưa có mã `push_device` trên nhánh (đối chiếu quy tắc P-9 của plan), mẫu giữ chỗ `SKIP LOCKED` của `EmailMessageStore`.

| Finding | Kết luận | Sửa |
| --- | --- | --- |
| P8-01 | Đúng: `sequence` chỉ so được trong một bản cài; PUT muộn của bản cài đã `TOKEN_MOVED` bật lại dòng và lấy token từ chủ mới | P-9 bước (2c): dòng `TOKEN_MOVED` nhận lại chính digest đã mất → 409 `PUSH_DEVICE_STALE`, không đổi I2; B1.3 thêm lý do 409; T2 AC-4 ca giữ PUT(7, X) của I1 rồi thả; T4 AC-3 kênh giả chỉ nhận tin của B trên X |
| P8-02 | Đúng: ở (c) A còn giữ khoá ghi nên B không thể gửi trước khi thả A; ở (e) "không gọi lại" trái ca mất kết quả Q-10 | Chỉ sửa lịch và kỳ vọng T4 AC-9 theo từng điểm (a)–(e): B chạy một vòng, kiểm theo trạng thái dòng; (c) thả A commit trước rồi mới cho B chạy lại; (e) giữ sau khi kết quả đã commit, ca mất kết quả để ở AC-6/Q-10; P-13 bước 2 ghi rõ `SKIP LOCKED` |

**Vòng 9 (v9 → v10).** Không thêm cơ chế. Đã kiểm: `SessionStore.java:407-414` chỉ kiểm user/realm của phiên, không kiểm chủ token; `EmailMessageStore.java:63-72` đặt `SKIP LOCKED` trong câu chọn; `MutableClock` (`B/shared/testapi`) chỉ đổi giờ.

| Finding | Kết luận | Sửa |
| --- | --- | --- |
| P9-01 | Đúng: DELETE đã commit thì I1 `UNREGISTERED`, bước 2c cũ bỏ qua, PUT muộn lấy lại X | Bước 2c viết thành một quy tắc theo tình trạng digest: X active ở bản cài khác và dòng bản cài gửi PUT đang lưu X (bất kể lý do inactive) → 409, không đổi dòng; bản cài chưa từng giữ X vẫn giành; B1.3 đồng bộ lý do 409; T2 AC-4 và T4 AC-3 tham số hoá DELETE mất / DELETE đã commit, giữ ca bật lại không có I2 trả 200 |
| P9-02 | Đúng: câu lấy chưa loại việc quá hạn nên có thể giữ lại mãi | Câu lấy P-13 bước 2 thêm `deadline_at > :now`; T4 AC-9 (a)/(b)/(c) kiểm trạng thái cuối `FAILED DEADLINE_EXCEEDED`, `claim_token IS NULL` |
| P9-03 | Đúng: điều kiện thời gian loại dòng trước khi cần khoá nên (c) không chứng minh `SKIP LOCKED` | Giữ (c); thêm (c2) gọi trực tiếp câu lấy trên kết nối B khi A giữ khoá, việc đã đủ điều kiện, có việc đối chứng; không quét, không chờ B gửi |

**Vòng 10 (v10 → v11).** Chốt một bất biến token thay cho các nhánh vá; không thêm bảng hay khoá mới (chỉ thêm chỉ mục thường `(token_digest)` để tìm dòng inactive). Đã kiểm: chưa có mã bản cài nào trong `apps/android`, `apps/ios` (sẽ do T9, T10 tạo theo P-8: `SharedPreferences` / tệp Application Support, bị xoá khi gỡ app); Keychain iOS (`TokenStore.swift`) sống qua lần gỡ app nên mục lệnh chờ gắn mã bản cài và bị xoá nếu khác mã hiện tại.

| Finding | Kết luận | Sửa |
| --- | --- | --- |
| P10-01 | Đúng: B đăng xuất trước khi thả PUT cũ thì không còn X active, quy tắc v10 cho I1 bật lại X | P-9 bất biến token: dòng đã mất X cho bản cài khác không bao giờ nhận lại X; khi bản cài nhận X, mọi dòng khác còn lưu X (kể cả inactive) thành `TOKEN_MOVED` dưới khoá theo `id`; PUT cùng digest từ dòng có dấu → 409 bất kể X ở đâu; lệnh vô hiệu khác chỉ chạm dòng active; ghi lý do không chặn cài lại (mã bản cài mới, P-8); B1.2 thêm chỉ mục `(token_digest)`; B1.3 đồng bộ 409; T2 AC-4 ma trận 2 nhánh DELETE × (I2 còn active / B đã đăng xuất) + đối chứng 200; T4 AC-3 bốn ô, kênh giả không nhận tin A trên X |
| P10-02 | Đúng: một suất và việc đối chứng xếp trước thì (c2) xanh dù bỏ `SKIP LOCKED` | (c2): tạo việc đối chứng sau khi A giữ khoá, chỉ hai việc đủ điều kiện, B lấy hai suất, phải trả đúng ID đối chứng trong 5 s trước khi thả A |

**Vòng 11 (v11 → v12).** Theo quyết định của điều phối: không làm xác nhận bằng mã một lần; dùng giới hạn tuổi yêu cầu (P-16). Không thêm bảng hay khoá. Đã kiểm: `SessionStore.java:407-414` không xác nhận bản cài còn trên máy; server có `Clock` bean (`MutableClock` ở `B/shared/testapi` cho test); đặc tả ĐT 9 (`docs/specs/2026-12-13-thong-bao-day.md:102`) buộc DELETE đến trễ trả 204.

| Finding | Kết luận | Sửa |
| --- | --- | --- |
| P11-01 | Đúng: PUT đầu tiên của bản cài cũ (chưa có dòng, chưa có dấu) bị giữ phía máy chủ có thể chuyển X từ B về A | Bác cách sửa của reviewer (mã xác nhận một lần, quá nặng); P-16: filter ghi `receivedAt`, sau khoá chung PUT quá 10 s → 409, không đổi dòng; ghi giới hạn còn lại (chuyển X trong vòng 10 s); B1.3 thêm lý do 409; T2 AC-4 sửa "cả hai 200" thành có điều kiện trong 10 s, thêm ca PUT quá tuổi và đối chứng cài lại hợp lệ; T4 AC-3 kênh giả chỉ nhận tin B; T9 xử lý 409 rồi PUT số mới lần sau. **Lệch có chủ ý với lời điều phối:** không áp giới hạn cho DELETE, vì ĐT 9 buộc DELETE trễ trả 204 (409 trái đặc tả), DELETE không chuyển được X, và bỏ ngầm DELETE cũ sẽ để đăng ký còn active trong khi app tin đã hủy |

**Vòng 12 (v12 → v13).** Theo quyết định của điều phối: không thêm cơ chế khôi phục mới phía app; đổi thứ tự trong P-9 để kiểm bản phát lại trước kiểm tuổi. Đã kiểm: P-9 bước (2) đã so năm trường chuẩn hoá và cùng phiên (P7-03), không ghi gì khi khớp; hàng đợi coordinator T9/T10 đã phát lại đúng PUT chưa rõ kết quả (P6-02, P7-04).

| Finding | Kết luận | Sửa |
| --- | --- | --- |
| P12-01 | Đúng: 409 quá tuổi chạy trước khi trả lại v1, app mất phiên bản cần để hủy | Bác cách sửa của reviewer (lý do máy đọc được + khôi phục mới phía app); P-9: bản phát lại ở bước (2) chạy trước, kiểm tuổi thành bước (2a) chỉ cho PUT có thể đổi trạng thái; P-16 ghi lập luận (phát lại không đổi dòng nên không chuyển được X); B1.3 đồng bộ; T2 AC-4 ca phát lại quá 10 s → 200 v1, không đổi dòng; T9 AC-2, T10 AC-3 ca mất phản hồi → tắt quyền → phát lại quá tuổi → v1 → DELETE → inactive, và ca v2 (phát lại đúng PUT đổi token) |
| P12-02 | Đúng: ca cũ không buộc thời gian chờ khoá tính vào tuổi | P-16 và P-9 (2a) ghi tuổi đo sau khi giữ khoá chung; T2 AC-4 thêm lịch hai kết nối: I2 giữ khoá chưa commit, I1 chờ (xác nhận bằng `pg_blocking_pids`), đẩy đồng hồ qua 10 s, I2 commit → I1 409, không dòng I1, X thuộc I2 |

**Thay đổi phạm vi do người dùng quyết (không phải finding):** Web Push từng thêm rồi bỏ (D-12); chuông poll 60 giây (D-13); SSE tách sang UNI-3292 (D-14), plan này không chứa task hay chỗ chừa cho SSE. Task D và gate G-design trước mọi UI. Trọng số v2 92 → v3 89 → v4 88 (T10 bỏ phần selector), v5…v13 giữ 88; đường găng 31. Q-1…Q-10 đã được người dùng duyệt ngày 2026-12-13 (`RUN/decisions-q.md`); Q-10 được xác nhận lại theo con số đúng ("Vẫn chấp nhận").
