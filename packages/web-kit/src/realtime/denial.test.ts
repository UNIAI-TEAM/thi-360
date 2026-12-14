import { describe, expect, it, vi } from "vitest";
import { createDenialStore, isSessionLoss, type DenialSource } from "./denial";

function httpError(status: number, code?: string | null): { status: number; code?: string | null } {
  return code === undefined ? { status } : { status, code };
}

describe("DenialStore", () => {
  const ticketSource: DenialSource = { gate: "ticket-view", endpoint: "ticket", resource: "T-1" };
  const messagesSource: DenialSource = { gate: "ticket-view", endpoint: "messages", resource: "T-1" };
  const historySource: DenialSource = { gate: "ticket-edit", endpoint: "history", resource: "T-1" };
  const otherTicketSource: DenialSource = { gate: "ticket-view", endpoint: "ticket", resource: "T-2" };

  it("late 2xx started before denial stays hidden", async () => {
    const store = createDenialStore();
    let resolveLate!: (value: string) => void;
    const latePromise = store.gatedFetch(
      ticketSource,
      () => new Promise<string>((resolve) => {
        resolveLate = resolve;
      }),
    );

    await expect(
      store.gatedFetch(ticketSource, () => Promise.reject(httpError(403, "FORBIDDEN"))),
    ).rejects.toEqual({ status: 403, code: "FORBIDDEN" });

    resolveLate("stale-ticket");
    await latePromise;

    expect(store.isDenied(ticketSource)).toBe(true);
    expect(store.isGateDenied({ gate: "ticket-view", resource: "T-1" })).toBe(true);
  });

  it("403/404 hides the entire gate group while keeping unrelated gates and resources visible", async () => {
    const store = createDenialStore();

    await expect(
      store.gatedFetch(messagesSource, () => Promise.reject(httpError(404))),
    ).rejects.toEqual({ status: 404 });

    expect(store.isGateDenied({ gate: "ticket-view", resource: "T-1" })).toBe(true);
    expect(store.isDenied(messagesSource)).toBe(true);
    expect(store.isDenied(ticketSource)).toBe(true);
    expect(store.isDenied(historySource)).toBe(false);
    expect(store.isDenied(otherTicketSource)).toBe(false);
  });

  it("5xx and network errors do not change denial state", async () => {
    const store = createDenialStore();

    await expect(
      store.gatedFetch(ticketSource, () => Promise.reject(httpError(503))),
    ).rejects.toEqual({ status: 503 });
    expect(store.isDenied(ticketSource)).toBe(false);

    await expect(
      store.gatedFetch(ticketSource, () => Promise.reject(new TypeError("Failed to fetch"))),
    ).rejects.toThrow("Failed to fetch");
    expect(store.isDenied(ticketSource)).toBe(false);

    await expect(
      store.gatedFetch(ticketSource, () => Promise.reject(httpError(404))),
    ).rejects.toEqual({ status: 404 });
    expect(store.isDenied(ticketSource)).toBe(true);

    await expect(
      store.gatedFetch(ticketSource, () => Promise.reject(httpError(503))),
    ).rejects.toEqual({ status: 503 });
    expect(store.isDenied(ticketSource)).toBe(true);
    expect(store.getDenial(ticketSource)?.status).toBe(404);
  });

  it("only a new 2xx started after denial reopens gate, and denied source stays hidden until its own 2xx", async () => {
    const store = createDenialStore();

    let resolveLateTicket!: (value: string) => void;
    const lateTicket = store.gatedFetch(
      ticketSource,
      () => new Promise<string>((resolve) => {
        resolveLateTicket = resolve;
      }),
    );

    await expect(
      store.gatedFetch(messagesSource, () => Promise.reject(httpError(404))),
    ).rejects.toEqual({ status: 404 });

    expect(store.isDenied(ticketSource)).toBe(true);
    expect(store.isDenied(messagesSource)).toBe(true);

    resolveLateTicket("old-ticket");
    await lateTicket;
    expect(store.isDenied(ticketSource)).toBe(true);
    expect(store.isDenied(messagesSource)).toBe(true);

    await store.gatedFetch(ticketSource, () => Promise.resolve("fresh-ticket"));
    expect(store.isGateDenied({ gate: "ticket-view", resource: "T-1" })).toBe(false);
    expect(store.isDenied(ticketSource)).toBe(false);
    expect(store.isDenied(messagesSource)).toBe(true);

    await store.gatedFetch(messagesSource, () => Promise.resolve("fresh-messages"));
    expect(store.isDenied(messagesSource)).toBe(false);
  });

  it("gatedFetch records denial before throwing into caller catch block", async () => {
    const store = createDenialStore();
    let deniedInsideCatch = false;

    try {
      await store.gatedFetch(historySource, () => Promise.reject(httpError(404)));
    } catch {
      deniedInsideCatch = store.isDenied(historySource);
    }

    expect(deniedInsideCatch).toBe(true);
  });

  it("accepts rejects stale generations and generations predating a denial", () => {
    const store = createDenialStore();
    const gen1 = store.begin(ticketSource);
    const gen2 = store.begin(ticketSource);

    expect(store.recordSuccess(ticketSource, gen2)).toBe(true);
    expect(store.accepts(ticketSource, gen2)).toBe(true);
    expect(store.accepts(ticketSource, gen1)).toBe(false);
    expect(store.recordSuccess(ticketSource, gen1)).toBe(false);

    const genBeforeDenial = store.begin(ticketSource);
    const genDenial = store.begin(ticketSource);
    store.recordError(ticketSource, genDenial, httpError(403));

    expect(store.accepts(ticketSource, genBeforeDenial)).toBe(false);
    expect(store.recordSuccess(ticketSource, genBeforeDenial)).toBe(false);

    const genAfterDenial = store.begin(ticketSource);
    expect(store.recordSuccess(ticketSource, genAfterDenial)).toBe(true);
    expect(store.accepts(ticketSource, genAfterDenial)).toBe(true);
    expect(store.accepts(ticketSource, genBeforeDenial)).toBe(false);
  });

  it("supports custom denyStatuses such as 400 cursor and AuditHttpError detail.code", async () => {
    const store = createDenialStore();
    const listSource: DenialSource = { gate: "list-tickets", endpoint: "list", resource: "open" };

    await expect(
      store.gatedFetch(
        listSource,
        () => Promise.reject({ status: 400, detail: { code: "INVALID_CURSOR" } }),
        { denyStatuses: [400, 403, 404] },
      ),
    ).rejects.toMatchObject({ status: 400 });

    expect(store.isDenied(listSource)).toBe(true);
    expect(store.getDenial(listSource)?.code).toBe("INVALID_CURSOR");
  });

  it("clears store on new session epoch but keeps denials across same-session /me polls", async () => {
    let epoch = 1;
    const store = createDenialStore({ epoch: () => epoch });
    const onChange = vi.fn();
    store.subscribe(onChange);

    await expect(
      store.gatedFetch(ticketSource, () => Promise.reject(httpError(403))),
    ).rejects.toEqual({ status: 403 });
    expect(store.isDenied(ticketSource)).toBe(true);

    const inFlightFromOldEpoch = store.begin(ticketSource);

    store.syncEpoch(1);
    store.syncEpoch(1);
    expect(store.isDenied(ticketSource)).toBe(true);

    epoch = 2;
    expect(store.isDenied(ticketSource)).toBe(false);
    expect(store.accepts(ticketSource, inFlightFromOldEpoch)).toBe(false);

    store.recordError(ticketSource, inFlightFromOldEpoch, httpError(403));
    expect(store.isDenied(ticketSource)).toBe(false);
    expect(onChange).toHaveBeenCalled();
  });
});

