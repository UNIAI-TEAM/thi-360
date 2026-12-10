"use client";

import { BrandWordmark, Button, cn, focusRing, LocaleSwitcher, ThemeToggle } from "@thi360/ui";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { ChartLine, Compass, History, NotebookPen, Receipt } from "lucide-react";
import { usePathname } from "next/navigation";
import { withCallbackUrl } from "@/features/account/account-links";
import { StudentUserMenu, StudentUserMenuPlaceholder } from "@/features/home/student-user-menu";
import { useSupportHref } from "@/features/support/entry-link";
import type { StudentSession } from "@/features/session/api";
import { studentContainer } from "@/lib/styles";

/**
 * Tài khoản ở góc phải thanh đầu trang. `loading`: phiên đang tải (giữ chỗ cùng cỡ nút tài khoản); `guest`: khách
 * (Đăng nhập, Đăng ký); `user`: đã đăng nhập (mục điều hướng và menu tài khoản); `none`: không hiện gì (trang đòi
 * phiên mà tải phiên lỗi, thông báo lỗi nằm trong trang).
 */
export type HeaderAccount =
  | { kind: "loading" }
  | { kind: "guest" }
  | { kind: "none" }
  | { kind: "user"; session: StudentSession };

/** Mục điều hướng của học viên. Hồ sơ nằm trong menu tài khoản (UNI-3149). */
const NAV_ITEMS = [
  { key: "myExams", href: "/home", icon: NotebookPen },
  { key: "history", href: "/history", icon: History },
  { key: "analysis", href: "/history/analysis", icon: ChartLine },
  { key: "orders", href: "/account/orders", icon: Receipt },
] as const;

/** Mục đang mở = mục có đường dẫn khớp dài nhất (Phân tích `/history/analysis` nằm dưới Lịch sử `/history`). */
function activeNavKey(pathname: string | null) {
  if (!pathname) return null;
  const matches = NAV_ITEMS.filter((item) => pathname === item.href || pathname.startsWith(`${item.href}/`));
  return matches.sort((left, right) => right.href.length - left.href.length)[0]?.key ?? null;
}

