"use client";

import { useQueryClient, type InfiniteData } from "@tanstack/react-query";
import { useRealtimeSync, type SyncReason } from "@thi360/web-kit/realtime";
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
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useGatedInfiniteQuery } from "@/lib/realtime/gated-query";
import { notificationsListSource } from "@/lib/realtime/sources";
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

interface PendingReadEntry {
  token: number;
  startedServerUnreadEpoch: number;
}

function queryKeyMatches(actual: readonly unknown[], expected: readonly unknown[]): boolean {
  return actual.length === expected.length && actual.every((part, index) => part === expected[index]);
}

function patchListItemRead(
  queryClient: ReturnType<typeof useQueryClient>,
  listQueryKey: ReturnType<typeof NOTIFICATIONS_LIST_QUERY_KEY>,
  itemId: string,
  readTimestamp: string,
) {
  queryClient.setQueryData<InfiniteData<PageResponseStudentNotificationView>>(
    listQueryKey,
    (prev) => {
      if (!prev) return prev;
      return {
        ...prev,
        pages: prev.pages.map((page) => ({
          ...page,
          items: page.items.map((entry) =>
            entry.id === itemId && entry.readAt == null
              ? { ...entry, readAt: readTimestamp }
              : entry,
          ),
        })),
      };
    },
  );
}

export function NotificationBell(props: NotificationBellProps) {
  return <NotificationBellInner key={props.userId} {...props} />;
}

