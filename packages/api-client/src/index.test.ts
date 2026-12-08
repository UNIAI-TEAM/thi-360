import { afterEach, describe, expect, expectTypeOf, it, vi } from "vitest";
import {
  createApiClient,
  type ApiError,
  type components,
  type paths,
  type FieldError,
  type PingResponse,
} from "./index";

function createPingMockFetch() {
  return vi.fn().mockResolvedValue(
    new Response(
      JSON.stringify({ status: "ok", time: "2026-11-13T10:00:00Z" }),
      {
        status: 200,
        headers: { "Content-Type": "application/json" },
      },
    ),
  );
}

describe("createApiClient", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("throws a clear error when baseUrl is omitted in Node without globalThis.location", () => {
    expect(() => createApiClient()).toThrow(/explicit baseUrl origin/i);
    expect(() => createApiClient(undefined, { fetch: createPingMockFetch() })).toThrow(
      /explicit baseUrl origin/i,
    );
  });

  it("resolves omitted baseUrl to globalThis.location.origin in browser-like environments", async () => {
    vi.stubGlobal("location", { origin: "https://app.thi360.example" });
    const mockFetch = createPingMockFetch();

    const client = createApiClient(undefined, { fetch: mockFetch });
    const { data, error, response } = await client.GET("/api/v1/ping");

    expect(error).toBeUndefined();
    expect(response.status).toBe(200);
    expect(data).toEqual({ status: "ok", time: "2026-11-13T10:00:00Z" });
    expect(mockFetch).toHaveBeenCalledTimes(1);

    const requestedRequest = mockFetch.mock.calls[0]?.[0] as Request;
    expect(requestedRequest.url).toBe("https://app.thi360.example/api/v1/ping");
    expect(new Request(requestedRequest).url).toBe("https://app.thi360.example/api/v1/ping");
    expect(requestedRequest.clone().url).toBe("https://app.thi360.example/api/v1/ping");
  });

  it("passes explicit baseUrl straight to openapi-fetch and preserves native Request copy and clone URLs", async () => {
    const mockFetch = createPingMockFetch();

    const client = createApiClient("http://localhost:8080", { fetch: mockFetch });
    const { data, error, response } = await client.GET("/api/v1/ping");

    expect(error).toBeUndefined();
    expect(response.status).toBe(200);
    expect(data).toEqual({ status: "ok", time: "2026-11-13T10:00:00Z" });
    expect(mockFetch).toHaveBeenCalledTimes(1);

    const requestedRequest = mockFetch.mock.calls[0]?.[0] as Request;
    expect(requestedRequest.url).toBe("http://localhost:8080/api/v1/ping");
    expect(new Request(requestedRequest).url).toBe("http://localhost:8080/api/v1/ping");
    expect(requestedRequest.clone().url).toBe("http://localhost:8080/api/v1/ping");
  });

  it("supports client.use({ onRequest }) returning a native Request copy or clone and reaches fetch", async () => {
    const copyFetch = createPingMockFetch();
    const copyClient = createApiClient("http://localhost:8080", { fetch: copyFetch });
    copyClient.use({
      onRequest({ request }) {
        const headers = new Headers(request.headers);
        headers.set("X-Middleware-Copy", "native-copy");
        return new Request(request, { headers });
      },
    });

    const copyResult = await copyClient.GET("/api/v1/ping");
    expect(copyResult.error).toBeUndefined();
    expect(copyFetch).toHaveBeenCalledTimes(1);
    const copiedRequest = copyFetch.mock.calls[0]?.[0] as Request;
    expect(copiedRequest.url).toBe("http://localhost:8080/api/v1/ping");
    expect(copiedRequest.headers.get("X-Middleware-Copy")).toBe("native-copy");

    const cloneFetch = createPingMockFetch();
    const cloneClient = createApiClient("http://localhost:8080", { fetch: cloneFetch });
    cloneClient.use({
      onRequest({ request }) {
        const cloned = request.clone();
        cloned.headers.set("X-Middleware-Clone", "native-clone");
        return cloned;
      },
    });

    const cloneResult = await cloneClient.GET("/api/v1/ping");
    expect(cloneResult.error).toBeUndefined();
    expect(cloneFetch).toHaveBeenCalledTimes(1);
    const clonedRequest = cloneFetch.mock.calls[0]?.[0] as Request;
    expect(clonedRequest.url).toBe("http://localhost:8080/api/v1/ping");
    expect(clonedRequest.headers.get("X-Middleware-Clone")).toBe("native-clone");
  });
  it("exposes non-optional required properties on generated response and error types", () => {
    expectTypeOf<PingResponse["status"]>().toEqualTypeOf<string>();
    expectTypeOf<PingResponse["time"]>().toEqualTypeOf<string>();
    expectTypeOf<ApiError["code"]>().toEqualTypeOf<string>();
    expectTypeOf<ApiError["message"]>().toEqualTypeOf<string>();
    expectTypeOf<ApiError["fieldErrors"]>().toEqualTypeOf<FieldError[]>();
    expectTypeOf<ApiError["traceId"]>().toEqualTypeOf<string>();
    expectTypeOf<FieldError["field"]>().toEqualTypeOf<string>();
    expectTypeOf<FieldError["code"]>().toEqualTypeOf<string>();
    expectTypeOf<FieldError["message"]>().toEqualTypeOf<string>();
  });
});

