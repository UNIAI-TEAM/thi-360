import { Check, X } from "lucide-react";
import { useTranslations } from "next-intl";
import { cn } from "@thi360/ui";

export interface BenefitFlags {
  aiExplanation: boolean;
  strengthWeakness: boolean;
  note?: string | null;
}

/**
 * Quyền lợi của một bài/bộ đề, mỗi quyền lợi một dòng gạch đầu dòng (UNI-3067, uniworkos 1773).
 * Dùng chung cho chi tiết đơn hàng và màn thanh toán; `dense` cho cỡ chữ nhỏ của thẻ thanh toán.
 */
export function BenefitList({
  benefits,
  dense = false,
  className,
}: {
  benefits: BenefitFlags;
  dense?: boolean;
  className?: string;
}) {
  const t = useTranslations("storefront.detail.rights");
  const icon = dense ? "size-3.5" : "size-4";
  const rows = [
    { key: "ai", on: benefits.aiExplanation },
    { key: "strengths", on: benefits.strengthWeakness },
  ] as const;

  return (
    <div className={cn("flex flex-col gap-2", dense ? "text-caption" : "text-body", "text-text-secondary", className)}>
      <ul className="flex flex-col gap-1.5">
        {rows.map(({ key, on }) => (
          <li key={key} className="flex items-start gap-2">
            {on ? (
              <Check aria-hidden className={cn(icon, "mt-0.5 shrink-0 text-primary-text")} />
            ) : (
              <X aria-hidden className={cn(icon, "mt-0.5 shrink-0 text-text-muted")} />
            )}
            <span>
              {t(key)}: {on ? t("yes") : t("no")}
            </span>
          </li>
        ))}
      </ul>
      {benefits.note && (
        <p data-exam-content className={dense ? "text-text-secondary" : "text-field-label text-text-muted"}>
          {benefits.note}
        </p>
      )}
    </div>
  );
}
