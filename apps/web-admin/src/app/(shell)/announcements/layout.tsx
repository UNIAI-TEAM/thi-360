import type { ReactNode } from "react";

import { AnnouncementPermissionGate } from "@/features/announcements/permissions";

export default function AnnouncementsLayout({ children }: { children: ReactNode }) {
  return <AnnouncementPermissionGate require="view">{children}</AnnouncementPermissionGate>;
}
