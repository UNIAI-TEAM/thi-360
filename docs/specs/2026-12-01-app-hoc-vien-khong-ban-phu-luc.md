# Phụ lục P2-D-133 cho đặc tả `docs/specs/2026-11-26-app-hoc-vien-cong-thi.md` (bản 10)

- Trạng thái: hướng đã duyệt 2026-12-01 (Orchestrator đợt UNI-2820); các điểm cần người quyết đã quyết (§8). Theo dõi: UNI-2937.
- Nguồn: quyết định P2-D-133 ngày 2026-12-01. Lời người yêu cầu: "làm theo hướng app chỉ có danh sách đã mua. xem thêm/mua thêm thì link sang web"; về màn Danh mục: "Gỡ hẳn Danh mục". Người yêu cầu chấp nhận rủi ro duyệt kho đã nêu ở báo cáo N-1 của UNI-2936 (liên kết tới trang có nút mua bị cả hai kho cấm theo câu chữ).
- Phụ lục **thay** các mục ghi dưới đây của đặc tả bản 10. Mục nào không nhắc thì giữ nguyên.
- Mã yêu cầu mới tiếp số của đặc tả: R-185 đến R-188, AC-789 đến AC-808, quyết định D-36 đến D-38, giả định A-134 đến A-137.

## 1. Phạm vi (thay mục 3)

**Bỏ khỏi "Trong phạm vi":**

- "Mục Trang chủ: danh mục bài thi, chi tiết bài thi, chi tiết bộ đề."
- "Mua: báo giá, khuyến mãi, voucher, tạo đơn, thanh toán VNPAY, quay lại app sau thanh toán, đơn 0 đồng."
- Trong "Đơn hàng: danh sách, chi tiết, thanh toán tiếp, hủy": bỏ "thanh toán tiếp".

**Thêm vào "Trong phạm vi":**

- Lối "Xem thêm bài thi" ở mục Bài thi của tôi, mở trang danh mục của web học viên trong trình duyệt ngoài (R-185).
- Liên kết cũ tới danh mục, chi tiết bài bán, thanh toán không làm app treo hay trắng màn (R-186).

**Thêm vào "Ngoài phạm vi":**

- Mọi màn, nút, giá bán và câu mời mua trong app: danh mục, chi tiết bài thi, chi tiết bộ đề, màn Xác nhận mua, báo giá, mã giảm giá, tạo đơn, mở Trang thanh toán VNPAY, màn Kết quả thanh toán, thanh toán tiếp một đơn, "Tạo đơn mới".
- Trang web mở trong app (webview, Custom Tab, `SFSafariViewController`, `ASWebAuthenticationSession`) cho bất kỳ việc mua bán nào.

**"Không được đổi"** thêm: web học viên, web admin, backend, hợp đồng API mobile (`contracts/mobile/openapi-mobile.json`, `contracts/mobile/api/**`) và tệp xác minh liên kết của web (`apps/web-student/src/features/mobile/deep-links.ts`) giữ nguyên như ở `e4c9cbd2`. Các endpoint storefront, quote, tạo đơn, thanh toán tiếp, VNPAY return vẫn nằm trong hợp đồng; app chỉ không gọi.

## 2. Quyết định và giả định

