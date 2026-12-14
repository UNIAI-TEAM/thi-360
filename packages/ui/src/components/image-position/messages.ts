import {
  UI_STRINGS_BY_LOCALE,
  UI_STRINGS_EN,
  UI_STRINGS_VI,
  type UiLocale,
} from "../../messages/ui-strings";
import { useUiStrings } from "../ui-strings";
import {
  AVATAR_ASPECT,
  AVATAR_PREVIEW_SIZES_PX,
  COVER_ASPECT,
  COVER_PREVIEW_ASPECTS,
  type FrameSpec,
} from "./constants";

export interface ImageUploadErrorMessages {
  tooLarge: (fileName: string, sizeMb: string) => string;
  tooLargeUnknown: string;
  animated: (fileName: string) => string;
  unsupportedType: (fileName: string) => string;
  empty: (fileName: string) => string;
  uploadFailed: string;
}

export interface ImagePositionEditorMessages {
  coverTitle: string;
  avatarTitle: string;
  coverDescription: string;
  avatarDescription: string;
  fitDescription: string;
  savingDescription: string;
  dragHint: string;
  standardFrameBadge: (ratioLabel: string) => string;
  cover16x9VerticalHint: string;
  mainFrameFitsHint: (previewNames: string) => string;
  previewHeading: string;
  horizontalLabel: string;
  verticalLabel: string;
  horizontalValueText: (percent: number) => string;
  verticalValueText: (percent: number) => string;
  center: string;
  cancel: string;
  save: string;
  close: string;
  frameMovableSuffix: string;
  frameFitSuffix: string;
  frameSavingSuffix: string;
  announcedPosition: (xPercent: number, yPercent: number) => string;
  announcedCentered: string;
  coverFrameLabel: string;
  avatarFrameLabel: string;
  previewAriaPrefix: (label: string) => string;
  imageAlt: string;
}

export interface ImagePreviewLabels {
  storefront: string;
  detail: string;
  myExams: string;
  profileCard: string;
  header: string;
  storefrontRatio: string;
  detailRatio: string;
  myExamsRatio: string;
  profileCardSize: string;
  headerSize: string;
}

export interface ImageUploadFieldMessages {
  coverHint: string;
  coverHintReadOnly: string;
  avatarHint: string;
  dropzoneTitle: string;
  chooseImage: string;
  changeImage: string;
  adjust: string;
  removeImage: string;
  currentImage: string;
  uploading: string;
  emptyImage: string;
  keepCurrent: string;
  errors: ImageUploadErrorMessages;
}

export interface ImagePositionMessages extends ImageUploadFieldMessages {
  editor: ImagePositionEditorMessages;
  previews: ImagePreviewLabels;
}

export const IMAGE_POSITION_MESSAGES_VI: ImagePositionMessages = UI_STRINGS_VI.imagePosition;
export const IMAGE_POSITION_MESSAGES_EN: ImagePositionMessages = UI_STRINGS_EN.imagePosition;

export function getImagePositionMessages(locale: UiLocale): ImagePositionMessages {
  return UI_STRINGS_BY_LOCALE[locale]?.imagePosition ?? UI_STRINGS_VI.imagePosition;
}

export function useImagePositionMessages(): ImagePositionMessages {
  return useUiStrings().imagePosition;
}

export function getCoverFrameSpec(messages: ImagePositionMessages): FrameSpec {
  return {
    id: "cover-main",
    aspect: COVER_ASPECT,
    shape: "rect",
    label: messages.editor.coverFrameLabel,
    ratioLabel: messages.previews.myExamsRatio,
    interactive: true,
  };
}

export function getCoverPreviewSpecs(messages: ImagePositionMessages): FrameSpec[] {
  return [
    {
      id: "storefront",
      aspect: COVER_PREVIEW_ASPECTS.storefront,
      shape: "rect",
      label: messages.previews.storefront,
      ratioLabel: messages.previews.storefrontRatio,
      interactive: true,
    },
    {
      id: "detail",
      aspect: COVER_PREVIEW_ASPECTS.detail,
      shape: "rect",
      label: messages.previews.detail,
      ratioLabel: messages.previews.detailRatio,
      interactive: true,
    },
    {
      id: "myExams",
      aspect: COVER_PREVIEW_ASPECTS.myExams,
      shape: "rect",
      label: messages.previews.myExams,
      ratioLabel: messages.previews.myExamsRatio,
      interactive: true,
    },
  ];
}

export function getAvatarFrameSpec(messages: ImagePositionMessages): FrameSpec {
  return {
    id: "avatar-main",
    aspect: AVATAR_ASPECT,
    shape: "circle",
    label: messages.editor.avatarFrameLabel,
    interactive: true,
  };
}

export function getAvatarPreviewSpecs(messages: ImagePositionMessages): FrameSpec[] {
  return [
    {
      id: "profileCard",
      aspect: AVATAR_ASPECT,
      shape: "circle",
      label: messages.previews.profileCard,
      ratioLabel: messages.previews.profileCardSize,
      sizePx: AVATAR_PREVIEW_SIZES_PX.profileCard,
      interactive: false,
    },
    {
      id: "header",
      aspect: AVATAR_ASPECT,
      shape: "circle",
      label: messages.previews.header,
      ratioLabel: messages.previews.headerSize,
      sizePx: AVATAR_PREVIEW_SIZES_PX.header,
      interactive: false,
    },
  ];
}
