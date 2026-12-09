import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiStatusError } from "@/lib/api/client";
import { recordAiOutputView } from "./api";

const OUTPUT_ID = "a1b2c3d4-e5f6-4a7b-8c9d-0123456789ab";

describe("recordAiOutputView", () => {
  beforeEach(() => {
    document.cookie = "thi360_xsrf=ai-view-token; path=/";
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("gửi POST /api/v1/me/ai-outputs/{id}/view kèm X-XSRF-TOKEN", async () => {
    const fetchSpy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValue(new Response(null, { status: 204 }));

    await recordAiOutputView(OUTPUT_ID);

    expect(fetchSpy).toHaveBeenCalledTimes(1);
    const request = fetchSpy.mock.calls[0]![0] as Request;
    expect(request.method).toBe("POST");
    expect(new URL(request.url).pathname).toBe(`/api/v1/me/ai-outputs/${OUTPUT_ID}/view`);
    expect(request.headers.get("X-XSRF-TOKEN")).toBe("ai-view-token");
  });

  it("ném ApiStatusError khi máy chủ trả lỗi 404", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(
        JSON.stringify({
          code: "AI_OUTPUT_NOT_FOUND",
          message: "Not found",
          fieldErrors: [],
          traceId: "trace-1",
        }),
        { status: 404, headers: { "Content-Type": "application/json" } },
      ),
    );

    let caught: unknown;
    try {
      await recordAiOutputView(OUTPUT_ID);
    } catch (error) {
      caught = error;
    }

    expect(caught).toBeInstanceOf(ApiStatusError);
    expect(caught).toMatchObject({
      status: 404,
      code: "AI_OUTPUT_NOT_FOUND",
    });
  });

  it.each(["", "   ", ".", "..", "../other", "a/b"])(
    "từ chối outputId không hợp lệ (%s) trước khi gửi",
    async (badId) => {
    const fetchSpy = vi.spyOn(globalThis, "fetch");
    await expect(recordAiOutputView(badId)).rejects.toThrow(TypeError);
    expect(fetchSpy).not.toHaveBeenCalled();
  });
});
