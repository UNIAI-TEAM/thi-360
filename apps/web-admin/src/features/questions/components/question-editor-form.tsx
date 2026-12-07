"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { isEmptyContent, planWordFill, type FillWrite } from "@/components/rich-text/insert/word/fill-form";
import { clearWordPending, markWordPending } from "@/components/rich-text/insert/word/pending-marks";
import { isWordHtml } from "@/components/rich-text/insert/word/detect";
import type { WordPasteResult } from "@/components/rich-text/insert/word/word-paste-dialog";
import { Button, ConfirmDialog, DetailHeader, LiveStatus, notify } from "@thi360/ui";
import { ClipboardPaste, Info } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { lazy, Suspense, useEffect, useId, useMemo, useState, type FormEvent } from "react";
import { FormProvider, useForm, useFormContext, useWatch, type Path } from "react-hook-form";
import type { ContentReference, QuestionType } from "@/features/content/types";
import { apiErrorCode, apiFieldErrors, isRevisionConflict } from "@/features/content/api-error";
import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import { getErrorStatus } from "@/lib/api/query-client";
import { applyServerFieldErrors, serverErrorKey } from "../editor-field-errors";
import {
  emptyEditorValues,
  emptyOption,
  parseBlankNumberStart,
  toEditorValues,
  toSaveRequest,
  type QuestionEditorValues,
} from "../editor-form";
import { useCreateQuestion, useUpdateQuestion } from "../editor-queries";
import { resolveOptionWarnings } from "../readiness-mapping";
import { useQuestionReadiness } from "../queries";
import { useUiLocale } from "../use-ui-locale";
import { questionEditorSchema } from "../editor-schema";
import { editCreatesNewVersion } from "../editor-versioning";
import type { QuestionDetail } from "../types";
import { QuestionBodyEditor } from "./question-editor-body";
import { ClassificationSection } from "./question-editor-classification";
import { AttachmentsSection, CommonMistakesSection } from "./question-editor-extras";
import { QuestionSetEditor } from "./question-editor-set";
import { RichTextField } from "./question-editor-rich-field";
import {
  EditorAnnounceProvider,
  EditorSection,
  EditorWarningsProvider,
  FieldErrorText,
  useAnnounce,
  useEditorError,
} from "./question-editor-shared";

/** Hộp Dán từ Word tải khi cần: kéo theo KaTeX và bộ đổi OMML nên không vào gói của trang soạn lúc mở. */
const WordPasteDialog = lazy(() =>
  import("@/components/rich-text/insert/word/word-paste-dialog").then((module) => ({ default: module.WordPasteDialog })),
);

interface EditorFormCommon {
  reference: ContentReference;
  /** Nạp lại câu hỏi mới nhất và dựng lại biểu mẫu (lời mời ở thông báo xung đột 412); chỉ khi sửa. */
  onReload?: () => void | Promise<unknown>;
}

export type QuestionEditorFormProps =
  | (EditorFormCommon & { mode: "create"; type: QuestionType; question?: undefined })
  | (EditorFormCommon & { mode: "edit"; question: QuestionDetail; type?: undefined });

const BODY_TITLE_KEY: Record<QuestionType, string> = {
  SINGLE_CHOICE: "options",
  MULTIPLE_CHOICE: "options",
  TRUE_FALSE: "statements",
  SHORT_ANSWER: "shortAnswer",
  CLOZE: "blanks",
  MATCHING: "matching",
  QUESTION_SET: "children",
  ESSAY: "essay",
};

/** Dòng gợi ý dưới ô Đề bài theo dạng câu (`questions.editor.contentHint.*`). */
const CONTENT_HINT_KEY: Record<QuestionType, string> = {
  SINGLE_CHOICE: "default",
  MULTIPLE_CHOICE: "default",
  TRUE_FALSE: "trueFalse",
  SHORT_ANSWER: "shortAnswer",
  CLOZE: "fillIn",
  MATCHING: "matching",
  QUESTION_SET: "passage",
  ESSAY: "essay",
};

/**
 * Biểu mẫu soạn câu hỏi theo dạng (canvas `CauHoi*Form`): khung chung (Phân loại, Đề bài, Lời giải) và khối đáp án
 * theo dạng. Câu mới lưu ở trạng thái Nháp; sửa câu Sẵn sàng tạo phiên bản mới (thông báo ở đầu biểu mẫu).
 * Đề bài, lời giải, đoạn dẫn và các ô nội dung HTML khác dùng `RichTextEditor` (UNI-2617).
 */
