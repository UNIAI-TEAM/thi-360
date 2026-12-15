import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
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
  onSaveFocus: (point: { x: number; y: number }, assetId: string) => Promise<ProfileAvatarSnapshot>;
  reloadProfile: () => Promise<ProfileAvatarSnapshot>;
  loadSourceImage?: (url: string) => Promise<Response>;
}

function ReconcileHarness({
  initialProfile,
  onUpload = vi.fn().mockResolvedValue(undefined),
  onSaveFocus,
  reloadProfile,
  loadSourceImage = vi.fn(async () => new Response("", { status: 200 })),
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
        onSaveFocus={async (point, assetId) => {
          const next = await onSaveFocus(point, assetId);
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

const baseProfile: ProfileAvatarSnapshot = {
  avatarUrl: "/api/v1/avatars/asset-1",
  avatarAssetId: "asset-1",
  avatarSourceUrl: "/api/v1/me/avatar/source/src-1",
  avatarFocus: { x: 0.5, y: 0.5 },
};

describe("ProfileAvatarCard reconciliation (AC-29, AC-40a)", () => {
  it("branch 1: same source and focus matches sent -> treats as saved and closes editor", async () => {
    const user = userEvent.setup();
    const onSaveFocus = vi.fn().mockRejectedValueOnce({ status: 503 });
    const reloadProfile = vi.fn().mockResolvedValueOnce({
      avatarUrl: "/api/v1/avatars/asset-2",
      avatarAssetId: "asset-2",
      avatarSourceUrl: "/api/v1/me/avatar/source/src-1",
      avatarFocus: { x: 0.5, y: 0.2 },
    });

    render(<ReconcileHarness initialProfile={baseProfile} onSaveFocus={onSaveFocus} reloadProfile={reloadProfile} />);

    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));
    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockAvatarFrame(dialog);
    fireEvent.change(screen.getByRole("slider", { name: "Vị trí dọc" }), { target: { value: "20" } });

    await user.click(screen.getByRole("button", { name: "Lưu" }));

    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(reloadProfile).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole("alert")).toBeNull();
    expect(screen.getByRole("img", { name: "Ảnh đại diện hiện tại" })).toHaveAttribute(
      "src",
      "/api/v1/avatars/asset-2",
    );
  });

  it("branch 1 edge: sending same focus as previous when response is lost treats profile as already matching", async () => {
    const user = userEvent.setup();
    const onSaveFocus = vi.fn().mockRejectedValueOnce(new TypeError("Failed to fetch"));
    const reloadProfile = vi.fn().mockResolvedValueOnce({ ...baseProfile });

    render(<ReconcileHarness initialProfile={baseProfile} onSaveFocus={onSaveFocus} reloadProfile={reloadProfile} />);

    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));
    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockAvatarFrame(dialog);

    await user.click(screen.getByRole("button", { name: "Lưu" }));

    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(reloadProfile).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("branch 2: same source and focus stayed at previous (different from sent) -> shows error, keeps draft, allows retry", async () => {
    const user = userEvent.setup();
    const onSaveFocus = vi
      .fn()
      .mockRejectedValueOnce(new TypeError("Network timeout"))
      .mockResolvedValueOnce({
        avatarUrl: "/api/v1/avatars/asset-2",
        avatarAssetId: "asset-2",
        avatarSourceUrl: "/api/v1/me/avatar/source/src-1",
        avatarFocus: { x: 0.5, y: 0.2 },
      });
    const reloadProfile = vi.fn().mockResolvedValueOnce({ ...baseProfile });

    render(<ReconcileHarness initialProfile={baseProfile} onSaveFocus={onSaveFocus} reloadProfile={reloadProfile} />);

    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));
    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockAvatarFrame(dialog);
    const sliderY = screen.getByRole("slider", { name: "Vị trí dọc" });
    fireEvent.change(sliderY, { target: { value: "20" } });

    await user.click(screen.getByRole("button", { name: "Lưu" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent("Chưa lưu được vị trí ảnh.");
    expect(sliderY).toHaveAttribute("aria-valuenow", "20");
    expect(reloadProfile).toHaveBeenCalledTimes(1);

    await user.click(within(dialog).getByRole("button", { name: "Lưu" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(onSaveFocus).toHaveBeenCalledTimes(2);
    expect(onSaveFocus).toHaveBeenLastCalledWith({ x: 0.5, y: 0.2 }, "asset-1");
  });

  it("third position reports changed elsewhere", async () => {
    const user = userEvent.setup();
    const onSaveFocus = vi.fn().mockRejectedValueOnce(new TypeError("Failed to fetch"));
    const reloadProfile = vi.fn().mockResolvedValueOnce({
      avatarUrl: "/api/v1/avatars/asset-device-b",
      avatarAssetId: "asset-device-b",
      avatarSourceUrl: "/api/v1/me/avatar/source/src-1",
      avatarFocus: { x: 0.5, y: 0.9 },
    });

    render(<ReconcileHarness initialProfile={baseProfile} onSaveFocus={onSaveFocus} reloadProfile={reloadProfile} />);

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
    expect(within(dialog).queryByRole("button", { name: "Lưu" })).toBeNull();

    const closeBtns = within(dialog).getAllByRole("button", { name: "Đóng" });
    await user.click(closeBtns[closeBtns.length - 1]!);
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(screen.getByRole("img", { name: "Ảnh đại diện hiện tại" })).toHaveAttribute(
      "src",
      "/api/v1/avatars/asset-device-b",
    );
  });

  it("branch 4 (AC-40a a): different avatarSourceUrl with identical focus P does NOT report saved and never swaps editor image", async () => {
    const user = userEvent.setup();
    const onSaveFocus = vi.fn().mockRejectedValueOnce({ status: 502 });
    const reloadProfile = vi.fn().mockResolvedValueOnce({
      avatarUrl: "/api/v1/avatars/asset-device-b-new",
      avatarAssetId: "asset-device-b-new",
      avatarSourceUrl: "/api/v1/me/avatar/source/src-2",
      avatarFocus: { x: 0.5, y: 0.2 },
    });

    render(<ReconcileHarness initialProfile={baseProfile} onSaveFocus={onSaveFocus} reloadProfile={reloadProfile} />);

    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));
    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockAvatarFrame(dialog);
    fireEvent.change(screen.getByRole("slider", { name: "Vị trí dọc" }), { target: { value: "20" } });

    await user.click(screen.getByRole("button", { name: "Lưu" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent("Ảnh đại diện vừa được đổi ở nơi khác.");
    expect(dialog.querySelector('[data-focus-frame="avatar-main"] img')).toHaveAttribute(
      "src",
      "/api/v1/me/avatar/source/src-1",
    );
    expect(onSaveFocus).toHaveBeenCalledTimes(1);
  });

  it("branch 4 (AC-40a c): avatar deleted on another device reports changed elsewhere and card shows initials after closing", async () => {
    const user = userEvent.setup();
    const onSaveFocus = vi.fn().mockRejectedValueOnce(new TypeError("Failed to fetch"));
    const reloadProfile = vi.fn().mockResolvedValueOnce({
      avatarUrl: null,
      avatarAssetId: null,
      avatarSourceUrl: null,
      avatarFocus: null,
    });

    render(<ReconcileHarness initialProfile={baseProfile} onSaveFocus={onSaveFocus} reloadProfile={reloadProfile} />);

    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));
    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockAvatarFrame(dialog);
    fireEvent.change(screen.getByRole("slider", { name: "Vị trí dọc" }), { target: { value: "20" } });

    await user.click(screen.getByRole("button", { name: "Lưu" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent("Ảnh đại diện vừa được đổi ở nơi khác.");
    const closeBtns = within(dialog).getAllByRole("button", { name: "Đóng" });
    await user.click(closeBtns[closeBtns.length - 1]!);

    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(screen.getByRole("img", { name: "Chưa có ảnh đại diện" })).toHaveTextContent("NA");
    expect(screen.queryByRole("button", { name: "Điều chỉnh" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Xóa ảnh" })).toBeNull();
  });

  it("branch 5: reloadProfile fails after focus network error -> enters uncertain state, hides Adjust and Remove, and recovers on Reload page", async () => {
    const user = userEvent.setup();
    const onSaveFocus = vi.fn().mockRejectedValueOnce(new TypeError("Failed to fetch"));
    const reloadProfile = vi
      .fn()
      .mockRejectedValueOnce(new TypeError("Still offline"))
      .mockResolvedValueOnce({
        avatarUrl: "/api/v1/avatars/asset-recovered",
        avatarAssetId: "asset-recovered",
        avatarSourceUrl: "/api/v1/me/avatar/source/src-1",
        avatarFocus: { x: 0.5, y: 0.2 },
      });

    render(<ReconcileHarness initialProfile={baseProfile} onSaveFocus={onSaveFocus} reloadProfile={reloadProfile} />);

    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));
    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockAvatarFrame(dialog);
    fireEvent.change(screen.getByRole("slider", { name: "Vị trí dọc" }), { target: { value: "20" } });

    await user.click(screen.getByRole("button", { name: "Lưu" }));

    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Chưa rõ ảnh đã được lưu chưa.");
    expect(screen.getByRole("img", { name: "Chưa rõ ảnh đại diện hiện tại" })).toBeInTheDocument();
    expect(screen.queryByRole("img", { name: "Ảnh đại diện hiện tại" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Điều chỉnh" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Xóa ảnh" })).toBeNull();

    await user.click(screen.getByRole("button", { name: "Tải lại trang" }));

    await waitFor(() =>
      expect(screen.getByRole("img", { name: "Ảnh đại diện hiện tại" })).toHaveAttribute(
        "src",
        "/api/v1/avatars/asset-recovered",
      ),
    );
    expect(screen.getByRole("button", { name: "Điều chỉnh" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Xóa ảnh" })).toBeInTheDocument();
  });

  it("upload lost response: reloads profile and shows current avatar without claiming upload succeeded, or enters uncertain state when reload fails", async () => {
    const user = userEvent.setup();
    const onUpload = vi
      .fn()
      .mockRejectedValueOnce({ status: 504 })
      .mockRejectedValueOnce(new TypeError("Offline"));
    const reloadProfile = vi
      .fn()
      .mockResolvedValueOnce({
        avatarUrl: "/api/v1/avatars/asset-from-server",
        avatarAssetId: "asset-from-server",
        avatarSourceUrl: "/api/v1/me/avatar/source/src-new",
        avatarFocus: { x: 0.5, y: 0.5 },
      })
      .mockRejectedValueOnce(new TypeError("Still offline"));

    render(
      <ReconcileHarness
        initialProfile={baseProfile}
        onUpload={onUpload}
        onSaveFocus={vi.fn()}
        reloadProfile={reloadProfile}
      />,
    );

    const file = new File([new Uint8Array(12)], "avatar.png", { type: "image/png" });
    await user.upload(screen.getByLabelText("Tải ảnh lên"), file);

    await waitFor(() =>
      expect(screen.getByRole("img", { name: "Ảnh đại diện hiện tại" })).toHaveAttribute(
        "src",
        "/api/v1/avatars/asset-from-server",
      ),
    );
    expect(screen.getByRole("alert")).toHaveTextContent(labels.uploadReconciled!);
    expect(screen.getByLabelText("Tải ảnh lên")).toBeEnabled();

    await user.upload(screen.getByLabelText("Tải ảnh lên"), file);
    expect(await screen.findByRole("alert")).toHaveTextContent("Chưa rõ ảnh đã được lưu chưa.");
    expect(screen.getByRole("button", { name: "Tải lại trang" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Điều chỉnh" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Xóa ảnh" })).toBeNull();
  });
});
