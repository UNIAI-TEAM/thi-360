# Dạng đề TSA (Đánh giá tư duy ĐH Bách khoa Hà Nội)

> **Ngày:** 2026-11-30 · **Issue:** UNI-2921 · **Gọi tắt:** TSA · **Phiên bản:** 8 (sau review vòng 7, có quyết định Q-1 đến Q-11) · **Tác giả:** Claude (phiên `TSA-SPEC`) · **Người review:** Codex `gpt-6.2-astra`, effort high
>
> **Quan hệ với tài liệu khác:** TSA là dạng đề thứ 10. Đặc tả này viết trên nền `develop` sau khi `UNI-2915` vào (phụ lục mục 13 của `docs/specs/2026-11-19-form-theo-mon.md`, gọi tắt FTM). Mô hình cấu trúc đề, bộ sinh và luật kiểm tra theo `docs/specs/2026-11-17-pbi04-dot-2b.md` (2B) và hai phần bổ sung; lượt thi theo `docs/specs/2026-11-16-luot-thi-pbi-10-13.md` (LT) và `docs/specs/2026-11-19-dot-3-bo-sung.md` (BS); quy tắc MAPID theo FTM R-5, R-18. Chỗ nào đặc tả này nói khác các tài liệu đó **cho riêng kỳ TSA** thì theo đặc tả này; các kỳ khác không đổi.
>
> **Trạng thái:** M.Trường duyệt cổng G1 ngày 2026-11-30 ("duyệt"), gồm các quyết định tác giả ở mục 10. Nhật ký review ở cuối. Bước tiếp theo: kế hoạch `docs/plans/2026-11-30-dang-de-tsa.md` (cổng G2). Chưa có G3 thì không viết mã.

## 1. Tóm tắt

Quản trị viên tạo được bài thi TSA từ mẫu: bài FULL ba phần bắt buộc (Tư duy Toán học 40 câu 60 phút, Tư duy Đọc hiểu 20 câu 30 phút, Tư duy Khoa học 40 câu 60 phút gồm Vật lí 14, Hóa học 13, Sinh học 13), 100 câu, 150 phút, 100 điểm; bài theo một phần; bài theo một môn hoặc một chủ đề. Mẫu nạp sẵn ma trận của tài liệu BA, quản trị viên sửa trên bài của mình, kiểm tra, xem trước rồi công bố. Học viên làm lần lượt từng phần theo đồng hồ của máy chủ; mỗi câu đánh số 1 điểm; câu Đúng/Sai và câu kéo thả phải đúng trọn câu mới có điểm.

Phần lớn việc dùng lại nền đang có (mẫu đề, form theo môn, quy tắc MAPID, bộ sinh, lượt thi `PER_PART`). Phần mới: mã kỳ và bộ mẫu TSA, dòng theo vị trí của phần Toán, điều kiện theo vị trí câu con có cả độ khó, chùm có số lượng và cỡ trong khoảng, chỉ tiêu "ít nhất N" theo dạng trả lời, cách chấm trọn câu của kỳ TSA. Theo quyết định D-12, đợt này còn đổi cách trả lời câu Ghép đôi sang **kéo thả thật** ở mọi dạng đề (R-14); "Kéo thả" của TSA chính là câu Ghép đôi.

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
  - nhập chỉ tiêu theo tỷ lệ phần trăm ở cấu hình tùy chỉnh (D-22); mẫu vẫn nạp số câu nguyên;
  - kéo thả thật cho câu Ghép đôi ở mọi dạng đề, chỉ đổi giao diện (R-14, D-12); phần app làm sau khi `UNI-2820` vào `develop`;
  - chuỗi hiển thị vi, en; cập nhật `PRD.md`, `ARCHITECTURE.md`, `DESIGN.md`, BE spec ở chỗ ghi "9 kỳ thi" hoặc danh sách mã kỳ, mã lỗi.
- **Ngoài phạm vi:**
  - loại câu hỏi mới. Kéo thả của TSA là câu Ghép đôi đang có (D-12); không đổi dữ liệu câu, trình soạn, tệp nhập, cách chấm của loại câu này ở các kỳ khác;
  - chùm liên môn của phần Khoa học (SRS mục 6, AC10): hoãn, chờ chuyên môn (D-21); không công tắc, không trường mới;
  - bảng quy đổi điểm TSA chính thức, trọng số, band điểm (SRS mục 7: nguồn không cung cấp);
  - bài ôn (`buildMode = REVIEW`) của TSA: không nạp mẫu `TSA_REVIEW`;
  - (đã chuyển vào phạm vi: nhập theo tỷ lệ phần trăm, D-22, R-3);
  - soạn nội dung câu hỏi TSA, nạp ngân hàng câu hỏi thật, bảng ánh xạ MAPID cuối cùng của chuyên môn;
  - màn làm bài của app Android, iOS: thuộc `UNI-2820` (R-12 chỉ nêu điều TSA không được làm vỡ; phần kéo thả của app theo R-14);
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
- **Quy tắc MAPID** (`MapidRule`: `PRESENT`, `COUNT`, `ONLY_IN_GROUP`, `SOURCE`; `groupId` trống là cả môn) đúng bốn lựa chọn ở SRS mục 3. Quy tắc chỉ đếm theo MAPID, **không có chiều độ khó**; khi mục có `mapidMode`, máy chủ bỏ qua `topicQuotas` (nơi duy nhất có giao điểm MAPID × lớp × độ khó; mặc định tối đa 8 dòng, `ExamStructureValidator.DEFAULT_MAX_TOPIC_QUOTAS`). `MapidRule` lưu `nodeIds` là UUID của nút trong CSDL của môi trường đó, không lưu mã.
- **Quy tắc nguồn với chùm:** một chùm chỉ tính là thỏa quy tắc `SOURCE` khi **mọi câu con** cùng mang một mã của quy tắc (`SolverInputBuilder.java:424`); MAPID của riêng ngữ liệu không đủ.
- **Hình dạng câu** (`ItemShape`: `statements`, `leftItems`, `rightItems`, `options`) mỗi trường một giá trị; bộ lọc nguồn so bằng (`QuestionSourceAdapter.java:561`). Chưa diễn đạt được "3 hoặc 4 mệnh đề".
- **Chỉ tiêu dạng trả lời** (`AnswerQuota(answerType, value)`) không có chiều `answerFormat`; danh sách chỉ tiêu của môn phải cộng đúng bằng số câu môn (`SubjectQuota.java:10`).
- **Tạo bài không có mẫu:** máy chủ tạo cấu trúc trống từ thông tin bước 1 (`ExamService.java:508`), chỉ từ chối nhánh cắt môn từ mẫu phần; nhân bản bài không cần mẫu (`ExamService.java:1207`).
- **Kiểm tra nhanh ở bước 2** (sau `UNI-2915`): tính trên toàn bộ dữ liệu đang soạn của mọi môn, **không lưu, không chuyển bước** (`exam-structure-view.tsx:573–575`). Tiếp tục mới gửi một `PUT /structure` có `expectedRevision`; máy chủ trả 412 khi revision lệch, màn hiện "saveConflict" và giữ bản đang soạn.
- **Bắt đầu lượt thất bại** trả `state = ABORTED`, `abortReason` (`GENERATION_FAILED`, `GENERATION_TIMEOUT`, …), `retryable` (`StartAttemptResponse.java`); không có dữ liệu vị trí thiếu nguồn.

**Câu hỏi và chấm đang có:**

- 8 loại câu (`questionbank/spi/QuestionType.java:7–15`): một đáp án, nhiều đáp án, trả lời ngắn, điền khuyết, bộ câu hỏi, Đúng/Sai, ghép đôi, tự luận. Không có loại kéo thả.
- Ghép đôi (`MatchingBody`): mục trái, lựa chọn phải (được nhiều hơn trái), `reuseRight`. Học viên chọn trong ô chọn; cách "bấm hai lượt" chỉ có ở trang thử thành phần (`packages/ui/src/question/matching.tsx`, `match-select.tsx`, `matchUi`). Chưa có kéo thả. Chấm theo từng cặp (`ItemGrader.java:453–542`).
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
| Kéo thả | Tên dạng của câu Ghép đôi (`MATCHING`) trong bài TSA (D-12). Cách thao tác kéo thả của R-14 áp cho câu Ghép đôi ở mọi kỳ |
| Mục tiêu số câu | Số câu của môn do quản trị viên nhập (hoặc mẫu nạp), lưu ở `ExamSection.questionCount`. Thêm, xóa, nhân bản dòng không đổi số này |
| Số đã phân bổ | Tổng số câu đánh số của các dòng trong môn, tính lại sau mỗi thay đổi dòng |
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
- Mẫu nạp bằng migration sinh từ một tệp nguồn `tsa.templates.mjs` qua `build.mjs`; `expected-totals.json` có đủ 9 mẫu. Mẫu tham chiếu MAPID bằng **mã** nút, không bằng UUID (R-6).
- Các con số cố định của bảng trên (100 câu, 150 phút, dải câu ở R-11) là số của bài **vừa tạo từ mẫu, chưa sửa**. Bài đã sửa hiện số tính từ chính cấu trúc của nó (R-8).
- Nguồn: SRS mục 1, 4, 5, 6; `hqb.templates.mjs`.
- Tiêu chí chấp nhận:
  - **AC-5** (SRS AC01) Tạo bài TSA phạm vi Đầy đủ từ mẫu: tổng quan hiện 3 phần bắt buộc theo đúng thứ tự, 100 câu, 150 phút, 100 điểm; phần Khoa học có Vật lí 14, Hóa học 13, Sinh học 13 và một thời lượng 60 phút.
  - **AC-6** Với từng mẫu trong 9 mẫu, số câu, số phút và thang của bài vừa tạo khớp bảng trên; `expected-totals.json` có 9 mục `TSA_*` khớp bảng.
  - **AC-7** (SRS AC05, vế sau) Sau khi một bài TSA theo chủ đề đã bị sửa, tạo bài FULL mới từ `TSA_FULL` vẫn ra đúng cấu trúc mặc định ở AC-5: bài độc lập với mẫu và với bài khác.
  - **AC-8** *(Giới hạn)* Danh sách mẫu không có `TSA_REVIEW`. Ở bước 1, chọn TSA → Theo môn → Bài ôn: màn báo chưa có mẫu như mọi cặp chưa có mẫu hôm nay (`create-exam-scope-fields.tsx`, `noTemplate`). Gọi thẳng API tạo bài TSA khi không có mẫu (kể cả `buildMode = REVIEW`): máy chủ xử lý như mọi kỳ không có mẫu hôm nay (cấu trúc trống từ bước 1, `ExamService.java:508`); đặc tả này không thêm cổng chặn riêng cho TSA.

### R-3 Phần Tư duy Toán học: hai cách thiết lập

Môn `TOAN` của TSA mở form Danh sách dòng và có **một lựa chọn cách thiết lập** ở đầu môn:

- **Theo vị trí của mẫu** (mặc định ở `TSA_FULL`, `TSA_PART_MATH`). 40 dòng vị trí theo phụ lục A, đúng thứ tự. Mỗi dòng lấy 1 câu và mang: dạng trả lời, khối lớp (lớp 10, 11 hoặc 12), độ khó, và nguồn MAPID của vị trí. Câu ở mỗi vị trí được chọn ngẫu nhiên trong các câu Sẵn sàng thỏa cả bốn điều kiện. Bảng tổng ở đầu môn (dạng 20/11/7/2, lớp 6/15/19/0 theo D-13, độ khó 4/17/14/5) là số **tính từ các dòng**, chỉ đọc, không phải chỉ tiêu khai ở mức môn: sửa một dòng hợp lệ không bao giờ bị tổng cũ chặn, và FTM R-16 (độ khó dòng nằm trong độ khó môn) không áp ở cách này vì mức môn không khai độ khó. Mục tiêu số câu của môn là 40; số đã phân bổ là số dòng. Thứ tự câu trong đề là thứ tự dòng; không trộn giữa các vị trí.
- **Theo phân bổ tùy chỉnh** (mặc định ở `TSA_SUBJECT_TOAN`). Quản trị viên tạo dòng theo dạng trả lời, nhập số câu từng dòng theo "Số câu" hoặc "Tỷ lệ %" (xem "Số câu của dòng theo tỷ lệ" dưới đây); thêm được chỉ tiêu lớp, độ khó ở mức môn và ở dòng (FTM R-16 áp dụng), và quy tắc MAPID (R-6). Mẫu `TSA_SUBJECT_TOAN` nạp bốn dòng: Một lựa chọn 20, Điền đáp án 11, Đúng/Sai 7, Kéo thả 2, kèm lớp 6/15/19 và độ khó 4/17/14/5 ở mức môn, mức Bắt buộc. Ở cách này chỉ tiêu mức môn là số khai (trần), FTM R-16 áp đủ như các kỳ khác, kể cả khi gửi thẳng `PUT`. Mỗi dòng có công tắc trộn câu trong dòng; thứ tự các dòng giữ nguyên.
- **Chuyển cách thiết lập.** Chuyển từ "Theo vị trí" sang "Tùy chỉnh": hộp xác nhận nêu "40 dòng vị trí và điều kiện của chúng sẽ được thay bằng 4 dòng theo dạng trả lời" (số thật của bài) và liệt kê các quy tắc MAPID riêng của dòng sẽ bị bỏ. Đồng ý thì: (1) thay bằng một dòng cho mỗi dạng có ít nhất 1 câu, số câu bằng tổng theo dạng của các dòng vị trí đang có (dạng có 0 câu không tạo dòng); (2) chỉ tiêu lớp và độ khó mức môn lấy bằng tổng tính được của các dòng vị trí, mức Bắt buộc; (3) quy tắc MAPID mức môn giữ nguyên; quy tắc riêng của dòng vị trí (nguồn, số lượng, chỉ xuất hiện ở nhóm này) bị bỏ, **không** tự nâng thành quy tắc môn; (4) mục tiêu số câu của môn giữ nguyên. Sau khi thay, FTM R-16 và luật xung đột MAPID chạy lại như mọi lần sửa. Chuyển ngược lại: hộp xác nhận liệt kê các dòng và quy tắc riêng sẽ mất; đồng ý thì nạp lại 40 dòng của mẫu cùng quy tắc riêng của chúng, quy tắc mức môn giữ nguyên, chỉ tiêu lớp và độ khó mức môn bị bỏ (cách vị trí không khai). Hủy thì không đổi gì. Không có trạng thái lẫn hai cách trong một môn; cấu trúc lưu sau khi chuyển không còn quy tắc nào trỏ tới nhóm đã bị thay (máy chủ từ chối nếu có).
- **Sửa dòng vị trí.** Quản trị viên sửa được dạng trả lời, lớp, độ khó, MAPID của từng dòng vị trí; thêm, nhân bản, xóa, đổi thứ tự dòng (R-9). Tổng ở đầu môn tính lại ngay.
- **Hai vị trí Tổng hợp (39, 40)** (D-13). "Tổng hợp" chỉ là nhóm MAPID: hai dòng lọc theo nguồn MAPID ở phụ lục A và khối lớp 12 (các nút ứng viên nằm dưới Toán lớp 12); không lọc theo khối lớp "Liên lớp". Câu giữ khối lớp của nó; người soạn không phải gắn "Liên lớp". Cột Chuyên đề của hai dòng hiện "Tổng hợp" làm nhãn. Thống kê lớp của phần Toán là 6 / 15 / 19 / 0, không có cột "Tổng hợp" (khác SRS, xem mục 6a).
- **Giới hạn nhóm.** Phần Toán của TSA chứa được ít nhất 40 dòng; giới hạn 30 nhóm mỗi phần hiện có không được chặn việc lưu mẫu và bài TSA. Giới hạn mới của TSA: tối đa 60 dòng mỗi phần (D-8). Kỳ khác giữ 30.
- **Nhập theo tỷ lệ** (D-22, áp cho mọi môn TSA, không riêng Toán). Có công tắc đơn vị "Số câu" / "Tỷ lệ %" ở: (a) mỗi **ma trận** lớp × độ khó, mức môn hoặc mức dòng — hai chiều Khối lớp và Độ khó của một ma trận **dùng chung một đơn vị**, như hợp đồng đang có (`BlockMatrix.unit`); (b) mỗi **danh sách chỉ tiêu dạng trả lời** (đơn vị riêng, `AnswerQuotas.unit`); (c) **số câu của các dòng** ở cách "Theo phân bổ tùy chỉnh" của Toán (D-26). Đổi đơn vị của một ma trận hoặc một danh sách: hộp xác nhận "Đổi đơn vị sẽ xóa số đã nhập của Khối lớp và Độ khó" (hoặc của danh sách); đồng ý thì mở vùng nhập trống theo đơn vị mới **trong vùng soạn của ma trận** (bản đang soạn của bước chưa đổi); người dùng nhập lại rồi bấm Áp dụng; hủy hoặc đóng vùng soạn thì không đổi gì. **Giữ FTM R-16:** với ma trận mức môn ở cách tùy chỉnh của Toán, Áp dụng chạy hai phép kiểm, lỗi trỏ dòng và mức, Áp dụng tắt khi một trong hai không đạt: (1) không bỏ một **trần đang bảo vệ phần đã chia**: ô môn trước khi đổi đang có số lớn hơn 0 ở mức mà dòng đã chia số thì ma trận mới không được để trống ô đó hay đưa về 0 (FTM R-16); trần mới vẫn dương nhưng nhỏ hơn tổng các dòng do phép (2) xét; (2) tính **mọi trần của ma trận mới sau quy đổi** theo đúng FTM R-16 — khi ma trận môn phân đủ số câu của môn, mức để trống hoặc 0 có trần 0 — và không cho phép thay đổi làm tăng mức vượt của bất kỳ mức nào (FTM R-16a). Khi ma trận mới chưa phân đủ, ô để trống vẫn không có trần: luật "một trong hai bên chưa khai: không có lỗi" giữ nguyên, đổi đơn vị không biến ô chưa có trần thành bắt buộc. Quy tắc sửa giảm dần dữ liệu đã lệch và so bằng lúc kiểm tra của FTM R-16 không đổi. Bản đang soạn và bản lưu không bao giờ mất một trần đang bảo vệ phần đã chia; gửi thẳng `PUT` như vậy bị từ chối theo R-16. Mẫu vẫn nạp "Số câu" nguyên. Bảng chuyên đề × độ khó của phụ lục B và điều kiện vị trí luôn theo số câu. Dữ liệu cũ chỉ có `unit` giữ nguyên nghĩa.
  - **Mẫu số** là mục tiêu số câu của phạm vi chứa danh sách: của môn cho ma trận và chỉ tiêu mức môn, và cho số câu của các dòng; của dòng (số câu sau quy đổi của dòng) cho ma trận và chỉ tiêu mức dòng. Thứ tự quy đổi: số câu các dòng trước, rồi các danh sách trong từng dòng.
  - **Danh sách "Đúng"** phải cộng đủ 100%, khác thì lỗi tại danh sách, chặn lưu (mã đang có `PERCENT_TOTAL_INVALID`). Quy đổi theo SRS mục 3: lấy phần nguyên của tỷ lệ × mẫu số, rồi chia phần dư cho các mục có phần thập phân lớn nhất; bằng nhau thì ưu tiên mục đứng trước.
  - **Mục "Ít nhất N%"** quy đổi bằng làm tròn lên: ⌈tỷ lệ × mẫu số⌉.
  - **Danh sách trộn "Đúng" và "Ít nhất" theo tỷ lệ** (D-27): các mục "Đúng" quy đổi bằng phần dư lớn nhất như danh sách đủ 100%, với một mục ẩn "phần tự do" = 100% − tổng tỷ lệ "Đúng" đứng **cuối** danh sách; mục "Ít nhất" làm tròn lên riêng. Tổng tỷ lệ riêng các mục "Đúng" vượt 100 %: lỗi tại danh sách ngay, không tạo mục ẩn âm, không quy đổi, chặn ở web và `PUT`. Ví dụ Hóa 13 câu, "Một lựa chọn: Đúng 50%", "Điền định lượng: Ít nhất 10%": 6,5 và phần tự do 6,5 hòa, mục đứng trước nhận → Một lựa chọn đúng 7, câu số ít nhất 2; tổng 9 ≤ 13. Tổng sau quy đổi vượt mẫu số: lỗi tại danh sách, chặn lưu.
  - **Số câu của dòng theo tỷ lệ** (D-26, chỉ ở cách tùy chỉnh của Toán): công tắc ở mức môn, mọi dòng của môn cùng đơn vị. Tỷ lệ các dòng phải cộng đủ 100% (khác thì lỗi, chặn lưu); số câu mỗi dòng quy đổi bằng phần dư lớn nhất trên mục tiêu môn, hòa thì dòng đứng trước; nhiều dòng cùng dạng vẫn là các mục riêng. Lưu **tỷ lệ** của từng dòng ở trường tùy chọn mới `questionPercent`, cạnh `questionCount`; không lưu số quy đổi. Đổi mục tiêu hoặc đổi thứ tự dòng thì số quy đổi tính lại.
    - **Hình thức dữ liệu của dòng câu đơn** (nhóm không phải chùm, không bị bỏ qua) loại trừ nhau: (a) chỉ `questionCount`; (b) chỉ `questionPercent`; (c) cả hai trống, là dòng "lấy phần còn lại" của dữ liệu cũ. Dòng có cả hai trường: máy chủ từ chối. `questionPercent` chỉ hợp lệ ở dòng câu đơn của môn Toán TSA cách tùy chỉnh đang bật đơn vị tỷ lệ; ở chùm, dòng bỏ qua hay kỳ khác: từ chối. Môn theo tỷ lệ chỉ có dòng (b); môn trộn (b) với (a) hoặc (c): từ chối. Dòng (b) không bao giờ được coi là dòng lấy phần còn lại.
    - **Hàm đếm chung** mở rộng `BlockCounts` và giữ nguyên thứ tự, điều kiện đếm đang có: chùm tính theo hình dạng (`setCount` × `setSize`, ưu tiên hơn `questionCount`), dòng `omitted` đóng góp 0, trường hợp không xác định được số giữ như hôm nay; chỉ thêm nhánh (b) cho dòng câu đơn. Mở và lưu cấu trúc cũ không ghi đè trường nào.
    - **Tổng tỷ lệ dòng khác 100 %** (ví dụ sau khi xóa hoặc nhân bản một dòng): không quy đổi; cột số câu của các dòng hiện "—"; đầu môn hiện "Tỷ lệ dòng 90 / 100 % · Thiếu 10 %" (hoặc "Vượt") thay cho "Đã phân bổ"; "Đủ số câu" không đạt; lỗi tại môn `PERCENT_TOTAL_INVALID` chặn mọi lần lưu (Tiếp tục và Lưu nháp). Khác với lệch số câu của dòng nhập số, vốn vẫn lưu nháp được (R-9). Hệ thống không tự bù. Chỉ khi tổng đủ 100 % thì số đã phân bổ bằng mục tiêu.
    - **Dòng nhận 0 câu** (D-28): tỷ lệ 0 %, hoặc tỷ lệ dương quy đổi ra 0 câu (1 % của mục tiêu 10 khi dòng kia 99 %), là lỗi tại dòng "Dòng nhận 0 câu với mục tiêu 10", chặn lưu như số câu ≤ 0 của dòng nhập số (`ROW_COUNT_NOT_POSITIVE`). Hệ thống không xóa dòng, không bỏ điều kiện hay quy tắc MAPID của dòng.
  - Tỷ lệ nhận số từ 0 đến 100 (ràng buộc riêng của mục câu số Khoa học ở R-5), tối đa một chữ số thập phân (SRS dùng 37,5%); dấu phẩy hoặc dấu chấm đều được nhập, hiện theo ngôn ngữ đang chọn.
  - Màn hiện mẫu số và số câu sau quy đổi cạnh từng ô **trước khi** bấm Áp dụng. Kiểm tra cấu trúc (bước 2), kiểm tra toàn bài (bước 4), bộ sinh và màn xem trước đều dùng số sau quy đổi, tính lại từ tỷ lệ đã lưu mỗi lần (không lưu số quy đổi). Mọi chỗ cần số câu của dòng (tóm tắt đầu môn, mẫu số của ma trận dòng, FTM R-16, kiểm tổng `SECTION_TOTAL_MISMATCH`, ngân sách MAPID của nhóm theo FTM R-18 và quyết định ngân sách lồng nhau — trần ở hộp quy tắc, kiểm xung đột, cảnh báo sau đổi thứ tự —, kiểm toàn bài, bộ sinh, xem trước) đọc qua **một** hàm quy đổi chung trả số câu của dòng từ hình thức (a), (b) hoặc (c); không chỗ nào đọc thẳng `questionCount`. Đổi mục tiêu thì số quy đổi đổi theo, tỷ lệ giữ nguyên.
  - **Dùng lại mã đang có:** `LargestRemainderApportioner` (qua `ExamCheckDistribution.resolve`, `ExamCheckQuantities`) đã làm phần dư lớn nhất, hòa theo thứ tự khai báo, khớp SRS. **Lệch phải làm:** (1) mã đang có chỉ nhận tỷ lệ nguyên (`intValueExact`), SRS cần một chữ số thập phân; (2) chưa có làm tròn lên cho mục tối thiểu; (3) chỉ tiêu "Ít nhất" mới (R-5) chưa có đơn vị tỷ lệ.
