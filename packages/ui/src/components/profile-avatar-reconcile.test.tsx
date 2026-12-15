import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import {
  ProfileAvatarCard,
  type ProfileAvatarCardLabels,
  type ProfileAvatarSnapshot,
  type ProfileAvatarSource,
} from "./profile-avatar-card";
import { UiStringsProvider } from "./ui-strings";

const labels: ProfileAvatarCardLabels = {
  title: "Ảnh đại diện",
  current: "Ảnh đại diện hiện tại",
  currentEmpty: "Chưa có ảnh đại diện",
  upload: "Tải ảnh lên",
  adjust: "Điều chỉnh",
  remove: "Xóa ảnh",
  hint: "Ảnh hiện trong khung tròn. Nhận JPG, PNG hoặc WEBP, tối đa 20 MB. Tải lên xong, bạn bấm Điều chỉnh để chọn phần muốn hiện.",
  oldPhotoNote: "Để chỉnh vị trí, bạn hãy tải ảnh lên lại.",
  saveFocusFailed: "Chưa lưu được vị trí ảnh.",
  changedElsewhere: "Ảnh đại diện vừa được đổi ở nơi khác.",
  changedElsewhereInEditor: "Ảnh đại diện vừa được đổi ở nơi khác. Bạn đóng hộp này để xem ảnh hiện tại.",
  loadSourceFailed: "Chưa tải được ảnh để chỉnh.",
  uploadReconciled: "Không nhận được phản hồi khi tải ảnh. Ảnh đang hiện là ảnh hiện tại trên hồ sơ của bạn.",
  uncertainTitle: "Chưa rõ ảnh đã được lưu chưa.",
  reloadPage: "Tải lại trang",
  unknownCurrent: "Chưa rõ ảnh đại diện hiện tại",
  confirmRemoveTitle: "Xóa ảnh đại diện?",
  confirmRemoveDescription: "Ảnh hiện tại sẽ bị xóa và hiển thị lại chữ cái đầu.",
  confirmRemoveAction: "Xóa ảnh",
  cancel: "Hủy",
  errors: {
    TOO_LARGE: "Ảnh lớn hơn 20 MB. Bạn hãy chọn ảnh nhẹ hơn.",
    tooLargeFile: (name, size) => `Ảnh ${name} nặng ${size} MB, quá mức 20 MB. Bạn hãy chọn ảnh nhẹ hơn.`,
    INVALID_IMAGE: "Không đọc được ảnh. Bạn hãy chọn ảnh tĩnh JPG, PNG hoặc WEBP hợp lệ.",
    DIMENSIONS_EXCEEDED: "Ảnh có hơn 50 triệu điểm ảnh, vượt mức cho phép. Bạn hãy chọn ảnh nhỏ hơn.",
    generic: "Chưa cập nhật được ảnh đại diện. Ảnh hiện tại vẫn được giữ nguyên.",
  },
};

function mockAvatarFrame(dialog: HTMLElement, width = 600, height = 1200) {
  const frame = dialog.querySelector('[data-focus-frame="avatar-main"]') as HTMLElement | null;
  if (!frame) return;
  const rect = {
    x: 0,
    y: 0,
    top: 0,
    left: 0,
    right: 300,
    bottom: 300,
    width: 300,
    height: 300,
    toJSON: () => ({}),
  } as DOMRect;
  frame.getBoundingClientRect = () => rect;
  const img = frame.querySelector("img") as HTMLImageElement | null;
  if (img) {
    Object.defineProperty(img, "naturalWidth", { value: width, configurable: true });
    Object.defineProperty(img, "naturalHeight", { value: height, configurable: true });
    img.getBoundingClientRect = () => rect;
    fireEvent.load(img);
  }
}

interface HarnessProps {
  initialProfile: ProfileAvatarSnapshot;
  onUpload?: (file: File) => Promise<void>;
  onSaveFocus: (point: { x: number; y: number }) => Promise<ProfileAvatarSnapshot>;
  reloadProfile: () => Promise<ProfileAvatarSnapshot>;
  loadSourceImage?: (url: string) => Promise<Response>;
}

function ReconcileHarness({
  initialProfile,
  onUpload = vi.fn().mockResolvedValue(undefined),
  onSaveFocus,
  reloadProfile,
  loadSourceImage = vi.fn().mockResolvedValue(new Response("", { status: 200 })),
}: HarnessProps) {
  const [profile, setProfile] = useState<ProfileAvatarSnapshot>(initialProfile);
  const source: ProfileAvatarSource | null =
    profile.avatarSourceUrl && profile.avatarAssetId
      ? {
          url: profile.avatarSourceUrl,
          focus: profile.avatarFocus ?? null,
          assetId: profile.avatarAssetId,
        }
      : null;

  return (
    <UiStringsProvider locale="vi">
      <ProfileAvatarCard
        fullName="Nguyễn Văn An"
        username="hocvien01"
        avatarUrl={profile.avatarUrl}
        source={source}
        initials="NA"
        onUpload={onUpload}
        onSaveFocus={async (point) => {
          const next = await onSaveFocus(point);
          setProfile(next);
          return next;
        }}
        reloadProfile={async () => {
          const next = await reloadProfile();
          setProfile(next);
          return next;
        }}
        loadSourceImage={loadSourceImage}
        onRemove={vi.fn()}
        labels={labels}
      />
    </UiStringsProvider>
  );
}

describe("ProfileAvatarCard reconciliation (AC-29, AC-40a)", () => {
  it("third position reports changed elsewhere", async () => {
    const user = userEvent.setup();
    const onSaveFocus = vi.fn().mockRejectedValueOnce(new TypeError("Failed to fetch"));
    const reloadProfile = vi.fn().mockResolvedValueOnce({
      avatarUrl: "/api/v1/avatars/asset-device-b",
      avatarAssetId: "asset-device-b",
      avatarSourceUrl: "/api/v1/me/avatar/source/src-1",
      avatarFocus: { x: 0.5, y: 0.9 },
    });

    render(
      <ReconcileHarness
        initialProfile={{
          avatarUrl: "/api/v1/avatars/asset-1",
          avatarAssetId: "asset-1",
          avatarSourceUrl: "/api/v1/me/avatar/source/src-1",
          avatarFocus: { x: 0.5, y: 0.5 },
        }}
        onSaveFocus={onSaveFocus}
        reloadProfile={reloadProfile}
      />,
    );

    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));
    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockAvatarFrame(dialog);

    const sliderY = screen.getByRole("slider", { name: "Vị trí dọc" });
    fireEvent.change(sliderY, { target: { value: "20" } });

    await user.click(screen.getByRole("button", { name: "Lưu" }));

    await waitFor(() => expect(onSaveFocus).toHaveBeenCalledTimes(1));
    await waitFor(() => {
      const saveButton = screen.queryByRole("button", { name: "Lưu" });
      expect(saveButton?.getAttribute("aria-busy")).not.toBe("true");
    });

    expect(screen.queryByRole("alert")?.textContent ?? "").toContain("Ảnh đại diện vừa được đổi ở nơi khác.");
    expect(reloadProfile).toHaveBeenCalledTimes(1);
    expect(onSaveFocus).toHaveBeenCalledTimes(1);
  });
});
