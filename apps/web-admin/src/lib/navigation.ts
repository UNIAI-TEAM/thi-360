import {
  CalendarDays,
  ChartColumn,
  ClipboardCheck,
  ClipboardList,
  FileQuestion,
  GraduationCap,
  Headset,
  History,
  LayoutDashboard,
  List,
  Megaphone,
  Package,
  Receipt,
  Shield,
  SlidersVertical,
  Sparkles,
  Tag,
  Timer,
  Users,
  UsersRound,
  type LucideIcon,
} from "lucide-react";
import { hasPermission, type PermissionRequirement } from "@/features/session/permissions";

/**
 * Menu chính của web admin, nguồn duy nhất cho sidebar, breadcrumb và lối tắt ở Bảng điều khiển.
 *
 * Chữ hiển thị nằm trong `messages/vi.json` và `messages/en.json`: nhóm `nav.groups.<id>`,
 * mục `nav.items.<id>.label`, và `nav.items.<id>.description` cho mục hiện thành lối tắt.
 *
 * Mỗi task thêm đúng mục của mình vào nhóm (Người dùng: T09 Tài khoản, T10 Lớp học;
 * Nội dung: đợt 2 Ngân hàng câu hỏi, Bài thi, T15 Cấu hình chung; Hệ thống: T08 Phân quyền, T17 Tùy chỉnh giao diện).
 * Ẩn mục theo quyền chỉ để tiện dùng; backend mới là nơi chặn.
 */

export type OperationId = "desk" | "reports" | "journal";

type NavIdentity = { scoped: true; id: OperationId } | { scoped?: false; id: string };

export type NavItem = NavIdentity & {
  href: string;
  icon: LucideIcon;
  /** Mã quyền hoặc danh sách "có một trong các mã". `null`: mọi người dùng trang quản trị đều thấy. */
  permission: PermissionRequirement | null;
  /** Đặt `true` cho mục không hiện thành thẻ lối tắt (chính trang Bảng điều khiển). */
  excludeFromShortcuts?: boolean;
  /** Đường dẫn con thuộc mục menu khác để không làm sáng nhầm mục cha ở sidebar. */
  excludePrefixes?: readonly string[];
};

export interface NavGroup {
  id: string;
  items: readonly NavItem[];
}

export const NAVIGATION: readonly NavGroup[] = [
  {
    id: "overview",
    items: [
      {
        id: "dashboard",
        href: "/",
        icon: LayoutDashboard,
        permission: null,
        excludeFromShortcuts: true,
      },
    ],
  },
  {
    id: "users",
    items: [
      {
        id: "accounts",
        href: "/users",
        icon: Users,
        permission: "USER.VIEW",
      },
      {
        id: "classes",
        href: "/classes",
        icon: GraduationCap,
        permission: "CLASS.VIEW",
      },
    ],
  },
  {
    id: "content",
    items: [
      {
        id: "questions",
        href: "/questions",
        icon: FileQuestion,
        permission: "QUESTION.VIEW",
      },
      {
        id: "exams",
        href: "/exams",
        icon: ClipboardList,
        permission: "EXAM.VIEW",
      },
      {
        id: "grading",
        href: "/grading",
        icon: ClipboardCheck,
        permission: ["GRADING.VIEW", "GRADING.MODIFY", "GRADING.MANAGE"],
      },
      {
        id: "catalog",
        href: "/catalog",
        icon: List,
        permission: "CATALOG.VIEW",
      },
    ],
  },
  {
    id: "commerce",
    items: [
      {
        id: "promotions",
        href: "/promotions",
        icon: Tag,
        permission: "PROMOTION.VIEW",
      },
      {
        id: "orders",
        href: "/orders",
        icon: Receipt,
        permission: "ORDER.VIEW",
      },
      {
        id: "bundles",
        href: "/bundles",
        icon: Package,
        permission: "EXAM.VIEW",
      },
    ],
  },
  {
    id: "operations",
    items: [
      { id: "attempts", href: "/attempts", icon: Timer, permission: "ATTEMPT.VIEW" },
      {
        id: "desk",
        scoped: true,
        href: "/support",
        icon: Headset,
        permission: "SUPPORT.VIEW",
        excludePrefixes: ["/support/groups", "/support/holidays"],
      },
      { id: "supportGroups", href: "/support/groups", icon: UsersRound, permission: "SUPPORT.MANAGE" },
      {
        id: "supportHolidays",
        href: "/support/holidays",
        icon: CalendarDays,
        permission: ["SUPPORT.VIEW", "SUPPORT.MANAGE"],
      },
      { id: "reports", scoped: true, href: "/reports", icon: ChartColumn, permission: "REPORT.VIEW" },
      { id: "announcements", href: "/announcements", icon: Megaphone, permission: "ANNOUNCEMENT.VIEW" },
    ],
  },
  {
    id: "system",
    items: [
      { id: "journal", scoped: true, href: "/audit", icon: History, permission: "AUDIT.VIEW" },
      {
        id: "rbac",
        href: "/rbac",
        icon: Shield,
        permission: ["ROLE.VIEW", "PERMISSION.VIEW"],
      },
      {
        id: "appearance",
        href: "/appearance",
        icon: SlidersVertical,
        permission: "APPEARANCE.MODIFY",
      },
      {
        id: "aiConfig",
        href: "/ai-config",
        icon: Sparkles,
        permission: "AI_CONFIG.MANAGE",
      },
    ],
  },
];

