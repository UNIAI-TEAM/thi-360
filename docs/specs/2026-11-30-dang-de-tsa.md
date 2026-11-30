# Dạng đề TSA (Đánh giá tư duy ĐH Bách khoa Hà Nội)

> **Ngày:** 2026-11-30 · **Issue:** UNI-2921 · **Gọi tắt:** TSA · **Phiên bản:** 1 (bản nháp trước review) · **Tác giả:** Claude (phiên `TSA-SPEC`) · **Người review:** Codex `gpt-6.2-astra`, effort high
>
> **Quan hệ với tài liệu khác:** TSA là dạng đề thứ 10. Đặc tả này viết trên nền `develop` sau khi `UNI-2915` vào (phụ lục mục 13 của `docs/specs/2026-11-19-form-theo-mon.md`, gọi tắt FTM). Mô hình cấu trúc đề, bộ sinh và luật kiểm tra theo `docs/specs/2026-11-17-pbi04-dot-2b.md` (2B) và hai phần bổ sung; lượt thi theo `docs/specs/2026-11-16-luot-thi-pbi-10-13.md` (LT) và `docs/specs/2026-11-19-dot-3-bo-sung.md` (BS); quy tắc MAPID theo FTM R-5, R-18. Chỗ nào đặc tả này nói khác các tài liệu đó **cho riêng kỳ TSA** thì theo đặc tả này; các kỳ khác không đổi.
>
> **Trạng thái:** bản nháp. Chờ review độc lập, rồi cổng G1 do M.Trường duyệt. Chưa có G1 thì không viết kế hoạch, không viết mã.

## 1. Tóm tắt

Quản trị viên tạo được bài thi TSA từ mẫu: bài FULL ba phần bắt buộc (Tư duy Toán học 40 câu 60 phút, Tư duy Đọc hiểu 20 câu 30 phút, Tư duy Khoa học 40 câu 60 phút gồm Vật lí 14, Hóa học 13, Sinh học 13), 100 câu, 150 phút, 100 điểm; bài theo một phần; bài theo một môn hoặc một chủ đề. Mẫu nạp sẵn ma trận của tài liệu BA, quản trị viên sửa trên bài của mình, kiểm tra, xem trước rồi công bố. Học viên làm lần lượt từng phần theo đồng hồ của máy chủ; mỗi câu đánh số 1 điểm; câu Đúng/Sai và câu kéo thả phải đúng trọn câu mới có điểm.

Phần lớn việc dùng lại nền đang có (mẫu đề, form theo môn, quy tắc MAPID, bộ sinh, lượt thi `PER_PART`). Phần mới: mã kỳ và bộ mẫu TSA, dòng theo vị trí của phần Toán, điều kiện theo vị trí câu con có cả độ khó, chùm có số lượng và cỡ trong khoảng, chỉ tiêu "ít nhất N" theo dạng trả lời, cách chấm trọn câu của kỳ TSA.

## 2. Nguồn và thử nghiệm

| Nguồn hoặc thử nghiệm | Bản, ngày, lệnh | Bản lưu hoặc kết quả |
|---|---|---|
| "Đặc tả giải pháp thiết lập đề TSA", BA, V1 (gọi tắt SRS, kèm số mục) | M.Trường gửi 2026-11-30; chưa có bản mới hơn | `D:/.Vietants_Project/.thi360-dev/tsa/sources/` (tệp `.docx` gốc và `srs-tsa-v1.md`) |
| Yêu cầu của M.Trường | 2026-11-30: "viết spec TSA luôn đi, vòng review spec/plan thì dùng codex / custom / astra 6.2 high" | Issue `UNI-2921` |
| Mã nguồn | `origin/develop` @ `7acc4cd8`; nhánh `UNI-2915` @ `1515bad8` (chỉ đọc) | Mục 4 |
| FTM và phụ lục mục 13 (`UNI-2915`) | Bản trên nhánh `feature/UNI-2915-…` @ `1515bad8` | R-16, R-17, R-18 của FTM |
| Quy tắc MAPID "ngân sách lồng nhau" | M.Trường chốt 2026-11-26 | `D:/.Vietants_Project/.thi360-dev/decisions-2026-11-26-mapid-ngan-sach-long-nhau.md`; FTM R-5 |
| **Thử nghiệm 1:** đối chiếu tên chuyên đề của SRS với cây MAPID đã nạp lên demo (`UNI-2913`) | 2026-11-30, `python tree.py db6.json l1 TOAN VAN LY HOA SINH` trên `D:/.Vietants_Project/.thi360-dev/mapid-2026-11-30/out/db6.json` (6.515 nút, 5 cấp; script ở `.thi360-dev/tsa/spike/`) | Toán 40 vị trí, Vật lí 11 dòng, Hóa học 13 dòng, Sinh học 11 dòng: dòng nào cũng có nút cấp chương ứng viên (phụ lục A, B). Văn có nhánh "ĐGTD Bách Khoa" (`VAN12-13282`) với ba nút loại văn bản; **không có nút cho 10 kỹ năng đọc theo vị trí** |
| **Thử nghiệm 2:** cộng lại các bảng của SRS | 2026-11-30, cộng tay phụ lục A, B và mục 5 | Khớp mục 4, 5, 6 của SRS: Toán dạng 20/11/7/2, lớp 6/15/17/2, độ khó 4/17/14/5; Đọc hiểu mỗi chùm 7/2/1, toàn phần độ khó 4/8/8; Khoa học lớp 11/13/16, độ khó 9/17/14. Không có sai lệch |

## 3. Phạm vi

- **Trong phạm vi:**
  - mã kỳ `TSA` trong danh mục, hồ sơ kỳ thi, bộ mẫu đề TSA;
  - bước Cấu trúc của bài TSA: form của 5 môn (Toán, Đọc hiểu, Vật lí, Hóa học, Sinh học), dòng theo vị trí, chùm theo vị trí câu con, chùm trong khoảng, chỉ tiêu "ít nhất N" theo dạng trả lời, quy tắc MAPID;
  - kiểm tra cấu trúc, kiểm tra toàn bài, xem trước, công bố của bài TSA;
  - học viên làm bài TSA trên web: chuẩn bị, làm ba phần lần lượt, nộp, kết quả, xem lại;
  - chấm điểm của kỳ TSA;
  - chuỗi hiển thị vi, en; cập nhật `PRD.md`, `ARCHITECTURE.md`, `DESIGN.md`, BE spec ở chỗ ghi "9 kỳ thi" hoặc danh sách mã kỳ, mã lỗi.
- **Ngoài phạm vi:**
  - loại câu hỏi mới. Kéo thả của TSA dùng câu Ghép đôi đang có (R-7, câu hỏi mở Q-1);
  - chùm liên môn của phần Khoa học (SRS mục 6, AC10; câu hỏi mở Q-5);
  - bảng quy đổi điểm TSA chính thức, trọng số, band điểm (SRS mục 7: nguồn không cung cấp);
  - bài ôn (`buildMode = REVIEW`) của TSA: không nạp mẫu `TSA_REVIEW`;
  - nhập theo tỷ lệ phần trăm ở form TSA: mẫu nạp số nguyên (SRS mục 3), form TSA nhập theo số câu (D-9);
  - soạn nội dung câu hỏi TSA, nạp ngân hàng câu hỏi thật, bảng ánh xạ MAPID cuối cùng của chuyên môn;
  - màn làm bài của app Android, iOS: thuộc `UNI-2820` (R-12 chỉ nêu điều TSA không được làm vỡ);
  - giá, lượt làm, voucher: dùng nguyên phần thương mại đang có.
- **Không được đổi:**
  - cấu trúc, mẫu, cách chấm, kết quả đã lưu của 9 kỳ hiện có; lượt thi đã chấm;
  - nghĩa của dữ liệu cấu trúc đã lưu (`setCount`, `setSize`, `answerQuotas`, `childConditions`, `mapidRules`);
  - hình dạng các API đang có: chỉ được thêm trường tùy chọn; không đổi, không bỏ trường;
  - migration đã merge.

## 4. Hiện trạng

Trên `origin/develop` @ `7acc4cd8`, cộng phần `UNI-2915` ở chỗ có ghi.

