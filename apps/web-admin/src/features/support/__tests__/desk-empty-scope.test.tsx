import { afterEach, describe, expect, it, vi } from "vitest";
import { screen } from "@testing-library/react";
import * as api from "@thi360/api-client";
import { filterNavigation, NAVIGATION } from "@/lib/navigation";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { Queue } from "../queue";

const nav = vi.hoisted(() => ({ search: "", replace: vi.fn() }));
const sessionState = vi.hoisted(() => ({
  status: "ready" as const,
  session: {
    realm: "APP" as "APP" | "MASTER",
    id: "ops-no-group",
    username: "ops.nogroup",
    homeUrl: "/",
    permissions: ["SUPPORT.VIEW", "SUPPORT.MODIFY", "REPORT.VIEW"],
  },
}));

vi.mock("next/navigation", () => ({
  usePathname: () => "/support",
  useSearchParams: () => new URLSearchParams(nav.search),
  useRouter: () => ({ replace: nav.replace }),
}));

vi.mock("@/features/session/session-provider", () => ({
  useSession: () => sessionState,
}));

afterEach(() => {
  vi.restoreAllMocks();
  nav.search = "";
  nav.replace.mockClear();
  history.replaceState(null, "", "/");
});

describe("Desk empty scope for operations user without support teams (AC-5)", () => {
  it("hides Support desk menu entry when operations user has SUPPORT.VIEW but no support team", () => {
    const permissions = new Set(["SUPPORT.VIEW", "SUPPORT.MODIFY", "REPORT.VIEW"]);
    const entries = new Set<"desk" | "reports" | "journal">();
    const visibleIds = filterNavigation(NAVIGATION, permissions, [], entries).flatMap((group) =>
      group.items.map((item) => item.id),
    );
    expect(visibleIds).not.toContain("desk");
    expect(visibleIds).not.toContain("supportGroups");
  });

  it("shows friendly no-support-team empty state on /support without errors in vi and en", async () => {
    vi.spyOn(api, "searchSupportQueue").mockResolvedValue({
      items: [],
      total: 0,
      stateCounts: { all: 0, newTickets: 0, inProgress: 0, resolved: 0 },
    });
    vi.spyOn(globalThis, "fetch").mockImplementation(
      async () =>
        new Response(JSON.stringify({ desk: false, reports: false, journal: false }), {
          status: 200,
          headers: { "content-type": "application/json" },
        }),
    );

    const { unmount } = renderWithProviders(<Queue />);
    expect(await screen.findByText("Bạn chưa thuộc nhóm hỗ trợ nào")).toBeVisible();
    expect(
      screen.getByText(/chưa được phân vào nhóm hỗ trợ nào/i),
    ).toBeVisible();
    expect(screen.queryByRole("alert")).toBeNull();
    unmount();

    renderWithProviders(<Queue />, { locale: "en", messages: enMessages });
    expect(
      await screen.findByText("You are not assigned to any support team yet"),
    ).toBeVisible();
    expect(
      screen.getByText(/not been assigned to any support team yet/i),
    ).toBeVisible();
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("keeps standard empty queue explanation when user belongs to at least one support team", async () => {
    vi.spyOn(api, "searchSupportQueue").mockResolvedValue({
      items: [],
      total: 0,
      stateCounts: { all: 0, newTickets: 0, inProgress: 0, resolved: 0 },
    });
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify({ desk: true, reports: false, journal: false }), {
        status: 200,
        headers: { "content-type": "application/json" },
      }),
    );

    renderWithProviders(<Queue />);
    expect(
      await screen.findByText("Phiếu mới sẽ xuất hiện tại đây khi có yêu cầu hỗ trợ."),
    ).toBeVisible();
    expect(screen.queryByText("Bạn chưa thuộc nhóm hỗ trợ nào")).toBeNull();
  });
});
