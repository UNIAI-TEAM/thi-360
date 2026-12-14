import { describe, expect, it } from "vitest";
import {
  AVATAR_ASPECT,
  AVATAR_PREVIEW_SIZES_PX,
  COVER_ASPECT,
  COVER_PREVIEW_ASPECTS,
  MAX_UPLOAD_BYTES,
  MAX_UPLOAD_MB,
} from "./constants";
import { IMAGE_POSITION_MESSAGES_EN, IMAGE_POSITION_MESSAGES_VI } from "./messages";

function formatAspectFromNumber(aspect: number): string {
  for (let denominator = 1; denominator <= 20; denominator += 1) {
    const numerator = Math.round(aspect * denominator);
    if (Math.abs(numerator / denominator - aspect) < 1e-6) {
      return `${numerator}:${denominator}`;
    }
  }
  return aspect.toFixed(2);
}

describe("image-position constants & vi/en copy parity (AC-4)", () => {
  it("defines expected cover, avatar, preview, and upload size constants", () => {
    expect(COVER_ASPECT).toBeCloseTo(16 / 9, 6);
    expect(AVATAR_ASPECT).toBe(1);
    expect(MAX_UPLOAD_BYTES).toBe(20 * 1024 * 1024);
    expect(MAX_UPLOAD_MB).toBe(20);
    expect(COVER_PREVIEW_ASPECTS).toEqual({
      storefront: 2.05,
      detail: 16 / 6,
      myExams: 16 / 9,
    });
    expect(AVATAR_PREVIEW_SIZES_PX).toEqual({
      profileCard: 112,
      header: 32,
    });
  });

  it("matches aspect ratio and max MB constants in Vietnamese and English hints", () => {
    const expectedRatio = formatAspectFromNumber(COVER_ASPECT);
    const expectedMaxMbText = `${MAX_UPLOAD_BYTES / (1024 * 1024)} MB`;

    for (const [locale, messages] of [
      ["vi", IMAGE_POSITION_MESSAGES_VI],
      ["en", IMAGE_POSITION_MESSAGES_EN],
    ] as const) {
      expect(messages.coverHint, `${locale} coverHint ratio`).toContain(expectedRatio);
      expect(messages.coverHint, `${locale} coverHint size`).toContain(expectedMaxMbText);
      expect(messages.coverHintReadOnly, `${locale} coverHintReadOnly ratio`).toContain(expectedRatio);
      expect(messages.avatarHint, `${locale} avatarHint size`).toContain(expectedMaxMbText);
      expect(messages.errors.tooLargeUnknown, `${locale} tooLargeUnknown size`).toContain(expectedMaxMbText);
      expect(messages.errors.tooLarge("sample.jpg", "21"), `${locale} tooLarge size`).toContain(
        expectedMaxMbText,
      );
      expect(messages.previews.profileCardSize, `${locale} profileCard size`).toBe(
        `${AVATAR_PREVIEW_SIZES_PX.profileCard} px`,
      );
      expect(messages.previews.headerSize, `${locale} header size`).toBe(
        `${AVATAR_PREVIEW_SIZES_PX.header} px`,
      );
    }
  });

  it("keeps English messages free of Vietnamese diacritics", () => {
    const vietnameseRe =
      /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬÈÉẺẼẸÊỀẾỂỄỆÌÍỈĨỊÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢÙÚỦŨỤƯỪỨỬỮỰỲÝỶỸỴĐ]/;

    const samples = [
      IMAGE_POSITION_MESSAGES_EN.coverHint,
      IMAGE_POSITION_MESSAGES_EN.coverHintReadOnly,
      IMAGE_POSITION_MESSAGES_EN.avatarHint,
      IMAGE_POSITION_MESSAGES_EN.dropzoneTitle,
      IMAGE_POSITION_MESSAGES_EN.chooseImage,
      IMAGE_POSITION_MESSAGES_EN.changeImage,
      IMAGE_POSITION_MESSAGES_EN.adjust,
      IMAGE_POSITION_MESSAGES_EN.removeImage,
      IMAGE_POSITION_MESSAGES_EN.currentImage,
      IMAGE_POSITION_MESSAGES_EN.uploading,
      IMAGE_POSITION_MESSAGES_EN.emptyImage,
      IMAGE_POSITION_MESSAGES_EN.keepCurrent,
      IMAGE_POSITION_MESSAGES_EN.errors.tooLarge("a.jpg", "22"),
      IMAGE_POSITION_MESSAGES_EN.errors.tooLargeUnknown,
      IMAGE_POSITION_MESSAGES_EN.errors.animated("a.webp"),
      IMAGE_POSITION_MESSAGES_EN.errors.unsupportedType("a.heic"),
      IMAGE_POSITION_MESSAGES_EN.errors.empty("a.jpg"),
      IMAGE_POSITION_MESSAGES_EN.errors.uploadFailed,
      IMAGE_POSITION_MESSAGES_EN.editor.coverTitle,
      IMAGE_POSITION_MESSAGES_EN.editor.avatarTitle,
      IMAGE_POSITION_MESSAGES_EN.editor.coverDescription,
      IMAGE_POSITION_MESSAGES_EN.editor.avatarDescription,
      IMAGE_POSITION_MESSAGES_EN.editor.fitDescription,
      IMAGE_POSITION_MESSAGES_EN.editor.savingDescription,
      IMAGE_POSITION_MESSAGES_EN.editor.dragHint,
      IMAGE_POSITION_MESSAGES_EN.editor.standardFrameBadge("16 : 9"),
      IMAGE_POSITION_MESSAGES_EN.editor.cover16x9VerticalHint,
      IMAGE_POSITION_MESSAGES_EN.editor.mainFrameFitsHint("Storefront card"),
      IMAGE_POSITION_MESSAGES_EN.editor.previewHeading,
      IMAGE_POSITION_MESSAGES_EN.editor.horizontalLabel,
      IMAGE_POSITION_MESSAGES_EN.editor.verticalLabel,
      IMAGE_POSITION_MESSAGES_EN.editor.horizontalValueText(30),
      IMAGE_POSITION_MESSAGES_EN.editor.verticalValueText(50),
      IMAGE_POSITION_MESSAGES_EN.editor.center,
      IMAGE_POSITION_MESSAGES_EN.editor.cancel,
      IMAGE_POSITION_MESSAGES_EN.editor.save,
      IMAGE_POSITION_MESSAGES_EN.editor.close,
      IMAGE_POSITION_MESSAGES_EN.editor.announcedPosition(30, 50),
      IMAGE_POSITION_MESSAGES_EN.editor.announcedCentered,
      IMAGE_POSITION_MESSAGES_EN.previews.storefront,
      IMAGE_POSITION_MESSAGES_EN.previews.detail,
      IMAGE_POSITION_MESSAGES_EN.previews.myExams,
      IMAGE_POSITION_MESSAGES_EN.previews.profileCard,
      IMAGE_POSITION_MESSAGES_EN.previews.header,
    ];

    for (const text of samples) {
      expect(vietnameseRe.test(text), `Unexpected Vietnamese diacritic in EN string: ${text}`).toBe(false);
    }
  });
});
