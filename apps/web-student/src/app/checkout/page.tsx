import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { CheckoutView } from "@/features/checkout/checkout-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("checkout");
  return { title: t("pageTitle") };
}

export default function CartCheckoutPage() {
  return (
    <Suspense>
      <CheckoutView mode="cart" />
    </Suspense>
  );
}
