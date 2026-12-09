"use client";

import { Loader2 } from "lucide-react";
import { defaultRangeExtractor, useVirtualizer } from "@tanstack/react-virtual";
import { Fragment, useCallback, useEffect, useId, useMemo, useRef, useState, type KeyboardEvent, type ReactNode } from "react";
import { cn } from "../lib/cn";
import { prefersReducedMotion } from "../lib/reduced-motion";
import { focusRing } from "../lib/styles";
import { CollapsibleChevron, ExpandablePanel } from "./expandable-panel";
import { StatusChip, type StatusTone } from "./status-chip";

export interface TreeViewItem {
  id: string;
  parentId?: string | null;
  /** 1-based depth (1 = root). */
  depth: number;
  code: string;
  name: string;
  hasChildren: boolean;
  leafCount?: number | null;
  /** Chỉ truyền khi trạng thái khác Hoạt động (DESIGN.md mục 5.11). */
  statusLabel?: string | null;
  statusTone?: StatusTone;
  /** Tóm tắt liên kết riêng của chính nút (hiển thị gọn cuối dòng). */
  refsSummary?: string | null;
  /**
   * Số liên kết riêng. Khi cây hẹp (< 48rem), `refsSummary` thu thành chip `+N`
   * (tên đầy đủ nằm ở `aria-label`/`title`) để tên nút giữ được chiều rộng.
   */
  refsCount?: number;
  /** Làm mờ chữ khi nút ngừng sử dụng hoặc ngừng theo cấp trên. */
  inactive?: boolean;
}

export interface TreeViewLabels {
  expandNode: (name: string) => string;
  collapseNode: (name: string) => string;
  loadingChildren?: string;
}

export interface TreeViewProps {
  items: readonly TreeViewItem[];
  /** Window the DOM for large interactive trees; keyboard navigation still covers every row. */
  windowRows?: boolean;
  /** Đưa dòng vào vùng nhìn và đặt focus sau khi tải. Xóa yêu cầu trong onItemRevealed. */
  revealItemId?: string | null;
  onItemRevealed?: () => void;
  expandedIds: ReadonlySet<string>;
  selectedId?: string | null;
  loadingIds?: ReadonlySet<string>;
  onToggleExpand: (item: TreeViewItem) => void;
  onSelect: (item: TreeViewItem) => void;
  labels: TreeViewLabels;
  "aria-label": string;
  /** Id của dòng hướng dẫn phím (nhìn thấy được) đặt cạnh cây. */
  "aria-describedby"?: string;
  className?: string;
  /**
   * Cây là MỘT điểm dừng Tab (mẫu tree của WAI-ARIA): điều khiển trong `renderLeading`/`renderTrailing` phải đặt
   * `tabIndex={-1}` và chỉ dành cho chuột. Người dùng bàn phím tới các thao tác đó qua `onRowMenu`.
   */
  renderLeading?: (item: TreeViewItem) => ReactNode;
  renderTrailing?: (item: TreeViewItem) => ReactNode;
  renderRowWrapper?: (item: TreeViewItem, row: ReactNode) => ReactNode;
  /**
   * Phím menu ngữ cảnh hoặc Shift+F10 trên dòng đang focus: mở thao tác của dòng (thường là menu "⋯" sẵn có).
   * Truyền thì dòng khai báo `aria-keyshortcuts` và menu chuột phải của trình duyệt không bật lên khi dùng phím.
   */
  onRowMenu?: (item: TreeViewItem) => void;
}

/** Phím mở thao tác của dòng, theo cú pháp `aria-keyshortcuts`. */
const TREE_ROW_MENU_KEYSHORTCUTS = "Shift+F10 ContextMenu";

interface VisibleTreeRow {
  item: TreeViewItem;
  level: number;
  firstChildId: string | null;
  visibleParentId: string | null;
  setSize: number;
  posInSet: number;
}

/**
 * Cây phân cấp hỗ trợ nạp con lười theo `parentId`, đường kẻ nối cấp,
 * điều hướng bàn phím chuẩn WAI-ARIA (`role="tree"` / `role="treeitem"`).
 */