- Nguồn: SRS mục 4, phụ lục A; AC02.
- Tiêu chí chấp nhận:
  - **AC-9** (SRS AC02) Bài từ `TSA_PART_MATH`: môn Toán hiện 40 dòng vị trí đúng phụ lục A; bảng tổng hiện dạng 20/11/7/2, lớp 6/15/19/0 (không có cột Tổng hợp), độ khó 4/17/14/5; dòng 39 và 40 mang nhãn chuyên đề Tổng hợp, khối lớp 12.
  - **AC-10** (SRS AC02) Trên bộ nguồn kiểm thử cố định có hai câu Sẵn sàng thỏa vị trí 1 và một danh sách hạt giống cố định ghi trong kiểm thử: (a) với mọi hạt giống, câu tại mỗi vị trí thỏa đủ dạng, lớp, độ khó, MAPID của vị trí đó; (b) cùng một hạt giống sinh hai lần cho cùng đề; (c) trong danh sách hạt giống đó có ít nhất hai hạt cho hai câu khác nhau ở vị trí 1. Khi chỉ có một đề thỏa mọi điều kiện, các lần sinh được phép trùng nhau.
  - **AC-11** *(Thiếu nguồn)* Khi không có câu Sẵn sàng nào thỏa vị trí 26, kiểm tra trả một lỗi chặn trỏ đúng dòng 26 với thông điệp có đủ dạng, lớp, độ khó, chủ đề: "Toán học · Vị trí 26 cần câu kéo thả, lớp 12, mức Thông hiểu, chủ đề Hàm số. Chưa tìm được câu phù hợp." Hệ thống không bỏ điều kiện nào để sinh đủ đề.
  - **AC-12** Chuyển "Theo vị trí" sang "Tùy chỉnh" rồi đồng ý: môn còn 4 dòng 20/11/7/2, lớp 6/15/19 và độ khó 4/17/14/5 ở mức môn; bấm Hủy ở hộp xác nhận thì 40 dòng còn nguyên. Chuyển ngược lại rồi đồng ý: lại đủ 40 dòng của phụ lục A.
  - **AC-77** *(Chuyển cách, quy tắc MAPID)* Môn Toán "Theo vị trí" có quy tắc môn "phải xuất hiện `2D4`", dòng 22 có quy tắc riêng "nguồn `2D1`", và đã xóa cả hai dòng Kéo thả (26, 38). Chuyển sang "Tùy chỉnh", hộp xác nhận liệt kê quy tắc của dòng 22 sẽ bỏ; đồng ý: còn 3 dòng 20/11/7 (không có dòng Kéo thả 0 câu), quy tắc môn còn nguyên, không có quy tắc nào trỏ dòng cũ; lưu, tải lại vẫn vậy. Gửi thẳng `PUT` có quy tắc trỏ `groupId` không còn trong môn: bị từ chối.
  - **AC-78** *(Nguồn chung)* Sửa độ khó dòng 25 từ Nhận biết sang Thông hiểu để hai dòng 22 và 25 cùng điều kiện (Một lựa chọn, lớp 12, Thông hiểu, `2D1`). Ngân hàng có đúng một câu Sẵn sàng thỏa điều kiện đó, các vị trí khác đủ nguồn: kiểm tra báo lỗi chặn nêu hai vị trí 22, 25 cùng cần câu từ một nguồn chỉ có 1 câu; không báo riêng vị trí nào "không có câu". Thêm một câu Sẵn sàng thứ hai thỏa cùng điều kiện: lỗi hết, đề sinh ra có hai câu khác nhau ở 22 và 25.
  - **AC-13** (SRS mục 4, ví dụ) Bài `TSA` → Theo môn → Toán từ mẫu `TSA_SUBJECT_TOAN` (mục tiêu 40, lớp 6/15/19 và độ khó 4/17/14/5 Bắt buộc): đặt mục tiêu 10 câu; hai phân bố mức môn của mẫu không còn khớp, kiểm tra báo lỗi tại từng phân bố (ví dụ "Lớp 12: 19 câu, vượt mục tiêu 10"), công bố bị chặn; hệ thống không tự co số. Nhập lại hai phân bố đủ 10 (lớp 2/3/5, độ khó 1/4/4/1, hoặc theo tỷ lệ, D-22), quy tắc MAPID nguồn "Hàm số", ba dòng Một lựa chọn 6, Điền đáp án 3, Đúng/Sai 1: lưu được, kiểm tra đạt; đề sinh ra có đúng 10 câu đánh số 1–10, mọi câu thuộc MAPID đã chọn hoặc nút con; không có điều kiện vị trí nào của bài FULL.
  - **AC-14** Sửa độ khó của dòng vị trí 3 từ Vận dụng sang Thông hiểu: bảng tổng thành 4/18/13/5 ngay, không có lỗi "vượt độ khó môn"; lưu, tải lại vẫn vậy.
  - **AC-79** *(R-16 ở cách tùy chỉnh)* Môn Toán "Tùy chỉnh" có độ khó mức môn Thông hiểu 17 (Bắt buộc); đặt dòng Một lựa chọn có Thông hiểu 18: lỗi tại ô, không lưu được, gửi thẳng `PUT` cũng bị từ chối. Đặt độ khó mức môn ở Chỉ đối chiếu: kết quả theo đúng FTM R-16 cho mức Chỉ đối chiếu, như ở môn cùng form của kỳ khác.
  - **AC-97** *(Tỷ lệ, quy đổi)* Toán tùy chỉnh mục tiêu 40, độ khó nhập 10 / 42,5 / 35 / 12,5 %: hiện ngay 4 / 17 / 14 / 5 cạnh ô; lưu, tải lại vẫn hiện tỷ lệ và số quy đổi đó. Đổi mục tiêu sang 30: hiện 3 / 13 / 10 / 4 (3; 12,75; 10,5; 3,75 → phần nguyên 3/12/10/3, dư 2 cho 12,75 và 3,75), tỷ lệ không đổi.
  - **AC-98** *(Tỷ lệ, hòa và tối thiểu)* 30 câu, ba mục 33,3 / 33,3 / 33,4 %: 10 / 10 / 10 (9,99; 9,99; 10,02 → dư 2 cho hai mục đầu). 13 câu, ba mục 25 / 25 / 50 %: 3 / 3 / 7. Hóa 13 câu, "Điền định lượng: Ít nhất 10%": quy đổi 2 (1,3 làm tròn lên).
  - **AC-99** *(Tỷ lệ, từ chối)* Danh sách "Đúng" cộng 99%: lỗi tại danh sách, không lưu được, gửi thẳng `PUT` bị từ chối `PERCENT_TOTAL_INVALID`. Tỷ lệ 37,55, −5 hoặc 101: lỗi tại ô. Mẫu `TSA_*` mở và lưu không sửa: đơn vị vẫn "Số câu", thân `PUT` không đổi. Bài kỳ khác đang dùng tỷ lệ nguyên: quy đổi không đổi.
  - **AC-100** *(Tỷ lệ, hòa theo thứ tự)* 3 câu, hai mục 50 / 50 %: mục đầu 2, mục sau 1. Đổi thứ tự hai mục rồi lưu, tải lại: mục đứng đầu mới nhận 2.
  - **AC-101** *(Số câu dòng theo tỷ lệ)* Toán tùy chỉnh mục tiêu 10, ba dòng Một lựa chọn 60 %, Điền đáp án 30 %, Đúng/Sai 10 %: hiện 6 / 3 / 1, đã phân bổ 10/10; lưu, tải lại vẫn hiện tỷ lệ; đổi mục tiêu 20: 12 / 6 / 2; kiểm tra, xem trước và đề sinh dùng 12 / 6 / 2. Hai dòng cùng dạng Một lựa chọn 50 % và 50 % với mục tiêu 9: 5 / 4. Tỷ lệ dòng cộng 90 %: lỗi, chặn lưu, `PUT` thẳng bị từ chối. Từ ba dòng 60/30/10 % mục tiêu 10, xóa dòng Đúng/Sai: cột số câu hiện "—", đầu môn "Tỷ lệ dòng 90 / 100 % · Thiếu 10 %", "Đủ số câu" không đạt, Tiếp tục và Lưu nháp bị chặn với lỗi tại môn; nhân bản dòng 10 % thay vì xóa: "Vượt 10 %", cũng chặn; sửa về 100 %: lại 6 / 3 / 1, mục tiêu vẫn 10. Hợp đồng: `PUT` chỉ có `questionPercent` ở mọi dòng: lưu được; một dòng có cả `questionCount` và `questionPercent`, hoặc môn trộn dòng tỷ lệ với dòng số hay dòng lấy phần còn lại: bị từ chối. Hai dòng 50 % / 50 % mục tiêu 9, mỗi dòng có ma trận độ khó mức dòng: mẫu số của ma trận dòng và R-16 dùng 5 và 4, không dùng 9; tải lại không có `SECTION_TOTAL_MISMATCH`. Cùng hai dòng ở phần Toán không trộn giữa các dòng: `GET` cấu trúc sau lưu trả dải vị trí 1–5 và 6–9 cho đúng hai ID dòng; đổi thứ tự rồi lưu: dải đi theo thứ tự mới (1–5 cho dòng đứng đầu mới, vì hòa thì dòng đứng trước nhận suất dư). Bài kỳ khác có một dòng lấy phần còn lại: mở, lưu không sửa, thân `PUT` và kết quả kiểm không đổi. Bài kỳ cũ không trộn, mục tiêu 10, dòng A lấy phần còn lại đứng trước dòng B cố định 4: `GET` cấu trúc trước và sau thay đổi đều trả A `positionRange` rỗng, B 1–4; bộ sinh vẫn lấy 6 câu cho A. Đối chứng hàm đếm chung: bộ dữ liệu gồm **đúng hai** dòng, một dòng `omitted` ghi 3 và một chùm 2 × 3 ghi `questionCount` 10: tổng 6, như `ExamCheckDistributionTests` hôm nay; lặp lại với `questionCount` của chính chùm đó để trống: tổng vẫn 6; `questionPercent` trên chùm hoặc trên bài kỳ khác: bị từ chối. Ngân sách MAPID: mục tiêu 9, hai dòng 50 % / 50 % (5 / 4): quy tắc "đúng 5" của một MAPID ở dòng thứ hai bị chặn (trần 4) ở hộp quy tắc và `PUT`; đổi dòng đó lên đầu: trần thành 5, nhập được. Ngược lại, dòng đầu có quy tắc "đúng 5", đổi nó xuống thứ hai: cảnh báo sửa cấu trúc theo luật ngân sách lồng nhau, quy tắc giữ nguyên, không tự tăng trần hay xóa quy tắc.
  - **AC-108** *(Dòng nhận 0 câu, D-28)* (1) Mục tiêu 10, hai dòng 1 % và 99 %: dòng đầu quy đổi 0, lỗi tại dòng "Dòng nhận 0 câu với mục tiêu 10", chặn lưu ở web và `PUT`; đổi mục tiêu thành 100 (hai dòng thành 1 và 99): lỗi hết, lưu được; điều kiện và quy tắc MAPID của dòng đầu còn nguyên. (2) Hai dòng 0 % và 100 %: lỗi tại dòng 0 % với mọi mục tiêu; tăng mục tiêu không làm hết lỗi, chỉ sửa tỷ lệ mới hết. Không trường hợp nào hệ thống tự xóa dòng hay bỏ điều kiện.
  - **AC-102** *(Đơn vị của ma trận)* Ma trận mức môn có lớp 6/15/19 theo số câu, chưa dòng nào chia lớp hay độ khó; bật "Tỷ lệ %": hộp xác nhận nêu sẽ xóa số của cả Khối lớp và Độ khó; đồng ý: hai chiều trống, nhập lớp 15/37,5/47,5 % và độ khó 10/42,5/35/12,5 %: quy đổi 6/15/19 và 4/17/14/5; lưu, tải lại giữ tỷ lệ của cả hai chiều. Hủy ở hộp xác nhận: số cũ còn nguyên.
  - **AC-107** *(Đổi đơn vị giữ R-16)* Toán tùy chỉnh mục tiêu 40, độ khó mức môn Thông hiểu 17 Bắt buộc, dòng Một lựa chọn đã chia Thông hiểu 5. Bật "Tỷ lệ %" cho ma trận môn, đồng ý: vùng nhập trống, Áp dụng tắt, lỗi trỏ dòng Một lựa chọn mức Thông hiểu; bản đang soạn vẫn có 17. Nhập lớp 15/37,5/47,5 % và độ khó 10/42,5/35/12,5 % (Thông hiểu quy đổi 17 ≥ 5): Áp dụng được, lưu được. Nhập độ khó 25/10/52,5/12,5 % (Thông hiểu quy đổi 4 < 5): lỗi tại ô, Áp dụng tắt. Đóng vùng soạn: ma trận số cũ còn nguyên. Gửi thẳng `PUT` có ma trận môn trống, hoặc Thông hiểu quy đổi 4, khi dòng đã chia 5: bị từ chối theo R-16, revision không đổi. Chiều ngược lại: môn có lớp theo %, độ khó mức môn chưa khai, một dòng đã chia Thông hiểu 5, dòng khác chưa khai; đổi ma trận môn sang số, nhập lại lớp 6/15/19, vẫn không khai độ khó: Áp dụng được, lưu được, không lỗi R-16 (không có trần nào bị bỏ). Sửa dần dữ liệu đã lệch: dòng đã chia Thông hiểu 5, trần Thông hiểu của môn đang là 3; đổi đơn vị, ma trận mới có Thông hiểu quy đổi 4, các mức khác không vượt: Áp dụng được, lưu nháp được, Kiểm tra cấu trúc vẫn báo "đã chia 5, trần 4" và công bố vẫn bị chặn; ma trận mới có Thông hiểu quy đổi 2: Áp dụng tắt (mức vượt tăng từ 2 lên 3). Ca riêng: môn có lớp theo **số**, chưa khai độ khó; một dòng đã chia Thông hiểu 5, dòng kia chưa khai; đổi ma trận môn sang **tỷ lệ**, nhập lại lớp đủ 100 % và độ khó 100 % Vận dụng, không nhập Thông hiểu: ma trận phân đủ 40 câu nên trần Thông hiểu là 0; lỗi "Thông hiểu: các dòng đã chia 5, trần của môn 0", Áp dụng tắt; gửi thẳng `PUT` như vậy bị từ chối, revision không đổi.
  - **AC-103** *(Danh sách trộn, D-27)* Hóa 13 câu, "Một lựa chọn: Đúng 50%", "Điền định lượng: Ít nhất 10%": quy đổi Đúng 7, Ít nhất 2; đề 7 Một lựa chọn + 2 câu số + 4 câu dạng khác đạt; đề 6 Một lựa chọn không đạt. Phân biệt với làm tròn từng mục: Hóa 13 câu, "Một lựa chọn: Đúng 35%", "Đúng/Sai: Đúng 35%", "Điền định lượng: Ít nhất 10%": 4,55 / 4,55 / phần tự do 3,9 → phần nguyên 4 / 4 / 3, hai suất dư cho phần tự do (0,9) rồi Một lựa chọn (0,55, đứng trước) → Một lựa chọn đúng 5, Đúng/Sai đúng 4, câu số ít nhất 2. Đề 5 Một lựa chọn + 4 Đúng/Sai + 4 câu số đạt; đề 5 + 5 + 3 câu số không đạt (làm tròn từng mục sẽ cho 5 / 5). Đổi thứ tự hai mục "Đúng": Một lựa chọn 4, Đúng/Sai 5. "Một lựa chọn: Đúng 90%" và "Điền định lượng: Ít nhất 15%": 12 + 2 = 14 > 13, lỗi tại danh sách, giao diện chặn lưu, `PUT` thẳng bị từ chối. "Đúng 50%" và "Ít nhất 50%" trên 13 câu: 7 + 7 = 14 > 13, cùng lỗi dù tổng tỷ lệ nhập đúng 100 %. Hai dạng "Đúng 60%", "Đúng 45%" và "Ít nhất 1%": tổng "Đúng" 105 %, lỗi tại danh sách trước khi quy đổi, không hiện số quy đổi nào.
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
- **Kỹ năng** (D-18). Mẫu ghi tên kỹ năng làm **nhãn hiển thị** của vị trí; ràng buộc lọc của vị trí chỉ là dạng trả lời và độ khó. Kỹ năng chỉ thành điều kiện lọc khi cây MAPID có nút cho kỹ năng đó và quản trị viên gắn nút vào vị trí (R-6). Thiếu nút kỹ năng không chặn công bố. Người soạn được nhắc xếp câu con đúng thứ tự kỹ năng ở ba chỗ: bảng vị trí của dòng chùm ở bước 2 (cột Kỹ năng và dòng chú thích "Câu con thứ n của bài đọc phải là câu kỹ năng ở vị trí n"), thông điệp loại chùm của AC-17 (dùng tên kỹ năng làm tên vị trí, ví dụ "vị trí 10 – Hoàn thành đoạn tóm tắt: cần Kéo thả, gặp Một lựa chọn"; chỉ nêu điều kiện dạng hoặc độ khó thật sự không khớp, không bao giờ kết luận nội dung sai kỹ năng), và màn xem trước đề (nhãn kỹ năng cạnh từng câu con). Trình soạn câu hỏi ở ngân hàng không đổi (không biết câu sẽ dùng cho kỳ nào).
- **Tổng chỉ đọc** ở đầu môn, tính từ điều kiện vị trí nhân số chùm: mỗi chùm 7 Một lựa chọn, 2 Đúng/Sai, 1 Kéo thả; toàn phần 14, 4, 2; độ khó 4 Nhận biết, 8 Thông hiểu, 8 Vận dụng. Đây là số dẫn xuất, không phải chỉ tiêu khai ở mức môn (như R-3): sửa điều kiện một vị trí hợp lệ không bị tổng cũ chặn; FTM R-16 không áp cho điều kiện vị trí. Không có chỉ tiêu khối lớp.
- **Nguồn bài đọc.** Dòng chùm có quy tắc nguồn MAPID của dòng (R-6): mẫu đặt nguồn là nhánh "ĐGTD Bách Khoa" của cây Văn (phụ lục B). Quy tắc nguồn với chùm giữ nguyên nghĩa chung đang có: chùm chỉ thỏa khi **mọi câu con** mang một nút thuộc nhánh của **cùng một** nút nguồn của quy tắc (nút đó hoặc nút con của nó); MAPID gắn riêng ở ngữ liệu không đủ (`QuestionSourceAdapter.addEveryChildSameNode`; D-15). Với nguồn mẫu là một nút `VAN12-13282`, mỗi câu con phải mang `VAN12-13282` hoặc một nút con của nó (ví dụ mã loại văn bản `VAN12-13283`); câu con có thể mang thêm mã khác (ví dụ mã kỹ năng khi có, Q-3). Người soạn và bộ nguồn kiểm thử phải gắn mã cho cả mười câu con, không chỉ cho ngữ liệu. Ngữ liệu 800–1.200 chữ là hướng dẫn cho người soạn, hệ thống không kiểm độ dài.
- **Bài tùy chỉnh.** Quản trị viên thêm, nhân bản, xóa, đổi thứ tự dòng chùm (R-9); mỗi dòng chọn số bài đọc, cỡ cố định hoặc chùm trong khoảng (R-5), tổng câu con, điều kiện nguồn; bỏ được điều kiện vị trí. Ví dụ của SRS: 2 bài đọc, tổng 12 câu, cỡ linh hoạt.
- **Điều kiện vị trí và cỡ chùm.** Điều kiện vị trí chỉ dùng với cỡ chùm cố định. Luật đang có (`ExamStructureValidator.java:471–495`) chỉ buộc **các điều kiện có dạng trả lời** phủ đủ vị trí 1 đến cỡ chùm, không hở, không chồng; điều kiện chỉ có MAPID không tham gia. TSA thêm, **chỉ cho bài TSA**: điều kiện có độ khó (trường mới) cũng phải phủ đủ, không hở, không chồng; điều kiện chỉ có MAPID vẫn tự do. Bài của kỳ khác giữ đúng luật cũ, mở và lưu không đổi. Đổi cỡ khi dòng đang có điều kiện: hệ thống không tự xóa điều kiện nào. Rút cỡ từ 10 xuống 7: lỗi tại ô cỡ "Điều kiện ở vị trí 8–10 không còn tồn tại với cỡ 7", chặn lưu cho tới khi quản trị viên xóa ba điều kiện đó. Đổi sang chùm trong khoảng hoặc cỡ linh hoạt: lỗi "Điều kiện vị trí cần cỡ chùm cố định"; nút "Bỏ mọi điều kiện vị trí" ở dòng xóa chúng sau một hộp xác nhận. Tăng cỡ: chỉ chiều đang phải phủ kín mới báo thiếu: dạng trả lời khi dòng có ít nhất một điều kiện có dạng; ở bài TSA, độ khó khi dòng có ít nhất một điều kiện có độ khó. Lỗi "Dạng trả lời chưa phủ vị trí 11–12" (hoặc "Độ khó chưa phủ …") cho tới khi thêm điều kiện hoặc bỏ mọi điều kiện. Mỗi chiều kiểm phủ riêng, độ phủ của chiều này không bù cho chiều kia; điều kiện chỉ có MAPID không bao giờ gây lỗi phủ.
- **Hình dạng câu theo vị trí.** Vị trí Đúng/Sai nhận câu con có 3 hoặc 4 mệnh đề; vị trí Một lựa chọn nhận câu con có đúng 4 phương án (R-7).
- **Giữ nguyên chùm.** Đề lấy nguyên ngữ liệu và toàn bộ câu con hợp lệ, đúng thứ tự soạn, đúng đáp án; một ngữ liệu chỉ xuất hiện một lần trong một đề; mọi tham chiếu vào văn bản (số dòng, chỗ trống đánh số) giữ nguyên.
- Nguồn: SRS mục 3 ("Khi nguồn là chùm"), mục 5; AC03.
- Tiêu chí chấp nhận:
  - **AC-16** Bài từ `TSA_PART_READING`: môn hiện một dòng "2 bài đọc × 10 câu" và bảng 10 vị trí như trên; tổng hiện 14/4/2 và 4/8/8.
  - **AC-17** (SRS AC03) Ngân hàng có ba chùm 10 câu con, trong đó chùm C có câu thứ 10 là Một lựa chọn: đề sinh ra không bao giờ có chùm C; kiểm tra nêu chùm C bị loại ở "vị trí 10 – Hoàn thành đoạn tóm tắt: cần Kéo thả, gặp Một lựa chọn" (tên kỹ năng dùng làm tên vị trí). Chuyển một trong hai chùm còn lại về trạng thái chưa Sẵn sàng: kiểm tra báo lỗi chặn tại phần Đọc hiểu: "Đọc hiểu cần 2 bài đọc khác nhau × 10 câu con. Hiện có 1 chùm đáp ứng đủ các vị trí." Chùm đúng dạng và độ khó ở mọi vị trí nhưng nội dung câu con không đúng kỹ năng của nhãn: không bị loại (kỹ năng là nhãn, D-18).
  - **AC-18** Chùm có câu thứ 2 mức Thông hiểu (vị trí 2 đòi Nhận biết): bị loại; đổi độ khó câu con đó thành Nhận biết và đưa câu về Sẵn sàng: chùm được chọn.
  - **AC-80** *(Nguồn chùm)* Ba chùm 10 câu con đúng mọi điều kiện vị trí: chùm P có ngữ liệu và cả 10 câu con mang `VAN12-13283`: được chọn; chùm Q chỉ ngữ liệu mang `VAN12-13283`, câu con không mang mã nào trong nhánh: bị loại; chùm R có 9 câu con mang `VAN12-13283` và 1 câu không mang mã nào trong nhánh: bị loại. Quy tắc nguồn của dòng đổi thành hai nút riêng `VAN12-13283` hoặc `VAN12-13284`, chùm S có 5 câu con mang mỗi mã: bị loại (câu con phải cùng nhánh của một nút nguồn). Gắn `VAN12-13283` cho đủ 10 câu con của Q: Q được chọn. Câu con của P mang thêm một mã ngoài nhánh: P vẫn được chọn.
  - **AC-81** *(Đổi cỡ)* Dòng 2 × 10 có 10 điều kiện vị trí: đổi cỡ thành 7 thì có lỗi tại ô cỡ nêu vị trí 8–10, không lưu được, 10 điều kiện còn nguyên; xóa điều kiện 8–10 rồi lưu được, tải lại vẫn 7 điều kiện. Đổi sang cỡ 5–7: lỗi "Điều kiện vị trí cần cỡ chùm cố định"; bấm "Bỏ mọi điều kiện vị trí", đồng ý: lưu được. Gửi thẳng `PUT` có điều kiện hở (vị trí 1–4, 6–10) hoặc chồng: bị từ chối.
  - **AC-104** *(Loại điều kiện vị trí)* Bài TSA, chùm cỡ 10: chỉ một điều kiện MAPID ở vị trí 2, không dạng, không độ khó: lưu được. Chỉ một điều kiện độ khó ở vị trí 2: lỗi "chưa phủ vị trí 1, 3–10". Bài V-ACT đã lưu có điều kiện chỉ MAPID ở một vị trí: mở, lưu không sửa, thân `PUT` không đổi, không có lỗi mới.
  - **AC-109** *(Tăng cỡ)* Bài TSA, chùm cỡ 10, ở web và gửi thẳng `PUT`: (1) chỉ một điều kiện MAPID ở vị trí 2, tăng cỡ lên 12: lưu được, không lỗi phủ; (2) mười điều kiện có cả dạng và độ khó phủ 1–10, tăng lên 12: lỗi dạng và lỗi độ khó cùng nêu vị trí 11–12, chặn lưu; (3) cỡ 10, mười điều kiện chỉ có dạng phủ 1–10 và một điều kiện độ khó ở vị trí 2: lỗi "Độ khó chưa phủ vị trí 1, 3–10", độ phủ của dạng không bù. Thu nhỏ cỡ vẫn báo điều kiện ngoài biên như AC-81.
  - **AC-82** *(Hình dạng)* Ngân hàng có câu con Đúng/Sai 2, 3, 4, 5 mệnh đề cùng mọi điều kiện khác của vị trí 3: chỉ chùm có câu con 3 hoặc 4 mệnh đề được chọn; kiểm tra, xem trước và lượt thật cho cùng kết quả.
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

