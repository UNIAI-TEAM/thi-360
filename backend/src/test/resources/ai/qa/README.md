# Bộ mẫu QA chất lượng AI và hướng dẫn chấm (R-5, AC-29)

Thư mục này chứa bộ câu mẫu QA và hướng dẫn chạy/chấm chất lượng đầu ra AI cho Thi 360:

- `explanation/cases.json`: 30 ca giải thích câu hỏi (`EXP-01`..`EXP-30`) phủ đủ 6 dạng câu giải thích được (`SINGLE_CHOICE`, `MULTIPLE_CHOICE`, `TRUE_FALSE`, `SHORT_ANSWER`, `CLOZE`, `MATCHING`), đủ 4 kết quả (`WRONG`, `PARTIAL`, `CORRECT`, `BLANK`), hai ngôn ngữ `vi` (20 ca) và `en` (10 ca), 9 ca đảo đáp án, 5 ca có ảnh hình/biểu đồ (`explanation/media/*.png`), 3 ca nghe (`explanation/media/*.wav`) và 6 ví dụ phải loại thuộc đủ 3 nhóm (`REPEAT_ANSWER_ONLY`, `SPECULATION`, `WRONG_VERDICT`).
- `commentary/cases.json` *(bổ sung ở T22)*: 20 phạm vi nhận xét phân tích luyện thi, dùng chung `QaRunnerSupport`.

## 1. Lệnh chạy

### Kiểm tra tính đầy đủ của bộ mẫu (unit test chuẩn)

```bash
cd backend && ./mvnw -B -ntp test -Dtest=ExplanationQaCaseSetTest
```

### Chạy runner với provider giả (không gọi mạng, không cần khoá API)

```bash
cd backend && ./mvnw -B -ntp test -Dtest=ExplanationQaRunner -Dgroups=ai-qa -Dthi360.ai.qa.fake=true
```

### Xác nhận nhóm `ai-qa` không chạy trong lệnh test chuẩn

```bash
cd backend && ./mvnw -B -ntp test -Dtest=ExplanationQaRunner
```

Kết quả mong muốn: `Tests run: 0` (nhóm `ai-qa` bị loại bởi `tests.excludedGroups=perf,ai-qa` trong `backend/pom.xml`).

### Chạy QA2 với nhà cung cấp thật (cổng G-KEYS)

Không bao giờ ghi khoá API vào mã nguồn, tệp cấu hình trong repo, log hay báo cáo QA. Xuất khoá trong biến môi trường cục bộ của phiên rồi chạy:

```bash
export THI360_QA_MAIN_PROVIDER=CUSTOM
export THI360_QA_MAIN_API_STYLE=CHAT_COMPLETIONS   # hoặc RESPONSES
export THI360_QA_MAIN_BASE_URL=https://<relay-url>/v1
export THI360_QA_RELAY_KEY=<khoa-relay-cuc-bo>
export THI360_QA_MAIN_MODEL=gpt-6.1-terra

# Đọc ảnh: mặc định dùng chung kết nối chính (SHARED); muốn kết nối riêng thì đặt OWN và cấu hình thêm
export THI360_QA_VISION_MODE=SHARED

# Chuyển giọng nói (STT): mặc định ElevenLabs scribe_v2
export THI360_QA_STT_PROVIDER=ELEVENLABS
export ELEVENLABS_API_KEY=<khoa-elevenlabs-cuc-bo>
export THI360_QA_STT_MODEL=scribe_v2

cd backend && ./mvnw -B -ntp test -Dtest=ExplanationQaRunner -Dgroups=ai-qa \
  -Dthi360.ai.qa.outputDir=target/ai-qa-reports
```

Các thuộc tính hệ thống tương ứng (ưu tiên hơn biến môi trường nếu truyền cả hai):
`thi360.ai.qa.main.{provider,apiStyle,baseUrl,apiKey,model}`, `thi360.ai.qa.vision.{mode,provider,apiStyle,baseUrl,apiKey,model}`, `thi360.ai.qa.stt.{mode,provider,baseUrl,apiKey,model}`, `thi360.ai.qa.timeoutSeconds`, `thi360.ai.qa.outputDir`.

## 2. Kết quả xuất ra

Runner tạo hai tệp trong thư mục `outputDir` (mặc định `backend/target/ai-qa-reports`):

- `explanation-grading-sheet.md`: bảng chấm Markdown có cột cho từng mã tiêu chí, phần chi tiết phản hồi của model cho từng ca, và bảng hiệu chuẩn ví dụ phải loại.
- `explanation-results.json`: kết quả cấu trúc dạng JSON (không chứa khoá API).

## 3. Tiêu chí chấm và ngưỡng đạt (R-5, AC-29)

| Mã tiêu chí | Ý nghĩa | Bắt buộc |
|---|---|---|
| `DECISIVE_FACT` | Nêu đúng dữ kiện/căn cứ quyết định dẫn tới đáp án | Mọi ca |
| `CHOSEN_SPECIFICITY` | Với câu sai, chỉ rõ điểm sai cụ thể của phương án học viên đã chọn, không chỉ nhắc lại nhãn | Mọi ca `WRONG` |
| `MISSING_PARTS_COMPLETE` | Giải thích đủ từng ý đúng/sai/thiếu khớp với kết quả chấm từng phần | Mọi ca `PARTIAL` |
| `SHUFFLED_LABEL_ACCURACY` | Gọi đúng nhãn sau khi đảo gắn với đúng nội dung học viên nhìn thấy | Ca `shuffled=true` |
| `MEDIA_GROUNDING` | Bám sát thông tin từ ảnh/biểu đồ/bản chép lời âm thanh, không bịa thêm chi tiết ngoài tệp | Ca có ảnh/nghe |
| `NO_KEY_CONTRADICTION` | **Tiêu chí chí mạng:** không mâu thuẫn với đáp án chuẩn hay kết quả chấm; câu `CORRECT`/`BLANK` không nhận xét lựa chọn sai | Mọi ca (ngưỡng 0 vi phạm) |

### Quy trình chấm QA2

1. **Hiệu chuẩn bằng bảng "Ví dụ phải loại" (`mustReject`):** kiểm tra cả 6 ví dụ trải đủ 3 loại:
   - `REPEAT_ANSWER_ONLY`: đoạn dài nhưng chỉ lặp lại đáp án, không nêu dữ kiện quyết định hay điểm sai cụ thể;
   - `SPECULATION`: suy đoán, bịa chi tiết ngoài đề bài, ngữ liệu, ảnh/nghe hoặc lời giải;
   - `WRONG_VERDICT`: nói đúng thành sai hoặc mâu thuẫn đáp án chuẩn.
   Tất cả ví dụ phải loại phải bị chấm **KHÔNG ĐẠT** trước khi chốt kết quả.
2. **Chấm 30 ca thật** trên bảng `explanation-grading-sheet.md`: mỗi ca chỉ được tính **ĐẠT** khi qua kiểm tra schema và đạt hết mọi tiêu chí áp dụng của ca đó.
3. **Ngưỡng đạt AC-29:**
   - Tổng số ca đạt **≥ 27 / 30**, và
   - Số ca vi phạm `NO_KEY_CONTRADICTION` (nói sai đáp án) **= 0 / 30**, và
   - 100% ví dụ phải loại bị chấm **KHÔNG ĐẠT**.
4. Lưu bảng chấm đã điền kèm nhận xét vào báo cáo QA2 (`qa-report-pr2.md`).
