# UNI-3337 · Thiết kế phần chỉnh ảnh

Bản mẫu cho đặc tả `docs/specs/2026-12-14-chuan-anh-va-cat-anh.md` (bản 0.5.1, đã qua G1). Chỉ có chế độ **sáng** và **tiếng Việt**, theo quyết định cho cả đợt.

- **Cách xem:** mở tệp `.html` trong trình duyệt, rồi chọn tình huống ở thanh tối phía trên hoặc thêm `?s=<tình huống>` vào URL.
  - Màn 2 và 4: kéo thả, thanh trượt, phím mũi tên và nút Căn giữa đều chạy thật.
  - Màn 5: chạy thật phần kéo, ảnh xem trước và nút Căn giữa. Thao tác trợ năng của app chỉ được mô tả, không chạy.
- **Quy ước "thêm là chỉ thêm":** ở màn hiện có, phần thêm mới có **viền cam gạch** và nhãn "MỚI" hoặc "CHỮ MỚI". Phần không có viền giữ nguyên như hôm nay. Ảnh "trước" vẽ lại giao diện đang chạy để so sánh. Ô "Ghi chú" màu cam là lời giải thích cho người duyệt, không thuộc giao diện sản phẩm.
- **Token và thành phần:**
  - Web dùng DESIGN.md: bộ phối màu `ocean-balanced`, font Be Vietnam Pro, nút, Dialog cỡ `lg` 720 px bo 24 px, `FileDropzone` gọn.
  - Lớp phủ, tay nắm và vòng tròn lấy token: web dùng `--color-overlay`, `surface`, `text`; app dùng màu chữ chính và màu bề mặt của từng bộ bản vẽ. Mã màu viết cứng chỉ còn ở phần chú giải màu cam và thanh điều khiển bản mẫu.
  - App dùng `docs/design/app-hoc-vien/m3.css` và `ios.css`. Cỡ nút và ảnh lấy theo code app thật (`ProfileSections.swift`, `ProfileScreen.kt`).
- **Phép tính vị trí:** đúng mục 6 của spec.
  - Ảnh phủ kín khung (`object-fit: cover`) và đặt `object-position: x% y%`.
  - Độ dư đo bằng số lẻ. Dưới 1 px thì coi là 0, áp chung cho kéo, phím và thanh trượt.
  - Mọi khung dùng chung một vị trí (D-8).
- **Kiểm tự động phần chống trôi** (`.thi360-dev/image-crop/check-drift.cjs`):
  - Ảnh 16:9 đặt ở dọc 15%: kéo hay bấm phím trong khung chính không làm vị trí đổi.
  - Ảnh 2:1: kéo ngang ở khung 16:9, rồi kéo dọc ở khung 16:6, vẫn giữ nguyên trục ngang.
  - Script chỉ đọc vị trí trong bản mẫu, không lưu và mở lại. Phần lưu/mở lại của AC-10a kiểm khi triển khai.
- **Ảnh mẫu:** năm hình SVG tự vẽ trong `mau/`. Không dùng ảnh thật của người hay tổ chức nào.
  - Ảnh 2:1.
  - Ảnh 16:9 có chữ ở mép trên và mép dưới.
  - Ảnh 4:3 có dải MÉP TRÊN và MÉP DƯỚI.
  - Ảnh chân dung 3:4.
  - Ảnh vuông.

## Danh sách màn

Cột "Mức" cho biết bản mẫu chứng minh được tới đâu:

- **minh họa:** ảnh và HTML thể hiện đủ yêu cầu.
- **một phần:** thể hiện bố cục, còn hành vi phải kiểm khi làm.
- **kiểm khi triển khai:** ảnh không thay được test. Cột "Kiểm khi triển khai" ở cuối mỗi dòng ghi phần đó.

