import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { CartView } from "@/features/cart/cart-view";
import { SUPPRESSED_IOS_APP_BANNER_METADATA } from "@/lib/mobile-app";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("cart");
  return { title: t("pageTitle"), ...SUPPRESSED_IOS_APP_BANNER_METADATA };
}

export default function CartPage() {
  return <CartView />;
}