export function QuestionEditorForm(props: QuestionEditorFormProps) {
  const t = useTranslations("questions.editor");
  const tCommon = useTranslations("common");
  const tType = useTranslations("content.questionType");
  const format = useFormatter();
  const tRich = useTranslations("richText");
  const router = useRouter();
  const formId = useId();
  // Một lần mở biểu mẫu tạo là một ý định lưu: các lần bấm Lưu và thử lại của nó dùng chung khóa idempotency.
  const [saveIntentId] = useState(() => crypto.randomUUID());
  const [liveMessage, setLiveMessage] = useState("");
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [conflict, setConflict] = useState(false);
  const [reloading, setReloading] = useState(false);
  const [confirmLeave, setConfirmLeave] = useState(false);
  const [wordPaste, setWordPaste] = useState<{ id: number; html: string | null } | null>(null);
  const openWordPaste = (html: string | null) => setWordPaste((current) => ({ id: (current?.id ?? 0) + 1, html }));
  // Dấu "tự sửa chưa xác nhận" của Dán từ Word chỉ sống cùng biểu mẫu này.
  useEffect(() => () => clearWordPending(), []);
  const question = props.question ?? null;
  const type = question?.type ?? props.type ?? "SINGLE_CHOICE";
  // Trang sửa không nằm trong khung chi tiết câu hỏi: tự đặt mục cuối breadcrumb là mã câu.
  useSetBreadcrumbLeaf(question?.code);

  const locale = useUiLocale();
  const methods = useForm<QuestionEditorValues>({
    resolver: zodResolver(questionEditorSchema),
    defaultValues: question ? toEditorValues(question, locale) : emptyEditorValues(type, locale),
    mode: "onTouched",
    shouldFocusError: false,
  });
  const { handleSubmit, formState } = methods;

  // Cảnh báo Sẵn sàng (ví dụ phương án tự tham chiếu) của câu đang sửa; câu tạo mới chưa có.
  const readiness = useQuestionReadiness(question?.id ?? null);
  // `position` của cảnh báo trỏ sai khi đổi chỗ/xóa phương án trước khi lưu: khớp sang id phương án ngay lúc tải.
  const readinessWarnings = useMemo(
    () => (question ? resolveOptionWarnings(readiness.data?.warnings ?? [], question) : []),
    [readiness.data?.warnings, question],
  );

  const createMutation = useCreateQuestion();
  const updateMutation = useUpdateQuestion(question?.id ?? "");
  const pending = createMutation.isPending || updateMutation.isPending;

  const leaveHref = question ? `/questions/${encodeURIComponent(question.id)}` : "/questions";

  const focusFirstInvalid = () => {
    // Đợi câu con có lỗi mở ra rồi mới tìm ô sai đầu tiên theo thứ tự trên màn hình.
    requestAnimationFrame(() => {
      document
        .getElementById(formId)
        ?.querySelector<HTMLElement>('[aria-invalid="true"], [data-editor-error]')
        ?.focus();
    });
  };

  /** 412: người khác đã sửa câu này; 400/422: lỗi theo trường đặt lên ô tương ứng; còn lại: thông báo chung theo mã. */
  const showError = (error: unknown) => {
    if (isRevisionConflict(error)) {
      setSubmitError(null);
      setConflict(true);
      setLiveMessage(t("conflict.title"));
      return;
    }
    const status = getErrorStatus(error);
    // Máy chủ gửi `fieldErrors` ở cả 400 lẫn 422 `VALIDATION_FAILED`: cứ có lỗi theo trường là đặt lên ô (F-02).
    const fieldErrors = status === 400 || status === 422 ? apiFieldErrors(error) : [];
    const { applied, unmatched } = applyServerFieldErrors(fieldErrors, methods.setError, (path) =>
      methods.getValues(path as never),
    );
    if (applied > 0 || unmatched.length > 0) {
      // Lỗi không có ô trên biểu mẫu (cặp ghép, kiến thức...) vẫn phải đọc được: ghi vào dải thông báo theo mã.
      const unmatchedText = [...new Set(unmatched.map((item) => t(`errors.${serverErrorKey(item.code)}`)))];
      setSubmitError([...(applied > 0 ? [t("saveErrors.fieldErrors")] : []), ...unmatchedText].join(" "));
      setLiveMessage(t("invalidSubmit"));
      if (applied > 0) focusFirstInvalid();
      return;
    }
    const code = apiErrorCode(error);
    setSubmitError(code && t.has(`saveErrors.${code}`) ? t(`saveErrors.${code}`) : t("saveErrors.generic"));
  };

  const onValid = (values: QuestionEditorValues) => {
    setSubmitError(null);
    const request = toSaveRequest(values);
    if (!question) {
      createMutation.mutate({ ...request, saveIntentId }, {
        onSuccess: (created) => {
          notify.success(t("toast.created", { code: created.code }));
          router.push(`/questions/${encodeURIComponent(created.id)}`);
        },
        onError: showError,
      });
      return;
    }
    updateMutation.mutate(
      { ...request, expectedRevision: question.revision },
      {
        onSuccess: ({ question: saved, versionCreated }) => {
          notify.success(
            versionCreated
              ? t("toast.newVersion", { code: saved.code, version: saved.version })
              : t("toast.updated", { code: saved.code }),
          );
          router.push(`/questions/${encodeURIComponent(saved.id)}`);
        },
        onError: showError,
      },
    );
  };

  const submit = (event: FormEvent<HTMLFormElement>) => {
    const form = event.currentTarget;
    const onInvalid = () => {
      setLiveMessage(t("invalidSubmit"));
      // Đợi câu con có lỗi mở ra rồi mới tìm ô sai đầu tiên theo thứ tự trên màn hình.
      requestAnimationFrame(() => {
        form.querySelector<HTMLElement>('[aria-invalid="true"], [data-editor-error]')?.focus();
      });
    };
    void handleSubmit(onValid, onInvalid)(event);
  };

  const reload = () => {
    setReloading(true);
    void Promise.resolve(props.onReload?.()).finally(() => setReloading(false));
  };

  const cancel = () => {
    if (formState.isDirty) setConfirmLeave(true);
    else router.push(leaveHref);
  };

  const description = question
    ? t("editDescription", {
        type: tType(question.type),
        code: question.code,
        version: question.version,
        updatedAt: format.dateTime(new Date(question.updatedAt), "dateTime"),
      })
    : t("createDescription", { type: tType(type) });

  return (
    <FormProvider {...methods}>
      <EditorWarningsProvider warnings={readinessWarnings}>
      <EditorAnnounceProvider announce={setLiveMessage}>
        <div className="flex flex-col gap-5">
          <DetailHeader
            back={
              question
                ? { href: leaveHref, label: tCommon("backTo.questionDetail") }
                : { href: "/questions", label: tCommon("backTo.questions") }
            }
            linkComponent={Link}
            // Đầu trang dính trên cùng khi cuộn biểu mẫu dài để Hủy / Lưu luôn trong tầm tay (UNI-2878). `top` âm bằng
            // phần lối quay lại (pt-3 + 24px, hoặc 44px khi chạm + gap 12px − 12px chừa thoáng): lối quay lại cuộn đi,
            // hàng tiêu đề và nút ở lại. Lề âm trải nền hết bề ngang vùng nội dung để chữ cuộn bên dưới không lộ ra.
            className="sticky -top-9 z-20 -mx-[var(--gutter,1rem)] -mt-3 border-b border-border bg-page/95 px-[var(--gutter,1rem)] pt-3 pb-3 backdrop-blur-xs pointer-coarse:-top-14"
            title={question ? t("editTitle") : t("createTitle")}
            description={description}
            actions={
              <>
                {!question && (
                  <Button asChild variant="link">
                    <Link href="/questions/new">{t("changeType")}</Link>
                  </Button>
                )}
                <Button type="button" variant="secondary" onClick={() => openWordPaste(null)} disabled={pending}>
                  <ClipboardPaste aria-hidden />
                  {tRich("insert.word.label")}
                </Button>
                <Button type="button" variant="secondary" onClick={cancel} disabled={pending}>
                  {t("cancel")}
                </Button>
                <Button type="submit" form={formId} loading={pending}>
                  {question ? t("save") : t("saveDraft")}
                </Button>
              </>
            }
          />
          {question && <VersionNotice question={question} />}
          {conflict && (
            <div
              role="alert"
              className="flex flex-wrap items-start justify-between gap-3 rounded-lg border border-warning/30 bg-warning-bg px-3.5 py-2.5 text-body text-warning"
            >
              <div className="flex flex-col gap-1">
                <strong className="font-semibold">{t("conflict.title")}</strong>
                <span>{t("conflict.description")}</span>
              </div>
              {props.onReload && (
                <Button type="button" variant="secondary" size="sm" loading={reloading} onClick={reload}>
                  {t("conflict.reload")}
                </Button>
              )}
            </div>
          )}
          {submitError && (
            <p role="alert" className="rounded-lg border border-danger bg-danger-bg px-3.5 py-2.5 text-body text-danger">
              {submitError}
            </p>
          )}
          <form
            id={formId}
            noValidate
            aria-label={question ? t("editTitle") : t("createTitle")}
            onSubmit={submit}
            className="flex flex-col gap-4"
          >
            <ClassificationSection reference={props.reference} />
            <ContentSection formId={formId} type={type} onWordPaste={openWordPaste} />
            {type === "QUESTION_SET" ? (
              <ChildrenSection formId={formId} reference={props.reference} />
            ) : (
              <EditorSection title={t(`bodyTitle.${BODY_TITLE_KEY[type]}`)} titleId={`${formId}-body`}>
                <QuestionBodyEditor type={type} prefix="body" contentPath="content" />
              </EditorSection>
            )}
            {type !== "QUESTION_SET" && <SolutionSection formId={formId} />}
            {type !== "QUESTION_SET" && <CommonMistakesSection formId={formId} />}
            <AttachmentsSection formId={formId} />
          </form>
          <LiveStatus message={liveMessage} />
          <ConfirmDialog
            open={confirmLeave}
            onOpenChange={setConfirmLeave}
            title={t("leave.title")}
            description={t("leave.description")}
            confirmLabel={t("leave.confirm")}
            cancelLabel={t("leave.stay")}
            onConfirm={() => {
              setConfirmLeave(false);
              router.push(leaveHref);
            }}
          />
          {wordPaste && (
            <Suspense fallback={null}>
              <WordPasteHost key={wordPaste.id} type={type} html={wordPaste.html} onClose={() => setWordPaste(null)} />
            </Suspense>
          )}
        </div>
      </EditorAnnounceProvider>
      </EditorWarningsProvider>
    </FormProvider>
  );
}

