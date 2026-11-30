# Plan triển khai: Dạng đề TSA

> **Trạng thái:** đang review · **Phiên bản:** 1 · **Đặc tả:** `docs/specs/2026-11-30-dang-de-tsa.md` (TSA) phiên bản 8, G1 đạt 2026-11-30
>
> **Theo dõi:** issue cha `UNI-2921`. Sub-issue cho từng task mở sau G2, khi M.Trường cho phép. Dừng ở G2: chưa có G3 thì không mở lane, không viết mã.
>
> **Cách đọc mã:** ở Phần A–C, `R-n`, `AC-n`, `D-n` là của đặc tả TSA. Trong Phần D, `AC-n` là tiêu chí của task; tiêu chí của đặc tả viết `TSA AC n` (không gạch nối). Nhắc tiêu chí của task khác thì viết `T6 tiêu chí 2`. FTM là `docs/specs/2026-11-19-form-theo-mon.md`. Quyết định `P-n` ở B8 do Author tự lấy ở bước kế hoạch, ghi kèm trong `decisions.md` của đợt chạy.

# Phần A: Cấu hình đợt chạy

## A1. Kho mã và nhánh

- Kho `UNIAI-TEAM/thi-360`, nhánh đích `develop`.
- Nhánh tích hợp 1: `integration/tsa`, tách từ `develop` sau khi PR #295 (`UNI-2915`) đã merge. Mốc lúc viết plan: `origin/develop` @ `734bd7a2`, đầu PR #295 @ `01bfe644`. SHA gốc thật ghi vào `run-manifest.json` lúc G3.
- Nhánh tích hợp 2: `integration/tsa-app`, tách từ `integration/tsa` sau cổng `G-2820`, đã forward-merge `develop` có `UNI-2820`. Chỉ chứa A1, AND, IOS.
- Nhánh task: `feature/UNI-<issue>-<ten-ngan>`, PR vào nhánh tích hợp của task.
- **Hai PR cuối vào `develop`** (P-9): PR 1 từ `integration/tsa` sau QA1 (web và máy chủ); PR 2 từ `integration/tsa-app` sau QA. PR 1 không chờ PR 2 (R-12, R-14 cho phép). Không PR nào do agent merge.
- Đợt chạy forward-merge `develop` vào `integration/tsa` ở mỗi cổng wave. Các PR đang mở cùng vùng (`#300` `UNI-2924` danh mục, `#299` `UNI-2925` tên H-SCA) có thể vào trước.

## A2. Cổng chặn

| Gate | Điều kiện | Trạng thái |
|---|---|---|
| G1 | Đặc tả được duyệt | đạt, 2026-11-30, M.Trường: "duyệt" |
| G2 | M.Trường duyệt plan này; `plan-lint` 0 lỗi; vòng review đóng | chờ |
| G3 | M.Trường cho lệnh bắt đầu; roster xác nhận; SHA gốc đã kiểm | chờ |
| G-2915 | PR #295 (`UNI-2915`) đã merge vào `develop` và `integration/tsa` tách từ mốc có nó | chờ (PR đang mở, 2026-11-30) |
| G-2820 | `UNI-2820` (app học viên) đã vào `develop`, forward-merge vào `integration/tsa-app` xong | chờ; nhánh hiện tại `integration/app-hoc-vien-cong-thi` @ `813fee67` |

Không task nào mở trước G3. Ở wave 1, T2, T3, T4 không chạm tệp của `UNI-2915` (đã đối chiếu `git diff --stat origin/develop...`) nên chỉ chờ G3; T1 chờ thêm `G-2915`. Nếu G3 có trước `G-2915`, ba task đó tách tạm từ `develop` và rebase lên `integration/tsa` khi nhánh này có PR #295.

## A3. Ủy quyền

Theo `RULES.md` và G3: commit, đẩy nhánh task, mở PR vào nhánh tích hợp, Orchestrator nghiệm thu và merge vào nhánh tích hợp, cập nhật trạng thái issue tới `in_review`. Không tự chuyển `done`, không merge vào `develop`, không deploy, không đụng CSDL demo. Ngoài danh sách này phải hỏi.

## A4. Theo dõi

- Mỗi task một sub-issue của `UNI-2921`, tạo sau G2 theo lệnh của M.Trường. Lane trên cty, oracle, devin-mac không chạy `uniai`; Orchestrator ghi thay, mỗi lần dừng có bình luận `[agent]`.
- Bằng chứng: gói bằng chứng của lane theo `verify-evidence.mjs`, lưu ở thư mục đợt chạy `D:/.Vietants_Project/.thi360-dev/tsa/`.
- `PROGRESS.md`, `TASK.md` chỉ Orchestrator sửa, ở cổng wave.

## A5. Môi trường và lệnh

Node ≥ 22, pnpm 10, JDK 21, Docker (Testcontainers). Cài: `pnpm install --frozen-lockfile`. Phần D dùng các tên lệnh sau, thay `<X>` bằng giá trị nêu ở task; nhiều lớp nối bằng dấu phẩy:

| Tên | Lệnh đầy đủ |
|---|---|
| `BE-UT <X>` | `cd backend && ./mvnw -B -ntp test -Dtest=<X> -Dsurefire.failIfNoSpecifiedTests=false` |
| `BE-IT <X>` | `cd backend && ./mvnw -B -ntp verify -Dit.test=<X> -Dtest=None -Dsurefire.failIfNoSpecifiedTests=false` |
| `BE-ALL` | `cd backend && ./mvnw -B -ntp verify` |
| `OPENAPI` | `BE-IT OpenApiExportIT,MobileOpenApiExportIT`, chép `backend/target/openapi.json` sang `packages/api-client/openapi.json`, rồi `pnpm --filter @thi360/api-client generate` |
| `WA <X>` | `pnpm --filter @thi360/web-admin test <X>` |
| `WS <X>` | `pnpm --filter @thi360/web-student test <X>` |
| `UI <X>` | `pnpm --filter @thi360/ui test <X>` |
| `WEB-ALL` | `pnpm lint && pnpm typecheck && pnpm test && pnpm build` |
| `E2E <X>` | `pnpm --filter @thi360/e2e test tests/<X>` |
| `AND-UT` | `cd apps/android && ./gradlew :app:generateMobileOpenApiClient :app:testDevDebugUnitTest :app:testDemoDebugUnitTest` |
| `AND-ALL` | `AND-UT`, rồi `cd apps/android && ./gradlew :app:assembleDevDebug :app:assembleDemoDebug :app:verifyRoborazziDevDebug :app:lintDevDebug :app:connectedDevDebugAndroidTest` trên emulator riêng của lane |
| `IOS-ALL` | `cd apps/ios && xcodegen generate && xcodebuild test -project Thi360.xcodeproj -scheme <X> -destination 'platform=iOS Simulator,name=<iPhone>'`, lặp lại với một iPad; `<X>` lấy từ `apps/ios/project.yml` trên nhánh tích hợp lúc mở lane |

- Bộ đầy đủ chạy trên cloud runner, profile `thi360`. E2E chạy trên stack riêng của lane (compose project `thi360-<task>`), CSDL và cổng riêng.
- Máy `local` thiếu RAM: chỉ chạy lệnh web một tệp và lane Android; không Docker, không `BE-ALL`; không đụng `emulator-5554` của lane khác, không `gradlew --stop`, không `orca worktree rm`.

## A6. Nghiệm thu chung cho mọi task

1. Mỗi `AC-n` của task có kiểm thử nêu ở Kiểm thử chạy trên `tested_sha`; `verify-evidence.mjs` exit 0.
2. Task rủi ro **cao**: tiêu chí ghi "(đỏ trước)" có log đỏ trên SHA gốc trước khi có mã. Bất biến phải giữ nguyên ghi "(xanh trước)": chạy xanh trên SHA gốc rồi xanh lại ở đầu nhánh, không sửa assert.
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
| `AnswerQuota` | `operator: EXACT \| AT_LEAST`, `answerFormats: Set<AnswerFormat>` | Thiếu `operator` là `EXACT`; tập trống là mọi định dạng |
| `MapidRule` | `unresolved: [{code, name}]` | Mã chưa giải (R-6). Mẫu chỉ có `unresolved`, không có `nodeIds` |
| `ExamSection` | `layoutMode: POSITION \| CUSTOM` | Cách thiết lập của Toán |
| | `topicMatrix: [{id, name, gradeCode, nodeIds, unresolved, cells: [{difficultyCode, count}], enforcement}]` | Bảng chuyên đề × độ khó; tách khỏi `topicQuotas` (P-2) |

**Luật cấu trúc của kỳ (T1, P-3):** cột mới `exam.exam_kind_profile.structure_rules jsonb null`, đọc thành `ExamKindStructureRules`; `null` là luật mặc định (30 nhóm mỗi phần, 8 `topicQuotas`, mọi loại câu, không giới hạn riêng). `GET /exam-kinds` trả thêm `structureRules` để web và máy chủ dùng **cùng một** bộ số; `PUT /exam-kinds/{id}` không nhận và không xóa cột này. Cột không vào `config` của phiên bản công bố để phép so "có thay đổi chưa công bố" của 9 kỳ không đổi. Giá trị của TSA:

```json
{ "maxBlocksPerPart": 60, "topicMatrixMaxRows": 20, "pointsPerQuestion": 1,
  "answerTypes": ["SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "MATCHING"],
  "unitShapes": { "SINGLE_CHOICE": { "options": [4] }, "TRUE_FALSE": { "statements": [3, 4] } },
  "childDifficultyFullCoverage": true, "rowDifficultyGateOnSave": true,
  "positionRowSubjects": ["TOAN"], "rowPercentSubjects": ["TOAN"],
  "sections": {
    "LY":   { "sets": [2, 3], "setSize": [3, 5], "numericAnswerMin": 1, "lockedCount": { "FULL": 14, "PART": 14 } },
    "HOA":  { "sets": [2, 3], "setSize": [3, 5], "numericAnswerMin": 1, "lockedCount": { "FULL": 13, "PART": 13 } },
    "SINH": { "sets": [2, 3], "setSize": [3, 5], "numericAnswerMin": 1, "lockedCount": { "FULL": 13, "PART": 13 } } } }
```

Cách chấm **không** đọc cột này: `GradingPolicies.forKind("TSA")` theo mã kỳ chụp ở lượt (T2), nên lượt cũ không đổi khi luật cấu trúc đổi.

**Hàm đếm chung (T1 chốt chữ ký và cài đặt, T5 chuyển mọi nơi đọc):** `BlockCounts.resolve(ExamSection, countOverride?) → ResolvedCounts { Integer of(blockId); Integer allocated(); RowForm form; PercentState percentState }`. Thứ tự: `omitted` → 0; chùm `setCount × setSize`; chùm trong khoảng → `questionCount`; dòng tỷ lệ → phần dư lớn nhất; còn lại như hôm nay. `Percentages.apportion(List<BigDecimal>, int)` (một chữ số thập phân, hòa theo thứ tự), `Percentages.ceil`, `Percentages.mixed` (D-27). Kết quả với tỷ lệ nguyên phải bằng `LargestRemainderApportioner` hôm nay.

**Bộ giải (T4):** `GroupKind.RANGED_SET { total, minSets, maxSets, minSize, maxSize }`; `SectionOnPath.setTotal { min, max }` (giới hạn số chùm trên cả môn); `AnswerTarget { answerType, formats, operator, value }` thay phép phân hoạch khi có `AT_LEAST`; `TopicCell { rowId, nodeIds, gradeCode, difficultyCode, min }` thuộc phạm vi gán riêng `TOPIC_MATRIX`; `QuotaRef` có loại `TOPIC_CELL`, `ANSWER_AT_LEAST`, `SET_TOTAL`.

**Nguồn câu (T7):** `QuestionSourcePort.Filter.unitRules { answerTypes, optionsIn, statementsIn }` áp theo loại thật của **từng** câu đánh số, kể cả câu con; `ChildCondition.difficulty`; `QuestionSourcePort.explainSets(filter, limit) → List<SetRejection { code, position, dimension, expected, actual }>` (không có đáp án).

**API lượt thi (T2, T12):** đối tượng tùy chọn `scoringPresentation { wholeItem: [TRUE_FALSE, MATCHING], matchingLabel: DRAG_DROP }` ở prepare, state, result, review, đề làm thử; `shortage { partName, subjectName, rowNo, position }` ở start và state, chỉ khi `GENERATION_FAILED` có chẩn đoán. Không thêm giá trị `AbortReason`.

**Kéo thả (T3):** máy trạng thái thuần `matchingReducer(state, event) → { state, change? }`, `event`: `LIFT | DROP_ON_SLOT | DROP_ON_TRAY | DROP_OUTSIDE | UNPAIR | CANCEL | LOCK`. Bộ ca `contracts/question/matching-drag-cases.json` (state đầu, chuỗi sự kiện, giá trị cuối, số lần phát thay đổi) chạy ở `packages/ui`, Android, iOS.

**Bộ ca luật dùng chung web và máy chủ:** `contracts/exam-structure/cases/*.json`, mỗi ca gồm `kind`, `scope`, cấu trúc lưu, cấu trúc gửi, kết quả `accept` hoặc `{code, target}`. JUnit và Vitest đọc cùng tệp. T1 tạo thư mục, lược đồ, `percent.json` và thêm `contracts/exam-structure/**`, `contracts/question/**` vào `paths` của `.github/workflows/backend.yml`, `web.yml`. Chủ các tệp còn lại: `save-rules.json`, `r16-unit.json` của T6. T13, T14, T15 chỉ đọc; thiếu ca thì yêu cầu T6 thêm.

## B2. Tệp chung và thứ tự hợp nhất

