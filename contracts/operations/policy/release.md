# Cổng nhận tin và tệp hỗ trợ · UNI-3018

Từ 2026-12-10 00:00 (giờ Việt Nam), WEB, ANDROID và IOS có biên nhận phiên bản `privacy-2026-12-10` trong [tệp đóng gói cùng backend](../../../backend/src/main/resources/shared/config/ops-publications.json), gắn mã băm của Chính sách bảo mật 2026-12-10 (vi/en). Kênh chỉ mở khi môi trường bật cờ và ghi đúng phiên bản đó. Tham chiếu phê duyệt trong biên nhận là mã tạm, thay bằng số văn bản thật của khách hàng trước production. G1/G2/G3, cấu hình bật cờ và bản nháp pháp lý đều không phải phê duyệt thu dữ liệu. Khi đóng, các kênh vẫn dùng email, hotline hiện hành; không gửi văn bản hay byte, không mở bộ chọn tệp hỗ trợ. Không thay đường đọc hồ sơ và chức năng ảnh đại diện.

| Đầu vào | Chủ chịu trách nhiệm | Điều kiện |
|---|---|---|
| Danh tính cho request hiện tại | Identity | Kết quả xác minh trong phiên còn hiệu lực: WEB, ANDROID, IOS hoặc UNKNOWN. UNKNOWN không mở. Không dùng nhãn thiết bị, kiểu token, cookie hoặc đường dẫn. |
| Biên nhận đã công bố | Vận hành và người phụ trách bảo mật/pháp lý, qua lần phát hành đã rà soát | Một bản ghi duy nhất cho kênh; đã đến thời điểm hiệu lực. Chỉ đưa vào bản build sau khi đối chiếu chính sách, chữ ký phê duyệt và bằng chứng công bố vi/en của **đúng kênh**. |
| Công tắc phát hành | Người có quyền cấu hình môi trường | Ví dụ với web: `thi360.operations.intake.web.enabled` phải đúng chuỗi `true`; `thi360.operations.intake.web.version` phải đúng phiên bản trong biên nhận. Với app, thay `web` bằng `android` hoặc `ios`. Mặc định bỏ trống cả hai khóa. |
| Quyền với phiếu/tệp | SUP và FILE | Ở máy chủ, kiểm đăng nhập, quyền với đối tượng và trạng thái nội dung trước ghi hoặc trả byte. Biên nhận không cấp quyền xem phiếu, tải tệp hay hoàn tiền. |

SUP và FILE gọi `identity.spi.VerifiedChannelProvider.permitsIntake()` ngay trước tiếp nhận. Hàm không nhận tham số kênh từ caller và dùng danh tính đã xác minh của request hiện tại. `currentChannel()` chỉ trả nguồn kênh cho việc đối chiếu. Khi chưa cấu hình được nguồn xác minh đáng tin, cả cờ và biên nhận hợp lệ vẫn không mở quyền ghi.

**Cấu trúc biên nhận.** Khóa ngoài là tên kênh viết hoa. Các trường văn bản bắt buộc: `channel` (khớp khóa), `version`, `effectiveAt` (giờ UTC dạng ISO 8601), `viSha256` và `enSha256` (64 chữ số hex thường của đúng nội dung công bố), `operationsApproval`, `privacyApproval`, `publicationRef`. Ba tham chiếu cuối trỏ vào bằng chứng đã lưu ở nơi hạn chế truy cập; không ghi họ tên, chữ ký hoặc hồ sơ gốc vào Git. Người phê duyệt kiểm tài liệu gắn với mã băm trước khi đưa vào danh mục. Backend kiểm cấu trúc và phiên bản của danh mục tin cậy; không gọi hệ thống ký duyệt hoặc suy đoán pháp lý từ mã băm. Không có route quản trị hay biến môi trường nào để chèn biên nhận.

**Đổi phiên bản hoặc rút lại.** Tắt công tắc của kênh trước; thay nội dung và danh mục sau khi được duyệt lại; chỉ bật lại bằng phiên bản mới sau kiểm tra bản công bố trên đúng thiết bị. Khi rút phê duyệt, loại bản ghi khỏi build tiếp theo và giữ công tắc tắt. Cờ sai, tài liệu tương lai, thiếu bản dịch/biên nhận hoặc còn phiên bản cũ thì máy chủ vẫn chặn cả tin không tệp và byte. Việc dừng tiếp nhận không xóa hồ sơ đã nhận, đổi hạn giữ hoặc mở quyền truy cập ngoài phạm vi.

Dữ liệu `fixture-1` và các tham chiếu giả chỉ ở test resources. Chúng không có trong danh mục của ứng dụng. Không sao chép dữ liệu thử sang cấu hình phát hành.
