import type { ReactElement } from "react";

import { SessionProvider } from "@/features/session/session-provider";
import en from "@/messages/en.json";
import vi from "@/messages/vi.json";
import { TEST_ADMIN_SESSION } from "@/test/fixtures";
import { renderWithProviders } from "@/test/render";

import type {
  AnnouncementDetail,
  AnnouncementProductView,
  AnnouncementSummary,
  StudentOptionView,
} from "../types";

export const ANNOUNCEMENTS_PATH = "/api/v1/admin/announcements";
export const ANNOUNCEMENT_DETAIL_PATH = "/api/v1/admin/announcements/{id}";
export const ANNOUNCEMENT_CANCEL_PATH = "/api/v1/admin/announcements/{id}/cancel";
export const ANNOUNCEMENT_ESTIMATE_PATH = "/api/v1/admin/announcements/estimate";
export const ANNOUNCEMENT_PRODUCTS_PATH = "/api/v1/admin/announcements/product-options";
export const ANNOUNCEMENT_STUDENTS_PATH = "/api/v1/admin/announcements/student-options";

export const ANN_ID_1 = "11111111-1111-4111-8111-111111111111";
export const ANN_ID_2 = "22222222-2222-4222-8222-222222222222";
export const EXAM_PRODUCT_ID = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
export const BUNDLE_PRODUCT_ID = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";

export const FULL_ANNOUNCEMENT_PERMISSIONS = ["ANNOUNCEMENT.VIEW", "ANNOUNCEMENT.MODIFY"];
export const VIEW_ONLY_ANNOUNCEMENT_PERMISSIONS = ["ANNOUNCEMENT.VIEW"];

export function productOptionFixture(
  overrides: Partial<AnnouncementProductView> = {},
): AnnouncementProductView {
  return {
    type: "EXAM",
    productId: EXAM_PRODUCT_ID,
    code: "DE-0001",
    name: "Đề thi thử ĐGNL HSA số 1",
    ...overrides,
  };
}

export function bundleOptionFixture(
  overrides: Partial<AnnouncementProductView> = {},
): AnnouncementProductView {
  return {
    type: "BUNDLE",
    productId: BUNDLE_PRODUCT_ID,
    code: "BD-0002",
    name: "Bộ đề luyện thi ĐGNL HSA 2026",
    ...overrides,
  };
}

export function makeStudents(count: number, startIndex = 1): StudentOptionView[] {
  return Array.from({ length: count }, (_, idx) => {
    const n = String(startIndex + idx).padStart(3, "0");
    return {
      userId: `00000000-0000-4000-8000-000000000${n}`,
      fullName: `Học viên ${n}`,
      email: `student${n}@example.com`,
    };
  });
}

export function announcementSummaryFixture(
  overrides: Partial<AnnouncementSummary> = {},
): AnnouncementSummary {
  return {
    id: ANN_ID_1,
    title: "Lịch mở đề thi thử ĐGNL HSA đợt 2",
    audienceType: "ALL_STUDENTS",
    recipientCount: 1240,
    recipientCountIsEstimate: true,
    status: "SCHEDULED",
    scheduledAt: "2026-12-20T01:00:00Z",
    createdByName: "Nguyễn Minh Anh",
    ...overrides,
  };
}

export function announcementDetailFixture(
  overrides: Partial<AnnouncementDetail> = {},
): AnnouncementDetail {
  return {
    id: ANN_ID_1,
    title: "Lịch mở đề thi thử ĐGNL HSA đợt 2",
    body: "Hệ thống mở đề thi thử đợt 2 từ 08:00 ngày 20/12/2026.\nThí sinh vào mục Bài thi của tôi để xem hướng dẫn.",
    audienceType: "ALL_STUDENTS",
    recipientCount: 1240,
    recipientCountIsEstimate: true,
    status: "SCHEDULED",
    scheduledAt: "2026-12-20T01:00:00Z",
    timing: {
      mode: "SCHEDULED",
      scheduledAt: "2026-12-20T01:00:00Z",
    },
    createdByName: "Nguyễn Minh Anh",
    notificationsCreated: 0,
    push: {
      accepted: 0,
      pending: 0,
      failed: 0,
      recipientsWithoutDevice: 0,
    },
    version: 2,
    ...overrides,
  };
}

export function renderWithAnnouncementSession(
  ui: ReactElement,
  options: {
    permissions?: string[];
    realm?: "APP" | "MASTER";
    locale?: "vi" | "en";
  } = {},
) {
  const {
    permissions = FULL_ANNOUNCEMENT_PERMISSIONS,
    realm = "APP",
    locale = "vi",
  } = options;
  return renderWithProviders(
    <SessionProvider
      loadSession={async () => ({
        ...TEST_ADMIN_SESSION,
        realm,
        permissions,
      })}
    >
      {ui}
    </SessionProvider>,
    {
      locale,
      messages: locale === "en" ? en : vi,
    },
  );
}