- **Chùm trong khoảng (mới).** Dòng chùm khai được **số chùm** cố định hoặc từ a đến b, và **cỡ chùm** cố định hoặc từ c đến d câu con, cùng **tổng câu con** của dòng. Bộ sinh chọn số chùm và từng cỡ chùm sao cho tổng đúng bằng tổng câu con. Hai kiểu đang có (cỡ cố định, cỡ linh hoạt chỉ khai tổng) giữ nguyên nghĩa và dữ liệu. Giới hạn nhập: 1 ≤ a ≤ b ≤ 20; 2 ≤ c ≤ d ≤ 20; phải có **một số chùm nguyên k** trong [a, b] với k × c ≤ tổng câu con ≤ k × d. Sai thì lỗi số học tại ô và chặn lưu, ở cả form và máy chủ; lỗi này tách khỏi lỗi thiếu nguồn (thêm câu vào ngân hàng không sửa được lỗi số học). Ví dụ: 2–3 chùm, cỡ 4–4, tổng 9: không có k (8 hoặc 12), lỗi "Không chia được 9 câu thành 2–3 chùm cỡ 4"; tổng 8 hoặc 12: hợp lệ. Một dòng chỉ dùng một kiểu khai: gửi cùng lúc cặp cố định cũ (`setCount`, `setSize`) và khoảng mới thì máy chủ từ chối.
- **Mẫu của mỗi môn** (D-19): 3 chùm, không có câu đơn. Mẫu nạp một dòng chùm "3 chùm × 4–5 câu con, tổng 14" cho Vật lí (chỉ ghép được 5 + 5 + 4) và "3 chùm × 4–5, tổng 13" cho Hóa học, Sinh học (chỉ ghép được 5 + 4 + 4). Bộ sinh chọn chùm nào mang cỡ nào.
- **Giới hạn của ba môn Khoa học TSA** (D-19, theo SRS mục 6), áp cho cả môn, cộng mọi dòng: tổng số chùm của môn từ 2 đến 3; mỗi chùm 3–5 câu con; có ít nhất 1 câu điền định lượng — tức danh sách chỉ tiêu dạng phải có một mục Trả lời ngắn, "Ít nhất", tập định dạng **không trống** và chỉ gồm `INTEGER`, `DECIMAL`, `FRACTION`, với số **sau quy đổi** ≥ 1 (ví dụ "Ít nhất 0%" bị từ chối, "Ít nhất 0,1%" của 13 câu quy đổi 1 được nhận); số câu của môn là 14 / 13 / 13 ở bài FULL và bài theo phần Khoa học (ô mục tiêu của ba môn này bị khóa ở hai phạm vi đó), và bằng mục tiêu quản trị viên nhập ở bài theo môn (R-8; D-19a). Trong giới hạn đó quản trị viên thêm, xóa chùm (đổi số chùm hoặc thêm, xóa dòng chùm), đổi cỡ chùm, thêm dòng câu đơn. Ví dụ hợp lệ: Vật lí 2 chùm × 5 + 4 câu đơn = 14; không hợp lệ: 4 chùm, một chùm cỡ 6, 1 chùm, hoặc bỏ mục "Điền định lượng: Ít nhất 1".
  - **Phép kiểm khi nhiều dòng:** cấu hình hợp lệ khi tồn tại cách chọn số chùm nguyên kᵢ cho từng dòng chùm i, mỗi kᵢ nằm trong khoảng số chùm của dòng và chia được tổng câu con của dòng thành kᵢ chùm cỡ trong khoảng của dòng (R-5, phép kiểm một dòng), sao cho Σkᵢ nằm trong 2–3. Ví dụ hai dòng mỗi dòng 1–2 chùm cỡ 3–5, tổng 5 và 4: chọn k = 1, 1 → tổng 2 chùm, hợp lệ, dù tổng hai cận trên là 4. Hai dòng tổng 10 và 10 cỡ 3–5: mỗi dòng cần ít nhất 2 chùm → 4, không hợp lệ.
  - Dòng chùm kiểu cũ chỉ khai tổng câu con (không có số chùm, cỡ chùm) không dùng được ở ba môn này vì không kiểm được số chùm: lỗi tại dòng.
  - Vi phạm: lỗi ngay khi nhập tại ô liên quan, chặn lưu (kể cả lưu nháp); máy chủ dùng cùng phép kiểm, từ chối `PUT` trái giới hạn, kể cả `PUT` bỏ mục "Điền định lượng". Giới hạn chung 1–20 của chùm trong khoảng chỉ áp ở môn khác. Lệch mục tiêu số câu (thiếu, vượt) không phải vi phạm giới hạn cứng: lưu nháp được, chặn kiểm tra và công bố (R-9).
- **Phần mới so với hai kiểu chùm đang có:** (1) khai khoảng số chùm và khoảng cỡ chùm trên cùng một dòng (đang có: cặp cố định, hoặc chỉ tổng); (2) giới hạn số chùm tính trên cả môn qua nhiều dòng; (3) giới hạn riêng của kỳ TSA cho ba môn Khoa học, khai trong hồ sơ cấu trúc của kỳ chứ không viết cứng theo mã kỳ như `SubjectFormLimits` của HSA, QDA.
- **Chỉ tiêu "ít nhất N" theo dạng trả lời (mới).** Mỗi môn khai được một danh sách chỉ tiêu dạng; mỗi mục gồm: dạng trả lời, **tập định dạng nhập** (`answerFormat`, tùy chọn; để trống là mọi định dạng), toán tử "Đúng" hoặc "Ít nhất", và N (số nguyên ≥ 1).
  - **Đơn vị đếm** là câu đánh số: câu đơn, và **từng câu con** của chùm xét riêng theo dạng và định dạng của chính nó. Không lọc cả chùm: chùm có một câu con điền định lượng và chín câu con khác dạng vẫn đóng góp đúng 1 vào mục "Điền định lượng".
  - Một câu đánh số khớp mục khi cùng dạng và (tập định dạng trống hoặc định dạng của câu nằm trong tập). Câu trả lời ngắn không khai định dạng không khớp mục có tập định dạng.
  - **Danh sách chỉ có "Đúng"** giữ nguyên nghĩa đang có: tổng các N phải bằng số câu của môn (`SubjectQuota.java:10`), dữ liệu cũ không đổi.
  - **Danh sách có ít nhất một mục "Ít nhất":** tổng mọi N ≤ số câu của môn. Mỗi mục "Đúng N" vẫn phải **bằng đúng N trên cả đề** đã sinh, kể cả câu con; câu ngoài số đã khai chỉ được thuộc mục "Ít nhất" hoặc dạng không có mục "Đúng" nào. Ví dụ Hóa 13 câu với "Một lựa chọn: Đúng 10" và "Điền định lượng: Ít nhất 1": đề 10 Một lựa chọn + 2 câu số + 1 Đúng/Sai đạt; đề 11 Một lựa chọn + 2 câu số không đạt, kể cả khi câu Một lựa chọn thứ 11 là câu con của chùm. Tổng N vượt số câu: lỗi tại danh sách, chặn lưu.
  - Hai mục cùng dạng và cùng tập định dạng: lỗi trùng, chặn lưu. Hai mục cùng dạng mà tập định dạng giao nhau: lỗi chồng, chặn lưu; tập định dạng để trống là mọi định dạng nên chồng với mọi mục cùng dạng. Hai mục khác dạng không bao giờ chồng.
  - Mẫu đặt cho mỗi môn Khoa học một mục: Trả lời ngắn, định dạng {`INTEGER`, `DECIMAL`, `FRACTION`}, Ít nhất 1 (gọi là "Điền đáp án định lượng"). Câu điền của môn khác không bù được.
- **Kiểm tra khả thi đồng thời.** Kiểm tra phải trả lời câu "có tồn tại một đề thỏa cùng lúc" số chùm, cỡ chùm, tổng câu con, lớp, độ khó, chỉ tiêu dạng trả lời và quy tắc MAPID của môn, kể cả khi từng chỉ tiêu xét riêng đều đủ nguồn.
- **Ma trận chuyên đề × độ khó** (phụ lục B): mẫu nạp cho mỗi môn một bảng phân bổ theo chuyên đề và độ khó ở mức **Bắt buộc** (D-20): mọi dòng tham gia kiểm tra khả thi, sinh đề và công bố. Thiếu nguồn thì kiểm tra báo thiếu **theo từng dòng chuyên đề** (dòng, độ khó, cần bao nhiêu, có bao nhiêu); hệ thống không tự bỏ hay nới dòng nào. Quản trị viên tự nới bằng cách chuyển từng dòng sang Chỉ đối chiếu, hoặc sửa số của ô; dòng Chỉ đối chiếu vẫn hiện số mục tiêu và số thực tế của đề ở màn xem trước. Bảng này phải dùng được **cùng lúc** với quy tắc MAPID của môn (hiện trạng: `topicQuotas` bị bỏ qua khi mục có `mapidMode`). Cách đếm (D-16):
  - Mỗi **ô có số n > 0** của dòng Bắt buộc là một mức tối thiểu: đề có ít nhất n câu đánh số mang MAPID của dòng (nút hoặc nút con), **đúng khối lớp của dòng** (cột Lớp của phụ lục B) và đúng độ khó của ô. Ô "–" (0) **không** là ràng buộc: không cấm câu của chuyên đề đó ở độ khó đó.
  - Đơn vị đếm là câu đánh số; câu con của chùm đếm theo MAPID, khối lớp và độ khó của chính nó.
  - Một câu đánh số chỉ được tính cho **một** ô Bắt buộc trong cả bảng, kể cả khi nó khớp nhiều dòng. Bảng đạt khi **tồn tại** một cách gán câu vào ô thỏa cùng lúc mọi ô Bắt buộc; kết quả không phụ thuộc thứ tự dòng hay thứ tự câu (không được gán tham lam rồi báo thiếu giả). Ví dụ: hai dòng Sinh 11 "Trao đổi chất ở thực vật" và "ở động vật" cùng nút `SINH11-12819`, cùng mức Thông hiểu 1: cần 2 câu khác nhau thuộc nút đó mức Thông hiểu. Ví dụ tranh câu: ô A nhận câu X hoặc Y, ô B chỉ nhận X: đề có X và Y là đạt (X cho B, Y cho A) dù A đứng trước B.
  - Dòng Chỉ đối chiếu không tham gia phép gán: số thực tế của nó là số câu đánh số của đề khớp dòng (MAPID, lớp, độ khó), đếm độc lập, có thể trùng câu với dòng khác. Nhờ vậy số hiện ở xem trước là xác định.
  - **Không cộng hai lần với độ khó dòng.** FTM R-16 chỉ so phân bố độ khó **khai ở dòng lấy câu** (`row.matrix`) với độ khó mức môn; ô của bảng chuyên đề và điều kiện vị trí câu con không phải khai báo độ khó dòng, không cộng vào phép so của R-16. Bảng chuyên đề vẫn ràng buộc đề theo các mục trên.
  - **Bảng chuyên đề và chùm** (D-24). Câu con của chùm đếm theo MAPID, khối lớp, độ khó của chính nó, nên một chùm có thể đóng góp cho nhiều dòng chuyên đề. Chùm là **đơn môn** nhưng **không cần đơn lớp**. Ví dụ cách đóng chùm thỏa mẫu (3 chùm, phụ lục B Bắt buộc) theo khối lớp: Vật lí (lớp 10/11/12 = 5/5/4, chùm 5 + 5 + 4) mỗi chùm một lớp, ví dụ chùm lớp 10 gồm Động học 2 (NB, TH), Động lực học 1 (TH), Năng lượng 1 (VD), Động lượng 1 (VD); Hóa học (3/5/5, chùm 5 + 4 + 4): chùm (3 câu lớp 10 + 1 câu lớp 11), chùm (4 câu lớp 11), chùm (5 câu lớp 12); Sinh học (3/3/7): chùm (3 lớp 10 + 1 lớp 11), chùm (2 lớp 11 + 2 lớp 12), chùm (5 lớp 12). Vì chùm nhỏ nhất là 4 câu, Hóa và Sinh **không thể** có ba chùm mỗi chùm một lớp. Hướng dẫn soạn chùm TSA cho chuyên môn: câu con của một chùm trải nhiều chương, và ở Hóa, Sinh có chùm trải hai khối lớp; chùm chỉ một chương không bao giờ thỏa được bảng Bắt buộc. Thiếu nguồn báo theo từng dòng chuyên đề; quản trị viên nới từng dòng. Bộ nguồn kiểm thử có đủ từng ô của cả ba môn, gồm ít nhất một chùm trải lớp ở Hóa và ở Sinh.
  - Bảng của TSA chứa được tới 20 dòng mỗi môn (mẫu dùng 11, 13, 11); giới hạn 8 dòng `topicQuotas` mặc định của kỳ khác không đổi. Chuyển dòng từ Bắt buộc về Chỉ đối chiếu không bao giờ chặn lưu.
  - **Bảng chuyên đề và quy tắc nguồn của môn.** Dòng Bắt buộc mà **không mã nào** giao với nguồn của môn (không nút nào của dòng nằm trong nhánh nguồn, và nhánh nguồn không nằm trong nhánh của nút nào của dòng): lỗi xung đột cấu hình tại dòng đó, có hay không có câu. Dòng có **ít nhất một** mã giao với nguồn: không lỗi cấu hình; dòng chỉ đếm câu thuộc phần giao, và chỉ báo thiếu nguồn khi phần giao không đủ câu. Đây là kiểm tra riêng của bảng chuyên đề, không dùng luật xung đột của quy tắc nhóm (`MapidRuleConflicts`) và không đổi quy tắc ngân sách MAPID.
