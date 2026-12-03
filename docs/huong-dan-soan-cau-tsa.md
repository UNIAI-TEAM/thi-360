# Hướng dẫn soạn câu và chùm cho kỳ TSA

> Dành cho người soạn ngân hàng câu hỏi. Kỳ TSA (Đánh giá tư duy ĐH Bách khoa Hà Nội) có ba phần: Tư duy Toán học, Tư duy Đọc hiểu, Tư duy Khoa học (Vật lí, Hóa học, Sinh học).
>
> Nguồn: đặc tả `docs/specs/2026-11-30-dang-de-tsa.md` (R-4, R-5, R-7, phụ lục B); bộ mẫu `backend/src/test/resources/templates/tsa.templates.mjs` (nạp bằng `exam/V202612020133__tsa_templates.sql`); luật của kỳ `exam/V202612020131__tsa_kind_profile.sql`. Số liệu dưới đây là của bài **vừa tạo từ mẫu**; quản trị viên sửa được cấu trúc của từng bài.

Trình soạn câu hỏi không biết câu sẽ dùng cho kỳ nào, nên không chặn khi soạn. Câu hoặc chùm sai hình dạng chỉ bị **bộ sinh đề bỏ qua**: kiểm tra toàn bài báo thiếu nguồn, đề không sinh được. Hướng dẫn này nêu những điều để câu được chọn.

## 1. Quy tắc chung cho mọi câu đánh số

Câu đánh số là câu đơn, hoặc từng câu con của một chùm. Ngữ liệu của chùm không phải câu đánh số.

| Dạng trong bài TSA | Loại câu ở ngân hàng | Điều kiện để được chọn |
|---|---|---|
| Một lựa chọn | Trắc nghiệm một đáp án (`SINGLE_CHOICE`) | Đúng 4 phương án |
| Đúng/Sai | `TRUE_FALSE` | 3 hoặc 4 mệnh đề |
| Điền đáp án | Trả lời ngắn (`SHORT_ANSWER`) | Câu "điền định lượng" phải khai định dạng nhập `INTEGER`, `DECIMAL` hoặc `FRACTION` |
| Kéo thả | Ghép đôi (`MATCHING`) | Không có điều kiện hình dạng riêng |

- **Chỉ bốn dạng trên.** Nhiều đáp án, Điền khuyết, Tự luận không dùng được trong bài TSA, kể cả làm câu con. Một chùm có một câu con thuộc ba dạng này, hoặc một câu Một lựa chọn không đủ 4 phương án, hoặc một câu Đúng/Sai 2 hay 5 mệnh đề, thì **cả chùm** bị loại.
- **Điểm:** mỗi câu đánh số 1 điểm. Đúng/Sai và Kéo thả **chấm trọn câu**: đúng hết mới được 1, sai hoặc bỏ trống một ý là 0, dù câu khai cách chấm khác ở ngân hàng. Cùng câu đó dùng ở kỳ khác vẫn chấm theo cách của kỳ đó.
- **Điền đáp án** so khớp đúng cách viết đã khai. Muốn nhận cả "0,25" và "0.25" thì khai cả hai đáp án; ghi yêu cầu làm tròn trong hướng dẫn nhập.
- **Tên dạng:** ở ngân hàng câu vẫn là "Ghép đôi"; trong bài TSA nhãn là "Kéo thả". Học viên trả lời mọi câu Ghép đôi bằng kéo thả.
- **Khai thuộc tính trên từng câu con.** Ở bài TSA, MAPID, độ khó và (ở Khoa học) khối lớp phải gắn **trực tiếp trên mỗi câu con**, kể cả khi cả chùm cùng một khối lớp hay cùng độ khó. Quy tắc MAPID, điều kiện độ khó theo vị trí câu con (Đọc hiểu, mục 2) và bảng chuyên đề × độ khó (Khoa học, mục 3) chỉ đọc thuộc tính gắn riêng trên câu con, không lấy của bộ hay ngữ liệu. Câu con để trống thì không khớp: chùm bị loại ở vị trí đó (`SET_REJECTED_AT_POSITION`) hoặc thiếu câu ở ô bảng chuyên đề (`TOPIC_CELL_SHORTAGE`).
- Câu phải ở trạng thái Sẵn sàng mới vào nguồn.

