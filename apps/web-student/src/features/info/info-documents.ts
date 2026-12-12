import type { LegalDocumentLocale, LegalPageDocument } from "@/features/legal/legal-document";
import aboutEn from "./content/about.en.json";
import aboutVi from "./content/about.vi.json";
import purchaseGuideEn from "./content/purchase-guide.en.json";
import purchaseGuideVi from "./content/purchase-guide.vi.json";

export type InfoDocumentId = "about" | "purchaseGuide";

/** Trang thông tin công khai (chỉ web học viên), hiển thị bằng khung của trang văn bản pháp lý. */
const INFO_DOCUMENTS: Record<InfoDocumentId, Record<LegalDocumentLocale, LegalPageDocument>> = {
  about: { vi: aboutVi as LegalPageDocument, en: aboutEn as LegalPageDocument },
  purchaseGuide: { vi: purchaseGuideVi as LegalPageDocument, en: purchaseGuideEn as LegalPageDocument },
};

export function getInfoDocument(id: InfoDocumentId, locale: string): LegalPageDocument {
  return INFO_DOCUMENTS[id][locale.toLowerCase().startsWith("en") ? "en" : "vi"];
}
