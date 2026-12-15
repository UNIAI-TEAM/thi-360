# Spec: Giữ API tương thích với app đã phát hành và yêu cầu cập nhật app

> Trạng thái: đã duyệt (G1, 15/12/2026) · Phiên bản: 0.4 · Người viết: agent (Claude Opus 5.5, zone17-builder) · Reviewer: omp `gptrelay/gpt-6.3-astra` medium
> Theo dõi: UNI-3361 · Nhánh `docs/UNI-3361-api-compat-spec` · Gốc `origin/integration/tong-hop @ 5d52f3318`

## 1. Tóm tắt

App đã cài trên máy học viên không tự đổi khi máy chủ đổi. Sau đợt này:

- API tiếp tục dùng `/api/v1` và chỉ thêm, không sửa hoặc xoá. CI chặn thay đổi làm hỏng bản app còn được hỗ trợ.
- App gửi số phiên bản theo mỗi request, nên biết được còn bao nhiêu học viên dùng bản cũ.
- Người vận hành đặt được phiên bản tối thiểu và phiên bản khuyên dùng cho từng nền tảng. App quá cũ hiện màn yêu cầu cập nhật; app hơi cũ chỉ nhắc.
- App gặp loại dữ liệu chưa biết thì chỉ phần đó báo cần cập nhật. Các phần còn lại vẫn dùng được.
- Có quy trình mở `/v2` cho từng API và gỡ bản cũ.

## 2. Nguồn và thử nghiệm

| Nguồn hoặc thử nghiệm | Phiên bản / cách chạy | Kết quả |
| --- | --- | --- |
| Yêu cầu người dùng | 15/12/2026, trong phiên chính | Đồng ý 5 điểm đề xuất; làm cùng đợt tổng hợp (D-1, D-2) |
| Hợp đồng app | `contracts/mobile/openapi-mobile.json` @ `5d52f3318` | 72 đường dẫn, 82 thao tác. Schema phản hồi có **81 chỗ khai `enum`** và 4 kiểu phân nhánh: `AiBlockStateDto`, `StudentNotificationView`, `AnswerValue`, `AttemptQuestionBody` |
| Thử sinh client Android | `openapi-generator-cli 7.27.0` (đúng bản đang ghim), sinh hai lần: cấu hình hiện tại và thêm `enumUnknownDefaultCase=true` | Cấu hình hiện tại sinh enum đóng: giá trị lạ làm hỏng việc đọc cả phản hồi. Thêm tuỳ chọn thì sinh `UNKNOWN_DEFAULT_OPEN_API` cho 56 tệp và đọc được giá trị lạ. Mới kiểm mã sinh ra, chưa biên dịch cùng app |
| Công cụ so hợp đồng của đợt tổng hợp | `.thi360-dev/tong-hop/tools/compat-mobile.mjs`, `legacy-decode.sh` | Đã so được với app 1.0.1 và coi "thêm giá trị enum" là phá vỡ. Đang nằm ngoài repo, chưa vào CI |

## 3. Phạm vi

- **Trong phạm vi:** R-1 đến R-6, cho backend, app Android, app iOS, CI và tài liệu.
- **Ngoài phạm vi:**
  - Mở `/v2` cho bất kỳ API nào trong đợt này.
  - Lưu học viên nào dùng bản nào; chỉ giữ số đếm (R-2).
  - Màn quản trị để đặt phiên bản tối thiểu hoặc xem thống kê phiên bản (D-5).
  - Hai web: web luôn chạy cùng bản với máy chủ.
  - Phát hành app lên cửa hàng.
- **Không được đổi:**
  - Request và phản hồi mà app 1.0.1 đang dùng (Android 26121410, iOS 202612141332).
  - Ý nghĩa của header `Thi360-Platform` (`VerifiedChannelProvider.java:16`).
  - Lượt thi đang làm: không cơ chế nào ở đây được ngắt, khoá hoặc làm mất bài.
  - Demo: không deploy hay đổi cấu hình khi người dùng chưa đồng ý.

## 4. Hiện trạng