## 2. Tư duy Đọc hiểu: chùm 10 câu con theo vị trí

Mẫu: một dòng chùm "2 bài đọc × 10 câu con", hai bài đọc khác nhau. Mỗi vị trí câu con có ba điều kiện áp cho từng chùm:

| Vị trí | Kỹ năng (nhãn) | Dạng | Độ khó |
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

- **Đúng thứ tự.** Câu con thứ n của chùm phải khớp dạng và độ khó của vị trí n. Chùm đủ 10 câu con nhưng câu thứ 10 là Một lựa chọn thì bị loại; kiểm tra báo "vị trí 10 – Hoàn thành đoạn tóm tắt: cần Kéo thả, gặp Một lựa chọn".
- **Kỹ năng là nhãn.** Hệ thống chỉ lọc theo dạng và độ khó, không đọc được nội dung có đúng kỹ năng hay không. Người soạn tự xếp câu con theo đúng kỹ năng của vị trí.
- **MAPID cho cả mười câu con.** Nguồn của dòng là nhánh `VAN12-13282` "ĐGTD Bách Khoa". Mỗi câu con phải mang `VAN12-13282` hoặc một nút con của nó (ví dụ `VAN12-13283` Văn bản khoa học – kỹ thuật, `VAN12-13284` Văn bản văn học – báo chí, `VAN12-13285` Văn bản khoa học xã hội), và cả mười câu con phải cùng nằm dưới **một** nút nguồn. Gắn mã chỉ cho ngữ liệu là không đủ. Câu con được mang thêm mã khác (ví dụ mã kỹ năng).
- Ngữ liệu nên dài 800–1.200 chữ; hệ thống không kiểm độ dài. Một ngữ liệu chỉ xuất hiện một lần trong một đề; đề giữ nguyên ngữ liệu và mười câu con đúng thứ tự soạn, nên mọi tham chiếu vào văn bản (số dòng, chỗ trống đánh số) giữ nguyên.
- Cần ít nhất hai chùm hợp lệ khác ngữ liệu; nên có nhiều hơn để đề sinh ra khác nhau.

## 3. Tư duy Khoa học: ba chùm mỗi môn, trải nhiều chương

Mẫu mỗi môn: một dòng chùm "3 chùm × 4–5 câu con", không có câu đơn.

| Môn | Số câu | Cách ghép 3 chùm | Lớp 10 / 11 / 12 | Nhận biết / Thông hiểu / Vận dụng |
|---|---|---|---|---|
| Vật lí | 14 | 5 + 5 + 4 | 5 / 5 / 4 | 3 / 5 / 6 |
| Hóa học | 13 | 5 + 4 + 4 | 3 / 5 / 5 | 3 / 6 / 4 |
| Sinh học | 13 | 5 + 4 + 4 | 3 / 3 / 7 | 3 / 6 / 4 |