| # | Màn | Tệp · tình huống | PNG | R | AC | Mức |
|---|---|---|---|---|---|---|
| 1a | Web-admin · Thông tin bán · ô ảnh bìa **trước** (mốc so sánh) | `01-anh-bia-admin.html?s=truoc` | `01a-truoc.png` | R-1, R-3 | mốc cho AC-1, AC-19 | minh họa |
| 1b | Bài thi chưa có ảnh: ô là `FileDropzone` gọn (A-7), gợi ý mới gắn `aria-describedby` | `?s=chua-anh` | `01b-sau-chua-anh.png` | R-1, R-2 | AC-1, AC-15 | minh họa. Kiểm khi triển khai: AC-4 (test so hằng số với chữ) |
| 1h | Tab tới ô tải: vòng focus hiện trên vùng thả, như `peer-focus-visible` của `FileDropzone` | `?s=chua-anh-tab` | `01h-sau-tab-o-tai.png` | R-2, R-9 | AC-1 | minh họa |
| 1c | Vừa tải xong: ảnh căn giữa, thêm **Điều chỉnh**. Thẻ xem trước đủ nội dung thật, chỉ khung ảnh đổi sang 2,05 : 1 | `?s=da-tai` | `01c-sau-da-tai.png` | R-3, R-7 | AC-15, AC-19, AC-47 | minh họa |
| 1d | Đã điều chỉnh: ô và thẻ xem trước theo vị trí mới. Form dùng trạng thái "chưa lưu" **đang có** | `?s=da-chinh` | `01d-sau-da-chinh.png` | R-3, R-7 | AC-16, AC-19, AC-47 | minh họa |
| 1e | Người chỉ xem (`EXAM.VIEW`): ảnh theo vị trí đã lưu, không có nút. Vẫn có gợi ý nhưng bỏ ý "bấm Điều chỉnh" | `?s=chi-xem` | `01e-sau-chi-xem.png` | R-3 | AC-21 | minh họa |
| 1f | Form bộ đề có ảnh: cùng ô, không có cột xem trước | `?s=bo-de` | `01f-sau-bo-de.png` | R-1, R-3 | AC-2, AC-20 | minh họa |
| 1g | Form bộ đề chưa có ảnh: `FileDropzone`, câu riêng của bộ đề giữ nguyên | `?s=bo-de-trong` | `01g-sau-bo-de-trong.png` | R-1, R-3 | AC-2, AC-20 | minh họa |
| 2a | Trình chỉnh ảnh bìa vừa mở (Dialog `lg`). Focus ở khung chính 16:9; ba khung xem trước, thanh trượt theo trục, Căn giữa, Hủy, Lưu | `02-trinh-chinh-anh-bia.html?s=mo` | `02a-mo.png` | R-2 | AC-5, AC-7, AC-9 | minh họa. Kiểm khi triển khai: giữ focus trong hộp, Esc/Hủy trả focus (AC-11) |
| 2b | Đang kéo: chọn chủ thể bên phải, ba khung xem trước đổi theo ngay | `?s=keo` | `02b-dang-keo.png` | R-2 | AC-6, AC-7 | minh họa |
| 2c | Ảnh đúng 16:9: chỉ còn thanh trượt dọc; khung chính và khung 16:9 không mời kéo, không trôi; câu hướng dẫn chỉ sang hai khung còn dời được | `?s=anh-16-9` | `02c-anh-16-9.png` | R-2 | AC-7, AC-9, AC-10a | một phần: chống trôi đã kiểm bằng script. Kiểm khi triển khai: lưu rồi mở lại (AC-10a) |
| 2d | Dùng bàn phím: thanh trượt đang focus, gợi ý phím | `?s=ban-phim` | `02d-ban-phim.png` | R-2 | AC-9 | một phần |
| 2e | Cửa sổ 1280 × 720: dialog hiện trọn, không cuộn | `?s=cua-so-1280` (cửa sổ 1280 × 720) | `02e-cua-so-1280.png` | R-9 | AC-55 | minh họa. Kiểm khi triển khai: 1366 × 768 (rộng hơn nên cũng vừa) |
| 2f | Cửa sổ 360 px: xem trước xếp dưới, phần giữa cuộn, đầu và hàng nút đứng yên | `?s=hep-360` (cửa sổ 360 × 740) | `02f-hep-360.png` | R-9 | AC-55, AC-56 | minh họa |
| 3 | Lỗi tệp: quá 20 MB, quá 50 triệu điểm ảnh, ảnh động, sai định dạng. Ô trống ở trạng thái lỗi của `FileDropzone`; có lỗi 413 ở tầng truyền tải | `03-loi-tep.html` | `03-loi-tep.png` | R-2, R-3, R-5 | AC-13, AC-18, AC-32 | minh họa |
| 4a | Thẻ ảnh đại diện **trước / sau**, web-admin và web học viên (lưới 2 × 2, thẻ 304 px) | `04-anh-dai-dien-web.html?s=the` | `04a-the-truoc-sau.png` | R-1, R-4 | AC-3, AC-24, AC-27 | minh họa. Kiểm khi triển khai: so ảnh sáng/tối (AC-27) |
| 4b | Ảnh tải trước đợt này: không có Điều chỉnh, có chú thích. Mất mạng và đọc lại hồ sơ cũng lỗi: khung ảnh ở trạng thái chưa rõ (không hiện ảnh cũ như ảnh hiện tại), ẩn Điều chỉnh và Xóa ảnh, nút Tải lại trang | `?s=anh-cu` | `04b-anh-cu.png` | R-4 | AC-26, AC-29 | minh họa |
| 4c | Trình chỉnh khung tròn: focus ở khung, xem trước 112 px và 32 px, chỉ hiện thanh trượt của trục còn dư | `?s=trinh-chinh` | `04c-trinh-chinh.png` | R-2, R-4 | AC-5, AC-8, AC-9, AC-25 | minh họa |
| 4d | Đang lưu: khóa kéo, phím, thanh trượt, Căn giữa, Hủy, nút đóng. Mô tả đổi thành "Đang lưu vị trí ảnh…", không mời kéo. Lưu giữ tên và bề rộng, hiện vòng xoay, không nhận bấm | `?s=dang-luu` | `04d-dang-luu.png` | R-4 | AC-25 | minh họa. Kiểm khi triển khai: chỉ một request |
| 4e | Ảnh vừa được đổi ở nơi khác: khung chỉnh mờ đi và bị ẩn với trình đọc màn hình, mô tả hộp thoại là thông báo, chỉ còn nút Đóng | `?s=doi-noi-khac` | `04e-anh-doi-noi-khac.png` | R-4 | AC-29 | minh họa |
| 4f | Ảnh vuông vừa khung: mô tả và nhãn khung chỉ nói "Ảnh đã vừa khung", không mời kéo, không thanh trượt, không Căn giữa | `?s=anh-vuong` | `04f-anh-vuong.png` | R-2 | AC-10 | minh họa |
| 4g | Lưu bị từ chối hoặc mất mạng, hồ sơ vẫn ở vị trí cũ: báo lỗi, giữ vị trí đang chỉnh, cho thử lại | `?s=loi-luu` | `04g-loi-luu.png` | R-4 | AC-28, AC-29 | minh họa |
| 4h | Cửa sổ 1280 × 720 | `?s=cua-so-1280` | `04h-cua-so-1280.png` | R-9 | AC-55 | minh họa |
| 4i | Cửa sổ 360 px | `?s=hep-360` | `04i-hep-360.png` | R-9 | AC-55 | minh họa |
| 5a | Android · Hồ sơ trước / sau (FlowRow) · màn chỉnh toàn màn | `05-app.html?s=android` | `05a-android.png` | R-8 | AC-48, AC-51, AC-52a | một phần. Kiểm khi triển khai: TalkBack |
| 5b | iOS · Hồ sơ trước / sau (ảnh 68 pt, ViewThatFits xếp cột) · màn chỉnh | `?s=ios` | `05b-ios.png` | R-8 | AC-48, AC-51, AC-52a | một phần. Kiểm khi triển khai: VoiceOver |
| 5c | Android: đang lưu, ảnh gốc không còn. iOS: ảnh vừa đổi ở nơi khác, tải ảnh để chỉnh bị lỗi (ở lại Hồ sơ, có Thử lại) | `?s=trang-thai` (cửa sổ 1900 px) | `05c-trang-thai.png` | R-8 | AC-48, AC-49, AC-50, AC-52 | một phần. Kiểm khi triển khai: các nhánh AC-52 chưa vẽ, gồm hồ sơ thiếu trường `avatarSourceUrl` (giống hồ sơ không có Điều chỉnh), 404 mà hồ sơ có ảnh gốc mới (thông báo như AVATAR_CHANGED), và hồ sơ không còn ảnh |
| 6a | Web học viên · thẻ cửa hàng và đầu trang chi tiết **trước / sau** | `06-web-hoc-vien.html?s=cua-hang` | `06a-cua-hang.png` | R-7 | AC-45 | minh họa |
| 6b | Web học viên · "Bài thi của tôi" và ảnh nhỏ nhóm bộ đề **trước / sau** | `?s=bai-cua-toi` | `06b-bai-cua-toi.png` | R-7 | AC-45 | minh họa |
| 6c | Ảnh 4:3 ở dọc 0 / 50% / 100% trên bốn khung: mép trên và mép dưới hiện đúng | `?s=anh-4-3` | `06c-anh-4-3.png` | R-7 | AC-46 | minh họa. Kiểm khi triển khai: test e2e AC-46 |

