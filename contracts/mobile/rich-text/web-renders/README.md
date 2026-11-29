# Ảnh tham chiếu công thức của web (`web-renders`)

Thư mục này chứa ảnh PNG tham chiếu của web cho mọi dòng `block` có `katexRenders = true` và có `sheetKey` trong `contracts/mobile/rich-text/formulas.json` (225 mã nhóm của danh mục và tờ `repo-sample`, tổng 226 thư mục con).

## Môi trường chụp

- **Máy chụp:** máy chính (Windows).
- **Trình duyệt:** Chromium đi kèm Playwright, project `chromium` dùng cấu hình `"Desktop Chrome"` (`e2e/formula-sheets.config.ts`).
- **Thông số hiển thị:** tỉ lệ điểm ảnh `1` (`deviceScaleFactor: 1`), bề rộng khối công thức `390px`, chế độ sáng (nền `#ffffff`, chữ `#11181c` theo `DESIGN.md`), trang tờ ảnh nạp cùng CSS với web: `katex.min.css` của gói `katex` trong `packages/ui` và `packages/ui/src/rich-text/math-render.css` (nét đậm của dấu điện tích ion, UNI-2878, UNI-2901).
- **Phông dự phòng:** các ký tự không có trong bộ phông KaTeX (ví dụ chữ tiếng Việt trong `\text{…}`) do trình duyệt lấy từ phông dự phòng của hệ điều hành Windows tại máy chụp.

## Lệnh chụp lại (Plan A5)

1. Sinh lại `web-renders/manifest.json`, `contracts/mobile/rich-text/charge-sign-cases.json`, 226 trang HTML tờ ảnh (nằm trong `e2e/test-results/formula-sheets/html/`, không commit) và trang khung đo nét đậm `e2e/test-results/formula-sheets/charge-sign-frame.html`:

```bash
RICH_TEXT_REFERENCE_SHEETS=1 pnpm --filter @thi360/ui test src/rich-text/__tests__/reference-set.test.ts
```

2. Chụp lại toàn bộ ảnh PNG bằng Playwright (không cần backend); lệnh này chạy cả `charge-sign.spec.ts` trên trang khung:

```bash
pnpm --filter @thi360/e2e exec playwright test -c formula-sheets.config.ts
```

## Quy tắc chụp lại

Chỉ chụp lại khi `docs/specs/fixtures/formula-catalogue.json`, các mẫu công thức có sẵn trong repo, phiên bản `katex` của `packages/ui`, `packages/ui/src/rich-text/math-render.ts` hoặc `packages/ui/src/rich-text/math-render.css` thay đổi. Khi đó các phép kiểm trùng danh mục (`matchesCatalogue`), ghim phiên bản KaTeX (`katexVersionPinned`) hoặc mã băm HTML (`webRendersHashCurrent`) báo đỏ. Riêng `math-render.css` không đổi HTML nên không phép kiểm nào báo: người sửa tệp này tự chụp lại; không so từng điểm ảnh giữa các máy hoặc sau khi hệ điều hành / Chromium đổi phông dự phòng.

## Ca dấu điện tích (`charge-sign-cases.json`)

`contracts/mobile/rich-text/charge-sign-cases.json` cho hai app biết dấu `+`/`−` nào web tô đậm (UNI-2901). Tệp do `collectChargeSignCases()` (`packages/ui/src/rich-text/__tests__/reference-set/charge-sign-cases.ts`) sinh bằng chính `renderMath` của web, ở bước 1 của lệnh chụp lại; `math-charge-sign.test.ts` báo đỏ khi tệp lệch cài đặt web.

- Phạm vi: mọi mục dựng được có `\ce` của `formulas.json` (`id` = `F-<chỉ số của mục>`, cả dạng cùng dòng) và mọi công thức của bảng R-1 trong `docs/specs/2026-11-29-dau-dien-tich-dam.md` (`id` = `R1-<dòng>-<n>`, dạng cùng dòng).
- `glyphs`: mọi ký tự thấy được của công thức theo thứ tự duyệt cây `.katex-html` theo chiều sâu; bỏ nút nằm trong phantom (chữ trong suốt), khoảng trắng và U+200B.
- `signs`: mọi glyph `+` và `−` (U+2212) thấy được, kể cả dấu cộng của phương trình, dấu liên kết và dấu nằm giữa chữ của `\text{…}`. `bold` là lớp `math-charge-sign` của web; `glyphIndex` là vị trí của dấu trong `glyphs`, tính theo code point Unicode (kho hiện không có ký tự ngoài BMP hay dấu kết hợp, nên trùng chỉ số UTF-16 và grapheme); `script` là hàng của dấu trong cặp chỉ số trên/dưới gần nhất (`main` nếu không có); `size` theo lớp `sizeN` trong cùng của KaTeX (`size6` trở lên `text`, `size3`–`size5` `script`, `size1`–`size2` `scriptscript`); `inArrowLabel` là nhãn trên hoặc dưới gần nhất của mũi tên bao dấu.
- Thứ tự cây có chỗ khác thứ tự trên màn hình: chỉ số dưới đứng trước chỉ số trên trong cùng một cặp (`^{227}_{90}Th` cho `90227Th`), nhãn trên của mũi tên đứng trước nhãn dưới, mẫu số của phân số đứng trước tử số (`\frac{\ce{H+}}{2}` cho `2H+`), phần dưới của `\overset` đứng trước phần trên.
