import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { ProfileInfoCard, type ProfileInfoCardLabels } from "./profile-info-card";

const labels: ProfileInfoCardLabels = {
  title: "Thông tin cá nhân",
  usernameLabel: "Tên đăng nhập",
  usernameHint: "Tên đăng nhập không đổi được.",
  fullNameLabel: "Họ và tên",
  phoneLabel: "Số điện thoại",
  phonePlaceholder: "0912345678",
  phoneEmpty: "Chưa nhập số điện thoại.",
  cancel: "Hủy thay đổi",
  save: "Lưu thay đổi",
};

describe("ProfileInfoCard", () => {
  it("renders read-only username, editable fields, empty phone hint, and disabled buttons when clean", () => {
    render(
      <ProfileInfoCard
        username="ops.admin"
        fullNameInputProps={{ defaultValue: "Vận hành" }}
        phoneInputProps={{ defaultValue: "" }}
        hasPhone={false}
        isDirty={false}
        isSubmitting={false}
        onSubmit={vi.fn()}
        onReset={vi.fn()}
        labels={labels}
      />,
    );

    const username = screen.getByLabelText("Tên đăng nhập");
    expect(username).toHaveAttribute("readonly");
    expect(username).toHaveValue("ops.admin");
    expect(screen.getByText("Chưa nhập số điện thoại.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Hủy thay đổi" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Lưu thay đổi" })).toBeDisabled();
  });

  it("enables actions when dirty and renders server error alert", async () => {
    const onReset = vi.fn();
    const user = userEvent.setup();
    render(
      <ProfileInfoCard
        username="ops.admin"
        fullNameInputProps={{ defaultValue: "Vận hành" }}
        phoneInputProps={{ defaultValue: "0912345678" }}
        hasPhone
        serverError="Không lưu được thay đổi."
        isDirty
        isSubmitting={false}
        onSubmit={(event) => event.preventDefault()}
        onReset={onReset}
        labels={labels}
      />,
    );

    expect(screen.getByRole("alert")).toHaveTextContent("Không lưu được thay đổi.");
    await user.click(screen.getByRole("button", { name: "Hủy thay đổi" }));
    expect(onReset).toHaveBeenCalledTimes(1);
  });
});
