"use client";

import {
  Button,
  Card,
  Chip,
  Input,
  Label,
  QuantityStepper,
  Skeleton,
  StatusChip,
  cn,
  focusRing,
  matchesFilter,
} from "@thi360/ui";
import { AlertTriangle, CheckCircle2, ChevronDown, Info, Lock, Search, Trash2, X } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useEffect, useId, useMemo, useRef, useState, type KeyboardEvent } from "react";

import { usePermissions, useSession } from "@/features/session/session-provider";

import { resolvePromotionErrorMessage } from "../errors";
import { formatVnd } from "../format";
import { useBundlePickerQuery, useCartPreviewQuery, useExamPickerQuery } from "../queries";
import type {
  CapWarning,
  CartQuoteLine,
  CartQuoteVoucher,
  PromotionCartPreviewLine,
  PromotionScopeItemView,
} from "../types";
import { useDebouncedSearch } from "./promotion-target-pickers";

const MAX_PREVIEW_LINES = 5;
const MIN_LINE_QUANTITY = 1;
const MAX_LINE_QUANTITY = 10;

const OPEN_KEYS = new Set(["ArrowDown", "ArrowUp"]);

function isPrintableKey(event: KeyboardEvent) {
  return event.key.length === 1 && event.key !== " " && !event.ctrlKey && !event.metaKey && !event.altKey;
}

const triggerButtonClass =
  "flex min-h-10 w-full items-center justify-between gap-2 rounded-md border border-border bg-surface px-3 py-1.5 text-left text-body text-text shadow-xs transition-[color,background-color,border-color,box-shadow] duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none hover:border-border-strong focus:outline-hidden focus:border-primary-text focus:ring-3 focus:ring-primary-text/15 disabled:cursor-not-allowed disabled:bg-subtle disabled:opacity-60";

type ProductType = PromotionCartPreviewLine["productType"];

interface CartCandidate {
  key: string;
  productType: ProductType;
  productId: string;
  code?: string;
  name: string;
}

interface SelectedCartLine {
  key: string;
  productType: ProductType;
  productId: string;
  quantity: number;
  code?: string;
  name: string;
}

function candidateKey(productType: ProductType, productId: string): string {
  return `${productType}:${productId}`;
}

function candidateDisplayLabel(candidate: Pick<CartCandidate, "code" | "name">): string {
  if (candidate.code && candidate.name && candidate.code !== candidate.name) {
    return `${candidate.code} - ${candidate.name}`;
  }
  return candidate.name || candidate.code || "";
}

function formatLineGroups(
  line: CartQuoteLine,
  locale: string,
  tCart: (key: string, values?: Record<string, string | number>) => string,
): string {
  if (line.groups.length === 0) return "";
  return line.groups
    .map((group) =>
      tCart("groupItem", {
        count: group.count,
        price:
          group.priceAfterPromotionVnd === 0
            ? tCart("free")
            : formatVnd(group.priceAfterPromotionVnd, locale),
      }),
    )
    .join(", ");
}

function renderVoucherBanner(
  voucher: CartQuoteVoucher,
  locale: string,
  tCart: (key: string, values?: Record<string, string | number>) => string,
) {
  if (voucher.state === "APPLIED") {
    return (
      <div
        role="status"
        className="flex items-start gap-2 rounded-md border border-success/30 bg-success-bg px-3 py-2 text-caption text-success"
      >
        <CheckCircle2 aria-hidden className="mt-0.5 size-4 shrink-0" />
        <p className="min-w-0 wrap-anywhere">
          {tCart("voucherStates.APPLIED", {
            code: voucher.code,
            discount: formatVnd(voucher.discountVnd, locale),
          })}
        </p>
      </div>
    );
  }

  if (voucher.state === "MIN_SUBTOTAL") {
    return (
      <div
        role="status"
        className="flex items-start gap-2 rounded-md border border-warning/30 bg-warning-bg px-3 py-2 text-caption text-warning"
      >
        <AlertTriangle aria-hidden className="mt-0.5 size-4 shrink-0" />
        <p className="min-w-0 wrap-anywhere">
          {tCart("voucherStates.MIN_SUBTOTAL", {
            shortfall: formatVnd(voucher.shortfallVnd ?? 0, locale),
          })}
        </p>
      </div>
    );
  }

  return (
    <div
      role="status"
      className="flex items-start gap-2 rounded-md border border-border bg-subtle px-3 py-2 text-caption text-text-secondary"
    >
      <Info aria-hidden className="mt-0.5 size-4 shrink-0 text-text-muted" />
      <p className="min-w-0 wrap-anywhere">{tCart(`voucherStates.${voucher.state}`)}</p>
    </div>
  );
}

