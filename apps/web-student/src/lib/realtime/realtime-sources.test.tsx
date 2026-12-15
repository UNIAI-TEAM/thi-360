import { QueryClient } from "@tanstack/react-query";
import { act, renderHook, screen, waitFor } from "@testing-library/react";
import { createDenialStore } from "@thi360/web-kit/realtime";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiStatusError, studentPrincipalGuard } from "@/lib/api/client";
import { renderWithProviders } from "@/test/render";
import { DenialStoreProvider, useGatedQuery } from "./gated-query";
import { REALTIME_SOURCES, type StudentRealtimeSourceSpec } from "./sources";

function createDeferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function SourceProbe({
  spec,
  resource,
  siblingSpec,
  loadPrimary,
  loadSibling,
}: {
  spec: StudentRealtimeSourceSpec;
  resource: string;
  siblingSpec: StudentRealtimeSourceSpec;
  loadPrimary: () => Promise<{ label: string; count: number; href: string }>;
  loadSibling: () => Promise<{ label: string }>;
}) {
  const primary = useGatedQuery(spec.buildSource(resource), {
    queryKey: ["rt-source-probe", spec.id, resource],
    queryFn: loadPrimary,
    retry: false,
  });
  const sibling = useGatedQuery(siblingSpec.buildSource(`${resource}:sibling`), {
    queryKey: ["rt-source-sibling", siblingSpec.id, resource],
    queryFn: loadSibling,
    retry: false,
  });

  return (
    <div>
      {primary.data ? (
        <div data-testid="primary-content">
          <span>{primary.data.label}</span>
          <span>{`count:${primary.data.count}`}</span>
          <a href={primary.data.href}>detail-link</a>
        </div>
      ) : (
        <div data-testid="primary-hidden">{primary.isDenied ? "denied" : "empty"}</div>
      )}
      <div data-testid="sibling-content">{sibling.data?.label ?? "none"}</div>
      <button type="button" onClick={() => void primary.refetch()}>
        refetch-primary
      </button>
      <button type="button" onClick={() => void sibling.refetch()}>
        refetch-sibling
      </button>
    </div>
  );
}