Ngoài phạm vi bộ ảnh này: AC-12 (hướng EXIF), AC-14 (nạp động), AC-53 (vi/en), AC-54 bản tối. Các mục đó kiểm bằng test khi triển khai.

## Câu chữ: nhãn cũ → mới

Theo góp ý của người dùng (14/12): câu chữ tự nhiên, thân thiện, không ra lệnh, câu ngắn. Cách viết:

- Xưng "bạn".
- Nêu vấn đề trước. Nếu ngay cạnh có nút làm việc đó (Thử lại, Tải lại trang, Lưu) thì để nút nói hành động, câu không nhắc lại.
- Khi cần hướng dẫn thì dùng "Bạn hãy …" hoặc "Bạn có thể …". Câu mô tả thao tác ("Kéo ảnh để …") giữ dạng ngắn như các phần mềm khác.

Phần này của đợt không có nhãn kiểu "Bớt thành viên" hay "thôi nhìn thấy"; các nhãn đó thuộc UNI-3336. Nhãn sẵn có ngoài phạm vi ô ảnh (tiêu đề bước, nút Mua bài thi…) giữ nguyên theo luật "thêm là chỉ thêm".

| Chỗ | Cũ (spec 0.5 hoặc đang chạy) | Mới |
|---|---|---|
| Gợi ý ô ảnh bìa (AC-1, AC-2) | Khung hiển thị 16:9, giống ảnh mặc định. Ảnh khác tỉ lệ vẫn dùng được: bấm Điều chỉnh để chọn phần hiện ra. JPG, PNG hoặc WEBP, tối đa 20 MB. | Ảnh hiện trong khung 16:9, giống ảnh mặc định. Ảnh khác tỉ lệ vẫn dùng được, bạn bấm Điều chỉnh để chọn phần muốn hiện. Nhận JPG, PNG hoặc WEBP, tối đa 20 MB. |
| Gợi ý cho người chỉ xem (AC-21) | (bỏ hết gợi ý) | Ảnh hiện trong khung 16:9, giống ảnh mặc định. *(kèm câu có sẵn về ảnh mặc định)* |
| Tiêu đề vùng thả (mới) | — | Kéo ảnh bìa vào đây, hoặc bấm Chọn ảnh |
| Lỗi quá dung lượng | Ảnh lớn hơn {max} MB. Chọn ảnh nhỏ hơn. | Ảnh {tên} nặng {cỡ} MB, quá mức 20 MB. Bạn hãy chọn ảnh nhẹ hơn. *(không biết tên tệp, ví dụ lỗi 413: "Ảnh lớn hơn 20 MB. Bạn hãy chọn ảnh nhẹ hơn.")* |
| Lỗi quá điểm ảnh | Ảnh rộng hoặc cao hơn 4.096 px. Chọn ảnh nhỏ hơn. | Ảnh {tên} có hơn 50 triệu điểm ảnh, vượt mức cho phép. Bạn hãy chọn ảnh nhỏ hơn. |
| Lỗi ảnh động (mới) | — | Ảnh {tên} là ảnh động nên chưa dùng được. Bạn hãy chọn ảnh tĩnh JPG, PNG hoặc WEBP. |
| Lỗi sai định dạng | Tệp {tên} không đúng định dạng. Chọn ảnh JPG, PNG hoặc WEBP. | Tệp {tên} không phải ảnh JPG, PNG hoặc WEBP. Bạn hãy chọn ảnh khác. |
| Giữ ảnh cũ khi lỗi | Ảnh đang dùng được giữ nguyên. | Ảnh hiện tại vẫn được giữ nguyên. |
| Lỗi tải chung | Không tải được ảnh lên. Thử lại. | Chưa tải được ảnh lên. Bạn hãy thử lại. |
| Lỗi cạnh ngắn dưới 480 px | Cạnh ngắn của ảnh nhỏ hơn 480 px. Chọn ảnh lớn hơn. | *(bỏ: không còn cỡ tối thiểu)* |
| Mô tả trình chỉnh ảnh bìa | Kéo ảnh để chọn phần hiện ra. Một vị trí dùng cho mọi nơi hiển thị; xem ngay ở cột bên phải. | Kéo ảnh để chọn phần muốn hiện. Phần Xem trước đổi theo ngay. |
| Ảnh 16:9 chỉ chỉnh dọc | Ảnh vừa khít khung 16:9 nên không kéo ngang được. Chỉnh dọc để chọn phần hiện ở thẻ cửa hàng và đầu trang chi tiết. | Ảnh vừa khung 16:9 nên chỉ dời được theo chiều dọc. Bạn có thể kéo ảnh ở Thẻ cửa hàng hoặc Đầu trang chi tiết, hoặc dùng thanh Vị trí dọc. |
| Ảnh vừa khung (AC-10) | Ảnh đã vừa khít, không cần chỉnh | Ảnh đã vừa khung, không cần chỉnh thêm. |
| Gợi ý thẻ ảnh đại diện web (AC-3) | Ảnh hiện trong khung tròn. JPG, PNG hoặc WEBP, tối đa 20 MB. Sau khi tải lên, bấm Điều chỉnh để chọn phần hiện ra. | Ảnh hiện trong khung tròn. Nhận JPG, PNG hoặc WEBP, tối đa 20 MB. Tải lên xong, bạn bấm Điều chỉnh để chọn phần muốn hiện. |
| Gợi ý ảnh đại diện app (AC-52a) | Ảnh hiện trong khung tròn. JPG, PNG hoặc WEBP. Sau khi tải lên, bấm Điều chỉnh để chọn phần hiện ra. | Ảnh hiện trong khung tròn. Nhận JPG, PNG hoặc WEBP. Tải lên xong, bạn bấm Điều chỉnh để chọn phần muốn hiện. |
| Mô tả trình chỉnh ảnh đại diện | Kéo ảnh để chọn phần hiện trong khung tròn. | Kéo ảnh để chọn phần muốn hiện trong khung tròn. |
| Ảnh cũ chưa có ảnh gốc (AC-26) | Tải lại ảnh để chỉnh vị trí | Để chỉnh vị trí, bạn hãy tải ảnh lên lại. *("tải lại" dễ hiểu nhầm là tải lại trang)* |
| Ảnh vừa đổi ở nơi khác, web (AC-29, AC-52) | Ảnh đại diện đã được đổi ở nơi khác. | Ảnh đại diện vừa được đổi ở nơi khác. *(trong hộp chỉnh thêm: "Bạn đóng hộp này để xem ảnh hiện tại.")* |
| AVATAR_CHANGED trên app (AC-49) | Ảnh đã được đổi ở nơi khác. Hãy thử lại. | Ảnh đại diện vừa được đổi ở nơi khác nên vị trí chưa được lưu. Bạn hãy chỉnh lại trên ảnh hiện tại. |
| Mất ảnh gốc (AC-49, AC-52) | Hãy tải lại ảnh để chỉnh vị trí. | Không còn ảnh gốc để chỉnh. Bạn hãy tải ảnh lên lại. |
| Lưu vị trí lỗi, cho thử lại (AC-28, AC-29) | — | Chưa lưu được vị trí ảnh. *(nút Lưu vẫn ở đó để thử lại)* |
| Không rõ đã lưu (AC-29) | Chưa rõ ảnh đã được lưu hay chưa. Tải lại trang để kiểm tra. | Chưa rõ ảnh đã được lưu chưa. *(nút: Tải lại trang; trên app nút Thử lại để đọc lại hồ sơ)* |
| Tải ảnh để chỉnh bị lỗi, app (AC-48) | — | Chưa tải được ảnh để chỉnh. *(nút: Thử lại)* |
| Mô tả trình chỉnh lúc đang lưu (mới) | — | Đang lưu vị trí ảnh… |
| Ảnh 16:9 chỉ chỉnh dọc: chỉ chỗ thao tác (mới) | — | Bạn có thể kéo ảnh ở Thẻ cửa hàng hoặc Đầu trang chi tiết, hoặc dùng thanh Vị trí dọc. |
| Thao tác trợ năng app (AC-51) | Dời lên/xuống/trái/phải | Dời ảnh lên / Dời ảnh xuống / Dời ảnh sang trái / Dời ảnh sang phải |

