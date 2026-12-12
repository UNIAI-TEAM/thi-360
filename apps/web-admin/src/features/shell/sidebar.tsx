"use client";

import { BrandWordmark, cn, focusRing, Tooltip, useSlidingTabIndicator } from "@thi360/ui";
import {
  Workflow,
  BookOpen,
  LayoutDashboard,
  ChevronsDownUp,
  ChevronsUpDown,
  PanelLeftClose,
  PanelLeftOpen,
  Settings2,
  ShoppingBag,
  Users,
  type LucideIcon,
} from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { useRef, useState, type KeyboardEvent } from "react";
import { useQuery } from "@tanstack/react-query";
import { getGradingItemCounts, GRADING_QUERY_KEYS } from "@/features/grading/api";
import { canAccessGrading } from "@/features/grading/grading-tabs";
import { useSupportNewCount } from "@/features/support/notifications";
import { clearRememberedListUrl } from "@/lib/list-return";
import { filterNavigation, isActivePath, NAVIGATION, type NavGroup } from "@/lib/navigation";
import { usePermissions } from "@/features/session/session-provider";
import { RailGroup, type RailSelection } from "./rail-group";
import { useNavPreference } from "./nav-preferences";
import styles from "./shell.module.css";

const groupIcons: Record<string, LucideIcon> = {
  overview: LayoutDashboard,
  operations: Workflow,
  users: Users,
  content: BookOpen,
  commerce: ShoppingBag,
  system: Settings2,
};

export function BrandMark({ className }: { className?: string }) {
  const t = useTranslations("shell");
  return (
    <div className={className}>
      <BrandWordmark alt="" />
      <span className="sr-only">{t("brand")}</span>
    </div>
  );
}

/** A single icon beside the width control operates only on groups the user can see. */
export function GroupToggle() {
  const t = useTranslations("shell");
  const { permissions, entries } = usePermissions();
  const [saved, setSaved] = useNavPreference("openGroups", "");
  const groups = filterNavigation(NAVIGATION, permissions, undefined, entries).filter((group) => group.items.length > 1);
  if (!groups.length) return null;
  const opened = new Set(saved.split(","));
  const allOpen = groups.every((group) => opened.has(group.id));
  const label = t(allOpen ? "collapseGroups" : "expandGroups");
  const Icon = allOpen ? ChevronsDownUp : ChevronsUpDown;
  return (
    <Tooltip content={label} side="top">
      <button
        type="button"
        aria-label={label}
        onClick={() => setSaved(allOpen ? "" : groups.map((group) => group.id).join(","))}
        className={cn(
          "inline-flex size-10 shrink-0 items-center justify-center rounded-sm text-text-secondary hover:bg-subtle",
          focusRing,
        )}
      >
        <Icon aria-hidden className="size-4" />
      </button>
    </Tooltip>
  );
}

function browseRows(e: KeyboardEvent<HTMLDivElement>) {
  if (!["ArrowDown", "ArrowUp", "Home", "End"].includes(e.key) || e.altKey || e.ctrlKey || e.metaKey) return;
  const popup = (e.target as HTMLElement).closest("[data-flyout]");
  const rows = Array.from((popup ?? e.currentTarget).querySelectorAll<HTMLElement>("[data-nav-row]")).filter(
    (el) => !el.closest("[inert]") && Boolean(el.closest("[data-flyout]")) === Boolean(popup),
  );
  const i = rows.indexOf(e.target as HTMLElement);
  if (i < 0) return;
  e.preventDefault();
  rows[
    e.key === "Home"
      ? 0
      : e.key === "End"
      ? rows.length - 1
      : (rows.length + i + (e.key === "ArrowDown" ? 1 : -1)) % rows.length
  ]?.focus();
}

type NavBadge = { count: number; label: string };

function GroupLinks({
  group,
  label,
  pathname,
  badges,
  onNavigate,
}: {
  group: NavGroup;
  label: string;
  pathname: string;
  badges: Partial<Record<string, NavBadge>>;
  onNavigate: () => void;
}) {
  const t = useTranslations();
  const listRef = useRef<HTMLUListElement>(null);
  const indicatorRef = useRef<HTMLLIElement>(null);

  const activeId = group.items.find((item) => isActivePath(item, pathname))?.id ?? null;

  useSlidingTabIndicator(listRef, indicatorRef, '[aria-current="page"]', "aria-current", "vertical");

  return (
    <ul ref={listRef} className={styles.tree} aria-label={label}>
      <li
        ref={indicatorRef}
        aria-hidden="true"
        role="presentation"
        data-active-indicator=""
        data-animated="false"
        className="tab-indicator-motion z-1 border-l-2 border-primary-text opacity-0"
      />
      {group.items.map((item) => {
        const active = item.id === activeId;
        const itemBadge = badges[item.id];
        return (
          <li key={item.id}>
            <Link
              href={item.href}
              data-nav-row
              aria-current={active ? "page" : undefined}
              aria-description={itemBadge?.label}
              className={cn(
                "relative flex min-h-8 items-center gap-2 rounded-sm px-2 py-1 text-field-label text-text-secondary transition-colors duration-(--duration-fast) ease-(--ease-out) hover:bg-subtle",
                focusRing,
                active &&
                  "bg-primary-50 font-semibold text-primary-text before:absolute before:inset-y-2 before:left-0 before:border-l-2 before:border-primary-text",
              )}
              onClick={() => {
                clearRememberedListUrl(item.href);
                onNavigate();
              }}
            >
              <item.icon aria-hidden className="size-4 shrink-0" />
              {t(`nav.items.${item.id}.label`)}
              {itemBadge && (
                <span className={styles.badge} aria-label={itemBadge.label}>
                  {itemBadge.count}
                </span>
              )}
            </Link>
          </li>
        );
      })}
    </ul>
  );
}

