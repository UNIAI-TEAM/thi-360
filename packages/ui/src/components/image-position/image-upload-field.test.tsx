import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { UiStringsProvider } from "../ui-strings";
import { MAX_UPLOAD_BYTES } from "./constants";
import { ImageUploadField } from "./image-upload-field";

function makeBinaryFile(bytes: Uint8Array, name: string, type = ""): File {
  return new File([bytes as BlobPart], name, { type });
}

function asciiBytes(text: string): number[] {
  return Array.from(text).map((ch) => ch.charCodeAt(0));
}

function uint32LE(value: number): number[] {
  return [value & 0xff, (value >> 8) & 0xff, (value >> 16) & 0xff, (value >> 24) & 0xff];
}

function validJpegFile(name = "cover.jpg"): File {
  return makeBinaryFile(new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10, 0x4a, 0x46]), name, "image/jpeg");
}

function validPngFile(name = "cover.png"): File {
  return makeBinaryFile(
    new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x00, 0x00, 0x0d]),
    name,
    "image/png",
  );
}

function staticWebpFile(name = "static.webp"): File {
  const payload = new Uint8Array([
    ...asciiBytes("RIFF"),
    ...uint32LE(20),
    ...asciiBytes("WEBP"),
    ...asciiBytes("VP8 "),
    ...uint32LE(8),
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
  ]);
  return makeBinaryFile(payload, name, "image/webp");
}

function animatedWebpWithAnimChunk(name = "banner-dong.webp"): File {
  const payload = new Uint8Array([
    ...asciiBytes("RIFF"),
    ...uint32LE(38),
    ...asciiBytes("WEBP"),
    ...asciiBytes("VP8X"),
    ...uint32LE(10),
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
    ...asciiBytes("ANIM"),
    ...uint32LE(6),
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
  ]);
  return makeBinaryFile(payload, name, "image/webp");
}

function animatedWebpWithVp8xFlag(name = "vp8x-anim.webp"): File {
  const payload = new Uint8Array([
    ...asciiBytes("RIFF"),
    ...uint32LE(22),
    ...asciiBytes("WEBP"),
    ...asciiBytes("VP8X"),
    ...uint32LE(10),
    0x02,
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
    0x00,
  ]);
  return makeBinaryFile(payload, name, "image/webp");
}

function oversizedJpegFile(name = "huge.jpg"): File {
  const file = validJpegFile(name);
  Object.defineProperty(file, "size", { value: MAX_UPLOAD_BYTES + 1 });
  return file;
}

function selectFile(container: HTMLElement, file: File) {
  const input = container.querySelector('input[type="file"]') as HTMLInputElement;
  expect(input).not.toBeNull();
  fireEvent.change(input, { target: { files: [file] } });
}

