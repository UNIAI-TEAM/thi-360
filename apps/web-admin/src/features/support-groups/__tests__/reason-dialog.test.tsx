import { fireEvent, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { REASON_MAX_LENGTH, ReasonDialog, type ReasonDialogProps } from "../reason-dialog";

function setup(
  overrides: Partial<ReasonDialogProps> = {},
  options?: { locale?: "vi" | "en" },
) {
  const onConfirm = vi.fn();
  const onOpenChange = vi.fn();
  const locale = options?.locale ?? "vi";
  const result = renderWithProviders(
    <ReasonDialog
      open
      onOpenChange={onOpenChange}
      title={locale === "en" ? "Remove from team?" : "Gỡ khỏi nhóm?"}
      description={
        locale === "en"
          ? "This person will lose access to tickets in this team."
          : "Người này sẽ không còn xem được phiếu của nhóm."
      }
      confirmLabel={locale === "en" ? "Remove from team" : "Gỡ khỏi nhóm"}
      onConfirm={onConfirm}
      {...overrides}
    />,
    locale === "en" ? { locale: "en", messages: enMessages } : undefined,
  );
  return { ...result, onConfirm, onOpenChange };
}

describe("ReasonDialog", () => {
  it("nút xác nhận luôn bấm được; lý do trống báo lỗi tại ô, focus về ô, hộp vẫn mở và không gọi onConfirm", async () => {
    const user = userEvent.setup();
    const { onConfirm } = setup();
    const confirm = screen.getByRole("button", { name: "Gỡ khỏi nhóm" });
    const textarea = screen.getByRole("textbox", { name: /Lý do/ });

    expect(confirm).toBeEnabled();
    expect(textarea).toHaveAttribute("aria-required", "true");
    expect(textarea).not.toHaveAttribute("aria-invalid");

    await user.click(confirm);

    expect(onConfirm).not.toHaveBeenCalled();
    expect(textarea).toHaveAttribute("aria-invalid", "true");
    expect(textarea).toHaveFocus();
    expect(screen.getByRole("alert")).toHaveTextContent("Vui lòng nhập lý do.");
    expect(screen.getByRole("dialog")).toBeInTheDocument();
  });

  it("chỉ khoảng trắng vẫn báo lỗi trống; gõ chữ hợp lệ thì xóa lỗi và gửi giá trị đã cắt khoảng trắng", async () => {
    const user = userEvent.setup();
    const { onConfirm } = setup();
    const confirm = screen.getByRole("button", { name: "Gỡ khỏi nhóm" });
    const textarea = screen.getByRole("textbox", { name: /Lý do/ });

    await user.type(textarea, "    ");
    await user.click(confirm);
    expect(onConfirm).not.toHaveBeenCalled();
    expect(textarea).toHaveAttribute("aria-invalid", "true");

    await user.type(textarea, "  Chuyển ca hỗ trợ  ");
    expect(textarea).not.toHaveAttribute("aria-invalid");
    expect(screen.queryByText("Vui lòng nhập lý do.")).toBeNull();

    await user.click(confirm);
    expect(onConfirm).toHaveBeenCalledTimes(1);
    expect(onConfirm).toHaveBeenCalledWith("Chuyển ca hỗ trợ");
  });

  it("lý do 501 ký tự báo lỗi ngay tại ô, focus về ô, không gọi onConfirm; rút về 500 ký tự thì gửi được", async () => {
    const user = userEvent.setup();
    const { onConfirm } = setup();
    const confirm = screen.getByRole("button", { name: "Gỡ khỏi nhóm" });
    const textarea = screen.getByRole("textbox", { name: /Lý do/ });

    fireEvent.change(textarea, { target: { value: "a".repeat(REASON_MAX_LENGTH + 1) } });
    await user.click(confirm);

    expect(onConfirm).not.toHaveBeenCalled();
    expect(textarea).toHaveAttribute("aria-invalid", "true");
    expect(textarea).toHaveFocus();
    expect(screen.getByRole("alert")).toHaveTextContent("Lý do tối đa 500 ký tự.");
    expect(screen.getByRole("dialog")).toBeInTheDocument();

    const exact500 = `  ${"a".repeat(REASON_MAX_LENGTH)}  `;
    fireEvent.change(textarea, { target: { value: exact500 } });
    expect(textarea).not.toHaveAttribute("aria-invalid");

    await user.click(confirm);
    expect(onConfirm).toHaveBeenCalledWith("a".repeat(REASON_MAX_LENGTH));
  });

  it("hiện lỗi từ máy chủ trong hộp thoại dưới dạng alert cùng với gợi ý ô lý do", () => {
    setup({ error: "Nhóm này vừa bị tạm ngưng nên không thêm được." });
    const dialog = screen.getByRole("dialog");
    const alert = screen.getByRole("alert");

    expect(dialog).toContainElement(alert);
    expect(alert).toHaveTextContent("Nhóm này vừa bị tạm ngưng nên không thêm được.");
    expect(
      screen.getByText("Tối đa 500 ký tự. Lý do sẽ được lưu vào nhật ký."),
    ).toBeInTheDocument();
  });

  it("đang xử lý: khóa nút hủy và ô lý do, không đóng bằng Escape hoặc nút đóng", async () => {
    const user = userEvent.setup();
    const { onOpenChange } = setup({ loading: true });

    expect(screen.getByRole("button", { name: "Hủy" })).toBeDisabled();
    expect(screen.getByRole("textbox", { name: /Lý do/ })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Gỡ khỏi nhóm" })).toHaveAttribute("aria-busy", "true");

    await user.keyboard("{Escape}");
    await user.click(screen.getByRole("button", { name: "Đóng" }));
    expect(onOpenChange).not.toHaveBeenCalled();
  });

  it("đóng rồi mở lại sẽ xóa sạch lý do và lỗi trước đó", async () => {
    const user = userEvent.setup();
    const onConfirm = vi.fn();
    const { rerender } = renderWithProviders(
      <ReasonDialog
        open
        onOpenChange={() => {}}
        title="Gỡ khỏi nhóm?"
        description="Mô tả"
        confirmLabel="Gỡ khỏi nhóm"
        onConfirm={onConfirm}
      />,
    );

    await user.click(screen.getByRole("button", { name: "Gỡ khỏi nhóm" }));
    expect(screen.getByRole("alert")).toHaveTextContent("Vui lòng nhập lý do.");

    const renderState = (open: boolean) => (
      <ReasonDialog
        open={open}
        onOpenChange={() => {}}
        title="Gỡ khỏi nhóm?"
        description="Mô tả"
        confirmLabel="Gỡ khỏi nhóm"
        onConfirm={onConfirm}
      />
    );
    rerender(renderState(false));
    rerender(renderState(true));

    const textarea = screen.getByRole("textbox", { name: /Lý do/ });
    expect(textarea).toHaveValue("");
    expect(textarea).not.toHaveAttribute("aria-invalid");
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("hiện đúng nhãn và thông báo lỗi ở ngôn ngữ tiếng Anh", async () => {
    const user = userEvent.setup();
    const { onConfirm } = setup({}, { locale: "en" });

    await user.click(screen.getByRole("button", { name: "Remove from team" }));
    expect(onConfirm).not.toHaveBeenCalled();
    expect(screen.getByRole("alert")).toHaveTextContent("Please enter a reason.");

    const textarea = screen.getByRole("textbox", { name: /Reason/ });
    fireEvent.change(textarea, { target: { value: "x".repeat(501) } });
    await user.click(screen.getByRole("button", { name: "Remove from team" }));
    expect(screen.getByRole("alert")).toHaveTextContent("Reason must be at most 500 characters.");
  });

  it("chế độ không bắt buộc (D-41): nhãn ghi không bắt buộc, bỏ trống hoặc toàn khoảng trắng vẫn xác nhận được với chuỗi rỗng", async () => {
    const user = userEvent.setup();
    const { onConfirm } = setup({ requireReason: false });
    const textarea = screen.getByRole("textbox", { name: "Lý do (không bắt buộc)" });

    expect(textarea).not.toHaveAttribute("aria-required");

    await user.click(screen.getByRole("button", { name: "Gỡ khỏi nhóm" }));
    expect(onConfirm).toHaveBeenCalledWith("");

    await user.type(textarea, "   ");
    await user.click(screen.getByRole("button", { name: "Gỡ khỏi nhóm" }));
    expect(onConfirm).toHaveBeenLastCalledWith("");
    expect(textarea).not.toHaveAttribute("aria-invalid");
  });

  it("chế độ không bắt buộc (D-41): nhập lý do hợp lệ gửi lý do đã cắt khoảng trắng; 501 ký tự báo lỗi tại ô và không gửi", async () => {
    const user = userEvent.setup();
    const { onConfirm } = setup({ requireReason: false });
    const textarea = screen.getByRole("textbox", { name: "Lý do (không bắt buộc)" });
    const confirm = screen.getByRole("button", { name: "Gỡ khỏi nhóm" });

    fireEvent.change(textarea, { target: { value: "b".repeat(REASON_MAX_LENGTH + 1) } });
    await user.click(confirm);

    expect(onConfirm).not.toHaveBeenCalled();
    expect(textarea).toHaveAttribute("aria-invalid", "true");
    expect(textarea).toHaveFocus();
    expect(screen.getByRole("alert")).toHaveTextContent("Lý do tối đa 500 ký tự.");

    fireEvent.change(textarea, { target: { value: "  Gộp nhóm từ 16/12  " } });
    expect(textarea).not.toHaveAttribute("aria-invalid");

    await user.click(confirm);
    expect(onConfirm).toHaveBeenCalledWith("Gộp nhóm từ 16/12");
  });

  it("chế độ không bắt buộc ở tiếng Anh hiện nhãn Reason (optional)", () => {
    setup({ requireReason: false }, { locale: "en" });
    expect(screen.getByRole("textbox", { name: "Reason (optional)" })).toBeInTheDocument();
  });

  it("R3-1: khi đang nạp lại (refreshing) chỉ nút xác nhận bận; ô lý do, Hủy, nút đóng và Escape vẫn dùng được", async () => {
    const user = userEvent.setup();
    const { onConfirm, onOpenChange } = setup({ refreshing: true, requireReason: false });

    const textarea = screen.getByRole("textbox", { name: "Lý do (không bắt buộc)" });
    const cancelBtn = screen.getByRole("button", { name: "Hủy" });
    const confirmBtn = screen.getByRole("button", { name: "Gỡ khỏi nhóm" });

    expect(textarea).toBeEnabled();
    expect(cancelBtn).toBeEnabled();
    expect(confirmBtn).toHaveAttribute("aria-busy", "true");
    expect(confirmBtn).toHaveAttribute("aria-disabled", "true");

    await user.type(textarea, "Ghi chú thêm");
    expect(textarea).toHaveValue("Ghi chú thêm");

    await user.click(confirmBtn);
    expect(onConfirm).not.toHaveBeenCalled();

    await user.click(cancelBtn);
    await user.click(screen.getByRole("button", { name: "Đóng" }));
    await user.keyboard("{Escape}");
    expect(onOpenChange).toHaveBeenCalledWith(false);
    expect(onOpenChange).toHaveBeenCalledTimes(3);
  });
});