- **Một đồng hồ.** Ba môn dùng chung 60 phút của phần (R-11). Bài theo một môn Khoa học có thời lượng riêng do quản trị viên nhập (R-8).
- **Chùm liên môn:** hoãn, chờ chuyên môn (D-21). Chùm có nội dung liên môn vẫn nằm trong đúng một môn như mọi câu của ngân hàng.
- Nguồn: SRS mục 3, 6, phụ lục B; AC04.
- Tiêu chí chấp nhận:
  - **AC-21** Bài từ `TSA_PART_SCIENCE`: cây bên trái hiện Khoa học với ba môn; mỗi môn hiện chỉ tiêu lớp và độ khó đúng bảng trên, một dòng chùm "3 chùm × 4–5 câu, tổng n câu" (n = 14, 13, 13), không có dòng câu đơn, chỉ tiêu "Điền đáp án định lượng: ít nhất 1", và bảng chuyên đề của phụ lục B ở mức Bắt buộc.
  - **AC-22** Vật lí 14 câu chỉ lấy chùm, ngân hàng chỉ có chùm cỡ 5, 5, 4 thỏa điều kiện: đề lấy đúng ba chùm đó, tổng 14. Ngân hàng chỉ có ba chùm cỡ 5 (không ghép ra 14 với 3 chùm cỡ 4–5): kiểm tra báo lỗi chặn tại Vật lí, nêu số chùm, cỡ chùm và tổng cần.
  - **AC-91** *(Giới hạn Khoa học TSA)* Ở Vật lí bài FULL: đổi thành 2 chùm × 5 và thêm dòng câu đơn 4 câu: lưu được; ô mục tiêu 14 không sửa được. Đổi số chùm thành 4, hoặc cỡ thành 3–6, hoặc thêm dòng chùm thứ hai khiến tổng số chùm tối thiểu của môn thành 4, hoặc chỉ còn 1 chùm, hoặc xóa mục "Điền định lượng: Ít nhất 1", hoặc đổi dòng chùm sang kiểu chỉ khai tổng, hoặc đổi mục câu số thành "Ít nhất 0%", hoặc để tập định dạng của mục đó trống: lỗi ngay tại ô, không lưu được; gửi thẳng `PUT` cùng dữ liệu: máy chủ từ chối với cùng lỗi, revision không đổi. Hai dòng chùm 1–2 × 3–5 tổng 5 và 4 cùng 1 dòng câu đơn 5 câu: lưu được ở cả web và máy chủ.
  - **AC-105** *(Bộ sinh giữ giới hạn liên dòng)* Vật lí 14: dòng A 2–3 chùm × 3–5, tổng 9; dòng B 1 chùm × 5. Ngân hàng có, cho A, cả cặp chùm 4 + 5 và bộ ba chùm 3 + 3 + 3 (ngữ liệu khác nhau), mọi điều kiện khác thỏa. Mọi đề sinh ra (danh sách hạt giống cố định) dùng A = 4 + 5 và B = 5, tổng 3 chùm, không bao giờ 3 + 3 + 3 + 5. Rút cặp 4 + 5 khỏi trạng thái Sẵn sàng, giữ 3 + 3 + 3: cấu trúc vẫn lưu được; kiểm tra toàn bài báo thiếu nguồn tại Vật lí (không ghép được đề ≤ 3 chùm); không sinh, không công bố. Bài theo môn Vật lí: mục tiêu sửa được thành 10, giới hạn chùm và câu số vẫn áp. Cùng thao tác ở môn Hóa học của bài HSA: theo giới hạn HSA như hôm nay.
  - **AC-23** (SRS AC04) Khoa học đủ 40 câu theo lớp và độ khó, Vật lí có 3 câu điền định lượng, Hóa học không có câu nào: kiểm tra báo lỗi chặn trỏ môn Hóa học: "Hóa học có đủ 13 câu theo lớp, nhưng chưa ghép được đề có ít nhất 1 câu điền định lượng cùng các điều kiện chùm hiện tại." Vật lí và Sinh học không có lỗi này.
  - **AC-24** Một câu con dạng điền định lượng nằm trong chùm của Hóa học đủ để AC-23 hết lỗi; một câu trả lời ngắn không có `answerFormat` số thì không đủ.
  - **AC-83** *(Đếm chỉ tiêu dạng)* Hóa học 13 câu, chỉ tiêu "Điền định lượng ít nhất 1": (a) 0 câu số: lỗi; (b) 1 câu con `DECIMAL` trong chùm cùng 1 câu con trả lời ngắn không định dạng: đạt, đếm là 1; (c) 2 câu số: đạt, đếm là 2, 11 câu còn lại dạng nào cũng được. Thêm "Một lựa chọn: đúng 10": tổng 11 ≤ 13, lưu được; đổi thành "đúng 13": tổng 14 > 13, lỗi tại danh sách. Hai mục "Trả lời ngắn {`DECIMAL`}" và "Trả lời ngắn {`DECIMAL`, `INTEGER`}": lỗi chồng. Bài V-ACT có danh sách chỉ tiêu "Đúng" cũ: mở, lưu không sửa, thân `PUT` không đổi.
  - **AC-25** *(Từ chối, phép kiểm chung, trên một dòng chùm Đọc hiểu tùy chỉnh — môn không chịu D-19)* Nhập số chùm 2–3, cỡ 3–5, tổng câu con 16: lỗi tại ô tổng ("Tối đa 15 câu với 3 chùm × 5"), không gửi `PUT`. Gửi thẳng API cùng dữ liệu: máy chủ trả lỗi trường, cấu trúc đã lưu không đổi. Số chùm 2–3, cỡ 4–4: tổng 9 bị từ chối, tổng 8 và 12 lưu được. Số chùm 3–2 (cận đảo), số chùm 0, cỡ 1: lỗi tại ô. Gửi cùng lúc `setCount = 2` và khoảng số chùm 2–3: máy chủ từ chối.
  - **AC-26** Bài HSA, V-ACT có chùm cỡ cố định hoặc cỡ linh hoạt lưu trước khi có "chùm trong khoảng": mở, lưu không sửa thì thân `PUT` giống bản đã nạp; đề sinh ra với cùng hạt giống không đổi.
  - **AC-27** Môn Vật lí của mẫu: bảng chuyên đề hiện 11 dòng của phụ lục B, mức Bắt buộc, với số Nhận biết / Thông hiểu / Vận dụng. Ngân hàng không có câu "Động lượng" mức Vận dụng: kiểm tra báo lỗi chặn tại dòng "Động lượng" ("cần 1 câu Vận dụng, có 0"), không sinh đề, không công bố được; các dòng khác không bị bỏ. Quản trị viên chuyển dòng đó sang Chỉ đối chiếu: lỗi hết, đề sinh được, màn xem trước hiện dòng đó 0/1.
  - **AC-84** *(Đếm bảng chuyên đề)* Sinh học của mẫu (hai dòng Sinh 11 cùng `SINH11-12819` mức Thông hiểu 1, cả hai Bắt buộc). Ngân hàng chỉ có 1 câu lớp 11 thuộc nút đó mức Thông hiểu: kiểm tra báo lỗi chặn (cần 2, có 1); thêm một câu thứ hai: đạt. Câu cùng nút mức Thông hiểu nhưng khối lớp 12: không tính. **Ô "–" (Vật lí):** sửa ô Nhận biết của dòng "Động học" (lớp 10) từ 1 về 0, giữ Thông hiểu 1; dùng chỗ vừa giải phóng cho một câu "Động lượng" lớp 10 mức Nhận biết (ô "–" của dòng Động lượng Bắt buộc): không lỗi; lớp vẫn 5/5/4, độ khó vẫn 3/5/6; xem trước hiện Động lượng VD 1/1. Đối chứng: thay vào đó chuyển dòng "Sóng" (lớp 11) sang Chỉ đối chiếu và dùng chỗ đó cho cùng câu Động lượng lớp 10: lỗi lệch lớp (6/4/4 so với 5/5/4). Tranh câu: ô A nhận X hoặc Y, ô B chỉ nhận X, đề có X, Y: đạt, ở mọi thứ tự dòng. Bảng 13 dòng Bắt buộc của Hóa học khi môn ở chế độ "Theo ma trận MAPID": lưu được (không có lỗi giới hạn 8 dòng), bảng vẫn có hiệu lực. Chuyển cả 13 dòng về Chỉ đối chiếu: lưu được.
  - **AC-92** *(R-16 và bảng chuyên đề)* Vật lí có độ khó mức môn 3/5/6 Bắt buộc và bảng chuyên đề Bắt buộc 3/5/6: dòng chùm khai độ khó 3/5/6: lưu được, R-16 không báo vượt (không cộng ô bảng chuyên đề). Dòng chùm khai 3/5/7: lỗi R-16 "vượt Vận dụng 7/6". Độ khó mức môn ở Chỉ đối chiếu, dòng khai hết 2/5/7: kết quả theo FTM R-16 mục kiểm khi mọi dòng đã khai (lệch 2 ≠ 3 ở Nhận biết, 7 ≠ 6 ở Vận dụng), cùng mã lỗi và mức như môn DS của kỳ khác.
  - **AC-28** *(Giới hạn)* Bài HSA Lí vẫn chịu `SECTION_SET_COUNT_RANGE`, `SHORT_ANSWER_MIN` như hôm nay; bài TSA không bao giờ nhận hai mã đó (TSA dùng chỉ tiêu khai trong cấu trúc).

### R-6 Quy tắc MAPID cho TSA

- Năm môn của TSA dùng bộ chọn MAPID kiểu HSA với luồng `ROW_RULES` (quy tắc ở mức môn và quy tắc riêng của từng dòng), hai chế độ "Không giới hạn MAPID" và "Theo ma trận MAPID", bốn loại quy tắc (phải xuất hiện, số lượng Đúng N / Ít nhất N, chỉ xuất hiện ở nhóm này, chỉ lấy nguồn từ các MAPID). Nghĩa của từng loại, quy tắc ngân sách lồng nhau, mã `MAPID_RULE_CONFLICT` và các loại xung đột giữ nguyên như FTM R-5, R-18; một dòng là một nhóm.
- Cây chọn giới hạn trong cây kiến thức của môn. Một câu có nhiều MAPID chỉ đếm một lần trong cùng một chỉ tiêu. Câu con của chùm và câu chọn ngẫu nhiên đều tính vào số của phạm vi chứa nó.
- **Mẫu và ánh xạ.** Mẫu nạp nguồn MAPID của dòng theo cột "MAPID ứng viên" ở phụ lục A (Toán) và nguồn của dòng chùm Đọc hiểu ở phụ lục B. Ba môn Khoa học của mẫu ở chế độ "Không giới hạn MAPID"; chuyên đề của phụ lục B đi vào bảng chuyên đề Bắt buộc (R-5). Bảng ánh xạ là **ứng viên cấp chương, chờ chuyên môn xác nhận** (D-18); nút sai được sửa trong tệp mẫu, không đổi mã nút trong danh mục.
- **Mã trong mẫu, UUID trong bài.** Mẫu lưu MAPID bằng mã nút (ví dụ `2D1`, `VAN12-13282`) kèm tên để hiện. Mã được đổi sang nút của **môi trường đang chạy** đúng một lần, lúc tạo bài từ mẫu; quy tắc của bài lưu UUID như mọi quy tắc MAPID hôm nay. Mã không tìm thấy hoặc nút đã ngừng dùng thì giữ lại trong bài dưới dạng "mã chưa giải" kèm tên, để hiện và để quản trị viên chọn lại; không bao giờ lưu UUID của môi trường khác.
- **Bổ sung mapping về sau** (thêm nút vào danh mục) không tự đổi bài đã tạo: bản nháp vẫn hiện "Chờ mapping" cho tới khi quản trị viên chọn lại nút; bài đã công bố và phiên bản đã giao không đổi.
- **"Chờ mapping" là trạng thái của dòng, không của môn.** Dòng có ít nhất một mã chưa giải hiện "Chờ mapping (k/n mã)" ngay tại dòng và là lỗi chặn công bố tại đúng dòng đó. Hệ thống không tự bỏ mã, không tự đổi chế độ MAPID của môn, không bỏ quy tắc nguồn của môn hay quy tắc của dòng khác. Quản trị viên hết lỗi bằng một trong hai cách: chọn nút thay cho mã chưa giải, hoặc xóa mã đó khỏi quy tắc của dòng (nếu là mã cuối cùng thì quy tắc của dòng bị bỏ, dòng chỉ còn chịu quy tắc của môn). Khác với lựa chọn chủ động "Không giới hạn MAPID" ở mức môn.
- Việc nạp mẫu và tạo bài không lỗi khi có mã chưa giải.
- **Mã chưa giải ở bảng chuyên đề Khoa học** (dòng của phụ lục B, không phải dòng lấy câu). Dòng chuyên đề có mã chưa giải hiện "Chờ mapping (k/n mã)" ngay tại dòng chuyên đề trong khối bảng của môn; số mục tiêu của các ô giữ nguyên; chế độ MAPID của môn không đổi. Dòng Bắt buộc có mã chưa giải là lỗi chặn công bố tại dòng đó. Quản trị viên hết lỗi bằng: chọn nút thay cho mã; xóa mã (nếu là mã cuối cùng, dòng không còn MAPID: lỗi "Dòng chuyên đề cần ít nhất một MAPID" cho tới khi chọn nút hoặc chuyển dòng sang Chỉ đối chiếu); hoặc chuyển dòng sang Chỉ đối chiếu (dòng vẫn giữ mã chưa giải để hiện). Lưu, tải lại giữ nguyên trạng thái.
- Nguồn: SRS mục 3, mục 9 (đoạn cuối); FTM R-5, R-18; quyết định 2026-11-26.
- Tiêu chí chấp nhận:
  - **AC-29** Môn Toán của bài TSA: màn sửa dòng vị trí 22 có bảng quy tắc MAPID riêng của dòng với nguồn `2D1`; cây chọn chỉ có nút của môn Toán.
  - **AC-30** Môn Toán "Tùy chỉnh": toàn môn "đúng 3 câu Hàm số", dòng Điền đáp án "ít nhất 2", dòng Đúng/Sai "ít nhất 2": ô số báo giới hạn ngay khi gõ theo quy tắc ngân sách lồng nhau, không lưu được; đổi toàn môn thành "ít nhất 3": lưu được, hiện "Đã đủ nhờ các nhóm".
  - **AC-31** Xóa (ngừng dùng) nút MAPID của vị trí 5 trong danh mục thử nghiệm rồi tạo bài từ mẫu: dòng 5 hiện "Chờ mapping (1/1 mã)"; kiểm tra toàn bài có một lỗi chặn trỏ dòng 5; chế độ MAPID của môn và quy tắc của các dòng khác không đổi. Chọn lại nút cho dòng 5, hoặc xóa mã đó khỏi dòng 5: lỗi hết.
  - **AC-85** *(Mất một phần)* Ngừng dùng `2H5` nhưng giữ `2H2`, tạo bài: dòng 35 hiện "Chờ mapping (1/2 mã)", quy tắc nguồn của dòng vẫn còn `2H2`; lỗi chặn tại dòng 35 cho tới khi chọn lại hoặc xóa `2H5`.
  - **AC-86** *(Hai môi trường)* Cùng mẫu `TSA_PART_MATH`, hai CSDL có nút `2D1` với hai UUID khác nhau: bài tạo ở mỗi nơi lưu UUID của chính nơi đó; dòng 22 ở cả hai nơi lấy đúng câu thuộc `2D1` của nơi đó. Tạo bài khi chưa có `2D1`, sau đó thêm `2D1` vào danh mục: bản nháp vẫn "Chờ mapping" ở các dòng dùng `2D1` cho tới khi chọn lại; một bài đã công bố trước đó không đổi.
  - **AC-93** *(Mã chưa giải ở bảng chuyên đề)* Môi trường thiếu `LY12-851`, tạo bài từ `TSA_PART_SCIENCE`: dòng chuyên đề "Vật lí nhiệt, khí lí tưởng" hiện "Chờ mapping (1/2 mã)", vẫn giữ `LY12-834` và số 1/–/1; Vật lí vẫn "Không giới hạn MAPID"; kiểm tra có một lỗi chặn trỏ đúng dòng chuyên đề đó. Chọn lại nút, hoặc chuyển dòng sang Chỉ đối chiếu: lỗi hết; lưu, tải lại vẫn vậy, mục tiêu các ô không đổi.
  - **AC-106** *(Bảng chuyên đề và nguồn)* Vật lí tùy chỉnh: quy tắc nguồn của môn chỉ `LY12-834`; ma trận lớp và độ khó mức môn chuyển Chỉ đối chiếu; các dòng chuyên đề khác chuyển Chỉ đối chiếu; dòng "Vật lí nhiệt, khí lí tưởng" (`LY12-834`, `LY12-851`, 1/–/1) Bắt buộc; dòng chùm 5 + 5 + 4. (a) Kiểm tra cấu trúc ở bước 2 (không dùng ngân hàng, D-25): không có lỗi xung đột tại dòng chuyên đề. (b) Bộ nguồn kiểm thử riêng của ca này: ba chùm 5, 5, 4 câu con, mọi câu con lớp 12 mang `LY12-834` hoặc nút con của nó, môn có ít nhất một câu điền định lượng, có ít nhất một câu con Nhận biết và **đúng một** câu con Vận dụng (gọi là câu V): kiểm tra toàn bài đạt, đề sinh được. (c) Cùng bộ nguồn, chỉ đổi độ khó của câu V thành Thông hiểu, mọi thuộc tính khác giữ nguyên: bước 2 vẫn không lỗi; bước 4 báo thiếu nguồn "Vật lí nhiệt, khí lí tưởng · Vận dụng: cần 1, có 0". (d) Đổi dòng chỉ còn `LY12-851`, giữ nguyên ngân hàng: lỗi xung đột cấu hình tại dòng ngay ở bước 2, kể cả khi ngân hàng có câu `LY12-851`.
  - **AC-32** Một câu gắn cả `2D1` và `2D4`, quy tắc toàn môn "đúng 1 câu thuộc `2D1` hoặc `2D4`": câu đó được đếm là 1.

### R-7 Dạng câu và chấm điểm của kỳ TSA