| Tệp hoặc vùng | Người sửa | Task khác được |
|---|---|---|
| `exam/domain/{QuestionBlock,ExamSection,ChildCondition,ItemShape,AnswerQuota,MapidRule,BlockCounts,Percentages,ExamStructureOps,ExamKindStructureRules}.java` | T1 | chỉ đọc |
| `ExamStructureValidator.java` | T1 (chữ ký nhận luật kỳ), rồi T6 | chỉ đọc |
| `ExamService.java` | T1 → T8 (tạo bài, nạp lại, nhân bản) và T6 (một dòng gọi cổng lưu trong `updateStructure`) | T6 rebase lên T8 nếu T8 vào trước, và ngược lại; không sửa phương thức của nhau |
| `ExamCheckRules.java` | T5 (chỗ đọc số câu) → T6 (một dòng gọi `KindStructureChecks`) → T11 (thông điệp, đích lỗi) | — |
| `ExamCheckUnitEngine`, `ExamCheckUnitSummary`, `ExamCheckPathPresenter`, `ExamCheckDistribution`, `PreviewCompliance`, `PreviewPaperOrdering` | T5 → T11 | T17 chỉ đọc phản hồi |
| `SolverInputBuilder.java`, `MapidRuleCompiler.java`, `questionbank/**` (bộ lọc nguồn) | T7 | T5 không sửa hai tệp đầu |
| `exam/domain/solver/**` | T4 | T7 chỉ dựng đầu vào; lỗi bộ giải trả về T4 hoặc task sửa riêng |
| `attempt/domain/grading/**`, `AttemptStateResponse`, kết quả, xem lại, làm thử | T2 | T12 thêm `shortage` sau T2 |
| `packages/api-client/openapi.json`, `src/schema.d.ts` | task có đổi API sinh lại bằng `OPENAPI` | xung đột thì **sinh lại** từ mã đã rebase, không sửa tay |
| `contracts/mobile/openapi-mobile.json` | T12 (qua `MobileOpenApiExportIT`, chỉ khi API mobile có trường tùy chọn), A1 | — |
| `apps/web-admin/src/features/exams/{types,api-mapping}.ts`, `subject-forms/{registry,row-list-form,row-list-model,row-editor,fit,navigation}`, `exam-structure-view.tsx`, `exam-structure-quick-check.ts` | T9 | T13, T14, T15 gắn phần của mình qua điểm cắm T9 tạo (B3); chỉ thêm tệp mới trong thư mục riêng |
| `apps/web-admin/src/features/exams/{mapid-rules,mapid-rule-budget,mapid-rule-form-conflicts,difficulty-budget,matrix}.ts` | T9 | T13 chỉ gọi |
| `apps/web-admin/src/features/exams/components/block-matrix-editor.tsx` | T13 | T15 dùng lại vùng soạn đơn vị sau T13 (phụ thuộc mềm) |
| `packages/ui/src/question/matching*.tsx`, `match-select.tsx`, `question.tsx` | T3 → T16 (ghi chú, nhãn) | T10 không sửa |
| `apps/web-student/src/features/attempt-player/**` | T10 → T16 | — |
| `apps/*/src/messages/{vi,en}.json`, `messages*.properties`, `ui-strings.ts` | mọi task, chỉ thêm khóa dưới nhánh riêng: `exams.tsa.math`, `.reading`, `.science`, `.rows`, `.check`, `attempt.tsa`, `question.drag` | không sắp xếp lại tệp |
| `e2e/tests/**` | task sở hữu tệp của mình; `qa-nine-kinds`, `exam-preview-nine-kinds` và helper chung chỉ T18, QA1 | — |
| `PRD.md`, `ARCHITECTURE.md`, `DESIGN.md`, `docs/specs/**` | T19 | task khác gửi nội dung trong báo cáo lane |

## B3. Migration, mã sinh và quy ước

- Ba migration, mỗi cái một chủ: danh mục `TSA` (T1, `db/migration/catalog/`), cột `structure_rules` cùng hồ sơ TSA (T1, `db/migration/exam/`), 9 mẫu (T8, sinh bằng `build.mjs`, `db/migration/exam/`). Dấu thời gian lấy lúc mở PR, muộn hơn mọi migration trên `develop`; không `outOfOrder`; không sửa migration đã merge.
- Migration hồ sơ: chèn hồ sơ TSA khi chưa có (`ON CONFLICT DO NOTHING`), rồi chỉ đặt `structure_rules` khi đang `NULL`. Cột của 9 kỳ để `NULL`.
- Điểm cắm ở form (T9): `row-editor.tsx` và `row-list-form.tsx` gọi `kindPanels[kind][subject]` gồm `SectionHeaderPanel`, `RowPanel`, `rowRules`. T9 đăng ký sẵn năm cặp TSA với thành phần rỗng đặt ở `subject-forms/tsa/{math,reading,science}/index.ts`; T13, T14, T15 mỗi task chỉ sửa thư mục của mình.
- Luật web của bước 2 là phần tử thêm vào `formBlockingIssues` qua `rowRules`, chạy trên bản đang soạn của mọi môn (D-25); cùng bộ ca với máy chủ.
- Bộ nguồn kiểm thử chung: `backend/src/test/java/vn/unicom/thi360/exam/tsa/TsaSourceFixture.java` (T7 tạo). Mỗi IT dùng schema và mã câu riêng, không dựa vào dữ liệu dev.
- `ExamCheckRulesStamp.CURRENT` **không** đổi: đổi sẽ làm kết quả kiểm của HSA, QDA hết hiệu lực.
- Thư viện mới: `@dnd-kit/core` `^6.3.1` vào `packages/ui` (đã có ở web-admin; PR của T3 nêu lý do theo `RULES.md`). Không thư viện khác.

## B4. Kiểm thử đang có: giữ và đổi

| Kiểm thử | Xử lý | Task |
|---|---|---|
| `CatalogSystemValuesMigrationIT`, `ExamKindProfileIT`, `ExamKindSeedUpgradeIT` | Đổi số kỳ 9 → 10, thêm ca TSA; ca của 9 kỳ giữ assert | T1 |
| `ExamTemplateTotalsIT`, `ExamTemplateExtendedContractIT`, `ExamTemplateOrderIT`, `SectionRowDifficultyTemplatesIT` | Thêm 9 mẫu `TSA_*` vào danh sách kỳ vọng; mẫu cũ giữ nguyên | T8 |
| `subject-form-registry.test.ts` ("75 cặp") | 75 → 80 cặp; 75 cặp cũ giữ từng dòng | T9 |
| `exam-structure` và `subject-*` còn lại của web-admin | Giữ nguyên, xanh trước và sau | T9, T13–T15 |
| `matching.test.tsx`, `matching-math.test.tsx`, `keyboard-a11y.test.tsx`, `touch-targets.test.tsx` | Phần `select` và xem lại giữ assert; thay ca `pick` bằng ca kéo thả | T3 |
| `matching-help.test.tsx` | Đổi câu chữ dòng luật | T3 |
| kiểm thử xem trước câu ở `apps/web-admin/src/features/questions/**`, `trial-paper.test.tsx`, `attempt-player.test.tsx` | Đổi cách thao tác, **giữ** mọi assert về giá trị gửi và điểm | T10 |
| `catalog-section.test.tsx`, `StorefrontQueryServiceTest` | Thêm TSA vào danh sách | T16 (web), T1 (máy chủ nếu liệt kê cứng) |
| `question-kit-visual.spec.ts`, `attempt-visual.spec.ts` | Ảnh chuẩn của câu Ghép đôi chụp lại; ảnh câu loại khác không đổi | T3, T10 |
| `qa-nine-kinds.spec.ts`, `exam-preview-nine-kinds.spec.ts`, `published-exam-set.spec.ts`, `PublishedExamSetIT`, `PublishedExamSetProfileIT` | Thành mười kỳ, giữ ca cũ | T18, QA1 |
| `ItemGraderTest`, `HalfCreditMultipleChoiceTest`, `HscaVsatGradingIT`, `AnswerValueValidatorTest` | **Không sửa** (xanh trước) | T2, T10 |
| `ExamCheckDistributionTests`, `FlexibleSetTest`, `PaperSolverOracleTest`, `MapidRuleConflictTest`, `SubjectFormLimitsTest` | **Không sửa** (xanh trước); chỉ thêm ca mới ở lớp mới | T4–T7 |

## B5. Nơi đọc số câu của dòng phải chuyển (T5, T7, T9)