- **Đường dẫn:** mọi API nằm dưới `/api/v1`. Không có cơ chế yêu cầu cập nhật.
- **Nhận biết app:** cả hai app gửi `Thi360-Platform` (`Thi360ApiFactory.kt:123-137`, `NetworkMiddlewares.swift:5-21`) nhưng không gửi phiên bản. Chỉ đăng ký nhận thông báo đẩy có `appVersion`, và chỉ khi học viên bật thông báo.
- **Số bản build:** Android `versionCode` và iOS `CFBundleVersion` tăng dần theo thời gian. Trong repo cả hai đều là `1`; số thật chỉ đặt lúc phát hành. Số của iOS vượt 32 bit.
- **Dữ liệu lạ:**
  - Trường lạ: hai app bỏ qua.
  - Giá trị enum lạ: Android hỏng cả phản hồi. iOS dùng mã sinh enum đóng nên dự kiến cũng vậy (A-5).
  - Loại thông báo lạ: Android ném lỗi (`NotificationItem.kt:99-100`), nên **cả danh sách thông báo không mở được**.
  - Vì vậy hôm nay chỉ thêm một trạng thái đơn hàng mới cũng đủ làm app cũ hỏng màn Đơn hàng.
- **CI:** `backend.yml:59-60` chỉ kiểm tệp hợp đồng khớp với code, không so với app đã phát hành.

## 5. Thuật ngữ

| Thuật ngữ | Nghĩa trong spec này |
| --- | --- |
| Số build | Số nguyên 64 bit tăng dần: `versionCode` (Android), `CFBundleVersion` (iOS). Mọi phép so sánh dùng số này, riêng từng nền tảng |
| Bản tối thiểu | Build nhỏ hơn số này bị yêu cầu cập nhật |
| Bản khuyên dùng | Build nhỏ hơn số này nhưng từ bản tối thiểu trở lên chỉ được nhắc |
| Bản mốc | Bản app đã phát hành và còn được hỗ trợ; hợp đồng của nó được lưu trong repo |
| Dữ liệu lạ | Giá trị enum, loại thông báo, kiểu phân nhánh hoặc sự kiện mà bản app không biết |

## 6. Yêu cầu

### R-1 Chỉ thêm, không phá vỡ; CI tự chặn

Repo lưu hợp đồng của từng bản mốc. Mỗi PR đụng hợp đồng mobile được so với mọi bản mốc. Hai mốc đầu tiên là Android 26121410 và iOS 202612141332, cùng một hợp đồng `07e16daf4`.

| Thay đổi trên thao tác đang có | Phía request | Phía phản hồi |
| --- | --- | --- |
| Thêm trường hoặc tham số tuỳ chọn | Được | Được |
| Thêm tham số bắt buộc, hoặc tham số tuỳ chọn thành bắt buộc | Đỏ | Không áp dụng |
| Thêm trường mới bắt buộc | Đỏ | Đỏ nếu không cho phép `null`; được nếu cho phép |
| Trường cũ đang tuỳ chọn thành bắt buộc có mặt | Đỏ | Được |
| Trường cũ đang bắt buộc có mặt thành có thể thiếu | Được | Đỏ |
| Trường cũ đang nhận `null` thành không nhận | Đỏ | Được |
| Trường cũ đang không `null` thành có thể `null` | Được | Đỏ |
| Xoá, đổi tên, đổi kiểu hoặc định dạng trường | Đỏ | Đỏ |
| Bớt giá trị enum hoặc loại phân nhánh | Đỏ | Được |
| Thêm giá trị enum hoặc loại phân nhánh | Được | Đỏ với mốc không chịu được dữ liệu lạ (1.0.1); được với mốc có R-4 |
| Xoá thao tác; đổi mã trạng thái HTTP của trường hợp đang có | Đỏ | Đỏ |

Schema dùng cho cả request và phản hồi phải đạt cả hai cột. Thêm thao tác hoàn toàn mới thì luôn được.

