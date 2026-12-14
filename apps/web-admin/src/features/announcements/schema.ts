import type {
  AnnouncementDetail,
  AnnouncementProductView,
  AudienceType,
  StudentOptionView,
  TimingMode,
} from "./types";

export interface AnnouncementFormValues {
  title: string;
  body: string;
  link: AnnouncementProductView | null;
  audienceType: AudienceType;
  audienceProduct: AnnouncementProductView | null;
  selectedUsers: StudentOptionView[];
  timingMode: TimingMode;
  scheduledAtLocal: string;
}

export function defaultCreateFormValues(): AnnouncementFormValues {
  return {
    title: "",
    body: "",
    link: null,
    audienceType: "ALL_STUDENTS",
    audienceProduct: null,
    selectedUsers: [],
    timingMode: "NOW",
    scheduledAtLocal: "",
  };
}

export function toFormValues(_detail: AnnouncementDetail): AnnouncementFormValues {
  return defaultCreateFormValues();
}
