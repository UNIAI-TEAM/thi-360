# Báo cáo nghiệm thu — App học viên native Android & iOS (port cổng thi)

> Issue cha: `UNI-2820` · Đặc tả: `docs/specs/2026-11-26-app-hoc-vien-cong-thi.md` (Bản 10) · Kế hoạch: `docs/plans/2026-11-26-app-hoc-vien-cong-thi.md` (Version 9).
>
> Tệp do `RT-1` (`UNI-2845`) khởi tạo với mục miễn trừ công thức (`D-8`). Orchestrator ghi từng dòng miễn trừ đã được người yêu cầu duyệt vào bảng dưới đây cùng `contracts/mobile/rich-text/formula-exemptions.json`; `QA` (`UNI-2873`) bổ sung các phần nghiệm thu còn lại ở sóng cuối.

- **Đợt chạy:** `UNI-2820` (`UNI-2873`, Plan v9, Đặc tả Bản 10)
- **Mốc đối chiếu:** `contracts/mobile/rich-text/formulas.json` (4.029 mục: 3.843 công thức KaTeX 0.19.1 dựng được + 186 công thức KaTeX từ chối), `docs/specs/fixtures/rich-text-samples.json` (43 mẫu HTML), 11 mẫu câu hỏi (`AND-Q` / `IOS-Q`), 226 tờ công thức (225 nhóm danh mục + 1 tờ `repo-sample`).
- **Kết quả tổng hợp:** **216 / 216** cặp mẫu trực quan Đạt; **226 / 226** tờ công thức Android (RaTeX 0.1.16) Đạt; **226 / 226** tờ công thức iOS (SwaTex 0.6.0) Đạt; **0** công thức miễn trừ `D-8`; **0** sai lệch hay lỗi dựng trên cả hai nền tảng.
- **Nguồn ảnh và người rà:** Ảnh sinh trên `8c0a5d21` (Android: emulator Pixel 7 API 34, 334 ảnh; iOS: job CI `custom-ac8-images`, Xcode 26.6, iPhone 17 iOS 26.5, 334 ảnh). Lead QA rà bằng mắt cả 668 ảnh ngày 2026-12-02; không phát hiện lệch hiển thị. Bốn ảnh câu hỏi Android (`SAMPLE-181`, `SAMPLE-183`, `SAMPLE-193`, `SAMPLE-195`) đổi cỡ do test chụp toàn bộ nội dung thay vì khung nhìn sau thay đổi giao diện màn câu hỏi ở UNI-2866. Ghi chú dữ liệu mẫu (dùng chung với web, không phải lỗi app): câu 32 có đáp án "56 · 56 phút" và mẫu matching dòng 3 "Bạn chọn: Chưa ghép" mà được điểm.

## Miễn trừ công thức (D-8)

Công thức thuộc nhóm chương trình của danh mục (`kind = curriculum`), công thức mẫu có sẵn và công thức không có nhóm chỉ được miễn khi người yêu cầu đồng ý rõ cho đúng công thức đó. Công thức thuộc nhóm cú pháp (`kind = syntax`) được miễn khi dòng của nó ghi đủ lý do và người yêu cầu đã duyệt danh sách (D-8).

| Mã | Nhóm | Loại nhóm | Công thức | Dạng | App | Lý do | Vượt chương trình | Câu đồng ý nguyên văn | Người | Ngày |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |

## Ghi chú hai công thức `inlineOnly` thuộc nhóm từ chối (Plan dòng 1178)

Trong `docs/specs/fixtures/formula-catalogue.json` có đúng **2** công thức `rejected` mang cờ `inlineOnly: true` (chỉ bị KaTeX từ chối ở dạng cùng dòng `inline`, nhưng dựng thành công ở dạng khối `block` nên không thuộc 226 tờ tham chiếu `web-renders` và có `sheetKey = null` trong `formulas.json`):

1. `\begin{align} v &= v_0 + at \\ s &= v_0 t + \dfrac{1}{2}at^2 \end{align}` — môi trường `align` chỉ dựng ở chế độ `block` (KaTeX lỗi khi `inline`: `{align} can be used only in display mode.`).
2. `E = mc^2 \tag{1}` — lệnh đánh số `\tag` chỉ dựng ở chế độ `block` (KaTeX lỗi khi `inline`: `\tag works only in display equations`).

Cả Android (`FormulaCorpusInstrumentedTest` / `pixel7-api34.json` & `pixel7-api35-16kb.json`) và iOS (`FormulaCorpusTests` / `formula-check-unsheeted.json`) đều dựng đạt cả 2 công thức ở chế độ `block` (`Rendered`) và rơi về fallback đúng như KaTeX ở chế độ `inline` (`Fallback`).

## Bảng 1 — Nghiệm thu 216 cặp mẫu trực quan (43 HTML + 11 câu hỏi × 2 nền tảng × 2 chế độ sáng/tối)

