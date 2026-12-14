import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { BulkImportHistoryView } from "@/features/bulk-import/components/bulk-import-history-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("bulkImport");
  return { title: `${t("history.title")} · thi360.vn` };
}

export default function BulkImportHistoryPage() {
  return <BulkImportHistoryView />;
}