export function PromotionCartPreviewCard({
  promotionId,
  hasUnsavedChanges = false,
  scopeItems = [],
  capWarnings = [],
}: {
  promotionId?: string;
  hasUnsavedChanges?: boolean;
  scopeItems?: readonly PromotionScopeItemView[];
  capWarnings?: readonly CapWarning[];
}) {
  const t = useTranslations("promotions");
  const tCart = useTranslations("promotions.form.cartPreview");
  const tErrors = useTranslations("promotions.errors");
  const locale = useLocale();
  const session = useSession();
  const { can } = usePermissions();
  const isPlatformAdmin = session.status === "ready" && session.session.realm === "MASTER";
  const canViewExams = isPlatformAdmin || can("EXAM.VIEW");

  const pickerId = useId();
  const listId = useId();
  const reasonId = useId();

  const { searchText, debouncedQ, handleChange: handleSearchChange } = useDebouncedSearch();
  const [pickerOpen, setPickerOpen] = useState(false);
  const [activeKey, setActiveKey] = useState<string | undefined>(undefined);
  const pickerContainerRef = useRef<HTMLDivElement>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const searchInputRef = useRef<HTMLInputElement>(null);

  const saved = Boolean(promotionId);
  const examsQuery = useExamPickerQuery(debouncedQ, saved && canViewExams, 100);
  const bundlesQuery = useBundlePickerQuery(debouncedQ, saved && canViewExams, 100);

  const candidates = useMemo<CartCandidate[]>(() => {
    const map = new Map<string, CartCandidate>();
    const trimmedSearch = searchText.trim();
    const serverMatchesCurrentSearch = debouncedQ === searchText;

    const matchesLocal = (productType: ProductType, candidate: Pick<CartCandidate, "code" | "name">) => {
      if (!trimmedSearch) return true;
      const typeLabel =
        productType === "BUNDLE" ? tCart("productTypeBundle") : tCart("productTypeExam");
      return matchesFilter(`${typeLabel} ${candidateDisplayLabel(candidate)}`, trimmedSearch);
    };

    for (const item of scopeItems) {
      if (item.type === "EXAM" || item.type === "BUNDLE") {
        const productType: ProductType = item.type;
        const key = candidateKey(productType, item.id);
        const fallbackName =
          productType === "BUNDLE" ? tCart("unnamedBundle") : tCart("unnamedExam");
        const next: CartCandidate = {
          key,
          productType,
          productId: item.id,
          code: item.code,
          name: item.name ?? item.code ?? fallbackName,
        };
        if (matchesLocal(productType, next)) {
          map.set(key, next);
        }
      }
    }

    for (const warn of capWarnings) {
      const key = candidateKey("EXAM", warn.examId);
      const next: CartCandidate = {
        key,
        productType: "EXAM",
        productId: warn.examId,
        name: warn.examName,
      };
      if (!map.has(key) && matchesLocal("EXAM", next)) {
        map.set(key, next);
      }
    }

    for (const exam of examsQuery.data ?? []) {
      const key = candidateKey("EXAM", exam.id);
      const next: CartCandidate = {
        key,
        productType: "EXAM",
        productId: exam.id,
        code: exam.code,
        name: exam.name,
      };
      if (!trimmedSearch || serverMatchesCurrentSearch || matchesLocal("EXAM", next)) {
        map.set(key, next);
      }
    }

    for (const bundle of bundlesQuery.data ?? []) {
      const key = candidateKey("BUNDLE", bundle.id);
      const next: CartCandidate = {
        key,
        productType: "BUNDLE",
        productId: bundle.id,
        code: bundle.code,
        name: bundle.name,
      };
      if (!trimmedSearch || serverMatchesCurrentSearch || matchesLocal("BUNDLE", next)) {
        map.set(key, next);
      }
    }

    return Array.from(map.values());
  }, [bundlesQuery.data, capWarnings, debouncedQ, examsQuery.data, scopeItems, searchText, tCart]);

  const [selectedLines, setSelectedLines] = useState<SelectedCartLine[]>([]);

  const selectedKeys = useMemo(() => new Set(selectedLines.map((line) => line.key)), [selectedLines]);

  const availableOptions = useMemo(
    () =>
      candidates
        .filter((candidate) => !selectedKeys.has(candidate.key))
        .map((candidate, index) => {
          const textLabel = candidateDisplayLabel(candidate);
          const typeLabel =
            candidate.productType === "BUNDLE"
              ? tCart("productTypeBundle")
              : tCart("productTypeExam");
          return {
            id: `${listId}-${index}`,
            candidate,
            typeLabel,
            textLabel,
          };
        }),
    [candidates, listId, selectedKeys, tCart],
  );

  const activeOption =
    availableOptions.find((option) => option.candidate.key === activeKey) ?? availableOptions[0];

  useEffect(() => {
    if (pickerOpen) {
      searchInputRef.current?.focus();
    }
  }, [pickerOpen]);

  useEffect(() => {
    if (!pickerOpen) return;
    const handlePointerDown = (event: PointerEvent) => {
      if (
        pickerContainerRef.current &&
        !pickerContainerRef.current.contains(event.target as Node)
      ) {
        setPickerOpen(false);
        handleSearchChange("");
      }
    };
    document.addEventListener("pointerdown", handlePointerDown);
    return () => document.removeEventListener("pointerdown", handlePointerDown);
  }, [handleSearchChange, pickerOpen]);

  useEffect(() => {
    if (pickerOpen && activeOption) {
      document.getElementById(activeOption.id)?.scrollIntoView({ block: "nearest" });
    }
  }, [activeOption, pickerOpen]);

  const requestLines = useMemo<PromotionCartPreviewLine[]>(
    () =>
      selectedLines.map(({ productType, productId, quantity }) => ({
        productType,
        productId,
        quantity,
      })),
    [selectedLines],
  );

  const previewQuery = useCartPreviewQuery(promotionId, requestLines);

  const closePicker = (returnFocus = false) => {
    setPickerOpen(false);
    setActiveKey(undefined);
    handleSearchChange("");
    if (returnFocus) {
      triggerRef.current?.focus();
    }
  };

  const handleAddProduct = (candidate: CartCandidate) => {
    if (selectedLines.length >= MAX_PREVIEW_LINES) return;
    if (selectedKeys.has(candidate.key)) return;
    setSelectedLines((prev) => [
      ...prev,
      {
        key: candidate.key,
        productType: candidate.productType,
        productId: candidate.productId,
        quantity: MIN_LINE_QUANTITY,
        code: candidate.code,
        name: candidate.name,
      },
    ]);
    closePicker(false);
  };

  const handleQuantityChange = (key: string, nextQuantity: number) => {
    setSelectedLines((prev) =>
      prev.map((line) => (line.key === key ? { ...line, quantity: nextQuantity } : line)),
    );
  };

  const handleRemoveLine = (key: string) => {
    setSelectedLines((prev) => prev.filter((line) => line.key !== key));
  };

  const isInitialQuery = searchText === "" && debouncedQ === "";
  const isLoadingCandidates =
    saved &&
    canViewExams &&
    isInitialQuery &&
    selectedLines.length === 0 &&
    candidates.length === 0 &&
    (examsQuery.isLoading || bundlesQuery.isLoading);
  const candidateLoadError =
    saved &&
    canViewExams &&
    isInitialQuery &&
    selectedLines.length === 0 &&
    candidates.length === 0 &&
    !isLoadingCandidates &&
    (examsQuery.isError || bundlesQuery.isError)
      ? (examsQuery.error ?? bundlesQuery.error)
      : null;
  const hasNoProductsAtAll =
    isInitialQuery &&
    !pickerOpen &&
    selectedLines.length === 0 &&
    candidates.length === 0 &&
    !isLoadingCandidates &&
    !candidateLoadError;

  const isSearchingServer =
    canViewExams && (searchText !== debouncedQ || examsQuery.isFetching || bundlesQuery.isFetching);
  const searchLoadError =
    canViewExams &&
    !isSearchingServer &&
    availableOptions.length === 0 &&
    (examsQuery.isError || bundlesQuery.isError)
      ? (examsQuery.error ?? bundlesQuery.error)
      : null;

  const isAtLineLimit = selectedLines.length >= MAX_PREVIEW_LINES;
  const pickerDisabled = isAtLineLimit || (!canViewExams && availableOptions.length === 0);

  const moveActive = (step: 1 | -1) => {
    if (availableOptions.length === 0) return;
    const currentIndex = activeOption ? availableOptions.indexOf(activeOption) : -1;
    const nextIndex = (currentIndex + step + availableOptions.length) % availableOptions.length;
    setActiveKey(availableOptions[nextIndex]!.candidate.key);
  };

  const handleSearchKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key === "ArrowDown" || event.key === "ArrowUp") {
      event.preventDefault();
      moveActive(event.key === "ArrowDown" ? 1 : -1);
    } else if (event.key === "Enter") {
      event.preventDefault();
      if (activeOption) handleAddProduct(activeOption.candidate);
    } else if (event.key === "Escape") {
      event.preventDefault();
      closePicker(true);
    }
  };

  return (
    <Card className="flex flex-col gap-3 p-4">
      <div className="flex flex-col gap-1">
        <div className="flex items-center justify-between gap-2">
          <h2 className="text-body font-semibold text-text">{tCart("title")}</h2>
          {saved && (
            <span className="text-caption text-text-muted tabular-nums">
              {tCart("lineCount", { count: selectedLines.length })}
            </span>
          )}
        </div>
        <p className="text-caption text-text-muted">{tCart("description")}</p>
      </div>

      {!saved ? (
        <div className="flex flex-col gap-2">
          <Label htmlFor={pickerId}>{tCart("addProductLabel")}</Label>
          <button
            id={pickerId}
            type="button"
            role="combobox"
            aria-haspopup="listbox"
            aria-expanded={false}
            aria-controls={listId}
            disabled
            aria-describedby={reasonId}
            className={cn(triggerButtonClass, "text-text-placeholder")}
          >
            <span className="min-w-0 [overflow-wrap:anywhere]">{tCart("addProductPlaceholder")}</span>
            <ChevronDown aria-hidden className="size-4 shrink-0 text-text-muted" />
          </button>
          <p id={reasonId} className="flex items-start gap-1.5 text-caption text-text-secondary">
            <Lock aria-hidden className="mt-0.5 size-3.5 shrink-0 text-text-muted" />
            <span>{tCart("saveFirstReason")}</span>
          </p>
        </div>
      ) : (
        <div className="flex flex-col gap-3">
          {hasUnsavedChanges && (
            <p
              role="status"
              className="flex items-start gap-1.5 rounded-md border border-warning/30 bg-warning-bg px-3 py-2 text-caption text-warning"
            >
              <AlertTriangle aria-hidden className="mt-0.5 size-3.5 shrink-0" />
              <span>{tCart("savedVersionNotice")}</span>
            </p>
          )}

          {isLoadingCandidates ? (
            <div className="flex flex-col gap-2" aria-busy="true">
              <Skeleton className="h-4 w-1/2" />
              <Skeleton className="h-10 w-full" />
            </div>
          ) : candidateLoadError ? (
            <div
              role="alert"
              className="flex flex-col items-start gap-2 rounded-md border border-danger/30 bg-danger-bg px-3 py-2 text-caption text-danger"
            >
              <p>{resolvePromotionErrorMessage(candidateLoadError, tErrors)}</p>
              <Button
                type="button"
                variant="secondary"
                size="sm"
                onClick={() => {
                  void examsQuery.refetch();
                  void bundlesQuery.refetch();
                }}
              >
                {t("actions.retry")}
              </Button>
            </div>
          ) : hasNoProductsAtAll ? (
            <p className="text-caption text-text-muted">{tCart("emptyProducts")}</p>
          ) : (
            <>
              <div ref={pickerContainerRef} className="relative flex flex-col gap-1.5">
                <Label htmlFor={pickerId}>{tCart("addProductLabel")}</Label>
                <button
                  ref={triggerRef}
                  id={pickerId}
                  type="button"
                  role="combobox"
                  aria-haspopup="listbox"
                  aria-expanded={pickerOpen}
                  aria-controls={pickerOpen ? listId : undefined}
                  disabled={pickerDisabled}
                  onClick={() => {
                    if (pickerDisabled) return;
                    if (pickerOpen) {
                      closePicker(false);
                    } else {
                      setPickerOpen(true);
                    }
                  }}
                  onKeyDown={(event) => {
                    if (pickerOpen || pickerDisabled) return;
                    if (OPEN_KEYS.has(event.key)) {
                      event.preventDefault();
                      setPickerOpen(true);
                    } else if (isPrintableKey(event)) {
                      event.preventDefault();
                      handleSearchChange(event.key);
                      setPickerOpen(true);
                    }
                  }}
                  className={cn(triggerButtonClass, "text-text-placeholder")}
                >
                  <span className="min-w-0 [overflow-wrap:anywhere]">
                    {tCart("addProductPlaceholder")}
                  </span>
                  <ChevronDown aria-hidden className="size-4 shrink-0 text-text-muted" />
                </button>

                {pickerOpen && !pickerDisabled && (
                  <div className="absolute inset-x-0 top-full z-50 mt-1 flex flex-col overflow-hidden rounded-lg border border-border bg-surface shadow-md">
                    <div className="relative shrink-0 border-b border-border p-1.5">
                      <Search
                        aria-hidden
                        className="pointer-events-none absolute start-4 top-1/2 size-4 -translate-y-1/2 text-text-muted"
                      />
                      <Input
                        ref={searchInputRef}
                        type="text"
                        role="combobox"
                        aria-expanded
                        aria-controls={listId}
                        aria-autocomplete="list"
                        aria-activedescendant={activeOption?.id}
                        aria-label={tCart("searchProductLabel")}
                        placeholder={tCart("searchProductPlaceholder")}
                        autoComplete="off"
                        spellCheck={false}
                        value={searchText}
                        onChange={(event) => {
                          handleSearchChange(event.target.value);
                          setActiveKey(undefined);
                        }}
                        onKeyDown={handleSearchKeyDown}
                        className={cn("h-9 ps-8", searchText ? "pe-8" : "pe-3")}
                      />
                      {searchText && (
                        <button
                          type="button"
                          aria-label={t("actions.clearSearch")}
                          onMouseDown={(event) => event.preventDefault()}
                          onClick={() => {
                            handleSearchChange("");
                            setActiveKey(undefined);
                          }}
                          className={cn(
                            "absolute end-2.5 top-1/2 inline-flex size-6 -translate-y-1/2 items-center justify-center rounded-sm text-text-muted hover:bg-subtle hover:text-text",
                            focusRing,
                          )}
                        >
                          <X aria-hidden className="size-3.5" />
                        </button>
                      )}
                    </div>

                    {availableOptions.length === 0 ? (
                      isSearchingServer ? (
                        <p role="status" className="m-0 px-3 py-3 text-body text-text-muted">
                          {t("form.picker.loading")}
                        </p>
                      ) : searchLoadError ? (
                        <div
                          role="alert"
                          className="flex flex-col items-start gap-2 px-3 py-2.5 text-caption text-danger"
                        >
                          <p>{resolvePromotionErrorMessage(searchLoadError, tErrors)}</p>
                          <Button
                            type="button"
                            variant="secondary"
                            size="sm"
                            onClick={() => {
                              void examsQuery.refetch();
                              void bundlesQuery.refetch();
                            }}
                          >
                            {t("actions.retry")}
                          </Button>
                        </div>
                      ) : (
                        <p role="status" className="m-0 px-3 py-3 text-body text-text-muted">
                          {tCart("noProductMatch")}
                        </p>
                      )
                    ) : (
                      <div
                        role="listbox"
                        id={listId}
                        aria-label={tCart("addProductLabel")}
                        className="max-h-80 min-h-0 overflow-y-auto p-1"
                      >
                        {availableOptions.map(({ id, candidate, typeLabel, textLabel }) => (
                          <div
                            key={candidate.key}
                            id={id}
                            role="option"
                            aria-selected={false}
                            data-highlighted={activeOption?.id === id ? "" : undefined}
                            onMouseDown={(event) => event.preventDefault()}
                            onPointerMove={() => {
                              if (activeKey !== candidate.key) setActiveKey(candidate.key);
                            }}
                            onClick={() => handleAddProduct(candidate)}
                            className="relative flex min-h-9 cursor-default items-center rounded-sm px-3 py-1.5 text-label font-medium text-text transition-colors duration-(--duration-fast) ease-(--ease-out) select-none motion-reduce:transition-none pointer-coarse:min-h-11 data-[highlighted]:bg-subtle"
                          >
                            <span className="flex min-w-0 flex-wrap items-center gap-1.5">
                              <span className="shrink-0 rounded-sm bg-subtle px-1.5 py-0.5 text-caption font-medium text-text-secondary">
                                {typeLabel}
                              </span>
                              <span data-exam-content className="min-w-0 wrap-anywhere">
                                {textLabel}
                              </span>
                            </span>
                          </div>
                        ))}
                        {isSearchingServer && (
                          <p role="status" className="m-0 px-3 py-1.5 text-caption text-text-muted">
                            {t("form.picker.loading")}
                          </p>
                        )}
                      </div>
                    )}
                  </div>
                )}

                {isAtLineLimit && (
                  <p className="text-caption text-text-muted">{tCart("maxLinesReached")}</p>
                )}
              </div>

              {selectedLines.length === 0 ? (
                <p className="rounded-md border border-dashed border-border bg-subtle/50 px-3 py-3 text-caption text-text-muted">
                  {tCart("emptyCart")}
                </p>
              ) : (
                <>
                  <ul role="list" className="flex flex-col gap-2">
                    {selectedLines.map((line) => {
                      const labelText = candidateDisplayLabel(line);
                      const typeLabel =
                        line.productType === "BUNDLE"
                          ? tCart("productTypeBundle")
                          : tCart("productTypeExam");
                      return (
                        <li
                          key={line.key}
                          className="flex flex-col gap-2 rounded-md border border-border bg-surface p-2.5"
                        >
                          <div className="flex items-start justify-between gap-2">
                            <div className="flex min-w-0 flex-col gap-1">
                              <Chip variant="tag" className="h-5 w-fit px-1.5 text-caption">
                                {typeLabel}
                              </Chip>
                              <span
                                data-exam-content
                                className="min-w-0 text-caption font-medium wrap-anywhere text-text"
                              >
                                {labelText}
                              </span>
                            </div>
                            <button
                              type="button"
                              aria-label={tCart("removeLine", { name: labelText })}
                              onClick={() => handleRemoveLine(line.key)}
                              className={cn(
                                "relative inline-flex size-7 shrink-0 items-center justify-center rounded-md text-text-muted transition-colors hover:bg-subtle hover:text-danger pointer-coarse:after:absolute pointer-coarse:after:-inset-2",
                                focusRing,
                              )}
                            >
                              <Trash2 aria-hidden className="size-4" />
                            </button>
                          </div>

                          <div className="flex items-center justify-between gap-2">
                            <QuantityStepper
                              size="sm"
                              value={line.quantity}
                              min={MIN_LINE_QUANTITY}
                              max={MAX_LINE_QUANTITY}
                              onChange={(next) => handleQuantityChange(line.key, next)}
                              label={tCart("quantityLabel", { name: labelText })}
                              decrementLabel={tCart("decrementQuantity", { name: labelText })}
                              incrementLabel={tCart("incrementQuantity", { name: labelText })}
                            />
                          </div>
                        </li>
                      );
                    })}
                  </ul>

                  {previewQuery.isLoading && (
                    <div className="flex flex-col gap-2" aria-busy="true">
                      <Skeleton className="h-4 w-3/4" />
                      <Skeleton className="h-16 w-full" />
                      <Skeleton className="h-6 w-1/2" />
                    </div>
                  )}

                  {previewQuery.isError && (
                    <div
                      role="alert"
                      className="flex flex-col items-start gap-2 rounded-md border border-danger/30 bg-danger-bg px-3 py-2 text-caption text-danger"
                    >
                      <p>{resolvePromotionErrorMessage(previewQuery.error, tErrors)}</p>
                      <Button
                        type="button"
                        variant="secondary"
                        size="sm"
                        onClick={() => void previewQuery.refetch()}
                      >
                        {t("actions.retry")}
                      </Button>
                    </div>
                  )}

                  {previewQuery.data && (
                    <div className="flex flex-col gap-2.5">
                      {previewQuery.data.voucher &&
                        renderVoucherBanner(previewQuery.data.voucher, locale, tCart)}

                      <div
                        aria-label={tCart("lineBreakdownLabel")}
                        className="flex flex-col divide-y divide-border rounded-md border border-border bg-surface"
                      >
                        {previewQuery.data.lines.map((line) => {
                          const groupText = formatLineGroups(line, locale, tCart);
                          return (
                            <div
                              key={`${line.position}-${line.code}`}
                              className="flex flex-col gap-1.5 p-2.5 text-caption"
                            >
                              <div className="flex items-start justify-between gap-2">
                                <span
                                  data-exam-content
                                  className="min-w-0 font-medium wrap-anywhere text-text"
                                >
                                  {line.productName ?? line.code} × {line.quantity}
                                </span>
                                {line.status === "UNAVAILABLE" ? (
                                  <StatusChip tone="danger">{tCart("unavailable")}</StatusChip>
                                ) : (
                                  <span className="shrink-0 font-semibold text-text tabular-nums">
                                    {formatVnd(line.lineTotalVnd, locale)}
                                  </span>
                                )}
                              </div>

                              {groupText && (
                                <p className="text-caption text-text-muted tabular-nums">{groupText}</p>
                              )}

                              {line.units.length > 0 && (
                                <ul
                                  role="list"
                                  className="flex flex-col gap-1 border-t border-border/60 pt-1.5"
                                >
                                  {line.units.map((unit) => (
                                    <li
                                      key={unit.ordinal}
                                      className="flex flex-wrap items-baseline justify-between gap-x-2 gap-y-0.5 text-caption text-text-secondary tabular-nums"
                                    >
                                      <span>{tCart("unitLabel", { ordinal: unit.ordinal })}</span>
                                      <span className="flex flex-wrap items-baseline justify-end gap-x-2">
                                        {unit.promotion && unit.promotion.discountVnd > 0 && (
                                          <span className="text-primary-text">
                                            {tCart("unitAuto")} -
                                            {formatVnd(unit.promotion.discountVnd, locale)}
                                          </span>
                                        )}
                                        {unit.voucherShareVnd > 0 && (
                                          <span className="text-primary-text">
                                            {tCart("unitVoucher")} -
                                            {formatVnd(unit.voucherShareVnd, locale)}
                                          </span>
                                        )}
                                        <span className="font-medium text-text">
                                          {formatVnd(unit.amountDueVnd, locale)}
                                        </span>
                                      </span>
                                    </li>
                                  ))}
                                </ul>
                              )}
                            </div>
                          );
                        })}
                      </div>

                      <dl className="flex flex-col gap-1.5 rounded-md border border-border bg-subtle p-3 text-caption">
                        <div className="flex items-center justify-between gap-2">
                          <dt className="text-text-muted">{tCart("listTotal")}</dt>
                          <dd className="font-medium text-text tabular-nums">
                            {formatVnd(previewQuery.data.totals.listVnd, locale)}
                          </dd>
                        </div>
                        {previewQuery.data.totals.promotionVnd > 0 && (
                          <div className="flex items-center justify-between gap-2">
                            <dt className="text-text-muted">{tCart("autoDiscount")}</dt>
                            <dd className="font-medium text-primary-text tabular-nums">
                              -{formatVnd(previewQuery.data.totals.promotionVnd, locale)}
                            </dd>
                          </div>
                        )}
                        {(previewQuery.data.totals.voucherVnd > 0 || previewQuery.data.voucher) && (
                          <div className="flex items-center justify-between gap-2">
                            <dt className="text-text-muted">{tCart("voucherDiscount")}</dt>
                            <dd className="font-medium text-primary-text tabular-nums">
                              -{formatVnd(previewQuery.data.totals.voucherVnd, locale)}
                            </dd>
                          </div>
                        )}
                        <div className="flex items-center justify-between gap-2 border-t border-border pt-2">
                          <dt className="font-semibold text-text">{tCart("amountDue")}</dt>
                          <dd className="text-body font-semibold text-text tabular-nums">
                            {formatVnd(previewQuery.data.totals.amountDueVnd, locale)}
                          </dd>
                        </div>
                      </dl>
                    </div>
                  )}
                </>
              )}
            </>
          )}
        </div>
      )}
    </Card>
  );
}
