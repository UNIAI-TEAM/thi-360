# Kế hoạch: Dấu điện tích ion đậm, thống nhất web và hai app (yêu cầu thay đổi của đợt UNI-2820)

> Trạng thái: đã qua hai vòng rà soát · Bản: 3 · Đặc tả: `docs/specs/2026-11-29-dau-dien-tich-dam.md` bản 3
> Theo dõi: `UNI-2820`; chạy trong Run `run_f6abe361ea8c`. Bổ sung cho `docs/plans/2026-11-26-app-hoc-vien-cong-thi.md` bản 9 và `docs/plans/2026-11-29-chiu-tai-1000-nguoi-thi.md` bản 4, không thay chúng.
> Đường dẫn khi đưa vào repo: `docs/plans/2026-11-29-dau-dien-tich-dam.md`.

# Phần A: Thiết lập

## A1. Repo, nhánh, issue

Nhánh tích hợp `integration/app-hoc-vien-cong-thi`; mỗi task một nhánh `fix/UNI-nnnn-<slug>` tách từ nhánh tích hợp, PR nhắm nhánh tích hợp. Chỉ Orchestrator gộp. Trước khi giao việc, Orchestrator tạo ba sub-issue dưới `UNI-2820`, mỗi task một issue. Phần web không làm PR riêng vào `develop`: web thật đổi khi PR cuối của `UNI-2820` được gộp.

## A2. Cổng

- GR-1: người yêu cầu đã chọn hướng (`P2-D-86`, `P2-D-87`); rà soát độc lập tài liệu này không còn phát hiện chặn.
- GR-2: PR #276 (`RT-2`, `RT-2b`) đã gộp, nhánh tích hợp xanh. `RT-3W` chờ cổng này.
- GR-3: lane `AND-PLAYER` vòng 3 đã gộp (cổng GP-3 của kế hoạch chịu tải). `RT-3A` chờ thêm cổng này.
- GR-4: `RT-3W` đã gộp vào nhánh tích hợp. `RT-3A`, `RT-3I` tách nhánh và viết mã sản phẩm sau cổng này. Bước thăm dò của hai task app chỉ đọc, không cần gì từ `RT-3W`, nên chạy ngay ở sóng 1 song song với `RT-3W` (trên một worktree chỉ đọc của nhánh tích hợp); kết quả thăm dò về trước khi `RT-3W` gộp để còn kịp thêm trường vào B1. Nhánh tích hợp vẫn xanh trong lúc chờ hai app, vì test của app chỉ kiểm ảnh tham chiếu có tệp và đủ số lượng; khoảng thời gian ảnh web đã đậm mà app chưa đậm là chấp nhận được.

## A3. Môi trường

- `RT-3W`, `RT-3A`: máy `local` (ảnh tham chiếu chỉ chụp trên máy này). Giữ `locks/emulator-5554.lock` khi chạy Playwright 226 tờ, Gradle hay giả lập.
- `RT-3I`: `devin-mac`, phiên chạy qua `omp` (`P2-D-83`); Orchestrator kiểm log mô hình sau khi khởi động. Simulator riêng `iPhone 17 RT-3I`, xóa khi dọn lane.

# Phần B: Quy ước

## B1. Hợp đồng quyết trước

`contracts/mobile/rich-text/charge-sign-cases.json` do `RT-3W` sinh bằng chính cài đặt web:

- Phạm vi: mọi mục có `\ce` của `formulas.json` (845 mục, cả dạng cùng dòng) và mọi công thức của bảng R-1.
- Mỗi mục: `{ "id": string, "latex": string, "display": boolean, "glyphs": string, "signs": Sign[] }`.
- `id`: `F-<chỉ số của mục trong formulas.json>` cho mục của kho; `R1-<dòng>-<n>` cho công thức thứ n của một dòng bảng R-1.
- `glyphs`: dãy mọi ký tự thấy được của công thức theo thứ tự duyệt cây `.katex-html` theo chiều sâu, bỏ nút nằm trong phantom.
- `Sign = { "char": "+" | "−", "bold": boolean, "glyphIndex": number, "script": "sup" | "sub" | "main", "size": "text" | "script" | "scriptscript", "inArrowLabel": "above" | "below" | null }`. `signs` liệt kê **mọi** glyph `+` và `−` (U+2212) thấy được, kể cả dấu cộng của phương trình và dấu liên kết; `glyphIndex` là vị trí của dấu trong `glyphs`.
- Tệp được ghi bằng cùng lệnh sinh manifest (`RICH_TEXT_REFERENCE_SHEETS=1 … reference-set.test.ts`); lần chạy thường chỉ so, không ghi.

