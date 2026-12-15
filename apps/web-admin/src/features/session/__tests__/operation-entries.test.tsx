import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { act, render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { createControllableRealtimeHub } from "@/lib/api/realtime-test-helpers";
import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";
import { SessionProvider, usePermissions } from "../session-provider";
import type { Session } from "../types";

vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});
withRealApi();

const AUDITOR: Session = {
  id: "u1", username: "auditor", fullName: "Kiểm soát", realm: "APP", access: "MANAGE",
  homeUrl: "http://localhost:3001", permissions: ["AUDIT.VIEW"],
};

describe("SessionProvider operation entries", () => {
  function Entries() {
    const { entries } = usePermissions();
    return <p data-testid="entries">{entries ? [...entries].join(",") || "empty" : "none"}</p>;
  }

  it("giữ mục vận hành đã xác nhận khi một lần đọc lại lỗi, chỉ bỏ khi bị từ chối", async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const path = "/api/v1/admin/operations/entries";
    fakeApi.get(path, ok({ desk: false, reports: false, journal: true }));
    render(
      <QueryClientProvider client={client}>
        <SessionProvider loadSession={async () => AUDITOR}><Entries /></SessionProvider>
      </QueryClientProvider>,
    );
    await waitFor(() => expect(screen.getByTestId("entries")).toHaveTextContent("journal"));

    fakeApi.get(path, fail(503, { code: "INTERNAL_ERROR", message: "down" }));
    await act(async () => { await client.refetchQueries({ queryKey: ["operation-entries"] }); });
    expect(screen.getByTestId("entries")).toHaveTextContent("journal");

    fakeApi.get(path, fail(403, { code: "FORBIDDEN", message: "no" }));
    await act(async () => { await client.refetchQueries({ queryKey: ["operation-entries"] }); });
    await waitFor(() => expect(screen.getByTestId("entries")).toHaveTextContent("none"));
  });

  it("AC-1 (D-9 #34): /admin/operations/entries giữ chu kỳ 15s và không đăng ký nghe hub thời gian thực", async () => {
    const hub = createControllableRealtimeHub("healthy");
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const path = "/api/v1/admin/operations/entries";
    let calls = 0;
    fakeApi.get(path, () => {
      calls += 1;
      return ok({ desk: true, reports: false, journal: true });
    });

    render(
      <RealtimeProvider hub={hub}>
        <QueryClientProvider client={client}>
          <SessionProvider loadSession={async () => AUDITOR}><Entries /></SessionProvider>
        </QueryClientProvider>
      </RealtimeProvider>,
    );

    await waitFor(() => expect(screen.getByTestId("entries")).toHaveTextContent("desk,journal"));
    const query = client
      .getQueryCache()
      .findAll({ queryKey: ["operation-entries"] })
      .find((entry) => entry.observers.length > 0);
    expect(query?.observers[0]?.options.refetchInterval).toBe(15_000);
    expect(hub.listenerCount()).toBe(0);

    const callsBefore = calls;
    act(() => {
      hub.emit("desk.tickets");
      hub.emit("audit.feed");
      hub.emit("ops.queues");
    });
    expect(calls).toBe(callsBefore);
  });
});