function ContentSection({ formId, type, onWordPaste }: { formId: string; type: QuestionType; onWordPaste: (html: string) => void }) {
  const t = useTranslations("questions.editor");
  const error = useEditorError("content");
  const key = type === "QUESTION_SET" ? "passage" : type === "TRUE_FALSE" ? "sharedContent" : "content";
  const hintKey = CONTENT_HINT_KEY[type];
  const titleId = `${formId}-content-title`;
  const { control } = useFormContext<QuestionEditorValues>();
  const blankStart = useWatch({ control, name: "body.blankNumberStart" });
  return (
    <EditorSection title={t(`contentTitle.${key}`)} titleId={titleId} required>
      <div className="flex flex-col gap-1.5">
        <RichTextField
          id={`${formId}-content`}
          aria-labelledby={titleId}
          aria-required
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? `${formId}-content-error` : `${formId}-content-hint`}
          name="content"
          fieldContext={
            type === "QUESTION_SET" ? "set-passage" : type === "SINGLE_CHOICE" ? "stem-single-choice" : "default"
          }
          blankNumberStart={type === "QUESTION_SET" ? parseBlankNumberStart(blankStart ?? "1") : undefined}
          // Nội dung Word vào ô đề bài: `onRichPaste` chạy trước bộ lọc HTML, nên OMML còn nguyên (spec 4.10).
          onRichPaste={(clipboardData) => {
            const html = clipboardData?.getData("text/html") ?? "";
            if (!isWordHtml(html)) return false;
            onWordPaste(html);
            return true;
          }}
        />
        {!error && (
          <p id={`${formId}-content-hint`} className="text-caption text-text-muted">
            {t(`contentHint.${hintKey}`)}
          </p>
        )}
        <FieldErrorText id={`${formId}-content-error`} message={error} />
      </div>
    </EditorSection>
  );
}