- Nguồn: D-1 mục 1; `uni-3326-fix/compat.md`.
- Tiêu chí:
  - **AC-1** Mỗi ô "Đỏ" trong bảng có một ca kiểm làm CI đỏ, nêu rõ thao tác, trường và bản mốc bị ảnh hưởng.
  - **AC-2** Mỗi ô "Được" có một ca kiểm làm bước so sánh xanh.
  - **AC-3** PR có thay đổi hợp đồng mobile phải kèm bảng thay đổi trong mô tả PR, nêu mã lỗi hoặc ý nghĩa nào đổi. CI không tự phát hiện được hai loại này, nên chúng phải có test hành vi chạy bằng request của app cũ.
  - **AC-4** Ngoại lệ nằm trong danh sách đã duyệt, khoá theo đúng nội dung trước và sau, kèm lý do và tên test chứng minh app cũ vẫn chạy. Nội dung khác đi thì lại đỏ. Thay đổi thật sự làm hỏng một bản mốc thì không được ngoại lệ.
  - **AC-5** Mỗi bản mốc được bỏ riêng, sau khi người dùng đồng ý. Tăng bản tối thiểu không tự bỏ mốc nào. Bỏ mốc chỉ cần xoá tệp hợp đồng của nó, không sửa công cụ.
  - **AC-6** Công cụ `legacy-decode` nằm trong repo, chạy được cho hai nền tảng theo tài liệu. Đây là bước bắt buộc trước khi phát hành, không chạy ở mỗi PR.

### R-2 App gửi số phiên bản

- Nguồn: D-1 mục 2.
- Tiêu chí:
  - **AC-7** Mọi request app gửi tới `/api/v1` của Thi 360, cả trước và sau đăng nhập, gồm cả kênh thời gian thực và tải tệp, có `Thi360-App-Build` (số nguyên) và `Thi360-App-Version` (ví dụ `1.0.2`) bên cạnh `Thi360-Platform`. Request tới miền khác không có ba header này.
  - **AC-8** Thiếu header, giá trị sai định dạng hoặc gửi lặp: máy chủ xử lý request như hôm nay, coi là "không rõ phiên bản". Không request nào bị từ chối vì header này.
  - **AC-9** Khi đăng nhập, xác minh đăng ký và làm mới phiên trên app **thành công**, máy chủ đếm học viên đó vào nhóm nền tảng và build của ngày hôm đó. Một học viên gọi nhiều lần trong ngày chỉ tính một. Lần thất bại không đếm.
  - **AC-10** Cả ba luồng trả phiên dùng được mà không chờ việc đếm. Khi lệnh đếm bị lỗi hoặc bị giữ chưa trả lời, phiên vẫn được trả về.
  - **AC-11** Tài liệu vận hành có lệnh trả về số học viên phân biệt theo nền tảng và build trong một khoảng ngày, và tổng số học viên phân biệt dùng app. Người dùng nhiều bản chỉ tính một lần trong tổng. Nhóm "không rõ phiên bản" hiện riêng, không được coi là đã cập nhật.
  - **AC-12** Chỉ giữ số đếm, không suy ngược được học viên nào. Số đếm tự xoá sau 90 ngày.

### R-3 Yêu cầu và nhắc cập nhật

Máy chủ có một API công khai trả bản tối thiểu và bản khuyên dùng của nền tảng đang hỏi. App tự so với build của mình. Liên kết cửa hàng nằm sẵn trong app, không lấy từ máy chủ.

