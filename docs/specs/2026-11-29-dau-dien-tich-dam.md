# Đặc tả: Dấu điện tích ion đậm, thống nhất web và hai app (yêu cầu thay đổi của đợt UNI-2820)

> Trạng thái: đã qua hai vòng rà soát · Bản: 3 · Ngày: 2026-11-29
> Theo dõi: `UNI-2820`. Bổ sung cho `docs/specs/2026-11-26-app-hoc-vien-cong-thi.md`; sửa hẹp hành vi của `UNI-2878` trên web.
> Đường dẫn khi đưa vào repo: `docs/specs/2026-11-29-dau-dien-tich-dam.md`.
> Bản 2 sửa theo `cr-rt3/review-r1.md` (4 chặn, 9 nên sửa, 5 nhỏ); bản 3 sửa theo `cr-rt3/review-r2.md` (1 chặn, 1 nên sửa, 6 nhỏ).

## 1. Bối cảnh

`UNI-2878` (đã ở `develop`, vào nhánh tích hợp qua PR #275) tô đậm dấu `+`/`−` của điện tích ion trên web vì glyph KaTeX ở cỡ chỉ số trên quá mảnh. Hàm `markChargeSigns` (`packages/ui/src/rich-text/math-render.ts`) gắn lớp `math-charge-sign` cho mọi nút `+`/`−` đứng riêng trong chỉ số trên **hoặc chỉ số dưới** của một công thức có `\ce` hoặc `\pu`. Hiện 131 khóa tờ của kho công thức được gắn lớp. Lane `RT-2` (`reports/RT-2/scope.md`) ghi nhận hai hệ quả:

1. Bộ lọc rộng hơn ý định: dấu trừ của số mũ trong `\pu{…}`, số mũ toán thường đứng cạnh hóa học trong cùng công thức, và chỉ số dưới âm cũng bị tô đậm.
2. Trang dựng ảnh tham chiếu (`__tests__/reference-set/render.ts`) đã đi qua `markChargeSigns` nhưng chỉ nạp `katex.min.css`, không nạp `math-render.css`, nên 1917 ảnh tham chiếu không có nét đậm.

Hai app không so điểm ảnh với ảnh web: bộ chạy kho công thức của app chỉ kiểm công thức dựng được, và ảnh web được đặt cạnh ảnh app trong tờ so sánh để QA xem bằng mắt. Hai app hiện dựng dấu điện tích nét thường.

## 2. Quyết định của người yêu cầu

- `P2-D-86` ("2 làm luôn"): hai app tô đậm dấu điện tích như web, làm trong đợt này.
- `P2-D-87` ("theo đề xuất"): thu hẹp web trước, chỉ tô đậm dấu điện tích của ion trong `\ce`; ba nhóm ở mục 1 trở lại nét thường; chụp lại ảnh tham chiếu; rồi hai app làm theo.

## 3. Yêu cầu

**R-1. Web chỉ tô đậm dấu điện tích do mhchem dựng.** Trong một công thức có `\ce`, mhchem dựng điện tích thành chỉ số trên gắn vào một điểm tựa riêng (`{\vphantom{X}}^{…}`; ví dụ `\ce{Na+}` mở rộng thành `{\mathrm{Na}{\vphantom{X}}^{+}}`). Một dấu `+` hoặc `−` (U+2212) được tô đậm khi và chỉ khi mọi điều sau đúng:

1. nó là một glyph thấy được, đứng riêng một nút lá (không nằm trong phantom);
2. nó nằm ở hàng chỉ số trên của cặp chỉ số trên/dưới **gần nhất** bao nó;
3. cặp chỉ số đó gắn vào điểm tựa điện tích của mhchem.

Công thức không có `\ce` không có dấu nào đậm. Số mũ trong `\pu`, toán gõ trong `$…$` lồng trong `\ce`, và `\pu` lồng trong `\ce` không sinh điểm tựa điện tích nên nét thường. Đơn vị gõ thẳng trong `\ce` không qua `\pu` (ví dụ `\ce{mol.L^{-1}}`) được mhchem dựng lên điểm tựa điện tích nên được coi như điện tích và tô đậm.

| # | Nguồn | Dấu | Kết quả |
| --- | --- | --- | --- |
| 1 | `\ce{Na+}`, `\ce{Fe^3+}`, `\ce{SO4^2-}`, `\ce{e-}` | điện tích | đậm |
| 2 | `\ce{A ->[H+] B}` | điện tích trong nhãn mũi tên | đậm |
| 3 | `\ce{^{227}_{90}Th+}` | điện tích sau số khối | đậm |
| 4 | `\ce{^0_-1n-}`, `\ce{^{0}_{-1}e}` | chỉ số dưới âm của tiền tố hạt nhân: thường; điện tích ở cuối: đậm; bản ẩn canh cột: không tính | thường / đậm |
| 5 | `E^\circ_{\ce{Cu^2+/Cu}}` | điện tích của `\ce` nằm trong chỉ số dưới của toán | đậm |
| 6 | `\ce{H^{\delta+}-Cl^{\delta-}}`, `\ce{H3N+-CH2-COO-}`, `\ce{Cu^2+ + 2OH− -> Cu(OH)2}` | điện tích: đậm; dấu liên kết và dấu cộng của phương trình: thường | đậm / thường |
| 7 | `\pu{1.6e-19 C}`, `\pu{10^-3 mol}`, `\pu{0,082 L atm mol-1 K-1}` | dấu của số mũ đơn vị | thường |
| 8 | `\ce{H+} + 10^{-3}`, `\ce{H+}\ x_{-1}` | điện tích trong `\ce`: đậm; số mũ và chỉ số dưới của toán ngoài `\ce`: thường | đậm / thường |
| 9 | `\ce{A_{-1}}`, `\ce{A <=>[$k_1$][$k_{-1}$] B}` | chỉ số dưới | thường |
| 10 | `\ce{\overset{+2}{Fe}}`, `\ce{CH3-\overset{+}{C}H-CH3}` | dấu đặt bằng `\overset` (số oxi hóa, cation viết tay) | thường |
| 11 | `\ce{$x^{-1}$}`, `\ce{\pu{10^{-3} mol}}` | toán và `\pu` lồng trong `\ce` | thường |

Dòng 10 giữ đúng hành vi hiện tại của `UNI-2878` (dấu trong `\overset` chưa bao giờ được tô).

Nét đậm giữ như `UNI-2878`: viền nét bằng màu chữ, dày `max(0.03em, 0.5px)` (em theo cỡ chữ của chính dấu), nét nằm giữa đường biên glyph.

**R-2. Ảnh tham chiếu phản ánh web thật.** "Web" ở đây là bản dựng từ nhánh tích hợp (xem mục 5). Trang dựng ảnh tham chiếu nạp thêm `math-render.css`. Ảnh của công thức có dấu đậm theo R-1 được chụp lại; mọi ảnh khác giữ nguyên từng điểm ảnh.

**R-3. Hai app tô đậm đúng các dấu như web.** Với mọi công thức có `\ce` của kho công thức và mọi dòng của bảng R-1, trình dựng công thức Android và iOS tô đậm đúng những dấu mà web tô đậm, không thừa, không thiếu. Nét ở app: viền bằng màu chữ, dày `max(0.03 × cỡ chữ của dấu, 0.5 dp)` trên Android và `max(0.03 × cỡ chữ của dấu, 0.5 pt)` trên iOS, ở cả giao diện sáng và tối. So ảnh app với ảnh web vẫn là việc QA xem bằng mắt trên tờ so sánh, như hiện nay.

## 4. Tiêu chí nghiệm thu

- **AC-1.** Web: với mỗi dòng của bảng R-1, đúng các dấu ghi "đậm" có lớp `math-charge-sign`, không dấu nào khác có.
- **AC-2.** Web: trên toàn kho công thức, đúng 99 khóa tờ ảnh có ít nhất một dấu đậm (210 dấu), và mọi dấu đó nằm trong 131 mục `RT-2` đã liệt kê.
- **AC-3.** Web: HTML dựng ra chỉ khác trước thay đổi ở lớp `math-charge-sign`. Công thức không có cả `\ce` lẫn `\pu`: giống hệt. Công thức có `\pu` mà không có `\ce`: chỉ mất lớp. Kỳ vọng 38 mã băm HTML của manifest đổi, trong đó 25 mục không có `\ce`.
- **AC-4.** Mọi nơi gọi `markChargeSigns` (xem câu hỏi, màn làm bài, trình soạn và hộp thoại hóa học của web quản trị) cho cùng kết quả mà không đổi lời gọi; KaTeX không bật `trust`, không đổi tùy chọn dựng.
- **AC-5.** Trang dựng ảnh tham chiếu nạp `math-render.css`; trên ảnh của khóa `CH-01/003` (`\ce{H+}`) số điểm ảnh tối trong vùng dấu điện tích tăng so với ảnh cũ.
- **AC-6.** `manifest.json` và ảnh tham chiếu được sinh lại; `reference-set.test.ts` xanh không nới assert; đúng 99 ảnh đổi, 1818 ảnh giữ nguyên từng byte; báo cáo liệt kê ảnh đổi.
- **AC-7.** `contracts/mobile/rich-text/web-renders/README.md` ghi `math-render.ts` và `math-render.css` là tệp mà khi đổi phải chụp lại bộ tham chiếu.
- **AC-8.** Trên một trang khung dựng bằng `renderMath`, nạp `katex.min.css` và `math-render.css`, có các dòng 1, 2, 7, 8 của bảng, ở hai bộ màu sáng và tối của `DESIGN.md`: trên dấu điện tích `getComputedStyle(…).webkitTextStrokeWidth` ≥ 0,5px; trên số mũ của `\pu` và của toán ngoài `\ce` bằng 0px; có ảnh chụp kèm. Web thật do QA xem bằng mắt.
- **AC-9.** Tệp `contracts/mobile/rich-text/charge-sign-cases.json` do chính cài đặt web sinh ra, gồm mọi công thức có `\ce` của kho và mọi dòng bảng R-1; có test giữ tệp khớp cài đặt web.
- **AC-10.** Android: hàm chọn dấu của app cho đúng danh sách đậm/thường của `charge-sign-cases.json` trên mọi mục.
- **AC-11.** Android, trên giả lập: mỗi dấu được chọn có nhiều mực hơn lần dựng không tô; mọi điểm ảnh nằm ngoài khung của các dấu được chọn (khung nới 1 px mỗi cạnh) giống hệt lần dựng không tô; đúng ở sáng và tối.
- **AC-12.** Android: tờ so sánh của 33 tờ chứa 99 khóa có dấu đậm được sinh lại cho QA; báo cáo liệt kê 33 mã tờ.
- **AC-13.** iOS: như AC-10.
- **AC-14.** iOS, trên simulator: như AC-11.
- **AC-15.** iOS: như AC-12.

## 5. Ngoài phạm vi

- Đổi độ đậm, màu, hay cách tô của `UNI-2878`.
- Tô đậm dấu trong `\overset`, trong toán thường, trong `\pu`.
- So điểm ảnh tự động giữa app và web.
- Đưa phần web lên `develop` trước: web thật và bản demo giữ bộ lọc rộng của `UNI-2878` cho tới khi PR cuối của `UNI-2820` được gộp.

## 6. Giả định và câu hỏi mở

- A-1: KaTeX giữ ở 0.19.1 (đã có phép kiểm ghim phiên bản); dạng mở rộng của mhchem cho điện tích là `{\vphantom{X}}^{…}`.
- A-2: nếu trình dựng của một app (RaTeX, SwaTex) không cho biết dấu nào là điện tích, hoặc không tô dày được riêng một glyph, lane báo lên kèm phương án sau bước thăm dò; không tự nới tiêu chí.
- Không có câu hỏi mở chặn. Dòng 10 của bảng (dấu trong `\overset` giữ nét thường) là mặc định theo hành vi hiện có; người yêu cầu có thể đổi sau bằng một yêu cầu riêng.
