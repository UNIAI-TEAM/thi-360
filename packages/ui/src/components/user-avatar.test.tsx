import { fireEvent, render } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { UserAvatar } from "./user-avatar";

describe("UserAvatar", () => {
  it("hiện chữ viết tắt khi chưa có ảnh", () => {
    const { container } = render(<UserAvatar initials="HV" />);
    expect(container.querySelector("img")).toBeNull();
    expect(container.textContent).toBe("HV");
  });

  it("hiện ảnh khi có đường dẫn, ảnh lỗi thì quay về chữ viết tắt", () => {
    const { container, rerender } = render(<UserAvatar src="/api/v1/avatars/a" initials="HV" />);
    const img = container.querySelector("img")!;
    expect(img.getAttribute("src")).toBe("/api/v1/avatars/a");
    expect(img.getAttribute("alt")).toBe("");
    fireEvent.error(img);
    expect(container.querySelector("img")).toBeNull();
    expect(container.textContent).toBe("HV");
    rerender(<UserAvatar src="/api/v1/avatars/b" initials="HV" />);
    expect(container.querySelector("img")?.getAttribute("src")).toBe("/api/v1/avatars/b");
  });
});