- Nguồn: D-1 mục 3.
- Tiêu chí:
  - **AC-13** Build nhỏ hơn bản tối thiểu: khi mở app hoặc quay lại app, hiện màn yêu cầu cập nhật phủ toàn app, kể cả khi chưa đăng nhập. Nút **Cập nhật** mở đúng trang app trên cửa hàng. Không có nút bỏ qua và nút quay lại của máy không đóng được màn.
  - **AC-14** Đang ở màn làm bài thì không hiện màn yêu cầu cập nhật. Lượt thi, lưu đáp án, audio và nộp bài chạy như thường. Màn chỉ hiện khi học viên rời màn làm bài.
  - **AC-15** Màn yêu cầu luôn có nút phụ **Làm tiếp bài đang dở**. Nút mở danh sách mọi lượt còn làm tiếp được của học viên, kể cả khi có nhiều lượt ở nhiều đề. Chỉ có một lượt thì vào thẳng. Không có lượt nào thì báo "Bạn không có bài nào đang làm dở".
  - **AC-15a** Nếu cần mở khoá, đăng nhập lại hoặc đổi mật khẩu bắt buộc, học viên làm được ngay từ luồng này rồi quay về đúng danh sách bài dở. Huỷ giữa chừng thì về màn yêu cầu cập nhật. Lỗi mạng hoặc lỗi máy chủ thì hiện nút **Thử lại**, không báo là không có bài. Đăng nhập tài khoản khác thì chỉ thấy bài của tài khoản đó.
  - **AC-15b** Ngoài các bước xác thực ở AC-15a, danh sách bài dở và màn làm bài, luồng này không mở màn nào khác và không cho bắt đầu lượt mới. Lượt vừa hết giờ hoặc đã nộp ở máy khác thì báo rõ và làm mới danh sách. Rời màn làm bài thì về lại màn yêu cầu cập nhật.
  - **AC-16** Build từ bản tối thiểu tới dưới bản khuyên dùng: hiện hộp nhắc có **Cập nhật** và **Để sau**. Chọn **Để sau** thì 3 ngày sau mới nhắc lại, trừ khi bản khuyên dùng đã tăng thêm. Không nhắc trong màn làm bài.
  - **AC-17** Bằng hoặc cao hơn bản khuyên dùng: không hiện gì.
  - **AC-18** Chưa có màn yêu cầu mà mất mạng, máy chủ lỗi, hết thời gian chờ hoặc phản hồi không đọc được: app mở như thường. Việc kiểm tra không làm chậm màn đầu tiên. Đang hiện màn yêu cầu mà lần kiểm sau bị lỗi thì giữ màn. Lần kiểm sau thành công và build đã đạt thì màn tự đóng.
  - **AC-19** Chưa cấu hình cho nền tảng đó: API trả hai giá trị trống, app không yêu cầu và không nhắc. Đây là mặc định ở mọi môi trường.
  - **AC-20** Mỗi nền tảng phải có đủ cả hai số hoặc không có số nào. Thiếu một số, bản tối thiểu lớn hơn bản khuyên dùng, hoặc không phải số nguyên dương 64 bit: máy chủ từ chối khởi động và nêu rõ biến cấu hình sai.
  - **AC-21** App nhận lỗi có mã `APP_UPDATE_REQUIRED` từ bất kỳ API nào thì hiện màn yêu cầu cập nhật theo đúng luật AC-14. Mã này dành cho lúc gỡ API cũ (R-6).
  - **AC-22** Sau khi cập nhật lên bản đủ mới và mở lại app, không còn màn yêu cầu; phiên đăng nhập và bài làm dở còn nguyên.
  - **AC-23** Bản build phát triển (debug) bỏ qua việc kiểm tra.
  - **AC-24** Cả hai giao diện có vi/en, sáng/tối, cỡ chữ lớn của hệ điều hành và trình đọc màn hình; nút chạm tối thiểu 48 dp / 44 pt.

Câu chữ (tiếng Anh dịch tương ứng ở bước thiết kế):

| Chỗ | Nội dung |
| --- | --- |
| Màn yêu cầu, tiêu đề | Cập nhật app để tiếp tục nhé |
| Màn yêu cầu, nội dung | Phiên bản bạn đang dùng đã cũ và không còn được hỗ trợ. Cập nhật miễn phí, bài làm và tài khoản của bạn vẫn được giữ nguyên. |
| Màn yêu cầu, nút | Cập nhật · Làm tiếp bài đang dở |
| Hộp nhắc, tiêu đề | Đã có phiên bản mới |
| Hộp nhắc, nội dung | Cập nhật để dùng app ổn định hơn và có các tính năng mới nhất. |
| Hộp nhắc, nút | Cập nhật · Để sau |

### R-4 App chịu được dữ liệu lạ

Một giá trị lạ chỉ ảnh hưởng đúng phần chứa nó, không làm hỏng màn hay văng app.

