import type { Metadata } from "next";
import { getLocale } from "next-intl/server";
import { PublicShell } from "@/components/public-shell";
import { getInfoDocument } from "@/features/info/info-documents";
import { LegalDocumentPage } from "@/features/legal/legal-document-page";

export async function generateMetadata(): Promise<Metadata> {
  return { title: getInfoDocument("purchaseGuide", await getLocale()).title };
}

export default async function PurchaseGuidePage() {
  const doc = getInfoDocument("purchaseGuide", await getLocale());
  return (
    <PublicShell>
      <LegalDocumentPage doc={doc} breadcrumbTitle={doc.title} />
    </PublicShell>
  );
}
