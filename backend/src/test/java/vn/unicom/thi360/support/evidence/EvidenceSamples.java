package vn.unicom.thi360.identity;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

final class EvidenceSamples {
    private EvidenceSamples() {}

    static byte[] pngWithMarker(String marker) throws IOException {
        byte[] bytes = png(256),
                payload = ("Fixture\0" + marker).getBytes(StandardCharsets.ISO_8859_1);
        var buffer = new ByteArrayOutputStream();
        buffer.write(bytes, 0, bytes.length - 12);
        var out = new DataOutputStream(buffer);
        byte[] name = "tEXt".getBytes(StandardCharsets.US_ASCII);
        var check = new CRC32();
        check.update(name);
        check.update(payload);
        out.writeInt(payload.length);
        out.write(name);
        out.write(payload);
        out.writeInt((int) check.getValue());
        out.write(bytes, bytes.length - 12, 12);
        return buffer.toByteArray();
    }

    static byte[] png(int length) throws IOException {
        var base = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", base);
        byte[] original = base.toByteArray();
        var out = new ByteArrayOutputStream(length);
        out.write(original, 0, original.length - 12);
        var data = new DataOutputStream(out);
        byte[] payload = new byte[length - original.length - 12];
        byte[] type = "fiLe".getBytes(StandardCharsets.US_ASCII);
        CRC32 crc = new CRC32();
        crc.update(type);
        crc.update(payload);
        data.writeInt(payload.length);
        data.write(type);
        data.write(payload);
        data.writeInt((int) crc.getValue());
        out.write(original, original.length - 12, 12);
        return out.toByteArray();
    }

    static byte[] jpeg() throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 1, BufferedImage.TYPE_INT_RGB), "jpeg", out);
        return out.toByteArray();
    }

    static byte[] pdf() {
        var text = new StringBuilder("%PDF-1.4\n");
        var objects =
                java.util.List.of(
                        "<< /Type /Catalog /Pages 2 0 R >>",
                        "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 16 16] >>");
        var offsets = new java.util.ArrayList<Integer>();
        for (String obj : objects) {
            offsets.add(text.length());
            text.append(offsets.size()).append(" 0 obj\n").append(obj).append("\nendobj\n");
        }
        int xref = text.length();
        text.append("xref\n0 4\n0000000000 65535 f \n");
        for (int off : offsets) text.append(String.format(Locale.ROOT, "%010d 00000 n \n", off));
        return text.append("trailer\n<< /Size 4 /Root 1 0 R >>\nstartxref\n")
                .append(xref)
                .append("\n%%EOF\n")
                .toString()
                .getBytes(StandardCharsets.US_ASCII);
    }
}