- **Điểm.** Mỗi câu đánh số tối đa 1 điểm; sai hoặc bỏ trống 0 điểm; không trừ điểm. Điểm phần bằng tổng điểm câu của phần; điểm bài FULL bằng tổng ba phần. Không quy đổi, không làm tròn ngoài cách đang có của `RAW`.
- **Bảng dạng câu của TSA:**

  | Dạng của SRS | Loại câu dùng | Cách chấm trong bài TSA |
  |---|---|---|
  | Một lựa chọn | `SINGLE_CHOICE`, mẫu đòi đúng 4 phương án | Đúng phương án thì đủ điểm. Đảo phương án giữ ánh xạ như hôm nay |
  | Đúng/Sai nhiều ý | `TRUE_FALSE`, mẫu đòi 3 **hoặc** 4 mệnh đề | **Chấm trọn câu:** mọi mệnh đề đúng mới đủ điểm; sai hoặc bỏ trống một mệnh đề thì 0 |
  | Điền đáp án | `SHORT_ANSWER` | So khớp chính xác với các đáp án đã khai, như hôm nay. Chỉ nhận biến thể đã khai ("0,25" và "0.25" phải cùng được khai mới cùng đúng) |
  | Kéo thả | `MATCHING` (D-12) | **Chấm trọn câu:** mọi mục trái ghép đúng mới đủ điểm; sai hoặc bỏ trống một mục thì 0 |
  | Câu chùm | `QUESTION_SET` | Chấm từng câu con độc lập theo dạng của nó; ngữ liệu không có điểm |

- **Điều kiện hình dạng nhiều giá trị (mới).** Điều kiện hình dạng của nhóm và của vị trí câu con nhận được một **tập** giá trị cho mỗi trường (ví dụ số mệnh đề ∈ {3, 4}); dữ liệu một giá trị đang có giữ nguyên nghĩa. Áp như nhau cho câu đơn và câu con, và như nhau ở kiểm tra, xem trước, lượt thật. Mẫu TSA đặt {3, 4} mệnh đề cho mọi nhóm, vị trí Đúng/Sai và {4} phương án cho mọi nhóm, vị trí Một lựa chọn.

- **Chấm trọn câu là quy tắc của kỳ, không phải của câu** (D-5). Trong bài TSA, mọi câu Đúng/Sai và Ghép đôi được chấm trọn câu, dù câu đó trong ngân hàng khai chấm theo từng mệnh đề, theo bảng, hay theo từng cặp. Cùng câu đó dùng ở kỳ khác vẫn chấm theo cách của kỳ đó. Kết quả của câu chấm trọn chỉ có ba trạng thái: đúng, sai, bỏ trống; không có "đúng một phần".
- **Chỉ năm loại câu** (D-23, Q-7). Mọi câu đánh số trong bài TSA, **kể cả câu con của chùm**, chỉ là Một lựa chọn, Đúng/Sai, Trả lời ngắn hoặc Ghép đôi; Bộ câu hỏi chỉ là vỏ chứa. Không có Nhiều đáp án, Điền khuyết, Tự luận: form TSA không hiện ba loại này; máy chủ từ chối, khi lưu, mọi cấu trúc TSA **khai** một trong ba loại này ở bất kỳ trường nào: loại của nhóm (`questionType`), loại câu con của chùm (`childAnswerType`), loại của điều kiện vị trí (`childConditions[].answerType`), mục chỉ tiêu dạng trả lời; bộ lọc nguồn của bài TSA loại mọi câu đơn thuộc ba loại này và mọi chùm có **bất kỳ** câu con thuộc ba loại này, ở kiểm tra, xem trước và lượt thật. Mỗi câu đánh số 1 điểm; không có trạng thái chờ chấm tay (AC-59).
- **Hình dạng theo loại thật của từng câu đánh số.** Điều kiện hình dạng của TSA áp theo loại thật của từng câu đánh số, kể cả câu con ở chùm không khai loại cho từng vị trí (chùm Khoa học hỗn hợp): câu Một lựa chọn có đúng 4 phương án, câu Đúng/Sai có 3 hoặc 4 mệnh đề. Chùm có một câu con vi phạm thì cả chùm bị loại; không ép cả chùm về một dạng.
- **Hiện cho quản trị viên và học viên.** Màn sửa dòng Đúng/Sai và Kéo thả của TSA ghi "Đúng trọn câu mới được điểm". Màn chuẩn bị và màn xem lại của học viên ghi cùng ý ở câu thuộc hai dạng này. Yêu cầu làm tròn của câu điền (`inputHint`) hiện ngay tại câu như hôm nay.
- **Câu con.** Chấm trọn câu áp cho câu Đúng/Sai và Ghép đôi ở mọi chỗ trong bài TSA, kể cả khi là câu con của chùm. Chấm thử ở xem trước và chấm lượt thật dùng cùng chính sách và cho cùng kết quả trên cùng câu trả lời.
- **Phiên bản đã giao.** Lượt chấm theo phiên bản câu hỏi và cấu hình đã chụp lúc lượt bắt đầu (`questionId`, `questionVersionNo`, kể cả câu con), dù bản mới được công bố khi lượt còn đang làm, dù học viên tiếp tục trên thiết bị khác. Lượt bắt đầu sau khi công bố dùng bản mới. Công bố bản sửa không đổi kết quả đã có.
- Nguồn: SRS mục 7; AC07; `ItemGrader.java`, `GradingPolicies.java`.
- Tiêu chí chấp nhận:
  - **AC-33** (SRS AC07) Trong một lượt TSA: câu Đúng/Sai 4 mệnh đề trả lời đúng 3 nhận 0 điểm; câu kéo thả 4 vị trí sai 1 nhận 0 điểm; chùm 3 câu con đúng 2 nhận 2 điểm; mỗi câu đúng hết nhận 1 điểm.
  - **AC-34** Câu Đúng/Sai trong ngân hàng khai chấm theo từng mệnh đề (mỗi mệnh đề 0,25): dùng trong bài TSA, đúng 3 trên 4 nhận 0; chính câu đó trong bài THPTQG vẫn chấm theo cách của THPTQG như hôm nay.
  - **AC-35** Câu Đúng/Sai bỏ trống cả 4 mệnh đề: trạng thái bỏ trống, 0 điểm. Trả lời 3 mệnh đề đều đúng, bỏ trống 1: trạng thái sai, 0 điểm.
  - **AC-36** Câu điền có đáp án khai "0,25": học viên nhập "0,25" nhận 1 điểm; nhập "0.25" nhận 0 điểm; khai thêm "0.25" ở phiên bản câu mới thì lượt mới nhận 1 điểm, lượt cũ không đổi.
  - **AC-37** Bài FULL nộp với 30 câu Toán đúng, 12 câu Đọc hiểu đúng, 25 câu Khoa học đúng: kết quả hiện 67/100, điểm phần 30/40, 12/20, 25/40.
  - **AC-38** (SRS AC07, vế sau) Lượt có quyền xem đáp án (`result_view` là `SCORE_AND_ANSWERS` hoặc `FULL_SOLUTION`): sau khi công bố bản sửa đổi đáp án một câu, mở lại kết quả và xem lại của lượt đã nộp trước đó: điểm, đáp án đúng hiển thị và trạng thái từng câu không đổi. Đối chứng: lượt đã chấm của chính người gọi, cùng đề, quyền `SCORE` (chỉ xem điểm, `BundleResultView`): kết quả vẫn có điểm như trước, không có nội dung đáp án; gọi xem lại trả 403 `REVIEW_NOT_INCLUDED` (luật quyền đang có, LT mục 10, `AttemptResultService.java:340`); TSA không đổi luật này.
  - **AC-87** *(Câu con, một bộ dữ liệu cho chấm thử và chấm thật)* Chùm có ba câu con: Đúng/Sai 4 mệnh đề, Ghép đôi 3 cặp, Một lựa chọn. Bốn bộ trả lời: (a) Đúng/Sai sai 1 ý, Ghép đôi đúng hết, Một lựa chọn đúng → 2 điểm; (b) Đúng/Sai đúng hết, Ghép đôi sai 1 cặp, Một lựa chọn đúng → 2; (c) bỏ trống hết → 0, cả ba bỏ trống; (d) đúng hết → 3. Chấm thử ở xem trước và chấm lượt thật cho cùng điểm, cùng trạng thái từng câu con.
  - **AC-88** *(Đổi phiên bản giữa lượt)* Học viên bắt đầu lượt trên phiên bản câu A; quản trị viên công bố phiên bản B đổi đáp án một câu con Ghép đôi; học viên tiếp tục trên thiết bị khác rồi nộp: lượt hiện và chấm theo A (nội dung, đáp án, điểm). Lượt mới bắt đầu sau đó dùng B.
  - **AC-94** *(Loại câu trong chùm)* Ba chùm Khoa học cùng thỏa mọi điều kiện khác: chùm có một câu con Tự luận, chùm có một câu con Một lựa chọn 3 phương án, chùm có một câu con Đúng/Sai 5 mệnh đề: cả ba bị loại; chùm đối chứng hỗn hợp hợp lệ (Một lựa chọn 4 phương án, Đúng/Sai 4 mệnh đề, Trả lời ngắn `DECIMAL`) được chọn. Kết quả như nhau ở kiểm tra, xem trước, lượt thật. Gửi `PUT` cho bài TSA, mỗi lần một trường khai loại cấm: nhóm `ESSAY`; nhóm `QUESTION_SET` có `childAnswerType = ESSAY`; chùm cỡ 10 phủ đủ điều kiện vị trí, vị trí 3 `answerType = MULTIPLE_CHOICE`; chỉ tiêu dạng có mục `CLOZE`: cả bốn bị từ chối khi lưu, revision không đổi. Form TSA không có ba loại này trong mọi danh sách dạng.
  - **AC-39** *(Không đổi kỳ khác)* Bộ kiểm thử chấm điểm của 9 kỳ hiện có chạy lại cho cùng kết quả; câu Ghép đôi trong bài V-SAT vẫn chấm theo từng cặp.

### R-8 Phạm vi bài: đầy đủ, theo phần, theo môn hoặc chủ đề

- **Đầy đủ:** nạp ba phần theo thứ tự; Khoa học đủ ba môn.
- **Theo phần:** chọn Toán học, Đọc hiểu hoặc Khoa học; kế thừa cấu trúc, thời lượng và điểm của phần.
- **Theo môn hoặc chủ đề:** chọn một trong năm môn. "Theo chủ đề" là bài theo môn có quy tắc MAPID nguồn và chỉ tiêu riêng; không có phạm vi thứ tư. Quản trị viên đặt số câu, thời lượng, thang điểm của bài luyện.
- **Thời lượng riêng.** Bài `SUBJECT` của TSA bắt buộc có thời lượng do quản trị viên nhập ở bước 1; để trống thì lưu nháp được, công bố bị chặn với lỗi trỏ ô thời lượng.
- **Số liệu thực tế.** Khi số câu, thời gian hoặc điểm khác mẫu (kể cả bài FULL đã sửa), mọi chỗ hiện số (bước 1, tổng quan, thẻ bài ở cổng học viên, màn chuẩn bị, xem trước, bảng câu hỏi, khôi phục, kết quả) hiện số của chính bài đó, không hiện số của mẫu. Dải câu của từng phần, môn là dải cộng dồn theo số câu thật: bài FULL có Toán 39 câu thì Đọc hiểu là 40–59, Vật lí bắt đầu ở 60. Đồng hồ từng phần lấy thời lượng của phần trong phiên bản đề đã giao cho lượt.
- **Thang điểm.** Thang của bài khai ở bước 1 như mọi kỳ; tổng điểm các câu khác thang thì bước Kiểm tra báo lỗi chặn như hôm nay. Việc tự cộng thang khi thêm, xóa dòng Ngữ văn (FTM R-17) **không áp** cho TSA (D-7).
- **Đổi kỳ thi hoặc phạm vi của bài đã có cấu trúc.** Khi thay đổi làm mất một phần cấu hình, hộp xác nhận liệt kê các phần, môn bị thay thế; đồng ý mới thay. Đây là hành vi chung đang có ở bước 1; TSA không được bỏ qua nó.
- Nguồn: SRS mục 1 ("Phạm vi bài được phép tạo", "Căn cứ và cách gọi"), mục 2 ("Đổi phạm vi"); AC05.
- Tiêu chí chấp nhận:
  - **AC-40** Bài theo phần Đọc hiểu từ mẫu: 20 câu, 30 phút, 20 điểm; đề đánh số 1–20; học viên chỉ thấy một phần.
  - **AC-41** (SRS AC05) Bài theo môn Hóa học 13 câu, thời lượng nhập 20 phút, thang 13: thẻ bài và màn chuẩn bị hiện 13 câu, 20 phút, thang 13; đề chỉ có câu Hóa học, đánh số 1–13.
  - **AC-42** *(Từ chối)* Bài theo môn Sinh học chưa nhập thời lượng: công bố bị từ chối, lỗi dẫn tới ô thời lượng ở bước 1; xem trước vẫn mở được.
  - **AC-89** *(FULL đã sửa)* Bài FULL xóa một dòng Toán và sửa mục tiêu Toán thành 39, thang 99, phần Toán 55 phút: tổng quan, thẻ bài, màn chuẩn bị hiện 99 câu, 145 phút, phần Toán 39 câu · 55 phút; xem trước và lượt thật đánh số Đọc hiểu 40–59, Vật lí 60–73, Hóa học 74–86, Sinh học 87–99; đồng hồ Toán đếm từ 55 phút. Sau đó sửa phần Toán thành 50 phút và công bố lại: lượt đang làm vẫn 55 phút, lượt mới 50 phút.
  - **AC-43** Bài FULL đang có cấu trúc đã sửa, đổi phạm vi sang Theo phần → Toán học: hộp xác nhận liệt kê "Tư duy Đọc hiểu" và "Tư duy Khoa học (Vật lí, Hóa học, Sinh học)" sẽ bị bỏ; Hủy thì bài không đổi.

### R-9 Thao tác trong bước Cấu trúc của bài TSA

- **Dòng.** Ở cả năm môn, quản trị viên thêm, sửa, nhân bản, xóa và đổi thứ tự dòng. Dòng nhân bản đứng ngay sau dòng gốc, sao mọi điều kiện của dòng gốc trừ quy tắc MAPID "chỉ xuất hiện ở nhóm này", có tên "<tên gốc> (bản sao)". Không xóa được dòng cuối cùng của môn.
- **Mục tiêu và số đã phân bổ** (D-14). Mỗi môn có hai số tách biệt: mục tiêu số câu (nhập ở bước 1 hoặc đầu môn, mẫu nạp sẵn) và số đã phân bổ (tổng các dòng). Thêm, xóa, nhân bản dòng, chuyển cách thiết lập chỉ đổi số đã phân bổ; mục tiêu chỉ đổi khi quản trị viên sửa chính ô mục tiêu. Hai số lệch nhau: đầu môn hiện "Đã phân bổ 28/14 · Vượt 14 câu" (hoặc "Thiếu"), trạng thái "Đủ số câu" không đạt, kiểm tra và công bố bị chặn; lưu nháp vẫn được. Mục tiêu của phần và của bài là tổng mục tiêu các môn; dải câu, thang mặc định ở bước 1, số câu hiện cho học viên dùng **mục tiêu**, và chỉ công bố được khi mọi môn đã khớp. Tải lại giữ nguyên cả hai số. TSA không tự cộng mục tiêu theo dòng như Ngữ văn ở FTM R-17 (D-7).
- **Áp dụng.** Màn sửa dòng có nút Áp dụng: bấm thì thay đổi vào bản đang soạn của bước (chưa gửi máy chủ); đóng mà không bấm thì bỏ thay đổi của hộp. Chuyển giữa các môn và các phần giữ mọi thay đổi đang soạn của bước.
- **Kiểm tra cấu trúc** ở bước 2 dùng hành vi chung sau `UNI-2915` (D-10): kiểm trên **bản đang soạn** của mọi môn, kể cả thay đổi chưa lưu; **không lưu**, không tăng revision, không chuyển bước. Kiểm tra này chỉ gồm các luật tính được từ cấu trúc (số câu, khoảng chùm, chỉ tiêu dạng, điều kiện vị trí, xung đột MAPID, R-16); các lỗi của R-3 đến R-6 thuộc loại này phải có trong đó. Kiểm tra theo nguồn câu (đủ câu, khả thi đồng thời) chạy ở bước Kiểm tra toàn bài trên bản đã lưu (R-10).
- **Tiếp tục:** một lần lưu cả bước (`PUT /structure` có `expectedRevision`), lưu xong mới sang bước 3. **Lưu nháp và thoát:** một lần lưu rồi thoát.
- **Lỗi khi lưu** giữ nguyên bản đang soạn trên màn, không chuyển bước, không tự ghi đè:
  - lỗi mạng hoặc máy chủ trước khi ghi: hiện lỗi và nút thử lại; thử lại gửi lại cùng bản với cùng `expectedRevision`;
  - xung đột revision (412), gồm cả trường hợp lần lưu trước đã ghi nhưng phản hồi bị mất, hoặc tab khác đã lưu: hiện thông báo xung đột đang có; không ghi đè bản trên máy chủ; bản đang soạn vẫn trên màn để quản trị viên chép lại sau khi mở bản mới.
  - Chỉ chuyển sang bước 3 khi máy chủ xác nhận đã lưu đúng bản đang soạn.
- TSA không có đường lưu riêng.
- **Trạng thái hiện ở bước:** Đã lưu; Đủ số câu (tổng phân bổ khớp mục tiêu của từng môn, từng phần); Cấu trúc hợp lệ (mọi ràng buộc đang bật thỏa cùng lúc); Đủ điều kiện công bố (thêm nguồn câu, đáp án, thang điểm, thông tin bán). Bốn trạng thái này dùng thành phần và tên đang có; TSA chỉ thêm các lỗi mới của R-3 đến R-6 vào đúng nhóm.
- **Khớp form.** Mọi mẫu `TSA_*` và mọi bài tạo từ mẫu rồi sửa bằng form TSA mở đúng form của cặp, không rơi về màn mặc định (FTM R-2). Lưu không sửa thì thân `PUT /structure` giống bản đã nạp.
- Nguồn: SRS mục 2 ("Thao tác trong bước 2", "Trạng thái cần thể hiện"); AC06; FTM R-2, R-7, R-15.
- Tiêu chí chấp nhận:
  - **AC-44** (SRS AC06) Sửa độ khó một dòng Toán, chuyển sang Hóa học thêm một dòng câu đơn 1 câu (giảm chùm còn 12), bấm Kiểm tra cấu trúc: kết quả phản ánh cả hai thay đổi (Toán theo số mới, Hóa học "Đã phân bổ 13/13") và **không có** yêu cầu `PUT` nào được gửi, revision của bài không đổi; đóng tab lúc này thì bài trên máy chủ vẫn là bản trước khi sửa. Bấm Tiếp tục: đúng một `PUT` thành công rồi mới sang bước 3.
  - **AC-45** (SRS AC06) Cùng thao tác nhưng máy chủ trả lỗi 500 khi lưu: người dùng ở lại bước 2, hai thay đổi vẫn hiện trên màn, có nút thử lại; thử lại thành công thì sang bước 3.
  - **AC-90** *(Xung đột)* Mở bài ở tab A và tab B; B sửa và lưu; A sửa Toán rồi bấm Tiếp tục: máy chủ trả 412, A ở lại bước 2 với thay đổi của mình còn trên màn, hiện thông báo xung đột; bản của B trên máy chủ không bị ghi đè. Trường hợp `PUT` của A đã ghi nhưng phản hồi mất và A bấm thử lại: nhận 412 như trên, không tạo bản thứ hai.
  - **AC-46** Toán "Tùy chỉnh" mục tiêu 40, nhân bản dòng Đúng/Sai 7: dòng mới đứng ngay sau, cùng điều kiện; đầu môn hiện "Đã phân bổ 47/40 · Vượt 7 câu"; mục tiêu vẫn 40, thang và dải câu của bài không đổi; lưu nháp được (lệch mục tiêu không phải vi phạm giới hạn cứng), tải lại vẫn 47/40; Kiểm tra cấu trúc báo lỗi tại Toán; công bố bị chặn cho tới khi sửa số. Đối chứng: nhân bản dòng chùm của mẫu Vật lí làm môn thành 6 chùm, vi phạm giới hạn cứng D-19: lỗi ngay, giao diện không gửi `PUT`; gửi thẳng `PUT`: bị từ chối, revision không đổi.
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
  - **AC-50** Ở màn xem trước bài FULL: chuyển Toán → Đọc hiểu → Khoa học rồi quay lại Toán thấy cùng các câu; bấm "Sinh đề khác" thì có đúng một lần gọi sinh mới với hạt giống mới, đề mới thỏa mọi điều kiện. Không yêu cầu đề mới khác đề cũ. Để chứng minh có biến thiên, kiểm thử tiêm một cặp hạt giống đã biết cho hai đề khác nhau trên bộ nguồn của AC-10.
  - **AC-51** Bài có 2 lỗi cấu trúc ở Toán và 1 lỗi ở Hóa học: bước 4 hiện "3 lỗi", danh sách có đúng 3 dòng; bấm từng dòng mở đúng môn và dòng.
  - **AC-52** *(Kết quả cũ)* Kiểm tra đạt, sau đó một câu của vị trí 26 bị chuyển khỏi trạng thái Sẵn sàng làm vị trí hết nguồn: công bố bị từ chối và yêu cầu kiểm tra lại.