Hai app coi tệp này là chuẩn. Nếu thứ tự glyph của trình dựng app khác thứ tự trên, app căn dãy `charCode` của mình với `glyphs` (ví dụ ghép theo khối chuỗi, greedy string tiling; dãy con chung dài nhất chỉ đạt 852/868 ca trên SwaTex) rồi tra `glyphIndex`; quy tắc ghi trong báo cáo thăm dò của task và có test. Nếu thăm dò cho thấy cần thêm trường, hai lane app báo trước khi `RT-3W` gộp.

## B2. Tệp dùng chung

`contracts/mobile/rich-text/**` chỉ `RT-3W` sửa. Hai task app chỉ đọc. `apps/android/app/build.gradle.kts`: `RT-3A` chỉ sửa task `copyRichTextAndroidTestAssets` (thêm `charge-sign-cases.json`).

# Phần C: Pipeline

## C1. Bảng phụ thuộc

Total weight: 13

| Task | Hard deps | Soft deps | Wave | Weight | Risk |
| --- | --- | --- | --- | --- | --- |
| RT-3W | - | - | 1 | 3 | standard |
| RT-3A | RT-3W | - | 2 | 5 | high |
| RT-3I | RT-3W | - | 2 | 5 | high |

Tổng của cả Run sau thay đổi: 290 + 13 = 303 điểm. Task `QA` (`UNI-2873`) thêm phụ thuộc cứng vào `RT-3A`, `RT-3I`.

## C2. Phủ đặc tả

| ID đặc tả | Task |
| --- | --- |
| R-1 / AC-1, AC-2, AC-3, AC-4, AC-8 | RT-3W |
| R-2 / AC-5, AC-6, AC-7 | RT-3W |
| R-3 / AC-9 | RT-3W |
| R-3 / AC-10, AC-11, AC-12 | RT-3A |
| R-3 / AC-13, AC-14, AC-15 | RT-3I |

# Phần D: Hợp đồng task

## RT-3W · Web: thu hẹp bộ lọc dấu điện tích, chụp lại bộ tham chiếu

**Spec:** R-1, R-2, R-3, AC-1, AC-2, AC-3, AC-4, AC-5, AC-6, AC-7, AC-8, AC-9

**Lane owner:** lead

**Domain shape:**

- `markChargeSigns(latex, target)` giữ chữ ký và mọi lời gọi hiện có. Chỉ chạy khi LaTeX có `\ce`. Gắn lớp cho nút lá chỉ chứa `+` hoặc U+2212, không nằm trong phantom, ở hàng chỉ số trên (vị trí hàng cao hơn `pstrut`) của `.msupsub` gần nhất, khi phần tử ngay trước `.msupsub` đó là điểm tựa `{\vphantom{X}}` của mhchem. Không dùng `\htmlClass`, không bật `trust`, không đổi tùy chọn `katex.render`.
- `ChargeSignCase = { id: string, latex: string, signs: { char: "+" | "−", bold: boolean }[] }` theo B1; hàm sinh `collectChargeSignCases()` nằm cạnh bộ dựng tờ tham chiếu.

**Deliverables:**

- Bộ lọc mới và test; `charge-sign-cases.json` và test giữ tệp khớp; trang dựng ảnh tham chiếu nạp `math-render.css`; ảnh và `manifest.json` sinh lại; `README.md` của bộ tham chiếu; spec e2e cho AC-8; hai tài liệu của yêu cầu thay đổi này vào `docs/specs`, `docs/plans`.

