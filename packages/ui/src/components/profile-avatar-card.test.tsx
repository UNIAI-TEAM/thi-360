import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { MAX_UPLOAD_BYTES } from "./image-position/constants";
import {
  classifyProfileAvatarError,
  PROFILE_AVATAR_MAX_BYTES,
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

describe("ProfileAvatarCard", () => {
  it("shares the 20 MB upload constant with image-position", () => {
    expect(PROFILE_AVATAR_MAX_BYTES).toBe(MAX_UPLOAD_BYTES);
    expect(PROFILE_AVATAR_MAX_BYTES).toBe(20 * 1024 * 1024);
  });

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
    expect(screen.queryByRole("button", { name: "Điều chỉnh" })).toBeNull();
  });

  it("blocks files over 20 MB client-side without calling onUpload and formats size using UI locale", async () => {
    const onUpload = vi.fn();
    const user = userEvent.setup();
    const { rerender } = render(
      <UiStringsProvider locale="vi">
        <ProfileAvatarCard
          fullName="Nguyễn Văn An"
          username="ops.admin"
          avatarUrl="/api/v1/avatars/1"
          initials="NA"
          onUpload={onUpload}
          onRemove={vi.fn()}
          labels={labels}
        />
      </UiStringsProvider>,
    );

    const big = new File([new ArrayBuffer(PROFILE_AVATAR_MAX_BYTES + 1)], "huge.png", { type: "image/png" });
    await user.upload(screen.getByLabelText("Tải ảnh lên"), big);

    const alertVi = await screen.findByRole("alert");
    expect(alertVi.textContent).toContain("huge.png");
    expect(alertVi.textContent).toContain("20,1 MB");
    expect(alertVi.textContent).toContain("quá mức 20 MB");
    expect(alertVi.textContent).not.toContain("nặng 20 MB");
    expect(onUpload).not.toHaveBeenCalled();

    rerender(
      <UiStringsProvider locale="en">
        <ProfileAvatarCard
          fullName="Nguyễn Văn An"
          username="ops.admin"
          avatarUrl="/api/v1/avatars/1"
          initials="NA"
          onUpload={onUpload}
          onRemove={vi.fn()}
          labels={labels}
        />
      </UiStringsProvider>,
    );

    const alertEn = await screen.findByRole("alert");
    expect(alertEn.textContent).toContain("20.1 MB");
    expect(alertEn.textContent).not.toContain("20,1 MB");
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
    expect(await within(dialog).findByRole("alert")).toHaveTextContent(labels.errors.generic);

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

  it("adjust: uploads immediately, shows Adjust button, opens circular editor with source image, locks while saving, and sends one request", async () => {
    const user = userEvent.setup();
    let resolveFocus!: (profile: ProfileAvatarSnapshot) => void;
    const onUpload = vi.fn();
    const onSaveFocus = vi.fn<
      (point: { x: number; y: number }, assetId: string) => Promise<ProfileAvatarSnapshot>
    >(
      () =>
        new Promise<ProfileAvatarSnapshot>((resolve) => {
          resolveFocus = resolve;
        }),
    );
    const loadSourceImage = vi.fn(async () => new Response("", { status: 200 }));

    function Harness() {
      const [profile, setProfile] = useState<ProfileAvatarSnapshot>({
        avatarUrl: null,
        avatarAssetId: null,
        avatarSourceUrl: null,
        avatarFocus: null,
      });
      const source: ProfileAvatarSource | null =
        profile.avatarSourceUrl && profile.avatarAssetId
          ? { url: profile.avatarSourceUrl, focus: profile.avatarFocus ?? null, assetId: profile.avatarAssetId }
          : null;
      return (
        <UiStringsProvider locale="vi">
          <ProfileAvatarCard
            fullName="Nguyễn Văn An"
            username="hocvien01"
            avatarUrl={profile.avatarUrl}
            source={source}
            initials="NA"
            onUpload={async (file) => {
              onUpload(file);
              setProfile({
                avatarUrl: "/api/v1/avatars/asset-1",
                avatarAssetId: "asset-1",
                avatarSourceUrl: "/api/v1/me/avatar/source/src-1",
                avatarFocus: null,
              });
            }}
            onSaveFocus={async (point, assetId) => {
              const next = await onSaveFocus(point, assetId);
              setProfile(next);
              return next;
            }}
            reloadProfile={vi.fn()}
            loadSourceImage={loadSourceImage}
            onRemove={vi.fn()}
            labels={labels}
          />
        </UiStringsProvider>
      );
    }

    render(<Harness />);

    await user.upload(
      screen.getByLabelText("Tải ảnh lên"),
      new File([new Uint8Array(16)], "portrait.png", { type: "image/png" }),
    );
    expect(onUpload).toHaveBeenCalledTimes(1);

    const adjustBtn = await screen.findByRole("button", { name: "Điều chỉnh" });
    await user.click(adjustBtn);

    expect(loadSourceImage).toHaveBeenCalledWith("/api/v1/me/avatar/source/src-1");
    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockAvatarFrame(dialog);

    const sliderY = screen.getByRole("slider", { name: "Vị trí dọc" });
    fireEvent.change(sliderY, { target: { value: "25" } });

    const saveBtn = screen.getByRole("button", { name: "Lưu" });
    await user.click(saveBtn);
    fireEvent.click(saveBtn);
    await user.keyboard("{Escape}");

    expect(onSaveFocus).toHaveBeenCalledTimes(1);
    expect(onSaveFocus).toHaveBeenCalledWith({ x: 0.5, y: 0.25 }, "asset-1");
    expect(saveBtn).toHaveAttribute("aria-busy", "true");
    expect(screen.getByRole("button", { name: "Hủy" })).toBeDisabled();
    expect(screen.getByRole("dialog")).toBeInTheDocument();

    resolveFocus({
      avatarUrl: "/api/v1/avatars/asset-2",
      avatarAssetId: "asset-2",
      avatarSourceUrl: "/api/v1/me/avatar/source/src-1",
      avatarFocus: { x: 0.5, y: 0.25 },
    });

    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(screen.getByRole("img", { name: "Ảnh đại diện hiện tại" })).toHaveAttribute(
      "src",
      "/api/v1/avatars/asset-2",
    );
  });

  it("adjust: hides Adjust button and shows note for legacy avatar with null avatarSourceUrl", () => {
    render(
      <UiStringsProvider locale="vi">
        <ProfileAvatarCard
          fullName="Nguyễn Văn An"
          username="hocvien01"
          avatarUrl="/api/v1/avatars/legacy-1"
          source={null}
          initials="NA"
          onUpload={vi.fn()}
          onSaveFocus={vi.fn()}
          reloadProfile={vi.fn()}
          onRemove={vi.fn()}
          labels={labels}
        />
      </UiStringsProvider>,
    );

    expect(screen.queryByRole("button", { name: "Điều chỉnh" })).toBeNull();
    expect(screen.getByText("Để chỉnh vị trí, bạn hãy tải ảnh lên lại.")).toBeInTheDocument();
  });

  it("adjust: when source image returns 404, reloads profile and does not open editor with another photo", async () => {
    const user = userEvent.setup();
    const loadSourceImage = vi.fn().mockResolvedValueOnce(new Response(null, { status: 404 }));
    const reloadProfile = vi.fn().mockResolvedValueOnce({
      avatarUrl: "/api/v1/avatars/asset-other",
      avatarAssetId: "asset-other",
      avatarSourceUrl: "/api/v1/me/avatar/source/src-other",
      avatarFocus: { x: 0.5, y: 0.5 },
    });

    function Harness() {
      const [profile, setProfile] = useState<ProfileAvatarSnapshot>({
        avatarUrl: "/api/v1/avatars/asset-1",
        avatarAssetId: "asset-1",
        avatarSourceUrl: "/api/v1/me/avatar/source/src-1",
        avatarFocus: { x: 0.5, y: 0.5 },
      });
      const source: ProfileAvatarSource | null =
        profile.avatarSourceUrl && profile.avatarAssetId
          ? { url: profile.avatarSourceUrl, focus: profile.avatarFocus ?? null, assetId: profile.avatarAssetId }
          : null;
      return (
        <UiStringsProvider locale="vi">
          <ProfileAvatarCard
            fullName="Nguyễn Văn An"
            username="hocvien01"
            avatarUrl={profile.avatarUrl}
            source={source}
            initials="NA"
            onUpload={vi.fn()}
            onSaveFocus={vi.fn()}
            reloadProfile={async () => {
              const fresh = await reloadProfile();
              setProfile(fresh);
              return fresh;
            }}
            loadSourceImage={loadSourceImage}
            onRemove={vi.fn()}
            labels={labels}
          />
        </UiStringsProvider>
      );
    }

    render(<Harness />);
    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));

    await waitFor(() => expect(reloadProfile).toHaveBeenCalledTimes(1));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(await screen.findByRole("alert")).toHaveTextContent("Ảnh đại diện vừa được đổi ở nơi khác.");
    expect(screen.getByRole("img", { name: "Ảnh đại diện hiện tại" })).toHaveAttribute(
      "src",
      "/api/v1/avatars/asset-other",
    );
  });

  it("adjust: when source image returns 404 and reload returns same avatarSourceUrl (or no reloadProfile), shows loadSourceFailed instead of failing silently", async () => {
    const user = userEvent.setup();
    const loadSourceImage = vi.fn(async () => new Response(null, { status: 404 }));
    const reloadProfile = vi.fn().mockResolvedValueOnce({
      avatarUrl: "/api/v1/avatars/asset-1",
      avatarAssetId: "asset-1",
      avatarSourceUrl: "/api/v1/me/avatar/source/src-1",
      avatarFocus: { x: 0.5, y: 0.5 },
    });

    const { rerender } = render(
      <UiStringsProvider locale="vi">
        <ProfileAvatarCard
          fullName="Nguyễn Văn An"
          username="hocvien01"
          avatarUrl="/api/v1/avatars/asset-1"
          source={{ url: "/api/v1/me/avatar/source/src-1", focus: { x: 0.5, y: 0.5 }, assetId: "asset-1" }}
          initials="NA"
          onUpload={vi.fn()}
          onSaveFocus={vi.fn()}
          reloadProfile={reloadProfile}
          loadSourceImage={loadSourceImage}
          onRemove={vi.fn()}
          labels={labels}
        />
      </UiStringsProvider>,
    );

    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));

    await waitFor(() => expect(reloadProfile).toHaveBeenCalledTimes(1));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(await screen.findByRole("alert")).toHaveTextContent("Chưa tải được ảnh để chỉnh.");

    rerender(
      <UiStringsProvider locale="vi">
        <ProfileAvatarCard
          fullName="Nguyễn Văn An"
          username="hocvien01"
          avatarUrl="/api/v1/avatars/asset-1"
          source={{ url: "/api/v1/me/avatar/source/src-1", focus: { x: 0.5, y: 0.5 }, assetId: "asset-1" }}
          initials="NA"
          onUpload={vi.fn()}
          onSaveFocus={vi.fn()}
          loadSourceImage={loadSourceImage}
          onRemove={vi.fn()}
          labels={labels}
        />
      </UiStringsProvider>,
    );

    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(await screen.findByRole("alert")).toHaveTextContent("Chưa tải được ảnh để chỉnh.");
  });

  it("adjust: when source image returns 404 and reload returns null avatarSourceUrl, shows old-photo note or initials without error alert", async () => {
    const user = userEvent.setup();
    const loadSourceImage = vi.fn(async () => new Response(null, { status: 404 }));
    const reloadLegacy = vi.fn().mockResolvedValueOnce({
      avatarUrl: "/api/v1/avatars/legacy-1",
      avatarAssetId: "legacy-1",
      avatarSourceUrl: null,
      avatarFocus: null,
    });

    function Harness({ reload }: { reload: () => Promise<ProfileAvatarSnapshot> }) {
      const [profile, setProfile] = useState<ProfileAvatarSnapshot>({
        avatarUrl: "/api/v1/avatars/asset-1",
        avatarAssetId: "asset-1",
        avatarSourceUrl: "/api/v1/me/avatar/source/src-1",
        avatarFocus: { x: 0.5, y: 0.5 },
      });
      const source: ProfileAvatarSource | null =
        profile.avatarSourceUrl && profile.avatarAssetId
          ? { url: profile.avatarSourceUrl, focus: profile.avatarFocus ?? null, assetId: profile.avatarAssetId }
          : null;
      return (
        <UiStringsProvider locale="vi">
          <ProfileAvatarCard
            fullName="Nguyễn Văn An"
            username="hocvien01"
            avatarUrl={profile.avatarUrl}
            source={source}
            initials="NA"
            onUpload={vi.fn()}
            onSaveFocus={vi.fn()}
            reloadProfile={async () => {
              const fresh = await reload();
              setProfile(fresh);
              return fresh;
            }}
            loadSourceImage={loadSourceImage}
            onRemove={vi.fn()}
            labels={labels}
          />
        </UiStringsProvider>
      );
    }

    const { unmount } = render(<Harness reload={reloadLegacy} />);
    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));

    await waitFor(() => expect(reloadLegacy).toHaveBeenCalledTimes(1));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(screen.queryByRole("button", { name: "Điều chỉnh" })).toBeNull();
    expect(screen.getByText("Để chỉnh vị trí, bạn hãy tải ảnh lên lại.")).toBeInTheDocument();
    expect(screen.queryByRole("alert")).toBeNull();
    unmount();

    const reloadDeleted = vi.fn().mockResolvedValueOnce({
      avatarUrl: null,
      avatarAssetId: null,
      avatarSourceUrl: null,
      avatarFocus: null,
    });
    render(<Harness reload={reloadDeleted} />);
    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));

    await waitFor(() => expect(reloadDeleted).toHaveBeenCalledTimes(1));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(screen.getByRole("img", { name: "Chưa có ảnh đại diện" })).toHaveTextContent("NA");
    expect(screen.queryByRole("button", { name: "Điều chỉnh" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Xóa ảnh" })).toBeNull();
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("rejected: preserves classifyProfileAvatarError mapping and keeps current avatar on 413/AVATAR_* upload errors", async () => {
    expect(classifyProfileAvatarError({ status: 413 })).toBe("TOO_LARGE");
    expect(classifyProfileAvatarError({ status: 413, code: "AVATAR_TOO_LARGE" })).toBe("TOO_LARGE");
    expect(classifyProfileAvatarError({ status: 422, code: "AVATAR_DIMENSIONS_EXCEEDED" })).toBe(
      "DIMENSIONS_EXCEEDED",
    );
    expect(classifyProfileAvatarError({ status: 422, code: "AVATAR_INVALID_IMAGE" })).toBe("INVALID_IMAGE");
    expect(classifyProfileAvatarError(new Error("network"))).toBe("generic");

    const user = userEvent.setup();
    const onUpload = vi
      .fn()
      .mockRejectedValueOnce({ status: 413 })
      .mockRejectedValueOnce({ status: 422, code: "AVATAR_DIMENSIONS_EXCEEDED" })
      .mockRejectedValueOnce({ status: 422, code: "AVATAR_INVALID_IMAGE" });
    const reloadProfile = vi.fn();

    render(
      <ProfileAvatarCard
        fullName="Nguyễn Văn An"
        username="hocvien01"
        avatarUrl="/api/v1/avatars/existing"
        initials="NA"
        onUpload={onUpload}
        reloadProfile={reloadProfile}
        onRemove={vi.fn()}
        labels={labels}
      />,
    );

    const file = new File([new Uint8Array(12)], "a.png", { type: "image/png" });
    await user.upload(screen.getByLabelText("Tải ảnh lên"), file);
    expect(await screen.findByRole("alert")).toHaveTextContent(labels.errors.TOO_LARGE);

    await user.upload(screen.getByLabelText("Tải ảnh lên"), file);
    expect(await screen.findByRole("alert")).toHaveTextContent(labels.errors.DIMENSIONS_EXCEEDED);

    await user.upload(screen.getByLabelText("Tải ảnh lên"), file);
    expect(await screen.findByRole("alert")).toHaveTextContent(labels.errors.INVALID_IMAGE);

    expect(screen.getByRole("img", { name: "Ảnh đại diện hiện tại" })).toHaveAttribute(
      "src",
      "/api/v1/avatars/existing",
    );
    expect(reloadProfile).not.toHaveBeenCalled();
  });

  it("rejected: shows inline error inside editor on focus 422 rejection and keeps draft position", async () => {
    const user = userEvent.setup();
    const onSaveFocus = vi.fn().mockRejectedValueOnce({ status: 422, code: "OUT_OF_RANGE" });
    const reloadProfile = vi.fn();

    render(
      <UiStringsProvider locale="vi">
        <ProfileAvatarCard
          fullName="Nguyễn Văn An"
          username="hocvien01"
          avatarUrl="/api/v1/avatars/asset-1"
          source={{ url: "/api/v1/me/avatar/source/src-1", focus: { x: 0.5, y: 0.5 }, assetId: "asset-1" }}
          initials="NA"
          onUpload={vi.fn()}
          onSaveFocus={onSaveFocus}
          reloadProfile={reloadProfile}
          loadSourceImage={vi.fn(async () => new Response("", { status: 200 }))}
          onRemove={vi.fn()}
          labels={labels}
        />
      </UiStringsProvider>,
    );

    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));
    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockAvatarFrame(dialog);

    const sliderY = screen.getByRole("slider", { name: "Vị trí dọc" });
    fireEvent.change(sliderY, { target: { value: "30" } });

    await user.click(screen.getByRole("button", { name: "Lưu" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent("Chưa lưu được vị trí ảnh.");
    expect(sliderY).toHaveAttribute("aria-valuenow", "30");
    expect(reloadProfile).not.toHaveBeenCalled();
  });

  it("rejected: handles 409 AVATAR_CHANGED by reloading profile and locking editor, and 409 AVATAR_SOURCE_MISSING by closing editor with old-photo note", async () => {
    const user = userEvent.setup();
    const onSaveFocus = vi
      .fn()
      .mockRejectedValueOnce({ status: 409, code: "AVATAR_CHANGED" })
      .mockRejectedValueOnce({ status: 409, code: "AVATAR_SOURCE_MISSING" });
    const reloadProfile = vi
      .fn()
      .mockResolvedValueOnce({
        avatarUrl: "/api/v1/avatars/asset-2",
        avatarAssetId: "asset-2",
        avatarSourceUrl: "/api/v1/me/avatar/source/src-2",
        avatarFocus: { x: 0.5, y: 0.5 },
      })
      .mockResolvedValueOnce({
        avatarUrl: "/api/v1/avatars/asset-2",
        avatarAssetId: "asset-2",
        avatarSourceUrl: null,
        avatarFocus: null,
      });

    function Harness() {
      const [profile, setProfile] = useState<ProfileAvatarSnapshot>({
        avatarUrl: "/api/v1/avatars/asset-1",
        avatarAssetId: "asset-1",
        avatarSourceUrl: "/api/v1/me/avatar/source/src-1",
        avatarFocus: { x: 0.5, y: 0.5 },
      });
      const source: ProfileAvatarSource | null =
        profile.avatarSourceUrl && profile.avatarAssetId
          ? { url: profile.avatarSourceUrl, focus: profile.avatarFocus ?? null, assetId: profile.avatarAssetId }
          : null;
      return (
        <UiStringsProvider locale="vi">
          <ProfileAvatarCard
            fullName="Nguyễn Văn An"
            username="hocvien01"
            avatarUrl={profile.avatarUrl}
            source={source}
            initials="NA"
            onUpload={vi.fn()}
            onSaveFocus={onSaveFocus}
            reloadProfile={async () => {
              const fresh = await reloadProfile();
              setProfile(fresh);
              return fresh;
            }}
            loadSourceImage={vi.fn(async () => new Response("", { status: 200 }))}
            onRemove={vi.fn()}
            labels={labels}
          />
        </UiStringsProvider>
      );
    }

    render(<Harness />);
    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));
    const dialog1 = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockAvatarFrame(dialog1);
    await user.click(within(dialog1).getByRole("button", { name: "Lưu" }));

    expect(await within(dialog1).findByRole("alert")).toHaveTextContent(
      "Ảnh đại diện vừa được đổi ở nơi khác. Bạn đóng hộp này để xem ảnh hiện tại.",
    );
    expect(within(dialog1).queryByRole("button", { name: "Lưu" })).toBeNull();
    const closeBtns = within(dialog1).getAllByRole("button", { name: "Đóng" });
    await user.click(closeBtns[closeBtns.length - 1]!);
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));
    const dialog2 = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockAvatarFrame(dialog2);
    await user.click(within(dialog2).getByRole("button", { name: "Lưu" }));

    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(screen.queryByRole("button", { name: "Điều chỉnh" })).toBeNull();
    expect(screen.getByText("Để chỉnh vị trí, bạn hãy tải ảnh lên lại.")).toBeInTheDocument();
  });

  it("rejected: handles 409 AVATAR_SOURCE_MISSING when reload still has same avatarSourceUrl, different avatarSourceUrl, or no reloadProfile", async () => {
    const user = userEvent.setup();
    const loadSourceImage = vi.fn(async () => new Response("", { status: 200 }));

    const onSaveSameSource = vi.fn().mockRejectedValueOnce({ status: 409, code: "AVATAR_SOURCE_MISSING" });
    const reloadSameSource = vi.fn().mockResolvedValueOnce({
      avatarUrl: "/api/v1/avatars/asset-1",
      avatarAssetId: "asset-1",
      avatarSourceUrl: "/api/v1/me/avatar/source/src-1",
      avatarFocus: { x: 0.5, y: 0.5 },
    });

    const first = render(
      <UiStringsProvider locale="vi">
        <ProfileAvatarCard
          fullName="Nguyễn Văn An"
          username="hocvien01"
          avatarUrl="/api/v1/avatars/asset-1"
          source={{ url: "/api/v1/me/avatar/source/src-1", focus: { x: 0.5, y: 0.5 }, assetId: "asset-1" }}
          initials="NA"
          onUpload={vi.fn()}
          onSaveFocus={onSaveSameSource}
          reloadProfile={reloadSameSource}
          loadSourceImage={loadSourceImage}
          onRemove={vi.fn()}
          labels={labels}
        />
      </UiStringsProvider>,
    );

    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));
    const dialog1 = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockAvatarFrame(dialog1);
    await user.click(within(dialog1).getByRole("button", { name: "Lưu" }));

    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(reloadSameSource).toHaveBeenCalledTimes(1);
    expect(await screen.findByRole("alert")).toHaveTextContent("Chưa tải được ảnh để chỉnh.");
    first.unmount();

    const onSaveNoReload = vi.fn().mockRejectedValueOnce({ status: 409, code: "AVATAR_SOURCE_MISSING" });
    const second = render(
      <UiStringsProvider locale="vi">
        <ProfileAvatarCard
          fullName="Nguyễn Văn An"
          username="hocvien01"
          avatarUrl="/api/v1/avatars/asset-1"
          source={{ url: "/api/v1/me/avatar/source/src-1", focus: { x: 0.5, y: 0.5 }, assetId: "asset-1" }}
          initials="NA"
          onUpload={vi.fn()}
          onSaveFocus={onSaveNoReload}
          loadSourceImage={loadSourceImage}
          onRemove={vi.fn()}
          labels={labels}
        />
      </UiStringsProvider>,
    );

    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));
    const dialog2 = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockAvatarFrame(dialog2);
    await user.click(within(dialog2).getByRole("button", { name: "Lưu" }));

    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(await screen.findByRole("alert")).toHaveTextContent("Chưa tải được ảnh để chỉnh.");
    second.unmount();

    const onSaveChanged = vi.fn().mockRejectedValueOnce({ status: 409, code: "AVATAR_SOURCE_MISSING" });
    const reloadChanged = vi.fn().mockResolvedValueOnce({
      avatarUrl: "/api/v1/avatars/asset-other",
      avatarAssetId: "asset-other",
      avatarSourceUrl: "/api/v1/me/avatar/source/src-other",
      avatarFocus: { x: 0.5, y: 0.5 },
    });

    render(
      <UiStringsProvider locale="vi">
        <ProfileAvatarCard
          fullName="Nguyễn Văn An"
          username="hocvien01"
          avatarUrl="/api/v1/avatars/asset-1"
          source={{ url: "/api/v1/me/avatar/source/src-1", focus: { x: 0.5, y: 0.5 }, assetId: "asset-1" }}
          initials="NA"
          onUpload={vi.fn()}
          onSaveFocus={onSaveChanged}
          reloadProfile={reloadChanged}
          loadSourceImage={loadSourceImage}
          onRemove={vi.fn()}
          labels={labels}
        />
      </UiStringsProvider>,
    );

    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));
    const dialog3 = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockAvatarFrame(dialog3);
    await user.click(within(dialog3).getByRole("button", { name: "Lưu" }));

    expect(await within(dialog3).findByRole("alert")).toHaveTextContent(
      "Ảnh đại diện vừa được đổi ở nơi khác. Bạn đóng hộp này để xem ảnh hiện tại.",
    );
    expect(within(dialog3).queryByRole("button", { name: "Lưu" })).toBeNull();
  });
});
