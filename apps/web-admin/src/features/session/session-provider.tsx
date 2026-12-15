"use client";

import { useQuery } from "@tanstack/react-query";
import { createContext, type ReactNode, useContext, useMemo } from "react";
import { loadSession as defaultLoadSession, SESSION_QUERY_KEY, type SessionLoader } from "./api";
import { hasPermission, type PermissionRequirement } from "./permissions";
import type { Session } from "./types";
import type { OperationId } from "@/lib/navigation";
import { createBrowserApiClient } from "@/lib/api/client";
import { ApiStatusError, getErrorStatus } from "@/lib/api/query-client";

export type SessionState =
  | { status: "loading" }
  | { status: "error"; error: Error; retry: () => void }
  | { status: "ready"; session: Session };

interface SessionContextValue {
  state: SessionState;
  permissions: ReadonlySet<string>;
  entries?: ReadonlySet<OperationId>;
}

const EMPTY_PERMISSIONS: ReadonlySet<string> = new Set<string>();
const SessionContext = createContext<SessionContextValue | null>(null);

/**
 * Cung cấp phiên đăng nhập một lần cho cả ứng dụng. 401 và 403 do `QueryProvider` xử lý chung,
 * còn lại hiện ở trạng thái `error` để màn hình cho thử lại.
 */
export function SessionProvider({
  children,
  loadSession = defaultLoadSession,
}: {
  children: ReactNode;
  loadSession?: SessionLoader;
}) {
  const query = useQuery({
    queryKey: SESSION_QUERY_KEY,
    queryFn: () => loadSession(),
    staleTime: 60_000,
  });
  const { data, error, refetch } = query;
  const mayOpen = data?.permissions.some(code => ["SUPPORT.VIEW","REPORT.VIEW","AUDIT.VIEW"].includes(code));
  const navigation = useQuery({
    queryKey: ["operation-entries",data?.realm,data?.id,data?.permissions],
    enabled: !!mayOpen && !error,
    queryFn: async () => {
      const r = await createBrowserApiClient().GET("/api/v1/admin/operations/entries",{cache:"no-store"});
      if (!r.response.ok || !r.data) throw new ApiStatusError(r.response.status, "Navigation unavailable");
      return (["desk","reports","journal"] as const).filter(entry=>r.data?.[entry]===true);
    },
    retry:false, gcTime:0, refetchInterval:15000, refetchOnWindowFocus:"always",
  });
  // A failed poll keeps the last confirmed entries; only a refused read (401/403) withdraws them.
  const refused = navigation.isError && [401, 403].includes(getErrorStatus(navigation.error) ?? 0);
  const entries = useMemo(()=>mayOpen && !error && !refused && navigation.data
    ? new Set(navigation.data) : undefined,[mayOpen,error,refused,navigation.data]);

  const value = useMemo<SessionContextValue>(() => {
    if (data) {
      return { state: { status: "ready", session: data }, permissions: new Set(data.permissions), entries };
    }
    if (error) {
      return {
        state: { status: "error", error, retry: () => void refetch() },
        permissions: EMPTY_PERMISSIONS,
      };
    }
    return { state: { status: "loading" }, permissions: EMPTY_PERMISSIONS };
  }, [data, error, refetch, entries]);

  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}

function useSessionContext(): SessionContextValue {
  const context = useContext(SessionContext);
  if (!context) throw new Error("useSession/usePermissions must be used within <SessionProvider>.");
  return context;
}

export function useSession(): SessionState {
  return useSessionContext().state;
}

export interface PermissionsApi {
  isLoading: boolean;
  entries?: ReadonlySet<OperationId>;
  /** Mã quyền hiệu lực của tài khoản đang đăng nhập. */
  permissions: ReadonlySet<string>;
  /** `true` khi có mã (hoặc một trong các mã) được yêu cầu. Luôn `false` khi chưa có phiên. */
  can: (required: PermissionRequirement) => boolean;
}

/** Chỉ để ẩn/hiện giao diện cho tiện; backend mới là nơi chặn (RULES mục 5). */
export function usePermissions(): PermissionsApi {
  const { state, permissions, entries } = useSessionContext();
  return useMemo(
    () => ({
      isLoading: state.status === "loading",
      entries,
      permissions,
      can: (required) => hasPermission(permissions, required),
    }),
    [state.status, permissions, entries],
  );
}

/** Bản không ném lỗi khi dùng trong cây thử nghiệm tách rời không bọc `<SessionProvider>`. */
export function useOptionalPermissions(): PermissionsApi {
  const context = useContext(SessionContext);
  const status = context?.state.status ?? "ready";
  const permissions = context?.permissions ?? EMPTY_PERMISSIONS;
  return useMemo(
    () => ({
      isLoading: status === "loading",
      permissions,
      can: (required) => hasPermission(permissions, required),
    }),
    [status, permissions],
  );
}
