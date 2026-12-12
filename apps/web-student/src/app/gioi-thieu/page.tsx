import type { Metadata } from "next";
import { getLocale } from "next-intl/server";
import { PublicShell } from "@/components/public-shell";
import { getInfoDocument } from "@/features/info/info-documents";
import { LegalDocumentPage } from "@/features/legal/legal-document-page";

export async function generateMetadata(): Promise<Metadata> {
  return { title: getInfoDocument("about", await getLocale()).title };
}

export default async function AboutPage() {
  const doc = getInfoDocument("about", await getLocale());
  return (
    <PublicShell>
      <LegalDocumentPage doc={doc} breadcrumbTitle={doc.title} />
    </PublicShell>
  );
}