Giữ nguyên vì đã tự nhiên: Điều chỉnh, Căn giữa, Lưu, Hủy, Đóng, Thử lại, Tải lại trang, Vị trí ngang, Vị trí dọc, Kéo để đổi vị trí, Xem trước, Thẻ cửa hàng, Đầu trang chi tiết, Bài thi của tôi.

Nhãn trợ năng của khung đổi theo trạng thái: còn dư thì "… Kéo hoặc dùng phím mũi tên để dời ảnh.", vừa khung thì "… Ảnh vừa khung này." (khung ra khỏi thứ tự Tab), đang lưu thì "… Đang lưu vị trí ảnh."

## Ghi chú cho người duyệt

1. **Ô ảnh bìa khi chưa có ảnh dùng `FileDropzone` gọn** (A-7 đã duyệt cùng G1).
   - Ô có vùng thả gạch đứt, ô biểu tượng tải lên, tiêu đề, gợi ý gắn `aria-describedby` và nút chính "Chọn ảnh".
   - Khi đã có ảnh, ô giữ bố cục hôm nay (ảnh nhỏ 16:9, Đổi ảnh, Bỏ ảnh) và chỉ thêm **Điều chỉnh**.
   - Khi có lỗi, ô trống dùng trạng thái lỗi sẵn có của thành phần (viền đỏ, `aria-invalid`).