export function TreeView({
  items,
  windowRows: windowed = false,
  revealItemId,
  onItemRevealed,
  expandedIds,
  selectedId,
  loadingIds,
  onToggleExpand,
  onSelect,
  labels,
  "aria-label": ariaLabel,
  "aria-describedby": ariaDescribedBy,
  className,
  renderLeading,
  renderTrailing,
  renderRowWrapper,
  onRowMenu,
}: TreeViewProps) {
  const rowRefs = useRef<Map<string, HTMLDivElement>>(new Map());
  // Phím menu/Shift+F10 còn sinh sự kiện `contextmenu` (trên Windows là lúc nhả phím): cờ này chặn menu của trình
  // duyệt đúng lần đó. Cờ tự bỏ sau 1 giây hoặc khi bấm chuột, nên chuột phải vẫn giữ hành vi mặc định.
  const menuKeyPressedRef = useRef(false);
  const nameIdPrefix = useId();
  const [focusedId, setFocusedId] = useState<string | null>(null);

  const { visibleRows, childrenByParent, rowIndexById } = useMemo(() => {
    const idSet = new Set(items.map((item) => item.id));
    const byParent = new Map<string | null, TreeViewItem[]>();

    for (const item of items) {
      const parentKey = item.parentId && idSet.has(item.parentId) ? item.parentId : null;
      const list = byParent.get(parentKey);
      if (list) {
        list.push(item);
      } else {
        byParent.set(parentKey, [item]);
      }
    }

    const rows: VisibleTreeRow[] = [];
    const indexMap = new Map<string, number>();

    function visit(parentKey: string | null, depthOffset: number, visibleParentId: string | null) {
      const list = byParent.get(parentKey);
      if (!list) return;
      const setSize = list.length;
      for (let idx = 0; idx < list.length; idx++) {
        const item = list[idx]!;
        const level = item.depth > 0 ? item.depth : depthOffset;
        const isExpanded = expandedIds.has(item.id);
        const children = byParent.get(item.id);
        const firstChildId = isExpanded && children && children.length > 0 ? children[0]!.id : null;
        indexMap.set(item.id, rows.length);
        rows.push({
          item,
          level,
          firstChildId,
          visibleParentId,
          setSize,
          posInSet: idx + 1,
        });
        if (isExpanded) {
          visit(item.id, level + 1, item.id);
        }
      }
    }

    visit(null, 1, null);
    return { visibleRows: rows, childrenByParent: byParent, rowIndexById: indexMap };
  }, [expandedIds, items]);

  const activeFocusId = useMemo(() => {
    if (focusedId && visibleRows.some((row) => row.item.id === focusedId)) {
      return focusedId;
    }
    if (selectedId && visibleRows.some((row) => row.item.id === selectedId)) {
      return selectedId;
    }
    return visibleRows[0]?.item.id ?? null;
  }, [focusedId, selectedId, visibleRows]);

  const viewport = useRef<HTMLDivElement>(null);
  const pendingFocus = useRef<string | null>(null);
  const focusIndex = activeFocusId ? visibleRows.findIndex((row) => row.item.id === activeFocusId) : -1;
  const revealIndex = revealItemId ? visibleRows.findIndex((row) => row.item.id === revealItemId) : -1;
  const keyForRow = useCallback((index: number) => visibleRows[index]!.item.id, [visibleRows]);
  const virtualizer = useVirtualizer({
    enabled: windowed,
    count: visibleRows.length,
    getScrollElement: () => viewport.current,
    getItemKey: keyForRow,
    estimateSize: () => 54,
    overscan: 8,
    // Keep the roving tab stop mounted, including while the user scrolls with a pointer.
    rangeExtractor: (range) => {
      const indexes = defaultRangeExtractor(range);
      if (focusIndex >= 0 && !indexes.includes(focusIndex)) indexes.push(focusIndex);
      if (revealIndex >= 0 && !indexes.includes(revealIndex)) indexes.push(revealIndex);
      return indexes.sort((a, b) => a - b);
    },
  });

  const virtualRows = windowed ? virtualizer.getVirtualItems() : null;
  const revealMounted = revealIndex >= 0 && (!virtualRows || virtualRows.some((row) => row.index === revealIndex));
  useEffect(() => {
    if (!revealItemId || revealIndex < 0) return;
    if (windowed) {
      virtualizer.scrollToIndex(revealIndex, { align: "auto", behavior: "instant" });
    }
    if (!revealMounted) return;
    const row = rowRefs.current.get(revealItemId);
    if (!row) return;
    // Bản thân cây có thể nằm dưới vùng nhìn của trang hoặc trong một hộp thoại có cuộn.
    row.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" });
    row.focus({ preventScroll: true });
    if (!prefersReducedMotion()) {
      // Dùng màu của dòng đang chọn để đánh dấu ngắn, giữ nguyên aria-selected.
      row.animate?.(
        [
          { backgroundColor: "var(--color-primary-50)" },
          { backgroundColor: getComputedStyle(row).backgroundColor },
        ],
        { delay: 650, duration: 150, fill: "backwards", easing: "ease-out" },
      );
    }
    onItemRevealed?.();
  }, [revealItemId, revealIndex, revealMounted, windowed, virtualizer, onItemRevealed]);

  function focusRow(id: string) {
    if (windowed) {
      const index = visibleRows.findIndex((row) => row.item.id === id);
      virtualizer.scrollToIndex(index, { align: "auto" });
      if (!rowRefs.current.has(id)) pendingFocus.current = id;
    }
    setFocusedId(id);
    rowRefs.current.get(id)?.focus();
  }

  function handleKeyDown(event: KeyboardEvent<HTMLDivElement>, rowIndex: number) {
    if (event.target !== event.currentTarget) return;
    const current = visibleRows[rowIndex];
    if (!current) return;
    const { item, firstChildId, visibleParentId } = current;
    const isExpanded = expandedIds.has(item.id);

    switch (event.key) {
      case "ArrowDown": {
        const next = visibleRows[rowIndex + 1];
        if (next) {
          event.preventDefault();
          focusRow(next.item.id);
        }
        break;
      }
      case "ArrowUp": {
        const prev = visibleRows[rowIndex - 1];
        if (prev) {
          event.preventDefault();
          focusRow(prev.item.id);
        }
        break;
      }
      case "ArrowRight": {
        if (!item.hasChildren) return;
        event.preventDefault();
        if (!isExpanded) {
          onToggleExpand(item);
        } else if (firstChildId) {
          focusRow(firstChildId);
        }
        break;
      }
      case "ArrowLeft": {
        if (item.hasChildren && isExpanded) {
          event.preventDefault();
          onToggleExpand(item);
        } else if (visibleParentId) {
          event.preventDefault();
          focusRow(visibleParentId);
        }
        break;
      }
      case "Home": {
        const first = visibleRows[0];
        if (first) {
          event.preventDefault();
          focusRow(first.item.id);
        }
        break;
      }
      case "End": {
        const last = visibleRows[visibleRows.length - 1];
        if (last) {
          event.preventDefault();
          focusRow(last.item.id);
        }
        break;
      }
      case "Enter":
      case " ": {
        event.preventDefault();
        onSelect(item);
        break;
      }
      case "ContextMenu":
      case "F10": {
        if (!onRowMenu || (event.key === "F10" && !event.shiftKey)) return;
        event.preventDefault();
        menuKeyPressedRef.current = true;
        setTimeout(() => {
          menuKeyPressedRef.current = false;
        }, 1_000);
        onRowMenu(item);
        break;
      }
      default:
        break;
    }
  }

  function renderTreeRow(item: TreeViewItem, level: number, setSize: number, posInSet: number, rowIndex: number) {
    const isExpanded = expandedIds.has(item.id);
    const isSelected = selectedId === item.id;
    const isLoading = Boolean(loadingIds?.has(item.id));
    const indentCount = Math.max(0, level - 1);

    const nameStyle =
      level === 1
        ? "text-body font-semibold"
        : level === 2
          ? "text-body font-medium"
          : "text-body font-normal";

    const nameColor = item.inactive
      ? "text-text-muted"
      : isSelected
        ? "text-primary-text"
        : level >= 3
          ? "text-text-secondary"
          : "text-text";
    // Tên truy cập của dòng gồm mã rồi tên, đúng như chữ đang hiện (WCAG 2.5.3). Trạng thái khác Hoạt động và
    // liên kết riêng là mô tả của dòng: trình đọc màn hình đọc sau tên khi đi mũi tên qua cây (WCAG 1.3.1).
    const codeId = `${nameIdPrefix}-code-${item.id}`;
    const nameId = `${nameIdPrefix}-name-${item.id}`;
    const statusId = item.statusLabel ? `${nameIdPrefix}-status-${item.id}` : null;
    const refsId = item.refsSummary ? `${nameIdPrefix}-refs-${item.id}` : null;
    const describedBy = [statusId, refsId].filter(Boolean).join(" ") || undefined;
    const rowElement = (
      <div
        key={item.id}
        ref={(el) => {
          if (rowIndex < 0) return;
          if (el) {
            rowRefs.current.set(item.id, el);
            if (pendingFocus.current === item.id) {
              pendingFocus.current = null;
              el.focus({ preventScroll: true });
            }
          } else {
            rowRefs.current.delete(item.id);
          }
        }}
        role="treeitem"
        data-tree-item-id={item.id}
        aria-labelledby={`${codeId} ${nameId}`}
        aria-describedby={describedBy}
        aria-level={level}
        aria-setsize={setSize}
        aria-posinset={posInSet}
        aria-selected={isSelected}
        aria-expanded={item.hasChildren ? isExpanded : undefined}
        aria-keyshortcuts={onRowMenu ? TREE_ROW_MENU_KEYSHORTCUTS : undefined}
        tabIndex={rowIndex >= 0 && activeFocusId === item.id ? 0 : -1}
        onKeyDown={(event) => handleKeyDown(event, rowIndex)}
        onFocus={(event) => {
          // Focus trả về dòng bằng mã (sau khi đóng menu) cũng cập nhật điểm dừng Tab của cây.
          if (event.target === event.currentTarget && rowIndex >= 0) setFocusedId(item.id);
        }}
        onPointerDown={() => {
          menuKeyPressedRef.current = false;
        }}
        onContextMenu={(event) => {
          if (menuKeyPressedRef.current) {
            menuKeyPressedRef.current = false;
            event.preventDefault();
          }
        }}
        onClick={() => {
          if (rowIndex < 0) return;
          setFocusedId(item.id);
          onSelect(item);
        }}
        className={cn(
          "group flex min-h-11 cursor-pointer items-stretch rounded-md pr-2 transition-colors duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none",
          isSelected ? "bg-primary-50" : "hover:bg-subtle",
          focusRing,
        )}
      >
        {Array.from({ length: indentCount }, (_, indentIdx) => (
          <span
            key={indentIdx}
            aria-hidden
            className="flex w-3 shrink-0 justify-center @min-[22rem]:w-7"
          >
            <span className="h-full w-px bg-border" />
          </span>
        ))}

        <div className="flex min-w-0 flex-1 items-center gap-1.5 py-1.5 pl-1 @min-[22rem]:gap-2">
          {renderLeading && renderLeading(item)}
          {item.hasChildren ? (
            <button
              type="button"
              tabIndex={-1}
              aria-label={
                isExpanded ? labels.collapseNode(item.name) : labels.expandNode(item.name)
              }
              onClick={(event) => {
                event.stopPropagation();
                if (rowIndex < 0) return;
                setFocusedId(item.id);
                onToggleExpand(item);
              }}
              className="inline-flex size-7 shrink-0 items-center justify-center rounded-sm text-text-muted transition-colors duration-(--duration-fast) ease-(--ease-out) hover:bg-subtle hover:text-text motion-reduce:transition-none"
            >
              {isLoading ? (
                <Loader2
                  aria-label={labels.loadingChildren}
                  className="size-3.5 animate-spin motion-reduce:animate-[spin_6s_linear_infinite]"
                />
              ) : (
                <CollapsibleChevron open={isExpanded} direction="right" className="size-3.5" />
              )}
            </button>
          ) : (
            <span
              aria-hidden
              className="inline-flex size-7 shrink-0 items-center justify-center text-text-placeholder"
            >
              <span className="size-1.5 rounded-full bg-current" />
            </span>
          )}

          {/*
            Cây hẹp hơn 22rem (điện thoại): thụt cấp 12px, tên đứng một dòng riêng, mã và các chip xuống dòng dưới,
            để tên còn đủ chỗ đọc thay vì bị mã, chip và cụm thao tác ép lại. Từ 22rem mọi thứ nằm trên một hàng
            như cũ (cây ở cửa sổ 1024px rộng khoảng 365px): `contents` thả các phần tử của dòng phụ vào hàng chính
            và `order` xếp lại đúng thứ tự mã · tên · trạng thái · liên kết · số nút lá. Thứ tự đọc không đổi: tên
            truy cập lấy từ `aria-labelledby` (mã rồi tên).
          */}
          <div className="flex min-w-0 flex-1 flex-col gap-1 @min-[22rem]:flex-row @min-[22rem]:items-center @min-[22rem]:gap-2">
            {/*
              Tên có ưu tiên chiều rộng: từ 22rem không bao giờ hẹp hơn 8rem, phần còn lại co lại trước. Tên dài
              xuống tối đa hai dòng (DESIGN.md mục 5.13) thay vì cắt một dòng; dòng đang chọn hoặc đang được focus
              bằng bàn phím hiện đủ tên, nên không cần `title` (bàn phím và màn hình cảm ứng không tới được `title`).
            */}
            <span
              id={nameId}
              className={cn(
                "min-w-0 wrap-break-word @min-[22rem]:order-2 @min-[22rem]:min-w-[8rem] @min-[22rem]:flex-1",
                !isSelected && "line-clamp-2 group-focus-visible:line-clamp-none",
                nameStyle,
                nameColor,
              )}
            >
              {item.name}
            </span>

            <div className="flex min-w-0 flex-wrap items-center gap-1.5 @min-[22rem]:contents">
              <span
                id={codeId}
                title={item.code}
                className="max-w-24 shrink-0 truncate rounded-sm bg-subtle px-2 py-0.5 text-caption font-semibold whitespace-nowrap text-text @min-[22rem]:order-1"
              >
                {item.code}
              </span>

              {item.statusLabel && (
                <StatusChip
                  id={statusId ?? undefined}
                  tone={item.statusTone ?? "neutral"}
                  className="shrink-0 @min-[22rem]:order-3"
                >
                  {item.statusLabel}
                </StatusChip>
              )}

              {item.refsSummary && (
                <>
                  {/* Dù bị ẩn khi cây hẹp, phần tử này vẫn là mô tả của dòng qua `aria-describedby`. */}
                  <span
                    id={refsId ?? undefined}
                    title={item.refsSummary}
                    className="hidden max-w-48 min-w-0 shrink truncate text-caption whitespace-nowrap text-text-muted @min-[22rem]:order-3 @3xl:inline"
                  >
                    {item.refsSummary}
                  </span>
                  {item.refsCount !== undefined && (
                    <span
                      role="img"
                      aria-label={item.refsSummary}
                      title={item.refsSummary}
                      className="shrink-0 rounded-full bg-subtle px-1.5 text-caption font-medium whitespace-nowrap text-text-muted tabular-nums @min-[22rem]:order-3 @3xl:hidden"
                    >
                      +{item.refsCount}
                    </span>
                  )}
                </>
              )}

              {item.leafCount !== undefined && item.leafCount !== null && (
                <span className="ml-auto min-w-5 shrink-0 text-right text-caption font-medium text-text-muted tabular-nums @min-[22rem]:order-3 @min-[22rem]:ml-0">
                  {item.leafCount}
                </span>
              )}
            </div>
          </div>

          {renderTrailing && (
            <div
              className="flex shrink-0 items-center gap-0.5"
              onClick={(event) => event.stopPropagation()}
            >
              {renderTrailing(item)}
            </div>
          )}
        </div>
      </div>
    );

    return renderRowWrapper ? renderRowWrapper(item, rowElement) : rowElement;
  }

  function renderSubtree(parentKey: string | null, depthOffset: number): ReactNode {
    const list = childrenByParent.get(parentKey);
    if (!list || list.length === 0) return null;
    const setSize = list.length;
    return list.map((item, idx) => {
      const level = item.depth > 0 ? item.depth : depthOffset;
      const rowIndex = rowIndexById.get(item.id) ?? -1;
      const children = childrenByParent.get(item.id);
      const hasLoadedChildren = Boolean(children && children.length > 0);
      const branchOpen = expandedIds.has(item.id) && hasLoadedChildren;

      return (
        <Fragment key={item.id}>
          {renderTreeRow(item, level, setSize, idx + 1, rowIndex)}
          {item.hasChildren && (
            <ExpandablePanel
              open={branchOpen}
              keepMounted={false}
              unmountOnExit
              preserveContentOnClose
              role="group"
              data-tree-branch=""
              containerClassName="-mx-1"
              clipClassName="flex flex-col gap-0.5 px-1"
            >
              {hasLoadedChildren ? renderSubtree(item.id, level + 1) : null}
            </ExpandablePanel>
          )}
        </Fragment>
      );
    });
  }

  return (
    <div
      ref={viewport}
      role="tree"
      aria-label={ariaLabel}
      aria-describedby={ariaDescribedBy}
      className={cn("@container flex flex-col gap-0.5 p-2", windowed && "max-h-[65dvh] overflow-y-auto", className)}
    >
      <div role="none" className={windowed ? "relative shrink-0" : "contents"} style={windowed ? { height: virtualizer.getTotalSize() } : undefined}>
      {virtualRows
        ? virtualRows.map((v) => {
            const { item, level, setSize, posInSet } = visibleRows[v.index]!;
            return (
              <div
                key={item.id}
                role="none"
                data-index={v.index}
                ref={virtualizer.measureElement}
                className="absolute inset-x-0 top-0 pb-0.5"
                style={{ transform: `translateY(${v.start}px)` }}
              >
                {renderTreeRow(item, level, setSize, posInSet, v.index)}
              </div>
            );
          })
        : renderSubtree(null, 1)}
      </div>
    </div>
  );
}
