import { SupportHttpError } from "@thi360/api-client";
import { beforeEach, expect, it, vi } from "vitest";
import { composeLink, returnPath } from "./context";
import { AttemptActive, deliver, isSessionDenial, openJournal, supportApi, supportError, validFile, type Intent } from "./submission";

const A = "e18a59a6-ec34-4c72-b69e-bae3c06f1609";
const B = "74bed9ed-e361-4121-9728-9234dcd5f926";
const receipt = "1a444164-8dac-416f-b3c4-5606625252c2";
const intent: Intent = { kind: "message", ticketId: A, command: { text: "one message • two files", messageKey: receipt, fileIds: [A, B] } };
beforeEach(() => { sessionStorage.clear(); document.cookie = "thi360_xsrf=session-one; path=/"; });
it("restores the unmodified supplement and both server file IDs on refresh", async () => {
  const first = await openJournal(A, "session-one", A);
  await first.save(intent);
  expect(JSON.stringify(sessionStorage)).not.toContain(intent.command.text);
  const current = await openJournal(A, "session-one", A);
  expect(await current.read()).toEqual(intent);
  expect(await (await openJournal(A, "session-one", B)).read()).toBeNull();
  current.clear(); expect(await first.read()).toBeNull();
});
it("separates drafts and pending commands across owners, re-login and stale writers", async () => {
  const first = await openJournal(A, "session-one", "new");
  await first.save(intent);
  const draft = { key: receipt, text: "private draft", source: "", files: [] };
  await first.draft.save(draft);
  expect(await (await openJournal(A, "session-one", "new")).draft.read()).toEqual(draft);
  document.cookie = "thi360_xsrf=session-two; path=/";
  await expect(first.save(intent)).rejects.toMatchObject({ status: 401 });
  const next = await openJournal(B, "session-two", "new");
  expect(await next.read()).toBeNull(); expect(await next.draft.read()).toBeNull();
  expect(await (await openJournal(A, "session-two", "new")).read()).toBeNull();
});
it("does not POST when a lost-response receipt check fails; a changed browser session cannot replay", async () => {
  const methods: string[] = [];
  const fetcher = vi.spyOn(globalThis, "fetch").mockImplementation(async (req) => {
    methods.push((req as Request).method); throw new TypeError("offline");
  });
  try {
    const api = supportApi("session-one");
    await expect(deliver(api, intent, "resume")).rejects.toThrow();
    expect(methods).toEqual(["GET"]);
    document.cookie = "thi360_xsrf=session-two; path=/";
    await expect(deliver(api, intent, "submit")).rejects.toMatchObject({ status: 401 });
    expect(methods).toEqual(["GET"]);
  } finally { fetcher.mockRestore(); }
});
it("retains only internal order, history, or list return addresses", () => {
  const history = "/history?scope=FULL&page=2#support-" + A;
  expect(new URL(composeLink("ATTEMPT", A, history), location.origin).searchParams.get("from")).toBe(history);
  for (const value of ["//example.com/account/support", "/attempts/"+A+"/result", "/attempts/"+A+"/review", "/attempts/"+A, "/login", "https://example.com"]) {
    expect(returnPath(value)).toBe("/account/support");
  }
});
it("accepts exactly 10 MiB and rejects empty, unsupported or oversized uploads", () => {
  const file = (size: number, type: string) => new Blob([new Uint8Array(size)], { type });
  expect(validFile(file(10*1024*1024,"image/jpeg"))).toBe(true);
  expect(validFile(file(10*1024*1024+1,"image/png"))).toBe(false);
  expect(validFile(file(1,"text/html"))).toBe(false);
  expect(validFile(file(0,"application/pdf"))).toBe(false);
});

it("reports an attempt in progress as its own reason, not a connection failure", () => {
  expect(supportError(new AttemptActive())).toBe("active");
  expect(supportError(new Error())).toBe("failed");
});

it("AC-8 & AC-9: isSessionDenial chỉ coi 401 hoặc 403 mất phiên là mất phiên, không coi 403 tài nguyên là mất phiên", () => {
  expect(isSessionDenial(new SupportHttpError(401, undefined))).toBe(true);
  expect(
    isSessionDenial(
      new SupportHttpError(403, { code: "APP_STUDENT_ONLY", message: "", traceId: "t1", fieldErrors: [] }),
    ),
  ).toBe(true);
  expect(
    isSessionDenial(
      new SupportHttpError(403, { code: "ATTEMPT_ACCESS_FORBIDDEN", message: "", traceId: "t1b", fieldErrors: [] }),
    ),
  ).toBe(true);
  expect(
    isSessionDenial(
      new SupportHttpError(403, { code: "SUPPORT_TICKET_FORBIDDEN", message: "", traceId: "t2", fieldErrors: [] }),
    ),
  ).toBe(false);
  expect(isSessionDenial(new SupportHttpError(404, undefined))).toBe(false);
});
