import type { ReactNode } from "react";

import { AnnouncementPermissionGate } from "@/features/announcements/permissions";

export default function NewAnnouncementLayout({ children }: { children: ReactNode }) {
  return <AnnouncementPermissionGate require="modify">{children}</AnnouncementPermissionGate>;
}
