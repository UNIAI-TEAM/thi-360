"use client";

import type { ReactNode } from "react";

import { ShellContentSkeleton } from "@/components/shell-content-skeleton";
import { ForbiddenView } from "@/features/session/forbidden-view";
import { usePermissions, useSession } from "@/features/session/session-provider";

export interface AnnouncementAccess {
  isLoading: boolean;
  isPlatformAdmin: boolean;
  canView: boolean;
  canModify: boolean;
}

export function useAnnouncementAccess(): AnnouncementAccess {
  const session = useSession();
  const { isLoading, can } = usePermissions();
  const isPlatformAdmin = session.status === "ready" && session.session.realm === "MASTER";
  const canModify = isPlatformAdmin || can("ANNOUNCEMENT.MODIFY");
  const canView = canModify || can("ANNOUNCEMENT.VIEW");

  return {
    isLoading,
    isPlatformAdmin,
    canView,
    canModify,
  };
}

export function AnnouncementPermissionGate({
  require,
  children,
}: {
  require: "view" | "modify";
  children: ReactNode;
}) {
  const { isLoading, canView, canModify } = useAnnouncementAccess();
  const allowed = require === "modify" ? canModify : canView;
  if (allowed) return children;
  return isLoading ? <ShellContentSkeleton /> : <ForbiddenView />;
}
