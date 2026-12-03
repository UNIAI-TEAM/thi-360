# Plan triển khai: Dạng đề TSA

> **Trạng thái:** G2 đạt 2026-12-01 (bản 5 `35228685`); bản 6 rà lệch theo `develop` @ `0a118dd2` theo lệnh G2; bản 7 sửa theo review vòng 5; bản 8 sửa theo review vòng 6; bản 9 sửa theo review vòng 7; bản 10 sửa theo review vòng 8; bản 11 thiết kế lại vùng chỉ tiêu dạng trả lời theo spike (`spike/answer-quota-design.md`) và sửa theo review vòng 9; bản 12 sửa theo review vòng 10; bản 13 sửa theo review vòng 11; chờ G3 · **Phiên bản:** 13 (sửa theo review vòng 11: đường cũ không gọi lớp mới ở K3 và xem trước, biên nhận độ nhạy của T4, T7 luôn sau T5) · **Đặc tả:** `docs/specs/2026-11-30-dang-de-tsa.md` (TSA) phiên bản 8, G1 đạt 2026-11-30
>
> **Theo dõi:** issue cha `UNI-2921`. Sub-issue cho từng task mở khi M.Trường cho phép. Chưa có G3 thì không mở lane, không viết mã.
>
> **Cách đọc mã:** ở Phần A–C, `R-n`, `AC-n`, `D-n` là của đặc tả TSA. Trong Phần D, `AC-n` là tiêu chí của task; tiêu chí của đặc tả viết `TSA AC n` (không gạch nối). Nhắc tiêu chí của task khác thì viết `T6 tiêu chí 2`. FTM là `docs/specs/2026-11-19-form-theo-mon.md`. Quyết định `P-n` ở B8 do Author tự lấy ở bước kế hoạch, ghi kèm trong `decisions.md` của đợt chạy.

# Phần A: Cấu hình đợt chạy

## A1. Kho mã và nhánh

- Kho `UNIAI-TEAM/thi-360`, nhánh đích `develop`.
- Nhánh tích hợp 1: `integration/tsa`, tách từ `origin/develop` @ `0a118dd2` hoặc commit mới hơn của `develop`. `0a118dd2` đã có PR #295 (`UNI-2915`, squash), #299, #300. Mốc lúc viết bản 1–5: `origin/develop` @ `734bd7a2`, đầu PR #295 @ `01bfe644`; bản 6 rà lại trên `0a118dd2` (`reviews/plan-rebase-check.md` của thư mục đợt chạy). SHA gốc thật ghi vào `run-manifest.json` lúc G3. **SHA đối chứng** là commit đầu tiên của `integration/tsa` (sau PR #295, trước mọi task); T0 chụp bộ đối chứng 9 kỳ trên đúng SHA này (gọi là `B`).
- Nhánh tích hợp 2: `integration/tsa-app`. Chỉ tạo **sau** khi `G-2820` đạt và T2, T3, T5, T12 đã vào `integration/tsa`: tách từ đầu `integration/tsa`, rồi merge commit `develop` ghi ở `G-2820`. Commit riêng của đợt trên nhánh này chỉ thuộc A1, AND, IOS. `integration/tsa` có thêm commit thì merge sang `integration/tsa-app` ở mỗi cổng wave.
- **Ghép trước QA:** QA1 đạt ở SHA `Q` của `integration/tsa` thì merge `Q` vào `integration/tsa-app`. QA chỉ mở khi `git merge-base --is-ancestor Q integration/tsa-app` trả 0. Hai PR vào `develop` bằng merge commit; nếu PR 1 bị squash thì merge `develop` vào `integration/tsa-app` và đòi `git diff Q origin/develop -- backend packages apps/web-admin apps/web-student e2e contracts` rỗng, trừ tệp do PR khác của `develop` đổi (liệt kê trong báo cáo).
- Nhánh task: `feature/UNI-<issue>-<ten-ngan>`, PR vào nhánh tích hợp của task.
- **Hai PR cuối vào `develop`** (P-9): PR 1 từ `integration/tsa` sau QA1 (web và máy chủ); PR 2 từ `integration/tsa-app` sau QA, chỉ **mở** khi PR 1 đã ở `develop` và `develop` đã merge vào `integration/tsa-app`, nên diff của PR 2 chỉ còn phần app; trước đó PR 2 ở trạng thái "sẵn sàng mở". **Trước khi mở PR 2:** `tested_sha` trong gói bằng chứng phải bằng HEAD của PR 2. Nếu lần merge `develop` sau QA tạo HEAD mới thì chạy lại phần có tệp đổi (tối thiểu bộ hợp đồng, `AND-UT`, `IOS-ALL` và mọi dòng Ảnh hưởng chạm tệp đổi) trên HEAD đó; `git diff --name-only origin/develop...HEAD` chỉ được nằm trong phạm vi sửa của A1, AND, IOS, kể cả khi PR 1 bị squash. PR 1 không chờ PR 2 (R-12, R-14 cho phép). Không PR nào vào `develop` do agent merge.
- Đợt chạy forward-merge `develop` vào `integration/tsa` ở mỗi cổng wave. `#299` (`UNI-2925` tên H-SCA, `f37599c0`) và `#300` (`UNI-2924` danh mục, `e9cb77f6`) đã vào `develop` trước `0a118dd2`.

## A2. Cổng chặn

| Gate | Điều kiện | Trạng thái |
|---|---|---|
| G1 | Đặc tả được duyệt | đạt, 2026-11-30, M.Trường: "duyệt" |
| G2 | M.Trường duyệt plan này; `plan-lint` 0 lỗi; vòng review đóng | đạt, 2026-12-01, M.Trường: "duyệt G2, Q-P1 theo đề xuất, rà lại plan" (bản 5 `35228685`; bản 6 là bản rà theo lệnh đó) |
| G3 | M.Trường cho lệnh bắt đầu; roster xác nhận; SHA gốc đã kiểm | chờ |
| G-2915 | PR #295 (`UNI-2915`) đã merge vào `develop` và `integration/tsa` tách từ mốc có nó | vế 1 đạt: PR #295 vào `develop` ở `0a118dd2` (squash, commit lúc 2026-12-01 04:07 giờ +07, tức 2026-11-30 UTC). Vế 2 chưa kiểm được (chưa có `integration/tsa`): khi ghi `B` lúc G3, `git merge-base --is-ancestor 0a118dd2 B` phải trả 0, kết quả ghi vào `run-manifest.json` trước khi mở lane |
| G-2820 | `UNI-2820` (app học viên) đã có trong `develop`; SHA của commit đó ghi ở `run-manifest.json`. Tạo và ghép nhánh app là việc sau cổng (A1) | chờ; `develop` @ `0a118dd2` chỉ có app giai đoạn 1; nhánh app `integration/app-hoc-vien-cong-thi` @ `59bef92f` (mốc quan sát ngày 2026-12-01; commit lúc 2026-11-30 21:03 giờ +07), chưa có `7acc4cd8..0a118dd2` |

Không task nào mở trước G3. Vế 1 của `G-2915` đã đạt, vế 2 kiểm lúc ghi `B`; khi cả hai đạt thì mọi task wave 1 chỉ chờ G3 và tách từ `integration/tsa`.

## A3. Ủy quyền

Lane được: commit, đẩy nhánh task, mở PR vào nhánh tích hợp, cập nhật trạng thái issue tới `in_review`. Không tự chuyển `done`, không merge vào `develop`, không deploy, không đụng CSDL demo. Ngoài danh sách này phải hỏi.

**Merge PR task vào nhánh tích hợp (Q-P1 = phương án B, M.Trường chọn ở G2, 2026-12-01, `decisions.md` D-36):** Orchestrator merge PR task vào `integration/tsa`, `integration/tsa-app` và ghép `develop`, `integration/tsa` giữa hai nhánh tích hợp khi đủ ba điều kiện trên đúng SHA đầu PR: CI xanh trên một máy bất kỳ (A5), Reviewer clear, Tester đạt. Lời của M.Trường chép nguyên văn vào `builder-state.json`.

- Hai PR cuối vào `develop` (A1) chỉ **mở**, không merge; `develop` do người merge (G4).
- Thiếu một trong ba điều kiện thì không merge. Không task nào ở Phần D nói ai merge.

## A4. Theo dõi

- Mỗi task một sub-issue của `UNI-2921`, tạo sau G2 theo lệnh của M.Trường. Lane trên cty, oracle, devin-mac không chạy `uniai`; Orchestrator ghi thay, mỗi lần dừng có bình luận `[agent]`.
- Bằng chứng: gói bằng chứng của lane theo `verify-evidence.mjs`, lưu ở thư mục đợt chạy `D:/.Vietants_Project/.thi360-dev/tsa/`.
- `PROGRESS.md`, `TASK.md` chỉ Orchestrator sửa, ở cổng wave.

## A5. Môi trường và lệnh

Node ≥ 22, pnpm 10, JDK 21, Docker (Testcontainers). Cài: `pnpm install --frozen-lockfile`. Phần D dùng các tên lệnh sau, thay `<X>` bằng giá trị nêu ở task; nhiều lớp nối bằng dấu phẩy:

| Tên | Lệnh đầy đủ |
|---|---|
| `BE-UT <X>` | `cd backend && ./mvnw -B -ntp test -Dtest=<X>` |
| `PERF-UT <X>` | `cd backend && ./mvnw -B -ntp test -Dtest=<X> -Dgroups=perf` (lớp gắn `@Tag("perf")`; lệnh thường loại nhóm này, `backend/pom.xml:34`) |
| `PERF-IT <X>` | `cd backend && ./mvnw -B -ntp verify -Dit.test=<X> -Dtest=None -Dsurefire.failIfNoSpecifiedTests=false -Dgroups=perf` |
| `BE-IT <X>` | `cd backend && ./mvnw -B -ntp verify -Dit.test=<X> -Dtest=None -Dsurefire.failIfNoSpecifiedTests=false` |
| `BE-ALL` | `cd backend && ./mvnw -B -ntp verify` |
| `OPENAPI` | `BE-IT OpenApiExportIT,MobileOpenApiExportIT`, chép `backend/target/openapi.json` sang `packages/api-client/openapi.json` (chỉ chủ tệp mobile ở B2 chép thêm `backend/target/openapi-mobile.json` sang `contracts/mobile/openapi-mobile.json`), rồi `pnpm --filter @thi360/api-client generate` |
| `WA <X>` | `pnpm --filter @thi360/web-admin test <X>` |
| `WS <X>` | `pnpm --filter @thi360/web-student test <X>` |
| `UI <X>` | `pnpm --filter @thi360/ui test <X>` |
| `WEB-ALL` | `pnpm lint && pnpm typecheck && pnpm test && pnpm build` |
| `E2E <X>` | `pnpm --filter @thi360/e2e test tests/<X>` |
| `AND-UT` | `cd apps/android && ./gradlew :app:generateMobileOpenApiClient :app:testDevDebugUnitTest :app:testDemoDebugUnitTest` |
| `AND-DEV <X>` | `cd apps/android && ./gradlew :app:connectedDevDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=<X>` trên emulator riêng của lane (chỉ lớp dưới `src/androidTest`) |
| `AND-ALL` | `AND-UT`, rồi `cd apps/android && ./gradlew :app:assembleDevDebug :app:assembleDemoDebug :app:verifyRoborazziDevDebug :app:lintDevDebug :app:connectedDevDebugAndroidTest` trên emulator riêng của lane |
| `IOS-T <dest> <X>` | `cd apps/ios && xcodegen generate && xcodebuild test -project Thi360.xcodeproj -scheme Thi360Dev -destination 'platform=iOS Simulator,id=<dest>' -only-testing:<X>`; `<dest>` là UDID iPhone hoặc iPad ghi ở `run-manifest.json` lúc mở lane |
| `IOS-ALL` | `cd apps/ios && xcodegen generate && xcodebuild test -project Thi360.xcodeproj -scheme Thi360Dev -destination 'platform=iOS Simulator,id=<dest>'`, chạy đủ một lượt iPhone và một lượt iPad (gồm `Thi360Tests` và `Thi360UITests`) |

- Biên nhận của mỗi lệnh kiểm thử phải có tên **từng** lớp hoặc tệp nêu ở ô Kiểm thử, kèm số ca > 0. Thiếu một tên là chưa có bằng chứng, dù mã thoát là 0.
- **CI** (`decisions.md` D-37, 2026-12-01): chạy trên máy Devin Linux qua Tailscale, gồm các job `backend`, `web`, các mảnh `e2e`, `android-verify`, `android-emu`; máy dự phòng là `oracle`, `cty`. GitHub Actions không phải cổng. "CI xanh" ở A3 là các job liên quan xanh trên đúng SHA, ở máy bất kỳ, log nằm trong gói bằng chứng. "Cloud runner" ở Phần C, D là các máy CI này.
- **Tệp hợp đồng và job CI:** máy CI không có bộ lọc đường dẫn; Orchestrator chạy mọi job trên mọi SHA, không job nào tự chạy theo `contracts/**`. `paths` của GitHub Actions không phải cổng và không task nào sửa. Mỗi bộ đọc ở bảng dưới **kích hoạt** khi PR của task tạo ra nó merge vào nhánh ghi ở cột "Từ"; trước đó không ai đòi nó. Quy tắc:
  - PR **tạo hoặc đổi** một tệp JSON: "CI xanh" khi các job ở cột cuối xanh trên SHA đầu PR **và** log có tên, số ca > 0 của mọi bộ đọc đã kích hoạt trên nhánh đích cùng mọi bộ đọc do chính PR thêm. Bộ đọc của task chưa merge không bị đòi (ví dụ PR của T1 chỉ cần `PercentCasesTest`, `BlockCountsTest`; PR của T3 chỉ cần `matching-reducer.test.ts`).
  - PR **thêm một bộ đọc**, kể cả khi JSON không đổi: log của chính PR đó có tên bộ đọc và số ca > 0.
  - Bộ đọc đã kích hoạt không được mất: mọi PR sau trên nhánh đó chạy đủ job (không lọc đường dẫn), một bộ đọc biến khỏi log là chưa có bằng chứng.
  - Đối soát: cổng mỗi wave kiểm các dòng đã kích hoạt tới wave đó trên đầu nhánh tích hợp. Bảng chỉ phải **đủ mọi dòng** ở QA1 (bộ đọc của `integration/tsa`, trên `Q`) và ở QA (bộ đọc AND, IOS, trên SHA cuối của `integration/tsa-app`).
  - Biên nhận theo nền: `backend`, `web`: log của job có tên lớp hoặc tệp. Android: log Gradle chỉ in tên task thì kèm báo cáo JUnit XML `apps/android/app/build/test-results/testDevDebugUnitTest/TEST-*MatchingReducerTest.xml` của đúng SHA. iOS chưa có job: biên nhận là lượt `IOS-T <iPhone> Thi360Tests/MatchingReducerTests` trên `devin-mac` ở SHA của nhánh app, kèm kết quả `xcodebuild`; JSON đổi trên `integration/tsa` sau khi IOS đã vào `integration/tsa-app` thì chạy lại lượt này ở lần ghép sang nhánh app tại cổng wave.

| Tệp (task tạo) | Bộ đọc · task tạo bộ đọc · từ nhánh | Job (lệnh trong job) |
|---|---|---|
| `contracts/exam-structure/cases/percent.json` (T1, wave 1) | `PercentCasesTest`, `BlockCountsTest` · T1, cùng PR tạo tệp · `integration/tsa`; `row-counts.test.ts` · T9 (wave 2); `tsa-math-percent.test.tsx` · T13 (wave 3) | `backend` (`./mvnw verify`); `web` (`turbo run test`) |
| `contracts/exam-structure/cases/save-rules.json` (T6, wave 2) | `KindStructureRuleCasesTest` · T6, cùng PR tạo tệp; `tsa-reading-rules.test.tsx` · T14; `tsa-science-rules.test.tsx` · T15 (wave 3); cả ba trên `integration/tsa` | `backend`; `web` |
| `contracts/exam-structure/cases/r16-unit.json` (T6, wave 2) | `TsaR16GateTest` · T6, cùng PR tạo tệp; `tsa-matrix-unit.test.tsx` · T13 (wave 3); trên `integration/tsa` | `backend`; `web` |
| `contracts/exam-structure/cases/answer-quotas.json` (T1, wave 1) | `AnswerQuotaPlanCasesTest` · T1, cùng PR tạo tệp · `integration/tsa`; `AnswerTermCasesTest` · T5 (wave 2); `answer-quota-plan.test.ts` · T9 (wave 2) | `backend`; `web` |
| `contracts/question/matching-drag-cases.json` (T3, wave 1) | `matching-reducer.test.ts` · T3, cùng PR tạo tệp · `integration/tsa`; `MatchingReducerTest` · AND (wave 5) · chỉ `integration/tsa-app`; `MatchingReducerTests` · IOS (wave 5) · chỉ `integration/tsa-app` | `web`; `android-verify`; iOS: lượt `IOS-T` trên `devin-mac` (trên) |

- Bộ đầy đủ chạy trên máy CI. E2E chạy trên stack riêng của lane (compose project `thi360-<task>`), CSDL và cổng riêng.
- Máy `local` thiếu RAM: chỉ chạy lệnh web một tệp và lane Android; không Docker, không `BE-ALL`; không đụng `emulator-5554` của lane khác, không `gradlew --stop`, không `orca worktree rm`.

## A6. Nghiệm thu chung cho mọi task

1. Mỗi `AC-n` của task có kiểm thử nêu ở Kiểm thử chạy trên `tested_sha`; `verify-evidence.mjs` exit 0.
2. Task rủi ro **cao**: tiêu chí ghi "(đỏ trước)" có log đỏ trên SHA gốc trước khi có mã. Bất biến của 9 kỳ ghi "(xanh trước)": so với bộ đối chứng của T0 chụp trên SHA đối chứng, không phải SHA gốc của lane (SHA gốc của lane đã chứa thay đổi của wave trước); không sửa assert, không chụp lại ảnh chuẩn.
3. Màn web: kiểm vi và en, sáng và tối, 390 px và 1280 px; không trộn ngôn ngữ; chuỗi không viết cứng trong component; mỗi khóa có ở cả hai tệp.
4. Kiểm thử đang có chỉ được đổi theo bảng B4. Ngoài bảng phải nêu lý do trong PR và được Orchestrator đồng ý.
5. Code theo `worker-principles.md`; không nới kiểm tra để xanh; không `catch` nuốt lỗi.
6. 9 kỳ cũ không đổi: kết quả kiểm, `PUT`, đề sinh với cùng hạt giống, điểm.

# Phần B: Quy ước

## B1. Hợp đồng chốt trước

Mọi trường JSON dưới đây là **tùy chọn**; cấu trúc của 9 kỳ không có chúng và giữ nguyên nghĩa, kể cả thân `PUT` và `structure_hash` (trường trống không được ghi ra JSON).

**Tài liệu cấu trúc (T1):**

| Chỗ | Trường mới | Nghĩa |
|---|---|---|
| `QuestionBlock` | `questionPercent: BigDecimal` | Số câu dòng theo tỷ lệ (R-3 (b)), loại trừ `questionCount` |
| | `setCountRange: {min, max}`, `setSizeRange: {min, max}` | Chùm trong khoảng; tổng câu con ở `questionCount`; loại trừ cặp `setCount`, `setSize`. Cố định một chiều thì `min = max` |
| | `positionRow: Boolean`, `topicLabel: String` | Dòng vị trí Toán và nhãn chuyên đề |
| `ChildCondition` | `difficultyCode: String`, `label: String` | Độ khó và nhãn kỹ năng của vị trí |
| `ItemShape` | `statementsIn: List<Integer>`, `optionsIn: List<Integer>` | Tập giá trị; loại trừ trường một giá trị cùng tên |
| `AnswerQuota` | `operator: EXACT \| AT_LEAST`, `answerFormats: Set<AnswerFormat>` | Thiếu `operator` là `EXACT`; tập trống là mọi định dạng. Không ghi `operator` khi `EXACT`, không ghi `answerFormats` khi rỗng, nên JSON của 9 kỳ giữ từng byte. Nghĩa và cách giải ở mục "Mô hình chỉ tiêu dạng" dưới |
| `MapidRule` | `unresolved: [{code, name}]` | Mã chưa giải (R-6). Mẫu chỉ có `unresolved`, không có `nodeIds`. Bất biến ở validator (T1): kỳ có `mapidUnresolvedAllowed` nhận `nodeIds` trống khi `unresolved` không trống; trống cả hai thì từ chối; kỳ khác có `unresolved` thì từ chối và vẫn đòi `nodeIds` như hôm nay. Áp ở tạo bài, nạp lại, nhân bản, `PUT` |
| `ExamSection` | `layoutMode: POSITION \| CUSTOM` | Cách thiết lập của Toán |
| | `topicMatrix: [{id, name, gradeCode, nodeIds, unresolved, cells: [{difficultyCode, count}], enforcement}]` | Bảng chuyên đề × độ khó; tách khỏi `topicQuotas` (P-2) |

**Luật cấu trúc của kỳ (T1, P-3):** cột mới `exam.exam_kind_profile.structure_rules jsonb null`, đọc thành `ExamKindStructureRules`; `null` là luật mặc định (30 nhóm mỗi phần, mọi loại câu, không giới hạn riêng). Giới hạn `topicQuotas` **vẫn** là tham số `maxTopicQuotas` đang có (`THI360_EXAM_MAX_TOPIC_QUOTAS`, mặc định 8, `application.yml:184`) cho mọi kỳ, kể cả TSA; `topicMatrixMaxRows` là giới hạn khác, của `topicMatrix`. `GET /exam-kinds` trả thêm `structureRules` để web và máy chủ dùng **cùng một** bộ số; `PUT /exam-kinds/{id}` không nhận và không xóa cột này. Cột không vào `config` của phiên bản công bố để phép so "có thay đổi chưa công bố" của 9 kỳ không đổi. Giá trị của TSA:

```json
{ "maxBlocksPerPart": 60, "topicMatrixMaxRows": 20, "pointsPerQuestion": 1,
  "answerTypes": ["SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "MATCHING"],
  "unitShapes": { "SINGLE_CHOICE": { "options": [4] }, "TRUE_FALSE": { "statements": [3, 4] } },
  "childDifficultyFullCoverage": true, "rowDifficultyGateOnSave": true,
  "positionRowSubjects": ["TOAN"], "rowPercentSubjects": ["TOAN"], "mapidUnresolvedAllowed": true,
  "sections": {
    "LY":   { "sets": [2, 3], "setSize": [3, 5], "numericAnswerMin": 1, "lockedCount": { "FULL": 14, "PART": 14 } },
    "HOA":  { "sets": [2, 3], "setSize": [3, 5], "numericAnswerMin": 1, "lockedCount": { "FULL": 13, "PART": 13 } },
    "SINH": { "sets": [2, 3], "setSize": [3, 5], "numericAnswerMin": 1, "lockedCount": { "FULL": 13, "PART": 13 } } } }
```

Cách chấm **không** đọc cột này: `GradingPolicies.forKind("TSA")` theo mã kỳ chụp ở lượt (T2), nên lượt cũ không đổi khi luật cấu trúc đổi.

**Hàm đếm chung (T1 chốt chữ ký và cài đặt, T5 chuyển mọi nơi đọc):** `BlockCounts.resolve(ExamSection, countOverride?) → ResolvedCounts { Integer of(blockId); Integer allocated(); RowForm form; PercentState percentState }`. Thứ tự: `omitted` → 0; chùm `setCount × setSize`; chùm trong khoảng → `questionCount`; dòng tỷ lệ → phần dư lớn nhất; còn lại như hôm nay. `Percentages.apportion(List<BigDecimal>, int)` (một chữ số thập phân, hòa theo thứ tự), `Percentages.ceil`, `Percentages.mixed` (D-27). Kết quả với tỷ lệ nguyên phải bằng `LargestRemainderApportioner` hôm nay. `resolve` thêm vào lớp `BlockCounts` đang có; các hàm sẵn có `isSet`, `isRemainder`, `configured`, `declared`, `remainder` giữ chữ ký và kết quả.

**Mô hình chỉ tiêu dạng (bản 11, sửa ở bản 12; thiết kế và bằng chứng chạy ở `D:/.Vietants_Project/.thi360-dev/tsa/spike/answer-quota-design.md`, gọi tắt là "spike", mục 8 "Sửa sau vòng 10").** Một bảng chọn đường, một hàm giải, một vị từ khớp, dùng ở mọi tầng (lưu, kiểm, xem trước, công bố, sinh, web):

- **Bảng chọn đường** (bản 12 thay công tắc `extended` của bản 11, P10-2): hàm thuần `AnswerQuotaRoute.of(answerQuotas, rules) → { hasTerms, needsNewResolution }` ở `exam/domain` (T1), bản TypeScript `answerQuotaRoute` trong `answer-quota-plan.ts` (T9). Mọi tầng gọi hàm này; không tầng nào tự suy đường từ dữ liệu. Hai điều kiện quyết hai việc khác nhau:
  - `hasTerms` = có ít nhất một mục `operator = AT_LEAST` **hoặc** một mục có `answerFormats` không rỗng. Quyết **xét tập và toán tử**: vị từ `AnswerTerm.matches` thay phép so mã dạng, phép trùng theo giao tập, hàng phản hồi ghi `key`, `operator`, `answerFormats`, bộ giải nhận `terms` (REST, `minimum`).
  - `needsNewResolution` = `hasTerms` **hoặc** (`rules != null` **và** `unit = PERCENT` **và** có ít nhất một giá trị lẻ). Quyết **quy số**: số yêu cầu tính bằng `AnswerQuotaPlan.resolve` thay cho phép nguyên hôm nay (`intValueExact` rồi `LargestRemainderApportioner`: `ExamCheckQuantities.java:36`, `ExamVersionSnapshot.java:294`, `SolverInputBuilder.java:547` qua `integer` `:609`–`:616`, `PaperBuilder.resolve`, web `resolveQuotaCounts`).

  | `hasTerms` | `needsNewResolution` | Ví dụ | Tập, toán tử, khóa mới, `terms` | Quy số |
  |---|---|---|---|---|
  | sai | sai | mọi danh sách của 9 kỳ; danh sách TSA toàn "Đúng" không tập, `COUNT` hoặc `PERCENT` nguyên | đường cũ: so mã dạng, kiểm trùng bằng `Set<QuestionType>.add` (`ExamCheckRules.java:855`, `:858`), khóa `ans:<mã>`, phản hồi không có khóa mới | đường cũ từng byte (`values`, `rows`, `integer`, `quota`) |
  | sai | đúng | Toán TSA mục tiêu 40, dạng `PERCENT` 50 / 27,5 / 17,5 / 5, toàn "Đúng" không tập | đường cũ: không `terms` (constructor hai tham số), kiểm trùng bằng `Set.add`, đếm theo mã dạng, khóa `ans:<mã>`, phản hồi không có khóa mới | `AnswerQuotaPlan.resolve` hàng 1 bảng dưới: 20 / 11 / 7 / 2 |
  | đúng | đúng | danh sách trộn; "Ít nhất 1" của mẫu Khoa học; hai mục cùng dạng tập rời | đường mới | `AnswerQuotaPlan.resolve` |

  - Nhánh không cờ (hàng đầu) giữ hợp đồng cũ ở mọi tầng và **không gọi** `AnswerQuotaPlan` hay `AnswerTerm` ở bất kỳ đâu (bản 13, P11-1): kiểm trùng K3, số yêu cầu, số đạt, hàng tóm tắt của kiểm (K10, K11) và xem trước (X1, X2), snapshot. Mỗi lời gọi tới hai lớp đó nằm sau điều kiện của bảng ngay tại chỗ gọi: `AnswerQuotaPlan.resolve` chỉ khi `needsNewResolution`; `AnswerTerm.matches` và phép trùng theo giao tập chỉ khi `hasTerms`. Không có ca "đi đường mới mà cho cùng số": kiểm thử phân đường chạy qua bộ chọn đường thật với đường mới ở chế độ báo lỗi khi bị gọi (`Mockito.mockStatic` trên `AnswerQuotaPlan` và `AnswerTerm`, `vi.spyOn` ở web), không dựa vào phép so số (T5 tiêu chí 11, T7 tiêu chí 9, T9 tiêu chí 6).
  - Luật lưu của TSA (L4 của T1, L8 của T6) áp theo `rules != null`, **không** theo `hasTerms`: danh sách TSA toàn "Đúng" không tập vẫn chịu luật giá trị và luật tổng.
  - **Kỳ không có `structure_rules` gửi trường mới (P-18):** validator của T1 từ chối 422 `STRUCTURE_FIELD_INVALID`, trường `sections.answerQuotas`, revision không đổi, khi `rules == null` và danh sách có `hasTerms` (một mục `AT_LEAST` hoặc tập không rỗng); `operator = EXACT` gửi rõ được chuẩn hóa về thiếu và không ghi ra. Vì vậy dữ liệu của 9 kỳ luôn ở hàng đầu bảng. Lý do: cùng cách với `MapidRule.unresolved` (kỳ khác có thì từ chối, B1 trên) và `questionPercent` (`ĐT:172`: ở kỳ khác từ chối); hôm nay khóa lạ bị Jackson bỏ im lặng (L1, `AnswerQuota.java:6` chỉ có hai trường), nhưng sau T1 record có trường nên "bỏ im lặng" không còn là hành vi sẵn có mà phải viết thêm mã lọc. Writer chuẩn cũ không thể tạo `hasTerms` (`ExamStructureCodec.java:42`, `ExamService.java:1277` ghi record hai trường; `answerFormats` của migration `V202611172353__ExamStructureV2.java:329` nằm ở **nhóm**, không ở `answerQuotas.items[]`); jsonb sửa tay ngoài luồng không kiểm kê được và đi theo bảng như mọi danh sách khác.
- **Hàm giải** `AnswerQuotaPlan.resolve(items, unit, count) → { items: [ResolvedAnswerQuota { index, key, answerType, formats, operator, required }], error: { code, required?, available? } | null }`, thuần, ở `exam/domain` (T1), đọc `Percentages`. Luật (đặc tả `ĐT:168`–`:170`, `:260`–`:265`, D-27):

  | Danh sách | Lỗi trước quy đổi | Quy đổi | Lỗi sau quy đổi |
  |---|---|---|---|
  | Toàn `EXACT`, `PERCENT` | Σ ≠ 100: `PERCENT_TOTAL_INVALID` | `Percentages.apportion`, hòa theo thứ tự lưu | — |
  | Toàn `EXACT`, `COUNT` | Σ ≠ số câu: `ANSWER_QUOTA_TOTAL_MISMATCH` (`required` = số câu, `available` = Σ) | giữ N | — |
  | Có `AT_LEAST`, `PERCENT` | Σ`EXACT` > 100: `PERCENT_TOTAL_INVALID`, không quy đổi | các mục `EXACT` cùng mục ẩn "phần tự do" (100 − Σ`EXACT`) đứng **cuối**, chia phần dư lớn nhất; mục `AT_LEAST` = ⌈v × số câu / 100⌉ (`Percentages.mixed`) | Σ sau quy đổi > số câu: `ANSWER_QUOTA_TOTAL_MISMATCH` (`required` = số câu, `available` = Σ) |
  | Có `AT_LEAST`, `COUNT` | — | giữ N | ΣN > số câu: cùng mã |
  | Mọi danh sách | hai mục cùng dạng và tập định dạng giao nhau (tập rỗng giao mọi tập): `ANSWER_QUOTA_DUPLICATE` | | |

- **Khóa của mục** `key` = tên dạng khi tập rỗng (đúng bằng khóa hôm nay); ngược lại tên dạng + `{` + các định dạng sắp theo tên, nối bằng `,` + `}`, ví dụ `SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}`. Khóa dùng cho tiêu chí xem trước `ANSWER_TYPE:<key>`, hàng kiểm, `QuotaRef`, khử trùng ở web. Hai mục cùng dạng tập rời có hai khóa khác nhau (P9-6). `key` là **định danh**, không phải nhãn và không thay `answerType` (P10-7): nhãn dựng từ `answerType` (khóa dịch `questionType.<dạng>`) cộng nhãn của từng định dạng đã chuẩn hóa; nơi chỉ có `criterion` thì giải mã khóa (tên dạng trước `{`, định dạng trong ngoặc) hoặc nối metadata theo phạm vi và khóa (T17). Hàng phản hồi theo từng DTO, chốt bằng ví dụ:
  - danh sách có `hasTerms` [Một lựa chọn: Đúng 50 %, Trả lời ngắn {số}: Ít nhất 10 %] trên 13, hàng kiểm và `SubjectQuotaRow`: `{"answerType":"SINGLE_CHOICE","key":"SINGLE_CHOICE","required":7,…}` (mục "Đúng" không tập: có `key`, **không** `operator`, không `answerFormats`), `{"answerType":"SHORT_ANSWER","key":"SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}","operator":"AT_LEAST","answerFormats":["DECIMAL","FRACTION","INTEGER"],"required":2,…}`; `Compliance`: `criterion = "ANSWER_TYPE:SINGLE_CHOICE"` không `operator`, `criterion = "ANSWER_TYPE:SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}"` có `operator = "AT_LEAST"`;
  - danh sách không `hasTerms` (9 kỳ, và TSA toàn "Đúng" không tập kể cả số lẻ): không khóa mới nào ở cả ba DTO, `criterion = "ANSWER_TYPE:<dạng>"` như hôm nay.
- **Vị từ khớp** `AnswerTerm.matches(code, formats, unitQuotaType, unitFormat)` = `code` bằng `quotaAnswerType` của đơn vị đánh số **và** (tập rỗng **hoặc** định dạng riêng của đơn vị nằm trong tập; đơn vị không có định dạng không khớp mục có tập, `ĐT:261`). Đặt trong `exam.domain.solver` (gói này không import `exam.domain`, nên vị từ nhận chuỗi) do T4 viết; bộ giải (T4), dựng đầu vào (T7), presenter, phân phối, xem trước, snapshot (T5) cùng gọi; web có bản TypeScript `answerTermMatches` (T9). Số thực tế của **mọi** hàng chỉ tiêu dạng của danh sách có `hasTerms` đếm bằng vị từ này trên từng câu đánh số, kể cả câu con theo định dạng riêng (P9-2); danh sách không `hasTerms` giữ phép đếm theo dạng hôm nay (cùng kết quả vì tập rỗng).
- **Bộ ca chung** `contracts/exam-structure/cases/answer-quotas.json` (T1 tạo): ca `route` (bảng chọn đường, T1 tiêu chí 11; Java do `AnswerQuotaPlanCasesTest`, TypeScript do `answer-quota-plan.test.ts` đọc), ca `resolve` (gồm mọi ví dụ số của TSA AC 83, 98, 103) và ca `matches` (gồm 1 câu con `DECIMAL` cùng 1 câu `SHORT_ANSWER` không định dạng: mục câu số đếm 1). Bộ đọc ở A5.
- **Luật giá trị khi lưu ở kỳ có `structure_rules`** (T1, B9 L4): `COUNT`: mọi mục nguyên ≥ 1 (`ĐT:260` "N số nguyên ≥ 1"); `PERCENT`: 0–100, tối đa một chữ số thập phân; mục `AT_LEAST 0 %` khác mục câu số được nhận và không tạo yêu cầu nào ở bộ giải (quy đổi 0); mục câu số của Khoa học phải quy đổi ≥ 1 (T6, `ĐT:255`). Kỳ khác giữ luật hôm nay (spike E-B3: nhận `COUNT` 0 và `PERCENT` 105 ở chỉ tiêu dạng), cộng một luật mới duy nhất: danh sách có `hasTerms` bị từ chối (P-18 ở trên).

**Ngoại lệ Ngữ văn (P-16):** `resolve` không thay cách đếm riêng của Ngữ văn trên `develop` (FTM R-17, ES-D-10, ES-D-11, R2-21): dòng "lấy phần còn lại" đang lược vẫn giữ chỗ số câu của nó trong số câu của môn, khác "`omitted` → 0". Cách đếm đó giữ nguyên, không gọi `resolve`, `ResolvedCounts` không có trường giữ chỗ:

- máy chủ: `LiteratureScale` `isRest`, `isHeld`, `count`, `moved`, `skip`;
- web: `literature-rows.ts` `isRest`, `rowCount`, `heldCount`, `switchedCount`, `literatureCount`, `comparedPoints`, `numbered`, `countsOf`, `knownPoints`.

Các hàm này có tên **từng hàm** (không phải cả tệp) trong danh sách cho phép của `BlockCountReadersTest` và `row-counts-readers.test.ts`, thuộc tập đóng loại (p) của B5. TSA **có** môn `VAN` (phần Đọc hiểu, đặc tả R-1, mẫu `TSA_SUBJECT_VAN`) nhưng **không** dùng chế độ thêm, xóa dòng của Ngữ văn. Chặn theo **kỳ và chế độ**, không theo riêng `subjectCode`; các hàm trên có thể được gọi và tính ra số với bài TSA, nhưng kết quả không được áp vào bài:

- máy chủ: `LiteratureScale.applies` chỉ nhận tám kỳ có sẵn (không có `TSA`); `change` kiểm kỳ trước `moved`, `reload` tính `literature(...)` trước rồi trả 0 khi kỳ không áp; `ExamService` truyền cùng cờ `applies` vào `ExamOverview.changes`;
- web: `isLiteratureSection` chỉ nhận cặp `rowsEditable = ADD_AND_REMOVE`; T9 đăng ký `TSA:VAN` là `FULL`, không theo mặc định `subject === "VAN"` của `registry.ts:154`, nên `syncLiterature` có tính `pathTotals` nhưng trả nguyên phần;
- hình thức mới không vào được môn `VAN` (`rowPercentSubjects`, `positionRowSubjects` chỉ `TOAN`; chùm trong khoảng chỉ `LY`, `HOA`, `SINH`; `questionPercent` ở kỳ khác bị từ chối theo đặc tả R-3).

Kiểm: T1 (`TsaLiteratureGuardIT`) và T9 tiêu chí 2 (`TSA:VAN`), mỗi bên có đối chứng BCA hoặc THPTQG. Thao tác phân biệt có chặn với không chặn là thêm, xóa dòng có điểm và sửa mục tiêu rồi nạp lại; **không** dùng tắt, bật: chỉ nhóm `ESSAY` được lược (`ExamStructureValidator.java:326`), TSA cấm `ESSAY` nên TSA không có nhóm lược được, và ở BCA tắt, bật cũng không đổi thang (`LiteratureScale.java:91`).

**Điểm 1 (P-6):** kỳ có `pointsPerQuestion` thì thiếu hoặc `null` `requiredPointsPerQuestion` nghĩa là 1; mọi đường dựng bộ lọc (T7) đòi điểm **từng câu đánh số**, kể cả câu con, bằng 1. `PUT` có giá trị khác 1 bị từ chối (T6). Kỳ khác: thiếu trường vẫn là không lọc.

**Điểm móc (T1 đặt sẵn, thân rỗng, giữ nguyên kết quả):** `ExamContext { kindCode, scope, partCode, subjectCode, timing, durationMinutes, buildMode, maxScore }` là record bất biến đọc từ hàng bài (`ExamStructureDocument` không có các trường này).

- `KindSaveGate.check(ctx, stored, effective, rules)` trong `ExamService.updateStructure`. Giữ thứ tự hiện có: khóa hàng bài → so revision → đọc bản lưu → `restoreTemplateOwned` → `validate` → **cổng** (nhận tài liệu hiệu lực, không phải thân gửi thô) → ghi.
- `KindCheckRules.check(ctx, doc, rules) → List<Violation>` trong `ExamCheckRules`; vi phạm mức `CHECK` chặn kiểm và công bố, **không** chặn xem trước.
- `TemplateMapidResolver.resolve(doc, kindSubjects)`: mọi chỗ lấy mẫu làm tài liệu làm việc đi qua một hàm `templateDocument(template)` gọi resolver đúng một lần: tạo bài (`ExamService` 498), đổi kỳ hoặc phạm vi (791, gồm `reviewSubject` và `selectSubjectPart`), nạp lại (940), `GET` mẫu (`ExamTemplateService` 142). Các đường chỉ đọc mẫu để so hoặc băm **không** giải mã: `ExamService` 974 (so tổng quan) và 1123 (`restoreTemplateOwned`), `ExamTemplateService.readStructure` (75) qua `ExamCheckTemplateFacts` (79, so khóa), `ExamCheckValidity` (57, băm JSON thô). Tài liệu đã lưu không bao giờ bị giải lại.

T6 điền thân hai lớp đầu, T8 điền thân lớp thứ ba; không task nào khác sửa các điểm gọi này.

**Bộ giải (T4):** `GroupKind.RANGED_SET { total, minSets, maxSets, minSize, maxSize }`; `SectionOnPath.setTotal { min, max }` (giới hạn số chùm trên cả môn); chỉ tiêu dạng (bản 11, thay `AnswerTarget` của bản 10): `SubjectQuota.AnswerQuotas(items, unit, terms)` thêm `List<AnswerTerm> terms` song song theo chỉ số với `items`, `AnswerTerm { Set<String> formats, boolean atLeast }` cùng vị từ `matches`; constructor hai tham số giữ nguyên nghĩa (mọi mục `EXACT`, tập rỗng) nên đầu vào của 9 kỳ không đổi; trùng là cùng mã **và** tập giao nhau (hôm nay chỉ cùng mã, `SubjectQuota.java:61`–`:73`, spike E-S1); danh sách có `AT_LEAST` phải đến với `COUNT` (T7 quy đổi trước). Trong `Prep`, các mục `EXACT` cùng một mục **REST** (số câu − Σ`EXACT`) là một phân hoạch qua `addDim` như hôm nay. **Nghĩa của REST (bản 12, P10-1; `ĐT:264` "câu ngoài số đã khai chỉ được thuộc mục 'Ít nhất' hoặc dạng không có mục 'Đúng' nào"):** một đơn vị vào REST khi và chỉ khi nó **không** khớp mục `EXACT` nào **và** (khớp ít nhất một mục `AT_LEAST` **hoặc** dạng của nó không có mục `EXACT` nào trong danh sách). Đơn vị không khớp mục `EXACT` nào và không đủ điều kiện REST thì không được chọn (`usableFor`, `Prep.java:640`–`:692`). Bản dựng thử của spike (`175b0475:Prep.java:321`) chỉ có vế đầu nên nhận sai: [`SHORT_ANSWER{INTEGER}` Đúng 1, `SHORT_ANSWER{DECIMAL}` Ít nhất 1] trên 13 với 11 câu Trả lời ngắn `TEXT` vẫn đạt, dù dạng Trả lời ngắn có mục "Đúng" và `TEXT` không khớp mục "Ít nhất" nào. Mỗi mục `AT_LEAST` có N > 0 là một `Requirement` có cờ mới `minimum = true`, ngoài phân hoạch: không giới hạn `maxTake` (`PathSearch.java:776`, `:944`), không cấm đơn vị khi quota 0 (`Prep.java:640`–`:692`), kiểm cuối `rem ≤ 0` (`PathSearch.java:859`–`:861`) giữ nguyên nên "≥ N" được thực thi. Mục `AT_LEAST` và mục `EXACT` hợp lệ không bao giờ cùng khớp một đơn vị (cùng dạng thì tập phải rời, `ĐT:265`; P10-12 đã bác). Danh sách không `hasTerms` dựng đúng như hôm nay (constructor hai tham số, khóa `ans:<mã>`), kể cả khi `needsNewResolution` (số đã quy đổi vào là `COUNT`). Đã dựng thử và chạy (spike P-1 đến P-4, 112 ca bộ giải cũ xanh); `CountingUnit` thêm `answerFormat` (định dạng riêng của đơn vị đánh số); `TopicCell { rowId, nodeIds, gradeCode, difficultyCode, min }` thuộc phạm vi gán riêng `TOPIC_MATRIX`; `QuotaRef` có loại `TOPIC_CELL`, `ANSWER_AT_LEAST`, `SET_TOTAL`; mã của `QuotaRef` chỉ tiêu dạng là `key` của mục (bằng tên dạng ở 9 kỳ).

**Nguồn câu (T7):** tách hai khái niệm: **luật loại cứng** (loại của nhóm, loại kỳ cho phép, hình dạng) lọc ứng viên; **chỉ tiêu đếm** vào bộ giải. Danh sách chỉ tiêu dạng có ít nhất một mục "Ít nhất" **không bao giờ** thành danh sách loại được lấy; danh sách toàn "Đúng" giữ cách lọc hôm nay. `SolverInputBuilder.toPathCandidate` (`:631`–`:646`) chép `Unit.answerFormat` (`QuestionSourceAdapter.java:143`–`:152`, đã có, hôm nay bị bỏ) vào `CountingUnit.answerFormat` của từng câu đánh số, kể cả câu con. Cùng quy tắc ở chỉ mục tra ngược: `ExamBlockRefProjector` (dòng 124) chỉ chiếu loại **bị khóa thật** (loại của nhóm, hoặc danh sách toàn "Đúng"), vì `ExamQuestionUsageProvider:134` loại câu theo cột này trước khi tới bộ lọc chung. `CountingUnit.ownGradeCode`, `ownDifficultyCode` là giá trị của **chính** câu con, `null` khi câu con không khai; dùng cho `TOPIC_MATRIX` và độ khó theo vị trí. `gradeCode`, `difficultyCode` giữ cách thừa kế từ ngữ liệu cho mọi tiêu chí cũ. `QuestionSourcePort.Filter.unitRules { answerTypes, optionsIn, statementsIn }` áp theo loại thật của **từng** câu đánh số, kể cả câu con; `ChildCondition.difficulty`; `QuestionSourcePort.explainSets(filter, limit) → List<SetRejection { code, position, dimension, expected, actual }>` (không có đáp án).

**API lượt thi (T2, T12):** đối tượng tùy chọn `scoringPresentation { wholeItem: [TRUE_FALSE, MATCHING], matchingLabel: DRAG_DROP }` ở prepare, state, result, review, đề làm thử; `shortage { partName, subjectName, rowNo, position }` ở start và state, chỉ khi `GENERATION_FAILED` có chẩn đoán. Không thêm giá trị `AbortReason`.

**Kéo thả (T3):** máy trạng thái thuần `matchingReducer(state, event) → { state, change? }`, `event`: `LIFT | DROP_ON_SLOT | DROP_ON_TRAY | DROP_OUTSIDE | UNPAIR | CANCEL | LOCK`. Bộ ca `contracts/question/matching-drag-cases.json` (state đầu, chuỗi sự kiện, giá trị cuối, số lần phát thay đổi) chạy ở `packages/ui`, Android, iOS.

**Bộ ca luật dùng chung web và máy chủ:** `contracts/exam-structure/cases/*.json`, mỗi ca gồm `kind`, `scope`, cấu trúc lưu, cấu trúc gửi, kết quả `accept` hoặc `{code, target}`. JUnit và Vitest đọc cùng tệp. T1 tạo thư mục, lược đồ, `percent.json`. Job CI nào phải chạy và bộ đọc nào phải có tên trong log khi tệp đổi: bảng ở A5. Chủ các tệp còn lại: `save-rules.json`, `r16-unit.json` của T6. T13, T14, T15 chỉ đọc; thiếu ca thì yêu cầu T6 thêm.

## B2. Tệp chung và thứ tự hợp nhất

| Tệp hoặc vùng | Người sửa | Task khác được |
|---|---|---|
| `exam/domain/{QuestionBlock,ExamSection,ChildCondition,ItemShape,AnswerQuota,MapidRule,BlockCounts,Percentages,ExamStructureOps,ExamKindStructureRules}.java` | T1 | chỉ đọc |
| `ExamStructureValidator.java` | T1 (chữ ký nhận luật kỳ, bất biến `unresolved`, cổng giá trị tỷ lệ của B5, B9 L4–L6), rồi T6 | chỉ đọc |
| `ExamService.java` | T1 (gồm mọi điểm móc B1) | chỉ đọc |
| `ExamTemplateService.java` | T1 (điểm móc B1) → T5 (chỉ bốn hàm đếm câu của tóm tắt mẫu, B5; T5 phụ thuộc cứng T1 nên không chồng) | chỉ đọc |
| `BlockCountReadersTest` và danh sách cho phép của nó; `row-counts-readers.test.ts` và danh sách của nó (B5) | T5; T9 | task merge sau (T6, T7, T8, T11 phía Java; T10, T13–T15, T17 phía web) chỉ thêm, xóa mục của tệp mình sở hữu |
| `backend/src/test/java/vn/unicom/thi360/exam/tsa/TsaStructureFixtures.java` (hàm dựng bài TSA cho IT) | T1 | T5 dùng; T6 được sửa hình dạng fixture cho hợp luật lưu TSA, không sửa assert của lớp nào (B4) |
| `exam/application/structure/{KindSaveGate,KindCheckRules}.java`; `exam/application/TemplateMapidResolver.java` | T1 tạo thân rỗng; T6; T8 điền thân | — |
| `ExamCheckRules.java` | T1 (điểm móc) → T5 (chỗ đọc số câu, cổng tỷ lệ và luật danh sách chỉ tiêu dạng, B5, B9 K2–K8) → T11 (thông điệp, đích lỗi) | T6 chỉ đọc |
| `ExamQuestionUsageProvider.java` | T7 | chỉ đọc |
| `ExamBlockRefProjector.java` | T7 | chỉ đọc |
| `backend/src/test/resources/{baseline,tsa}/**`, `exam/baseline/**` | T0 | chỉ đọc; không chụp lại. Ngoại lệ: task đổi chữ ký sản phẩm được sửa riêng `BaselineAdapter.java` cho biên dịch |
| `ProductCard.java`, `StorefrontProjector.java`, `apps/web-student/src/features/storefront/**` | T5 (hai tệp máy chủ); T16 (web) | chỉ đọc |
| `ExamCheckUnitEngine`, `ExamCheckUnitSummary`, `ExamCheckPathPresenter`, `ExamCheckDistribution`, `PreviewCompliance`, `PreviewPaperOrdering` | T5 → T11 | T17 chỉ đọc phản hồi |
| `exam/api/ExamCheckApiModels.java` (`AnswerQuota`), `exam/api/ExamPreviewController.java` (`SubjectQuotaRow`, `Compliance`) | T1 (trường cấu trúc B1) → T5 (trường tùy chọn `key`, `operator`, `answerFormats` của hàng chỉ tiêu dạng và `Compliance.operator`, mỗi trường `@JsonInclude(NON_NULL)`; hàng được dựng ngay trong tệp của T5: `ExamCheckPathPresenter.java:411`–`:421`, `ExamPreviewService.java:792`, `PreviewCompliance.java:377`) → T11 | T17 chỉ đọc |
| `SolverInputBuilder.java`, `MapidRuleCompiler.java`, `questionbank/**` (bộ lọc nguồn) | T7 | T5 không sửa hai tệp đầu |
| `exam/domain/solver/**` (gồm `AnswerTerm`, B1) | T4 | T5, T7 chỉ gọi `AnswerTerm.matches` và dựng đầu vào; lỗi bộ giải trả về T4 hoặc task sửa riêng |
| `attempt/domain/grading/**`, `AttemptStateResponse`, kết quả, xem lại, làm thử | T2 | T12 thêm `shortage` sau T2 |
| `packages/api-client/openapi.json`, `src/schema.d.ts` | task có đổi API sinh lại bằng `OPENAPI` | xung đột thì **sinh lại** từ mã đã rebase, không sửa tay |
| `contracts/mobile/openapi-mobile.json` | T12; T5 chỉ khi endpoint thẻ đã có trên nhánh; A1 sinh lại sau `G-2820` (qua `MobileOpenApiExportIT`, chỉ khi API mobile có trường tùy chọn), A1 | — |
| `apps/web-admin/src/features/exams/{types,api-mapping,subject-matrix,answer-quota-plan}.ts` (`subject-matrix.ts`: `resolveQuotaCounts` và `subjectAllocation`, B9 W6; `answer-quota-plan.ts` mới: bản TypeScript của `AnswerQuotaPlan.resolve`, `AnswerQuotaRoute.of` (`answerQuotaRoute`) và `answerTermMatches`), `subject-forms/{registry,row-list-form,row-list-model,row-editor,fit,navigation,subject-form-header,reference-block}`, `exam-structure-view.tsx`, `exam-structure-quick-check.ts`, `components/exam-structure-subject-panel.tsx` | T9 | T13, T14, T15 gắn phần của mình qua điểm cắm T9 tạo (B3); chỉ thêm tệp mới trong thư mục riêng |
| `apps/web-admin/src/features/exams/{mapid-rules,mapid-rule-budget,mapid-rule-form-conflicts,difficulty-budget,matrix}.ts` | T9 | T13 chỉ gọi |
| `subject-forms/tsa/set-fields/**` (ô khoảng số chùm, cỡ chùm, tổng; fixture và API), `__tests__/tsa-payload-harness.ts` | T9 | T14, T15 chỉ dùng; thiếu thì yêu cầu T9 thêm |
| `subject-forms/tsa/answer-quotas/**` (trình sửa danh sách chỉ tiêu dạng và vùng soạn đơn vị của danh sách, B9 W14, W16), `subject-forms/tsa/matrix-unit/**` (vùng soạn đơn vị ma trận mức môn, B9 W12) | T9 tạo điểm cắm rỗng, gắn cho cả năm cặp TSA → T15 (`answer-quotas`), T13 (`matrix-unit`) | T15 dùng `matrix-unit` sau T13 (phụ thuộc mềm) |
| `apps/web-admin/src/features/exams/{review-api,review-types,review-compliance}.ts`, `components/exam-preview-compliance.tsx` (toán tử của hàng tuân thủ, B9 W13) | T17 | — |
| `__tests__/tsa-payload-{math,reading,science}.test.tsx` | T13; T14; T15 | mỗi task một tệp |
| Mọi tệp mã sản phẩm khác của `apps/web-admin/src/features/exams/**` có chỗ đọc số câu của nhóm (B5), trừ `exams/trial/**` | T9, chỉ đổi phép đọc sang `row-counts.ts`, không đổi giao diện | task sau sửa phần của mình trên bản đã chuyển |
| `apps/web-admin/src/features/exams/components/block-matrix-editor.tsx` | T9 (chỉ kiểu prop số câu nhận `null` và trạng thái "—" khi `null`, B5; prop `order` chuyển tới `computeAllocation` ở `:77`, mặc định `"axes"`, P10-10) → T13 | T15 dùng lại vùng soạn đơn vị sau T13 (phụ thuộc mềm) |
| `packages/ui/src/question/matching*.tsx`, `match-select.tsx`, `question.tsx` | T3 → T16 (ghi chú, nhãn) | T10 không sửa |
| `apps/web-student/src/features/attempt-player/**` | T10 → T16 | — |
| `apps/*/src/messages/{vi,en}.json`, `messages*.properties`, `ui-strings.ts` | mọi task, chỉ thêm khóa dưới nhánh riêng: `exams.tsa.math`, `.reading`, `.science`, `.rows`, `.check`, `attempt.tsa`, `question.drag` | không sắp xếp lại tệp |
| `e2e/tests/**` | task sở hữu tệp của mình; `qa-nine-kinds`, `exam-preview-nine-kinds` và helper chung chỉ T18, QA1 | — |
| `PRD.md`, `ARCHITECTURE.md`, `DESIGN.md`, `docs/specs/**` | T19 | task khác gửi nội dung trong báo cáo lane |

## B3. Migration, mã sinh và quy ước

- Ba migration, mỗi cái một chủ: danh mục `TSA` (T1, `db/migration/catalog/`), cột `structure_rules` cùng hồ sơ TSA (T1, `db/migration/exam/`), 9 mẫu (T8, sinh bằng `build.mjs`, `db/migration/exam/`). Dấu thời gian lấy lúc mở PR, muộn hơn mọi migration trên `develop` (mốc ở `0a118dd2`: danh mục `V202611301900__hsca_official_name.sql` của #299, exam `V202611200713`); không `outOfOrder`; không sửa migration đã merge.
- Hai migration T1 đổi số theo UNI-3013: danh mục `V202612020130`, hồ sơ `V202612020131`; cả hai chạy sau `V202612012326` của `develop` và trước bộ mẫu T8 (`V202612020133`).
- Migration hồ sơ: chèn hồ sơ TSA khi chưa có (`ON CONFLICT DO NOTHING`), rồi chỉ đặt `structure_rules` khi đang `NULL`. Cột của 9 kỳ để `NULL`.
- Điểm cắm ở form (T9): `row-editor.tsx` và `row-list-form.tsx` gọi `kindPanels[kind][subject]` gồm `SectionHeaderPanel`, `RowPanel`, `rowRules`. T9 đăng ký sẵn năm cặp TSA với thành phần rỗng đặt ở `subject-forms/tsa/{math,reading,science}/index.ts`; T13, T14, T15 mỗi task chỉ sửa thư mục của mình.
- Luật web của bước 2 là phần tử thêm vào `formBlockingIssues` qua `rowRules`, chạy trên bản đang soạn của mọi môn (D-25); cùng bộ ca với máy chủ.
- Số liệu chuẩn độc lập của phụ lục A, B và 10 vị trí Đọc hiểu: `backend/src/test/resources/tsa/{appendix-a,appendix-b,reading-positions}.json`, T0 chép tay từ đặc tả G1 và ghi SHA đặc tả trong tệp; không sinh từ `tsa.templates.mjs`. Nhánh tài liệu không có trong checkout của runner nên không kiểm thử nào đọc tệp `.md`.
- Bộ nguồn kiểm thử chung: `backend/src/test/java/vn/unicom/thi360/exam/tsa/TsaSourceFixture.java` (T7 tạo). Mỗi IT dùng schema và mã câu riêng, không dựa vào dữ liệu dev.
- `ExamCheckRulesStamp.CURRENT` **không** đổi: đổi sẽ làm kết quả kiểm của HSA, QDA hết hiệu lực.
- Thư viện mới: `@dnd-kit/core` `^6.3.1` vào `packages/ui` (đã có ở web-admin; PR của T3 nêu lý do theo `RULES.md`). Không thư viện khác.

## B4. Kiểm thử đang có: giữ và đổi

| Kiểm thử | Xử lý | Task |
|---|---|---|
| `CatalogSystemValuesMigrationIT`, `ExamKindProfileIT`, `ExamKindSeedUpgradeIT` | Đổi số kỳ 9 → 10, thêm ca TSA; ca của 9 kỳ giữ assert, gồm hai ca H-SCA của #299 trong `ExamKindSeedUpgradeIT` | T1 |
| `ExamMapidRulesIT` | Thêm phương thức mới cho TSA (T1 tiêu chí 3: gửi `mapidMode`, đòi 200 và đọc lại mode, quy tắc). `everyKindSavesMapidModeForEverySubject` (dòng 450–461), `anotherKindCannotSaveMapidMode` (dòng 463–477, gồm assert 422 và `MAPID_KIND_NOT_ALLOWED`) và `@CsvSource` bộ chọn cũ (dòng 561) giữ nguyên; có thể thêm hàng `tsa,<môn>` vào dòng 561 chỉ để kiểm tương thích, không làm bằng chứng TSA AC 4 | T1 |
| `PublishedExamPortIT` | **Không sửa** (xanh trước); ca `ESSAY, 1, omitted = true` giữ nguyên (P-17) | T5 |
| `ExamVersionSnapshotTest` | Thêm các ca của T5 tiêu chí 9 cho `resolvedQuotas` (dòng tỷ lệ có ma trận dòng, tỷ lệ một chữ số thập phân, danh sách trộn, golden kỳ cũ có nhóm lược); ca cũ giữ assert | T5 |
| `SolverInputBuilderTest` | Thêm hai ca của T7 tiêu chí 13 và ca `answerFormatReachesCountingUnit` của T7 tiêu chí 9; ca cũ giữ assert | T7 |
| `ExamPublishIdempotencyIT` (assert `resolvedQuotas` ở dòng 216–217) | **Không sửa** (xanh trước); đối chứng `resolvedQuotas` của kỳ cũ không đổi | T5 |
| IT TSA của T1, T5 có `PUT` bài TSA (`ExamMapidRulesIT` phương thức TSA, `TsaLiteratureGuardIT`, `TsaStructureFieldsIT`, `TsaUnresolvedRuleIT`, `KindHooksIT`, `TsaPercentSaveIT`, `PercentRowsIT`, `PublishedPercentBlocksIT`, `TsaProductCardIT`) | Dựng bài qua `TsaStructureFixtures` theo luật lưu của đặc tả (R-3 đến R-5) ngay cả khi T6 chưa vào. T6 vào mà một ca đỏ vì fixture sai luật lưu TSA thì T6 sửa hình dạng trong `TsaStructureFixtures`, không sửa assert; ca đỏ vì assert là lỗi thật, trả task chủ | T1, T5, T6 |
| `ExamTemplateTotalsIT`, `ExamTemplateExtendedContractIT`, `ExamTemplateOrderIT` | Thêm 9 mẫu `TSA_*` vào danh sách kỳ vọng; mẫu cũ giữ nguyên | T8 |
| `SectionRowDifficultyTemplatesIT` | Tự quét mọi mẫu `STANDARD` và đòi `SectionRowDifficulty.find` rỗng, nên 9 mẫu TSA tự vào và phải đạt R-16; chỉ thêm `TSA` vào `.contains(...)` | T8 |
| `LiteratureScaleTest`, `ExamLiteratureRowsIT`, `literature-rows.test.ts`, `literature-rows-form.test.tsx`, `exam-subject-row-form.spec.ts` | **Không sửa** (xanh trước); P-16 | T1, T5, T9 |
| `subject-form-registry.test.ts` ("75 cặp") | 75 → 80 cặp; 75 cặp cũ giữ từng dòng | T9 |
| `ExamStructureValidatorTests` | Thêm ca giá trị tỷ lệ của T1 tiêu chí 10 (B9 L4–L6); ca cũ giữ assert | T1 |
| `SectionRowDifficultyTest` | Thêm ca dòng tỷ lệ (T5 tiêu chí 1) và ca tỷ lệ lẻ (T5 tiêu chí 3, B9 K12); ca cũ giữ assert | T5 |
| `subject-form-fit.test.ts`, `subject-matrix.test.tsx` | Thêm ca TSA của T9 tiêu chí 11 (B9 W4, gồm `TSA:VAN` có điều kiện vị trí) và tiêu chí 6 (B9 W6, mục theo khóa); ca cũ giữ assert | T9 |
| Kiểm thử `review-*`, `exam-preview-compliance*` của web-admin | Thêm ca toán tử của T17 tiêu chí 6; ca cũ giữ assert (hàng không có `operator` so như hôm nay) | T17 |
| `SubjectQuota`, `Prep`, `PathSearch` (kiểm thử gói `exam.domain.solver`) | **Không sửa** (xanh trước): constructor hai tham số và đường cũ giữ nghĩa; ca mới ở `AnswerAtLeastTest` | T4 |
| `exam-structure` và `subject-*` còn lại của web-admin (trừ hai tệp ở hàng trên) | Giữ nguyên, xanh trước và sau | T9, T13–T15 |
| `matching.test.tsx`, `matching-math.test.tsx`, `keyboard-a11y.test.tsx`, `touch-targets.test.tsx` | Phần `select` và xem lại giữ assert; thay ca `pick` bằng ca kéo thả | T3 |
| `matching-help.test.tsx` | Đổi câu chữ dòng luật | T3 |
| kiểm thử xem trước câu ở `apps/web-admin/src/features/questions/**`, `trial-paper.test.tsx`, `attempt-player.test.tsx` | Đổi cách thao tác, **giữ** mọi assert về giá trị gửi và điểm | T10 |
| `catalog-section.test.tsx`, `StorefrontQueryServiceTest` | Thêm TSA vào danh sách | T16 (web), T1 (máy chủ nếu liệt kê cứng) |
| `question-kit-visual.spec.ts`, `attempt-visual.spec.ts` | Ảnh chuẩn của câu Ghép đôi chụp lại; ảnh câu loại khác không đổi | T3, T10 |
| `qa-nine-kinds.spec.ts`, `exam-preview-nine-kinds.spec.ts`, `published-exam-set.spec.ts`, `PublishedExamSetIT`, `PublishedExamSetProfileIT` | Thành mười kỳ, giữ ca cũ | T18, QA1 |
| `ItemGraderTest`, `HalfCreditMultipleChoiceTest`, `HscaVsatGradingIT`, `AnswerValueValidatorTest` | **Không sửa** (xanh trước) | T2, T10 |
| `fixtures` cũ: `exam-templates-dot3.json` của web, mẫu và `expected-totals.json` của 9 kỳ | **Không sửa** (T0 khóa bằng hash) | T0, T8, T9 |
| `ExamCheckDistributionTests`, `FlexibleSetTest`, `PaperSolverOracleTest`, `MapidRuleConflictTest`, `SubjectFormLimitsTest` | **Không sửa** (xanh trước); chỉ thêm ca mới ở lớp mới | T4–T7 |

## B5. Nơi đọc số câu của dòng phải chuyển (T5, T7, T9)

- T5: `ExamCheckRules` (các chỗ quanh dòng 422, 576, 820–881, 1228, 1329, 1355–1361, 1442 trên PR #295), `ExamCheckUnitEngine` 279, `ExamCheckPathPresenter`, `ExamCheckUnitSummary`, `ExamCheckDistribution`, `ExamStructurePresentation`, `SectionRowDifficulty`, `MapidRuleConflicts` 219–229, `PublishedExamReader` (chỉ phần phân bổ; số cấu hình của nhóm lược giữ theo P-17), `ExamPreviewService`, `PreviewPaperOrdering`, `PreviewCompliance`, `DefaultExamChecker` 331–335, `ExamOverview` (chỗ đọc số câu chung; nhánh Ngữ văn nhận cờ `literatureRowsFree` do `ExamService` truyền bằng `LiteratureScale.applies`, rồi gọi `ExamCheckRules.literatureCount`, `LiteratureScale.matchesRows`, `followsRows`, `literature`; `ExamOverview` không gọi `LiteratureScale.change`, việc đó ở `ExamService`; `Change.literatureCount` kiểu `Integer` giữ nguyên), `exam/devdata/MiniStructure`, `ExamVersionSnapshot` (tổng câu, điểm của đường khi công bố; `resolvedQuotas` hôm nay cho nhóm thiếu **cả** `questionCount` lẫn cặp `setCount`/`setSize` nhận `total − fixed` (`ExamVersionSnapshot.java:270`–`:272`), nên hai dòng tỷ lệ cùng nhận cả số của môn. Sửa: môn có ít nhất một nhóm mang `questionPercent` đọc số nhóm qua codec và `resolve`; mọi môn khác, kể cả môn TSA không có dòng tỷ lệ, giữ đúng công thức hôm nay, gom vào một hàm tên `legacyCounts` (`:235`–`:240` tổng nhóm trực tiếp của option, `:262`–`:272`: `fixed` cộng cả số cấu hình của nhóm lược, nhóm có `questionCount` nguyên lấy số đó, thiếu thì lấy tích `setCount × setSize`, thiếu cả hai thì `total − fixed`), mục loại (p) dưới (P7-5; không liên quan P-17, vốn chỉ nói về `BlockSummary`). Phép quy tỷ lệ `quota` (`:288`–`:303`) theo mục "Tỷ lệ và số câu trên đường chạy thật" dưới; nhóm trong proof của bộ giải là số đã giải, loại (c), chỉ khi proof mang số câu của nhóm, nếu không thì lấy số qua `resolve` theo id nhóm; `collectOmitted` là loại (b) theo P-17), `ExamTemplateService` (chỉ `addSectionBlockCounts`, `addDirectBlockCounts`, `fixedBlockCount`, `isRemainderBlock` của tóm tắt mẫu, `ExamTemplateService.java:203`–`:252`; B2). Chỗ đọc khóa chuỗi chỉ của phần, môn, đường hay nhận biết hình thức nhóm là loại (b), có mục: `PublishedExamReader` (số của phần, môn, đường), `ExamPreviewStore.java:116` (số của phần), `ExamVersionChanges.java:30` (`has("setCount")` để nhận biết nhóm). `LiteratureScale` **không** chuyển: các hàm ở ngoại lệ Ngữ văn (B1, P-16) vào danh sách cho phép.
- T7: `SolverInputBuilder` 528–534, 619; `MapidRuleCompiler` 181–196. T7 có cạnh mềm T5 nên chưa bao giờ có trên head của PR T5 tại mốc duy nhất ở mục `until` dưới (head đã cập nhật theo nhánh đích ngay trước merge): T5 ghi các chỗ này là mục `until: T7`, T7 xóa mục (bản 13, P11-3).
- T1 rồi T6 (`ExamStructureValidator`): các chỗ đọc ở `validateBlock` (`nonNegative` của `questionCount`, `setCount`, `setSize`, `ExamStructureValidator.java:279`–`:281`; chỉ số slot không quá `setCount` nhập, `:318`) kiểm **chính giá trị nhập**, không được thay bằng số đã giải: mục loại (b) theo tên hàm, chủ T1 → T6. Hàm mới của T1, T6 đọc giá trị nhập cũng mỗi hàm một mục; không miễn cả lớp.
- **Tỷ lệ và số câu trên đường chạy thật** (P7-2, P8-1 đến P8-4; không phải chỗ đọc số câu nên scanner không bắt). Danh sách đủ mọi cổng và phép chuyển đổi, theo thứ tự chạy ở sáu đường (lưu, kiểm, xem trước, công bố, sinh, web), kể cả chỗ đã xét mà không đổi, là **bảng đường đi B9**; mục này chỉ nêu cách sửa. Đặc tả cho tỷ lệ tối đa một chữ số thập phân (`ĐT:176`, TSA AC 97, 98, 99, 102), danh sách trộn "Đúng" và "Ít nhất" có tổng tỷ lệ dưới 100 % (`ĐT:170`, D-27, TSA AC 103) và danh sách số câu có "Ít nhất" với tổng N dưới số câu (`ĐT:264`, TSA AC 83; mẫu Khoa học chỉ có "Ít nhất 1", `ĐT:266`). Hôm nay **mọi** đường chặn hoặc làm sai các đầu vào đó trước cổng TSA nào:
  - T1, đường lưu (B9 L1, L4–L6). `ExamStructureValidator.validate(doc, maxTopicQuotas, rules)` có một hàm kiểm giá trị tỷ lệ dùng chung cho ba chỗ: ô ma trận qua `validateDimensionValues` (`ExamStructureValidator.java:506`–`:521`, gọi từ ma trận môn `:145` và ma trận dòng `:289`), mục chỉ tiêu dạng (`:147`–`:154`) và `questionPercent` của dòng (trường mới, B1). Với `rules != null` (kỳ có `structure_rules`, hôm nay chỉ TSA) và danh sách `unit = PERCENT`, cùng mọi `questionPercent`: nhận 0–100, tối đa một chữ số thập phân (`stripTrailingZeros().scale() <= 1`); thay `requireInteger` ở `:520` và `:153` cho đúng các giá trị đó. `COUNT` của mọi kỳ và mọi danh sách của kỳ không có `structure_rules` giữ `requireInteger` như hôm nay (A6 mục 6). Từ chối là 422 `STRUCTURE_FIELD_INVALID` với trường như hôm nay (`sections.matrix.byDifficulty`, `blocks.matrix.byGrade`, `sections.answerQuotas`, `blocks.questionPercent`), revision không đổi. Luật tổng, hình thức dòng, danh sách trộn và R-16 khi lưu là của T6 (B9 L8), chạy **sau** hàm này nên không thấy được giá trị mà hàm này từ chối.
  - T5, đường kiểm, xem trước, công bố (B9 K2–K13, X1, X2, U2–U4):
    - (i) Phép quy: **chỉ** các lời gọi `LargestRemainderApportioner` có hôm nay (số câu, hoặc số lệnh hỏi `PROMPT`; mẫu số nguyên) đổi sang `Percentages.apportion`, và bỏ `intValueExact` trên tỷ lệ trước các lời gọi đó; chỉ tiêu dạng của danh sách có `needsNewResolution` (bảng chọn đường B1) đi qua `AnswerQuotaPlan.resolve` (bên trong dùng `Percentages.mixed`, D-27), danh sách khác giữ phép nguyên hôm nay. Nhánh theo **điểm** trả `BigDecimal` không qua phép phân số câu nguyên và không đổi (P8-4): `ExamCheckDistribution.java:435`–`:436`, `PreviewCompliance.java:365`–`:366`, cùng phép quy của `examQuotas` (`ExamCheckDistribution.java:329`–`:341`, `PreviewCompliance.java:337`–`:360`). Nơi hôm nay không phân nhánh theo `basis` (`ExamPreviewService.resolve`, `ExamVersionSnapshot.quota`) giữ đúng nghĩa đó. Với tỷ lệ nguyên kết quả bằng hôm nay (T1 tiêu chí 6). Phép của `ExamPreviewService` (`PaperBuilder.resolve`, `:817`–`:825`) và `PreviewCompliance.requirements` (nhánh không `POINTS`, `:367`) gom về một helper thuần mức gói `PercentQuotaCounts` (giá trị, đơn vị, mẫu số → số câu) mà cả hai gọi (P8-5); với chỉ tiêu dạng của danh sách có `needsNewResolution` helper gọi `AnswerQuotaPlan.resolve`, không tự quy đổi lần thứ hai; danh sách không `needsNewResolution` (mọi dữ liệu 9 kỳ) đi phép nguyên của helper như `resolve` hôm nay (`ExamPreviewService.java:789`, `:817`–`:825`) và không gọi `AnswerQuotaPlan` (bản 13, P11-1).
    - (ii) Cổng `MATRIX_NON_INTEGER` (`ExamCheckRules.java:864` chỉ tiêu dạng, `:1550` ma trận, qua `notInteger` `:1568`) nhận tối đa một chữ số thập phân ở danh sách `PERCENT` của kỳ có `structure_rules`; kỳ khác, `COUNT`, và 37,55 ở TSA như hôm nay.
    - (iii) Luật danh sách chỉ tiêu dạng (P8-2, P9-6): hôm nay `ExamCheckRules.java:1348`–`:1351` truyền **chỉ giá trị** sang `values` (`:1464`–`:1480`) và `:858` coi hai mục cùng `answerType` là trùng; tiền kiểm `unrepresentable` (`:852`–`:866`) chạy trước bộ giải, còn `section` (`:1320`–`:1366`) chỉ chạy khi callback `rules.path` được gọi sau `solve` (B9 "Thứ tự gọi"). Sửa (bản 13, P11-1): trùng (`:858`) dùng phép trùng của `AnswerQuotaPlan` (cùng dạng **và** tập giao nhau) **chỉ** với danh sách có `hasTerms`; danh sách không `hasTerms` (mọi dữ liệu 9 kỳ, danh sách TSA toàn "Đúng" không tập) giữ `Set<QuestionType>.add` ở `:855`, `:858` từng chữ, không gọi `AnswerQuotaPlan` (cùng dạng là trùng, như hôm nay). **Lỗi tổng của đường mới ở tiền kiểm (bản 12, P10-6):** danh sách có `needsNewResolution` gọi `AnswerQuotaPlan.resolve` ngay trong `unrepresentable` (`:852`–`:866`) và phát lỗi danh sách (mã, `required`, `available` theo bảng B1) ở đó, vì tiền kiểm chạy **trước** `build` ở cả kiểm (`DefaultExamChecker.java:112`, lỗi chung trả `invalidResult` ở `:148`–`:150`, không tới `:215`) và xem trước (`ExamPreviewService.java:88`–`:101`, trả `FAILED` trước `:107`); K6 (`section`, sau `solve`) bỏ qua danh sách đó để không báo hai lần. Mẫu số là mục tiêu của môn; môn chưa có mục tiêu thì tiền kiểm không quy đổi và trả lỗi có cấu trúc, không để `build` ném (spike S5). Danh sách không `needsNewResolution` giữ `values` ở K6 từng chữ (`ĐT:168`, `ĐT:263`). Hook `KindCheckRules` của T6 chỉ thêm vi phạm, không gỡ lỗi đã sinh (B1), nên nhánh này phải ở `ExamCheckRules`, không ở hook.
    - (iv) Số yêu cầu và số đạt của từng mục (P9-2): `ExamCheckQuantities` trả số yêu cầu của danh sách có `needsNewResolution` qua `AnswerQuotaPlan.resolve` thay vì `null` (hôm nay `null` với mọi danh sách trộn, danh sách "Ít nhất 1" đơn, ma trận lẻ: spike E-B1). Với danh sách có `hasTerms`, số đạt đếm bằng `AnswerTerm.matches` trên từng câu đánh số: `ExamCheckDistribution` gắn mỗi câu đã chọn vào **khóa của mục** khớp nó (`:197`–`:201` hôm nay gắn theo dạng); nhánh không có nghiệm của presenter (`ExamCheckPathPresenter.java:411`–`:421`, `rowHave` `:450`–`:454`) lọc bằng cùng vị từ. Hàng của danh sách có `hasTerms` ghi thêm `key` (mọi hàng), `operator` (chỉ hàng `AT_LEAST`), `answerFormats` (chỉ khi không rỗng), đúng ví dụ JSON ở B1 "Khóa của mục"; danh sách không `hasTerms` không ghi khóa mới kể cả khi `needsNewResolution` (kết quả kiểm của 9 kỳ giữ từng byte, T11 tiêu chí 7). Xem trước (`ExamPreviewService.subject` `:784`–`:795`, `PreviewCompliance` `:84`–`:95`) theo cùng bảng chọn đường tại chỗ gọi (bản 13, P11-1): số yêu cầu qua `AnswerQuotaPlan.resolve` chỉ khi `needsNewResolution`, không thì phép nguyên của `PercentQuotaCounts` như `resolve` hôm nay (`:789`); số đạt bằng `AnswerTerm.matches` trên `Datum.unit()` (có `answerFormat`) và cùng khóa chỉ khi `hasTerms`, không thì đếm theo mã dạng như hôm nay (`:792`); tiêu chí `ANSWER_TYPE:<key>`; hàng `AT_LEAST` có `Compliance.operator = AT_LEAST`. `ExamVersionSnapshot.quota` (`:288`–`:303`) dùng `AnswerQuotaPlan.resolve` cho danh sách có `needsNewResolution` (hôm nay 7 / 1 thay vì 7 / 2, và ném `ArithmeticException` với số lẻ: spike E-B2), giữ `operator`, `answerFormats` qua `deepCopy`.
  - T6, đường lưu (B9 L8): luật tổng và danh sách trộn khi `PUT` gọi `AnswerQuotaPlan.resolve` của T1 (cùng mã, ngưỡng như (iii)); mục câu số của Khoa học phải có quy đổi ≥ 1 (`ĐT:255`); cổng R-16 tính trần từ số đã quy đổi bằng `Percentages.apportion`, không qua `ExamCheckQuantities.rows` của bản gốc (trả `null` với tỷ lệ lẻ nên R-16 tắt im lặng, B9 K12).
  - T7, đường sinh (B9 G2–G6), P8-3: quyết định theo **từng ma trận**, không theo từng danh sách của một chiều. Một ma trận có **một** `unit` cho cả hai chiều (`ĐT:166`; `BlockMatrix.unit`; `MatrixQuota.Separate(grades, difficulties, unit)`, `MatrixQuota.java:48`; `Prep.java:306`, `:315` dùng chung `separate.unit()`; năng lực dùng cùng `unit(block.matrix())`, `SolverInputBuilder.java:525`). Ma trận `PERCENT` có ít nhất một giá trị lẻ ở một chiều Bắt buộc thì **mọi** chiều Bắt buộc hiện diện của nó (lớp, độ khó, ô, năng lực) quy ra số câu bằng `Percentages.apportion` trên cùng mẫu số (số của dòng qua `ResolvedCounts.of`, hoặc số của môn) và ma trận vào bộ giải với `COUNT`; ma trận `PERCENT` toàn số nguyên giữ đường `PERCENT` hôm nay để đề sinh của 9 kỳ không đổi (T7 tiêu chí 7). Danh sách chỉ tiêu dạng có đơn vị riêng (`AnswerQuotas.unit`, `ĐT:166` (b)): danh sách có `needsNewResolution` đi qua `AnswerQuotaPlan.resolve` và vào bộ giải là `COUNT`; có `hasTerms` thì kèm `terms` (B1), không thì qua constructor hai tham số như hôm nay; danh sách không cờ giữ `new DimensionQuota(a.answerType().name(), integer(a.value()))` (`SolverInputBuilder.java:545`–`:550`). `resolve` trả lỗi thì `build` ném `IllegalArgumentException` như cổng `integer` hôm nay; ở kiểm và xem trước điều này không xảy ra vì tiền kiểm (iii) đã phát lỗi đó và chặn trước `build` (P10-6), ở đường sinh bản công bố đã qua kiểm `VALID`. Danh sách có `AT_LEAST` không thành danh sách dạng được lấy của nhóm mở (`:397`–`:399`). `toPathCandidate` chép `answerFormat` (B1). Phần bộ giải nhận `terms` là của T4 (B1, B9 G6).
  - Web (B9 W2–W16): T9 giữ trường mới qua ánh xạ API (`api-mapping.ts:161`–`:169` `mapQuotas`; `mapBlock` `:200`, `:206` và chiều về mẫu `:434`, `:438`), khai `percentEntry = COUNT_OR_PERCENT` cho năm cặp TSA và sửa `COUNT_NULL` của `subject-forms/fit.ts:87` theo hình thức dòng của `row-counts.ts`; thêm `TSA:VAN` vào `CHILD_CONDITION_PAIRS` (`fit.ts:44`), vì mẫu 2 × 10 có điều kiện vị trí: trên base TSA chưa đăng ký nên `selection.ts:25` trả `DEFAULT_FORM` trước khi chạy fit; sau khi T9 đăng ký cặp, thiếu dòng này thì fit rơi `ROW_CONDITION_UNSUPPORTED` (spike E-W5, đính chính ở `SP:354`; bản 13); `subjectAllocation` (`subject-matrix.ts:66`–`:133`) trả **một hàng mỗi mục** theo `key` cùng `operator`, giải bằng `answer-quota-plan.ts` khi `needsNewResolution` (hôm nay hai mục cùng dạng ghi đè nhau, spike E-W2), và `subject-form-header.tsx` vẽ các hàng đó **chỉ** ở cặp TSA (header 9 kỳ không đổi). Hàng ở header bước 2 chỉ là **số yêu cầu** (`N` hoặc `≥ N` trên mẫu số của môn), không có số đã đạt, thiếu hay "Đã đủ" (P10-3): bước 2 chỉ có số dòng và bộ lọc, chưa có câu (`subject-matrix.ts:76` cộng `units[index]` theo `groupAnswerType`, `row-list-form.tsx:127` gọi trước khi có nghiệm), không hàm nào trên bản nháp biết định dạng của một câu con; D-25 (`ĐT:633`) cấm truy vấn nguồn ở bước 2. Số thực đạt chỉ có ở kiểm và xem trước (T5, T11, T17). `ReferenceBlock` nhận prop `unitSwitch: "inline" | "none"` (mặc định `"inline"`), cặp TSA dùng `"none"` và điểm cắm `tsa/matrix-unit` vẽ vùng soạn của T13 (hôm nay công tắc quy số thẳng vào bản đang soạn, spike E-W4); `computeAllocation` nhận `order: "axes" | "stored"` (mặc định `"axes"`), cặp TSA dùng `"stored"`: chia theo thứ tự lưu rồi ánh xạ theo mã (spike E-W3), ở **cả** ma trận môn (`ReferenceBlock`) lẫn ma trận dòng (`row-editor.tsx:164` → `BlockMatrixEditor` nhận prop `order`, `block-matrix-editor.tsx:77`; P10-10). Đổi đơn vị của **danh sách** chỉ tiêu dạng ở cặp TSA đi qua vùng soạn riêng của T15 trong điểm cắm `tsa/answer-quotas` (D-22, `ĐT:166`, B9 W16; P10-4), không quy số thẳng như màn MD (`exam-structure-subject-panel.tsx:114`–`:120`). T13 (ma trận, dòng) và T15 (danh sách dạng) chặn quá một chữ số thập phân ở ô TSA; ô dùng chung `block-number-input.tsx:8` nhận hai chữ số và giữ nguyên cho 9 kỳ. T17 đưa `operator` từ phản hồi xem trước tới `complianceLevel` (B9 W13).
  - Đã xét, không đổi (lý do ở từng dòng B9): `MapidRuleCompiler.fromPercent` (`MapidRuleCompiler.java:150`–`:156`), `PreviewCompliance.apportionPercentages` (`:337`), `ExamStructureValidator.java:517` (chặn > 100, giữ), `:376`–`:380`, `:403`–`:409`, migration `V202611172353__ExamStructureV2` (đã chạy, B3), `shortAnswerCount` (`ExamCheckRules.java:1430`, chỉ HSA, QDA), màn MD (`exam-structure-subject-panel.tsx:114`–`:123`), form MT (`fit.ts:112`, `matrix-distribution-block.tsx:171`).
- T9 (web): `allocation.ts`, `exam-overview.ts`, `create-exam-overview*.ts`, `mapid-rules.ts`, `mapid-rule-budget.ts`, `mapid-rule-form-conflicts.ts`, `difficulty-budget.ts`, `matrix.ts`, `row-list-model.ts`, `exam-structure-draft.ts`, `exam-structure-quick-check.ts`, `part-type-counts.ts`, `exam-preview-allocation.tsx`, `components/exam-structure-subject-panel.tsx`, `subject-forms/row-list-form.tsx` (`quantityText` của cột số câu), `subject-forms/row-editor.tsx` (số đưa vào `BlockMatrixEditor`, gợi ý cỡ chùm), `components/block-editor.tsx` (`BlockEditor`: số đưa vào ma trận dòng, điểm tối đa, tóm tắt, tổng; `BlockRowInfo`), `components/practice-review-subject-panel.tsx` (số đưa vào ma trận) và mọi chỗ khác scanner tìm thấy trong `apps/web-admin/src/features/exams/**` đọc qua `row-counts.ts`. `components/block-matrix-editor.tsx`: T9 chỉ đổi kiểu prop thành `questionCount: number | null`; `null` (dòng tỷ lệ của môn có tổng tỷ lệ khác 100 %, đặc tả `ĐT:174`) thì **chỉ** các giá trị phụ thuộc mẫu số hiện "—": mẫu số ở tiêu đề, số câu quy đổi từng ô, tổng sau quy đổi (`blockCount`, `block-matrix-editor.tsx:344`); không chia, không đổi đơn vị trên mẫu số 0. Ô nhập và tổng đầu vào theo đơn vị đã nhập (`allocation.inputTotal`, `:338`, ví dụ 60 % + 40 % = 100 %) hiện như đã nhập, số 0 nhập rõ vẫn là 0; dữ liệu ô không đổi, không khóa ô; tổng dòng về 100 % thì số hiện lại. Phần còn lại của tệp thuộc T13. `literature-rows.ts` **không** chuyển: các hàm ở ngoại lệ Ngữ văn (B1, P-16) vào danh sách cho phép.
- Kiểm thử quét nguồn `BlockCountReadersTest` (T5) và `row-counts-readers.test.ts` (T9):
  - Phạm vi là **mọi** tệp mã sản phẩm (không phải kiểm thử): `backend/src/main/java/vn/unicom/thi360/exam/**` và `apps/web-admin/src/features/exams/**`, không chỉ danh sách trên.
  - Quy tắc cú pháp nhận chỗ đọc (máy quyết định được, không cần phân tích luồng dữ liệu):
    - Java getter: lời gọi `questionCount()`, `setCount()`, `setSize()` mà receiver được bộ giải kiểu của trình phân tích Java (ví dụ JavaParser symbol solver) giải ra `QuestionBlock`; `ExamSection.questionCount()`, `ExamPart.questionCount()` không phải chỗ đọc.
    - Java JSON: mọi literal chuỗi đúng bằng `"questionCount"`, `"setCount"`, `"setSize"` là một chỗ đọc, **trừ** khi là đối số đầu của `put`, `putNull`, `putObject`, `putArray`, `set`, `remove` (ghi). Literal truyền qua hàm bọc (`integer(node, "questionCount")`, `PublishedExamReader.java:306`) tính ở **chỗ gọi**; hàm bọc nhận tên khóa qua tham số nên không có literal và không cần mục. Scanner không đoán JSON là của nhóm hay của phần: mỗi chỗ gọi cần một mục; số của phần, môn, đường là loại (b).
    - TS: truy cập thuộc tính `questionCount`, `setCount`, `setSize` có receiver giải ra `QuestionBlock` theo trình kiểm kiểu (gồm `Pick`, giao kiểu, destructure).
    - Prop loại (c): thuộc tính `block` của mọi `<BlockMatrixEditor>` phải là **lời gọi trực tiếp** tới một trong hai hàm của `row-counts.ts`: `rowMatrixBlock(block, matrix, counts)` (ma trận dòng; `questionCount` = `counts.of(block.id)`, có thể `null`) hoặc `subjectMatrixBlock(block, matrix, sectionCount)` (ma trận môn; số của môn: ở `exam-structure-subject-panel.tsx` là số của trường hợp đang xem từ `sectionCaseCounts`, `:92`–`:94`; ở `practice-review-subject-panel.tsx`, bài ôn một nhóm, là số của nhóm duy nhất đọc qua `counts.of`, như `:72` hôm nay). Scanner xét callee bằng symbol export do trình kiểm kiểu giải. Biến trung gian (như `editableMatrix`, `block-editor.tsx:638`), object literal, spread rồi đè `questionCount` (`row-editor.tsx:166`), `configuredCount` hay hàm khác của cùng module đều đỏ. Thân hai hàm này là hai mục (c) duy nhất của prop; bốn nơi dựng prop hôm nay: `block-editor.tsx:636`, `row-editor.tsx:164` (dòng), `exam-structure-subject-panel.tsx:408`, `practice-review-subject-panel.tsx:180` (môn).
  - Mỗi chỗ thuộc một loại, ghi trong danh sách cho phép: `(tệp, tên hàm, loại, chủ)` và tùy chọn `until: <task>`. (a) **Kết quả** (cộng, chia, mẫu số, hiện số câu hay điểm, truyền cho thành phần khác): phải qua `ResolvedCounts` hoặc `row-counts.ts`, không có mục, trừ mục `until` dưới. (b) **Cấu hình**: hàm mà mọi lần đọc chỉ là so với `null`, 0 hay giới hạn, kiểm chính giá trị nhập, chép vào patch, thân `PUT` hay đầu ra, số của phần, môn, đường đọc từ JSON, số cấu hình của nhóm lược theo P-17; không phép tính nào tạo số câu dùng ở chỗ khác. Component vừa tính vừa có ô nhập thì đọc ô nhập qua `configuredCount`, `configuredSets` của `row-counts.ts`; không đưa tên component lớn vào danh sách. (c) **Mang số đã giải**: prop của `BlockMatrixEditor` (trên), nhóm trong proof của bộ giải (`ExamVersionSnapshot`). (p) **Cài đặt chuẩn**: nơi duy nhất được đọc ba trường để tạo số câu sau khi chuyển xong, vĩnh viễn, tập **đóng** gồm đúng các cặp (tệp, symbol) sau, mỗi cặp ghi cứng riêng: Java (`BlockCounts.java`, `configured`) (`:29`–`:35`, tích `setCount × setSize`), (`BlockCounts.java`, `isRemainder`) (`:20`–`:22`), (`BlockCounts.java`, `resolve`), và (`BlockCounts.java`, tên từng hàm private mà PR của T1 thật sự tạo và đọc ba trường; T5 chép tên từ mã của T1 trên nhánh lúc viết scanner và liệt kê trong PR); web (`row-counts.ts`, `resolveCounts`), (`row-counts.ts`, `configuredCount`), (`row-counts.ts`, `configuredSets`) (thân `rowMatrixBlock`, `subjectMatrixBlock` là (c)); (tệp, hàm) Ngữ văn của P-16 (B1); (`ExamVersionSnapshot.java`, `legacyCounts`) (công thức chỉ tiêu cũ, P7-5). Không có quy tắc kiểu "mọi hàm private của tệp" hay bao đóng bắc cầu theo lời gọi: một hàm mới thêm vào `BlockCounts.java` sau đó không tự thành (p). Tập này viết cứng trong mã của hai scanner, không đọc từ tệp danh sách cho phép; PR sau không thêm được. Một mục khai loại (p) mà symbol không thuộc tập, hay một mục loại (a) không có `until`, là đỏ. `BlockCounts.declared`, `remainder` không đọc trực tiếp ba trường nên không cần mục.
  - Mục `until: <task>` (chuyển tiếp) chỉ dành cho chỗ đọc loại (a) nằm trong tệp mà task đó sở hữu theo B2 và task đó **chưa** có trên head của PR tạo scanner sau khi head được cập nhật theo nhánh đích ngay trước merge. Đây là mốc **duy nhất** để quyết định có mục hay không, ở mọi chỗ trong plan (không xét lúc PR mở; PR web mở sớm mà T10 vào trước thì bỏ mục trước merge, chạy lại trên SHA mới theo A3). Các mục có thể có: Java `until: T7` cho `SolverInputBuilder`, `MapidRuleCompiler`; web `until: T10` cho `exams/trial/**`. Task chủ đổi phép đọc và xóa mục trong PR của mình. **Java (bản 13, P11-3):** T7 có cạnh mềm T5 (C1), nên T7 không bao giờ có trên head của PR T5 ở mốc trên; PR T5 ghi mục `until: T7` cho mọi chỗ đọc loại (a) thật trong hai tệp đó, T7 luôn lấy head có T5, chuyển chỗ đọc, xóa mục và chạy scanner trên head đó. **Web:** T9 (tạo scanner) và T10 không có cạnh với nhau, nên có hai thứ tự: T10 đã có trên head ở mốc đó mà tệp của nó còn chỗ đọc loại (a) thật thì PR T9 chuyển chỗ đó trong cùng SHA, không tạo mục và không chờ commit sau; T10 merge sau thì PR T10 xóa mục, hoặc một commit tiếp cùng issue trước cổng. Lời hứa "cả hai thứ tự ghép đều xanh ở SHA đầu từng PR" chỉ áp cho cặp T9/T10 này, không áp cho T5/T7. Mục (b), (c) ở lại vĩnh viễn, mỗi mục có chủ; (p) là tập đóng ở trên.
  - Sau khi scanner có trên nhánh, mọi PR chạy nó (job `backend`, `web`): chỗ đọc mới phải qua `ResolvedCounts`, `row-counts.ts`, hoặc có mục (b), (c) do chính PR thêm cho tệp mình sở hữu; không PR nào thêm mục `until` mới.
  - **Khi nào rỗng:** danh sách `until` của cả hai scanner phải rỗng ở cổng wave 2 (T7, T10 đều wave 2); cổng kiểm cả mảng `until` rỗng trong hai tệp danh sách lẫn hai scanner xanh trên đầu `integration/tsa` (không dựa vào tên lớp trong log). QA1 chạy lại lần nữa trên `Q`.
  - Fixture canary: Java: literal `"questionCount"` đọc ở tệp không có mục (đỏ), cùng literal làm đối số `put` (xanh), qua hàm bọc mà chỗ gọi không có mục (đỏ), getter `questionCount()` của `ExamSection` (xanh); phép `setCount() * setSize()` trong `BlockCounts.configured` (xanh), cùng phép trong một hàm mới của `BlockCounts.java` không có trong tập ghi cứng (đỏ), bản sao của nó trong một tệp consumer kèm mục tự khai loại (p) (đỏ), kèm mục loại (a) không `until` (đỏ). TS: prop từ `configuredCount` (đỏ), prop qua `subjectMatrixBlock` (xanh), prop qua biến trung gian hay getter gián tiếp (đỏ), spread rồi đè (đỏ), một chỗ đọc cấu hình có mục (xanh), đọc của phần, môn hay ghi literal (xanh), phép đọc trong `configuredCount` của `row-counts.ts` (xanh), bản sao trong component kèm mục tự khai (p) (đỏ). Thêm chỗ đọc mới ngoài danh sách thì đỏ.
  - Chủ từng chỗ web: chỗ nằm trong `exams/trial/**` thuộc T10 (mục `until: T10` như trên); mọi chỗ còn lại do T9 sửa.
  - Scanner chỉ bắt **vị trí** đọc; nghĩa của số kiểm bằng ca hành vi 5 / 4 ở T5 tiêu chí 1, 8, 9, T7 tiêu chí 13 và T9 tiêu chí 11.

## B6. Cấu hình bật

Không cờ tính năng. TSA chỉ xuất hiện khi migration chạy; kéo thả quay lui từng đường bằng `matchUi="select"` (đặc tả mục 8). Không hạ phiên bản máy chủ khi đã có dữ liệu TSA.

## B7. Rủi ro hiệu năng xử lý trước

T4 đo bộ giải thuần (không CSDL) trên đề 100 câu dạng TSA FULL ngay ở wave 1; T7 đo sinh đề qua CSDL ở wave 2. Vượt ngưỡng thì dừng theo Phần E, không chờ tới QA.

## B8. Quyết định kỹ thuật của Author ở bước kế hoạch

| Mã | Quyết định | Vì sao |
|---|---|---|
| P-1 | Cổng R-16 ở `PUT` là cổng mới chỉ của TSA (`rowDifficultyGateOnSave`), so bản gửi với bản lưu, cho sửa giảm dần | Hôm nay máy chủ chỉ kiểm R-16 lúc kiểm và công bố (`ExamCheckRules`, `ExamPublishService`); AC-79, AC-92, AC-107 đòi từ chối `PUT`; không đổi 9 kỳ |
| P-2 | Bảng chuyên đề là trường mới `topicMatrix`, phạm vi gán riêng trong bộ giải | `topicQuotas` bị `MapidRuleCompiler` thay khi có `mapidMode` và mỗi đơn vị chỉ gán một chỉ tiêu mỗi phạm vi |
| P-3 | Luật cấu trúc của kỳ ở cột `structure_rules` của hồ sơ, trả qua `GET /exam-kinds` | R-5 đòi khai ở hồ sơ cấu trúc của kỳ; web và máy chủ cùng một bộ số |
| P-4 | Mẫu chỉ mang mã MAPID; một bộ giải mã dùng khi tạo bài, nạp lại cấu trúc và trong phản hồi `GET` mẫu | Nút "nạp lại 40 dòng" của web cần UUID của môi trường |
| P-5 | Quy tắc `SOURCE` chỉ còn mã chưa giải khớp **không câu nào** (hôm nay quy tắc không nút bị bỏ qua) | Không được tự nới điều kiện (R-6) |
| P-6 | Điểm mỗi câu đánh số của TSA cố định 1: form chỉ đọc, `PUT` có `requiredPointsPerQuestion` khác 1 bị từ chối, thiếu hoặc `null` nghĩa là 1 ở mọi đường (B1) | Hệ quả của D-23 |
| P-7 | Nhãn chỗ thiếu lưu trong `attempt_event.data`, đọc lại khi hỏi trạng thái; không thêm cột | Đặc tả mục 8: lượt thi không đổi lược đồ |
| P-8 | Luật web và máy chủ kiểm bằng một bộ ca JSON chung | R-5 "web và máy chủ dùng cùng phép kiểm" |
| P-9 | Hai PR cuối (web và máy chủ; app) | R-12, R-14: phát hành web không chờ app |
| P-10 | Máy trạng thái kéo thả thuần, một bộ ca cho ba nền tảng | AC-64 đến AC-72, AC-95, AC-96, AC-76 cùng kết quả |
| P-11 | T0 chụp một bộ đối chứng 9 kỳ trên một SHA cố định trước mọi task; QA1 chạy lại cùng bộ đó | Nếu mỗi lane tự chụp ở SHA gốc của mình, lỗi của wave trước trở thành chuẩn mới |
| P-12 | `TOPIC_MATRIX` và độ khó vị trí đọc thuộc tính riêng của câu con; tiêu chí cũ giữ cách thừa kế từ ngữ liệu | D-24 đếm theo câu con; `QuestionSourceAdapter` hôm nay lấy `coalesce` với ngữ liệu |
| P-13 | Điểm móc gọi do T1 đặt, thân rỗng; T6, T8 chỉ viết lớp cài đặt | Hai task không cùng sửa `ExamService`, `ExamCheckRules` |
| P-14 | `matchUi` mặc định vẫn là `select` tới T10; T10 chuyển từng đường sang `drag` | Không để kéo thả lộ ra màn làm bài trước task nối luồng |
| P-15 | Thẻ bài (`ProductCard`) có thêm `maxPoints` và `parts: [{name, questionCount, durationMinutes}]`, chỉ ghi khi kỳ có `structureRules`; kỳ khác không có khóa mới. Cờ đi từ exam sang commerce qua SPI (`PublishedExamPort`), không qua `config` đã công bố. Cờ phản ánh hồ sơ ở **lần chiếu gần nhất**; migration nào đổi `structure_rules` của kỳ đã có bài bán phải nêu rõ lúc chạy rebuild storefront | AC-41, AC-89 đòi thẻ hiện thang 13 và phần Toán 39 câu, 55 phút; thẻ hôm nay chỉ có hai khoảng tổng |
| P-16 | Cách đếm giữ chỗ của Ngữ văn (R2-21, ES-D-10, ES-D-11) ở `LiteratureScale` và `literature-rows.ts` giữ nguyên, vào danh sách cho phép theo tên hàm; `ResolvedCounts` không thêm trường giữ chỗ (bản 6, B1) | Cách khác là thêm `ResolvedCounts.held(blockId)` rồi viết lại `LiteratureScale.count` và `literature-rows.ts` qua `resolve`: đổi hợp đồng T1 và viết lại mã Ngữ văn vừa vào `develop` (#295) mà TSA không cần: phần Đọc hiểu (`VAN`) của TSA không dùng chế độ thêm, xóa dòng Ngữ văn (chặn theo kỳ và chế độ, B1) và hình thức mới không vào được môn `VAN`. Giữ nguyên thì kết quả Ngữ văn không đổi theo cách dựng, kiểm bằng kiểm thử Ngữ văn không sửa (B4) |
| P-17 | Trong SPI công bố (`PublishedExamPort.BlockSummary`), hình dạng giữ nguyên: nhóm không lược mang số câu thực lấy (`ResolvedCounts.of`), nhóm lược (`omitted = true`) mang số cấu hình (`BlockCounts.configured`, như hôm nay), nên cờ `omitted` phân biệt hai nghĩa; nhóm lược không có số cấu hình (dòng tỷ lệ, dòng phần còn lại) bị bỏ như hôm nay, không đoán. `PublishedExamReader` giải mã JSON công bố **một lần** bằng `ExamStructureCodec` (`ExamStructureCodec.java:17`, cả `ExamStructureDocument`) và với mỗi phần duyệt đúng bốn vị trí như hôm nay (`sections`, `subjectPool`, `options[*].blocks`, `options[*].sections`; `PublishedExamReader.java:184`–`:191`), mọi vị trí dùng chung một hàm đếm qua `resolve`. Nhóm nằm trực tiếp trên option (`options[*].blocks`, không thuộc môn nào) đi qua một `ExamSection` dựng tạm chỉ để đếm, mục tiêu `null` (dòng phần còn lại không được đoán, như `sectionTarget = null` ở `:189` hôm nay); `BlockSummary` của nó giữ `optionId`, `sectionId = null`, không lấy id hay mã option làm môn. Codec không đọc được JSON công bố cũ thì dừng và báo, không viết bộ đếm thứ hai trên `JsonNode` | Đổi ít nhất mà giữ đúng hành vi: mọi nơi tiêu thụ đã lọc theo `omitted` (`StorefrontProjector:325`, `SolverInputBuilder:373`), `PublishedExamPortIT:186` giữ nguyên. Bác phương án thêm trường `configuredCount` vào `BlockSummary` (hay `held` vào `ResolvedCounts`): đổi hợp đồng SPI và mọi nơi dựng nó mà không đổi hành vi nào của đặc tả. Bác cả cách "chỉ `ResolvedCounts`": nhóm lược thành 0 và rơi khỏi bản công bố, làm đỏ `PublishedExamPortIT` |
| P-18 | Kỳ không có `structure_rules` gửi danh sách chỉ tiêu dạng có `operator = AT_LEAST` hoặc `answerFormats` không rỗng: validator từ chối 422 `STRUCTURE_FIELD_INVALID` (`sections.answerQuotas`), revision không đổi; `operator = EXACT` gửi rõ được chuẩn hóa về thiếu (bản 12, B1 "Bảng chọn đường") | Đặc tả không mở "Ít nhất" và tập định dạng cho 9 kỳ (mục 9 tương thích; R-5 là luật của TSA); cùng cách với `unresolved` (B1) và `questionPercent` ở kỳ khác (`ĐT:172`). Bỏ im lặng thì phải viết thêm bộ lọc trường sau khi record đã có trường, và dữ liệu 9 kỳ có thể vào hàng `hasTerms` của bảng chọn đường; từ chối giữ dữ liệu 9 kỳ luôn ở nhánh cũ. Không đổi phản hồi nào của thân `PUT` mà web 9 kỳ gửi hôm nay (`api-mapping.ts:161`–`:169` chỉ chép hai trường) |

## B9. Bảng đường đi của tỷ lệ, số câu và chỉ tiêu dạng (bản 11)

Bản 10 dựng bảng này bằng đọc tĩnh; review vòng 9 tìm thêm sáu cổng. Bản 11 dựng lại vùng chỉ tiêu dạng từ spike (`spike/answer-quota-design.md`): mô hình B1, đồ thị gọi thật, mười ca quan sát (E-B1 đến E-B3, E-S1, E-S2, E-W1 đến E-W5) chạy trên `0a118dd2` và bộ giải dựng thử (P-1 đến P-4, hồi quy gói bộ giải xanh). Ô ghi "spike E-…" là kết quả chạy, không phải suy luận. Các kiểu và phép tìm như bản 10 (`int`, `intValueExact`, `requireInteger`, `setScale`, so với 100, kiểm tổng; phía web `Number.isInteger`, `parseInt`, regex số, `toFixed`, `Math.round`, `z.number`), cộng phép khóa theo dạng (`Map` theo `answerType`, `code::equals`, `getOrDefault(type)`).

Năm đầu vào: **(a)** dòng `questionPercent` (Toán TSA, `ĐT:171`–`:175`); **(b)** ô ma trận `PERCENT` có số lẻ một chữ số (TSA AC 97, 102; T18 tiêu chí 7); **(c)** danh sách chỉ tiêu dạng có `hasTerms` (B1; danh sách toàn "Đúng" không tập có số lẻ chỉ có `needsNewResolution`, đi như (b) về quy số): có `AT_LEAST` với tổng dưới 100 % hay dưới số câu (TSA AC 83, 103; mẫu Khoa học chỉ "Ít nhất 1", `ĐT:266`), hoặc có tập định dạng, kể cả hai mục `EXACT` cùng dạng tập rời (P9-6); **(d)** tỷ lệ theo **điểm** (`basis = POINTS`); **(e)** hàng chỉ tiêu dạng có tập định dạng và câu con không định dạng (đếm số đạt, P9-2). "—": đầu vào không đi qua chỗ đó. "Cờ kỳ": `structure_rules` khác `null`.

**Thứ tự gọi thật** (P9-8; số dòng ở `0a118dd2`; đầy đủ ở spike mục 2). Bảng dưới xếp theo đường và nhóm, không theo thứ tự thực thi; cột "Trước/sau" ghi cạnh thật.

- Lưu: `ExamAdminController` → `ExamService.updateStructure` → `restoreTemplateOwned` → `ExamStructureValidator.validate` (`validateSection`: ma trận môn `:145` **trước** danh sách dạng `:147`; ma trận dòng `:289` sau kiểm số của dòng) → `KindSaveGate` (T6) → ghi.
- Kiểm: `DefaultExamChecker.check` → `rules.unrepresentable()` (`:112`, tiền kiểm K2–K5 và, từ bản 12, lỗi tổng của danh sách có `needsNewResolution` ở K6; có thể làm `INVALID` trước bộ giải, `:148`) → **tạo** callback `pathIssues` (`:153`–`:166`, chưa chạy) → `SolverInputBuilder.build` (`:215`, G2–G4 và constructor K16, có thể ném) → `ExamCheckUnitEngine.solve` (`:240` → `:104` bộ giải → `:120` gọi callback `rules.path` → `ExamCheckRules.section` K6–K8, K12) → `ExamCheckAssembler` (`:275`) → presenter K11.
- Xem trước: `ExamPreviewService` → codec (`:66`–`:69`) → `unrepresentable` (`:88`–`:96`, FAILED `:97`–`:101`) → `build` (`:107`, ném thì `EXAM_STRUCTURE_INVALID`) → `solve` (`:131`–`:137`, FAILED) → `PaperBuilder` X1 (`:176`) → `PreviewCompliance.evaluate` X2 (`:229`) → web W13.
- Công bố: kiểm còn hiệu lực và `VALID` (U1, `ExamPublishService.java:86`–`:104`) → R-16 (U2, `:112`) → snapshot (U3, U4, `:133`–`:147`).
- Sinh: `PaperGenerationService` codec (`:85`) → `build` (`:98`) → bộ giải.

| # | Chỗ ở `0a118dd2` | (a) | (b) | (c) | (d) | (e) | TSA cần | 9 kỳ | Chủ | Kiểm thử |
|---|---|---|---|---|---|---|---|---|---|---|
| **Lưu** | `PUT /exams/{id}/structure` | | | | | | | | | |
| L1 | `UpdateExamStructureRequest.java:10`–`:15`; record `AnswerQuota(answerType, BigDecimal value)`, `MatrixDimensionValue`, `MatrixCell`; Jackson bỏ khóa lạ | khóa bị bỏ im lặng | 42,5 giữ | số giữ; `operator`, `answerFormats` bị bỏ im lặng | giữ | — | trường mới của B1, không ghi khi trống | trường trống không ghi ra (T1 tiêu chí 5) | T1 | T1 tiêu chí 4, 10 |
| L2 | `ExamAdminController.java:157`–`:158` `@Valid`; không ràng buộc bean trên số | không chặn | không chặn | không chặn | không chặn | — | không đổi | không đổi | — | T1 tiêu chí 10 (đi qua) |
| L3 | `ExamService.java:1110`–`:1125` `assignMissingIds`, `restoreTemplateOwned` | chép | chép | chép | chép | — | không đổi; T1 giữ trường mới | không đổi | T1 | T1 tiêu chí 4 |
| L4 | `ExamStructureValidator.java:147`–`:155` (danh sách dạng, chạy **sau** ma trận môn `:145`): `:150` âm, `:153` `requireInteger`; không chặn > 100, nhận `COUNT` 0 (spike E-B3) | — | — | 37,5 % là 422 `sections.answerQuotas`; `COUNT` 0 và `PERCENT` 105 được nhận | — | — | kỳ có cờ: `PERCENT` 0–100, ≤ 1 chữ số; `COUNT` nguyên ≥ 1 (`ĐT:260`); `AT_LEAST 0 %` nhận (B1) | không đổi (`rules == null` giữ luật hôm nay, kể cả nhận 0 và 105) | T1 | T1 tiêu chí 10; `ExamStructureValidatorTests` |
| L5 | `ExamStructureValidator.java:343`–`:358` → `:506`–`:521` (ma trận môn `:145`, dòng `:289`): `:517` > 100, `:520` `requireInteger` mọi đơn vị, mọi `basis`; `:355`–`:358` chỉ truyền `matrix.unit()` | — | 42,5 là 422 (P8-1) | — | `POINTS` 50 / 50 nhận, 37,5 / 62,5 bị 422 (spike E-B3) | — | (b) ≤ 1 chữ số **chỉ** ở `basis = QUESTION` của kỳ có cờ: validator nhận thêm `basis` (P9-10); (d) giữ luật hôm nay ở mọi kỳ (TSA 1 điểm/câu, P-6) | không đổi | T1 | T1 tiêu chí 10 |
| L6 | `ExamStructureValidator.java:274`–`:281` `validateBlock` | trường chưa có | — | — | — | — | `questionPercent` 0–100, ≤ 1 chữ số, cùng hàm L4, L5 (T1); hình thức là T6 | không đổi | T1, T6 | T1 tiêu chí 10; T6 tiêu chí 1 |
| L7 | `:376`–`:380` (`topicQuotas.percent`), `:203` (MAPID), `:403`–`:409` (`examQuotas`) | — | — | — | — | — | không đổi (`ĐT:166` bảng chuyên đề theo số câu) | không đổi | — | `ExamStructureValidatorTests` không sửa |
| L8 | `ExamService.java:1126` → `KindSaveGate` (T6) | không có | không có | không có | không có | — | dòng tỷ lệ tổng 100 %, dòng 0 câu; danh sách dạng qua `AnswerQuotaPlan.resolve` (mã, ngưỡng của B1); mục câu số Khoa học quy đổi ≥ 1; mỗi chiều ma trận `PERCENT` đã khai đủ 100 %; R-16 theo số quy đổi | thân rỗng khi `rules == null` | T6 | T6 tiêu chí 1, 2 |
| L9 | `ExamService.java:1142`, `:1275`–`:1294`; `ExamStructureCodec.java:17`–`:22` `treeToValue` | ghi, đọc lại | đọc lại đúng chữ số | ghi, đọc lại | ghi, đọc lại | — | không đổi | không đổi | T1 | T1 tiêu chí 10 (đọc lại từ CSDL) |
| **Kiểm** | `DefaultExamChecker` | | | | | | | | | |
| K1 | `DefaultExamChecker.java:63`, `:112`–`:150` tiền kiểm | — | qua K5 | qua K3, K4 | — | — | không đổi | không đổi | — | T5 tiêu chí 3, 10 |
| K2 | `ExamCheckRules.java:852`, `:1329` dòng "phần còn lại" | hai dòng tỷ lệ thành dòng dư | — | — | — | — | qua `ResolvedCounts` | không đổi | T5 | T5 tiêu chí 1 |
| K3 | `ExamCheckRules.java:858` trùng theo `answerType` (tiền kiểm) | — | — | hai mục cùng dạng tập rời là `ANSWER_QUOTA_DUPLICATE` | — | — | danh sách có `hasTerms`: phép trùng của `AnswerQuotaPlan` (cùng dạng và tập giao); danh sách khác: `Set.add` theo dạng như hôm nay (`:855`, `:858`; bản 13, P11-1) | không đổi (`Set.add`, không gọi `AnswerQuotaPlan`) | T5 | T5 tiêu chí 10, 11 |
| K4 | `ExamCheckRules.java:864` `notInteger` của danh sách dạng | — | — | 37,5 % là `MATRIX_NON_INTEGER` | — | — | ≤ 1 chữ số ở `PERCENT` của kỳ có cờ | không đổi | T5 | T5 tiêu chí 3 |
| K5 | `:867`, `:888` → `:1522`–`:1551` `fractionalMatrix`; `:1528` `REQUIRED_BASIS_UNSUPPORTED` | — | 42,5 là `MATRIX_NON_INTEGER` | — | Chỉ đối chiếu `POINTS` nhận lẻ; Bắt buộc không theo câu bị `REQUIRED_BASIS_UNSUPPORTED` | — | (b) ≤ 1 chữ số ở kỳ có cờ, `basis = QUESTION`; (d) giữ cả hai nhánh | không đổi | T5 | T5 tiêu chí 3 |
| K6 | `ExamCheckRules.java:1346`–`:1351` → `values` `:1464`–`:1480`; chạy trong callback **sau** `solve` | — | — | 60 %, 80 % là `PERCENT_TOTAL_INVALID`; "Ít nhất 1" (1 ≠ 13), 10 + 1 (11 ≠ 13) là `ANSWER_QUOTA_TOTAL_MISMATCH` | — | — | danh sách có `needsNewResolution`: lỗi từ `AnswerQuotaPlan.resolve` phát ở **tiền kiểm** (`unrepresentable`, trước `build`; P10-6), K6 bỏ qua danh sách đó; danh sách khác: `values` ở K6 như hôm nay | không đổi | T5 | T5 tiêu chí 10; T11 tiêu chí 9; T18 tiêu chí 1, 8 |
| K7 | `:1352`, `:1364` → `matrix` `:1447`–`:1462` | — | 10 + 42,5 + 35 + 12,5 = 100 qua | — | tổng 100 | — | không đổi: ma trận không có `AT_LEAST` | không đổi | — | T5 tiêu chí 3 (đi qua) |
| K8 | `:1355` `groupCount` | `count − fixed` | — | — | — | — | `ResolvedCounts.of` | không đổi | T5 | T5 tiêu chí 1 |
| K9 | `:1430`–`:1445` `shortAnswerCount` (HSA, QDA) | — | — | `rows` `null`, bỏ qua | — | — | không đổi (TSA AC 28) | không đổi | — | T6 tiêu chí 7 |
| K10 | `ExamCheckQuantities.java:15`–`:20` `resolve`, `:29`–`:47` `rows` | — | `null` (spike E-B1) | `null` với [10, 1], [1] `COUNT` và [50, 10] % trên 13 (spike E-B1) | — | — | (b) `Percentages.apportion`; (c) `AnswerQuotaPlan.resolve` khi `needsNewResolution` | `[50, 50]` trên 3 vẫn `[2, 1]` | T5 | T5 tiêu chí 3, 10 |
| K11 | `ExamCheckPathPresenter.java:411`–`:421`, `rowHave` `:450`–`:454`, `amounts` `:510`–`:517`; `ExamCheckDistribution.java:197`–`:201` khóa câu đã chọn theo dạng | — | qua K10, K13 | mất mọi mục khi K10 `null` | qua K13 | `achieved` đếm mọi câu cùng dạng: câu chữ, câu không định dạng cũng được tính | số yêu cầu từ K10; danh sách có `hasTerms`: số đạt bằng `AnswerTerm.matches` theo `key`, hàng có `key`, `operator`, `answerFormats` theo ví dụ B1 | không đổi (không ghi khóa) | T5 | T5 tiêu chí 10, 11; T11 tiêu chí 7, 8 |
| K12 | `SectionRowDifficulty.java:87`–`:98` (R-16 ở kiểm và `ExamPublishService.java:112`) | — | `rows` `null` → R-16 **tắt im lặng** | — | `basis ≠ QUESTION` bỏ qua | — | trần theo số quy đổi (TSA AC 107) | không đổi | T5 | T5 tiêu chí 3 (gọi trực tiếp); T6 tiêu chí 2 (chỉ cổng `PUT`); kiểm và công bố thật: T18 tiêu chí 7 (bản 13, P11-3) |
| K13 | `ExamCheckDistribution.java:432`–`:445` `resolve` (Chỉ đối chiếu) | — | lẻ trả `null` | — | `:435`–`:436` trả 1,5 / 1,5 trên 3 điểm | — | (b) `Percentages.apportion`; (d) giữ (P8-4) | không đổi | T5 | T5 tiêu chí 3 |
| K14 | `ExamCheckDistribution.java:316`–`:342` `compareQuota` (`examQuotas`) | — | — | — | `POINTS` thập phân (50 / 50 trên 3 điểm: 1,5 / 1,5) | — | không đổi; **khác** X3 (2 / 1) và giữ khác nhau (P9-10) | không đổi | — | `ExamCheckDistributionTests` không sửa |
| K15 | `DefaultExamChecker.java:215` → `SolverInputBuilder.build` | qua G2 | qua G3 | qua G4, K16 | — | qua G4b | dùng chung đầu vào của đường sinh | không đổi | T7 | T18 tiêu chí 7, 8 |
| K16 | `SubjectQuota.AnswerQuotas` constructor (`SubjectQuota.java:61`–`:73`), gọi trong `build`, giữa G4 và G6 | — | — | hai mục cùng dạng: `IllegalArgumentException duplicate answer type quota` (spike E-S1) | — | — | trùng khi cùng mã **và** tập giao; nhận `terms` | không đổi (constructor hai tham số) | T4 | T4 tiêu chí 5 |
| **Xem trước** | `ExamPreviewService`, `PreviewCompliance` | | | | | | | | | |
| X1 | `ExamPreviewService.java:784`–`:795` `subject`, `:603` `sectionQuotaTypes`, `:817`–`:825` `resolve` | — | `intValueExact` ném | [50, 10] trên 13 ra 7 / 1, mất toán tử | quy theo số câu | `achieved` = số đơn vị cùng dạng | số yêu cầu `AnswerQuotaPlan` khi `needsNewResolution`; số đạt bằng `AnswerTerm.matches` và `SubjectQuotaRow` thêm `key`, `operator`, `answerFormats` khi `hasTerms` (bản 13, P11-1) | không đổi (`resolve` nguyên, đếm theo dạng; không gọi `AnswerQuotaPlan`, `AnswerTerm`) | T5 (số, trường) → T11 (HTTP) | T5 tiêu chí 10; T11 tiêu chí 8 |
| X2 | `PreviewCompliance.java:84`–`:95` (hàng `ANSWER_TYPE:<dạng>`, lọc theo dạng), `:151`–`:180` (ma trận) → `requirements` `:362`–`:371`; record `Compliance` (`ExamPreviewController.java:205`–`:216`) không có toán tử | — | `:367` ném | 7 / 1; không có toán tử | `:365`–`:366` `BigDecimal` | đếm theo dạng | khi `hasTerms`: tiêu chí `ANSWER_TYPE:<key>`, số đạt bằng vị từ, `Compliance.operator = AT_LEAST` cho hàng tối thiểu; số yêu cầu qua `AnswerQuotaPlan` chỉ khi `needsNewResolution` (bản 13, P11-1) | không đổi (không có khóa; không gọi `AnswerQuotaPlan`, `AnswerTerm`) | T5 → T11 | T5 tiêu chí 10; T11 tiêu chí 8 |
| X3 | `PreviewCompliance.java:310`–`:331`, `:337`–`:360` (`examQuotas`) | — | — | — | `POINTS` sàn và phân dư nguyên (50 / 50 trên 3 điểm: 2 / 1) | — | không đổi; không hợp nhất với K14 (P9-10) | không đổi | — | `PreviewComplianceTest` không sửa |
| **Công bố** | `ExamPublishService.publish` | | | | | | | | | |
| U1 | `ExamPublishService.java:86`–`:104` `PATH_NOT_VALID` | qua K | qua K | qua K | — | — | không đổi | không đổi | — | T18 tiêu chí 1, 7, 8 |
| U2 | `:112`–`:114` `SectionRowDifficulty.find` | — | như K12 | — | như K12 | — | như K12 | không đổi | T5 | T18 tiêu chí 7 |
| U3 | `ExamVersionSnapshot.java:255`–`:256`, `:262`–`:273` | `total − fixed` | — | — | — | — | `resolve` / `legacyCounts` (P7-5) | số nhóm giữ từng byte (P8-7) | T5 | T5 tiêu chí 9 (a), (d) |
| U4 | `ExamVersionSnapshot.java:288`–`:303` `quota` (`:294` `intValueExact`, `:298` `deepCopy`) | — | `ArithmeticException` (spike E-B2) | 7 / 1, toán tử giữ (spike E-B2) | quy theo số câu | — | `AnswerQuotaPlan` cho danh sách có `needsNewResolution`; ma trận `Percentages.apportion` | `resolvedQuotas` giữ từng byte | T5 | T5 tiêu chí 9 (b), (c), 11; T18 tiêu chí 7, 8 |
| **Sinh** | `PaperGenerationService` → bộ giải | | | | | | | | | |
| G1 | `PaperGenerationService.java:78`, `:85` | đọc | đọc | đọc | đọc | — | không đổi | không đổi | — | T7 tiêu chí 9, 13 |
| G2 | `SolverInputBuilder.java:529`–`:534` `group` | `null` thành phần còn lại | — | — | — | — | `ResolvedCounts.of` | không đổi | T7 | T7 tiêu chí 13 |
| G3 | `:523`–`:526`, `:586`–`:616` `matrix`, `unit`, `integer` | — | `integer` ném | — | Chỉ đối chiếu không vào (`:590`) | — | theo từng ma trận (P8-3) | ma trận nguyên giữ `PERCENT` | T7 | T7 tiêu chí 13 (iii) |
| G4 | `:545`–`:550` (chỉ tiêu dạng), `:397`–`:399` (dạng được lấy của nhóm mở) | — | — | mất toán tử, tập; thành phân hoạch và danh sách dạng được lấy | — | — | danh sách có `needsNewResolution`: `AnswerQuotaPlan.resolve` → `COUNT`, kèm `terms` chỉ khi `hasTerms`; `AT_LEAST` không vào danh sách dạng được lấy | không đổi | T7 | T7 tiêu chí 9, 12, 13 (iv) |
| G4b | `:631`–`:646` `toPathCandidate` dựng `CountingUnit` | — | — | — | — | bỏ `Unit.answerFormat` (`QuestionSourceAdapter.java:143`–`:152`) | chép `answerFormat` từng câu đánh số | không đổi (trường mới, không ai đọc ở 9 kỳ) | T7 | T7 tiêu chí 9 |
| G5 | `Prep.java:231`–`:255` | tổng ≠ số câu | — | — | — | — | không đổi; số từ G2 | không đổi | T7 (đầu vào) | T7 tiêu chí 13 (i) |
| G6 | `Prep.java:56`–`:58` `subjectAnswer` (so mã), `:286`–`:292` → `addDim` `:550`–`:581` (tổng = mẫu số; nhận `COUNT` và `PERCENT` **nguyên**), `:640`–`:692` `usableFor`; `PathSearch.java:776`, `:944` `maxTake`, `:859`–`:861` | — | chỉ nhận `COUNT` từ G3 | đọc như phân hoạch: [SC 10, SA 1] trên 13 là `INVALID INSUFFICIENT_SOURCE` (spike E-S2) | — | không đọc định dạng | `EXACT` + REST qua `addDim`, REST chỉ nhận đơn vị không khớp `EXACT` nào **và** (khớp một mục `AT_LEAST` hoặc dạng không có mục `EXACT`) (B1, P10-1); `AT_LEAST` là `minimum`; vị từ `AnswerTerm.matches` | `PERCENT` nguyên và khóa `ans:<mã>` như hôm nay | T4 | T4 tiêu chí 5; T7 tiêu chí 9 |
| G7 | `Prep.java:367`–`:370`, `:429`–`:434` | — | nhận `COUNT` từ G3 | — | — | — | không đổi | không đổi | — | T7 tiêu chí 13 (iii) |
| G8 | `MapidRuleCompiler.java:150`–`:156` | — | — | — | — | — | không đổi | không đổi | — | `MapidRuleCompilerTest` không sửa |
| **Web** | `apps/web-admin/src/features/exams/**`, `packages/api-client` | | | | | | | | | |
| W1 | `schema.d.ts:3893` (`AnswerQuota`), `:8615`, `:10464` | thiếu | `number` | thiếu `operator`, `answerFormats` | `number` | — | T1 sinh lại | không đổi | T1 | T1 tiêu chí 4 (assert schema của `/v3/api-docs` có ba khóa; typecheck chỉ là kiểm phụ) |
| W2 | `api-mapping.ts:161`–`:169` `mapQuotas`, `:98`–`:106` `mapMatrix`, `:200`, `:206` `mapBlock`, `:434`, `:438` chiều về mẫu | bỏ | giữ | bỏ hai khóa | giữ | — | giữ mọi trường B1 ở cả hai chiều (TSA AC 47) | không đổi | T9 | T9 tiêu chí 5 |
| W3 | `block-number-input.tsx:7`–`:16` | — | 37,55 nhận | — | — | — | ô TSA ≤ 1 chữ số | không đổi | T13, T15 | T13 tiêu chí 3; T15 tiêu chí 2 |
| W4 | `subject-forms/fit.ts:62`–`:70`, `:85`, `:87` (`commonReason`), `:144`–`:149` `rowsFormReason` (`CHILD_CONDITION_PAIRS` `:44`), gọi từ `fitsForm` `:151`, `selection.ts:18`–`:29` | `COUNT_NULL` (spike E-W5) | `PERCENT_ENTRY` nếu `NONE` | như (b) | — | — | `percentEntry = COUNT_OR_PERCENT`; `COUNT_NULL` theo `row-counts.ts`; `TSA:VAN` vào `CHILD_CONDITION_PAIRS` (mẫu 2 × 10 có điều kiện vị trí: base chưa đăng ký TSA nên `selection.ts:25` trả `DEFAULT_FORM` trước fit; đã đăng ký mà thiếu dòng này thì `ROW_CONDITION_UNSUPPORTED`, spike E-W5) | không đổi | T9 | T9 tiêu chí 11 |
| W5 | `fit.ts:112`–`:116`, `:133` `answerQuotasFit` | — | — | chỉ ở form MT | — | — | không đổi | không đổi | — | `subject-form-fit.test.ts` giữ ca cũ (T9 thêm ca W4) |
| W6 | `subject-matrix.ts:7`–`:9` `resolveQuotaCounts`, `:66`–`:133` `subjectAllocation` (`:92` `Map` theo dạng); `row-list-form.tsx:127`, `:209` chỉ truyền `allocated`; `subject-form-header.tsx` | — | quy đúng | [50, 10] → [7, 1]; hai mục cùng dạng ghi đè: một hàng, quota 8, thiếu −5 (spike E-W2) | — | — | một hàng mỗi mục theo `key`, giải bằng `answer-quota-plan.ts` khi `needsNewResolution`; header cặp TSA vẽ **số yêu cầu** (`N` hoặc `≥ N` / mẫu số), không số đạt, không "Đã đủ" (bản nháp không có câu, D-25; P10-3) | không đổi (header 9 kỳ không vẽ hàng mới) | T9 | T9 tiêu chí 6 |
| W7 | `matrix.ts:43`–`:61` `apportionByPercent`, `:95`–`:97`, `:188`, `:222`–`:225` `computeAllocation` theo trục; `difficulty-budget.ts:38`–`:52` theo thứ tự lưu | — | [B:50, A:50] trục [A, B] trên 3: màn A = 2, ngân sách B = 2 (spike E-W3) | — | — | — | cặp TSA chia theo thứ tự lưu rồi ánh xạ theo mã (B = 2, A = 1), cùng số với ngân sách, máy chủ, ở ma trận môn và ma trận dòng (`row-editor.tsx:164`, `block-matrix-editor.tsx:77`, P10-10) | không đổi (đề xuất issue riêng cho 9 kỳ, spike S2) | T9 | T9 tiêu chí 12 |
| W8 | `exam-structure-subject-panel.tsx:114`–`:123` (MD) | — | — | báo lệch | — | — | không đổi: TSA mở DS (W4) | không đổi | — | hồi quy `WA exam-structure` |
| W9 | `percent.ts:9`–`:11`, `count-percent-input.tsx:52`, `:114`–`:117`, `row-editor.tsx:442` (chỉ ghi `questionCount`) | quy từng dòng rồi ghi số | — | — | — | — | dòng TSA ghi `questionPercent` | không đổi | T13 | T13 tiêu chí 3 |
| W10 | `block-matrix-editor.tsx:309`, `:437`, `:524`, `:338`, `:344` (ma trận **dòng**, `compact`, không có công tắc đơn vị) | mẫu số từ prop | nhập lẻ được | — | — | — | prop `null` hiện "—" (T9); vùng soạn đơn vị dòng (T13) | không đổi | T9 → T13 | T9 tiêu chí 11; T13 tiêu chí 4 |
| W11 | `matrix-distribution-block.tsx:171`–`:183` (MT) | — | — | — | — | — | không đổi | không đổi | — | hồi quy `WA subject-form` |
| W12 | `row-list-form.tsx:426` → `subject-forms/reference-block.tsx:78`, `:91`–`:98` `setUnit`, `:117`–`:129` → `row-list-model.ts:193`–`:215` `convertReferenceUnit` (ma trận **môn**) | — | đổi đơn vị quy số thẳng vào bản đang soạn: 6 / 15 / 19 trên 40 → 15 / 38 / 47 (spike E-W4); không hỏi, không Hủy | — | — | — | cặp TSA: `unitSwitch = "none"`, đổi đơn vị chỉ qua vùng soạn `tsa/matrix-unit` (T13): hộp xác nhận, vùng trống, Áp dụng khi R-16 đạt, Hủy giữ số cũ | không đổi (`"inline"`) | T9 (prop, điểm cắm) → T13 (vùng soạn) | T9 tiêu chí 12; T13 tiêu chí 4 |
| W13 | `review-api.ts:508`–`:530` `mapPreviewSubject` (hàng từ `paper.subjects`, gọi từ `mapPreviewPaper` `:533` ở `:541`), `:557`–`:571` `mapCompliance`, `:312`–`:328` `mapCheckSubject` (gộp về `answerType`); `review-types.ts:314`–`:325`; `components/exam-preview-compliance.tsx:43`–`:71` `mergeSubjectQuotasIntoCompliance` (khử trùng `scope\|kind:code`; hàng đã có trong `compliance` thì bỏ hẳn hàng dự phòng), `:90`–`:108` banner, `:151` nhãn `questionType.${ref.code}`, `:238`–`:249` trạng thái từng dòng, `:280`–`:284` lọc lệch; `review-compliance.ts:18`–`:40` `parseCriterion`, `:127`–`:136` `isAtLeastRow` (`TOPIC` và một số quy tắc `MAPID` ở `:130`–`:135`), `:138`–`:145` `complianceLevel` | — | — | hàng không có toán tử: 3 / 2 và 1 / 2 đều `REQUIRED_DEVIATION` (spike E-W1) | — | khóa theo dạng; khóa ghép thành khóa dịch thô ở `:151` | chép `operator`, khóa `ANSWER_TYPE:<key>` ở cả hai nguồn hàng (gồm hàng dự phòng từ `paper.subjects`); `isAtLeastRow` đúng khi `operator = AT_LEAST`: 3 / 2 đạt, 1 / 2 thiếu, `EXACT` 3 / 2 lệch; nhãn dựng từ dạng và định dạng giải mã từ `key`, không tra `questionType.<key>` (P10-7) | không đổi (không có `operator`) | T17 | T17 tiêu chí 6, 7 |
| W14 | DS không có chỗ sửa `answerQuotas`; chỉ MD (`exam-structure-subject-panel.tsx:112` setter, bảng `:272`, hàng `:288`) | — | — | không sửa được ở DS | — | — | trình sửa danh sách dạng (dạng, tập định dạng, Đúng / Ít nhất, số hoặc %) ở điểm cắm `tsa/answer-quotas` của năm cặp TSA | không đổi | T9 (điểm cắm) → T15 (trình sửa) | T15 tiêu chí 2 |
| W15 | `difficulty-budget.ts:44`–`:52`, `allocation.ts:149`, `:163` → `exam-structure-view.tsx:457` (chặn lưu ma trận sai tổng) | — | tổng 100 với số lẻ qua | không đi qua | — | — | không đổi: giữ kiểm tổng ma trận; danh sách dạng có `AT_LEAST` không bị đòi 100 % | không đổi | — | hồi quy `WA difficulty-budget`, `WA exam-structure` |
| W16 | đổi đơn vị của **danh sách** chỉ tiêu dạng: chỉ ở MD, `exam-structure-subject-panel.tsx:114`–`:120` `setUnit` quy số và ghi thẳng `setQuotas` | — | — | `COUNT` ≥ 1 sang % quy thẳng, không hỏi, không Hủy | — | — | cặp TSA: vùng soạn riêng của danh sách ở `tsa/answer-quotas` (D-22, `ĐT:166`, `:177`): hộp xác nhận, vùng giá trị trống theo đơn vị mới, số quy đổi hiện trước Áp dụng, Hủy hoặc đóng không đổi bản bước 2, Áp dụng chỉ khi luật danh sách đạt; hai chiều (P10-4) | không đổi (MD của 9 kỳ giữ `setUnit`) | T15 | T15 tiêu chí 6 |

**Đi lại các ca** ("tới được" là đi hết các dòng nêu mà không bị chặn hay làm sai; "bản 10" theo review vòng 9 mục "Đi lại sáu ca"):

| Ca | Dòng đi qua | Ở bản 10 | Ở bản 11 |
|---|---|---|---|
| T1 tiêu chí 6 (`percent.json`, `answer-quotas.json`) | thuần | tới được (chưa có `answer-quotas.json`) | thêm bộ ca `resolve`, `matches` |
| T1 tiêu chí 10 (`TsaPercentSaveIT`) | L1–L6, L8 (sau T6), L9 | tới được; L5 chưa xét `basis` (P9-10) | thêm ca `basis`, `COUNT` 0, `PERCENT` 105 |
| T4 tiêu chí 5 | K16, G6 | `AnswerTarget` chưa định nghĩa với toàn `EXACT` có tập (P9-6) | P-1 đến P-4 của spike thành ca chính thức |
| T5 tiêu chí 3 | K4, K5, K10, K12, K13, X1, X2 | tới được | không đổi |
| T5 tiêu chí 9 | U3, U4 | tới được | không đổi; (c) qua `AnswerQuotaPlan` |
| T5 tiêu chí 10 | K3, K6, K10, K11, X1, X2 | K11, X1, X2 đếm theo dạng (P9-2) | số đạt theo vị từ; ca `DECIMAL` + câu không định dạng đếm 1; hai mục `EXACT` tập rời |
| T6 tiêu chí 1 (TSA AC 83, 99, 103; P9-7) | L4, L5, L8 | chưa tách `COUNT` 0, `AT_LEAST 0 %`, mục câu số 0 % | tách ba ca; 60 + 45 + `AT_LEAST` qua `PUT` |
| T6 tiêu chí 2 (TSA AC 107) | L5, L8 | ca lớp lẻ không nhạy với R-16 (P9-9) | ma trận **độ khó** lẻ, Thông hiểu 17,5 % trên 40 = 7, dòng đã chia 8 |
| T7 tiêu chí 9 | L4, G1, G2, G4, G4b, K16, G5, G6 | G4 chưa có nhánh cho toàn `EXACT` có tập (P9-6); G4b không có | đủ |
| T7 tiêu chí 13 (iii) | G3, G6, G7 | tới được | không đổi |
| T9 tiêu chí 6 (đầu DS) | W2, W6 | caller, header không vẽ (P9-3) | hàng theo khóa, header cặp TSA |
| T9 tiêu chí 11 (form DS) | W2, W4, W10 | `TSA:VAN` rơi MD (P9-4) | `TSA:VAN` mở DS |
| T9 tiêu chí 12 (mới) | W7, W12 | công tắc môn quy số thẳng (P9-5); hòa theo trục (P9-11) | `unitSwitch = "none"`; thứ tự lưu ở cặp TSA |
| T11 tiêu chí 8 | X1, X2 qua HTTP | toán tử chỉ ở mô hình kiểm (P9-1) | khóa `operator`, `key` ở phản hồi xem trước |
| T13 tiêu chí 3, 4 | W2–W4, W9, W10, W12, L4–L6, L8 | W12 chưa có chủ (P9-5) | E2E bắt đầu từ công tắc thật của môn |
| T15 tiêu chí 2 | W2, W3, W6, W14, L4, L8 | không có chỗ sửa ở DS | trình sửa ở `tsa/answer-quotas` |
| T17 tiêu chí 6 (mới) | X2, W13 | không có chủ (P9-1) | 3 / 2 đạt, 1 / 2 thiếu, `EXACT` 3 / 2 lệch |
| T18 tiêu chí 1 | K6, K11, U1, G6 | assert "không có mã lỗi" thay cho số đạt | assert số câu số đạt bằng bộ đọc độc lập |
| T18 tiêu chí 7 | L5, L8, K5, K7, K12, K13, K15, G3, U2, U4 | tới được | không đổi |
| T18 tiêu chí 8 | L4, L8, K3, K6, K15, K16, G4, G4b, G6, U4 | đếm "≥ 2 câu Trả lời ngắn" (P9-2) | đếm câu **số** (định dạng trong tập) |

**Ca đổi hoặc thêm ở bản 12** (review vòng 10; cột "Ở bản 11" là lỗi reviewer chỉ ra):

| Ca | Dòng đi qua | Ở bản 11 | Ở bản 12 |
|---|---|---|---|
| T1 tiêu chí 10, 11 | L1, L4, L9 | không có bảng chọn đường; kỳ khác gửi trường mới không có luật (P10-2) | `AnswerQuotaRoute` ba hàng; BCA gửi `AT_LEAST` bị 422 (P-18) |
| T4 tiêu chí 5 (g), (d) | K16, G6 | REST nhận mọi câu không khớp `EXACT` (P10-1); ca "chỉ INTEGER" thiếu cả tổng nguồn (P10-9) | REST theo `ĐT:264`; cặp `TEXT` / Đúng/Sai, câu con `DECIMAL`; ≥ 10 INTEGER, witness 5 / 5, constructor ném |
| T5 tiêu chí 10 | K3, K6 (tiền kiểm), K10, K11 | lỗi tổng ở K6 sau `build` (P10-6); "mục thứ nhất không có khóa mới" trái B5 (P10-7) | lỗi tổng từ `unrepresentable`; mọi hàng có `key`, `operator` chỉ ở hàng `AT_LEAST` |
| T5 tiêu chí 11 (mới) | K6, K10, K11, X1, X2, U4 | không có ca phân đường (P10-2) | danh sách cũ qua bộ chọn đường thật với đường mới báo lỗi khi gọi; Toán 50 / 27,5 / 17,5 / 5 qua `resolve`, không khóa mới |
| T7 tiêu chí 9, 13 (iv) | G4, G6, G1 | như T4 | cặp REST qua `build` và sinh từ CSDL; danh sách cũ không gọi đường mới; Toán lẻ toàn "Đúng" sinh 20 / 11 / 7 / 2 |
| T9 tiêu chí 6 | W6 | header hứa "Đã đủ" trên bản nháp (P10-3) | header chỉ số yêu cầu; hai nguồn khác nhau cùng bản nháp cho cùng header, không gọi API |
| T9 tiêu chí 12 | W7, W10, W12 | test "không có công tắc" vỡ sau T13 (P10-8); ma trận dòng còn hòa theo trục (P10-10) | hợp đồng `ReferenceBlock` và điểm cắm rỗng tiêm trong test; ma trận dòng thứ tự lưu |
| T11 tiêu chí 8, 9 | K1, K6, K11, X1, X2 qua HTTP | đòi phản hồi thành công `actual = 1` mà bộ giải phải từ chối (P10-5); lỗi tổng sau `build` (P10-6) | HTTP dương `actual = 3`; HTTP `FAILED` khi nguồn chỉ 1 câu số; bản lưu sai qua kiểm và xem trước trả lỗi danh sách 13 / 14 |
| T13 tiêu chí 3, 4 | W3, W9, W10, W12 | vế Hóa của TSA AC 98 nằm ở T13 (P10-8) | T13 giữ vế số, ma trận; vế Hóa ở T15 tiêu chí 2 |
| T15 tiêu chí 6 (mới) | W14, W16, L4, L8 | đổi đơn vị danh sách không có Hủy, Áp dụng (P10-4) | vùng soạn riêng, xác nhận, Hủy, Áp dụng, hai chiều |
| T17 tiêu chí 6, 7 | X2, W13 | dùng phản hồi thật cho cả ca thiếu (P10-5); khóa ghép thành khóa dịch (P10-7) | phản hồi thật dương, ca thiếu và lệch dựng tay có ghi rõ; nhánh dự phòng thật; nhãn vi, en |

**Ca đổi ở bản 13** (review vòng 11):

| Ca | Dòng đi qua | Ở bản 12 | Ở bản 13 |
|---|---|---|---|
| T5 tiêu chí 11 (a) | K3, K6, K10, K11, X1, X2, U4 | B5 (iii) giao phép trùng của `AnswerQuotaPlan` cho mọi danh sách, helper xem trước gọi `resolve` không điều kiện, nên ca báo lỗi khi gọi đỏ với mã làm đúng B5 (P11-1) | K3 dùng phép trùng theo tập chỉ khi `hasTerms`, không thì `Set.add`; xem trước, X1, X2 gọi `resolve` chỉ khi `needsNewResolution`, `matches` chỉ khi `hasTerms` |
| T4 tiêu chí 5 (d) | K16, G6 | biên nhận độ nhạy `INVALID → VALID` khi bỏ định dạng, không thể có với vector đóng góp (P11-2) | biên nhận: ca dương 6 + 6 thành đỏ khi bỏ định dạng; đối chứng dữ liệu trên đúng 10 ID |

# Phần C: Pipeline

## C1. Bảng phụ thuộc

Total weight: 144

| Task | Phụ thuộc cứng | Phụ thuộc mềm | Sóng | Điểm | Rủi ro |
|---|---|---|---|---|---|
| T0 | G3, G-2915 | - | 1 | 4 | cao |
| T1 | G3, G-2915 | T0 | 1 | 8 | cao |
| T2 | G3 | T0 | 1 | 4 | cao |
| T3 | G3 | - | 1 | 6 | cao |
| T4 | G3 | T0 | 1 | 9 | cao |
| T5 | T0, T1, T4 | - | 2 | 8 | cao |
| T6 | T0, T1 | T5 | 2 | 8 | cao |
| T7 | T0, T1, T4 | T5 | 2 | 8 | cao |
| T8 | T0, T1 | - | 2 | 5 | cao |
| T9 | T1 | - | 2 | 11 | cao |
| T10 | T3 | - | 2 | 4 | cao |
| T11 | T5, T6, T7 | T8 | 3 | 7 | cao |
| T12 | T2, T7 | T11 | 3 | 4 | cao |
| T13 | T9 | T6, T8 | 3 | 8 | cao |
| T14 | T9 | T6, T8 | 3 | 4 | chuẩn |
| T15 | T9 | T6, T8, T13 | 3 | 8 | cao |
| T16 | T2, T5, T10 | - | 3 | 3 | chuẩn |
| T17 | T9, T11 | T8 | 4 | 4 | chuẩn |
| T18 | T7, T8, T11, T12 | - | 4 | 6 | cao |
| T19 | T10, T11, T12 | T13, T14, T15 | 4 | 2 | chuẩn |
| QA1 | T0, T1, T2, T3, T4, T5, T6, T7, T8, T9, T10, T11, T12, T13, T14, T15, T16, T17, T18, T19 | - | 5 | 8 | cao |
| A1 | G-2820, T2, T3, T5, T12 | - | 4 | 2 | cao |
| AND | A1 | - | 5 | 5 | cao |
| IOS | A1 | - | 5 | 5 | cao |
| QA | QA1, AND, IOS | - | 6 | 3 | cao |

**Cạnh mềm** (P10-8): lane được mở và viết mã trước khi phụ thuộc mềm vào nhánh, nhưng **không** nộp `worker_done` trước khi phụ thuộc đó đã merge; trước khi nộp, rebase lên đầu nhánh tích hợp có phụ thuộc và chạy lại các ca ghi ở mục "Thứ tự với cạnh mềm" của task (T13, T15) hoặc ở dòng Ảnh hưởng tương ứng. Không ca nào của plan được hứa "xanh ở mọi thứ tự merge" nếu cần mã của một task chưa vào: ca đó ghi rõ head phải có task nào (ví dụ vế kiểm, công bố của ma trận lẻ ở T18 tiêu chí 7, không ở T6).

## C2. Sơ đồ

```text
Wave 1  T0 đối chứng · T1 hợp đồng    T2 chấm        T3 kéo thả     T4 bộ giải
          │              │              │              │
Wave 2  T5 đếm(◄T4) · T6 luật lưu · T7 nguồn câu(◄T4) · T8 mẫu · T9 nền form     T10 kéo thả web(◄T3)
          │                                                                  │
Wave 3  T11 kiểm(◄T5,T6,T7) · T12 chỗ thiếu(◄T2,T7) · T13 Toán · T14 Đọc hiểu · T15 Khoa học · T16 học viên(◄T2,T5,T10)
          │
Wave 4  T17 xem trước · T18 bộ nguồn, sinh đề, lượt thi · T19 tài liệu        A1 hợp đồng app(◄G-2820,T5)
          │                                                                  │
Wave 5  QA1 nghiệm thu web, máy chủ → PR 1                                    AND · IOS
          └──────────────────────────────┬───────────────────────────────────┘
Wave 6                                   QA nghiệm thu cuối → PR 2
```

## C3. Đường găng, ưu tiên, máy gợi ý

- Đường găng: T4 → T7 → T11 → T18 → QA1 → QA và, từ bản 11, nhánh cùng độ dài T4 → T5 → T11 → T18 → QA1 → QA (T5 cần vị từ `AnswerTerm` của T4; T0, T1 song song với T4). Mở trước: T0, T1 và T4, rồi T5, T7, T6, T9.
- T1, T2, T4 chạy song song với T0; trước khi nộp phải rebase lên T0 và chạy bộ đối chứng của T0 có liên quan (phụ thuộc mềm, kiểm lại ở cổng wave 1).
- Tối đa 6 lane cùng lúc. Wave 2 có sáu lane: nếu hết chỗ thì giữ T8, rồi T10. Nhánh app (A1, AND, IOS) chạy độc lập với wave 4 và 5 khi `G-2820` đạt.
- Máy là gợi ý, Orchestrator được đổi theo tải:

| Máy | Lane gợi ý | Ghi chú |
|---|---|---|
| `cty` | T0, T1, T4, T5, T6, T9, T13, T15 | Không có Android SDK |
| `oracle` (`bro`) | T7, T8, T11, T12, T18 | IT và E2E nặng qua cloud runner |
| `local` | AND; T3, T10, T14, T16, T19 khi rảnh RAM | Không Docker, không IT; E2E gửi cloud runner |
| `devin-mac` | IOS | Tối đa hai lane iOS cùng lúc, tính cả lane của đợt app |
| cloud runner (máy CI ở A5: Devin qua Tailscale; dự phòng `oracle`, `cty`) | `BE-ALL`, `WEB-ALL`, E2E của mọi lane, QA1 | — |

## C4. Phủ đặc tả

| Yêu cầu | Tiêu chí → task (kiểm cuối ở QA1; phần app ở QA) |
|---|---|
| R-1 | AC-1: T1, T9 · AC-2: T1, T9 · AC-3: T16 · AC-4: T1 |
| R-2 | AC-5: T8 · AC-6: T8 · AC-7: T8 · AC-8: T8, T9 |
| R-3 | AC-9: T8, T13 · AC-10: T7, T18 · AC-11: T11 · AC-12: T13 · AC-13: T6, T13, T18 · AC-14: T13 · AC-15: T6 · AC-77: T6, T13 · AC-78: T11 · AC-79: T6, T13 · AC-97: T1, T5, T7, T13, T18 · AC-98: T1, T13, T15 · AC-99: T1, T6, T13 · AC-100: T1, T13 · AC-101: T5, T6, T7, T9, T13 · AC-102: T1, T9, T13 · AC-103: T1, T5, T6, T7, T9, T11, T15, T17, T18 · AC-107: T6, T9, T13 · AC-108: T6, T13 |
| R-4 | AC-16: T8, T9, T14 · AC-17: T7, T11 · AC-18: T7 · AC-19: T18 · AC-20: T4, T14, T18 · AC-80: T7 · AC-81: T6, T14 · AC-82: T7 · AC-104: T6, T14 · AC-109: T6, T14 |
| R-5 | AC-21: T8, T15 · AC-22: T4, T11 · AC-23: T11 · AC-24: T7, T11 · AC-25: T6, T14 · AC-26: T7 · AC-27: T11, T15, T17 · AC-28: T6 · AC-83: T5, T6, T7, T15, T18 · AC-84: T4, T7, T11, T15 · AC-91: T6, T15 · AC-92: T6, T15 · AC-105: T4, T18 · AC-106: T6, T11, T15 |
| R-6 | AC-29: T13 · AC-30: T5, T13 · AC-31: T1, T8, T11, T13 · AC-32: T7 · AC-85: T1, T8, T11, T13 · AC-86: T8 · AC-93: T8, T11, T15 |
| R-7 | AC-33: T2 · AC-34: T2 · AC-35: T2 · AC-36: T2 · AC-37: T2, T18 · AC-38: T2 · AC-39: T2 · AC-87: T2 · AC-88: T2 · AC-94: T6, T7, T9 |
| R-8 | AC-40: T16, T18 · AC-41: T5, T9, T16, T18 · AC-42: T6, T9 · AC-43: T8, T9 · AC-89: T5, T9, T16, T17, T18 |
| R-9 | AC-44: T9 · AC-45: T9 · AC-46: T6, T9 · AC-47: T9, T13, T14, T15 · AC-48: T9 · AC-90: T9 |
| R-10 | AC-49: T17 · AC-50: T17 · AC-51: T11, T17 · AC-52: T11 |
| R-11 | AC-53: T16 · AC-54: T18 · AC-55: T18 · AC-56: T18 · AC-57: T12 · AC-58: T2 · AC-59: T18 |
| R-12 | AC-60: T12 (phần bộ xuất mobile có trên nhánh), A1 tiêu chí 2 (lượt thi, sau `G-2820`) · AC-61: A1 |
| R-13 | AC-62: QA1 (mỗi task thêm khóa tự chạy kiểm thử so khóa) · AC-63: T16, QA1; tài liệu: T19 |
| R-14 | AC-64: T3 · AC-65: T3 · AC-66: T3 · AC-67: T3, T10 · AC-68: T3 · AC-69: T3 · AC-70: T3 · AC-71: T3 · AC-72: T3, T10 · AC-73: T10 · AC-74: T16 · AC-75: T10 · AC-76: AND, IOS · AC-95: T3 · AC-96: T3, T10 |
| Mục 9 (phi chức năng) | Quyền: T6 · Hiệu năng sinh và kiểm: T4, T7, T18 · Tương thích: T0, T2, T5, T7, QA1 · Ngôn ngữ và giao diện: QA1 · Tiếp cận: T3, T13, T14, T15 |

# Phần D: Hợp đồng từng task

## T0 · Bộ đối chứng 9 kỳ và số liệu chuẩn của TSA

**Đặc tả:** mục 9 tương thích; P-11; phụ lục A, B (chép số liệu chuẩn).

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Hai revision tách bạch: `B` là SHA sản phẩm đối chứng (A1), `H` là **một** commit con của `B`, chỉ thêm harness, corpus và hash chuẩn đã ghi. `baseline/manifest.json`: `B`, danh sách ca `{kind, templateCode hoặc structureFile, seeds}`, cách chuẩn hóa từng loại hash. Mỗi ca thuộc đúng một trong 9 kỳ; một kỳ thiếu ca là lỗi của bộ kiểm.

**Sản phẩm:**

- Bộ ca đóng băng cho **cả 9 kỳ** ở `backend/src/test/resources/baseline/` (cấu trúc, nguồn câu nạp bằng SQL riêng, không dùng `devdata`), cùng hash chuẩn chụp trên SHA đối chứng: JSON và `structure_hash`, kết quả kiểm (nội dung, thứ tự lỗi, dấu vân), đề theo hạt giống (ít nhất 5 hạt mỗi kỳ, gồm nhóm âm thanh, chùm linh hoạt, MAPID), điểm của bộ trả lời cố định; với cấu trúc và kiểm, mỗi kỳ có môn `VAN` thêm ít nhất một ca Ngữ văn có dòng tạm bỏ qua và một ca dòng "lấy phần còn lại" đang tạm bỏ qua (mẫu THPTQG 5 + 1 + 1 của FTM R-17; ES-D-10, ES-D-11, R2-21), chụp `structure_hash`, kết quả kiểm và số câu, điểm của tổng quan (`ExamOverview`) trong `StructureByteStabilityIT`, `CheckResultStabilityIT`. Ảnh Ngữ văn không chỉ chụp fixture tĩnh (`ExamOverview.rows` chép số từ tài liệu, không gọi `LiteratureScale`): với BCA và THPTQG, hai IT chạy **qua mã thật** ba chuỗi tách rời, mỗi chuỗi bắt đầu từ bài mới tạo từ mẫu: (i) tắt dòng `ESSAY` có điểm, lưu → kiểm → bật lại, lưu → kiểm (ES-D-10, như `ExamLiteratureRowsIT:185-197`); (ii) thêm một dòng có điểm, lưu → kiểm → nạp lại cấu trúc từ mẫu với `KEEP_EDITED` **từ chính trạng thái đã sửa** → kiểm (như `:494-519`); (iii) tắt dòng có điểm, lưu → nạp lại `KEEP_EDITED` khi dòng còn đang lược → kiểm (như `:524-544`). Không nạp lại sau khi đã hoàn tác hết thay đổi: khi đó bài trùng mẫu và nạp lại không đi qua nhánh nào của `LiteratureScale.reload`. Mỗi bước ghi trước và sau: mục tiêu môn và phần, `maxPoints` của phần, thang bài, kết quả kiểm (`VALID` hay `INVALID`) và mã lỗi theo thứ tự. Giá trị là phản hồi của mã chạy trên `B`, không tính lại từ đầu vào (bước tắt có thể là `INVALID`); kiểm thử Ngữ văn ở B4 giữ bất biến; bản sao `openapi-mobile.json` (trên `develop` bộ xuất mobile chỉ có auth và `/me`, `MobileOpenApiExportIT.java:196-208`, nên bản sao này không phủ lượt thi hay thẻ bài; xem T12 tiêu chí 5).
- `StructureByteStabilityIT`, `CheckResultStabilityIT`, `PaperSeedStabilityIT`, `SolverSeedStabilityTest`, `GradingStabilityIT`; một ca legacy dùng `maxTopicQuotas` khác 8.
- `BaselineAdapter.java`: chỗ duy nhất gọi API sản phẩm có thể đổi chữ ký (dựng tài liệu, kiểm, sinh, chấm). Task đổi chữ ký sửa tệp này cho biên dịch, không sửa kỳ vọng.
- Quy trình trong `baseline/README`: (1) trên `B`, viết harness và ghi chuẩn bằng `-Dbaseline.record=true`; lớp ghi từ chối khi cây `backend/src/main` khác `B`; (2) chốt tất cả thành commit `H` (cha là `B`), gồm cả hash; manifest **không** ghi SHA của chính `H`; (3) `run-manifest.json` ngoài repo ghi `H` và SHA-256 của thư mục `baseline/`; (4) runner sạch: checkout `H`, kiểm `git diff B H -- backend/src/main backend/pom.xml` rỗng và SHA-256 khớp, rồi chạy **chỉ đọc**. `Q` dùng cùng corpus, cùng SHA-256, chỉ khác `BaselineAdapter.java` khi chữ ký sản phẩm đổi. PR của T0 đưa nguyên `H` vào `integration/tsa`.
- `tsa/appendix-a.json`, `appendix-b.json`, `reading-positions.json` (B3).

**Phạm vi sửa:** `backend/src/test/resources/{baseline,tsa}/**`, `backend/src/test/java/vn/unicom/thi360/exam/baseline/**` (gồm hai lớp kiểm độ nhạy), `backend/src/test/java/vn/unicom/thi360/exam/domain/solver/SolverSeedStabilityTest.java`.

**Ngoài phạm vi:** mã sản phẩm; sửa kỳ vọng của kiểm thử đang có; mẫu TSA (T8).

**Nghiệm thu:**

- AC-1: trên `H` (cha `B`), checkout sạch, năm lớp xanh ở hai lượt liên tiếp và trên hai máy khác nhau, cùng hash; đủ 9 kỳ. (xanh trước)
- AC-2: kiểm độ nhạy của bộ kiểm (không phải đỏ trước của mã sản phẩm), hai loại tách rời. (a) Phép so: corpus đã ghim giữ nguyên; làm sai **kết quả thực tế** ở đầu vào của từng hàm so (cấu trúc, kiểm, đề, điểm) thì đúng assertion của nhóm đó đỏ, nêu nhóm, kỳ vọng và thực tế; đảo thứ tự lỗi báo khác thứ tự. (b) Kiểm đầu vào: SHA-256 của `baseline/` sai thì dừng trước khi so; `baseline.record` ở cây sản phẩm khác `B` bị từ chối.
- AC-3: `appendix-a.json` đủ 40 vị trí, `appendix-b.json` đủ mọi ô, `reading-positions.json` đủ 10 vị trí, mỗi số khớp đặc tả khi hai người đọc độc lập; tổng theo lớp và độ khó bằng tổng ghi ở đặc tả.
- AC-4: hai cấu hình chạy riêng: `max-topic-quotas = 12` cho 12 chỉ tiêu và chặn 13; mặc định 8 cho 8 và chặn 9.

**Ảnh hưởng ngoài task:**

- Thời gian chạy `BE-ALL` trên cloud runner → đo trước, sau; tăng quá 5 phút thì tách profile [owner: T0]
- T1, T2, T4, T5, T7, T11, T18 dùng bộ này làm bất biến → cổng wave chạy `BE-IT StructureByteStabilityIT,CheckResultStabilityIT,PaperSeedStabilityIT,GradingStabilityIT` [owner: T0]

**Kiểm thử:**

- AC-1: `StructureByteStabilityIT`, `CheckResultStabilityIT`, `PaperSeedStabilityIT`, `GradingStabilityIT`, `SolverSeedStabilityTest` (mới), `BE-IT StructureByteStabilityIT,CheckResultStabilityIT,PaperSeedStabilityIT,GradingStabilityIT` và `BE-UT SolverSeedStabilityTest`, log hai lượt
- AC-2: `BaselineComparatorTest` (mới; bốn nhóm, đảo thứ tự) và `BaselinePreflightTest` (mới; digest sai, record bị từ chối), `BE-UT BaselineComparatorTest,BaselinePreflightTest`
- AC-3: `TsaReferenceDataTest` (mới: tổng theo lớp, độ khó, môn), `BE-UT TsaReferenceDataTest`; bảng đối chiếu của hai người đọc
- AC-4: `TopicQuotaLimitIT` (mới, hai lớp con mỗi lớp một `@TestPropertySource`), `BE-IT TopicQuotaLimitIT`
- Hồi quy: `BE-ALL` trên cloud runner
- Rủi ro: đỏ trước không áp (không có mã sản phẩm), thay bằng kiểm độ nhạy AC-2; hash phải độc lập múi giờ, UUID sinh lúc chạy và thứ tự bản đồ; chuẩn hóa ghi trong `manifest.json`; không đụng `devdata`
- Dữ liệu: Testcontainers, mã câu riêng `BASE-*`
- Không kiểm: giao diện

**Thiết kế:** P-11; B3.

## T1 · Hợp đồng cấu trúc, luật của kỳ, danh mục và hồ sơ TSA

**Đặc tả:** R-1; phần mô hình của R-3 đến R-7; AC-1, AC-2, AC-4; bất biến `unresolved` của AC-31, AC-85; số học của AC-83, AC-97, AC-98, AC-100, AC-103 (`Percentages`, `AnswerQuotaPlan`); phần cổng giá trị khi `PUT` của AC-97, AC-99, AC-102; D-8, D-22, D-26, D-27; P-2, P-3, P-5, P-13.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Các trường tùy chọn và `ExamKindStructureRules` ở B1; `ResolvedCounts`, `Percentages` và `AnswerQuotaPlan` (B1 "Mô hình chỉ tiêu dạng") thuần, không Spring.
- Hình thức dòng câu đơn là hợp loại trừ `RowForm = COUNT | PERCENT | REMAINDER`; hình thức chùm là `SetForm = FIXED | FLEXIBLE | RANGED`.

**Sản phẩm:**

- Trường mới ở các record, codec, `ExamStructureOps` (gán id, sinh lại id khi nhân bản, `restoreTemplateOwned`) giữ đủ mọi trường; id dòng `topicMatrix` được gán và sinh lại như id nhóm.
- Migration danh mục `TSA`, migration cột `structure_rules` và hồ sơ TSA; `GET /exam-kinds` trả `structureRules`.
- `ExamStructureValidator.validate(doc, maxTopicQuotas, rules)`; mọi nơi gọi truyền luật của kỳ và giữ `maxTopicQuotas` từ cấu hình. Luật mặc định cho kết quả như hôm nay. Bất biến `unresolved` ở B1. Hàm kiểm giá trị tỷ lệ dùng chung (B5 "Tỷ lệ và số câu", B9 L4–L6): `PERCENT` của kỳ có `structure_rules` và `questionPercent` nhận 0–100, tối đa một chữ số thập phân, thay `requireInteger` ở `ExamStructureValidator.java:153`, `:520` cho đúng các giá trị đó; ở ma trận chỉ khi `basis = QUESTION` (validator nhận thêm `basis`, hôm nay `:355`–`:358` chỉ truyền `unit`; `POINTS` giữ luật hôm nay ở mọi kỳ, P9-10). Ở kỳ có `structure_rules`: danh sách dạng `PERCENT` > 100 bị từ chối (hôm nay nhận, spike E-B3), `COUNT` mỗi mục nguyên ≥ 1 (`ĐT:260`; hôm nay nhận 0). `COUNT` và kỳ khác như hôm nay, trừ luật P-18: kỳ không có `structure_rules` gửi danh sách có `hasTerms` bị từ chối.
- `AnswerQuotaRoute.of(answerQuotas, rules) → { hasTerms, needsNewResolution }` (B1 "Bảng chọn đường"), thuần, cùng gói với `AnswerQuotaPlan`; ca của bảng ba hàng vào `answer-quotas.json` (phần `route`).
- `ExamContext`, `templateDocument(template)` và ba điểm móc thân rỗng đúng chữ ký, thứ tự, danh sách đường gọi ở B1.
- `BlockCounts.resolve`, `Percentages`; `percent.json` cùng trình đọc ca Java (`PercentCasesTest`, `BlockCountsTest`). `AnswerQuotaPlan`; `answer-quotas.json` (ca `resolve` và ca `matches`, B1) cùng trình đọc `AnswerQuotaPlanCasesTest` cho phần `resolve`; phần `matches` do T5 đọc (`AnswerTermCasesTest`) vì vị từ ở gói bộ giải của T4. Trình đọc TypeScript do T9 (`row-counts.test.ts`) và T13 (`tsa-math-percent.test.tsx`) thêm (A5); T1 không viết mã web.
- `MAPID_RULE_KINDS` có `TSA`; `ContentReferenceService` và `StorefrontQueryService` nhận kỳ mới (làm mới bộ đệm như H-SCA, V-SAT).
- `OPENAPI` và kiểu ở `packages/api-client`.
- `TsaStructureFixtures` (kiểm thử, B2): hàm dựng bài và môn TSA cho mọi IT TSA của T1, T5; hình dạng theo luật lưu của đặc tả (R-3 đến R-5, `structureRules` ở B1) để IT còn xanh khi T6 điền thân `KindSaveGate`.

**Phạm vi sửa:** `backend/src/main/java/vn/unicom/thi360/exam/{domain,api}/**` (trừ `domain/solver/**`); trong `exam/application/`: `ExamKindService`, `ExamService`, `ExamTemplateService`, `ExamCheckRules` (chữ ký gọi và điểm móc), `ContentReferenceService`, `structure/{KindSaveGate,KindCheckRules}.java`, `TemplateMapidResolver.java` (thân rỗng); `db/migration/{catalog,exam}/`; `contracts/exam-structure/**`; `packages/api-client/**`; kiểm thử tương ứng.

**Ngoài phạm vi:** luật TSA cụ thể (T6), chuyển nơi đọc số câu (T5), mẫu (T8), form web (T9).

**Nghiệm thu:**

- AC-1: môi trường vừa migration có `TSA` trong nhóm `EXAM` sau V-SAT, hồ sơ đúng R-1 (TSA AC 1 phía máy chủ); hồ sơ TSA do quản trị viên tạo trước migration giữ nguyên mọi cột cũ. (đỏ trước)
- AC-2: sửa mã hoặc xóa `TSA` bị từ chối bằng đúng lỗi của giá trị hệ thống; đổi tên lưu được (TSA AC 2).
- AC-3: `PUT /structure` **có** `mapidMode` và quy tắc cho bài TSA ở cả năm môn được nhận (200), đọc lại đúng mode và quy tắc; kỳ tự thêm vẫn 422 `MAPID_KIND_NOT_ALLOWED` (TSA AC 4). Kiểm tương thích bộ chọn cũ (không gửi mode) không thay được ca này. (đỏ trước)
- AC-4: cấu trúc có đủ trường mới đi qua lưu, đọc, nhân bản, nạp lại mà không mất trường nào; id dòng bảng chuyên đề đổi khi nhân bản. Schema của `/v3/api-docs` có `AnswerQuota.operator`, `AnswerQuota.answerFormats`, `QuestionBlock.questionPercent`, không bắt buộc (B9 W1; typecheck của `packages/api-client` chỉ là kiểm phụ). Mục `EXACT` không tập ghi ra JSON không có hai khóa mới. (đỏ trước)
- AC-5: bài và mẫu của 9 kỳ: JSON ghi ra và `structure_hash` giống từng byte bộ đối chứng của T0, kể cả ca legacy `maxTopicQuotas` khác 8. (xanh trước)
- AC-6: `Percentages` và `BlockCounts.resolve` cho đúng mọi ca `percent.json`: TSA AC 97, 98, 100, 103; hòa theo thứ tự; trộn "Đúng" và "Ít nhất"; tổng "Đúng" > 100 % không quy đổi; với tỷ lệ nguyên bằng `LargestRemainderApportioner`; chùm và dòng bỏ qua giữ nghĩa cũ (đối chứng của TSA AC 101). `AnswerQuotaPlan.resolve` đúng mọi ca `resolve` của `answer-quotas.json`: bảng B1 (gồm [50 % Đúng, 10 % Ít nhất] trên 13 → 7, ≥ 2; [35, 35 Đúng, 10 Ít nhất] → 5, 4, ≥ 2 và đảo thứ tự → 4, 5, ≥ 2; 60 + 45 Đúng + 1 Ít nhất → `PERCENT_TOTAL_INVALID` không quy đổi; 50 + 50 Ít nhất → 13 / 14; `COUNT` 10 + 1 → hợp lệ; `COUNT` 1 một mình → hợp lệ), khóa `key` theo B1, trùng theo giao tập; danh sách toàn `EXACT` không tập cho cùng số, cùng mã như `values` hôm nay. (đỏ trước)
- AC-7: `PUT /exam-kinds/{id}` không đổi, không xóa `structure_rules`; người thiếu quyền nhận 403.
- AC-8: quy tắc nguồn chỉ có `unresolved`: TSA tạo, đọc, `PUT` được (phần validator của TSA AC 31, 85); trống cả hai bị từ chối; kỳ khác có `unresolved` bị từ chối và quy tắc không nút vẫn bị từ chối như hôm nay. (đỏ trước)
- AC-9: điểm móc gọi đúng một lần ở đúng đường, thân rỗng không đổi kết quả nào. Hai bài cùng JSON khác phạm vi, hoặc khác thời lượng, cho `ExamContext` khác nhau ở cả hai hook; resolver được gọi ở tạo bài, nạp lại, **đổi phạm vi** (FULL → PART, và cắt môn từ phần), `GET` mẫu, không gọi ở các đường so và băm mẫu liệt kê ở B1, gồm kiểm bài có mẫu khóa; ngoại lệ ở `KindSaveGate` hoàn tác cả giao dịch; `expectedRevision` lệch bị từ chối trước khi cổng chạy.
- AC-10: đường lưu nhận tỷ lệ một chữ số thập phân của TSA (B9 L1–L6, L9; TSA AC 97, 99, 102 phần `PUT`). Bài TSA `SUBJECT` Toán dựng qua `TsaStructureFixtures`, mục tiêu 40, `PUT` rồi `GET` (đọc lại đúng từng giá trị): ma trận môn `PERCENT` lớp 15 / 37,5 / 47,5, độ khó 10 / 42,5 / 35 / 12,5; hai dòng `questionPercent` 33,3 / 66,7 (thay cho dòng số), dòng đầu có ma trận độ khó `PERCENT` 33,3 / 66,7; danh sách chỉ tiêu dạng `PERCENT` toàn "Đúng" không tập 50 / 27,5 / 17,5 / 5 (hàng (sai, đúng) của bảng chọn đường; JSON đọc lại không có `operator`, `answerFormats`); bài TSA `SUBJECT` Hóa 13 câu có danh sách chỉ tiêu dạng `PERCENT` "Một lựa chọn: Đúng 37,5", "Trả lời ngắn {`INTEGER`, `DECIMAL`, `FRACTION`}: Ít nhất 10" (giữ cả toán tử và tập định dạng khi đọc lại; hợp luật Khoa học của T6: quy đổi 5 và 2, tổng 7 ≤ 13). Đối chứng, mỗi ca 422 `STRUCTURE_FIELD_INVALID` đúng trường, revision và `structure_hash` không đổi: cùng ma trận độ khó ở bài BCA (`sections.matrix.byDifficulty`); ma trận `COUNT` có 4,5 ở bài TSA; 37,55 ở ma trận, ở danh sách dạng và ở `questionPercent` của bài TSA; 101 ở danh sách dạng `PERCENT` của bài TSA (`sections.answerQuotas`); `COUNT` 0 ở danh sách dạng của bài TSA (`sections.answerQuotas`, P9-7); ma trận `POINTS` Chỉ đối chiếu 37,5 / 62,5 ở bài TSA (`basis` khác `QUESTION`, P9-10); bài BCA có danh sách dạng `PERCENT` nguyên cộng 100 lưu như hôm nay; bài BCA có danh sách dạng `COUNT` 0 và `PERCENT` 105 vẫn lưu được như hôm nay (spike E-B3, A6 mục 6); bài BCA gửi một mục `operator = AT_LEAST`, hoặc một mục có `answerFormats` không rỗng: 422 `sections.answerQuotas` (P-18); bài BCA gửi `operator = EXACT` rõ: lưu được, JSON ghi ra và `structure_hash` bằng bản không gửi trường đó. (đỏ trước)
- AC-11: bảng chọn đường (B1, P10-2): `AnswerQuotaRoute.of` đúng mọi ca `route` của `answer-quotas.json`: danh sách BCA `{answerType, value}` `PERCENT` nguyên và `COUNT` → (sai, sai); cùng danh sách ở bài TSA → (sai, sai); Toán TSA `PERCENT` 50 / 27,5 / 17,5 / 5 toàn "Đúng" → (sai, đúng); cùng giá trị ở kỳ không có `structure_rules` → (sai, sai); một mục `AT_LEAST`, hoặc một mục có tập → (đúng, đúng). (đỏ trước)

**Ảnh hưởng ngoài task:**

- Mọi nơi dựng `QuestionBlock`, `ExamSection`, `MapidRule` (`MapidRuleCompiler`, `MiniStructure`, `ExamStructurePresentation`, `ExamStructureOps`) → biên dịch và `ExamStructureFieldPassThroughTest`, `ExamStructureFieldChainIT` [owner: T1]
- Danh sách kỳ ở cổng học viên (`commerce/storefront`) → `StorefrontQueryServiceTest` [owner: T1]
- Hash cấu trúc của bản kiểm đã lưu (`ExamCheckValidity`) → `ExamCheckValidityIT` [owner: T1]
- Cấu hình phiên bản công bố (`ExamPublishService.configSql`) → `ExamPublishRulesChangedIT`, `ExamVersionChangesTest` xanh, không thêm khóa [owner: T1]
- Hợp đồng mobile (`contracts/mobile/openapi-mobile.json`) → `MobileOpenApiExportIT` không có khác biệt [owner: T1]
- Ngữ văn FTM R-17 (`LiteratureScale` gọi `BlockCounts.isRemainder`, `declared`, `remainder`; ngoại lệ P-16) → `BE-UT LiteratureScaleTest` không sửa [owner: T1]
- Phần Đọc hiểu `VAN` của TSA đi qua cùng `ExamService` lưu và nạp lại (B1: `LiteratureScale.applies` sai với TSA nên `change`, `reload` trả 0 và `ExamOverview.changes` nhận cờ sai) → `BE-IT TsaLiteratureGuardIT` (mới) [owner: T1]. Thao tác phải phân biệt có chặn với không chặn; không dùng tắt, bật (B1). Bài TSA `SUBJECT` `VAN`, `RAW`, thang 20, dựng qua `TsaStructureFixtures`: hai dòng chùm 1 × 10, cả hai ghi `requiredPointsPerQuestion = 1` (bỏ trống thì `LiteratureScale` không tính được tổng, `LiteratureScale.java:242`, và trả 0 cả khi không chặn: ca xanh giả). (1) `PUT` thêm dòng chùm 1 × 5 điểm 1: thang vẫn 20 (không chặn thì 25, `ExamService.java:1136`–`:1139`). (2) Từ bản đầu, `PUT` xóa một dòng 1 × 10: thang vẫn 20 (không chặn thì 10). (3) Từ bản đầu, `PUT` sửa mục tiêu môn và số câu phần 20 → 22 (D-14), rồi nạp lại từ mẫu TSA dựng trong kiểm thử, không gửi `overviewPolicy`: 409 `OVERVIEW_CONFIRM` có dòng của môn `VAN` (không chặn thì `ExamOverview.changes` bỏ môn `VAN` khỏi phép so, `ExamOverview.java:160`, và nạp thẳng); nạp lại với `KEEP_EDITED`: mục tiêu môn và số câu phần còn 22. Bài `RAW` lấy thang của mẫu khi nạp lại ở cả hai trường hợp (`ExamService.java:1014`–`:1020`), nên thang sau nạp lại không dùng làm phép phân biệt. Đối chứng BCA `SUBJECT` `VAN` từ mẫu `BCA_SUBJECT_VAN` (một dòng `ESSAY` 25 điểm, thang 25; `V202611180652__exam_templates_ba_numbers.sql:204`), mỗi thao tác có tiền trạng thái riêng: (1) từ mẫu nguyên trạng, thêm một dòng `ESSAY` 25 điểm như `ExamLiteratureRowsIT.java:186`–`:188` (`addEssay(base, 25)` rồi thang 50): thang 25 → 50; (2) trước tiên thêm và lưu dòng thứ hai như (1) (thang 50), rồi xóa **dòng vừa thêm**: thang 50 → 25; không xóa dòng duy nhất của mẫu (`LiteratureScale.java:46` chỉ đổi thang khi kết quả dương, nên ca đó đỏ vì tiền trạng thái chứ không vì cơ chế chặn); (3) từ mẫu nguyên trạng, sửa mục tiêu môn và số câu phần rồi nạp lại như ca TSA (3): không có 409 do môn `VAN`. Số của (1), (2) suy từ `ExamLiteratureRowsIT`; biên nhận ghi kết quả chạy trên SHA gốc của lane. Tắt, bật ở BCA không đổi thang đã có ở `ExamLiteratureRowsIT:185-197` (không sửa, chạy cùng biên nhận). Độ nhạy: chạy cục bộ một lần với `TSA` thêm tạm vào `LiteratureScale.KINDS` thì ba ca TSA đỏ; log vào gói bằng chứng, không commit thay đổi đó.
- Form web nhận trường mới (`apps/web-admin/.../api-mapping.ts`) → `api-mapping.test.ts` [owner: T9]

**Kiểm thử:**

- AC-1: `TsaKindMigrationIT` (mới: CSDL trống; CSDL có hồ sơ TSA tự tạo; CSDL có bài của 9 kỳ), tích hợp, `BE-IT TsaKindMigrationIT,CatalogSystemValuesMigrationIT,ExamKindProfileIT,ExamKindSeedUpgradeIT`
- AC-2: `CatalogSystemValuesMigrationIT` ca TSA, tích hợp, `BE-IT CatalogSystemValuesMigrationIT`
- AC-3: `ExamMapidRulesIT` phương thức mới `tsaSavesMapidModeForEachOfItsSubjects` (tham số `TOAN`, `VAN`, `LY`, `HOA`, `SINH`; bài TSA `SUBJECT` của từng môn, môn dựng qua `TsaStructureFixtures` cho hợp luật lưu TSA của đặc tả, không dùng `subjectSection` của kỳ cũ vì sau T6 thân đó có thể bị luật TSA từ chối; môn có `mapidMode` `MATRIX` và quy tắc `present`; đòi 200, đọc lại `mapidMode` = `MATRIX` và `mapidRules` đúng id `present`) và `anotherKindCannotSaveMapidMode` (không sửa: 422, `MAPID_KIND_NOT_ALLOWED`, cấu trúc không lưu); `@CsvSource` bộ chọn cũ (dòng 561) không phải bằng chứng của tiêu chí này. Tích hợp, `BE-IT ExamMapidRulesIT`, biên nhận có tên hai phương thức
- AC-4: `TsaStructureFieldsIT` (mới), `ExamStructureFieldPassThroughTest`, `BE-IT TsaStructureFieldsIT,ExamStructureFieldChainIT` và `BE-UT ExamStructureFieldPassThroughTest`
- AC-5: `StructureByteStabilityIT` (T0, không sửa), `BE-IT StructureByteStabilityIT`
- AC-6: `PercentCasesTest`, `BlockCountsTest`, `AnswerQuotaPlanCasesTest` (mới), đơn vị, `BE-UT PercentCasesTest,BlockCountsTest,AnswerQuotaPlanCasesTest,ExamCheckDistributionTests,QuotaApportionerTest`
- AC-7: `ExamKindProfileIT` ca giữ cột và 403, `BE-IT ExamKindProfileIT`
- AC-8: `TsaUnresolvedRuleIT` (mới; tạo, đọc, nạp lại, `PUT`, kỳ đối chứng), `BE-IT TsaUnresolvedRuleIT` và `BE-UT ExamStructureValidatorTests`
- AC-9: `KindHooksIT` (mới; đếm lần gọi bằng bean giả), `BE-IT KindHooksIT`
- AC-10: `TsaPercentSaveIT` (mới; `PUT` thật, `GET`, đọc revision và `structure_hash` từ bảng; gồm ca P-18 của bài BCA) và `ExamStructureValidatorTests` (thêm ca, ca cũ giữ assert), `BE-IT TsaPercentSaveIT` và `BE-UT ExamStructureValidatorTests`
- AC-11: `AnswerQuotaPlanCasesTest` phần `route` (đọc `answer-quotas.json`), `BE-UT AnswerQuotaPlanCasesTest`
- Hồi quy: `BE-IT ExamStructureFieldChainIT,ExamCheckValidityIT,ExamPublishRulesChangedIT,MobileOpenApiExportIT,TsaLiteratureGuardIT`, `BE-UT StorefrontQueryServiceTest,ExamVersionChangesTest,LiteratureScaleTest`, `pnpm --filter @thi360/api-client typecheck`
- Rủi ro: migration chạy hai lần và trên CSDL có dữ liệu giống demo (6.515 nút MAPID, 5 cấp); đỏ trước ở AC-1, AC-3, AC-4, AC-6, AC-8, AC-10, AC-11
- Dữ liệu: Testcontainers, mỗi IT một CSDL; mã kỳ tự thêm là `ZZKIND`
- Không kiểm: giao diện danh mục (không đổi)

**Thiết kế:** B1; `PR #108`, `#112` làm mẫu thêm kỳ.

## T2 · Chấm trọn câu của kỳ TSA, kết quả và xem lại

**Đặc tả:** R-7 (trừ lọc nguồn), phần kết quả của R-11; AC-33, AC-34, AC-35, AC-36, AC-37, AC-38, AC-39, AC-58, AC-87, AC-88; D-5.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `GradingPolicy(multipleChoicePartialMode, wholeItemTypes: Set<QuestionType>)`; TSA là `{TRUE_FALSE, MATCHING}`, hai chính sách cũ là tập rỗng.
- `scoringPresentation` suy từ `GradingPolicies.forKind`, không lưu.

**Sản phẩm:**

- `ItemGrader` trả đúng, sai, bỏ trống cho câu thuộc `wholeItemTypes`, ở câu đơn và câu con; không có điểm theo mệnh đề hoặc theo cặp.
- Lượt thật (`AttemptGradingService`) và chấm thử (`PreviewGradingService`) dùng cùng chính sách.
- `scoringPresentation` ở prepare, state, result, review, làm thử; kết quả phần Khoa học có điểm ba môn.

**Phạm vi sửa:** `backend/src/main/java/vn/unicom/thi360/attempt/domain/grading/**`; trong `attempt/application/`: `AttemptGradingService`, `PreviewGradingService`, `AttemptResultService`, `AttemptSegmentResultBuilder`, `AttemptStateService`, dịch vụ prepare, review, trial; `attempt/api/**` (chỉ thêm trường); `packages/api-client/**`; kiểm thử.

**Ngoài phạm vi:** hiển thị web (T16), nhãn chỗ thiếu (T12), đổi cách chấm của kỳ khác, đổi luật quyền xem.

**Nghiệm thu:**

- AC-1: bảng ca TSA AC 33, 34, 35 cho đúng điểm và trạng thái; câu THPTQG cùng nội dung giữ điểm cũ. (đỏ trước)
- AC-2: bốn bộ trả lời của TSA AC 87 cho cùng điểm, cùng trạng thái ở chấm thử và chấm thật. (đỏ trước)
- AC-3: câu điền so khớp chính xác, lượt cũ không đổi khi khai thêm đáp án (TSA AC 36).
- AC-4: lượt bắt đầu trên phiên bản A hiện và chấm theo A sau khi công bố B; lượt mới dùng B (TSA AC 88); lượt đã chấm không đổi khi công bố bản sửa; quyền `SCORE` vẫn 403 `REVIEW_NOT_INCLUDED` (TSA AC 38).
- AC-5: kết quả bài ba phần có tổng, ba điểm phần, ba điểm môn Khoa học; tổng ba môn bằng điểm phần (TSA AC 37, 58). (đỏ trước)
- AC-6: kiểm thử chấm của 9 kỳ xanh không sửa, `GradingStabilityIT` của T0 bằng bản chụp; phản hồi của lượt kỳ khác không có `scoringPresentation` (TSA AC 39). (xanh trước)
- AC-7: chấm lại cùng lượt hai lần, và hai yêu cầu nộp cùng lúc, cho một kết quả.
- AC-8: câu đơn và câu con khai 2 điểm vẫn chấm đúng theo giá trị chụp ở lượt, không tự đổi; bộ dữ liệu này dùng chung với T7 để chứng minh câu như vậy không lọt vào đề TSA.

**Ảnh hưởng ngoài task:**

- Chấm H-SCA nửa điểm, V-SAT theo bảng (`GradingPolicies`, `ItemGrader`) → `HalfCreditMultipleChoiceTest`, `HscaVsatGradingIT`, `ItemGraderTest` không sửa assert [owner: T2]
- Xem lại của web và app đọc trạng thái câu (`AttemptReviewResponse`) → `AttemptReviewIT`, `StudentApiForbiddenKeysIT` [owner: T2]
- Hợp đồng mobile → `MobileOpenApiExportIT` chỉ thêm trường tùy chọn; trên `integration/tsa` bộ xuất chưa có `/me/attempts/**` nên phép so này không phủ `scoringPresentation`, bằng chứng ở A1 tiêu chí 2 [owner: T12]
- Chấm tự luận và hàng chấm tay (`EssayGradingIT`) → `EssayGradingIT` xanh [owner: T2]

**Kiểm thử:**

- AC-1: `WholeItemGradingTest` (mới), đơn vị, `BE-UT WholeItemGradingTest`
- AC-2: `TsaGradingParityIT` (mới, một tệp dữ liệu cho hai đường), `BE-IT TsaGradingParityIT,PreviewGradingIT`
- AC-3: `WholeItemGradingTest` ca trả lời ngắn và `TsaGradingParityIT` ca phiên bản, `BE-UT WholeItemGradingTest` và `BE-IT TsaGradingParityIT`
- AC-4: `TsaVersionPinnedIT` (mới), `BE-IT TsaVersionPinnedIT,AttemptReviewIT`
- AC-5: `AttemptSegmentResultBuilderTest` ca Khoa học và `TsaGradingParityIT` ca 30/12/25, `BE-UT AttemptSegmentResultBuilderTest` và `BE-IT TsaGradingParityIT`
- AC-6: `BE-UT ItemGraderTest,HalfCreditMultipleChoiceTest,ScoreAggregatorTest` và `BE-IT HscaVsatGradingIT,AttemptGradingIT,AttemptResultIT,GradingStabilityIT`
- AC-7: `TsaGradingParityIT` ca chấm lại, `BE-IT TsaGradingParityIT,AttemptSubmitIdempotencyIT,AttemptCloseConcurrencyIT`
- AC-8: `WholeItemGradingTest` ca hai điểm, `BE-UT WholeItemGradingTest`
- Hồi quy: `BE-IT EssayGradingIT,StudentApiForbiddenKeysIT,MobileOpenApiExportIT`
- Rủi ro: đỏ trước ở AC-1, AC-2, AC-5; đồng thời và chạy lại ở AC-7
- Dữ liệu: lượt TSA dựng bằng `AttemptTestFixtures` với `kindCode = TSA`, không cần mẫu hay danh mục của T1
- Không kiểm: giao diện

**Thiết kế:** không.

## T3 · Kéo thả Ghép đôi: thành phần dùng chung

**Đặc tả:** R-14; AC-64, AC-65, AC-66, AC-67 (thành phần), AC-68, AC-69, AC-70, AC-71, AC-72, AC-95, AC-96; D-12, D-12a; P-10.

**Chủ lane:** lead, focus: `matching-reducer.ts`

**Cấu trúc dữ liệu:**

- Trạng thái `{ pairs: Map<leftId, optionId | null>, lifted: { source: tray | slot, id } | null, locked }`; một sự kiện tạo tối đa một `change`.

**Sản phẩm:**

- `matchingReducer` thuần, `matching-drag-cases.json`, chế độ `matchUi="drag"`; mặc định **vẫn** là `select` (P-14) và giữ để quay lui từng đường; bỏ `pick`.
- Kéo bằng chuột và cảm ứng (giữ 150 ms), bấm hai lượt, bàn phím, vùng thông báo, khay ghim ở khung hẹp, khóa giữa thao tác.
- Trang thử thành phần có công tắc `drag` / `select`; chuỗi `question.drag` vi, en.

**Phạm vi sửa:** `packages/ui/src/question/{matching*.tsx,matching-reducer.ts,match-select.tsx,question.tsx,types.ts}` và `__tests__`; `packages/ui/src/messages/ui-strings.ts`; `packages/ui/package.json`, `pnpm-lock.yaml`; `apps/web-student/src/app/dev/question-kit/**`; `contracts/question/**`; `e2e/tests/{matching-drag,question-kit-visual,dnd-bundle-boundary}.spec.ts`.

**Ngoài phạm vi:** nối vào màn làm bài và web quản trị (T10), nhãn "Kéo thả" và ghi chú (T16), app.

**Nghiệm thu:**

- AC-1: mọi ca `matching-drag-cases.json` xanh, gồm chuỗi của TSA AC 64, 65, 66, 67, 95 và số lần phát thay đổi đúng một. (đỏ trước)
- AC-2: bàn phím và vùng thông báo đúng TSA AC 68; bấm hai lượt đúng TSA AC 69, 95 trên màn cảm ứng.
- AC-3: khóa khi đang cầm (chuột, ngón tay, bàn phím) hủy thao tác, không phát thay đổi, sự kiện đến sau bị bỏ qua (TSA AC 72, 96). (đỏ trước)
- AC-4: 320 px và cỡ chữ 200 % không cuộn ngang, mục tiêu chạm ≥ 44 × 44 px, khay ghim, tự cuộn khi kéo sát mép (TSA AC 70).
- AC-5: công thức và ảnh vẽ đủ ở khay, lúc kéo, trong ô (TSA AC 71).
- AC-6: giá trị không bao giờ có hai mục trái cùng lựa chọn khi `reuseRight = false`, kể cả với chuỗi sự kiện ngẫu nhiên; thả ra ngoài không đổi giá trị.
- AC-7: `matchUi="select"` và bảng xem lại cho cùng kết quả như trước; hai nơi gọi hiện có không truyền `matchUi` vẫn ra giao diện ô chọn. (xanh trước)
- AC-8: `@dnd-kit/core` nạp trễ: không có trong mã tải ở `/`, `/login` và trang tổng quan học viên; ghi dung lượng byte của route làm bài trước và sau (chỉ ghi, đặc tả không đặt ngân sách).

**Ảnh hưởng ngoài task:**

- Câu Ghép đôi ở làm bài web học viên (`attempt-player.tsx`) → dựa vào mặc định `select`, `attempt-player.test.tsx` xanh, không sửa tệp [owner: T3]
- Câu Ghép đôi ở làm thử đề (`trial-paper-view.tsx`) → như trên, `trial-paper.test.tsx` xanh [owner: T3]
- Gói web học viên (`@dnd-kit/core`) → `E2E dnd-bundle-boundary.spec.ts` (mới); `E2E ui-bundle-boundary.spec.ts` chỉ là hồi quy KaTeX [owner: T3]
- Trang thử thành phần (`question-kit-demo.tsx`, `samples.ts`) → `E2E question-kit-visual.spec.ts` [owner: T3]
- `MatchOptionContent` (`packages/ui/src/question/index.ts:39`, #297) dùng ở web quản trị (`question-editor-matching.tsx`, `question-player.tsx`) → giữ tên xuất và props; `WA src/features/questions`, `WA question-import` [owner: T3]

**Kiểm thử:**

- AC-1: `matching-reducer.test.ts` (mới, đọc bộ ca JSON) và `matching-drag.test.tsx` (mới), `UI matching-reducer` và `UI matching-drag`
- AC-2: `keyboard-a11y.test.tsx`, `matching-drag.test.tsx` (axe, vùng thông báo), `UI keyboard-a11y` và `UI matching-drag`
- AC-3: `matching-drag.test.tsx` ca khóa theo ba cách, `UI matching-drag`
- AC-4: `matching-drag.spec.ts` (Playwright, chuột và `hasTouch`, 320 px, cỡ chữ 200 %), `touch-targets.test.tsx`; `E2E matching-drag.spec.ts`, `UI touch-targets`
- AC-5: `matching-math.test.tsx` và `matching-drag.spec.ts` ca ảnh, `UI matching-math` và `E2E matching-drag.spec.ts`
- AC-6: `matching-reducer.test.ts` ca sinh ngẫu nhiên có hạt giống cố định, `UI matching-reducer`
- AC-7: `matching.test.tsx`, `review-mode.test.tsx`, `review-part-results.test.tsx`, `UI matching.test`, `UI review-mode`, `UI review-part-results`
- AC-8: `dnd-bundle-boundary.spec.ts` (mới, bắt mọi script được tải trên ba route), `E2E dnd-bundle-boundary.spec.ts`; số byte lấy từ `next build` trước và sau
- Hồi quy: `WS attempt-player`, `WA trial-paper`, `WA src/features/questions`, `WA question-import`, `E2E ui-bundle-boundary.spec.ts`, `E2E question-kit-visual.spec.ts`, `UI source-scan`
- Rủi ro: đỏ trước ở AC-1, AC-3; hai sự kiện liên tiếp trong một khung hình chỉ phát đúng số thay đổi
- Dữ liệu: fixture của `packages/ui`, không cần máy chủ
- Không kiểm: đầu đọc màn hình thật (kiểm ở QA1 bằng NVDA một lượt); app

**Thiết kế:** R-14 "Bố cục"; `DESIGN.md` (màu, khoảng cách, thành phần có sẵn); không có canvas.

## T4 · Bộ giải: chùm trong khoảng, "ít nhất N", bảng chuyên đề

**Đặc tả:** phần bộ sinh của R-3, R-4, R-5; AC-20, AC-22, AC-84, AC-105 ở mức bộ giải; D-16, D-19, D-24; mục 9 hiệu năng.

**Chủ lane:** lead, focus: `PathSearch`, `Prep`, `TopicAssignments`

**Cấu trúc dữ liệu:**

- `RANGED_SET`, `setTotal`, `AnswerTerm` cùng `SubjectQuota.AnswerQuotas(items, unit, terms)` và `Prep.Requirement.minimum` (chỉ tiêu dạng, B1; dựng thử ở spike ~+86/−18 dòng trên `CountingUnit`, `SubjectQuota`, `Prep`, `PathSearch`), `TopicCell` ở B1; `CountingUnit` thêm `answerFormat`, `ownGradeCode`, `ownDifficultyCode` (B1); `gradeCode`, `difficultyCode` sẵn có giữ nghĩa cũ.

**Sản phẩm:**

- Bộ giải trả lời "có tồn tại một đề thỏa cùng lúc" mọi ràng buộc; gán câu vào ô chuyên đề bằng luồng riêng, độc lập thứ tự dòng.
- Chẩn đoán tối thiểu: nhóm, ô chuyên đề, mục "ít nhất", hoặc giới hạn số chùm là nguyên nhân; hết hạn trả `UNCONFIRMED`/`DEADLINE_EXCEEDED`, không bao giờ kết luận thiếu.
- Mở rộng `BruteForceOracle`, `RandomCaseGenerator`, `WitnessValidator` cho mọi dạng mới.

**Phạm vi sửa:** `backend/src/main/java/vn/unicom/thi360/exam/domain/solver/**` và kiểm thử cùng gói.

**Ngoài phạm vi:** dựng đầu vào từ tài liệu đề (T7), câu chữ lỗi (T11), đổi hạn 30 giây hay giới hạn ứng viên.

**Nghiệm thu:**

- AC-1: đối chiếu với oracle vét cạn trên ít nhất 2.000 ca ngẫu nhiên nhỏ có hạt giống cố định, trộn chùm trong khoảng, `setTotal`, "ít nhất", ô chuyên đề, ma trận, trần MAPID: cùng kết luận VALID hay INVALID; mọi đề VALID qua `WitnessValidator`. (đỏ trước)
- AC-2: TSA AC 105: A 2–3 chùm × 3–5 tổng 9, B 1 × 5, `setTotal` 2–3 → luôn 4 + 5 và 5; bỏ cặp 4 + 5 → INVALID chỉ vào `SET_TOTAL`. (đỏ trước)
- AC-3: TSA AC 22: 14 với 3 chùm 4–5 có chùm 5, 5, 4 → VALID; ba chùm 5 → INVALID tại nhóm. 2 chùm 5–7 tổng 12 (TSA AC 20) → VALID đúng 2 chùm.
- AC-4: TSA AC 84: hai ô cùng nút cần hai câu; tranh câu X/Y đạt ở mọi hoán vị dòng; câu khác khối lớp không tính; câu con không khai lớp hay độ khó thì không tính dù ngữ liệu khớp; ô 0 không ràng buộc; thiếu thì nêu đúng ô. (đỏ trước)
- AC-5: chỉ tiêu dạng (B1; spike P-1 đến P-4 thành ca chính thức, B9 K16, G6): (a) "Một lựa chọn: Đúng 10" + "Trả lời ngắn {INTEGER, DECIMAL, FRACTION}: Ít nhất 1" trên 13: 10 + 2 câu số + 1 Đúng/Sai đạt; 11 Một lựa chọn + 2 câu số không đạt, kể cả câu thứ 11 là câu con; nguồn không có câu số, hoặc chỉ có câu Trả lời ngắn `TEXT`, không đạt; (b) chỉ "Ít nhất 1" (mẫu Khoa học): chùm có 1 câu con `DECIMAL` và 1 câu con Trả lời ngắn không định dạng đạt; chùm có 2 câu con không định dạng không đạt; (c) đã quy đổi "Đúng 5", "Đúng 4", "Ít nhất 2" trên 13 đạt; chỉ 3 câu số cho phần tự do 4 và không có dạng khác thì không đạt; (d) hai mục `EXACT` `SHORT_ANSWER` {INTEGER} 5 và {DECIMAL} 5 trên 10 (P10-9): nguồn 6 INTEGER + 6 DECIMAL (hoặc ≥ 10 mỗi loại) đạt và witness đọc ra đúng 5 INTEGER, 5 DECIMAL; nguồn **≥ 10** câu INTEGER khác ID, cùng lớp, cùng độ khó, thỏa mọi điều kiện khác, không có DECIMAL: không đạt (đủ tổng nguồn nên ca này chỉ đỏ vì thiếu câu DECIMAL, không vì thiếu số câu); đối chứng dữ liệu trên **đúng 10** câu ID cố định: 10 INTEGER cho `INVALID`, chỉ đổi định dạng của 5 ID trong đó sang DECIMAL (dạng, lớp, độ khó, điều kiện giữ nguyên) cho `VALID` và witness 5 INTEGER, 5 DECIMAL. Độ nhạy của matcher (bản 13, P11-2): chạy cục bộ một lần với matcher bỏ định dạng thì **ca dương** 6 + 6 (và vế `VALID` của đối chứng 10 ID) thành đỏ: hai hàng cùng `SHORT_ANSWER` nên mỗi câu khớp cả hai hàng, vector đóng góp `(1, 1)` (`Prep.java:650`–`:657`), sau 5 câu cả hai số dư về 0 mà còn 5 vị trí (`PathSearch.java:776`, `:789`); log vào gói bằng chứng, không commit. Không đòi biến thể bỏ định dạng trả `VALID` và không sửa bộ giải để có kết quả đó; constructor **ném** (`assertThrows`, không chỉ in log) với hai tập giao nhau, kể cả cặp một `EXACT` một `AT_LEAST` cùng dạng tập giao; (e) "Ít nhất 0" không tạo yêu cầu, không cấm dạng đó; (f) `AnswerQuotas` hai tham số dựng ra cùng yêu cầu, cùng khóa `ans:<mã>` như hôm nay; (g) nghĩa REST (B1, P10-1; `ĐT:264`): Hóa 13, `COUNT` [`SHORT_ANSWER{INTEGER}` Đúng 1, `SHORT_ANSWER{DECIMAL}` Ít nhất 1], nguồn đúng 1 INTEGER, 1 DECIMAL và 11 Trả lời ngắn `TEXT` (không dạng nào khác): không đạt (`TEXT` không khớp mục "Đúng" mà dạng Trả lời ngắn có mục "Đúng", và không khớp mục "Ít nhất"); thay 11 `TEXT` bằng 11 Đúng/Sai: đạt; 1 INTEGER + 12 DECIMAL: đạt (DECIMAL khớp mục "Ít nhất" nên vào REST); cùng cặp với câu DECIMAL duy nhất là **câu con** của một chùm (chùm 1 DECIMAL + 2 Đúng/Sai, cùng 1 INTEGER và 9 Đúng/Sai câu đơn): đạt; đổi câu con DECIMAL đó thành `TEXT`: không đạt. (đỏ trước)
- AC-6: hiệu năng: đề tổng hợp 100 câu (40 dòng vị trí, 2 chùm × 10, ba môn 3 chùm kèm bảng chuyên đề Bắt buộc; ≥ 5 ứng viên mỗi vị trí, ≥ 6 chùm mỗi môn và một bộ 200 ứng viên mỗi dòng) giải trong < 5 giây ở 20 hạt giống; ca vô nghiệm kết luận hoặc hết hạn đúng hạn.
- AC-7: cùng đầu vào và hạt giống, đề của 9 kỳ không đổi; mọi kiểm thử bộ giải cũ xanh không sửa. (xanh trước)

**Ảnh hưởng ngoài task:**

- Bộ giải của mọi kỳ (`PaperSolver`, gọi từ `DefaultExamChecker`, `PreviewPathSolver`, `PaperGenerationService`) → toàn bộ `exam/domain/solver/*Test` và `PaperGeneration*IT` [owner: T4]
- Nhớ nguồn theo giá trị `GroupQuota` (`SubproblemKey`) → `LegacySharedPoolRegressionTest`, `MergedSectionRegressionTest` [owner: T4]
- Cắt 17 → 16 (`TrimPolicy`) → `TrimPolicyTest`, `MapidTrimSolverTest` [owner: T4]

**Kiểm thử:**

- AC-1: `TsaSolverOracleTest` (mới), đơn vị, `BE-UT TsaSolverOracleTest,PaperSolverOracleTest`
- AC-2: `RangedSetTest` ca liên dòng, `BE-UT RangedSetTest`
- AC-3: `RangedSetTest` ca một dòng, `BE-UT RangedSetTest`
- AC-4: `TopicMatrixTest` (mới), `BE-UT TopicMatrixTest`
- AC-5: `AnswerAtLeastTest` (mới; bảy nhóm ca (a)–(g); ca (d) đọc phân bố của witness ở ca dương 6 + 6 và vế `VALID` của đối chứng 10 ID; biên nhận độ nhạy là ca dương đỏ khi bỏ định dạng, P11-2), `BE-UT AnswerAtLeastTest`
- AC-6: `TsaSolverPerfTest` (mới), gắn `@Tag("perf")`, `PERF-UT TsaSolverPerfTest` trên cloud runner, ghi số đo từng hạt
- AC-7: `SolverSeedStabilityTest` (T0, không sửa), `BE-UT SolverSeedStabilityTest,PaperSolverSpecCasesTest,FlexibleSetTest,FlowVsSearchAgreementTest` và `PERF-UT FlexibleSetPerfTest,MapidCapPerfTest,PaperSolverPerfTest`
- Hồi quy: `BE-UT 'vn.unicom.thi360.exam.domain.solver.*Test'` và `BE-IT PaperGenerationIT,PaperGenerationHsaIT,PaperGenerationVactIT`
- Rủi ro: đỏ trước ở AC-1, AC-2, AC-4; hết hạn giữa chừng (`SteppingClock`) không trả INVALID; ràng buộc trống, biên 1 và 20 chùm
- Dữ liệu: sinh trong bộ nhớ, hạt giống cố định
- Không kiểm: CSDL (T7, T18)

**Thiết kế:** `docs/specs/2026-11-17-pbi04-dot-2b.md` mục bộ giải; R-5.

## T5 · Chuyển mọi nơi đọc số câu sang hàm đếm chung

**Đặc tả:** R-3 ("Số câu của dòng theo tỷ lệ", "Hàm đếm chung"), AC-30 (trần dòng), AC-101; phép quy tỷ lệ thập phân và danh sách trộn ở đường kiểm, xem trước, công bố của AC-97, AC-103, luật danh sách chỉ tiêu dạng có "Ít nhất" ở kiểm của AC-83, AC-103 và số đạt theo tập định dạng (AC-83 (b)); dữ liệu thẻ của AC-41, AC-89; D-26, D-28; P-15.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Chỉ tiêu thụ `BlockCounts.resolve` cho số câu thực lấy; `positionRange` chỉ thêm nhánh dòng tỷ lệ. Ngoại lệ duy nhất: số cấu hình của nhóm lược trong SPI công bố đọc bằng `BlockCounts.configured` (P-17), loại (b) ở B5.

**Sản phẩm:**

- Mọi nơi ở B5 (phần T5) đọc qua `ResolvedCounts`; ma trận và chỉ tiêu phần trăm một chữ số thập phân ở mọi phép quy tỷ lệ phần T5 của B5 (`ExamCheckQuantities`, `ExamCheckDistribution`, `ExamPreviewService`, `PreviewCompliance`, `ExamVersionSnapshot.quota`), chỉ ở các lời gọi phân số câu nguyên có hôm nay, nhánh theo điểm không đổi (B5 (i), P8-4); helper gói `PercentQuotaCounts` dùng chung cho `ExamPreviewService` và `PreviewCompliance`; cổng `MATRIX_NON_INTEGER` của `ExamCheckRules` theo cờ kỳ (B5 (ii)).
- Bảng chọn đường (B1) ở mọi chỗ của T5, mỗi chỗ gọi `AnswerQuotaRoute.of`: `needsNewResolution` quyết lỗi tổng ở tiền kiểm `unrepresentable` của `ExamCheckRules` (B5 (iii), P10-6) và số yêu cầu ở `ExamCheckQuantities`, `PercentQuotaCounts` (cho `ExamPreviewService`, `PreviewCompliance`), `ExamVersionSnapshot`; `hasTerms` quyết phép trùng theo giao tập của K3 (không thì `Set.add` hôm nay, B5 (iii), P11-1) và số đạt bằng `AnswerTerm.matches` ở `ExamCheckDistribution`, `ExamCheckPathPresenter`, `ExamPreviewService`, `PreviewCompliance` (B5 (iv)) và trường tùy chọn `key`, `operator`, `answerFormats` của `ExamCheckApiModels.AnswerQuota`, `ExamPreviewController.SubjectQuotaRow`, `Compliance.operator` (B2) theo đúng ví dụ JSON của B1; `OPENAPI`; `AnswerTermCasesTest` đọc phần `matches` của `answer-quotas.json`. Danh sách ở hàng (sai, sai) của bảng, gồm mọi dữ liệu 9 kỳ, đi đường cũ ở mọi chỗ; danh sách (sai, đúng) quy số bằng `resolve` nhưng không ghi khóa mới, đếm theo dạng như hôm nay.
- `BlockCountReadersTest` quét nguồn theo quy tắc cú pháp của B5 (getter theo kiểu receiver, literal khóa chuỗi trừ đối số ghi), danh sách cho phép `(tệp, hàm, loại, chủ, until?)`; chỗ đọc của T7 (luôn chưa vào nhánh khi T5 merge, cạnh mềm C1) ghi `until: T7`, của `ExamStructureValidator` là mục (b) theo tên hàm, chủ T1 → T6.
- `PublishedExamReader` theo P-17: giải mã document một lần, bốn vị trí kể cả `options[*].blocks`; `BlockSummary` không đổi hình dạng; nhóm không lược mang `ResolvedCounts.of`, nhóm lược mang số cấu hình và `omitted = true`.
- `ExamVersionSnapshot` (`resolvedQuotas`: môn có dòng tỷ lệ qua `resolve`, môn khác qua `legacyCounts` giữ công thức hôm nay; `quota` qua `Percentages`), bốn hàm đếm của `ExamTemplateService` theo B5.
- Thẻ bài: `ProductCard.maxPoints`, `ProductCard.parts` (P-15) do `StorefrontProjector` ghi từ phiên bản công bố, tùy chọn, không ghi khóa khi trống; `OPENAPI`. Điều kiện ghi là cờ chỉ đọc `cardDetails` ở `PublishedExamPort`, exam tính từ hồ sơ kỳ có `structureRules` lúc project; `StorefrontProjector` không đọc repository hay bảng của exam và không so mã kỳ. Giữ constructor cũ của `ProductCard`; chỉ bỏ riêng hai khóa mới khi null.

**Phạm vi sửa:** các tệp B5 phần T5, `ExamCheckQuantities.java`, `exam/api/{ExamCheckApiModels,ExamPreviewController}.java` (chỉ trường tùy chọn của B2), `exam/spi/PublishedExamPort.java`, `exam/application/PublishedExamReader.java` (cấp cờ), `commerce/storefront/api/ProductCard.java`, `commerce/storefront/application/StorefrontProjector.java`, `packages/api-client/**`, kiểm thử tương ứng. `contracts/mobile/openapi-mobile.json` chỉ sửa khi endpoint danh sách thẻ đã có trong bộ xuất mobile trên nhánh.

**Ngoài phạm vi:** `SolverInputBuilder`, `MapidRuleCompiler` (T7; T5 chỉ ghi mục `until: T7`, T7 vào sau T5 theo cạnh mềm); luật lưu mới, `ExamStructureValidator` (T6; T5 chỉ ghi mục (b)); mã web (T9).

**Nghiệm thu:**

- AC-1: hai dòng 50 % / 50 % mục tiêu 9: mẫu số ma trận dòng, R-16 và ngân sách MAPID dùng 5 và 4; không `SECTION_TOTAL_MISMATCH`; `positionRange` 1–5 và 6–9; đổi thứ tự thì dải đổi theo (TSA AC 101). (đỏ trước)
- AC-2: quy tắc "đúng 5" ở dòng trần 4 là `MAPID_RULE_CONFLICT`; đưa dòng lên đầu thì hết (TSA AC 30, 101). (đỏ trước)
- AC-3: tỷ lệ một chữ số thập phân ở mọi phép quy phần T5 trên đường kiểm và xem trước (B5): ma trận môn mục tiêu 40, độ khó 10 / 42,5 / 35 / 12,5 % cho 4 / 17 / 14 / 5; mục tiêu 30 cho 3 / 13 / 10 / 4 (TSA AC 97; làm tròn từng mục cho 3 / 13 / 11 / 4, tổng 31, nên ca này phân biệt phần dư lớn nhất với làm tròn từng mục), ở `ExamCheckQuantities.rows`, `ExamCheckDistribution.resolve`, helper `PercentQuotaCounts` (phép của `ExamPreviewService` và `PreviewCompliance`, cả hai gọi nó). Luật kiểm (`ExamCheckRules` gọi trực tiếp) không báo `MATRIX_NON_INTEGER` cho ma trận đó ở bài TSA; vẫn báo với cùng ma trận ở bài BCA, và với 37,55 % ở bài TSA. R-16 không tắt với tỷ lệ lẻ (B9 K12): ma trận môn đó mục tiêu 40, dòng đã chia Thông hiểu 18: `SectionRowDifficulty.find` báo mức Thông hiểu (trần 17); trên SHA gốc không báo vì `rows` trả `null`. Đối chứng theo điểm (P8-4), bài kỳ cũ không có `structure_rules`: bảng Chỉ đối chiếu `POINTS` lớp 50 / 50 % trên đề 3 điểm cho 1,5 / 1,5 ở `ExamCheckDistribution.resolve` và ở `PreviewCompliance` (không phải 2 / 1), giá trị trước và sau sửa bằng nhau. Tỷ lệ nguyên của kỳ khác cho cùng kết quả như trước (TSA AC 99). Kiểm toàn bài qua `DefaultExamChecker` dựng đầu vào bộ sinh (`DefaultExamChecker.java:215`, phép quy của T7) nên không thuộc tiêu chí này; kiểm, công bố và sinh đề với ma trận thập phân ở T18 tiêu chí 7. (đỏ trước cho vế thập phân; xanh trước cho vế kỳ khác)
- AC-4: kỳ cũ: dòng phần còn lại giữ `positionRange` rỗng, B 1–4; đối chứng chùm và dòng bỏ qua tổng 6 (TSA AC 101). Presenter vẫn đếm **theo từng phần**; dải toàn bài của TSA AC 89 không thuộc presenter mà kiểm ở T17, T18. (xanh trước)
- AC-5: không còn chỗ đọc thẳng ngoài danh sách cho phép; danh sách cho phép ghi tên từng hàm, không ghi cả tệp; các hàm Ngữ văn của P-16 có tên trong đó và không đổi. Tập (p) đóng đúng như B5: `BlockCounts.configured`, `isRemainder`, `resolve` và `ExamVersionSnapshot.legacyCounts` xanh; canary bản sao của phép đọc trong consumer kèm mục (p) tự khai là đỏ. Ở SHA đầu PR của T5 (head đã cập nhật theo nhánh đích ngay trước merge): xanh, mục `until` chỉ có `until: T7` cho chỗ đọc loại (a) thật trong tệp của T7 (T7 luôn vào sau T5); ở cổng wave 2: không còn mục `until` (B5).
- AC-6: thẻ của bài TSA trả từ API danh sách thật (TSA AC 41, 89), chiếu bằng đường chiếu thật của commerce từ hàng phiên bản công bố. Hàng phiên bản ghi bằng `jdbc` như `PublishedExamPortIT.version` (`PublishedExamPortIT.java:29`), dựng như writer: `parts` lấy từ cột `exam.exam_structure.parts` đọc bằng `jdbc` sau `PUT` thật của bài TSA dựng qua `TsaStructureFixtures` (document **đã lưu**, như `ExamPublishService.java:108`; không phải phản hồi API, vốn thêm `positionRange` và metadata ở `ExamService.java:389`, `:409`); thêm `paths` vào **từng phần** như `ExamVersionSnapshot.parts` (`ExamVersionSnapshot.java:79`, `:88`, `:126`; `PublishedExamReader.java:193` đọc `paths` của phần), được gọi chính `snapshot.parts` với proof dựng trong kiểm thử thay vì ghép tay; `published_path_ids`, `serving_path_ids` khớp đúng các `pathId` đó; `config` của đúng bài (`kindItemId`, `timing`, `listing` theo `configSql` ở `ExamPublishService.java:158`; `kindCode` theo `:154`). Số kỳ vọng không chép vào cả nguồn lẫn assert; SQL ở đây là phép thử consumer, không phải oracle của writer (writer thật: T18 tiêu chí 4, QA1 tiêu chí 2). Lý do: công bố thật đòi kiểm toàn bài VALID ở mọi đường (`ExamPublishService.java:101`–`:104`), mà bộ giải với dòng tỷ lệ, chùm trong khoảng, dòng vị trí chỉ đúng sau T7 và mẫu TSA chỉ có sau T8; T5 không phụ thuộc hai task đó. Công bố thật đầu cuối của cùng số ở T18 tiêu chí 4 và QA1 tiêu chí 2. Số kỳ vọng: `SUBJECT_HOA` 13 câu, 20 phút, `maxPoints` 13; FULL đã sửa 99 câu, 145 phút, `maxPoints` 99 và phần Toán 39 câu, 55 phút. Phiên bản 2 (công bố lại) thì thẻ đổi theo; thẻ đã lưu từ trước (không có khóa mới) vẫn đọc được; thẻ của 9 kỳ giống từng byte. Hai hồ sơ cùng hình dạng số, một có `structureRules` một không: chỉ hồ sơ có mới ra khóa mới, đọc lại ở API sau tính giá và sau công bố lại. Thẻ JSON cũ thật (EXAM, BUNDLE) đọc lại không đổi. Cùng một bài đổi cờ hồ sơ: thẻ giữ hình dạng cũ tới lần chiếu lại, rebuild thì đổi. Bàn giao cho T16 phản hồi danh sách thật của ba phạm vi: FULL đã sửa, `TSA_PART_READING`, `TSA_SUBJECT_HOA`. (đỏ trước)
- AC-7: đường chiếu thẻ của commerce lấy cờ và số liệu chỉ qua `exam.spi` (`RULES.md` "Ranh giới module").
- AC-8: SPI công bố (P-17), hai trạng thái tách rời, mỗi trạng thái lưu được trên đúng kỳ của nó (nhóm lược phải là `ESSAY`, `ExamStructureValidator.java:326`, mà TSA cấm `ESSAY`, nên không có bài TSA nào vừa có dòng tỷ lệ vừa có nhóm lược). (a) TSA, phiên bản dựng như tiêu chí 6: bài `SUBJECT` Toán, mục tiêu 9, dòng A `SINGLE_CHOICE` 50 %, dòng B `SHORT_ANSWER` 50 %: `blocks()` theo thứ tự `(SINGLE_CHOICE, 5, …, false)`, `(SHORT_ANSWER, 4, …, false)`; phiên bản 2 đảo thứ tự hai dòng: `(SHORT_ANSWER, 5, …)`, `(SINGLE_CHOICE, 4, …)`; API chi tiết thẻ (`StorefrontPublicController.java:83`) trả số theo dạng 5 và 4 rồi 4 và 5, không chỉ tổng 9 (tổng thẻ lấy từ `ServingPath::questionCount`, `StorefrontProjector.java:98`, không phải phép thử của SPI). (b) kỳ cũ, phiên bản viết tay như `PublishedExamPortIT`: môn có `SINGLE_CHOICE` 7 hiện và `ESSAY` lược ghi 2: SPI có `(SINGLE_CHOICE, 7, …, false)` và `(ESSAY, 2, …, true)`; API chi tiết thẻ có `SINGLE_CHOICE` 7 và không có dạng `ESSAY` (số cấu hình không thành số theo dạng, `StorefrontProjector.java:325`). Cùng (b), một option có nhóm nằm trực tiếp (`options[*].blocks`, không qua `sections`): tuple giữ `optionId`, `sectionId = null`, và nhóm vào thống kê riêng của option ở API chi tiết (`StorefrontProjector.java:477`). T5 không khẳng định nhóm lược "không vào đề": điều đó thuộc `SolverInputBuilder:373` (T7) và bộ đối chứng T0. (đỏ trước cho (a); xanh trước cho (b), giữ biên nhận trước và sau)
- AC-9: `config.resolvedQuotas` của phiên bản công bố (P7-2, P7-5), assert **giá trị từng ô** ở `resolvedQuotas.<sectionId>.<mục tiêu>`, không chỉ tổng. (a) Toán mục tiêu 9, dòng A, B `SINGLE_CHOICE` 50 % / 50 %, mỗi dòng có ma trận độ khó `PERCENT`: một ô 100 % cho A 5, B 4; ma trận dòng 33,3 / 66,7 % cho A 2 / 3, B 1 / 3; đảo thứ tự hai dòng: A 4 (1 / 3), B 5 (2 / 3). (b) ma trận môn mục tiêu 40, độ khó 10 / 42,5 / 35 / 12,5 %: 4 / 17 / 14 / 5; mục tiêu 30: 3 / 13 / 10 / 4 (TSA AC 97). (c) chỉ tiêu dạng Hóa 13 câu (TSA AC 103): "Một lựa chọn: Đúng 50 %", "Điền định lượng: Ít nhất 10 %" cho 7 và 2; "Một lựa chọn: Đúng 35 %", "Đúng/Sai: Đúng 35 %", "Điền định lượng: Ít nhất 10 %" cho 5, 4, 2; đổi thứ tự hai mục "Đúng" cho 4, 5, 2; toán tử của từng mục giữ trong JSON. (d) đối chứng kỳ cũ có nhóm lược (P7-5): môn mục tiêu 9, nhóm `ESSAY` lược ghi `questionCount` 2 có ma trận `COUNT`, nhóm `SINGLE_CHOICE` lấy phần còn lại có ma trận độ khó `PERCENT` một ô 100 %, và một option có nhóm trực tiếp: ô của nhóm phần còn lại là **7** (9 − 2, công thức hôm nay cộng số cấu hình của nhóm lược vào `fixed`, `ExamVersionSnapshot.java:263`–`:266`), không phải 9 của `resolve`; toàn bộ `resolvedQuotas` của ca này bằng chuỗi golden chụp một lần từ mã ở SHA gốc của lane trước khi sửa `ExamVersionSnapshot`, không chụp lại sau khi đổi thuật toán. Phạm vi của "giữ từng byte" (P8-7), tách hai phép theo `ExamVersionSnapshot.java:260`–`:262` (chỉ tiêu dạng và ma trận môn ghi **trước** phép đếm nhóm): (1) **phép đếm nhóm** giữ đúng công thức hôm nay ở mọi môn không có `questionPercent`, kể cả môn TSA: `fixed` gồm số cấu hình của nhóm lược; nhóm có `questionCount` nguyên lấy số đó, kể cả chùm; thiếu thì lấy tích `setCount × setSize`; thiếu cả hai thì `total − fixed`; tổng nhóm trực tiếp của option (`:235`–`:245`); nên mẫu số của mọi ma trận nhóm ở các môn đó không đổi; (2) **toàn bộ `resolvedQuotas`** (khóa, thứ tự khóa, mọi giá trị) giữ từng byte với dữ liệu hợp lệ của 9 kỳ (không có `structure_rules`): danh sách `COUNT` chép nguyên, `PERCENT` nguyên quy như `LargestRemainderApportioner`. Lời hứa (2) **không** áp cho danh sách TSA có tỷ lệ lẻ hay có `AT_LEAST`: (b), (c) đổi chúng theo thiết kế, ví dụ Hóa TSA AC 103 không có dòng `questionPercent` mà chỉ tiêu dạng đổi từ 7 / 1 (bản gốc) thành 7 / 2. Độ nhạy: chạy cục bộ một lần với môn kỳ cũ chuyển sang `resolve` thì ca (d) đỏ (7 → 9); log vào gói bằng chứng, không commit. (đỏ trước cho (a), (b), (c); xanh trước cho (d) và các ca cũ của `ExamVersionSnapshotTest`)
- AC-10: luật danh sách chỉ tiêu dạng ở đường kiểm (B5 (iii), B9 K3, K4, K6, K10; TSA AC 83, 103; P8-2), `ExamCheckRules` gọi trực tiếp trên bài TSA, môn Hóa mục tiêu 13; mọi lỗi tổng của danh sách có `needsNewResolution` phải nằm trong kết quả của `unrepresentable()` (tiền kiểm) và **không** lặp ở `section` (P10-6). Không báo lỗi nào ở danh sách: "Một lựa chọn: Đúng 50 %" + "Trả lời ngắn {INTEGER, DECIMAL, FRACTION}: Ít nhất 10 %" (tổng 60 %); "Một lựa chọn: Đúng 35 %" + "Đúng/Sai: Đúng 35 %" + "Trả lời ngắn: Ít nhất 10 %" (80 %) và đảo thứ tự hai mục "Đúng"; `COUNT` "Trả lời ngắn: Ít nhất 1" một mình (mẫu Khoa học, `ĐT:255`); `COUNT` "Một lựa chọn: Đúng 10" + "Trả lời ngắn: Ít nhất 1"; hai mục `SHORT_ANSWER` "Ít nhất" có tập định dạng rời nhau {INTEGER} và {DECIMAL}. Báo đúng mã tại danh sách: hai mục `SHORT_ANSWER` tập {INTEGER, DECIMAL} và {DECIMAL} là `ANSWER_QUOTA_DUPLICATE`; danh sách toàn "Đúng" 50 % + 49 % là `PERCENT_TOTAL_INVALID` (như hôm nay); `COUNT` toàn "Đúng" 12 trên 13 là `ANSWER_QUOTA_TOTAL_MISMATCH` (như hôm nay); "Đúng 50 %" + "Ít nhất 50 %" (7 + 7 = 14 > 13) và "Đúng 90 %" + "Ít nhất 15 %" (12 + 2 = 14 > 13) là `ANSWER_QUOTA_TOTAL_MISMATCH` với `required` 13, `available` 14; "Đúng 105 %" + "Ít nhất 10 %" là `PERCENT_TOTAL_INVALID`. `ExamCheckPathPresenter` của ca 60 % cho mục 7 và 2, đúng ví dụ JSON của B1 (P10-7): cả hai hàng có `key` (`SINGLE_CHOICE`, `SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}`), chỉ hàng thứ hai có `operator = AT_LEAST` và `answerFormats`; ca 80 % cho 5, 4, 2. Bài BCA hai mục cùng `SINGLE_CHOICE` vẫn là `ANSWER_QUOTA_DUPLICATE` (qua `Set.add` của đường cũ, không qua phép trùng theo tập: B5 (iii), T5 tiêu chí 11 (a)), kết quả kiểm của dữ liệu 9 kỳ không đổi. Số đạt theo vị từ (P9-2; B9 K11, X1, X2), gọi trực tiếp với nghiệm hoặc đề dựng tay (không qua bộ giải): Hóa 13 câu, mục "Trả lời ngắn {INTEGER, DECIMAL, FRACTION}: Ít nhất 1", đề có 1 câu con `DECIMAL` và 1 câu con Trả lời ngắn không định dạng: presenter, `ExamPreviewService.subject` và `PreviewCompliance` đều cho số đạt 1 (bản gốc cho 2), hàng có `key = SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}`, `operator = AT_LEAST`; hai mục `EXACT` {INTEGER} 5 và {DECIMAL} 5 trên 10 (fixture môn không có luật bắt buộc mục `AT_LEAST`): không `ANSWER_QUOTA_DUPLICATE`, hai hàng hai khóa, số đạt riêng (đề 5 INTEGER + 5 DECIMAL cho 5 và 5; đề 6 + 4 cho 6 và 4); mọi `AnswerTermCasesTest` đúng. (đỏ trước cho mọi ca nhận, ca trùng theo tập và ca số đạt; xanh trước cho ca toàn "Đúng" và ca BCA)
- AC-11: phân đường (B1 "Bảng chọn đường", P10-2), qua bộ chọn đường thật, không qua phép so số. (a) Danh sách cũ chỉ `{answerType, value}`: bài BCA `PERCENT` 50 / 50 trên 10 và `COUNT` 7 + 3, cùng một danh sách BCA hai mục `SINGLE_CHOICE` (K3 phải ra `ANSWER_QUOTA_DUPLICATE` qua `Set.add`), chạy `unrepresentable` và `section` của `ExamCheckRules`, `ExamCheckQuantities.rows`, presenter, `ExamPreviewService.subject`, `PreviewCompliance.evaluate`, `ExamVersionSnapshot.quota` trong `Mockito.mockStatic(AnswerQuotaPlan.class)` và `Mockito.mockStatic(AnswerTerm.class)` có câu trả lời mặc định ném `AssertionError`: mọi lời gọi xanh, không lời gọi nào tới hai lớp đó, kết quả bằng chuỗi golden chụp ở SHA gốc của lane. (b) Toán TSA mục tiêu 40, danh sách `PERCENT` toàn "Đúng" 50 / 27,5 / 17,5 / 5 không tập (hàng (sai, đúng)): `AnswerQuotaPlan.resolve` được gọi (verify trên mock gọi phương thức thật) ở kiểm (`ExamCheckQuantities` cho 20 / 11 / 7 / 2, không `MATRIX_NON_INTEGER`), xem trước (`PercentQuotaCounts`, hàng `SubjectQuotaRow` và `Compliance` cần 20 / 11 / 7 / 2), snapshot (`resolvedQuotas` 20 / 11 / 7 / 2); `AnswerTerm.matches` không được gọi; không hàng nào có `key`, `operator`, `answerFormats`; `criterion` là `ANSWER_TYPE:<dạng>`. Hai vế lưu và sinh của cùng danh sách ở T1 tiêu chí 10 (lưu được, ghi thêm vào `TsaPercentSaveIT`) và T7 tiêu chí 13 (iv); vế web ở T9 tiêu chí 6. (đỏ trước cho (b); xanh trước cho (a))

**Ảnh hưởng ngoài task:**

- Kết quả kiểm của mọi bài kỳ cũ (`ExamCheckRules`, `ExamCheckUnitEngine`) → `ExamCheckRealTemplatesIT`, `ExamCheckCompletionIT`, `ExamCheckUnitReuseIT` [owner: T5]
- Thang và số câu Ngữ văn FTM R-17, R2-21 (`LiteratureScale`, không chuyển, P-16; `ExamOverview` gọi nó) → `LiteratureScaleTest`, `ExamLiteratureRowsIT`, `E2E exam-subject-row-form.spec.ts` không sửa [owner: T5]
- Số câu ở danh sách bài, phiên bản, thẻ bán (`PublishedExamReader`, `ExamOverview`) → `PublishedExamPortIT`, `ExamOverviewIT`, `ExamPublishedTotalsIT` [owner: T5]
- Thẻ bài ở cổng học viên và bộ đề (`StorefrontProjector`, `BundleStorefrontProjector` dựng `ProductCard`) → `StorefrontQueryServiceTest`, `BE-IT TsaProductCardIT` ca bộ đề [owner: T5]
- Thẻ bài trên web → `WS product-card` [owner: T16]
- App đọc thẻ → bộ xuất mobile của `develop` @ `0a118dd2` **không** có endpoint thẻ (`MobileOpenApiExportIT.java:196-208`), nên không dùng làm bằng chứng; kiểm ở A1 tiêu chí 4 sau `G-2820` [owner: A1]
- Bộ sinh đọc cùng số của dòng (`SolverInputBuilder`) → T7 tiêu chí 13 (i), (ii): `SolverInputBuilderTest` ca `percentRowsFeedResolvedCounts`, `TsaPercentRowGenerationIT` [owner: T7]
- Phép quy tỷ lệ thập phân trên đường sinh (`SolverInputBuilder.integer`, B5) → T7 tiêu chí 13 (iii), T18 tiêu chí 7 [owner: T7]
- Chỗ đọc của T7 trong phạm vi quét (`SolverInputBuilder`, `MapidRuleCompiler`; T7 vào sau T5 theo cạnh mềm) → mục `until: T7` của `BlockCountReadersTest`, T7 đổi phép đọc và xóa mục; `BE-UT BlockCountReadersTest` [owner: T7]
- Tóm tắt mẫu ở bước 1 và chỉ tiêu theo nhóm của phiên bản công bố (`ExamTemplateService`, `ExamVersionSnapshot`) → `ExamTemplateIT`, `ExamPublishedTotalsIT`, `StructureByteStabilityIT`, `CheckResultStabilityIT` xanh; `resolvedQuotas` của kỳ cũ giữ từng byte → `ExamVersionSnapshotTest` ca (d) của tiêu chí 9, `ExamPublishIdempotencyIT` không sửa [owner: T5]

**Kiểm thử:**

- AC-1: `PercentRowsIT` (mới; `PUT` thật, `GET` cấu trúc cho `positionRange`, luật kiểm qua `ExamCheckRules` gọi trực tiếp trên tài liệu đã lưu, **không** qua `DefaultExamChecker`), `SectionRowDifficultyTest`, `ExamStructurePresentationTest`; `BE-IT PercentRowsIT`, `BE-UT SectionRowDifficultyTest,ExamStructurePresentationTest`
- AC-2: `MapidRuleConflictTest` (lớp cũ không sửa) và `PercentRowMapidTest` (mới), `BE-UT MapidRuleConflictTest,PercentRowMapidTest`
- AC-3: `ExamCheckDistributionTests` (không sửa), `PercentConversionTest` (mới, đơn vị, gói `exam.application`; ba chỗ gọi: `ExamCheckQuantities.rows`, `ExamCheckDistribution.resolve`, helper `PercentQuotaCounts`, mục tiêu 40 và 30; cổng `MATRIX_NON_INTEGER` với bài TSA và BCA; đối chứng `POINTS` 50 / 50 % trên 3 điểm; không đổi khả kiến của lớp hay record riêng nào) và `SectionRowDifficultyTest` (ca R-16 với tỷ lệ lẻ), `BE-UT ExamCheckDistributionTests,PercentConversionTest,SectionRowDifficultyTest`
- AC-4: `ExamStructurePresentationTest` ca kỳ cũ, `BE-UT ExamStructurePresentationTest` và `BE-IT StructureByteStabilityIT,CheckResultStabilityIT`
- AC-5: `BlockCountReadersTest` (mới), `BE-UT BlockCountReadersTest`
- AC-6: `TsaProductCardIT` (mới; `PUT` thật, hàng phiên bản ghi bằng `jdbc`, đường chiếu thật của commerce, gọi API danh sách; ca hai hồ sơ, thẻ cũ, bộ đề), `BE-IT TsaProductCardIT,OpenApiExportIT`: schema `ProductCard` trong bản full có `maxPoints`, `parts`, không bắt buộc
- AC-7: `StorefrontModuleBoundaryTest` (mới; mã sản phẩm `commerce/**` chỉ dùng `exam.spi`, không import nội bộ exam, không SQL vào schema `exam`; có mẫu vi phạm chứng minh bộ kiểm bắt được), `BE-UT StorefrontModuleBoundaryTest`
- AC-8: `PublishedExamPortIT` (không sửa) và `PublishedPercentBlocksIT` (mới; ca (a) TSA từ `PUT` thật, ca (b) kỳ cũ viết tay có nhóm `ESSAY` lược và nhóm trực tiếp trên option; đọc qua `PublishedExamPort` và API chi tiết thẻ); `BE-IT PublishedExamPortIT,PublishedPercentBlocksIT`
- AC-9: `ExamVersionSnapshotTest` (đã có; ca cũ giữ assert; thêm ca (a)–(d)), `BE-UT ExamVersionSnapshotTest` và `BE-IT ExamPublishIdempotencyIT` (không sửa)
- AC-10: `MixedQuotaCheckRulesTest` (mới; `ExamCheckRules` gọi trực tiếp, ca nhận, ca từ chối, presenter, đối chứng BCA), `AnswerQuotaAchievedTest` (mới; ca số đạt ở presenter, `ExamPreviewService`, `PreviewCompliance`), `AnswerTermCasesTest` (mới, đọc JSON) và `ExamCheckerTests` (đã có, không sửa; có ca `ANSWER_QUOTA_DUPLICATE`, `PERCENT_TOTAL_INVALID` của dữ liệu 9 kỳ), `BE-UT MixedQuotaCheckRulesTest,AnswerQuotaAchievedTest,AnswerTermCasesTest,ExamCheckerTests`; hồi quy `BE-IT ExamAnswerQuotaQuestionSetIT,ExamCheckApiIT`
- AC-11: `AnswerQuotaRouteIsolationTest` (mới; `mockStatic` báo lỗi khi gọi cho (a), `mockStatic` gọi phương thức thật và verify cho (b); golden của (a) chụp ở SHA gốc của lane trước khi sửa), `BE-UT AnswerQuotaRouteIsolationTest`
- Hồi quy: `BE-IT ExamCheckRealTemplatesIT,ExamCheckCompletionIT,ExamCheckUnitReuseIT,ExamLiteratureRowsIT,PublishedExamPortIT,ExamOverviewIT,ExamPublishedTotalsIT` và `BE-UT LiteratureScaleTest`, `E2E exam-subject-row-form.spec.ts` (gồm ca ES-D-10)
- Rủi ro: đỏ trước ở AC-1, AC-2, AC-3 (vế thập phân), AC-6, AC-8 (a), AC-9 (a)–(c), AC-10 (ca nhận, ca trùng theo tập), AC-11 (b); tổng tỷ lệ 90 % và 110 % không ném lỗi ở đường đọc; JSON công bố cũ mà codec không đọc được thì dừng và báo (P-17). `PercentRowsIT` chỉ assert đầu ra do T5 sở hữu (luật kiểm, mẫu số, `positionRange`) và không gọi bộ kiểm đầy đủ: `DefaultExamChecker.java:215` dựng đầu vào bộ sinh, mà `SolverInputBuilder.group` (`:532`) còn đọc số thô tới khi T7 vào nên chết trước assert. Số câu bộ giải lấy cho từng dòng tỷ lệ là T7 tiêu chí 13, không assert ở T5
- Dữ liệu: cấu trúc dựng trong kiểm thử qua `TsaStructureFixtures`; hàng phiên bản ghi bằng `jdbc`
- Không kiểm: giao diện

**Thiết kế:** R-3; B5.

## T6 · Luật lưu và luật kiểm cấu trúc của TSA ở máy chủ

**Đặc tả:** R-3 đến R-9 phần từ chối khi lưu; AC-13, AC-15, AC-25, AC-28, AC-42, AC-46, AC-77, AC-79, AC-81, AC-83, AC-91, AC-92, AC-94, AC-99, AC-101, AC-103, AC-104, AC-106 (a, d), AC-107, AC-108, AC-109; D-8, D-14, D-19, D-19a, D-23, D-28; P-1, P-6.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `KindStructureRuleSet.check(ctx: ExamContext, kindRules, stored?, doc) → List<Violation { code, severity: SAVE | CHECK, target { sectionId, blockId?, rowId?, position?, field } }>`; `SAVE` chặn `PUT`, `CHECK` chỉ chặn kiểm và công bố.

**Sản phẩm:**

- `KindStructureRuleSet` (gói `exam/application/structure/`), gồm: loại câu cho phép ở mọi trường; điểm 1; khoảng chùm và phép chia số nguyên k; giới hạn Khoa học nhiều dòng (tồn tại kᵢ), khóa 14/13/13, mục câu số; chỉ tiêu trùng, chồng, tổng; phủ điều kiện vị trí theo từng chiều; hình thức dòng tỷ lệ, tổng 100 %, dòng 0 câu; danh sách chỉ tiêu dạng qua `AnswerQuotaPlan.resolve` (B1; cùng mã, ngưỡng với T5 tiêu chí 10, B5 (iii), B9 L8), mục câu số Khoa học quy đổi ≥ 1; quy tắc trỏ nhóm không còn; cổng R-16 với trần tính từ số quy đổi bằng `Percentages.apportion`, không qua `ExamCheckQuantities.rows` của bản gốc (B9 K12); trần nhóm 60; giới hạn 20 dòng chuyên đề; xung đột bảng chuyên đề với nguồn môn; thời lượng bài `SUBJECT` (CHECK).
- Thân của `KindSaveGate`, `KindCheckRules` (điểm gọi do T1 đặt); mã lỗi và thông điệp vi, en; `save-rules.json`, `r16-unit.json`.

**Phạm vi sửa:** `backend/.../exam/application/structure/**` (mới), `ExamStructureValidator.java`, `ExamErrorCodes.java`, `messages*.properties`, `contracts/exam-structure/cases/{save-rules,r16-unit}.json`, `TsaStructureFixtures.java` (chỉ hình dạng fixture, B2), mục (b) của tệp mình trong danh sách của `BlockCountReadersTest`, kiểm thử.

**Ngoài phạm vi:** thông điệp thiếu nguồn (T11), form (T13–T15), `SubjectFormLimits` của HSA, QDA, cổng R-16 ở kỳ khác.

**Nghiệm thu:**

- AC-1: mọi ca `save-rules.json` đúng ở máy chủ, revision không đổi khi từ chối, gồm: TSA AC 15 (60 và 61 dòng; HSA 31 nhóm vẫn bị từ chối), 25, 81, 83, 91, 94, 99, 101, 103, 104, 108, 109, quy tắc trỏ nhóm mất của 77, điểm khác 1 (thiếu và `null` được nhận, nghĩa là 1). Ca giá trị tỷ lệ của TSA AC 99 (37,55; −5; 101) do hàm của T1 từ chối trước `KindSaveGate` (B9 L4–L6), nên `save-rules.json` ghi mã `STRUCTURE_FIELD_INVALID` và trường của validator, không ghi mã của T6; 42,5 tới được luật của T6 và được nhận. Ca nhận của danh sách: Hóa 13 câu "Đúng 50 %" + "Ít nhất 10 %" (60 %), "Đúng 35 %" + "Đúng 35 %" + "Ít nhất 10 %" (80 %), `COUNT` "Đúng 10" + "Ít nhất 1"; ca từ chối: "Đúng 50 %" + "Ít nhất 50 %" (14 > 13), `COUNT` "Đúng 10" + "Ít nhất 4" (14 > 13), hai mục `SHORT_ANSWER` tập định dạng giao nhau. Giá trị 0 (P9-7; fixture Hóa có sẵn mục câu số hợp lệ "Trả lời ngắn {INTEGER, DECIMAL, FRACTION}: Ít nhất 1" để chỉ đổi mục được thử): `COUNT` "Đúng/Sai: Ít nhất 0" bị từ chối (`STRUCTURE_FIELD_INVALID` của validator T1, `ĐT:260`); `PERCENT` "Đúng/Sai: Ít nhất 0 %" cạnh mục câu số "Ít nhất 10 %" được nhận; đổi chính mục câu số thành "Ít nhất 0 %" bị từ chối (quy đổi 0 < 1, `ĐT:255`), "Ít nhất 0,1 %" (quy đổi 1) được nhận. Lỗi tổng trước quy đổi: "Một lựa chọn: Đúng 60 %", "Đúng/Sai: Đúng 45 %", "Trả lời ngắn {số}: Ít nhất 1 %" qua cả bộ ca web và `PUT` thật: `PERCENT_TOTAL_INVALID` tại danh sách, lỗi không mang số quy đổi, revision không đổi; ca một mục 105 % là lỗi giá trị của T1 (B9 L4), không thay cho ca này. (đỏ trước)
- AC-2: cổng R-16: TSA AC 79, 92, 107 đủ từng câu: bỏ trần dương bị từ chối; làm tăng mức vượt bị từ chối; sửa giảm dần được; chưa có trần thì không lỗi; phân đủ thì mức trống là trần 0; kỳ khác `PUT` như hôm nay. Với số lẻ (P9-9; R-16 đọc `byDifficulty`, `SectionRowDifficulty.java:54`–`:55`, `:87`–`:97`, không đọc lớp): ma trận **độ khó** mức môn 10 / 42,5 / 35 / 12,5 % trên 40 (Thông hiểu 17) và 25 / 10 / 52,5 / 12,5 % (Thông hiểu 4) với dòng đã chia Thông hiểu 5: ca đầu nhận, ca sau từ chối, revision không đổi; ca nhạy: Thông hiểu **17,5 %** trên 40 = 7 (ma trận 10 / 17,5 / 60 / 12,5 %), dòng đã chia 8: từ chối, revision không đổi; sửa dòng về 7 thì `PUT` lưu được. Tiêu chí này chỉ chứng minh đường `PUT` trên head của T6; vế kiểm và công bố thật của cùng ma trận lẻ cần T5 (K12) và T7 (G3, `integer` không còn ném) nên nằm ở T18 tiêu chí 7, không lấy từ IT chỉ kiểm lưu (P10-8). Mốc đỏ trước là SHA gốc của lane T6 (đã có L5 mới của T1, chưa có cổng R-16 của T6): ở đó ca nhạy lưu được vì R-16 tắt im lặng (`rows` trả `null`, B9 K12). Không dùng `0a118dd2` làm mốc đỏ: ở đó validator chặn 17,5 trước mọi cổng (`ExamStructureValidator.java:520`, spike E-B3), tức là đỏ vì lý do khác (P10-11). (đỏ trước)
- AC-3: hai lần `PUT` cùng `expectedRevision` (một hợp lệ, một vi phạm): đúng một kết quả, so với bản lưu **trong cùng giao dịch** nên không lọt qua cổng R-16 do đua.
- AC-4: lệch mục tiêu 47/40 (TSA AC 46) lưu nháp được, kiểm và công bố bị chặn; vi phạm giới hạn cứng không lưu được. TSA AC 13 (40 → 10, còn lớp 6/15/19 và độ khó 4/17/14/5): kiểm báo tại từng phân bố không khớp; sửa thành lớp 2/3/5, độ khó 1/4/4/1, ba dòng 6/3/1, nguồn "Hàm số" thì hết lỗi cấu trúc và không còn điều kiện vị trí của FULL.
- AC-5: bài `SUBJECT` trống thời lượng: công bố bị chặn, lỗi trỏ ô thời lượng; xem trước mở được (TSA AC 42). Cùng một cấu trúc ở phạm vi `PART` và `SUBJECT` cho hai kết luận đúng của từng phạm vi (số khóa 14/13/13 chỉ ở FULL, PART).
- AC-6: TSA AC 106 (a) không lỗi xung đột; (d) lỗi xung đột tại dòng dù ngân hàng có câu.
- AC-7: HSA, QDA giữ `SECTION_SET_COUNT_RANGE`, `SHORT_ANSWER_MIN`; TSA không bao giờ có hai mã đó (TSA AC 28); V-ACT chỉ MAPID ở một vị trí: lưu không sửa, không lỗi mới (TSA AC 104). (xanh trước)
- AC-8: người thiếu quyền `PUT` bài TSA nhận 403; thân rác (số âm, khoảng đảo, `null`, danh sách dài hơn giới hạn) nhận 4xx, không 500.

**Ảnh hưởng ngoài task:**

- Lưu cấu trúc của 9 kỳ (`ExamService.updateStructure`) → `ExamStructureIT`, `ExamMapidRulesIT`, `ExamLiteratureRowsIT`, `ExamSectionRowDifficultyIT` [owner: T6]
- IT TSA đã có của T1, T5 chạy qua `KindSaveGate` có thân (B4 hàng IT TSA): fixture sai luật lưu TSA thì sửa `TsaStructureFixtures`, không sửa assert → `BE-IT ExamMapidRulesIT,TsaLiteratureGuardIT,TsaStructureFieldsIT,TsaUnresolvedRuleIT,KindHooksIT,PercentRowsIT,PublishedPercentBlocksIT,TsaProductCardIT` ở lượt chạy khi nộp `worker_done` (head đã rebase có T5 theo cạnh mềm C1; bản 13, P11-3); lượt chạy sớm trước khi T5 vào nhánh chỉ chạy được năm IT đầu, không thay lượt khi nộp [owner: T6]
- Hàm mới của `ExamStructureValidator`, `structure/**` đọc số câu của nhóm, khi `BlockCountReadersTest` đã có trên nhánh → qua `ResolvedCounts` hoặc mục (b) của tệp mình (B5); `BE-UT BlockCountReadersTest` [owner: T6]
- Tạo, nạp lại, nhân bản bài (gọi `validate`) → `ExamCreateIT`, `ExamTemplateReloadIT` [owner: T6]
- Công bố (`ExamPublishService`) → `ExamPublishRulesChangedIT`, `ExamPublishIdempotencyIT` [owner: T6]
- Web đọc mã lỗi mới (`save-errors-real.test.tsx`) → `WA save-errors-real` [owner: T9]

**Kiểm thử:**

- AC-1: `KindStructureRuleCasesTest` (đọc JSON) và `TsaStructureSaveIT` (mới, `PUT` thật), `BE-UT KindStructureRuleCasesTest`, `BE-IT TsaStructureSaveIT`
- AC-2: `TsaR16GateTest` và `TsaStructureSaveIT` ca R-16, `BE-UT TsaR16GateTest` và `BE-IT TsaStructureSaveIT`
- AC-3: `TsaStructureSaveConcurrencyIT` (mới), `BE-IT TsaStructureSaveConcurrencyIT`
- AC-4: `TsaStructureSaveIT` ca 47/40 và ca 40 → 10 (hai vế lỗi, sửa), `BE-IT TsaStructureSaveIT`
- AC-5: `TsaPublishDurationIT` (mới, gồm ca cùng cấu trúc khác phạm vi, xem trước), `BE-IT TsaPublishDurationIT`
- AC-6: `KindStructureRuleCasesTest` ca xung đột, `BE-UT KindStructureRuleCasesTest`
- AC-7: `BE-IT ExamCheckSubjectLimitsIT,ExamCheckSubjectLimitsTemplatesIT`, `BE-UT SubjectFormLimitsTest,ExamStructureValidatorTests,MapidRuleValidatorTest`
- AC-8: `TsaStructureSaveIT` ca 403 và thân rác, `BE-IT TsaStructureSaveIT`
- Hồi quy: `BE-IT ExamStructureIT,ExamMapidRulesIT,ExamLiteratureRowsIT,ExamSectionRowDifficultyIT,ExamCreateIT,ExamTemplateReloadIT,ExamPublishRulesChangedIT,ExamPublishIdempotencyIT`
- Rủi ro: đỏ trước ở AC-1, AC-2; phép "tồn tại kᵢ" so với vét cạn trên mọi tổ hợp ≤ 3 dòng, tổng ≤ 20
- Dữ liệu: cấu trúc trong JSON; IT tạo bài TSA không mẫu
- Không kiểm: nguồn câu (T11)

**Thiết kế:** R-3 đến R-9; FTM R-16, R-18.

## T7 · Bộ lọc nguồn và đầu vào bộ sinh

**Đặc tả:** R-4, R-5, R-6, R-7 phần nguồn; AC-10, AC-17 (chẩn đoán), AC-18, AC-24, AC-26, AC-32, AC-80, AC-82, AC-83, AC-84 (thuộc tính riêng), AC-94, AC-103; phần bộ sinh của AC-97, AC-101; D-15, D-16, D-23, D-24, D-26, D-27; P-5, P-6, P-12; mục 9 hiệu năng.

**Chủ lane:** lead, focus: `SolverInputBuilder`

**Cấu trúc dữ liệu:**

- `Filter.unitRules`, `ChildCondition.difficulty`, `SetRejection` ở B1; số câu của nhóm vào bộ giải là số đã quy đổi (`ResolvedCounts`); quyết định đơn vị theo **từng ma trận** (P8-3, `ĐT:166`, B5 phần T7, B9 G3): ma trận `PERCENT` có một giá trị lẻ ở bất kỳ chiều Bắt buộc nào thì mọi chiều Bắt buộc của nó vào bộ giải là `COUNT` trên cùng mẫu số; ma trận toàn số nguyên giữ đường `PERCENT` hiện tại; danh sách chỉ tiêu dạng có đơn vị riêng, chọn đường bằng `AnswerQuotaRoute.of` (B1): `needsNewResolution` thì quy ra `COUNT` qua `AnswerQuotaPlan.resolve`; `hasTerms` thì vào bộ giải cùng `terms`, không thì qua constructor hai tham số (B5, B9 G4); `CountingUnit.answerFormat` lấy từ `Unit.answerFormat` (B9 G4b).

**Sản phẩm:**

- `QuestionSourceAdapter`: hình dạng nhiều giá trị; độ khó theo vị trí; luật loại và hình dạng theo loại thật của từng câu con; `explainSets`; đếm `answerFormat`, `ownGradeCode`, `ownDifficultyCode` trên từng câu ở **cả hai** đường lấy ứng viên; điểm 1 ở câu đơn và câu con khi kỳ có `pointsPerQuestion`.
- `SolverInputBuilder`: `RANGED_SET`, `setTotal`, `terms` của chỉ tiêu dạng, `answerFormat` của từng câu đánh số (`toPathCandidate`), `TopicCell`, `positionRow`, số từ `ResolvedCounts`; `integer` (`SolverInputBuilder.java:609`–`:616`) không còn nhận tỷ lệ lẻ: ma trận và năng lực theo từng ma trận, chỉ tiêu dạng theo danh sách, như B5 "Tỷ lệ và số câu trên đường chạy thật"; danh sách chỉ tiêu có "Ít nhất" không thành danh sách loại được lấy (B1); `MapidRuleCompiler` giữ `topicMatrix`, quy tắc chỉ có mã chưa giải khớp không câu nào.
- `ExamQuestionUsageProvider` dựng bộ lọc bằng cùng hàm với đường sinh (hôm nay tự compile MAPID và tự `new Filter`); `ExamBlockRefProjector` chỉ chiếu loại bị khóa thật (B1).
- `TsaSourceFixture` và `TsaGenerationPerfIT`.
- Bộ lọc đơn vị của REST trong bộ giải là của T4 (B1); T7 chỉ chép `answerFormat` và dựng `terms` đúng, rồi kiểm nghĩa REST qua sinh thật (tiêu chí 9).
- Mục `until: T7` của `BlockCountReadersTest` (B5): T7 luôn nộp trên head đã rebase có T5 (cạnh mềm C1; bản 13, P11-3), đổi phép đọc của `SolverInputBuilder`, `MapidRuleCompiler` sang `ResolvedCounts`, xóa mọi mục `until: T7` còn trên head đó và chạy `BlockCountReadersTest` trên chính head đó; T5 không sửa hai tệp này. Không có nhánh "T7 vào trước T5".

**Phạm vi sửa:** `backend/.../questionbank/spi/QuestionSourcePort.java`, `questionbank/application/QuestionSourceAdapter.java`, `exam/application/{SolverInputBuilder,MapidRuleCompiler,CompiledMapidRules,AnswerQuotaCounting,ExamCheckSources,ExamQuestionUsageProvider,ExamBlockRefProjector}.java`, kiểm thử, `exam/tsa/TsaSourceFixture.java`.

**Ngoài phạm vi:** câu chữ lỗi (T11), bộ giải (T4), đổi luật nguồn chùm chung.

**Nghiệm thu:**

- AC-1: TSA AC 82 và 94: chùm có câu con 2 hoặc 5 mệnh đề, 3 phương án, hoặc loại cấm bị loại; chùm hỗn hợp hợp lệ được chọn; cùng kết quả ở đường kiểm, xem trước, sinh thật. (đỏ trước)
- AC-2: TSA AC 18, 80: độ khó theo vị trí; nguồn chùm phải mọi câu con cùng nhánh một nút nguồn; mã thêm ngoài nhánh không loại. (đỏ trước cho độ khó; xanh trước cho nguồn)
- AC-3: `explainSets` trả đúng "vị trí 10, dạng, cần Ghép đôi, gặp Một lựa chọn" cho chùm C của TSA AC 17, và không nêu kỹ năng là lý do.
- AC-4: TSA AC 24, 83: câu con `DECIMAL` đếm 1, câu ngắn không định dạng không đếm; một câu hai MAPID đếm một lần (TSA AC 32).
- AC-5: bảng chuyên đề có hiệu lực cùng lúc với `mapidMode`; quy tắc chỉ còn mã chưa giải không lấy câu nào, không nới nguồn. (đỏ trước)
- AC-6: TSA AC 10: mọi vị trí thỏa bốn điều kiện; cùng hạt cùng đề; hai hạt cho hai câu khác nhau ở vị trí 1.
- AC-7: TSA AC 26: đề sinh ra của HSA, V-ACT với cùng hạt giống không đổi. (xanh trước)
- AC-8: sinh TSA FULL qua CSDL, 20 hạt giống, lần chậm nhất < 10 giây, bộ nguồn theo mục 9; mỗi câu SQL mới có `EXPLAIN` trên 50.000 câu, không quét toàn bảng ở lọc theo môn.
- AC-9: danh sách trộn "Đúng" và "Ít nhất" trên dòng không khóa dạng: bộ nguồn chỉ đủ khi lấy một dạng **không khai** vẫn sinh được; 35 % / 35 % / 10 % "Ít nhất" trên 13 câu cho đúng 5/4, đảo thứ tự cho 4/5, không chỉ đúng tổng; hai mục cùng dạng, định dạng rời nhau đếm riêng (TSA AC 83, 103). Toàn `EXACT` có tập (P9-6; môn không có luật bắt buộc mục `AT_LEAST`): "Trả lời ngắn {INTEGER}: Đúng 50 %", "Trả lời ngắn {DECIMAL}: Đúng 50 %" trên 10: `build` không ném, bộ giải nhận hai mục 5 và 5 có `terms`; nguồn đủ hai định dạng sinh được, nguồn ≥ 10 câu INTEGER (khác ID, thỏa mọi điều kiện khác) và không có DECIMAL không sinh được (P10-9). Câu con `DECIMAL` của chùm tới bộ giải với `CountingUnit.answerFormat = DECIMAL`, câu không định dạng là `null` (B9 G4b). Nghĩa REST (B1, P10-1), sinh thật từ CSDL, Hóa 13 câu `COUNT` [`SHORT_ANSWER{INTEGER}` Đúng 1, `SHORT_ANSWER{DECIMAL}` Ít nhất 1]: nguồn ngoài hai câu số chỉ có Trả lời ngắn `TEXT` không sinh được; nguồn ngoài hai câu số chỉ có Đúng/Sai sinh được, mọi đề đúng 1 INTEGER, ≥ 1 DECIMAL; câu DECIMAL duy nhất là câu con của chùm vẫn sinh được. Danh sách cũ không gọi đường mới: ca `legacyQuotaNeverTakesNewPath` của `SolverInputBuilderTest` dựng bài BCA `{answerType, value}` qua `build` trong `mockStatic(AnswerQuotaPlan.class)` báo lỗi khi gọi: xanh, `AnswerQuotas` dựng bằng constructor hai tham số, khóa `ans:<mã>` (P10-2). (đỏ trước)
- AC-10: thuộc tính riêng (TSA AC 84): cha khớp và con thiếu thì không tính; con khác cha thì theo con; con khớp thì tính; cả hai truy vấn lấy ứng viên và nghiệm của bộ giải cùng kết luận; tiêu chí cũ của 9 kỳ vẫn thừa kế. Số thực tế ở xem trước là của T11 tiêu chí 8. (đỏ trước)
- AC-11: thiếu `requiredPointsPerQuestion`: bài TSA không bao giờ lấy câu đơn hay câu con 2 điểm, cả ở đường kiểm, xem trước, sinh thật; kỳ khác không đổi. (đỏ trước)
- AC-12: lưu cấu trúc thật → chỉ mục tra ngược thật → tra câu: cùng kết luận với đường sinh ở câu thuộc dạng có mục chỉ tiêu, câu thuộc dạng **tự do không khai** trong danh sách trộn, câu thuộc loại cấm, và quy tắc nguồn chỉ còn mã chưa giải; chỉ mục của 9 kỳ giữ nguyên từng hàng. (đỏ trước)
- AC-13: số câu của **dòng** tỷ lệ tới bộ sinh (TSA AC 101, phần bộ sinh; cùng đầu vào với T5 tiêu chí 1), không phải chỉ tiêu dạng trong một danh sách (tiêu chí 9). (i) `SolverInputBuilder` trên Toán mục tiêu 9, dòng A, B `SINGLE_CHOICE` 50 % / 50 %: nhóm của A có 5 câu, của B có 4, tra theo ID dòng; đảo thứ tự: B 5, A 4. (ii) Đề sinh thật từ CSDL, quần thể câu phân biệt được theo dòng: ma trận độ khó mức dòng `PERCENT`, A 100 % Nhận biết, B 100 % Vận dụng, bộ nguồn đủ cả hai mức: đề có đúng 5 câu Nhận biết, 4 câu Vận dụng; đảo thứ tự: 4 Nhận biết, 5 Vận dụng. Ba dòng Một lựa chọn 60 %, Điền đáp án 30 %, Đúng/Sai 10 % mục tiêu 20: đề 12 / 6 / 2 theo dạng. (iii) Phép quy tỷ lệ thập phân (B5), quyết định theo từng ma trận (P8-3): ma trận độ khó mức môn mục tiêu 40, 10 / 42,5 / 35 / 12,5 % vào bộ giải là `COUNT` 4 / 17 / 14 / 5; mục tiêu 30 là 3 / 13 / 10 / 4; ma trận hai chiều của T18 tiêu chí 7 trên mục tiêu 10, lớp 20 / 30 / 50 % (nguyên) và độ khó 12,5 / 37,5 / 37,5 / 12,5 % (lẻ): `MatrixQuota.Separate` có `unit = COUNT`, lớp 2 / 3 / 5 và độ khó 1 / 4 / 4 / 1 (chiều nguyên cũng quy ra số, không giữ 20 / 30 / 50 dưới đơn vị `COUNT`); ma trận TSA toàn số nguyên (lớp 20 / 30 / 50, độ khó 10 / 40 / 40 / 10) giữ `PERCENT` và giá trị nhập; ma trận tỷ lệ nguyên của kỳ cũ giữ đơn vị `PERCENT` và giá trị như hôm nay. (iv) Danh sách chỉ tiêu dạng toàn "Đúng" không tập có số lẻ (hàng (sai, đúng) của bảng chọn đường, P10-2): Toán TSA mục tiêu 40, dạng `PERCENT` Một lựa chọn 50 %, Trả lời ngắn 27,5 %, Đúng/Sai 17,5 %, Ghép đôi 5 %: `build` không ném, `AnswerQuotas` dựng bằng constructor hai tham số với `COUNT` 20 / 11 / 7 / 2, khóa `ans:<mã>`, không `terms`; đề sinh thật từ CSDL có đúng 20 / 11 / 7 / 2 theo dạng. (đỏ trước cho (i)–(iv), trừ vế ma trận nguyên của (iii) xanh trước)

**Ảnh hưởng ngoài task:**

- Đếm nguồn và lọc của mọi kỳ (`QuestionSourcePort` dùng ở `ExamCheckSources`, `ExamPreviewService`, `DefaultExamChecker`) → `ExamFilterShortageIT`, `MapidSourceSameNodeIT`, `MapidExclusionIT` [owner: T7]
- Nhớ kết quả kiểm theo dấu vân (`ExamCheckUnitFingerprint`) phải đổi khi `unitRules`, `topicMatrix` đổi → `ExamCheckUnitFingerprintTests` thêm ca [owner: T7]
- Nhóm âm thanh (`ExamAudioChildTypeShortageIT`) → xanh [owner: T7]
- Tra ngược bài dùng câu (`ExamQuestionUsageProvider`, gọi từ màn sửa và ngừng câu) → `TsaQuestionUsageIT`, `ExamQuestionUsageIT` [owner: T7]
- Bản kiểm đã lưu của 9 kỳ không được hết hiệu lực vì dấu vân → `ExamCheckUnitReuseIT` và so dấu vân trước, sau [owner: T7]

**Kiểm thử:**

- AC-1: `TsaSourceFilterIT` (mới; ba đường cùng dữ liệu), `BE-IT TsaSourceFilterIT`
- AC-2: `TsaChildPositionIT` (mới), `MapidSourceSameNodeIT`, `BE-IT TsaChildPositionIT,MapidSourceSameNodeIT`
- AC-3: `TsaChildPositionIT` ca `explainSets`, `BE-IT TsaChildPositionIT`
- AC-4: `TsaAnswerFormatIT` (mới), `BE-IT TsaAnswerFormatIT`
- AC-5: `MapidRuleCompilerTest` (không sửa) và `TsaMapidCompileTest` (mới), `BE-UT MapidRuleCompilerTest,TsaMapidCompileTest`
- AC-6: `TsaGenerationIT` (mới, danh sách hạt giống trong tệp), `BE-IT TsaGenerationIT`
- AC-7: `PaperSeedStabilityIT` (T0, đủ 9 kỳ, không sửa), `BE-IT PaperSeedStabilityIT`
- AC-8: `TsaGenerationPerfIT` (mới, `@Tag("perf")`), `PERF-IT TsaGenerationPerfIT,PaperGenerationPerfIT,ExamCheckPerfIT` trên cloud runner
- AC-9: `SolverInputBuilderTest` ca `answerFormatReachesCountingUnit`, `exactFormatListsBecomeTerms` và `legacyQuotaNeverTakesNewPath` (lớp có sẵn, chỉ thêm ca), `TsaMixedQuotaIT` (mới, nguồn CSDL thật; cấu trúc lưu bằng `PUT` thật, hàng phiên bản ghi bằng `jdbc` từ `parts` **đã lưu** như T5 tiêu chí 6, không qua công bố, vì công bố thật đòi kiểm `VALID` mà nhánh danh sách trộn của kiểm là T5 tiêu chí 10; kiểm và công bố thật của cùng danh sách ở T18 tiêu chí 8), `BE-UT SolverInputBuilderTest` và `BE-IT TsaMixedQuotaIT`
- AC-10: `TsaOwnAttributeIT` (mới), `BE-IT TsaOwnAttributeIT`
- AC-11: `TsaPointsIT` (mới; câu đơn và câu con 2 điểm, ba đường), `BE-IT TsaPointsIT`
- AC-12: `TsaQuestionUsageIT` (mới), `BE-IT TsaQuestionUsageIT`
- AC-13: (i), (iii), (iv) `SolverInputBuilderTest` ca có tên `percentRowsFeedResolvedCounts`, `decimalPercentQuotasBecomeCounts`, `exactFractionalListResolvesWithoutTerms` (lớp có sẵn, chỉ thêm ca); (ii) và vế sinh của (iv) `TsaPercentRowGenerationIT` (mới, nguồn CSDL qua `TsaSourceFixture`, danh sách hạt giống trong tệp; hàng phiên bản ghi bằng `jdbc` từ `parts` đã lưu sau `PUT` thật, như tiêu chí 9); `BE-UT SolverInputBuilderTest` và `BE-IT TsaPercentRowGenerationIT`, biên nhận có tên hai ca
- Hồi quy: `BE-IT ExamFilterShortageIT,MapidExclusionIT,ExamAudioChildTypeShortageIT,ExamCheckUnitReuseIT,PaperGenerationIT` và `BE-UT SolverInputBuilderTest,MapidRuleSolverInputTest,ExamCheckUnitFingerprintTests,MapidCapSolverTest`
- Rủi ro: đỏ trước ở AC-1, AC-2, AC-5, AC-9, AC-10, AC-11, AC-12, AC-13; tham số SQL luôn ràng buộc (không ghép chuỗi); danh sách rỗng và 200 ứng viên
- Dữ liệu: `TsaSourceFixture` chèn bộ nguồn có hậu tố theo lớp kiểm thử
- Không kiểm: giao diện

**Thiết kế:** R-4, R-5, R-7; `MapidSourceSameNodeIT` làm mẫu.

## T8 · Chín mẫu TSA, tạo bài và giải mã MAPID

**Đặc tả:** R-2, R-6 (mã trong mẫu), phụ lục A, B; AC-5, AC-6, AC-7, AC-8, AC-9, AC-16, AC-43 (nạp mẫu khi đổi phạm vi), AC-21, AC-31, AC-85, AC-86, AC-93 (phần tạo bài); D-13a, D-18; P-4, P-13.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `TemplateMapidResolver.resolve(doc, kindSubjects) → doc`: mỗi `unresolved[].code` tìm thấy và đang dùng chuyển sang `nodeIds`, còn lại giữ nguyên; chỉ trong cây của môn.

**Sản phẩm:**

- `tsa.templates.mjs` (số liệu phụ lục A, B, 10 vị trí Đọc hiểu, hình dạng `{3, 4}`, `{4}`), `build.mjs` (danh sách `migrated` gồm tệp mới), migration mẫu, `expected-totals.json` 9 mục.
- Thân của `TemplateMapidResolver` (điểm gọi ở tạo bài, đổi phạm vi, nạp lại cấu trúc, `GET` mẫu do T1 đặt).

**Phạm vi sửa:** `backend/src/test/resources/templates/{tsa.templates.mjs,build.mjs,expected-totals.json}`, `db/migration/exam/`, `exam/application/TemplateMapidResolver.java`, kiểm thử.

**Ngoài phạm vi:** sửa danh mục MAPID; mẫu `TSA_REVIEW`; chọn lại nút ở form (T13, T15).

**Nghiệm thu:**

- AC-1: 9 mẫu khớp bảng R-2 và từng ô phụ lục A, B (đối chiếu với `backend/src/test/resources/tsa/*.json` của T0, không với đầu ra của `tsa.templates.mjs`); Khoa học một `durationMinutes` 60; tổng 100 câu, 150 phút, 100 điểm (TSA AC 5, 6, 9, 16, 21). (đỏ trước)
- AC-2: bài tạo từ mẫu lưu UUID của CSDL đang chạy; hai CSDL có UUID khác nhau cho hai kết quả khác nhau (TSA AC 86). (đỏ trước)
- AC-3: thiếu nút, nút ngừng dùng, mã thuộc môn khác: giữ ở `unresolved`, quy tắc và nút khác còn nguyên; quy tắc mất **mọi** nút vẫn tạo được, đọc lại và `PUT` được (TSA AC 31, 85, 93); bài đã tạo không đổi khi danh mục có thêm nút.
- AC-4: sửa một bài rồi tạo bài FULL mới vẫn ra mặc định (TSA AC 7); không có `TSA_REVIEW`; API tạo bài không mẫu như hôm nay (TSA AC 8).
- AC-5: `GET` mẫu trả dòng đã giải mã; nạp lại cấu trúc và **đổi phạm vi đã xác nhận** (FULL → PART Toán; FULL → Theo môn) cho cùng UUID và cùng `unresolved` như tạo mới, với một mã đang dùng và một mã thiếu; hủy đổi phạm vi không ghi gì (TSA AC 43).
- AC-6: mẫu và migration mẫu của 9 kỳ không đổi một byte so với bộ đối chứng của T0; chạy `build.mjs` hai lần cho cùng tệp. (xanh trước)
- AC-7: trên dữ liệu MAPID như demo (6.515 nút), mọi mã của mẫu giải được, không mã nào ở `unresolved`.

**Ảnh hưởng ngoài task:**

- Danh sách mẫu ở bước 1 (`ExamTemplateService.listExamTemplates`) → `ExamTemplateIT`, `ExamTemplateOrderIT` [owner: T8]
- Nạp lại cấu trúc, đổi mẫu (`ExamTemplateReloadIT`) → xanh [owner: T8]
- Kiểm thử quét mọi mẫu (`ExamCheckRealTemplatesIT`, `SectionRowDifficultyTemplatesIT`, `ExamTemplateIntegrityIT`, `ExamTemplateTotalsIT`) → thêm TSA, mẫu cũ xanh; `SectionRowDifficultyTemplatesIT` tự quét nên chỉ thêm `TSA` vào `.contains(...)` (B4) [owner: T8]
- Fixture mẫu của web (`exam-templates-dot3.json`) → không đổi; T9 thêm fixture TSA riêng [owner: T9]

**Kiểm thử:**

- AC-1: `TsaTemplatesIT` (mới), `ExamTemplateTotalsIT`, `BE-IT TsaTemplatesIT,ExamTemplateTotalsIT`
- AC-2: `TsaTemplateMapidIT` (mới, hai CSDL), `BE-IT TsaTemplateMapidIT`
- AC-3: `TsaTemplateMapidIT` ca thiếu, ngừng dùng, khác môn, thêm sau, `BE-IT TsaTemplateMapidIT`
- AC-4: `TsaTemplatesIT` ca độc lập và `ExamCreateIT` ca không mẫu, `BE-IT TsaTemplatesIT,ExamCreateIT`
- AC-5: `TsaTemplateMapidIT` ca `GET`, nạp lại, đổi phạm vi, hủy đổi, `BE-IT TsaTemplateMapidIT,ExamTemplateReloadIT`
- AC-6: `BE-IT ExamTemplateExtendedContractIT,StructureByteStabilityIT` và `node backend/src/test/resources/templates/build.mjs <tệp tạm>` hai lần, so hash
- AC-7: `TsaTemplateMapidIT` ca nạp bảng nút rút từ `db6.json` (chỉ mã, tên, cha; không dữ liệu khác), `BE-IT TsaTemplateMapidIT`
- Hồi quy: `BE-IT ExamTemplateIT,ExamTemplateOrderIT,ExamTemplateIntegrityIT,ExamCheckRealTemplatesIT,SectionRowDifficultyTemplatesIT`
- Rủi ro: đỏ trước ở AC-1, AC-2; hai yêu cầu tạo bài cùng lúc với một lần ngừng dùng nút; migration trên CSDL có bài 9 kỳ
- Dữ liệu: nút MAPID chèn theo schema của từng IT
- Không kiểm: tính đúng chuyên môn của bảng ứng viên (chờ chuyên môn, D-18)

**Thiết kế:** phụ lục A, B; `hqb.templates.mjs`.

## T9 · Nền web quản trị: kỳ TSA, bước 1, đăng ký form, thao tác dòng

**Đặc tả:** R-1, R-8, R-9; AC-1, AC-2 (bước 1), AC-8, AC-41, AC-42 (bước 1), AC-43, AC-44, AC-45, AC-46, AC-47, AC-48, AC-89 (tổng quan), AC-90, AC-94 (form), AC-101 (nghĩa số ở các chỗ đọc web, tiêu chí 11), AC-103 (số của danh sách trộn ở đầu môn DS, tiêu chí 6); AC-16 (mở form DS cho mẫu Đọc hiểu có điều kiện vị trí, tiêu chí 11); AC-102, AC-107 (một đường đổi đơn vị ma trận môn, tiêu chí 12); D-7, D-10, D-14, D-27.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `row-counts.ts`: `resolveCounts`, bản TypeScript của `BlockCounts.resolve`, cùng `percent.json`; `configuredCount`, `configuredSets`, `rowMatrixBlock`, `subjectMatrixBlock` (B5; ba hàm đầu thuộc tập (p)); `SubjectFormEntry.rowsEditable` thêm `FULL` (thêm, nhân bản, xóa, đổi thứ tự).

**Sản phẩm:**

- Kiểu và ánh xạ API cho mọi trường B1; `EXAM_KINDS`, bộ lọc, nhãn; bước 1 cho ba phạm vi, thời lượng `SUBJECT` bắt buộc khi công bố, hộp xác nhận đổi phạm vi; báo chưa có mẫu ở Bài ôn.
- Năm cặp TSA ở bảng đăng ký, điểm cắm B3, `rowsEditable: FULL`; đầu môn "Đã phân bổ n/m", mục tiêu nhập riêng, khóa mục tiêu theo `structureRules`; danh sách dạng chỉ gồm dạng kỳ cho phép; nhãn "Kéo thả", ghi chú "Đúng trọn câu".
- Mọi nơi đọc B5 (phần web) qua `row-counts.ts`.
- Đường vào form DS của môn TSA và các cổng web của chỉ tiêu dạng (B5 phần web, B9 W2, W4, W6, W7, W12, W14): ánh xạ API giữ `questionPercent`, `operator`, `answerFormats` ở `mapQuotas` và `mapBlock`, cả chiều về mẫu; năm cặp TSA khai `percentEntry = COUNT_OR_PERCENT`; `COUNT_NULL` của `subject-forms/fit.ts:87` chỉ khi dòng không có cả `questionCount` lẫn `questionPercent`; `TSA:VAN` vào `CHILD_CONDITION_PAIRS` (`fit.ts:44`); `answer-quota-plan.ts` (bản TypeScript của `AnswerQuotaPlan.resolve`, `answerQuotaRoute` và `answerTermMatches`, cùng `answer-quotas.json`); `subjectAllocation` trả một hàng mỗi mục theo `key` có `operator`, `subject-form-header.tsx` vẽ hàng chỉ tiêu dạng ở cặp TSA với **số yêu cầu** (`N` hoặc `≥ N` trên mẫu số), không số đạt, không "Đã đủ" (P10-3; số thực đạt ở kiểm và xem trước); `ReferenceBlock` prop `unitSwitch` (cặp TSA `"none"`); `computeAllocation` prop `order` (cặp TSA `"stored"`), truyền tới cả ma trận dòng qua `row-editor.tsx:164` và prop `order` của `BlockMatrixEditor` (`block-matrix-editor.tsx:77`; P10-10); điểm cắm rỗng `tsa/answer-quotas`, `tsa/matrix-unit` gắn cho năm cặp TSA (B2). Với dữ liệu và cặp của 9 kỳ, `fitsForm`, `resolveQuotaCounts`, `subjectAllocation` (một hàng mỗi dạng như hôm nay), header, công tắc của `ReferenceBlock` và phép hòa theo trục không đổi.
- Ô chùm dùng chung `tsa/set-fields` (khoảng số chùm, cỡ chùm, tổng) với fixture và API; bộ khung kiểm thử `tsa-payload-harness.ts` chỉ đọc cho T13, T14, T15.

**Phạm vi sửa:** các tệp của T9 ở B2 và B5 (web); `apps/web-admin/src/features/exams/{create-exam-*,exam-overview.ts}`, `components/{exam-list-view,exam-general-form,create-exam-scope-fields,scoring-examples,exam-structure-subject-panel,block-editor,practice-review-subject-panel}.tsx`, `components/block-matrix-editor.tsx` (chỉ kiểu prop số câu, trạng thái "—" và prop `order`, B2, B5), mọi tệp mã sản phẩm khác của `apps/web-admin/src/features/exams/**` có chỗ đọc số câu của nhóm (chỉ đổi phép đọc, B2, B5; trừ `exams/trial/**`), `subject-forms/**` (trừ ruột `tsa/{math,reading,science}`; ở `tsa/{answer-quotas,matrix-unit}` chỉ tạo điểm cắm rỗng), `{answer-quota-plan,subject-matrix,matrix}.ts`, `messages/{vi,en}.json`, kiểm thử.

**Ngoài phạm vi:** ruột form của từng môn (T13, T14, T15), bước 4 và xem trước (T17).

**Nghiệm thu:**

- AC-1: bước 1 có TSA với ba phạm vi; Bài ôn báo chưa có mẫu; đổi phạm vi liệt kê đúng phần, môn bị bỏ, Hủy thì không đổi (TSA AC 1, 8, 43); bài `SUBJECT` nhập thời lượng và thang (TSA AC 41, 42).
- AC-2: năm cặp TSA mở form DS; nhân bản đứng ngay sau, tên "(bản sao)", không sao quy tắc "chỉ xuất hiện ở nhóm này"; không xóa được dòng cuối (TSA AC 46, 48). `TSA:VAN` là `FULL`, `isLiteratureSection("TSA", "VAN")` sai. Dòng Đọc hiểu (chùm) không có công tắc lược: công tắc chỉ hiện cho `ESSAY` (`block-switches.tsx:56`), TSA cấm `ESSAY`; không tạo công tắc mới. Thao tác phân biệt: thêm, nhân bản, xóa một dòng chùm có điểm ở `TSA:VAN` thì mục tiêu môn, điểm phần và thang giữ nguyên (D-7, D-14; `syncLiterature` trả nguyên phần, B1). Đối chứng `BCA:VAN`, `THPTQG:VAN` vẫn `ADD_AND_REMOVE`: cùng thao tác thêm, xóa dòng có điểm làm mục tiêu môn và điểm phần đổi theo FTM R-17; tắt, bật dòng `ESSAY` không đổi điểm phần (ES-D-10, đã kiểm ở `literature-rows-form.test.tsx`, không sửa). (đỏ trước)
- AC-3: mục tiêu không tự đổi khi thêm, xóa, nhân bản dòng; 47/40 lưu nháp được và tải lại vẫn vậy (TSA AC 46).
- AC-4: Kiểm tra cấu trúc phản ánh thay đổi chưa lưu ở hai môn, không `PUT`; Tiếp tục đúng một `PUT` (TSA AC 44); lỗi 500 giữ bản đang soạn và thử lại được (TSA AC 45); 412 không ghi đè, thử lại sau mất phản hồi vẫn 412 (TSA AC 90).
- AC-5: mở và lưu không sửa cấu trúc có đủ trường B1 cho thân `PUT` giống bản nạp (TSA AC 47). (đỏ trước)
- AC-6: mọi ca `percent.json` đúng ở TypeScript; 75 cặp cũ và thân `PUT` của mẫu cũ không đổi; đầu môn "Đã phân bổ n/m" của Ngữ văn vẫn bỏ dòng tạm bỏ qua (T-3) ở cả `row-list-form.tsx` và `exam-structure-subject-panel.tsx`; các hàm Ngữ văn của P-16 trong `literature-rows.ts` không đổi. Danh sách trộn ở đầu môn DS (TSA AC 103): Hóa 13 câu "Đúng 50 %" + "Ít nhất 10 %" hiện 7 và 2 (hôm nay 7 / 1); "Đúng 35 %" + "Đúng 35 %" + "Ít nhất 10 %" hiện 5, 4, 2, đảo hai mục "Đúng" hiện 4, 5, 2; danh sách toàn "Đúng" của 9 kỳ cho cùng số như trước. Mục theo khóa (P9-3, B9 W6): hai mục `SHORT_ANSWER` tập rời {INTEGER} 5 và {DECIMAL} 8 (`COUNT`, 13) cho hai hàng theo khóa, không ghi đè (bản gốc một hàng quota 8, thiếu −5, spike E-W2); render `row-list-form.tsx` của cặp TSA: header có các hàng đó với số yêu cầu (`5`, `8`; mục `AT_LEAST` hiện `≥ N`) trên mẫu số 13, nhãn dạng kèm định dạng, không cột đã đạt, thiếu, không "Đã đủ", không số âm (assert DOM, vi và en); cặp 9 kỳ: header không có hàng mới. Header không phụ thuộc nguồn (P10-3, D-25): cùng một bản nháp Hóa 13 câu (dòng chùm có câu con Trả lời ngắn, bộ lọc {INTEGER, TEXT} hoặc không lọc; mục "Trả lời ngắn {INTEGER}: Ít nhất 1") render hai lần với hai bộ dữ liệu nguồn khác nhau của `fake-exams-server` (A: hai câu INTEGER; B: toàn `TEXT`): DOM của các hàng chỉ tiêu dạng giống nhau (`≥ 1` / 13), và máy chủ giả không nhận lời gọi kiểm, xem trước hay đếm nguồn nào do header phát ra. Bảng chọn đường ở web (P10-2): `answerQuotaRoute` đúng mọi ca `route`; Toán TSA 40, danh sách `PERCENT` toàn "Đúng" 50 / 27,5 / 17,5 / 5: header hiện 20 / 11 / 7 / 2 qua `answer-quota-plan.ts`; danh sách của 9 kỳ qua `subjectAllocation` với `vi.spyOn` trên hàm giải mới báo lỗi khi gọi: hàm không được gọi, kết quả như hôm nay. `answer-quota-plan.ts` đúng mọi ca của `answer-quotas.json`. (đỏ trước cho vế danh sách trộn, mục theo khóa, header không phụ thuộc nguồn và Toán lẻ; xanh trước cho vế 9 kỳ)
- AC-7: danh sách dạng ở mọi ô chọn của TSA không có Nhiều đáp án, Điền khuyết, Tự luận (TSA AC 94); kỳ khác đủ như cũ.
- AC-8: tổng quan bước 1 hiện số của chính bài, không phải số mẫu: FULL Toán 39 câu, 55 phút → 99 câu, 145 phút; `SUBJECT_HOA` 13 câu, 20 phút, thang 13 (TSA AC 41, 89). Bước 4 thuộc T17.
- AC-9: đổi tên TSA ở danh mục rồi mở lại bước 1: ô chọn kỳ và bộ lọc hiện tên mới, không dùng nhãn tĩnh hay bộ đệm cũ (TSA AC 2).
- AC-10: `tsa/set-fields` nhập và hiện đúng khoảng, cỡ, tổng; cho T14, T15 gọi qua API và không biết môn.
- AC-11: nghĩa của số ở mọi chỗ đọc B5 (TSA AC 101): fixture TSA Toán hai dòng Một lựa chọn 50 % / 50 %, mục tiêu 9, mở qua form DS của TSA: cột số câu của bảng dòng (`row-list-form.tsx`) hiện 5 và 4; ma trận dòng mở từ `row-editor.tsx` có mẫu số 5 và 4 (tỷ lệ, đổi đơn vị, tổng sau quy đổi). `BlockEditor`, `exam-structure-subject-panel.tsx`, `practice-review-subject-panel.tsx` thuộc màn môn đầy đủ (MD); bài TSA mở form DS ở cả năm môn (`exam-structure-view.tsx:880`; MD ở nhánh `:910`), nên ba thành phần này kiểm bằng render trực tiếp (ca thành phần, không phải luồng TSA), mỗi thành phần chỉ assert số nó thật sự hiện, ở đúng tầng của nó:
  - `BlockEditor` (tầng dòng), render từng dòng của fixture 50/50: hiện ma trận riêng của dòng (`block-editor.tsx:638`), không hiện câu "chưa có số câu cố định" (`ownMatrixNeedsCount`, `:633`; hôm nay hiện vì `remainder = questionCount === null`, `:183`); mẫu số ở thanh "Đã phân bổ n / m câu" của `BlockMatrixEditor` (`AllocationStatus`, `block-matrix-editor.tsx:570`) là 5 với dòng A, 4 với dòng B. `BlockEditor` chỉ hiện điểm tối đa ở dòng tóm tắt của chùm hoặc của `TRUE_FALSE` có mệnh đề (`block-editor.tsx:294`–`:303`, `:540`), không hiện với `SINGLE_CHOICE`; nên điểm kiểm trên fixture riêng: Toán mục tiêu 9, hai dòng `TRUE_FALSE` 50 % / 50 %, `itemShape.statements = 4`, `requiredPointsPerQuestion = 1`: dòng A "5 câu · 20 ý · tối đa 5 điểm", dòng B "4 câu · 16 ý · tối đa 4 điểm" (vi; en cùng số). Không thêm nhãn điểm cho `SINGLE_CHOICE`.
  - `exam-structure-subject-panel.tsx` (tầng môn), fixture 50/50 có `section.matrix` khai theo tỷ lệ: ma trận môn (`:408`–`:410`) có mẫu số **9** (số của môn từ `sectionCaseCounts`, `:92`), ở thanh "Đã phân bổ n / 9 câu" (`AllocationStatus`); đổi hai dòng thành 50 % / 40 % (tổng 90 %): vẫn 9, không "—" (mẫu số môn không phụ thuộc tổng tỷ lệ dòng).
  - `practice-review-subject-panel.tsx` (bài ôn, chỉ dùng nhóm đầu, `:62`) không nhận dòng tỷ lệ (bài ôn một nhóm; `questionPercent` chỉ ở Toán TSA, R-3), nên không dùng fixture 50/50. Ca một nhóm hợp lệ: nhóm `SINGLE_CHOICE` 10 câu, số câu bước 1 là 10, `section.matrix` khai: mẫu số 10 như hôm nay (`:72`, `:181`). (xanh trước)

  Tổng tỷ lệ 90 % và 110 %: cột số câu hiện "—"; ma trận dòng nhận `null`: mẫu số, số quy đổi từng ô và tổng sau quy đổi hiện "—", không phép tính nào dùng 0 làm mẫu số; ô nhập và tổng đầu vào giữ số đã nhập (ma trận 60 % + 40 % hiện 100 %; một ô 0 nhập rõ vẫn hiện 0); sửa tổng dòng về 100 % thì số quy đổi hiện lại, dữ liệu ô không đổi. Đường vào form (B9 W4): `fitsForm` của môn TSA Toán có hai dòng 50 % / 50 % (không `questionCount`), của môn có ma trận độ khó 10 / 42,5 / 35 / 12,5 % và của Hóa có danh sách trộn đều trả form DS, không `COUNT_NULL` hay `PERCENT_ENTRY`; dòng TSA không có cả hai trường vẫn là `COUNT_NULL`; 75 cặp cũ cho cùng kết quả `fitsForm` như trước. `TSA:VAN` dựng từ mẫu 2 × 10 có `childConditions` mở DS qua `selectSubjectForm` (P9-4), cả sau tải lại khi môn có ma trận %; `SPT:LY` có `childConditions` vẫn `ROW_CONDITION_UNSUPPORTED` (spike E-W5). 9 kỳ: cùng màn với số cố định cho kết quả như trước. `row-counts-readers.test.ts` xanh trên phạm vi B5, danh sách cho phép không còn mục `until` khi đóng wave 2. (đỏ trước)
- AC-12: ma trận ở form DS (P9-5, P9-11, P10-8, P10-10; B9 W7, W10, W12). Các ca là **bất biến bền** qua mọi thứ tự merge của T13, T15: không ca nào khẳng định điểm cắm thật của sản phẩm mãi rỗng. (a) Hợp đồng `ReferenceBlock`: render trực tiếp với `unitSwitch = "none"` thì không có điều khiển đổi đơn vị inline; với mặc định `"inline"` (cặp 9 kỳ) vẫn có công tắc và quy số như hôm nay (6 / 15 / 19 trên 40 → 15 / 38 / 47, spike E-W4). (b) Hợp đồng điểm cắm: render `row-list-form.tsx` của cặp TSA với registry của kiểm thử **tiêm** thành phần rỗng vào `tsa/matrix-unit`: màn không có điều khiển đổi đơn vị ma trận môn nào, chứng minh vỏ của T9 không tự vẽ công tắc; tiêm một thành phần giả có một nút: màn có đúng nút đó, ở đúng vị trí điểm cắm. Nút thật sau tích hợp là T13 tiêu chí 4. (c) Hòa ở ma trận môn: ma trận nhận qua API `byDifficulty = [B:50, A:50]`, trục [A, B], mẫu số 3: cặp TSA hiện B = 2, A = 1, cùng số với `difficultyBudget`; lưu `[A:50, B:50]` thì A = 2, B = 1; cùng dữ liệu ở cặp 9 kỳ hiện A = 2 như hôm nay. (d) Hòa ở ma trận **dòng** (P10-10): editor dòng mở từ `row-editor.tsx` của cặp TSA, dòng có ma trận độ khó `[B:50, A:50]`, số câu của dòng 3: DOM của `BlockMatrixEditor` hiện B = 2, A = 1, và ngân sách dòng (`difficultyBudget`) cũng B = 2; cùng cấu trúc ở cặp 9 kỳ hiện A = 2 như hôm nay. Không dùng ca mô hình mức môn thay cho ca dòng. (đỏ trước cho vế TSA của (c), (d); xanh trước cho vế 9 kỳ)

**Ảnh hưởng ngoài task:**

- 75 cặp form cũ (`subject-forms/**`) → `subject-form-registry.test.ts`, `subject-form-payload.test.tsx`, `subject-form-fit.test.ts`, `subject-row-form.test.tsx` [owner: T9]
- Ngân sách MAPID và độ khó (`mapid-rule-budget.ts`, `difficulty-budget.ts`) → `mapid-rule-budget.test.ts`, `difficulty-budget.test.ts` [owner: T9]
- Ngữ văn thêm, xóa dòng và thang (`literature-rows.ts`, không chuyển, P-16) → `literature-rows.test.ts`, `literature-rows-form.test.tsx` không sửa [owner: T9]
- Màn môn đầy đủ `MD` của 9 kỳ (`exam-structure-subject-panel.tsx`, đọc số câu qua `row-counts.ts`) → `E2E exam-subject-row-form.spec.ts`, `WA difficulty-budget-form` [owner: T9]
- Bước 1 của 9 kỳ → `create-step1.test.tsx`, `create-hsca-vsat.test.tsx`, `E2E exam-create-step1.spec.ts` [owner: T9]
- T14, T15 nhập `tsa/set-fields` → `WA tsa-set-fields` [owner: T9]
- Ngân hàng câu hỏi, đơn hàng dùng `EXAM_KINDS` → tìm nơi nhập `EXAM_KINDS`, `WEB-ALL` [owner: T9]
- Ma trận nhóm dùng ở 9 kỳ (`block-matrix-editor.tsx` prop số câu thêm `null`; `block-editor.tsx`, `practice-review-subject-panel.tsx` đọc qua `row-counts.ts`) → `block-matrix-editor.test.tsx`, `difficulty-budget-form.test.tsx`, `block-form.test.tsx`, `block-flexible-set.test.tsx`, `review-step2.test.tsx` không sửa; `WA block-matrix-editor`, `WA difficulty-budget-form`, `WA block-`, `WA review-` [owner: T9]
- Chỗ đọc số câu trong `exams/trial/**` nếu scanner tìm thấy (mục `until: T10`) → `WA row-counts-readers` trên đầu `integration/tsa` sau khi cả T9, T10 vào [owner: T10]

**Kiểm thử:**

- AC-1: `create-tsa.test.tsx` (mới), `WA create-tsa`
- AC-2: `tsa-rows.test.tsx` (mới; gồm ca `TSA:VAN` thêm, nhân bản, xóa dòng chùm có điểm và không có công tắc lược; đối chứng `BCA:VAN`, `THPTQG:VAN` thêm, xóa dòng có điểm), `subject-form-registry.test.ts` (`TSA:VAN` là `FULL`), `WA tsa-rows` và `WA subject-form-registry`
- AC-3: `tsa-rows.test.tsx` ca mục tiêu, `WA tsa-rows`
- AC-4: `tsa-save-flow.test.tsx` (mới, đếm yêu cầu mạng), `WA tsa-save-flow` và `E2E tsa-structure.spec.ts` ca 500, 412, mất phản hồi
- AC-5: `tsa-payload-fields.test.tsx` (mới, so sâu thân `PUT`), `WA tsa-payload-fields`
- AC-6: `row-counts.test.ts` (mới, đọc JSON), `answer-quota-plan.test.ts` (mới, đọc `answer-quotas.json`), `row-counts-readers.test.ts` (mới), `subject-matrix.test.tsx` (đã có; thêm ca danh sách trộn, mục theo khóa, Toán lẻ và ca `vi.spyOn` của danh sách 9 kỳ, ca cũ giữ assert), `tsa-subject-header.test.tsx` (mới; render header cặp TSA và cặp 9 kỳ; ca hai bộ nguồn cùng bản nháp, đếm yêu cầu của máy chủ giả), `WA row-counts`, `WA answer-quota-plan`, `WA subject-matrix` và `WA tsa-subject-header`; 75 cặp cũ: `subject-form-payload.test.tsx`, `WA subject-form-payload`
- AC-7: `tsa-types.test.tsx` (mới), `WA tsa-types`
- AC-8: `tsa-overview.test.tsx` (mới), `WA tsa-overview`; `E2E tsa-structure.spec.ts` ca 39·55 và `SUBJECT_HOA`
- AC-9: `E2E tsa-structure.spec.ts` ca đổi tên
- AC-10: `tsa-set-fields.test.tsx` (mới), `WA tsa-set-fields`
- AC-11: `tsa-row-count-readers.test.tsx` (mới; luồng DS: bảng dòng, `row-editor`; render trực tiếp `BlockEditor` (fixture `SINGLE_CHOICE` 50/50 cho mẫu số, fixture `TRUE_FALSE` 50/50 cho dòng tóm tắt điểm), panel môn MD (50/50 và 50/40, mẫu số 9), panel bài ôn (một nhóm 10 câu); 50/50, 90 %, 110 %, ô nhập 60 % + 40 % và ô 0 nhập rõ ở luồng DS), `row-counts-readers.test.ts` (canary), `subject-form-fit.test.ts` (đã có; thêm ca TSA của W4, ca cũ giữ assert), `WA tsa-row-count-readers`, `WA row-counts-readers` và `WA subject-form-fit`
- AC-12: `tsa-subject-matrix-gates.test.tsx` (mới; render trực tiếp `ReferenceBlock`; render `row-list-form.tsx` của cặp TSA với registry tiêm trong kiểm thử, không đọc registry sản phẩm; cặp 9 kỳ; editor dòng từ `row-editor.tsx`; `computeAllocation`, `difficultyBudget`), `WA tsa-subject-matrix-gates`
- Hồi quy: `WA block-`, `WA review-`, `WA subject-form`, `WA subject-row`, `WA mapid-rule-budget`, `WA difficulty-budget`, `WA difficulty-budget-form`, `WA literature-rows`, `WA create-`, `E2E exam-create-step1.spec.ts`, `E2E exam-subject-row-form.spec.ts`
- Rủi ro: đỏ trước ở AC-2, AC-5, AC-6 (danh sách trộn, mục theo khóa, header không phụ thuộc nguồn, Toán lẻ), AC-11, AC-12 (vế TSA của (c), (d)); AC-8 có thể xanh sẵn, giữ biên nhận trước và sau, kèm kiểm độ nhạy (sửa kỳ vọng thì đỏ); bấm Tiếp tục hai lần liền gửi một `PUT`; hai tab
- Dữ liệu: `fake-exams-server` và fixture TSA mới `fixtures/exam-templates-tsa.json`
- Không kiểm: nội dung riêng của từng môn

**Thiết kế:** `DESIGN.md` 5.14; FTM R-1, R-2, R-7, R-15.

## T10 · Kéo thả ở web học viên và web quản trị

**Đặc tả:** R-14; AC-67 (API), AC-72, AC-73, AC-75, AC-96; P-14.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Không đổi mapper: `pairs` gửi lên không có khóa của mục trống; chỉ đổi `matchUi`.

**Sản phẩm:**

- `attempt-player.tsx`, `trial-paper-view.tsx` truyền tường minh `matchUi="drag"` (mặc định của T3 vẫn là `select`); `question-player.tsx` bỏ `MatchingInputs`, dùng thành phần chung; mỗi đường một hằng số để quay lui về `select`.
- Mục `until: T10` của `row-counts-readers.test.ts` (B5), nếu có: đổi chỗ đọc số câu của nhóm trong `exams/trial/**` sang `row-counts.ts` và xóa mục. Mục chỉ có khi T10 **chưa** có trên head của PR T9 tại mốc duy nhất của B5 (ngay trước merge). T10 đã vào trước thì không có mục: nếu khi đó `exams/trial/**` có chỗ đọc `QuestionBlock` thật, PR của T9 (tạo `row-counts.ts` và scanner) chuyển chỗ đó trong cùng SHA, ngoại lệ phạm vi duy nhất của T9 ở `trial/**`; trên `0a118dd2` không có chỗ như vậy (`trial/mappers.ts:128` đọc `PreviewTrialBlock`, `:104`).

**Phạm vi sửa:** `apps/web-student/src/features/attempt-player/**`; `apps/web-admin/src/features/questions/preview/**`, `apps/web-admin/src/features/exams/trial/**`; kiểm thử; `e2e/tests/{attempt-visual,attempt-flow,exam-trial,matching-attempt}.spec.ts`.

**Ngoài phạm vi:** `exam-preview-paper.tsx` (giữ bảng xem lại), mapper, máy chủ, app.

**Nghiệm thu:**

- AC-1: cùng chuỗi ghép, thân gửi API của giao diện mới bằng giao diện ô chọn cũ, kể cả sau khi bỏ ghép; lượt dở bằng giao diện cũ tải lại hiện đúng cặp (TSA AC 67, 73). (đỏ trước)
- AC-2: ba đường web quản trị đúng TSA AC 75: xem trước câu chấm thử như cũ; làm thử kéo thả, kể cả câu con, và khóa; xem đề tĩnh không có ô thả. Bỏ `MatchingInputs` mà công thức ở vế trái, vế phải vẫn vẽ đúng: `preview-matching-math.test.tsx` đổi phần thao tác từ chọn `combobox`/`option` sang kéo thả theo B4, giữ assert không hiện LaTeX thô và đòi `.katex` ở thẻ lựa chọn trong khay, ở ô đã ghép và ở dòng đáp án sau khi chấm. Màn nhập tệp (`question-import`) không thuộc tiêu chí này.
- AC-3: hết giờ hoặc bị tiếp quản khi đang cầm thẻ: không có yêu cầu lưu nào sau thời điểm khóa (TSA AC 72, 96). (đỏ trước)
- AC-4: mất mạng giữa hai lần đặt: hàng đợi lưu giữ giá trị cuối, nối lại gửi đúng giá trị.

**Ảnh hưởng ngoài task:**

- Câu Ghép đôi ở mọi kỳ (V-SAT, SP2E) → `E2E attempt-hsca-vsat.spec.ts` [owner: T10]
- Hàng đợi lưu và tiếp quản (`save-queue.ts`, `edit-session.ts`) → `WS save-queue`, `WS edit-session` không sửa [owner: T10]
- Kiểm tra câu trả lời ở máy chủ → `BE-UT AnswerValueValidatorTest` không sửa [owner: T10]
- Xem trước câu ở ngân hàng của mọi loại câu (`question-player.tsx`) → `WA src/features/questions` [owner: T10]

**Kiểm thử:**

- AC-1: `matching-api-parity.test.tsx` (mới, chạy cùng chuỗi ở `select` và `drag`), `matching-attempt.spec.ts` (Playwright, tải lại); `WS matching-api-parity`, `E2E matching-attempt.spec.ts`
- AC-2: `question-player-matching.test.tsx` (mới), `preview-matching-math.test.tsx` (đổi thao tác theo B4), `trial-paper.test.tsx`, `exam-preview-paper.test.tsx`; `WA question-player`, `WA preview-matching-math`, `WA trial-paper`, `WA exam-preview-paper`
- AC-3: `matching-attempt.spec.ts` ca hết giờ và tiếp quản (đếm yêu cầu), `E2E matching-attempt.spec.ts`
- AC-4: `matching-attempt.spec.ts` ca mất mạng, `E2E matching-attempt.spec.ts`; hồi quy `E2E attempt-resilience.spec.ts`
- Hồi quy: `WS save-queue`, `WS edit-session`, `E2E attempt-hsca-vsat.spec.ts`, `E2E attempt-flow.spec.ts`, `E2E exam-trial.spec.ts`, `BE-UT AnswerValueValidatorTest`
- Rủi ro: đỏ trước ở AC-1, AC-3; hai thẻ trình duyệt cùng lượt
- Dữ liệu: bài V-SAT có sẵn của dữ liệu dev
- Không kiểm: app

**Thiết kế:** R-14 "Bề mặt".

## T11 · Kiểm tra toàn bài, chẩn đoán thiếu nguồn, tuân thủ xem trước

**Đặc tả:** R-3 đến R-6, R-10; AC-11, AC-17, AC-22, AC-23, AC-24, AC-27, AC-31, AC-51, AC-52, AC-78, AC-84, AC-85, AC-93, AC-103 (hàng tuân thủ của mục "Ít nhất" ở xem trước), AC-106 (b, c); D-27; P-12.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `ExamCheckIssue.target { partId, sectionId, blockId?, rowId?, position? }`; loại mới `ROW_SHORTAGE`, `SHARED_SOURCE_SHORTAGE`, `TOPIC_CELL_SHORTAGE`, `ANSWER_AT_LEAST_SHORTAGE`, `SET_TOTAL_SHORTAGE`, `SET_REJECTED_AT_POSITION`, `MAPID_PENDING`.

**Sản phẩm:**

- Lỗi và thông điệp vi, en của TSA ở kiểm toàn bài; lỗi nguồn chung của nhóm dòng (AC-78); mã chưa giải thành lỗi chặn tại dòng hoặc dòng chuyên đề.
- `PreviewCompliance`: số thực tế từng dòng chuyên đề (Bắt buộc theo phép gán, Chỉ đối chiếu đếm độc lập), nhãn kỹ năng của câu con.
- Hàng chỉ tiêu dạng ở xem trước và ở kết quả kiểm qua HTTP (B9 K11, X1, X2): số và trường do T5 tính và ghi (B2); T11 kiểm phản hồi thật của controller (`key`, `operator`, `answerFormats`, `Compliance.operator`), viết thông điệp và đích lỗi `ANSWER_AT_LEAST_SHORTAGE` theo `key` của mục và `QuotaRef` loại `ANSWER_AT_LEAST` của bộ giải, để TSA AC 23 chỉ đúng môn, đúng mục. Hàng của 9 kỳ không có khóa mới.

**Phạm vi sửa:** `exam/application/{ExamCheckRules,ExamCheckPathPresenter,ExamCheckUnitEngine,ExamCheckUnitSummary,ExamCheckSolverIssues,ExamCheckIssues,DefaultExamChecker,PreviewCompliance}.java`, `exam/api/ExamCheckApiModels.java`, `messages*.properties`, `packages/api-client/**`, kiểm thử.

**Ngoài phạm vi:** giao diện bước 4 (T17), luật lưu (T6), bộ giải (T4).

**Nghiệm thu:**

- AC-1: thông điệp đúng từng chữ ở vi của TSA AC 11, 17 (cả hai vế), 22, 23, 27; bản en đủ và không lẫn tiếng Việt. (đỏ trước)
- AC-2: TSA AC 78: hai vị trí cùng nguồn 1 câu báo chung, không báo riêng; thêm câu thứ hai thì hết. (đỏ trước)
- AC-3: TSA AC 24, 84, 106 (b), (c): đạt và thiếu đúng ca, đúng số cần và số có; kết quả không đổi khi hoán vị dòng. (đỏ trước)
- AC-4: mã chưa giải, số lỗi đúng một ở mỗi dòng: (a) quy tắc nguồn của dòng Toán mất hết nút (TSA AC 31): lỗi chặn tới khi chọn lại hoặc xóa mã cuối, xóa xong thì bỏ quy tắc dòng và hết lỗi; (b) quy tắc nguồn mất một phần (TSA AC 85): lỗi tới khi chọn lại hoặc xóa các mã đó, nút còn lại giữ nguyên; **hai ca này không có cách "Chỉ đối chiếu"**; (c) dòng bảng chuyên đề Bắt buộc (TSA AC 93): lỗi, chuyển dòng đó sang Chỉ đối chiếu thì hết, dòng Bắt buộc khác vẫn lỗi; (d) dòng chuyên đề Chỉ đối chiếu ngay từ đầu: không lỗi. (đỏ trước)
- AC-5: TSA AC 51: 3 lỗi đúng 3 mục, mỗi mục có đích; TSA AC 52: nguồn đổi sau khi kiểm thì công bố bị từ chối.
- AC-6: hết hạn bộ giải là `UNCONFIRMED`, không phải thiếu nguồn; kiểm bài TSA FULL < 15 giây (mục 9).
- AC-7: kết quả kiểm của 9 kỳ không đổi nội dung và thứ tự lỗi. (xanh trước)
- AC-8: phản hồi tuân thủ của xem trước trên cùng fixture `TsaOwnAttributeIT`: số thực tế mỗi dòng chuyên đề đếm theo thuộc tính riêng của câu con; cha khớp mà con thiếu không được đếm; cùng số với nghiệm của bộ giải ở dòng Bắt buộc. Danh sách trộn Hóa 13 câu "Một lựa chọn: Đúng 35 %", "Đúng/Sai: Đúng 35 %", "Trả lời ngắn {INTEGER, DECIMAL, FRACTION}: Ít nhất 10 %" (TSA AC 103; quy đổi 5, 4, ≥ 2, phần tự do 4), gọi thật qua controller (P9-1, P9-8: đi qua tiền kiểm, `build`, `solve` rồi mới tới X1, X2). Hai ca HTTP thật tách rời (P10-5; phản hồi thành công chỉ tồn tại khi bộ giải ra `VALID`, `ExamPreviewService.java:135`–`:138` trả `FAILED` không có đề và không có tuân thủ, tuân thủ chỉ tính ở `:229`): (a) **dương**: bộ nguồn cho phần tự do chỉ có đúng 3 câu số và 1 câu Trả lời ngắn `TEXT` (đủ Một lựa chọn, Đúng/Sai cho 5 và 4), nên mọi đề hợp lệ có đúng 3 câu số: xem trước trả đề, hàng tuân thủ cần 5, 4, 2; hàng thứ ba có `criterion = ANSWER_TYPE:SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}`, `operator = AT_LEAST`, `actual` 3 (đếm theo dạng sẽ cho 4, P9-2), hai hàng `EXACT` không có `operator`; `paper.subjects[].answerQuotas` cùng `key`, `achieved` 3; `POST` kiểm của cùng bài `VALID`, `subjects[].answerQuotas` có `key`, `operator`, `achieved` 3. (b) **thất bại**: đổi bộ nguồn chỉ còn 1 câu số (phần còn lại của phần tự do là `TEXT` và Trả lời ngắn không định dạng): xem trước `FAILED`, không có đề, không có tuân thủ, lỗi `ANSWER_AT_LEAST_SHORTAGE` đúng môn Hóa và đúng mục (`key`); `POST` kiểm `INVALID` cùng đích lỗi. Các ca "thiếu 1 / 2" và "`EXACT` lệch 3 / 2" ở tầng trình bày dùng đề dựng tay (T5 tiêu chí 10, T17 tiêu chí 6), không đòi từ HTTP. Bài BCA: phản hồi xem trước và kiểm không có khóa mới. (đỏ trước)
- AC-9: lỗi tổng của đường mới trên **bản lưu sai** đi qua entrypoint thật (P10-6; B5 (iii)): bài TSA Hóa 13 câu, cấu trúc ghi thẳng bằng `jdbc` vào `exam.exam_structure` (vượt cổng `PUT` của T6) với danh sách "Một lựa chọn: Đúng 50 %", "Trả lời ngắn {INTEGER, DECIMAL, FRACTION}: Ít nhất 50 %" (khác dạng nên qua K3, K4; sau quy đổi 7 + 7 = 14 > 13). `POST` kiểm: `INVALID`, lỗi `ANSWER_QUOTA_TOTAL_MISMATCH` tại danh sách của Hóa với `required` 13, `available` 14, không 500, không `EXAM_STRUCTURE_INVALID`; xem trước: `FAILED` với cùng lỗi, không 422 `EXAM_STRUCTURE_INVALID` (lỗi đến từ tiền kiểm, `build` không chạy). Cổng `PUT` 422 của cùng danh sách giữ ở T6 tiêu chí 1. (đỏ trước)

**Ảnh hưởng ngoài task:**

- Màn bước 4 và ánh xạ lỗi của web (`review-findings`, `issue-codes`) → `WA review-`, `WA issue-codes` [owner: T17]
- Báo cáo kiểm đã lưu (`ExamCheckResultStore`) → `ExamCheckResultStoreIT`, `ExamCheckPersistenceIT` [owner: T11]
- Công bố theo đường (`ExamPublishAllPathsIT`) → xanh [owner: T11]
- Tuân thủ xem trước của 9 kỳ (`PreviewCompliance`) → `PreviewComplianceTest`, `PreviewComplianceMapidTest` [owner: T11]

**Kiểm thử:**

- AC-1: `TsaCheckMessagesIT` (mới), `BE-IT TsaCheckMessagesIT`
- AC-2: `TsaSharedSourceIT` (mới), `BE-IT TsaSharedSourceIT`
- AC-3: `TsaTopicMatrixCheckIT` (mới), `BE-IT TsaTopicMatrixCheckIT`
- AC-4: `TsaPendingMapidCheckIT` (mới), `BE-IT TsaPendingMapidCheckIT`
- AC-5: `TsaCheckMessagesIT` ca ba lỗi và `TsaPublishStaleSourceIT` (mới), `BE-IT TsaCheckMessagesIT,TsaPublishStaleSourceIT`
- AC-6: `TsaCheckPerfIT` (mới) và `ExamCheckDiagnosticTests` ca hết hạn, `PERF-IT TsaCheckPerfIT,ExamCheckPerfIT` (`TsaCheckPerfIT` gắn `@Tag("perf")`) và `BE-UT ExamCheckDiagnosticTests`
- AC-7: `CheckResultStabilityIT` (T0, không sửa), `BE-IT CheckResultStabilityIT,ExamCheckRealTemplatesIT`
- AC-8: `TsaPreviewComplianceIT` (mới; ca dương và ca `FAILED` của danh sách trộn qua controller xem trước và controller kiểm, hai bộ nguồn có câu Trả lời ngắn số, `TEXT` và không định dạng; ghi phản hồi thật **dương** làm fixture cho T17 tiêu chí 6), `BE-IT TsaPreviewComplianceIT`
- AC-9: `TsaStoredQuotaErrorIT` (mới; cấu trúc ghi bằng `jdbc`, gọi controller kiểm và xem trước), `BE-IT TsaStoredQuotaErrorIT`
- Hồi quy: `BE-IT ExamCheckResultStoreIT,ExamCheckPersistenceIT,ExamPublishAllPathsIT,SubjectMatrixCheckIT,ExamFilterShortageIT` và `BE-UT PreviewComplianceTest,PreviewComplianceMapidTest,ExamCheckUnitSummaryTests,MapidShortageNamingTest`
- Rủi ro: đỏ trước ở AC-1, AC-2, AC-3, AC-4, AC-8, AC-9; hai lần kiểm song song cùng bài; kiểm khi nguồn đổi giữa chừng
- Dữ liệu: `TsaSourceFixture`
- Không kiểm: giao diện

**Thiết kế:** R-10, R-13 (cấu trúc câu lỗi).

## T12 · Nhãn chỗ thiếu khi bắt đầu lượt

**Đặc tả:** R-11 "Bắt đầu", R-12; AC-57, AC-60; D-17; P-7.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `PaperGenerationException.diagnosis: Optional<Shortage { partIndex, sectionId, blockId }>` chỉ có khi `SolveStatus.INVALID` và khoanh được; `shortage` API chỉ chứa tên và số thứ tự.

**Sản phẩm:**

- `PaperGenerationService` trả chẩn đoán; `AttemptStartService` ghi vào `attempt_event.data`, log theo phần, môn, dòng; start và state trả `shortage`; màn chuẩn bị học viên hiện ba thông điệp tách biệt và nút thử lại.

**Phạm vi sửa:** `exam/spi/PaperGenerationException.java`, `exam/application/{PaperGenerationService,PaperGenerationPlan}.java`, `attempt/application/{AttemptStartService,AttemptStateService}.java`, `attempt/api/{StartAttemptResponse,AttemptStateResponse}.java`, `packages/api-client/**`, `contracts/mobile/openapi-mobile.json`, `apps/web-student/src/features/attempt-prepare/**`, `apps/web-student/src/messages/*`, kiểm thử.

**Ngoài phạm vi:** đổi `AbortReason`, hạn sinh đề, trừ lượt.

**Nghiệm thu:**

- AC-1: thiếu nguồn vị trí 26: `GENERATION_FAILED` có `shortage` "Tư duy Toán học", vị trí 26; lượt không trừ; hỏi trạng thái lại và bắt đầu lại cùng khóa idempotency cho cùng nhãn (TSA AC 57). (đỏ trước)
- AC-2: hết hạn: `GENERATION_TIMEOUT`, không `shortage`; lỗi CSDL và `UNCONFIRMED`: `GENERATION_FAILED` không `shortage`, log không có vị trí; ba thông điệp khác nhau, không trừ lượt. (đỏ trước)
- AC-3: phản hồi không có UUID câu, nút, nhóm hay đáp án; người khác hỏi lượt nhận 403/404 như hôm nay.
- AC-4: thiếu ở chùm, ở bảng chuyên đề, hoặc không khoanh được: nhãn tới mức biết được (môn, dòng) hoặc lý do chung, không bịa vị trí.
- AC-5: hợp đồng mobile: so trước và sau, không trường bị bỏ, không đổi kiểu, không trường bắt buộc mới, không enum loại câu mới (TSA AC 60). Trên `integration/tsa`, bộ xuất mobile chưa có `/me/attempts/**` (`MobileOpenApiExportIT.java:196-208`): tiêu chí này chỉ chứng minh phần đang xuất không đổi; start, state với `shortage` kiểm ở A1 tiêu chí 1, 2.
- AC-6: màn chuẩn bị vi, en, sáng, tối, 390 px; trình đọc màn hình đọc lý do; nút thử lại chạy.

**Ảnh hưởng ngoài task:**

- Bắt đầu lượt của 9 kỳ (`AttemptStartService`) → `AttemptStartIT`, `AttemptGenerationFailureIT`, `AttemptStaleWorkerIT` [owner: T12]
- Sinh lại phần sau khi chọn (`PartGenerationRetryWorkerIT`) → xanh, không `shortage` sai phần [owner: T12]
- Màn quản trị lượt (`AdminAttemptOpsIT`) đọc `attempt_event.data` → xanh [owner: T12]
- App đọc start, state → `BE-IT MobileOpenApiExportIT,AttemptOpenApiContractTest` và kiểm thử giải mã của app ở A1 [owner: T12]

**Kiểm thử:**

- AC-1: `TsaStartShortageIT` (mới), `BE-IT TsaStartShortageIT`
- AC-2: `TsaStartShortageIT` ca hết hạn (đồng hồ giả), ca lỗi hạ tầng (cổng giả ném lỗi), kiểm log; `BE-IT TsaStartShortageIT,AttemptGenerationFailureIT`
- AC-3: `StudentApiForbiddenKeysIT` và `MeApiIdorIT` thêm ca TSA, `BE-IT StudentApiForbiddenKeysIT,MeApiIdorIT`
- AC-4: `ShortageLabelTest` (mới), `BE-UT ShortageLabelTest`
- AC-5: `MobileContractCompatTest` (mới: so có cấu trúc với bản `openapi-mobile.json` trong bộ đối chứng của T0), `BE-UT MobileContractCompatTest`, `BE-IT MobileOpenApiExportIT`
- AC-6: `preparing-screen.test.tsx`, `tsa-start-failure.spec.ts` (mới); `WS preparing-screen`, `E2E tsa-start-failure.spec.ts`
- Hồi quy: `BE-IT AttemptStartIT,AttemptStaleWorkerIT,PartGenerationRetryWorkerIT,AdminAttemptOpsIT` và `BE-UT AttemptOpenApiContractTest`
- Rủi ro: đỏ trước ở AC-1, AC-2; hai yêu cầu bắt đầu cùng lúc; worker chết giữa chừng không để lại nhãn của lần trước
- Dữ liệu: `TsaSourceFixture`, đồng hồ giả
- Không kiểm: app hiện nhãn (app chưa đọc trường này vẫn chạy)

**Thiết kế:** R-11.

## T13 · Form Toán: hai cách thiết lập và nhập theo tỷ lệ

**Đặc tả:** R-3, R-6; AC-9, AC-12, AC-13, AC-14, AC-29, AC-30, AC-31, AC-47, AC-77, AC-79, AC-85, AC-97, AC-98 (vế 30 câu 33,3 / 33,3 / 33,4 và 13 câu 25 / 25 / 50 ở ma trận và dòng; vế "Hóa: Ít nhất 10 %" là danh sách dạng của T15), AC-99, AC-100, AC-101, AC-102, AC-107, AC-108; D-13, D-26, D-28.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `layoutMode` quyết định giao diện; vùng soạn ma trận là bản nháp riêng `MatrixUnitDraft` chỉ đổi bản đang soạn khi Áp dụng đạt hai phép kiểm R-16.

**Sản phẩm:**

- Bảng 40 dòng vị trí, tổng dẫn xuất chỉ đọc, sửa dòng, nhãn Tổng hợp, "Chờ mapping (k/n mã)" và chọn lại nút; chuyển cách hai chiều với hộp xác nhận; công tắc tỷ lệ của dòng, ma trận môn, ma trận dòng; trạng thái "—", "Thiếu", "Vượt".
- Vùng soạn đơn vị ma trận dùng chung cho mọi môn TSA, đặt ở điểm cắm `tsa/matrix-unit` của T9 (B9 W12): đường đổi đơn vị **duy nhất** của ma trận môn ở cặp TSA (`ReferenceBlock` của cặp TSA không có công tắc, T9); ma trận dòng đổi đơn vị trong cùng vùng soạn.

**Phạm vi sửa:** `apps/web-admin/src/features/exams/subject-forms/tsa/math/**`, `subject-forms/tsa/matrix-unit/**`, `components/block-matrix-editor.tsx`, `subject-forms/{percent.ts,count-percent-input.tsx}`, `messages/{vi,en}.json` nhánh `exams.tsa.math`, kiểm thử, `e2e/tests/tsa-math-form.spec.ts`.

**Ngoài phạm vi:** chùm (T14), bảng chuyên đề và chỉ tiêu dạng (T15), luật máy chủ (T6).

**Nghiệm thu:**

- AC-1: TSA AC 9, 12, 14, 29: 40 dòng đúng phụ lục A, tổng 20/11/7/2 · 6/15/19/0 · 4/17/14/5; sửa dòng 3 cho 4/18/13/5 ngay; cây chọn chỉ có nút Toán; chuyển cách và Hủy đúng.
- AC-2: TSA AC 77: hộp xác nhận liệt kê quy tắc bị bỏ, dạng 0 câu không tạo dòng, quy tắc môn còn, không quy tắc trỏ dòng cũ. (đỏ trước)
- AC-3: TSA AC 97, 98 (vế số trên ma trận và dòng; vế Hóa ở T15 tiêu chí 2, P10-8), 99, 100, 101, 108 ở web: số quy đổi hiện trước khi Áp dụng; lỗi chặn mọi lần lưu; không tự bù, không tự xóa; ô tỷ lệ của môn TSA (ô ma trận, ô `questionPercent`) nhận tối đa một chữ số thập phân: 42,5 nhận, 37,55 báo lỗi tại ô và không lưu (B9 W3; ô chung `block-number-input.tsx` giữ hai chữ số cho 9 kỳ); bài lưu bằng E2E (42,5 %, 37,5 / 47,5 %, dòng 50 %) mở lại vẫn ở form DS (B9 W4) với đúng giá trị; 75 cặp cũ dùng tỷ lệ nguyên không đổi. (đỏ trước cho vế 37,55 và E2E)
- AC-4: TSA AC 102, 107: đổi đơn vị chỉ trong vùng soạn; Hủy giữ số cũ; mọi ca `r16-unit.json` cho cùng kết luận với máy chủ. Kiểm thử chạy trên **điều khiển thật** đã gắn vào điểm cắm `tsa/matrix-unit` của registry sản phẩm (sau khi T13 vào thì đây là bất biến của màn; hợp đồng vỏ rỗng của T9 kiểm bằng điểm cắm tiêm, T9 tiêu chí 12 (b), nên hai ca không mâu thuẫn ở mọi head, P10-8). E2E bắt đầu tại công tắc đơn vị thật của ma trận môn trong form DS (P9-5): trên màn chỉ có **một** điều khiển đổi đơn vị của ma trận môn; Hủy giữ số cũ; Áp dụng tắt khi trần Thông hiểu 4 < 5; Áp dụng được thì lưu, tải lại giữ tỷ lệ; bài BCA cùng màn vẫn đổi đơn vị theo đường cũ. (đỏ trước)
- AC-5: TSA AC 13 vế lỗi (40 → 10, còn lớp 6/15/19 và độ khó 4/17/14/5: báo tại từng phân bố không khớp, Kiểm tra cấu trúc không qua) và vế sửa (2/3/5, 1/4/4/1, dòng 6/3/1, nguồn Hàm số: hết báo lệch, dòng không còn nhãn hay điều kiện vị trí của FULL); TSA AC 79, 30: lệch phân bố báo tại ô; R-16 báo tại ô ở mức Bắt buộc và Chỉ đối chiếu; ngân sách MAPID chặn khi gõ và theo số quy đổi.
- AC-6: TSA AC 31, 85: dòng hiện "Chờ mapping", chọn lại hoặc xóa mã thì hết, quy tắc khác nguyên.
- AC-7: `TSA_FULL`, `TSA_PART_MATH`, `TSA_SUBJECT_TOAN` mở và lưu không sửa cho thân `PUT` giống bản nạp (TSA AC 47); bảng 40 dòng dùng được bằng bàn phím, ô có nhãn; 390 px không cuộn ngang cả trang.

**Ảnh hưởng ngoài task:**

- `block-matrix-editor.tsx` và `count-percent-input.tsx` dùng ở 9 kỳ → `block-matrix-editor.test.tsx`, `subject-row-count-percent.test.tsx`, `subject-form-percent.test.ts`, `matrix-form-model.test.ts` không sửa [owner: T13]
- Hộp quy tắc MAPID (`mapid-rule-dialog.tsx`) → `mapid-rule-dialog-1707.test.tsx`, `mapid-rule-budget-ui.test.tsx` [owner: T13]
- Cảnh báo rời trang khi còn nhập dở (`raw-input-store.ts`) → `subject-form-unsaved.test.tsx` thêm ca vùng soạn đơn vị [owner: T13]
- Dòng phụ ngân sách độ khó ở tiêu đề cột của `block-matrix-editor.tsx` (`BudgetColumnNote`, dòng 289; `DESIGN.md` 5.14 "Độ khó hai mức": không làm cột rộng ra) → `difficulty-budget-form.test.tsx` không sửa [owner: T13]

**Kiểm thử:**

- AC-1: `tsa-math-positions.test.tsx` (mới), `WA tsa-math-positions`
- AC-2: `tsa-math-switch.test.tsx` (mới), `WA tsa-math-switch`
- AC-3: `tsa-math-percent.test.tsx` (mới, dùng `percent.json`), `WA tsa-math-percent`, `E2E tsa-math-form.spec.ts` (lưu, tải lại, `PUT` thật)
- AC-4: `tsa-matrix-unit.test.tsx` (mới, đọc `r16-unit.json`), `WA tsa-matrix-unit`, `E2E tsa-math-form.spec.ts`
- AC-5: `tsa-math-budget.test.tsx` (mới), `WA tsa-math-budget`; `E2E tsa-math-form.spec.ts` ca 40 → 10 hai vế
- AC-6: `tsa-pending-mapid.test.tsx` (mới), `WA tsa-pending-mapid`
- AC-7: `tsa-payload-math.test.tsx` (mới, dùng `tsa-payload-harness.ts` của T9), `WA tsa-payload-math`; `E2E tsa-math-form.spec.ts` bàn phím và 390 px
- Hồi quy: `WA block-matrix-editor`, `WA subject-row-count-percent`, `WA subject-form-percent`, `WA matrix-form-model`, `WA mapid-rule`, `WA subject-form-unsaved`, `WA difficulty-budget-form`, `WA difficulty-budget`, `E2E exam-subject-matrix-form.spec.ts`
- Rủi ro: đỏ trước ở AC-2, AC-3 (vế 37,55 và E2E), AC-4; dấu phẩy và dấu chấm thập phân ở cả hai ngôn ngữ; bấm Áp dụng khi mục tiêu vừa đổi ở đầu môn
- Thứ tự với cạnh mềm (P10-8): E2E của AC-3, AC-4, AC-5 lưu bằng `PUT` thật nên chịu luật lưu của T6 và dùng mẫu của T8; lane mở sớm được, nhưng trước `worker_done` phải rebase lên đầu `integration/tsa` đã có T6, T8 và chạy lại `E2E tsa-math-form.spec.ts`, `WA tsa-matrix-unit` trên SHA đó (cạnh mềm không cho nộp trước khi phụ thuộc vào nhánh)
- Dữ liệu: fixture TSA của T9; E2E dùng máy chủ thật của lane
- Không kiểm: nguồn câu

**Thiết kế:** R-3; `DESIGN.md` 5.14.

## T14 · Form Đọc hiểu: điều kiện vị trí, chùm trong khoảng

**Đặc tả:** R-4, R-5 (khai khoảng); AC-16, AC-20, AC-25, AC-47, AC-81, AC-104, AC-109.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `SetForm = FIXED | FLEXIBLE | RANGED` ở trình soạn; đổi dạng không bao giờ tự xóa `childConditions`.

**Sản phẩm:**

- Bảng 10 vị trí (kỹ năng, dạng, độ khó, MAPID) và dòng chú thích; tổng chỉ đọc; ô chùm từ `tsa/set-fields` của T9; nút "Bỏ mọi điều kiện vị trí"; "Chờ mapping" cho nguồn của dòng.

**Phạm vi sửa:** `apps/web-admin/src/features/exams/subject-forms/tsa/reading/**`, `messages` nhánh `exams.tsa.reading`, kiểm thử, `e2e/tests/tsa-reading-form.spec.ts`.

**Ngoài phạm vi:** giới hạn Khoa học (T15), `block-set-conditions.tsx` của kỳ cũ (chỉ đọc).

**Nghiệm thu:**

- AC-1: TSA AC 16: một dòng 2 × 10, bảng 10 vị trí, tổng 14/4/2 và 4/8/8, sửa vị trí thì tổng đổi.
- AC-2: TSA AC 81, 104, 109 ở web: lỗi đúng ô và đúng vị trí, chặn lưu, không tự xóa; mọi ca Đọc hiểu của `save-rules.json` cho cùng kết luận với máy chủ.
- AC-3: TSA AC 25: lỗi số học tại ô, không gửi `PUT`; TSA AC 20: 2 bài, cỡ 5–7, tổng 12 lưu được.
- AC-4: mẫu Đọc hiểu mở, lưu không sửa cho thân `PUT` giống bản nạp (TSA AC 47); bài V-ACT có điều kiện chỉ MAPID không đổi.
- AC-5: bàn phím, nhãn trình đọc màn hình, 390 px, vi và en.

**Ảnh hưởng ngoài task:**

- Trình soạn chùm của kỳ cũ (`block-set-conditions.tsx`) → `block-flexible-set.test.tsx`, `question-set-quota.test.tsx`, `section-every-child.test.tsx` không sửa [owner: T14]
- Ô chùm dùng chung của T9 (`tsa/set-fields`) → `WA tsa-set-fields` không sửa [owner: T14]

**Kiểm thử:**

- AC-1: `tsa-reading-positions.test.tsx` (mới), `WA tsa-reading-positions`
- AC-2: `tsa-reading-rules.test.tsx` (mới, đọc JSON), `WA tsa-reading-rules`
- AC-3: `tsa-set-range.test.tsx` (mới), `WA tsa-set-range`, `E2E tsa-reading-form.spec.ts`
- AC-4: `tsa-payload-reading.test.tsx` (mới, có ca V-ACT), `WA tsa-payload-reading`
- AC-5: `E2E tsa-reading-form.spec.ts` bàn phím và 390 px
- Hồi quy: `WA block-flexible-set`, `WA question-set-quota`, `WA section-every-child`
- Rủi ro: đổi cỡ 10 → 7 → 10 không mất điều kiện chưa xóa; nhập 0, số âm, 21
- Dữ liệu: fixture TSA của T9
- Không kiểm: nguồn câu

**Thiết kế:** R-4.

## T15 · Form Khoa học: giới hạn chùm, chỉ tiêu "ít nhất", bảng chuyên đề

**Đặc tả:** R-3 (đổi đơn vị của danh sách, `ĐT:166`, `:177`), R-5, R-6; AC-21, AC-27, AC-47, AC-83, AC-84, AC-91, AC-92, AC-93, AC-98 (vế "Hóa: Ít nhất 10 %"), AC-103, AC-106 (a, d); D-16, D-19, D-19a, D-20, D-22, D-27.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Ô chùm lấy từ `tsa/set-fields` của T9; `science-limits.ts` đọc `structureRules.sections`; phép "tồn tại kᵢ" thuần, cùng `save-rules.json`.
- `AnswerQuotaUnitDraft { unit, items: [{ answerType, answerFormats, operator, value: number | null }] }`: bản nháp **riêng** của vùng soạn đơn vị danh sách (P10-4), chỉ ghi `unit` và `items` vào bản đang soạn của bước 2 khi Áp dụng; cùng khuôn với `MatrixUnitDraft` của T13 nhưng là kiểu của T15.

**Sản phẩm:**

- Trình sửa danh sách chỉ tiêu dạng (dạng, tập định dạng, Đúng / Ít nhất, số hoặc %; số quy đổi hiện cạnh ô bằng `answer-quota-plan.ts` của T9) ở điểm cắm `tsa/answer-quotas` của T9, dùng cho cả năm cặp TSA vì DS hôm nay không có chỗ sửa chỉ tiêu dạng (B9 W14).
- Vùng soạn đổi đơn vị của danh sách ở cả năm cặp TSA (B9 W16; D-22, `ĐT:166` "hoặc của danh sách", "bản đang soạn của bước chưa đổi"; P10-4), không chép mẫu MD (`exam-structure-subject-panel.tsx:114`–`:120` quy số và ghi ngay): bấm đổi đơn vị (hai chiều, Số câu ↔ Tỷ lệ %) mở hộp xác nhận "Đổi đơn vị sẽ xóa số đã nhập của danh sách"; xác nhận thì vùng soạn mở với dạng, tập định dạng, toán tử giữ nguyên và **vùng giá trị trống** theo đơn vị mới; số quy đổi hiện cạnh từng ô trước Áp dụng (`ĐT:177`); Hủy ở hộp xác nhận, Hủy hoặc đóng vùng soạn không làm bẩn bản bước 2 (không đổi `unit`, `items`, không bật cảnh báo rời trang); Áp dụng tắt khi còn ô trống hoặc luật danh sách không đạt (tổng "Đúng" > 100 %, tổng sau quy đổi > số câu, mục câu số Khoa học quy đổi < 1; cùng ca `save-rules.json`); Áp dụng hợp lệ đổi `unit` và `items` đúng một lần.
- Bảng chuyên đề × độ khó (Bắt buộc / Chỉ đối chiếu từng dòng, sửa ô, chọn lại MAPID, "Chờ mapping"), ô mục tiêu khóa ở FULL và PART, lỗi giới hạn tại ô, lỗi xung đột bảng với nguồn.

**Phạm vi sửa:** `apps/web-admin/src/features/exams/subject-forms/tsa/science/**`, `subject-forms/tsa/answer-quotas/**`, `messages` nhánh `exams.tsa.science`, kiểm thử, `e2e/tests/tsa-science-form.spec.ts`.

**Ngoài phạm vi:** `topic-quota-table.tsx` của kỳ cũ (chỉ đọc), `SubjectFormLimits`.

**Nghiệm thu:**

- AC-1: TSA AC 21: ba môn đúng mẫu, một dòng chùm, bảng chuyên đề đúng phụ lục B ở mức Bắt buộc.
- AC-2: TSA AC 91, 92, 83, 103 ở web, cùng kết luận với máy chủ trên `save-rules.json`; ô % của danh sách chỉ tiêu dạng nhận tối đa một chữ số thập phân (37,5 nhận, 37,55 báo lỗi tại ô, B9 W3); trình sửa và đầu môn hiện số yêu cầu của từng mục qua `answer-quota-plan.ts` của T9 (7 và ≥ 2 cho 50 % + Ít nhất 10 % trên 13; "Điền định lượng: Ít nhất 10 %" một mình trên 13 hiện ≥ 2, vế Hóa của TSA AC 98; hai mục cùng dạng tập rời là hai hàng; B9 W6, W14); bài từ mẫu Hóa mở trình sửa thấy mục "Điền định lượng: Ít nhất 1" với tập {INTEGER, DECIMAL, FRACTION}; sửa, lưu, tải lại giữ toán tử và tập; ô mục tiêu khóa ở FULL, PART; `SUBJECT` sửa được. (đỏ trước)
- AC-3: TSA AC 27, 84, 93 phần form: chuyển dòng sang Chỉ đối chiếu không bao giờ chặn lưu; 13 dòng Bắt buộc cùng `mapidMode` lưu được; dòng "Chờ mapping" giữ số và chọn lại được.
- AC-4: TSA AC 106 (a), (d): xung đột hiện ở bước 2 tại dòng, không dùng ngân hàng.
- AC-5: ba mẫu `SUBJECT` Khoa học, `TSA_PART_SCIENCE`, `TSA_FULL` mở và lưu không sửa cho thân `PUT` giống bản nạp (TSA AC 47); bàn phím, nhãn, 390 px, vi và en.
- AC-6: đổi đơn vị của danh sách chỉ tiêu dạng (P10-4; B9 W16; D-22). Bài Hóa từ mẫu, danh sách `COUNT` "Điền định lượng: Ít nhất 1": bấm đổi sang Tỷ lệ % → hộp xác nhận; Hủy: danh sách vẫn `COUNT` ≥ 1, bản nháp không bẩn. Xác nhận: vùng giá trị trống, dạng và tập giữ; nhập "Ít nhất 10 %" trên 13: hiện quy đổi 2 **trước** Áp dụng; đóng vùng soạn: bấm Tiếp tục, thân `PUT` vẫn là danh sách `COUNT` ≥ 1 cũ (so sâu). Làm lại, Áp dụng: thân `PUT` có `unit = PERCENT`, mục 10 % `AT_LEAST` với tập {INTEGER, DECIMAL, FRACTION}; tải lại giữ tỷ lệ, hiện ≥ 2. Chiều ngược (Tỷ lệ % → Số câu) cùng hộp xác nhận, vùng trống, Hủy, Áp dụng. Áp dụng tắt khi: còn ô trống; "Ít nhất 0 %" ở mục câu số (quy đổi 0 < 1); "Một lựa chọn: Đúng 90 %" + "Ít nhất 15 %" (14 > 13). Mỗi cặp trong năm cặp TSA có đúng một đường đổi đơn vị danh sách (qua vùng soạn này). (đỏ trước)

**Ảnh hưởng ngoài task:**

- Giới hạn HSA, QDA (`limits.ts`) → `subject-matrix-limits.test.ts`, `hsa-enforcement.test.tsx` không sửa [owner: T15]
- Cảnh báo rời trang khi còn nhập dở (`raw-input-store.ts`, tệp kiểm thử chung do T13 thêm ca) → ca của vùng soạn danh sách nằm trong `tsa-answer-quota-unit.test.tsx`, `WA subject-form-unsaved` chạy hồi quy không sửa [owner: T15]
- Bảng chỉ tiêu dạng của V-ACT (`subject-quota-tables`) → `subject-quota-tables.test.tsx`, thân `PUT` V-ACT không đổi [owner: T15]
- Vùng soạn đơn vị ma trận của T13 → `WA tsa-matrix-unit` [owner: T13]

**Kiểm thử:**

- AC-1: `tsa-science-form.test.tsx` (mới), `WA tsa-science-form`
- AC-2: `tsa-science-rules.test.tsx` (mới, đọc JSON), `WA tsa-science-rules`, `E2E tsa-science-form.spec.ts`
- AC-3: `tsa-topic-matrix.test.tsx` (mới), `WA tsa-topic-matrix`, `E2E tsa-science-form.spec.ts` (lưu, tải lại)
- AC-4: `tsa-topic-source.test.tsx` (mới), `WA tsa-topic-source`
- AC-5: `tsa-payload-science.test.tsx` (mới), `WA tsa-payload-science`; `E2E tsa-science-form.spec.ts` bàn phím và 390 px
- AC-6: `tsa-answer-quota-unit.test.tsx` (mới; năm cặp, hai chiều, đếm số lần bản nháp bước 2 đổi, so sâu thân `PUT`), `WA tsa-answer-quota-unit`; `E2E tsa-science-form.spec.ts` ca Hóa Hủy rồi Áp dụng, lưu, tải lại
- Hồi quy: `WA subject-matrix-limits`, `WA hsa-enforcement`, `WA subject-quota-tables`, `WA topic-quota`, `WA subject-form-unsaved`
- Rủi ro: đỏ trước ở AC-2, AC-6; nhập 0,1 % và 0 %; 20 và 21 dòng chuyên đề
- Thứ tự với cạnh mềm (P10-8): T15 chỉ dùng hợp đồng điểm cắm của T9 cho phần của mình; nhập "Ít nhất 10 %" của Hóa kiểm bằng trình sửa của T15, không cần T13. Phần ma trận môn Khoa học dùng vùng soạn `matrix-unit` của T13 và E2E lưu bằng `PUT` thật (luật T6, mẫu T8): trước `worker_done` phải rebase lên đầu `integration/tsa` đã có T6, T8, T13 và chạy lại `E2E tsa-science-form.spec.ts`, `WA tsa-matrix-unit`; T13 chưa vào thì T15 chờ, không nộp. Ca kết hợp T13 + T15 trên cùng màn chạy lại ở cổng wave 3
- Dữ liệu: fixture TSA của T9
- Không kiểm: nguồn câu

**Thiết kế:** R-5, R-6.

## T16 · Web học viên: ghi chú, nhãn, danh sách dự phòng

**Đặc tả:** R-1, R-7, R-11, R-13, R-14 (tên dạng); AC-3, AC-40, AC-41, AC-53, AC-63, AC-74, AC-89 (thẻ, chuẩn bị); P-15.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Chỉ đọc `scoringPresentation`; không rẽ nhánh theo mã kỳ ở trình làm bài.

**Sản phẩm:**

- Thẻ bài hiện thang và từng phần (tên, số câu, phút) khi phản hồi có `maxPoints`, `parts`; không có thì như hôm nay. `DEFAULT_EXAM_KINDS` có TSA; màn chuẩn bị ba phần, hai ghi chú; nhãn "Kéo thả" và ghi chú trọn câu ở làm bài, xem lại, làm thử; xem lại không hiện điểm lẻ của câu chấm trọn; điểm môn Khoa học ở kết quả.

**Phạm vi sửa:** `apps/web-student/src/features/{storefront,attempt-prepare,attempt-player,attempt-result,attempt-review}/**` (trừ phần của T12 trong `attempt-prepare/preparing-screen*`), `packages/ui/src/question/{true-false,matching*,question-frame,review-table}.tsx`, `apps/web-admin/src/features/exams/trial/**` (nhãn), messages, kiểm thử.

**Ngoài phạm vi:** máy chủ (dữ liệu thẻ do T5 cấp), thao tác kéo thả.

**Nghiệm thu:**

- AC-1: bộ lọc trang chủ có TSA theo ngôn ngữ và ở danh sách dự phòng (TSA AC 3).
- AC-2: màn chuẩn bị bài FULL, PART, SUBJECT đúng số của chính bài và hai ghi chú, vi và en (TSA AC 53).
- AC-3: câu Ghép đôi của TSA mang nhãn "Kéo thả", của V-SAT mang "Ghép đôi" (TSA AC 74); câu Đúng/Sai và Kéo thả của TSA có ghi chú, kỳ khác không có.
- AC-4: kết quả hiện ba điểm môn Khoa học; xem lại không có điểm theo mệnh đề, theo cặp.
- AC-5: không chuỗi lẫn ngôn ngữ ở chuẩn bị, làm bài, kết quả, xem lại, sáng và tối (TSA AC 63); phản hồi thiếu `scoringPresentation` thì hiện như hôm nay.
- AC-6: thẻ bài và màn chuẩn bị hiện số của chính bài đã sửa: FULL Toán 39 câu, 55 phút → 99 câu, 145 phút; `TSA_PART_READING` 20 câu, 30 phút; `TSA_SUBJECT_HOA` 13 câu, 20 phút, thang 13 (TSA AC 40, 41, 89). Mỗi màn một fixture đúng DTO: thẻ dùng phản hồi danh sách thật của T5 (ba phạm vi, chiếu từ hàng phiên bản T5 dựng, T5 tiêu chí 6), chuẩn bị dùng phản hồi `AttemptPrepareResponse` ghi từ API prepare thật trên cùng hàng phiên bản (prepare đọc phiên bản qua SPI, không cần sinh đề); hai fixture cùng mã bài và cùng số, không chuyển kiểu từ thẻ sang chuẩn bị. Phần thẻ hiện thang và từng phần: (đỏ trước); phần tổng câu, tổng phút và màn chuẩn bị có thể xanh sẵn, giữ biên nhận trước và sau

**Ảnh hưởng ngoài task:**

- Kết quả và xem lại của 9 kỳ → `WS result-view`, `WS review-view`, `UI review` không sửa assert cũ [owner: T16]
- Làm thử ở web quản trị → `WA trial-paper` [owner: T16]
- Thẻ bài của 9 kỳ (không có khóa mới) → `WS product-card` không sửa assert [owner: T16]
- Trang chủ → `WS catalog-section`, `E2E storefront.spec.ts` [owner: T16]

**Kiểm thử:**

- AC-1: `catalog-section.test.tsx` ca TSA, `WS catalog-section`
- AC-2: `prepare-tsa.test.tsx` (mới), `WS prepare-tsa`
- AC-3: `matching-label.test.tsx` (mới), `true-false.test.tsx` ca ghi chú, `UI matching-label` và `UI true-false`
- AC-4: `result-tsa.test.tsx`, `review-tsa.test.tsx` (mới), `WS result-tsa` và `WS review-tsa`
- AC-5: `attempt-tsa-visual.spec.ts` (mới, ma trận ngôn ngữ và giao diện), `E2E attempt-tsa-visual.spec.ts`
- AC-6: `product-card-tsa.test.tsx` (mới), `prepare-tsa.test.tsx`, `WS product-card-tsa` và `WS prepare-tsa`; `E2E qa-tsa-journey.spec.ts` ở QA1 xác nhận với API thật
- Hồi quy: `WS result-view`, `WS review-view`, `WA trial-paper`, `E2E storefront.spec.ts`, `E2E attempt-hsca-vsat-visual.spec.ts`
- Rủi ro: đỏ trước ở AC-6; nhãn dài ở 320 px, cỡ chữ 200 %
- Dữ liệu: phản hồi giả có và không có trường mới
- Không kiểm: app

**Thiết kế:** R-7, R-11; `DESIGN.md`.

## T17 · Bước 4, xem trước và thông tin bán ở web quản trị

**Đặc tả:** R-10, R-5 (số thực tế), R-4 (nhãn kỹ năng); AC-27, AC-49, AC-50, AC-51, AC-89 (dải ở xem trước), AC-103 (hàng tối thiểu ở xem trước).

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Ánh xạ `target` của T11 sang đích điều hướng của `navigation.ts` (T9), gồm dòng chuyên đề và vị trí câu con.

**Sản phẩm:**

- Bước 4 hiện và điều hướng lỗi mới; xem trước có dải câu, đồng hồ từng phần, nhãn kỹ năng, bảng chuyên đề mục tiêu / thực tế, "Sinh đề khác"; hai trạng thái "Cấu trúc hợp lệ" và "Thông tin bán còn n lỗi"; hàng tuân thủ chỉ tiêu dạng so theo `operator` của phản hồi (B9 W13); `mapPreviewSubject` giữ `key`, `operator` của hàng `paper.subjects` để hàng dự phòng của `mergeSubjectQuotasIntoCompliance` có cùng khóa và toán tử; nhãn hàng dựng từ dạng và định dạng giải mã từ `key`, không dùng `key` làm khóa dịch (P10-7).

**Phạm vi sửa:** `apps/web-admin/src/features/exams/components/{exam-review-*,exam-preview-*}.tsx`, `review-api.ts`, `review-types.ts`, `review-compliance.ts`, `messages` nhánh `exams.tsa.check`, kiểm thử, `e2e/tests/tsa-preview.spec.ts`.

**Ngoài phạm vi:** máy chủ, trình làm thử.

**Nghiệm thu:**

- AC-1: 2 lỗi Toán và 1 lỗi Hóa: "3 lỗi", ba dòng, mỗi dòng mở đúng môn và dòng (TSA AC 51); lỗi dòng chuyên đề mở đúng dòng.
- AC-2: chuyển qua lại ba phần giữ nguyên câu; "Sinh đề khác" đúng một lần gọi với hạt mới; hai hạt đã biết cho hai đề khác nhau (TSA AC 50).
- AC-3: bài đủ nguồn, thiếu giá: xem trước mở, nhãn "Đề xem trước", Công bố khóa và dẫn tới lỗi giá; lượt và lịch sử học viên không đổi (TSA AC 49).
- AC-4: dòng Chỉ đối chiếu "Động lượng" hiện 0/1 (TSA AC 27); nhãn kỹ năng cạnh từng câu con Đọc hiểu.
- AC-5: bài FULL 39 câu Toán: xem trước đánh số 1–39, 40–59, 60–73, 74–86, 87–99; xem trước và bước 4 hiện 99 câu, 145 phút, phần Toán 39 câu · 55 phút (TSA AC 89). Có thể xanh sẵn; giữ biên nhận trước và sau, kèm kiểm độ nhạy.
- AC-6: hàng chỉ tiêu dạng ở xem trước (P9-1, P10-5; B9 W13), qua `mapCompliance`, `mapPreviewSubject` và `mergeSubjectQuotasIntoCompliance` tới DOM. Nguồn dữ liệu tách rõ: (a) **phản hồi thật dương** của T11 tiêu chí 8 (a): hàng `operator = AT_LEAST` cần 2, thực tế 3: đạt, không có trong tập lệch, không cảnh báo bắt buộc; hàng từ `compliance` và hàng từ `paper.subjects` cùng khóa `ANSWER_TYPE:<key>` hiện một hàng; (b) **biến thể dựng tay**, ghi rõ trong tên ca là dựng tay vì bộ giải không bao giờ trả đề hợp lệ như vậy: hàng `AT_LEAST` cần 2 thực tế 1: thiếu; hàng không có `operator` cần 2 thực tế 3: lệch như hôm nay (bản gốc cho cả ba là `REQUIRED_DEVIATION`, spike E-W1); (c) **nhánh dự phòng thật sự chạy**: `paper.subjects[].answerQuotas` có hàng `AT_LEAST` mà `compliance` **không** có hàng cùng khóa (dựng tay): hàng dự phòng được tạo với `criterion = ANSWER_TYPE:<key>` và chép `operator`, nên cần 2 thực tế 3 vẫn đạt (hôm nay hàng dự phòng không có toán tử, `exam-preview-compliance.tsx:43`–`:71`). Bài 9 kỳ: cùng màn như trước. (đỏ trước)
- AC-7: nhãn hàng chỉ tiêu dạng theo khóa (P10-7; B1 "Khóa của mục"): hai hàng `SHORT_ANSWER{INTEGER}` và `SHORT_ANSWER{DECIMAL}` (hai mục cùng dạng tập rời) hiện hai hàng riêng, không gộp; nhãn ghép từ tên dạng và tên định dạng (vi: "Trả lời ngắn · Số nguyên", en tương ứng), không hiện khóa dịch thô như `questionType.SHORT_ANSWER{INTEGER}` (hôm nay `exam-preview-compliance.tsx:151` tra `questionType.${ref.code}`), ở cả vi và en; hàng không tập vẫn nhãn như hôm nay. `mapCheckSubject` (`review-api.ts:312`–`:328`, gộp về `answerType`) không có thành phần giao diện nào đọc ở `0a118dd2` nên không đổi; task nào thêm chỗ đọc thì phải giữ `key`. (đỏ trước)

**Ảnh hưởng ngoài task:**

- Bước 4 và xem trước của 9 kỳ → `WA review-`, `WA preview-`, `WA exam-preview-paper`, `E2E exam-preview-nine-kinds.spec.ts` [owner: T17]
- Trang lỗi thông tin bán (`listing-check-group`) → `WA listing-check` [owner: T17]

**Kiểm thử:**

- AC-1: `review-tsa.test.tsx` (mới), `WA review-tsa`
- AC-2: `tsa-preview.spec.ts` (mới, đếm yêu cầu, tiêm hạt), `E2E tsa-preview.spec.ts`
- AC-3: `tsa-preview.spec.ts` ca thiếu giá, đối chiếu CSDL lượt và lịch sử, `E2E tsa-preview.spec.ts`
- AC-4: `preview-tsa.test.tsx` (mới), `WA preview-tsa`
- AC-5: `preview-tsa.test.tsx` ca 39 và `tsa-preview.spec.ts` ca 39, `WA preview-tsa`, `E2E tsa-preview.spec.ts`
- AC-6: `preview-answer-quota-operator.test.tsx` (mới; fixture phản hồi dương ghi từ `TsaPreviewComplianceIT`; biến thể dựng tay đặt tên `handBuilt*`; ca nhánh dự phòng; ca 9 kỳ), `WA preview-answer-quota-operator`
- AC-7: `preview-answer-quota-labels.test.tsx` (mới; vi và en, hai hàng cùng dạng tập rời), `WA preview-answer-quota-labels`
- Hồi quy: `WA review-`, `WA preview-`, `WA listing-check`, `E2E exam-preview-nine-kinds.spec.ts`
- Rủi ro: bấm "Sinh đề khác" hai lần nhanh; phiên xem trước hết hạn
- Dữ liệu: bộ nguồn `TsaSourceFixture` nạp qua SQL của E2E
- Không kiểm: hiệu năng

**Thiết kế:** R-10; `DESIGN.md`.

## T18 · Bộ nguồn dev, sinh đề và lượt thi TSA đầu cuối ở máy chủ

**Đặc tả:** R-8, R-10, R-11; AC-10, AC-13 (gồm biến thể tỷ lệ thập phân, AC-97), AC-19, AC-20, AC-37, AC-40, AC-41, AC-54, AC-55, AC-56, AC-59, AC-83, AC-89, AC-103, AC-105; mục 9 hiệu năng.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Không kiểu mới; `published-exam-set.json` có bài `TSA_FULL`, `TSA_PART_READING`, `TSA_SUBJECT_HOA`.

**Sản phẩm:**

- Nguồn câu dev cho mọi ô phụ lục A, B (chùm trải lớp ở Hóa, Sinh; câu con Đọc hiểu gắn mã nhánh), bài TSA dev đã công bố và bán; IT sinh đề, lượt thi, số thật.

**Phạm vi sửa:** `questionbank/devdata/**`, `exam/devdata/**`, `resources/devdata/published-exam-set.json`, `db/devdata/R__*.sql` (chỉ thêm; thêm TSA vào khối 9b của `R__seed_catalog_dev_data.sql`, đã đổi ở #299, thì chạy `BE-IT ExamKindSeedUpgradeIT`), `backend/src/test/java/vn/unicom/thi360/{exam,attempt}/tsa/**`, `e2e/tests/helpers/**`, `e2e/tests/published-exam-set.spec.ts`.

**Ngoài phạm vi:** sửa mã sản phẩm ngoài devdata (lỗi trả về task chủ).

**Nghiệm thu:**

- AC-1: bài TSA FULL từ mẫu trên bộ nguồn dev: kiểm toàn bài đạt (ba môn Khoa học mang danh sách `COUNT` "Trả lời ngắn: Ít nhất 1" của mẫu, `ĐT:255`, không có `ANSWER_QUOTA_TOTAL_MISMATCH` hay `ANSWER_QUOTA_DUPLICATE`, B9 K3, K6; hàng kiểm của mỗi môn Khoa học có `achieved` bằng số câu **số** (định dạng `INTEGER`, `DECIMAL`, `FRACTION`, kể cả câu con) do bộ đọc độc lập đếm trên đề của đường, không chỉ "không có mã lỗi"), công bố được, 20 hạt giống cho 100 câu thỏa mọi điều kiện (kiểm độc lập bằng bộ đọc đề, không dùng mã của bộ giải); lần chậm nhất < 10 giây; kiểm < 15 giây. Rút nguồn một ô thì kiểm toàn bài báo thiếu đúng ô đó (assert âm, phải xanh). (đỏ trước: SHA gốc của lane chưa có bài TSA dev)
- AC-2: TSA AC 10, 19, 20, 105 qua CSDL với danh sách hạt giống cố định.
- AC-3: lượt `PER_PART` ba phần: TSA AC 54, 55, 56, 59 (đồng hồ giả, hai phiên, hết giờ từng phần, tự nộp); TSA AC 37.
- AC-4: bài theo phần, theo môn và FULL đã sửa: TSA AC 40, 41, 89 (dải 1–39, 40–59, 60–73, 74–86, 87–99 ở đề của lượt thật), gồm công bố lại với phần Toán 50 phút: lượt đang làm vẫn 55 phút, lượt mới 50 phút. Sau công bố thật, API danh sách và chi tiết thẻ cho cùng số câu, phút, `maxPoints`, từng phần và số theo dạng như T5 tiêu chí 6, 8 (đầu cuối của phần T5 kiểm trên hàng phiên bản ghi tay).
- AC-5: hai lượt của hai học viên song song không lẫn câu, đồng hồ, điểm; học viên khác không đọc được đề.
- AC-6: bài dev của 9 kỳ vẫn kiểm đạt, sinh được, và bộ đối chứng của T0 vẫn bằng bản chụp. (xanh trước)
- AC-7: TSA AC 13 đầu cuối: bài 40 → 10 chỉ Hàm số, lớp 2/3/5, độ khó 1/4/4/1, dòng 6/3/1, bộ nguồn có câu bẫy ngoài nhánh; sinh 20 hạt giống: đúng 10 câu đánh số 1–10, đúng 6/3/1, mọi câu thuộc nhánh Hàm số, không còn ràng buộc vị trí của FULL. Biến thể theo tỷ lệ của cùng bài (TSA AC 13 "hoặc theo tỷ lệ", D-22; P7-2): ma trận môn theo tỷ lệ, lớp 20 / 30 / 50 %, độ khó 12,5 / 37,5 / 37,5 / 12,5 % (1,25; 3,75; 3,75; 1,25 → phần nguyên 1/3/3/1, dư 2 cho hai mục 3,75): kiểm toàn bài đạt, không `MATRIX_NON_INTEGER`, R-16 tính trên số quy đổi (B9 K12, U2); ma trận vào bộ giải ở đường kiểm và đường sinh với **một** đơn vị `COUNT` cho cả hai chiều, chiều lớp nguyên cũng là 2 / 3 / 5 chứ không giữ 20 / 30 / 50 (quyết định theo từng ma trận, P8-3, B9 G3); công bố thật tạo được hàng phiên bản; `config.resolvedQuotas` đã lưu của môn ghi lớp 2 / 3 / 5, độ khó 1 / 4 / 4 / 1 (từng ô); 20 hạt giống cho đúng lớp 2/3/5, độ khó 1/4/4/1. Vế kiểm, công bố của ca nhạy T6 tiêu chí 2 (P10-8): Toán mục tiêu 40, ma trận độ khó mức môn 10 / 17,5 / 60 / 12,5 % (Thông hiểu 7), dòng đã chia Thông hiểu 7: kiểm không báo R-16, công bố thật được; cùng bài với dòng chia 8 ghi thẳng bằng `jdbc` (vượt cổng `PUT`): kiểm báo R-16 tại mức Thông hiểu, công bố bị chặn (B9 K12, U2).
- AC-8: TSA AC 83, 103 đầu cuối trên bài `SUBJECT_HOA` 13 câu, mỗi danh sách là một bài: kiểm toàn bài `VALID` (không `PERCENT_TOTAL_INVALID`, `ANSWER_QUOTA_TOTAL_MISMATCH`, B9 K6), công bố thật được (B9 U1), rồi sinh 20 hạt giống. Bộ nguồn có cả câu Trả lời ngắn `TEXT` và không định dạng, nên đếm theo dạng và đếm theo tập định dạng cho số khác nhau (P9-2); bộ đọc độc lập đọc `answer_format` của từng câu đánh số. "Một lựa chọn: Đúng 50 %" + "Trả lời ngắn {INTEGER, DECIMAL, FRACTION}: Ít nhất 10 %": `config.resolvedQuotas` ghi 7 và 2 kèm toán tử và tập, mọi đề có đúng 7 câu Một lựa chọn và ≥ 2 câu số; "Đúng 35 %" + "Đúng/Sai: Đúng 35 %" + "Ít nhất 10 %": `resolvedQuotas` 5 / 4 / 2 kèm toán tử, đề đúng 5 / 4 và ≥ 2, đảo thứ tự hai mục "Đúng" cho 4 / 5; `COUNT` "Đúng 10" + "Ít nhất 1": đề đúng 10 và ≥ 1. Danh sách trộn sinh được chỉ khi lấy một dạng không khai thì vẫn sinh được.

**Ảnh hưởng ngoài task:**

- Dữ liệu dev dùng ở E2E khác (số câu, danh sách bài) → `E2E published-exam-set.spec.ts`, `BE-IT PublishedExamSetIT,PublishedExamSetProfileIT,SampleQuestionCoverageIT,DevQuestionSampleDataIT` [owner: T18]
- Danh sách cửa hàng (thêm bài TSA) → `E2E storefront.spec.ts` [owner: T18]
- Thời gian khởi động dữ liệu dev → đo trước, sau; tăng quá 20 % thì báo [owner: T18]

**Kiểm thử:**

- AC-1: `TsaPublishedExamIT` (mới, kèm bộ đọc độc lập), `BE-IT TsaPublishedExamIT` và `PERF-IT TsaGenerationPerfIT,TsaCheckPerfIT`
- AC-2: `TsaSeedsIT` (mới), `BE-IT TsaSeedsIT`
- AC-3: `TsaAttemptFlowIT` (mới), `BE-IT TsaAttemptFlowIT`
- AC-4: `TsaScopesIT` (mới), `BE-IT TsaScopesIT`
- AC-5: `TsaAttemptFlowIT` ca song song, `MeApiIdorIT` ca TSA; `BE-IT TsaAttemptFlowIT,MeApiIdorIT`
- AC-6: `BE-IT PublishedExamSetIT,PublishedExamSetProfileIT,PaperSeedStabilityIT,CheckResultStabilityIT`
- AC-7: `TsaTopicExamIT` (mới; gồm ca biến thể tỷ lệ: kiểm, công bố, đọc `config` của hàng phiên bản, sinh đề; ca nhạy R-16 17,5 %), `BE-IT TsaTopicExamIT`
- AC-8: `TsaMixedQuotaGenerationIT` (mới; kiểm, công bố thật, đọc `config` của hàng phiên bản, sinh đề), `BE-IT TsaMixedQuotaGenerationIT`
- Hồi quy: `BE-IT SampleQuestionCoverageIT,DevQuestionSampleDataIT,AttemptFlowIT,AttemptTimingIT`, `E2E published-exam-set.spec.ts`, `E2E storefront.spec.ts`
- Rủi ro: đỏ trước ở AC-1, AC-7 (biến thể tỷ lệ), AC-8; nạp dữ liệu dev hai lần; hai phiên cùng lượt ở ranh giới hết giờ
- Dữ liệu: bộ nguồn dev; đồng hồ giả
- Không kiểm: giao diện

**Thiết kế:** R-5 "cách đóng chùm thỏa mẫu".

## T19 · Tài liệu

**Đặc tả:** R-13; mục 7 dòng "Chuỗi và tài liệu"; D-12.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Không mã; bảng mã lỗi và trường mới chép từ nguồn đã merge.

**Sản phẩm:**

- `PRD.md`, `ARCHITECTURE.md` (10 kỳ, `structure_rules`), `DESIGN.md` 5.14 và mục kéo thả, BE spec (mã kỳ, mã lỗi, trường), LT mục 8 dòng 381 và đặc tả app R-126, A-52 (ghi chú thay thế, trỏ TSA R-14), hướng dẫn soạn chùm TSA (R-5) trong `docs/`.

**Phạm vi sửa:** `PRD.md`, `ARCHITECTURE.md`, `DESIGN.md`, `docs/specs/2026-11-16-be-pbi-03-04.md`, `docs/specs/2026-11-16-luot-thi-pbi-10-13.md`, `docs/specs/2026-11-26-app-hoc-vien-cong-thi.md` (nếu đã có trên nhánh), `docs/huong-dan-soan-cau-tsa.md` (mới).

**Ngoài phạm vi:** nội dung đặc tả TSA, hành vi mã.

**Nghiệm thu:**

- AC-1: không còn chỗ nào nói "9 kỳ" mà nghĩa là mọi kỳ; mã lỗi, trường, tên lớp trong tài liệu tồn tại trong mã trên nhánh tích hợp.
- AC-2: LT và đặc tả app nêu đúng phần bị thay, không xóa yêu cầu bàn phím và trình đọc màn hình.

**Ảnh hưởng ngoài task:**

- none: chỉ tài liệu; đã tìm "9 kỳ", "chín kỳ", `EXAM_KINDS`, "Ghép đôi" trong `*.md` toàn kho.

**Kiểm thử:**

- AC-1: script tìm định danh trong tài liệu rồi đối chiếu mã, `grep -rnE "9 kỳ|chín kỳ" PRD.md ARCHITECTURE.md DESIGN.md docs/specs` và duyệt từng dòng còn lại
- AC-2: review tài liệu độc lập so với R-14
- Không kiểm: không có mã

**Thiết kế:** không. Trước khi sửa, đọc bản trên `develop` mới nhất của `DESIGN.md` 5.14, FTM R-16 đến R-18 và `docs/specs/2026-11-16-be-pbi-03-04.md` dòng 519 (tên H-SCA, #299).

## QA1 · Nghiệm thu web và máy chủ, PR 1

**Đặc tả:** mọi R và AC trừ AC-61, AC-76.

**Chủ lane:** advisor

**Cấu trúc dữ liệu:**

- Báo cáo `qa-report.md` phần 1: bảng AC → bằng chứng trên SHA cuối của `integration/tsa`.

**Sản phẩm:**

- E2E mười kỳ, hành trình TSA đầu cuối, rà hình, báo cáo QA, PR 1 mở hoặc sẵn sàng mở.

**Phạm vi sửa:** `e2e/tests/**`, tài liệu QA trong thư mục đợt chạy. Không mã sản phẩm.

**Ngoài phạm vi:** app, sửa lỗi sản phẩm (trả task sửa).

**Nghiệm thu:**

- AC-1: mọi AC của đặc tả trừ 61, 76 có bằng chứng trên SHA cuối, gồm TSA AC 60, 62, 63.
- AC-2: hành trình có bài đã sửa (Toán 39 câu, 55 phút; `SUBJECT_HOA`) và bài Toán 40 → 10: tổng quan, thẻ, chuẩn bị, dải câu ở xem trước và lượt đều là số của chính bài, cặp API danh sách thẻ và API chuẩn bị gọi trên cùng bài thật cho cùng số; tên TSA đổi ở danh mục hiện ở bước 1. Hành trình mẫu: tạo bài từ 9 mẫu, sửa, kiểm, xem trước, công bố, học viên mua, làm ba phần, hết giờ, kết quả, xem lại, trên máy chủ thật.
- AC-3: mọi dòng Ảnh hưởng của T0–T19 xanh trên SHA cuối; `BE-ALL`, `WEB-ALL`, toàn bộ E2E xanh.
- AC-4: ma trận hình vi/en × sáng/tối × 390/1280 px cho mọi màn mới; rà nhãn lẫn ngôn ngữ; một lượt NVDA cho kéo thả.
- AC-5: migration chạy trên bản sao lược đồ có dữ liệu như demo (bài 9 kỳ, 6.515 nút) và trên CSDL trống; so kết quả kiểm, đề, điểm của bài cũ với bộ đối chứng của T0 chạy song đôi trên SHA đối chứng và SHA cuối, đủ 9 kỳ.
- AC-6: người thiếu quyền, học viên và khách không gọi được endpoint quản trị với bài TSA; không rò đáp án trong phản hồi lượt.

**Ảnh hưởng ngoài task:**

- none: chỉ kiểm thử và tài liệu; đã tìm mọi nơi nhập `e2e/tests/helpers`, chạy lại toàn bộ E2E.

**Kiểm thử:**

- AC-1: đi từng AC, `verify-evidence.mjs` trên gói QA, so khóa i18n bằng `messages.test.ts` của hai ứng dụng web (`WA messages`, `WS messages`), kiểu `ui-strings.ts` (`WEB-ALL`) và `MessagesParityTest` của máy chủ (`BE-UT MessagesParityTest`, QA1 tạo nếu chưa có)
- AC-2: `E2E qa-tsa-journey.spec.ts` (mới, gồm bài đã sửa và đổi tên) và `E2E qa-nine-kinds.spec.ts` (mười kỳ)
- AC-3: `BE-ALL`, `PERF-UT TsaSolverPerfTest,FlexibleSetPerfTest,MapidCapPerfTest,PaperSolverPerfTest`, `PERF-IT TsaGenerationPerfIT,TsaCheckPerfIT,PaperGenerationPerfIT,ExamCheckPerfIT`, `WEB-ALL`, `pnpm --filter @thi360/e2e test` trên cloud runner
- AC-4: `E2E qa-tsa-visual.spec.ts` (mới) và rà ảnh bằng mắt
- AC-5: ở `Q`: `BE-IT TsaKindMigrationIT,StructureByteStabilityIT,PaperSeedStabilityIT,CheckResultStabilityIT,GradingStabilityIT,TopicQuotaLimitIT` và `BE-UT SolverSeedStabilityTest`; ở `H` (checkout sạch, chỉ đọc, SHA-256 khớp `run-manifest.json`): cùng các lớp đó trừ `TsaKindMigrationIT`
- AC-6: `BE-IT StudentApiForbiddenKeysIT,MeApiIdorIT`, `E2E rbac.spec.ts`
- Rủi ro: đỏ trước không áp (không có mã mới); ca nào từng đỏ chập chờn chạy lại 10 lần và ghi sổ
- Không kiểm: tải đồng thời lớn (không có yêu cầu trong đặc tả)

**Thiết kế:** không.

## A1 · Hợp đồng app và cổng 2

**Đặc tả:** R-12; AC-60 (phần lượt thi, sau `G-2820`; phần đã xuất ở T12), AC-61; chuẩn bị AC-76.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Fixture TSA cùng lược đồ fixture đang có; không sửa fixture cũ.

**Sản phẩm:**

- Ghim revision hợp đồng `UNI-2820`; fixture danh sách bài, trạng thái lượt, kết quả của TSA và HSA dựng từ một bộ dữ liệu; hợp đồng đọc trường tùy chọn; hai khung kéo thả trong `docs/design/app-hoc-vien/{A,I}-Q-Matching.dc.html`.

**Phạm vi sửa:** theo danh sách cho phép: `contracts/mobile/**` (chỉ thêm tệp; `api/index.json` chỉ **thêm mục** cho fixture mới, mục cũ giữ nguyên nội dung và thứ tự; `openapi-mobile.json` được sinh lại, chỉ thêm trường tùy chọn); `docs/design/app-hoc-vien/{A-Q-Matching,I-Q-Matching}.dc.html` (sửa). `apps/ios/Thi360/Core/Network/OpenAPI/openapi.json` là liên kết (mode 120000) tới tệp trên: giữ liên kết, không sửa, không thay bằng bản sao. Cùng kiểm thử hợp đồng backend.

**Ngoài phạm vi:** mã màn hình app.

**Điều kiện mở:** ghi mode và đích của liên kết iOS ở `APP_BASE` và ở SHA ghép; lệch thì dừng. `integration/tsa-app` đã tạo theo Phần A mục A1. Trên SHA app đã ghim (`APP_BASE`, commit của `G-2820`, ghi trong `run-manifest.json`): `AND-UT` và `IOS-T <iPhone> Thi360Tests` xanh. Trên SHA vừa ghép: cùng các bộ đó xanh, gồm cả phép so byte schema iOS (qua liên kết nên đổi tệp đích không làm lệch); đỏ thì điều tra, không có ngoại lệ.

**Nghiệm thu:**

- AC-1: ba phản hồi của bài TSA và HSA qua bộ kiểm lược đồ thật của hợp đồng đã ghim (TSA AC 61). (đỏ trước: fixture thiếu trường bắt buộc phải đỏ)
- AC-2: fixture cũ và mục cũ của `api/index.json` không đổi một byte; mỗi fixture mới có mục đúng `operationId`, biến thể và được bộ giải mã của cả hai nền tảng đếm; `git diff --name-status <merge-base của task>..HEAD` chỉ nằm trong danh sách cho phép; so `openapi-mobile.json` có cấu trúc: không bỏ trường, không đổi kiểu, không trường bắt buộc mới, không enum mới, gồm `shortage` ở start, state và `scoringPresentation` ở prepare, state, result, review: có mặt, không bắt buộc (bằng chứng TSA AC 60 cho lượt thi, xem T12 tiêu chí 5); liên kết iOS vẫn mode 120000, cùng đích như ở `APP_BASE`; app hiện tại giải mã được fixture TSA.
- AC-3: thiết kế kéo thả hai nền tảng có điện thoại và tablet, sáng và tối, trạng thái khóa, đã được Orchestrator đưa người duyệt thiết kế của đợt app xem.
- AC-4: sau `G-2820`, chạy `MobileOpenApiExportIT` trên `integration/tsa-app`, chép kết quả vào `contracts/mobile/openapi-mobile.json`, so có cấu trúc với `APP_BASE`: `ProductCard.maxPoints`, `ProductCard.parts` có mặt, không bắt buộc; fixture danh sách thẻ TSA có hai trường này giải mã được ở Android và iOS.

**Ảnh hưởng ngoài task:**

- Kiểm thử giải mã của Android, iOS đọc `contracts/mobile/**` → `AND-UT`, `IOS-ALL` phần `Thi360Tests` [owner: A1]
- Máy chủ xuất hợp đồng → `BE-IT MobileOpenApiExportIT,MobileContractFixturesIT` [owner: A1]

**Kiểm thử:**

- AC-1: `TsaMobileContractIT` (mới), `BE-IT TsaMobileContractIT`
- AC-2: `git diff --name-status $(git merge-base origin/integration/tsa-app HEAD)..HEAD` và `MobileContractCompatTest`, `BE-UT MobileContractCompatTest`; `AND-UT`, `IOS-T <iPhone> Thi360Tests/ContractFixturesTests`
- AC-3: ảnh khung thiết kế trong báo cáo lane
- AC-4: `TsaMobileContractIT` ca `ProductCard`, `BE-IT TsaMobileContractIT,MobileOpenApiExportIT`, và `AND-UT`, `IOS-T <iPhone> Thi360Tests/ContractFixturesTests`
- Hồi quy: `BE-IT MobileOpenApiExportIT,MobileContractFixturesIT`
- Rủi ro: đỏ trước ở AC-1; app bản cũ không đọc `scoringPresentation`, `shortage` vẫn giải mã được
- Dữ liệu: fixture sinh từ IT
- Không kiểm: màn hình

**Thiết kế:** `docs/specs/2026-11-26-app-hoc-vien-cong-thi.md`.

## AND · Kéo thả Ghép đôi trên Android

**Đặc tả:** R-14; AC-76.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `MatchingReducer.kt` cùng sự kiện và bộ ca với B1.

**Sản phẩm:**

- `MatchingQuestionView.kt` kéo thả, bấm hai lượt, thao tác TalkBack (hành động tùy chỉnh thay bàn phím), điện thoại và tablet, khóa.

**Phạm vi sửa:** `apps/android/app/src/main/java/vn/unicom/thi360/feature/question/**`, tài nguyên chuỗi vi và en, `apps/android/app/src/{test,androidTest}/**/feature/question/**`, `apps/android/app/build.gradle.kts` (chỉ khai báo thư mục fixture `contracts/question`).

**Ngoài phạm vi:** loại câu khác, mạng, bảng xem lại, iOS.

**Nghiệm thu:**

- AC-1: mọi ca `matching-drag-cases.json` xanh (TSA AC 64, 65, 66, 67, 95). (đỏ trước)
- AC-2: kéo, giữ 150 ms, bấm hai lượt, TalkBack đúng TSA AC 68, 69; vật kéo trên màn cuộn không tranh cuộn.
- AC-3: khóa giữa thao tác, hết giờ, bị tiếp quản: không gửi lưu (TSA AC 72, 96). (đỏ trước)
- AC-4: cỡ chữ 200 %, bề rộng 320 dp, tablet, sáng và tối, công thức và ảnh (TSA AC 70, 71); mục tiêu chạm ≥ 48 dp.
- AC-5: giá trị gửi bằng giao diện ô chọn cũ; xoay màn, tiến trình bị hệ thống dọn rồi mở lại giữ đúng trạng thái đã lưu.

**Ảnh hưởng ngoài task:**

- Màn làm bài và hàng đợi lưu của app → `MatchingQuestionTest`, `ReviewTrueFalseMatchingTest` và bộ kiểm thử `feature/attempt` [owner: AND]
- Bảng xem lại → `ReviewTrueFalseMatchingTest` không sửa [owner: AND]

**Kiểm thử:**

- AC-1: `MatchingReducerTest` (đọc JSON), `cd apps/android && ./gradlew :app:testDevDebugUnitTest --tests '*MatchingReducerTest'`
- AC-2: `MatchingDragTest` (androidTest, cử chỉ và semantics), `AND-DEV vn.unicom.thi360.feature.question.MatchingDragTest`
- AC-3: `MatchingDragTest` ca khóa, đếm lệnh lưu, `AND-DEV vn.unicom.thi360.feature.question.MatchingDragTest`
- AC-4: `MatchingLayoutTest` (androidTest), `AND-DEV vn.unicom.thi360.feature.question.MatchingLayoutTest`, ảnh màn điện thoại và tablet
- AC-5: `MatchingQuestionTest` ca giá trị (Robolectric dưới `src/test`), `cd apps/android && ./gradlew :app:testDevDebugUnitTest --tests '*MatchingQuestionTest'`; vòng đời: `MatchingRestoreTest` (mới, androidTest: xoay màn, dựng lại Activity), `AND-DEV vn.unicom.thi360.feature.question.MatchingRestoreTest`
- Hồi quy: `AND-ALL`
- Rủi ro: đỏ trước ở AC-1, AC-3; hai ngón tay cùng lúc
- Dữ liệu: fixture `contracts/mobile/api/attempts-*.json`; emulator riêng (không `emulator-5554`)
- Không kiểm: thiết bị thật ngoài một lượt ở QA

**Thiết kế:** `docs/design/app-hoc-vien/A-Q-Matching.dc.html` (A1).

## IOS · Kéo thả Ghép đôi trên iOS

**Đặc tả:** R-14; AC-76.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `MatchingReducer.swift` cùng sự kiện và bộ ca với B1.

**Sản phẩm:**

- `MatchingQuestionView.swift` kéo thả, bấm hai lượt, thao tác VoiceOver, iPhone và iPad, khóa.

**Phạm vi sửa:** `apps/ios/Thi360/Features/Question/**`, chuỗi vi và en, `apps/ios/Thi360Tests/Question/**`, `apps/ios/Thi360UITests/**`, `apps/ios/project.yml` (chỉ thêm thư mục `contracts/question` vào resources của `Thi360Tests`).

**Ngoài phạm vi:** loại câu khác, mạng, bảng xem lại, Android.

**Nghiệm thu:**

- AC-1: mọi ca `matching-drag-cases.json` xanh (TSA AC 64, 65, 66, 67, 95). (đỏ trước)
- AC-2: kéo, giữ 150 ms, bấm hai lượt, VoiceOver đúng TSA AC 68, 69.
- AC-3: khóa giữa thao tác, hết giờ, bị tiếp quản: không gửi lưu (TSA AC 72, 96). (đỏ trước)
- AC-4: Dynamic Type lớn nhất, iPhone nhỏ, iPad, sáng và tối, công thức và ảnh (TSA AC 70, 71); mục tiêu chạm ≥ 44 pt.
- AC-5: giá trị gửi bằng giao diện ô chọn cũ; vào nền rồi quay lại, xoay, giữ đúng trạng thái đã lưu.

**Ảnh hưởng ngoài task:**

- Màn làm bài và hàng đợi lưu của app → `MatchingQuestionTests`, bộ kiểm thử `Thi360Tests` phần lượt thi [owner: IOS]
- Bảng xem lại → `ReviewTrueFalseMatchingTests` không sửa [owner: IOS]

**Kiểm thử:**

- AC-1: `MatchingReducerTests` (đọc JSON), `IOS-T <iPhone> Thi360Tests/MatchingReducerTests`, `IOS-T <iPad> Thi360Tests/MatchingReducerTests`
- AC-2: `MatchingDragUITests`, `IOS-T <iPhone> Thi360UITests/MatchingDragUITests`, `IOS-T <iPad> Thi360UITests/MatchingDragUITests`
- AC-3: `MatchingDragUITests` ca khóa, đếm lệnh lưu, `IOS-T <iPhone> Thi360UITests/MatchingDragUITests`
- AC-4: `MatchingLayoutTests`, `IOS-T <iPhone> Thi360Tests/MatchingLayoutTests`, `IOS-T <iPad> Thi360Tests/MatchingLayoutTests`, ảnh iPhone và iPad
- AC-5: `MatchingQuestionTests` ca giá trị, ca khôi phục, `IOS-T <iPhone> Thi360Tests/MatchingQuestionTests`
- Hồi quy: `IOS-ALL`
- Rủi ro: đỏ trước ở AC-1, AC-3; đa chạm
- Dữ liệu: fixture `contracts/mobile/api/attempts-*.json`
- Không kiểm: thiết bị thật ngoài một lượt ở QA

**Thiết kế:** `docs/design/app-hoc-vien/I-Q-Matching.dc.html` (A1).

## QA · Nghiệm thu cuối và PR 2

**Đặc tả:** mọi R và AC; trọng tâm AC-61, AC-76.

**Chủ lane:** advisor

**Cấu trúc dữ liệu:**

- `qa-report.md` phần 2; sổ việc tồn, sổ kiểm thử chập chờn, sổ quyết định đã đóng.

**Sản phẩm:**

- Báo cáo QA cuối, `verify-evidence.mjs` và `audit-lanes.mjs` exit 0, PR 2 mở hoặc sẵn sàng mở.

**Điều kiện mở:** QA1 đạt ở SHA `Q`; `git merge-base --is-ancestor Q integration/tsa-app` trả 0 (Phần A mục A1).

**Phạm vi sửa:** tài liệu QA, kiểm thử.

**Ngoài phạm vi:** tính năng mới, merge, phát hành app.

**Nghiệm thu:**

- AC-1: TSA AC 61, 76 có bằng chứng trên SHA cuối của `integration/tsa-app`, trên điện thoại và tablet của hai nền tảng.
- AC-2: cùng một lượt TSA làm trên web, tiếp trên Android, rồi iOS: câu trả lời, đồng hồ, kết quả giống nhau.
- AC-3: bộ đầy đủ của máy chủ, web, Android, iOS xanh; mọi dòng Ảnh hưởng của A1, AND, IOS xanh; bằng chứng QA1 còn hiệu lực trên SHA mới (chạy lại phần có tệp đổi).
- AC-4: app bản trước khi có kéo thả (dựng từ `APP_BASE`) vẫn làm được bài TSA với máy chủ mới.
- AC-5: `tested_sha` bằng HEAD sẽ mở PR 2; nếu `develop` được merge sau QA thì chạy lại theo Phần A mục A1 trước khi mở.

**Ảnh hưởng ngoài task:**

- none: chỉ kiểm thử và tài liệu; đã tìm thay đổi ngoài `apps/`, `contracts/`, `docs/` trên `integration/tsa-app`.

**Kiểm thử:**

- AC-1: `AND-ALL`, `IOS-ALL`, `BE-IT TsaMobileContractIT`, biên bản TalkBack và VoiceOver
- AC-2: hành trình tay trên stack của lane, kịch bản và ảnh trong báo cáo
- AC-3: `BE-ALL`, `WEB-ALL`, `AND-ALL`, `IOS-ALL`, `pnpm --filter @thi360/e2e test`
- AC-4: bản dựng app ở `APP_BASE` chạy với máy chủ mới
- AC-5: `verify-evidence.mjs` trên HEAD, `git diff --name-only origin/develop...HEAD` trong báo cáo
- Rủi ro: đỏ trước không áp (không có mã mới)
- Không kiểm: phát hành lên cửa hàng ứng dụng

**Thiết kế:** không.

# Phần E: Rủi ro và điều kiện báo lên

| Rủi ro | Dấu hiệu | Hành động |
|---|---|---|
| Bộ giải không giải nổi đề 100 câu có bảng chuyên đề và chùm trong khoảng | `TsaSolverPerfTest` > 5 giây hoặc `UNCONFIRMED` trên bộ nguồn đủ | T4 dừng, báo Orchestrator kèm số đo và hồ sơ CPU; không tăng hạn 30 giây, không nới ràng buộc; phương án kế: mô hình luồng cho phần câu đơn, tìm kiếm chỉ trên chùm |
| Merge PR task thiếu một trong ba điều kiện của A3 | Orchestrator định merge khi CI chưa xanh, Reviewer chưa clear hoặc Tester chưa đạt | Không merge (A3, Q-P1 phương án B); PR vào `develop` không bao giờ do agent merge |
| Máy CI không chạy được (máy Devin ngủ, mất Tailscale) | Job CI của SHA chưa có kết quả | Chạy cùng job trên máy dự phòng ở A5; chưa có CI xanh thì không merge. Lệnh dừng GitHub 2026-11-30 (D-32) đã gỡ ngày 2026-12-01 (D-37); GitHub Actions không thay cổng CI |
| PR #295 đổi sau mốc `01bfe644` | Đã xảy ra: #295 vào `develop` ở `0a118dd2` với 21 tệp khác `01bfe644` | Đã rà ở bản 6; danh sách tệp và việc phải làm ở `reviews/plan-rebase-check.md` mục (c2). Lane T5, T9, T13 đọc lại các tệp đó trên `integration/tsa` trước khi mở |
| Luật web và máy chủ lệch nhau | Một ca JSON đỏ ở một bên | Chủ ca là T6; sửa phía sai theo đặc tả, không đổi kỳ vọng để xanh |
| Thay đổi làm bài của 9 kỳ hết hiệu lực kiểm hoặc đổi đề | `StructureByteStabilityIT`, `PaperSeedStabilityIT`, `CheckResultStabilityIT` đỏ | Dừng merge, sửa; không cập nhật ảnh chụp kỳ vọng |
| Đặc tả thiếu hoặc mâu thuẫn khi cài đặt | Hai cách hiểu cho kết quả khác nhau | Lane dừng phần đó, gửi câu hỏi có ví dụ số; nghiệp vụ hỏi M.Trường, không tự chọn |
| Chuyên môn sửa bảng ánh xạ giữa chừng | Có bảng mới | Sửa `tsa.templates.mjs` và migration mẫu nếu T8 chưa vào `develop`; sau đó là thay đổi riêng |
| `UNI-2820` vào `develop` muộn hoặc đổi màn Ghép đôi | `G-2820` chưa đạt lúc QA1 xong; ghép `develop` vào nhánh app xung đột ở `messages*`, `DESIGN.md` | Đóng PR 1 trước; A1, AND, IOS chờ; không cắt yêu cầu app |
| Máy `local` thiếu RAM | Trang đĩa, emulator treo | Chỉ giữ AND; lane web chuyển cty |
| Ảnh hưởng dữ liệu demo | Có ai yêu cầu nạp TSA lên demo | Ngoài phạm vi; cần lệnh riêng |

# Nhật ký review

| Vòng | Ngày | Reviewer | Chặn | Nên sửa | Nhỏ | Bác (kèm lý do) | Báo cáo |
|---|---|---|---|---|---|---|---|
| 1 | 2026-11-30 | Codex `gpt-6.2-astra`, high, `customlocal` (nhật ký phiên `01a22c14` đã mở kiểm) | 7, sửa cả 7 ở bản 2 | 9, sửa cả 9 ở bản 2 | 1, sửa ở bản 2 | 3 do reviewer tự bác (P1-19, P1-20, P1-21). `needs-human` P1-18: bản 2 để người merge, đã hỏi Orchestrator (Q-P1) | `reviews/plan-round-1.md` |
| 2 (delta, structure, prose) | 2026-11-30 | Codex `gpt-6.2-astra`, high, `customlocal` (nhật ký phiên `01a22c2c` đã mở kiểm) | 5, sửa cả 5 ở bản 3 | 6, sửa cả 6 ở bản 3 | 1, sửa ở bản 3 | 2 do reviewer tự bác (P2-13, P2-14) | `reviews/plan-round-2.md` |
| 3 (delta) | 2026-11-30 | Codex `gpt-6.2-astra`, high, `customlocal` (nhật ký phiên `01a22c3a` đã mở kiểm) | 3, sửa cả 3 ở bản 4 | 2, sửa cả 2 ở bản 4 | 1, sửa ở bản 4 | 3 do reviewer tự bác (P3-7, P3-8, P3-9) | `reviews/plan-round-3.md` |
| 4 (delta) | 2026-11-30 | Codex `gpt-6.2-astra`, high, `customlocal` (nhật ký phiên `01a22c45` đã mở kiểm) | 0 | 2, sửa cả 2 ở bản 5 | 1, sửa ở bản 5 | 1 do reviewer tự bác (P4-4). Vòng đóng; ba sửa ở bản 5 không qua review lại | `reviews/plan-round-4.md` |
| 5 (delta bản 6, traceability, edge-case, test-impact) | 2026-12-01 | Codex `gpt-6.2-astra`, high (nhật ký phiên `01a22f5f`) | 3, sửa cả 3 ở bản 7 | 4, sửa cả 4 ở bản 7 | 2, sửa cả 2 ở bản 7 | 2 do reviewer tự bác (P5-10, P5-11) | `reviews/plan-round-5.md` |
| 6 (delta bản 7, traceability, edge-case, test-impact) | 2026-12-01 | Codex `gpt-6.2-astra`, high (nhật ký phiên `01a22f73`) | 4, sửa cả 4 ở bản 8; P5-4, P5-6 (còn mở) sửa cùng | 3, sửa cả 3 ở bản 8 | 0 | 3 do reviewer tự bác (P6-8, P6-9, P6-10) | `reviews/plan-round-6.md` |
| 7 (delta bản 8, traceability, edge-case, test-impact) | 2026-12-01 | Codex `gpt-6.2-astra`, high (nhật ký phiên `01a22f8b`) | 2, sửa cả 2 ở bản 9 | 3, sửa cả 3 ở bản 9; P6-3 (còn mở) đóng cùng P7-4 | 3, sửa cả 3 ở bản 9 | 2 do reviewer tự bác (P7-9, P7-10) | `reviews/plan-round-7.md` |
| 8 (delta bản 9, traceability, edge-case, test-impact) | 2026-12-01 | Codex `gpt-6.2-astra`, high (nhật ký phiên `01a22fa8`) | 2, sửa cả 2 ở bản 10; P7-2 (còn mở) đóng cùng P8-1, P8-2 bằng bảng đường đi B9 | 2, sửa cả 2 ở bản 10 | 3, sửa cả 3 ở bản 10 | 2 do reviewer tự bác (P8-8, P8-9) | `reviews/plan-round-8.md` |
| 9 (delta bản 10, traceability, edge-case, test-impact) | 2026-12-01 | Codex CLI, GPT-5 (phiên không công bố effort) | 6, sửa cả 6 ở bản 11 sau spike vùng chỉ tiêu dạng (D-44) | 5, sửa cả 5 ở bản 11 | 1, sửa ở bản 11 | 3 do reviewer tự bác (P9-13, P9-14, P9-15) | `reviews/plan-round-9.md`; spike `spike/answer-quota-design.md` |
| 10 (bản 11, edge-case, traceability, test-impact) | 2026-12-01 | Codex CLI, GPT-5 (phiên không công bố effort) | 7, sửa cả 7 ở bản 12 | 3, sửa cả 3 ở bản 12 | 1, sửa ở bản 12 | 2 do reviewer tự bác (P10-12, P10-13) | `reviews/plan-round-10.md`; spike mục 8 |
| 11 (bản 12, traceability, edge-case, test-impact) | 2026-12-01 | Codex CLI, `gpt-6.2-astra`, high | 2, sửa cả 2 ở bản 13 | 1, sửa ở bản 13 | 0 | 3 do reviewer tự bác (P11-4, P11-5, P11-6) | `reviews/plan-round-11.md`; spike mục 8.6 |

# Nhật ký phiên bản

**Bản 13: sửa theo review vòng 11** (2026-12-01, Author; nguồn `reviews/plan-round-11.md`). Không đổi tiêu chí đặc tả, luật sản phẩm, hình dạng SPI, số task (25), số wave (6), trọng số (144), phụ thuộc cứng hay mềm. Chỉ sửa hợp đồng triển khai và kiểm thử.
- P11-1: đường cũ không gọi lớp mới ở bất kỳ đâu. B1 "Bảng chọn đường" ghi rõ điều kiện tại chỗ gọi (`AnswerQuotaPlan.resolve` chỉ khi `needsNewResolution`; `AnswerTerm.matches` và phép trùng theo giao tập chỉ khi `hasTerms`); B5 (iii) K3 giữ `Set<QuestionType>.add` (`ExamCheckRules.java:855`, `:858`) cho danh sách không `hasTerms`; B5 (i), (iv) helper xem trước và `ExamPreviewService.subject`, `PreviewCompliance` gọi `resolve` và `matches` theo điều kiện; B9 K3, K10, X1, X2 cùng điều kiện. T5 tiêu chí 11 (a) thêm danh sách BCA hai mục cùng dạng để K3 ra trùng qua `Set.add` trong mock ném; mock không thu hẹp. Luật lưu TSA vẫn theo `rules != null`.
- P11-2: T4 tiêu chí 5 (d) bỏ biên nhận "bỏ định dạng thì `INVALID` → `VALID`" (bất khả với vector đóng góp: `Prep.java:650`–`:657`, `PathSearch.java:776`, `:789`). Biên nhận độ nhạy là ca dương 6 + 6 thành đỏ khi bỏ định dạng; thêm đối chứng dữ liệu trên đúng 10 ID (10 INTEGER → `INVALID`; 5 ID đổi sang DECIMAL → `VALID`, witness 5 / 5). Ca âm ≥ 10 INTEGER và `assertThrows` giữ.
- P11-3: T7 luôn nộp trên head có T5 (cạnh mềm), bỏ nhánh "T7 vào trước T5" ở B5 và T7; PR T5 ghi `until: T7`, T7 xóa. Lời hứa hai thứ tự ghép ở B5 chỉ còn cho T9/T10. T6 tách bộ hồi quy khi nộp (có T5) khỏi lượt chạy sớm. B9 K12 dẫn kiểm và công bố tới T18 tiêu chí 7. Mốc E-W5 ở B5 và B9 W4 viết lại: base chưa đăng ký TSA nên `selection.ts:25` trả `DEFAULT_FORM` trước fit.
- Spike: đánh dấu tại chỗ các câu cũ (dòng 69, 278, 279; mục 8.1, 8.2) và thêm mục 8.6.

**Bản 12: sửa theo review vòng 10** (2026-12-01, Author; nguồn `reviews/plan-round-10.md`, D-46). Không đổi tiêu chí đặc tả, luật sản phẩm của TSA, hình dạng SPI (P-17), số task (25), số wave (6), phụ thuộc cứng. Trọng số 143 → 144: T15 7 → 8 (vùng soạn đổi đơn vị của danh sách chỉ tiêu dạng ở năm cặp, hai chiều, xác nhận, Hủy, Áp dụng; P10-4). Các task khác giữ trọng số: T9 bỏ phần "Đã đủ" (P10-3) bù cho bảng chọn đường ở web và prop `order` của ma trận dòng; T1, T5, T7, T11, T17 nhận ca mới nhỏ trên mã đã giao. Quyết định kỹ thuật mới P-18. Thiết kế sửa cả ở spike mục 8 "Sửa sau vòng 10".

- P10-1: nghĩa REST theo `ĐT:264` (B1 "Bộ giải", B9 G6); T4 tiêu chí 5 (g) cặp `TEXT` / Đúng/Sai và câu con `DECIMAL`; T7 tiêu chí 9 qua sinh thật.
- P10-2: B1 thay công tắc `extended` bằng bảng chọn đường `hasTerms` / `needsNewResolution` (`AnswerQuotaRoute.of`); B5 (i), (iii), (iv), đoạn T7, B9 K6, K11, U4, G4 viết theo bảng; P-18 kỳ khác gửi trường mới bị 422; T1 tiêu chí 10, 11; T5 tiêu chí 11 (phân đường qua `mockStatic` báo lỗi khi gọi; Toán 50 / 27,5 / 17,5 / 5); T7 tiêu chí 9, 13 (iv); T9 tiêu chí 6.
- P10-3: header bước 2 chỉ số yêu cầu (`N`, `≥ N` / mẫu số), không số đạt, không "Đã đủ" (B5 web, B9 W6, T9 sản phẩm, tiêu chí 6 thêm ca hai nguồn cùng bản nháp).
- P10-4: B9 W16 mới; T15 cấu trúc `AnswerQuotaUnitDraft`, sản phẩm, tiêu chí 6; B2 điểm cắm `tsa/answer-quotas`.
- P10-5: T11 tiêu chí 8 tách HTTP dương (`actual` 3) và HTTP `FAILED`; T17 tiêu chí 6 tách phản hồi thật, biến thể dựng tay, nhánh dự phòng.
- P10-6: lỗi tổng của đường mới ở tiền kiểm `unrepresentable` (B5 (iii), B9 "Thứ tự gọi thật", K6); T5 tiêu chí 10; T11 tiêu chí 9 mới (bản lưu sai qua kiểm, xem trước).
- P10-7: B1 "Khóa của mục" chốt ví dụ JSON theo DTO, `key` là định danh không phải nhãn; T5 tiêu chí 10 sửa mâu thuẫn; T17 sản phẩm, tiêu chí 7 mới; B9 W13.
- P10-8: T9 tiêu chí 12 thành ca bền (hợp đồng `ReferenceBlock`, điểm cắm tiêm); T13 tiêu chí 4 trên điều khiển thật; vế Hóa của TSA AC 98 sang T15 (C4); quy tắc cạnh mềm sau C1, mục "Thứ tự với cạnh mềm" ở T13, T15; vế kiểm, công bố của T6 tiêu chí 2 sang T18 tiêu chí 7.
- P10-9: T4 tiêu chí 5 (d) ≥ 10 INTEGER, witness 5 / 5, `assertThrows` kể cả cặp `EXACT`/`AT_LEAST`; T7 tiêu chí 9.
- P10-10: prop `order` tới ma trận dòng (B2, B5 web, B9 W7, T9 sản phẩm, tiêu chí 12 (d)).
- P10-11: B9 W13, W14 sửa dẫn mã; T6 tiêu chí 2 sửa mốc đỏ trước; spike mục 8 sửa dẫn mã, E-W2, ví dụ lớp theo D-13, bảng cỡ cũ.

**Bản 11: thiết kế lại vùng chỉ tiêu dạng trả lời theo spike, sửa theo review vòng 9** (2026-12-01, Author; nguồn `reviews/plan-round-9.md`, `spike/answer-quota-design.md`, D-44). Không đổi tiêu chí đặc tả, luật sản phẩm, hình dạng SPI (P-17), số task (25), số wave (6). Trọng số 139 → 143 (T5 7 → 8, T9 9 → 11, T17 3 → 4: việc thật thêm do P9-1, P9-2, P9-3, P9-4, P9-5, P9-11, không ép về 139). Phụ thuộc: T5 thêm cứng T4 (vị từ `AnswerTerm` ở gói bộ giải); wave của T5 không đổi; đường găng giữ độ dài 6, thêm nhánh song song T4 → T5 → T11 (C3). Spike chạy mười ca quan sát trên `0a118dd2` và dựng thử bộ giải (bốn ca P-1 đến P-4; hồi quy gói bộ giải 112 ca cũ xanh) trên máy CI, không commit vào nhánh thật.

- Thiết kế: B1 thêm "Mô hình chỉ tiêu dạng" (công tắc `extended`, `AnswerQuotaPlan.resolve`, khóa `key`, vị từ `AnswerTerm.matches`, bộ ca `answer-quotas.json`, luật giá trị khi lưu); bộ giải bỏ `AnswerTarget`, dùng `terms` song song, mục REST và `Requirement.minimum`. B2 giao chủ cho trường DTO (T5), điểm cắm web (T9 → T13, T15), so toán tử ở web (T17). B5 (iii), (iv), đoạn T6, T7, web viết lại. B9 viết lại thành bản 11: thêm cột (e), mục "Thứ tự gọi thật", dòng K16, G4b, W12–W15, bảng đi lại hai mươi ca.
- P9-1: `Compliance.operator`, `SubjectQuotaRow` (T5); HTTP qua controller (T11 tiêu chí 8); `review-api.ts`, `review-types.ts`, `review-compliance.ts`, DOM (T17 tiêu chí 6 mới).
- P9-2: số đạt đếm bằng `AnswerTerm.matches` theo `key` ở K11, X1, X2 (T5 tiêu chí 10); T18 tiêu chí 1, 8 đếm câu số bằng bộ đọc độc lập.
- P9-3: `subjectAllocation` một hàng mỗi mục, header cặp TSA vẽ hàng (T9 tiêu chí 6); trình sửa ở `tsa/answer-quotas` (T15).
- P9-4: `TSA:VAN` vào `CHILD_CONDITION_PAIRS` (T9 tiêu chí 11).
- P9-5: `ReferenceBlock.unitSwitch`, điểm cắm `tsa/matrix-unit` (T9 tiêu chí 12 mới, T13 tiêu chí 4 E2E từ công tắc thật).
- P9-6: toàn `EXACT` có tập đi cùng đường `extended` (T4 tiêu chí 5 (d), T7 tiêu chí 9).
- P9-7: luật 0 ở B1; T1 tiêu chí 10 và T6 tiêu chí 1 tách ba ca; 60 + 45 + Ít nhất qua `PUT`.
- P9-8: B9 "Thứ tự gọi thật", K16; T11 tiêu chí 8 đi qua controller.
- P9-9: T6 tiêu chí 2 dùng ma trận độ khó lẻ, ca nhạy 17,5 % = 7 với dòng 8.
- P9-10: validator nhận `basis` (B9 L5, T1); K14 và X3 ghi riêng, không hợp nhất.
- P9-11: `computeAllocation` theo thứ tự lưu ở cặp TSA (T9 tiêu chí 12); 9 kỳ giữ, đề xuất issue riêng.
- P9-12: W1 assert schema; W2 `mapBlock` và chiều về mẫu; W5 "giữ ca cũ"; G6 nêu `PERCENT` nguyên; thứ tự `validateSection` ghi ở "Thứ tự gọi thật".
- Câu hỏi để ngỏ cho người yêu cầu (spike mục 5): S1 có cắt lát dự phòng (không danh sách trộn, không thập phân) hay không (D-44; Author khuyến nghị không cắt); S2 có sửa phép hòa theo thứ tự lưu ở màn ma trận của 9 kỳ hay không (ngoài đợt này). Hai câu không chặn G3 theo bản 11; nếu M.Trường chọn cắt thì Author ra bản 12 theo spike mục 7.

**Bản 10: sửa theo review vòng 8** (2026-12-01, Author; nguồn `reviews/plan-round-8.md`). Không đổi tiêu chí đặc tả, luật sản phẩm, hình dạng SPI (P-17), số task (25), số wave (6), trọng số (139), phụ thuộc. Thay cách vá từng dòng bằng **bảng đường đi B9** ("Bảng đường đi của tỷ lệ và số câu", 50 dòng: lưu L1–L9, kiểm K1–K15, xem trước X1–X3, công bố U1–U4, sinh G1–G8, web W1–W11), đọc mã ở `0a118dd2` từ controller xuống; mỗi dòng ghi việc làm hôm nay với bốn đầu vào (dòng `questionPercent`, ô `PERCENT` lẻ, danh sách trộn dưới 100 %, tỷ lệ theo điểm), việc TSA cần (dẫn đặc tả), 9 kỳ, chủ và kiểm thử; kèm bảng đi lại mọi ca nghiệm thu dùng tỷ lệ lẻ hay danh sách trộn, bản 9 so với bản 10. Mọi số mới tính lại bằng phần dư lớn nhất từ đặc tả.

- P8-1: T1 thêm hàm kiểm giá trị tỷ lệ dùng chung (0–100, tối đa một chữ số) cho ô ma trận, mục chỉ tiêu dạng `PERCENT` và `questionPercent` khi kỳ có `structure_rules` (B9 L4–L6); `COUNT` và 9 kỳ giữ `requireInteger`. T1 tiêu chí 10 mới `TsaPercentSaveIT` (`PUT` thật, đọc lại, năm đối chứng từ chối không đổi revision, hash). T6 tiêu chí 1 ghi mã của validator cho 37,55, −5, 101. B2, B4, C4 (AC-99, AC-102 thêm T1), T1 đặc tả.
- P8-2: T5 nhánh danh sách có `AT_LEAST` ở `ExamCheckRules` (tổng "Đúng" ≤ 100 %, tổng quy đổi ≤ số câu, `COUNT` tổng N ≤ số câu; trùng theo tập định dạng giao nhau), presenter và `ExamCheckQuantities` mang số từng mục và khóa `operator` (B9 K3, K6, K10, K11). T5 tiêu chí 10 mới `MixedQuotaCheckRulesTest`. T6 sản phẩm, tiêu chí 1 (ca nhận 60 %, 80 %, `COUNT` 10 + 1). T18 tiêu chí 1 (mẫu Khoa học "Ít nhất 1" không còn `ANSWER_QUOTA_TOTAL_MISMATCH`), tiêu chí 8 (kiểm, công bố thật, `resolvedQuotas` 7 / 2 và 5 / 4 / 2, sinh). T11 sản phẩm, tiêu chí 8 (hàng tuân thủ "Ít nhất" đạt khi ≥). C4 AC-83, AC-103.
- P7-2 (còn mở từ vòng 7): đóng cùng P8-1, P8-2: mọi ca của T5 tiêu chí 9 và T18 tiêu chí 7, 8 nay đi hết đường lưu, kiểm, công bố (bảng đi lại ở B9).
- P8-3: một quyết định đơn vị cho **mỗi ma trận** (`ĐT:166`, `MatrixQuota.Separate` một `unit`): có giá trị lẻ ở một chiều Bắt buộc thì mọi chiều Bắt buộc ra `COUNT` trên cùng mẫu số; danh sách chỉ tiêu dạng quyết định riêng. B5, T7 cấu trúc dữ liệu, sản phẩm, tiêu chí 13 (iii) thêm ma trận hai chiều của T18 (lớp nguyên 2 / 3 / 5, độ khó 1 / 4 / 4 / 1 cùng `COUNT`) và ma trận TSA toàn số nguyên giữ `PERCENT`; T18 tiêu chí 7 theo đó.
- P8-4: chỉ các lời gọi `LargestRemainderApportioner` có hôm nay đổi sang `Percentages.apportion`; nhánh `POINTS` (`ExamCheckDistribution.java:435`–`:436`, `PreviewCompliance.java:365`–`:366`) và `examQuotas` giữ (B9 K13, K14, X2, X3). T5 tiêu chí 3 thêm đối chứng `POINTS` 50 / 50 % trên 3 điểm cho 1,5 / 1,5.
- P8-5: helper thuần mức gói `PercentQuotaCounts` mà `ExamPreviewService.PaperBuilder.resolve` và `PreviewCompliance.requirements` cùng gọi; kiểm thử gọi helper, không đổi khả kiến của lớp hay record riêng. T5 sản phẩm, tiêu chí 3, kiểm thử tiêu chí 3.
- P8-6: tập (p) là danh sách cặp `(tệp, hàm)` viết cứng, không bao đóng bắc cầu, gồm helper riêng của T1 nêu tên; canary hàm mới trong `BlockCounts.java` ngoài tập là đỏ. Mục `until` có một điểm quyết định (head đã cập nhật theo nhánh đích ngay trước merge) và đổi phép đọc cùng SHA; câu `until: T10` của T10 viết lại theo đó.
- P8-7: T5 tiêu chí 9 tách hai lời hứa: phép đếm nhóm giữ công thức hôm nay ở mọi môn không có `questionPercent` (kể cả TSA); toàn bộ `resolvedQuotas` giữ từng byte chỉ với dữ liệu 9 kỳ, không với danh sách TSA có số lẻ hay `AT_LEAST` (Hóa AC 103 đổi 7 / 1 thành 7 / 2 theo thiết kế).
- Ngoài review, tìm khi đi lại bảng B9: T9 sửa đường vào form DS (`fit.ts` `COUNT_NULL`, `PERCENT_ENTRY`; B9 W4) và `resolveQuotaCounts` (B9 W6), tiêu chí 6, 11 thêm ca, B2 thêm `subject-matrix.ts`; T13 tiêu chí 3, T15 tiêu chí 2 chặn quá một chữ số ở ô TSA (B9 W3); R-16 không tắt im lặng với tỷ lệ lẻ (B9 K12; T5 tiêu chí 3, T6 tiêu chí 2); T7 tiêu chí 9, 13 (ii) nêu hàng phiên bản ghi bằng `jdbc` từ `parts` đã lưu. B4 thêm `ExamStructureValidatorTests`, `SectionRowDifficultyTest`, `subject-form-fit.test.ts`, `subject-matrix.test.tsx` (thêm ca, ca cũ giữ assert).

**Bản 9: sửa theo review vòng 7** (2026-12-01, Author; nguồn `reviews/plan-round-7.md`). Không đổi tiêu chí đặc tả, luật sản phẩm, hình dạng SPI (P-17), số task (25), số wave (6), trọng số (139), phụ thuộc. Mọi số mới trong tiêu chí suy từ mã ở `0a118dd2` (thành phần, fixture, tầng) hoặc từ đặc tả, không chép giữa các thành phần.

- P7-1: T9 tiêu chí 11 tách theo tầng: `BlockEditor` (dòng) mẫu số 5 / 4 ở ma trận riêng của dòng, điểm tối đa kiểm trên fixture `TRUE_FALSE` 4 mệnh đề ("5 câu · 20 ý · tối đa 5 điểm", "4 câu · 16 ý · tối đa 4 điểm") vì dòng tóm tắt không hiện với `SINGLE_CHOICE`; panel môn MD mẫu số 9, vẫn 9 khi tổng dòng 90 %; panel bài ôn chỉ ca một nhóm 10 câu (xanh trước). B5 ghi số của môn ở từng panel; kiểm thử theo đó.
- P7-2: B5 thêm mục "Phép quy tỷ lệ ra số câu" liệt kê mọi chỗ ép tỷ lệ về số nguyên (T5: `ExamCheckQuantities`, `ExamCheckDistribution`, `ExamPreviewService`, `PreviewCompliance`, cổng `MATRIX_NON_INTEGER` của `ExamCheckRules`, `ExamVersionSnapshot.quota`; T7: `SolverInputBuilder.integer`), cách sửa và chỗ không đổi. T5 sản phẩm, tiêu chí 3 (đơn vị, không qua bộ kiểm đầy đủ), tiêu chí 9 mới (`resolvedQuotas` từng ô: dòng 5 / 4, 33,3 / 66,7 %, 42,5 % mục tiêu 40 và 30, danh sách trộn AC-103). T7 cấu trúc dữ liệu, sản phẩm, tiêu chí 13 (iii). T18 tiêu chí 7 thêm biến thể tỷ lệ thập phân có công bố thật và đọc `config` đã lưu. B4 thêm `SolverInputBuilderTest`, `ExamPublishIdempotencyIT`; C4 AC-97, AC-101, AC-103.
- P7-3: T7 tiêu chí 13 mới (i), (ii): số câu của hai dòng 50 / 50 tới bộ sinh theo ID dòng, đề thật phân biệt bằng ma trận độ khó mức dòng, 60/30/10 mục tiêu 20 cho 12/6/2. T5 ảnh hưởng, rủi ro, kiểm thử tiêu chí 1 trỏ tới đó; `PercentRowsIT` gọi `ExamCheckRules` trực tiếp, không qua `DefaultExamChecker`.
- P7-4 (đóng P6-3): B5 thêm loại (p) cài đặt chuẩn, tập đóng viết cứng trong scanner (`BlockCounts.configured`, `isRemainder`, `resolve`; `resolveCounts`, `configuredCount`, `configuredSets` của `row-counts.ts`; hàm Ngữ văn P-16; `ExamVersionSnapshot.legacyCounts`); canary bản sao trong consumer đỏ; mục `until` quyết định trên head đã cập nhật theo nhánh đích ngay trước merge; cổng wave 2 kiểm mảng `until` rỗng và scanner xanh. T5 tiêu chí 5, T9 cấu trúc dữ liệu, B1 theo đó.
- P7-5: B5 và T5: `resolvedQuotas` chỉ dùng `resolve` ở môn có `questionPercent`; môn khác giữ công thức hôm nay trong `legacyCounts`. T5 tiêu chí 9 (d): golden kỳ cũ có nhóm `ESSAY` lược ghi 2, ô phần còn lại 7 (không phải 9), chụp một lần trước khi sửa; liệt kê hành vi giữ từng byte; kiểm độ nhạy.
- P7-6: T5 tiêu chí 6: hàng phiên bản dựng từ cột `exam.exam_structure.parts` đã lưu, `paths` theo từng phần như writer, `published_path_ids`, `serving_path_ids`, `config` đúng bài; SQL là phép thử consumer.
- P7-7: T1 `TsaLiteratureGuardIT` đối chứng BCA: tiền trạng thái riêng cho từng thao tác; ca xóa thêm dòng thứ hai trước rồi xóa dòng vừa thêm (50 → 25).
- P7-8: T1 sản phẩm: T1 tạo JSON và trình đọc Java; trình đọc TypeScript do T9, T13 thêm.

**Bản 8: sửa theo review vòng 6** (2026-12-01, Author; nguồn `reviews/plan-round-6.md`). Không đổi tiêu chí đặc tả, luật sản phẩm, hình dạng SPI (P-17), số task (25), số wave (6), trọng số (139), phụ thuộc. Mọi ca nghiệm thu và cổng đã chạm được đi lại theo mã ở `0a118dd2` và thứ tự wave.

- P6-1, P5-4: B1 ghi thao tác phân biệt là thêm, xóa dòng có điểm và sửa mục tiêu rồi nạp lại, không tắt, bật (TSA không có nhóm lược được). T1 `TsaLiteratureGuardIT` viết lại: bài TSA `SUBJECT` `VAN` hai dòng chùm có điểm ghi rõ; thêm dòng, xóa dòng (thang không đổi, không chặn thì 25, 10); sửa mục tiêu rồi nạp lại (409 `OVERVIEW_CONFIRM`, `KEEP_EDITED` giữ 22); đối chứng BCA ghi từ lần chạy; kiểm độ nhạy bằng `KINDS` tạm. T9 tiêu chí 2 và kiểm thử: `TSA:VAN` không có công tắc lược, thêm, nhân bản, xóa dòng chùm không đổi mục tiêu, điểm phần, thang; đối chứng BCA, THPTQG.
- P6-2: T5 tiêu chí 8 tách hai trạng thái: (a) TSA dòng tỷ lệ `SINGLE_CHOICE` / `SHORT_ANSWER` 50/50, tuple có thứ tự và đảo thứ tự, số theo dạng ở API chi tiết; (b) kỳ cũ có `ESSAY` lược ghi 2: tuple `(2, true)` và không có dạng `ESSAY` ở API chi tiết. Bỏ khẳng định "không vào đề" ở T5. Kiểm thử, rủi ro theo đó.
- P6-3: B5 thêm mục `until: <task>` cho Java (`until: T7`) như web (`until: T10`), luật ai xóa mục ở cả hai thứ tự ghép, danh sách `until` rỗng ở cổng wave 2; chỗ đọc của `ExamStructureValidator` là mục (b) theo tên hàm, chủ T1 → T6. B2 thêm hàng danh sách cho phép; T5 tiêu chí 5, sản phẩm, ngoài phạm vi, ảnh hưởng; T6 ảnh hưởng, phạm vi; T7 sản phẩm.
- P6-4, P5-6: A5 viết lại: bộ đọc kích hoạt theo PR của task tạo nó và nhánh; PR tạo, đổi JSON chỉ đòi bộ đọc đã kích hoạt; PR thêm bộ đọc phải có tên trong log; bảng đủ ở QA1 (web, máy chủ) và QA (app); biên nhận Android bằng JUnit XML, iOS bằng lượt trên `devin-mac`.
- P6-5: P-17 giải mã document một lần, bốn vị trí kể cả `options[*].blocks` (mục tiêu `null`, `sectionId = null`); T5 tiêu chí 8 (b) thêm ca nhóm trực tiếp trên option.
- P6-6: B5 thêm quy tắc cú pháp: getter theo kiểu receiver; literal khóa chuỗi tính ở chỗ gọi, trừ đối số ghi; prop `block` của `BlockMatrixEditor` phải là lời gọi trực tiếp `rowMatrixBlock` hoặc `subjectMatrixBlock`; canary đủ các ca reviewer nêu.
- P6-7: B5 và T9 tiêu chí 11: "—" chỉ cho mẫu số, số quy đổi, tổng sau quy đổi; ô nhập, tổng đầu vào và số 0 nhập rõ giữ nguyên; áp cả 110 %.
- Rà thêm cùng hai lớp lỗi: B5 thêm chỗ đọc chưa có chủ trong phạm vi quét (`ExamVersionSnapshot`, bốn hàm của `ExamTemplateService`, `ExamPreviewStore`, `ExamVersionChanges`, phần, môn của `PublishedExamReader`), B2 cho T5 sửa riêng bốn hàm của `ExamTemplateService`, B4 thêm ca `ExamVersionSnapshotTest`. T5 tiêu chí 6 (`TsaProductCardIT`) không đòi công bố thật (cần T7, T8): hàng phiên bản từ `PUT` thật, đường chiếu thật; công bố thật đầu cuối dồn vào T18 tiêu chí 4. T16 tiêu chí 6 dùng cùng hàng phiên bản. `TsaStructureFixtures` (T1, B2, B4) để IT TSA của T1, T5 còn xanh khi T6 điền luật lưu; T1 tiêu chí 3 không dùng `subjectSection` của kỳ cũ. T0 chuỗi Ngữ văn tách ba chuỗi, nạp lại từ trạng thái đã sửa. T9 tiêu chí 11: `BlockEditor` và hai panel MD không mở được với bài TSA, kiểm bằng render trực tiếp. T5 rủi ro: `PercentRowsIT` không assert số bộ giải trước T7.

**Bản 7: sửa theo review vòng 5** (2026-12-01, Author; nguồn `reviews/plan-round-5.md`). Không đổi tiêu chí đặc tả, luật sản phẩm, số task (25), số wave (6), trọng số (139), phụ thuộc.

- P5-1: T1 tiêu chí 3 và kiểm thử: ca TSA mới trong `ExamMapidRulesIT` gửi `mapidMode` ở năm môn, đòi 200 và đọc lại mode, quy tắc; giữ ca kỳ tự thêm 422; `@CsvSource` bộ chọn cũ không còn là bằng chứng. B4 hàng `ExamMapidRulesIT` theo đó.
- P5-2: B5 thêm các chỗ đọc web còn thiếu (`row-list-form.tsx`, `row-editor.tsx`, `block-editor.tsx`, `practice-review-subject-panel.tsx`) và luật scanner: phạm vi mọi mã sản phẩm của `exam/**` và `features/exams/**`, ba loại chỗ đọc (kết quả, cấu hình, mang số đã giải), canary, mục chuyển tiếp `until: T10` phải hết ở cổng wave 2. B2: T9 sửa phép đọc ở mọi tệp `features/exams/**` trừ `trial/**`; `block-matrix-editor.tsx` thành T9 (chỉ prop số câu nhận `null`, hiện "—") → T13. T9 phạm vi, tiêu chí 11 (đối chứng 5 / 4 và 90 % ở bảng, `row-editor`, `BlockEditor`), ảnh hưởng, kiểm thử; T10 sản phẩm xử lý mục `until: T10`.
- P5-3: B8 thêm P-17 (SPI công bố giữ `BlockSummary`; nhóm lược mang số cấu hình, nhóm khác mang `ResolvedCounts`; đọc JSON công bố qua codec). B5, T5 cấu trúc dữ liệu, sản phẩm, tiêu chí 8 và kiểm thử (`PublishedExamPortIT` không sửa, `PublishedPercentBlocksIT`); B4 thêm hàng `PublishedExamPortIT`.
- P5-4: B1 sửa câu "TSA không có `VAN`": TSA có `VAN` nhưng không dùng chế độ thêm, xóa Ngữ văn; chặn theo kỳ và chế độ. P-16 sửa lý do. B5 sửa mô tả `ExamOverview` (nhận cờ từ `ExamService`, không gọi `LiteratureScale.change`). T1 thêm `TsaLiteratureGuardIT`; T9 tiêu chí 2 thêm `TSA:VAN` là `FULL` và đối chứng BCA, THPTQG.
- P5-5: T0 sản phẩm: ảnh Ngữ văn chạy qua mã thật chuỗi tắt, kiểm, bật, nạp lại; ghi trước và sau từng bước, giá trị lấy từ phản hồi trên `B`.
- P5-6: A5 thêm bảng tệp hợp đồng → bộ đọc → job CI và điều kiện log; bỏ việc sửa `paths` của GitHub Actions khỏi B1 và phạm vi T1.
- P5-7: T10 tiêu chí 2 và kiểm thử thêm `preview-matching-math.test.tsx` (đổi thao tác theo B4, giữ assert KaTeX) và lệnh `WA preview-matching-math`.
- P5-8: A2 tách hai vế của `G-2915`, ghi giờ +07 của `0a118dd2` và `59bef92f`, kiểm `git merge-base --is-ancestor 0a118dd2 B` lúc G3.
- P5-9: C4 và mục Đặc tả của A1 ghi AC-60 ở cả T12 và A1 tiêu chí 2.

**Bản 6: rà theo develop `0a118dd2`** (2026-12-01, Author; nguồn `reviews/plan-rebase-check.md`, `decisions.md` D-35 đến D-38). Không đổi tiêu chí đặc tả, luật sản phẩm, số task (25), số wave (6), trọng số (139).

- B-1: B1 thêm ngoại lệ Ngữ văn (P-16) và giữ các hàm sẵn có của `BlockCounts`; B5 bỏ `LiteratureScale` khỏi danh sách T5 chuyển, ghi `literature-rows.ts` không chuyển, danh sách cho phép theo tên hàm; B4 thêm hàng kiểm thử Ngữ văn không sửa; T1 thêm dòng ảnh hưởng và hồi quy `LiteratureScaleTest`; T5 tiêu chí 5, ảnh hưởng, hồi quy (`E2E exam-subject-row-form.spec.ts`).
- S-1: Phần A: mốc `0a118dd2`, #295, #299, #300 đã vào, `G-2915` đạt, G2 đạt, bỏ câu T0, T1 chờ `G-2915`; Phần E dòng #295 ghi đã xảy ra.
- S-2: B2, B5 và phạm vi T9 thêm `exam-structure-subject-panel.tsx`; T9 tiêu chí 6 giữ T-3 ở hai chỗ "Đã phân bổ"; ảnh hưởng và hồi quy thêm `WA difficulty-budget-form`. `literature-rows.ts` theo P-16, không chuyển.
- S-3: T0 thêm ca Ngữ văn có dòng lược và dòng "lấy phần còn lại" đang lược, chụp cả tổng quan.
- S-4: T13 thêm dòng ảnh hưởng `BudgetColumnNote`, hồi quy `WA difficulty-budget-form`, `WA difficulty-budget`.
- S-5: T3 thêm dòng ảnh hưởng `MatchOptionContent` ở web quản trị, hồi quy `WA src/features/questions`, `WA question-import`.
- S-7: T0, T2, T5, T12 tiêu chí 5 nêu giới hạn của bộ xuất mobile trên `develop`; A1 tiêu chí 2 thêm `shortage`, `scoringPresentation`.
- M-1: B3 ghi mốc migration. M-2: B4, T1 kiểm thử tiêu chí 3: hai ca H-SCA, hàng TSA của `@CsvSource`. M-3: phạm vi T18 khối 9b. M-4: thiết kế T19. M-5: B4, ảnh hưởng T8 về `SectionRowDifficultyTemplatesIT`. M-6: T10 tiêu chí 2. M-7: A2 nhánh app `59bef92f`, Phần E dấu hiệu xung đột. M-8: B5 phần `ExamOverview`.
- Quyết định sau bản 5: A2 G2 đạt (D-35); A3 Q-P1 phương án B (D-36); A5, C3, Phần E: CI trên máy Devin qua Tailscale, GitHub Actions không là cổng, gỡ lệnh dừng D-32 (D-37).
