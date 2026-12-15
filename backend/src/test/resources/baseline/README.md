# baseline

Bộ đối chứng của mã sản phẩm ở commit B (`manifest.json`, trường `B`). Các kiểm thử `exam/baseline/*` và `SolverSeedStabilityTest` so kết quả
đang chạy với `expected/`; chúng không sửa thư mục này.

## Ghi và khóa

1. Ghi ở B: `./mvnw -Dit.test='*StabilityIT' -Dtest='SolverSeedStabilityTest' -Dbaseline.record=true verify`. Bộ ghi
   từ chối khi cây `src/main` khác B (`BaselinePreflight.requireRecordable`, SHA-256 trong `manifest.json`). Kết quả nằm ở
   `target/baseline-record/expected/`; chép sang `expected/`.
2. Khóa thành commit H có cha là B; H chỉ thêm tệp kiểm thử, không đổi `src/main` hay `pom.xml`.
3. SHA-256 của H và của `baseline/` nằm ở `run-manifest.json` ngoài kho; trong kho, hằng số
   `BaselinePreflight.CORPUS_SHA256` giữ cùng giá trị.
4. Máy chạy sạch kiểm `git diff B H -- backend/src/main backend/pom.xml` rỗng và SHA-256 khớp, rồi mới chạy ở chế độ chỉ đọc.

Cách tính SHA-256 của thư mục: ghép `"<sha256 tệp>  <đường dẫn>\n"` của mọi tệp, xếp theo byte của đường dẫn, rồi băm SHA-256.
Tương đương: `cd baseline && find . -type f | sed 's|^\./||' | LC_ALL=C sort | xargs sha256sum | sha256sum`.

## Nội dung

- `manifest.json`: B, các trường hợp `{kind, templateCode|structureFile, seeds}`, cách chuẩn hóa của từng loại băm.
- `profiles.sql`: hồ sơ của 9 kỳ, chép cố định theo giá trị hồ sơ đang dùng (không migration nào chứa; không nạp devdata khi chạy).
- `source.sql`: kho nguồn riêng, mã `BASE-*`, không dùng devdata. `structures/`, `answers/`: cấu trúc và bộ đáp án cố định.
- `legacy/`: cấu trúc cũ có số chỉ tiêu chủ đề khác 8. `openapi-mobile.json`: bản chép của `contracts/mobile/openapi-mobile.json` ở B.
- `expected/{structure,check,paper,grading,solver}/`: giá trị do mã ở B trả, không tính lại.
  `structure/` giữ cả `checkFingerprint` (bản sửa đổi danh mục và hồ sơ ghim bằng 1); điểm `linear` trong `grading/` dùng mốc 1200 cố định.

## Các lần ghi lại

- 2026-12-07, UNI-3061 (uniworkos 1744, bỏ điểm khỏi ngân hàng câu hỏi; điểm nằm ở biểu điểm của bài). `productSha256` là
  cây `src/main` lúc ghi. Bài dựng từ cấu trúc đóng băng nhận biểu điểm như backfill `V202612071001__ExamScoringBackfill`.
  Các khác biệt được ghi lại, theo nhóm:
  - Số câu khả dụng tăng (`available`, `availableSets`): nguồn không còn lọc theo điểm câu.
  - Đổi mã lỗi hoặc thành PASS do nguồn rộng hơn: `POINTS_SHORTAGE` và `SUBJECT_QUOTA_INFEASIBLE` thành `CELL_SHORTAGE`
    hoặc hết lỗi (HSA, QDA, V-SAT Toán, HSA Toán theo môn).
  - Cảnh báo `SCORING_MISMATCH` cho câu mồi lệch điểm (`BASE-SP2E-DECOY-UNEVEN`, câu nhiều đáp án SP2E) nay lọt vào nguồn.
  - Bộ giải chọn câu khác: đề SP2E-structure, kết quả chấm SP2E-structure và lệch chỉ tiêu khối lớp của H-SCA Toán.