### R-11 Học viên làm bài TSA trên web

- **Màn chuẩn bị** bài FULL hiện ba phần bắt buộc theo thứ tự, số câu và thời lượng từng phần, tổng 100 câu, 150 phút; ghi rõ phần đã đóng không quay lại được và hai dạng câu chấm trọn (R-7). Bài theo phần, theo môn hiện số của chính bài (R-8).
- **Bắt đầu.** Máy chủ kiểm quyền, lấy câu theo cấu hình đã công bố, cố định đề cho lượt. Không sinh được đề hoàn chỉnh: lượt không bị trừ, màn hiện lý do và nút thử lại. Phân biệt ba trường hợp: **thiếu nguồn có chẩn đoán** (bộ sinh kết luận không ghép được đề và khoanh được chỗ thiếu), **quá thời gian sinh** (`GENERATION_TIMEOUT`), và **lỗi khác** (lỗi kỹ thuật, bộ sinh không kết luận; hôm nay cũng mang `GENERATION_FAILED`, `AttemptStartService.java:558`). Chỉ trường hợp đầu được hiện và ghi là thiếu câu; hai trường hợp sau có thông điệp riêng, không nhắc thiếu câu, không có nhãn vị trí. Khi thiếu nguồn và bộ sinh khoanh được chỗ thiếu, phản hồi bắt đầu lượt có thêm trường tùy chọn mang **nhãn** chỗ thiếu (tên phần, tên môn, số thứ tự dòng hoặc vị trí; không có ID câu, ID nút hay đáp án), và màn hiện "Đề chưa đủ câu ở Tư duy Toán học · vị trí 26. Lượt của bạn không bị trừ." (D-17). Không khoanh được thì chỉ hiện lý do chung. Nhật ký vận hành ghi phần, môn, dòng khi có chẩn đoán; không bịa vị trí khi không có.
- **Lần lượt từng phần.** Toán 60 phút → Đọc hiểu 30 phút → Khoa học 60 phút. Hết giờ một phần: phần đó khóa, phần sau mở và đồng hồ của phần sau bắt đầu; hết giờ phần cuối: hệ thống nộp bài. Học viên kết thúc phần sớm được như HSA; thời gian dư không cộng sang phần sau (D-11). Phần đã đóng không mở lại, không sửa được câu trả lời.
- **Khoa học một đồng hồ.** Trong phần Khoa học, học viên đi lại tự do giữa câu của ba môn; không có đồng hồ riêng hay khóa riêng theo môn. Bảng câu hỏi chia nhóm theo môn với dải câu 61–74, 75–87, 88–100 ở bài FULL theo mẫu; bài đã sửa dùng dải cộng dồn theo số thật (R-8).
- **Khôi phục.** Tải lại trang, mất kết nối hoặc đổi thiết bị: lượt mở lại đúng đề ban đầu, câu trả lời đã lưu, phần hiện tại và thời gian còn lại theo giờ máy chủ.
- **Kết quả và xem lại** (theo quyền xem kết quả của lượt như mọi kỳ). Kết quả hiện tổng điểm trên thang của bài, điểm từng phần đã làm, và trong phần Khoa học điểm từng môn. Xem lại hiện từng câu với trạng thái đúng, sai, bỏ trống; câu chấm trọn không hiện điểm lẻ theo mệnh đề hay theo cặp.
- Mọi hành vi trên trừ câu chữ riêng của TSA là hành vi `PER_PART` nhiều phần đang có; yêu cầu này buộc TSA đi đúng đường đó, không có nhánh riêng theo mã kỳ ở trình làm bài.
- Nguồn: SRS mục 7 ("Sinh đề và thực hiện lượt thi"); AC09; LT, BS.
- Tiêu chí chấp nhận:
  - **AC-53** Màn chuẩn bị bài FULL hiện ba phần 40 câu · 60 phút, 20 câu · 30 phút, 40 câu · 60 phút và hai câu ghi chú trên, ở cả vi và en.
  - **AC-54** (SRS AC09) Đồng hồ phần Toán về 0: câu trả lời Toán đã lưu được giữ, phần Toán khóa, phần Đọc hiểu mở với đồng hồ 30 phút; gọi API lưu câu trả lời cho một câu Toán sau đó bị từ chối.
  - **AC-55** (SRS AC09) Mất kết nối ngay sau khi chuyển sang Đọc hiểu, 5 phút sau mở lại trên thiết bị khác: vào đúng phần Đọc hiểu, đồng hồ còn 25 phút (theo máy chủ), đề và câu trả lời đã lưu như cũ.
  - **AC-56** Ở phần Khoa học, học viên trả lời câu 90 (Sinh học) rồi quay lại câu 62 (Vật lí) sửa được; đồng hồ là một, đếm từ 60 phút.
  - **AC-57** *(Sinh đề thất bại)* Bài đã công bố mà nguồn của một vị trí bị rút hết trước khi học viên bắt đầu: bắt đầu thất bại với `GENERATION_FAILED`, số lượt còn lại của học viên không đổi, màn hiện "Đề chưa đủ câu ở Tư duy Toán học · vị trí 26…" và nút thử lại; phản hồi không chứa ID câu hay ID nút. Giả lập bộ sinh quá hạn khi nguồn vẫn đủ: `GENERATION_TIMEOUT`, thông điệp quá thời gian, không nhắc thiếu câu. Giả lập lỗi hạ tầng (ví dụ mất kết nối CSDL) khi nguồn vẫn đủ: thông điệp lỗi chung, không có nhãn vị trí, nhật ký không ghi vị trí thiếu. Cả ba trường hợp không trừ lượt.
  - **AC-58** Kết quả bài FULL hiện tổng điểm, ba điểm phần và ba điểm môn của Khoa học; tổng ba môn bằng điểm phần Khoa học.
  - **AC-59** Hết giờ phần Khoa học: bài tự nộp, kết quả có ngay (không có câu chờ chấm tay).

### R-12 App Android, iOS và hợp đồng mobile

- TSA không thêm loại câu hỏi, không thêm trường bắt buộc, không đổi nghĩa trường nào trong các phản hồi mà app dùng. Tên kỳ lấy từ máy chủ.
- App đã phát hành (bản khung xác thực, `UNI-2785`) không có màn kỳ thi nên không bị ảnh hưởng.
- Với app đang làm theo `UNI-2820`: bài TSA hiện và làm được bằng đúng các màn của bài `PER_PART` nhiều phần và 5 loại câu đang có. Ghi chú "Đúng trọn câu mới được điểm" đi theo dữ liệu máy chủ trả (trường tùy chọn mới), app chưa đọc trường này vẫn chạy đúng, chỉ thiếu dòng ghi chú.
- Nếu `contracts/mobile/**` có fixture liệt kê kỳ thi vào lúc làm TSA thì thêm một fixture TSA; không sửa fixture đang có.
- Trường tùy chọn mới của R-11 (nhãn chỗ thiếu nguồn) và ghi chú chấm trọn câu: app chưa đọc vẫn chạy đúng.
- Kéo thả của câu Ghép đôi trên app theo R-14, làm sau khi `UNI-2820` vào `develop`.
- **Hai cổng kiểm** (hợp đồng mobile trên `develop` hôm nay chỉ có xác thực, đăng ký, hồ sơ):
  - cổng 1, khi giao TSA: so hợp đồng đang có trước và sau (AC-60);
  - cổng 2, khi hợp đồng của `UNI-2820` có ba API danh sách bài, trạng thái lượt, kết quả: ghim revision hợp đồng đó và kiểm AC-61. Chưa có ba API thì AC-61 ở trạng thái "chưa kiểm được", **không** tính là đạt; TSA phát hành web không phải chờ cổng 2, nhưng app phát hành có màn kỳ thi thì phải qua cổng 2.
- Nguồn: mục 4 (App); `docs/specs/2026-11-26-app-hoc-vien-cong-thi.md`.
- Tiêu chí chấp nhận:
  - **AC-60** So `contracts/mobile/openapi-mobile.json` trước và sau TSA: không trường nào bị bỏ hay đổi kiểu, không trường bắt buộc mới, không giá trị enum loại câu mới.
  - **AC-61** *(Cổng 2)* Trên revision hợp đồng `UNI-2820` đã ghim, phản hồi danh sách bài, trạng thái lượt và kết quả của một bài TSA và một bài HSA dựng từ cùng bộ fixture đều qua bộ kiểm lược đồ thật của hợp đồng.

### R-13 Chuỗi hiển thị và tài liệu

- Mọi chuỗi mới có ở cả `vi.json` và `en.json` của web quản trị, web học viên, `packages/ui`, và ở `messages.properties`, `messages_vi.properties`, `messages_en.properties` của máy chủ. Không có nhãn lẫn hai ngôn ngữ trên một màn.
- Tên gọi cố định: "Mẫu luyện TSA"; ba phần "Tư duy Toán học", "Tư duy Đọc hiểu", "Tư duy Khoa học" (en: "Mathematical Thinking", "Reading Comprehension", "Scientific Thinking"); dạng "Kéo thả" (en "Drag and drop") là nhãn của câu Ghép đôi trong bài TSA; ở kỳ khác câu vẫn mang nhãn "Ghép đôi" dù cách thao tác là kéo thả (R-14).
- Thông điệp lỗi mẫu của SRS mục 8 dùng đúng cấu trúc "phần · vị trí/dòng + điều cần + điều đang có" (AC-11, AC-17, AC-23).
- Cập nhật `PRD.md`, `ARCHITECTURE.md`, `DESIGN.md` (mục 5.14) và BE spec ở những chỗ ghi 9 kỳ thi, danh sách mã kỳ, mã lỗi mới.
- Tiêu chí chấp nhận:
  - **AC-62** Kiểm thử so khóa: mọi khóa i18n thêm cho TSA có ở cả hai tệp ngôn ngữ của từng ứng dụng.
  - **AC-63** Đổi ngôn ngữ sang English ở bước Cấu trúc của bài TSA, màn chuẩn bị, làm bài, kết quả: không còn chuỗi tiếng Việt nào trừ nội dung câu hỏi và tên do quản trị viên nhập; kiểm ở cả giao diện sáng và tối.

### R-14 Kéo thả thật cho câu Ghép đôi (mọi dạng đề)

Quyết định D-12 (M.Trường, 2026-11-30): "làm kéo thả thật, làm cùng trong đợt này luôn đi. TSA thì cứ coi câu ghép đôi đó là kéo thả đi, chỉ ảnh hưởng UI thôi". Đây là thay đổi **giao diện trả lời** của loại câu Ghép đôi (`MATCHING`) đang có. Vì cùng một loại câu, nó áp cho mọi câu Ghép đôi ở mọi dạng đề (V-SAT, SP2E, TSA, …). Không đổi: dữ liệu câu hỏi, trình soạn, tệp nhập, hình dạng câu trả lời (`pairs`: id mục trái → id lựa chọn phải hoặc `null`), kiểm tra câu trả lời ở máy chủ (`AnswerValueValidator.java`), hàng đợi lưu, cách chấm, bảng xem lại.

Yêu cầu này thay dòng "Ghép đôi: … bằng danh sách chọn; không bắt buộc kéo thả" của `docs/specs/2026-11-16-luot-thi-pbi-10-13.md:381`, và thay R-126 cùng giả định A-52 của `docs/specs/2026-11-26-app-hoc-vien-cong-thi.md` ở phần cách thao tác. Yêu cầu "dùng được trên điện thoại, bằng bàn phím và trình đọc màn hình" của hai tài liệu đó **giữ nguyên**.

**Bề mặt:**

| Bề mặt | Mã hiện tại | Hôm nay |
|---|---|---|
| Thành phần dùng chung | `packages/ui/src/question/matching.tsx:32–157` (`matchUi` `select` / `pick`), `match-select.tsx`, chuỗi ở `packages/ui/src/messages/ui-strings.ts` | Mỗi mục trái một ô chọn; cách "bấm hai lượt" chỉ có ở trang thử |
| Làm bài, web học viên | `apps/web-student/src/features/attempt-player/attempt-player.tsx` (dùng `select`), `mappers.ts` | Ô chọn → kéo thả |
| Xem trước câu ở ngân hàng, web quản trị | `apps/web-admin/src/features/questions/preview/question-player.tsx`: thành phần riêng `MatchingInputs`, trạng thái `picks` | Ô chọn → kéo thả |
| Làm thử đề, web quản trị | `apps/web-admin/src/features/exams/trial/trial-paper-view.tsx` (chế độ làm bài, câu đơn và câu con), `trial/mappers.ts` | Ô chọn → kéo thả |
| Xem đề tĩnh và đáp án, web quản trị | `apps/web-admin/src/features/exams/components/exam-preview-paper.tsx` (chế độ xem lại) | Bảng xem lại, **không đổi** |
| Trang thử thành phần | `apps/web-student/src/app/dev/question-kit/` | Công tắc `select` / `pick` |
| Android, iOS | Đặc tả app R-126, R-119, R-141, A-52 (`UNI-2820`, chưa vào `develop`) | Ô chọn bằng danh sách |

**Bố cục ở chế độ làm bài** (mọi bề mặt):

- **Khay lựa chọn:** mọi lựa chọn phải hiện thành thẻ kéo được, có chữ cái (a, b, c…) theo `optionOrder` như hôm nay và nội dung đầy đủ (chữ, công thức, ảnh).
- **Ô thả:** mỗi mục trái một hàng gồm số thứ tự, nội dung mục, và một ô thả. Ô trống hiện chữ chờ "Kéo lựa chọn vào đây"; ô đã ghép hiện thẻ lựa chọn và nút bỏ ghép.
- Dòng luật và bộ đếm "Đã ghép d/n mục" giữ như hôm nay; câu chữ dòng luật đổi theo thao tác kéo thả.
- Khung hẹp (dưới 640 px trên web; bố cục một cột trên app): khay nằm trên, các hàng nằm dưới, khay ghim ở mép trên vùng cuộn của câu khi danh sách dài hơn màn. Khung rộng: khay bên phải, các hàng bên trái. Không có cuộn ngang ở bề rộng 320 px và ở cỡ chữ 200%; thẻ dài tự xuống dòng.

**Thao tác** (ba cách cho cùng kết quả, cùng giá trị gửi lên):

1. **Kéo thả** bằng chuột hoặc ngón tay: kéo thẻ từ khay vào ô thả; kéo thẻ từ ô này sang ô khác; kéo thẻ từ ô về khay để bỏ ghép. Khi kéo sát mép trên hoặc dưới, vùng cuộn tự cuộn. Trên cảm ứng, bắt đầu kéo sau khi giữ thẻ 150 ms để không tranh với thao tác cuộn trang.
2. **Bấm hai lượt** (chuột, ngón tay): bấm một thẻ để cầm (thẻ được đánh dấu), rồi bấm ô thả để đặt; bấm lại thẻ đang cầm để bỏ cầm.
3. **Bàn phím:** Tab tới thẻ, Enter hoặc Space để cầm, phím mũi tên hoặc Tab tới ô thả, Enter hoặc Space để đặt, Esc để bỏ cầm; trên ô đã ghép, Delete hoặc Backspace hoặc nút bỏ ghép để bỏ ghép.

Thẻ **đã nằm trong ô** cũng cầm được bằng cả ba cách (kéo, bấm, Enter khi ô đang có focus). Đặt thẻ đang cầm vào một ô đã có thẻ khác: khi `reuseRight = false` hai thẻ đổi chỗ (nếu thẻ cầm từ ô) hoặc thẻ cũ về khay (nếu cầm từ khay), bằng mọi cách, trong **một** thay đổi giá trị; người dùng không phải bỏ ghép rồi ghép lại. Một thay đổi giá trị không nhất thiết là một yêu cầu HTTP: hàng đợi lưu có thể gộp như hôm nay. Trình đọc màn hình được báo: đang cầm thẻ nào, đặt vào mục nào, đã bỏ ghép mục nào, và bộ đếm.

**Quy tắc ghép:**

- `reuseRight = false`: thẻ đã ghép rời khay (chỗ của nó trong khay để trống, giữ thứ tự các thẻ còn lại). Thả vào ô đang có thẻ khác: thẻ cũ trở về khay. Kéo thẻ từ ô A sang ô B đang có thẻ: hai thẻ đổi chỗ.
- `reuseRight = true`: thẻ luôn ở lại khay; ô thả nhận bản sao; một lựa chọn nằm được ở nhiều ô. Kéo từ ô A sang ô B: B nhận lựa chọn đó, A trống.
- Lựa chọn dư (số lựa chọn phải nhiều hơn số mục trái) nằm lại trong khay; không có ô thả cho chúng.
- Thả ra ngoài mọi ô và ngoài khay: thẻ về chỗ cũ, giá trị không đổi.
- Mỗi lần đặt, đổi chỗ hoặc bỏ ghép phát đúng một thay đổi giá trị cho hàng đợi lưu như hôm nay; giá trị gửi không bao giờ có hai mục trái cùng một lựa chọn khi `reuseRight = false`.

**Chế độ khóa và xem lại:**

- Khóa (phần đã đóng, hết giờ, lượt bị tiếp quản, xem trước chỉ đọc): thẻ và ô hiện giá trị đang có, không kéo, không cầm, không bỏ ghép được. Khóa đến khi đang cầm hoặc đang kéo một thẻ (bằng bất kỳ cách nào): thao tác bị hủy, thẻ về chỗ cũ, không phát thay đổi giá trị nào; sự kiện thả, bấm hoặc Enter đến sau thời điểm khóa bị bỏ qua; giá trị giữ đúng lần đặt cuối trước khóa.
- Xem lại: giữ bảng xem lại hiện có (mục trái, bạn chọn, cặp đúng, điểm); trong bài TSA cột điểm theo R-7.

**Tên dạng:** tên loại câu ở ngân hàng và ở các kỳ khác vẫn là "Ghép đôi". Riêng trong bài TSA, nhãn dạng của nhóm và của câu là "Kéo thả" (R-13).

**Thứ tự làm:** web (thành phần dùng chung, web học viên, xem trước ở web quản trị) làm trong đợt TSA. Android, iOS làm sau khi `UNI-2820` đã vào `develop`; trước đó app giữ ô chọn theo R-126 của đặc tả app, vẫn làm được bài TSA và cho cùng giá trị gửi.

