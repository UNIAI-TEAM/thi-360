import type { ReactNode } from "react";
import { StudentWorkspaceShell } from "@/components/student-workspace-shell";

export default function StudentWorkspaceLayout({ children }: { children: ReactNode }) {
  return <StudentWorkspaceShell>{children}</StudentWorkspaceShell>;
}
