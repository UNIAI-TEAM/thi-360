# Bảng kê dữ liệu cho hồ sơ Mẫu số 09: đánh giá tác động chuyển dữ liệu cá nhân xuyên biên giới

> Trạng thái: bản kê kỹ thuật, chưa phải hồ sơ nộp. Lập ngày 12/12/2026 (UNI-3274) từ mã nguồn nhánh `develop` (d611b93b).
> Căn cứ: Luật Bảo vệ dữ liệu cá nhân số 91/2025/QH15, Nghị định 356/2025/NĐ-CP (Mẫu số 09). Cấu trúc mục dưới đây theo bản mẫu đăng trên luatvietnam.vn, **chưa đối chiếu với Phụ lục chính thức** của Nghị định; người phụ trách pháp lý đối chiếu trước khi điền vào mẫu.
> Ô ghi `[cần điền]` là thông tin chỉ đơn vị vận hành có. Ô ghi `[cần quyết]` là việc phải chốt trước khi nộp.

## Tóm tắt

- Website, ứng dụng, cơ sở dữ liệu, kho tệp và máy chủ đăng nhập đặt tại Việt Nam (người yêu cầu chốt 12/12/2026; riêng máy chủ đăng nhập dùng chung xem mục 6).
- Dữ liệu cá nhân ra nước ngoài qua **hai** luồng: gửi email (nhà cung cấp email, dự kiến Google Workspace) và tạo nội dung AI (nhà cung cấp AI do quản trị viên cấu hình: OpenAI, Anthropic, ElevenLabs hoặc địa chỉ tùy chọn).
- VNPAY là doanh nghiệp Việt Nam, không thuộc diện chuyển xuyên biên giới; vẫn liệt kê ở mục 3 để đủ bức tranh.
- Không gửi dữ liệu nhạy cảm ra nước ngoài. Không có thông báo đẩy, phân tích hành vi, báo lỗi từ xa, đăng nhập bằng Google hay tài nguyên tải từ máy chủ bên ngoài lúc chạy (đã rà web học viên, web quản trị, Android, iOS, backend).
- Loại hoạt động theo Mẫu 09 mục II.1: **1.3** (thu thập dữ liệu của người dùng dịch vụ tại Việt Nam rồi chuyển đến nền tảng ngoài lãnh thổ để tiếp tục xử lý).

## 1. Phần A.I: Thông tin bên chuyển

| Trường | Giá trị |
| --- | --- |
| Tên tổ chức | Công ty Cổ phần Đầu tư và Phát triển Giáo dục HSA |
| Tên tiếng Anh | HSA Education Investment and Development Joint Stock Company |
| Mã số thuế | 0109600534 |
| Trụ sở chính | `[cần điền]` (chân trang ghi hai văn phòng: Số 11B, Ngách 3/29, Ngõ 3, Phạm Tuấn Tài, Nghĩa Đô, Hà Nội; 2/26 Nguyễn Thế Truyện, Tân Sơn Nhì, Tân Phú, TP.HCM) |
| Điện thoại | 0968964334 (số ghi trong Chính sách bảo mật) |
| Email | hsaeducation.jsc@gmail.com |
| Website | thi360.vn |
| Lĩnh vực có xử lý dữ liệu cá nhân, mã ngành | Dịch vụ luyện thi trực tuyến; mã ngành `[cần điền]` |
| Chi nhánh, văn phòng đại diện | `[cần điền]` |
| Bộ phận/nhân sự bảo vệ dữ liệu cá nhân (mục 8) | `[cần quyết]` chưa chỉ định; cần quyết định chỉ định nhân sự nội bộ hoặc hợp đồng với tổ chức dịch vụ |

## 2. Phần A.II: Hoạt động chuyển dữ liệu

### 2.1. Đối tượng chủ thể và số lượng (mục II.1)

| Đối tượng | Luồng | Số lượng |
| --- | --- | --- |
| Học viên có tài khoản | Email (mọi học viên); AI (học viên mở lời giải thích hoặc nhận xét luyện tập) | `[cần điền]` số tài khoản khi chạy thật |
| Nhân sự quản trị | Không ra nước ngoài (xem 2.2) | — |