export function NavigationGroups({
  onNavigate,
  compact = false,
  drawer = false,
}: {
  onNavigate?: () => void;
  compact?: boolean;
  drawer?: boolean;
}) {
  const t = useTranslations(),
    pathname = usePathname();
  const { isLoading, permissions, entries } = usePermissions();
  const groups = filterNavigation(NAVIGATION, permissions, undefined, entries);
  const [saved, setSaved] = useNavPreference("openGroups", "");
  const expanded = new Set(saved.split(",").filter(Boolean));
  const [flyout, setFlyout] = useState<RailSelection>(null);
  const routeKey = `${pathname}|${String(compact)}`;
  const [prevRouteKey, setPrevRouteKey] = useState(routeKey);
  if (routeKey !== prevRouteKey) {
    setPrevRouteKey(routeKey);
    if (flyout !== null) setFlyout(null);
  }
  const canGrade = canAccessGrading(permissions);
  const { data: counts } = useQuery({
    queryKey: GRADING_QUERY_KEYS.counts({}),
    queryFn: ({ signal }) => getGradingItemCounts({}, signal),
    enabled: canGrade,
  });
  const gradingCount = canGrade ? counts?.waiting ?? 0 : 0;
  const { count: supportNewCount } = useSupportNewCount();
  const badges: Partial<Record<string, NavBadge>> = {};
  if (gradingCount > 0) {
    badges.grading = { count: gradingCount, label: t("shell.waitingGrading", { count: gradingCount }) };
  }
  if (supportNewCount > 0) {
    badges.desk = { count: supportNewCount, label: t("shell.newSupportRequests", { count: supportNewCount }) };
  }
  if (isLoading)
    return (
      <p role="status" className="p-2 text-caption text-text-muted">
        {t("shell.menuLoading")}
      </p>
    );
  return (
    <div className={cn(styles.groups, compact && styles.compact)} onKeyDown={browseRows}>
      {groups.map((group) => {
        const label = t(`nav.groups.${group.id}`),
          active = group.items.some((item) => isActivePath(item, pathname));
        const one = group.items.length === 1 ? group.items[0] : undefined;
        const Icon = one?.icon ?? groupIcons[group.id] ?? LayoutDashboard;
        const groupBadges = group.items
          .map((item) => badges[item.id])
          .filter((entry): entry is NavBadge => entry !== undefined);
        const groupCount = groupBadges.reduce((sum, entry) => sum + entry.count, 0);
        const groupDescription = groupBadges.length
          ? groupBadges.map((entry) => entry.label).join(", ")
          : undefined;
        const badge =
          groupCount > 0 ? (
            <span className={styles.badge} title={groupDescription} aria-label={groupDescription}>
              {groupCount}
            </span>
          ) : null;
        if (one) {
          const name = t(`nav.items.${one.id}.label`);
          const link = (
            <Link
              href={one.href}
              data-nav-row
              aria-label={name}
              aria-description={groupDescription}
              aria-current={active ? "page" : undefined}
              data-active={active}
              onClick={() => {
                clearRememberedListUrl(one.href);
                onNavigate?.();
              }}
              className={cn(styles.row, focusRing)}
            >
              <Icon aria-hidden className="size-[18px]" />
              <span className={styles.rowLabel}>{name}</span>
              {badge}
            </Link>
          );
          return (
            <div key={group.id} className={styles.group}>
              {compact ? (
                <Tooltip content={groupDescription ? `${name} · ${groupDescription}` : name} side="right">
                  {link}
                </Tooltip>
              ) : (
                link
              )}
            </div>
          );
        }
        return (
          <RailGroup
            key={group.id}
            id={group.id}
            label={label}
            active={active}
            icon={Icon}
            compact={compact}
            inlineOpen={!compact && expanded.has(group.id)}
            preview={!drawer}
            badge={badge}
            badgeDescription={groupDescription}
            toggleInline={(next) => {
              if (next) expanded.add(group.id);
              else expanded.delete(group.id);
              setSaved(Array.from(expanded).join(","));
            }}
            selection={flyout}
            onChange={setFlyout}
          >
            <GroupLinks
              group={group}
              label={label}
              pathname={pathname}
              badges={badges}
              onNavigate={() => {
                setFlyout(null);
                onNavigate?.();
              }}
            />
          </RailGroup>
        );
      })}
    </div>
  );
}

export function Sidebar({ expanded, onToggle }: { expanded: boolean; onToggle: () => void }) {
  const t = useTranslations("shell");
  const label = t(expanded ? "collapseMenu" : "expandMenu");
  // Menu mở thì nút đã có chữ; tooltip chỉ dùng khi menu thu gọn, để không che nút mở rộng các nhóm.
  const toggle = (
    <button
      type="button"
      aria-expanded={expanded}
      aria-keyshortcuts="["
      aria-label={label}
      onClick={onToggle}
      className={cn(
        "flex min-h-10 items-center gap-2 rounded-sm px-2 text-field-label font-medium text-text-secondary hover:bg-subtle",
        !expanded && "justify-center",
        focusRing,
      )}
    >
      {expanded ? (
        <PanelLeftClose aria-hidden className="size-[18px]" />
      ) : (
        <PanelLeftOpen aria-hidden className="size-[18px]" />
      )}
      {expanded && <span>{t("collapseLabel")}</span>}
    </button>
  );
  return (
    <nav aria-label={t("menuLabel")} className={styles.nav}>
      <NavigationGroups compact={!expanded} />
      <div className={styles.footer}>
        {expanded ? (
          toggle
        ) : (
          <Tooltip content={label} side="right">
            {toggle}
          </Tooltip>
        )}
        {expanded && <GroupToggle />}
      </div>
    </nav>
  );
}