- T5: `ExamCheckRules` (các chỗ quanh dòng 422, 576, 820–881, 1228, 1329, 1355–1361, 1442 trên PR #295), `ExamCheckUnitEngine` 279, `ExamCheckPathPresenter`, `ExamCheckUnitSummary`, `ExamCheckDistribution`, `ExamStructurePresentation`, `SectionRowDifficulty`, `LiteratureScale` (chỉ đọc qua hàm, không đổi kết quả), `MapidRuleConflicts` 219–229, `PublishedExamReader`, `ExamPreviewService`, `PreviewPaperOrdering`, `PreviewCompliance`, `DefaultExamChecker` 331–335, `ExamOverview`, `exam/devdata/MiniStructure`.
- T7: `SolverInputBuilder` 528–534, 619; `MapidRuleCompiler` 181–196.
- T9 (web): `allocation.ts`, `exam-overview.ts`, `create-exam-overview*.ts`, `mapid-rules.ts`, `mapid-rule-budget.ts`, `mapid-rule-form-conflicts.ts`, `difficulty-budget.ts`, `matrix.ts`, `row-list-model.ts`, `exam-structure-draft.ts`, `exam-structure-quick-check.ts`, `part-type-counts.ts`, `exam-preview-allocation.tsx` đọc qua `row-counts.ts`.
- Kiểm thử quét nguồn `BlockCountReadersTest` (T5) và `row-counts-readers.test.ts` (T9): liệt kê mọi chỗ đọc thẳng `questionCount()`/`setCount()` của `QuestionBlock` ngoài danh sách cho phép; thêm chỗ mới thì đỏ.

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
| P-6 | Điểm mỗi câu đánh số của TSA cố định 1: form chỉ đọc, `PUT` có `requiredPointsPerQuestion` khác 1 bị từ chối | Hệ quả của D-23 |
| P-7 | Nhãn chỗ thiếu lưu trong `attempt_event.data`, đọc lại khi hỏi trạng thái; không thêm cột | Đặc tả mục 8: lượt thi không đổi lược đồ |
| P-8 | Luật web và máy chủ kiểm bằng một bộ ca JSON chung | R-5 "web và máy chủ dùng cùng phép kiểm" |
| P-9 | Hai PR cuối (web và máy chủ; app) | R-12, R-14: phát hành web không chờ app |
| P-10 | Máy trạng thái kéo thả thuần, một bộ ca cho ba nền tảng | AC-64 đến AC-72, AC-95, AC-96, AC-76 cùng kết quả |

# Phần C: Pipeline

## C1. Bảng phụ thuộc

Total weight: 134

| Task | Phụ thuộc cứng | Phụ thuộc mềm | Sóng | Điểm | Rủi ro |
|---|---|---|---|---|---|
| T1 | G3, G-2915 | - | 1 | 8 | cao |
| T2 | G3 | - | 1 | 4 | cao |
| T3 | G3 | - | 1 | 6 | cao |
| T4 | G3 | - | 1 | 9 | cao |
| T5 | T1 | - | 2 | 6 | cao |
| T6 | T1 | T5 | 2 | 8 | cao |
| T7 | T1, T4 | T5 | 2 | 8 | cao |
| T8 | T1 | - | 2 | 5 | cao |
| T9 | T1 | - | 2 | 8 | cao |
| T10 | T3 | - | 2 | 4 | cao |
| T11 | T5, T6, T7 | T8 | 3 | 7 | cao |
| T12 | T2, T7 | T11 | 3 | 4 | cao |
| T13 | T9 | T6, T8 | 3 | 8 | cao |
| T14 | T9 | T6, T8 | 3 | 5 | chuẩn |
| T15 | T9 | T6, T8, T13 | 3 | 7 | cao |
| T16 | T2, T10 | - | 3 | 3 | chuẩn |
| T17 | T9, T11 | T8 | 4 | 3 | chuẩn |
| T18 | T7, T8, T11, T12 | - | 4 | 6 | cao |
| T19 | T10, T11, T12 | T13, T14, T15 | 4 | 2 | chuẩn |
| QA1 | T1, T2, T3, T4, T5, T6, T7, T8, T9, T10, T11, T12, T13, T14, T15, T16, T17, T18, T19 | - | 5 | 8 | cao |
| A1 | G-2820, T2, T3, T12 | - | 4 | 2 | cao |
| AND | A1 | - | 5 | 5 | cao |
| IOS | A1 | - | 5 | 5 | cao |
| QA | QA1, AND, IOS | - | 6 | 3 | cao |

## C2. Sơ đồ

```text
Wave 1  T1 hợp đồng    T2 chấm        T3 kéo thả     T4 bộ giải
          │              │              │              │
Wave 2  T5 đếm · T6 luật lưu · T7 nguồn câu(◄T4) · T8 mẫu · T9 nền form     T10 kéo thả web(◄T3)
          │                                                                  │
Wave 3  T11 kiểm(◄T5,T6,T7) · T12 chỗ thiếu(◄T2,T7) · T13 Toán · T14 Đọc hiểu · T15 Khoa học · T16 học viên(◄T2,T10)
          │
Wave 4  T17 xem trước · T18 bộ nguồn, sinh đề, lượt thi · T19 tài liệu        A1 hợp đồng app(◄G-2820)
          │                                                                  │
Wave 5  QA1 nghiệm thu web, máy chủ → PR 1                                    AND · IOS
          └──────────────────────────────┬───────────────────────────────────┘
Wave 6                                   QA nghiệm thu cuối → PR 2
```

## C3. Đường găng, ưu tiên, máy gợi ý

- Đường găng: T4 → T7 → T11 → T18 → QA1 → QA (T1 song song với T4). Mở trước: T1 và T4, rồi T7, T6, T9.
- Tối đa 6 lane cùng lúc. Wave 2 có sáu lane: nếu hết chỗ thì giữ T8, rồi T10. Nhánh app (A1, AND, IOS) chạy độc lập với wave 4 và 5 khi `G-2820` đạt.
- Máy là gợi ý, Orchestrator được đổi theo tải:

| Máy | Lane gợi ý | Ghi chú |
|---|---|---|
| `cty` | T1, T4, T5, T6, T9, T13, T15 | Không có Android SDK |
| `oracle` (`bro`) | T7, T8, T11, T12, T18 | IT và E2E nặng qua cloud runner |
| `local` | AND; T3, T10, T14, T16, T19 khi rảnh RAM | Không Docker, không IT; E2E gửi cloud runner |
| `devin-mac` | IOS | Tối đa hai lane iOS cùng lúc, tính cả lane của đợt app |
| cloud runner `thi360` | `BE-ALL`, `WEB-ALL`, E2E của mọi lane, QA1 | — |

## C4. Phủ đặc tả

| Yêu cầu | Tiêu chí → task (kiểm cuối ở QA1; phần app ở QA) |
|---|---|
| R-1 | AC-1: T1, T9 · AC-2: T1 · AC-3: T16 · AC-4: T1 |
| R-2 | AC-5: T8 · AC-6: T8 · AC-7: T8 · AC-8: T8, T9 |
| R-3 | AC-9: T8, T13 · AC-10: T7, T18 · AC-11: T11 · AC-12: T13 · AC-13: T6, T13 · AC-14: T13 · AC-15: T6 · AC-77: T6, T13 · AC-78: T11 · AC-79: T6, T13 · AC-97: T1, T13 · AC-98: T1, T13 · AC-99: T6, T13 · AC-100: T1, T13 · AC-101: T5, T6, T13 · AC-102: T13 · AC-103: T1, T6, T15 · AC-107: T6, T13 · AC-108: T6, T13 |
| R-4 | AC-16: T8, T14 · AC-17: T7, T11 · AC-18: T7 · AC-19: T18 · AC-20: T4, T14, T18 · AC-80: T7 · AC-81: T6, T14 · AC-82: T7 · AC-104: T6, T14 · AC-109: T6, T14 |
| R-5 | AC-21: T8, T15 · AC-22: T4, T11 · AC-23: T11 · AC-24: T7, T11 · AC-25: T6, T14 · AC-26: T7 · AC-27: T11, T15, T17 · AC-28: T6 · AC-83: T6, T7, T15 · AC-84: T4, T11, T15 · AC-91: T6, T15 · AC-92: T6, T15 · AC-105: T4, T18 · AC-106: T6, T11, T15 |
| R-6 | AC-29: T13 · AC-30: T5, T13 · AC-31: T8, T11, T13 · AC-32: T7 · AC-85: T8, T11, T13 · AC-86: T8 · AC-93: T8, T11, T15 |
| R-7 | AC-33: T2 · AC-34: T2 · AC-35: T2 · AC-36: T2 · AC-37: T2, T18 · AC-38: T2 · AC-39: T2 · AC-87: T2 · AC-88: T2 · AC-94: T6, T7, T9 |
| R-8 | AC-40: T18 · AC-41: T9, T18 · AC-42: T6, T9 · AC-43: T9 · AC-89: T5, T18 |
| R-9 | AC-44: T9 · AC-45: T9 · AC-46: T6, T9 · AC-47: T9, T13, T14, T15 · AC-48: T9 · AC-90: T9 |
| R-10 | AC-49: T17 · AC-50: T17 · AC-51: T11, T17 · AC-52: T11 |
| R-11 | AC-53: T16 · AC-54: T18 · AC-55: T18 · AC-56: T18 · AC-57: T12 · AC-58: T2 · AC-59: T18 |
| R-12 | AC-60: T12 · AC-61: A1 |
| R-13 | AC-62: QA1 (mỗi task thêm khóa tự chạy kiểm thử so khóa) · AC-63: T16, QA1; tài liệu: T19 |
| R-14 | AC-64: T3 · AC-65: T3 · AC-66: T3 · AC-67: T3, T10 · AC-68: T3 · AC-69: T3 · AC-70: T3 · AC-71: T3 · AC-72: T3, T10 · AC-73: T10 · AC-74: T16 · AC-75: T10 · AC-76: AND, IOS · AC-95: T3 · AC-96: T3, T10 |
| Mục 9 (phi chức năng) | Quyền: T6 · Hiệu năng sinh và kiểm: T4, T7, T18 · Tương thích: T2, T5, T7 · Ngôn ngữ và giao diện: QA1 · Tiếp cận: T3, T13, T14, T15 |

# Phần D: Hợp đồng từng task

## T1 · Hợp đồng cấu trúc, luật của kỳ, danh mục và hồ sơ TSA

**Đặc tả:** R-1; phần mô hình của R-3 đến R-7; AC-1, AC-2, AC-4; số học của AC-97, AC-98, AC-100, AC-103; D-8, D-26, D-27; P-2, P-3.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Các trường tùy chọn và `ExamKindStructureRules` ở B1; `ResolvedCounts` và `Percentages` thuần, không Spring.
- Hình thức dòng câu đơn là hợp loại trừ `RowForm = COUNT | PERCENT | REMAINDER`; hình thức chùm là `SetForm = FIXED | FLEXIBLE | RANGED`.

**Sản phẩm:**

- Trường mới ở các record, codec, `ExamStructureOps` (gán id, sinh lại id khi nhân bản, `restoreTemplateOwned`) giữ đủ mọi trường; id dòng `topicMatrix` được gán và sinh lại như id nhóm.
- Migration danh mục `TSA`, migration cột `structure_rules` và hồ sơ TSA; `GET /exam-kinds` trả `structureRules`.
- `ExamStructureValidator.validate(doc, maxTopicQuotas, rules)`; mọi nơi gọi truyền luật của kỳ. Luật mặc định cho kết quả như hôm nay.
- `BlockCounts.resolve`, `Percentages`; `percent.json` cùng trình đọc ca ở Java và TypeScript.
- `MAPID_RULE_KINDS` có `TSA`; `ContentReferenceService` và `StorefrontQueryService` nhận kỳ mới (làm mới bộ đệm như H-SCA, V-SAT).
- `OPENAPI` và kiểu ở `packages/api-client`.

**Phạm vi sửa:** `backend/src/main/java/vn/unicom/thi360/exam/{domain,api}/**` (trừ `domain/solver/**`); trong `exam/application/`: `ExamKindService`, `ExamService` (tập kỳ và chữ ký gọi), `ContentReferenceService`; `db/migration/{catalog,exam}/`; `contracts/exam-structure/**`; `.github/workflows/{backend,web}.yml` (chỉ `paths`); `packages/api-client/**`; kiểm thử tương ứng.

**Ngoài phạm vi:** luật TSA cụ thể (T6), chuyển nơi đọc số câu (T5), mẫu (T8), form web (T9).

**Nghiệm thu:**

- AC-1: môi trường vừa migration có `TSA` trong nhóm `EXAM` sau V-SAT, hồ sơ đúng R-1 (TSA AC 1 phía máy chủ); hồ sơ TSA do quản trị viên tạo trước migration giữ nguyên mọi cột cũ. (đỏ trước)
- AC-2: sửa mã hoặc xóa `TSA` bị từ chối bằng đúng lỗi của giá trị hệ thống; đổi tên lưu được (TSA AC 2).
- AC-3: `PUT /structure` có `mapidMode` cho TSA được nhận; kỳ tự thêm vẫn `MAPID_KIND_NOT_ALLOWED` (TSA AC 4). (đỏ trước)
- AC-4: cấu trúc có đủ trường mới đi qua lưu, đọc, nhân bản, nạp lại mà không mất trường nào; id dòng bảng chuyên đề đổi khi nhân bản. (đỏ trước)
- AC-5: bài và mẫu của 9 kỳ: JSON ghi ra và `structure_hash` giống từng byte trước thay đổi. (xanh trước)
- AC-6: `Percentages` và `BlockCounts.resolve` cho đúng mọi ca `percent.json`: TSA AC 97, 98, 100, 103; hòa theo thứ tự; trộn "Đúng" và "Ít nhất"; tổng "Đúng" > 100 % không quy đổi; với tỷ lệ nguyên bằng `LargestRemainderApportioner`; chùm và dòng bỏ qua giữ nghĩa cũ (đối chứng của TSA AC 101). (đỏ trước)
- AC-7: `PUT /exam-kinds/{id}` không đổi, không xóa `structure_rules`; người thiếu quyền nhận 403.

**Ảnh hưởng ngoài task:**

- Mọi nơi dựng `QuestionBlock`, `ExamSection`, `MapidRule` (`MapidRuleCompiler`, `MiniStructure`, `ExamStructurePresentation`, `ExamStructureOps`) → biên dịch và `ExamStructureFieldPassThroughTest`, `ExamStructureFieldChainIT` [owner: T1]
- Danh sách kỳ ở cổng học viên (`commerce/storefront`) → `StorefrontQueryServiceTest` [owner: T1]
- Hash cấu trúc của bản kiểm đã lưu (`ExamCheckValidity`) → `ExamCheckValidityIT` [owner: T1]
- Cấu hình phiên bản công bố (`ExamPublishService.configSql`) → `ExamPublishRulesChangedIT`, `ExamVersionChangesTest` xanh, không thêm khóa [owner: T1]
- Hợp đồng mobile (`contracts/mobile/openapi-mobile.json`) → `MobileOpenApiExportIT` không có khác biệt [owner: T1]
- Form web nhận trường mới (`apps/web-admin/.../api-mapping.ts`) → `api-mapping.test.ts` [owner: T9]

**Kiểm thử:**

- AC-1: `TsaKindMigrationIT` (mới: CSDL trống; CSDL có hồ sơ TSA tự tạo; CSDL có bài của 9 kỳ), tích hợp, `BE-IT TsaKindMigrationIT,CatalogSystemValuesMigrationIT,ExamKindProfileIT,ExamKindSeedUpgradeIT`
- AC-2: `CatalogSystemValuesMigrationIT` ca TSA, tích hợp, `BE-IT CatalogSystemValuesMigrationIT`
- AC-3: `ExamMapidRulesIT` ca TSA và kỳ tự thêm, tích hợp, `BE-IT ExamMapidRulesIT`
- AC-4: `TsaStructureFieldsIT` (mới), `ExamStructureFieldPassThroughTest`, `BE-IT TsaStructureFieldsIT,ExamStructureFieldChainIT` và `BE-UT ExamStructureFieldPassThroughTest`
- AC-5: `StructureByteStabilityIT` (mới: ảnh chụp JSON và hash của mọi mẫu, sinh trên SHA gốc), `BE-IT StructureByteStabilityIT`
- AC-6: `PercentCasesTest`, `BlockCountsTest` (mới), đơn vị, `BE-UT PercentCasesTest,BlockCountsTest,ExamCheckDistributionTests,QuotaApportionerTest`
- AC-7: `ExamKindProfileIT` ca giữ cột và 403, `BE-IT ExamKindProfileIT`
- Hồi quy: `BE-IT ExamStructureFieldChainIT,ExamCheckValidityIT,ExamPublishRulesChangedIT,MobileOpenApiExportIT`, `BE-UT StorefrontQueryServiceTest,ExamVersionChangesTest`, `pnpm --filter @thi360/api-client typecheck`
- Rủi ro: migration chạy hai lần và trên CSDL có dữ liệu giống demo (6.515 nút MAPID, 5 cấp); đỏ trước ở AC-1, AC-3, AC-4, AC-6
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
- AC-6: kiểm thử chấm của 9 kỳ xanh không sửa; phản hồi của lượt kỳ khác không có `scoringPresentation` (TSA AC 39). (xanh trước)
- AC-7: chấm lại cùng lượt hai lần, và hai yêu cầu nộp cùng lúc, cho một kết quả.

**Ảnh hưởng ngoài task:**

- Chấm H-SCA nửa điểm, V-SAT theo bảng (`GradingPolicies`, `ItemGrader`) → `HalfCreditMultipleChoiceTest`, `HscaVsatGradingIT`, `ItemGraderTest` không sửa assert [owner: T2]
- Xem lại của web và app đọc trạng thái câu (`AttemptReviewResponse`) → `AttemptReviewIT`, `StudentApiForbiddenKeysIT` [owner: T2]
- Hợp đồng mobile → `MobileOpenApiExportIT` chỉ thêm trường tùy chọn [owner: T12]
- Chấm tự luận và hàng chấm tay (`EssayGradingIT`) → `EssayGradingIT` xanh [owner: T2]

**Kiểm thử:**

- AC-1: `WholeItemGradingTest` (mới), đơn vị, `BE-UT WholeItemGradingTest`
- AC-2: `TsaGradingParityIT` (mới, một tệp dữ liệu cho hai đường), `BE-IT TsaGradingParityIT,PreviewGradingIT`
- AC-3: `WholeItemGradingTest` ca trả lời ngắn và `TsaGradingParityIT` ca phiên bản, `BE-UT WholeItemGradingTest`
- AC-4: `TsaVersionPinnedIT` (mới), `BE-IT TsaVersionPinnedIT,AttemptReviewIT`
- AC-5: `AttemptSegmentResultBuilderTest` ca Khoa học và `TsaGradingParityIT` ca 30/12/25, `BE-UT AttemptSegmentResultBuilderTest`
- AC-6: `BE-UT ItemGraderTest,HalfCreditMultipleChoiceTest,ScoreAggregatorTest` và `BE-IT HscaVsatGradingIT,AttemptGradingIT,AttemptResultIT`
- AC-7: `TsaGradingParityIT` ca chấm lại, `BE-IT AttemptSubmitIdempotencyIT,AttemptCloseConcurrencyIT`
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

- `matchingReducer` thuần, `matching-drag-cases.json`, chế độ `matchUi="drag"` (mặc định của chế độ làm bài), giữ `select` để quay lui từng đường; bỏ `pick`.
- Kéo bằng chuột và cảm ứng (giữ 150 ms), bấm hai lượt, bàn phím, vùng thông báo, khay ghim ở khung hẹp, khóa giữa thao tác.
- Trang thử thành phần có công tắc `drag` / `select`; chuỗi `question.drag` vi, en.

**Phạm vi sửa:** `packages/ui/src/question/{matching*.tsx,matching-reducer.ts,match-select.tsx,question.tsx,types.ts}` và `__tests__`; `packages/ui/src/messages/ui-strings.ts`; `packages/ui/package.json`, `pnpm-lock.yaml`; `apps/web-student/src/app/dev/question-kit/**`; `contracts/question/**`; `e2e/tests/{matching-drag,question-kit-visual}.spec.ts`.

**Ngoài phạm vi:** nối vào màn làm bài và web quản trị (T10), nhãn "Kéo thả" và ghi chú (T16), app.

**Nghiệm thu:**

- AC-1: mọi ca `matching-drag-cases.json` xanh, gồm chuỗi của TSA AC 64, 65, 66, 67, 95 và số lần phát thay đổi đúng một. (đỏ trước)
- AC-2: bàn phím và vùng thông báo đúng TSA AC 68; bấm hai lượt đúng TSA AC 69, 95 trên màn cảm ứng.
- AC-3: khóa khi đang cầm (chuột, ngón tay, bàn phím) hủy thao tác, không phát thay đổi, sự kiện đến sau bị bỏ qua (TSA AC 72, 96). (đỏ trước)
- AC-4: 320 px và cỡ chữ 200 % không cuộn ngang, mục tiêu chạm ≥ 44 × 44 px, khay ghim, tự cuộn khi kéo sát mép (TSA AC 70).
- AC-5: công thức và ảnh vẽ đủ ở khay, lúc kéo, trong ô (TSA AC 71).
- AC-6: giá trị không bao giờ có hai mục trái cùng lựa chọn khi `reuseRight = false`, kể cả với chuỗi sự kiện ngẫu nhiên; thả ra ngoài không đổi giá trị.
- AC-7: `matchUi="select"` và bảng xem lại cho cùng kết quả như trước. (xanh trước)

**Ảnh hưởng ngoài task:**

- Câu Ghép đôi ở làm bài web học viên (`attempt-player.tsx`) → giữ `matchUi="select"` tường minh cho tới T10, `attempt-player.test.tsx` xanh [owner: T3]
- Câu Ghép đôi ở làm thử đề (`trial-paper-view.tsx`) → như trên, `trial-paper.test.tsx` xanh [owner: T3]
- Kích thước gói web học viên (`@dnd-kit/core`) → `E2E ui-bundle-boundary.spec.ts` [owner: T3]
- Trang thử thành phần (`question-kit-demo.tsx`, `samples.ts`) → `E2E question-kit-visual.spec.ts` [owner: T3]

**Kiểm thử:**

- AC-1: `matching-reducer.test.ts` (mới, đọc bộ ca JSON) và `matching-drag.test.tsx` (mới), `UI matching`
- AC-2: `keyboard-a11y.test.tsx`, `matching-drag.test.tsx` (axe, vùng thông báo), `UI keyboard-a11y`
- AC-3: `matching-drag.test.tsx` ca khóa theo ba cách, `UI matching-drag`
- AC-4: `matching-drag.spec.ts` (Playwright, chuột và `hasTouch`, 320 px, cỡ chữ 200 %), `touch-targets.test.tsx`; `E2E matching-drag.spec.ts`, `UI touch-targets`
- AC-5: `matching-math.test.tsx` và `matching-drag.spec.ts` ca ảnh, `UI matching-math`
- AC-6: `matching-reducer.test.ts` ca sinh ngẫu nhiên có hạt giống cố định, `UI matching-reducer`
- AC-7: `matching.test.tsx`, `review-mode.test.tsx`, `review-part-results.test.tsx`, `UI matching review`
- Hồi quy: `WS attempt-player`, `WA trial-paper`, `E2E ui-bundle-boundary.spec.ts`, `E2E question-kit-visual.spec.ts`, `UI source-scan`
- Rủi ro: đỏ trước ở AC-1, AC-3; hai sự kiện liên tiếp trong một khung hình chỉ phát đúng số thay đổi
- Dữ liệu: fixture của `packages/ui`, không cần máy chủ
- Không kiểm: đầu đọc màn hình thật (kiểm ở QA1 bằng NVDA một lượt); app

**Thiết kế:** R-14 "Bố cục"; `DESIGN.md` (màu, khoảng cách, thành phần có sẵn); không có canvas.

## T4 · Bộ giải: chùm trong khoảng, "ít nhất N", bảng chuyên đề

**Đặc tả:** phần bộ sinh của R-3, R-4, R-5; AC-20, AC-22, AC-84, AC-105 ở mức bộ giải; D-16, D-19, D-24; mục 9 hiệu năng.

**Chủ lane:** lead, focus: `PathSearch`, `Prep`, `TopicAssignments`

**Cấu trúc dữ liệu:**

- `RANGED_SET`, `setTotal`, `AnswerTarget`, `TopicCell` ở B1; `CountingUnit` thêm `answerFormat`, `gradeCode`.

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
- AC-4: TSA AC 84: hai ô cùng nút cần hai câu; tranh câu X/Y đạt ở mọi hoán vị dòng; câu khác khối lớp không tính; ô 0 không ràng buộc; thiếu thì nêu đúng ô. (đỏ trước)
- AC-5: "Đúng 10" + "Ít nhất 1" trên 13 câu: 10 + 2 + 1 đạt; 11 Một lựa chọn không đạt, kể cả câu thứ 11 là câu con; câu ngắn không định dạng không tính.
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
- AC-5: `AnswerAtLeastTest` (mới), `BE-UT AnswerAtLeastTest`
- AC-6: `TsaSolverPerfTest` (mới), `BE-UT TsaSolverPerfTest`, chạy trên cloud runner, ghi số đo từng hạt
- AC-7: `SolverSeedStabilityTest` (mới: hash đề của bộ ca cố định sinh trên SHA gốc), `BE-UT SolverSeedStabilityTest,PaperSolverSpecCasesTest,FlexibleSetTest,FlexibleSetPerfTest,MapidCapPerfTest,PaperSolverPerfTest,FlowVsSearchAgreementTest`
- Hồi quy: `BE-UT 'vn.unicom.thi360.exam.domain.solver.*Test'` và `BE-IT PaperGenerationIT,PaperGenerationHsaIT,PaperGenerationVactIT`
- Rủi ro: đỏ trước ở AC-1, AC-2, AC-4; hết hạn giữa chừng (`SteppingClock`) không trả INVALID; ràng buộc trống, biên 1 và 20 chùm
- Dữ liệu: sinh trong bộ nhớ, hạt giống cố định
- Không kiểm: CSDL (T7, T18)

**Thiết kế:** `docs/specs/2026-11-17-pbi04-dot-2b.md` mục bộ giải; R-5.

## T5 · Chuyển mọi nơi đọc số câu sang hàm đếm chung

**Đặc tả:** R-3 ("Số câu của dòng theo tỷ lệ", "Hàm đếm chung"), R-8 dải câu; AC-30 (trần dòng), AC-101, AC-89 (dải câu); D-26, D-28.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Chỉ tiêu thụ `BlockCounts.resolve`; `positionRange` chỉ thêm nhánh dòng tỷ lệ.

**Sản phẩm:**

- Mọi nơi ở B5 (phần T5) đọc qua `ResolvedCounts`; ma trận và chỉ tiêu phần trăm một chữ số thập phân ở `ExamCheckQuantities`, `ExamCheckDistribution`.
- `BlockCountReadersTest` quét nguồn.

**Phạm vi sửa:** các tệp B5 phần T5, `ExamCheckQuantities.java`, kiểm thử tương ứng.

**Ngoài phạm vi:** `SolverInputBuilder`, `MapidRuleCompiler` (T7); luật lưu mới (T6); mã web (T9).

**Nghiệm thu:**

- AC-1: hai dòng 50 % / 50 % mục tiêu 9: mẫu số ma trận dòng, R-16 và ngân sách MAPID dùng 5 và 4; không `SECTION_TOTAL_MISMATCH`; `positionRange` 1–5 và 6–9; đổi thứ tự thì dải đổi theo (TSA AC 101). (đỏ trước)
- AC-2: quy tắc "đúng 5" ở dòng trần 4 là `MAPID_RULE_CONFLICT`; đưa dòng lên đầu thì hết (TSA AC 30, 101).
- AC-3: ma trận 42,5 % quy đổi đúng ở kiểm toàn bài; tỷ lệ nguyên của kỳ khác cho cùng kết quả như trước (TSA AC 99). (xanh trước cho vế sau)
- AC-4: kỳ cũ: dòng phần còn lại giữ `positionRange` rỗng, B 1–4; đối chứng chùm và dòng bỏ qua tổng 6; bài FULL 39 câu Toán cho dải 40–59, 60–73, 74–86, 87–99 (TSA AC 89, 101). (xanh trước cho vế kỳ cũ)
- AC-5: không còn chỗ đọc thẳng ngoài danh sách cho phép.

**Ảnh hưởng ngoài task:**

- Kết quả kiểm của mọi bài kỳ cũ (`ExamCheckRules`, `ExamCheckUnitEngine`) → `ExamCheckRealTemplatesIT`, `ExamCheckCompletionIT`, `ExamCheckUnitReuseIT` [owner: T5]
- Thang Ngữ văn FTM R-17 (`LiteratureScale`) → `LiteratureScaleTest`, `ExamLiteratureRowsIT` [owner: T5]
- Số câu ở danh sách bài, phiên bản, thẻ bán (`PublishedExamReader`, `ExamOverview`) → `PublishedExamPortIT`, `ExamOverviewIT`, `ExamPublishedTotalsIT` [owner: T5]
- Bộ sinh đọc cùng số (`SolverInputBuilder`) → `SolverInputBuilderTest` ca tỷ lệ [owner: T7]

**Kiểm thử:**

- AC-1: `PercentRowsIT` (mới), `SectionRowDifficultyTest`, `ExamStructurePresentationTest`; `BE-IT PercentRowsIT`, `BE-UT SectionRowDifficultyTest,ExamStructurePresentationTest`
- AC-2: `MapidRuleConflictTest` (lớp cũ không sửa) và `PercentRowMapidTest` (mới), `BE-UT MapidRuleConflictTest,PercentRowMapidTest`
- AC-3: `ExamCheckDistributionTests` (không sửa), `PercentRowsIT` ca 42,5 %, `BE-UT ExamCheckDistributionTests`
- AC-4: `ExamStructurePresentationTest` ca kỳ cũ và ca FULL 39, `BE-UT ExamStructurePresentationTest`
- AC-5: `BlockCountReadersTest` (mới), `BE-UT BlockCountReadersTest`
- Hồi quy: `BE-IT ExamCheckRealTemplatesIT,ExamCheckCompletionIT,ExamCheckUnitReuseIT,ExamLiteratureRowsIT,PublishedExamPortIT,ExamOverviewIT,ExamPublishedTotalsIT` và `BE-UT LiteratureScaleTest`
- Rủi ro: đỏ trước ở AC-1, AC-2; tổng tỷ lệ 90 % và 110 % không ném lỗi ở đường đọc
- Dữ liệu: cấu trúc dựng trong kiểm thử
- Không kiểm: giao diện

**Thiết kế:** R-3; B5.

## T6 · Luật lưu và luật kiểm cấu trúc của TSA ở máy chủ

**Đặc tả:** R-3 đến R-9 phần từ chối khi lưu; AC-13, AC-15, AC-25, AC-28, AC-42, AC-46, AC-77, AC-79, AC-81, AC-83, AC-91, AC-92, AC-94, AC-99, AC-101, AC-103, AC-104, AC-106 (a, d), AC-107, AC-108, AC-109; D-8, D-14, D-19, D-19a, D-23, D-28; P-1, P-6.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `KindStructureRuleSet.check(kindRules, scope, stored?, incoming) → List<Violation { code, severity: SAVE | CHECK, target { sectionId, blockId?, rowId?, position?, field } }>`; `SAVE` chặn `PUT`, `CHECK` chỉ chặn kiểm và công bố.

**Sản phẩm:**

- `KindStructureRuleSet` (gói `exam/application/structure/`), gồm: loại câu cho phép ở mọi trường; điểm 1; khoảng chùm và phép chia số nguyên k; giới hạn Khoa học nhiều dòng (tồn tại kᵢ), khóa 14/13/13, mục câu số; chỉ tiêu trùng, chồng, tổng; phủ điều kiện vị trí theo từng chiều; hình thức dòng tỷ lệ, tổng 100 %, dòng 0 câu; quy tắc trỏ nhóm không còn; cổng R-16; trần nhóm 60; giới hạn 20 dòng chuyên đề; xung đột bảng chuyên đề với nguồn môn; thời lượng bài `SUBJECT` (CHECK).
- Một dòng gọi ở `updateStructure` và một dòng ở `ExamCheckRules`; mã lỗi và thông điệp vi, en; `save-rules.json`, `r16-unit.json`.

**Phạm vi sửa:** `backend/.../exam/application/structure/**` (mới), `ExamStructureValidator.java`, `ExamCheckRules.java` và `ExamService.updateStructure` (chỉ điểm gọi), `ExamErrorCodes.java`, `messages*.properties`, `contracts/exam-structure/cases/{save-rules,r16-unit}.json`, kiểm thử.

**Ngoài phạm vi:** thông điệp thiếu nguồn (T11), form (T13–T15), `SubjectFormLimits` của HSA, QDA, cổng R-16 ở kỳ khác.

**Nghiệm thu:**

- AC-1: mọi ca `save-rules.json` đúng ở máy chủ, revision không đổi khi từ chối, gồm: TSA AC 15 (60 và 61 dòng; HSA 31 nhóm vẫn bị từ chối), 25, 81, 83, 91, 94, 99, 101, 103, 104, 108, 109, quy tắc trỏ nhóm mất của 77, điểm khác 1. (đỏ trước)
- AC-2: cổng R-16: TSA AC 79, 92, 107 đủ từng câu: bỏ trần dương bị từ chối; làm tăng mức vượt bị từ chối; sửa giảm dần được; chưa có trần thì không lỗi; phân đủ thì mức trống là trần 0; kỳ khác `PUT` như hôm nay. (đỏ trước)
- AC-3: hai lần `PUT` cùng `expectedRevision` (một hợp lệ, một vi phạm): đúng một kết quả, so với bản lưu **trong cùng giao dịch** nên không lọt qua cổng R-16 do đua.
- AC-4: lệch mục tiêu (47/40, TSA AC 13, 46) lưu nháp được, kiểm và công bố bị chặn; vi phạm giới hạn cứng không lưu được.
- AC-5: bài `SUBJECT` trống thời lượng: công bố bị chặn, lỗi trỏ ô thời lượng; xem trước mở được (TSA AC 42).
- AC-6: TSA AC 106 (a) không lỗi xung đột; (d) lỗi xung đột tại dòng dù ngân hàng có câu.
- AC-7: HSA, QDA giữ `SECTION_SET_COUNT_RANGE`, `SHORT_ANSWER_MIN`; TSA không bao giờ có hai mã đó (TSA AC 28); V-ACT chỉ MAPID ở một vị trí: lưu không sửa, không lỗi mới (TSA AC 104). (xanh trước)
- AC-8: người thiếu quyền `PUT` bài TSA nhận 403; thân rác (số âm, khoảng đảo, `null`, danh sách dài hơn giới hạn) nhận 4xx, không 500.

**Ảnh hưởng ngoài task:**

- Lưu cấu trúc của 9 kỳ (`ExamService.updateStructure`) → `ExamStructureIT`, `ExamMapidRulesIT`, `ExamLiteratureRowsIT`, `ExamSectionRowDifficultyIT` [owner: T6]
- Tạo, nạp lại, nhân bản bài (gọi `validate`) → `ExamCreateIT`, `ExamTemplateReloadIT` [owner: T6]
- Công bố (`ExamPublishService`) → `ExamPublishRulesChangedIT`, `ExamPublishIdempotencyIT` [owner: T6]
- Web đọc mã lỗi mới (`save-errors-real.test.tsx`) → `WA save-errors-real` [owner: T9]

**Kiểm thử:**

- AC-1: `KindStructureRuleCasesTest` (đọc JSON) và `TsaStructureSaveIT` (mới, `PUT` thật), `BE-UT KindStructureRuleCasesTest`, `BE-IT TsaStructureSaveIT`
- AC-2: `TsaR16GateTest` và `TsaStructureSaveIT` ca R-16, `BE-UT TsaR16GateTest`
- AC-3: `TsaStructureSaveConcurrencyIT` (mới), `BE-IT TsaStructureSaveConcurrencyIT`
- AC-4: `TsaStructureSaveIT` ca lệch mục tiêu, `BE-IT TsaStructureSaveIT`
- AC-5: `TsaPublishDurationIT` (mới), `BE-IT TsaPublishDurationIT`
- AC-6: `KindStructureRuleCasesTest` ca xung đột, `BE-UT KindStructureRuleCasesTest`
- AC-7: `BE-IT ExamCheckSubjectLimitsIT,ExamCheckSubjectLimitsTemplatesIT`, `BE-UT SubjectFormLimitsTest,ExamStructureValidatorTests,MapidRuleValidatorTest`
- AC-8: `TsaStructureSaveIT` ca 403 và thân rác, `BE-IT TsaStructureSaveIT`
- Hồi quy: `BE-IT ExamStructureIT,ExamMapidRulesIT,ExamLiteratureRowsIT,ExamSectionRowDifficultyIT,ExamCreateIT,ExamTemplateReloadIT,ExamPublishRulesChangedIT,ExamPublishIdempotencyIT`
- Rủi ro: đỏ trước ở AC-1, AC-2; phép "tồn tại kᵢ" so với vét cạn trên mọi tổ hợp ≤ 3 dòng, tổng ≤ 20
- Dữ liệu: cấu trúc trong JSON; IT tạo bài TSA không mẫu
- Không kiểm: nguồn câu (T11)

**Thiết kế:** R-3 đến R-9; FTM R-16, R-18.

## T7 · Bộ lọc nguồn và đầu vào bộ sinh

**Đặc tả:** R-4, R-5, R-6, R-7 phần nguồn; AC-10, AC-17 (chẩn đoán), AC-18, AC-24, AC-26, AC-32, AC-80, AC-82, AC-83, AC-94; D-15, D-16, D-23; P-5; mục 9 hiệu năng.

**Chủ lane:** lead, focus: `SolverInputBuilder`

**Cấu trúc dữ liệu:**

- `Filter.unitRules`, `ChildCondition.difficulty`, `SetRejection` ở B1; đầu vào bộ giải chỉ nhận số đã quy đổi.

**Sản phẩm:**

- `QuestionSourceAdapter`: hình dạng nhiều giá trị; độ khó theo vị trí; luật loại và hình dạng theo loại thật của từng câu con; `explainSets`; đếm `answerFormat` trên từng câu.
- `SolverInputBuilder`: `RANGED_SET`, `setTotal`, `AnswerTarget`, `TopicCell`, `positionRow`, số từ `ResolvedCounts`; `MapidRuleCompiler` giữ `topicMatrix`, quy tắc chỉ có mã chưa giải khớp không câu nào.
- `TsaSourceFixture` và `TsaGenerationPerfIT`.

**Phạm vi sửa:** `backend/.../questionbank/spi/QuestionSourcePort.java`, `questionbank/application/QuestionSourceAdapter.java`, `exam/application/{SolverInputBuilder,MapidRuleCompiler,CompiledMapidRules,AnswerQuotaCounting,ExamCheckSources}.java`, kiểm thử, `exam/tsa/TsaSourceFixture.java`.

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

**Ảnh hưởng ngoài task:**

- Đếm nguồn và lọc của mọi kỳ (`QuestionSourcePort` dùng ở `ExamCheckSources`, `ExamPreviewService`, `DefaultExamChecker`) → `ExamFilterShortageIT`, `MapidSourceSameNodeIT`, `MapidExclusionIT` [owner: T7]
- Nhớ kết quả kiểm theo dấu vân (`ExamCheckUnitFingerprint`) phải đổi khi `unitRules`, `topicMatrix` đổi → `ExamCheckUnitFingerprintTests` thêm ca [owner: T7]
- Nhóm âm thanh (`ExamAudioChildTypeShortageIT`) → xanh [owner: T7]
- Bản kiểm đã lưu của 9 kỳ không được hết hiệu lực vì dấu vân → `ExamCheckUnitReuseIT` và so dấu vân trước, sau [owner: T7]

**Kiểm thử:**

- AC-1: `TsaSourceFilterIT` (mới; ba đường cùng dữ liệu), `BE-IT TsaSourceFilterIT`
- AC-2: `TsaChildPositionIT` (mới), `MapidSourceSameNodeIT`, `BE-IT TsaChildPositionIT,MapidSourceSameNodeIT`
- AC-3: `TsaChildPositionIT` ca `explainSets`, `BE-IT TsaChildPositionIT`
- AC-4: `TsaAnswerFormatIT` (mới), `BE-IT TsaAnswerFormatIT`
- AC-5: `MapidRuleCompilerTest` (ca mới ở lớp riêng `TsaMapidCompileTest`), `BE-UT MapidRuleCompilerTest,TsaMapidCompileTest`
- AC-6: `TsaGenerationIT` (mới, danh sách hạt giống trong tệp), `BE-IT TsaGenerationIT`
- AC-7: `PaperSeedStabilityIT` (mới: hash đề sinh trên SHA gốc của HSA, V-ACT, QDA, THPTQG), `BE-IT PaperSeedStabilityIT`
- AC-8: `TsaGenerationPerfIT` (mới), `BE-IT TsaGenerationPerfIT,PaperGenerationPerfIT,ExamCheckPerfIT` trên cloud runner
- Hồi quy: `BE-IT ExamFilterShortageIT,MapidExclusionIT,ExamAudioChildTypeShortageIT,ExamCheckUnitReuseIT,PaperGenerationIT` và `BE-UT SolverInputBuilderTest,MapidRuleSolverInputTest,ExamCheckUnitFingerprintTests,MapidCapSolverTest`
- Rủi ro: đỏ trước ở AC-1, AC-2, AC-5; tham số SQL luôn ràng buộc (không ghép chuỗi); danh sách rỗng và 200 ứng viên
- Dữ liệu: `TsaSourceFixture` chèn bộ nguồn có hậu tố theo lớp kiểm thử
- Không kiểm: giao diện

**Thiết kế:** R-4, R-5, R-7; `MapidSourceSameNodeIT` làm mẫu.

## T8 · Chín mẫu TSA, tạo bài và giải mã MAPID

**Đặc tả:** R-2, R-6 (mã trong mẫu), phụ lục A, B; AC-5, AC-6, AC-7, AC-8, AC-9, AC-16, AC-21, AC-31, AC-85, AC-86, AC-93 (phần tạo bài); D-13a, D-18; P-4.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `TemplateMapidResolver.resolve(doc, kindSubjects) → doc`: mỗi `unresolved[].code` tìm thấy và đang dùng chuyển sang `nodeIds`, còn lại giữ nguyên; chỉ trong cây của môn.

**Sản phẩm:**

- `tsa.templates.mjs` (số liệu phụ lục A, B, 10 vị trí Đọc hiểu, hình dạng `{3, 4}`, `{4}`), `build.mjs` (danh sách `migrated` gồm tệp mới), migration mẫu, `expected-totals.json` 9 mục.
- Giải mã ở tạo bài, nạp lại cấu trúc, phản hồi `GET` mẫu; bảng `docs` sinh từ mẫu để đối chiếu phụ lục (kiểm thử).

**Phạm vi sửa:** `backend/src/test/resources/templates/{tsa.templates.mjs,build.mjs,expected-totals.json}`, `db/migration/exam/`, `exam/application/{TemplateMapidResolver,ExamTemplateService,ExamService}.java` (tạo bài, nạp lại), kiểm thử.

**Ngoài phạm vi:** sửa danh mục MAPID; mẫu `TSA_REVIEW`; chọn lại nút ở form (T13, T15).

**Nghiệm thu:**

- AC-1: 9 mẫu khớp bảng R-2 và từng ô phụ lục A, B (đối chiếu bằng kiểm thử đọc lại chính tệp đặc tả); Khoa học một `durationMinutes` 60; tổng 100 câu, 150 phút, 100 điểm (TSA AC 5, 6, 9, 16, 21). (đỏ trước)
- AC-2: bài tạo từ mẫu lưu UUID của CSDL đang chạy; hai CSDL có UUID khác nhau cho hai kết quả khác nhau (TSA AC 86). (đỏ trước)
- AC-3: thiếu nút, nút ngừng dùng, mã thuộc môn khác: giữ ở `unresolved`, quy tắc và nút khác còn nguyên, tạo bài không lỗi (TSA AC 31, 85, 93); bài đã tạo không đổi khi danh mục có thêm nút.
- AC-4: sửa một bài rồi tạo bài FULL mới vẫn ra mặc định (TSA AC 7); không có `TSA_REVIEW`; API tạo bài không mẫu như hôm nay (TSA AC 8).
- AC-5: `GET` mẫu trả dòng đã giải mã; nạp lại cấu trúc từ mẫu cho cùng kết quả như tạo mới.
- AC-6: mẫu và migration mẫu của 9 kỳ không đổi một byte; chạy `build.mjs` hai lần cho cùng tệp. (xanh trước)
- AC-7: trên dữ liệu MAPID như demo (6.515 nút), mọi mã của mẫu giải được, không mã nào ở `unresolved`.

**Ảnh hưởng ngoài task:**

- Danh sách mẫu ở bước 1 (`ExamTemplateService.listExamTemplates`) → `ExamTemplateIT`, `ExamTemplateOrderIT` [owner: T8]
- Nạp lại cấu trúc, đổi mẫu (`ExamTemplateReloadIT`) → xanh [owner: T8]
- Kiểm thử quét mọi mẫu (`ExamCheckRealTemplatesIT`, `SectionRowDifficultyTemplatesIT`, `ExamTemplateIntegrityIT`, `ExamTemplateTotalsIT`) → thêm TSA, mẫu cũ xanh [owner: T8]
- Fixture mẫu của web (`exam-templates-dot3.json`) → không đổi; T9 thêm fixture TSA riêng [owner: T9]

**Kiểm thử:**

- AC-1: `TsaTemplatesIT` (mới), `ExamTemplateTotalsIT`, `BE-IT TsaTemplatesIT,ExamTemplateTotalsIT`
- AC-2: `TsaTemplateMapidIT` (mới, hai CSDL), `BE-IT TsaTemplateMapidIT`
- AC-3: `TsaTemplateMapidIT` ca thiếu, ngừng dùng, khác môn, thêm sau, `BE-IT TsaTemplateMapidIT`
- AC-4: `TsaTemplatesIT` ca độc lập và `ExamCreateIT` ca không mẫu, `BE-IT TsaTemplatesIT,ExamCreateIT`
- AC-5: `TsaTemplateMapidIT` ca `GET` và nạp lại, `BE-IT TsaTemplateMapidIT,ExamTemplateReloadIT`
- AC-6: `BE-IT ExamTemplateExtendedContractIT` và `node backend/src/test/resources/templates/build.mjs <tệp tạm>` hai lần, so hash
- AC-7: `TsaTemplateMapidIT` ca nạp bảng nút rút từ `db6.json` (chỉ mã, tên, cha; không dữ liệu khác), `BE-IT TsaTemplateMapidIT`
- Hồi quy: `BE-IT ExamTemplateIT,ExamTemplateOrderIT,ExamTemplateIntegrityIT,ExamCheckRealTemplatesIT,SectionRowDifficultyTemplatesIT`
- Rủi ro: đỏ trước ở AC-1, AC-2; hai yêu cầu tạo bài cùng lúc với một lần ngừng dùng nút; migration trên CSDL có bài 9 kỳ
- Dữ liệu: nút MAPID chèn theo schema của từng IT
- Không kiểm: tính đúng chuyên môn của bảng ứng viên (chờ chuyên môn, D-18)

**Thiết kế:** phụ lục A, B; `hqb.templates.mjs`.

## T9 · Nền web quản trị: kỳ TSA, bước 1, đăng ký form, thao tác dòng

**Đặc tả:** R-1, R-8, R-9; AC-1, AC-8, AC-41, AC-42 (bước 1), AC-43, AC-44, AC-45, AC-46, AC-47, AC-48, AC-90, AC-94 (form); D-7, D-10, D-14.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `row-counts.ts`: bản TypeScript của `BlockCounts.resolve`, cùng `percent.json`; `SubjectFormEntry.rowsEditable` thêm `FULL` (thêm, nhân bản, xóa, đổi thứ tự).

**Sản phẩm:**

- Kiểu và ánh xạ API cho mọi trường B1; `EXAM_KINDS`, bộ lọc, nhãn; bước 1 cho ba phạm vi, thời lượng `SUBJECT` bắt buộc khi công bố, hộp xác nhận đổi phạm vi; báo chưa có mẫu ở Bài ôn.
- Năm cặp TSA ở bảng đăng ký, điểm cắm B3, `rowsEditable: FULL`; đầu môn "Đã phân bổ n/m", mục tiêu nhập riêng, khóa mục tiêu theo `structureRules`; danh sách dạng chỉ gồm dạng kỳ cho phép; nhãn "Kéo thả", ghi chú "Đúng trọn câu".
- Mọi nơi đọc B5 (phần web) qua `row-counts.ts`.

**Phạm vi sửa:** các tệp của T9 ở B2 và B5 (web); `apps/web-admin/src/features/exams/{create-exam-*,exam-overview.ts}`, `components/{exam-list-view,exam-general-form,create-exam-scope-fields,scoring-examples}.tsx`, `subject-forms/**` (trừ ruột `tsa/{math,reading,science}`), `messages/{vi,en}.json`, kiểm thử.

**Ngoài phạm vi:** ruột form của từng môn (T13, T14, T15), bước 4 và xem trước (T17).

**Nghiệm thu:**

- AC-1: bước 1 có TSA với ba phạm vi; Bài ôn báo chưa có mẫu; đổi phạm vi liệt kê đúng phần, môn bị bỏ, Hủy thì không đổi (TSA AC 1, 8, 43); bài `SUBJECT` nhập thời lượng và thang (TSA AC 41, 42).
- AC-2: năm cặp TSA mở form DS; nhân bản đứng ngay sau, tên "(bản sao)", không sao quy tắc "chỉ xuất hiện ở nhóm này"; không xóa được dòng cuối (TSA AC 46, 48). (đỏ trước)
- AC-3: mục tiêu không tự đổi khi thêm, xóa, nhân bản dòng; 47/40 lưu nháp được và tải lại vẫn vậy (TSA AC 46).
- AC-4: Kiểm tra cấu trúc phản ánh thay đổi chưa lưu ở hai môn, không `PUT`; Tiếp tục đúng một `PUT` (TSA AC 44); lỗi 500 giữ bản đang soạn và thử lại được (TSA AC 45); 412 không ghi đè, thử lại sau mất phản hồi vẫn 412 (TSA AC 90).
- AC-5: mở và lưu không sửa cấu trúc có đủ trường B1 cho thân `PUT` giống bản nạp (TSA AC 47). (đỏ trước)
- AC-6: mọi ca `percent.json` đúng ở TypeScript; 75 cặp cũ và thân `PUT` của mẫu cũ không đổi. (xanh trước cho vế sau)
- AC-7: danh sách dạng ở mọi ô chọn của TSA không có Nhiều đáp án, Điền khuyết, Tự luận (TSA AC 94); kỳ khác đủ như cũ.

**Ảnh hưởng ngoài task:**

- 75 cặp form cũ (`subject-forms/**`) → `subject-form-registry.test.ts`, `subject-form-payload.test.tsx`, `subject-form-fit.test.ts`, `subject-row-form.test.tsx` [owner: T9]
- Ngân sách MAPID và độ khó (`mapid-rule-budget.ts`, `difficulty-budget.ts`) → `mapid-rule-budget.test.ts`, `difficulty-budget.test.ts` [owner: T9]
- Ngữ văn thêm, xóa dòng và thang (`literature-rows.ts`) → `literature-rows.test.ts`, `literature-rows-form.test.tsx` [owner: T9]
- Bước 1 của 9 kỳ → `create-step1.test.tsx`, `create-hsca-vsat.test.tsx`, `E2E exam-create-step1.spec.ts` [owner: T9]
- Ngân hàng câu hỏi, đơn hàng dùng `EXAM_KINDS` → tìm nơi nhập `EXAM_KINDS`, `WEB-ALL` [owner: T9]

**Kiểm thử:**

- AC-1: `create-tsa.test.tsx` (mới), `WA create-tsa`
- AC-2: `tsa-rows.test.tsx` (mới), `WA tsa-rows`
- AC-3: `tsa-rows.test.tsx` ca mục tiêu, `WA tsa-rows`
- AC-4: `tsa-save-flow.test.tsx` (mới, đếm yêu cầu mạng), `E2E tsa-structure.spec.ts` ca 500, 412, mất phản hồi
- AC-5: `tsa-payload.test.tsx` (mới, so sâu thân `PUT`), `WA tsa-payload`
- AC-6: `row-counts.test.ts` (mới, đọc JSON), `row-counts-readers.test.ts`, `WA row-counts`
- AC-7: `tsa-types.test.tsx` (mới), `WA tsa-types`
- Hồi quy: `WA subject-form`, `WA subject-row`, `WA mapid-rule-budget`, `WA difficulty-budget`, `WA literature-rows`, `WA create-`, `E2E exam-create-step1.spec.ts`, `E2E exam-subject-row-form.spec.ts`
- Rủi ro: đỏ trước ở AC-2, AC-5; bấm Tiếp tục hai lần liền gửi một `PUT`; hai tab
- Dữ liệu: `fake-exams-server` và fixture TSA mới `fixtures/exam-templates-tsa.json`
- Không kiểm: nội dung riêng của từng môn

**Thiết kế:** `DESIGN.md` 5.14; FTM R-1, R-2, R-7, R-15.

## T10 · Kéo thả ở web học viên và web quản trị

**Đặc tả:** R-14; AC-67 (API), AC-72, AC-73, AC-75, AC-96.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Không đổi mapper: `pairs` gửi lên không có khóa của mục trống; chỉ đổi `matchUi`.

**Sản phẩm:**

- `attempt-player.tsx`, `trial-paper-view.tsx` dùng `drag`; `question-player.tsx` bỏ `MatchingInputs`, dùng thành phần chung; mỗi đường một hằng số để quay lui về `select`.

**Phạm vi sửa:** `apps/web-student/src/features/attempt-player/**`; `apps/web-admin/src/features/questions/preview/**`, `apps/web-admin/src/features/exams/trial/**`; kiểm thử; `e2e/tests/{attempt-visual,attempt-flow,exam-trial,matching-attempt}.spec.ts`.

**Ngoài phạm vi:** `exam-preview-paper.tsx` (giữ bảng xem lại), mapper, máy chủ, app.

**Nghiệm thu:**

- AC-1: cùng chuỗi ghép, thân gửi API của giao diện mới bằng giao diện ô chọn cũ, kể cả sau khi bỏ ghép; lượt dở bằng giao diện cũ tải lại hiện đúng cặp (TSA AC 67, 73). (đỏ trước)
- AC-2: ba đường web quản trị đúng TSA AC 75: xem trước câu chấm thử như cũ; làm thử kéo thả, kể cả câu con, và khóa; xem đề tĩnh không có ô thả.
- AC-3: hết giờ hoặc bị tiếp quản khi đang cầm thẻ: không có yêu cầu lưu nào sau thời điểm khóa (TSA AC 72, 96). (đỏ trước)
- AC-4: mất mạng giữa hai lần đặt: hàng đợi lưu giữ giá trị cuối, nối lại gửi đúng giá trị.

**Ảnh hưởng ngoài task:**

- Câu Ghép đôi ở mọi kỳ (V-SAT, SP2E) → `E2E attempt-hsca-vsat.spec.ts` [owner: T10]
- Hàng đợi lưu và tiếp quản (`save-queue.ts`, `edit-session.ts`) → `WS save-queue`, `WS edit-session` không sửa [owner: T10]
- Kiểm tra câu trả lời ở máy chủ → `BE-UT AnswerValueValidatorTest` không sửa [owner: T10]
- Xem trước câu ở ngân hàng của mọi loại câu (`question-player.tsx`) → `WA src/features/questions` [owner: T10]

**Kiểm thử:**

- AC-1: `matching-api-parity.test.tsx` (mới, chạy cùng chuỗi ở `select` và `drag`), `matching-attempt.spec.ts` (Playwright, tải lại); `WS matching-api-parity`, `E2E matching-attempt.spec.ts`
- AC-2: `question-player-matching.test.tsx` (mới), `trial-paper.test.tsx`, `exam-preview-paper.test.tsx`; `WA question-player`, `WA trial-paper`, `WA exam-preview-paper`
- AC-3: `matching-attempt.spec.ts` ca hết giờ và tiếp quản (đếm yêu cầu), `E2E matching-attempt.spec.ts`
- AC-4: `matching-attempt.spec.ts` ca mất mạng, `E2E attempt-resilience.spec.ts`
- Hồi quy: `WS save-queue`, `WS edit-session`, `E2E attempt-hsca-vsat.spec.ts`, `E2E attempt-flow.spec.ts`, `E2E exam-trial.spec.ts`, `BE-UT AnswerValueValidatorTest`
- Rủi ro: đỏ trước ở AC-1, AC-3; hai thẻ trình duyệt cùng lượt
- Dữ liệu: bài V-SAT có sẵn của dữ liệu dev
- Không kiểm: app

**Thiết kế:** R-14 "Bề mặt".

## T11 · Kiểm tra toàn bài, chẩn đoán thiếu nguồn, tuân thủ xem trước

**Đặc tả:** R-3 đến R-6, R-10; AC-11, AC-17, AC-22, AC-23, AC-24, AC-27, AC-31, AC-51, AC-52, AC-78, AC-84, AC-85, AC-93, AC-106 (b, c).

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `ExamCheckIssue.target { partId, sectionId, blockId?, rowId?, position? }`; loại mới `ROW_SHORTAGE`, `SHARED_SOURCE_SHORTAGE`, `TOPIC_CELL_SHORTAGE`, `ANSWER_AT_LEAST_SHORTAGE`, `SET_TOTAL_SHORTAGE`, `SET_REJECTED_AT_POSITION`, `MAPID_PENDING`.

**Sản phẩm:**

- Lỗi và thông điệp vi, en của TSA ở kiểm toàn bài; lỗi nguồn chung của nhóm dòng (AC-78); mã chưa giải thành lỗi chặn tại dòng hoặc dòng chuyên đề.
- `PreviewCompliance`: số thực tế từng dòng chuyên đề (Bắt buộc theo phép gán, Chỉ đối chiếu đếm độc lập), nhãn kỹ năng của câu con.

**Phạm vi sửa:** `exam/application/{ExamCheckRules,ExamCheckPathPresenter,ExamCheckUnitEngine,ExamCheckUnitSummary,ExamCheckSolverIssues,ExamCheckIssues,DefaultExamChecker,PreviewCompliance}.java`, `exam/api/ExamCheckApiModels.java`, `messages*.properties`, `packages/api-client/**`, kiểm thử.

**Ngoài phạm vi:** giao diện bước 4 (T17), luật lưu (T6), bộ giải (T4).

**Nghiệm thu:**

- AC-1: thông điệp đúng từng chữ ở vi của TSA AC 11, 17 (cả hai vế), 22, 23, 27; bản en đủ và không lẫn tiếng Việt. (đỏ trước)
- AC-2: TSA AC 78: hai vị trí cùng nguồn 1 câu báo chung, không báo riêng; thêm câu thứ hai thì hết.
- AC-3: TSA AC 24, 84, 106 (b), (c): đạt và thiếu đúng ca, đúng số cần và số có; kết quả không đổi khi hoán vị dòng.
- AC-4: TSA AC 31, 85, 93: lỗi chặn đúng dòng, số lỗi đúng một; chuyển Chỉ đối chiếu thì hết.
- AC-5: TSA AC 51: 3 lỗi đúng 3 mục, mỗi mục có đích; TSA AC 52: nguồn đổi sau khi kiểm thì công bố bị từ chối.
- AC-6: hết hạn bộ giải là `UNCONFIRMED`, không phải thiếu nguồn; kiểm bài TSA FULL < 15 giây (mục 9).
- AC-7: kết quả kiểm của 9 kỳ không đổi nội dung và thứ tự lỗi. (xanh trước)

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
- AC-5: `TsaCheckMessagesIT` ca ba lỗi và `TsaPublishStaleSourceIT` (mới), `BE-IT TsaPublishStaleSourceIT`
- AC-6: `TsaCheckPerfIT` (mới) và `ExamCheckDiagnosticTests` ca hết hạn, `BE-IT TsaCheckPerfIT,ExamCheckPerfIT`
- AC-7: `CheckResultStabilityIT` (mới: ảnh chụp kết quả kiểm của mọi mẫu trên SHA gốc), `BE-IT CheckResultStabilityIT,ExamCheckRealTemplatesIT`
- Hồi quy: `BE-IT ExamCheckResultStoreIT,ExamCheckPersistenceIT,ExamPublishAllPathsIT,SubjectMatrixCheckIT,ExamFilterShortageIT` và `BE-UT PreviewComplianceTest,PreviewComplianceMapidTest,ExamCheckUnitSummaryTests,MapidShortageNamingTest`
- Rủi ro: đỏ trước ở AC-1, AC-2, AC-3, AC-4; hai lần kiểm song song cùng bài; kiểm khi nguồn đổi giữa chừng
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
- AC-5: hợp đồng mobile: so trước và sau, không trường bị bỏ, không đổi kiểu, không trường bắt buộc mới, không enum loại câu mới (TSA AC 60).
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
- AC-5: `MobileContractCompatTest` (mới: so JSON ở SHA gốc và đầu nhánh), `BE-UT MobileContractCompatTest`, `BE-IT MobileOpenApiExportIT`
- AC-6: `preparing-screen.test.tsx`, `E2E tsa-start-failure.spec.ts`; `WS preparing-screen`
- Hồi quy: `BE-IT AttemptStartIT,AttemptStaleWorkerIT,PartGenerationRetryWorkerIT,AdminAttemptOpsIT` và `BE-UT AttemptOpenApiContractTest`
- Rủi ro: đỏ trước ở AC-1, AC-2; hai yêu cầu bắt đầu cùng lúc; worker chết giữa chừng không để lại nhãn của lần trước
- Dữ liệu: `TsaSourceFixture`, đồng hồ giả
- Không kiểm: app hiện nhãn (app chưa đọc trường này vẫn chạy)

**Thiết kế:** R-11.

## T13 · Form Toán: hai cách thiết lập và nhập theo tỷ lệ

**Đặc tả:** R-3, R-6; AC-9, AC-12, AC-13, AC-14, AC-29, AC-30, AC-31, AC-47, AC-77, AC-79, AC-85, AC-97, AC-98, AC-99, AC-100, AC-101, AC-102, AC-107, AC-108; D-13, D-26, D-28.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `layoutMode` quyết định giao diện; vùng soạn ma trận là bản nháp riêng `MatrixUnitDraft` chỉ đổi bản đang soạn khi Áp dụng đạt hai phép kiểm R-16.

**Sản phẩm:**

- Bảng 40 dòng vị trí, tổng dẫn xuất chỉ đọc, sửa dòng, nhãn Tổng hợp, "Chờ mapping (k/n mã)" và chọn lại nút; chuyển cách hai chiều với hộp xác nhận; công tắc tỷ lệ của dòng, ma trận môn, ma trận dòng; trạng thái "—", "Thiếu", "Vượt".
- Vùng soạn đơn vị ma trận dùng chung cho mọi môn TSA.

**Phạm vi sửa:** `apps/web-admin/src/features/exams/subject-forms/tsa/math/**`, `components/block-matrix-editor.tsx`, `subject-forms/{percent.ts,count-percent-input.tsx}`, `messages/{vi,en}.json` nhánh `exams.tsa.math`, kiểm thử, `e2e/tests/tsa-math-form.spec.ts`.

**Ngoài phạm vi:** chùm (T14), bảng chuyên đề và chỉ tiêu dạng (T15), luật máy chủ (T6).

**Nghiệm thu:**

- AC-1: TSA AC 9, 12, 14, 29: 40 dòng đúng phụ lục A, tổng 20/11/7/2 · 6/15/19/0 · 4/17/14/5; sửa dòng 3 cho 4/18/13/5 ngay; cây chọn chỉ có nút Toán; chuyển cách và Hủy đúng.
- AC-2: TSA AC 77: hộp xác nhận liệt kê quy tắc bị bỏ, dạng 0 câu không tạo dòng, quy tắc môn còn, không quy tắc trỏ dòng cũ. (đỏ trước)
- AC-3: TSA AC 97, 98, 99, 100, 101, 108 ở web: số quy đổi hiện trước khi Áp dụng; lỗi chặn mọi lần lưu; không tự bù, không tự xóa; 75 cặp cũ dùng tỷ lệ nguyên không đổi.
- AC-4: TSA AC 102, 107: đổi đơn vị chỉ trong vùng soạn; Hủy giữ số cũ; mọi ca `r16-unit.json` cho cùng kết luận với máy chủ. (đỏ trước)
- AC-5: TSA AC 13, 79, 30: lệch phân bố báo tại ô; R-16 báo tại ô ở mức Bắt buộc và Chỉ đối chiếu; ngân sách MAPID chặn khi gõ và theo số quy đổi.
- AC-6: TSA AC 31, 85: dòng hiện "Chờ mapping", chọn lại hoặc xóa mã thì hết, quy tắc khác nguyên.
- AC-7: `TSA_FULL`, `TSA_PART_MATH`, `TSA_SUBJECT_TOAN` mở và lưu không sửa cho thân `PUT` giống bản nạp (TSA AC 47); bảng 40 dòng dùng được bằng bàn phím, ô có nhãn; 390 px không cuộn ngang cả trang.

**Ảnh hưởng ngoài task:**

- `block-matrix-editor.tsx` và `count-percent-input.tsx` dùng ở 9 kỳ → `block-matrix-editor.test.tsx`, `subject-row-count-percent.test.tsx`, `subject-form-percent.test.ts`, `matrix-form-model.test.ts` không sửa [owner: T13]
- Hộp quy tắc MAPID (`mapid-rule-dialog.tsx`) → `mapid-rule-dialog-1707.test.tsx`, `mapid-rule-budget-ui.test.tsx` [owner: T13]
- Cảnh báo rời trang khi còn nhập dở (`raw-input-store.ts`) → `subject-form-unsaved.test.tsx` thêm ca vùng soạn đơn vị [owner: T13]

**Kiểm thử:**

- AC-1: `tsa-math-positions.test.tsx` (mới), `WA tsa-math-positions`
- AC-2: `tsa-math-switch.test.tsx` (mới), `WA tsa-math-switch`
- AC-3: `tsa-math-percent.test.tsx` (mới, dùng `percent.json`), `E2E tsa-math-form.spec.ts` (lưu, tải lại, `PUT` thật)
- AC-4: `tsa-matrix-unit.test.tsx` (mới, đọc `r16-unit.json`), `E2E tsa-math-form.spec.ts`
- AC-5: `tsa-math-budget.test.tsx` (mới), `WA tsa-math-budget`
- AC-6: `tsa-pending-mapid.test.tsx` (mới), `WA tsa-pending-mapid`
- AC-7: `tsa-payload.test.tsx` ca Toán; `E2E tsa-math-form.spec.ts` bàn phím và 390 px
- Hồi quy: `WA block-matrix-editor`, `WA subject-row-count-percent`, `WA subject-form-percent`, `WA matrix-form-model`, `WA mapid-rule`, `WA subject-form-unsaved`, `E2E exam-subject-matrix-form.spec.ts`
- Rủi ro: đỏ trước ở AC-2, AC-4; dấu phẩy và dấu chấm thập phân ở cả hai ngôn ngữ; bấm Áp dụng khi mục tiêu vừa đổi ở đầu môn
- Dữ liệu: fixture TSA của T9; E2E dùng máy chủ thật của lane
- Không kiểm: nguồn câu

**Thiết kế:** R-3; `DESIGN.md` 5.14.

## T14 · Form Đọc hiểu: điều kiện vị trí, chùm trong khoảng

**Đặc tả:** R-4, R-5 (khai khoảng); AC-16, AC-20, AC-25, AC-47, AC-81, AC-104, AC-109.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `SetForm = FIXED | FLEXIBLE | RANGED` ở trình soạn; đổi dạng không bao giờ tự xóa `childConditions`.

**Sản phẩm:**

- Bảng 10 vị trí (kỹ năng, dạng, độ khó, MAPID) và dòng chú thích; tổng chỉ đọc; ô khoảng số chùm, cỡ chùm, tổng; nút "Bỏ mọi điều kiện vị trí"; phần soạn chùm dùng lại ở T15; "Chờ mapping" cho nguồn của dòng.

**Phạm vi sửa:** `apps/web-admin/src/features/exams/subject-forms/tsa/reading/**`, `subject-forms/tsa/set-fields/**`, `messages` nhánh `exams.tsa.reading`, kiểm thử, `e2e/tests/tsa-reading-form.spec.ts`.

**Ngoài phạm vi:** giới hạn Khoa học (T15), `block-set-conditions.tsx` của kỳ cũ (chỉ đọc).

**Nghiệm thu:**

- AC-1: TSA AC 16: một dòng 2 × 10, bảng 10 vị trí, tổng 14/4/2 và 4/8/8, sửa vị trí thì tổng đổi.
- AC-2: TSA AC 81, 104, 109 ở web: lỗi đúng ô và đúng vị trí, chặn lưu, không tự xóa; mọi ca Đọc hiểu của `save-rules.json` cho cùng kết luận với máy chủ.
- AC-3: TSA AC 25: lỗi số học tại ô, không gửi `PUT`; TSA AC 20: 2 bài, cỡ 5–7, tổng 12 lưu được.
- AC-4: mẫu Đọc hiểu mở, lưu không sửa cho thân `PUT` giống bản nạp (TSA AC 47); bài V-ACT có điều kiện chỉ MAPID không đổi.
- AC-5: bàn phím, nhãn trình đọc màn hình, 390 px, vi và en.

**Ảnh hưởng ngoài task:**

- Trình soạn chùm của kỳ cũ (`block-set-conditions.tsx`) → `block-flexible-set.test.tsx`, `question-set-quota.test.tsx`, `section-every-child.test.tsx` không sửa [owner: T14]
- T15 nhập phần soạn chùm (`tsa/set-fields`) → `WA tsa-science` [owner: T15]

**Kiểm thử:**

- AC-1: `tsa-reading-positions.test.tsx` (mới), `WA tsa-reading-positions`
- AC-2: `tsa-reading-rules.test.tsx` (mới, đọc JSON), `WA tsa-reading-rules`
- AC-3: `tsa-set-range.test.tsx` (mới), `E2E tsa-reading-form.spec.ts`
- AC-4: `tsa-payload.test.tsx` ca Đọc hiểu và ca V-ACT, `WA tsa-payload`
- AC-5: `E2E tsa-reading-form.spec.ts` bàn phím và 390 px
- Hồi quy: `WA block-flexible-set`, `WA question-set-quota`, `WA section-every-child`
- Rủi ro: đổi cỡ 10 → 7 → 10 không mất điều kiện chưa xóa; nhập 0, số âm, 21
- Dữ liệu: fixture TSA của T9
- Không kiểm: nguồn câu

**Thiết kế:** R-4.

## T15 · Form Khoa học: giới hạn chùm, chỉ tiêu "ít nhất", bảng chuyên đề

**Đặc tả:** R-5, R-6; AC-21, AC-27, AC-47, AC-83, AC-84, AC-91, AC-92, AC-93, AC-103, AC-106 (a, d); D-16, D-19, D-19a, D-20, D-27.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- `science-limits.ts` đọc `structureRules.sections`; phép "tồn tại kᵢ" thuần, cùng `save-rules.json`.

**Sản phẩm:**

- Danh sách chỉ tiêu dạng (dạng, tập định dạng, Đúng / Ít nhất, số hoặc %), bảng chuyên đề × độ khó (Bắt buộc / Chỉ đối chiếu từng dòng, sửa ô, chọn lại MAPID, "Chờ mapping"), ô mục tiêu khóa ở FULL và PART, lỗi giới hạn tại ô, lỗi xung đột bảng với nguồn.

**Phạm vi sửa:** `apps/web-admin/src/features/exams/subject-forms/tsa/science/**`, `messages` nhánh `exams.tsa.science`, kiểm thử, `e2e/tests/tsa-science-form.spec.ts`.

**Ngoài phạm vi:** `topic-quota-table.tsx` của kỳ cũ (chỉ đọc), `SubjectFormLimits`.

**Nghiệm thu:**

- AC-1: TSA AC 21: ba môn đúng mẫu, một dòng chùm, bảng chuyên đề đúng phụ lục B ở mức Bắt buộc.
- AC-2: TSA AC 91, 92, 83, 103 ở web, cùng kết luận với máy chủ trên `save-rules.json`; ô mục tiêu khóa ở FULL, PART; `SUBJECT` sửa được. (đỏ trước)
- AC-3: TSA AC 27, 84, 93 phần form: chuyển dòng sang Chỉ đối chiếu không bao giờ chặn lưu; 13 dòng Bắt buộc cùng `mapidMode` lưu được; dòng "Chờ mapping" giữ số và chọn lại được.
- AC-4: TSA AC 106 (a), (d): xung đột hiện ở bước 2 tại dòng, không dùng ngân hàng.
- AC-5: ba mẫu `SUBJECT` Khoa học, `TSA_PART_SCIENCE`, `TSA_FULL` mở và lưu không sửa cho thân `PUT` giống bản nạp (TSA AC 47); bàn phím, nhãn, 390 px, vi và en.

**Ảnh hưởng ngoài task:**

- Giới hạn HSA, QDA (`limits.ts`) → `subject-matrix-limits.test.ts`, `hsa-enforcement.test.tsx` không sửa [owner: T15]
- Bảng chỉ tiêu dạng của V-ACT (`subject-quota-tables`) → `subject-quota-tables.test.tsx`, thân `PUT` V-ACT không đổi [owner: T15]
- Vùng soạn đơn vị ma trận của T13 → `WA tsa-matrix-unit` [owner: T13]

**Kiểm thử:**

- AC-1: `tsa-science-form.test.tsx` (mới), `WA tsa-science-form`
- AC-2: `tsa-science-rules.test.tsx` (mới, đọc JSON), `E2E tsa-science-form.spec.ts`
- AC-3: `tsa-topic-matrix.test.tsx` (mới), `E2E tsa-science-form.spec.ts` (lưu, tải lại)
- AC-4: `tsa-topic-source.test.tsx` (mới), `WA tsa-topic-source`
- AC-5: `tsa-payload.test.tsx` ca Khoa học; `E2E tsa-science-form.spec.ts` bàn phím và 390 px
- Hồi quy: `WA subject-matrix-limits`, `WA hsa-enforcement`, `WA subject-quota-tables`, `WA topic-quota`
- Rủi ro: đỏ trước ở AC-2; nhập 0,1 % và 0 %; 20 và 21 dòng chuyên đề
- Dữ liệu: fixture TSA của T9
- Không kiểm: nguồn câu

**Thiết kế:** R-5, R-6.

## T16 · Web học viên: ghi chú, nhãn, danh sách dự phòng

**Đặc tả:** R-1, R-7, R-11, R-13, R-14 (tên dạng); AC-3, AC-53, AC-63, AC-74.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Chỉ đọc `scoringPresentation`; không rẽ nhánh theo mã kỳ ở trình làm bài.

**Sản phẩm:**

- `DEFAULT_EXAM_KINDS` có TSA; màn chuẩn bị ba phần, hai ghi chú; nhãn "Kéo thả" và ghi chú trọn câu ở làm bài, xem lại, làm thử; xem lại không hiện điểm lẻ của câu chấm trọn; điểm môn Khoa học ở kết quả.

**Phạm vi sửa:** `apps/web-student/src/features/{storefront,attempt-prepare,attempt-player,attempt-result,attempt-review}/**` (trừ phần của T12 trong `attempt-prepare/preparing-screen*`), `packages/ui/src/question/{true-false,matching*,question-frame,review-table}.tsx`, `apps/web-admin/src/features/exams/trial/**` (nhãn), messages, kiểm thử.

**Ngoài phạm vi:** máy chủ, thao tác kéo thả.

**Nghiệm thu:**

- AC-1: bộ lọc trang chủ có TSA theo ngôn ngữ và ở danh sách dự phòng (TSA AC 3).
- AC-2: màn chuẩn bị bài FULL, PART, SUBJECT đúng số của chính bài và hai ghi chú, vi và en (TSA AC 53).
- AC-3: câu Ghép đôi của TSA mang nhãn "Kéo thả", của V-SAT mang "Ghép đôi" (TSA AC 74); câu Đúng/Sai và Kéo thả của TSA có ghi chú, kỳ khác không có.
- AC-4: kết quả hiện ba điểm môn Khoa học; xem lại không có điểm theo mệnh đề, theo cặp.
- AC-5: không chuỗi lẫn ngôn ngữ ở chuẩn bị, làm bài, kết quả, xem lại, sáng và tối (TSA AC 63); phản hồi thiếu `scoringPresentation` thì hiện như hôm nay.

**Ảnh hưởng ngoài task:**

- Kết quả và xem lại của 9 kỳ → `WS result-view`, `WS review-view`, `UI review` không sửa assert cũ [owner: T16]
- Làm thử ở web quản trị → `WA trial-paper` [owner: T16]
- Trang chủ → `WS catalog-section`, `E2E storefront.spec.ts` [owner: T16]

**Kiểm thử:**

- AC-1: `catalog-section.test.tsx` ca TSA, `WS catalog-section`
- AC-2: `prepare-tsa.test.tsx` (mới), `WS prepare-tsa`
- AC-3: `matching-label.test.tsx`, `true-false.test.tsx` ca ghi chú, `UI matching-label`
- AC-4: `result-tsa.test.tsx`, `review-tsa.test.tsx` (mới), `WS result-tsa`
- AC-5: `attempt-tsa-visual.spec.ts` (mới, ma trận ngôn ngữ và giao diện), `E2E attempt-tsa-visual.spec.ts`
- Hồi quy: `WS result-view`, `WS review-view`, `WA trial-paper`, `E2E storefront.spec.ts`, `E2E attempt-hsca-vsat-visual.spec.ts`
- Rủi ro: nhãn dài ở 320 px, cỡ chữ 200 %
- Dữ liệu: phản hồi giả có và không có trường mới
- Không kiểm: app

**Thiết kế:** R-7, R-11; `DESIGN.md`.

## T17 · Bước 4, xem trước và thông tin bán ở web quản trị

**Đặc tả:** R-10, R-5 (số thực tế), R-4 (nhãn kỹ năng); AC-27, AC-49, AC-50, AC-51.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Ánh xạ `target` của T11 sang đích điều hướng của `navigation.ts` (T9), gồm dòng chuyên đề và vị trí câu con.

**Sản phẩm:**

- Bước 4 hiện và điều hướng lỗi mới; xem trước có dải câu, đồng hồ từng phần, nhãn kỹ năng, bảng chuyên đề mục tiêu / thực tế, "Sinh đề khác"; hai trạng thái "Cấu trúc hợp lệ" và "Thông tin bán còn n lỗi".

**Phạm vi sửa:** `apps/web-admin/src/features/exams/components/{exam-review-*,exam-preview-*}.tsx`, `review-api.ts`, `review-types.ts`, `messages` nhánh `exams.tsa.check`, kiểm thử, `e2e/tests/tsa-preview.spec.ts`.

**Ngoài phạm vi:** máy chủ, trình làm thử.

**Nghiệm thu:**

- AC-1: 2 lỗi Toán và 1 lỗi Hóa: "3 lỗi", ba dòng, mỗi dòng mở đúng môn và dòng (TSA AC 51); lỗi dòng chuyên đề mở đúng dòng.
- AC-2: chuyển qua lại ba phần giữ nguyên câu; "Sinh đề khác" đúng một lần gọi với hạt mới; hai hạt đã biết cho hai đề khác nhau (TSA AC 50).
- AC-3: bài đủ nguồn, thiếu giá: xem trước mở, nhãn "Đề xem trước", Công bố khóa và dẫn tới lỗi giá; lượt và lịch sử học viên không đổi (TSA AC 49).
- AC-4: dòng Chỉ đối chiếu "Động lượng" hiện 0/1 (TSA AC 27); nhãn kỹ năng cạnh từng câu con Đọc hiểu.

**Ảnh hưởng ngoài task:**

- Bước 4 và xem trước của 9 kỳ → `WA review-`, `WA preview-`, `WA exam-preview-paper`, `E2E exam-preview-nine-kinds.spec.ts` [owner: T17]
- Trang lỗi thông tin bán (`listing-check-group`) → `WA listing-check` [owner: T17]

**Kiểm thử:**

- AC-1: `review-tsa.test.tsx` (mới), `WA review-tsa`
- AC-2: `tsa-preview.spec.ts` (mới, đếm yêu cầu, tiêm hạt), `E2E tsa-preview.spec.ts`
- AC-3: `tsa-preview.spec.ts` ca thiếu giá, đối chiếu CSDL lượt và lịch sử, `E2E tsa-preview.spec.ts`
- AC-4: `preview-tsa.test.tsx` (mới), `WA preview-tsa`
- Hồi quy: `WA review-`, `WA preview-`, `WA listing-check`, `E2E exam-preview-nine-kinds.spec.ts`
- Rủi ro: bấm "Sinh đề khác" hai lần nhanh; phiên xem trước hết hạn
- Dữ liệu: bộ nguồn `TsaSourceFixture` nạp qua SQL của E2E
- Không kiểm: hiệu năng

**Thiết kế:** R-10; `DESIGN.md`.

## T18 · Bộ nguồn dev, sinh đề và lượt thi TSA đầu cuối ở máy chủ

**Đặc tả:** R-8, R-10, R-11; AC-10, AC-19, AC-20, AC-37, AC-40, AC-41, AC-54, AC-55, AC-56, AC-59, AC-89, AC-105; mục 9 hiệu năng.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Không kiểu mới; `published-exam-set.json` có bài `TSA_FULL`, `TSA_PART_READING`, `TSA_SUBJECT_HOA`.

**Sản phẩm:**

- Nguồn câu dev cho mọi ô phụ lục A, B (chùm trải lớp ở Hóa, Sinh; câu con Đọc hiểu gắn mã nhánh), bài TSA dev đã công bố và bán; IT sinh đề, lượt thi, số thật.

**Phạm vi sửa:** `questionbank/devdata/**`, `exam/devdata/**`, `resources/devdata/published-exam-set.json`, `db/devdata/R__*.sql` (chỉ thêm), `backend/src/test/java/vn/unicom/thi360/{exam,attempt}/tsa/**`, `e2e/tests/helpers/**`, `e2e/tests/published-exam-set.spec.ts`.

**Ngoài phạm vi:** sửa mã sản phẩm ngoài devdata (lỗi trả về task chủ).

**Nghiệm thu:**

- AC-1: bài TSA FULL từ mẫu trên bộ nguồn dev: kiểm toàn bài đạt, công bố được, 20 hạt giống cho 100 câu thỏa mọi điều kiện (kiểm độc lập bằng bộ đọc đề, không dùng mã của bộ giải); lần chậm nhất < 10 giây; kiểm < 15 giây.
- AC-2: TSA AC 10, 19, 20, 105 qua CSDL với danh sách hạt giống cố định.
- AC-3: lượt `PER_PART` ba phần: TSA AC 54, 55, 56, 59 (đồng hồ giả, hai phiên, hết giờ từng phần, tự nộp); TSA AC 37.
- AC-4: bài theo phần, theo môn và FULL đã sửa: TSA AC 40, 41, 89, gồm lượt đang làm giữ 55 phút sau khi công bố lại.
- AC-5: hai lượt của hai học viên song song không lẫn câu, đồng hồ, điểm; học viên khác không đọc được đề.
- AC-6: bài dev của 9 kỳ vẫn kiểm đạt và sinh được. (xanh trước)

**Ảnh hưởng ngoài task:**

- Dữ liệu dev dùng ở E2E khác (số câu, danh sách bài) → `E2E published-exam-set.spec.ts`, `BE-IT PublishedExamSetIT,PublishedExamSetProfileIT,SampleQuestionCoverageIT,DevQuestionSampleDataIT` [owner: T18]
- Danh sách cửa hàng (thêm bài TSA) → `E2E storefront.spec.ts` [owner: T18]
- Thời gian khởi động dữ liệu dev → đo trước, sau; tăng quá 20 % thì báo [owner: T18]

**Kiểm thử:**

- AC-1: `TsaPublishedExamIT` (mới, kèm bộ đọc độc lập), `BE-IT TsaPublishedExamIT,TsaGenerationPerfIT,TsaCheckPerfIT`
- AC-2: `TsaSeedsIT` (mới), `BE-IT TsaSeedsIT`
- AC-3: `TsaAttemptFlowIT` (mới), `BE-IT TsaAttemptFlowIT`
- AC-4: `TsaScopesIT` (mới), `BE-IT TsaScopesIT`
- AC-5: `TsaAttemptFlowIT` ca song song, `MeApiIdorIT` ca TSA; `BE-IT TsaAttemptFlowIT,MeApiIdorIT`
- AC-6: `BE-IT PublishedExamSetIT,PublishedExamSetProfileIT`
- Hồi quy: `BE-IT SampleQuestionCoverageIT,DevQuestionSampleDataIT,AttemptFlowIT,AttemptTimingIT`, `E2E published-exam-set.spec.ts`, `E2E storefront.spec.ts`
- Rủi ro: đỏ trước ở AC-1 (bộ nguồn thiếu một ô thì kiểm phải đỏ); nạp dữ liệu dev hai lần; hai phiên cùng lượt ở ranh giới hết giờ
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

**Thiết kế:** không.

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
- AC-2: hành trình: tạo bài từ 9 mẫu, sửa, kiểm, xem trước, công bố, học viên mua, làm ba phần, hết giờ, kết quả, xem lại, trên máy chủ thật.
- AC-3: mọi dòng Ảnh hưởng của T1–T19 xanh trên SHA cuối; `BE-ALL`, `WEB-ALL`, toàn bộ E2E xanh.
- AC-4: ma trận hình vi/en × sáng/tối × 390/1280 px cho mọi màn mới; rà nhãn lẫn ngôn ngữ; một lượt NVDA cho kéo thả.
- AC-5: migration chạy trên bản sao lược đồ có dữ liệu như demo (bài 9 kỳ, 6.515 nút) và trên CSDL trống; so kết quả kiểm, đề, điểm của bài cũ trước và sau.
- AC-6: người thiếu quyền, học viên và khách không gọi được endpoint quản trị với bài TSA; không rò đáp án trong phản hồi lượt.

**Ảnh hưởng ngoài task:**

- none: chỉ kiểm thử và tài liệu; đã tìm mọi nơi nhập `e2e/tests/helpers`, chạy lại toàn bộ E2E.

**Kiểm thử:**

- AC-1: đi từng AC, `verify-evidence.mjs` trên gói QA, so khóa i18n bằng `messages.test.ts` của hai ứng dụng web (`WA messages`, `WS messages`), kiểu `ui-strings.ts` (`WEB-ALL`) và `MessagesParityTest` của máy chủ (`BE-UT MessagesParityTest`, QA1 tạo nếu chưa có)
- AC-2: `E2E qa-tsa-journey.spec.ts` (mới) và `E2E qa-nine-kinds.spec.ts` (mười kỳ)
- AC-3: `BE-ALL`, `WEB-ALL`, `pnpm --filter @thi360/e2e test` trên cloud runner
- AC-4: `E2E qa-tsa-visual.spec.ts` (mới) và rà ảnh bằng mắt
- AC-5: `BE-IT TsaKindMigrationIT,StructureByteStabilityIT,PaperSeedStabilityIT,CheckResultStabilityIT`
- AC-6: `BE-IT StudentApiForbiddenKeysIT,MeApiIdorIT`, `E2E rbac.spec.ts`
- Rủi ro: đỏ trước không áp (không có mã mới); ca nào từng đỏ chập chờn chạy lại 10 lần và ghi sổ
- Không kiểm: tải đồng thời lớn (không có yêu cầu trong đặc tả)

**Thiết kế:** không.

## A1 · Hợp đồng app và cổng 2

**Đặc tả:** R-12; AC-61; chuẩn bị AC-76.

**Chủ lane:** lead

**Cấu trúc dữ liệu:**

- Fixture TSA cùng lược đồ fixture đang có; không sửa fixture cũ.

**Sản phẩm:**

- Ghim revision hợp đồng `UNI-2820`; fixture danh sách bài, trạng thái lượt, kết quả của TSA và HSA dựng từ một bộ dữ liệu; hợp đồng đọc trường tùy chọn; hai khung kéo thả trong `docs/design/app-hoc-vien/{A,I}-Q-Matching.dc.html`.

**Phạm vi sửa:** `contracts/mobile/**` (chỉ thêm), `apps/ios/Thi360/Core/Network/OpenAPI/openapi.json` (sinh lại), `docs/design/app-hoc-vien/{A-Q-Matching,I-Q-Matching}.dc.html`, kiểm thử hợp đồng backend.

**Ngoài phạm vi:** mã màn hình app.

**Nghiệm thu:**

- AC-1: ba phản hồi của bài TSA và HSA qua bộ kiểm lược đồ thật của hợp đồng đã ghim (TSA AC 61). (đỏ trước: fixture thiếu trường bắt buộc phải đỏ)
- AC-2: fixture cũ và lược đồ cũ không đổi một byte, ngoài trường tùy chọn mới; app hiện tại giải mã được fixture TSA.
- AC-3: thiết kế kéo thả hai nền tảng có điện thoại và tablet, sáng và tối, trạng thái khóa, đã được Orchestrator đưa người duyệt thiết kế của đợt app xem.

**Ảnh hưởng ngoài task:**

- Kiểm thử giải mã của Android, iOS đọc `contracts/mobile/**` → `AND-UT`, `IOS-ALL` phần `Thi360Tests` [owner: A1]
- Máy chủ xuất hợp đồng → `BE-IT MobileOpenApiExportIT,MobileContractFixturesIT` [owner: A1]

**Kiểm thử:**

- AC-1: `TsaMobileContractIT` (mới), `BE-IT TsaMobileContractIT`
- AC-2: `git diff --stat` giới hạn ở tệp thêm; `AND-UT`, `IOS-ALL` (chỉ `Thi360Tests`)
- AC-3: ảnh khung thiết kế trong báo cáo lane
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

**Phạm vi sửa:** `apps/android/app/src/main/java/vn/unicom/thi360/feature/question/**`, tài nguyên chuỗi vi và en, kiểm thử tương ứng.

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
- AC-2: `MatchingDragTest` (Compose, cử chỉ và semantics), `cd apps/android && ./gradlew :app:connectedDevDebugAndroidTest` trên emulator riêng của lane
- AC-3: `MatchingDragTest` ca khóa, đếm lệnh lưu
- AC-4: `MatchingLayoutTest`, ảnh màn điện thoại và tablet
- AC-5: `MatchingQuestionTest` ca giá trị, ca khôi phục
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

**Phạm vi sửa:** `apps/ios/Thi360/Features/Question/**`, chuỗi vi và en, `apps/ios/Thi360Tests/Question/**`.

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

- AC-1: `MatchingReducerTests` (đọc JSON), `xcodebuild test … -only-testing:Thi360Tests/MatchingReducerTests`
- AC-2: `MatchingDragUITests`, `IOS-ALL`
- AC-3: `MatchingDragUITests` ca khóa, đếm lệnh lưu
- AC-4: `MatchingLayoutTests`, ảnh iPhone và iPad
- AC-5: `MatchingQuestionTests` ca giá trị, ca khôi phục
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

**Phạm vi sửa:** tài liệu QA, kiểm thử.

**Ngoài phạm vi:** tính năng mới, merge, phát hành app.

**Nghiệm thu:**

- AC-1: TSA AC 61, 76 có bằng chứng trên SHA cuối của `integration/tsa-app`, trên điện thoại và tablet của hai nền tảng.
- AC-2: cùng một lượt TSA làm trên web, tiếp trên Android, rồi iOS: câu trả lời, đồng hồ, kết quả giống nhau.
- AC-3: bộ đầy đủ của máy chủ, web, Android, iOS xanh; mọi dòng Ảnh hưởng của A1, AND, IOS xanh; bằng chứng QA1 còn hiệu lực trên SHA mới (chạy lại phần có tệp đổi).
- AC-4: app bản trước khi có kéo thả vẫn làm được bài TSA với máy chủ mới.

**Ảnh hưởng ngoài task:**

- none: chỉ kiểm thử và tài liệu; đã tìm thay đổi ngoài `apps/`, `contracts/`, `docs/` trên `integration/tsa-app`.

**Kiểm thử:**

- AC-1: `AND-ALL`, `IOS-ALL`, `BE-IT TsaMobileContractIT`, biên bản TalkBack và VoiceOver
- AC-2: hành trình tay trên stack của lane, kịch bản và ảnh trong báo cáo
- AC-3: `BE-ALL`, `WEB-ALL`, `AND-ALL`, `IOS-ALL`, `pnpm --filter @thi360/e2e test`
- AC-4: bản dựng app ở SHA gốc của `integration/tsa-app` chạy với máy chủ mới
- Rủi ro: đỏ trước không áp (không có mã mới)
- Không kiểm: phát hành lên cửa hàng ứng dụng

**Thiết kế:** không.

# Phần E: Rủi ro và điều kiện báo lên

| Rủi ro | Dấu hiệu | Hành động |
|---|---|---|
| Bộ giải không giải nổi đề 100 câu có bảng chuyên đề và chùm trong khoảng | `TsaSolverPerfTest` > 5 giây hoặc `UNCONFIRMED` trên bộ nguồn đủ | T4 dừng, báo Orchestrator kèm số đo và hồ sơ CPU; không tăng hạn 30 giây, không nới ràng buộc; phương án kế: mô hình luồng cho phần câu đơn, tìm kiếm chỉ trên chùm |
| PR #295 chậm hoặc đổi sau review | `G-2915` chưa đạt khi G3 có | Chạy T2, T3, T4 trước; T1 chờ. Tệp nào của #295 đổi sau mốc `01bfe644` thì đọc lại trước khi mở T5, T6, T9 |
| Luật web và máy chủ lệch nhau | Một ca JSON đỏ ở một bên | Chủ ca là T6; sửa phía sai theo đặc tả, không đổi kỳ vọng để xanh |
| Thay đổi làm bài của 9 kỳ hết hiệu lực kiểm hoặc đổi đề | `StructureByteStabilityIT`, `PaperSeedStabilityIT`, `CheckResultStabilityIT` đỏ | Dừng merge, sửa; không cập nhật ảnh chụp kỳ vọng |
| Đặc tả thiếu hoặc mâu thuẫn khi cài đặt | Hai cách hiểu cho kết quả khác nhau | Lane dừng phần đó, gửi câu hỏi có ví dụ số; nghiệp vụ hỏi M.Trường, không tự chọn |
| Chuyên môn sửa bảng ánh xạ giữa chừng | Có bảng mới | Sửa `tsa.templates.mjs` và migration mẫu nếu T8 chưa vào `develop`; sau đó là thay đổi riêng |
| `UNI-2820` vào `develop` muộn hoặc đổi màn Ghép đôi | `G-2820` chưa đạt lúc QA1 xong | Đóng PR 1 trước; A1, AND, IOS chờ; không cắt yêu cầu app |
| Máy `local` thiếu RAM | Trang đĩa, emulator treo | Chỉ giữ AND; lane web chuyển cty |
| Ảnh hưởng dữ liệu demo | Có ai yêu cầu nạp TSA lên demo | Ngoài phạm vi; cần lệnh riêng |

# Nhật ký review

| Vòng | Ngày | Reviewer | Chặn | Nên sửa | Nhỏ | Bác (kèm lý do) | Báo cáo |
|---|---|---|---|---|---|---|---|