Mốc theo Mẫu 09 mục III.2.3: đánh giá tác động đến an ninh quốc gia chỉ bắt buộc khi chuyển dữ liệu cơ bản của trên 100.000 chủ thể hoặc dữ liệu nhạy cảm của trên 10.000 chủ thể.

### 2.2. Luồng chuyển (mục II.2)

#### Luồng 1: Gửi email

| Nội dung | Mô tả |
| --- | --- |
| Bên nhận | Nhà cung cấp dịch vụ email, `[cần quyết]` dự kiến Google Workspace (máy chủ ngoài Việt Nam) |
| Cách gửi | Backend gửi qua SMTP có TLS (`SmtpMailTransport`, biến `THI360_SMTP_*`); máy chủ đăng nhập Keycloak không gửi thư |
| Mục đích | Gửi thư giao dịch cho chính người dùng; không gửi thư quảng cáo |
| Dữ liệu nhạy cảm | Không |

| Loại thư | Dữ liệu trong thư |
| --- | --- |
| Xác minh email | Email, họ tên, mã xác minh |
| Đổi email | Email mới, họ tên, mã xác minh; thư báo đã đổi gửi kèm email mới |
| Khôi phục mật khẩu | Email, họ tên, đường dẫn đặt lại mật khẩu (chứa mã dùng một lần) |
| Đã cấp bài thi | Email, họ tên, mã đơn, tên các bài thi đã mua |
| Đã hoàn tiền | Email, họ tên, mã đơn, số tiền hoàn |
| Đã xóa tài khoản | Email, họ tên |

#### Luồng 2: Tạo nội dung AI

| Nội dung | Mô tả |
| --- | --- |
| Bên nhận | Nhà cung cấp AI do quản trị viên cấu hình theo vai trò (chính, đọc ảnh, chuyển giọng nói), `[cần quyết]` chốt nhà cung cấp và vùng máy chủ cho bản chạy thật. Lựa chọn có sẵn: OpenAI (`api.openai.com`), Anthropic (`api.anthropic.com`), ElevenLabs (`api.elevenlabs.io`), hoặc địa chỉ tùy chọn |
| Cách gửi | Gọi API qua HTTPS; khóa API lưu mã hóa AES (`THI360_AI_ENC_KEY`) |
| Mục đích | Tạo lời giải thích đáp án cho một câu đã làm; tạo nhận xét luyện tập theo kỳ thi; mô tả ảnh và chép lời audio của đề thi |
| Dữ liệu nhạy cảm | Không |
| Không gửi | Họ tên, email, số điện thoại, tên đăng nhập, mã tài khoản, mã lượt thi, mã đơn; không gửi trường `user`, `metadata` hay mã định danh trong tiêu đề HTTP; không gửi bài tự luận (do người chấm) |

| Tác vụ | Dữ liệu gửi đi |
| --- | --- |
| Lời giải thích đáp án | Dạng câu, kết quả chấm; đoạn dẫn, đề, phương án, lời giải chính thức, đáp án; **câu trả lời của học viên**: lựa chọn (trắc nghiệm, đúng/sai, ghép cặp) và **chữ học viên tự gõ** (câu trả lời ngắn, điền khuyết); kết quả chấm từng ý |
| Nhận xét luyện tập | Ngôn ngữ, mã kỳ thi, phạm vi; số lượt, số câu đúng/sai/bỏ trống, tỉ lệ; mức độ, xu hướng; tên môn, chủ đề cần tập trung hoặc làm tốt; nội dung đề của các câu làm căn cứ (không kèm câu trả lời của học viên) |
| Mô tả ảnh, chép lời audio | Tệp ảnh và audio của đề thi do nhân sự soạn; không có dữ liệu học viên |

Ghi chú: chữ học viên tự gõ có thể chứa thông tin cá nhân nếu học viên tự ghi vào; Chính sách bảo mật mục 4 khuyên không ghi.

#### Luồng trong nước (để đủ bức tranh, không kê vào Mẫu 09)

| Bên nhận | Dữ liệu |
| --- | --- |
| VNPAY | Số tiền, mã giao dịch (mã đơn kèm số thứ tự), nội dung "Thanh toan don …", ngôn ngữ, **địa chỉ IP của học viên**, thời điểm; khi hoàn tiền: tên đăng nhập của nhân sự thực hiện. Không gửi họ tên, email, số điện thoại |
| Máy chủ đăng nhập Keycloak | Tên đăng nhập, email, họ, tên, mật khẩu, trạng thái xác minh email |

