import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { AiConfigView } from "@/features/ai-config/ai-config-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("aiConfig");
  return { title: `${t("title")} · thi360.vn` };
}

export default function AiConfigPage() {
  return <AiConfigView />;
}
