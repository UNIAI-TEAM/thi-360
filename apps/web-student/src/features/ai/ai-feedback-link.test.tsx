import { screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { AiFeedbackLink, buildAiFeedbackHref } from "./ai-feedback-link";

const OUTPUT_ID = "a1b2c3d4-e5f6-4a7b-8c9d-0123456789ab";

describe("AiFeedbackLink", () => {
  it("AC-3: tạo liên kết mở form hỗ trợ loại AI với đúng id bản qua composeLink", () => {
    renderWithProviders(
      <AiFeedbackLink outputId={OUTPUT_ID} from="/history?kind=HSA&range=D90" />,
    );

    const link = screen.getByRole("link", { name: "Báo nội dung AI chưa đúng" });
    const href = link.getAttribute("href");
    expect(href).not.toBeNull();

    const parsed = new URL(href!, "https://local.invalid");
    expect(parsed.pathname).toBe("/account/support/new");
    expect(parsed.searchParams.get("kind")).toBe("AI");
    expect(parsed.searchParams.get("source")).toBe(OUTPUT_ID);
    expect(parsed.searchParams.get("from")).toBe("/history?kind=HSA&range=D90");
  });

  it("làm sạch địa chỉ quay lại không hợp lệ về /account/support và hỗ trợ tiếng Anh", () => {
    expect(buildAiFeedbackHref(OUTPUT_ID, "https://evil.example/phish")).toBe(
      `/account/support/new?kind=AI&source=${OUTPUT_ID}&from=%2Faccount%2Fsupport`,
    );

    renderWithProviders(<AiFeedbackLink outputId={OUTPUT_ID} />, {
      locale: "en",
      messages: en,
    });

    const link = screen.getByRole("link", { name: "Report inaccurate AI content" });
    const parsed = new URL(link.getAttribute("href")!, "https://local.invalid");
    expect(parsed.pathname).toBe("/account/support/new");
    expect(parsed.searchParams.get("kind")).toBe("AI");
    expect(parsed.searchParams.get("source")).toBe(OUTPUT_ID);
    expect(parsed.searchParams.get("from")).toBe("/account/support");
  });

  it("hỗ trợ truyền trực tiếp href", () => {
    const customHref = `/account/support/new?kind=AI&source=${OUTPUT_ID}&from=%2Fhistory`;
    renderWithProviders(<AiFeedbackLink href={customHref} />);

    expect(screen.getByRole("link", { name: "Báo nội dung AI chưa đúng" })).toHaveAttribute(
      "href",
      customHref,
    );
  });
});