2. **Hai trình chỉnh dùng Dialog cỡ `lg` 720 px** (DESIGN.md 5.10).
   - Ảnh bìa: khung chính 452 px và cột xem trước 200 px.
   - Ảnh đại diện: khung tròn 300 px và cột xem trước.
   - Ở 1280 × 720 cả hai hiện trọn (2e, 4h). Ở 360 px, dialog rộng bằng cửa sổ trừ 32 px, đệm 16 px, xem trước xếp dưới, phần giữa cuộn, tiêu đề và hàng nút đứng yên (2f, 4i).
   - Trên màn cảm ứng (`pointer: coarse`), nút, nút đóng, ba nút trên thẻ ảnh đại diện và thanh trượt có vùng bấm tối thiểu 44 px nhờ phần tử giả. Cỡ và vị trí nhìn thấy không đổi (nút đóng giữ định vị góc phải).
3. **Focus.**
   - Mở trình chỉnh thì focus vào khung chính (2a, 4c). Tab đi theo thứ tự trong hộp: ảnh bìa đi qua thanh trượt, các khung xem trước còn dời được, Căn giữa, Hủy, Lưu, rồi vòng về nút Đóng ở đầu hộp; ảnh đại diện đi qua thanh trượt, Căn giữa, Hủy, Lưu, Đóng. Khung không còn gì để dời thì ra khỏi thứ tự Tab.
   - Focus bị giữ trong dialog, theo `Dialog` có sẵn.
   - Esc, Hủy hoặc bấm ra ngoài thì đóng và trả focus về nút **Điều chỉnh**. Hành vi này kiểm khi triển khai, ảnh tĩnh không thể hiện được.