describe("ImageUploadField (AC-5 / SPEC-A AC-13)", () => {
  it("renders FileDropzone when empty and links hint via aria-describedby", () => {
    const onUpload = vi.fn();
    const { container } = render(
      <UiStringsProvider locale="vi">
        <ImageUploadField label="Ảnh bìa" onUpload={onUpload} />
      </UiStringsProvider>,
    );

    const input = container.querySelector('input[type="file"]') as HTMLInputElement;
    expect(input).not.toBeNull();
    expect(screen.getByText(/Kéo ảnh bìa vào đây/)).toBeInTheDocument();
    expect(screen.getByText(/Ảnh hiện trong khung 16:9/)).toBeInTheDocument();

    const describedBy = input.getAttribute("aria-describedby");
    expect(describedBy).toBeTruthy();
    const hintEl = document.getElementById(describedBy!.split(" ")[0]!);
    expect(hintEl?.textContent).toContain("16:9");
    expect(hintEl?.textContent).toContain("20 MB");
  });

  it("rejects HEIC, GIF, and PDF renamed to .jpg by binary signature without calling onUpload", async () => {
    const onUpload = vi.fn();
    const { container } = render(
      <UiStringsProvider locale="vi">
        <ImageUploadField onUpload={onUpload} />
      </UiStringsProvider>,
    );

    const heic = makeBinaryFile(
      new Uint8Array([0x00, 0x00, 0x00, 0x18, ...asciiBytes("ftypheic")]),
      "IMG_2041.heic",
      "image/heic",
    );
    selectFile(container, heic);
    const heicAlert = await screen.findByRole("alert");
    expect(heicAlert).toHaveTextContent("IMG_2041.heic");
    expect(heicAlert).toHaveTextContent(/JPG, PNG hoặc WEBP/);
    expect(onUpload).not.toHaveBeenCalled();

    const gif = makeBinaryFile(new Uint8Array([...asciiBytes("GIF89a"), 1, 0, 1, 0]), "funny.gif", "image/gif");
    selectFile(container, gif);
    await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent("funny.gif"));
    expect(onUpload).not.toHaveBeenCalled();

    const fakeJpgPdf = makeBinaryFile(
      new Uint8Array([...asciiBytes("%PDF-1.7\n")]),
      "renamed-doc.jpg",
      "image/jpeg",
    );
    selectFile(container, fakeJpgPdf);
    await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent("renamed-doc.jpg"));
    expect(onUpload).not.toHaveBeenCalled();
  });

  it("rejects animated WEBP (ANIM chunk and VP8X animation flag) without calling onUpload", async () => {
    const onUpload = vi.fn();
    const { container } = render(
      <UiStringsProvider locale="vi">
        <ImageUploadField onUpload={onUpload} />
      </UiStringsProvider>,
    );

    selectFile(container, animatedWebpWithAnimChunk("banner-dong.webp"));
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("banner-dong.webp");
    expect(alert).toHaveTextContent(/ảnh động/);
    expect(onUpload).not.toHaveBeenCalled();

    selectFile(container, animatedWebpWithVp8xFlag("vp8x-anim.webp"));
    await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent("vp8x-anim.webp"));
    expect(onUpload).not.toHaveBeenCalled();
  });

  it("rejects files over 20 MiB and keeps existing image intact", async () => {
    const onUpload = vi.fn();
    const onAdjust = vi.fn();
    const { container } = render(
      <UiStringsProvider locale="vi">
        <ImageUploadField
          src="/covers/existing.jpg"
          focus={{ x: 0.8, y: 0.2 }}
          onUpload={onUpload}
          onAdjust={onAdjust}
        />
      </UiStringsProvider>,
    );

    const img = screen.getByRole("img");
    expect(img).toHaveAttribute("src", "/covers/existing.jpg");
    expect(img).toHaveStyle({ objectPosition: "80% 20%" });

    selectFile(container, oversizedJpegFile("anh-bia-goc.jpg"));
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("anh-bia-goc.jpg");
    expect(alert).toHaveTextContent(/20 MB/);
    expect(alert).toHaveTextContent(/Ảnh hiện tại vẫn được giữ nguyên/);
    expect(onUpload).not.toHaveBeenCalled();
    expect(screen.getByRole("img")).toHaveAttribute("src", "/covers/existing.jpg");
  });

  it("accepts valid JPEG, PNG, static WEBP, and files whose dimensions cannot be read in browser", async () => {
    const onUpload = vi.fn();
    const { container } = render(
      <UiStringsProvider locale="vi">
        <ImageUploadField onUpload={onUpload} />
      </UiStringsProvider>,
    );

    const jpg = validJpegFile("unreadable-dims.jpg");
    selectFile(container, jpg);
    await waitFor(() => expect(onUpload).toHaveBeenCalledWith(jpg));
    expect(screen.queryByRole("alert")).toBeNull();

    const png = validPngFile("valid.png");
    selectFile(container, png);
    await waitFor(() => expect(onUpload).toHaveBeenCalledWith(png));

    const webp = staticWebpFile("static.webp");
    selectFile(container, webp);
    await waitFor(() => expect(onUpload).toHaveBeenCalledWith(webp));
  });

  it("supports Adjust, Remove, readOnly mode, and English locale", async () => {
    const onUpload = vi.fn();
    const onAdjust = vi.fn();
    const onRemove = vi.fn();

    const { rerender } = render(
      <UiStringsProvider locale="en">
        <ImageUploadField
          src="/covers/one.jpg"
          focus={{ x: 0.25, y: 0.75 }}
          onUpload={onUpload}
          onAdjust={onAdjust}
          onRemove={onRemove}
        />
      </UiStringsProvider>,
    );

    const adjustBtn = screen.getByRole("button", { name: "Adjust" });
    const removeBtn = screen.getByRole("button", { name: "Remove image" });
    expect(adjustBtn.className).toContain("pointer-coarse:min-h-11");
    await userEvent.click(adjustBtn);
    expect(onAdjust).toHaveBeenCalledTimes(1);
    await userEvent.click(removeBtn);
    expect(onRemove).toHaveBeenCalledTimes(1);

    rerender(
      <UiStringsProvider locale="en">
        <ImageUploadField src="/covers/one.jpg" focus={{ x: 0.25, y: 0.75 }} readOnly onUpload={onUpload} />
      </UiStringsProvider>,
    );

    expect(screen.queryByRole("button", { name: "Adjust" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Remove image" })).toBeNull();
    expect(screen.getByText("Image displays in a 16:9 frame, matching the default image.")).toBeInTheDocument();
  });
});
