import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { CheckoutView } from "@/features/checkout/checkout-view";
import { SUPPRESSED_IOS_APP_BANNER_METADATA } from "@/lib/mobile-app";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("checkout");
  return { title: t("pageTitle"), ...SUPPRESSED_IOS_APP_BANNER_METADATA };
}

export default function CartCheckoutPage() {
  return (
    <Suspense>
      <CheckoutView mode="cart" />
    </Suspense>
  );
}
