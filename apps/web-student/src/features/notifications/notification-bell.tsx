"use client";

import { useInfiniteQuery, useQueryClient, type InfiniteData } from "@tanstack/react-query";
import {
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
  IconButton,
  Skeleton,
  cn,
  formatDateTime,
} from "@thi360/ui";
import { ArrowRight, Bell, CheckCheck, LoaderCircle, TriangleAlert } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useMemo, useRef, useState } from "react";
import {
  loadMyNotifications,
  loadUnreadNotificationCount,
  markAllNotificationsRead,
  markNotificationRead,
  NOTIFICATIONS_LIST_QUERY_KEY,
  NOTIFICATIONS_PAGE_SIZE,
  NOTIFICATIONS_UNREAD_COUNT_QUERY_KEY,
  type AnnouncementNotificationView,
  type MarkAllNotificationsReadFn,
  type MarkNotificationReadFn,
  type NotificationsListLoader,
  type PageResponseStudentNotificationView,
  type StudentNotificationView,
  type UnreadCountLoader,
  type UnreadNotificationCountResponse,
} from "./api";
import {
  buildAnnouncementLinkHref,
  formatNotificationCopy,
  formatUnreadBadgeCount,
} from "./format";
import { useUnreadCount } from "./use-unread-count";

export interface NotificationBellProps {
  userId: string;
  loadUnreadCount?: UnreadCountLoader;
  loadNotifications?: NotificationsListLoader;
  markRead?: MarkNotificationReadFn;
  markAllRead?: MarkAllNotificationsReadFn;
}