| Mã dòng | Loại mẫu | Tên mẫu | Nền tảng | Chế độ | Kích thước PNG | Kết quả |
|---|---|---|---|---|---|---|
| `SAMPLE-001` | HTML | `math-inline-and-block` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-002` | HTML | `math-inline-and-block` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-003` | HTML | `math-inline-and-block` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-004` | HTML | `math-inline-and-block` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-005` | HTML | `chemistry-mhchem` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-006` | HTML | `chemistry-mhchem` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-007` | HTML | `chemistry-mhchem` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-008` | HTML | `chemistry-mhchem` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-009` | HTML | `data-table` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-010` | HTML | `data-table` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-011` | HTML | `data-table` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-012` | HTML | `data-table` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-013` | HTML | `data-table-merged-cell-with-math` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-014` | HTML | `data-table-merged-cell-with-math` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-015` | HTML | `data-table-merged-cell-with-math` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-016` | HTML | `data-table-merged-cell-with-math` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-017` | HTML | `image-figure` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-018` | HTML | `image-figure` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-019` | HTML | `image-figure` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-020` | HTML | `image-figure` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-021` | HTML | `quote-poem` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-022` | HTML | `quote-poem` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-023` | HTML | `quote-poem` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-024` | HTML | `quote-poem` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-025` | HTML | `quote-prose-with-source` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-026` | HTML | `quote-prose-with-source` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-027` | HTML | `quote-prose-with-source` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-028` | HTML | `quote-prose-with-source` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-029` | HTML | `underline-labels` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-030` | HTML | `underline-labels` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-031` | HTML | `underline-labels` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-032` | HTML | `underline-labels` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-033` | HTML | `set-passage-blanks` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-034` | HTML | `set-passage-blanks` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-035` | HTML | `set-passage-blanks` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-036` | HTML | `set-passage-blanks` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-037` | HTML | `cross-diagram` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-038` | HTML | `cross-diagram` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-039` | HTML | `cross-diagram` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-040` | HTML | `cross-diagram` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-041` | HTML | `legacy-plain-table` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-042` | HTML | `legacy-plain-table` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-043` | HTML | `legacy-plain-table` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-044` | HTML | `legacy-plain-table` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-045` | HTML | `bad-figure-unknown-class` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-046` | HTML | `bad-figure-unknown-class` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-047` | HTML | `bad-figure-unknown-class` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-048` | HTML | `bad-figure-unknown-class` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-049` | HTML | `bad-figure-two-classes` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-050` | HTML | `bad-figure-two-classes` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-051` | HTML | `bad-figure-two-classes` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-052` | HTML | `bad-figure-two-classes` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-053` | HTML | `bad-image-figure-without-img` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-054` | HTML | `bad-image-figure-without-img` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-055` | HTML | `bad-image-figure-without-img` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-056` | HTML | `bad-image-figure-without-img` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-057` | HTML | `bad-image-figure-when-images-off` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-058` | HTML | `bad-image-figure-when-images-off` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-059` | HTML | `bad-image-figure-when-images-off` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-060` | HTML | `bad-image-figure-when-images-off` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-061` | HTML | `bad-width-on-cross` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-062` | HTML | `bad-width-on-cross` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-063` | HTML | `bad-width-on-cross` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-064` | HTML | `bad-width-on-cross` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-065` | HTML | `bad-figure-nested-in-cell` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-066` | HTML | `bad-figure-nested-in-cell` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-067` | HTML | `bad-figure-nested-in-cell` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-068` | HTML | `bad-figure-nested-in-cell` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-069` | HTML | `bad-figcaption-outside-figure` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-070` | HTML | `bad-figcaption-outside-figure` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-071` | HTML | `bad-figcaption-outside-figure` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-072` | HTML | `bad-figcaption-outside-figure` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-073` | HTML | `bad-footer-outside-quote` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-074` | HTML | `bad-footer-outside-quote` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-075` | HTML | `bad-footer-outside-quote` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-076` | HTML | `bad-footer-outside-quote` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-077` | HTML | `bad-quote-line-numbers-on-prose` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-078` | HTML | `bad-quote-line-numbers-on-prose` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-079` | HTML | `bad-quote-line-numbers-on-prose` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-080` | HTML | `bad-quote-line-numbers-on-prose` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-081` | HTML | `bad-blank-with-child-and-range` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-082` | HTML | `bad-blank-with-child-and-range` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-083` | HTML | `bad-blank-with-child-and-range` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-084` | HTML | `bad-blank-with-child-and-range` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-085` | HTML | `bad-underline-label` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-086` | HTML | `bad-underline-label` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-087` | HTML | `bad-underline-label` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-088` | HTML | `bad-underline-label` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-089` | HTML | `bad-figure-source-outside-figure` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-090` | HTML | `bad-figure-source-outside-figure` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-091` | HTML | `bad-figure-source-outside-figure` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-092` | HTML | `bad-figure-source-outside-figure` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-093` | HTML | `bad-td-class-and-th-scope` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-094` | HTML | `bad-td-class-and-th-scope` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-095` | HTML | `bad-td-class-and-th-scope` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-096` | HTML | `bad-td-class-and-th-scope` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-097` | HTML | `bad-cite-outside-footer` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-098` | HTML | `bad-cite-outside-footer` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-099` | HTML | `bad-cite-outside-footer` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-100` | HTML | `bad-cite-outside-footer` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-101` | HTML | `bad-image-figure-two-imgs` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-102` | HTML | `bad-image-figure-two-imgs` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-103` | HTML | `bad-image-figure-two-imgs` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-104` | HTML | `bad-image-figure-two-imgs` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-105` | HTML | `bad-image-figure-zoom-value` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-106` | HTML | `bad-image-figure-zoom-value` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-107` | HTML | `bad-image-figure-zoom-value` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-108` | HTML | `bad-image-figure-zoom-value` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-109` | HTML | `bad-data-table-two-tables` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-110` | HTML | `bad-data-table-two-tables` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-111` | HTML | `bad-data-table-two-tables` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-112` | HTML | `bad-data-table-two-tables` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-113` | HTML | `bad-cross-without-table` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-114` | HTML | `bad-cross-without-table` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-115` | HTML | `bad-cross-without-table` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-116` | HTML | `bad-cross-without-table` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-117` | HTML | `bad-figure-in-list` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-118` | HTML | `bad-figure-in-list` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-119` | HTML | `bad-figure-in-list` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-120` | HTML | `bad-figure-in-list` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-121` | HTML | `bad-quote-kind-and-class` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-122` | HTML | `bad-quote-kind-and-class` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-123` | HTML | `bad-quote-kind-and-class` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-124` | HTML | `bad-quote-kind-and-class` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-125` | HTML | `bad-quote-child` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-126` | HTML | `bad-quote-child` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-127` | HTML | `bad-quote-child` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-128` | HTML | `bad-quote-child` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-129` | HTML | `bad-blank-without-number` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-130` | HTML | `bad-blank-without-number` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-131` | HTML | `bad-blank-without-number` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-132` | HTML | `bad-blank-without-number` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-133` | HTML | `bad-script-style-event` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-134` | HTML | `bad-script-style-event` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-135` | HTML | `bad-script-style-event` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-136` | HTML | `bad-script-style-event` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-137` | HTML | `bad-blank-with-text` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-138` | HTML | `bad-blank-with-text` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-139` | HTML | `bad-blank-with-text` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-140` | HTML | `bad-blank-with-text` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-141` | HTML | `bad-blank-without-class` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-142` | HTML | `bad-blank-without-class` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-143` | HTML | `bad-blank-without-class` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-144` | HTML | `bad-blank-without-class` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-145` | HTML | `bad-blank-on-math-inline` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-146` | HTML | `bad-blank-on-math-inline` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-147` | HTML | `bad-blank-on-math-inline` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-148` | HTML | `bad-blank-on-math-inline` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-149` | HTML | `bad-quote-source-before-body` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-150` | HTML | `bad-quote-source-before-body` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-151` | HTML | `bad-quote-source-before-body` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-152` | HTML | `bad-quote-source-before-body` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-153` | HTML | `bad-quote-source-before-footer` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-154` | HTML | `bad-quote-source-before-footer` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-155` | HTML | `bad-quote-source-before-footer` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-156` | HTML | `bad-quote-source-before-footer` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-157` | HTML | `quote-footer-then-source` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-158` | HTML | `quote-footer-then-source` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-159` | HTML | `quote-footer-then-source` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-160` | HTML | `quote-footer-then-source` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-161` | HTML | `bad-image-missing-width-and-zoom` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-162` | HTML | `bad-image-missing-width-and-zoom` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-163` | HTML | `bad-image-missing-width-and-zoom` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-164` | HTML | `bad-image-missing-width-and-zoom` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-165` | HTML | `bad-cross-with-image-attributes` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-166` | HTML | `bad-cross-with-image-attributes` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-167` | HTML | `bad-cross-with-image-attributes` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-168` | HTML | `bad-cross-with-image-attributes` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-169` | HTML | `bad-quote-multiple-attributes` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-170` | HTML | `bad-quote-multiple-attributes` | iOS | Sáng | `780x1280` | Đạt |
| `SAMPLE-171` | HTML | `bad-quote-multiple-attributes` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-172` | HTML | `bad-quote-multiple-attributes` | iOS | Tối | `780x1280` | Đạt |
| `SAMPLE-173` | Câu hỏi | `question-cloze` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-174` | Câu hỏi | `question-cloze` | iOS | Sáng | `780x1480` | Đạt |
| `SAMPLE-175` | Câu hỏi | `question-cloze` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-176` | Câu hỏi | `question-cloze` | iOS | Tối | `780x1480` | Đạt |
| `SAMPLE-177` | Câu hỏi | `question-clozeText` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-178` | Câu hỏi | `question-clozeText` | iOS | Sáng | `780x1480` | Đạt |
| `SAMPLE-179` | Câu hỏi | `question-clozeText` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-180` | Câu hỏi | `question-clozeText` | iOS | Tối | `780x1480` | Đạt |
| `SAMPLE-181` | Câu hỏi | `question-essay` | Android | Sáng | `1080x2636` | Đạt |
| `SAMPLE-182` | Câu hỏi | `question-essay` | iOS | Sáng | `780x1480` | Đạt |
| `SAMPLE-183` | Câu hỏi | `question-essay` | Android | Tối | `1080x2636` | Đạt |
| `SAMPLE-184` | Câu hỏi | `question-essay` | iOS | Tối | `780x1480` | Đạt |
| `SAMPLE-185` | Câu hỏi | `question-matching` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-186` | Câu hỏi | `question-matching` | iOS | Sáng | `780x1480` | Đạt |
| `SAMPLE-187` | Câu hỏi | `question-matching` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-188` | Câu hỏi | `question-matching` | iOS | Tối | `780x1480` | Đạt |
| `SAMPLE-189` | Câu hỏi | `question-multiple` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-190` | Câu hỏi | `question-multiple` | iOS | Sáng | `780x1480` | Đạt |
| `SAMPLE-191` | Câu hỏi | `question-multiple` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-192` | Câu hỏi | `question-multiple` | iOS | Tối | `780x1480` | Đạt |
| `SAMPLE-193` | Câu hỏi | `question-set` | Android | Sáng | `1080x4452` | Đạt |
| `SAMPLE-194` | Câu hỏi | `question-set` | iOS | Sáng | `780x1480` | Đạt |
| `SAMPLE-195` | Câu hỏi | `question-set` | Android | Tối | `1080x4452` | Đạt |
| `SAMPLE-196` | Câu hỏi | `question-set` | iOS | Tối | `780x1480` | Đạt |
| `SAMPLE-197` | Câu hỏi | `question-short` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-198` | Câu hỏi | `question-short` | iOS | Sáng | `780x1480` | Đạt |
| `SAMPLE-199` | Câu hỏi | `question-short` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-200` | Câu hỏi | `question-short` | iOS | Tối | `780x1480` | Đạt |
| `SAMPLE-201` | Câu hỏi | `question-single` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-202` | Câu hỏi | `question-single` | iOS | Sáng | `780x1480` | Đạt |
| `SAMPLE-203` | Câu hỏi | `question-single` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-204` | Câu hỏi | `question-single` | iOS | Tối | `780x1480` | Đạt |
| `SAMPLE-205` | Câu hỏi | `question-singleNoKey` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-206` | Câu hỏi | `question-singleNoKey` | iOS | Sáng | `780x1480` | Đạt |
| `SAMPLE-207` | Câu hỏi | `question-singleNoKey` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-208` | Câu hỏi | `question-singleNoKey` | iOS | Tối | `780x1480` | Đạt |
| `SAMPLE-209` | Câu hỏi | `question-trueFalse` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-210` | Câu hỏi | `question-trueFalse` | iOS | Sáng | `780x1480` | Đạt |
| `SAMPLE-211` | Câu hỏi | `question-trueFalse` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-212` | Câu hỏi | `question-trueFalse` | iOS | Tối | `780x1480` | Đạt |
| `SAMPLE-213` | Câu hỏi | `question-trueFalseNoKey` | Android | Sáng | `1080x2201` | Đạt |
| `SAMPLE-214` | Câu hỏi | `question-trueFalseNoKey` | iOS | Sáng | `780x1480` | Đạt |
| `SAMPLE-215` | Câu hỏi | `question-trueFalseNoKey` | Android | Tối | `1080x2201` | Đạt |
| `SAMPLE-216` | Câu hỏi | `question-trueFalseNoKey` | iOS | Tối | `780x1480` | Đạt |