describe("REALTIME_SOURCES (AC-8, QC-2)", () => {
  afterEach(() => {
    studentPrincipalGuard.reset();
  });

  it("sổ nguồn bao phủ mọi GET của các màn dùng kênh (#1, #4/#5, #8, #11, #14, #17, #20, #21)", () => {
    const ids = REALTIME_SOURCES.map((entry) => entry.id);
    expect(ids).toEqual([
      "#1-preparing",
      "#4/#5-attempt-player",
      "#8-attempt-result",
      "#11-ai-explanations",
      "#14-practice-commentary",
      "#17-notifications-unread",
      "#17-notifications-list",
      "#20-support-ticket",
      "#20-support-messages",
      "#21-checkout-order",
    ]);
  });

  it.each(REALTIME_SOURCES)(
    "$id ($endpoint): chuỗi 200 -> 403 -> 503 -> 200 muộn -> 200 mới ẩn dữ liệu tới 200 mới, nguồn khác vẫn cập nhật",
    async (spec) => {
      const siblingSpec =
        REALTIME_SOURCES.find((candidate) => candidate.gate !== spec.gate) ?? REALTIME_SOURCES[0]!;
      const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
      const resource = `res-${spec.id}`;
      const source = spec.buildSource(resource);

      const loadPrimary = vi.fn<() => Promise<{ label: string; count: number; href: string }>>();
      let siblingVersion = 1;
      const loadSibling = vi.fn(async () => ({ label: `sibling-v${siblingVersion}` }));

      // 1. Initial 200
      loadPrimary.mockResolvedValueOnce({
        label: `secret-${spec.id}`,
        count: 7,
        href: `/secret/${spec.id}`,
      });

      const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
      renderWithProviders(
        <DenialStoreProvider store={store}>
          <SourceProbe
            spec={spec}
            resource={resource}
            siblingSpec={siblingSpec}
            loadPrimary={loadPrimary}
            loadSibling={loadSibling}
          />
        </DenialStoreProvider>,
        { client },
      );

      expect(await screen.findByText(`secret-${spec.id}`)).toBeVisible();
      expect(screen.getByText("count:7")).toBeVisible();
      expect(screen.getByRole("link", { name: "detail-link" })).toHaveAttribute(
        "href",
        `/secret/${spec.id}`,
      );
      expect(screen.getByTestId("sibling-content")).toHaveTextContent("sibling-v1");

      // Start an in-flight GET BEFORE 403 arrives (simulating a stale 200 resolving later)
      const staleGen = store.begin(source);
      const staleDeferred = createDeferred<{ label: string; count: number; href: string }>();

      // 2. 403 resource denial -> immediately hides data, count, link
      loadPrimary.mockRejectedValueOnce(new ApiStatusError(403, "Forbidden", { code: "RESOURCE_DENIED" }));
      await act(async () => {
        screen.getByRole("button", { name: "refetch-primary" }).click();
      });

      await waitFor(() => {
        expect(screen.getByTestId("primary-hidden")).toHaveTextContent("denied");
      });
      expect(screen.queryByText(`secret-${spec.id}`)).toBeNull();
      expect(screen.queryByText("count:7")).toBeNull();
      expect(screen.queryByRole("link", { name: "detail-link" })).toBeNull();

      // Sibling source on the same screen still updates normally
      siblingVersion = 2;
      await act(async () => {
        screen.getByRole("button", { name: "refetch-sibling" }).click();
      });
      await waitFor(() => {
        expect(screen.getByTestId("sibling-content")).toHaveTextContent("sibling-v2");
      });

      // 3. Subsequent 503 -> stays hidden
      loadPrimary.mockRejectedValueOnce(new ApiStatusError(503, "Unavailable"));
      await act(async () => {
        screen.getByRole("button", { name: "refetch-primary" }).click();
      });
      await waitFor(() => expect(loadPrimary).toHaveBeenCalledTimes(3));
      expect(screen.getByTestId("primary-hidden")).toHaveTextContent("denied");
      expect(screen.queryByText(`secret-${spec.id}`)).toBeNull();

      // 4. Stale 200 (started BEFORE 403) resolves -> must NOT reopen or reveal data
      staleDeferred.resolve({
        label: `stale-${spec.id}`,
        count: 99,
        href: `/stale/${spec.id}`,
      });
      await act(async () => {
        await staleDeferred.promise;
        expect(store.recordSuccess(source, staleGen)).toBe(false);
        expect(store.accepts(source, staleGen)).toBe(false);
      });
      expect(screen.getByTestId("primary-hidden")).toHaveTextContent("denied");
      expect(screen.queryByText(`secret-${spec.id}`)).toBeNull();
      expect(screen.queryByText(`stale-${spec.id}`)).toBeNull();

      // 5. New 200 started AFTER 403 -> restores fresh data
      loadPrimary.mockResolvedValueOnce({
        label: `fresh-${spec.id}`,
        count: 12,
        href: `/fresh/${spec.id}`,
      });
      await act(async () => {
        screen.getByRole("button", { name: "refetch-primary" }).click();
      });
      expect(await screen.findByText(`fresh-${spec.id}`)).toBeVisible();
      expect(screen.getByText("count:12")).toBeVisible();
      expect(screen.getByRole("link", { name: "detail-link" })).toHaveAttribute(
        "href",
        `/fresh/${spec.id}`,
      );
    },
  );

  it.each(REALTIME_SOURCES)(
    "$id ($endpoint): đối chứng 200 -> 503 khi chưa bị từ chối giữ nguyên dữ liệu",
    async (spec) => {
      const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
      const resource = `ctrl-${spec.id}`;
      const loadPrimary = vi
        .fn<() => Promise<{ label: string; count: number; href: string }>>()
        .mockResolvedValueOnce({
          label: `kept-${spec.id}`,
          count: 5,
          href: `/kept/${spec.id}`,
        })
        .mockRejectedValueOnce(new ApiStatusError(503, "Unavailable"));

      const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
      renderWithProviders(
        <DenialStoreProvider store={store}>
          <SourceProbe
            spec={spec}
            resource={resource}
            siblingSpec={spec}
            loadPrimary={loadPrimary}
            loadSibling={async () => ({ label: "ok" })}
          />
        </DenialStoreProvider>,
        { client },
      );

      expect(await screen.findByText(`kept-${spec.id}`)).toBeVisible();

      await act(async () => {
        screen.getByRole("button", { name: "refetch-primary" }).click();
      });
      await waitFor(() => expect(loadPrimary).toHaveBeenCalledTimes(2));

      expect(screen.getByText(`kept-${spec.id}`)).toBeVisible();
      expect(screen.getByText("count:5")).toBeVisible();
    },
  );

  it("useDenialStore tự đặt lại khi đổi phiên (epoch tăng)", () => {
    const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
    const source = REALTIME_SOURCES[0]!.buildSource("att-epoch");
    const { result } = renderHook(() => {
      const g = store.begin(source);
      store.recordError(source, g, new ApiStatusError(403));
      return store.isDenied(source);
    });
    expect(result.current).toBe(true);

    studentPrincipalGuard.bind("principal-B");
    expect(store.isDenied(source)).toBe(false);
  });
});