**Thêm một kỳ thi chạm những đâu** (lấy H-SCA, V-SAT làm mẫu: PR #108 `bb622ceb` hợp đồng cấu trúc và mã kỳ, #109 `b682cc16` bước 1, #112 `c3999a50` mẫu và hồ sơ, #116 `d6511a38`, #180 `9037dacb` chấm và kết quả):

- **Danh mục.** Kỳ thi là giá trị của nhóm hệ thống `EXAM`, nạp bằng migration (`backend/src/main/resources/db/migration/catalog/V202611191822__catalog_system_values.sql:28–36`, 9 mã). Khối lớp có sẵn `G10`, `G11`, `G12`, `GRADE_MIXED` "Liên lớp" (cùng tệp, dòng 57–60).
- **Hồ sơ kỳ thi.** Bảng `exam.exam_kind_profile` (`V202611161800__create_exam_tables.sql:9–24`): phạm vi, `template_by`, `timing` (`PER_PART`/`SHARED`), thang, `practice_scoring`, `tf_scoring`, `mc_rule`. Hồ sơ của 9 kỳ chỉ được nạp ở dữ liệu dev (`db/devdata/R__seed_exam_dev_data.sql:14–34`); sửa qua `PUT /exam-kinds/{itemId}` (`ExamKindService.java`).
- **Mẫu đề.** Nguồn đọc được ở `backend/src/test/resources/templates/*.templates.mjs`; `build.mjs` sinh migration `exam.exam_template` và `expected-totals.json`. Mẫu khóa theo `kind_code` + `scope` + `part_code` + `subject_code`. `HSA_FULL` là mẫu gần TSA nhất: ba phần, `timing = PER_PART`, mỗi phần có `durationMinutes` (`hqb.templates.mjs:84–107`).
- **Danh sách mã kỳ viết cứng:** `EXAM_KINDS` (`apps/web-admin/src/features/exams/types.ts:19`), kiểu `SubjectFormExamKind` và bảng đăng ký form (`apps/web-admin/src/features/exams/subject-forms/registry.ts:22`), danh sách kỳ được dùng quy tắc MAPID (`ExamService.java:1315`, kỳ khác trả `MAPID_KIND_NOT_ALLOWED`), `DEFAULT_EXAM_KINDS` của trang chủ học viên (`apps/web-student/src/features/storefront/landing-sections.tsx:20–30`), `SubjectFormLimits` (HSA, QDA), `LiteratureScale` (`UNI-2915`). Kỳ ngoài bảng đăng ký mở màn môn mặc định (FTM R-1).
- **Chấm.** `GradingPolicies.forKind` (`attempt/domain/grading/GradingPolicies.java`) chọn chính sách theo mã kỳ; hiện chỉ H-SCA có chính sách riêng.
- **App.** `contracts/mobile/openapi-mobile.json` trên `develop` chỉ có đăng nhập, đăng ký, hồ sơ; mã Android, iOS không có mã kỳ nào. Đặc tả `2026-11-26-app-hoc-vien-cong-thi.md` (`UNI-2820`, đang làm) lấy tên kỳ từ máy chủ (`examKind {code, nameVi, nameEn}`), chỉ rẽ nhánh theo mã `VACT`.

**Mô hình cấu trúc đề đang có** (`backend/src/main/java/vn/unicom/thi360/exam/domain/`):

- Phần (`ExamPart`: `durationMinutes`, `sections`), mục theo môn (`ExamSection`: `subjectCode`, `answerQuotas`, `matrix`, `mapidMode`, `mapidRules`), nhóm lấy câu (`QuestionBlock`: một `questionType`, `questionCount`, `setCount`, `setSize`, `matrix`, `slots`, `childConditions`, `itemShape`, `answerFormats`). Một phần có nhiều mục dùng chung đồng hồ của phần (BCA "Trắc nghiệm bắt buộc" có ba môn).
- **Mỗi phần tối đa 30 nhóm** (`ExamStructureValidator.java:120`, lỗi `EXAM_PATH_LIMIT_EXCEEDED`). 40 dòng vị trí của Toán TSA vượt mức này.
- **Chùm** có hai kiểu: cỡ cố định (`setCount` × `setSize`) và cỡ linh hoạt (cả hai để trống, chỉ khai tổng câu con; `SolverInputBuilder.java:529`, `GroupKind.FLEXIBLE_SET`). Chưa có kiểu "2–3 chùm, mỗi chùm 3–5 câu". `SubjectFormLimits` có giới hạn số chùm theo kỳ và môn nhưng viết cứng cho HSA, QDA và đòi cỡ chùm cố định.
- **Điều kiện theo vị trí câu con** (`ChildCondition`: `from`, `to`, `nodeIds`, `answerType`, `itemShape`): có dạng trả lời và MAPID theo vị trí, **chưa có độ khó theo vị trí**.
- **Chỉ tiêu dạng trả lời** (`AnswerQuotas`: mỗi dạng một giá trị) là số đúng bằng; chưa có "ít nhất N". Luật `SHORT_ANSWER_MIN` (FTM R-12) chỉ áp cho Lí, Hóa, Sinh của HSA, QDA.
- **Quy tắc MAPID** (`MapidRule`: `PRESENT`, `COUNT`, `ONLY_IN_GROUP`, `SOURCE`; `groupId` trống là cả môn) đúng bốn lựa chọn ở SRS mục 3. Quy tắc chỉ đếm theo MAPID, **không có chiều độ khó**; khi mục có `mapidMode`, máy chủ bỏ qua `topicQuotas` (nơi duy nhất có giao điểm MAPID × lớp × độ khó; mặc định tối đa 8 dòng, `ExamStructureValidator.DEFAULT_MAX_TOPIC_QUOTAS`).

**Câu hỏi và chấm đang có:**

- 8 loại câu (`questionbank/spi/QuestionType.java:7–15`): một đáp án, nhiều đáp án, trả lời ngắn, điền khuyết, bộ câu hỏi, Đúng/Sai, ghép đôi, tự luận. Không có loại kéo thả.
- Ghép đôi (`MatchingBody`): mục trái, lựa chọn phải (được nhiều hơn trái), `reuseRight`. Học viên chọn trong ô chọn hoặc bấm trái rồi bấm phải (`packages/ui/src/question/matching.tsx`, `matchUi`). Chấm theo từng cặp (`ItemGrader.java:453–542`).
- Đúng/Sai: 2–8 mệnh đề; chấm theo từng mệnh đề hoặc theo bảng số ý đúng (`ItemGrader.java:344–436`). Cách chấm ghi ở từng câu. `expectedScoring` của nhóm không lọc nguồn, chỉ sinh cảnh báo (`SolverInputBuilder.java:528`).
- Trả lời ngắn: so khớp chính xác với danh sách đáp án đã khai sau khi chuẩn hóa khoảng trắng và hoa thường (`ItemGrader.java:241–261, 606–615`); có `answerFormat` (`INTEGER`, `DECIMAL`, `FRACTION`) và `inputHint`. "0,25" và "0.25" là hai đáp án khác nhau nếu chỉ khai một.
- Bộ câu hỏi: câu con có thân riêng, lớp, độ khó, MAPID riêng; không nhận chùm hay điền khuyết làm câu con. Chấm từng câu con rồi cộng (`ItemGrader.rollUpQuestionSet`).

**Lượt thi đang có:** `timing = PER_PART` nhiều phần đi lần lượt, phần đã đóng không mở lại (`AttemptNavigationPolicy.java:44`), hạn tính theo giờ máy chủ (`AttemptGuard.java:132`), học viên kết thúc phần sớm được (`finish-part-dialog.tsx`). Sinh đề thất bại thì lượt về `ABORTED` và trả lượt (LT mục 5.2). Số câu chạy suốt bài (BS mục 5). Kết quả có điểm theo phần và theo môn.

**Form theo môn sau `UNI-2915`:** bảng đăng ký theo cặp kỳ + môn chọn form Ma trận môn (MT) hoặc Danh sách dòng (DS); `mapidFlow` `HSA_RULES` (quy tắc ở mức môn) hoặc `ROW_RULES` (thêm quy tắc riêng ở từng dòng); độ khó của dòng nằm trong độ khó của môn (FTM R-16); Ngữ văn thêm, xóa dòng (FTM R-17, liệt kê 8 kỳ).

## 5. Thuật ngữ

| Thuật ngữ | Nghĩa ở đây |
|---|---|
| Mẫu luyện TSA | Bộ số liệu mặc định của SRS; giao diện gọi bằng tên này (SRS mục 1) |
| Phần | Tư duy Toán học, Tư duy Đọc hiểu, Tư duy Khoa học / Giải quyết vấn đề |
| Môn | Mục của phần: `TOAN`; `VAN` (phần Đọc hiểu, D-2); `LY`, `HOA`, `SINH` (phần Khoa học) |
| Dòng | Một nhóm lấy câu của môn, hiện ở form DS |
| Dòng vị trí | Dòng lấy đúng 1 câu cho một vị trí của mẫu, có dạng trả lời, lớp, độ khó, MAPID riêng |
| Câu đánh số | Câu đơn hoặc câu con của chùm; đơn vị đếm và đơn vị tính điểm. Ngữ liệu của chùm, mệnh đề Đúng/Sai, vị trí kéo thả không phải câu đánh số |
| Kéo thả | Câu Ghép đôi (`MATCHING`) trong bài TSA (D-3, Q-1) |
| Chấm trọn câu | Câu chỉ nhận đủ điểm khi mọi mệnh đề hoặc mọi vị trí đều đúng; còn lại 0 điểm |
| Điền đáp án định lượng | Câu trả lời ngắn có `answerFormat` là `INTEGER`, `DECIMAL` hoặc `FRACTION` (D-6) |
| Chùm trong khoảng | Dòng chùm khai số chùm từ a đến b và cỡ chùm từ c đến d câu con |
| Bắt buộc, Chỉ đối chiếu | Mức áp dụng `REQUIRED`, `REFERENCE` của một phân bố (FTM R-8) |

## 6. Yêu cầu

### R-1 Kỳ thi TSA trong danh mục và hồ sơ kỳ thi

- Nhóm `EXAM` có thêm giá trị hệ thống mã `TSA`, tên vi "Đánh giá tư duy ĐH Bách khoa Hà Nội (TSA)", tên en "HUST Thinking Skills Assessment (TSA)", đứng sau V-SAT. Mã bất biến; tên, mô tả, thứ tự sửa được như 9 giá trị hệ thống kia.
- Hồ sơ kỳ TSA: phạm vi `FULL`, `PART`, `SUBJECT`; mẫu theo kỳ (`KIND`); đồng hồ `PER_PART`; thang 100; không có thang tham chiếu; tính điểm `RAW`.
- Sau khi triển khai, môi trường nào cũng tạo được bài TSA mà không cần thao tác tay: giá trị danh mục và hồ sơ có sẵn. Hồ sơ đã được quản trị viên sửa trước đó thì giữ nguyên.
- Mọi danh sách mã kỳ viết cứng nêu ở mục 4 nhận `TSA`: bộ lọc và nhãn ở web quản trị, bảng đăng ký form, danh sách kỳ được dùng quy tắc MAPID ở máy chủ, danh sách dự phòng ở trang chủ học viên.
- Nguồn: SRS mục 1; mục 4 (hiện trạng).
- Áp cho: mọi vai trò đang thấy danh sách kỳ thi; không thêm mã quyền.
- Tiêu chí chấp nhận:
  - **AC-1** Cho môi trường vừa chạy migration, khi quản trị viên mở bước 1 tạo bài thi, thì danh sách kỳ thi có "Đánh giá tư duy ĐH Bách khoa Hà Nội (TSA)" và chọn được ba phạm vi: Đầy đủ, Theo phần, Theo môn.
  - **AC-2** *(Từ chối)* Khi sửa mã `TSA` hoặc xóa giá trị này ở màn Danh mục, thì máy chủ từ chối bằng đúng lỗi đang dùng cho 9 mã kỳ hệ thống; đổi tên hiển thị thì lưu được và tên mới hiện ở bước 1.
  - **AC-3** Trang chủ học viên, khi có một bài TSA đang bán, hiện TSA trong bộ lọc kỳ thi với tên theo ngôn ngữ đang chọn; khi không tải được bộ lọc, danh sách dự phòng vẫn có TSA.
  - **AC-4** *(Giới hạn)* Gửi `PUT /structure` có `mapidMode` cho bài TSA: được nhận. Gửi cho bài của một kỳ quản trị viên tự thêm: vẫn `MAPID_KIND_NOT_ALLOWED` như hôm nay.

### R-2 Bộ mẫu TSA

Chín mẫu chuẩn, đều `buildMode = STANDARD`, mặc định, công bố được, không khóa số câu (`fixed_counts`, `fixed_block_counts` đều tắt):

| Mã mẫu | Phạm vi | Phần / môn | Câu | Phút | Thang |
|---|---|---|---|---|---|
| `TSA_FULL` | `FULL` | Toán học → Đọc hiểu → Khoa học | 100 | 150 (60 + 30 + 60) | 100 |
| `TSA_PART_MATH` | `PART` | Tư duy Toán học | 40 | 60 | 40 |
| `TSA_PART_READING` | `PART` | Tư duy Đọc hiểu | 20 | 30 | 20 |
| `TSA_PART_SCIENCE` | `PART` | Tư duy Khoa học (Vật lí 14, Hóa học 13, Sinh học 13) | 40 | 60 | 40 |
| `TSA_SUBJECT_TOAN` | `SUBJECT` | Toán | 40 | để trống | 40 |
| `TSA_SUBJECT_VAN` | `SUBJECT` | Đọc hiểu | 20 | để trống | 20 |
| `TSA_SUBJECT_LY` | `SUBJECT` | Vật lí | 14 | để trống | 14 |
| `TSA_SUBJECT_HOA` | `SUBJECT` | Hóa học | 13 | để trống | 13 |
| `TSA_SUBJECT_SINH` | `SUBJECT` | Sinh học | 13 | để trống | 13 |

- Trong `TSA_FULL` và `TSA_PART_SCIENCE`, phần Khoa học có ba mục môn theo thứ tự Vật lí, Hóa học, Sinh học và **một** `durationMinutes` 60 ở cấp phần. Dải câu của bài FULL: Toán 1–40, Đọc hiểu 41–60, Vật lí 61–74, Hóa học 75–87, Sinh học 88–100. Bài theo phần, theo môn đánh số từ 1.
- Mọi nhóm của mẫu có 1 điểm mỗi câu đánh số; tổng điểm của phần bằng số câu của phần.
- Nội dung từng môn theo R-3 (Toán), R-4 (Đọc hiểu), R-5 (Khoa học). Mẫu `PART` và mẫu `FULL` dùng cùng nội dung môn. Mẫu `SUBJECT` của Toán nạp ở cách "Theo phân bổ tùy chỉnh" (R-3); mẫu `SUBJECT` của bốn môn còn lại dùng cùng nội dung môn như trong `FULL`.
- Mẫu `SUBJECT` không có thời lượng: quản trị viên nhập thời lượng ở bước 1 (R-8).
- Mẫu nạp bằng migration sinh từ một tệp nguồn `tsa.templates.mjs` qua `build.mjs`; `expected-totals.json` có đủ 9 mẫu.
- Nguồn: SRS mục 1, 4, 5, 6; `hqb.templates.mjs`.
- Tiêu chí chấp nhận:
  - **AC-5** (SRS AC01) Tạo bài TSA phạm vi Đầy đủ từ mẫu: tổng quan hiện 3 phần bắt buộc theo đúng thứ tự, 100 câu, 150 phút, 100 điểm; phần Khoa học có Vật lí 14, Hóa học 13, Sinh học 13 và một thời lượng 60 phút.
  - **AC-6** Với từng mẫu trong 9 mẫu, số câu, số phút và thang của bài vừa tạo khớp bảng trên; `expected-totals.json` có 9 mục `TSA_*` khớp bảng.
  - **AC-7** (SRS AC05, vế sau) Sau khi một bài TSA theo chủ đề đã bị sửa, tạo bài FULL mới từ `TSA_FULL` vẫn ra đúng cấu trúc mặc định ở AC-5: bài độc lập với mẫu và với bài khác.
  - **AC-8** *(Giới hạn)* Danh sách mẫu không có `TSA_REVIEW`. Ở bước 1, chọn TSA → Theo môn → Bài ôn: màn báo chưa có mẫu như mọi cặp chưa có mẫu hôm nay (`create-exam-scope-fields.tsx`, `noTemplate`) và không tạo được bài.

### R-3 Phần Tư duy Toán học: hai cách thiết lập

Môn `TOAN` của TSA mở form Danh sách dòng và có **một lựa chọn cách thiết lập** ở đầu môn:

- **Theo vị trí của mẫu** (mặc định ở `TSA_FULL`, `TSA_PART_MATH`). 40 dòng vị trí theo phụ lục A, đúng thứ tự. Mỗi dòng lấy 1 câu và mang: dạng trả lời, khối lớp (lớp 10, 11, 12, hoặc Tổng hợp theo D-4), độ khó, và nguồn MAPID của vị trí. Câu ở mỗi vị trí được chọn ngẫu nhiên trong các câu Sẵn sàng thỏa cả bốn điều kiện. Bảng tổng ở đầu môn (dạng 20/11/7/2, lớp 6/15/17/2, độ khó 4/17/14/5) là số **tính từ các dòng**, chỉ đọc. Thứ tự câu trong đề là thứ tự dòng; không trộn giữa các vị trí.
- **Theo phân bổ tùy chỉnh** (mặc định ở `TSA_SUBJECT_TOAN`). Quản trị viên tạo dòng theo dạng trả lời, nhập số câu từng dòng; thêm được chỉ tiêu lớp, độ khó ở mức môn và ở dòng (FTM R-16 áp dụng), và quy tắc MAPID (R-6). Mẫu `TSA_SUBJECT_TOAN` nạp bốn dòng: Một lựa chọn 20, Điền đáp án 11, Đúng/Sai 7, Kéo thả 2, kèm lớp 6/15/17/2 và độ khó 4/17/14/5 ở mức môn, mức Bắt buộc. Mỗi dòng có công tắc trộn câu trong dòng; thứ tự các dòng giữ nguyên.
- **Chuyển cách thiết lập.** Chuyển từ "Theo vị trí" sang "Tùy chỉnh": hộp xác nhận nêu "40 dòng vị trí và điều kiện của chúng sẽ được thay bằng 4 dòng theo dạng trả lời" (số thật của bài); đồng ý thì thay bằng bốn dòng có số câu bằng tổng theo dạng của các dòng vị trí đang có, giữ chỉ tiêu lớp và độ khó tính được ở mức môn. Chuyển ngược lại: hộp xác nhận liệt kê các dòng sẽ mất, đồng ý thì nạp lại 40 dòng của mẫu. Hủy thì không đổi gì. Không có trạng thái lẫn hai cách trong một môn.
- **Sửa dòng vị trí.** Quản trị viên sửa được dạng trả lời, lớp, độ khó, MAPID của từng dòng vị trí; thêm, nhân bản, xóa, đổi thứ tự dòng (R-9). Tổng ở đầu môn tính lại ngay.
- **Hai vị trí Tổng hợp (39, 40).** Tính vào tổng 40 và vào chỉ tiêu dạng, độ khó. Nhãn lớp của hai dòng này theo D-4. Câu để trống khối lớp không bao giờ được coi là Tổng hợp.
- **Giới hạn nhóm.** Phần Toán của TSA chứa được ít nhất 40 dòng; giới hạn 30 nhóm mỗi phần hiện có không được chặn việc lưu mẫu và bài TSA. Giới hạn mới của TSA: tối đa 60 dòng mỗi phần (D-8). Kỳ khác giữ 30.
- Nguồn: SRS mục 4, phụ lục A; AC02.
- Tiêu chí chấp nhận:
  - **AC-9** (SRS AC02) Bài từ `TSA_PART_MATH`: môn Toán hiện 40 dòng vị trí đúng phụ lục A; bảng tổng hiện dạng 20/11/7/2, lớp 6/15/17/2, độ khó 4/17/14/5; dòng 39 và 40 mang nhãn Tổng hợp.
  - **AC-10** (SRS AC02) Với ngân hàng có ít nhất hai câu Sẵn sàng thỏa điều kiện của vị trí 1, sinh đề hai lần với hạt giống khác nhau cho hai câu khác nhau ở vị trí 1; ở cả hai đề, câu tại mỗi vị trí thỏa đủ dạng, lớp, độ khó, MAPID của vị trí đó.
  - **AC-11** *(Thiếu nguồn)* Khi không có câu Sẵn sàng nào thỏa vị trí 26, kiểm tra trả một lỗi chặn trỏ đúng dòng 26 với thông điệp có đủ dạng, lớp, độ khó, chủ đề: "Toán học · Vị trí 26 cần câu kéo thả, lớp 12, mức Thông hiểu, chủ đề Hàm số. Chưa tìm được câu phù hợp." Hệ thống không bỏ điều kiện nào để sinh đủ đề.
  - **AC-12** Chuyển "Theo vị trí" sang "Tùy chỉnh" rồi đồng ý: môn còn 4 dòng 20/11/7/2, lớp 6/15/17/2 và độ khó 4/17/14/5 ở mức môn; bấm Hủy ở hộp xác nhận thì 40 dòng còn nguyên. Chuyển ngược lại rồi đồng ý: lại đủ 40 dòng của phụ lục A.
  - **AC-13** (SRS mục 4, ví dụ) Bài `TSA` → Theo môn → Toán: đặt mục tiêu 10 câu, quy tắc MAPID nguồn "Hàm số", ba dòng Một lựa chọn 6, Điền đáp án 3, Đúng/Sai 1: lưu được; đề sinh ra có đúng 10 câu đánh số 1–10, mọi câu thuộc MAPID đã chọn hoặc nút con; không có điều kiện vị trí nào của bài FULL.
  - **AC-14** Sửa độ khó của dòng vị trí 3 từ Vận dụng sang Thông hiểu: bảng tổng thành 4/18/13/5 ngay; lưu, tải lại vẫn vậy.
  - **AC-15** *(Giới hạn)* Lưu môn Toán TSA có 40 dòng: không có `EXAM_PATH_LIMIT_EXCEEDED`. Lưu 61 dòng: bị từ chối bằng `EXAM_PATH_LIMIT_EXCEEDED`. Bài HSA có 31 nhóm trong một phần: vẫn bị từ chối như hôm nay.

### R-4 Phần Tư duy Đọc hiểu: chùm theo vị trí câu con

Môn `VAN` của TSA mở form Danh sách dòng.

- **Mẫu 2 × 10.** Một dòng chùm: 2 bài đọc, mỗi bài 10 câu con, hai bài đọc khác nhau. Trong bài FULL, chùm 1 ở câu 41–50, chùm 2 ở câu 51–60. Mỗi vị trí câu con mang ba điều kiện, áp cho **từng chùm**:

  | Vị trí | Kỹ năng (nhãn) | Dạng trả lời | Độ khó |
  |---|---|---|---|
  | 1 | Ý chính, chủ đề của bài/đoạn | Một lựa chọn | Thông hiểu |
  | 2 | Thông tin chi tiết được nêu trực tiếp | Một lựa chọn | Nhận biết |
  | 3 | Thông tin chi tiết – nhận định đúng/sai | Đúng/Sai | Thông hiểu |
  | 4 | Nghĩa của từ/thuật ngữ trong ngữ cảnh | Một lựa chọn | Nhận biết |
  | 5 | Mục đích, chức năng của một đoạn/chi tiết | Một lựa chọn | Thông hiểu |
  | 6 | Cấu trúc lập luận, quan hệ giữa các ý | Một lựa chọn | Vận dụng |
  | 7 | Suy luận thông tin không nêu trực tiếp | Một lựa chọn | Vận dụng |
  | 8 | Đọc – so sánh số liệu, bảng biểu trong bài | Đúng/Sai | Vận dụng |
  | 9 | Thái độ, quan điểm của tác giả | Một lựa chọn | Thông hiểu |
  | 10 | Hoàn thành đoạn tóm tắt | Kéo thả | Vận dụng |

- **Điều kiện theo vị trí có thêm độ khó.** Điều kiện vị trí câu con nhận dạng trả lời, MAPID và độ khó. Một chùm trong ngân hàng chỉ được chọn khi câu con ở **đúng thứ tự** đã soạn thỏa điều kiện của vị trí tương ứng: chùm đủ 10 câu con nhưng câu thứ 10 không phải Ghép đôi thì bị loại.
- **Kỹ năng.** Mẫu ghi tên kỹ năng làm nhãn của vị trí. Kỹ năng chỉ thành điều kiện lọc khi vị trí được gắn MAPID (R-6); mẫu V1 không gắn (Q-3, phương án tạm A).
- **Tổng chỉ đọc** ở đầu môn, tính từ điều kiện vị trí: mỗi chùm 7 Một lựa chọn, 2 Đúng/Sai, 1 Kéo thả; toàn phần 14, 4, 2; độ khó 4 Nhận biết, 8 Thông hiểu, 8 Vận dụng. Không có chỉ tiêu khối lớp.
- **Nguồn bài đọc.** Dòng chùm có điều kiện nguồn theo quy tắc MAPID của dòng (R-6): mẫu đặt nguồn là nhánh "ĐGTD Bách Khoa" của cây Văn (phụ lục B). Ngữ liệu 800–1.200 chữ là hướng dẫn cho người soạn, hệ thống không kiểm độ dài.
- **Bài tùy chỉnh.** Quản trị viên thêm, nhân bản, xóa, đổi thứ tự dòng chùm (R-9); mỗi dòng chọn số bài đọc, cỡ cố định hoặc chùm trong khoảng (R-5), tổng câu con, điều kiện nguồn; bỏ được điều kiện vị trí. Ví dụ của SRS: 2 bài đọc, tổng 12 câu, cỡ linh hoạt.
- **Giữ nguyên chùm.** Đề lấy nguyên ngữ liệu và toàn bộ câu con hợp lệ, đúng thứ tự soạn, đúng đáp án; một ngữ liệu chỉ xuất hiện một lần trong một đề; mọi tham chiếu vào văn bản (số dòng, chỗ trống đánh số) giữ nguyên.
- Nguồn: SRS mục 3 ("Khi nguồn là chùm"), mục 5; AC03.
- Tiêu chí chấp nhận:
  - **AC-16** Bài từ `TSA_PART_READING`: môn hiện một dòng "2 bài đọc × 10 câu" và bảng 10 vị trí như trên; tổng hiện 14/4/2 và 4/8/8.
  - **AC-17** (SRS AC03) Ngân hàng có ba chùm 10 câu con, trong đó chùm C có câu thứ 10 là Một lựa chọn: đề sinh ra không bao giờ có chùm C. Chuyển một trong hai chùm còn lại về trạng thái chưa Sẵn sàng: kiểm tra báo lỗi chặn tại phần Đọc hiểu: "Đọc hiểu cần 2 bài đọc khác nhau × 10 câu con. Hiện có 1 chùm đáp ứng đủ ma trận kỹ năng."
  - **AC-18** Chùm có câu thứ 2 mức Thông hiểu (vị trí 2 đòi Nhận biết): bị loại; đổi độ khó câu con đó thành Nhận biết và đưa câu về Sẵn sàng: chùm được chọn.
  - **AC-19** Trong đề sinh ra, hai chùm là hai ngữ liệu khác nhau; mỗi ngữ liệu hiện một lần; 10 câu con của mỗi chùm liền nhau, đúng thứ tự soạn.
  - **AC-20** (SRS AC05) Bài Đọc hiểu tùy chỉnh: 2 bài đọc, chùm trong khoảng cỡ 5–7, tổng 12 câu, không điều kiện vị trí: lưu được; đề có đúng 2 chùm, tổng 12 câu đánh số 1–12.

### R-5 Phần Tư duy Khoa học: ba môn, chùm trong khoảng, chỉ tiêu "ít nhất N"

Ba môn `LY`, `HOA`, `SINH` của TSA mở form Danh sách dòng. Dưới mục Khoa học ở cây bên trái hiện ba môn; mở một môn chỉ sửa ma trận của môn đó.

- **Chỉ tiêu mức môn của mẫu** (Bắt buộc):

  | Môn | Câu | Lớp 10 / 11 / 12 | Nhận biết / Thông hiểu / Vận dụng |
  |---|---|---|---|
  | Vật lí | 14 | 5 / 5 / 4 | 3 / 5 / 6 |
  | Hóa học | 13 | 3 / 5 / 5 | 3 / 6 / 4 |
  | Sinh học | 13 | 3 / 3 / 7 | 3 / 6 / 4 |

- **Chùm trong khoảng (mới).** Dòng chùm khai được **số chùm** cố định hoặc từ a đến b, và **cỡ chùm** cố định hoặc từ c đến d câu con, cùng **tổng câu con** của dòng. Bộ sinh chọn số chùm và từng cỡ chùm sao cho tổng đúng bằng tổng câu con. Hai kiểu đang có (cỡ cố định, cỡ linh hoạt chỉ khai tổng) giữ nguyên nghĩa và dữ liệu. Giới hạn nhập: 1 ≤ a ≤ b ≤ 20; 2 ≤ c ≤ d ≤ 20; a × c ≤ tổng câu con ≤ b × d, sai thì lỗi tại ô và chặn lưu.
- **Mẫu của mỗi môn** (tạm theo Q-4, phương án A): một dòng chùm, số chùm 2–3, cỡ 3–5, tổng câu con bằng số câu của môn (Vật lí 14, Hóa học 13, Sinh học 13); không có dòng câu đơn. Quản trị viên thêm dòng câu đơn cho số vị trí còn lại khi giảm tổng câu con của chùm.
- **Chỉ tiêu "ít nhất N" theo dạng trả lời (mới).** Mỗi môn khai được, theo từng dạng trả lời, "Đúng N" hoặc "Ít nhất N", đếm trên **câu đánh số** của cả môn, gồm câu con của chùm. Mẫu đặt cho mỗi môn Khoa học: Điền đáp án định lượng, ít nhất 1. Câu điền của môn khác không bù được. Chỉ tiêu "Đúng N" đang có giữ nguyên nghĩa.
- **Kiểm tra khả thi đồng thời.** Kiểm tra phải trả lời câu "có tồn tại một đề thỏa cùng lúc" số chùm, cỡ chùm, tổng câu con, lớp, độ khó, chỉ tiêu dạng trả lời và quy tắc MAPID của môn, kể cả khi từng chỉ tiêu xét riêng đều đủ nguồn.
- **Ma trận chuyên đề × độ khó** (phụ lục B): mẫu nạp cho mỗi môn một bảng phân bổ theo chuyên đề và độ khó ở mức **Chỉ đối chiếu** (tạm theo Q-4, phương án A): hiện trong khối Phân bổ đối chiếu của môn với số mục tiêu của từng ô, và số thực tế của đề ở màn xem trước; không chặn sinh đề, không chặn công bố. Quản trị viên chuyển từng dòng chuyên đề sang Bắt buộc được; khi đó dòng tham gia kiểm tra khả thi. Bảng này phải dùng được **cùng lúc** với quy tắc MAPID của môn (hiện trạng: `topicQuotas` bị bỏ qua khi mục có `mapidMode`).
- **Một đồng hồ.** Ba môn dùng chung 60 phút của phần (R-11). Bài theo một môn Khoa học có thời lượng riêng do quản trị viên nhập (R-8).
- **Chùm liên môn:** ngoài phạm vi (Q-5). Chùm có nội dung liên môn vẫn nằm trong đúng một môn như mọi câu của ngân hàng.
- Nguồn: SRS mục 3, 6, phụ lục B; AC04.
- Tiêu chí chấp nhận:
  - **AC-21** Bài từ `TSA_PART_SCIENCE`: cây bên trái hiện Khoa học với ba môn; mỗi môn hiện chỉ tiêu lớp và độ khó đúng bảng trên, một dòng chùm "2–3 chùm × 3–5 câu, tổng n câu", và chỉ tiêu "Điền đáp án định lượng: ít nhất 1".
  - **AC-22** Vật lí 14 câu chỉ lấy chùm, ngân hàng chỉ có chùm cỡ 5, 5, 4 thỏa điều kiện: đề lấy đúng ba chùm đó, tổng 14. Ngân hàng chỉ có ba chùm cỡ 5 (không ghép ra 14 với 2–3 chùm cỡ 3–5): kiểm tra báo lỗi chặn tại Vật lí, nêu số chùm, cỡ chùm và tổng cần.
  - **AC-23** (SRS AC04) Khoa học đủ 40 câu theo lớp và độ khó, Vật lí có 3 câu điền định lượng, Hóa học không có câu nào: kiểm tra báo lỗi chặn trỏ môn Hóa học: "Hóa học có đủ 13 câu theo lớp, nhưng chưa ghép được đề có ít nhất 1 câu điền định lượng cùng các điều kiện chùm hiện tại." Vật lí và Sinh học không có lỗi này.
  - **AC-24** Một câu con dạng điền định lượng nằm trong chùm của Hóa học đủ để AC-23 hết lỗi; một câu trả lời ngắn không có `answerFormat` số thì không đủ.
  - **AC-25** *(Từ chối)* Nhập số chùm 2–3, cỡ 3–5, tổng câu con 16: lỗi tại ô tổng ("Tối đa 15 câu với 3 chùm × 5"), không gửi `PUT`. Gửi thẳng API cùng dữ liệu: máy chủ trả lỗi trường, cấu trúc đã lưu không đổi.
  - **AC-26** Bài HSA, V-ACT có chùm cỡ cố định hoặc cỡ linh hoạt lưu trước khi có "chùm trong khoảng": mở, lưu không sửa thì thân `PUT` giống bản đã nạp; đề sinh ra với cùng hạt giống không đổi.
  - **AC-27** Môn Vật lí của mẫu: khối Phân bổ đối chiếu hiện 11 dòng chuyên đề của phụ lục B với số Nhận biết / Thông hiểu / Vận dụng; đề thiếu câu "Động lượng" vẫn sinh và công bố được; chuyển dòng "Động lượng" sang Bắt buộc khi ngân hàng không có câu phù hợp: kiểm tra báo lỗi chặn tại dòng đó.
  - **AC-28** *(Giới hạn)* Bài HSA Lí vẫn chịu `SECTION_SET_COUNT_RANGE`, `SHORT_ANSWER_MIN` như hôm nay; bài TSA không bao giờ nhận hai mã đó (TSA dùng chỉ tiêu khai trong cấu trúc).

### R-6 Quy tắc MAPID cho TSA

- Năm môn của TSA dùng bộ chọn MAPID kiểu HSA với luồng `ROW_RULES` (quy tắc ở mức môn và quy tắc riêng của từng dòng), hai chế độ "Không giới hạn MAPID" và "Theo ma trận MAPID", bốn loại quy tắc (phải xuất hiện, số lượng Đúng N / Ít nhất N, chỉ xuất hiện ở nhóm này, chỉ lấy nguồn từ các MAPID). Nghĩa của từng loại, quy tắc ngân sách lồng nhau, mã `MAPID_RULE_CONFLICT` và các loại xung đột giữ nguyên như FTM R-5, R-18; một dòng là một nhóm.
- Cây chọn giới hạn trong cây kiến thức của môn. Một câu có nhiều MAPID chỉ đếm một lần trong cùng một chỉ tiêu. Câu con của chùm và câu chọn ngẫu nhiên đều tính vào số của phạm vi chứa nó.
- **Mẫu và ánh xạ.** Mẫu nạp nguồn MAPID của dòng theo cột "MAPID ứng viên" ở phụ lục A (Toán) và nguồn của dòng chùm Đọc hiểu ở phụ lục B. Ba môn Khoa học của mẫu ở chế độ "Không giới hạn MAPID"; chuyên đề của phụ lục B đi vào bảng đối chiếu (R-5). Bảng ánh xạ là **ứng viên, chờ chuyên môn xác nhận** (Q-3).
- **Chưa ánh xạ.** Dòng của mẫu mà tên chuyên đề chưa có MAPID hiện "Chờ mapping" ngay tại dòng. Hệ thống không tự bỏ điều kiện để sinh đủ đề: dòng vị trí "Chờ mapping" là lỗi chặn công bố tại đúng dòng đó cho tới khi quản trị viên gắn MAPID hoặc chủ động chọn "Không giới hạn MAPID" cho dòng.
- **Mã không còn tồn tại.** Môi trường mà một mã MAPID của mẫu không có trong danh mục: dòng đó hiện "Chờ mapping" như trên; việc nạp mẫu không lỗi.
- Nguồn: SRS mục 3, mục 9 (đoạn cuối); FTM R-5, R-18; quyết định 2026-11-26.
- Tiêu chí chấp nhận:
  - **AC-29** Môn Toán của bài TSA: màn sửa dòng vị trí 22 có bảng quy tắc MAPID riêng của dòng với nguồn `2D1`; cây chọn chỉ có nút của môn Toán.
  - **AC-30** Môn Toán "Tùy chỉnh": toàn môn "đúng 3 câu Hàm số", dòng Điền đáp án "ít nhất 2", dòng Đúng/Sai "ít nhất 2": ô số báo giới hạn ngay khi gõ theo quy tắc ngân sách lồng nhau, không lưu được; đổi toàn môn thành "ít nhất 3": lưu được, hiện "Đã đủ nhờ các nhóm".
  - **AC-31** Xóa (ngừng dùng) nút MAPID của vị trí 5 trong danh mục thử nghiệm rồi tạo bài từ mẫu: dòng 5 hiện "Chờ mapping"; kiểm tra toàn bài có một lỗi chặn trỏ dòng 5; chọn "Không giới hạn MAPID" cho dòng 5 thì lỗi hết.
  - **AC-32** Một câu gắn cả `2D1` và `2D4`, quy tắc toàn môn "đúng 1 câu thuộc `2D1` hoặc `2D4`": câu đó được đếm là 1.

### R-7 Dạng câu và chấm điểm của kỳ TSA

- **Điểm.** Mỗi câu đánh số tối đa 1 điểm; sai hoặc bỏ trống 0 điểm; không trừ điểm. Điểm phần bằng tổng điểm câu của phần; điểm bài FULL bằng tổng ba phần. Không quy đổi, không làm tròn ngoài cách đang có của `RAW`.
- **Bảng dạng câu của TSA:**

  | Dạng của SRS | Loại câu dùng | Cách chấm trong bài TSA |
  |---|---|---|
  | Một lựa chọn | `SINGLE_CHOICE`, mẫu đòi 4 phương án | Đúng phương án thì đủ điểm. Đảo phương án giữ ánh xạ như hôm nay |
  | Đúng/Sai nhiều ý | `TRUE_FALSE`, mẫu đòi 3 hoặc 4 mệnh đề | **Chấm trọn câu:** mọi mệnh đề đúng mới đủ điểm; sai hoặc bỏ trống một mệnh đề thì 0 |
  | Điền đáp án | `SHORT_ANSWER` | So khớp chính xác với các đáp án đã khai, như hôm nay. Chỉ nhận biến thể đã khai ("0,25" và "0.25" phải cùng được khai mới cùng đúng) |
  | Kéo thả | `MATCHING` (D-3) | **Chấm trọn câu:** mọi mục trái ghép đúng mới đủ điểm; sai hoặc bỏ trống một mục thì 0 |
  | Câu chùm | `QUESTION_SET` | Chấm từng câu con độc lập theo dạng của nó; ngữ liệu không có điểm |

- **Chấm trọn câu là quy tắc của kỳ, không phải của câu** (D-5). Trong bài TSA, mọi câu Đúng/Sai và Ghép đôi được chấm trọn câu, dù câu đó trong ngân hàng khai chấm theo từng mệnh đề, theo bảng, hay theo từng cặp. Cùng câu đó dùng ở kỳ khác vẫn chấm theo cách của kỳ đó. Kết quả của câu chấm trọn chỉ có ba trạng thái: đúng, sai, bỏ trống; không có "đúng một phần".
- **Loại câu ngoài bảng.** Nhóm của bài TSA lấy câu Nhiều đáp án, Điền khuyết, Tự luận vẫn được phép về dữ liệu (không cấm ở cấu trúc) và chấm theo cách chung đang có; mẫu TSA không dùng ba loại này.
- **Hiện cho quản trị viên và học viên.** Màn sửa dòng Đúng/Sai và Kéo thả của TSA ghi "Đúng trọn câu mới được điểm". Màn chuẩn bị và màn xem lại của học viên ghi cùng ý ở câu thuộc hai dạng này. Yêu cầu làm tròn của câu điền (`inputHint`) hiện ngay tại câu như hôm nay.
- **Phiên bản đã giao.** Lượt đã nộp giữ đáp án, điểm và cấu hình của phiên bản đề đã giao; công bố bản sửa không đổi kết quả cũ.
- Nguồn: SRS mục 7; AC07; `ItemGrader.java`, `GradingPolicies.java`.
- Tiêu chí chấp nhận:
  - **AC-33** (SRS AC07) Trong một lượt TSA: câu Đúng/Sai 4 mệnh đề trả lời đúng 3 nhận 0 điểm; câu kéo thả 4 vị trí sai 1 nhận 0 điểm; chùm 3 câu con đúng 2 nhận 2 điểm; mỗi câu đúng hết nhận 1 điểm.
  - **AC-34** Câu Đúng/Sai trong ngân hàng khai chấm theo từng mệnh đề (mỗi mệnh đề 0,25): dùng trong bài TSA, đúng 3 trên 4 nhận 0; chính câu đó trong bài THPTQG vẫn chấm theo cách của THPTQG như hôm nay.
  - **AC-35** Câu Đúng/Sai bỏ trống cả 4 mệnh đề: trạng thái bỏ trống, 0 điểm. Trả lời 3 mệnh đề đều đúng, bỏ trống 1: trạng thái sai, 0 điểm.
  - **AC-36** Câu điền có đáp án khai "0,25": học viên nhập "0,25" nhận 1 điểm; nhập "0.25" nhận 0 điểm; khai thêm "0.25" ở phiên bản câu mới thì lượt mới nhận 1 điểm, lượt cũ không đổi.
  - **AC-37** Bài FULL nộp với 30 câu Toán đúng, 12 câu Đọc hiểu đúng, 25 câu Khoa học đúng: kết quả hiện 67/100, điểm phần 30/40, 12/20, 25/40.
  - **AC-38** (SRS AC07, vế sau) Sau khi công bố bản sửa đổi đáp án một câu, mở lại kết quả của lượt đã nộp trước đó: điểm, đáp án đúng hiển thị và trạng thái từng câu không đổi.
  - **AC-39** *(Không đổi kỳ khác)* Bộ kiểm thử chấm điểm của 9 kỳ hiện có chạy lại cho cùng kết quả; câu Ghép đôi trong bài V-SAT vẫn chấm theo từng cặp.

### R-8 Phạm vi bài: đầy đủ, theo phần, theo môn hoặc chủ đề

- **Đầy đủ:** nạp ba phần theo thứ tự; Khoa học đủ ba môn.
- **Theo phần:** chọn Toán học, Đọc hiểu hoặc Khoa học; kế thừa cấu trúc, thời lượng và điểm của phần.
- **Theo môn hoặc chủ đề:** chọn một trong năm môn. "Theo chủ đề" là bài theo môn có quy tắc MAPID nguồn và chỉ tiêu riêng; không có phạm vi thứ tư. Quản trị viên đặt số câu, thời lượng, thang điểm của bài luyện.
- **Thời lượng riêng.** Bài `SUBJECT` của TSA bắt buộc có thời lượng do quản trị viên nhập ở bước 1; để trống thì lưu nháp được, công bố bị chặn với lỗi trỏ ô thời lượng.
- **Số liệu thực tế.** Khi số câu, thời gian hoặc điểm khác mẫu, phần giới thiệu của bài (bước 1, tổng quan, thẻ bài ở cổng học viên, màn chuẩn bị) hiện số của chính bài đó, không hiện số của mẫu.
- **Thang điểm.** Thang của bài khai ở bước 1 như mọi kỳ; tổng điểm các câu khác thang thì bước Kiểm tra báo lỗi chặn như hôm nay. Việc tự cộng thang khi thêm, xóa dòng Ngữ văn (FTM R-17) **không áp** cho TSA (D-7).
- **Đổi kỳ thi hoặc phạm vi của bài đã có cấu trúc.** Khi thay đổi làm mất một phần cấu hình, hộp xác nhận liệt kê các phần, môn bị thay thế; đồng ý mới thay. Đây là hành vi chung đang có ở bước 1; TSA không được bỏ qua nó.
- Nguồn: SRS mục 1 ("Phạm vi bài được phép tạo", "Căn cứ và cách gọi"), mục 2 ("Đổi phạm vi"); AC05.
- Tiêu chí chấp nhận:
  - **AC-40** Bài theo phần Đọc hiểu từ mẫu: 20 câu, 30 phút, 20 điểm; đề đánh số 1–20; học viên chỉ thấy một phần.
  - **AC-41** (SRS AC05) Bài theo môn Hóa học 13 câu, thời lượng nhập 20 phút, thang 13: thẻ bài và màn chuẩn bị hiện 13 câu, 20 phút, thang 13; đề chỉ có câu Hóa học, đánh số 1–13.
  - **AC-42** *(Từ chối)* Bài theo môn Sinh học chưa nhập thời lượng: công bố bị từ chối, lỗi dẫn tới ô thời lượng ở bước 1; xem trước vẫn mở được.
  - **AC-43** Bài FULL đang có cấu trúc đã sửa, đổi phạm vi sang Theo phần → Toán học: hộp xác nhận liệt kê "Tư duy Đọc hiểu" và "Tư duy Khoa học (Vật lí, Hóa học, Sinh học)" sẽ bị bỏ; Hủy thì bài không đổi.

### R-9 Thao tác trong bước Cấu trúc của bài TSA

- **Dòng.** Ở cả năm môn, quản trị viên thêm, sửa, nhân bản, xóa và đổi thứ tự dòng. Dòng nhân bản đứng ngay sau dòng gốc, sao mọi điều kiện của dòng gốc trừ quy tắc MAPID "chỉ xuất hiện ở nhóm này", có tên "<tên gốc> (bản sao)". Không xóa được dòng cuối cùng của môn. Số câu của môn là tổng các dòng; số câu của phần và của bài tính lại theo.
- **Áp dụng.** Màn sửa dòng có nút Áp dụng: bấm thì thay đổi vào bản đang soạn của bước (chưa gửi máy chủ); đóng mà không bấm thì bỏ thay đổi của hộp. Chuyển giữa các môn và các phần giữ mọi thay đổi đang soạn của bước.
- **Kiểm tra cấu trúc, Tiếp tục, Lưu nháp và thoát:** dùng nguyên hành vi chung của bước Cấu trúc đang có cho mọi kỳ (lưu rồi kiểm tra; một lần lưu cả bước; lỗi lưu thì giữ dữ liệu trên màn và cho thử lại). TSA không có đường lưu riêng (D-10).
- **Trạng thái hiện ở bước:** Đã lưu; Đủ số câu (tổng phân bổ khớp mục tiêu của từng môn, từng phần); Cấu trúc hợp lệ (mọi ràng buộc đang bật thỏa cùng lúc); Đủ điều kiện công bố (thêm nguồn câu, đáp án, thang điểm, thông tin bán). Bốn trạng thái này dùng thành phần và tên đang có; TSA chỉ thêm các lỗi mới của R-3 đến R-6 vào đúng nhóm.
- **Khớp form.** Mọi mẫu `TSA_*` và mọi bài tạo từ mẫu rồi sửa bằng form TSA mở đúng form của cặp, không rơi về màn mặc định (FTM R-2). Lưu không sửa thì thân `PUT /structure` giống bản đã nạp.
- Nguồn: SRS mục 2 ("Thao tác trong bước 2", "Trạng thái cần thể hiện"); AC06; FTM R-2, R-7, R-15.
- Tiêu chí chấp nhận:
  - **AC-44** (SRS AC06) Sửa độ khó một dòng Toán, chuyển sang Hóa học thêm một dòng câu đơn 1 câu (giảm chùm còn 12), bấm Kiểm tra cấu trúc: kết quả phản ánh cả hai thay đổi (Toán theo số mới, Hóa học "Đã phân bổ 13/13"); bấm Tiếp tục: đúng một lần lưu thành công rồi mới sang bước 3.
  - **AC-45** (SRS AC06) Cùng thao tác nhưng máy chủ trả lỗi khi lưu: người dùng ở lại bước 2, hai thay đổi vẫn hiện trên màn, có nút thử lại; thử lại thành công thì sang bước 3.
  - **AC-46** Nhân bản dòng chùm Vật lí: dòng mới đứng ngay sau, cùng số chùm, cỡ, điều kiện; môn hiện "Vượt 14 câu" (28/14) cho tới khi sửa số.
  - **AC-47** Mở từng mẫu trong 9 mẫu `TSA_*` rồi lưu không sửa: form của cặp được dùng (không có dòng chữ "đang dùng thiết lập đầy đủ"), thân `PUT` giống bản đã nạp.
  - **AC-48** *(Từ chối)* Xóa dòng duy nhất của môn Đọc hiểu: nút xóa tắt kèm lý do.

### R-10 Kiểm tra toàn bài, xem trước, công bố

Dùng nguyên luồng đang có của mọi kỳ (2B, FTM, BS mục 12); TSA thêm các kiểm tra của R-3 đến R-8 và các điều dưới đây.

- **Kiểm tra toàn bài** chạy trên bản đã lưu mới nhất và nguồn Sẵn sàng hiện tại; tách lỗi chặn và cảnh báo; mỗi lỗi chỉ rõ phần → môn → dòng (và vị trí câu con nếu có), mức thiếu hoặc vượt, và mở được đúng dòng để sửa. Số lỗi tổng khớp số lỗi chi tiết.
- **Xem trước** dùng cùng bộ sinh với lượt thật. Bài FULL có một đường thi qua ba phần; màn xem trước cho xem dải câu, đồng hồ từng phần, từng ngữ liệu và câu con, có nhãn "Đề xem trước"; chuyển giữa các phần giữ nguyên đề; "Sinh đề khác" tạo đề mới. Xem trước không trừ lượt, không tạo lịch sử học viên.
- **Thông tin bán.** Bài có cấu trúc sinh được đề nhưng thiếu thông tin bán (ví dụ chưa có giá): xem trước được; công bố bị chặn; màn hiện riêng "Cấu trúc hợp lệ" và "Thông tin bán còn n lỗi", lỗi dẫn tới đúng trường.
- **Công bố** kiểm lại cấu hình và nguồn tại thời điểm công bố; thay đổi cấu trúc hoặc nguồn sau lần kiểm tra làm kết quả kiểm tra cũ hết hiệu lực (như hôm nay). Một lần sinh thử thành công không thay cho kiểm tra bắt buộc.
- Nguồn: SRS mục 8; AC08.
- Tiêu chí chấp nhận:
  - **AC-49** (SRS AC08) Bài TSA FULL có nguồn hợp lệ, chưa nhập giá: xem trước mở được đề 100 câu có nhãn "Đề xem trước"; nút Công bố bị khóa và dẫn tới lỗi giá; số lượt làm và lịch sử của mọi học viên không đổi sau khi xem trước.
  - **AC-50** Ở màn xem trước bài FULL: chuyển Toán → Đọc hiểu → Khoa học rồi quay lại Toán thấy cùng các câu; bấm "Sinh đề khác" thì đề đổi.
  - **AC-51** Bài có 2 lỗi cấu trúc ở Toán và 1 lỗi ở Hóa học: bước 4 hiện "3 lỗi", danh sách có đúng 3 dòng; bấm từng dòng mở đúng môn và dòng.
  - **AC-52** *(Kết quả cũ)* Kiểm tra đạt, sau đó một câu của vị trí 26 bị chuyển khỏi trạng thái Sẵn sàng làm vị trí hết nguồn: công bố bị từ chối và yêu cầu kiểm tra lại.

### R-11 Học viên làm bài TSA trên web

- **Màn chuẩn bị** bài FULL hiện ba phần bắt buộc theo thứ tự, số câu và thời lượng từng phần, tổng 100 câu, 150 phút; ghi rõ phần đã đóng không quay lại được và hai dạng câu chấm trọn (R-7). Bài theo phần, theo môn hiện số của chính bài (R-8).
- **Bắt đầu.** Máy chủ kiểm quyền, lấy câu theo cấu hình đã công bố, cố định đề cho lượt. Không sinh được đề hoàn chỉnh: lượt không bị trừ, màn hiện lý do và nút thử lại; nhật ký vận hành ghi vị trí thiếu nguồn (phần, môn, dòng).
- **Lần lượt từng phần.** Toán 60 phút → Đọc hiểu 30 phút → Khoa học 60 phút. Hết giờ một phần: phần đó khóa, phần sau mở và đồng hồ của phần sau bắt đầu; hết giờ phần cuối: hệ thống nộp bài. Học viên kết thúc phần sớm được như HSA; thời gian dư không cộng sang phần sau (D-11). Phần đã đóng không mở lại, không sửa được câu trả lời.
- **Khoa học một đồng hồ.** Trong phần Khoa học, học viên đi lại tự do giữa câu của ba môn; không có đồng hồ riêng hay khóa riêng theo môn. Bảng câu hỏi chia nhóm theo môn với dải câu 61–74, 75–87, 88–100.
- **Khôi phục.** Tải lại trang, mất kết nối hoặc đổi thiết bị: lượt mở lại đúng đề ban đầu, câu trả lời đã lưu, phần hiện tại và thời gian còn lại theo giờ máy chủ.
- **Kết quả và xem lại.** Kết quả hiện tổng điểm trên thang của bài, điểm từng phần đã làm, và trong phần Khoa học điểm từng môn. Xem lại hiện từng câu với trạng thái đúng, sai, bỏ trống; câu chấm trọn không hiện điểm lẻ theo mệnh đề hay theo cặp.
- Mọi hành vi trên trừ câu chữ riêng của TSA là hành vi `PER_PART` nhiều phần đang có; yêu cầu này buộc TSA đi đúng đường đó, không có nhánh riêng theo mã kỳ ở trình làm bài.
- Nguồn: SRS mục 7 ("Sinh đề và thực hiện lượt thi"); AC09; LT, BS.
- Tiêu chí chấp nhận:
  - **AC-53** Màn chuẩn bị bài FULL hiện ba phần 40 câu · 60 phút, 20 câu · 30 phút, 40 câu · 60 phút và hai câu ghi chú trên, ở cả vi và en.
  - **AC-54** (SRS AC09) Đồng hồ phần Toán về 0: câu trả lời Toán đã lưu được giữ, phần Toán khóa, phần Đọc hiểu mở với đồng hồ 30 phút; gọi API lưu câu trả lời cho một câu Toán sau đó bị từ chối.
  - **AC-55** (SRS AC09) Mất kết nối ngay sau khi chuyển sang Đọc hiểu, 5 phút sau mở lại trên thiết bị khác: vào đúng phần Đọc hiểu, đồng hồ còn 25 phút (theo máy chủ), đề và câu trả lời đã lưu như cũ.
  - **AC-56** Ở phần Khoa học, học viên trả lời câu 90 (Sinh học) rồi quay lại câu 62 (Vật lí) sửa được; đồng hồ là một, đếm từ 60 phút.
  - **AC-57** *(Sinh đề thất bại)* Bài đã công bố mà nguồn của một vị trí bị rút hết trước khi học viên bắt đầu: bắt đầu thất bại, số lượt còn lại của học viên không đổi, màn hiện lý do và nút thử lại.
  - **AC-58** Kết quả bài FULL hiện tổng điểm, ba điểm phần và ba điểm môn của Khoa học; tổng ba môn bằng điểm phần Khoa học.
  - **AC-59** Hết giờ phần Khoa học: bài tự nộp, kết quả có ngay (không có câu chờ chấm tay).

### R-12 App Android, iOS và hợp đồng mobile

- TSA không thêm loại câu hỏi, không thêm trường bắt buộc, không đổi nghĩa trường nào trong các phản hồi mà app dùng. Tên kỳ lấy từ máy chủ.
- App đã phát hành (bản khung xác thực, `UNI-2785`) không có màn kỳ thi nên không bị ảnh hưởng.
- Với app đang làm theo `UNI-2820`: bài TSA hiện và làm được bằng đúng các màn của bài `PER_PART` nhiều phần và 5 loại câu đang có. Ghi chú "Đúng trọn câu mới được điểm" đi theo dữ liệu máy chủ trả (trường tùy chọn mới), app chưa đọc trường này vẫn chạy đúng, chỉ thiếu dòng ghi chú.
- Nếu `contracts/mobile/**` có fixture liệt kê kỳ thi vào lúc làm TSA thì thêm một fixture TSA; không sửa fixture đang có.
- Nguồn: mục 4 (App); `docs/specs/2026-11-26-app-hoc-vien-cong-thi.md`.
- Tiêu chí chấp nhận:
  - **AC-60** So `contracts/mobile/openapi-mobile.json` trước và sau TSA: không trường nào bị bỏ hay đổi kiểu, không trường bắt buộc mới, không giá trị enum loại câu mới.
  - **AC-61** Phản hồi danh sách bài, trạng thái lượt và kết quả của một bài TSA qua được bộ kiểm lược đồ của hợp đồng mobile đang có (đúng lược đồ dùng cho bài HSA).

### R-13 Chuỗi hiển thị và tài liệu

- Mọi chuỗi mới có ở cả `vi.json` và `en.json` của web quản trị, web học viên, `packages/ui`, và ở `messages.properties`, `messages_vi.properties`, `messages_en.properties` của máy chủ. Không có nhãn lẫn hai ngôn ngữ trên một màn.
- Tên gọi cố định: "Mẫu luyện TSA"; ba phần "Tư duy Toán học", "Tư duy Đọc hiểu", "Tư duy Khoa học" (en: "Mathematical Thinking", "Reading Comprehension", "Scientific Thinking"); dạng "Kéo thả" (en "Drag and drop") là nhãn của câu Ghép đôi trong bài TSA.
- Thông điệp lỗi mẫu của SRS mục 8 dùng đúng cấu trúc "phần · vị trí/dòng + điều cần + điều đang có" (AC-11, AC-17, AC-23).
- Cập nhật `PRD.md`, `ARCHITECTURE.md`, `DESIGN.md` (mục 5.14) và BE spec ở những chỗ ghi 9 kỳ thi, danh sách mã kỳ, mã lỗi mới.
- Tiêu chí chấp nhận:
  - **AC-62** Kiểm thử so khóa: mọi khóa i18n thêm cho TSA có ở cả hai tệp ngôn ngữ của từng ứng dụng.
  - **AC-63** Đổi ngôn ngữ sang English ở bước Cấu trúc của bài TSA, màn chuẩn bị, làm bài, kết quả: không còn chuỗi tiếng Việt nào trừ nội dung câu hỏi và tên do quản trị viên nhập; kiểm ở cả giao diện sáng và tối.

### Ánh xạ tiêu chí của SRS

| SRS | Tiêu chí của đặc tả | Ghi chú |
|---|---|---|
| AC01 | AC-5, AC-6 | |
| AC02 | AC-9, AC-10, AC-11 | "Sau khi nguồn đã ánh xạ": theo phụ lục A, chờ xác nhận (Q-3); nhãn Tổng hợp theo Q-2 |
| AC03 | AC-17, AC-18, AC-19 | |
| AC04 | AC-23, AC-24 | |
| AC05 | AC-7, AC-13, AC-20, AC-41 | |
| AC06 | AC-44, AC-45 | Theo hành vi lưu chung đang có (D-10) |
| AC07 | AC-33, AC-34, AC-35, AC-38 | |
| AC08 | AC-49 | |
| AC09 | AC-54, AC-55 | |
| AC10 | — | Hoãn: chùm liên môn ngoài phạm vi (Q-5) |

## 7. Ảnh hưởng tới phần đang có

| Phần bị ảnh hưởng | Ở đâu | Thay đổi | Yêu cầu |
|---|---|---|---|
| Danh mục `EXAM` | migration mới dưới `db/migration/catalog/` | Thêm giá trị hệ thống `TSA` | R-1 |
| Hồ sơ kỳ thi | migration mới dưới `db/migration/exam/`; `db/devdata/R__seed_exam_dev_data.sql` | Thêm hồ sơ TSA | R-1 |
| Mẫu đề | `backend/src/test/resources/templates/tsa.templates.mjs` (mới), `build.mjs`, `expected-totals.json`, migration mẫu mới | 9 mẫu `TSA_*` | R-2 |
| Giới hạn 30 nhóm mỗi phần | `exam/domain/ExamStructureValidator.java:120` | Bài TSA: 60; kỳ khác giữ 30 | R-3 |
| Mô hình nhóm lấy câu | `exam/domain/QuestionBlock.java`, `ChildCondition.java`, `AnswerQuota(s).java`; OpenAPI; `packages/api-client` | Trường tùy chọn mới: khoảng số chùm và cỡ chùm; độ khó theo vị trí câu con; kiểu so sánh "ít nhất" của chỉ tiêu dạng trả lời; dấu "dòng vị trí" và cách thiết lập của môn | R-3, R-4, R-5 |
| Luật kiểm tra cấu trúc và nguồn | `exam/application/ExamCheckRules.java`, `ExamCheckSources.java`, `DefaultExamChecker.java`, `ExamCheckPathPresenter.java` | Luật và thông điệp mới của R-3 đến R-6; kiểm tra khả thi đồng thời | R-3 đến R-6, R-10 |
| Bộ sinh đề | `exam/application/SolverInputBuilder.java`, `exam/domain/solver/**` | Chùm trong khoảng; điều kiện vị trí câu con có độ khó; chỉ tiêu "ít nhất N" đếm cả câu con | R-4, R-5 |
| Bảng đối chiếu chuyên đề × độ khó dùng cùng `mapidMode` | `exam/application/MapidRuleCompiler.java`, nơi đọc `topicQuotas` | Bảng đối chiếu của TSA không bị bỏ qua khi môn có `mapidMode` | R-5 |
| Danh sách kỳ dùng quy tắc MAPID | `exam/application/ExamService.java:1315` | Thêm `TSA` | R-1, R-6 |
| Chính sách chấm theo kỳ | `attempt/domain/grading/GradingPolicies.java`, `GradingPolicy.java`, `ItemGrader.java`; `PreviewGradingService.java` | Kỳ TSA chấm trọn câu với Đúng/Sai và Ghép đôi, cả lượt thật và chấm thử ở xem trước | R-7 |
| Kết quả và xem lại | `attempt/application/AttemptResultService.java`, `AttemptSegmentResultBuilder.java`; `apps/web-student/src/features/attempt-result/`, `attempt-review/` | Câu chấm trọn không hiện điểm lẻ; điểm theo môn trong phần Khoa học | R-7, R-11 |
| Web quản trị: danh sách kỳ | `apps/web-admin/src/features/exams/types.ts:19`, `exam-list-view.tsx`, `exam-general-form.tsx`, `create-exam-overview.ts` | Nhận `TSA`; bước 1 cho ba phạm vi; không có bài ôn | R-1, R-2, R-8 |
| Web quản trị: form theo môn | `apps/web-admin/src/features/exams/subject-forms/registry.ts`, `fit.ts`, `row-editor.tsx`, `row-list-form.tsx`, `row-list-model.ts` | 5 cặp TSA dùng DS, `ROW_RULES`; cách thiết lập của Toán; bảng vị trí câu con; chùm trong khoảng; chỉ tiêu "ít nhất N"; nhân bản và đổi thứ tự dòng | R-3 đến R-6, R-9 |
| Web quản trị: ví dụ cách chấm | `apps/web-admin/src/features/exams/components/scoring-examples.tsx` | Thêm ghi chú chấm trọn câu cho TSA | R-7 |
| Web học viên | `apps/web-student/src/features/storefront/landing-sections.tsx:20–30`, `attempt-prepare/prepare-view.tsx`, `packages/ui/src/question/true-false.tsx`, `matching.tsx` | Danh sách dự phòng có `TSA`; ghi chú chấm trọn câu; nhãn "Kéo thả" | R-1, R-7, R-11 |
| Dữ liệu dev và E2E | `questionbank/devdata/PublishedQuestionPool.java`, `exam/devdata/**`, `resources/devdata/published-exam-set.json`, `e2e/tests/**` (`qa-nine-kinds.spec.ts`, `exam-preview-nine-kinds.spec.ts`) | Thêm nguồn câu và bài mẫu TSA; các bộ "chín kỳ" thành mười | R-2, R-10, R-11 |
| Hợp đồng mobile | `contracts/mobile/openapi-mobile.json`, `contracts/mobile/api/**` | Không đổi trường đang có; thêm fixture TSA khi đã có fixture kỳ thi | R-12 |
| Chuỗi và tài liệu | `apps/*/src/messages/{vi,en}.json`, `packages/ui/src/messages/ui-strings.ts`, `backend/src/main/resources/messages*.properties`, `PRD.md`, `ARCHITECTURE.md`, `DESIGN.md`, BE spec | Chuỗi mới; "9 kỳ" thành "10 kỳ" | R-13 |
| `UNI-2915` | `LiteratureScale.java`, FTM R-17 | TSA không vào danh sách tự cộng thang của Ngữ văn (D-7) | R-8 |

## 8. Dữ liệu và migration

- **Thêm, không sửa:** một migration danh mục (giá trị `TSA`), một migration hồ sơ kỳ (chèn nếu chưa có), một migration mẫu sinh từ `build.mjs`. Không sửa migration đã merge.
- **Tài liệu cấu trúc** (`jsonb`): chỉ thêm trường tùy chọn. Bài và mẫu của 9 kỳ không có các trường mới và giữ nguyên nghĩa (AC-26). Không migration dữ liệu bài thi.
- **Ngân hàng câu hỏi:** không đổi lược đồ. Người soạn gắn khối lớp Liên lớp cho câu "Tổng hợp" (D-4) bằng trường lớp đang có.
- **Lượt thi:** không đổi lược đồ. Cách chấm của lượt xác định theo mã kỳ đã chụp ở lượt, nên lượt của 9 kỳ kia không đổi.
- **Quay lui:** tắt bán và ngừng dùng các mẫu `TSA_*` (`active = false`) là đủ để không tạo thêm bài TSA; bài và lượt TSA đã có vẫn đọc được. Không cần xóa dữ liệu. Giá trị danh mục `TSA` không xóa khi đã có bài tham chiếu.
- **Bộ đệm:** thêm giá trị danh mục và mẫu phải làm mới bộ đệm danh mục tham chiếu (`ContentReferenceService`) như khi thêm H-SCA, V-SAT.

## 9. Yêu cầu phi chức năng

| Loại | Yêu cầu | Cách kiểm |
|---|---|---|
| Quyền | Không thêm mã quyền; mọi endpoint quản trị dùng lại vẫn có `@RequirePermission`; học viên chỉ đọc được đề của lượt mình | Kiểm thử 403 đang có chạy thêm cho bài TSA |
| Hiệu năng sinh đề | Sinh một đề TSA FULL (100 câu, 40 dòng vị trí, 5 chùm trở lên) xong trong hạn 30 giây đang có của bộ sinh (LT F5), trên bộ nguồn kiểm thử có ít nhất 5 câu ứng viên mỗi vị trí và 6 chùm mỗi môn; đo 20 hạt giống, lần chậm nhất dưới 10 giây | Kiểm thử tích hợp có đo thời gian |
| Hiệu năng kiểm tra | Kiểm tra toàn bài TSA FULL trên cùng bộ nguồn xong dưới 15 giây | Như trên |
| Tương thích | Bài, mẫu, lượt của 9 kỳ không đổi hành vi | AC-26, AC-28, AC-39 |
| Ngôn ngữ, giao diện | vi và en; sáng và tối; bốn trạng thái của mỗi màn mới | AC-62, AC-63; rà hình ở vòng QA |
| Tiếp cận | Bảng vị trí và ô khoảng dùng được bằng bàn phím, có nhãn cho trình đọc màn hình, theo mức đang áp cho form DS | Kiểm thử bàn phím như `keyboard-a11y.test.tsx` |

## 10. Quyết định

| Mã | Quyết định | Ai, khi nào | Lời hoặc căn cứ | Thay |
|---|---|---|---|---|
| D-1 | Viết đặc tả TSA ngay; reviewer là Codex `gpt-6.2-astra` effort high | M.Trường, 2026-11-30 | "viết spec TSA luôn đi, vòng review spec/plan thì dùng codex / custom / astra 6.2 high" | — |
| D-2 | Phần Đọc hiểu dùng mã môn `VAN` | Tác giả, 2026-11-30, chờ G1 | Cây MAPID của Văn đã có nhánh "ĐGTD Bách Khoa"; HSA cũng dùng `VAN` cho phần ngôn ngữ; không thêm mã môn | — |
| D-3 | "Kéo thả" của TSA là câu Ghép đôi đang có; không thêm loại câu | Tác giả, 2026-11-30, **tạm, chờ Q-1** | SRS mục 7 cho dùng "tương tác đã hỗ trợ tương ứng với ghép cặp…"; thêm loại câu đụng cả ba nền tảng | — |
| D-4 | "Tổng hợp" của Toán là khối lớp Liên lớp (`GRADE_MIXED`) | Tác giả, 2026-11-30, **tạm, chờ Q-2** | Giá trị đã có trong danh mục; giữ đúng bảng lớp 6/15/17/2 của SRS | — |
| D-5 | Chấm trọn câu là quy tắc của kỳ TSA, áp cho mọi câu Đúng/Sai và Ghép đôi trong bài TSA, không phụ thuộc cách chấm ghi ở câu | Tác giả, 2026-11-30, chờ G1 | SRS mục 7 "theo mẫu TSA"; `expectedScoring` của nhóm không lọc nguồn nên không ép được bằng dữ liệu câu; H-SCA đã có tiền lệ chính sách theo kỳ | — |
| D-6 | "Điền đáp án định lượng" là câu trả lời ngắn có `answerFormat` số | Tác giả, 2026-11-30, chờ G1 | Trường đã có; câu không khai kiểu nhập không chứng minh được là định lượng | — |
| D-7 | TSA không tự cộng thang điểm khi thêm, xóa dòng; thang khai ở bước 1 | Tác giả, 2026-11-30, chờ G1 | FTM R-17 liệt kê 8 kỳ theo quyết định ES-D-4, không có TSA; SRS để quản trị viên "đặt … thang điểm của bài luyện" | — |
| D-8 | Giới hạn nhóm mỗi phần của bài TSA là 60 | Tác giả, 2026-11-30, chờ G1 | Cần ít nhất 40; để dư cho bài tùy chỉnh; giới hạn tồn tại để chặn cấu trúc quá lớn | — |
| D-9 | Form TSA nhập theo số câu, không nhập theo tỷ lệ | Tác giả, 2026-11-30, chờ G1 | SRS mục 3: "Mẫu TSA nạp trực tiếp số nguyên"; nhập % là tùy chọn của SRS, bỏ ở V1 để form gọn | — |
| D-10 | Bước Cấu trúc của TSA dùng hành vi lưu chung đang có (lưu rồi kiểm tra) | Tác giả, 2026-11-30, chờ G1 | SRS mục 2 tả "kiểm tra cả dữ liệu chưa lưu"; kết quả quan sát được của AC06 vẫn đạt; đổi cách lưu cho riêng một kỳ là rủi ro không cần | — |
| D-11 | Học viên kết thúc phần sớm được; thời gian dư không cộng sang phần sau | Tác giả, 2026-11-30, chờ G1 | Hành vi `PER_PART` nhiều phần đang có của HSA; SRS không cấm | — |

## 11. Giả định cần xác nhận

| Giả định | Vì sao coi là an toàn | Đã xác nhận |
|---|---|---|
| Tên kỳ: vi "Đánh giá tư duy ĐH Bách khoa Hà Nội (TSA)", en "HUST Thinking Skills Assessment (TSA)" | Theo cách đặt tên 9 kỳ kia; sửa được ở Danh mục | Chưa |
| Tên en của ba phần ở R-13 | Dịch sát; sửa trong tệp ngôn ngữ | Chưa |
| Mẫu Đúng/Sai của TSA nhận câu 3 hoặc 4 mệnh đề; Một lựa chọn đúng 4 phương án | SRS mục 7 | Chưa |
| Bài `SUBJECT` của TSA không có thời lượng mặc định (không chia tỷ lệ từ 60 phút) | SRS: "quản trị viên xác nhận thời lượng riêng" | Chưa |
| Bài ôn TSA không thuộc đợt này | SRS không nhắc; migration hiện chỉ có mẫu `*_REVIEW` cho THPTQG, V-ACT, H-SCA, V-SAT | Chưa |
| Độ dài ngữ liệu 800–1.200 chữ không kiểm bằng máy | SRS ghi "tham khảo" | Chưa |
| D-2, D-5 đến D-11 | Xem cột căn cứ ở mục 10 | Chưa |

## 12. Câu hỏi mở

Đã gửi M.Trường qua Orchestrator ngày 2026-11-30 (lô 1). Đặc tả tạm theo phương án đề nghị; câu trả lời khác thì sửa các mục ở cột "Chặn".

| Mã | Câu hỏi | Đề nghị (đang tạm dùng) | Người trả lời | Chặn |
|---|---|---|---|---|
| Q-1 | Kéo thả dùng câu Ghép đôi đang có (học viên chọn hoặc bấm, không kéo), hay thêm loại câu kéo thả thật | Dùng Ghép đôi, chấm trọn câu; kéo thật là việc riêng về sau | M.Trường | R-7, R-4 (vị trí 10), R-12, AC-33 |
| Q-2 | "Tổng hợp" ở vị trí 39–40 là khối lớp Liên lớp của câu, hay chỉ là nhóm MAPID (câu vẫn lớp 12, bảng lớp thành 6/15/19/0) | Liên lớp | M.Trường, BA | R-3, AC-9 |
| Q-3 | Bảng ánh xạ chuyên đề, kỹ năng → MAPID: dùng bảng ứng viên cấp chương của phụ lục A, B và để kỹ năng đọc là nhãn cho tới khi chuyên môn thêm 10 nút; hay chờ bảng của chuyên môn; hay chặn công bố Đọc hiểu cho tới khi có nút kỹ năng | Dùng bảng ứng viên, kỹ năng là nhãn | M.Trường, chuyên môn | R-4 (kỹ năng), R-6, phụ lục A, B, AC-29, AC-31 |
| Q-4 | Mẫu Khoa học: (a) mặc định 3 chùm cỡ 3–5 phủ cả môn, hay con số khác của chuyên môn; (b) phụ lục B là Chỉ đối chiếu hay Bắt buộc | (a) một dòng chùm 2–3 × 3–5 phủ cả môn; (b) Chỉ đối chiếu | M.Trường, chuyên môn | R-5, AC-21, AC-22, AC-27 |
| Q-5 | Chùm liên môn: hoãn, hay làm công tắc và nhãn môn liên quan theo phương án V1 của SRS | Hoãn; AC10 của SRS không nghiệm thu ở đợt này | M.Trường | Phạm vi mục 3; nếu làm thì thêm một yêu cầu mới |

## Phụ lục A. Ma trận 40 vị trí Toán học và MAPID ứng viên

Cột 1–6 chép từ SRS phụ lục A. Cột "MAPID ứng viên" là kết quả thử nghiệm 1 (nút cấp chương trùng tên hoặc nội dung trong cây đã nạp); chuyên môn xác nhận và có thể thu hẹp xuống nút cấp 2–3 theo cột "Nội dung chọn câu" (Q-3). TN = một lựa chọn, Đ/S = đúng/sai, Điền = điền đáp án, KT = kéo thả; NB, TH, VD, VDC = Nhận biết, Thông hiểu, Vận dụng, Vận dụng cao.

| Câu | Chuyên đề | Lớp | Nội dung chọn câu | Dạng | Mức | MAPID ứng viên |
|---|---|---|---|---|---|---|
| 1 | Mệnh đề – Tập hợp | 10 | Tập hợp, phép toán tập hợp | TN | NB | `0D1` |
| 2 | BPT – Hệ BPT | 10 | Bất phương trình bậc hai, dấu tam thức | TN | TH | `0D7` |
| 3 | Hệ thức lượng | 10 | Bài toán thực tế hệ thức lượng trong tam giác | Điền | VD | `0H4` |
| 4 | Vectơ | 10 | Phép toán vectơ, tích vô hướng | TN | TH | `0H5` |
| 5 | Hình Oxy | 10 | Đường thẳng – đường tròn | Đ/S | VD | `0H9` |
| 6 | Tổ hợp – Đếm | 10 | Quy tắc đếm, hoán vị, chỉnh hợp, tổ hợp | Điền | TH | `0D8` |
| 7 | Lượng giác | 11 | Công thức lượng giác | TN | NB | `1D1` |
| 8 | Lượng giác | 11 | Phương trình lượng giác | TN | TH | `1D1` |
| 9 | Lượng giác | 11 | Mô hình thực tế hàm lượng giác | Điền | VD | `1D1` |
| 10 | Dãy số – Cấp số | 11 | Bài toán thực tế cấp số cộng | Điền | TH | `1D2` |
| 11 | Dãy số – Cấp số | 11 | Cấp số nhân | TN | TH | `1D2` |
| 12 | Giới hạn | 11 | Giới hạn dãy số, hàm số | TN | TH | `1D3` |
| 13 | Giới hạn | 11 | Hàm số liên tục | Đ/S | TH | `1D3` |
| 14 | Mũ – Loga | 11 | Tính chất lũy thừa, logarit | TN | NB | `1D6` |
| 15 | Mũ – Loga | 11 | Phương trình, bất phương trình mũ – logarit | TN | TH | `1D6` |
| 16 | Mũ – Loga | 11 | Thực tế: lãi suất, tăng trưởng, phân rã | Điền | VD | `1D6` |
| 17 | Đạo hàm | 11 | Ý nghĩa vật lí của đạo hàm | Điền | VD | `1D7` |
| 18 | Quan hệ vuông góc | 11 | Góc giữa đường thẳng và mặt phẳng | TN | TH | `1H8` |
| 19 | Quan hệ vuông góc | 11 | Khoảng cách | TN | VD | `1H8` |
| 20 | Thống kê | 11 | Số đặc trưng mẫu số liệu ghép nhóm | Đ/S | TH | `1D5` |
| 21 | Xác suất | 11 | Xác suất cổ điển, quy tắc cộng – nhân | Điền | VD | `1D9` |
| 22 | Hàm số | 12 | Tính đơn điệu | TN | TH | `2D1` |
| 23 | Hàm số | 12 | Cực trị | Đ/S | TH | `2D1` |
| 24 | Hàm số | 12 | GTLN – GTNN, bài toán tối ưu thực tế | Điền | VD | `2D1` |
| 25 | Hàm số | 12 | Tiệm cận | TN | NB | `2D1` |
| 26 | Hàm số | 12 | Đọc đồ thị, bảng biến thiên | KT | TH | `2D1` |
| 27 | Hàm số | 12 | Tương giao đồ thị có tham số m | TN | VDC | `2D1` |
| 28 | Nguyên hàm – Tích phân | 12 | Công thức nguyên hàm | TN | TH | `2D4` |
| 29 | Nguyên hàm – Tích phân | 12 | Tính chất và cách tính tích phân | Đ/S | VD | `2D4` |
| 30 | Nguyên hàm – Tích phân | 12 | Ứng dụng tính diện tích, thể tích | Điền | VD | `2D4` |
| 31 | Nguyên hàm – Tích phân | 12 | Bài toán chuyển động | TN | VD | `2D4` |
| 32 | Hình Oxyz | 12 | Vectơ và tọa độ trong không gian | TN | TH | `2H2` |
| 33 | Hình Oxyz | 12 | Phương trình mặt phẳng, đường thẳng | Đ/S | VD | `2H5` |
| 34 | Hình Oxyz | 12 | Mặt cầu | TN | VD | `2H5` |
| 35 | Hình Oxyz | 12 | Bài toán thực tế trong không gian | Điền | VDC | `2H2`, `2H5` |
| 36 | Thống kê | 12 | Độ phân tán: khoảng tứ phân vị, phương sai, độ lệch chuẩn | TN | TH | `2D3` |
| 37 | Xác suất có điều kiện | 12 | Xác suất có điều kiện | Đ/S | VD | `TOAN12-152` |
| 38 | Xác suất có điều kiện | 12 | Xác suất toàn phần, công thức Bayes | KT | VDC | `TOAN12-152` |
| 39 | Tư duy logic | Tổng hợp | Suy luận logic, bài toán số học | Điền | VDC | `TOAN12-213`, `TOAN12-13145` |
| 40 | Bài toán tổng hợp | Tổng hợp | Mô hình hóa – tối ưu nhiều bước | TN | VDC | `TOAN12-204` |

## Phụ lục B. Đọc hiểu và Khoa học: nguồn và ma trận chuyên đề

**Đọc hiểu.** Nguồn của dòng chùm: nhánh `VAN12-13282` "ĐGTD Bách Khoa" (các nút con `VAN12-13283` Văn bản khoa học – kỹ thuật, `VAN12-13284` Văn bản văn học – báo chí, `VAN12-13285` Văn bản khoa học xã hội). Mười kỹ năng theo vị trí chưa có nút (Q-3).

**Khoa học.** Số câu theo Nhận biết / Thông hiểu / Vận dụng chép từ SRS phụ lục B; "–" là 0. Cột MAPID là ứng viên cấp chương, chờ xác nhận (Q-3).

| Môn | Lớp | Chuyên đề | NB | TH | VD | Tổng | MAPID ứng viên |
|---|---|---|---|---|---|---|---|
| Vật lí | 10 | Động học (chuyển động thẳng, ném) | 1 | 1 | – | 2 | `LY10-3994` |
| Vật lí | 10 | Động lực học, các lực cơ học | – | 1 | – | 1 | `LY10-4040` |
| Vật lí | 10 | Năng lượng, công, công suất | – | – | 1 | 1 | `LY10-4086` |
| Vật lí | 10 | Động lượng | – | – | 1 | 1 | `LY10-4104` |
| Vật lí | 11 | Dao động | – | 1 | – | 1 | `LY11-2342` |
| Vật lí | 11 | Sóng | 1 | – | – | 1 | `LY11-2381` |
| Vật lí | 11 | Điện trường | – | – | 1 | 1 | `LY11-2413` |
| Vật lí | 11 | Dòng điện, mạch điện | – | 1 | 1 | 2 | `LY11-2449` |
| Vật lí | 12 | Vật lí nhiệt, khí lí tưởng | 1 | – | 1 | 2 | `LY12-834`, `LY12-851` |
| Vật lí | 12 | Từ trường, cảm ứng điện từ | – | – | 1 | 1 | `LY12-868` |
| Vật lí | 12 | Vật lí hạt nhân, phóng xạ | – | 1 | – | 1 | `LY12-895` |
| Hóa học | 10 | Cấu tạo nguyên tử, bảng tuần hoàn | 1 | – | – | 1 | `HOA10-12911`, `HOA10-12923` |
| Hóa học | 10 | Năng lượng hóa học | – | 1 | – | 1 | `HOA10-12959` |
| Hóa học | 10 | Tốc độ phản ứng | – | – | 1 | 1 | `HOA10-12965` |
| Hóa học | 11 | Cân bằng hóa học | – | 1 | – | 1 | `HOA11-2483` |
| Hóa học | 11 | Nitrogen, sulfur | 1 | – | – | 1 | `HOA11-2496` |
| Hóa học | 11 | Đại cương hóa hữu cơ, hydrocarbon | – | 1 | – | 1 | `HOA11-2534`, `HOA11-2552` |
| Hóa học | 11 | Dẫn xuất halogen, alcohol, phenol | – | – | 1 | 1 | `HOA11-2576` |
| Hóa học | 11 | Hợp chất carbonyl, carboxylic acid | – | 1 | – | 1 | `HOA11-2595` |
| Hóa học | 12 | Ester – lipid | – | – | 1 | 1 | `HOA12-943` |
| Hóa học | 12 | Carbohydrate | 1 | – | – | 1 | `HOA12-961` |
| Hóa học | 12 | Hợp chất chứa nitrogen, polymer | – | 1 | – | 1 | `HOA12-980`, `HOA12-1003` |
| Hóa học | 12 | Pin điện, điện phân | – | – | 1 | 1 | `HOA12-1024`, `HOA12-1033` |
| Hóa học | 12 | Kim loại | – | 1 | – | 1 | `HOA12-1040` |
| Sinh học | 10 | Cấu trúc tế bào | 1 | – | – | 1 | `SINH10-4223` |
| Sinh học | 10 | Trao đổi chất, enzyme | – | 1 | – | 1 | `SINH10-4237` |
| Sinh học | 10 | Vi sinh vật | – | – | 1 | 1 | `SINH10-4256` |
| Sinh học | 11 | Trao đổi chất ở thực vật | – | 1 | – | 1 | `SINH11-12819` |
| Sinh học | 11 | Trao đổi chất ở động vật | – | 1 | – | 1 | `SINH11-12819` |
| Sinh học | 11 | Cảm ứng, sinh trưởng và phát triển | 1 | – | – | 1 | `SINH11-12866`, `SINH11-12882` |
| Sinh học | 12 | Di truyền phân tử | 1 | 1 | – | 2 | `SINH12-1144` |
| Sinh học | 12 | Di truyền nhiễm sắc thể, quy luật di truyền | – | 1 | 1 | 2 | `SINH12-1164` |
| Sinh học | 12 | Di truyền quần thể | – | – | 1 | 1 | `SINH12-1197` |
| Sinh học | 12 | Tiến hóa | – | 1 | – | 1 | `SINH12-1203` |
| Sinh học | 12 | Sinh thái học | – | – | 1 | 1 | `SINH12-1225`, `SINH12-1239` |

Hai dòng "Trao đổi chất ở thực vật" và "ở động vật" của Sinh học 11 cùng trỏ một nút cấp chương; phân biệt hai dòng cần nút cấp 2, việc của chuyên môn (Q-3).

## Nhật ký review

| Vòng | Ngày | Reviewer | Chặn | Nên sửa | Nhỏ | Bác (kèm lý do) | Báo cáo |
|---|---|---|---|---|---|---|---|
