# Dự thảo tiếp nhận hỗ trợ · UNI-3018

**Chưa phê duyệt, chưa công bố, chưa có ngày hiệu lực.** [Bản tiếng Việt](notice.vi.md) và [bản tiếng Anh](notice.en.md) là hai bản để duyệt cùng nhau. Không đưa thư mục này vào bộ sinh văn bản hoặc giao diện học viên.

| Nội dung hiệu lực hiện nay | Phần cần duyệt trước khi nhận tin hoặc tệp trong sản phẩm |
| --- | --- |
| [Bảo mật §1, §3–§6](../thi360-chinh-sach-bao-mat-thong-tin.md): hỗ trợ qua email/điện thoại; ảnh native chỉ để đặt ảnh đại diện. | Thêm đúng kênh, mục đích, trường thu, hai luồng đọc, bộ chọn tệp, xử lý gửi nhầm, xóa và bảo toàn theo [ma trận](retention.md). Không suy quyền thu từ quyền ảnh đại diện. |
| [Giao dịch §2, §3, §6](../thi360-dieu-kien-giao-dich-chung.md): cấp bài, phản hồi, hoàn tiền có căn cứ và đồng hồ riêng. | [Bảng mốc](deadlines.md) tách SLA nội bộ khỏi cam kết công bố; không dùng biên nhận web/app thay email yêu cầu hoàn. |
| Web và hai app dùng điều khoản và bảo mật vi/en tại `contracts/mobile/legal/`, phiên bản 2026-11-26. | Không đổi văn bản có hiệu lực hoặc suy đồng ý mới từ phiên cũ. Mọi thay đổi công bố là một lần phát hành riêng. |

## Người quyết định và bằng chứng theo kênh

1. Chủ vận hành đối chiếu quy trình thực tế với từng hàng ma trận và bảng mốc: ai nhận, ai xử lý tranh chấp, xóa/thu hồi thế nào. Người phụ trách bảo mật/pháp lý kiểm riêng mục đích, dữ liệu, cách chọn tệp, quyền đọc, thời hạn, bản dịch và thông báo cho người dùng. Cả hai ký vào **cùng phiên bản, đúng kênh**, ghi tham chiếu quyết định và thời điểm. Không có chữ ký trong dự thảo này.
2. Chủ xuất bản gắn phiên bản/ngày hiệu lực, đối chiếu bản vi/en và SHA-256 của nội dung đã ký; đồng bộ nguồn web và gói văn bản Android/iOS. Kiểm cả hai ngôn ngữ trên cả ba bề mặt, gồm phạm vi từng kênh và số liên hệ. Lưu URL/tham chiếu xuất bản, phiên bản app, giờ công bố/hiệu lực, kết quả đối chiếu; bản cũ không hỗ trợ chính sách mới tiếp tục hiện liên hệ.
3. Người có thẩm quyền phát hành ghi biên nhận riêng cho WEB, ANDROID, IOS: channel, version, effectiveAt, viSha256, enSha256, operationsApproval, privacyApproval, publicationRef. Chỉ bật kênh đã tới ngày hiệu lực và đã đồng bộ văn bản (lớp chứng thực client riêng đã bỏ theo quyết định người dùng 10/12/2026 · UNI-3151; kênh lấy từ phiên đăng nhập server + header `Thi360-Platform` với app); thiếu điều kiện thì đóng. Khi rút/hết hiệu lực hoặc phát hiện sai bản, tắt nhận mới ở kênh liên quan (cả chữ lẫn tệp), giữ liên hệ và việc đọc hồ sơ cũ theo quyền. Không xóa hồ sơ, giao dịch, audit để tắt kênh.
4. Danh mục thực: `backend/src/main/resources/shared/config/ops-publications.json` có biên nhận `privacy-2026-12-10` cho cả ba kênh (nội dung hỗ trợ đã đưa vào Chính sách bảo mật 2026-12-10). Khóa riêng: `thi360.operations.intake.{web,android,ios}.{enabled,version}`. Danh mục dương chỉ cho test: `backend/src/test/resources/ops-policy/fixture-publications.json`. Kiểm quyết định bằng `OpsChannelPolicyTest`; không có bộ quyết định thứ hai trong Node. G1, test đạt hay việc chốt thiết kế đều không phải chữ ký pháp lý.

Khi kênh đóng hoặc chưa đăng nhập, giữ lối liên hệ công khai sẵn có của kênh, không hiện trình nhập tin/chọn tệp hỗ trợ. Trong hai bản dự thảo, số kỹ thuật lấy từ điều kiện giao dịch §9; số về dữ liệu cá nhân lấy từ bảo mật §5/§6/§8. Hai số có mục đích khác nhau; nếu danh bạ giao diện và văn bản khác nhau, chủ vận hành phải đối chiếu trước khi xuất bản, không tự thay số ở giao diện hiện tại.
