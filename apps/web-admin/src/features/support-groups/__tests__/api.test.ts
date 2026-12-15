import { beforeEach, describe, expect, it, vi } from "vitest";
import {
  makeIntakeSupportGroup,
  reopenSupportGroup,
  suspendSupportGroup,
} from "../api";

const postMock = vi.fn();

vi.mock("@/lib/api/client", () => ({
  createBrowserApiClient: () => ({
    POST: postMock,
  }),
}));

const GROUP_ID = "22222222-2222-4222-8222-222222222222";

function okGroupResponse() {
  return {
    data: {
      id: GROUP_ID,
      nameVi: "Hỗ trợ kỹ thuật",
      nameEn: "Technical support",
      status: "ACTIVE",
      intake: false,
      activeMemberCount: 2,
      version: 3,
      canManageMembers: true,
    },
    error: undefined,
    response: new Response(null, { status: 200 }),
  };
}

describe("support-groups API — thân request cho suspend/reopen/make-intake (AC-2a / UNI-3357)", () => {
  beforeEach(() => {
    postMock.mockReset();
    postMock.mockResolvedValue(okGroupResponse());
  });

  const cases = [
    {
      name: "tạm ngưng nhóm",
      path: "/api/v1/admin/support/groups/{id}/suspend",
      call: suspendSupportGroup,
    },
    {
      name: "mở lại nhóm",
      path: "/api/v1/admin/support/groups/{id}/reopen",
      call: reopenSupportGroup,
    },
    {
      name: "đặt làm nhóm tiếp nhận",
      path: "/api/v1/admin/support/groups/{id}/make-intake",
      call: makeIntakeSupportGroup,
    },
  ] as const;

  it.each(cases)("$name: có lý do gửi { version, reason } đã cắt khoảng trắng", async ({ path, call }) => {
    await call(GROUP_ID, { version: 2, reason: "  Sáp nhập ca trực  " });

    expect(postMock).toHaveBeenCalledTimes(1);
    expect(postMock).toHaveBeenCalledWith(path, {
      params: { path: { id: GROUP_ID } },
      body: { version: 2, reason: "Sáp nhập ca trực" },
    });
  });

  it.each(cases)(
    "$name: bỏ trống (undefined, rỗng hoặc toàn khoảng trắng) chỉ gửi { version } và không có khóa reason",
    async ({ path, call }) => {
      for (const emptyInput of [{ version: 2 }, { version: 2, reason: "" }, { version: 2, reason: "   " }]) {
        postMock.mockClear();
        await call(GROUP_ID, emptyInput);

        expect(postMock).toHaveBeenCalledTimes(1);
        const [calledPath, options] = postMock.mock.calls[0] as [
          string,
          { params: { path: { id: string } }; body: Record<string, unknown> },
        ];
        expect(calledPath).toBe(path);
        expect(options.params).toEqual({ path: { id: GROUP_ID } });
        expect(options.body).toEqual({ version: 2 });
        expect(Object.prototype.hasOwnProperty.call(options.body, "reason")).toBe(false);
      }
    },
  );
});
