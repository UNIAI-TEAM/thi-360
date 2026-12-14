import { describe, expect, it } from "vitest";

import { toFormValues } from "../schema";
import type { AnnouncementDetail, StudentOptionView } from "../types";

const TWENTY_FIVE_USERS: StudentOptionView[] = Array.from({ length: 25 }, (_, index) => {
  const num = String(index + 1).padStart(2, "0");
  return {
    userId: `00000000-0000-4000-8000-0000000000${num}`,
    fullName: `Hoc vien ${num}`,
    email: `student${num}@example.com`,
  };
});

describe("toFormValues", () => {
  it("toFormValues keeps 25 selected users", () => {
    const detail: AnnouncementDetail = {
      id: "11111111-1111-4111-8111-111111111111",
      title: "Thong bao cho nhom 25 hoc vien",
      body: "Noi dung gui rieng.",
      audienceType: "SELECTED",
      selectedUsers: TWENTY_FIVE_USERS,
      recipientCount: 25,
      recipientCountIsEstimate: true,
      status: "SCHEDULED",
      scheduledAt: "2026-12-20T01:00:00Z",
      timing: {
        mode: "SCHEDULED",
        scheduledAt: "2026-12-20T01:00:00Z",
      },
      createdByName: "Nguyen Minh Anh",
      notificationsCreated: 0,
      push: {
        accepted: 0,
        pending: 0,
        failed: 0,
        recipientsWithoutDevice: 0,
      },
      version: 2,
    };

    const values = toFormValues(detail);

    expect(values.selectedUsers.map((user) => user.userId)).toEqual(
      TWENTY_FIVE_USERS.map((user) => user.userId),
    );
    expect(values.audienceType).toBe("SELECTED");
  });
});
