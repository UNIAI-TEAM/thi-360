import { describe, expect, it, vi } from "vitest";
import { createApiClient } from "./index";
import {
  classifyAvatarError,
  getMyProfile,
  maskProfileEmail,
  ProfileHttpError,
  removeMyAvatar,
  updateMyProfile,
  uploadMyAvatar,
} from "./me-profile";

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

describe("me-profile api-client", () => {
  it("loads, updates, uploads and removes avatar via OpenAPI client", async () => {
    const sampleProfile = {
      username: "ops.admin",
      fullName: "Vận hành",
      email: "ops@thi360.vn",
      emailVerified: true,
      phone: "0912345678",
      avatarAssetId: null,
      avatarUrl: null,
      pendingEmail: null,
    };

    const fetcher = vi
      .fn<typeof fetch>()
      .mockResolvedValueOnce(jsonResponse(sampleProfile))
      .mockResolvedValueOnce(jsonResponse({ ...sampleProfile, fullName: "Nguyễn An" }))
      .mockResolvedValueOnce(
        jsonResponse({
          ...sampleProfile,
          avatarAssetId: "0192f3a1-0000-7000-8000-000000000001",
          avatarUrl: "/api/v1/avatars/0192f3a1-0000-7000-8000-000000000001",
        }),
      )
      .mockResolvedValueOnce(new Response(null, { status: 204 }));

    const client = createApiClient("https://admin.example.test", { fetch: fetcher });

    expect(await getMyProfile(client)).toEqual(sampleProfile);
    expect(await updateMyProfile(client, { fullName: "Nguyễn An" })).toMatchObject({ fullName: "Nguyễn An" });

    const file = new File([new Uint8Array([1, 2, 3])], "avatar.png", { type: "image/png" });
    const uploaded = await uploadMyAvatar(client, file);
    expect(uploaded.avatarUrl).toBe("/api/v1/avatars/0192f3a1-0000-7000-8000-000000000001");
    const uploadRequest = fetcher.mock.calls[2]![0] as Request;
    expect(uploadRequest.method).toBe("PUT");

    await expect(removeMyAvatar(client)).resolves.toBeUndefined();
  });

  it("maps error codes cleanly", async () => {
    const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(
      jsonResponse(
        {
          code: "AVATAR_DIMENSIONS_EXCEEDED",
          message: "too wide",
          fieldErrors: [],
          traceId: "trace-1",
        },
        422,
      ),
    );
    const client = createApiClient("https://admin.example.test", { fetch: fetcher });
    const file = new File([new Uint8Array([1])], "big.png", { type: "image/png" });

    await expect(uploadMyAvatar(client, file)).rejects.toBeInstanceOf(ProfileHttpError);
    expect(classifyAvatarError(new ProfileHttpError(413, ""))).toBe("TOO_LARGE");
    expect(classifyAvatarError(new ProfileHttpError(422, "", { code: "AVATAR_DIMENSIONS_EXCEEDED" }))).toBe(
      "DIMENSIONS_EXCEEDED",
    );
    expect(classifyAvatarError(new ProfileHttpError(422, "", { code: "AVATAR_INVALID_IMAGE" }))).toBe("INVALID_IMAGE");
    expect(classifyAvatarError(new Error("boom"))).toBe("generic");
  });

  it("masks emails consistently with backend SupportDisplay", () => {
    expect(maskProfileEmail(null)).toBeNull();
    expect(maskProfileEmail("a@thi360.vn")).toBe("*@thi360.vn");
    expect(maskProfileEmail("ab@thi360.vn")).toBe("a*@thi360.vn");
    expect(maskProfileEmail("abcd@thi360.vn")).toBe("a***@thi360.vn");
    expect(maskProfileEmail("ops.admin@thi360.vn")).toBe("op***@thi360.vn");
  });
});