## Bảng 2 — Nghiệm thu 226 tờ công thức Android (Web KaTeX 0.19.1 vs Android RaTeX 0.1.16)

| Mã dòng | Mã tờ (`sheetKey`) | Số công thức | Kích thước PNG | Miễn trừ D-8 | Kết quả |
|---|---|---|---|---|---|
| `AND-SHEET-001` | `B-01` | 9 | `968x1318` | 0 | Đạt |
| `AND-SHEET-002` | `B-02` | 9 | `968x1327` | 0 | Đạt |
| `AND-SHEET-003` | `B-03` | 9 | `968x1303` | 0 | Đạt |
| `AND-SHEET-004` | `B-04` | 9 | `968x1249` | 0 | Đạt |
| `AND-SHEET-005` | `B-05` | 10 | `968x1327` | 0 | Đạt |
| `AND-SHEET-006` | `B-06` | 9 | `968x1413` | 0 | Đạt |
| `AND-SHEET-007` | `B-07` | 8 | `968x1127` | 0 | Đạt |
| `AND-SHEET-008` | `B-08` | 12 | `968x1609` | 0 | Đạt |
| `AND-SHEET-009` | `C10-01` | 8 | `968x1085` | 0 | Đạt |
| `AND-SHEET-010` | `C10-02` | 8 | `968x1091` | 0 | Đạt |
| `AND-SHEET-011` | `C10-03` | 8 | `968x1018` | 0 | Đạt |
| `AND-SHEET-012` | `C10-04` | 10 | `968x1320` | 0 | Đạt |
| `AND-SHEET-013` | `C10-05` | 9 | `968x1398` | 0 | Đạt |
| `AND-SHEET-014` | `C10-06` | 8 | `968x1055` | 0 | Đạt |
| `AND-SHEET-015` | `C10-07` | 8 | `968x1163` | 0 | Đạt |
| `AND-SHEET-016` | `C10-08` | 8 | `968x1051` | 0 | Đạt |
| `AND-SHEET-017` | `C10-09` | 10 | `968x1384` | 0 | Đạt |
| `AND-SHEET-018` | `C10-10` | 7 | `968x962` | 0 | Đạt |
| `AND-SHEET-019` | `C11-01` | 9 | `968x1331` | 0 | Đạt |
| `AND-SHEET-020` | `C11-02` | 12 | `968x1556` | 0 | Đạt |
| `AND-SHEET-021` | `C11-03` | 10 | `968x1363` | 0 | Đạt |
| `AND-SHEET-022` | `C11-04` | 10 | `968x1289` | 0 | Đạt |
| `AND-SHEET-023` | `C11-05` | 11 | `968x1491` | 0 | Đạt |
| `AND-SHEET-024` | `C11-06` | 8 | `968x1106` | 0 | Đạt |
| `AND-SHEET-025` | `C11-07` | 10 | `968x1284` | 0 | Đạt |
| `AND-SHEET-026` | `C11-08` | 8 | `968x1099` | 0 | Đạt |
| `AND-SHEET-027` | `C11-09` | 6 | `968x799` | 0 | Đạt |
| `AND-SHEET-028` | `C11-10` | 12 | `968x1563` | 0 | Đạt |
| `AND-SHEET-029` | `C11-11` | 8 | `968x1020` | 0 | Đạt |
| `AND-SHEET-030` | `C11-12` | 8 | `968x1035` | 0 | Đạt |
| `AND-SHEET-031` | `C11-13` | 8 | `968x1112` | 0 | Đạt |
| `AND-SHEET-032` | `C12-01` | 10 | `968x1286` | 0 | Đạt |
| `AND-SHEET-033` | `C12-02` | 9 | `968x1191` | 0 | Đạt |
| `AND-SHEET-034` | `C12-03` | 10 | `968x1257` | 0 | Đạt |
| `AND-SHEET-035` | `C12-04` | 9 | `968x1218` | 0 | Đạt |
| `AND-SHEET-036` | `C12-05` | 10 | `968x1381` | 0 | Đạt |
| `AND-SHEET-037` | `C12-06` | 9 | `968x1252` | 0 | Đạt |
| `AND-SHEET-038` | `C12-07` | 11 | `968x1409` | 0 | Đạt |
| `AND-SHEET-039` | `C12-08` | 10 | `968x1268` | 0 | Đạt |
| `AND-SHEET-040` | `C12-09` | 12 | `968x1580` | 0 | Đạt |
| `AND-SHEET-041` | `C12-10` | 9 | `968x1177` | 0 | Đạt |
| `AND-SHEET-042` | `C12-11` | 8 | `968x1028` | 0 | Đạt |
| `AND-SHEET-043` | `CH-01` | 7 | `968x927` | 0 | Đạt |
| `AND-SHEET-044` | `CH-02` | 7 | `968x926` | 0 | Đạt |
| `AND-SHEET-045` | `CH-03` | 6 | `968x860` | 0 | Đạt |
| `AND-SHEET-046` | `CH-04` | 7 | `968x906` | 0 | Đạt |
| `AND-SHEET-047` | `CH-05` | 9 | `968x1344` | 0 | Đạt |
| `AND-SHEET-048` | `CH-06` | 5 | `968x714` | 0 | Đạt |
| `AND-SHEET-049` | `CH-07` | 8 | `968x1071` | 0 | Đạt |
| `AND-SHEET-050` | `CH-08` | 7 | `968x942` | 0 | Đạt |
| `AND-SHEET-051` | `CH-09` | 8 | `968x1060` | 0 | Đạt |
| `AND-SHEET-052` | `CH-10` | 8 | `968x1020` | 0 | Đạt |
| `AND-SHEET-053` | `CH-11` | 6 | `968x820` | 0 | Đạt |
| `AND-SHEET-054` | `CH-12` | 5 | `968x721` | 0 | Đạt |
| `AND-SHEET-055` | `CH-13` | 11 | `968x1363` | 0 | Đạt |
| `AND-SHEET-056` | `CH-14` | 7 | `968x1140` | 0 | Đạt |
| `AND-SHEET-057` | `CH-15` | 12 | `968x1536` | 0 | Đạt |
| `AND-SHEET-058` | `CH-16` | 12 | `968x1568` | 0 | Đạt |
| `AND-SHEET-059` | `CH-17` | 13 | `968x1623` | 0 | Đạt |
| `AND-SHEET-060` | `CU-01` | 9 | `968x1292` | 0 | Đạt |
| `AND-SHEET-061` | `CU-02` | 8 | `968x1138` | 0 | Đạt |
| `AND-SHEET-062` | `CU-03` | 11 | `968x1566` | 0 | Đạt |
| `AND-SHEET-063` | `CU-04` | 9 | `968x1524` | 0 | Đạt |
| `AND-SHEET-064` | `CU-05` | 10 | `968x1522` | 0 | Đạt |
| `AND-SHEET-065` | `CU-06` | 9 | `968x1343` | 0 | Đạt |
| `AND-SHEET-066` | `M10-01` | 8 | `968x1075` | 0 | Đạt |
| `AND-SHEET-067` | `M10-02` | 8 | `968x1125` | 0 | Đạt |
| `AND-SHEET-068` | `M10-03` | 6 | `968x1111` | 0 | Đạt |
| `AND-SHEET-069` | `M10-04` | 6 | `968x960` | 0 | Đạt |
| `AND-SHEET-070` | `M10-05` | 7 | `968x1104` | 0 | Đạt |
| `AND-SHEET-071` | `M10-06` | 6 | `968x941` | 0 | Đạt |
| `AND-SHEET-072` | `M10-07` | 5 | `968x806` | 0 | Đạt |
| `AND-SHEET-073` | `M10-08` | 7 | `968x1065` | 0 | Đạt |
| `AND-SHEET-074` | `M10-09` | 7 | `968x1271` | 0 | Đạt |
| `AND-SHEET-075` | `M10-10` | 8 | `968x1239` | 0 | Đạt |
| `AND-SHEET-076` | `M10-11` | 8 | `968x1198` | 0 | Đạt |
| `AND-SHEET-077` | `M10-12` | 6 | `968x904` | 0 | Đạt |
| `AND-SHEET-078` | `M10-13` | 8 | `968x1316` | 0 | Đạt |
| `AND-SHEET-079` | `M10-14` | 6 | `968x820` | 0 | Đạt |
| `AND-SHEET-080` | `M10-15` | 8 | `968x1224` | 0 | Đạt |
| `AND-SHEET-081` | `M10-16` | 5 | `968x1119` | 0 | Đạt |
| `AND-SHEET-082` | `M10-17` | 5 | `968x748` | 0 | Đạt |
| `AND-SHEET-083` | `M10-18` | 9 | `968x1392` | 0 | Đạt |
| `AND-SHEET-084` | `M10-19` | 6 | `968x930` | 0 | Đạt |
| `AND-SHEET-085` | `M11-01` | 10 | `968x1464` | 0 | Đạt |
| `AND-SHEET-086` | `M11-02` | 8 | `968x1141` | 0 | Đạt |
| `AND-SHEET-087` | `M11-03` | 7 | `968x1047` | 0 | Đạt |
| `AND-SHEET-088` | `M11-04` | 8 | `968x1175` | 0 | Đạt |
| `AND-SHEET-089` | `M11-05` | 9 | `968x1455` | 0 | Đạt |
| `AND-SHEET-090` | `M11-06` | 8 | `968x1303` | 0 | Đạt |
| `AND-SHEET-091` | `M11-07` | 8 | `968x1295` | 0 | Đạt |
| `AND-SHEET-092` | `M11-08` | 8 | `968x1168` | 0 | Đạt |
| `AND-SHEET-093` | `M11-09` | 8 | `968x1155` | 0 | Đạt |
| `AND-SHEET-094` | `M11-10` | 9 | `968x1274` | 0 | Đạt |
| `AND-SHEET-095` | `M11-11` | 10 | `968x1476` | 0 | Đạt |
| `AND-SHEET-096` | `M11-12` | 8 | `968x1274` | 0 | Đạt |
| `AND-SHEET-097` | `M11-13` | 10 | `968x1565` | 0 | Đạt |
| `AND-SHEET-098` | `M11-14` | 6 | `968x971` | 0 | Đạt |
| `AND-SHEET-099` | `M11-15` | 5 | `968x680` | 0 | Đạt |
| `AND-SHEET-100` | `M11-16` | 6 | `968x986` | 0 | Đạt |
| `AND-SHEET-101` | `M11-17` | 6 | `968x865` | 0 | Đạt |
| `AND-SHEET-102` | `M12-01` | 7 | `968x1072` | 0 | Đạt |
| `AND-SHEET-103` | `M12-02` | 6 | `968x954` | 0 | Đạt |
| `AND-SHEET-104` | `M12-03` | 8 | `968x1266` | 0 | Đạt |
| `AND-SHEET-105` | `M12-04` | 7 | `968x1126` | 0 | Đạt |
| `AND-SHEET-106` | `M12-05` | 8 | `968x1346` | 0 | Đạt |
| `AND-SHEET-107` | `M12-06` | 7 | `968x1299` | 0 | Đạt |
| `AND-SHEET-108` | `M12-07` | 5 | `968x954` | 0 | Đạt |
| `AND-SHEET-109` | `M12-08` | 7 | `968x1090` | 0 | Đạt |
| `AND-SHEET-110` | `M12-09` | 7 | `968x1004` | 0 | Đạt |
| `AND-SHEET-111` | `M12-10` | 7 | `968x1287` | 0 | Đạt |
| `AND-SHEET-112` | `M12-11` | 6 | `968x812` | 0 | Đạt |
| `AND-SHEET-113` | `M12-12` | 6 | `968x864` | 0 | Đạt |
| `AND-SHEET-114` | `M12-13` | 7 | `968x1237` | 0 | Đạt |
| `AND-SHEET-115` | `M12-14` | 7 | `968x1165` | 0 | Đạt |
| `AND-SHEET-116` | `M12-15` | 7 | `968x1112` | 0 | Đạt |
| `AND-SHEET-117` | `MU-01` | 9 | `968x1256` | 0 | Đạt |
| `AND-SHEET-118` | `MU-02` | 9 | `968x1264` | 0 | Đạt |
| `AND-SHEET-119` | `MU-03` | 8 | `968x1204` | 0 | Đạt |
| `AND-SHEET-120` | `MU-04` | 10 | `968x1659` | 0 | Đạt |
| `AND-SHEET-121` | `MU-05` | 6 | `968x1046` | 0 | Đạt |
| `AND-SHEET-122` | `MU-06` | 8 | `968x1458` | 0 | Đạt |
| `AND-SHEET-123` | `MU-07` | 8 | `968x1538` | 0 | Đạt |
| `AND-SHEET-124` | `MU-08` | 9 | `968x1612` | 0 | Đạt |
| `AND-SHEET-125` | `MU-09` | 8 | `968x1497` | 0 | Đạt |
| `AND-SHEET-126` | `MU-10` | 8 | `968x1461` | 0 | Đạt |
| `AND-SHEET-127` | `MU-11` | 9 | `968x1367` | 0 | Đạt |
| `AND-SHEET-128` | `MU-12` | 9 | `968x1576` | 0 | Đạt |
| `AND-SHEET-129` | `MU-13` | 9 | `968x1546` | 0 | Đạt |
| `AND-SHEET-130` | `MU-14` | 6 | `968x1171` | 0 | Đạt |
| `AND-SHEET-131` | `MU-15` | 8 | `968x1046` | 0 | Đạt |
| `AND-SHEET-132` | `MU-16` | 9 | `968x1410` | 0 | Đạt |
| `AND-SHEET-133` | `MU-17` | 7 | `968x1131` | 0 | Đạt |
| `AND-SHEET-134` | `MU-18` | 11 | `968x1775` | 0 | Đạt |
| `AND-SHEET-135` | `MU-19` | 10 | `968x1668` | 0 | Đạt |
| `AND-SHEET-136` | `MU-20` | 11 | `968x1733` | 0 | Đạt |
| `AND-SHEET-137` | `MX-01` | 8 | `968x1130` | 0 | Đạt |
| `AND-SHEET-138` | `MX-02` | 11 | `968x1474` | 0 | Đạt |
| `AND-SHEET-139` | `MX-03` | 10 | `968x1311` | 0 | Đạt |
| `AND-SHEET-140` | `MX-04` | 12 | `968x1560` | 0 | Đạt |
| `AND-SHEET-141` | `MX-05` | 5 | `968x955` | 0 | Đạt |
| `AND-SHEET-142` | `MX-06` | 7 | `968x1120` | 0 | Đạt |
| `AND-SHEET-143` | `MX-07` | 10 | `968x1375` | 0 | Đạt |
| `AND-SHEET-144` | `MX-08` | 8 | `968x1077` | 0 | Đạt |
| `AND-SHEET-145` | `MX-09` | 9 | `968x1292` | 0 | Đạt |
| `AND-SHEET-146` | `MX-10` | 9 | `968x1197` | 0 | Đạt |
| `AND-SHEET-147` | `P10-01` | 8 | `968x1170` | 0 | Đạt |
| `AND-SHEET-148` | `P10-02` | 7 | `968x1126` | 0 | Đạt |
| `AND-SHEET-149` | `P10-03` | 8 | `968x1447` | 0 | Đạt |
| `AND-SHEET-150` | `P10-04` | 8 | `968x1207` | 0 | Đạt |
| `AND-SHEET-151` | `P10-05` | 8 | `968x1063` | 0 | Đạt |
| `AND-SHEET-152` | `P10-06` | 7 | `968x1024` | 0 | Đạt |
| `AND-SHEET-153` | `P10-07` | 6 | `968x873` | 0 | Đạt |
| `AND-SHEET-154` | `P10-08` | 8 | `968x1153` | 0 | Đạt |
| `AND-SHEET-155` | `P10-09` | 7 | `968x1115` | 0 | Đạt |
| `AND-SHEET-156` | `P10-10` | 7 | `968x1071` | 0 | Đạt |
| `AND-SHEET-157` | `P10-11` | 7 | `968x1132` | 0 | Đạt |
| `AND-SHEET-158` | `P10-12` | 7 | `968x1089` | 0 | Đạt |
| `AND-SHEET-159` | `P10-13` | 6 | `968x899` | 0 | Đạt |
| `AND-SHEET-160` | `P11-01` | 8 | `968x1193` | 0 | Đạt |
| `AND-SHEET-161` | `P11-02` | 8 | `968x1406` | 0 | Đạt |
| `AND-SHEET-162` | `P11-03` | 7 | `968x1188` | 0 | Đạt |
| `AND-SHEET-163` | `P11-04` | 9 | `968x1398` | 0 | Đạt |
| `AND-SHEET-164` | `P11-05` | 9 | `968x1480` | 0 | Đạt |
| `AND-SHEET-165` | `P11-06` | 9 | `968x1348` | 0 | Đạt |
| `AND-SHEET-166` | `P11-07` | 10 | `968x1570` | 0 | Đạt |
| `AND-SHEET-167` | `P11-08` | 7 | `968x1069` | 0 | Đạt |
| `AND-SHEET-168` | `P11-09` | 7 | `968x1190` | 0 | Đạt |
| `AND-SHEET-169` | `P11-10` | 6 | `968x887` | 0 | Đạt |
| `AND-SHEET-170` | `P11-11` | 6 | `968x1008` | 0 | Đạt |
| `AND-SHEET-171` | `P12-01` | 11 | `968x1424` | 0 | Đạt |
| `AND-SHEET-172` | `P12-02` | 8 | `968x1136` | 0 | Đạt |
| `AND-SHEET-173` | `P12-03` | 8 | `968x1309` | 0 | Đạt |
| `AND-SHEET-174` | `P12-04` | 8 | `968x1230` | 0 | Đạt |
| `AND-SHEET-175` | `P12-05` | 8 | `968x1180` | 0 | Đạt |
| `AND-SHEET-176` | `P12-06` | 10 | `968x1618` | 0 | Đạt |
| `AND-SHEET-177` | `P12-07` | 9 | `968x1242` | 0 | Đạt |
| `AND-SHEET-178` | `P12-08` | 7 | `968x957` | 0 | Đạt |
| `AND-SHEET-179` | `P12-09` | 10 | `968x1415` | 0 | Đạt |
| `AND-SHEET-180` | `P12-10` | 7 | `968x1174` | 0 | Đạt |
| `AND-SHEET-181` | `P12-11` | 10 | `968x1621` | 0 | Đạt |
| `AND-SHEET-182` | `PU-01` | 9 | `968x1504` | 0 | Đạt |
| `AND-SHEET-183` | `PU-02` | 10 | `968x1688` | 0 | Đạt |
| `AND-SHEET-184` | `PU-03` | 8 | `968x1321` | 0 | Đạt |
| `AND-SHEET-185` | `PU-04` | 8 | `968x1294` | 0 | Đạt |
| `AND-SHEET-186` | `PU-05` | 9 | `968x1507` | 0 | Đạt |
| `AND-SHEET-187` | `PU-06` | 10 | `968x1635` | 0 | Đạt |
| `AND-SHEET-188` | `PU-07` | 12 | `968x2288` | 0 | Đạt |
| `AND-SHEET-189` | `PU-08` | 10 | `968x1449` | 0 | Đạt |
| `AND-SHEET-190` | `PU-09` | 13 | `968x2081` | 0 | Đạt |
| `AND-SHEET-191` | `PU-10` | 6 | `968x1153` | 0 | Đạt |
| `AND-SHEET-192` | `SX-01` | 13 | `968x1767` | 0 | Đạt |
| `AND-SHEET-193` | `SX-02` | 11 | `968x1497` | 0 | Đạt |
| `AND-SHEET-194` | `SX-03` | 10 | `968x1385` | 0 | Đạt |
| `AND-SHEET-195` | `SX-04` | 13 | `968x2415` | 0 | Đạt |
| `AND-SHEET-196` | `SX-05` | 10 | `968x2031` | 0 | Đạt |
| `AND-SHEET-197` | `SX-06` | 11 | `968x2204` | 0 | Đạt |
| `AND-SHEET-198` | `SX-07` | 14 | `968x2874` | 0 | Đạt |
| `AND-SHEET-199` | `SX-08` | 8 | `968x1037` | 0 | Đạt |
| `AND-SHEET-200` | `SX-09` | 7 | `968x937` | 0 | Đạt |
| `AND-SHEET-201` | `SX-10` | 14 | `968x1844` | 0 | Đạt |
| `AND-SHEET-202` | `SX-11` | 12 | `968x1884` | 0 | Đạt |
| `AND-SHEET-203` | `SX-12` | 11 | `968x1810` | 0 | Đạt |
| `AND-SHEET-204` | `SX-13` | 13 | `968x1890` | 0 | Đạt |
| `AND-SHEET-205` | `SX-14` | 10 | `968x1295` | 0 | Đạt |
| `AND-SHEET-206` | `SX-15` | 6 | `968x863` | 0 | Đạt |
| `AND-SHEET-207` | `SX-16` | 7 | `968x1437` | 0 | Đạt |
| `AND-SHEET-208` | `SX-17` | 12 | `968x1516` | 0 | Đạt |
| `AND-SHEET-209` | `SX-18` | 9 | `968x1788` | 0 | Đạt |
| `AND-SHEET-210` | `SX-19` | 13 | `968x1683` | 0 | Đạt |
| `AND-SHEET-211` | `SX-20` | 8 | `968x1233` | 0 | Đạt |
| `AND-SHEET-212` | `SX-21` | 11 | `968x1387` | 0 | Đạt |
| `AND-SHEET-213` | `SX-22` | 8 | `968x1025` | 0 | Đạt |
| `AND-SHEET-214` | `SX-23` | 10 | `968x1259` | 0 | Đạt |
| `AND-SHEET-215` | `SX-24` | 10 | `968x1489` | 0 | Đạt |
| `AND-SHEET-216` | `SX-25` | 6 | `968x989` | 0 | Đạt |
| `AND-SHEET-217` | `SX-26` | 7 | `968x989` | 0 | Đạt |
| `AND-SHEET-218` | `SX-27` | 8 | `968x1181` | 0 | Đạt |
| `AND-SHEET-219` | `SX-28` | 10 | `968x1288` | 0 | Đạt |
| `AND-SHEET-220` | `SX-29` | 5 | `968x792` | 0 | Đạt |
| `AND-SHEET-221` | `SX-30` | 9 | `968x1491` | 0 | Đạt |
| `AND-SHEET-222` | `SX-31` | 13 | `968x1703` | 0 | Đạt |
| `AND-SHEET-223` | `SX-32` | 6 | `968x896` | 0 | Đạt |
| `AND-SHEET-224` | `SX-33` | 9 | `968x1271` | 0 | Đạt |
| `AND-SHEET-225` | `SX-34` | 14 | `968x1807` | 0 | Đạt |
| `AND-SHEET-226` | `repo-sample` | 2 | `968x322` | 0 | Đạt |