it("keeps published revisions distinct from question imports in the generated contract", () => {
  type S = components["schemas"];
  type Import = paths["/api/v1/admin/question-imports"]["get"]["responses"][200]["content"]["*/*"][number];
  type Score = paths["/api/v1/me/attempts/{attemptId}/result/revisions"]["get"]["responses"][200]["content"]["*/*"][number];
  type Attempt = paths["/api/v1/me/attempts"]["get"]["responses"][200]["content"]["*/*"]["items"][number];
  expectTypeOf<Import>().toEqualTypeOf<S["QuestionImportHistoryEntry"]>();
  expectTypeOf<Score>().toEqualTypeOf<S["PublishedScoreHistoryItem"]>();
  expectTypeOf<Attempt>().toEqualTypeOf<S["AttemptHistoryItem"]>();
  expectTypeOf<"fileName" extends keyof Score ? true : false>().toEqualTypeOf<false>();
  expectTypeOf<"publicationId" extends keyof Import ? true : false>().toEqualTypeOf<false>();
  type Intake = paths["/api/v1/me/support/intake-state"]["get"]["responses"];
  expectTypeOf<Intake[200]["content"]["application/json"]>().toEqualTypeOf<{ intakeAllowed: boolean }>();
  expectTypeOf<Intake[401]["content"]["application/json"]>().toEqualTypeOf<ApiError>();
  type Detail = paths["/api/v1/me/support/tickets/{id}"]["get"]["responses"][200]["content"]["*/*"];
  type Listed = paths["/api/v1/me/support/tickets"]["get"]["responses"][200]["content"]["*/*"]["items"][number];
  expectTypeOf<Listed>().toEqualTypeOf<Detail>();
  expectTypeOf<Detail["latestVisibleAt"]>().toEqualTypeOf<string | undefined>();
  expectTypeOf<Detail["shortTitle"]>().toEqualTypeOf<string | undefined>();
  expectTypeOf<Detail["publicDeadlineAt"]>().toEqualTypeOf<string | null | undefined>();
});

it("exposes the admin refund decision summary, approval, and reconciliation fields", () => {
  type S = components["schemas"];
  type Route = paths["/api/v1/admin/orders/{code}/payments/{paymentId}/refund-decisions"];
  type Summary = Route["get"]["responses"][200]["content"]["application/json"];
  type Command = Route["post"]["requestBody"]["content"]["application/json"];
  type Decision = Route["post"]["responses"][200]["content"]["application/json"];
  expectTypeOf<Summary>().toEqualTypeOf<S["Summary"]>();
  expectTypeOf<Summary["claims"]>().toEqualTypeOf<S["Claim"][] | undefined>();
  expectTypeOf<Summary["decisions"]>().toEqualTypeOf<Decision[] | undefined>();
  expectTypeOf<Summary["heldAmountVnd"]>().toEqualTypeOf<number | undefined>();
  expectTypeOf<Command>().toEqualTypeOf<S["ApproveDecision"]>();
  expectTypeOf<Command["reason"]>().toEqualTypeOf<string>();
  expectTypeOf<Command["previousDecisionId"]>().toEqualTypeOf<string | undefined>();
  expectTypeOf<Decision>().toEqualTypeOf<S["Decision"]>();
  expectTypeOf<Decision["verifiedClaimId"]>().toEqualTypeOf<string | undefined>();
  expectTypeOf<S["CreateRefundRequest"]["decisionId"]>().toEqualTypeOf<string | undefined>();
  expectTypeOf<S["RefundResponse"]["reversal"]>().toEqualTypeOf<S["Correction"] | undefined>();
  expectTypeOf<S["RefundResponse"]["verifiedGatewayDecline"]>().toEqualTypeOf<boolean | undefined>();
  expectTypeOf<S["RefundResponse"]["requiresReconciliation"]>().toEqualTypeOf<boolean | undefined>();
  expectTypeOf<S["PaymentDetailView"]["excessReason"]>().toEqualTypeOf<
    "AFTER_COUNTED" | "REJECTED_AFTER_RECONCILE" | undefined>();
});