- **Giới hạn của ba môn** (luật của kỳ): tổng số chùm của môn từ 2 đến 3, mỗi chùm 3–5 câu con. Chùm 2 hoặc 6 câu con không bao giờ được chọn cho ba môn này. Nên soạn đủ cả chùm 4 và chùm 5 câu con.
- **Ít nhất một câu điền định lượng mỗi môn.** Mỗi môn cần ít nhất một câu Trả lời ngắn định dạng `INTEGER`, `DECIMAL` hoặc `FRACTION`; câu con trong chùm cũng tính. Câu Trả lời ngắn không khai định dạng không tính. Câu điền của môn khác không bù được.
- **Chùm đơn môn.** Câu con của một chùm cùng một môn. Chùm liên môn chưa làm.
- **Bảng chuyên đề × độ khó ở mức Bắt buộc.** Mỗi ô có số n > 0 đòi đề có ít nhất n câu đánh số mang MAPID của dòng (nút hoặc nút con), đúng khối lớp của dòng và đúng độ khó của ô; ô "–" không cấm gì. Mỗi câu đánh số chỉ được tính cho một ô. Bảng dưới là mẫu (NB / TH / VD, "–" là 0):

  | Môn | Lớp | Chuyên đề | NB | TH | VD | MAPID |
  |---|---|---|---|---|---|---|
  | Vật lí | 10 | Động học (chuyển động thẳng, ném) | 1 | 1 | – | `LY10-3994` |
  | Vật lí | 10 | Động lực học, các lực cơ học | – | 1 | – | `LY10-4040` |
  | Vật lí | 10 | Năng lượng, công, công suất | – | – | 1 | `LY10-4086` |
  | Vật lí | 10 | Động lượng | – | – | 1 | `LY10-4104` |
  | Vật lí | 11 | Dao động | – | 1 | – | `LY11-2342` |
  | Vật lí | 11 | Sóng | 1 | – | – | `LY11-2381` |
  | Vật lí | 11 | Điện trường | – | – | 1 | `LY11-2413` |
  | Vật lí | 11 | Dòng điện, mạch điện | – | 1 | 1 | `LY11-2449` |
  | Vật lí | 12 | Vật lí nhiệt, khí lí tưởng | 1 | – | 1 | `LY12-834`, `LY12-851` |
  | Vật lí | 12 | Từ trường, cảm ứng điện từ | – | – | 1 | `LY12-868` |
  | Vật lí | 12 | Vật lí hạt nhân, phóng xạ | – | 1 | – | `LY12-895` |
  | Hóa học | 10 | Cấu tạo nguyên tử, bảng tuần hoàn | 1 | – | – | `HOA10-12911`, `HOA10-12923` |
  | Hóa học | 10 | Năng lượng hóa học | – | 1 | – | `HOA10-12959` |
  | Hóa học | 10 | Tốc độ phản ứng | – | – | 1 | `HOA10-12965` |
  | Hóa học | 11 | Cân bằng hóa học | – | 1 | – | `HOA11-2483` |
  | Hóa học | 11 | Nitrogen, sulfur | 1 | – | – | `HOA11-2496` |
  | Hóa học | 11 | Đại cương hóa hữu cơ, hydrocarbon | – | 1 | – | `HOA11-2534`, `HOA11-2552` |
  | Hóa học | 11 | Dẫn xuất halogen, alcohol, phenol | – | – | 1 | `HOA11-2576` |
  | Hóa học | 11 | Hợp chất carbonyl, carboxylic acid | – | 1 | – | `HOA11-2595` |
  | Hóa học | 12 | Ester – lipid | – | – | 1 | `HOA12-943` |
  | Hóa học | 12 | Carbohydrate | 1 | – | – | `HOA12-961` |
  | Hóa học | 12 | Hợp chất chứa nitrogen, polymer | – | 1 | – | `HOA12-980`, `HOA12-1003` |
  | Hóa học | 12 | Pin điện, điện phân | – | – | 1 | `HOA12-1024`, `HOA12-1033` |
  | Hóa học | 12 | Kim loại | – | 1 | – | `HOA12-1040` |
  | Sinh học | 10 | Cấu trúc tế bào | 1 | – | – | `SINH10-4223` |
  | Sinh học | 10 | Trao đổi chất, enzyme | – | 1 | – | `SINH10-4237` |
  | Sinh học | 10 | Vi sinh vật | – | – | 1 | `SINH10-4256` |
  | Sinh học | 11 | Trao đổi chất ở thực vật | – | 1 | – | `SINH11-12819` |
  | Sinh học | 11 | Trao đổi chất ở động vật | – | 1 | – | `SINH11-12819` |
  | Sinh học | 11 | Cảm ứng, sinh trưởng và phát triển | 1 | – | – | `SINH11-12866`, `SINH11-12882` |
  | Sinh học | 12 | Di truyền phân tử | 1 | 1 | – | `SINH12-1144` |
  | Sinh học | 12 | Di truyền nhiễm sắc thể, quy luật di truyền | – | 1 | 1 | `SINH12-1164` |
  | Sinh học | 12 | Di truyền quần thể | – | – | 1 | `SINH12-1197` |
  | Sinh học | 12 | Tiến hóa | – | 1 | – | `SINH12-1203` |
  | Sinh học | 12 | Sinh thái học | – | – | 1 | `SINH12-1225`, `SINH12-1239` |

  Mã MAPID ở bảng là ứng viên cấp chương, chờ chuyên môn xác nhận; mã chưa có trong cây kiến thức hiện "Chờ mapping" ở bước Cấu trúc. Hai dòng Trao đổi chất của Sinh học 11 cùng trỏ `SINH11-12819`, nên cần **hai câu khác nhau** thuộc nút đó, mức Thông hiểu, lớp 11.

