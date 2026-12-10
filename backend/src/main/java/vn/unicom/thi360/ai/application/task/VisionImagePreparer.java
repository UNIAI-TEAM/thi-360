package vn.unicom.thi360.ai.application.task;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

public final class VisionImagePreparer {

    private static final int MIN_VISIBLE_ALPHA = 26;
    private static final double DARK_LUMINANCE_THRESHOLD = 0.5;
    private static final double DARK_INK_RATIO = 0.85;
    private static final double LIGHT_INK_RATIO = 0.15;
    private static final Color NEUTRAL_GRAY = new Color(0x80, 0x80, 0x80);

    public record PreparedImage(byte[] bytes, String mime) {}

    private VisionImagePreparer() {}

    public static PreparedImage prepare(byte[] bytes, String mime) {
        if (bytes == null || bytes.length == 0) {
            return new PreparedImage(bytes, mime);
        }
        try {
            BufferedImage source = ImageIO.read(new ByteArrayInputStream(bytes));
            if (source == null || source.getWidth() <= 0 || source.getHeight() <= 0
                    || !source.getColorModel().hasAlpha()) {
                return new PreparedImage(bytes, mime);
            }

            int width = source.getWidth();
            int height = source.getHeight();
            int[] row = new int[width];
            boolean hasTransparentPixel = false;
            long totalWeight = 0L;
            long darkWeight = 0L;

            for (int y = 0; y < height; y++) {
                source.getRGB(0, y, width, 1, row, 0, width);
                for (int argb : row) {
                    int alpha = (argb >>> 24) & 0xFF;
                    if (alpha < 255) {
                        hasTransparentPixel = true;
                    }
                    if (alpha < MIN_VISIBLE_ALPHA) {
                        continue;
                    }
                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;
                    double luminance = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0;
                    totalWeight += alpha;
                    if (luminance < DARK_LUMINANCE_THRESHOLD) {
                        darkWeight += alpha;
                    }
                }
            }

            if (!hasTransparentPixel || totalWeight == 0L) {
                return new PreparedImage(bytes, mime);
            }

            double darkRatio = (double) darkWeight / (double) totalWeight;
            Color background = chooseBackground(darkRatio);

            BufferedImage flattened = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = flattened.createGraphics();
            try {
                g.setColor(background);
                g.fillRect(0, 0, width, height);
                g.drawImage(source, 0, 0, null);
            } finally {
                g.dispose();
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(flattened, "png", out) || out.size() == 0) {
                return new PreparedImage(bytes, mime);
            }
            return new PreparedImage(out.toByteArray(), "image/png");
        } catch (IOException | RuntimeException ex) {
            return new PreparedImage(bytes, mime);
        }
    }

    private static Color chooseBackground(double darkRatio) {
        if (darkRatio >= DARK_INK_RATIO) {
            return Color.WHITE;
        }
        if (darkRatio <= LIGHT_INK_RATIO) {
            return Color.BLACK;
        }
        return NEUTRAL_GRAY;
    }
}