4. **Đang lưu** (4d và Android ở 5c).
   - Vị trí đang gửi được giữ nguyên: không kéo, không phím, không thanh trượt.
   - Gợi ý kéo ẩn đi.
   - Hủy, Căn giữa, nút đóng và nút quay lại bị khóa.
   - Lưu giữ tên (cho trình đọc màn hình) và bề rộng, hiện vòng xoay, không nhận bấm, như nút `loading` của bộ thành phần (`button.tsx`: `aria-disabled`, `aria-busy`, bỏ qua `onClick`).
   - Mô tả hộp thoại đổi thành "Đang lưu vị trí ảnh…"; khung không còn mời kéo. Trên app, nhãn trợ năng của khung là "Đang lưu vị trí ảnh." và không có thao tác.
   - Lỗi có thể thử lại (4g) thì mở lại mọi điều khiển ở vị trí đang chỉnh.
5. **Các nhánh "ảnh đã đổi"** không tự mở ảnh thay thế:

   | Tình huống | Web | App |
   |---|---|---|
   | Hồ sơ có ảnh gốc khác hoặc vị trí khác (AC-29) | Hộp chỉnh mờ đi, chỉ còn Đóng, thông báo "Ảnh đại diện vừa được đổi ở nơi khác…" (4e) | — |
   | `AVATAR_CHANGED` (AC-49) | như dòng trên | Màn chỉnh đóng, hồ sơ đọc lại, hiện thông báo trên thẻ (5c, iOS) |
   | `AVATAR_SOURCE_MISSING`, hoặc 404 khi tải ảnh gốc mà hồ sơ không còn ảnh gốc (AC-49, AC-52) | Thẻ không còn Điều chỉnh, có chú thích tải ảnh lên lại (như 4b) | Ẩn Điều chỉnh, snackbar "Không còn ảnh gốc để chỉnh…" (5c, Android) |
   | Hồ sơ không còn ảnh | Thẻ không ảnh như hôm nay | Hồ sơ không ảnh như hôm nay |
   | Đọc lại hồ sơ cũng lỗi (AC-29) | Khung ảnh ở trạng thái chưa rõ, ẩn Điều chỉnh và Xóa ảnh, "Chưa rõ ảnh đã được lưu chưa." + nút Tải lại trang (4b) | Cùng câu, nút Thử lại để đọc lại hồ sơ |
   | Tải ảnh gốc để chỉnh bị lỗi (AC-25, AC-48) | Không mở hộp chỉnh, đọc lại hồ sơ | Ở lại Hồ sơ, "Chưa tải được ảnh để chỉnh." + Thử lại (5c, iOS) |