- Nguồn: D-1 mục 4.
- Tiêu chí:
  - **AC-25** Với từng chỗ khai `enum` trong schema phản hồi của hợp đồng mobile: thay bằng một giá trị lạ thì cả hai app vẫn đọc được phản hồi. Phép kiểm tự liệt kê các chỗ từ hợp đồng, nên enum thêm về sau tự được kiểm.
  - **AC-26** Với từng kiểu phân nhánh (`AiBlockStateDto`, `StudentNotificationView`, `AnswerValue`, `AttemptQuestionBody`): loại lạ không làm hỏng phản hồi chứa nó.
  - **AC-27** Danh sách (đơn hàng, bài thi, lịch sử, thông báo, hỗ trợ) có một mục lạ: các mục khác hiện đủ. Mục lạ vẫn hiện thông tin đọc được, trạng thái ghi **Cập nhật app để xem**, và không có thao tác dựa trên giá trị lạ. Thông báo loại lạ hiện "Bạn có thông báo mới. Cập nhật app để xem." và vẫn đánh dấu đã đọc được.
  - **AC-28** Câu hỏi có loại app chưa hỗ trợ, trong lúc làm bài: ô câu đó hiện "Bạn cần cập nhật app để xem câu này. Bạn cũng có thể làm câu này trên web nhé." Các câu khác làm, lưu và nộp như thường. App không gửi đáp án và không xoá đáp án đã có của câu đó.
  - **AC-29** Trạng thái lượt thi lạ: app không tự nộp, không xoá bản nháp và không gửi thao tác ghi dựa trên trạng thái đó. App hiện thông báo cần cập nhật và cho tải lại.
  - **AC-30** Sự kiện thời gian thực hoặc thông báo đẩy loại lạ: bỏ qua, kết nối giữ nguyên. Chạm vào thông báo đẩy loại lạ thì mở màn Thông báo.
  - **AC-31** Giá trị thay thế cho dữ liệu lạ không bao giờ được gửi ngược lên máy chủ.
  - **AC-32** Dữ liệu đúng chuẩn hiện tại hiển thị y như trước: các ảnh chụp màn hình mẫu đang có không đổi.

### R-5 Quy tắc khi thêm loại dữ liệu mới

- Nguồn: D-1 mục 1 và 4.
- Tiêu chí:
  - **AC-33** `RULES.md` ghi: API app dùng chỉ được thêm; giá trị enum hoặc loại mới chỉ trả cho app đã chịu được; loại câu hỏi mới phải được chặn ở bước chuẩn bị với app chưa hỗ trợ, trước khi trừ lượt và chạy giờ.
  - **AC-34** Danh sách kiểm trước khi phát hành app có: thêm hợp đồng của bản vừa phát hành làm bản mốc, chạy `legacy-decode`, ghi số build.

### R-6 Quy trình mở `/v2` và gỡ bản cũ

- Nguồn: D-1 mục 5.
- Tiêu chí:
  - **AC-35** `ARCHITECTURE.md` ghi: chỉ mở `/v2` cho từng thao tác khi không thể chỉ thêm; `/v1` của thao tác đó được đánh dấu `deprecated` và giữ nguyên hành vi.
  - **AC-36** Chỉ gỡ khi đủ cả bốn điều kiện:
    1. Không còn bản mốc nào dùng thao tác đó (AC-5).
    2. Bản tối thiểu cao hơn mọi build còn gọi thao tác đó, theo hồ sơ phát hành.
    3. Lấy số học viên phân biệt thuộc **ít nhất một** trong các nhóm: build còn gọi thao tác đó, hoặc không rõ phiên bản. Trong 30 ngày gần nhất, số này phải dưới 1 % số học viên phân biệt dùng app. Một người thuộc nhiều nhóm chỉ tính một lần. Đây là số ước lượng; kết quả từ 0,9 % tới 1,1 % thì chờ và đo lại. Thiếu số liệu của bất kỳ ngày nào hoặc không có ai dùng app thì chưa đạt.
    4. Với thao tác cần cho lượt đang làm (làm mới phiên, đọc lượt, giữ phiên làm bài, lưu đáp án, audio, chuyển hoặc tạo lại phần, nộp bài): chặn bắt đầu lượt mới qua đường cũ trước. Chỉ gỡ khi mọi lượt còn mở hoặc còn làm tiếp được đều không cần thao tác cũ để hoàn tất, bất kể lượt bắt đầu trên web hay app. Tính cả lượt có thể được app cũ tiếp quản, lượt đang tạo đề và lượt chờ thử lại. Không chứng minh được thì giữ đường cũ.
  - **AC-37** Sau khi gỡ, đường dẫn cũ trả `410` mã `APP_UPDATE_REQUIRED` kèm câu nhắc cập nhật. App 1.0.1 không hiểu mã này: tuỳ thao tác, học viên thấy lỗi chung hoặc không thấy gì. Vì vậy không gỡ thao tác nào khi 1.0.1 còn là bản mốc (D-6).

