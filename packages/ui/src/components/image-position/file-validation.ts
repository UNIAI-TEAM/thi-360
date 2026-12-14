import { MAX_UPLOAD_BYTES } from "./constants";

export type ImageFormat = "jpeg" | "png" | "webp";
export type ImageUploadErrorCode = "empty" | "tooLarge" | "unsupportedType" | "animated";

export type ImageFileInspectionResult =
  | { ok: true; format: ImageFormat }
  | { ok: false; code: ImageUploadErrorCode; fileName: string; fileSize: number };

const INITIAL_READ_BYTES = 65_536;
const MAX_RIFF_CHUNKS = 64;
const WEBP_VP8X_ANIMATION_FLAG = 0x02;

function isJpegSignature(bytes: Uint8Array): boolean {
  return bytes.length >= 3 && bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff;
}

function isPngSignature(bytes: Uint8Array): boolean {
  return (
    bytes.length >= 8 &&
    bytes[0] === 0x89 &&
    bytes[1] === 0x50 &&
    bytes[2] === 0x4e &&
    bytes[3] === 0x47 &&
    bytes[4] === 0x0d &&
    bytes[5] === 0x0a &&
    bytes[6] === 0x1a &&
    bytes[7] === 0x0a
  );
}

function isWebpSignature(bytes: Uint8Array): boolean {
  return (
    bytes.length >= 12 &&
    bytes[0] === 0x52 &&
    bytes[1] === 0x49 &&
    bytes[2] === 0x46 &&
    bytes[3] === 0x46 &&
    bytes[8] === 0x57 &&
    bytes[9] === 0x45 &&
    bytes[10] === 0x42 &&
    bytes[11] === 0x50
  );
}

function readFourCC(bytes: Uint8Array, offset: number): string {
  return String.fromCharCode(
    bytes[offset] ?? 0,
    bytes[offset + 1] ?? 0,
    bytes[offset + 2] ?? 0,
    bytes[offset + 3] ?? 0,
  );
}

function readUint32LE(bytes: Uint8Array, offset: number): number {
  return (
    ((bytes[offset] ?? 0) |
      ((bytes[offset + 1] ?? 0) << 8) |
      ((bytes[offset + 2] ?? 0) << 16) |
      ((bytes[offset + 3] ?? 0) << 24)) >>>
    0
  );
}

type SliceableBlob = Pick<Blob, "size" | "slice">;

async function readSlice(file: SliceableBlob, start: number, end: number): Promise<Uint8Array> {
  const slice = file.slice(start, end);
  if (typeof slice.arrayBuffer === "function") {
    return new Uint8Array(await slice.arrayBuffer());
  }
  return new Uint8Array(await new Response(slice).arrayBuffer());
}

async function isAnimatedWebp(file: SliceableBlob, head: Uint8Array): Promise<boolean> {
  let offset = 12;
  for (let chunkIndex = 0; chunkIndex < MAX_RIFF_CHUNKS && offset + 8 <= file.size; chunkIndex += 1) {
    let header: Uint8Array;
    let headerBase: number;
    if (offset + 12 <= head.length) {
      header = head;
      headerBase = offset;
    } else {
      header = await readSlice(file, offset, Math.min(file.size, offset + 12));
      if (header.length < 8) return false;
      headerBase = 0;
    }

    const fourCC = readFourCC(header, headerBase);
    const chunkSize = readUint32LE(header, headerBase + 4);

    if (fourCC === "ANIM" || fourCC === "ANMF") {
      return true;
    }
    if (fourCC === "VP8X" && chunkSize >= 1) {
      const flagsByte =
        headerBase + 8 < header.length
          ? (header[headerBase + 8] ?? 0)
          : ((await readSlice(file, offset + 8, offset + 9))[0] ?? 0);
      if ((flagsByte & WEBP_VP8X_ANIMATION_FLAG) !== 0) {
        return true;
      }
    }

    const paddedSize = chunkSize + (chunkSize & 1);
    const nextOffset = offset + 8 + paddedSize;
    if (nextOffset <= offset) return false;
    offset = nextOffset;
  }
  return false;
}

export async function inspectImageFile(
  file: Pick<File, "name" | "size" | "slice">,
  maxBytes = MAX_UPLOAD_BYTES,
): Promise<ImageFileInspectionResult> {
  if (file.size === 0) {
    return { ok: false, code: "empty", fileName: file.name, fileSize: file.size };
  }
  if (file.size > maxBytes) {
    return { ok: false, code: "tooLarge", fileName: file.name, fileSize: file.size };
  }

  const head = await readSlice(file, 0, Math.min(file.size, INITIAL_READ_BYTES));
  if (isJpegSignature(head)) {
    return { ok: true, format: "jpeg" };
  }
  if (isPngSignature(head)) {
    return { ok: true, format: "png" };
  }
  if (isWebpSignature(head)) {
    if (await isAnimatedWebp(file, head)) {
      return { ok: false, code: "animated", fileName: file.name, fileSize: file.size };
    }
    return { ok: true, format: "webp" };
  }

  return { ok: false, code: "unsupportedType", fileName: file.name, fileSize: file.size };
}
