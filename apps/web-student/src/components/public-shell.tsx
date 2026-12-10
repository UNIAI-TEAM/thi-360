import { cn } from "@thi360/ui";
import type { ReactNode } from "react";
import { AuthBackdrop } from "@/features/auth/auth-backdrop";
import { PublicFooter } from "./public-footer";
import { PublicStudentHeader } from "./public-student-header";
import styles from "./public-shell.module.css";

/** Khung chung của trang công khai (`/`, `/exams`, `/exams/<code>`): thanh đầu trang theo phiên tùy chọn, một `<main>`, chân trang. */
export function PublicShell({
  children,
  mainClassName,
  variant = "default",
}: {
  children: ReactNode;
  mainClassName?: string;
  variant?: "default" | "landing";
}) {
  const isLanding = variant === "landing";
  return (
    <div className={cn(styles.artPalette, "flex min-h-screen flex-col text-text", isLanding ? styles.landing : "bg-page")}>
      {isLanding && <AuthBackdrop className="fixed" showFloor={false} />}
      <PublicStudentHeader variant={variant} />
      <main id={isLanding ? "landing-main" : undefined} tabIndex={isLanding ? -1 : undefined} className={cn("flex flex-1 flex-col", mainClassName)}>{children}</main>
      <PublicFooter variant={variant} />
    </div>
  );
}