- Nguồn: D-12; LT mục 8 (`:381–386`); đặc tả app R-119, R-126, R-141, A-52; `matching.tsx`, `match-select.tsx`.
- Áp cho: học viên ở chế độ làm bài; quản trị viên ở xem trước; mọi dạng đề có câu Ghép đôi.
- Tiêu chí chấp nhận:
  - **AC-64** Câu 3 mục trái, 4 lựa chọn, `reuseRight = false`: kéo thẻ "b" vào ô của mục 1 thì ô 1 hiện "b." kèm nội dung, khay còn 3 thẻ, bộ đếm "Đã ghép 1/3 mục", giá trị gửi là `pairs = {mục 1: id của b}`.
  - **AC-65** Tiếp AC-64: kéo thẻ "c" vào ô 1 thì ô 1 hiện "c", thẻ "b" trở về khay; kéo "b" vào ô 2 rồi kéo thẻ ở ô 1 sang ô 2 thì hai thẻ đổi chỗ (ô 1 "b", ô 2 "c").
  - **AC-95** *(Đổi chỗ không dùng chuột, `reuseRight = false`, khay đã hết thẻ cần đổi)* Ô 1 "b", ô 2 "c". Bằng bàn phím: focus ô 1, Enter (cầm "b"), tới ô 2, Enter: ô 1 "c", ô 2 "b", đúng một thay đổi giá trị. Bằng bấm hai lượt: bấm thẻ ở ô 1 rồi bấm ô 2: cùng kết quả.
  - **AC-96** *(Khóa giữa thao tác)* Cầm thẻ "a" (bấm hoặc Enter) rồi phần hết giờ trước khi đặt; sau đó bấm ô 2 hoặc nhấn Enter: không có gì đổi, không phát thay đổi giá trị, ô 2 giữ giá trị trước khóa. Đang kéo bằng chuột khi phần hết giờ: thẻ về chỗ cũ, cùng kết quả. Lặp lại khi lượt bị tiếp quản ở thiết bị khác.
  - **AC-66** `reuseRight = true`: đặt "b" vào ô 1 rồi ô 2: cả hai ô hiện "b", khay vẫn đủ 4 thẻ, giá trị gửi có hai cặp cùng trỏ id của "b".
  - **AC-67** *(Bỏ ghép)* Hai ô 1, 2 đã ghép. Kéo thẻ ở ô 1 về khay, hoặc bấm nút bỏ ghép, hoặc nhấn Delete khi ô 1 đang được chọn: ô 1 về trạng thái chờ, bộ đếm giảm 1; trạng thái của thành phần mang `null` ở mục 1, còn câu trả lời gửi lên API **không có khóa** mục 1 (`pairs` chỉ còn mục 2), như hôm nay (`apps/web-student/src/features/attempt-player/mappers.ts:161–170`). Bỏ tiếp cặp cuối: `pairs` rỗng. Tải lại trang: các ô hiện đúng trạng thái đã lưu.
  - **AC-68** *(Bàn phím)* Không dùng chuột: Tab tới thẻ "a", Enter, tới ô 2, Enter: ô 2 hiện "a"; Esc khi đang cầm thì không có gì đổi. Kiểm thử trợ năng tự động của thành phần không có lỗi; vùng thông báo đọc được "Đã đặt a vào mục 2".
  - **AC-69** *(Bấm hai lượt)* Trên màn cảm ứng: bấm thẻ "d" rồi bấm ô 3: ô 3 hiện "d", không cần kéo.
  - **AC-70** *(Khung hẹp, chữ lớn)* Ở bề rộng 320 px và ở cỡ chữ 200%: không có cuộn ngang; mọi thẻ và ô nhìn thấy và thao tác được; mục tiêu chạm tối thiểu 44 × 44 px.
  - **AC-71** Lựa chọn chứa `\(\ce{H2SO4}\)` và lựa chọn chứa ảnh: công thức và ảnh được vẽ đủ ở khay, khi đang kéo và trong ô thả; không hiện mã nguồn.
  - **AC-72** *(Khóa)* Khi phần đã đóng: thẻ trong ô vẫn hiện, không kéo, không cầm, không bỏ ghép được bằng chuột, ngón tay hay bàn phím; không có yêu cầu lưu nào được gửi.
  - **AC-73** *(Không đổi dữ liệu)* Với cùng chuỗi ghép, câu trả lời gửi lên API của giao diện mới bằng đúng câu trả lời của giao diện ô chọn cũ (so ở ranh giới API, sau mapper); không đổi mapper, validator, máy chủ. Bộ kiểm thử `AnswerValueValidator` và chấm Ghép đôi của các kỳ đang có chạy lại không đổi. Lượt đang làm dở bằng giao diện cũ, tải lại sau khi triển khai: các cặp đã lưu hiện đúng trong ô thả.
  - **AC-74** Câu Ghép đôi của một bài V-SAT hiện bằng giao diện kéo thả mới với nhãn dạng "Ghép đôi"; cùng loại câu trong bài TSA mang nhãn "Kéo thả".
  - **AC-75** Web quản trị có ba đường: (a) xem trước câu ở ngân hàng (`question-player.tsx`, thành phần riêng `MatchingInputs` với trạng thái `picks`): đổi sang kéo thả, ghép thử và chấm thử cho cùng kết quả như hôm nay; (b) làm thử đề (`trial-paper-view.tsx`, chế độ làm bài): kéo thả như học viên, kể cả câu Ghép đôi là câu con của chùm; bàn làm thử đã khóa thì như AC-72; (c) xem đề tĩnh và đáp án (`exam-preview-paper.tsx`, chế độ xem lại): giữ bảng xem lại, không có ô thả.
  - **AC-76** *(App, sau `UNI-2820`)* Android và iOS: AC-64 đến AC-72, AC-95, AC-96 đạt trên điện thoại và tablet, với TalkBack và VoiceOver thay cho bàn phím ở AC-68.

### Ánh xạ tiêu chí của SRS

| SRS | Tiêu chí của đặc tả | Ghi chú |
|---|---|---|
| AC01 | AC-5, AC-6 | |
| AC02 | AC-9, AC-10, AC-11, AC-78 | "Sau khi nguồn đã ánh xạ": theo bảng ứng viên phụ lục A, chờ chuyên môn xác nhận (D-18); thống kê lớp 6/15/19/0 theo D-13 (mục 6a) |
| AC03 | AC-17, AC-18, AC-19, AC-80, AC-82 | Kỹ năng theo vị trí là nhãn cho tới khi có nút MAPID (D-18) |
| AC04 | AC-23, AC-24, AC-83, AC-91 | |
| AC05 | AC-7, AC-13, AC-20, AC-41, AC-89, AC-97 | |
| AC06 | AC-44, AC-45, AC-90 | Kiểm tra không lưu; Tiếp tục lưu một lần (D-10) |
| AC07 | AC-33, AC-34, AC-35, AC-38, AC-87, AC-88, AC-94 | Kéo thả = Ghép đôi (D-12) |
| AC08 | AC-49 | |
| AC09 | AC-54, AC-55 | |
| AC10 | — | Hoãn, chờ chuyên môn (D-21). Hoãn không có nghĩa là đạt |

Có dòng ánh xạ không có nghĩa là đã đáp ứng SRS: mỗi tiêu chí chỉ đạt khi kiểm thử của nó chạy qua.

## 6a. Khác biệt so với SRS

Những điểm đặc tả này cố ý làm khác tài liệu BA, để BA biết và xác nhận ở G1:

| SRS | Đặc tả | Căn cứ |
|---|---|---|
| Mục 4: bảng lớp phần Toán 6 / 15 / 17 / 2, có cột "Tổng hợp" | 6 / 15 / 19 / 0; vị trí 39–40 là câu lớp 12 thuộc nhóm MAPID "Tổng hợp"; không có cột Tổng hợp ở thống kê lớp | D-13 (M.Trường) |
| Mục 7: kéo thả là "tương tác đã hỗ trợ tương ứng với ghép cặp" | Dùng câu Ghép đôi, và đổi cách trả lời của mọi câu Ghép đôi sang kéo thả thật | D-12 (M.Trường) |
| Mục 2 và mục 8: kiểm tra "kể cả dữ liệu chưa lưu", "nguồn câu/chùm khả thi, tính trên các thay đổi hiện tại" | Kiểm tra ở bước 2 không lưu và **chỉ gồm luật cấu trúc**; kiểm tra theo nguồn câu (đủ câu, khả thi) chỉ chạy trên bản đã lưu ở bước Kiểm tra toàn bài. Kết quả bước 2 không hiện "nguồn khả thi" | D-25 (M.Trường) |
| Mục 3: nhập theo số câu hoặc tỷ lệ | Giữ đúng: có nhập tỷ lệ ở cấu hình tùy chỉnh, làm tròn theo SRS; tỷ lệ tối đa một chữ số thập phân | D-22 (M.Trường) |
| Mục 6: chùm liên môn | Hoãn, chờ chuyên môn; AC10 không nghiệm thu | D-21 (M.Trường) |
| Mục 9: bảng ánh xạ chuyên đề, kỹ năng → MAPID do chuyên môn cung cấp | Dùng bảng ứng viên cấp chương, chờ chuyên môn xác nhận; 10 kỹ năng Đọc hiểu chỉ là nhãn, không lọc, không chặn công bố | D-18 (M.Trường) |
| Phụ lục B: ma trận chuyên đề × độ khó | Ràng buộc Bắt buộc trong mẫu, đếm theo từng câu đánh số kể cả câu con; vì mẫu chỉ có 3 chùm, ngân hàng phải có chùm nhiều chương, và ở Hóa, Sinh có chùm trải hai khối lớp (R-5) | D-20, D-24 (M.Trường), D-16 |
| Mục 8 ("trả về vị trí thiếu nguồn") | Trả nhãn chỗ thiếu khi bộ sinh khoanh được; không khoanh được thì lý do chung | D-17 |

## 7. Ảnh hưởng tới phần đang có

| Phần bị ảnh hưởng | Ở đâu | Thay đổi | Yêu cầu |
|---|---|---|---|
| Danh mục `EXAM` | migration mới dưới `db/migration/catalog/` | Thêm giá trị hệ thống `TSA` | R-1 |
| Hồ sơ kỳ thi | migration mới dưới `db/migration/exam/`; `db/devdata/R__seed_exam_dev_data.sql` | Thêm hồ sơ TSA | R-1 |
| Mẫu đề | `backend/src/test/resources/templates/tsa.templates.mjs` (mới), `build.mjs`, `expected-totals.json`, migration mẫu mới | 9 mẫu `TSA_*` | R-2 |
| Giới hạn 30 nhóm mỗi phần | `exam/domain/ExamStructureValidator.java:120` | Bài TSA: 60; kỳ khác giữ 30 | R-3 |
| Mô hình nhóm lấy câu | `exam/domain/QuestionBlock.java`, `ChildCondition.java`, `AnswerQuota(s).java`, `ItemShape.java`; OpenAPI; `packages/api-client` | Trường tùy chọn mới: khoảng số chùm và cỡ chùm; độ khó theo vị trí câu con; toán tử "ít nhất" và tập định dạng nhập của chỉ tiêu dạng trả lời; tập giá trị của điều kiện hình dạng; dấu "dòng vị trí" và cách thiết lập của môn; mã MAPID chưa giải của dòng; `questionPercent` của dòng (D-26) | R-3 đến R-7 |
| Số câu của dòng | `exam/domain/BlockCounts.java`, `ExamCheckRules.java` (`SECTION_TOTAL_MISMATCH`), `SectionRowDifficulty.java`, bộ sinh, tóm tắt đầu môn ở web, `apps/web-admin/src/features/exams/mapid-rules.ts` (dung lượng nhóm cho ngân sách MAPID), `exam/application/ExamStructurePresentation.java` (dải vị trí `positionRange` của phản hồi cấu trúc; chỉ thêm nhánh dòng tỷ lệ TSA, cách trình bày dải của dòng số, chùm và dòng lấy phần còn lại giữ nguyên) | Một hàm quy đổi chung trả số câu của dòng từ số, tỷ lệ hoặc phần còn lại cũ; dòng tỷ lệ không bao giờ là dòng phần còn lại; từ chối dòng có cả hai trường và môn trộn hình thức | R-3 |
| Bộ lọc nguồn câu | `questionbank/application/QuestionSourceAdapter.java` (`ItemShape`, `answerFormat`) | Điều kiện hình dạng nhiều giá trị; đếm định dạng nhập trên từng câu con | R-5, R-7 |
| Tạo bài từ mẫu | `exam/application/ExamService.java` (tạo bài), `ContentReferenceService` | Đổi mã MAPID của mẫu sang nút của môi trường lúc tạo bài; giữ mã chưa giải | R-6 |
| Bảng chuyên đề | `ExamStructureValidator.java` (giới hạn `topicQuotas`) | Bài TSA tới 20 dòng mỗi môn; cách đếm một câu cho một ô | R-5 |
| Bắt đầu lượt | `attempt/api/StartAttemptResponse.java`, `AttemptStartService.java`; `apps/web-student/src/features/attempt-player/` | Trường tùy chọn nhãn chỗ thiếu nguồn; thông điệp tách thiếu nguồn với quá thời gian | R-11 |
| Kéo thả Ghép đôi | `packages/ui/src/question/matching.tsx`, `match-select.tsx`, `ui-strings.ts`; `apps/web-student/src/features/attempt-player/attempt-player.tsx`; `apps/web-admin/src/features/questions/preview/question-player.tsx`; `apps/web-admin/src/features/exams/trial/trial-paper-view.tsx` (màn xem đề tĩnh `exam-preview-paper.tsx` không đổi); app Android, iOS sau `UNI-2820`; LT mục 8 dòng 381, đặc tả app R-126, A-52 | Giao diện trả lời mới cho mọi kỳ; không đổi dữ liệu, chấm, trình soạn | R-14 |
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
- **Ngân hàng câu hỏi:** không đổi lược đồ. Câu ở vị trí "Tổng hợp" giữ khối lớp của nó (D-13). Câu con Đọc hiểu TSA phải mang mã trong nhánh `VAN12-13282` (R-4).
- **Lượt thi:** không đổi lược đồ. Cách chấm của lượt xác định theo mã kỳ đã chụp ở lượt, nên lượt của 9 kỳ kia không đổi.
- **Quay lui** là **ngừng triển khai ở mức nghiệp vụ**, không phải hạ phiên bản máy chủ: (1) tắt bán mọi bài TSA đang bán: chỉ **dừng bán mới**; theo LT F3, học viên đã mua còn lượt **vẫn bắt đầu được** lượt mới trên phiên bản đang phục vụ cuối cùng, và lượt đang mở tiếp tục tới khi nộp hoặc hết giờ; (2) ngừng dùng các mẫu `TSA_*` (`active = false`) để bước 1 không còn tạo bài TSA từ mẫu. Hai việc này **không** chặn tạo bài TSA trống hay nhân bản qua API (như mọi kỳ không có mẫu, mục 4). Đặc tả này **không** có công tắc khẩn cấp chặn học viên đã mua bắt đầu lượt; muốn sửa một bài TSA lỗi thì công bố phiên bản sửa (lượt mới dùng bản mới). Bài và lượt TSA đã có vẫn đọc được; không cần xóa dữ liệu. Giá trị danh mục `TSA` không xóa khi đã có bài tham chiếu. Phần kéo thả (R-14) quay lui riêng từng đường tương tác (hai đường quản trị: xem trước câu, làm thử đề; một đường học viên: màn làm bài) bằng cách đưa về ô chọn; màn xem đề tĩnh không đổi nên không cần quay lui; câu trả lời gửi lên API không đổi nên không cần chuyển dữ liệu.
- **Không hạ phiên bản máy chủ khi đã có dữ liệu TSA.** Mã trước TSA chấm mọi kỳ không phải H-SCA theo chính sách chung (`GradingPolicies.java:17–22`), nên sẽ chấm lượt TSA theo từng mệnh đề, từng cặp; cũng không đọc được cấu trúc có trường mới. Khi đã có bài TSA công bố, lượt đang mở hoặc quyền còn lượt, mọi sửa lỗi là **sửa tiến**: máy chủ luôn giữ phần đọc cấu trúc, bộ sinh và chính sách chấm hiểu TSA. Chỉ quay lui giao diện kéo thả thì đường chấm không đổi.
- **Bộ đệm:** thêm giá trị danh mục và mẫu phải làm mới bộ đệm danh mục tham chiếu (`ContentReferenceService`) như khi thêm H-SCA, V-SAT.

## 9. Yêu cầu phi chức năng

| Loại | Yêu cầu | Cách kiểm |
|---|---|---|
| Quyền | Không thêm mã quyền; mọi endpoint quản trị dùng lại vẫn có `@RequirePermission`; học viên chỉ đọc được đề của lượt mình | Kiểm thử 403 đang có chạy thêm cho bài TSA |
| Hiệu năng sinh đề | Sinh một đề TSA FULL (100 câu, 40 dòng vị trí, 5 chùm trở lên) xong trong hạn 30 giây đang có của bộ sinh (LT F5), trên bộ nguồn kiểm thử có ít nhất 5 câu ứng viên mỗi vị trí và 6 chùm mỗi môn; đo 20 hạt giống, lần chậm nhất dưới 10 giây | Kiểm thử tích hợp có đo thời gian |
| Hiệu năng kiểm tra | Kiểm tra toàn bài TSA FULL trên cùng bộ nguồn xong dưới 15 giây | Như trên |
| Tương thích | Bài, mẫu, lượt của 9 kỳ không đổi hành vi | AC-26, AC-28, AC-39 |
| Ngôn ngữ, giao diện | vi và en; sáng và tối; bốn trạng thái của mỗi màn mới | AC-62, AC-63; rà hình ở vòng QA |
| Tiếp cận | Bảng vị trí và ô khoảng dùng được bằng bàn phím, có nhãn cho trình đọc màn hình, theo mức đang áp cho form DS. Kéo thả Ghép đôi (R-14) có cách bấm hai lượt và cách bàn phím cho cùng kết quả, có thông báo cho trình đọc màn hình | Kiểm thử bàn phím như `keyboard-a11y.test.tsx`; AC-68, AC-70 |

## 10. Quyết định

