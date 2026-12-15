import { notify } from "@thi360/ui";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  primaryGroupName,
  SupportGroupsApiError,
  type SupportGroup,
  type SupportGroupsApiDeps,
} from "./api";

export type SupportGroupStateActionKind = "suspend" | "reopen" | "makeIntake";
export type ActionPhase = "idle" | "submitting" | "refreshing";

export interface StateDialogConfig {
  title: string;
  description: string;
  confirmLabel: string;
  tone: "danger" | "primary";
}

type SupportGroupsTranslator = (key: string, values?: Record<string, string | number>) => string;

export function buildStateDialogConfig(
  kind: SupportGroupStateActionKind,
  group: SupportGroup,
  currentIntakeGroup: SupportGroup | null,
  locale: string,
  t: SupportGroupsTranslator,
): StateDialogConfig {
  const targetName = primaryGroupName(group, locale);
  if (kind === "suspend") {
    return {
      title: t("confirm.suspendTitle"),
      description: t("confirm.suspendDescription", { name: targetName }),
      confirmLabel: t("confirm.suspendConfirm"),
      tone: "danger",
    };
  }
  if (kind === "reopen") {
    return {
      title: t("confirm.reopenTitle"),
      description: t("confirm.reopenDescription", { name: targetName }),
      confirmLabel: t("confirm.reopenConfirm"),
      tone: "primary",
    };
  }
  const currentName =
    currentIntakeGroup && currentIntakeGroup.id !== group.id
      ? primaryGroupName(currentIntakeGroup, locale)
      : null;
  return {
    title: t("confirm.makeIntakeTitle"),
    description: currentName
      ? t("confirm.makeIntakeDescription", { name: targetName, current: currentName })
      : t("confirm.makeIntakeDescriptionFallback", { name: targetName }),
    confirmLabel: t("confirm.makeIntakeConfirm"),
    tone: "primary",
  };
}

export function useSupportGroupStateAction({
  deps,
  locale,
  t,
  onInvalidate,
}: {
  deps: Pick<
    SupportGroupsApiDeps,
    "suspendSupportGroup" | "reopenSupportGroup" | "makeIntakeSupportGroup"
  >;
  locale: string;
  t: SupportGroupsTranslator;
  onInvalidate: () => void | Promise<void>;
}) {
  const [phase, setPhase] = useState<ActionPhase>("idle");
  const [error, setError] = useState<string | null>(null);
  const runIdRef = useRef(0);
  const phaseRef = useRef<ActionPhase>("idle");

  useEffect(
    () => () => {
      runIdRef.current += 1;
    },
    [],
  );

  const reset = useCallback(() => {
    runIdRef.current += 1;
    phaseRef.current = "idle";
    setPhase("idle");
    setError(null);
  }, []);

  const execute = useCallback(
    async (
      kind: SupportGroupStateActionKind,
      group: SupportGroup,
      reason: string,
    ): Promise<boolean> => {
      if (phaseRef.current !== "idle") return false;
      const runId = ++runIdRef.current;
      const payload = reason ? { version: group.version, reason } : { version: group.version };

      setError(null);
      phaseRef.current = "submitting";
      setPhase("submitting");
      let needsRefresh = false;
      try {
        let updated: SupportGroup;
        if (kind === "suspend") {
          updated = await deps.suspendSupportGroup(group.id, payload);
          if (runIdRef.current !== runId) return false;
          notify.success(t("confirm.suspendSuccess", { name: primaryGroupName(updated, locale) }));
        } else if (kind === "reopen") {
          updated = await deps.reopenSupportGroup(group.id, payload);
          if (runIdRef.current !== runId) return false;
          notify.success(t("confirm.reopenSuccess", { name: primaryGroupName(updated, locale) }));
        } else {
          updated = await deps.makeIntakeSupportGroup(group.id, payload);
          if (runIdRef.current !== runId) return false;
          notify.success(
            t("confirm.makeIntakeSuccess", { name: primaryGroupName(updated, locale) }),
          );
        }
        void onInvalidate();
        return true;
      } catch (err) {
        if (runIdRef.current !== runId) return false;
        if (err instanceof SupportGroupsApiError) {
          if (err.code === "VERSION_CONFLICT") {
            setError(t("errors.versionConflict"));
            needsRefresh = true;
          } else if (err.code === "SUPPORT_GROUP_INTAKE_CONFLICT") {
            setError(t("errors.intakeConflict"));
            needsRefresh = true;
          } else if (err.httpStatus === 404) {
            setError(t("errors.groupNotFound"));
            needsRefresh = true;
          } else if (err.httpStatus === 403) {
            setError(t("errors.forbidden"));
          } else {
            setError(t("errors.generic"));
          }
        } else {
          setError(t("errors.generic"));
        }
      } finally {
        if (runIdRef.current === runId && !needsRefresh) {
          phaseRef.current = "idle";
          setPhase("idle");
        }
      }

      if (needsRefresh && runIdRef.current === runId) {
        phaseRef.current = "refreshing";
        setPhase("refreshing");
        try {
          await onInvalidate();
        } catch {
          // Keep the conflict alert visible when background refetch fails.
        } finally {
          if (runIdRef.current === runId) {
            phaseRef.current = "idle";
            setPhase("idle");
          }
        }
      }
      return false;
    },
    [deps, locale, onInvalidate, t],
  );

  return useMemo(
    () => ({ phase, error, reset, execute }),
    [error, execute, phase, reset],
  );
}
