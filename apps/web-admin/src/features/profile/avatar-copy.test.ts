import { describe, expect, it } from "vitest";
import { MAX_UPLOAD_MB } from "@thi360/ui";
import en from "@/messages/en.json";
import vi from "@/messages/vi.json";

function collectStringValues(branch: unknown): string[] {
  if (typeof branch === "string") return [branch];
  if (typeof branch !== "object" || branch === null) return [];
  return Object.values(branch).flatMap(collectStringValues);
}

describe("web-admin avatar copy (SPEC-A AC-3)", () => {
  const viAvatar = vi.profile.avatar;
  const enAvatar = en.profile.avatar;

  it("matches SPEC-A AC-3 hint copy and 20 MB constant in vi and en", () => {
    expect(viAvatar.hint).toBe(
      `Ảnh hiện trong khung tròn. Nhận JPG, PNG hoặc WEBP, tối đa ${MAX_UPLOAD_MB} MB. Tải lên xong, bạn bấm Điều chỉnh để chọn phần muốn hiện.`,
    );
    expect(enAvatar.hint).toBe(
      `Image displays in a circular frame. Accepts JPG, PNG, or WEBP, up to ${MAX_UPLOAD_MB} MB. After uploading, click Adjust to choose which part to show.`,
    );
  });

  it("removes old 5 MB, 4.096/4,096 px, and square-crop wording from the avatar branch in vi and en", () => {
    const forbidden = /\b5\s*MB\b|4[.,]096|cắt vuông|cropped/i;
    for (const value of [...collectStringValues(viAvatar), ...collectStringValues(enAvatar)]) {
      expect(value).not.toMatch(forbidden);
    }
  });

  it("leaves unrelated branches such as Excel 5 MB import limits untouched", () => {
    expect(vi.bulkImport.errorCodes.IMPORT_FILE_TOO_LARGE).toContain("5 MB");
    expect(en.bulkImport.errorCodes.IMPORT_FILE_TOO_LARGE).toContain("5 MB");
  });
});
