import { readFileSync } from "node:fs";
import { render } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { normalizeLatex, renderMath } from "../math-render";
import { RichTextView } from "../rich-text-view";

/**
 * UNI-3065: LaTeX của câu nhập hàng loạt (bộ chuyển MathML → LaTeX ngoài hệ thống) mà KaTeX không đọc được. Mẫu lấy
 * nguyên văn từ dữ liệu demo (CH-001056, CH-000777, CH-001266, CH-001580).
 */
const REAL_SAMPLES = [
  "f ' ' \\left(x\\right) = 2 cos x - x sin x",
  "y ' ' = f ' ' \\left(x\\right) = \\left(sin x + x cos x\\right) ' = 2 cos x - x sin x",
  "\\left(f^{'} \\left(x\\right)\\right)^{2} + f \\left(x\\right) \\cdot f^{' '} \\left(x\\right) = 20 x^{4}",
  "B r^{-} : \\overset{\u0304}{v} = - \\frac{1}{5} . \\frac{\\Delta C_{B r^{-}}}{\\Delta t}",
  "\\overset{\u0304}{g} = \\frac{\\overset{\u0304}{g}_{1} + \\overset{\u0304}{g}_{2}}{2}",
];

describe("normalizeLatex", () => {
  it("nối dấu phẩy trên bị tách bằng khoảng trắng", () => {
    expect(normalizeLatex("f ' ' \\left(x\\right)")).toBe("f '' \\left(x\\right)");
    expect(normalizeLatex("f^{' ' '}")).toBe("f^{'''}");
    // Một dấu phẩy trên đứng riêng giữ nguyên.
    expect(normalizeLatex("\\left(x sin x - 3\\right) ' = 1")).toBe("\\left(x sin x - 3\\right) ' = 1");
  });

  it("đổi \\overset có dấu nhấn tổ hợp sang lệnh dấu nhấn", () => {
    expect(normalizeLatex("\\overset{\u0304}{v}")).toBe("\\bar{v}");
    expect(normalizeLatex("\\overset{\u20d7}{AB}")).toBe("\\vec{AB}");
    expect(normalizeLatex("\\overset{\\rightarrow}{C P}")).toBe("\\overset{\\rightarrow}{C P}");
  });

  it("không đổi LaTeX đã đúng", () => {
    expect(normalizeLatex("y'' = \\frac{1}{2}")).toBe("y'' = \\frac{1}{2}");
  });
});

describe("renderMath với dữ liệu nhập hàng loạt", () => {
  it.each(REAL_SAMPLES)("dựng được, không ra khung lỗi: %s", (latex) => {
    const host = document.createElement("div");
    host.innerHTML = `<span class="math-inline">\\(${latex}\\)</span>`;
    document.body.append(host);
    renderMath(host);
    const span = host.querySelector("span.math-inline")!;
    expect(span.classList.contains("math-error")).toBe(false);
    expect(span.querySelector(".katex")).toBeTruthy();
    // LaTeX gốc giữ nguyên trong data-latex: chỉ sửa lúc dựng.
    expect(span.getAttribute("data-latex")).toBe(latex);
    host.remove();
  });

  it("phương án Trắc nghiệm của câu 2 (CH-001056) hiện công thức thay vì chip lỗi", () => {
    // HTML ghép bằng biểu thức để bộ mẫu tham chiếu của app (reference-set) không gom mẫu này vào hợp đồng công thức.
    const { container } = render(<RichTextView html={`<span class="math-inline">\\(${REAL_SAMPLES[0]}\\)</span>`} />);
    expect(container.querySelector(".math-error")).toBeNull();
    expect(container.querySelector(".katex")).toBeTruthy();
  });
});

describe("ảnh trong dòng chữ (công thức dạng ảnh, CH-001476 / CH-001506)", () => {
  const css = readFileSync("src/rich-text/rich-text.css", "utf8").replace(/\/\*[\s\S]*?\*\//g, "");
  const tokensCss = readFileSync("src/styles/tokens.css", "utf8");
  const rule = (selector: string) => {
    const start = css.indexOf(`${selector} {`);
    expect(start, `thiếu luật ${selector}`).toBeGreaterThanOrEqual(0);
    return css.slice(start, css.indexOf("}", start));
  };

  it("ảnh nằm trong dòng, canh giữa với chữ (ghi đè img { display: block } của preflight)", () => {
    const img = rule(".rich-text-body img");
    expect(img).toMatch(/display:\s*inline;/);
    expect(img).toMatch(/vertical-align:\s*middle;/);
    // Hình có chú thích vẫn là khối riêng.
    expect(rule(".rich-text-body figure.image img")).toMatch(/display:\s*block;/);
  });

  it("nền tương phản theo data-ink dùng token plate sáng/tối, khớp cả ảnh con trực tiếp của .rich-text-body", () => {
    const darkBlock = css.slice(css.indexOf('[data-theme="dark"] .rich-text-body > img:not([data-ink])'));
    expect(darkBlock).toContain('[data-theme="dark"] .rich-text-body > img:not([data-ink])');
    expect(darkBlock).toContain('[data-theme="dark"] .rich-text-body :not(figure) > img:not([data-ink])');
    expect(darkBlock).toContain('[data-theme="dark"] .rich-text-body img[data-ink="dark"]');
    expect(darkBlock).toContain('[data-theme="dark"] .rich-text-body img[data-ink="mixed"]');
    expect(darkBlock.slice(0, darkBlock.indexOf("}"))).toContain("var(--color-image-plate)");

    const lightInk = rule('.rich-text-body img[data-ink="light"]');
    expect(lightInk).toContain("var(--color-image-plate-dark)");

    const lightInkOnDark = rule('[data-theme="dark"] .rich-text-body img[data-ink="light"]');
    expect(lightInkOnDark).toMatch(/background:\s*transparent;/);

    expect(css).not.toMatch(/#[0-9a-f]{3,8}\b/i);
    expect(tokensCss.match(/--color-image-plate:/g)).toHaveLength(1);
    expect(tokensCss.match(/--color-image-plate-dark:/g)).toHaveLength(1);
  });
});