| Mã | Quyết định | Ai, khi nào | Lời hoặc căn cứ | Thay |
|---|---|---|---|---|
| D-1 | Viết đặc tả TSA ngay; reviewer là Codex `gpt-6.2-astra` effort high | M.Trường, 2026-11-30 | "viết spec TSA luôn đi, vòng review spec/plan thì dùng codex / custom / astra 6.2 high" | — |
| D-2 | Phần Đọc hiểu dùng mã môn `VAN` | Tác giả, 2026-11-30, xác nhận ở G1 2026-11-30 | Cây MAPID của Văn đã có nhánh "ĐGTD Bách Khoa"; HSA cũng dùng `VAN` cho phần ngôn ngữ; không thêm mã môn | — |
| D-3 | *(Thay bởi D-12)* "Kéo thả" của TSA là câu Ghép đôi đang có | Tác giả, 2026-11-30, tạm | — | — |
| D-4 | *(Thay bởi D-13)* "Tổng hợp" là khối lớp Liên lớp | Tác giả, 2026-11-30, tạm | — | — |
| D-5 | Chấm trọn câu là quy tắc của kỳ TSA, áp cho mọi câu Đúng/Sai và Ghép đôi trong bài TSA, không phụ thuộc cách chấm ghi ở câu | Tác giả, 2026-11-30, xác nhận ở G1 2026-11-30 | SRS mục 7 "theo mẫu TSA"; `expectedScoring` của nhóm không lọc nguồn nên không ép được bằng dữ liệu câu; H-SCA đã có tiền lệ chính sách theo kỳ | — |
| D-6 | "Điền đáp án định lượng" là câu trả lời ngắn có `answerFormat` số | Tác giả, 2026-11-30, xác nhận ở G1 2026-11-30 | Trường đã có; câu không khai kiểu nhập không chứng minh được là định lượng | — |
| D-7 | TSA không tự cộng thang điểm khi thêm, xóa dòng; thang khai ở bước 1 | Tác giả, 2026-11-30, xác nhận ở G1 2026-11-30 | FTM R-17 liệt kê 8 kỳ theo quyết định ES-D-4, không có TSA; SRS để quản trị viên "đặt … thang điểm của bài luyện" | — |
| D-8 | Giới hạn nhóm mỗi phần của bài TSA là 60 | Tác giả, 2026-11-30, xác nhận ở G1 2026-11-30 | Cần ít nhất 40; để dư cho bài tùy chỉnh; giới hạn tồn tại để chặn cấu trúc quá lớn | — |
| D-9 | *(Thay bởi D-22)* Form TSA chỉ nhập theo số câu | Tác giả, 2026-11-30, tạm | — | — |
| D-10 | Bước Cấu trúc của TSA dùng hành vi chung sau `UNI-2915`: Kiểm tra cấu trúc chạy trên bản đang soạn, không lưu, chỉ gồm luật cấu trúc; Tiếp tục lưu một lần. Kiểm tra theo nguồn câu chạy trên bản đã lưu ở bước Kiểm tra toàn bài; không có API kiểm nguồn trên bản nháp | Tác giả (S1-1), chốt bởi M.Trường 2026-11-30 qua D-25 (Q-9: "Giữ như hiện tại") | SRS mục 2 "kể cả dữ liệu chưa lưu", "Lưu một lần"; `exam-structure-view.tsx:573` trên `UNI-2915` | bản 1 của D-10 |
| D-11 | Học viên kết thúc phần sớm được; thời gian dư không cộng sang phần sau | Tác giả, 2026-11-30, xác nhận ở G1 2026-11-30 | Hành vi `PER_PART` nhiều phần đang có của HSA; SRS không cấm | — |
| D-12 | "Kéo thả" của TSA = câu Ghép đôi (`MATCHING`); không thêm loại câu, không đổi dữ liệu, chấm, tệp nhập, trình soạn. Trong đợt này đổi cách trả lời mọi câu Ghép đôi ở mọi kỳ sang kéo thả thật, giữ cách thao tác thay thế cho bàn phím, trình đọc màn hình, màn nhỏ; phần app sau `UNI-2820` | M.Trường, 2026-11-30 (Q-1) | "làm kéo thả thật, làm cùng trong đợt này luôn đi. TSA thì cứ coi câu ghép đôi đó là kéo thả đi, chỉ ảnh hưởng UI thôi" | D-3; LT mục 8 dòng 381 (cách thao tác); đặc tả app R-126, A-52 |
| D-12a | Chi tiết kéo thả: bố cục khay và ô thả, đổi chỗ khi thả vào ô đã có, `reuseRight` để thẻ ở lại khay, lựa chọn dư nằm lại khay, thả ra ngoài thì về chỗ cũ, giữ 150 ms trước khi kéo trên cảm ứng, khóa ở chế độ chỉ đọc, không cuộn ngang ở 320 px và cỡ chữ 200% | Tác giả, 2026-11-30, xác nhận ở G1 2026-11-30 | Giữ đúng giá trị gửi đang có; theo mức tiếp cận của LT; thành phần `pick` đang có ở trang thử là tiền lệ cho cách bấm hai lượt | — |
| D-13 | "Tổng hợp" ở vị trí 39–40 phần Toán chỉ là nhóm MAPID; câu giữ khối lớp; thống kê lớp 6/15/19/0 | M.Trường, 2026-11-30 (Q-2) | Chọn phương án B "Chỉ là nhóm MAPID" | D-4 |
| D-13a | Hai dòng 39–40 của mẫu có điều kiện khối lớp 12 | Tác giả, 2026-11-30, xác nhận ở G1 2026-11-30 | Các nút ứng viên nằm dưới Toán 12; giữ thống kê lớp đúng 19 câu lớp 12 như D-13 | — |
| D-14 | Mỗi môn có mục tiêu số câu (nhập) tách khỏi số đã phân bổ (tính từ dòng); dải câu, thang mặc định và số hiện cho học viên dùng mục tiêu; lệch thì chặn kiểm tra và công bố, không chặn lưu nháp | Tác giả, 2026-11-30 (review vòng 1, S1-2), xác nhận ở G1 2026-11-30 | SRS mục 3 "có mục tiêu số câu"; `ExamSection.questionCount` đã có; không tự cộng như Ngữ văn (D-7) | — |
| D-15 | Quy tắc nguồn với chùm giữ nghĩa chung: mọi câu con phải nằm trong nhánh của cùng một nút nguồn; dữ liệu Đọc hiểu TSA gắn mã cho từng câu con | Tác giả, 2026-11-30 (S1-5), xác nhận ở G1 2026-11-30 | `QuestionSourceAdapter.addEveryChildSameNode`; đổi luật chung sẽ đổi kết quả của các kỳ đang có | — |
| D-16 | Bảng chuyên đề × độ khó: ô n > 0 là mức tối thiểu, ô "–" không ràng buộc, mỗi câu đánh số chỉ tính cho một ô, tối đa 20 dòng mỗi môn ở TSA | Tác giả, 2026-11-30 (S1-7), xác nhận ở G1 2026-11-30 (mẫu ở mức Bắt buộc theo D-20) | SRS phụ lục B ghi số câu mỗi ô; hai dòng Sinh 11 cùng nút cần hai câu khác nhau | — |
| D-17 | Bắt đầu lượt thất bại vì thiếu nguồn: phản hồi có trường tùy chọn mang nhãn chỗ thiếu (phần, môn, dòng hoặc vị trí), học viên thấy nhãn đó; không có ID câu, ID nút, đáp án; quá thời gian sinh có thông điệp riêng | Tác giả, 2026-11-30 (S1-19), xác nhận ở G1 2026-11-30 | SRS mục 8 "trả về vị trí thiếu nguồn"; nhãn không lộ nội dung đề; trường tùy chọn không làm vỡ app | — |
| D-18 | Bảng ánh xạ MAPID ứng viên cấp chương của phụ lục A, B được nạp vào mẫu, ghi "chờ chuyên môn xác nhận"; nút sai sửa trong tệp mẫu, không đổi mã. Kỹ năng Đọc hiểu là nhãn hiển thị, không chặn công bố | M.Trường, 2026-11-30 (Q-3) | "dùng luôn bảng đoán đi" | phương án tạm của Q-3 |
| D-19 | Khoa học: mặc định 3 chùm mỗi môn, không câu đơn; quản trị viên thêm, xóa chùm, đổi cỡ, thêm câu đơn trong giới hạn 2–3 chùm, 3–5 câu con, tổng theo mục tiêu, ít nhất 1 câu điền định lượng; chặn khi nhập, web và máy chủ cùng quy tắc | M.Trường, 2026-11-30 (Q-4a) | "mặc định 3 chùm nhưng có thể thay đổi thêm/xóa khi cấu hình có được không?" (Orchestrator xác nhận: được) | phương án tạm "2–3 × 3–5" |
| D-20 | Phụ lục B là ràng buộc Bắt buộc trong mẫu; thiếu nguồn báo theo từng dòng chuyên đề; quản trị viên tự nới từng dòng | M.Trường, 2026-11-30 (Q-4b) | Chọn "Bắt buộc ngay" | phương án tạm "Chỉ đối chiếu" |
| D-19a | Số câu ba môn Khoa học cố định 14/13/13 (ô mục tiêu khóa) ở bài FULL và theo phần Khoa học; ở bài theo môn, mục tiêu do quản trị viên nhập, các giới hạn chùm và câu số khác của D-19 vẫn áp. Phép kiểm nhiều dòng: tồn tại kᵢ mỗi dòng với Σkᵢ ∈ 2–3; dòng kiểu chỉ khai tổng bị cấm ở ba môn này | Tác giả, 2026-11-30 (review vòng 2, S2-14), xác nhận ở G1 2026-11-30 | D-19 "tổng câu của môn giữ 14/13/13"; SRS mục 1 cho bài theo môn tự đặt số câu (R-8) | — |
| D-21 | Chùm liên môn hoãn, chờ chuyên môn; AC10 hoãn; không công tắc, không trường mới | M.Trường, 2026-11-30 (Q-5) | "Hoãn, chờ chuyên môn" | — |
| D-22 | Cấu hình tùy chỉnh nhập được chỉ tiêu theo tỷ lệ; làm tròn theo SRS (phần dư lớn nhất, hòa theo thứ tự; tối thiểu làm tròn lên); mẫu vẫn số nguyên | M.Trường, 2026-11-30 (Q-6, ngược đề nghị) | "Làm nhập theo %" | D-9 |
| D-23 | Bài TSA chỉ có Một lựa chọn, Đúng/Sai, Trả lời ngắn, Ghép đôi (và chùm chứa chúng); không Nhiều đáp án, Điền khuyết, Tự luận (form không hiện, máy chủ từ chối, kể cả câu con); mỗi câu đánh số 1 điểm; kết quả tự động | M.Trường, 2026-11-30 (Q-7) | "Không cho dùng" | — |
| D-24 | Bảng chuyên đề đếm theo từng câu con; hướng dẫn soạn chùm nhiều chương (ở Hóa, Sinh có chùm trải hai khối lớp, sửa sau review vòng 2); thiếu nguồn báo theo dòng; quản trị viên nới từng dòng | M.Trường, 2026-11-30 (Q-8); phần "trải hai khối lớp" là hệ quả số học do Author ghi (S2-1) | "Đếm theo câu con" | — |
| D-25 | Q-9: giữ hành vi chung, bước 2 chỉ kiểm luật cấu trúc; kiểm nguồn ở bước 4 trên bản đã lưu; không thêm API; lệch SRS mục 8 ghi ở mục 6a | M.Trường, 2026-11-30 (Q-9) | "Giữ như hiện tại" | phần tạm của D-10 |
| D-26 | Số câu của dòng ở cách tùy chỉnh của Toán nhập được theo tỷ lệ của mục tiêu môn, lưu tỷ lệ, quy đổi phần dư lớn nhất theo thứ tự dòng; ma trận lớp × độ khó dùng một đơn vị chung cho hai chiều, đổi đơn vị thì nhập lại cả ma trận trong vùng soạn và chỉ Áp dụng khi vẫn giữ FTM R-16 (S4-1) | Tác giả, 2026-11-30 (S3-2, S3-4), xác nhận ở G1 2026-11-30 | SRS mục 4 "nhập số câu hoặc tỷ lệ cho từng dạng"; `BlockMatrix.unit` chung hai chiều; D-22 | — |
| D-27 | Q-10: danh sách theo tỷ lệ trộn "Đúng" và "Ít nhất": phần dư lớn nhất với mục ẩn "phần tự do" = 100 % − tổng "Đúng" đứng cuối; "Ít nhất" làm tròn lên | M.Trường, 2026-11-30 (Q-10) | "Phần dư lớn nhất" | Q-10 tạm (A) |
| D-28 | Q-11: dòng Toán nhập theo tỷ lệ quy đổi ra 0 câu là lỗi tại dòng, chặn lưu tới khi sửa tỷ lệ hoặc mục tiêu; không tự xóa dòng, không bỏ điều kiện | M.Trường, 2026-11-30 (Q-11) | "Chặn, báo lỗi tại dòng" | Q-11 tạm (A) |

## 11. Giả định cần xác nhận

| Giả định | Vì sao coi là an toàn | Đã xác nhận |
|---|---|---|
| Tên kỳ: vi "Đánh giá tư duy ĐH Bách khoa Hà Nội (TSA)", en "HUST Thinking Skills Assessment (TSA)" | Theo cách đặt tên 9 kỳ kia; sửa được ở Danh mục | Chưa |
| Tên en của ba phần ở R-13 | Dịch sát; sửa trong tệp ngôn ngữ | Chưa |
| Mẫu Đúng/Sai của TSA nhận câu 3 hoặc 4 mệnh đề; Một lựa chọn đúng 4 phương án | SRS mục 7 | Chưa |
| Bài `SUBJECT` của TSA không có thời lượng mặc định (không chia tỷ lệ từ 60 phút) | SRS: "quản trị viên xác nhận thời lượng riêng" | Chưa |
| Bài ôn TSA không thuộc đợt này | SRS không nhắc; migration hiện chỉ có mẫu `*_REVIEW` cho THPTQG, V-ACT, H-SCA, V-SAT | Chưa |
| Độ dài ngữ liệu 800–1.200 chữ không kiểm bằng máy | SRS ghi "tham khảo" | Chưa |
| D-2, D-5 đến D-8, D-11, D-12a, D-13a, D-14 đến D-17, D-19a, D-26 (D-12, D-13, D-18 đến D-25, D-27, D-28 là quyết định của M.Trường; D-10 đã được D-25 chốt) | Xem cột căn cứ ở mục 10 | Rồi, G1 2026-11-30 (M.Trường: "duyệt") |

## 12. Câu hỏi mở

Lô 1 đến lô 5 gửi M.Trường qua Orchestrator ngày 2026-11-30; Q-1 đến Q-11 đã trả lời (D-12, D-13, D-18 đến D-25, D-27, D-28). Không còn câu mở. Đặc tả tạm theo phương án đề nghị cho câu còn mở. Câu trả lời khác phương án tạm có thể đổi cả dữ liệu mẫu, bộ sinh, hợp đồng hoặc tiêu chí công bố, không chỉ một dòng: cột "Chặn" liệt kê mọi chỗ phải sửa. G1 không duyệt các mục trong cột "Chặn" của một câu còn mở như đã chốt.

| Mã | Câu hỏi | Đề nghị (đang tạm dùng) | Người trả lời | Chặn |
|---|---|---|---|---|
| Q-1 | Kéo thả: Ghép đôi đang có hay loại câu mới | **Đã trả lời** (D-12): Ghép đôi, và làm kéo thả thật cho mọi câu Ghép đôi ngay trong đợt | M.Trường | — |
| Q-2 | "Tổng hợp" ở vị trí 39–40 | **Đã trả lời** (D-13): chỉ là nhóm MAPID, thống kê lớp 6/15/19/0 | M.Trường | — |
| Q-3 | Bảng ánh xạ chuyên đề, kỹ năng → MAPID | **Đã trả lời** (D-18): dùng bảng ứng viên, kỹ năng là nhãn | M.Trường | — |
| Q-4 | Mẫu Khoa học: số chùm; phụ lục B Bắt buộc hay Chỉ đối chiếu | **Đã trả lời** (D-19, D-20): 3 chùm, sửa được trong giới hạn 2–3 × 3–5; phụ lục B Bắt buộc | M.Trường | — |
| Q-5 | Chùm liên môn | **Đã trả lời** (D-21): hoãn, chờ chuyên môn | M.Trường | — |
| Q-6 | Nhập theo tỷ lệ | **Đã trả lời** (D-22): làm nhập theo %, ngược đề nghị | M.Trường | — |
| Q-7 | Loại câu và điểm của bài TSA tùy chỉnh | **Đã trả lời** (D-23): không cho dùng ba loại, mỗi câu 1 điểm | M.Trường | — |
| Q-8 | Phụ lục B Bắt buộc cùng 3 chùm | **Đã trả lời** (D-24): đếm theo câu con. Lưu ý: câu hỏi lô 2 viết "chùm nhiều chương cùng khối lớp"; review vòng 2 (S2-1) chỉ ra Hóa, Sinh cần có chùm trải hai khối lớp (chùm nhỏ nhất 4 câu, lớp 10 chỉ có 3 câu). Đây là hệ quả số học, không đổi lựa chọn A; đã báo lại Orchestrator | M.Trường | — |
| Q-9 | Kiểm nguồn ở bước 2 trên bản chưa lưu | **Đã trả lời** (D-25): giữ như hiện tại, không thêm API | M.Trường | — |
| Q-10 | Danh sách chỉ tiêu theo tỷ lệ trộn "Đúng" và "Ít nhất" | **Đã trả lời** (D-27): phần dư lớn nhất với mục ẩn "phần tự do" đứng cuối | M.Trường | — |
| Q-11 | Dòng Toán theo tỷ lệ quy đổi ra 0 câu | **Đã trả lời** (D-28): chặn, báo lỗi tại dòng; không tự xóa dòng, không bỏ điều kiện | M.Trường | — |

## Phụ lục A. Ma trận 40 vị trí Toán học và MAPID ứng viên

Cột 1–6 chép từ SRS phụ lục A, trừ cột Lớp của dòng 39–40: SRS ghi "Tổng hợp", đặc tả ghi lớp 12 theo D-13. Cột "MAPID ứng viên" là kết quả thử nghiệm 1 (nút cấp chương trùng tên hoặc nội dung trong cây đã nạp); chuyên môn xác nhận và có thể thu hẹp xuống nút cấp 2–3 theo cột "Nội dung chọn câu" (Q-3). TN = một lựa chọn, Đ/S = đúng/sai, Điền = điền đáp án, KT = kéo thả; NB, TH, VD, VDC = Nhận biết, Thông hiểu, Vận dụng, Vận dụng cao.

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
| 9 | Lượng giác | 11 | Mô hình thực tế hàm lượng giác (dao động, chu kỳ) | Điền | VD | `1D1` |
| 10 | Dãy số – Cấp số | 11 | Bài toán thực tế cấp số cộng | Điền | TH | `1D2` |
| 11 | Dãy số – Cấp số | 11 | Cấp số nhân | TN | TH | `1D2` |
| 12 | Giới hạn | 11 | Giới hạn dãy số, hàm số | TN | TH | `1D3` |
| 13 | Giới hạn | 11 | Hàm số liên tục | Đ/S | TH | `1D3` |
| 14 | Mũ – Loga | 11 | Tính chất lũy thừa, logarit | TN | NB | `1D6` |
| 15 | Mũ – Loga | 11 | Phương trình, bất phương trình mũ – logarit | TN | TH | `1D6` |
| 16 | Mũ – Loga | 11 | Thực tế: lãi suất, tăng trưởng, phân rã | Điền | VD | `1D6` |
| 17 | Đạo hàm | 11 | Ý nghĩa vật lí của đạo hàm (vận tốc, gia tốc) | Điền | VD | `1D7` |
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
| 35 | Hình Oxyz | 12 | Bài toán thực tế trong không gian (khoảng cách, vị trí) | Điền | VDC | `2H2`, `2H5` |
| 36 | Thống kê | 12 | Độ phân tán: khoảng tứ phân vị, phương sai, độ lệch chuẩn | TN | TH | `2D3` |
| 37 | Xác suất có điều kiện | 12 | Xác suất có điều kiện | Đ/S | VD | `TOAN12-152` |
| 38 | Xác suất có điều kiện | 12 | Xác suất toàn phần, công thức Bayes | KT | VDC | `TOAN12-152` |
| 39 | Tư duy logic | 12 (nhóm Tổng hợp) | Suy luận logic, bài toán số học | Điền | VDC | `TOAN12-213`, `TOAN12-13145` |
| 40 | Bài toán tổng hợp | 12 (nhóm Tổng hợp) | Mô hình hóa – tối ưu nhiều bước | TN | VDC | `TOAN12-204` |

## Phụ lục B. Đọc hiểu và Khoa học: nguồn và ma trận chuyên đề

**Đọc hiểu.** Nguồn của dòng chùm: nhánh `VAN12-13282` "ĐGTD Bách Khoa" (các nút con `VAN12-13283` Văn bản khoa học – kỹ thuật, `VAN12-13284` Văn bản văn học – báo chí, `VAN12-13285` Văn bản khoa học xã hội). Mười kỹ năng theo vị trí chưa có nút; là nhãn hiển thị (D-18).

**Khoa học.** Số câu theo Nhận biết / Thông hiểu / Vận dụng chép từ SRS phụ lục B; "–" là 0. Cột MAPID là ứng viên cấp chương, nạp vào mẫu, chờ chuyên môn xác nhận (D-18). Cả bảng ở mức Bắt buộc trong mẫu (D-20).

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

Hai dòng "Trao đổi chất ở thực vật" và "ở động vật" của Sinh học 11 cùng trỏ một nút cấp chương; phân biệt hai dòng cần nút cấp 2, việc của chuyên môn (D-18). Cho tới lúc đó hai dòng Bắt buộc cần hai câu khác nhau thuộc nút này mức Thông hiểu (D-16).

## Nhật ký review

| Vòng | Ngày | Reviewer | Chặn | Nên sửa | Nhỏ | Bác (kèm lý do) | Báo cáo |
|---|---|---|---|---|---|---|---|
| 1 | 2026-11-30 | Codex `gpt-6.2-astra`, effort high, nhà cung cấp `customlocal` (xác nhận trong nhật ký phiên Codex) | 7 (S1-1 đến S1-7, đã sửa) | 13 (S1-8 đến S1-20, đã sửa) | 1 (S1-21, đã sửa) | 3 bác (S1-25 đến S1-27, reviewer tự bác). 3 cần người quyết: S1-22 → Q-6, S1-23 → Q-7, S1-24 → mở rộng cột Chặn ở mục 12 | `.thi360-dev/tsa/reviews/round-1.md` |
| 2 | 2026-11-30 | Codex `gpt-6.2-astra`, effort high, `customlocal` (Author kiểm nhật ký `rollout-2026-11-30T15-31-00-01a22b94`) | 5 (S2-1 đến S2-5, đã sửa) | 12 (S2-6 đến S2-17, đã sửa) | 1 (S2-20, đã sửa) | 3 bác (S2-21 đến S2-23, reviewer tự bác). 2 cần người: S2-18 → Q-9; S2-19 → Q-5..Q-8 đã có trả lời, Q-8 ghi lưu ý tiền đề | `.thi360-dev/tsa/reviews/round-2.md` |
| 3 | 2026-11-30 | Codex `gpt-6.2-astra`, effort high, `customlocal` (Author kiểm nhật ký `rollout-2026-11-30T15-59-14-01a22bae`) | 2 (S3-1, S3-2, đã sửa) | 9 (S3-4 đến S3-9, S3-11, S3-12, S3-14, đã sửa) | 2 (S3-10, S3-13, đã sửa) | 3 bác (reviewer tự bác). 1 cần người: S3-3 → Q-10 | `.thi360-dev/tsa/reviews/round-3.md` |
| 4 | 2026-11-30 | Codex `gpt-6.2-astra`, effort high, `customlocal` (Author kiểm nhật ký `rollout-2026-11-30T16-21-49-01a22bc2`) | 1 (S4-1, đã sửa) | 6 (S4-2 đến S4-7, đã sửa) | 1 (S4-8, đã sửa) | 2 bác (S4-10, S4-11, reviewer tự bác). 1 cần người: S4-9 → Q-11 | `.thi360-dev/tsa/reviews/round-4.md` |
| 5 | 2026-11-30 | Codex `gpt-6.2-astra`, effort high, `customlocal` (Author kiểm nhật ký `rollout-2026-11-30T16-52-46-01a22bdf`) | 2 (S5-1, S5-2, đã sửa) | 3 (S5-3 đến S5-5, đã sửa) | 1 (S5-6, đã sửa) | 2 bác (S5-7, S5-8, reviewer tự bác). Không cần người | `.thi360-dev/tsa/reviews/round-5.md` |
| 6 | 2026-11-30 | Codex `gpt-6.2-astra`, effort high, `customlocal` (Author kiểm nhật ký `rollout-2026-11-30T17-06-32-01a22beb`) | 1 (S6-1, đã sửa) | 1 (S6-2, đã sửa) | 1 (S6-3, đã sửa) | 1 bác (S6-4, reviewer tự bác). Không cần người | `.thi360-dev/tsa/reviews/round-6.md` |
| 7 | 2026-11-30 | Codex `gpt-6.2-astra`, effort high, `customlocal` (Author kiểm nhật ký `rollout-2026-11-30T17-17-23-01a22bf5`) | 0 | 2 (S7-1, S7-2, đã sửa ở bản 8, không review lại) | 1 (S7-3, đã sửa ở bản 8) | 0. Không cần người. Vòng đóng | `.thi360-dev/tsa/reviews/round-7.md` |