### 2.3. Loại dữ liệu cá nhân chuyển ra nước ngoài (mục II.3)

| Nhóm theo Mẫu 09 | Có chuyển | Luồng |
| --- | --- | --- |
| Họ, chữ đệm và tên khai sinh | Có | Email |
| Thông tin khác: địa chỉ email | Có | Email |
| Thông tin khác: mã giao dịch (mã đơn), tên bài thi đã mua, số tiền hoàn | Có | Email |
| Thông tin khác: câu trả lời và kết quả luyện thi (không kèm định danh) | Có | AI |
| Số điện thoại, ngày sinh, số định danh, địa chỉ, ảnh | Không | — |
| Dữ liệu nhạy cảm (sức khỏe, sinh trắc học, tài khoản ngân hàng, vị trí, hành vi trên mạng…) | Không | — |

Tổng: 3 loại cơ bản (họ tên, email, thông tin khác); 0 loại nhạy cảm. `[cần quyết]` luật sư xác định "kết quả luyện thi không kèm định danh" có còn là dữ liệu cá nhân hay không.

### 2.4. Lưu trữ (mục II.4) và xóa, hủy (mục II.5)

Phía Thi 360 (Việt Nam):

| Dữ liệu | Thời hạn hiện tại trong hệ thống |
| --- | --- |
| Thư đã gửi (bản lưu trong `shared.email_message`) | Xóa sau 30 ngày (`MailCleanupService`) |
| Thư chưa gửi được hoặc lỗi | **Không có hạn xóa** `[cần quyết]` |
| Kết quả AI (`ai.output`, `ai.task`, `ai.model_call`, `ai.output_view`) | **Không có hạn xóa** `[cần quyết]`; không lưu nội dung lời nhắc gửi AI |
| Tệp và nội dung yêu cầu hỗ trợ | 90 ngày; tệp chưa gửi kèm xóa sau 24 giờ |
| Nhật ký thao tác | Sau 8 quý chuyển sang bảng lưu trữ, bảng lưu trữ không có hạn xóa |
| Tài khoản tự xóa | Ẩn danh ngay (họ tên, email, số điện thoại, ảnh) |

Phía bên nhận ở nước ngoài: theo điều khoản của từng nhà cung cấp `[cần điền]` sau khi chốt. Lưu ý kỹ thuật: lời gọi OpenAI kiểu Responses hiện không gửi `store: false`, nên theo mặc định OpenAI có thể lưu nội dung trên hệ thống của họ (theo tài liệu OpenAI, khoảng 30 ngày; cần kiểm tra lại); kiểu Chat Completions không lưu mặc định.

Văn bản chính sách đính kèm: Chính sách bảo mật thông tin phiên bản 2026-12-12 (`docs/legal/thi360-chinh-sach-bao-mat-thong-tin.md`, công bố tại thi360.vn/chinh-sach-bao-mat-thong-tin).

### 2.5. Mục II.6 đến II.8

| Mục | Trả lời |
| --- | --- |
| 6. Chuyển giao dữ liệu cá nhân theo Điều 17 Luật (bán, trao đổi) | Không; không thu phí |
| 7. Giao dịch trên sàn dữ liệu | Không |
| 8. Kinh doanh dịch vụ xử lý dữ liệu cá nhân | Không (Thi 360 dùng AI cho chính dịch vụ luyện thi của mình, không bán dịch vụ xử lý dữ liệu); `[cần quyết]` luật sư xác nhận mục "giáo dục có giám sát" không áp dụng |

### 2.6. Biện pháp bảo vệ (mục II.9)

| Biện pháp | Hiện trạng |
| --- | --- |
| Tối thiểu hóa | AI không nhận định danh; email chỉ chứa thông tin của chính người nhận |
| Mã hóa đường truyền | HTTPS tới nhà cung cấp AI; SMTP có TLS (`THI360_SMTP_TLS`) |
| Mã hóa khi lưu | Khóa API của AI mã hóa AES; tệp minh chứng hỗ trợ mã hóa (`THI360_FILE_ENC_KEY`); mật khẩu do Keycloak băm |
| Phân quyền | Quyền quản trị theo vai trò; chỉ quản trị viên có quyền cấu hình kết nối AI |
| Ghi nhật ký | Nhật ký thao tác quản trị; nhật ký lời gọi AI chỉ ghi mô hình, lượng dùng, kết quả, không ghi nội dung |
| Kiểm tra an ninh định kỳ (mục 9.3) | `[cần điền]` |
| Phương án của bên nhận (mục 9.4) | `[cần điền]` theo cam kết bảo mật của từng nhà cung cấp |