**Owned paths:** `packages/ui/src/rich-text/math-render.ts`, `packages/ui/src/rich-text/math-render.css`, `packages/ui/src/rich-text/__tests__/math-charge-sign.test.ts`, `packages/ui/src/rich-text/__tests__/reference-set.test.ts`, `packages/ui/src/rich-text/__tests__/reference-set/**`, `contracts/mobile/rich-text/**`, `e2e/formula-sheets/**` (gồm trang khung và spec mới `charge-sign.spec.ts` của AC-8), `docs/specs/2026-11-29-dau-dien-tich-dam.md`, `docs/plans/2026-11-29-dau-dien-tich-dam.md`

**Out of scope:** mã của hai app; `apps/web-admin/**` và `apps/web-student/**` ngoài spec e2e; đổi độ đậm; `docs/specs/fixtures`.

**Acceptance:**

- AC-1: từng dòng bảng R-1 — evidence: test đơn vị trong `math-charge-sign.test.ts`
- AC-2: 99 khóa tờ, 210 dấu, đều trong 131 mục cũ — evidence: test trên toàn kho
- AC-3: HTML chỉ khác ở lớp; 38 mã băm đổi, 25 mục không có `\ce` — evidence: so manifest cũ và mới trong `reports/RT-3W/scope.md`; test giữ bộ chọn cũ làm chuẩn đối chiếu: bỏ mọi lớp `math-charge-sign` khỏi HTML mới, gắn lại theo bộ chọn cũ, mã băm phải bằng `htmlSha256` của manifest cũ
- AC-4: mọi nơi gọi cho cùng kết quả, không `trust` — evidence: `pnpm --filter web-admin test` (gồm `chemistry-dialog.test.tsx` vẫn đếm 4 lớp) chạy không sửa assert; diff không đổi lời gọi `katex.render`
- AC-5: trang tham chiếu nạp `math-render.css`, mực tăng — evidence: assert trong `reference-set.test.ts` trên HTML của trang; đếm điểm ảnh tối ảnh cũ so với ảnh mới của khóa `CH-01/003`
- AC-6: 99 ảnh đổi, 1818 giữ nguyên — evidence: `reference-set.test.ts`, bảng so từng ảnh trong `reports/RT-3W/scope.md`
- AC-7: `README.md` ghi hai tệp kích hoạt chụp lại — evidence: diff
- AC-8: độ dày nét tính được ở sáng và tối — evidence: `e2e/formula-sheets/charge-sign.spec.ts` trên trang khung không cần backend, kèm ảnh chụp
- AC-9: tệp ca do web sinh, có test giữ khớp — evidence: test so tệp với kết quả `collectChargeSignCases()`

**Impact outside the task:**

- Web quản trị và web học viên dùng chung `math-render.ts` (xem câu hỏi, trình soạn `rich-text-editor.tsx`, hộp thoại hóa học, màn làm bài, kết quả) → `pnpm --filter @thi360/ui test`, `pnpm --filter web-admin test`, `pnpm --filter web-student test` chạy không sửa assert [owner: this task]
- Hai app đọc `web-renders/**` → test Guard của app chỉ kiểm có tệp và đủ số lượng, số tệp không đổi; workflow Android và iOS trên PR phải xanh [owner: this task]
- Đầu vào của người soạn: `\htmlClass{math-charge-sign}{x}`, `\href{javascript:…}`, `\htmlStyle`, `\htmlData` vẫn không được KaTeX tin → ca test trong `math-charge-sign.test.ts` [owner: this task]
- Web thật và demo giữ bộ lọc rộng tới PR cuối → ghi trong thân PR cuối [owner: orchestrator]

**Test plan:**