## Bảng 3 — Nghiệm thu 226 tờ công thức iOS (Web KaTeX 0.19.1 vs iOS SwaTex 0.6.0)

| Mã dòng | Mã tờ (`sheetKey`) | Số công thức | Kích thước PNG | Miễn trừ D-8 | Kết quả |
|---|---|---|---|---|---|
| `IOS-SHEET-001` | `B-01` | 9 | `816x949` | 0 | Đạt |
| `IOS-SHEET-002` | `B-02` | 9 | `816x969` | 0 | Đạt |
| `IOS-SHEET-003` | `B-03` | 9 | `816x962` | 0 | Đạt |
| `IOS-SHEET-004` | `B-04` | 9 | `816x929` | 0 | Đạt |
| `IOS-SHEET-005` | `B-05` | 10 | `816x1028` | 0 | Đạt |
| `IOS-SHEET-006` | `B-06` | 9 | `816x979` | 0 | Đạt |
| `IOS-SHEET-007` | `B-07` | 8 | `816x826` | 0 | Đạt |
| `IOS-SHEET-008` | `B-08` | 12 | `816x1194` | 0 | Đạt |
| `IOS-SHEET-009` | `C10-01` | 8 | `816x815` | 0 | Đạt |
| `IOS-SHEET-010` | `C10-02` | 8 | `816x808` | 0 | Đạt |
| `IOS-SHEET-011` | `C10-03` | 8 | `816x800` | 0 | Đạt |
| `IOS-SHEET-012` | `C10-04` | 10 | `816x994` | 0 | Đạt |
| `IOS-SHEET-013` | `C10-05` | 9 | `816x1039` | 0 | Đạt |
| `IOS-SHEET-014` | `C10-06` | 8 | `816x820` | 0 | Đạt |
| `IOS-SHEET-015` | `C10-07` | 8 | `816x834` | 0 | Đạt |
| `IOS-SHEET-016` | `C10-08` | 8 | `816x812` | 0 | Đạt |
| `IOS-SHEET-017` | `C10-09` | 10 | `816x1020` | 0 | Đạt |
| `IOS-SHEET-018` | `C10-10` | 7 | `816x740` | 0 | Đạt |
| `IOS-SHEET-019` | `C11-01` | 9 | `816x974` | 0 | Đạt |
| `IOS-SHEET-020` | `C11-02` | 12 | `816x1196` | 0 | Đạt |
| `IOS-SHEET-021` | `C11-03` | 10 | `816x1029` | 0 | Đạt |
| `IOS-SHEET-022` | `C11-04` | 10 | `816x1009` | 0 | Đạt |
| `IOS-SHEET-023` | `C11-05` | 11 | `816x1111` | 0 | Đạt |
| `IOS-SHEET-024` | `C11-06` | 8 | `816x836` | 0 | Đạt |
| `IOS-SHEET-025` | `C11-07` | 10 | `816x1018` | 0 | Đạt |
| `IOS-SHEET-026` | `C11-08` | 8 | `816x834` | 0 | Đạt |
| `IOS-SHEET-027` | `C11-09` | 6 | `816x635` | 0 | Đạt |
| `IOS-SHEET-028` | `C11-10` | 12 | `816x1220` | 0 | Đạt |
| `IOS-SHEET-029` | `C11-11` | 8 | `816x812` | 0 | Đạt |
| `IOS-SHEET-030` | `C11-12` | 8 | `816x819` | 0 | Đạt |
| `IOS-SHEET-031` | `C11-13` | 8 | `816x846` | 0 | Đạt |
| `IOS-SHEET-032` | `C12-01` | 10 | `816x1018` | 0 | Đạt |
| `IOS-SHEET-033` | `C12-02` | 9 | `816x950` | 0 | Đạt |
| `IOS-SHEET-034` | `C12-03` | 10 | `816x991` | 0 | Đạt |
| `IOS-SHEET-035` | `C12-04` | 9 | `816x940` | 0 | Đạt |
| `IOS-SHEET-036` | `C12-05` | 10 | `816x1027` | 0 | Đạt |
| `IOS-SHEET-037` | `C12-06` | 9 | `816x939` | 0 | Đạt |
| `IOS-SHEET-038` | `C12-07` | 11 | `816x1092` | 0 | Đạt |
| `IOS-SHEET-039` | `C12-08` | 10 | `816x1000` | 0 | Đạt |
| `IOS-SHEET-040` | `C12-09` | 12 | `816x1200` | 0 | Đạt |
| `IOS-SHEET-041` | `C12-10` | 9 | `816x906` | 0 | Đạt |
| `IOS-SHEET-042` | `C12-11` | 8 | `816x804` | 0 | Đạt |
| `IOS-SHEET-043` | `CH-01` | 7 | `816x707` | 0 | Đạt |
| `IOS-SHEET-044` | `CH-02` | 7 | `816x707` | 0 | Đạt |
| `IOS-SHEET-045` | `CH-03` | 6 | `816x614` | 0 | Đạt |
| `IOS-SHEET-046` | `CH-04` | 7 | `816x707` | 0 | Đạt |
| `IOS-SHEET-047` | `CH-05` | 9 | `816x946` | 0 | Đạt |
| `IOS-SHEET-048` | `CH-06` | 5 | `816x521` | 0 | Đạt |
| `IOS-SHEET-049` | `CH-07` | 8 | `816x801` | 0 | Đạt |
| `IOS-SHEET-050` | `CH-08` | 7 | `816x713` | 0 | Đạt |
| `IOS-SHEET-051` | `CH-09` | 8 | `816x800` | 0 | Đạt |
| `IOS-SHEET-052` | `CH-10` | 8 | `816x800` | 0 | Đạt |
| `IOS-SHEET-053` | `CH-11` | 6 | `816x615` | 0 | Đạt |
| `IOS-SHEET-054` | `CH-12` | 5 | `816x521` | 0 | Đạt |
| `IOS-SHEET-055` | `CH-13` | 11 | `816x1079` | 0 | Đạt |
| `IOS-SHEET-056` | `CH-14` | 7 | `816x818` | 0 | Đạt |
| `IOS-SHEET-057` | `CH-15` | 12 | `816x1172` | 0 | Đạt |
| `IOS-SHEET-058` | `CH-16` | 12 | `816x1175` | 0 | Đạt |
| `IOS-SHEET-059` | `CH-17` | 13 | `816x1266` | 0 | Đạt |
| `IOS-SHEET-060` | `CU-01` | 9 | `816x953` | 0 | Đạt |
| `IOS-SHEET-061` | `CU-02` | 8 | `816x855` | 0 | Đạt |
| `IOS-SHEET-062` | `CU-03` | 11 | `816x1176` | 0 | Đạt |
| `IOS-SHEET-063` | `CU-04` | 9 | `816x1019` | 0 | Đạt |
| `IOS-SHEET-064` | `CU-05` | 10 | `816x1083` | 0 | Đạt |
| `IOS-SHEET-065` | `CU-06` | 9 | `816x977` | 0 | Đạt |
| `IOS-SHEET-066` | `M10-01` | 8 | `816x817` | 0 | Đạt |
| `IOS-SHEET-067` | `M10-02` | 8 | `816x834` | 0 | Đạt |
| `IOS-SHEET-068` | `M10-03` | 6 | `816x767` | 0 | Đạt |
| `IOS-SHEET-069` | `M10-04` | 6 | `816x714` | 0 | Đạt |
| `IOS-SHEET-070` | `M10-05` | 7 | `816x766` | 0 | Đạt |
| `IOS-SHEET-071` | `M10-06` | 6 | `816x705` | 0 | Đạt |
| `IOS-SHEET-072` | `M10-07` | 5 | `816x586` | 0 | Đạt |
| `IOS-SHEET-073` | `M10-08` | 7 | `816x749` | 0 | Đạt |
| `IOS-SHEET-074` | `M10-09` | 7 | `816x888` | 0 | Đạt |
| `IOS-SHEET-075` | `M10-10` | 8 | `816x868` | 0 | Đạt |
| `IOS-SHEET-076` | `M10-11` | 8 | `816x847` | 0 | Đạt |
| `IOS-SHEET-077` | `M10-12` | 6 | `816x671` | 0 | Đạt |
| `IOS-SHEET-078` | `M10-13` | 8 | `816x914` | 0 | Đạt |
| `IOS-SHEET-079` | `M10-14` | 6 | `816x618` | 0 | Đạt |
| `IOS-SHEET-080` | `M10-15` | 8 | `816x858` | 0 | Đạt |
| `IOS-SHEET-081` | `M10-16` | 5 | `816x738` | 0 | Đạt |
| `IOS-SHEET-082` | `M10-17` | 5 | `816x542` | 0 | Đạt |
| `IOS-SHEET-083` | `M10-18` | 9 | `816x1006` | 0 | Đạt |
| `IOS-SHEET-084` | `M10-19` | 6 | `816x660` | 0 | Đạt |
| `IOS-SHEET-085` | `M11-01` | 10 | `816x1052` | 0 | Đạt |
| `IOS-SHEET-086` | `M11-02` | 8 | `816x861` | 0 | Đạt |
| `IOS-SHEET-087` | `M11-03` | 7 | `816x750` | 0 | Đạt |
| `IOS-SHEET-088` | `M11-04` | 8 | `816x926` | 0 | Đạt |
| `IOS-SHEET-089` | `M11-05` | 9 | `816x1014` | 0 | Đạt |
| `IOS-SHEET-090` | `M11-06` | 8 | `816x898` | 0 | Đạt |
| `IOS-SHEET-091` | `M11-07` | 8 | `816x902` | 0 | Đạt |
| `IOS-SHEET-092` | `M11-08` | 8 | `816x835` | 0 | Đạt |
| `IOS-SHEET-093` | `M11-09` | 8 | `816x838` | 0 | Đạt |
| `IOS-SHEET-094` | `M11-10` | 9 | `816x934` | 0 | Đạt |
| `IOS-SHEET-095` | `M11-11` | 10 | `816x1073` | 0 | Đạt |
| `IOS-SHEET-096` | `M11-12` | 8 | `816x889` | 0 | Đạt |
| `IOS-SHEET-097` | `M11-13` | 10 | `816x1097` | 0 | Đạt |
| `IOS-SHEET-098` | `M11-14` | 6 | `816x772` | 0 | Đạt |
| `IOS-SHEET-099` | `M11-15` | 5 | `816x522` | 0 | Đạt |
| `IOS-SHEET-100` | `M11-16` | 6 | `816x693` | 0 | Đạt |
| `IOS-SHEET-101` | `M11-17` | 6 | `816x636` | 0 | Đạt |
| `IOS-SHEET-102` | `M12-01` | 7 | `816x821` | 0 | Đạt |
| `IOS-SHEET-103` | `M12-02` | 6 | `816x668` | 0 | Đạt |
| `IOS-SHEET-104` | `M12-03` | 8 | `816x908` | 0 | Đạt |
| `IOS-SHEET-105` | `M12-04` | 7 | `816x782` | 0 | Đạt |
| `IOS-SHEET-106` | `M12-05` | 8 | `816x954` | 0 | Đạt |
| `IOS-SHEET-107` | `M12-06` | 7 | `816x882` | 0 | Đạt |
| `IOS-SHEET-108` | `M12-07` | 5 | `816x635` | 0 | Đạt |
| `IOS-SHEET-109` | `M12-08` | 7 | `816x792` | 0 | Đạt |
| `IOS-SHEET-110` | `M12-09` | 7 | `816x755` | 0 | Đạt |
| `IOS-SHEET-111` | `M12-10` | 7 | `816x877` | 0 | Đạt |
| `IOS-SHEET-112` | `M12-11` | 6 | `816x620` | 0 | Đạt |
| `IOS-SHEET-113` | `M12-12` | 6 | `816x697` | 0 | Đạt |
| `IOS-SHEET-114` | `M12-13` | 7 | `816x874` | 0 | Đạt |
| `IOS-SHEET-115` | `M12-14` | 7 | `816x796` | 0 | Đạt |
| `IOS-SHEET-116` | `M12-15` | 7 | `816x778` | 0 | Đạt |
| `IOS-SHEET-117` | `MU-01` | 9 | `816x926` | 0 | Đạt |
| `IOS-SHEET-118` | `MU-02` | 9 | `816x949` | 0 | Đạt |
| `IOS-SHEET-119` | `MU-03` | 8 | `816x875` | 0 | Đạt |
| `IOS-SHEET-120` | `MU-04` | 10 | `816x1136` | 0 | Đạt |
| `IOS-SHEET-121` | `MU-05` | 6 | `816x754` | 0 | Đạt |
| `IOS-SHEET-122` | `MU-06` | 8 | `816x981` | 0 | Đạt |
| `IOS-SHEET-123` | `MU-07` | 8 | `816x1001` | 0 | Đạt |
| `IOS-SHEET-124` | `MU-08` | 9 | `816x1085` | 0 | Đạt |
| `IOS-SHEET-125` | `MU-09` | 8 | `816x1026` | 0 | Đạt |
| `IOS-SHEET-126` | `MU-10` | 8 | `816x1029` | 0 | Đạt |
| `IOS-SHEET-127` | `MU-11` | 9 | `816x988` | 0 | Đạt |
| `IOS-SHEET-128` | `MU-12` | 9 | `816x1098` | 0 | Đạt |
| `IOS-SHEET-129` | `MU-13` | 9 | `816x1053` | 0 | Đạt |
| `IOS-SHEET-130` | `MU-14` | 6 | `816x830` | 0 | Đạt |
| `IOS-SHEET-131` | `MU-15` | 8 | `816x802` | 0 | Đạt |
| `IOS-SHEET-132` | `MU-16` | 9 | `816x984` | 0 | Đạt |
| `IOS-SHEET-133` | `MU-17` | 7 | `816x795` | 0 | Đạt |
| `IOS-SHEET-134` | `MU-18` | 11 | `816x1242` | 0 | Đạt |
| `IOS-SHEET-135` | `MU-19` | 10 | `816x1154` | 0 | Đạt |
| `IOS-SHEET-136` | `MU-20` | 11 | `816x1237` | 0 | Đạt |
| `IOS-SHEET-137` | `MX-01` | 8 | `816x823` | 0 | Đạt |
| `IOS-SHEET-138` | `MX-02` | 11 | `816x1095` | 0 | Đạt |
| `IOS-SHEET-139` | `MX-03` | 10 | `816x998` | 0 | Đạt |
| `IOS-SHEET-140` | `MX-04` | 12 | `816x1182` | 0 | Đạt |
| `IOS-SHEET-141` | `MX-05` | 5 | `816x818` | 0 | Đạt |
| `IOS-SHEET-142` | `MX-06` | 7 | `816x780` | 0 | Đạt |
| `IOS-SHEET-143` | `MX-07` | 10 | `816x1021` | 0 | Đạt |
| `IOS-SHEET-144` | `MX-08` | 8 | `816x821` | 0 | Đạt |
| `IOS-SHEET-145` | `MX-09` | 9 | `816x949` | 0 | Đạt |
| `IOS-SHEET-146` | `MX-10` | 9 | `816x902` | 0 | Đạt |
| `IOS-SHEET-147` | `P10-01` | 8 | `816x832` | 0 | Đạt |
| `IOS-SHEET-148` | `P10-02` | 7 | `816x778` | 0 | Đạt |
| `IOS-SHEET-149` | `P10-03` | 8 | `816x969` | 0 | Đạt |
| `IOS-SHEET-150` | `P10-04` | 8 | `816x857` | 0 | Đạt |
| `IOS-SHEET-151` | `P10-05` | 8 | `816x805` | 0 | Đạt |
| `IOS-SHEET-152` | `P10-06` | 7 | `816x746` | 0 | Đạt |
| `IOS-SHEET-153` | `P10-07` | 6 | `816x640` | 0 | Đạt |
| `IOS-SHEET-154` | `P10-08` | 8 | `816x846` | 0 | Đạt |
| `IOS-SHEET-155` | `P10-09` | 7 | `816x784` | 0 | Đạt |
| `IOS-SHEET-156` | `P10-10` | 7 | `816x762` | 0 | Đạt |
| `IOS-SHEET-157` | `P10-11` | 7 | `816x789` | 0 | Đạt |
| `IOS-SHEET-158` | `P10-12` | 7 | `816x774` | 0 | Đạt |
| `IOS-SHEET-159` | `P10-13` | 6 | `816x651` | 0 | Đạt |
| `IOS-SHEET-160` | `P11-01` | 8 | `816x860` | 0 | Đạt |
| `IOS-SHEET-161` | `P11-02` | 8 | `816x937` | 0 | Đạt |
| `IOS-SHEET-162` | `P11-03` | 7 | `816x813` | 0 | Đạt |
| `IOS-SHEET-163` | `P11-04` | 9 | `816x985` | 0 | Đạt |
| `IOS-SHEET-164` | `P11-05` | 9 | `816x1023` | 0 | Đạt |
| `IOS-SHEET-165` | `P11-06` | 9 | `816x964` | 0 | Đạt |
| `IOS-SHEET-166` | `P11-07` | 10 | `816x1090` | 0 | Đạt |
| `IOS-SHEET-167` | `P11-08` | 7 | `816x762` | 0 | Đạt |
| `IOS-SHEET-168` | `P11-09` | 7 | `816x811` | 0 | Đạt |
| `IOS-SHEET-169` | `P11-10` | 6 | `816x655` | 0 | Đạt |
| `IOS-SHEET-170` | `P11-11` | 6 | `816x688` | 0 | Đạt |
| `IOS-SHEET-171` | `P12-01` | 11 | `816x1081` | 0 | Đạt |
| `IOS-SHEET-172` | `P12-02` | 8 | `816x839` | 0 | Đạt |
| `IOS-SHEET-173` | `P12-03` | 8 | `816x897` | 0 | Đạt |
| `IOS-SHEET-174` | `P12-04` | 8 | `816x864` | 0 | Đạt |
| `IOS-SHEET-175` | `P12-05` | 8 | `816x855` | 0 | Đạt |
| `IOS-SHEET-176` | `P12-06` | 10 | `816x1112` | 0 | Đạt |
| `IOS-SHEET-177` | `P12-07` | 9 | `816x911` | 0 | Đạt |
| `IOS-SHEET-178` | `P12-08` | 7 | `816x768` | 0 | Đạt |
| `IOS-SHEET-179` | `P12-09` | 10 | `816x1007` | 0 | Đạt |
| `IOS-SHEET-180` | `P12-10` | 7 | `816x798` | 0 | Đạt |
| `IOS-SHEET-181` | `P12-11` | 10 | `816x1106` | 0 | Đạt |
| `IOS-SHEET-182` | `PU-01` | 9 | `816x1019` | 0 | Đạt |
| `IOS-SHEET-183` | `PU-02` | 10 | `816x1135` | 0 | Đạt |
| `IOS-SHEET-184` | `PU-03` | 8 | `816x938` | 0 | Đạt |
| `IOS-SHEET-185` | `PU-04` | 8 | `816x910` | 0 | Đạt |
| `IOS-SHEET-186` | `PU-05` | 9 | `816x1044` | 0 | Đạt |
| `IOS-SHEET-187` | `PU-06` | 10 | `816x1113` | 0 | Đạt |
| `IOS-SHEET-188` | `PU-07` | 12 | `816x1528` | 0 | Đạt |
| `IOS-SHEET-189` | `PU-08` | 10 | `816x1051` | 0 | Đạt |
| `IOS-SHEET-190` | `PU-09` | 13 | `816x1437` | 0 | Đạt |
| `IOS-SHEET-191` | `PU-10` | 6 | `816x793` | 0 | Đạt |
| `IOS-SHEET-192` | `SX-01` | 13 | `816x1292` | 0 | Đạt |
| `IOS-SHEET-193` | `SX-02` | 11 | `816x1138` | 0 | Đạt |
| `IOS-SHEET-194` | `SX-03` | 10 | `816x1010` | 0 | Đạt |
| `IOS-SHEET-195` | `SX-04` | 13 | `816x1554` | 0 | Đạt |
| `IOS-SHEET-196` | `SX-05` | 10 | `816x1303` | 0 | Đạt |
| `IOS-SHEET-197` | `SX-06` | 11 | `816x1403` | 0 | Đạt |
| `IOS-SHEET-198` | `SX-07` | 14 | `816x1813` | 0 | Đạt |
| `IOS-SHEET-199` | `SX-08` | 8 | `816x829` | 0 | Đạt |
| `IOS-SHEET-200` | `SX-09` | 7 | `816x708` | 0 | Đạt |
| `IOS-SHEET-201` | `SX-10` | 14 | `816x1392` | 0 | Đạt |
| `IOS-SHEET-202` | `SX-11` | 12 | `816x1306` | 0 | Đạt |
| `IOS-SHEET-203` | `SX-12` | 11 | `816x1244` | 0 | Đạt |
| `IOS-SHEET-204` | `SX-13` | 13 | `816x1358` | 0 | Đạt |
| `IOS-SHEET-205` | `SX-14` | 10 | `816x987` | 0 | Đạt |
| `IOS-SHEET-206` | `SX-15` | 6 | `816x639` | 0 | Đạt |
| `IOS-SHEET-207` | `SX-16` | 7 | `816x914` | 0 | Đạt |
| `IOS-SHEET-208` | `SX-17` | 12 | `816x1174` | 0 | Đạt |
| `IOS-SHEET-209` | `SX-18` | 9 | `816x1146` | 0 | Đạt |
| `IOS-SHEET-210` | `SX-19` | 13 | `816x1315` | 0 | Đạt |
| `IOS-SHEET-211` | `SX-20` | 8 | `816x868` | 0 | Đạt |
| `IOS-SHEET-212` | `SX-21` | 11 | `816x1082` | 0 | Đạt |
| `IOS-SHEET-213` | `SX-22` | 8 | `816x801` | 0 | Đạt |
| `IOS-SHEET-214` | `SX-23` | 10 | `816x1013` | 0 | Đạt |
| `IOS-SHEET-215` | `SX-24` | 10 | `816x1078` | 0 | Đạt |
| `IOS-SHEET-216` | `SX-25` | 6 | `816x682` | 0 | Đạt |
| `IOS-SHEET-217` | `SX-26` | 7 | `816x730` | 0 | Đạt |
| `IOS-SHEET-218` | `SX-27` | 8 | `816x842` | 0 | Đạt |
| `IOS-SHEET-219` | `SX-28` | 10 | `816x994` | 0 | Đạt |
| `IOS-SHEET-220` | `SX-29` | 5 | `816x635` | 0 | Đạt |
| `IOS-SHEET-221` | `SX-30` | 9 | `816x1021` | 0 | Đạt |
| `IOS-SHEET-222` | `SX-31` | 13 | `816x1322` | 0 | Đạt |
| `IOS-SHEET-223` | `SX-32` | 6 | `816x660` | 0 | Đạt |
| `IOS-SHEET-224` | `SX-33` | 9 | `816x912` | 0 | Đạt |
| `IOS-SHEET-225` | `SX-34` | 14 | `816x1374` | 0 | Đạt |
| `IOS-SHEET-226` | `repo-sample` | 2 | `816x242` | 0 | Đạt |