- 2026-12-08, UNI-3077 (bỏ quy tắc chấm khỏi câu hỏi: `scoringRule` câu nhiều đáp án, `scoringMethod`/`scoreTable` câu Đúng/Sai;
  bỏ kiểm tra `SCORING_MISMATCH`). `productSha256` là cây `src/main` lúc ghi. Chỉ `expected/check/` đổi:
  HSCA_SUBJECT_TOAN, SPT_MATH_2025, THPTQG_MATH_2025, VSAT_SUBJECT_TOAN mất cảnh báo `SCORING_MISMATCH` (nhóm POINTS thành PASS,
  `issueCount` giảm); mã `uuid-n` đánh lại theo thứ tự xuất hiện. `paper/`, `grading/`, `solver/` không đổi.
- 2026-12-08, UNI-3078 PR2 (gộp UNI-3077 chấm điểm theo bài, bỏ quy tắc chấm khỏi câu hỏi, UNI-1766 V-ACT Tiếng Anh ma trận).
  Chỉ `expected/grading/` đổi: `displayScore` không còn làm tròn 2 chữ số (giữ tối đa 10 chữ số lẻ của `ExactRational.toDecimal`),
  `gradingDetail` bỏ `scoringRule` của câu hỏi và mang `scoringMethod` của biểu điểm bài (Đúng/Sai `PER_STATEMENT`/`COUNT_TABLE`).
- 2026-12-08, uniworkos 1760 + 1761 (biểu mẫu ma trận kiểu HSA cho các môn trừ Văn/Anh của SP2E, SPT, THPTQG, H-SCA;
  migration `V202612081530` bỏ nhãn mặc định `TOAN_DU_LIEU_TONG_HOP` ở `SP2E_MATH_2026` Phần II và `DIA_CAU_KY_NANG` ở `SP2E_DIA_2026`,
  gộp ma trận độ khó cấp dòng lên cấp mục ở `HSCA_SUBJECT_*_SAMPLE`). Chỉ `expected/structure/SP2E_MATH_2026.json` và
  `expected/check/SP2E_MATH_2026.json` đổi: `SP2E_MATH_2026` Phần II bỏ `tagCodes`, hết lỗi `CELL_SHORTAGE`, nguồn mở rộng sang 84 câu,
  trạng thái `VALID` với 2 cảnh báo `EXAM_QUOTA_DEVIATION` (`TH`, `VDC`). `paper/`, `grading/`, `solver/` không đổi.