- AC-1, AC-2, AC-3, AC-9: `pnpm --filter @thi360/ui test src/rich-text/__tests__/math-charge-sign.test.ts`
- AC-5, AC-6: `RICH_TEXT_REFERENCE_SHEETS=1 pnpm --filter @thi360/ui test src/rich-text/__tests__/reference-set.test.ts`, rồi `pnpm --filter @thi360/e2e exec playwright test -c formula-sheets.config.ts`, rồi `pnpm --filter @thi360/ui test src/rich-text/__tests__/reference-set.test.ts`
- AC-4: `pnpm --filter web-admin test`
- AC-7: đọc diff
- AC-8: `pnpm --filter @thi360/e2e exec playwright test -c formula-sheets.config.ts charge-sign.spec.ts`
- Regression: `pnpm --filter @thi360/ui test`, `pnpm --filter @thi360/ui typecheck`, `pnpm --filter web-student test`, `pnpm --filter web-student build`, `pnpm --filter web-admin build`
- Risk tests: chụp đối chứng trước khi sửa (1917 ảnh trùng từng byte với bản đang có; nếu lệch vì Chromium đổi phiên bản thì dừng và báo); phần mở rộng của mhchem cho `\ce{Na+}` đúng dạng điểm tựa; red-first: AC-1 (các dòng 7, 8, 9)
- Test data: `formulas.json`, bảng R-1
- Not tested: trình duyệt ngoài Chromium

**Design / references:** đặc tả mục 3; `cr-rt3/review-r1.md` (P1-2, cách B); `reports/RT-2/scope.md`; `contracts/RT-1.md`; `contracts/mobile/rich-text/web-renders/README.md`.

## RT-3A · Android: dấu điện tích đậm như web

**Spec:** R-3, AC-10, AC-11, AC-12

**Lane owner:** lead

**Domain shape:**

- Bước thăm dò, làm trước khi viết mã sản phẩm: trên RaTeX, xác định (a) nguồn thông tin để biết một glyph `+`/`−` là điện tích của mhchem (cây cú pháp, phần mở rộng của mhchem, hay suy từ danh sách `DisplayItem.GlyphPath`); (b) thứ tự glyph so với thứ tự của `charge-sign-cases.json`; (c) có phát glyph ẩn không. Kết quả ghi vào `reports/RT-3A/spike.md` và gửi `status` cho Orchestrator; không có đường khả thi thì gửi `decision_required` (A-2 của đặc tả).
- `selectChargeSigns(source, displayList): Set<index>`: hàm thuần, test trên JVM bằng danh sách hiển thị đã ghi lại hoặc dữ liệu tương đương.
- Tô đậm: vẽ thêm viền nét cho glyph được chọn, dày `max(0.03 × cỡ chữ của glyph, 0.5 dp)`, màu chữ; kết quả lưu cùng hình dựng trong `layoutCache` để mỗi công thức chỉ tốn một lần.

**Deliverables:**

- Báo cáo thăm dò; hàm chọn dấu, phần vẽ, test JVM và test trên giả lập; tờ so sánh sinh lại cho 33 tờ chứa 99 khóa có dấu đậm.

**Owned paths:** `apps/android/app/src/main/java/vn/unicom/thi360/feature/richcontent/formula/**`, tệp trong `apps/android/app/src/main/java/vn/unicom/thi360/feature/richcontent/ui/**` mà phần vẽ buộc phải đụng (ghi tên trong thân PR), test mới tên `ChargeSign*` dưới `apps/android/app/src/test/java/vn/unicom/thi360/feature/richcontent/**` và `apps/android/app/src/androidTest/java/vn/unicom/thi360/feature/richcontent/**`, dữ liệu test dưới `apps/android/app/src/test/resources/richcontent/charge-sign/**`, task `copyRichTextAndroidTestAssets` trong `apps/android/app/build.gradle.kts`

**Out of scope:** `feature/richcontent/assets/**` (của `AND-NET`); màn hình ngoài nội dung giàu; so điểm ảnh với ảnh web.

**Acceptance:**

- AC-10: hàm chọn dấu khớp `charge-sign-cases.json` trên mọi mục — evidence: test trên giả lập `ChargeSignCorpusInstrumentedTest` (RaTeX thật) và test JVM của hàm thuần
- AC-11: dấu được chọn nhiều mực hơn, ngoài khung dấu (nới 1 px) giống hệt, sáng và tối — evidence: `ChargeSignRenderInstrumentedTest` dùng `countDarkPixels`
- AC-12: tờ so sánh của 33 tờ — evidence: đầu ra của `FormulaSheetInstrumentedTest` cho các tờ đó, danh sách 33 mã tờ và đường dẫn trong báo cáo