## 7. Ảnh hưởng tới phần đang có

| Phần | Vị trí | Thay đổi | Yêu cầu |
| --- | --- | --- | --- |
| Hợp đồng mobile | `contracts/mobile/openapi-mobile.json`, `contracts/mobile/api/` | Thêm một thao tác công khai và tệp mẫu; thêm thư mục bản mốc | R-1, R-3 |
| CI backend | `.github/workflows/backend.yml` | Thêm bước so với bản mốc | R-1 |
| Đăng nhập, đăng ký, làm mới phiên trên app | `identity` | Thêm bước đếm sau khi thành công, không đổi phản hồi | R-2 |
| Mạng Android | `Thi360ApiFactory.kt`, cấu hình sinh client ở `app/build.gradle.kts` | Thêm header; enum nhận giá trị lạ. Mọi `when` theo enum phải xử lý nhánh mới | R-2, R-4 |
| Mạng iOS | `NetworkMiddlewares.swift`, `MobileAPIClient.swift`, `AppearanceRepository.swift`, cấu hình sinh client | Như trên | R-2, R-4 |
| Khung app | `MainActivity.kt`/`Thi360Shell.kt`; `Thi360App.swift`/`AdaptiveShellView.swift` | Thêm màn yêu cầu và hộp nhắc | R-3 |
| Kênh thời gian thực, thông báo đẩy | Các lane S10, S11, P đang làm | Kiểm và bổ sung xử lý loại lạ sau khi các lane đó gộp | R-4 |
| Quyền riêng tư | `docs/legal/thi360-chinh-sach-bao-mat-thong-tin.md:24` đã nêu việc thu thập phiên bản ứng dụng | Không sửa văn bản. Không lưu thêm dữ liệu gắn với học viên. Khi phát hành, rà khai báo dữ liệu trên hai cửa hàng | R-2 |

## 8. Dữ liệu

- Không có bảng mới, không có migration. Số học viên phân biệt theo ngày, nền tảng và build lưu ở Redis đang dùng, dạng đếm gần đúng (sai số khoảng 1 %), tự hết hạn. Mất Redis thì mất thống kê cũ, không ảnh hưởng gì khác.
- Bản tối thiểu và bản khuyên dùng là cấu hình môi trường của máy chủ, hai số cho mỗi nền tảng. Đổi số cần khởi động lại API.
- Quay lui: bỏ cấu hình và khởi động lại API. App bỏ màn yêu cầu ở lần kiểm kế tiếp, khi học viên quay lại app.

## 9. Yêu cầu phi chức năng

| Loại | Yêu cầu | Cách kiểm |
| --- | --- | --- |
| Bảo mật | API công khai chỉ trả hai số, không cần đăng nhập, có giới hạn tần suất theo IP như `/api/v1/public/**`. Header phiên bản không dùng để cấp quyền | Test tích hợp |
| Riêng tư | Không lưu danh sách học viên theo phiên bản, mã thiết bị, model máy hay IP | Test tích hợp đọc dữ liệu đã lưu |
| Hiệu năng | App chờ kiểm tra phiên bản tối đa 5 giây, chạy song song với việc mở màn đầu | Test app với máy chủ trễ |
| Tương thích | App 1.0.1 chạy như trước với máy chủ mới | `legacy-decode` hai nền tảng |

