import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";
import { GraderPicker } from "../components/grader-picker";
import { GradingItemView } from "../components/grading-item-view";
import {
  EXAM_KIND_CATALOG_FIXTURES,
  GRADER_1_ID,
  GRADER_2_ID,
  ITEM_1_ID,
  makeDetail,
  makeEssayGrade,
  makeSession,
  renderGradingUi,
} from "./grading-fixtures";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => `/grading/${ITEM_1_ID}`,
  useSearchParams: () => new URLSearchParams(window.location.search),
}));
vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});

withRealApi();

beforeEach(() => {
  fakeApi.get("/api/v1/catalog/options", ok(EXAM_KIND_CATALOG_FIXTURES));
});

describe("AC-5: GraderPicker tìm người chấm qua GET /grading/graders?q=", () => {
  it("gõ 'nguyen' gọi graders?q=nguyen, hiện họ tên + email và không hiện UUID", async () => {
    const queries: Array<Record<string, unknown>> = [];
    fakeApi.get("/api/v1/admin/grading/graders", (call) => {
      const q = ((call.options?.params as { query?: Record<string, unknown> })?.query ?? {});
      queries.push(q);
      if (q.q === "nguyen") {
        return ok([
          {
            userId: GRADER_2_ID,
            fullName: "Nguyễn Minh Anh",
            email: "minhanh@thi360.test",
          },
        ]);
      }
      return ok([]);
    });

    const onChange = vi.fn();
    const user = userEvent.setup();
    renderGradingUi(<GraderPicker value={null} onChange={onChange} />);

    await user.click(screen.getByRole("combobox", { name: "Chọn người chấm" }));
    const search = screen.getByRole("searchbox", { name: "Tìm người chấm theo họ tên hoặc email" });
    await user.type(search, "nguyen");

    const option = await screen.findByRole("option", { name: /Nguyễn Minh Anh/ });
    expect(option).toHaveTextContent("Nguyễn Minh Anh");
    expect(option).toHaveTextContent("minhanh@thi360.test");
    expect(option).not.toHaveTextContent(GRADER_2_ID);
    expect(queries.some((q) => q.q === "nguyen")).toBe(true);

    await user.click(option);
    expect(onChange).toHaveBeenCalledWith({
      userId: GRADER_2_ID,
      fullName: "Nguyễn Minh Anh",
      email: "minhanh@thi360.test",
    });
  });
});

describe("AC-12: changeDue gửi assignment.version và xử lý 409 VERSION_CONFLICT", () => {
  it("changeDue: gửi version từ assignment.version (không lấy activeGrade.version), 409 báo thân thiện song ngữ và tải lại chi tiết", async () => {
    let detailCalls = 0;
    const dueBodies: Array<Record<string, unknown>> = [];

    fakeApi.get("/api/v1/admin/grading/items/{itemId}", () => {
      detailCalls += 1;
      return ok(
        makeDetail({
          state: "IN_PROGRESS",
          activeGrade: makeEssayGrade({ graderId: GRADER_1_ID, version: 2 }),
          assignment: {
            assignee: { fullName: "Nguyễn Minh Anh", email: "minhanh@thi360.test" },
            dueAt: "2026-11-25T10:00:00Z",
            overdue: false,
            round: "FIRST",
            version: detailCalls === 1 ? 7 : 8,
          },
        }),
      );
    });
    fakeApi.put("/api/v1/admin/grading/items/{itemId}/due", (call) => {
      const body = (call.options?.body ?? {}) as Record<string, unknown>;
      dueBodies.push(body);
      if (dueBodies.length === 1) {
        return fail(409, { code: "VERSION_CONFLICT", message: "Stale version" });
      }
      return ok({
        dueAt: String(body.dueAt),
        overdue: false,
        version: 9,
      });
    });

    const user = userEvent.setup();
    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />, {
      locale: "en",
      session: makeSession({
        permissions: ["GRADING.VIEW", "GRADING.MODIFY", "GRADING.MANAGE"],
      }),
    });

    const assignCard = await screen.findByTestId("grading-assignment-card");
    await user.click(within(assignCard).getByRole("button", { name: "Change deadline" }));

    const dialog = await screen.findByRole("dialog", { name: "Change grading deadline" });
    const dueInput = within(dialog).getByLabelText("New deadline");
    await user.clear(dueInput);
    await user.type(dueInput, "28/11/2026 14:30");

    // Lần 1: gửi assignment.version = 7 (không phải activeGrade.version = 2) -> 409 -> báo thân thiện & refetch
    await user.click(within(dialog).getByRole("button", { name: "Save deadline" }));

    await waitFor(() => expect(dueBodies).toHaveLength(1));
    expect(dueBodies[0]?.version).toBe(7);
    expect(dueBodies[0]?.dueAt).toBe("2026-11-28T07:30:00.000Z");

    expect(
      await within(dialog).findByText(
        "This grade was updated elsewhere. Latest data has been reloaded.",
      ),
    ).toBeInTheDocument();
    expect(dialog).not.toHaveTextContent("VERSION_CONFLICT");
    await waitFor(() => expect(detailCalls).toBe(2));

    // Lần 2: sau khi tải lại chi tiết, dùng assignment.version = 8 -> thành công
    await user.click(within(dialog).getByRole("button", { name: "Save deadline" }));
    await waitFor(() => expect(dueBodies).toHaveLength(2));
    expect(dueBodies[1]?.version).toBe(8);
  });

  it("R1-6: mở hộp thoại phân công trên câu đã giao hiện rõ người đang được giao", async () => {
    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          state: "IN_PROGRESS",
          activeGrade: makeEssayGrade({ graderId: GRADER_1_ID, version: 1 }),
          assignment: {
            assignee: { fullName: "Nguyễn Minh Anh", email: "minhanh@thi360.test" },
            dueAt: "2026-11-25T10:00:00Z",
            overdue: false,
            round: "FIRST",
            version: 3,
          },
        }),
      ),
    );

    const user = userEvent.setup();
    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />, {
      session: makeSession({
        permissions: ["GRADING.VIEW", "GRADING.MODIFY", "GRADING.MANAGE"],
      }),
    });

    const assignCard = await screen.findByTestId("grading-assignment-card");
    await user.click(within(assignCard).getByRole("button", { name: "Phân công" }));

    const dialog = await screen.findByRole("dialog", { name: "Phân công người chấm" });
    expect(dialog).toHaveTextContent("Đang giao cho Nguyễn Minh Anh (minhanh@thi360.test)");
  });
});
