# Thiết kế vận hành Thi 360 · PBI-24–26

[Thử bản mẫu ngoại tuyến](mau-van-hanh.html) · [Đặc tả và ca nghiệm thu](../../specs/2026-12-03-van-hanh-pbi-24-26.md) · Biên bản kiểm tra: bình luận UNI-3010

> UNI-3010 · Bản để duyệt · 03/12/2026. Bố cục, tuyến điều hướng, nhãn và mặc định là đề xuất thiết kế. Mã, tài khoản và số liệu trong bản vẽ là ví dụ.

## 1. Căn cứ thiết kế

- Nguồn 26 PBI UniWork: PBI-24 Hỗ trợ (UNI-1653), PBI-25 Báo cáo (UNI-1654), PBI-26 Nhật ký (UNI-1655). Khi có xung đột, áp dụng PBI-01–13 và quyết định đã duyệt tương ứng trước. PBI-14–23 chỉ cung cấp bối cảnh AI/app; các luồng dưới đây không giả định miền nguồn đã có.
- [Nền tảng PBI-01/02, §10](../../specs/2026-11-13-base-port-pbi-01-02.md#10-nhật-ký-thao-tác); [UniNote PBI-03/phiên bản câu](../dot-2/uninote-pbi03-ngan-hang-cau-hoi.md), [PBI-04/bài thi](../dot-2/uninote-pbi04-thiet-lap-bai-thi.md); [UniNote PBI-07–08](../thuong-mai/uninote-pbi07-08-mua-thanh-toan.md), [PBI-09](../thuong-mai/uninote-pbi09-bai-thi-da-mua.md), [đặc tả thương mại §9.4–9.5](../../specs/2026-11-16-thuong-mai-pbi-05-09.md#94-hoàn-tiền-orderrefund-c14); [UniNote PBI-11](../luot-thi/uninote-pbi11-luu-bai-khoi-phuc.md), [PBI-12](../luot-thi/uninote-pbi12-cham-diem-ket-qua.md), [PBI-13](../luot-thi/uninote-pbi13-lich-su-luyen-thi.md), [đặc tả lượt thi §7.4, §11–12](../../specs/2026-11-16-luot-thi-pbi-10-13.md#12-vận-hành-web-admin-f18), [phụ lục app không bán](../../specs/2026-12-01-app-hoc-vien-khong-ban-phu-luc.md).
- **Đã thấy ở checkout gốc 6fded3780:** web học viên có Đơn hàng, Lịch sử, Kết quả/Xem bài và kênh liên hệ ở một số điểm. App có ba mục Bài thi của tôi, Lịch sử, Tài khoản; Đơn hàng là màn con. Admin có [menu Đơn hàng và Lượt thi](../../../apps/web-admin/src/lib/navigation.ts), [chi tiết đơn](../../../apps/web-admin/src/features/orders/components/order-detail-view.tsx), [thẻ đối soát đơn](../../../apps/web-admin/src/features/orders/components/reconciliation-report-card.tsx), [chi tiết lượt và xử lý lỗi](../../../apps/web-admin/src/features/attempts/components/attempt-detail-view.tsx), [ô Hỗ trợ còn là chỗ giữ chỗ trong hồ sơ học tập](../../../apps/web-admin/src/features/users/components/learning-profile-tab.tsx), [API danh sách audit kiểm quyền](../../../backend/src/main/java/vn/unicom/thi360/audit/api/AuditController.java). Các điểm nối này chưa tạo thành các màn PBI-24–26; menu admin hiện chưa có ba mục mới.
- Dùng [DESIGN.md §§2–5, 8, 11](../../../DESIGN.md): web dùng kit hiện hành, Be Vietnam Pro, bảng/thẻ, chip có chữ, ngăn và hộp thoại. Admin dày, không hero; màu chính cho Gửi/Áp dụng, màu nhấn thi dành cho bắt đầu hoặc tiếp tục thi. App dùng thành phần và palette native hiện có. Mặc định vi, có en, sáng/tối.

## 2. Điều hướng và quyền

| Màn | Đường vào đề xuất và cách quay về |
| --- | --- |
| HT-01 Danh sách, HT-02 Gửi, HT-03 Chi tiết | Web: Tài khoản → Yêu cầu hỗ trợ (nhóm tuyến `/account/support`). App: màn con từ Tài khoản, giữ ba mục chính. Điểm vào theo ngữ cảnh: Đơn đã có/đang kiểm tra → Hỗ trợ đơn này; lịch sử/kết quả → Báo vấn đề về lượt hoặc câu; AI chỉ từ nội dung thực sự có và được phép xem. Back về màn đã mở, giữ vị trí đọc. Sau gửi có Xem yêu cầu và Quay lại nơi vừa mở. |
| VH-01 Hàng chờ, VH-02 Hồ sơ, VH-03 Sự cố, VH-04 Xử lý | Admin: **Vận hành → Hỗ trợ**. Hồ sơ học viên có thể mở hàng chờ đã lọc đúng tài khoản. Hồ sơ hỗ trợ nối sang sự cố và đúng đối tượng tại Đơn hàng, Lượt thi, phiên bản câu hoặc AI. Back giữ bộ lọc, trang và dòng; từ xử lý nghiệp vụ về hồ sơ thì tải lại kết quả. |
| BC-01 Báo cáo, BC-02 Đối chiếu, BC-03 Xuất | Admin: **Vận hành → Báo cáo**, các tab điều hướng theo nhóm. Đối chiếu mở từ thẻ/chỉ số, về đúng nhóm, bộ lọc, mốc dữ liệu và vị trí đang xem. *(UNI-3120 đã bỏ xem chi tiết từ chỉ số.)* |
| NK-01 Tra cứu, NK-02 Bản ghi, NK-03 Chuỗi | Admin: **Hệ thống → Nhật ký**. Có đường vào từ hồ sơ, đơn, lượt hoặc phiên bản nguồn nếu đủ quyền. Đóng chi tiết về dòng đã mở, Back từ miền nguồn về đúng chuỗi. |

| Chủ thể | Phạm vi và hành động |
| --- | --- |
| Học viên | Chỉ gửi, xem, tải minh chứng công khai và bổ sung cho yêu cầu của tài khoản mình; nội dung thi/AI theo chính sách công bố. |
| Vận hành hỗ trợ | Đọc/hành động trong phạm vi hồ sơ được cấp: nhận, giao, chuyển, phản hồi, ghi chú, liên kết sự cố, kết luận. Quyền hỗ trợ không kéo theo quyền xem dữ liệu học tập, đơn, lượt, câu hay audit. Quyền đề xuất: `SUPPORT.VIEW` cho phép đọc theo phạm vi; thêm `SUPPORT.MODIFY` mới được xử lý. |
| Miền đơn/lượt/nội dung/AI | `ORDER.VIEW`, `ATTEMPT.VIEW`, `USER.LEARNING_VIEW`, `QUESTION.VIEW`, `EXAM.VIEW` theo đích. Giữ `ORDER.REFUND`, `ORDER.RECOVER`, `ATTEMPT.COMPENSATE`, `GRADING.MODIFY`, `QUESTION.MODIFY` theo luồng nguồn. AI cần quyền theo PBI-18 khi có. Giao hồ sơ không cấp các quyền này. |
| Báo cáo | `REPORT.VIEW` theo nhóm/phạm vi; `REPORT.EXPORT` mới được xuất; chi tiết cần thêm quyền xem miền đích. Xem tổng không cấp quyền đọc danh tính/giao dịch/bài làm. |
| Nhật ký | `AUDIT.VIEW` theo PBI-01/02, chỉ đọc. Dữ liệu chi tiết mở rộng và liên kết tới miền nghiệp vụ kiểm quyền nguồn; không có sửa/xóa nhật ký. |

Máy chủ kiểm quyền và phạm vi đối tượng khi tìm, mở màn, tải tệp, đi liên kết, gửi hành động. Admin thiếu quyền nhận thông báo trung tính; học viên thử mã của người khác nhận kết quả như mã không tồn tại. Không lộ tên, mã, số lượng hoặc dữ liệu qua bộ chọn, URL và màn lỗi. Hết phiên/thu hồi quyền phải bỏ dữ liệu không còn được phép trước khi hiện trạng thái mới.

## 3. PBI-24 · Học viên gửi và theo dõi

### HT-01/02 · Danh sách và biểu mẫu

~~~text
Yêu cầu hỗ trợ                        [Gửi yêu cầu]
[Trạng thái: Tất cả ▾]          Cập nhật lúc 09:48
HT-261203-018   Chưa thấy bài thi sau khi trả tiền
Đang xử lý · Thanh toán và quyền sử dụng · 09:48  >

‹ Yêu cầu hỗ trợ                  Gửi yêu cầu hỗ trợ
Loại vấn đề *       [Thanh toán và quyền sử dụng ▾]
Thông tin liên quan Đơn DH261203-0187    [Đổi] [Bỏ]
Mô tả *             [Đã thấy báo thu tiền lúc 09:10…]
Minh chứng (không bắt buộc)             [Chọn tệp]
Không gửi mật khẩu, OTP hay thông tin thẻ.
[Quay lại]                               [Gửi yêu cầu]
~~~

- Danh sách mới cập nhật trước; hàng có mã, tiêu đề ngắn, loại, trạng thái, mốc cập nhật. Rỗng: “Bạn chưa gửi yêu cầu nào” + Gửi yêu cầu; lọc không khớp: Xóa bộ lọc. Người chưa đăng nhập được dẫn đăng nhập; nếu không vào được tài khoản thì dùng kênh liên hệ hiện có. Hiện chính sách và hạn phản hồi theo loại (D-1); không yêu cầu lại thông tin liên hệ đã có.
- Loại đề xuất: Thanh toán/quyền sử dụng, Làm bài/lưu-nộp, Kết quả/nội dung câu, AI (chỉ khi nguồn có), Khác. Có thể báo khi không biết mã. Mở từ đối tượng thì điền trước, cho xem lại; bộ chọn chỉ trả đối tượng đúng loại và của tài khoản. Khi đổi loại thì báo và gỡ tham chiếu không còn phù hợp. Máy chủ gắn định danh, giờ tiếp nhận, nền tảng, phiên bản app/mã yêu cầu nếu cần. AI liên kết mã phản hồi và ngữ cảnh gốc từ máy chủ, không yêu cầu chép toàn bộ nội dung.
- Tệp minh chứng tùy chọn; chỉ chọn tệp cụ thể qua bộ chọn của hệ điều hành, không xin đọc cả thư viện ảnh. Trước khi bật trên native phải duyệt lại mô tả thu thập hỗ trợ trong chính sách hiện hành (hiện chỉ nêu thư viện ảnh cho avatar). Nhắc che thông tin thẻ/OTP; nếu lỡ tải lên, cách ly, không chuyển nội dung đó sang trao đổi, audit hay xuất. Hiện loại/giới hạn đang áp dụng. Từng tệp hiện tên, trạng thái tải/kiểm tra, Bỏ hoặc Thử lại. Có thể bỏ tệp lỗi rồi gửi; tệp chưa kiểm tra an toàn không mở được. Kiểm quyền mỗi lần tải/xem; không có URL công khai.
- Đang gửi giữ tên nút, chặn bấm lặp. Chỉ báo “Đã gửi yêu cầu…” và chuyển HT-03 khi máy chủ xác nhận. Lỗi nhập giữ nội dung và focus trường lỗi đầu tiên. Chưa phát lệnh thì hiện “Chưa gửi”; đã phát nhưng mất phản hồi: “Đang kiểm tra lần gửi”, tra cùng mã gửi theo tài khoản cho phiếu, tin bổ sung và tệp, không tạo mã mới; giữ nháp theo phiên/tài khoản, kiểm tra kết quả lần gửi trước khi thử lại cùng yêu cầu. Hỏi trước khi rời biểu mẫu đã sửa; không hiện nháp của tài khoản cũ.
- Trong lúc thi không mở biểu mẫu chặn đồng hồ hoặc đổi hành vi lưu/nộp. Luồng báo đầy đủ ở lịch sử/kết quả sau khi rời màn thi. Giữ giờ máy chủ, thao tác tiếp quản và kiểm tra nộp của PBI-10/11. Khi đơn đã thu mà chưa cấp, dùng “Bạn không cần thanh toán lại”; app không mở lại thanh toán hoặc mời mua.

### HT-03 · Chi tiết và trao đổi

~~~text
‹ Yêu cầu hỗ trợ    HT-261203-018            Đang xử lý
Chưa thấy bài thi sau khi trả tiền    [Xem đơn của tôi]
09:16 Bạn: Đã thấy báo thu tiền lúc 09:10.  [Minh chứng]
09:48 Thi 360: Đã xác nhận khoản thu; đang kiểm tra cấp quyền.
[Bổ sung thông tin…] [Chọn tệp]                   [Gửi]
Cập nhật cuối 09:48 • 03/12/2026                 [Tải lại]
~~~

Ba trạng thái công khai đề xuất: **Mới** (máy chủ đã nhận), **Đang xử lý** (đã nhận việc/chuyển nhóm/đang xác minh), **Đã xử lý** (có kết luận và phản hồi công khai). Tiến độ hoàn tiền hoặc lượt là nhãn riêng. Dòng trao đổi có “Bạn” hoặc “Thi 360”, giờ máy chủ và minh chứng công khai. Không trả ghi chú nội bộ, chứng từ nhà cung cấp, hồ sơ người khác hoặc log kỹ thuật. Gửi bổ sung thành công thông báo tin mới cho trình đọc màn hình, không đọc lại cả dòng thời gian.

Khi đã xử lý, hiện kết luận và lối về Đơn hàng, Bài thi của tôi hoặc Kết quả. “Vẫn cần hỗ trợ” tạo phiếu liên quan, giữ kết luận cũ (D-2). Web và app tải từ cùng dữ liệu khi mở lại hoặc Tải lại; có mốc cập nhật, hiện thời hạn phản hồi theo loại và phân biệt với thời điểm tiền thực về ngân hàng. Nếu sau này dùng thông báo ngoài app, chỉ gửi mã và liên kết cần xác thực, không kèm nội dung riêng.

## 4. PBI-24 · Vận hành tiếp nhận và xử lý

### VH-01/02 · Hàng chờ, hồ sơ, phân việc

~~~text
Vận hành / Hỗ trợ
[Loại] [Ngày tiếp nhận] [Tài khoản] [Người xử lý] [Trạng thái]
[Mã yêu cầu…] [Áp dụng] [Xóa lọc]    12 yêu cầu · Mới cập nhật trước
HT-261203-018 · Chưa thấy bài đã mua · U000148 · Chưa giao · Mới [⋯]

‹ Hỗ trợ / HT-261203-018                            [Nhận xử lý]
Trao đổi           | Đối tượng liên quan     | Điều tra và thao tác
Bạn / Thi 360      | Đơn DH261203-0187       | Căn cứ, kết luận, người xử lý
[Gửi cho học viên] | [Mở đơn] [Xem nhật ký]  | Sự cố SC-261203-004
[Ghi chú nội bộ]   |                         | Kết quả từ miền nguồn
~~~

Lọc loại, khoảng thời gian tiếp nhận, tài khoản, người xử lý (có Chưa giao), trạng thái, tìm mã; phân trang, tổng theo bộ lọc, sắp xếp mới cập nhật hoặc cũ nhất để tìm hồ sơ tồn. Không thao tác tài chính/cấp bù hàng loạt. Chi tiết ưu tiên trao đổi, sau đó liên kết và điều tra; dữ liệu và nút nguồn chỉ hiện theo quyền. Thiếu quyền thì nêu cần chuyển người có quyền, không trả dữ liệu bị hạn chế. “Gửi cho học viên” và “Lưu ghi chú nội bộ” là hai vùng độc lập, không chia sẻ nháp.

Hàng chờ chưa giao chỉ hiện cho người có quyền đọc nhóm nhận; sau chuyển, người thuộc riêng nhóm cũ mất ngay quyền mở phiếu, xem tin, tên/mã và tải tệp. Người có cả hai nhóm vẫn theo quyền hiện tại. Tải lại trang đang mở phải bỏ phần dữ liệu hết quyền. Nhận/Giao/Chuyển nhóm lưu người và giờ. Ghi kết quả điều tra có căn cứ và tham chiếu. Đánh dấu đã xử lý có xem trước kết luận công khai, không nói đã hoàn/cấp bù khi miền nguồn chưa xác nhận. Nếu đồng nghiệp vừa cập nhật, báo tải lại, giữ nháp để xem lại và không ghi đè. Dòng thời gian nội bộ giữ người, giờ, lý do và kết quả.

### VH-03 · Nhóm hồ sơ theo sự cố

~~~text
SC-261203-004 · Đã thu nhưng cấp quyền bị chậm
Căn cứ xác minh    | Mã truy vết, nguồn, người ghi nhận
Yêu cầu liên kết   | HT-…018 · HT-…023          [Liên kết]
Đã xử lý           | DH-…0187 · GD-…42 → Đã cấp quyền
Cần kiểm tra tiếp  | DH-…0211 · GD-…65
~~~

Liên kết/gỡ liên kết có căn cứ và lịch sử; giữ hồ sơ gốc. Sự cố nhóm hồ sơ và đối tượng ảnh hưởng nhưng không mở quyền đọc chéo hoặc tự thực hiện hành động hàng loạt. Với cùng đơn/giao dịch/lượt, hiện hành động trước đó cho người đủ quyền để họ kiểm lại. Miền nguồn vẫn chặn trùng theo lần cấp từ đơn, lần hoàn của giao dịch và cấp bù của lượt gốc, cả khi hai người xử lý từ hai hồ sơ. Khoản hoàn một phần hợp lệ tiếp theo vẫn theo giới hạn/điều kiện của giao dịch.

### VH-04 · Mở đúng màn nghiệp vụ

~~~text
Tiếp tục cấp quyền · DH261203-0187
Tài khoản U000148 · Bài thi HSA · Đã thu 120.000 ₫
Khoản thu gốc không trùng; đơn chưa hoàn tất cấp quyền.
Người dùng sẽ không bị thu thêm tiền.
Lý do * [Đối chiếu khoản thu; việc cấp quyền bị gián đoạn.]
[Hủy]                                    [Tiếp tục cấp quyền]

Hoàn tiền · GD-…42 (Khoản thu trùng) · Đơn DH261203-0187
Đã thu 60.000 ₫ · Đã hoàn 0 ₫ · Còn tối đa 60.000 ₫
Số đề nghị [60.000] ₫ · Quyền dùng bài thi không thay đổi
[Đã xác minh lỗi hệ thống] · Lý do * [Khoản thu lặp đã đối chiếu]
[Hủy]                                       [Yêu cầu hoàn tiền]

Cấp bù 1 lượt · LT-…315 · U000148 · Bài thi HSA
Lượt gốc: Đã đánh dấu lỗi hệ thống · Chưa cấp bù
Giữ đáp án và kết quả của lượt gốc.
Lý do * [Phần sau không sinh được; căn cứ REQ-…223]
[Hủy]                                          [Cấp bù 1 lượt]
~~~

| Nhánh | Luồng và phản hồi |
| --- | --- |
| **Tra soát** | `ORDER.VIEW`: kiểm từng lần thu, khoản trùng, giờ, mã giao dịch, lịch sử hoàn, lần cấp. Thu chưa xác nhận không được hoàn. Nhầm tài khoản, nhập sai đáp án hoặc lỗi thiết bị không mặc nhiên là lỗi hệ thống. |
| **Phục hồi quyền** | `ORDER.RECOVER` từ đơn đã xác nhận chưa cấp xong. Khoản thu gốc phải không trùng và chưa từng hoàn thành công dù một phần, không có lần hoàn chờ/chưa rõ. Nếu khoản chính đã thu 120.000 ₫ và đã hoàn 20.000 ₫ thì không hiện hành động cấp lại, kể cả hai người cùng thử. Quyền đang có và khoản thu dư đã hoàn là hai chuyện riêng; đơn miễn phí theo điều kiện đã duyệt, không cần giao dịch VNPAY. Xác nhận đơn, tài khoản, quyền bài và lý do. Đã có quyền thì đồng bộ nguyên quyền, giữ lượt đã dùng. Đồng thời chỉ một lần cấp, không thu thêm. |
| **Hoàn tiền** | `ORDER.REFUND` từ đúng giao dịch đã thu. Hộp thoại hiện đơn/tài khoản/giao dịch, số thu/đã hoàn/tối đa/số đề nghị, căn cứ lỗi hệ thống, lý do và ảnh hưởng tới quyền. `PROCESSING` hay `UNKNOWN` khóa lần mới, cho tra cứu. Hai phiếu cùng yêu cầu hoàn dùng chung một mã quyết định, cả khi lần đầu đã thành công; hoàn thêm có căn cứ khác phải lập quyết định riêng. Hiện riêng “Lần hoàn đã ghi nhận” và “Tiền về phương thức gốc: chưa xác nhận/đã xác minh”. Khi `00/06` hoặc quá hạn mà chưa có xác nhận ghi Có hợp lệ, ghi “Đến hạn, chưa có xác nhận” khi chạm hạn, không tự chi lại. Kế toán đủ quyền ghi mã chứng từ đã đối chiếu, giờ hiệu lực và người xác minh theo R-3 trước khi dừng hạn. Hoàn tay chỉ khi lần API của giao dịch `FAILED`; `UNKNOWN` phải tra cứu hoặc có chứng từ VNPAY chưa hoàn để kết luận thất bại, rồi mới ghi hoàn tay với mã chứng từ, lý do và xác nhận lần hai. Hoàn khoản trùng hoặc một phần không thu hồi lượt; hoàn hết khoản gốc thu hồi lượt chưa dùng/chưa giữ, lượt đang làm theo quy tắc PBI-08/11. |
| **Khôi phục lượt còn mở** | `ATTEMPT.VIEW`: xem phần, hạn máy chủ, bản cuối đã nhận, tình trạng nộp/tiếp quản. Dẫn về “Tiếp tục” nếu còn hợp lệ, cùng snapshot và quyền. Không mở lại phần đã đóng, gia hạn, đổi đề, chép nháp thiết bị khác hay sửa đáp án/giờ. Khi chưa rõ đã nộp thì tra trạng thái lượt gốc. |
| **Đánh dấu lỗi/cấp bù** | `ATTEMPT.COMPENSATE`: ghi lý do/căn cứ, đánh dấu lỗi hệ thống đã xác minh. Lỗi sinh phần sau kéo dài còn mở xử lý đóng theo luồng nguồn, hộp thoại nói rõ hệ quả. Chỉ khi đã đánh dấu hỏng, đủ điều kiện và chính người có quyền xác nhận căn cứ, lý do (D-3) thì xác nhận cấp **1 lượt**; hiện lượt gốc, tài khoản, bài thi, lý do. Đã cấp thì hiện bản ghi sẵn; lần cấp nguồn đã hoàn hết thì chặn. Giữ đáp án, giờ, kết quả/lịch sử cũ; chỉ báo “Đã cấp bù 1 lượt” khi thành công. Lỗi sinh trước bắt đầu dùng luồng trả lượt đã giữ; chạy lại chấm dùng `GRADING.MODIFY`. |
| **Nội dung/AI** | Chuyển cho nhóm có quyền, gắn mã câu snapshot, phiên bản hoặc mã phản hồi/tác vụ AI gốc. Nguồn chưa có thì hiện “Chưa có dữ liệu liên kết”. Không sửa đáp án/điểm trong hồ sơ. Phân biệt chạy lại GRADING_ERROR trên snapshot cũ, mở lại bản chấm tự luận, và hiệu chỉnh điểm đã công bố do sai đáp án. Việc cuối chưa có luồng tự động tổng quát ở checkout: chuyển nội dung rồi chờ người có thẩm quyền duyệt phạm vi/lý do; giữ điểm cũ tới khi bản hiệu chỉnh trở thành chính thức. Sửa ngân hàng không đổi điểm hàng loạt. Không đưa prompt/khóa vào trao đổi. |

Hồ sơ giữ tham chiếu, giờ, người, lý do và kết quả được phép đọc; không ghi trực tiếp số dư, điểm, trạng thái tiền hoặc lịch sử lượt. Nếu chưa rõ kết quả sau xác nhận, đọc lại miền nguồn trước khi cho thử lại. Từ “đang hoàn” của giao dịch không đồng nghĩa “đã xử lý” của hồ sơ.

**Các đồng hồ trên hồ sơ đã thu nhưng chưa có bài:** ghi riêng giờ nhận phiếu, giờ xác nhận thanh toán, giờ nhận email hoàn hợp lệ, giờ chấp thuận. “Phản hồi kỹ thuật” 24 giờ làm việc; “Cấp bài” 48 giờ làm việc từ thanh toán hợp lệ (08:00–17:30, thứ Hai–Sáu, trừ ngày lễ). Lỗi cấp bài quá 72 giờ và chưa lượt nào bắt đầu là diện **xét** hoàn; không tự hoàn ở mốc đó. Hồ sơ hoàn theo điều kiện §6c gửi email trong 7 ngày kể từ sự việc, phản hồi 3 ngày làm việc, hoàn về phương thức gốc trong 7 ngày làm việc từ chấp thuận. App/web ghi biên nhận và hướng dẫn email, không tự coi thời điểm gửi phiếu là giờ nhận hồ sơ hoàn hợp lệ. Nhánh gián đoạn dịch vụ từ 48 giờ trở lên là xử lý thời hạn quyền còn hiệu lực, không phải đồng hồ cấp bài. Quyền/lịch sử cũ tiếp tục theo miền nguồn; quyền chỉ xem điểm không mở đáp án qua Hỗ trợ.

## 5. PBI-25 · Báo cáo, đối chiếu và xuất

### BC-01 · Báo cáo theo nhóm

~~~text
Vận hành / Báo cáo                               [Xuất dữ liệu]
[Thương mại] [Lượt thi & điểm] [Kiến thức] [AI] [Hỗ trợ]
[Khoảng ngày] [Kỳ thi] [Sản phẩm/phiên bản] [Hình thức] [Lọc khác]
[Áp dụng] [Xóa bộ lọc]
Đã áp dụng: 01–03/12/2026 · HSA · Dữ liệu thật · Giờ Việt Nam
Dữ liệu đến 03/12/2026 10:30      [Định nghĩa chỉ số] [Tải lại]
Tiền thu              Tiền hoàn              Số ròng
300.000 ₫             60.000 ₫               240.000 ₫
[Xem đối chiếu]       [Xem đối chiếu]
Biểu đồ theo ngày     [Xem dạng bảng]
Ngày        Người mua       Số đơn       Tiền thu      Tiền hoàn
~~~

| Nhóm | Chỉ số, đơn vị và cách đọc |
| --- | --- |
| **Thương mại/quyền** | Người mua duy nhất, số đơn, tiền thu, hoàn, ròng, số quyền đã cấp (tách số lượt). Tách người/đơn/giao dịch/lần cấp. Người mua trả tiền và số đơn theo thời điểm xác nhận khoản thu chính (paid_at), không theo ngày cấp bài hay ngày có khoản dư; miễn phí tách riêng. Chỉ tính dòng tiền thu/hoàn đã xác nhận; ròng = thu − hoàn trong phạm vi. Phân biệt thu chính, thu dư, hoàn chính, hoàn dư và bút điều chỉnh khi một lần hoàn trước đó bị bác; không viết lại bản xuất ở mốc cũ. Khoản thành công đến muộn chưa phân loại xuất hiện ở mục cần đối soát, không tự tính hoặc mở phục hồi. Ghi rõ mốc mỗi chỉ số vì kỳ thu/hoàn có thể khác. Cho đối chiếu khoản thu trùng và khoản hoàn tương ứng, không nhân người/đơn. Đơn bộ đề ở cấp sản phẩm, quyền ở cấp bài; không nhân tiền thu cho mọi bài khi chưa có quy tắc phân bổ. |
| **Lượt thi và điểm** | Lượt bắt đầu/hoàn thành/lỗi; phân bố điểm theo bài, phần, môn, nhóm hình thức/thang tương thích. Tách lượt thử/xem trước/lỗi kỹ thuật, phân biệt đã nộp/chờ chấm/đã có điểm. Không biến lỗi hoặc chưa chấm thành 0; không cộng điểm khác thang; FULL không đếm lặp theo phần. |
| **Kiến thức** | Chủ đề cần củng cố ở mức tổng hợp, số quan sát/lượt, tỷ lệ, khoảng thời gian, đủ/chưa đủ dữ liệu nếu nguồn có. Theo snapshot/quy tắc FR-15; không đếm lặp câu nhiều MAPID, không coi lỗi kỹ thuật là sai. Không tự đặt ngưỡng mẫu. |
| **AI** | Tác vụ thành công/thất bại và mức dùng theo chức năng/kỳ; loại gửi lặp theo định danh tác vụ. Lỗi AI chỉ ảnh hưởng nhóm AI, thống kê thi vẫn đọc được. |
| **Hỗ trợ** | Số yêu cầu theo loại/trạng thái/thời gian; tách số hồ sơ/sự cố. Mốc lọc có tên, chi tiết theo quyền; số tổng không chứa trao đổi, tệp hay danh tính. Chỉ báo quá hạn phản hồi đầu tiên theo lịch và loại hồ sơ trong D-1; không dùng nó để quyết định hoàn hay cấp bù. |

Bộ lọc theo thời gian, kỳ thi, sản phẩm/phiên bản, hình thức, môn, nền tảng, trạng thái. Chỉ áp dụng chiều nhóm hỗ trợ; đổi nhóm nêu lọc nào không áp dụng. Phiên bản/môn lấy theo nguồn hoặc snapshot, nền tảng “Không xác định” riêng với Web/iOS/Android. Ghi múi giờ và mốc đo của từng chỉ số (ngày thu, ngày hoàn, ngày bắt đầu/nộp…). Định nghĩa chỉ số có đơn vị, cách đếm, trường hợp loại và phiên bản quy tắc nếu có.

Tách bộ lọc đang sửa và **đã áp dụng**. Đối chiếu và tệp dùng đúng bộ lọc/phạm vi/mốc dữ liệu đang xem; nếu mốc không còn, yêu cầu tải lại và xác nhận mốc mới. Mỗi nhóm có tải/lỗi riêng. Với đơn mua, nền tảng là nơi đã tạo đơn; học viên mở đơn trên app không biến nó thành đơn mua qua app. Với một ngày chỉ xác nhận khoản dư của đơn hôm trước, số người và đơn mua mới trong ngày là 0 dù sổ có dòng tiền. Phân biệt 0 xác nhận, không có dòng khớp, nguồn chưa cập nhật/chưa sẵn sàng và thiếu quyền. Biểu đồ luôn có bảng tương đương, số và mẫu số đọc được không cần rê chuột.

### BC-02/03 · Xem chi tiết và xuất

> UNI-3120 đã bỏ xem chi tiết từ chỉ số.

~~~text
‹ Thương mại / Đối chiếu tiền hoàn                    60.000 ₫
01–03/12/2026 · HSA · Theo ngày hoàn · Dữ liệu đến 10:30
Mã hoàn    Mã giao dịch gốc   Ngày xác nhận   Số tiền   Kết quả
HTN-…041   GD-…42             03/12 09:35     60.000 ₫ Đã hoàn

Xuất dữ liệu
Phạm vi: Thương mại · 01–03/12/2026 · HSA · dữ liệu đến 10:30
Mức dữ liệu: [Tổng hợp ▾]  Nhóm trường: trường được cấp
[Hủy]                                      [Tạo tệp xuất]
~~~

Xem sâu giữ các chiều đã áp dụng, thêm điều kiện của chỉ số đã bấm và ghi rõ điều kiện đó. Có quyền chi tiết thì hiện dòng giao dịch đối chiếu và tổng; người chỉ xem tổng không thấy dòng hay nút Mở giao dịch. Liên kết Đơn hàng/Lượt thi/Hỗ trợ/Nhật ký tiếp tục kiểm quyền ở đích.

Kiểm quyền lúc **tạo, chạy, sẵn sàng và mỗi lần tải tệp** (R-7), theo phạm vi, mức chi tiết và cột; xem trước các nhóm cột. “Chi tiết” cần quyền xem nguồn và xuất chi tiết. Trong bản này, CSV không chứa email, số điện thoại, đáp án, nội dung AI, dữ liệu thẻ, trao đổi hay tệp hỗ trợ, kể cả khi xuất chi tiết. Tệp ghi thời điểm tạo, mốc dữ liệu, múi giờ, bộ lọc, phạm vi và hạn chế quyền/cột/dòng; không cắt âm thầm. Trạng thái: Đang chuẩn bị → Sẵn sàng tải, hoặc Lỗi/Hết hiệu lực/Thu hồi quyền. Chưa áp dụng bộ lọc hoặc mốc chưa xác nhận thì chỉ rõ bước cần làm. Rỗng thì báo trước khi tạo. Audit ghi người, nhóm, phạm vi và kết quả xuất, không ghi nội dung tệp.

## 6. PBI-26 · Nhật ký và truy vết

### NK-01/02 · Tra cứu và đọc bản ghi

~~~text
Hệ thống / Nhật ký
[Tìm theo ▾: Mã giao dịch] [GD-…42] [Từ… Đến…] [Tra cứu]
[Module] [Hành động] [Tác nhân] [Kết quả]
03/12 09:35:12  Hệ thống  Xác nhận khoản hoàn  GD-…42  Thành công
03/12 09:29:04  Vận hành  Gửi yêu cầu hoàn     GD-…42  Thành công

Ngăn: Gửi yêu cầu hoàn · EVT-…305
03/12/2026 09:29:04 (UTC+07:00) · Vận hành · GD-…42
Lý do: Đã đối chiếu khoản thu trùng.
Trước → Sau: Chưa có lần hoàn → Đã gửi yêu cầu
Yêu cầu đã được nhận · Mã liên kết REQ-…031 [Sao chép]
[Xem chuỗi truy vết]
~~~

Tìm theo tài khoản (chọn người thực hiện hay tài khoản liên quan), mã đơn/giao dịch/lượt/đề sinh, sản phẩm/phiên bản, mã liên kết yêu cầu. Dùng định danh tài khoản ổn định vì tên đăng nhập tái sử dụng. Lọc thời gian, module, hành động, loại tác nhân, kết quả; giờ mới nhất trước và phân trang. Kỳ cũ tra bảng lưu trữ theo PBI-01/02, không nhầm lỗi/đang tải với không có sự kiện. Chi tiết có mã, giờ máy chủ, người/dịch vụ, đối tượng, trước/sau được phép hoặc phiên bản, lý do, kết quả, mã lỗi và mã liên kết. Kết quả là kết quả **của chính sự kiện**; gửi yêu cầu hoàn thành công chưa phải đã hoàn. Phân biệt Hệ thống, Quản trị nền tảng và Người dùng. Trường không có ghi “Không áp dụng”, bị hạn chế ghi “Không hiển thị trong phạm vi quyền”.

Nhóm sự kiện: xác thực, thay quyền, danh mục, câu/ngữ liệu, ma trận, xuất bản, giá, giao dịch, cấp/thu hồi/cấp bù quyền, mở/đóng lượt, chấm, gọi AI, hoàn tiền; thêm thao tác hỗ trợ/xuất theo đề xuất. Lỗi sinh đề hiện mã và ràng buộc không thỏa ở đích đủ quyền; lỗi lưu/chấm/AI hiện mã chuẩn. Học viên chỉ thấy hướng dẫn dễ hiểu và mã tra cứu cần thiết.

**Hiện có:** `GET /api/v1/admin/audit-events` với `AUDIT.VIEW` và các lọc `targetType`, `targetId`, `actorId`, `action`, `from`, `to`. Tìm theo mã nghiệp vụ, liên kết nhiều miền, lọc mở rộng và giao diện là đề xuất.

### NK-03 · Chuỗi truy vết và dữ liệu được phép xem

~~~text
Truy vết GD-…42                            [Về nhật ký]
Giao dịch gốc → Đơn → Quyền phát sinh → Lượt đã dùng quyền
      └─ Các lần tra soát/hoàn và lịch sử thực hiện lại
Lượt thi → Snapshot đề + phiên bản ma trận
      ├─ Phiên bản câu/ngữ liệu khi làm
      └─ Chốt lượt → chấm/chấm lại → kết quả
~~~

- Danh sách có thứ tự và nhãn quan hệ. Mắt xích đủ quyền có mã, giờ, trạng thái và liên kết; thiếu quyền thì dùng nhãn trung tính, không trả mã/nội dung. Phân biệt bị giới hạn, chưa phát sinh (đơn chưa cấp), không áp dụng (đơn miễn phí). Tìm nhanh khớp mã sự kiện/đối tượng; chỉ nút “Xem chuỗi liên quan” mới mở rộng kết quả. Bản mẫu minh họa cả một cạnh bị giới hạn; các ví dụ quyền của mẫu không phải kiểm tra máy chủ. Không gán quyền cho khoản thu trùng đã hoàn; tra lượt gốc, đề sinh, câu/ma trận và bản chấm đúng phiên bản theo sự kiện.
- Chỉ lấy trường theo nhóm sự kiện; không có JSON thô hoặc nút xuất audit. Không ghi/trả/sao chép mật khẩu, OTP, token, link đặt lại, khóa tích hợp, dữ liệu thẻ/thanh toán nhạy cảm, prompt, stack trace, payload thô hoặc nội dung minh chứng. Không trả trường bị hạn chế tới trình duyệt rồi mới che.
- PBI-01/02 chốt audit **lưu vĩnh viễn, không che email/số điện thoại trong dữ liệu audit hiện hữu**. Màn danh sách/chuỗi mới chỉ lấy trường cần, đề xuất không đưa thông tin liên hệ, IP hoặc payload vào tóm tắt; chi tiết theo chính sách đọc đã duyệt. Không đổi quyền/API hoặc dữ liệu PBI-01/02. D-5 giữ nguyên quy tắc audit đã duyệt; thay đổi chính sách sau này cần được phê duyệt riêng. Minh chứng và tệp xuất không tự kế thừa thời hạn audit.

## 7. Bố cục và trạng thái chung

- **Admin rộng:** lọc → tổng/mốc → bảng; VH-02 chia vùng trao đổi và điều tra, gom đối tượng ở vùng điều tra. Hẹp dùng ngăn lọc; bảng thành thẻ theo bề rộng vùng chứa (mặc định dưới 640 px theo DESIGN.md), giữ mã, trạng thái, giờ, thao tác; cột phụ xuống dòng mô tả. Chuỗi dọc, không làm cả trang cuộn ngang.
- **Web học viên/app:** form một cột, màn rộng có thể song song danh sách/chi tiết, thứ tự đọc là tiêu đề → trạng thái → nội dung. App dùng safe area, điều hướng native, cỡ chữ lớn cho trường/nút xuống dòng, bàn phím không che ô/nút; xoay và khung tablet/fold theo mẫu hiện có.
- **Truy cập:** điều khiển có nhãn, lỗi cạnh trường, focus rõ; chip/biểu đồ có chỉ dấu ngoài màu, bảng có tiêu đề và biểu đồ có bảng. Mở ngăn/hộp thoại đặt focus vào tiêu đề/trường thích hợp, đóng trả về nút mở hoặc đích có tên khi dòng biến mất. Vùng chạm web 44×44 px, native theo DESIGN.md; hỗ trợ chữ lớn, sáng/tối và giảm chuyển động. Thông báo quan trọng ở nơi thao tác.
- **Mỗi màn:** khung chờ lần đầu; rỗng có giải thích và lối xóa lọc/tạo yêu cầu khi có quyền; lỗi có Thử lại, giữ nháp thích hợp; có dữ liệu hiện mốc/phạm vi. Đổi lọc có thể giữ bảng cũ mờ, báo đang tải, không cho xuất hoặc xác nhận dựa trên dữ liệu cũ. Mất mạng, hết phiên và thu hồi quyền là trạng thái riêng.

## 8. Đối chiếu để duyệt

| Yêu cầu | Màn | Ca cần chứng minh |
| --- | --- | --- |
| FR/AC-24 | HT-01/02/03, VH-01/02/03/04 | Gửi đúng đối tượng trên web/app; mã tài khoản khác không dùng được; gửi lặp một hồ sơ; ghi chú riêng không lộ; cùng đối tượng không hoàn/cấp bù trùng; mở đúng nội dung AI gốc khi có quyền. |
| PBI-08/09/11–13 | HT-03, VH-04 | Đã thu chưa cấp không đề nghị thanh toán lại; phục hồi đồng thời chỉ một quyền; `UNKNOWN` chặn lần hoàn mới và ghi tay; cấp bù giữ snapshot/kết quả/lịch sử; gọi thẳng thiếu quyền bị chặn. |
| FR/AC-25 | BC-01/02/03 | Hai đơn cùng người chỉ đếm một người mua; đối chiếu thu/hoàn khớp giao dịch; màn và tệp cùng lọc/mốc/phạm vi; quyền tổng hợp không đọc/xuất dữ liệu cá nhân; AI lỗi vẫn xem được thống kê thi. |
| FR/AC-26 | NK-01/02/03 | Giao dịch → đơn → quyền → lượt → snapshot; phục hồi/hoàn có người/lý do; sửa nội dung có phiên bản; phân biệt tự động và con người; không lộ bí mật; thiếu quyền không đọc chi tiết. |
| Thiết kế và truy cập | HT, VH, BC, NK | Kiểm web hẹp 320 px, admin rộng/hẹp, điện thoại/tablet/fold theo DESIGN.md, chữ lớn, sáng/tối, bàn phím/trình đọc màn hình; thử rỗng, mất mạng, đồng thời, hết phiên, thu hồi quyền. |

**Quyết định áp dụng khi dựng màn:** [Spec R-1–R-9, D-1–D-8](../../specs/2026-12-03-van-hanh-pbi-24-26.md). Phản hồi kỹ thuật 24 giờ làm việc (08:00–17:30 thứ Hai–Sáu, giờ Việt Nam); hồ sơ hoàn theo mốc riêng của điều kiện giao dịch. Minh chứng: tối đa 3 PDF/JPEG/PNG mỗi lần, ≤10 MiB/tệp, chỉ mở sau kiểm tra; lưu thông thường 90 ngày sau đóng, giữ lại khi có tranh chấp. Tệp CSV có mốc và bộ lọc, tải trong 24 giờ sau kiểm quyền. Khiếu nại tiếp sau đóng tạo phiếu liên quan, không viết lại hồ sơ. Không gửi thông báo ngoài app ở đợt này. AI chỉ hiện khi miền nguồn có dữ liệu.