- **Vì sao chùm phải trải nhiều chương.** Mẫu chỉ có 3 chùm mà bảng có 11 đến 13 dòng Bắt buộc mỗi môn. Chùm chỉ một chương không bao giờ thỏa được bảng. Mỗi chùm phải gom câu con của nhiều chuyên đề, mỗi câu con mang MAPID, khối lớp và độ khó của chính nó.
- **Ở Hóa học và Sinh học phải có chùm trải hai khối lớp.** Chùm nhỏ nhất là 4 câu con, nên hai môn này không thể có ba chùm mỗi chùm một lớp. Cách đóng chùm thỏa mẫu theo khối lớp, ví dụ:

  | Môn | Chùm 1 | Chùm 2 | Chùm 3 |
  |---|---|---|---|
  | Vật lí (5/5/4) | 5 câu lớp 10, ví dụ Động học 2 (NB, TH), Động lực học 1 (TH), Năng lượng 1 (VD), Động lượng 1 (VD) | 5 câu lớp 11 | 4 câu lớp 12 |
  | Hóa học (3/5/5) | 3 câu lớp 10 + 1 câu lớp 11 | 4 câu lớp 11 | 5 câu lớp 12 |
  | Sinh học (3/3/7) | 3 câu lớp 10 + 1 câu lớp 11 | 2 câu lớp 11 + 2 câu lớp 12 | 5 câu lớp 12 |

- Trong mỗi chùm, phối hợp độ khó và dạng sao cho cả ba chùm cộng lại khớp bảng lớp, độ khó của môn và có ít nhất một câu điền định lượng. Câu Một lựa chọn, Đúng/Sai, Trả lời ngắn, Kéo thả trộn được trong một chùm.

## 4. Tư duy Toán học: câu đơn theo vị trí

Mẫu đặt 40 vị trí câu đơn, mỗi vị trí có dạng, khối lớp, độ khó và MAPID ứng viên (danh sách `positions` trong `tsa.templates.mjs`; xem ở bước Cấu trúc của bài TSA). Câu Toán là câu đơn, theo quy tắc chung ở mục 1. Dòng 39, 40 mang nhãn chuyên đề "Tổng hợp".

## 5. Sau khi soạn: đọc lỗi của kiểm tra toàn bài

Kiểm tra toàn bài nói rõ chỗ thiếu theo đơn vị, ví dụ:

- Đọc hiểu: "Đọc hiểu cần 2 bài đọc khác nhau × 10 câu con. Hiện có 1 chùm đáp ứng đủ các vị trí." và cảnh báo "Chùm … bị loại ở vị trí …: cần …, gặp …".
- Khoa học: "Hóa học có đủ 13 câu theo lớp, nhưng chưa ghép được đề có ít nhất 1 câu điền định lượng cùng các điều kiện chùm hiện tại."; thiếu theo dòng chuyên đề: "Vật lí · Động lượng: cần 1 câu Vận dụng, có 0".
- Số chùm: "… cần 3 chùm × 4–5 câu con, tổng 14 câu. Chưa ghép được từ các chùm hiện có."

Cách sửa thường gặp: thêm chùm đúng cỡ; gắn MAPID cho từng câu con; khai riêng khối lớp, độ khó cho câu con; khai định dạng số cho câu điền; đưa câu về Sẵn sàng. Quản trị viên có thể nới một dòng chuyên đề bằng cách chuyển nó sang "Chỉ đối chiếu"; hệ thống không tự nới.