**Impact outside the task:**

- Mọi màn dùng nội dung giàu (danh mục, làm bài, kết quả) → ảnh Roborazzi dùng `SourceBoxFormulaEngine` nên không ảnh nào đổi: `:app:verifyRoborazziDevDebug` xanh không ghi lại ảnh [owner: this task]
- Bộ chạy kho công thức hiện có → `FormulaCorpusInstrumentedTest` 4 mảnh vẫn xanh, 0 miễn trừ mới [owner: this task]
- Hiệu năng cuộn tờ đề (`sheet50` đang sát ngưỡng 5%, chỉ ghi nhận theo `P2-D-79`) → chạy phép đo của QA theo `P2-D-77` trên `Pixel_7_API_34 -gpu host -memory 4096`, `debug.hwui.renderer=skiavk`, giữ `locks/emulator-5554.lock`; đo mỗi bên ít nhất 3 lần, so trung vị trước và sau; trung vị tăng quá 0,3 điểm phần trăm thì báo lên [owner: this task]

**Test plan:**

- AC-10, AC-11: `cd apps/android && ./gradlew :app:connectedDevDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=vn.unicom.thi360.feature.richcontent.ChargeSignCorpusInstrumentedTest,vn.unicom.thi360.feature.richcontent.ChargeSignRenderInstrumentedTest`; hàm thuần: `./gradlew :app:testDevDebugUnitTest --tests "*ChargeSign*"`
- AC-12: `./gradlew :app:connectedDevDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=vn.unicom.thi360.feature.richcontent.FormulaSheetInstrumentedTest`
- Regression: `./gradlew :app:testDevDebugUnitTest`, `:app:verifyRoborazziDevDebug`, `FormulaCorpusInstrumentedTest` với `numShards=4` theo `contracts/AND-RICH.md`
- Risk tests: giao diện tối; cỡ chữ hệ thống lớn; công thức có bản ẩn (`\ce{^0_-1n-}`); red-first: AC-10
- Test data: `charge-sign-cases.json`, kho công thức hiện có
- Not tested: máy thật; so điểm ảnh với web (QA xem bằng mắt)

**Design / references:** `contracts/AND-RICH.md`; đặc tả mục 3; `cr-rt3/review-r1.md` (S1-3).

## RT-3I · iOS: dấu điện tích đậm như web

**Spec:** R-3, AC-13, AC-14, AC-15

**Lane owner:** lead

**Domain shape:**

- Bước thăm dò như `RT-3A`, trên SwaTex (`.glyphPath`), ghi vào `reports/RT-3I/spike.md`, gửi `status`; không khả thi thì `decision_required`.
- `selectChargeSigns(source:displayList:) -> Set<Int>`: hàm thuần có test.
- Tô đậm: viền nét dày `max(0.03 × cỡ chữ của glyph, 0.5 pt)`, màu chữ; lưu cùng kết quả dựng đã đệm.

**Deliverables:**

- Báo cáo thăm dò; hàm chọn dấu, phần vẽ, test; tờ so sánh sinh lại cho 33 tờ chứa 99 khóa có dấu đậm.

**Owned paths:** `apps/ios/Thi360/Features/RichContent/Formula/**`, `apps/ios/Thi360/Features/RichContent/View/RichFormulaBlockView.swift` nếu phần vẽ buộc phải đụng, test mới tên `ChargeSign*` dưới `apps/ios/Thi360Tests/RichContent/**`

**Out of scope:** test "RichContent assets" của `IOS-NET`; màn hình ngoài nội dung giàu; so điểm ảnh với ảnh web.

**Acceptance:**

- AC-13: hàm chọn dấu khớp `charge-sign-cases.json` trên mọi mục — evidence: `ChargeSignCorpusTests` trên simulator
- AC-14: dấu được chọn nhiều mực hơn, ngoài khung dấu (nới 1 px) giống hệt, sáng và tối — evidence: `ChargeSignRenderTests`
- AC-15: tờ so sánh của 33 tờ — evidence: tệp đính kèm của `FormulaSheetTests` cho các tờ đó, danh sách 33 mã tờ

