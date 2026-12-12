"use client";

import {
  Button,
  Card,
  Chip,
  Combobox,
  Label,
  QuantityStepper,
  Skeleton,
  StatusChip,
  cn,
  focusRing,
} from "@thi360/ui";
import { AlertTriangle, CheckCircle2, Info, Lock, Trash2 } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useId, useMemo, useState } from "react";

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

const MAX_PREVIEW_LINES = 5;
const MIN_LINE_QUANTITY = 1;
const MAX_LINE_QUANTITY = 10;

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
  const reasonId = useId();

  const saved = Boolean(promotionId);
  const examsQuery = useExamPickerQuery("", saved && canViewExams, 100);
  const bundlesQuery = useBundlePickerQuery("", saved && canViewExams, 100);

  const candidates = useMemo<CartCandidate[]>(() => {
    const map = new Map<string, CartCandidate>();

    for (const item of scopeItems) {
      if (item.type === "EXAM" || item.type === "BUNDLE") {
        const productType: ProductType = item.type;
        const key = candidateKey(productType, item.id);
        const fallbackName =
          productType === "BUNDLE" ? tCart("unnamedBundle") : tCart("unnamedExam");
        map.set(key, {
          key,
          productType,
          productId: item.id,
          code: item.code,
          name: item.name ?? item.code ?? fallbackName,
        });
      }
    }

    for (const warn of capWarnings) {
      const key = candidateKey("EXAM", warn.examId);
      if (!map.has(key)) {
        map.set(key, {
          key,
          productType: "EXAM",
          productId: warn.examId,
          name: warn.examName,
        });
      }
    }

    for (const exam of examsQuery.data ?? []) {
      const key = candidateKey("EXAM", exam.id);
      map.set(key, {
        key,
        productType: "EXAM",
        productId: exam.id,
        code: exam.code,
        name: exam.name,
      });
    }

    for (const bundle of bundlesQuery.data ?? []) {
      const key = candidateKey("BUNDLE", bundle.id);
      map.set(key, {
        key,
        productType: "BUNDLE",
        productId: bundle.id,
        code: bundle.code,
        name: bundle.name,
      });
    }

    return Array.from(map.values());
  }, [bundlesQuery.data, capWarnings, examsQuery.data, scopeItems, tCart]);

  const [selectedLines, setSelectedLines] = useState<SelectedCartLine[]>([]);

  const selectedKeys = useMemo(() => new Set(selectedLines.map((line) => line.key)), [selectedLines]);

  const availableOptions = useMemo(
    () =>
      candidates
        .filter((candidate) => !selectedKeys.has(candidate.key))
        .map((candidate) => {
          const textLabel = candidateDisplayLabel(candidate);
          const typeLabel =
            candidate.productType === "BUNDLE"
              ? tCart("productTypeBundle")
              : tCart("productTypeExam");
          return {
            value: candidate.key,
            textValue: `${typeLabel} ${textLabel}`,
            label: (
              <span className="flex min-w-0 flex-wrap items-center gap-1.5">
                <span className="shrink-0 rounded-sm bg-subtle px-1.5 py-0.5 text-caption font-medium text-text-secondary">
                  {typeLabel}
                </span>
                <span data-exam-content className="min-w-0 wrap-anywhere">
                  {textLabel}
                </span>
              </span>
            ),
          };
        }),
    [candidates, selectedKeys, tCart],
  );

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

  const handleAddProduct = (key: string) => {
    if (!key || selectedLines.length >= MAX_PREVIEW_LINES) return;
    const candidate = candidates.find((item) => item.key === key);
    if (!candidate || selectedKeys.has(candidate.key)) return;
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
  };

  const handleQuantityChange = (key: string, nextQuantity: number) => {
    setSelectedLines((prev) =>
      prev.map((line) => (line.key === key ? { ...line, quantity: nextQuantity } : line)),
    );
  };

  const handleRemoveLine = (key: string) => {
    setSelectedLines((prev) => prev.filter((line) => line.key !== key));
  };

  const isLoadingCandidates =
    saved &&
    canViewExams &&
    candidates.length === 0 &&
    (examsQuery.isLoading || bundlesQuery.isLoading);
  const candidateLoadError =
    saved &&
    canViewExams &&
    candidates.length === 0 &&
    !isLoadingCandidates &&
    (examsQuery.isError || bundlesQuery.isError)
      ? (examsQuery.error ?? bundlesQuery.error)
      : null;

  const isAtLineLimit = selectedLines.length >= MAX_PREVIEW_LINES;
  const comboboxLabels = {
    filterLabel: tCart("searchProductLabel"),
    filterPlaceholder: tCart("searchProductPlaceholder"),
    noMatch: tCart("noProductMatch"),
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
          <Combobox
            id={pickerId}
            disabled
            aria-describedby={reasonId}
            value=""
            onValueChange={() => {}}
            options={[]}
            placeholder={tCart("addProductPlaceholder")}
            labels={comboboxLabels}
          />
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
          ) : candidates.length === 0 ? (
            <p className="text-caption text-text-muted">{tCart("emptyProducts")}</p>
          ) : (
            <>
              <div className="flex flex-col gap-1.5">
                <Label htmlFor={pickerId}>{tCart("addProductLabel")}</Label>
                <Combobox
                  id={pickerId}
                  value=""
                  disabled={isAtLineLimit || availableOptions.length === 0}
                  onValueChange={handleAddProduct}
                  options={availableOptions}
                  placeholder={tCart("addProductPlaceholder")}
                  labels={comboboxLabels}
                />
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
