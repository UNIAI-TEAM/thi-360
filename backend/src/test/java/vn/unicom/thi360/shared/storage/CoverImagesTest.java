package vn.unicom.thi360.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class CoverImagesTest {

    @Test
    void acceptsSmallImage479() throws IOException {
        byte[] png = rgbPng(479, 479);
        CoverImages.StoredCover stored = assertDoesNotThrow(() -> CoverImages.normalize(png));
        assertThat(stored.width()).isEqualTo(479);
        assertThat(stored.height()).isEqualTo(479);
    }

    private static byte[] rgbPng(int width, int height) throws IOException {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThat(ImageIO.write(img, "png", out)).isTrue();
        return out.toByteArray();
    }
}