6. **App.**
   - Màn chỉnh mở toàn màn và không có thanh trượt.
   - Trình đọc màn hình đọc nhãn "Khung chỉnh ảnh đại diện" và giá trị "Ngang 50%, dọc 20%". Mỗi trục còn dư có một thao tác trợ năng native: Android dùng `CustomAccessibilityAction`, iOS dùng `accessibilityAdjustableAction` hoặc `accessibilityCustomActions`. Ảnh dọc chỉ có Dời ảnh lên/xuống.
   - Android: hàng nút là `FlowRow` có sẵn, thêm Điều chỉnh thì Xóa ảnh tự xuống dòng. Vùng bấm 48 dp.
   - iOS: ảnh 68 pt, nút cao 44 pt. `ViewThatFits` có sẵn chọn hàng ngang hoặc cả cột; với ba nút ở 390 pt, hàng không vừa nên cả ba xếp cột (nhánh dự phòng đã có). Hủy, Lưu trên thanh điều hướng và Căn giữa đều có vùng bấm 44 × 44 pt.
   - Gợi ý trên app không nêu trần dung lượng (AC-52a).
7. **Ảnh 2:1 trên thẻ cửa hàng 2,05 : 1 gần như không đổi.**
   - Lý do: ảnh 2:1 gần bằng khung thẻ, nên hầu như không còn phần dư để dời. Đây là hành vi đúng của một vị trí dùng chung (D-8).
   - Xem khung nào chỉnh được trục nào: 2c, 6b và 6c.
8. **Ngoài phạm vi bản này:** chế độ tối, tiếng Anh, thu phóng, xoay (A-4). App không hiển thị ảnh bìa.
