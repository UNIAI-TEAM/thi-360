"use client";

import { BrandWordmark, Button, cn, focusRing, LocaleSwitcher, ThemeToggle } from "@thi360/ui";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { ChartLine, Compass, History, NotebookPen, Receipt, ShoppingCart } from "lucide-react";
import { usePathname } from "next/navigation";
import "./student-header.css";
import { withCallbackUrl } from "@/features/account/account-links";
import { useCartForAccount } from "@/features/cart/use-cart";
import { StudentUserMenu, StudentUserMenuPlaceholder } from "@/features/home/student-user-menu";
import { NotificationBell } from "@/features/notifications/notification-bell";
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

/**
 * Một thanh đầu trang cho mọi màn học viên (UNI-3169). `landing`: bản tiếp thị cho khách ở trang chủ công khai; học viên
 * đã đăng nhập luôn thấy cùng một bản ứng dụng. `skipTo`: đích của liên kết "Bỏ qua tới nội dung" khi trang có vùng đó.
 */
export function StudentHeader({
  account,
  variant = "default",
  skipTo,
}: {
  account: HeaderAccount;
  variant?: "default" | "landing";
  skipTo?: string;
}) {
  const common = useTranslations("common");
  const ws = useTranslations("workspace");
  const t = useTranslations("header");
  const cartT = useTranslations("cart");
  const catalog = useTranslations("storefront.catalog");
  const pathname = usePathname();
  // Khách mở Đăng nhập, Đăng ký từ trang con (chi tiết bài thi) thì quay lại đúng trang đó; ở `/` về trang chủ theo vai trò.
  const here = pathname && pathname !== "/" ? pathname : null;
  const isLanding = variant === "landing";
  const studentNav = account.kind === "user" && account.session.access === "EXAM";
  const showCart = studentNav || account.kind === "guest";
  const cart = useCartForAccount(studentNav ? account.session.id : null);
  const marketing = isLanding && !studentNav;
  const skipHref = isLanding ? "#landing-main" : skipTo;
  // Trên trang hỗ trợ, trang đã tự đọc quyền gửi phiếu; menu trỏ về chính trang này, không đọc lại.
  const onSupport = pathname?.startsWith("/account/support") ?? false;
  const intakeHref = useSupportHref(studentNav && !onSupport ? account.session.id : null);
  const supportHref = onSupport ? "/account/support" : intakeHref;
  const activeKey = activeNavKey(pathname);
  const exploreActive = pathname === "/exams";
  const cartActive = pathname === "/cart";
  return (
    <header className={cn("border-b border-border bg-surface", marketing ? "sticky top-0 z-30" : "workspace-head")}>
      {skipHref && <a href={skipHref} className="sr-only focus:not-sr-only focus:absolute focus:top-1 focus:left-2 focus:z-50 focus:rounded-md focus:bg-surface focus:p-3">{ws("skip")}</a>}
      <div
        className={cn(
          studentContainer,
          marketing
            ? "flex min-h-15 flex-wrap items-center gap-x-1 gap-y-1 py-2 sm:gap-x-6 md:min-h-19 lg:gap-x-11"
            : "workspace-head-inner",
        )}
      >
        <Link href="/" className={cn("inline-flex items-center rounded-sm pointer-coarse:min-h-11", focusRing, !marketing && "workspace-brand")}>
          <BrandWordmark
            alt={common("appName")}
            className={marketing ? "h-auto w-21 min-[370px]:w-25 md:w-35" : "h-auto w-21 min-[370px]:w-25 sm:h-9 sm:w-auto"}
          />
        </Link>

        {/* Điều hướng là các trang của học viên: tài khoản quản trị chỉ có menu tài khoản, không có mục dẫn tới trang bị chặn. */}
        {marketing && (
          <nav aria-label={t("nav.label")} className="hidden items-center gap-6 text-label font-semibold text-text-secondary md:flex">
            <Link href="/exams" className={cn("inline-flex min-h-11 items-center hover:text-primary-text hover:underline", focusRing)}>{catalog("title")}</Link>
            <Link href="#faq" className={cn("inline-flex min-h-11 items-center hover:text-primary-text hover:underline", focusRing)}>{t("faq")}</Link>
          </nav>
        )}
        {studentNav && (
          <nav aria-label={t("nav.label")} className="workspace-nav">
            <ul>
              {NAV_ITEMS.map((item) => {
                const active = item.key === activeKey;
                return (
                  <li key={item.key}>
                    <Link
                      href={item.href}
                      aria-current={active ? "page" : undefined}
                      className={cn(
                        "relative flex min-h-11 items-center justify-center gap-2 px-3 text-label transition-colors duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none",
                        active ? "font-semibold text-primary-text" : "font-medium text-text-secondary hover:text-text",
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

        <div className={cn("ml-auto flex items-center", marketing ? "gap-1 sm:gap-3" : "gap-2 sm:gap-3", !marketing && "workspace-tools")}>
          {studentNav && (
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
          {showCart && (
            <Link
              href={studentNav ? "/cart" : withCallbackUrl("/login", "/cart")}
              aria-current={studentNav && cartActive ? "page" : undefined}
              aria-label={
                studentNav && cart.lineCount > 0
                  ? cartT("headerLabelWithCount", { count: cart.lineCount })
                  : cartT("headerLabel")
              }
              className={cn(
                "relative inline-flex size-9 shrink-0 items-center justify-center rounded-full border border-border bg-surface text-text-secondary transition-colors duration-(--duration-fast) ease-(--ease-out) hover:border-border-strong hover:bg-subtle hover:text-text pointer-coarse:after:absolute pointer-coarse:after:-inset-1.25",
                studentNav &&
                  cartActive &&
                  "border-primary-600 bg-primary-50 text-primary-text ring-2 ring-primary-text ring-offset-2 ring-offset-surface",
                focusRing,
              )}
            >
              <ShoppingCart aria-hidden className="size-4.5" />
              {studentNav && cart.lineCount > 0 && (
                <span
                  aria-hidden="true"
                  data-cart-count={cart.lineCount}
                  className="absolute -top-1 -right-1 inline-flex h-5 min-w-5 items-center justify-center rounded-full bg-primary-fill px-1 text-caption leading-none font-bold text-on-primary tabular-nums"
                >
                  {cart.lineCount}
                </span>
              )}
            </Link>
          )}
          <div className={cn("flex items-center", marketing || account.kind === "guest" ? "gap-0.5 sm:gap-2" : "gap-2")}>
            <ThemeToggle className={marketing ? "border-transparent bg-transparent" : undefined} />
            <LocaleSwitcher className={marketing ? "border-transparent bg-transparent" : undefined} />
          </div>
          {studentNav && <NotificationBell userId={account.session.id} />}
          {account.kind === "loading" && <StudentUserMenuPlaceholder />}
          {account.kind === "user" && <StudentUserMenu session={account.session} supportHref={supportHref} />}
          {account.kind === "guest" && (
            <div className="flex items-center gap-0.5 sm:gap-2">
              <Button
                asChild
                variant={marketing ? "link" : "secondary"}
                className={cn(
                  "h-11 px-1.5 text-field-label sm:px-4 sm:text-label",
                  marketing && "rounded-none border-l border-border text-text",
                )}
              >
                <Link href={withCallbackUrl("/login", here)}>{t("login")}</Link>
              </Button>
              <Button asChild className="h-11 px-2 text-field-label sm:px-4 sm:text-label">
                <Link href={withCallbackUrl("/register", here)}>{t("register")}</Link>
              </Button>
            </div>
          )}
        </div>
      </div>
    </header>
  );
}