| Mã | Nội dung | Thay |
|---|---|---|
| D-36 | App không bán gì: gỡ Danh mục và luồng mua; "Xem thêm bài thi" mở trang danh mục web bằng trình duyệt ngoài (P2-D-133, M.Trường, 2026-12-01) | D-3 ("Mua trong app bằng VNPAY như web") |
| D-37 | Giữ nút "Hủy đơn" cho đơn chờ thanh toán trong Đơn của tôi (R-47 giữ, AC-187 thay bằng AC-187'). Nguồn: người yêu cầu chọn "Giữ nút Hủy đơn", P2-D-134, 2026-12-01 | — |
| D-38 | Bỏ dòng "Giữ giá tới" ở cả chi tiết đơn; AC-179 bị thay ở điểm này. Nguồn: người yêu cầu chọn "Bỏ cả ở chi tiết", P2-D-138, 2026-12-01 | AC-179 (trường "giữ giá tới") |
| A-134 | Trang danh mục web là `{WEB_BASE_URL}/#exams`: `WEB_BASE_URL` là khóa có sẵn theo môi trường (Android `BuildConfig.WEB_BASE_URL`, `apps/android/app/build.gradle.kts:79,89`; iOS `THI360_WEB_BASE_URL` trong `apps/ios/Config/Dev.xcconfig`, `Demo.xcconfig`, đọc qua `AppEnvironment.webBaseURL`, `apps/ios/Thi360/Core/Config/AppEnvironment.swift:44,83`); `#exams` là neo của khối "Chọn bài thi" trên trang `/` (`apps/web-student/src/features/storefront/catalog-query.ts:9`), cùng đích web đang dùng cho nút "Khám phá bài thi" (`apps/web-student/src/features/my-exams/my-exams-view.tsx:134`). Không thêm khóa cấu hình mới, không chép cứng tên miền. | A-33 |
| A-135 | Trình duyệt ngoài là ứng dụng trình duyệt mặc định của hệ điều hành, mở ra khỏi app. Android: `Intent(Intent.ACTION_VIEW, uri)`; iOS: `UIApplication.shared.open(url)`. Không dùng Custom Tab, `SFSafariViewController`, `ASWebAuthenticationSession`, webview. | — |
| A-136 | "Mất mạng" ở R-185 là trạng thái mạng app đang theo dõi (bộ dò kết nối đã có của hai app) báo không có kết nối lúc bấm. App không thử tải trang để đoán. | — |
| A-137 | Lần thanh toán mang đường trả về `/checkout/result/app` chỉ được tạo khi đơn được tạo hay thanh toán tiếp từ app (R-40 bản 10). Sau D-36 app không tạo lần nào nữa; liên kết dạng này chỉ còn từ bản app cũ. Web vẫn có trang `/checkout/result/app` và tệp xác minh vẫn khai đường này (không đổi web). | A-18, A-19, A-22, A-79, A-80, A-102 |
| Bỏ | A-1 (Trang chủ là danh mục), A-11, A-13, A-14 (bìa mặc định của thẻ danh mục, AC-66), A-15, A-23 (sau đăng nhập về Trang chủ), A-25 (Liên kết trả về trên iOS khi chưa có Team ID), A-77 (`exam-access/query` của danh mục trả 403), A-101: không còn màn tương ứng. A-23 thay bằng R-1' (sau đăng nhập về Bài thi của tôi). | |

## 3. Yêu cầu bị thay hoặc bỏ

### 3.1 Bỏ hẳn

| Yêu cầu | Tiêu chí bỏ |
|---|---|
| Mục 6.1, R-9 đến R-31 (danh mục, chi tiết bài thi, chi tiết bộ đề, giá, nút theo quyền, ảnh bìa, hai cột) | AC-30 đến AC-104, AC-699 đến AC-704, AC-740 |
| R-32 đến R-43 (màn Xác nhận mua, báo giá, voucher, tạo đơn, Trang thanh toán, Liên kết trả về, màn Kết quả thanh toán, hỏi lại) | AC-105 đến AC-166, AC-705 đến AC-708 |
| R-44 (thanh toán lại đơn đang chờ) | AC-167 đến AC-170, AC-709 đến AC-713 |
| Dòng "Bảo mật: Trang thanh toán VNPAY mở trong bề mặt trình duyệt…" và dòng "Hiệu năng: cuộn danh mục…" của bảng yêu cầu phi chức năng | Dòng hiệu năng còn áp cho tờ đề |

### 3.2 Sửa

| Yêu cầu, tiêu chí | Bản 10 | Thay bằng |
|---|---|---|
| R-1 (tên và đoạn đầu) | "Bốn mục…: Trang chủ là danh mục bài thi…" | **R-1' Ba mục có nội dung thật và điều hướng.** Khung app có ba mục theo thứ tự: Bài thi của tôi (mục 6.3), Lịch sử (mục 6.3), Tài khoản (Hồ sơ mục 6.7, Đơn hàng mục 6.2). Không còn mục Trang chủ. Các màn con mở chồng lên mục đang đứng và quay lại đúng mục đó. |
| AC-1 | Mở app thì Trang chủ hiện danh mục | **AC-1'** Khi học viên đã đăng nhập (kể cả ngay sau đăng nhập, mở khóa, đổi mật khẩu bắt buộc, xác minh OTP) mở app, mục đang chọn là Bài thi của tôi; thanh điều hướng có đúng ba mục Bài thi của tôi, Lịch sử, Tài khoản; không mục nào còn dòng "Chưa có nội dung". |
| AC-2 | Ví dụ "chi tiết bài thi mở từ Trang chủ" | Ví dụ đổi thành "màn chuẩn bị mở từ Bài thi của tôi"; phần còn lại giữ. |
| AC-3 | "thanh điều hướng bốn mục" | "thanh điều hướng ba mục". |
| AC-6 | "(mã voucher, họ tên, bộ lọc, câu trả lời)" | "(họ tên, bộ lọc, câu trả lời)". |
| AC-17 | "(tạo đơn, thanh toán tiếp, hủy đơn, bắt đầu lượt thi, …)" | "(hủy đơn, bắt đầu lượt thi, …)" (bỏ "tạo đơn, thanh toán tiếp"). |
| AC-194 | "(hoặc mở màn làm bài, kết quả, thanh toán)" | "(hoặc mở màn làm bài, kết quả)". |
| R-51, AC-203 | "Chọn bài thi phù hợp trong danh mục…" và nút "Khám phá bài thi" chuyển sang Trang chủ | **AC-203'** Khi `items` rỗng thì màn hiện "Bạn chưa có bài thi nào" (`home.emptyTitle`), câu `home.emptyDescription` của app (§4) và nút "Xem thêm bài thi" theo R-185. |
| R-52 (đoạn đầu) | Tiêu đề phần kèm nút "Khám phá bài thi" | Tiêu đề phần "Bài đã mua" kèm số thẻ, **không** có nút. Sau nhóm cuối cùng của danh sách có nút "Xem thêm bài thi" theo R-185. |
| R-53 (đoạn đầu), AC-210, AC-714 | Nút "Xem bộ đề" mở chi tiết bộ đề | Nhóm bộ đề không có nút "Xem bộ đề". AC-210 và AC-714 bỏ. **AC-789** Khi nhóm bộ đề X hiện, đầu nhóm có tên bộ, nhãn số bài và mã bộ, không có nút nào. |
| R-56 (bảng nút) | Có hai dòng "Mua lại", "Mua thêm lượt" | Bảng chỉ còn Tiếp tục, Bắt đầu, Xem kết quả, Lịch sử. Giá trị `REBUY`, `BUY_MORE` trong `actions` bị bỏ qua. Ghi chú của R-57 nằm trên hàng Xem kết quả/Lịch sử. |
| AC-220 | "…Lịch sử, Mua thêm lượt" | **AC-220'** Khi thẻ mua `IN_PROGRESS` có `actions = [CONTINUE, VIEW_RESULT, HISTORY, BUY_MORE]`, có `activeAttemptId`, `resultAttemptId` thì thẻ hiện lần lượt Tiếp tục, hàng Xem kết quả + Lịch sử; không có Bắt đầu, không có nút mua. |
| AC-221 | "…bấm Mua lại hoặc Mua thêm lượt mở màn thanh toán" | Bỏ vế cuối. |
| AC-223, AC-224 | Điều kiện ẩn nút mua | **AC-790** *(Từ chối)* Khi thẻ bất kỳ (mua hay theo lớp, đang bán hay ngừng bán) có `actions` chứa `REBUY` hoặc `BUY_MORE` thì thẻ không có nút, nhãn hay câu nào mời mua. |
| R-57 (bảng ghi chú) | Ba dòng "ngừng bán" (`home.notes.discontinued*`) | Thay bằng hai dòng cho thẻ không theo lớp, `EXHAUSTED`: có Xem kết quả hoặc Lịch sử → `home.notes.exhaustedWithHistory`; không có → `home.notes.exhausted` (§4). Thẻ ngừng bán còn lượt không có ghi chú. Ba dòng còn lại (lượt cuối, theo lớp, đơn mua thêm đang kiểm tra) giữ. |
| AC-228 | Thẻ `UNAVAILABLE`, `CAN_START` hiện "Bài thi đã ngừng bán…" | **AC-228'** Khi thẻ mua `saleState = UNAVAILABLE`, `state = CAN_START`, `actions = [START]` thì thẻ hiện nút Bắt đầu và không có ghi chú. **AC-791** Khi thẻ mua `state = EXHAUSTED`, `actions = [VIEW_RESULT, HISTORY]` thì thẻ hiện "Đã hết lượt của bài thi này. Kết quả và lịch sử vẫn xem được." dù `saleState` là `ON_SALE` hay `DISCONTINUED`. |
| AC-293 | Ba câu mô tả theo nguồn và `servingStatus` | **AC-293'** *(Từ chối)* Khi `attemptsLeft = 0`, mở màn thì hiện "Bạn đã dùng hết lượt của bài này." (`prepare.exhaustedTitle`); nguồn `CLASS` thì kèm `prepare.exhaustedDescriptionClass`, nguồn khác không kèm câu mô tả; nút Bắt đầu bị khóa. |
| AC-294 | Nút "Mua thêm lượt" mở màn thanh toán | **AC-294'** *(Từ chối)* Khi `attemptsLeft = 0` thì màn chuẩn bị không có nút hay câu nào mời mua, ở mọi nguồn quyền và mọi `servingStatus`. |
| R-45, AC-173 | Đơn `PENDING_PAYMENT` hiện "Giữ giá tới {HH:mm}" và hai nút "Tiếp tục thanh toán", "Hủy đơn" | **AC-173'** Đơn `PENDING_PAYMENT` hiện nhãn "Chờ thanh toán" và nút "Hủy đơn" (R-47); không có dòng "Giữ giá tới", không có "Tiếp tục thanh toán". Phần còn lại của AC-173 giữ. |
| AC-174 | Trạng thái trống có nút "Khám phá bài thi" mở Trang chủ | **AC-174'** Khi học viên chưa có đơn nào, app hiện "Bạn chưa có đơn nào" (`orders.emptyTitle`) và câu `orders.emptyDescription` của app (§4); không có nút. |
| R-46, AC-182 | Đơn `PENDING_PAYMENT` có "Tiếp tục thanh toán" và "Hủy đơn" | **AC-182'** Đơn `PENDING_PAYMENT` chỉ có "Hủy đơn"; phần còn lại giữ. |
| AC-179 | Khối "Thông tin đơn hàng" có trường "giữ giá tới" | **AC-179'** *(P2-D-138)* Khi mở một đơn ở bất kỳ trạng thái nào, kể cả đơn chờ có `expiresAt`, khối "Thông tin đơn hàng" không có dòng "Giữ giá tới" / "Price held until". Các trường còn lại của AC-179 giữ. |
| AC-184 | "sau khi hủy hoặc thanh toán tiếp từ khung phải" | "sau khi hủy từ khung phải". |
| AC-187 | Khóa lỗi đổi "theo cùng bảng của AC-169" (AC-169 bị bỏ cùng R-44) | **AC-187'** *(Từ chối)* Khi lệnh hủy trả lỗi, hộp vẫn mở, hiện câu `orders.errors.<khóa>` trong hộp với khóa theo bảng: 404 hoặc `ORDER_NOT_FOUND` → `ORDER_NOT_FOUND`; 409 `ORDER_NOT_PENDING` → `ORDER_NOT_PENDING`; 429 hoặc `RATE_LIMITED` → `RATE_LIMITED`; mọi mã khác, mất mạng, 5xx → `generic`; app đọc lại đơn. Bấm xác nhận lại dùng cùng khóa chống lặp khi lỗi là mất mạng, 408, 429 hoặc 5xx, các lỗi 4xx khác dùng khóa mới. (Lệnh hủy của backend chỉ trả 404 `ORDER_NOT_FOUND` và 409 `ORDER_NOT_PENDING`: `OrderController.java:121-122`, `OrderService.java:627-633`.) |
| AC-188 | "hai nút của hộp và nút \"Tiếp tục thanh toán\" bị khóa" | "hai nút của hộp bị khóa". |
| AC-190 | "…không có nút thanh toán hay hủy; màn Kết quả thanh toán của các đơn này hiện như AC-161." | "…không có nút thanh toán hay hủy." (bỏ vế màn Kết quả thanh toán). |
| AC-191 | "bấm \"Tiếp tục thanh toán\" trên dữ liệu cũ trả `ORDER_EXPIRED`" | "bấm \"Hủy đơn\" trên dữ liệu cũ trả lỗi theo AC-187". |
| Khung app: đầu trang thương hiệu | Chỉ ở mục Trang chủ trên điện thoại (Android `showCompactBrandHeader` của danh mục; iOS `AdaptiveShellView.swift:75`) | Đầu trang thương hiệu chuyển sang mục Bài thi của tôi, cùng điều kiện bề rộng. |
| Mục 6.7 Hồ sơ: chú thích xác minh email | `account.verifyEmail.footnote` "Chưa xác minh bạn vẫn mua bài và làm bài được, …" | Câu của app (§4), bỏ "mua bài và"; theo kiểu A-103. |

## 4. Câu chữ mới và câu chữ đổi (vi, en)

Khóa theo đường dẫn của web; khóa mới chỉ có ở app (giống A-103). Kiểu chữ, màu, khoảng cách theo `DESIGN.md` và bản vẽ `A-MyExams`, `I-MyExams` đã có; nút "Xem thêm bài thi" dùng kiểu nút viền (outlined) của nút "Khám phá bài thi" cũ, cạnh nhãn có biểu tượng "mở ra ngoài" của bộ biểu tượng đang dùng.

| Khóa | Tiếng Việt | English | Ghi chú |
|---|---|---|---|
| `home.moreExams.action` (mới) | Xem thêm bài thi | See more exams | Nhãn nút |
| `home.moreExams.accessibilityLabel` (mới) | Xem thêm bài thi trên web Thi360, mở trong trình duyệt | See more exams on the Thi360 website, opens in your browser | Nhãn TalkBack, VoiceOver |
| `home.moreExams.offline` (mới) | Không có kết nối mạng. Kiểm tra kết nối rồi thử lại. | No internet connection. Check your connection and try again. | Thông báo ngắn khi bấm lúc mất mạng |
| `home.moreExams.openFailed` (mới) | Không mở được trình duyệt. Vui lòng thử lại. | Couldn't open your browser. Please try again. | Khi hệ điều hành không có ứng dụng mở được liên kết |
| `home.emptyDescription` (đổi ở app) | Bài thi bạn đã mua và bài được giao theo lớp sẽ hiện ở đây. | Exams you have purchased and exams assigned by your class will appear here. | Thay "Chọn bài thi phù hợp trong danh mục…" |
| `home.notes.exhausted` (mới) | Đã hết lượt của bài thi này. | All attempts for this exam have been used. | Thay `home.notes.discontinuedExhausted` |
| `home.notes.exhaustedWithHistory` (mới) | Đã hết lượt của bài thi này. Kết quả và lịch sử vẫn xem được. | All attempts for this exam have been used. Results and history are still available. | Thay `home.notes.discontinuedExhaustedWithHistory` |
| `orders.emptyDescription` (đổi ở app) | Các đơn hàng của tài khoản sẽ hiện ở đây. | Your account's orders will appear here. | Thay "Khi bạn mua bài thi, …" |
| `orders.errors.generic` (đổi ở app) | Không thực hiện được thao tác. Vui lòng thử lại. | Unable to complete the action. Please try again. | Bỏ "hoặc tạo đơn mới" / "or create a new order"; chỉ còn hộp Hủy đơn dùng (AC-187') |
| `account.verifyEmail.footnote` (đổi ở app) | Chưa xác minh bạn vẫn làm bài được, nhưng chưa dùng email này để đặt lại mật khẩu. Bạn có thể xác minh lại ở <profile>Hồ sơ</profile>. Gửi lại mã tối đa 5 lần mỗi ngày. | Until verified you can still take exams, but this email cannot be used to reset your password. You can verify it again in your <profile>Profile</profile>. You can resend the code up to 5 times a day. | Bỏ "mua bài và" / "buy and" |

Khóa bỏ khỏi app (cả vi và en): `home.exploreExams`, `home.actions.rebuy`, `home.actions.buyMore`, `home.notes.discontinuedCanStart`, `home.notes.discontinuedExhausted`, `home.notes.discontinuedExhaustedWithHistory`, `bundle.home.viewBundle`, `prepare.exhaustedDescription`, `prepare.exhaustedDescriptionDiscontinued`, `prepare.buyMoreAttempts`, `orders.exploreExams`, `orders.pendingHoldUntil`, `orders.detail.fields.expiresAt`, `orders.actions.continuePayment`, `orders.actions.createNew`, `orders.actions.toCatalog`, `orders.errors.ORDER_EXPIRED`, `orders.errors.PAYMENT_ATTEMPTS_EXCEEDED` (cả hai bảo "tạo đơn mới", lệnh hủy không trả), `orders.errors.PRODUCT_DISCONTINUED`, `orders.errors.PRODUCT_NOT_FOUND`, `nav.home`, toàn bộ `storefront.*` chỉ danh mục dùng (kể cả `storefront.units.minutes`, `storefront.units.attempts`, `storefront.units.attemptsPerExam` của iOS `Common.xcstrings`; danh sách so chữ với web trong `CommonStringsMatchWebTests` sửa theo), `checkout.*`, `bundle.checkout.*`, `bundle.detail.*`, `exam.*` của màn chi tiết. 

Giữ nguyên (mô tả quyền đã có hay trạng thái đơn, không mời mua): "Bài đã mua" (`home.sectionTitle`), "Đã mua" (`home.card.purchased`), "Bài mua lẻ", "Mua ngày …, đơn …" (`prepare.grantSource.purchase*`), bốn câu thẻ đang kiểm tra (`home.checking.*`), `home.notes.pendingTopUp`, số tiền và giao dịch trong Đơn của tôi (Q2), `orders.errors.ORDER_NOT_FOUND` ("…tài khoản dùng để mua", mô tả đơn đã có).

## 5. Yêu cầu mới

### R-185 "Xem thêm bài thi" mở trang danh mục web

Mục Bài thi của tôi có nút "Xem thêm bài thi" (`home.moreExams.action`) ở hai chỗ: trong khối trạng thái trống (AC-203') và sau nhóm cuối cùng của danh sách khi có ít nhất một thẻ (R-52). Bấm nút thì app mở `{WEB_BASE_URL}/#exams` (A-134) trong trình duyệt ngoài (A-135). App không gửi token, mã phiên hay tham số nào khác trong URL. Nút không xuất hiện ở trạng thái đang tải lần đầu và trạng thái lỗi khi chưa có dữ liệu.

- Nguồn: D-36; A-134 đến A-136.
- Áp dụng cho: học viên đã đăng nhập; hai app.
- Tiêu chí chấp nhận:
  - **AC-792** Khi `items` rỗng, bấm "Xem thêm bài thi" ở khối trạng thái trống thì app giao cho hệ điều hành đúng một yêu cầu mở URL `{WEB_BASE_URL}/#exams` (bản Demo: `https://thi360.zone17.click/#exams`) bằng trình duyệt ngoài (Android `Intent.ACTION_VIEW`, không gói Custom Tab; iOS `UIApplication.open`), app vẫn đứng ở mục Bài thi của tôi.
  - **AC-793** Khi danh sách có thẻ, cuộn tới cuối thì có nút "Xem thêm bài thi" ngay sau nhóm cuối cùng; bấm thì như AC-792.
  - **AC-794** *(Từ chối)* Khi bộ dò kết nối báo không có mạng, bấm nút thì app không gửi yêu cầu mở URL và hiện thông báo ngắn `home.moreExams.offline`.
  - **AC-795** *(Từ chối)* Khi hệ điều hành báo không mở được URL (Android `ActivityNotFoundException`, iOS `open` trả `false`), app hiện thông báo ngắn `home.moreExams.openFailed`, không treo, không đổi màn.
  - **AC-796** *(Giới hạn)* Khi bấm nhanh hai lần, app chỉ gửi một yêu cầu mở URL (cùng bộ chặn bấm đôi của AC-225).
  - **AC-797** Khi đọc bằng TalkBack hoặc VoiceOver, nút có nhãn `home.moreExams.accessibilityLabel` và vai trò nút; vùng bấm tối thiểu 48dp hoặc 44pt.
  - **AC-798** Khi ngôn ngữ app là English, nút hiện "See more exams"; ở sáng và tối, nút dùng màu viền, chữ theo token của `DESIGN.md` và đạt tương phản như các nút viền khác.
  - **AC-799** *(Giới hạn)* Khi đang có dải "Dữ liệu chưa được cập nhật" (AC-199), nút cuối danh sách vẫn hiện và hoạt động như AC-793.

### R-186 Liên kết cũ tới danh mục, chi tiết bài bán và thanh toán

- Nguồn: D-36; A-137.
- Áp dụng cho: hai app; liên kết từ ngoài app, trạng thái điều hướng đã lưu.
- Tiêu chí chấp nhận:
  - **AC-800** Android: tệp khai báo app chỉ còn nhận `https://{webHost}/reset-password`; mở `https://{webHost}/checkout/result/app?vnp_TxnRef=…` thì hệ điều hành mở trang web (trang web hiện kết quả như hôm nay), app không nhận intent.
  - **AC-801** iOS: tệp xác minh của web vẫn khai `/checkout/result/app` (không đổi web), nên app vẫn nhận liên kết này. App thay parser `payment.return` bằng một parser chỉ khớp đường dẫn đó và chuyển sang mục Bài thi của tôi: không gọi API thanh toán hay VNPAY nào, không đọc hay ghi log `vnp_*`; liên kết đi qua màn khóa như mọi liên kết cần phiên. Khi chưa đăng nhập, app ở màn Đăng nhập; đăng nhập xong vào Bài thi của tôi.
  - **AC-802** *(Từ chối)* Khi app nhận một liên kết hay đường dẫn trong app tới danh mục, sản phẩm (`/exams/{code}`, `catalog`, `product/{code}`), màn mua (`/checkout/{code}`, `checkout/{code}`) hoặc kết quả thanh toán (`payment-result`), app không treo, không trắng màn và hiện Bài thi của tôi; với đường dẫn từ web mà app không khai báo thì hệ điều hành mở web.
  - **AC-803** *(Giới hạn)* Khi trạng thái điều hướng đã lưu của app (Android: back stack khôi phục sau khi hệ điều hành dừng app; iOS: `RouteStateStore`) trỏ tới mục Trang chủ hay một màn đã gỡ, app mở ở Bài thi của tôi, không treo.

### R-187 Không còn bề mặt mua

- Nguồn: D-36; AC-1 đến AC-5 của UNI-2937.
- Áp dụng cho: hai app, mọi màn, vi và en, sáng và tối.
- Tiêu chí chấp nhận:
  - **AC-804** Khi rà mọi màn của app (mọi màn còn lại sau thay đổi ở hai app), không màn nào có giá bán, nút hay câu mời mua, mua lại, mua thêm, thanh toán, mã giảm giá, khuyến mãi. Số tiền đã trả và trạng thái thanh toán trong Đơn của tôi là lịch sử đơn, không thuộc phạm vi tiêu chí này (Q2).
  - **AC-805** Khi quét mã nguồn chính của app, không còn: Android `androidx.browser`, `CustomTabsIntent`; iOS `ASWebAuthenticationSession`, `SFSafariViewController`, `WKWebView` trong luồng đơn hàng; lời gọi tới quote, tạo đơn, thanh toán tiếp, `vnpay/return`, storefront.
  - **AC-806** Khi đếm test sau thay đổi, số ca từng nhóm (danh mục, mua, VNPAY, đơn, điều hướng, ảnh chụp) trước và sau có trong báo cáo PR kèm lý do từng nhóm giảm.
  - **AC-807** Khi build Dev và Demo hai nền tảng và chạy toàn bộ test (JVM, Roborazzi, instrumented Android; `Thi360Tests`, `Thi360UITests` iOS), mọi bước xanh.

### R-188 Bài không còn quyền

- Nguồn: D-36.
- Tiêu chí chấp nhận:
  - **AC-808** *(Từ chối)* Khi học viên tới màn chuẩn bị của một quyền không thuộc tài khoản (404) hoặc đã hết lượt bằng đường khác (ví dụ nút cũ trong Lịch sử), màn hiện câu trung tính hiện có (`prepare.notFound.*`, AC-293') và nút quay lại; không có câu hay nút mời mua.

## 6. Ánh xạ tiêu chí sang ca kiểm

| Tiêu chí UNI-2937 | Tiêu chí đặc tả | Ca kiểm Android (dự kiến) | Ca kiểm iOS (dự kiến) |
|---|---|---|---|
| AC-1 không còn màn, nút, giá, câu mua bán | AC-1', AC-789, AC-790, AC-791, AC-228', AC-293', AC-294', AC-173', AC-174', AC-179', AC-182', AC-804 | `ShellNavigationTest` ba mục và mở đầu; `ExamCardTest` không nút mua với `REBUY`/`BUY_MORE`; `MyExamsScreenTest` nhóm bộ đề không có nút; `PrepareScreenTest` hết lượt không nút mua; `OrdersListScreenTest`, `OrderDetailScreenTest` đơn chờ không có "Tiếp tục thanh toán"; `OrderDetailScreenTest` không có dòng "Giữ giá tới" ở mọi trạng thái; Roborazzi Bài thi của tôi, chuẩn bị, Đơn hàng, khung ở vi/en sáng/tối | Ca tương ứng trong `Thi360Tests` và ảnh chụp tham chiếu, danh sách ca iOS trong mô tả PR của UNI-2937 |
| AC-2 bài mua trên web hiện sau làm mới và làm được | AC-192 đến AC-202 (giữ), AC-216 | Ca hiện có của Bài thi của tôi chạy lại; giả lập: tải danh sách mẫu `my-exams-*.json`, bấm Bắt đầu tới màn chuẩn bị | Tương tự |
| AC-3 mở đúng trang web, mất mạng báo lỗi | AC-792 đến AC-799 | `MoreExamsLinkTest`: intent `ACTION_VIEW`, URL đúng theo flavor, không có extra `android.support.customtabs.extra.SESSION`; offline không phát intent và hiện thông báo; không có trình duyệt thì hiện thông báo; bấm đôi chỉ một intent | `MoreExamsLinkTests`: bộ mở URL giả ghi đúng URL, `open` trả `false` thì hiện thông báo, offline |
| AC-4 liên kết cũ không treo | AC-800 đến AC-803 | `ManifestAppLinksTest` chỉ còn `/reset-password`; `RouteTableTest` đường dẫn cũ về Bài thi của tôi; `InboundLinkRouterTest` URI `/checkout/result/app` không có parser nào nhận | `DeepLinkTests` URL `/checkout/result/app` mở Bài thi của tôi, không gọi API; khôi phục tab cũ |
| AC-5 không còn mã, chuỗi, test của luồng mua; test xanh | AC-805 đến AC-807 | Quét nguồn (`PaymentSurfaceSourceTest` đổi thành quét không bề mặt mua); lint `UnusedResources`; toàn bộ `testDevDebugUnitTest`, `verifyRoborazziDevDebug`, `connectedDevDebugAndroidTest` trên CI Devin | `check-store-declarations.mjs`; toàn bộ test trên `devin-mac-ci` |
| AC-6 web, backend không đổi | "Không được đổi" của §1 | `git diff --stat origin/integration/app-hoc-vien-cong-thi...HEAD -- apps/web-student apps/web-admin backend contracts packages` rỗng | Như Android |

## 7. Rà phụ thuộc giữa tiêu chí bỏ và tiêu chí giữ

Quét mọi dòng của đặc tả bản 10 có nhắc `AC-n` với n thuộc nhóm bỏ (AC-30 đến AC-170, AC-699 đến AC-713, AC-740, AC-210, AC-714, AC-223, AC-224), bỏ qua dòng nằm trong chính nhóm bỏ.

| Chỗ nhắc | Tiêu chí bỏ được nhắc | Xử lý |
|---|---|---|
| AC-187 (giữ) | AC-169 (bảng đổi mã lỗi) | Viết lại thành AC-187' có bảng riêng (§3.2) |
| AC-190 (giữ) | AC-161 | Đã bỏ vế đó (§3.2) |
| AC-191 (giữ) | AC-169 qua `ORDER_EXPIRED` của thanh toán tiếp | Đã sửa sang "Hủy đơn" theo AC-187' (§3.2) |
| A-14, A-25, A-77, A-101, A-102 | AC-66, AC-706, AC-708, AC-72, AC-47, AC-150, AC-707 | Bỏ hoặc thay (§2) |
| A-81, D-9, nhật ký duyệt, mô tả thay đổi ở mục yêu cầu thay đổi (đường trả về theo kênh) | AC-151, AC-740, AC-706 đến AC-710 | Ghi chép lịch sử, không phải tiêu chí; để nguyên, phụ lục thay A-18, A-19, A-22, A-79, A-80, A-102 bằng A-137 |
| AC-390, AC-414, AC-642, AC-646, AC-647, AC-736, A-70, dòng "Nguồn" của R về quyền làm bài, khóa app, bảng rủi ro bảo mật | AC-33, 34, 50, 58 đến 61, 67, 69, 70, 73, 74, 85 | Là tiêu chí của **đặc tả khung** `2026-11-25-app-hoc-vien-khung-xac-thuc.md` (ghi rõ "của đặc tả khung" hay "của đợt trước"), trùng số nhưng không phải tiêu chí bị bỏ; không đổi |

Kết quả: chỉ AC-187 cần viết lại; không tiêu chí giữ nào khác dựa vào tiêu chí bị bỏ.

## 8. Điểm đã quyết

- **Q1 "Hủy đơn" trong Đơn của tôi: giữ (B).** Người yêu cầu chọn "Giữ nút Hủy đơn" ngày 2026-12-01 (P2-D-134, D-37). R-47, R-183 và AC-774 không đổi; AC-187 thay bằng AC-187'.
- **Q2 câu "đã mua", số tiền và giao dịch trong lịch sử đơn: giữ (A).** Orchestrator duyệt pha A ngày 2026-12-01: là biên nhận, không phải lời mời mua; người yêu cầu tự dùng chữ "danh sách đã mua".
- **Q3 vị trí "Xem thêm bài thi": trạng thái trống và cuối danh sách, không có nút ở đầu danh sách.** Orchestrator duyệt pha A ngày 2026-12-01.
- **"Giữ giá tới" ở chi tiết đơn: bỏ.** Bản đầu của phụ lục bỏ sót AC-179, nên danh sách và chi tiết lệch nhau. Người yêu cầu chọn bỏ cả ở chi tiết (P2-D-138, D-38, AC-179').

Các điểm người viết tự quyết theo mã và chỉ đạo: mục mở đầu là Bài thi của tôi; bỏ "Xem bộ đề" (không có màn xem bộ đề không bán); ở danh sách, đơn chờ chỉ hiện trạng thái và nút Hủy đơn, bỏ dòng "Giữ giá tới" (chi tiết đơn là quyết định P2-D-138 ở trên); màn chuẩn bị hết lượt không có lối ra web; đổi tên thư mục `feature/payment` (Android), `Features/Payment` (iOS) thành `orders` / `Orders`; giữ tên `CatalogOptionsCache` vì khớp endpoint `/api/v1/catalog/options`.

Việc ngoài mã cho người phát hành: khai lại nhãn App Privacy và Data safety (bỏ mã giảm giá, cổng thanh toán; lịch sử đơn vẫn đọc), bổ sung vào danh sách việc ngoài mã của UNI-2936 (mục N-3); bỏ `/checkout/result/app` khỏi tệp xác minh của web là việc của một lane web sau này (AC-6 cấm ở đây).