- 2026-12-08, uniworkos 1790 (#414, phân bổ MAPID tính mỗi câu chùm là 1 câu; chùm cỡ linh hoạt giữ đếm theo câu con).
  Chỉ `expected/paper/QDA-structure.json` đổi (bộ giải chọn chùm theo đếm mới ở QDA).
- 2026-12-08, redo0812 (uniworkos 1759/1760/1761/1764/1769/1744): gộp 5 nhánh redo0812 lên `develop`, hoàn thiện biểu điểm v2 (`UNI-3061`
  — `ScoringSync.mirror` bỏ qua khối `omitted`, giữ nguyên điểm từng khối khi ô `PART_TOTAL` khớp tổng hiện tại, tính phân số chính xác `ExactFraction`
  khi người soạn đổi tổng chia không hết), và ghi lại một lần sau khi gộp `origin/develop` (`#414`–`#417`, `a2ab7672a`; giữ nguyên thay đổi
  `expected/paper/QDA-structure.json` của `#414`). `productSha256` là cây `src/main` lúc ghi. Các khác biệt so với `origin/develop` (`a2ab7672a`), theo nhóm:
  - `structure/` (33 tệp) và `check/` (27 tệp):
    - **1760/1761 (`V202612081530`, `fix/redo0812-sp2e-hsa`)**: `SP2E_MATH_2026` Phần II bỏ `tagCodes`, hết `CELL_SHORTAGE`, thành `VALID` với 2 cảnh báo `EXAM_QUOTA_DEVIATION`.
    - **1759 (`V202612081545`, `fix/redo0812-rows-cond`)**: dòng bỏ điều kiện lọc mặc định (`tagCodes`, `slots`, `block.matrix`) ở `HSA_FULL`, `HSA_SUBJECT_VAN*`, `QDA_FULL`, `QDA_PART_LITERATURE`, `QDA_SUBJECT_VAN*`, `BCA_FULL`, `BCA_SUBJECT_VAN*`, `HSCA_SUBJECT_VAN*`, `THPTQG_LITERATURE_2025*`, `VSAT_SUBJECT_VAN*`, `literature-chain-1/2/3-BCA`, `literature-chain-1/2/3-THPTQG`; nguồn rộng hơn làm giảm/hết các lỗi `CELL_SHORTAGE`, `SLOT_SOURCE_SHORTAGE`, `SET_SHORTAGE` ở HSA/QDA/V-SAT.
    - **1744 v2 (`V202612081610`/`1611`, `feat/redo0812-scoring-v2` + sửa `UNI-3061`)**:
      - `VACT-structure`, `VACT_FULL`, `VACT_SUBJECT_TOAN`, `VACT_SUBJECT_VIETNAMESE`: chuyển sang phương thức `IRT` (300 đ/phần), bỏ `requiredPointsPerQuestion: 10` ở cấu trúc → `totalPoints: 0` ở kết quả kiểm tra.
      - `THPTQG_LITERATURE_2025`: giữ nguyên điểm từng khối `0,8 / 2 / 4` (tổng 10, nhóm `POINTS` = `PASS`) ở cấu trúc gốc và bước thêm/nạp lại (`literature-chain-2-THPTQG` giữ nguyên 0 diff ở `check/`); khi tắt 1 dòng tự luận (`-omitted`, `-remainder-omitted`, `literature-chain-1/3-THPTQG` bước `off`), tổng khối active giảm xuống 6 ≠ `partTotal` 10 nên `PART_TOTAL = 10` chia đều `10/6` cho các khối active còn lại (giữ nguyên điểm khối bị tắt) → tổng phần/bài vẫn khớp 10, hết `PART_POINTS_MISMATCH`/`POINTS_TOTAL_MISMATCH` ở bước tắt dòng.
  - `paper/` (1 tệp — `VACT-structure.json`) và `grading/` (1 tệp — `VACT-structure.json`): V-ACT đổi `pointsEach` / `maxPoints` / `earnedPoints` từ `10 → 1` do `IRT` chưa hiệu chuẩn đếm số câu đúng (chủ đích).
  - `solver/`: 0 tệp đổi. `SPT*`, `SP2E_VAN_OLD*`: 0 tệp đổi.
- 2026-12-09, UNI-3086 (commit `2c20a2e30`, xem trước khối chấm `IRT` của V-ACT dùng 1 điểm thô/câu khớp `AttemptPaperAssembler`/`ScoringRules`, thay vì rơi về điểm cũ 10/câu; thang hiển thị V-ACT vẫn giữ 1200). `productSha256` là cây `src/main` lúc ghi. Chỉ 1 tệp `expected/paper/VACT-structure.json` đổi (120 khác biệt qua 5 seed: `question/points` và `children/points` `10 → 1`, điểm phần `40/90/60 → 4/9/6`, `totalPoints` và kiểm tra `TOTAL_POINTS` `190 → 19`); câu được chọn, thứ tự, `solver/` và 8 kỳ còn lại không đổi.
- 2026-12-09, UNI-3061 (BA chốt 09/12 bỏ hoàn toàn phương thức chấm `IRT`; V-ACT quay về điểm cố định `10` điểm/câu theo thang đã có `1.200`: `600 / 300 / 300`). `productSha256` là cây `src/main` lúc ghi. Chỉ 10 tệp V-ACT đổi: `structure/` (4 tệp — `VACT-structure`, `VACT_FULL`, `VACT_SUBJECT_TOAN`, `VACT_SUBJECT_VIETNAMESE`: có lại `requiredPointsPerQuestion: 10`), `check/` (4 tệp cùng tên: `totalPoints` khớp thang `190 / 1200 / 300 / 300`), `paper/VACT-structure.json` và `grading/VACT-structure.json` (`pointsEach` / `maxPoints` / `earnedPoints` `1 → 10`, `scoringMode` `IRT → FIXED_POINTS`); `solver/` và 8 kỳ còn lại không đổi.
- 2026-12-09, UNI-3060 / 1769 (xóa khóa theo mẫu `publishable`/`omittedLocked` và mã lỗi `TEMPLATE_NOT_PUBLISHABLE`/`OMITTED_BLOCK_LOCKED`, mở kiểm tra `SCALE_INCLUDES_EXCLUDED_PART` cho mọi kỳ không phụ thuộc cờ mẫu). `productSha256` là cây `src/main` lúc ghi. Đổi 18 tệp ở `expected/check/` (13) và `expected/structure/` (5): `THPTQG_LITERATURE_2025*` và `literature-chain-1/2/3-THPTQG` bỏ `TEMPLATE_NOT_PUBLISHABLE`; `HSA/QDA/BCA_SUBJECT_VAN-omitted`, `SPT_VAN_2025-omitted`, `SP2E_VAN_OLD-omitted` và `literature-chain-1/3-BCA` đổi `POINTS_TOTAL_MISMATCH` thành `SCALE_INCLUDES_EXCLUDED_PART` khi thang lệch đúng điểm khối đã lược. `paper/`, `grading/`, `solver/` không đổi.
- 2026-12-09, UNI-3111/3112 (BA 1797 câu chùm chỉ cho 3 dạng câu con `SINGLE_CHOICE`/`SHORT_ANSWER`/`TRUE_FALSE`, migration `V202612092001` đổi khối Đọc hiểu `THPTQG_LITERATURE_2025` sang 5 câu `ESSAY` độc lập; BA 1798 bỏ `task_type_item_id` và nhóm danh mục `TASK_TYPE`, dọn `source.sql` bỏ cột `task_type_item_id`/`taskTypeItemId` và chuyển 15 câu con `ESSAY` `BASE-THPTQG-TPLVAN-SET01..03-C1..C5` thành câu `ESSAY` độc lập). `productSha256` là cây `src/main` lúc ghi. Chỉ 11 tệp đổi: `structure/` (6 tệp `THPTQG_LITERATURE_2025*` và `literature-chain-1/2/3-THPTQG`: khối Đọc hiểu `QUESTION_SET` → `ESSAY`, cập nhật `structureHash`/`checkFingerprint`) và `check/` (5 tệp: `THPTQG_LITERATURE_2025*` đổi khối Đọc hiểu sang `ESSAY` độc lập và `available` môn Văn `ESSAY` tăng `12 → 27`; `BCA_FULL`, `BCA_SUBJECT_VAN` có `available` khối Tự luận Văn tăng `12 → 27`). `paper/`, `grading/`, `solver/` không đổi.
- 2026-12-15, UNI-3374 (đồng bộ bản chuẩn theo hai migration chủ đích của UNI-3326 đã gộp lên `develop`: `V202612141400__hsca_van_max_score_22` nâng `HSCA_SUBJECT_VAN.max_score` `20 → 22` ở `00123cf8`, và `V202612141700__spt_template_scales_with_essay` nâng `SPT_MATH_2025` `max_score` `7 → 10`, `parts[2].maxPoints` `1 → 4` và `SPT_VAN_2025` `max_score` `3 → 5` ở `67064b56`). Chỉ sửa đúng 10 tệp: `expected/structure/` (5 tệp: `SPT_MATH_2025`, `SPT_VAN_2025`, `SPT_VAN_2025-essay-added`, `HSCA_SUBJECT_VAN`, `HSCA_SUBJECT_VAN-essay-added` — `overview.maxScore`, `parts[2].maxPoints` của SPT Toán, `structureHash`/`checkFingerprint`; hai ca `-essay-added` nhận thang `5.3` và `23` theo `LiteratureScale` FTM R-17) và `expected/check/` (5 tệp cùng tên — `maxScore`, nhóm `POINTS` thành `PASS`, bỏ lỗi `PART_POINTS_MISMATCH`/`POINTS_TOTAL_MISMATCH`, giảm `issueCount`, `SPT_MATH_2025` chuyển `INVALID → VALID`). `paper/`, `grading/`, `solver/` không đổi.
