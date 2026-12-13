import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { CheckoutResultView } from "@/features/checkout/checkout-result-view";
import { SUPPRESSED_IOS_APP_BANNER_METADATA } from "@/lib/mobile-app";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("checkout");
  return { title: t("resultPageTitle"), ...SUPPRESSED_IOS_APP_BANNER_METADATA };
}

export default function CheckoutResultPage() {
  return (
    <Suspense>
      <CheckoutResultView />
    </Suspense>
  );
}