/**
 * Mục đã có trong menu nhưng trang chưa có: ẩn ở sidebar và lối tắt ở Bảng điều khiển dù người dùng đủ quyền
 * (plan B8). FA-4 đã mở trang Lượt thi nên danh sách này rỗng.
 */
export const HIDDEN_NAV_ITEMS: readonly string[] = [];

/** Intersection of mounted routes and the current server-confirmed read scopes. */
interface OperationAccess {
  readonly entries: ReadonlySet<OperationId>;
  readonly permissions: ReadonlySet<string>;
}

function isVisible(item: NavItem, granted: ReadonlySet<string>, entries?: ReadonlySet<OperationId>) {
  return (
    (!item.scoped || entries?.has(item.id) === true) &&
    (item.permission === null || hasPermission(granted, item.permission))
  );
}

/**
 * Giữ các mục người dùng có quyền và không nằm trong danh sách ẩn; nhóm không còn mục nào thì bỏ. `hiddenItems`
 * mặc định là `HIDDEN_NAV_ITEMS`.
 */
export function filterNavigation(
  groups: readonly NavGroup[],
  granted: ReadonlySet<string>,
  hiddenItems: readonly string[] = HIDDEN_NAV_ITEMS,
  entries?: ReadonlySet<OperationId>,
): NavGroup[] {
  return groups
    .map((group) => ({
      ...group,
      items: group.items.filter((item) => !hiddenItems.includes(item.id) && isVisible(item, granted, entries)),
    }))
    .filter((group) => group.items.length > 0);
}

/** Các mục hiện thành thẻ lối tắt, đã lọc theo quyền, giữ thứ tự menu. */
export function shortcutItems(
  groups: readonly NavGroup[],
  granted: ReadonlySet<string>,
  entries?: ReadonlySet<OperationId>,
): NavItem[] {
  return filterNavigation(groups, granted, HIDDEN_NAV_ITEMS, entries)
    .flatMap((group) => group.items)
    .filter((item) => !item.excludeFromShortcuts);
}

export function isActivePath(item: NavItem, pathname: string): boolean {
  if (item.href === "/") return pathname === "/";
  if (item.excludePrefixes?.some((prefix) => pathname === prefix || pathname.startsWith(`${prefix}/`))) {
    return false;
  }
  return pathname === item.href || pathname.startsWith(`${item.href}/`);
}

export interface BreadcrumbTrail {
  group: NavGroup;
  item: NavItem;
}

/** Nhóm và mục khớp đường dẫn (mục có `href` dài nhất thắng); `null` nếu không thuộc menu. */
export function resolveBreadcrumb(
  groups: readonly NavGroup[],
  pathname: string,
  access?: OperationAccess,
): BreadcrumbTrail | null {
  let best: BreadcrumbTrail | null = null;
  for (const group of groups) {
    for (const item of group.items) {
      if (item.scoped && (!access || !isVisible(item, access.permissions, access.entries))) continue;
      if (!isActivePath(item, pathname)) continue;
      if (!best || item.href.length > best.item.href.length) best = { group, item };
    }
  }
  return best;
}