export function StudentHeader({
  account,
  variant = "default",
}: {
  account: HeaderAccount;
  variant?: "default" | "landing" | "workspace";
}) {
  const common = useTranslations("common");
  const ws = useTranslations("workspace");
  const t = useTranslations("header");
  const catalog = useTranslations("storefront.catalog");
  const pathname = usePathname();
  // Khách mở Đăng nhập, Đăng ký từ trang con (chi tiết bài thi) thì quay lại đúng trang đó; ở `/` về trang chủ theo vai trò.
  const here = pathname && pathname !== "/" ? pathname : null;
  const isLanding = variant === "landing";

  const workspace = variant === "workspace";
  const studentNav = account.kind === "user" && account.session.access === "EXAM";
  // Trên trang hỗ trợ, trang đã tự đọc quyền gửi phiếu; menu trỏ về chính trang này, không đọc lại.
  const onSupport = pathname?.startsWith("/account/support") ?? false;
  const intakeHref = useSupportHref(studentNav && !onSupport ? account.session.id : null);
  const supportHref = onSupport ? "/account/support" : intakeHref;
  const activeKey = activeNavKey(pathname);
  const exploreActive = pathname === "/exams";
  return (
    <header className={cn("border-b border-border bg-surface", workspace ? "workspace-head" : "sticky top-0 z-30")}>
      {(workspace || isLanding) && <a href={workspace ? "#student-work" : "#landing-main"} className="sr-only focus:not-sr-only focus:absolute focus:top-1 focus:left-2 focus:z-50 focus:rounded-md focus:bg-surface focus:p-3">{ws("skip")}</a>}
      <div
        className={cn(
          studentContainer,
          workspace ? "workspace-head-inner" : "flex flex-wrap items-center gap-y-1",
          isLanding && "min-h-15 gap-x-1 py-2 sm:gap-x-6 md:min-h-19 lg:gap-x-11",
          variant === "default" && "gap-x-6 py-3",
        )}
      >
        <Link href="/" className={cn("inline-flex items-center rounded-sm pointer-coarse:min-h-11", focusRing, workspace && "workspace-brand")}>
          <BrandWordmark alt={common("appName")} className={isLanding ? "h-auto w-21 min-[370px]:w-25 md:w-35" : "h-9"} />
        </Link>

        {/* Điều hướng là các trang của học viên: tài khoản quản trị chỉ có menu tài khoản, không có mục dẫn tới trang bị chặn. */}
        {isLanding && !studentNav && (
          <nav aria-label={t("nav.label")} className="hidden items-center gap-6 text-label font-semibold text-text-secondary md:flex">
            <Link href="/exams" className={cn("inline-flex min-h-11 items-center hover:text-primary-text hover:underline", focusRing)}>{catalog("title")}</Link>
            <Link href="#faq" className={cn("inline-flex min-h-11 items-center hover:text-primary-text hover:underline", focusRing)}>{t("faq")}</Link>
          </nav>
        )}
        {studentNav && (
          <nav aria-label={t("nav.label")} className={workspace ? "workspace-nav" : "order-last basis-full md:order-none md:basis-auto md:flex-1"}>
            <ul className={workspace ? undefined : "flex flex-wrap gap-1"}>
              {NAV_ITEMS.map((item) => {
                const active = item.key === activeKey;
                return (
                  <li key={item.key}>
                    <Link
                      href={item.href}
                      aria-current={active ? "page" : undefined}
                      className={cn(
                        workspace
                          ? "relative flex min-h-11 items-center justify-center gap-2 px-3 text-label transition-colors duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none"
                          : "flex min-h-11 items-center gap-2 rounded-md border-b-2 px-3 text-label font-medium transition-colors duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none",
                        workspace ? (active ? "font-semibold text-primary-text" : "font-medium text-text-secondary hover:text-text") : active
                          ? "border-primary-text text-primary-text"
                          : "border-transparent text-text-secondary hover:text-text",
                        focusRing,
                      )}
                    >
                      <item.icon aria-hidden className="size-4" />
                      {t(`nav.${item.key}`)}
                    </Link>
                  </li>
                );
              })}
            </ul>
          </nav>
        )}

        <div className={cn("ml-auto flex items-center", isLanding ? "gap-1 sm:gap-3" : "gap-2 sm:gap-3", workspace && "workspace-tools")}>
          {(workspace || variant === "default") && studentNav && (
            <Button
              asChild
              variant="primary"
              size="sm"
              className={cn(
                "w-9 rounded-full px-0 pointer-coarse:after:absolute pointer-coarse:after:-inset-1.25 sm:w-auto sm:px-3.5",
                exploreActive && "ring-2 ring-primary-text ring-offset-2 ring-offset-surface underline underline-offset-4",
              )}
            >
              <Link href="/exams" aria-current={exploreActive ? "page" : undefined}>
                <Compass aria-hidden />
                <span className="sr-only sm:not-sr-only">{t("explore")}</span>
              </Link>
            </Button>
          )}
          <div className={cn("flex items-center", isLanding ? "gap-0.5 sm:gap-2" : "gap-2")}>
            <ThemeToggle className={isLanding ? "border-transparent bg-transparent" : undefined} />
            <LocaleSwitcher className={isLanding ? "border-transparent bg-transparent" : undefined} />
          </div>
          {account.kind === "loading" && <StudentUserMenuPlaceholder />}
          {account.kind === "user" && <StudentUserMenu session={account.session} supportHref={supportHref} />}
          {account.kind === "guest" && (
            <div className={cn("flex items-center", isLanding ? "gap-0.5 sm:gap-2" : "gap-2")}>
              <Button asChild variant={isLanding ? "link" : "secondary"} className={cn("h-11", isLanding && "rounded-none border-l border-border px-1.5 text-field-label text-text sm:px-4 sm:text-label")}>
                <Link href={withCallbackUrl("/login", here)}>{t("login")}</Link>
              </Button>
              <Button asChild className={cn("h-11", isLanding && "px-2 text-field-label sm:px-4 sm:text-label")}>
                <Link href={withCallbackUrl("/register", here)}>{t("register")}</Link>
              </Button>
            </div>
          )}
        </div>
      </div>
    </header>
  );
}