export function NotificationBell({
  userId,
  loadUnreadCount = loadUnreadNotificationCount,
  loadNotifications = loadMyNotifications,
  markRead = markNotificationRead,
  markAllRead = markAllNotificationsRead,
}: NotificationBellProps) {
  const t = useTranslations("notifications");
  const common = useTranslations("common");
  const locale = useLocale();
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const [markingAll, setMarkingAll] = useState(false);
  const [selectedState, setSelectedState] = useState<{
    userId: string;
    item: AnnouncementNotificationView;
  } | null>(null);
  const markedReadKeysRef = useRef<Set<string>>(new Set());
  const selectedAnnouncement = selectedState?.userId === userId ? selectedState.item : null;

  const { count } = useUnreadCount({
    userId,
    enabled: Boolean(userId),
    loadUnreadCount,
  });

  const listQuery = useInfiniteQuery({
    queryKey: NOTIFICATIONS_LIST_QUERY_KEY(userId),
    initialPageParam: 0,
    queryFn: ({ pageParam }) => loadNotifications(pageParam, NOTIFICATIONS_PAGE_SIZE),
    getNextPageParam: (lastPage) =>
      lastPage.page + 1 < lastPage.totalPages ? lastPage.page + 1 : undefined,
    enabled: open && Boolean(userId),
    retry: false,
  });

  const items = useMemo(
    () => listQuery.data?.pages.flatMap((page) => page.items) ?? [],
    [listQuery.data],
  );

  const badgeText = formatUnreadBadgeCount(count);
  const triggerAriaLabel =
    count > 0 ? t("bellAriaUnread", { count: badgeText ?? String(count) }) : t("bellAria");

  function handleSelectNotification(item: StudentNotificationView) {
    const readKey = `${userId}:${item.id}`;
    const alreadyRead = item.readAt != null || markedReadKeysRef.current.has(readKey);
    if (!alreadyRead) {
      markedReadKeysRef.current.add(readKey);
      const readTimestamp = new Date().toISOString();
      queryClient.setQueryData<UnreadNotificationCountResponse>(
        NOTIFICATIONS_UNREAD_COUNT_QUERY_KEY(userId),
        (prev) => ({ count: Math.max(0, (prev?.count ?? 1) - 1) }),
      );
      queryClient.setQueryData<InfiniteData<PageResponseStudentNotificationView>>(
        NOTIFICATIONS_LIST_QUERY_KEY(userId),
        (prev) => {
          if (!prev) return prev;
          return {
            ...prev,
            pages: prev.pages.map((page) => ({
              ...page,
              items: page.items.map((entry) =>
                entry.id === item.id ? { ...entry, readAt: readTimestamp } : entry,
              ),
            })),
          };
        },
      );
      void markRead(item.id).catch(() => {
        markedReadKeysRef.current.delete(readKey);
        void queryClient.invalidateQueries({
          queryKey: NOTIFICATIONS_UNREAD_COUNT_QUERY_KEY(userId),
        });
        void queryClient.invalidateQueries({
          queryKey: NOTIFICATIONS_LIST_QUERY_KEY(userId),
        });
      });
    }
    if (item.kind === "ANNOUNCEMENT") {
      setSelectedState({ userId, item });
    }
    setOpen(false);
  }

  async function handleMarkAllRead() {
    if (markingAll || count <= 0) return;
    setMarkingAll(true);
    try {
      await markAllRead();
      const readTimestamp = new Date().toISOString();
      queryClient.setQueryData<UnreadNotificationCountResponse>(
        NOTIFICATIONS_UNREAD_COUNT_QUERY_KEY(userId),
        { count: 0 },
      );
      queryClient.setQueryData<InfiniteData<PageResponseStudentNotificationView>>(
        NOTIFICATIONS_LIST_QUERY_KEY(userId),
        (prev) => {
          if (!prev) return prev;
          return {
            ...prev,
            pages: prev.pages.map((page) => ({
              ...page,
              items: page.items.map((entry) =>
                entry.readAt == null ? { ...entry, readAt: readTimestamp } : entry,
              ),
            })),
          };
        },
      );
    } catch {
      void queryClient.invalidateQueries({
        queryKey: NOTIFICATIONS_UNREAD_COUNT_QUERY_KEY(userId),
      });
    } finally {
      setMarkingAll(false);
    }
  }

  const isLoading = listQuery.isLoading && !listQuery.data;
  const isError = listQuery.isError && !listQuery.data;
  const isEmpty = !isLoading && !isError && items.length === 0;
  const announcementCreatedText = selectedAnnouncement
    ? formatDateTime(selectedAnnouncement.createdAt)
    : null;
  const announcementLinkHref = selectedAnnouncement
    ? buildAnnouncementLinkHref(selectedAnnouncement.link)
    : null;

  return (
    <>
      <DropdownMenu open={open} onOpenChange={setOpen}>
      <div className="relative inline-flex shrink-0">
        <DropdownMenuTrigger asChild>
          <IconButton
            icon={<Bell />}
            aria-label={triggerAriaLabel}
            tooltip={t("title")}
            className="pointer-coarse:size-11"
          />
        </DropdownMenuTrigger>
        {badgeText && (
          <span
            aria-hidden="true"
            data-testid="notification-unread-badge"
            className="pointer-events-none absolute -top-0.5 -right-0.5 inline-flex h-5 min-w-5 items-center justify-center rounded-full bg-danger-solid px-1 text-caption leading-none font-semibold text-on-danger tabular-nums"
          >
            {badgeText}
          </span>
        )}
      </div>

      <DropdownMenuContent
        align="end"
        aria-label={t("title")}
        className="w-[min(22rem,calc(100vw-1rem))] max-h-[min(28rem,calc(var(--radix-dropdown-menu-content-available-height)-0.5rem))] p-0"
      >
        <div className="sticky top-0 z-10 flex items-center justify-between gap-2 border-b border-border bg-surface px-3.5 py-2.5">
          <span className="text-label font-semibold text-text">{t("title")}</span>
          {count > 0 && (
            <DropdownMenuItem
              disabled={markingAll}
              onSelect={(event) => {
                event.preventDefault();
                void handleMarkAllRead();
              }}
              className="h-auto min-h-8 cursor-pointer gap-1 rounded-md px-2 py-1 text-caption font-medium text-primary-text pointer-coarse:min-h-11 data-[highlighted]:bg-primary-50 [&_svg]:size-3.5"
            >
              <CheckCheck aria-hidden className="shrink-0" />
              <span>{t("markAllRead")}</span>
            </DropdownMenuItem>
          )}
        </div>

        <div className="flex flex-col p-1.5">
          {isLoading && (
            <div
              role="status"
              aria-busy="true"
              aria-label={t("loading")}
              className="flex flex-col gap-2 p-2"
            >
              <Skeleton className="h-14 w-full rounded-lg" />
              <Skeleton className="h-14 w-full rounded-lg" />
              <Skeleton className="h-14 w-full rounded-lg" />
            </div>
          )}

          {isError && (
            <div role="alert" className="flex flex-col items-center gap-2.5 px-4 py-6 text-center">
              <span
                aria-hidden
                className="grid size-10 place-items-center rounded-xl bg-danger-bg text-danger"
              >
                <TriangleAlert className="size-5" />
              </span>
              <p className="text-body font-medium text-text">{t("errorTitle")}</p>
              <DropdownMenuItem
                onSelect={(event) => {
                  event.preventDefault();
                  void listQuery.refetch();
                }}
                className="h-9 cursor-pointer justify-center rounded-lg border border-border bg-surface px-3.5 text-label font-medium text-text data-[highlighted]:bg-subtle"
              >
                {common("retry")}
              </DropdownMenuItem>
            </div>
          )}

          {isEmpty && (
            <div className="flex flex-col items-center gap-1.5 px-4 py-8 text-center">
              <Bell aria-hidden className="size-6 text-text-muted" />
              <p className="text-body font-medium text-text">{t("emptyTitle")}</p>
              <p className="text-caption text-text-muted">{t("emptyDescription")}</p>
            </div>
          )}

          {!isLoading && !isError && items.length > 0 && (
            <>
              {items.map((item) => {
                const unread = item.readAt == null;
                const copy = formatNotificationCopy(item, locale, (key, values) =>
                  t(key as never, values as never),
                );
                const createdText = formatDateTime(item.createdAt);
                if (item.kind === "ANNOUNCEMENT") {
                  return (
                    <DropdownMenuItem
                      key={item.id}
                      onSelect={() => handleSelectNotification(item)}
                      className={cn(
                        "h-auto min-h-14 cursor-pointer flex-col items-start gap-1 rounded-lg px-3 py-2.5 whitespace-normal",
                        unread && "bg-primary-50/70",
                      )}
                    >
                      <span className="inline-flex h-5 w-fit items-center rounded-full bg-primary-100 px-2 text-caption leading-none font-semibold text-primary-text">
                        {t("announcementBadge")}
                      </span>
                      <div className="flex w-full items-start justify-between gap-2">
                        <span
                          className={cn(
                            "text-label wrap-break-word text-text",
                            unread ? "font-semibold" : "font-medium",
                          )}
                        >
                          {copy.title}
                        </span>
                        {unread && (
                          <span
                            aria-hidden
                            className="mt-1.5 size-2 shrink-0 rounded-full bg-primary-fill"
                          />
                        )}
                      </div>
                      <p className="line-clamp-2 w-full text-caption wrap-break-word text-text-secondary">
                        {copy.body}
                      </p>
                      {createdText && (
                        <span className="text-caption text-text-muted tabular-nums">
                          {createdText}
                        </span>
                      )}
                    </DropdownMenuItem>
                  );
                }

                const href = `/attempts/${encodeURIComponent(item.attemptId)}/result`;
                return (
                  <DropdownMenuItem
                    key={item.id}
                    asChild
                    onSelect={() => handleSelectNotification(item)}
                    className={cn(
                      "h-auto min-h-14 cursor-pointer flex-col items-start gap-1 rounded-lg px-3 py-2.5 whitespace-normal",
                      unread && "bg-primary-50/70",
                    )}
                  >
                    <Link href={href}>
                      <div className="flex w-full items-start justify-between gap-2">
                        <span
                          className={cn(
                            "text-label wrap-break-word text-text",
                            unread ? "font-semibold" : "font-medium",
                          )}
                        >
                          {copy.title}
                        </span>
                        {unread && (
                          <span
                            aria-hidden
                            className="mt-1.5 size-2 shrink-0 rounded-full bg-primary-fill"
                          />
                        )}
                      </div>
                      <p data-exam-content className="text-caption wrap-break-word text-text-secondary">
                        {copy.body}
                      </p>
                      {createdText && (
                        <span className="text-caption text-text-muted tabular-nums">
                          {createdText}
                        </span>
                      )}
                    </Link>
                  </DropdownMenuItem>
                );
              })}

              {listQuery.hasNextPage && (
                <div className="border-t border-border px-2 pt-2 pb-1">
                  <DropdownMenuItem
                    disabled={listQuery.isFetchingNextPage}
                    onSelect={(event) => {
                      event.preventDefault();
                      void listQuery.fetchNextPage();
                    }}
                    className="h-9 w-full cursor-pointer justify-center rounded-lg border border-border bg-surface px-3 text-label font-medium text-text data-[highlighted]:bg-subtle"
                  >
                    {listQuery.isFetchingNextPage && (
                      <LoaderCircle aria-hidden className="size-4 animate-spin" />
                    )}
                    <span>{t("loadMore")}</span>
                  </DropdownMenuItem>
                </div>
              )}
            </>
          )}
        </div>
      </DropdownMenuContent>
      </DropdownMenu>

      <Dialog
        open={selectedAnnouncement != null}
        onOpenChange={(nextOpen) => {
          if (!nextOpen) {
            setSelectedState(null);
          }
        }}
      >
        {selectedAnnouncement && (
          <DialogContent closeLabel={t("detail.close")}>
            <DialogHeader>
              <span className="inline-flex h-5 w-fit items-center rounded-full bg-primary-100 px-2 text-caption leading-none font-semibold text-primary-text">
                {t("announcementBadge")}
              </span>
              <DialogTitle className="wrap-break-word">
                {selectedAnnouncement.title}
              </DialogTitle>
              {announcementCreatedText ? (
                <DialogDescription className="text-caption text-text-muted tabular-nums">
                  {announcementCreatedText}
                </DialogDescription>
              ) : (
                <DialogDescription className="sr-only">
                  {t("announcementBadge")}
                </DialogDescription>
              )}
            </DialogHeader>
            <div className="border-t border-border pt-3">
              <p className="text-body wrap-break-word whitespace-pre-line text-text">
                {selectedAnnouncement.body}
              </p>
            </div>
            <DialogFooter>
              <Button variant="secondary" onClick={() => setSelectedState(null)}>
                {t("detail.close")}
              </Button>
              {announcementLinkHref && (
                <Button asChild variant="primary">
                  <Link
                    href={announcementLinkHref}
                    onClick={() => setSelectedState(null)}
                  >
                    <span>{t("detail.viewExam")}</span>
                    <ArrowRight aria-hidden className="size-4" />
                  </Link>
                </Button>
              )}
            </DialogFooter>
          </DialogContent>
        )}
      </Dialog>
    </>
  );
}
