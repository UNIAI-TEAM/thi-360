import { isoToVietnamDateTimeLocal, vietnamDateTimeLocalToIso } from "@thi360/ui";
import { z } from "zod";

import type {
  AnnouncementAudienceRequest,
  AnnouncementDetail,
  AnnouncementProductView,
  AnnouncementRequest,
  AudienceType,
  StudentOptionView,
  TimingMode,
  UpdateAnnouncementRequest,
} from "./types";

export const MAX_TITLE_CODE_POINTS = 80;
export const MAX_BODY_CODE_POINTS = 500;
export const MAX_SELECTED_USERS = 200;

const EDGE_UNICODE_WHITESPACE_RE = /^[\p{White_Space}]+|[\p{White_Space}]+$/gu;

export function trimUnicodeWhitespace(value: string): string {
  return value.replace(EDGE_UNICODE_WHITESPACE_RE, "");
}

export function countCodePoints(value: string): number {
  return Array.from(value).length;
}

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

const productViewSchema = z.object({
  type: z.enum(["EXAM", "BUNDLE"]),
  productId: z.string().min(1),
  code: z.string(),
  name: z.string(),
});

const studentOptionSchema = z.object({
  userId: z.string().min(1),
  fullName: z.string(),
  email: z.string().optional(),
});

export type AnnouncementValidationTranslator = (key: string) => string;

export function createAnnouncementFormSchema(tValidation: AnnouncementValidationTranslator) {
  return z
    .object({
      title: z.string(),
      body: z.string(),
      link: productViewSchema.nullable(),
      audienceType: z.enum(["ALL_STUDENTS", "BUYERS", "SELECTED"]),
      audienceProduct: productViewSchema.nullable(),
      selectedUsers: z.array(studentOptionSchema),
      timingMode: z.enum(["NOW", "SCHEDULED"]),
      scheduledAtLocal: z.string(),
    })
    .superRefine((values, ctx) => {
      const trimmedTitle = trimUnicodeWhitespace(values.title);
      if (trimmedTitle.length === 0) {
        ctx.addIssue({
          code: "custom",
          path: ["title"],
          message: tValidation("titleRequired"),
        });
      } else if (countCodePoints(trimmedTitle) > MAX_TITLE_CODE_POINTS) {
        ctx.addIssue({
          code: "custom",
          path: ["title"],
          message: tValidation("titleTooLong"),
        });
      }

      const trimmedBody = trimUnicodeWhitespace(values.body);
      if (trimmedBody.length === 0) {
        ctx.addIssue({
          code: "custom",
          path: ["body"],
          message: tValidation("bodyRequired"),
        });
      } else if (countCodePoints(trimmedBody) > MAX_BODY_CODE_POINTS) {
        ctx.addIssue({
          code: "custom",
          path: ["body"],
          message: tValidation("bodyTooLong"),
        });
      }

      if (values.audienceType === "BUYERS" && !values.audienceProduct) {
        ctx.addIssue({
          code: "custom",
          path: ["audienceProduct"],
          message: tValidation("buyerProductRequired"),
        });
      }

      if (values.audienceType === "SELECTED") {
        if (values.selectedUsers.length === 0) {
          ctx.addIssue({
            code: "custom",
            path: ["selectedUsers"],
            message: tValidation("selectedUsersRequired"),
          });
        } else if (values.selectedUsers.length > MAX_SELECTED_USERS) {
          ctx.addIssue({
            code: "custom",
            path: ["selectedUsers"],
            message: tValidation("selectedUsersTooMany"),
          });
        }
      }

      if (values.timingMode === "SCHEDULED") {
        const trimmedSchedule = values.scheduledAtLocal.trim();
        if (!trimmedSchedule) {
          ctx.addIssue({
            code: "custom",
            path: ["scheduledAtLocal"],
            message: tValidation("scheduledAtRequired"),
          });
        } else if (!vietnamDateTimeLocalToIso(trimmedSchedule)) {
          ctx.addIssue({
            code: "custom",
            path: ["scheduledAtLocal"],
            message: tValidation("scheduledAtInvalid"),
          });
        }
      }
    });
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

export function toFormValues(detail: AnnouncementDetail): AnnouncementFormValues {
  const timingMode: TimingMode = detail.timing.mode;
  return {
    title: detail.title,
    body: detail.body,
    link: detail.link ? { ...detail.link } : null,
    audienceType: detail.audienceType,
    audienceProduct: detail.audienceProduct ? { ...detail.audienceProduct } : null,
    selectedUsers: detail.selectedUsers ? detail.selectedUsers.map((user) => ({ ...user })) : [],
    timingMode,
    scheduledAtLocal:
      timingMode === "SCHEDULED" ? isoToVietnamDateTimeLocal(detail.timing.scheduledAt) : "",
  };
}

export function toAudienceRequest(
  values: Pick<AnnouncementFormValues, "audienceType" | "audienceProduct" | "selectedUsers">,
): AnnouncementAudienceRequest {
  switch (values.audienceType) {
    case "ALL_STUDENTS":
      return { type: "ALL_STUDENTS" };
    case "BUYERS":
      return {
        type: "BUYERS",
        ...(values.audienceProduct
          ? {
              product: {
                type: values.audienceProduct.type,
                productId: values.audienceProduct.productId,
              },
            }
          : {}),
      };
    case "SELECTED":
      return {
        type: "SELECTED",
        userIds: Array.from(new Set(values.selectedUsers.map((user) => user.userId))),
      };
  }
}

export function vietnamLocalToUtcIsoSeconds(localDateTime: string): string | null {
  const iso = vietnamDateTimeLocalToIso(localDateTime);
  if (!iso) return null;
  return iso.replace(/\.000Z$/, "Z");
}

export function toAnnouncementRequest(values: AnnouncementFormValues): AnnouncementRequest {
  const scheduledAtIso =
    values.timingMode === "SCHEDULED"
      ? (vietnamLocalToUtcIsoSeconds(values.scheduledAtLocal) ?? undefined)
      : undefined;

  return {
    title: trimUnicodeWhitespace(values.title),
    body: trimUnicodeWhitespace(values.body),
    ...(values.link
      ? {
          link: {
            type: values.link.type,
            productId: values.link.productId,
          },
        }
      : {}),
    audience: toAudienceRequest(values),
    timing:
      values.timingMode === "SCHEDULED"
        ? { mode: "SCHEDULED", scheduledAt: scheduledAtIso }
        : { mode: "NOW" },
  };
}

export function toUpdateAnnouncementRequest(
  values: AnnouncementFormValues,
  version: number,
): UpdateAnnouncementRequest {
  return {
    ...toAnnouncementRequest(values),
    version,
  };
}