## Hiệu năng (đặc tả mục 9, AC-5 của QA)

iOS đã đo; Android HOÃN (P2-D-152, UNI-2986).

iOS trên `8c0a5d21` (`ios-ui-test`, iPhone 17 iOS 26.5):

| Phép đo | Số đo | Ngưỡng | Kết luận |
| --- | --- | --- | --- |
| Mở phần 50 câu | trung vị 1,537 s; `XCTClockMetric` trung bình 1,508 s | ≤ 2 s | Đạt |
| Chọn phương án khi mạng chậm 3 s | hiện đã chọn sau 0,470 s, lời gọi lưu chưa trả về | hiện trước khi lưu trả về | Đạt |
| Cuộn tờ đề 50 câu | `Scroll_DraggingAndDeceleration` 2,607 / 2,567 / 2,566 s | ≤ 5% khung chậm | Đo được, có giới hạn nền tảng (P2-D-78): simulator không cho tỉ lệ khung chậm |
| Cuộn danh mục 60 thẻ | — | — | Không áp dụng (P2-D-133) |
| Ma trận kích thước, cỡ chữ | ảnh chụp trong bộ unit/UI iOS | không tràn, không cắt | Đạt (ios-unit-test, ios-ui-test xanh) |

Android: chưa đo, hoãn theo quyết định người yêu cầu P2-D-152, theo dõi ở UNI-2986. Lượt đo 09:14–09:18 bị loại do môi trường (mốc app Cài đặt 25,34% và 6,69%, vượt mức 5% của P2-D-77).