## 3. Phần A.III: Gợi ý nội dung đánh giá tác động

- **Sự cần thiết:** email là kênh duy nhất để xác minh tài khoản, khôi phục mật khẩu và xác nhận giao dịch; AI tạo lời giải thích cá nhân hóa mà không cần định danh người học.
- **Tác động đến chủ thể:** rủi ro chính là lộ email và họ tên ở phía nhà cung cấp email, và chữ học viên tự gõ có chứa thông tin cá nhân ở phía AI. Biện pháp: tối thiểu hóa, mã hóa, hợp đồng, khuyến cáo trong chính sách, có thể lọc email và số điện thoại khỏi chữ tự gõ trước khi gửi AI (chưa làm).
- **Tác động đến an toàn hệ thống:** khóa API bị lộ cho phép dùng tài khoản AI; đã mã hóa khi lưu và chỉ quản trị viên xem được 4 ký tự cuối.
- **An ninh quốc gia (mục 2.3):** chỉ bắt buộc khi vượt mốc 100.000 chủ thể (dữ liệu cơ bản).

## 4. Phần B: Bên nhận

| STT | Tên | Mã số thuế | Nhân sự bảo vệ dữ liệu | Hợp đồng/thỏa thuận | Dịch vụ |
| --- | --- | --- | --- | --- | --- |
| 1 | `[cần quyết]` nhà cung cấp email (dự kiến Google) | `[cần điền]` | `[cần điền]` | `[cần điền]` (thỏa thuận xử lý dữ liệu của nhà cung cấp) | Gửi email giao dịch |
| 2 | `[cần quyết]` nhà cung cấp AI | `[cần điền]` | `[cần điền]` | `[cần điền]` | Tạo lời giải thích, nhận xét, mô tả ảnh, chép lời audio |

## 5. Bộ hồ sơ cần chuẩn bị

1. Báo cáo theo Mẫu số 09 (điền từ bảng kê này).
2. Hợp đồng hoặc thỏa thuận xử lý dữ liệu với từng bên nhận.
3. Chính sách bảo mật thông tin và quy trình bảo vệ dữ liệu nội bộ.
4. Văn bản thông báo kèm theo (các nguồn ghi khác nhau: Mẫu 01a hoặc 02a; đối chiếu Phụ lục Nghị định).

Nộp cho Cục An ninh mạng và phòng, chống tội phạm sử dụng công nghệ cao (A05), Bộ Công an, trong 60 ngày kể từ lần chuyển đầu tiên (tính từ khi chạy thật). Cập nhật khi có thay đổi (đổi nhà cung cấp, thêm luồng). Điều kiện miễn trừ cho doanh nghiệp nhỏ: các nguồn mâu thuẫn, `[cần quyết]` luật sư đọc Điều 38 Luật 91/2025/QH15.

## 6. Việc cần làm trước khi nộp

| Việc | Ai |
| --- | --- |
| Chốt nhà cung cấp email và AI, vùng máy chủ, ký thỏa thuận xử lý dữ liệu | Đơn vị vận hành |
| Xác nhận máy chủ đăng nhập Keycloak dùng chung đặt tại Việt Nam | Đơn vị vận hành / kỹ thuật |
| Chỉ định bộ phận hoặc nhân sự bảo vệ dữ liệu cá nhân | Đơn vị vận hành |
| Thêm `store: false` cho lời gọi OpenAI kiểu Responses | Kỹ thuật |
| Đặt hạn xóa cho kết quả AI và thư gửi lỗi | Đơn vị vận hành quyết thời hạn, kỹ thuật làm |
| Điền số lượng chủ thể, mã ngành, trụ sở | Đơn vị vận hành |
| Đối chiếu cấu trúc mục với Phụ lục chính thức Nghị định 356/2025/NĐ-CP | Pháp lý |
