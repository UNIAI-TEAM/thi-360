import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import {
  PROFILE_AVATAR_MAX_BYTES,
  ProfileAvatarCard,
  type ProfileAvatarCardLabels,
} from "./profile-avatar-card";

const labels: ProfileAvatarCardLabels = {
  title: "Ảnh đại diện",
  current: "Ảnh đại diện hiện tại",
  currentEmpty: "Chưa có ảnh đại diện",
  upload: "Tải ảnh lên",
  remove: "Xóa ảnh",
  hint: "JPG, PNG hoặc WEBP; tối đa 5 MB.",
  confirmRemoveTitle: "Xóa ảnh đại diện?",
  confirmRemoveDescription: "Ảnh hiện tại sẽ bị xóa và hiển thị lại chữ cái đầu.",
  confirmRemoveAction: "Xóa ảnh",
  cancel: "Hủy",
  errors: {
    TOO_LARGE: "Ảnh lớn hơn 5 MB.",
    tooLargeFile: (name, size) => `Ảnh ${name} nặng ${size} MB, lớn hơn 5 MB.`,
    INVALID_IMAGE: "Không đọc được ảnh.",
    DIMENSIONS_EXCEEDED: "Ảnh quá kích thước.",
    generic: "Không cập nhật được ảnh.",
  },
};

describe("ProfileAvatarCard", () => {
  it("shows initials fallback and hides Remove when avatarUrl is null", () => {
    render(
      <ProfileAvatarCard
        fullName="Nguyễn Văn An"
        username="ops.admin"
        avatarUrl={null}
        initials="NA"
        onUpload={vi.fn()}
        onRemove={vi.fn()}
        labels={labels}
      />,
    );

    expect(screen.getByRole("img", { name: "Chưa có ảnh đại diện" })).toHaveTextContent("NA");
    expect(screen.queryByRole("button", { name: "Xóa ảnh" })).toBeNull();
  });

  it("blocks files over 5 MB client-side without calling onUpload", async () => {
    const onUpload = vi.fn();
    const user = userEvent.setup();
    render(
      <ProfileAvatarCard
        fullName="Nguyễn Văn An"
        username="ops.admin"
        avatarUrl="/api/v1/avatars/1"
        initials="NA"
        onUpload={onUpload}
        onRemove={vi.fn()}
        labels={labels}
      />,
    );

    const big = new File([new ArrayBuffer(PROFILE_AVATAR_MAX_BYTES + 1)], "huge.png", { type: "image/png" });
    await user.upload(screen.getByLabelText("Tải ảnh lên"), big);

    expect(await screen.findByRole("alert")).toHaveTextContent("Ảnh huge.png nặng 5 MB, lớn hơn 5 MB.");
    expect(onUpload).not.toHaveBeenCalled();
  });

  it("uses ConfirmDialog before calling onRemove and shows dialog error on failure", async () => {
    const onRemove = vi.fn().mockRejectedValueOnce(new Error("fail")).mockResolvedValueOnce(undefined);
    const user = userEvent.setup();
    render(
      <ProfileAvatarCard
        fullName="Nguyễn Văn An"
        username="ops.admin"
        avatarUrl="/api/v1/avatars/1"
        initials="NA"
        onUpload={vi.fn()}
        onRemove={onRemove}
        labels={labels}
      />,
    );

    await user.click(screen.getByRole("button", { name: "Xóa ảnh" }));
    expect(onRemove).not.toHaveBeenCalled();

    const dialog = await screen.findByRole("dialog", { name: "Xóa ảnh đại diện?" });
    await user.click(within(dialog).getByRole("button", { name: "Xóa ảnh" }));

    expect(onRemove).toHaveBeenCalledTimes(1);
    expect(await within(dialog).findByRole("alert")).toHaveTextContent("Không cập nhật được ảnh.");

    await user.click(within(dialog).getByRole("button", { name: "Xóa ảnh" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(onRemove).toHaveBeenCalledTimes(2);
  });

  it("renders on-primary ink for fullName, username, and hint when tone is primary", () => {
    render(
      <ProfileAvatarCard
        fullName="Nguyễn Văn An"
        username="hocvien01"
        avatarUrl={null}
        initials="NA"
        tone="primary"
        onUpload={vi.fn()}
        onRemove={vi.fn()}
        labels={labels}
      />,
    );

    const name = screen.getByText("Nguyễn Văn An");
    const username = screen.getByText("hocvien01");
    const hint = screen.getByText(labels.hint);
    expect(name).toHaveClass("text-on-primary");
    expect(username).toHaveClass("text-on-primary");
    expect(hint).toHaveClass("text-on-primary");
    expect(name).not.toHaveClass("text-text");
    expect(username).not.toHaveClass("text-text-secondary");
    expect(hint).not.toHaveClass("text-text-muted");
  });
});
