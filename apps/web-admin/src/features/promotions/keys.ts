import type {
  PromotionCartPreviewLine,
  PromotionDetailQueryParams,
  PromotionsListQueryParams,
} from "./types";

export const promotionKeys = {
  all: ["promotions"] as const,
  lists: () => [...promotionKeys.all, "list"] as const,
  list: (params: PromotionsListQueryParams) =>
    [...promotionKeys.lists(), params.kind, params] as const,
  details: () => [...promotionKeys.all, "detail"] as const,
  detailBase: (id: string) => [...promotionKeys.details(), id] as const,
  detail: (id: string, params: PromotionDetailQueryParams) =>
    [...promotionKeys.detailBase(id), params] as const,
  examKinds: () => [...promotionKeys.all, "exam-kinds"] as const,
  examPicker: (q: string, size = 20) => [...promotionKeys.all, "exam-picker", q, size] as const,
  bundlePicker: (q: string, size = 20) => [...promotionKeys.all, "bundle-picker", q, size] as const,
  classPicker: (q: string, size = 20) => [...promotionKeys.all, "class-picker", q, size] as const,
  userPicker: (q: string) => [...promotionKeys.all, "user-picker", q] as const,
  cartPreviewsFor: (promotionId: string) =>
    [...promotionKeys.all, "cart-preview", promotionId] as const,
  cartPreview: (promotionId: string, lines: readonly PromotionCartPreviewLine[]) =>
    [
      ...promotionKeys.cartPreviewsFor(promotionId),
      lines.map((line) => `${line.productType}:${line.productId}:${line.quantity}`),
    ] as const,
};
