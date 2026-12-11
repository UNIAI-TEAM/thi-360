import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { CartView } from "@/features/cart/cart-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("cart");
  return { title: t("pageTitle") };
}

export default function CartPage() {
  return <CartView />;
}
