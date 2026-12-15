"use client";

import { useQuery } from "@tanstack/react-query";
import { Button, cn, Input } from "@thi360/ui";
import { Search, UserPlus } from "lucide-react";
import { useTranslations } from "next-intl";
import { useCallback, useEffect, useId, useRef, useState, type KeyboardEvent } from "react";
import {
  SUPPORT_GROUPS_QUERY_KEYS,
  type SupportGroupMemberCandidate,
  type SupportGroupsApiDeps,
} from "./api";

const SEARCH_DEBOUNCE_MS = 180;
const PANEL_RIGHT_THRESHOLD_PX = 304;

type PanelAlign = "auto" | "start" | "end";

export interface MemberPickerProps {
  groupId: string;
  searchCandidates: SupportGroupsApiDeps["searchSupportGroupMemberCandidates"];
  onSelect: (candidate: SupportGroupMemberCandidate) => void;
  disabled?: boolean;
}

export function MemberPicker({
  groupId,
  searchCandidates,
  onSelect,
  disabled = false,
}: MemberPickerProps) {
  const t = useTranslations("supportGroups");
  const [open, setOpen] = useState(false);
  const [searchText, setSearchText] = useState("");
  const [debouncedQuery, setDebouncedQuery] = useState("");
  const [activeIndex, setActiveIndex] = useState(0);
  const [panelAlign, setPanelAlign] = useState<PanelAlign>("auto");
  const rootRef = useRef<HTMLDivElement>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const listRef = useRef<HTMLDivElement>(null);
  const pointerInsideRef = useRef(false);
  const listId = useId();

  const measureAlign = useCallback(() => {
    const rect = triggerRef.current?.getBoundingClientRect();
    if (!rect || rect.width === 0) {
      setPanelAlign("auto");
      return;
    }
    setPanelAlign(rect.right >= PANEL_RIGHT_THRESHOLD_PX ? "end" : "start");
  }, []);

  useEffect(() => {
    const trimmed = searchText.trim();
    if (!trimmed) return;
    const timer = setTimeout(() => setDebouncedQuery(trimmed), SEARCH_DEBOUNCE_MS);
    return () => clearTimeout(timer);
  }, [searchText]);

  const effectiveQuery = searchText.trim() ? debouncedQuery : "";

  const candidatesQuery = useQuery({
    queryKey: SUPPORT_GROUPS_QUERY_KEYS.candidates(groupId, effectiveQuery),
    queryFn: ({ signal }) => searchCandidates(groupId, effectiveQuery, signal),
    enabled: open && !disabled,
    staleTime: 0,
    gcTime: 0,
    retry: false,
  });

  const candidates = candidatesQuery.data ?? [];
  const clampedActive = candidates.length > 0 ? Math.min(activeIndex, candidates.length - 1) : -1;

  const close = (restoreFocus = false) => {
    pointerInsideRef.current = false;
    setOpen(false);
    setSearchText("");
    setDebouncedQuery("");
    setActiveIndex(0);
    if (restoreFocus) triggerRef.current?.focus();
  };

  useEffect(() => {
    if (!open) return;
    inputRef.current?.focus();
    const handlePointerDown = (event: MouseEvent) => {
      if (rootRef.current && !rootRef.current.contains(event.target as Node)) {
        close(false);
      }
    };
    const handleMouseUp = () => {
      pointerInsideRef.current = false;
    };
    document.addEventListener("mousedown", handlePointerDown);
    window.addEventListener("mouseup", handleMouseUp);
    window.addEventListener("resize", measureAlign);
    window.addEventListener("orientationchange", measureAlign);

    let observer: ResizeObserver | null = null;
    const parent = rootRef.current?.parentElement;
    if (parent && typeof ResizeObserver !== "undefined") {
      observer = new ResizeObserver(measureAlign);
      observer.observe(parent);
    }

    return () => {
      document.removeEventListener("mousedown", handlePointerDown);
      window.removeEventListener("mouseup", handleMouseUp);
      window.removeEventListener("resize", measureAlign);
      window.removeEventListener("orientationchange", measureAlign);
      observer?.disconnect();
    };
  }, [measureAlign, open]);

  useEffect(() => {
    if (!open || clampedActive < 0) return;
    const activeEl = listRef.current?.querySelector<HTMLElement>("[data-highlighted]");
    activeEl?.scrollIntoView?.({ block: "nearest" });
  }, [clampedActive, open]);

  const handlePick = (candidate: SupportGroupMemberCandidate) => {
    close(true);
    onSelect(candidate);
  };

  const handleKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key === "ArrowDown") {
      event.preventDefault();
      if (candidates.length > 0) setActiveIndex((prev) => (prev + 1) % candidates.length);
    } else if (event.key === "ArrowUp") {
      event.preventDefault();
      if (candidates.length > 0) {
        setActiveIndex((prev) => (prev - 1 + candidates.length) % candidates.length);
      }
    } else if (event.key === "Enter") {
      event.preventDefault();
      const target = clampedActive >= 0 ? candidates[clampedActive] : undefined;
      if (target) handlePick(target);
    }
  };

  return (
    <div
      ref={rootRef}
      className="relative inline-flex"
      onMouseDownCapture={() => {
        pointerInsideRef.current = true;
      }}
      onKeyDown={(event) => {
        pointerInsideRef.current = false;
        if (open && event.key === "Escape") {
          event.preventDefault();
          close(true);
        }
      }}
      onBlur={(event) => {
        if (!open) return;
        const nextTarget = event.relatedTarget as Node | null;
        if (nextTarget && rootRef.current?.contains(nextTarget)) return;
        if (pointerInsideRef.current) return;
        close(false);
      }}
    >
      <Button
        ref={triggerRef}
        type="button"
        variant="soft"
        size="sm"
        disabled={disabled}
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-controls={open ? listId : undefined}
        onClick={() => {
          if (open) close(false);
          else {
            measureAlign();
            setActiveIndex(0);
            setOpen(true);
          }
        }}
      >
        <UserPlus aria-hidden />
        <span>{t("detail.addMember")}</span>
      </Button>

      {open ? (
        <div
          role="dialog"
          tabIndex={-1}
          aria-label={t("picker.ariaLabel")}
          className={cn(
            "absolute top-full z-50 mt-1.5 flex w-72 max-w-[calc(100vw-2rem)] flex-col overflow-hidden rounded-lg border border-border bg-surface shadow-md focus:outline-hidden",
            panelAlign === "start"
              ? "left-0"
              : panelAlign === "end"
                ? "right-0"
                : "left-0 @md:left-auto @md:right-0",
          )}
        >
          <div className="border-b border-border p-1.5">
            <Input
              ref={inputRef}
              type="text"
              role="combobox"
              aria-expanded={true}
              aria-controls={listId}
              aria-autocomplete="list"
              aria-activedescendant={
                clampedActive >= 0 ? `${listId}-${clampedActive}` : undefined
              }
              aria-label={t("picker.ariaLabel")}
              placeholder={t("picker.placeholder")}
              leadingIcon={<Search />}
              autoComplete="off"
              spellCheck={false}
              value={searchText}
              onChange={(event) => {
                const nextValue = event.target.value;
                setSearchText(nextValue);
                if (!nextValue.trim()) setDebouncedQuery("");
                setActiveIndex(0);
              }}
              onKeyDown={handleKeyDown}
              className="h-9"
            />
          </div>

          <div
            ref={listRef}
            id={listId}
            role="listbox"
            aria-label={t("picker.ariaLabel")}
            className="scroll-shadows-y max-h-80 min-h-0 overflow-y-auto p-1"
          >
            {candidatesQuery.isLoading || candidatesQuery.isFetching ? (
              <p role="status" className="px-3 py-2.5 text-caption text-text-muted">
                {t("picker.loading")}
              </p>
            ) : candidatesQuery.isError ? (
              <div
                role="alert"
                className="flex items-center justify-between gap-2 px-3 py-2 text-caption text-danger"
              >
                <span>{t("picker.error")}</span>
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  onClick={() => {
                    inputRef.current?.focus();
                    void candidatesQuery.refetch();
                  }}
                >
                  {t("picker.retry")}
                </Button>
              </div>
            ) : candidates.length === 0 ? (
              <p role="status" className="px-3 py-3 text-body text-text-muted">
                {t("picker.empty")}
              </p>
            ) : (
              candidates.map((candidate, index) => {
                const highlighted = index === clampedActive;
                const secondary = candidate.emailMasked
                  ? `${candidate.username} · ${candidate.emailMasked}`
                  : candidate.username;
                return (
                  <div
                    key={candidate.userId}
                    id={`${listId}-${index}`}
                    role="option"
                    aria-selected={false}
                    data-highlighted={highlighted ? "" : undefined}
                    onMouseDown={(event) => event.preventDefault()}
                    onMouseEnter={() => setActiveIndex(index)}
                    onClick={() => handlePick(candidate)}
                    className={cn(
                      "relative flex min-h-9 cursor-default items-center rounded-sm px-3 py-1.5 text-label font-medium text-text transition-colors duration-(--duration-fast) ease-(--ease-out) select-none motion-reduce:transition-none pointer-coarse:min-h-11",
                      highlighted && "bg-subtle",
                    )}
                  >
                    <span className="flex min-w-0 flex-col">
                      <span className="truncate font-medium text-text">{candidate.displayName}</span>
                      <span className="truncate text-caption text-text-muted">{secondary}</span>
                    </span>
                  </div>
                );
              })
            )}
          </div>
        </div>
      ) : null}
    </div>
  );
}
