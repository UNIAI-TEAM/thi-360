
import { cn } from "@thi360/ui";
import type { ReactNode } from "react";
import { studentContainer } from "@/lib/styles";
import "./student-workspace.css";

export function StudentWorkspaceMain({ children }: { children: ReactNode }) {
  return (
    <main id="student-work" tabIndex={-1} className={cn("workspace-page flex flex-col gap-5 py-5 outline-hidden sm:gap-6 sm:py-7", studentContainer)}>
      {children}
    </main>
  );
}
