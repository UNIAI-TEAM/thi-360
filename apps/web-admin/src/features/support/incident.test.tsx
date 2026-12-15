import { act, screen, waitFor } from "@testing-library/react";
import * as api from "@thi360/api-client";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { afterEach, describe, expect, it, vi } from "vitest";
import { BreadcrumbLeafProvider, useBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import { createControllableRealtimeHub } from "@/lib/api/realtime-test-helpers";
import { renderWithProviders } from "@/test/render";
import { Incident } from "./incident";

const sessionState = vi.hoisted(() => ({
  status: "ready" as "loading" | "ready",
  session: { realm: "APP" as "APP" | "MASTER", id: "agent-1", permissions: ["SUPPORT.VIEW"] },
}));

vi.mock("next/navigation", () => ({
  usePathname: () => "/support/incidents/inc-1",
  useSearchParams: () => new URLSearchParams(),
  useRouter: () => ({ replace: vi.fn() }),
}));

vi.mock("@/features/session/session-provider", () => ({
  useSession: () => sessionState,
}));

function BreadcrumbLeafProbe() {
  const leaf = useBreadcrumbLeaf();
  return <output data-testid="breadcrumb-leaf">{leaf ?? ""}</output>;
}

const INCIDENT_ID = "01a25ed2-0099-7000-8000-000000000099";

function makeIncident(title = "Gián đoạn thanh toán VNPAY") {
  return {
    incident: {
      incidentId: INCIDENT_ID,
      code: "SC261214RT001",
      title,
      status: "OPEN" as const,
      revision: 1,
      createdAt: "2026-12-14T05:00:00Z",
      queueNameVi: "Tiếp nhận chung",
      queueNameEn: "General intake",
      linkedTicketCount: 1,
    },
    ticketIds: [],
    tickets: [],
  };
}

afterEach(() => {
  vi.restoreAllMocks();
  vi.useRealTimers();
});

describe("Incident realtime & từ chối theo nguồn (AC-1, AC-3)", () => {
  it("AC-1: hub healthy dùng 60s + refetch khi nhận tín hiệu desk.tickets; hub unhealthy chuyển về 4s", async () => {
    const hub = createControllableRealtimeHub("healthy");
    const getSpy = vi.spyOn(api, "getSupportIncident").mockResolvedValue(makeIncident("Sự cố lần đầu"));

    const { client } = renderWithProviders(
      <RealtimeProvider hub={hub}>
        <Incident id={INCIDENT_ID} />
      </RealtimeProvider>,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Sự cố lần đầu" })).toBeVisible();
    expect(hub.listenerCount("desk.tickets")).toBe(1);

    const query = client
      .getQueryCache()
      .findAll({ queryKey: ["desk-incident"] })
      .find((entry) => entry.observers.length > 0);
    expect(query?.observers[0]?.options.refetchInterval).toBe(60_000);

    getSpy.mockResolvedValue(makeIncident("Sự cố sau tín hiệu SSE"));
    act(() => {
      hub.emit("desk.tickets");
    });
    expect(await screen.findByRole("heading", { level: 1, name: "Sự cố sau tín hiệu SSE" })).toBeVisible();

    act(() => {
      hub.setHealth("unhealthy");
    });
    await waitFor(() => {
      expect(query?.observers[0]?.options.refetchInterval).toBe(4_000);
    });
  });

  it("AC-3: 200 -> 404 -> 503 giữ ẩn tiêu đề và breadcrumb; chỉ mở lại khi GET mới trả 200; đối chứng 200 -> 503 giữ dữ liệu", async () => {
    const hub = createControllableRealtimeHub("healthy");
    const getSpy = vi.spyOn(api, "getSupportIncident").mockResolvedValue(makeIncident("Sự cố gốc"));

    const { client } = renderWithProviders(
      <RealtimeProvider hub={hub}>
        <BreadcrumbLeafProvider>
          <BreadcrumbLeafProbe />
          <Incident id={INCIDENT_ID} />
        </BreadcrumbLeafProvider>
      </RealtimeProvider>,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Sự cố gốc" })).toBeVisible();
    expect(screen.getByTestId("breadcrumb-leaf")).toHaveTextContent("SC261214RT001");

    // Đối chứng 200 -> 503: giữ nguyên dữ liệu cũ và hiện thông báo không chặn
    getSpy.mockRejectedValueOnce(new api.DeskHttpError(503));
    await act(async () => {
      await client.refetchQueries({ queryKey: ["desk-incident"] });
    });
    expect(screen.getByRole("heading", { level: 1, name: "Sự cố gốc" })).toBeVisible();
    expect(screen.getByTestId("breadcrumb-leaf")).toHaveTextContent("SC261214RT001");
    expect(screen.getByRole("alert")).toBeVisible();

    // 404 che phạm vi: ẩn ngay chi tiết và breadcrumb
    getSpy.mockRejectedValueOnce(new api.DeskHttpError(404));
    await act(async () => {
      await client.refetchQueries({ queryKey: ["desk-incident"] });
    });
    await waitFor(() => {
      expect(screen.queryByRole("heading", { name: "Sự cố gốc" })).toBeNull();
    });
    expect(screen.getByTestId("breadcrumb-leaf")).toBeEmptyDOMElement();

    // Lượt sau 503: vẫn giữ ẩn, không hiện lại dữ liệu cũ
    getSpy.mockRejectedValueOnce(new api.DeskHttpError(503));
    await act(async () => {
      await client.refetchQueries({ queryKey: ["desk-incident"] });
    });
    expect(screen.queryByRole("heading", { name: "Sự cố gốc" })).toBeNull();
    expect(screen.getByTestId("breadcrumb-leaf")).toBeEmptyDOMElement();

    // Lượt mới trả 200: mở lại với dữ liệu mới
    getSpy.mockResolvedValueOnce(makeIncident("Sự cố đã khôi phục"));
    await act(async () => {
      await client.refetchQueries({ queryKey: ["desk-incident"] });
    });
    expect(await screen.findByRole("heading", { level: 1, name: "Sự cố đã khôi phục" })).toBeVisible();
    expect(screen.getByTestId("breadcrumb-leaf")).toHaveTextContent("SC261214RT001");
  });
});
