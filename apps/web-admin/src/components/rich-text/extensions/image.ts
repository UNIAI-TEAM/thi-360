import { annotateImageElement } from "@thi360/ui/rich-text";
import { Image } from "@tiptap/extension-image";

const SYNCED_ATTRS = [
  ["src", "src"],
  ["alt", "alt"],
  ["title", "title"],
  ["width", "width"],
  ["height", "height"],
  ["dataAssetId", "data-asset-id"],
] as const;

/** Ảnh trong nội dung: `img` thường của TipTap cộng `data-asset-id` (backend viết lại `src` từ id). */
export const RichTextImage = Image.extend({
  addAttributes() {
    return {
      ...this.parent?.(),
      dataAssetId: {
        default: null,
        parseHTML: (element: HTMLElement) => element.getAttribute("data-asset-id"),
        renderHTML: (attributes: Record<string, unknown>) =>
          attributes.dataAssetId ? { "data-asset-id": attributes.dataAssetId as string } : {},
      },
    };
  },

  addNodeView() {
    return ({ node, HTMLAttributes }) => {
      const dom = document.createElement("img");
      for (const [key, value] of Object.entries(HTMLAttributes)) {
        if (value != null && value !== false) dom.setAttribute(key, String(value));
      }
      let stop = annotateImageElement(dom);
      return {
        dom,
        update(updatedNode) {
          if (updatedNode.type !== node.type) return false;
          const prevSrc = dom.getAttribute("src") ?? "";
          for (const [prop, attr] of SYNCED_ATTRS) {
            const val = updatedNode.attrs[prop];
            if (val != null && val !== false) dom.setAttribute(attr, String(val));
            else dom.removeAttribute(attr);
          }
          if ((dom.getAttribute("src") ?? "") !== prevSrc) {
            stop();
            stop = annotateImageElement(dom);
          }
          return true;
        },
        ignoreMutation(mutation) {
          return mutation.type === "attributes" && mutation.attributeName === "data-ink";
        },
        destroy() {
          stop();
        },
      };
    };
  },
});
