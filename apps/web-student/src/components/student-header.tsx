"use client";

import { BrandWordmark, Button, cn, focusRing, LocaleSwitcher, ThemeToggle } from "@thi360/ui";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { BookOpen, Compass, History, Receipt, UserRound } from "lucide-react";
import { usePathname } from "next/navigation";
import { withCallbackUrl } from "@/features/account/account-links";
import { StudentUserMenu, StudentUserMenuPlaceholder } from "@/features/home/student-user-menu";
import type { StudentSession } from "@/features/session/api";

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

/** Mọi mục điều hướng của cả đợt 3 (plan B8): Bài thi của tôi, Lịch sử, Hồ sơ, Đơn của tôi. */
const NAV_ITEMS = [
  { key: "myExams", href: "/home", icon: BookOpen },
  { key: "history", href: "/history", icon: History },
  { key: "profile", href: "/account/profile", icon: UserRound },
  { key: "orders", href: "/account/orders", icon: Receipt },
] as const;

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
  const pathname = usePathname();
  // Khách mở Đăng nhập, Đăng ký từ trang con (chi tiết bài thi) thì quay lại đúng trang đó; ở `/` về trang chủ theo vai trò.
  const here = pathname && pathname !== "/" ? pathname : null;
  const isLanding = variant === "landing";

  const workspace = variant === "workspace";
  const ordered = workspace ? [NAV_ITEMS[0], NAV_ITEMS[1], NAV_ITEMS[3], NAV_ITEMS[2]] : NAV_ITEMS;
  return (
    <header
      className={cn(
        "border-b",
        workspace && "workspace-head",
        isLanding
          ? "sticky top-0 z-20 border-border/80 bg-surface/75 backdrop-blur-md"
          : "border-border bg-surface",
      )}
    >
      {workspace && <a href="#student-work" className="sr-only focus:not-sr-only focus:absolute focus:top-1 focus:left-2 focus:z-50 focus:rounded-md focus:bg-surface focus:p-3">{ws("skip")}</a>}
      {/* Đệm ngang 16px dưới `sm` để logo, hai nút tùy chọn và nút tài khoản vừa một hàng từ 320px (không xuống hàng khi phiên tải xong). */}
      <div
        className={cn(
          !workspace && "mx-auto flex flex-wrap items-center gap-x-6 gap-y-1 px-4 py-3",
          workspace ? "workspace-head-inner" : isLanding ? "w-full sm:w-[90%] sm:max-w-[90%] sm:px-0" : "max-w-[1440px] sm:px-6",
        )}
      >
        <Link href="/" className={cn("flex items-center", workspace && "workspace-brand")}>
          <BrandWordmark alt={common("appName")} className="h-9" />
        </Link>

        {/* Điều hướng là các trang của học viên: tài khoản quản trị chỉ có menu tài khoản, không có mục dẫn tới trang bị chặn. */}
        {account.kind === "user" && account.session.access === "EXAM" && (
          <nav aria-label={t("nav.label")} className={workspace ? "workspace-nav" : "order-last basis-full md:order-none md:basis-auto md:flex-1"}>
            <ul className={workspace ? undefined : "flex flex-wrap gap-1"}>
              {ordered.map((item) => {
                const active = pathname === item.href || pathname?.startsWith(`${item.href}/`);
                return (
                  <li key={item.key}>
                    <Link
                      href={item.href}
                      aria-current={active ? "page" : undefined}
                      className={cn(
                        workspace ? "flex min-h-11 items-center justify-center gap-2 rounded-full border px-3 text-label font-semibold" : "flex min-h-11 items-center rounded-md border-b-2 px-3 text-label font-medium transition-colors duration-150 motion-reduce:transition-none",
                        workspace ? (active ? "border-transparent bg-primary-fill text-on-primary" : "border-border bg-subtle text-text-secondary hover:border-border-primary hover:bg-primary-50") : active
                          ? "border-primary-text text-primary-text"
                          : "border-transparent text-text-secondary hover:text-text",
                        focusRing,
                      )}
                    >
                      {workspace && <item.icon aria-hidden className="size-4" />}
                      {t(`nav.${item.key}`)}
                    </Link>
                  </li>
                );
              })}
            </ul>
          </nav>
        )}

        <div className={cn("ml-auto flex items-center gap-3", workspace && "workspace-tools")}>
          {workspace && account.kind === "user" && account.session.access === "EXAM" && (
            <Link href="/#exams" className={cn("hidden min-h-11 items-center gap-2 rounded-md px-2 text-label font-semibold text-text-secondary hover:bg-subtle sm:inline-flex", focusRing)}><Compass aria-hidden className="size-4" />{t("explore")}</Link>
          )}
          <div className="flex items-center gap-2">
            <ThemeToggle />
            <LocaleSwitcher />
          </div>
          {account.kind === "loading" && <StudentUserMenuPlaceholder />}
          {account.kind === "user" && <StudentUserMenu session={account.session} />}
          {account.kind === "guest" && (
            <div className="flex items-center gap-2">
              <Button asChild variant="secondary" className="h-11">
                <Link href={withCallbackUrl("/login", here)}>{t("login")}</Link>
              </Button>
              <Button asChild className="h-11">
                <Link href={withCallbackUrl("/register", here)}>{t("register")}</Link>
              </Button>
            </div>
          )}
        </div>
      </div>
    </header>
  );
}