describe("isSessionLoss", () => {
  it("returns true for real 401 and the three session 403 codes", () => {
    expect(isSessionLoss({ status: 401 })).toBe(true);
    expect(isSessionLoss({ status: 401, code: "ACCESS_EXPIRED" })).toBe(true);
    expect(isSessionLoss({ status: 403, code: "APP_STUDENT_ONLY" })).toBe(true);
    expect(isSessionLoss({ status: 403, code: "ATTEMPT_ACCESS_FORBIDDEN" })).toBe(true);
    expect(isSessionLoss({ status: 403, code: "ORIGIN_INVALID" })).toBe(true);
    expect(isSessionLoss({ status: 403, detail: { code: "ORIGIN_INVALID" } })).toBe(true);
  });

  it("returns false for resource 403, 404, 503, and network errors", () => {
    expect(isSessionLoss({ status: 403 })).toBe(false);
    expect(isSessionLoss({ status: 403, code: null })).toBe(false);
    expect(isSessionLoss({ status: 403, code: "FORBIDDEN" })).toBe(false);
    expect(isSessionLoss({ status: 403, code: "TICKET_OUT_OF_SCOPE" })).toBe(false);
    expect(isSessionLoss({ status: 404 })).toBe(false);
    expect(isSessionLoss({ status: 503, code: "SESSION_REFRESH_UNAVAILABLE" })).toBe(false);
    expect(isSessionLoss(new TypeError("network"))).toBe(false);
    expect(isSessionLoss(null)).toBe(false);
  });
});
