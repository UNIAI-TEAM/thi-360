import { describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";
import {
  claimGradingItem,
  createRegradeRequest,
  decideGradingAppeal,
  decideRegradeRequest,
  fetchExamKindOptions,
  finalizeEssayGrade,
  getGradingItemCounts,
  getGradingItemDetail,
  GradingApiError,
  listGradingAppeals,
  listGradingItems,
  listRegradeRequests,
  resolveGradingErrorMessage,
  saveEssayDraft,
} from "../api";
import {
  ATTEMPT_1_ID,
  EXAM_KIND_CATALOG_FIXTURES,
  GRADER_1_ID,
  ITEM_1_ID,
  makeCounts,
  makeDetail,
  makeEssayGrade,
  makeQueueItem,
} from "./grading-fixtures";

vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});

withRealApi();

describe("grading real API client", () => {
  it("listGradingItems sends query params to /api/v1/admin/grading/items", async () => {
    const page = { items: [makeQueueItem()], page: 1, size: 10, totalItems: 11, totalPages: 2 };
    fakeApi.get("/api/v1/admin/grading/items", ok(page));

    const result = await listGradingItems({
      state: "WAITING",
      exam: "  BCA Literature  ",
      kind: "BCA",
      from: "2026-11-01",
      to: "2026-11-20",
      attempt: ATTEMPT_1_ID,
      page: 1,
      size: 10,
    });

    expect(result).toEqual(page);
    expect(fakeApi.calls).toHaveLength(1);
    expect(fakeApi.calls[0]?.path).toBe("/api/v1/admin/grading/items");
    expect(fakeApi.calls[0]?.options?.params).toEqual({
      query: {
        state: "WAITING",
        exam: "BCA Literature",
        kind: "BCA",
        from: "2026-11-01",
        to: "2026-11-20",
        attempt: ATTEMPT_1_ID,
        page: 1,
        size: 10,
      },
    });
  });

  it("getGradingItemCounts calls /api/v1/admin/grading/items/counts without state param", async () => {
    const counts = makeCounts();
    fakeApi.get("/api/v1/admin/grading/items/counts", ok(counts));

    const result = await getGradingItemCounts({
      exam: "  BCA ",
      kind: "BCA",
      from: "2026-11-01",
      to: "2026-11-20",
    });

    expect(result).toEqual(counts);
    const query = (fakeApi.calls[0]?.options?.params as { query?: Record<string, unknown> })?.query;
    expect(query).toEqual({
      exam: "BCA",
      kind: "BCA",
      from: "2026-11-01",
      to: "2026-11-20",
    });
    expect(query).not.toHaveProperty("state");
  });

  it("getGradingItemDetail fetches /api/v1/admin/grading/items/{itemId}", async () => {
    const detail = makeDetail();
    fakeApi.get("/api/v1/admin/grading/items/{itemId}", ok(detail));

    const result = await getGradingItemDetail(ITEM_1_ID);
    expect(result).toEqual(detail);
    expect(fakeApi.calls[0]?.options?.params).toEqual({ path: { itemId: ITEM_1_ID } });
  });

  it("claimGradingItem posts claim and maps 409 GRADING_CLAIMED with claimedByName", async () => {
    const grade = makeEssayGrade();
    fakeApi.post("/api/v1/admin/grading/items/{itemId}/claim", ok(grade));
    expect(await claimGradingItem(ITEM_1_ID)).toEqual(grade);

    fakeApi.post("/api/v1/admin/grading/items/{itemId}/claim", {
      data: undefined,
      error: {
        code: "GRADING_CLAIMED",
        message: "Claimed",
        fieldErrors: [],
        traceId: "t1",
        claimedById: "grader-2",
        claimedByName: "Nguyen Van B",
        claimedAt: "2026-11-20T03:00:00Z",
        lastActivityAt: "2026-11-20T03:05:00Z",
      },
      response: new Response(null, { status: 409 }),
    });

    const err = await claimGradingItem(ITEM_1_ID).catch((e: unknown) => e);
    expect(err).toBeInstanceOf(GradingApiError);
    expect((err as GradingApiError).status).toBe(409);
    expect((err as GradingApiError).code).toBe("GRADING_CLAIMED");
    expect((err as GradingApiError).claimedByName).toBe("Nguyen Van B");

    const tErrors = vi.fn((key: string, values?: Record<string, string | number>) =>
      `${key}:${values?.name ?? ""}`,
    );
    expect(resolveGradingErrorMessage(err, tErrors)).toBe("GRADING_CLAIMED_BY:Nguyen Van B");
  });

  it("saveEssayDraft puts draft with expectedVersion and surfaces 412 VERSION_CONFLICT", async () => {
    const updated = makeEssayGrade({ version: 2, points: 7.5 });
    fakeApi.put("/api/v1/admin/grading/items/{itemId}", ok(updated));

    const body = {
      expectedVersion: 1,
      points: 7.5,
      criteria: [{ id: "c1", points: 3.5 }, { id: "c2", points: 4 }],
      comment: "Good draft",
    };
    expect(await saveEssayDraft(ITEM_1_ID, body)).toEqual(updated);
    expect(fakeApi.calls[0]?.options?.body).toEqual(body);

    fakeApi.put(
      "/api/v1/admin/grading/items/{itemId}",
      fail(412, { code: "VERSION_CONFLICT", message: "Stale version" }),
    );
    const err = await saveEssayDraft(ITEM_1_ID, body).catch((e: unknown) => e);
    expect(err).toBeInstanceOf(GradingApiError);
    expect((err as GradingApiError).status).toBe(412);
    expect((err as GradingApiError).code).toBe("VERSION_CONFLICT");
  });

  it("finalizeEssayGrade posts finalize and maps 422 business rule codes", async () => {
    const response = {
      attemptId: "att-1",
      attemptState: "SCORED" as const,
      displayScore: 80,
      rawScore: 80,
      maxScore: 100,
      gradedAt: "2026-11-20T03:20:00Z",
      grade: makeEssayGrade({ state: "FINAL", points: 8, version: 2 }),
    };
    fakeApi.post("/api/v1/admin/grading/items/{itemId}/finalize", ok(response));

    const result = await finalizeEssayGrade(ITEM_1_ID, {
      expectedVersion: 1,
      points: 8,
      criteria: [{ id: "c1", points: 3 }, { id: "c2", points: 5 }],
      comment: "Well done",
    });
    expect(result).toEqual(response);

    for (const code of [
      "ESSAY_POINTS_OUT_OF_RANGE",
      "ESSAY_CRITERIA_INVALID",
      "ESSAY_CRITERIA_SUM_MISMATCH",
    ]) {
      fakeApi.post("/api/v1/admin/grading/items/{itemId}/finalize", fail(422, { code }));
      const err = await finalizeEssayGrade(ITEM_1_ID, { points: 8 }).catch((e: unknown) => e);
      expect(err).toBeInstanceOf(GradingApiError);
      expect((err as GradingApiError).code).toBe(code);
    }
  });

  it("regrade-requests and appeals API client calls match B1.4 endpoints and error codes", async () => {
    const regradeCase = {
      id: "case-1",
      attemptCode: "ABCDEF12",
      examName: "BCA Literature Mock 01",
      items: [{ itemId: ITEM_1_ID, number: 25, points: 7 }],
      requester: { fullName: "Grader One", email: "grader1@thi360.vn" },
      reason: "Cần rà soát lại tiêu chí chấm",
      submittedAt: "2026-12-12T04:00:00Z",
      state: "PENDING",
      version: 1,
    };
    fakeApi.post("/api/v1/admin/grading/regrade-requests", ok(regradeCase));
    const created = await createRegradeRequest({
      attemptId: ATTEMPT_1_ID,
      itemIds: [ITEM_1_ID],
      reason: "Cần rà soát lại tiêu chí chấm",
    });
    expect(created).toEqual(regradeCase);

    fakeApi.get(
      "/api/v1/admin/grading/regrade-requests",
      ok({ items: [regradeCase], page: 0, size: 20, totalItems: 1, totalPages: 1 }),
    );
    const listed = await listRegradeRequests({ state: "PENDING", page: 0, size: 20 });
    expect(listed.items).toHaveLength(1);

    fakeApi.post(
      "/api/v1/admin/grading/regrade-requests/{id}/decision",
      fail(409, { code: "REOPEN_SELF_APPROVAL" }),
    );
    const selfErr = await decideRegradeRequest("case-1", {
      decision: "APPROVE",
      regraderId: GRADER_1_ID,
      version: 1,
    }).catch((e: unknown) => e);
    expect(selfErr).toBeInstanceOf(GradingApiError);
    expect((selfErr as GradingApiError).code).toBe("REOPEN_SELF_APPROVAL");

    const appealCase = {
      id: "appeal-1",
      attemptCode: "ABCDEF12",
      examName: "BCA Literature Mock 01",
      items: [{ itemId: ITEM_1_ID, number: 25, points: 7 }],
      reason: "Em đề nghị chấm lại câu 25",
      submittedAt: "2026-12-12T05:00:00Z",
      state: "SUBMITTED",
      version: 1,
    };
    fakeApi.get(
      "/api/v1/admin/grading/appeals",
      ok({ items: [appealCase], page: 0, size: 20, totalItems: 1, totalPages: 1 }),
    );
    const appeals = await listGradingAppeals({ page: 0, size: 20 });
    expect(appeals.items).toHaveLength(1);

    fakeApi.post(
      "/api/v1/admin/grading/appeals/{id}/decision",
      ok({ ...appealCase, state: "REJECTED", version: 2 }),
    );
    const decided = await decideGradingAppeal("appeal-1", {
      decision: "REJECT",
      reason: "Điểm đã chính xác",
      version: 1,
    });
    expect(decided.state).toBe("REJECTED");
  });

  it("resolveGradingErrorMessage ánh xạ mã lỗi chấm lại của máy chủ sang câu song ngữ vi/en", () => {
    const codes = [
      { code: "REGRADE_REASON_INVALID", status: 422 },
      { code: "REGRADE_ITEM_INVALID", status: 422 },
      { code: "REGRADE_CASE_NOT_FOUND", status: 404 },
      { code: "INVALID_REGRADE_STATE", status: 422 },
    ] as const;

    const viErrors = viMessages.grading.errors as Record<string, string>;
    const enErrors = en.grading.errors as Record<string, string>;
    const tVi = (key: string) => viErrors[key] ?? key;
    const tEn = (key: string) => enErrors[key] ?? key;

    for (const { code, status } of codes) {
      const err = new GradingApiError(status, code, code);
      const viText = resolveGradingErrorMessage(err, tVi);
      const enText = resolveGradingErrorMessage(err, tEn);
      expect(viText).toBe(viErrors[code]);
      expect(enText).toBe(enErrors[code]);
      expect(viText).not.toContain(code);
      expect(enText).not.toContain(code);
      expect(viText).not.toBe(viErrors.VALIDATION_FAILED);
      expect(viText).not.toBe(viErrors.NOT_FOUND);
    }
  });

  it("fetchExamKindOptions reads /api/v1/catalog/options?group=EXAM", async () => {
    fakeApi.get("/api/v1/catalog/options", ok(EXAM_KIND_CATALOG_FIXTURES));

    const kinds = await fetchExamKindOptions();
    expect(fakeApi.calls[0]?.options?.params).toEqual({ query: { group: "EXAM" } });
    expect(kinds).toEqual([
      {
        id: "k-bca",
        code: "BCA",
        nameVi: "Danh gia tuyen sinh Cong an (BCA)",
        nameEn: "Public Security Admission (BCA)",
      },
      {
        id: "k-spt",
        code: "SPT",
        nameVi: "Danh gia nang luc DH Su pham (SPT)",
      },
    ]);
  });
});
