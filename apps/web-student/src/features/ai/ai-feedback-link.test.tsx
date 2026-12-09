import { screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import * as myExams from "@/features/my-exams/api";
import * as session from "@/features/session/api";
import * as supportSubmission from "@/features/support/submission";
import { SupportWorkspace } from "@/features/support/workspace";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import { AiFeedbackLink, buildAiFeedbackHref } from "./ai-feedback-link";

const OUTPUT_ID = "a1b2c3d4-e5f6-4a7b-8c9d-0123456789ab";

let mockSearchParams = new URLSearchParams();

vi.mock("next/navigation", () => ({
  usePathname: () => "/account/support/new",
  useRouter: () => ({ replace: vi.fn(), push: vi.fn() }),
  useSearchParams: () => mockSearchParams,
}));

describe("AiFeedbackLink", () => {
  afterEach(() => {
    vi.restoreAllMocks();
    sessionStorage.clear();
    mockSearchParams = new URLSearchParams();
  });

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

  it("AC-3: mở /account/support/new?kind=AI&source=... khởi tạo form hỗ trợ với loại AI và đúng id bản", async () => {
    const href = buildAiFeedbackHref(OUTPUT_ID, "/history");
    mockSearchParams = new URL(href, "https://local.invalid").searchParams;
    document.cookie = "thi360_xsrf=ai-support-token; path=/";

    const api = supportSubmission.supportApi("ai-support-token");
    vi.spyOn(session, "loadOptionalSession").mockResolvedValue(STUDENT_SESSION);
    vi.spyOn(myExams, "loadMyExams").mockResolvedValue({ items: [] });
    vi.spyOn(api, "getMySupportIntakeState").mockResolvedValue({ intakeAllowed: true });
    vi.spyOn(api, "listMySupportSources").mockImplementation(async (kind) =>
      kind === "AI" ? [{ kind: "AI", id: OUTPUT_ID }] : [],
    );
    vi.spyOn(supportSubmission, "supportApi").mockReturnValue(api);

    renderWithProviders(<SupportWorkspace screen={{ view: "new" }} />);

    const sourceSelect = await screen.findByLabelText("Thông tin liên quan");
    await waitFor(() => {
      expect(sourceSelect).toHaveValue(OUTPUT_ID);
    });

    const categorySelect = screen.getByLabelText("Loại vấn đề", { exact: false });
    await screen.findByRole("option", { name: "Nội dung AI" });
    expect(categorySelect).toHaveValue("AI");
  });
});
