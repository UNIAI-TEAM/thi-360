import { QueryClient } from "@tanstack/react-query";
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { SessionProvider } from "@/features/session/session-provider";
import { TEST_ADMIN_SESSION } from "@/test/fixtures";
import { renderWithProviders } from "@/test/render";
import { USERS_QUERY_KEYS, type UserDetail } from "../api";
import type { OpsScopeApiDeps, OpsScopeView } from "../components/ops-scope-section";
import { UserRolesPermissionsPlaceholder } from "../components/user-roles-permissions-placeholder";

const USER_ID = "00000000-0000-4000-8000-000000000301";
const INTAKE_ID = "d15691d1-54c0-42b9-a3e8-dc44167a0d95";

const DELETED_USER: UserDetail = {
  id: USER_ID,
  code: "U000301",
  username: "long.dv",
  fullName: "Đinh Văn Long",
  email: "long.dv@example.com",
  source: "ADMIN_CREATED",
  status: "INACTIVE",
  mustChangePassword: false,
  roles: [{ id: "r-ops", code: "OPERATIONS", name: "Vận hành / CSKH", access: "MANAGE" }],
  version: 2,
  createdAt: "2026-11-10T08:00:00Z",
  updatedAt: "2026-12-11T02:00:00Z",
  deletedAt: "2026-12-11T02:00:00Z",
  deleteReason: "Hết hợp đồng",
};

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("UserRolesPermissionsPlaceholder for soft-deleted account (AC-3)", () => {
  it("mounts OpsScopeSection in revoke-only mode below deleted roles summary without calling RBAC endpoints", async () => {
    const user = userEvent.setup();
    const fetchMock = vi.fn<(input: RequestInfo | URL) => Promise<Response>>(
      async () => new Response(JSON.stringify({}), { status: 404 }),
    );
    vi.stubGlobal("fetch", fetchMock);

    const deletedScope: OpsScopeView = {
      userId: USER_ID,
      targetActive: false,
      targetDeleted: true,
      supportGroups: [
        {
          id: INTAKE_ID,
          nameVi: "Tiếp nhận chung",
          nameEn: "General intake",
          active: true,
          intake: true,
          canRevoke: true,
        },
      ],
      metricGroups: ["SUPPORT"],
      manageableMetricGroups: ["COMMERCE", "EXAM_LEARNING", "AI", "SUPPORT"],
      canGrantSupportGroup: false,
      canRevokeSupportGroup: true,
      canGrantMetricGroup: false,
      canRevokeMetricGroup: true,
    };

    const revokeMock = vi.fn<OpsScopeApiDeps["revokeUserOpsScope"]>(async () => ({
      changed: true,
      scope: { ...deletedScope, supportGroups: [] },
    }));

    const opsScopeDeps: OpsScopeApiDeps = {
      getUserOpsScope: vi.fn(async () => deletedScope),
      listGrantableSupportGroups: vi.fn(async () => []),
      grantUserOpsScope: vi.fn(),
      revokeUserOpsScope: revokeMock,
    };

    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    queryClient.setQueryData(USERS_QUERY_KEYS.detail(USER_ID), DELETED_USER);

    renderWithProviders(
      <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
        <UserRolesPermissionsPlaceholder
          userId={USER_ID}
          roles={DELETED_USER.roles}
          opsScopeDeps={opsScopeDeps}
        />
      </SessionProvider>,
      { client: queryClient },
    );

    expect(await screen.findByText("Phạm vi vận hành")).toBeInTheDocument();
    expect(
      screen.getByText(
        "Tài khoản này đã bị xóa. Bạn chỉ có thể gỡ người này khỏi nhóm hỗ trợ hoặc tắt nhóm báo cáo.",
      ),
    ).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thêm nhóm" })).toBeDisabled();
    expect(
      screen.getByRole("switch", { name: "Bật nhóm báo cáo Giao dịch và cấp lượt" }),
    ).toBeDisabled();
    expect(screen.getByRole("switch", { name: "Tắt nhóm báo cáo Hỗ trợ" })).toBeEnabled();

    await user.click(screen.getByRole("button", { name: "Gỡ khỏi nhóm Tiếp nhận chung" }));
    const dialog = await screen.findByRole("dialog", { name: "Gỡ khỏi nhóm hỗ trợ?" });
    await user.type(within(dialog).getByLabelText(/Lý do/), "Đã nghỉ việc");
    await user.click(within(dialog).getByRole("button", { name: "Gỡ khỏi nhóm" }));

    await waitFor(() => {
      expect(revokeMock).toHaveBeenCalledWith(USER_ID, {
        kind: "QUEUE",
        groupId: INTAKE_ID,
        reason: "Đã nghỉ việc",
      });
    });
    expect(screen.queryByText("Tiếp nhận chung")).not.toBeInTheDocument();
    const requestedUrls = fetchMock.mock.calls.map(([input]) =>
      typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url,
    );
    expect(
      requestedUrls.filter((url) =>
        /\/users\/[^/]+\/(roles|permissions|effective-permissions)$/.test(url),
      ),
    ).toEqual([]);
  });
});