**Impact outside the task:**

- Mọi màn dùng nội dung giàu → toàn bộ `Thi360Tests` xanh; snapshot iOS là tệp đính kèm, không có ảnh gốc để ghi lại [owner: this task]
- Bộ chạy kho công thức hiện có → `FormulaCorpusTests` vẫn xanh, 0 miễn trừ mới [owner: this task]
- Hiệu năng cuộn tờ đề iOS → chạy lại phép đo cuộn hiện có của `IOS-PLAYER` nếu có trong bộ test; báo số trước và sau [owner: this task]

**Test plan:**

- AC-13, AC-14, AC-15: `export DEVELOPER_DIR=/Applications/Xcode-27.1.0.app/Contents/Developer && cd apps/ios && xcodegen generate && xcodebuild -project Thi360.xcodeproj -scheme Thi360Dev -destination 'platform=iOS Simulator,name=iPhone 17 RT-3I' -skipPackagePluginValidation -skipMacroValidation test -only-testing:Thi360Tests/ChargeSignCorpusTests -only-testing:Thi360Tests/ChargeSignRenderTests -only-testing:Thi360Tests/FormulaSheetTests -only-testing:Thi360Tests/FormulaCorpusTests`
- Regression: cùng lệnh không có `-only-testing` (toàn bộ `Thi360Tests`)
- Risk tests: giao diện tối; Dynamic Type lớn; công thức có bản ẩn; red-first: AC-13
- Test data: `charge-sign-cases.json` (có sẵn trong bundle test qua `project.yml`), kho công thức hiện có
- Not tested: máy thật; so điểm ảnh với web (QA xem bằng mắt)

**Design / references:** `contracts/IOS-RICH.md`; đặc tả mục 3; `cr-rt3/review-r1.md` (S1-3).

# Phần E: Rủi ro và ngưỡng báo lên

- Bước thăm dò của app không tìm được cách biết dấu nào là điện tích, hoặc không tô dày được riêng một glyph: `decision_required` kèm phương án, không tự nới tiêu chí.
- Số ảnh tham chiếu đổi khác 99, số ảnh giữ nguyên khác 1818, hoặc số mã băm HTML đổi khác 38: dừng, báo lên kèm danh sách lệch.
- Chụp đối chứng trước khi sửa không trùng từng byte với bộ đang có: dừng, báo lên.
- Trung vị `sheet50` trên Android (3 lần đo mỗi bên) tăng quá 0,3 điểm phần trăm sau thay đổi: báo lên.

# Nhật ký rà soát

- Vòng 1 (`cr-rt3/review-r1.md`): 4 chặn, 9 nên sửa, 5 nhỏ. Bản 2 sửa: S1-1 (AC-3), S1-2 (AC-10..AC-15 đo được, bỏ so khớp ảnh), S1-3 (B1, bước thăm dò), S1-4 (bảng R-1 11 dòng), S1-5..S1-8, P1-1 (GR-4, gộp `RT-3W` trước), P1-2 và P1-3 (cách B, không `trust`), P1-4 (đường dẫn sở hữu), P1-5 (lệnh), P1-6 (không PR vào `develop`), P1-7 (5 điểm mỗi app, thăm dò trong task), P1-8 (phép đo hiệu năng), P1-9 (issue), P1-10 (con số ngưỡng).
- Vòng 2 (`cr-rt3/review-r2.md`): 1 chặn, 1 nên sửa, 6 nhỏ; 16 phát hiện vòng 1 đã đóng. Bản 3 sửa: S2-1 (AC-8 đo trên trang khung trong `e2e/formula-sheets/**`), S2-2 (33 tờ), S2-3, S2-4, P2-1 và P2-2 (định dạng B1), P2-3 (thăm dò ở sóng 1, đo 3 lần), P2-4 (simulator riêng, lề 1 px, cách so AC-3). Người rà kết luận không cần vòng rà thứ ba nếu chỉ sửa đúng các chỗ này.