## 10. Quyết định

| ID | Quyết định | Ai, khi nào | Nguyên văn |
| --- | --- | --- | --- |
| D-1 | Theo 5 điểm đề xuất: giữ `/v1` và chỉ thêm; gửi phiên bản; bản tối thiểu/khuyên dùng; chịu dữ liệu lạ; `/v2` theo từng API | Người dùng, 15/12/2026 | "ok mở issue và viết spec version api đi" |
| D-2 | Làm cùng đợt tổng hợp | Người dùng, 15/12/2026 | "t muốn làm cùng đợt tổng hợp này" |
| D-4 | Đồng ý hình phác và câu chữ; sửa riêng câu báo loại câu hỏi mới | Người dùng, 15/12/2026 | "App bản này chưa hiển thị được câu này : sửa lại câu này, còn lại thì ok" |
| D-5 | Đặt bản tối thiểu và bản khuyên dùng ở cấu hình máy chủ, không làm màn quản trị | Người dùng, 15/12/2026 | "1 - ok" |
| D-6 | App 1.0.1 là bản test, chỉ gọi máy chủ demo. Giữ làm bản mốc tới khi lên production; bản app đầu tiên cho production (dự kiến 1.1.0, sau bản tổng hợp 1.0.2) là bản mốc đầu tiên của production. Các bản chỉ gọi demo được bỏ mốc lúc đó | Người dùng, 15/12/2026 | "1.0.1 vẫn chỉ là bản test thì vẫn đang gọi tới url demo thôi. bản prod có thể là 1.1.0 (ít nhất là sau bản tổng hợp 1.0.2)" |
| D-3 | Không tác động demo khi chưa đồng ý | Người dùng, 15/12/2026 | "chưa được tác động gì vào demo khi t chưa đồng ý nhé" |

## 11. Giả định cần xác nhận

| ID | Giả định | Lý do |
| --- | --- | --- |
| A-1 | Không bao giờ ngắt học viên đang làm bài; được làm nốt lượt dở trên bản cũ | Lượt thi có giờ và đã trả tiền |
| A-2 | Không kiểm tra được phiên bản thì cho dùng app như thường | Lỗi máy chủ không nên khoá toàn bộ học viên |
| A-3 | Nhắc lại sau 3 ngày; ngưỡng gỡ API cũ là dưới 1 % trong 30 ngày | Số khởi điểm, đổi được |
| A-4 | Máy chủ không tự chặn request từ app cũ | App tự hiện màn yêu cầu là đủ; chặn ở máy chủ có thể làm hỏng lượt thi đang làm |
| A-6 | Đếm số học viên là đủ, không cần biết cụ thể ai dùng bản cũ | Mục đích đã duyệt là biết còn bao nhiêu người dùng bản cũ |
| A-5 | iOS nhận được enum lạ bằng cách chỉnh hợp đồng trước khi sinh client (enum trong phản hồi đọc như chuỗi) | Đã thử 15/12/2026 trên Xcode 27.1 với hợp đồng thật: 84 enum build được, giá trị lạ đọc được (K-14 của plan) |

## 12. Câu hỏi còn mở

Không còn. Q-1 đã trả lời ở D-5, Q-2 ở D-6.

## Nhật ký review

| Vòng | Ngày | Reviewer | Chặn | Nên sửa | Nhỏ | Bác bỏ | Báo cáo |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 (full) | 15/12/2026 | omp gptrelay/gpt-6.3-astra medium | 5 | 3 | 1 | 0 | `.thi360-dev/api-compat/reviews/round1-report.md` (S1-8: bỏ bảng theo học viên, chỉ giữ số đếm) |
| 2 (delta) | 15/12/2026 | như vòng 1 | 4 | 3 | 0 | 0 | `.thi360-dev/api-compat/reviews/round2-report.md` |
| 3 (delta) | 15/12/2026 | như vòng 1 | 2 | 0 | 0 | 0 | `.thi360-dev/api-compat/reviews/round3-report.md`. Hết 3 vòng; bản 0.4 sửa cả hai đúng theo đề xuất của reviewer, chưa review lại |