function NotificationBellInner({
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
  const [selectedAnnouncement, setSelectedAnnouncement] =
    useState<AnnouncementNotificationView | null>(null);
  const [pendingReads, setPendingReads] = useState<ReadonlyMap<string, PendingReadEntry>>(
    () => new Map(),
  );
  const [serverUnreadEpoch, setServerUnreadEpoch] = useState(0);
  const [serverListEpoch, setServerListEpoch] = useState(0);
  const [markAllStartedUnreadEpoch, setMarkAllStartedUnreadEpoch] = useState<number | null>(null);
  const [markAllStartedListEpoch, setMarkAllStartedListEpoch] = useState<number | null>(null);

  const mountedRef = useRef(true);
  const openRef = useRef(open);
  useEffect(() => {
    openRef.current = open;
  }, [open]);
  const nextWriteTokenRef = useRef(0);
  const pendingReadsRef = useRef<Map<string, PendingReadEntry>>(new Map());
  const markingAllRef = useRef(false);
  const serverUnreadEpochRef = useRef(0);
  const serverListEpochRef = useRef(0);
  const syncSeqRef = useRef(0);
  const needsUnreadReconcileRef = useRef(false);
  const needsListReconcileRef = useRef(false);

  const unreadQueryKey = useMemo(() => NOTIFICATIONS_UNREAD_COUNT_QUERY_KEY(userId), [userId]);
  const listQueryKey = useMemo(() => NOTIFICATIONS_LIST_QUERY_KEY(userId), [userId]);
  const listSource = useMemo(() => (userId ? notificationsListSource(userId) : null), [userId]);

  useEffect(() => {
    mountedRef.current = true;
    const unsubscribe = queryClient.getQueryCache().subscribe((event) => {
      if (event.type !== "updated" || event.action.type !== "success" || event.action.manual) {
        return;
      }
      if (queryKeyMatches(event.query.queryKey, unreadQueryKey)) {
        serverUnreadEpochRef.current += 1;
        if (mountedRef.current) {
          setServerUnreadEpoch(serverUnreadEpochRef.current);
        }
        if (pendingReadsRef.current.size > 0) {
          needsUnreadReconcileRef.current = true;
        }
        return;
      }
      if (queryKeyMatches(event.query.queryKey, listQueryKey)) {
        serverListEpochRef.current += 1;
        if (mountedRef.current) {
          setServerListEpoch(serverListEpochRef.current);
        }
        if (pendingReadsRef.current.size > 0) {
          needsListReconcileRef.current = true;
        }
      }
    });
    return () => {
      mountedRef.current = false;
      unsubscribe();
    };
  }, [listQueryKey, queryClient, unreadQueryKey]);

  const trimExtraPages = useCallback(() => {
    const currentData =
      queryClient.getQueryData<InfiniteData<PageResponseStudentNotificationView>>(listQueryKey);
    if (currentData && currentData.pages.length > 1) {
      queryClient.setQueryData<InfiniteData<PageResponseStudentNotificationView>>(listQueryKey, {
        pages: [currentData.pages[0]!],
        pageParams: [currentData.pageParams[0] ?? 0],
      });
    }
  }, [listQueryKey, queryClient]);

  const syncListForBellState = useCallback(() => {
    trimExtraPages();
    if (openRef.current) {
      void queryClient.refetchQueries({ queryKey: listQueryKey, exact: true });
    } else {
      void queryClient.invalidateQueries({ queryKey: listQueryKey, refetchType: "none" });
    }
  }, [listQueryKey, queryClient, trimExtraPages]);

  const handleCountSynced = useCallback(() => {
    syncSeqRef.current += 1;
    syncListForBellState();
  }, [syncListForBellState]);

  const hasPendingWrites = markingAll || pendingReads.size > 0;

  const { count: serverCount, isDenied: unreadDenied, requestSync } = useUnreadCount({
    userId,
    enabled: Boolean(userId),
    pauseRefetch: hasPendingWrites,
    loadUnreadCount,
    onCountSynced: handleCountSynced,
  });

  const handleRealtimeBellSync = useCallback(
    (reasons: SyncReason[]) => {
      requestSync(reasons);
    },
    [requestSync],
  );

  useRealtimeSync("learner.bell", null, handleRealtimeBellSync, Boolean(userId));

  const pendingUnreadDelta = useMemo(() => {
    let delta = 0;
    for (const entry of pendingReads.values()) {
      if (entry.startedServerUnreadEpoch === serverUnreadEpoch) {
        delta += 1;
      }
    }
    return delta;
  }, [pendingReads, serverUnreadEpoch]);

  const hideCountForMarkAll =
    markingAll &&
    markAllStartedUnreadEpoch !== null &&
    serverUnreadEpoch === markAllStartedUnreadEpoch;
  const hideListUnreadForMarkAll =
    markingAll &&
    markAllStartedListEpoch !== null &&
    serverListEpoch === markAllStartedListEpoch;
  const count = unreadDenied
    ? 0
    : hideCountForMarkAll
      ? 0
      : Math.max(0, serverCount - pendingUnreadDelta);

  const listQuery = useGatedInfiniteQuery(listSource, {
    queryKey: listQueryKey,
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

  function cancelAndInvalidateQuery(queryKey: readonly unknown[]) {
    // TanStack Query's invalidateQueries reuses an in-flight fetch while data is undefined
    // and leaves inactive in-flight fetches running; cancel those first so post-write state wins.
    void queryClient.cancelQueries({
      queryKey,
      predicate: (query) => query.state.data === undefined || !query.isActive(),
    });
    void queryClient.invalidateQueries({ queryKey });
  }

  function invalidateOwnerQueries() {
    cancelAndInvalidateQuery(unreadQueryKey);
    cancelAndInvalidateQuery(listQueryKey);
  }

  function cancelActiveQueriesAndTrackReconcile() {
    const unreadWasFetching = queryClient.isFetching({ queryKey: unreadQueryKey }) > 0;
    const listWasFetching = queryClient.isFetching({ queryKey: listQueryKey }) > 0;
    void queryClient.cancelQueries({ queryKey: unreadQueryKey });
    void queryClient.cancelQueries({ queryKey: listQueryKey });
    if (unreadWasFetching) {
      needsUnreadReconcileRef.current = true;
    }
    if (listWasFetching) {
      needsListReconcileRef.current = true;
    }
  }

  function reconcileIfIdle(forceUnread = false, forceList = false) {
    if (forceUnread) {
      needsUnreadReconcileRef.current = true;
    }
    if (forceList) {
      needsListReconcileRef.current = true;
    }
    if (pendingReadsRef.current.size > 0 || markingAllRef.current) {
      return;
    }
    if (needsUnreadReconcileRef.current) {
      needsUnreadReconcileRef.current = false;
      cancelAndInvalidateQuery(unreadQueryKey);
    }
    if (needsListReconcileRef.current) {
      needsListReconcileRef.current = false;
      cancelAndInvalidateQuery(listQueryKey);
    }
  }

  function handleSelectNotification(item: StudentNotificationView) {
    const alreadyRead =
      hideListUnreadForMarkAll || item.readAt != null || pendingReadsRef.current.has(item.id);
    if (!alreadyRead) {
      cancelActiveQueriesAndTrackReconcile();

      const token = ++nextWriteTokenRef.current;
      const startedServerUnreadEpoch = serverUnreadEpochRef.current;
      pendingReadsRef.current.set(item.id, { token, startedServerUnreadEpoch });
      setPendingReads(new Map(pendingReadsRef.current));

      void markRead(item.id)
        .then(() => {
          const currentEntry = pendingReadsRef.current.get(item.id);
          if (currentEntry?.token !== token) {
            return;
          }
          if (!mountedRef.current) {
            invalidateOwnerQueries();
            return;
          }
          cancelActiveQueriesAndTrackReconcile();

          const readTimestamp = new Date().toISOString();
          if (serverUnreadEpochRef.current === startedServerUnreadEpoch) {
            queryClient.setQueryData<UnreadNotificationCountResponse>(unreadQueryKey, (prev) =>
              prev ? { count: Math.max(0, prev.count - 1) } : prev,
            );
          }
          patchListItemRead(queryClient, listQueryKey, item.id, readTimestamp);

          pendingReadsRef.current.delete(item.id);
          setPendingReads(new Map(pendingReadsRef.current));
          reconcileIfIdle();
        })
        .catch(() => {
          const currentEntry = pendingReadsRef.current.get(item.id);
          if (currentEntry?.token !== token) {
            return;
          }
          if (!mountedRef.current) {
            invalidateOwnerQueries();
            return;
          }
          pendingReadsRef.current.delete(item.id);
          setPendingReads(new Map(pendingReadsRef.current));
          reconcileIfIdle(true, true);
        });
    }
    if (item.kind === "ANNOUNCEMENT") {
      setSelectedAnnouncement(item);
    }
    setOpen(false);
  }

  async function handleMarkAllRead() {
    if (markingAllRef.current || count <= 0) return;
    markingAllRef.current = true;
    setMarkingAll(true);
    const markAllToken = ++nextWriteTokenRef.current;
    const startedUnreadEpoch = serverUnreadEpochRef.current;
    const startedListEpoch = serverListEpochRef.current;
    const startedSyncSeq = syncSeqRef.current;
    setMarkAllStartedUnreadEpoch(startedUnreadEpoch);
    setMarkAllStartedListEpoch(startedListEpoch);
    cancelActiveQueriesAndTrackReconcile();
    let failed = false;
    try {
      await markAllRead();
      if (!mountedRef.current) {
        invalidateOwnerQueries();
        return;
      }
      const supersededByNewerSync =
        serverUnreadEpochRef.current !== startedUnreadEpoch ||
        serverListEpochRef.current !== startedListEpoch ||
        syncSeqRef.current !== startedSyncSeq;
      if (!supersededByNewerSync) {
        cancelActiveQueriesAndTrackReconcile();
        const readTimestamp = new Date().toISOString();
        queryClient.setQueryData<UnreadNotificationCountResponse>(unreadQueryKey, { count: 0 });
        queryClient.setQueryData<InfiniteData<PageResponseStudentNotificationView>>(
          listQueryKey,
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
      } else {
        if (serverUnreadEpochRef.current !== startedUnreadEpoch) {
          needsUnreadReconcileRef.current = false;
        }
        if (serverListEpochRef.current !== startedListEpoch) {
          needsListReconcileRef.current = false;
        }
      }
      for (const [id, entry] of pendingReadsRef.current.entries()) {
        if (entry.token < markAllToken) {
          pendingReadsRef.current.delete(id);
        }
      }
      setPendingReads(new Map(pendingReadsRef.current));
    } catch {
      failed = true;
      if (!mountedRef.current) {
        invalidateOwnerQueries();
        return;
      }
    } finally {
      if (mountedRef.current) {
        markingAllRef.current = false;
        setMarkingAll(false);
        setMarkAllStartedUnreadEpoch(null);
        setMarkAllStartedListEpoch(null);
        reconcileIfIdle(failed, failed);
      }
    }
  }

  const isLoading =
    (listQuery.isLoading || (open && Boolean(userId) && listQuery.isPending)) && !listQuery.data;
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
              className="h-auto min-h-8 pointer-coarse:h-auto pointer-coarse:min-h-11 cursor-pointer gap-1 rounded-md px-2 py-1 text-caption font-medium text-primary-text data-[highlighted]:bg-primary-50 [&_svg]:size-3.5"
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
                const unread = !hideListUnreadForMarkAll && item.readAt == null && !pendingReads.has(item.id);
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
                        "h-auto min-h-14 pointer-coarse:h-auto cursor-pointer flex-col items-start gap-1 rounded-lg px-3 py-2.5 whitespace-normal",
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
                      "h-auto min-h-14 pointer-coarse:h-auto cursor-pointer flex-col items-start gap-1 rounded-lg px-3 py-2.5 whitespace-normal",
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
            setSelectedAnnouncement(null);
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
              <Button variant="secondary" onClick={() => setSelectedAnnouncement(null)}>
                {t("detail.close")}
              </Button>
              {announcementLinkHref && (
                <Button asChild variant="primary">
                  <Link
                    href={announcementLinkHref}
                    onClick={() => setSelectedAnnouncement(null)}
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
