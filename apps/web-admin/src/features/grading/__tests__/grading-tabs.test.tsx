import { notify } from "@thi360/ui";
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { fakeApi, ok, withRealApi } from "@/test/fake-api";
import { GradingLayoutView } from "../components/grading-layout-view";
import { GRADING_TABS, gradingTabFromPathname } from "../grading-tabs";
import { makeSession, renderGradingUi } from "./grading-fixtures";

const pathnameMock = vi.hoisted(() => ({ value: "/grading" }));
vi.mock("next/navigation", () => ({
  usePathname: () => pathnameMock.value,
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  useSearchParams: () => new URLSearchParams(),
}));

vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});

withRealApi();

describe("AC-4: GradingLayoutView phân quyền tab và nút Cài đặt theo GRADING.VIEW / MODIFY / MANAGE", () => {
  it("GRADING_TABS không còn tab settings và /grading/settings không khớp tab nào", () => {
    expect(GRADING_TABS.map((tab) => tab.key)).toEqual(["queue", "approvals", "appeals", "stats"]);
    expect(gradingTabFromPathname("/grading/settings")).toBeNull();
  });

  it("phiên chỉ có GRADING.VIEW + GRADING.MODIFY thấy tab Hàng chờ, không thấy tab quản lý hay nút Cài đặt", async () => {
    pathnameMock.value = "/grading";
    renderGradingUi(
      <GradingLayoutView>
        <div>Queue body</div>
      </GradingLayoutView>,
      { session: makeSession({ permissions: ["GRADING.VIEW", "GRADING.MODIFY"] }) },
    );

    expect(await screen.findByRole("link", { name: "Hàng chờ" })).toHaveAttribute(
      "aria-current",
      "page",
    );
    expect(screen.queryByRole("link", { name: "Chờ duyệt" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Phúc khảo" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Thống kê" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Cài đặt" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Cài đặt" })).not.toBeInTheDocument();
    expect(screen.getByText("Queue body")).toBeInTheDocument();
  });

  it("phiên chỉ có GRADING.MODIFY (không VIEW, không MANAGE) vẫn vào được Hàng chờ và không thấy nút Cài đặt", async () => {
    pathnameMock.value = "/grading";
    renderGradingUi(
      <GradingLayoutView>
        <div>Modify-only queue</div>
      </GradingLayoutView>,
      { session: makeSession({ permissions: ["GRADING.MODIFY"] }) },
    );

    expect(await screen.findByText("Modify-only queue")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Hàng chờ" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Chờ duyệt" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Phúc khảo" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Thống kê" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Cài đặt" })).not.toBeInTheDocument();
  });

  it("phiên không có GRADING.MANAGE mở trực tiếp /grading/stats, /grading/approvals, /grading/appeals bị chặn 403", async () => {
    for (const path of ["/grading/stats", "/grading/approvals", "/grading/appeals"]) {
      pathnameMock.value = path;
      const { unmount } = renderGradingUi(
        <GradingLayoutView>
          <div>Secret manage body</div>
        </GradingLayoutView>,
        { session: makeSession({ permissions: ["GRADING.VIEW", "GRADING.MODIFY"] }) },
      );

      expect(await screen.findByText("Bạn không có quyền vào trang này")).toBeInTheDocument();
      expect(screen.queryByText("Secret manage body")).not.toBeInTheDocument();
      unmount();
    }
  });

  it("phiên có GRADING.MANAGE hoặc super admin (MASTER) thấy 4 tab và nút Cài đặt ở đầu trang", async () => {
    pathnameMock.value = "/grading/approvals";
    const { unmount } = renderGradingUi(
      <GradingLayoutView>
        <div>Approvals body</div>
      </GradingLayoutView>,
      { session: makeSession({ permissions: ["GRADING.MANAGE"] }) },
    );

    expect(await screen.findByRole("link", { name: "Hàng chờ" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Chờ duyệt" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "Phúc khảo" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Thống kê" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Cài đặt" })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cài đặt" })).toBeInTheDocument();
    expect(screen.getByText("Approvals body")).toBeInTheDocument();
    unmount();

    pathnameMock.value = "/grading/appeals";
    renderGradingUi(
      <GradingLayoutView>
        <div>Appeals body</div>
      </GradingLayoutView>,
      { session: makeSession({ realm: "MASTER", permissions: [] }) },
    );
    expect(await screen.findByRole("link", { name: "Phúc khảo" })).toHaveAttribute(
      "aria-current",
      "page",
    );
    expect(screen.queryByRole("link", { name: "Cài đặt" })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cài đặt" })).toBeInTheDocument();
    expect(screen.getByText("Appeals body")).toBeInTheDocument();
  });

  it("bấm nút Cài đặt mở modal, lưu thành công đóng modal + toast, Hủy/Esc không lưu và trả focus về nút", async () => {
    const putBodies: Array<Record<string, unknown>> = [];
    let currentSettings = { defaultWorkingDays: 3, version: 5 };
    fakeApi.get("/api/v1/admin/grading/settings", () => ok(currentSettings));
    fakeApi.put("/api/v1/admin/grading/settings", (call) => {
      const body = (call.options?.body ?? {}) as Record<string, unknown>;
      putBodies.push(body);
      currentSettings = {
        defaultWorkingDays: Number(body.defaultWorkingDays),
        version: currentSettings.version + 1,
      };
      return ok(currentSettings);
    });

    const toastSpy = vi.spyOn(notify, "success").mockReturnValue("");
    const user = userEvent.setup();
    pathnameMock.value = "/grading";

    renderGradingUi(
      <GradingLayoutView>
        <div>Queue body</div>
      </GradingLayoutView>,
      { session: makeSession({ permissions: ["GRADING.MANAGE"] }) },
    );

    const settingsBtn = await screen.findByRole("button", { name: "Cài đặt" });
    // Chưa mở modal thì chưa gọi API cài đặt.
    expect(fakeApi.calls.some((call) => call.path === "/api/v1/admin/grading/settings")).toBe(false);

    // 1. Mở modal, sửa nháp rồi bấm Hủy: không gửi PUT, đóng modal, focus trả về nút Cài đặt.
    await user.click(settingsBtn);
    const dialog1 = await screen.findByRole("dialog", { name: "Hạn chấm tự luận mặc định" });
    const input1 = await within(dialog1).findByLabelText("Số ngày làm việc mặc định");
    expect(input1).toHaveValue("3");
    await user.clear(input1);
    await user.type(input1, "12");
    await user.click(within(dialog1).getByRole("button", { name: "Hủy" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(putBodies).toHaveLength(0);
    await waitFor(() => expect(settingsBtn).toHaveFocus());

    // 2. Mở lại modal: giá trị nháp trước đó đã bỏ, nhấn Esc cũng không lưu và trả focus về nút.
    await user.click(settingsBtn);
    const dialog2 = await screen.findByRole("dialog", { name: "Hạn chấm tự luận mặc định" });
    const input2 = await within(dialog2).findByLabelText("Số ngày làm việc mặc định");
    expect(input2).toHaveValue("3");
    await user.clear(input2);
    await user.type(input2, "15");
    await user.keyboard("{Escape}");
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(putBodies).toHaveLength(0);
    await waitFor(() => expect(settingsBtn).toHaveFocus());

    // 3. Mở lại modal và lưu thành công: gửi PUT kèm version, đóng modal, bắn toast và trả focus về nút.
    await user.click(settingsBtn);
    const dialog3 = await screen.findByRole("dialog", { name: "Hạn chấm tự luận mặc định" });
    const input3 = await within(dialog3).findByLabelText("Số ngày làm việc mặc định");
    expect(input3).toHaveValue("3");
    await user.clear(input3);
    await user.type(input3, "5");
    await user.click(within(dialog3).getByRole("button", { name: "Lưu cài đặt" }));

    await waitFor(() => expect(putBodies).toEqual([{ defaultWorkingDays: 5, version: 5 }]));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(toastSpy).toHaveBeenCalledWith("Đã lưu cài đặt hạn chấm tự luận.");
    await waitFor(() => expect(settingsBtn).toHaveFocus());

    toastSpy.mockRestore();
  });

  it("hiển thị đúng chuỗi tiếng Anh cho nút và modal Cài đặt", async () => {
    fakeApi.get("/api/v1/admin/grading/settings", ok({ defaultWorkingDays: 4, version: 2 }));
    const user = userEvent.setup();
    pathnameMock.value = "/grading";

    renderGradingUi(
      <GradingLayoutView>
        <div>Queue body</div>
      </GradingLayoutView>,
      { locale: "en", session: makeSession({ permissions: ["GRADING.MANAGE"] }) },
    );

    const settingsBtn = await screen.findByRole("button", { name: "Settings" });
    expect(screen.queryByRole("link", { name: "Settings" })).not.toBeInTheDocument();
    await user.click(settingsBtn);

    const dialog = await screen.findByRole("dialog", { name: "Default essay grading deadline" });
    expect(await within(dialog).findByLabelText("Default working days")).toHaveValue("4");
    expect(within(dialog).getByRole("button", { name: "Cancel" })).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "Save settings" })).toBeInTheDocument();
  });
});
