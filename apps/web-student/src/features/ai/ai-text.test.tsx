import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { AiText, parseAiTextSegments } from "./ai-text";

describe("AiText", () => {
  it("AC-2 & AC71: dựng công thức nội dòng \\(...\\) và công thức khối \\[...\\] bằng KaTeX", () => {
    const { container } = render(
      <AiText
        as="div"
        text={"Tổng n số tự nhiên đầu là \\(\\frac{n(n+1)}{2}\\). Công thức khối: \\[u_5 = 2 + 4 \\times 3 = 14\\]"}
      />,
    );

    const inlineMath = container.querySelector("span.math-inline");
    const blockMath = container.querySelector("span.math-block");
    expect(inlineMath).not.toBeNull();
    expect(blockMath).not.toBeNull();
    expect(inlineMath?.querySelector(".katex")).not.toBeNull();
    expect(blockMath?.querySelector(".katex")).not.toBeNull();
    expect(inlineMath?.textContent).toContain("n(n+1)");
    expect(blockMath?.textContent).toContain("14");
    expect(container.textContent).toContain("Tổng n số tự nhiên đầu là ");
  });

  it("AC-2 & §9: <script>, <a href>, URL và javascript: hiện như chữ thuần, không chạy và không tạo liên kết", () => {
    const payload =
      'Cảnh báo: <script>window.__xss=1</script> và <a href="https://evil.example">bấm vào</a> ' +
      "cùng https://example.com/path và javascript:alert(1) và <img src=x onerror=alert(1)> " +
      "và trong công thức \\(\\href{javascript:alert(1)}{trap}\\) cùng \\(\\href{https://evil.example}{link}\\) và \\(\\url{https://evil.example}\\).";

    const { container } = render(<AiText as="p" text={payload} />);

    expect(container.querySelector("script")).toBeNull();
    expect(container.querySelector("a")).toBeNull();
    expect(container.querySelector("img")).toBeNull();
    expect(screen.queryByRole("link")).not.toBeInTheDocument();

    expect(container.textContent).toContain("<script>window.__xss=1</script>");
    expect(container.textContent).toContain('<a href="https://evil.example">bấm vào</a>');
    expect(container.textContent).toContain("https://example.com/path");
    expect(container.textContent).toContain("javascript:alert(1)");
    expect(container.textContent).toContain("<img src=x onerror=alert(1)>");
    expect((window as unknown as Record<string, unknown>).__xss).toBeUndefined();
  });

  it("giữ nguyên văn bản khi công thức lỗi cú pháp, không đóng ngoặc hoặc đổi nội dung giữa các lần render", () => {
    const { container, rerender } = render(<AiText text={"Chưa đóng \\(x + 1"} />);
    expect(container.querySelector(".katex")).toBeNull();
    expect(container.textContent).toBe("Chưa đóng \\(x + 1");

    rerender(<AiText text={"Lỗi công thức \\(\\frac{1\\)"} />);
    const errored = container.querySelector("span.math-inline.math-error");
    expect(errored).not.toBeNull();
    expect(errored?.textContent).toBe("\\(\\frac{1\\)");

    rerender(<AiText text={"Sau cập nhật \\(x^2 + 1\\)"} />);
    expect(container.querySelector(".math-inline .katex")).not.toBeNull();
    expect(container.textContent).toContain("Sau cập nhật ");

    rerender(<AiText as="p" text={"Sau cập nhật \\(x^2 + 1\\)"} />);
    expect(container.querySelector("p .math-inline .katex")).not.toBeNull();
  });

  it("parseAiTextSegments tách đúng thứ tự văn bản và công thức", () => {
    expect(parseAiTextSegments("A \\(x\\) B \\[y\\] C")).toEqual([
      { kind: "text", value: "A " },
      { kind: "math", latex: "x", displayMode: false, raw: "\\(x\\)" },
      { kind: "text", value: " B " },
      { kind: "math", latex: "y", displayMode: true, raw: "\\[y\\]" },
      { kind: "text", value: " C" },
    ]);
  });
});