function ChildrenSection({ formId, reference }: { formId: string; reference: ContentReference }) {
  const t = useTranslations("questions.editor");
  const { control } = useFormContext<QuestionEditorValues>();
  const children = useWatch({ control, name: "children" }) ?? [];
  return (
    <EditorSection
      title={t("bodyTitle.children")}
      titleId={`${formId}-children`}
      badge={<span className="text-caption text-text-muted">{t("childCount", { count: children.length })}</span>}
    >
      <QuestionSetEditor reference={reference} />
    </EditorSection>
  );
}

function SolutionSection({ formId }: { formId: string }) {
  const t = useTranslations("questions.editor");
  const error = useEditorError("solution");
  const titleId = `${formId}-solution-title`;
  return (
    <EditorSection title={t("solutionTitle")} titleId={titleId} optionalLabel={t("optional")}>
      <div className="flex flex-col gap-1.5">
        <RichTextField
          aria-labelledby={titleId}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? `${formId}-solution-error` : `${formId}-solution-hint`}
          name="solution"
        />
        {!error && (
          <p id={`${formId}-solution-hint`} className="text-caption text-text-muted">
            {t("solutionHint")}
          </p>
        )}
        <FieldErrorText id={`${formId}-solution-error`} message={error} />
      </div>
    </EditorSection>
  );
}

