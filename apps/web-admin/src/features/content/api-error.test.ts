import {
  AuditHttpError,
  createApiClient,
  DeskHttpError,
  getAuditTraceEventDetail,
  getSupportDeskTicket,
} from "@thi360/api-client";
import { isSessionLoss } from "@thi360/web-kit/realtime";
import { describe, expect, it } from "vitest";
import { getErrorStatus } from "@/lib/api/query-client";
import { apiErrorCode, toContentApiError } from "./api-error";

function jsonFetch(status: number, body: unknown): typeof fetch {
  return async () =>
    new Response(JSON.stringify(body), {
      status,
      headers: { "Content-Type": "application/json" },
    });
}

describe("api-error + getErrorStatus + isSessionLoss với phản hồi HTTP thật", () => {
  it("đọc được status và code từ DeskHttpError (getSupportDeskTicket) cho cả 403 tài nguyên và 403 ORIGIN_INVALID", async () => {
    const forbiddenClient = createApiClient("http://api.test", {
      fetch: jsonFetch(403, {
        code: "FORBIDDEN",
        message: "Không thuộc phạm vi nhóm",
        traceId: "tr-desk-403",
      }),
    });

    let deskForbidden: unknown;
    try {
      await getSupportDeskTicket(forbiddenClient, "01a25ed2-0001-7000-8000-000000000001");
    } catch (error) {
      deskForbidden = error;
    }
    expect(deskForbidden).toBeInstanceOf(DeskHttpError);
    expect(getErrorStatus(deskForbidden)).toBe(403);
    expect(apiErrorCode(deskForbidden)).toBe("FORBIDDEN");
    expect(isSessionLoss(deskForbidden)).toBe(false);

    const originClient = createApiClient("http://api.test", {
      fetch: jsonFetch(403, {
        code: "ORIGIN_INVALID",
        message: "Origin không hợp lệ",
        traceId: "tr-desk-origin",
      }),
    });

    let deskOrigin: unknown;
    try {
      await getSupportDeskTicket(originClient, "01a25ed2-0001-7000-8000-000000000001");
    } catch (error) {
      deskOrigin = error;
    }
    expect(deskOrigin).toBeInstanceOf(DeskHttpError);
    expect(getErrorStatus(deskOrigin)).toBe(403);
    expect(apiErrorCode(deskOrigin)).toBe("ORIGIN_INVALID");
    expect(isSessionLoss(deskOrigin)).toBe(true);
  });

  it("đọc được status và code từ AuditHttpError (getAuditTraceEventDetail) qua detail.code", async () => {
    const notFoundClient = createApiClient("http://api.test", {
      fetch: jsonFetch(404, {
        code: "AUDIT_EVENT_NOT_FOUND",
        message: "Không tìm thấy sự kiện",
        traceId: "tr-audit-404",
      }),
    });

    let audit404: unknown;
    try {
      await getAuditTraceEventDetail(notFoundClient, "01a25ed2-0002-7000-8000-000000000002");
    } catch (error) {
      audit404 = error;
    }
    expect(audit404).toBeInstanceOf(AuditHttpError);
    expect(getErrorStatus(audit404)).toBe(404);
    expect(apiErrorCode(audit404)).toBe("AUDIT_EVENT_NOT_FOUND");
    expect(isSessionLoss(audit404)).toBe(false);

    const originClient = createApiClient("http://api.test", {
      fetch: jsonFetch(403, {
        code: "ORIGIN_INVALID",
        message: "Origin không hợp lệ",
      }),
    });

    let auditOrigin: unknown;
    try {
      await getAuditTraceEventDetail(originClient, "01a25ed2-0002-7000-8000-000000000002");
    } catch (error) {
      auditOrigin = error;
    }
    expect(auditOrigin).toBeInstanceOf(AuditHttpError);
    expect(getErrorStatus(auditOrigin)).toBe(403);
    expect(apiErrorCode(auditOrigin)).toBe("ORIGIN_INVALID");
    expect(isSessionLoss(auditOrigin)).toBe(true);
  });

  it("nhận diện đúng ContentApiError cho 401, 403 tài nguyên, 403 APP_STUDENT_ONLY và 403 ORIGIN_INVALID", () => {
    const unauth = toContentApiError(401, { code: "UNAUTHENTICATED", message: "" });
    expect(getErrorStatus(unauth)).toBe(401);
    expect(apiErrorCode(unauth)).toBe("UNAUTHENTICATED");
    expect(isSessionLoss(unauth)).toBe(true);

    const resourceForbidden = toContentApiError(403, { code: "FORBIDDEN", message: "" });
    expect(apiErrorCode(resourceForbidden)).toBe("FORBIDDEN");
    expect(isSessionLoss(resourceForbidden)).toBe(false);

    const studentOnly = toContentApiError(403, { code: "APP_STUDENT_ONLY", message: "" });
    expect(apiErrorCode(studentOnly)).toBe("APP_STUDENT_ONLY");
    expect(isSessionLoss(studentOnly)).toBe(true);

    const origin = toContentApiError(403, { code: "ORIGIN_INVALID", message: "" });
    expect(apiErrorCode(origin)).toBe("ORIGIN_INVALID");
    expect(isSessionLoss(origin)).toBe(true);
  });
});
