import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import {
  OpsScopeSection,
  type OpsScopeApiDeps,
  type OpsScopeView,
} from "../components/ops-scope-section";

const USER_ID = "00000000-0000-4000-8000-000000000201";

function baseScope(overrides: Partial<OpsScopeView> = {}): OpsScopeView {
  return {
    userId: USER_ID,
    targetActive: true,
    targetDeleted: false,
    supportGroups: [],
    metricGroups: [],
    manageableMetricGroups: ["COMMERCE", "EXAM_LEARNING", "AI", "SUPPORT"],
    canGrantSupportGroup: true,
    canRevokeSupportGroup: true,
    canGrantMetricGroup: true,
    canRevokeMetricGroup: true,
    ...overrides,
  };
}

function makeDeps(overrides: Partial<OpsScopeApiDeps> = {}): OpsScopeApiDeps {
  const scope = baseScope();
  return {
    getUserOpsScope: vi.fn(async () => scope),
    listGrantableSupportGroups: vi.fn(async () => []),
    grantUserOpsScope: vi.fn(async () => ({ changed: true, scope })),
    revokeUserOpsScope: vi.fn(async () => ({ changed: true, scope })),
    ...overrides,
  };
}

afterEach(() => {
  vi.restoreAllMocks();
});

describe("OpsScopeSection reason validation", () => {
  it("empty reason keeps dialog open", async () => {
    const user = userEvent.setup();
    const deps = makeDeps();

    renderWithProviders(
      <OpsScopeSection
        userId={USER_ID}
        fullName="Nguyễn Minh Khoa"
        username="khoa.nm"
        effectivePermissionCodes={["SUPPORT.VIEW", "SUPPORT.MODIFY", "REPORT.VIEW"]}
        deps={deps}
      />,
    );

    const commerceSwitch = await screen.findByRole("switch", {
      name: "Bật nhóm báo cáo Giao dịch và cấp lượt",
    });
    await user.click(commerceSwitch);

    const dialog = await screen.findByRole("dialog");
    const confirmBtn = within(dialog).getByRole("button", { name: "Bật" });
    expect(confirmBtn).toBeEnabled();

    await user.click(confirmBtn);

    expect(deps.grantUserOpsScope).not.toHaveBeenCalled();
    expect(screen.getByRole("dialog")).toBeInTheDocument();
    const reasonInput = within(dialog).getByLabelText(/Lý do/);
    expect(reasonInput).toHaveAttribute("aria-invalid", "true");
    expect(reasonInput).toHaveFocus();
    expect(within(dialog).getByText("Vui lòng nhập lý do.")).toBeInTheDocument();
  });
});