/**
 * Thông báo phiên bản khi sửa (UniNote PBI-03 mục 7.3, canvas `CauHoiPhienBan`): câu Sẵn sàng hoặc Ngừng sử dụng
 * thì lưu tạo phiên bản mới ở trạng thái Nháp; câu Nháp thì sửa tại chỗ.
 */
function VersionNotice({ question }: { question: QuestionDetail }) {
  const t = useTranslations("questions.editor.versionNotice");
  const next = question.version + 1;
  const createsVersion = editCreatesNewVersion(question);
  // Có bản Nháp riêng của câu đã Sẵn sàng: lưu ghi đè bản đó; câu Nháp: ghi đè khi đã qua bản 1.
  const draftVersion = question.workingVersion ?? question.version;
  const message = !createsVersion
    ? draftVersion > 1
      ? t("draftOverwrite", { version: draftVersion })
      : null
    : question.status === "RETIRED"
      ? t("retired", { version: question.version, next })
      : t("ready", { version: question.version, next });
  if (!message) return null;
  return (
    <div role="note" className="flex items-start gap-2.5 rounded-lg border border-info/30 bg-info-bg px-3.5 py-2.5 text-body text-info">
      <Info aria-hidden className="mt-0.5 size-4 shrink-0" />
      <div className="flex flex-col gap-1">
        {createsVersion && <strong className="font-semibold">{t("title", { next })}</strong>}
        <span>{message}</span>
        {createsVersion && question.usedInExamCount > 0 && (
          <span>{t("usage", { count: question.usedInExamCount })}</span>
        )}
      </div>
    </div>
  );
}

/**
 * Hộp Dán từ Word của biểu mẫu (spec 4.10): "Đưa vào biểu mẫu" điền đề bài, phương án (dạng có phương án) và lời giải;
 * ô trống thì điền, ô đã có nội dung thì hỏi ghi đè. Chỗ tự sửa chưa xác nhận được đánh dấu trong ô sau khi điền.
 */
function WordPasteHost({ type, html, onClose }: { type: QuestionType; html: string | null; onClose: () => void }) {
  const t = useTranslations("richText.insertDialog.word");
  const { getValues, setValue, formState } = useFormContext<QuestionEditorValues>();
  const announce = useAnnounce();
  const [confirming, setConfirming] = useState<{ result: WordPasteResult; writes: FillWrite[]; clashes: FillWrite[] } | null>(null);
  const choice = type === "SINGLE_CHOICE" || type === "MULTIPLE_CHOICE";

  const apply = (result: WordPasteResult, writes: FillWrite[]) => {
    // Nhiều phương án hơn số ô đang có (dán A–D vào form còn ít ô): thêm ô phương án trống cho đủ.
    const optionCount = Math.max(0, ...writes.map((write) => (write.target.field === "option" ? write.target.index + 1 : 0)));
    const options = getValues("body.options");
    if (optionCount > options.length) {
      setValue("body.options", [...options, ...Array.from({ length: optionCount - options.length }, () => emptyOption())], { shouldDirty: true });
    }
    for (const write of writes) {
      setValue(write.path as Path<QuestionEditorValues>, write.html as never, { shouldDirty: true, shouldValidate: formState.isSubmitted });
    }
    markWordPending(result.pending, t("mark"));
    announce(t("live.applied"));
    onClose();
  };

  const onApply = (result: WordPasteResult) => {
    const writes = planWordFill(result, { choice, hasSolution: type !== "QUESTION_SET" });
    const clashes = writes.filter((write) => !isEmptyContent(getValues(write.path as Path<QuestionEditorValues>) as string | undefined));
    if (clashes.length > 0) setConfirming({ result, writes, clashes });
    else apply(result, writes);
  };

  const fieldName = (write: FillWrite) =>
    write.target.field === "option" ? t("fields.option", { label: write.target.label }) : write.target.field === "solution" ? t("fields.solution") : t("fields.stem");

  return (
    <>
      <WordPasteDialog open onOpenChange={(open) => !open && onClose()} initialHtml={html} splitAvailable={choice} onApply={onApply} />
      <ConfirmDialog
        open={confirming !== null}
        onOpenChange={(open) => !open && setConfirming(null)}
        title={t("overwrite.title")}
        description={t("overwrite.description", { fields: (confirming?.clashes ?? []).map(fieldName).join(", ") })}
        confirmLabel={t("overwrite.confirm")}
        cancelLabel={t("overwrite.cancel")}
        onConfirm={() => {
          const pendingApply = confirming;
          setConfirming(null);
          if (pendingApply) apply(pendingApply.result, pendingApply.writes);
        }}
      />
    </>
  );
}
