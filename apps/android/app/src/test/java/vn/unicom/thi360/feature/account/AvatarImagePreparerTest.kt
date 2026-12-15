package vn.unicom.thi360.feature.account

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.Deflater
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AvatarImagePreparerTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    @Config(sdk = [26])
    fun normalImagePreparesSuccessfullyOnApi26() = runBlocking {
        assertEquals(Build.VERSION_CODES.O, Build.VERSION.SDK_INT)
        val file = File.createTempFile("avatar_api26_", ".jpg", context.cacheDir)
        try {
            file.writeBytes(createTexturedJpegBytes(width = 320, height = 240, twoTone = false))
            val result = AndroidAvatarImagePreparer(context.contentResolver).prepare(Uri.fromFile(file))
            assertTrue("Expected Prepared on API 26, got $result", result is AvatarPrepareResult.Prepared)
            val prepared = (result as AvatarPrepareResult.Prepared).avatar
            assertEquals("image/jpeg", prepared.mimeType)
            assertTrue(prepared.bytes.size in 1..AndroidAvatarImagePreparer.MAX_BYTES)
            val decoded = BitmapFactory.decodeByteArray(prepared.bytes, 0, prepared.bytes.size)
            try {
                assertEquals(320, decoded.width)
                assertEquals(240, decoded.height)
            } finally {
                decoded.recycle()
            }
        } finally {
            file.delete()
        }
    }

    @Test
    @Config(sdk = [27])
    fun normalImagePreparesSuccessfullyOnApi27() = runBlocking {
        assertEquals(Build.VERSION_CODES.O_MR1, Build.VERSION.SDK_INT)
        val file = File.createTempFile("avatar_api27_", ".png", context.cacheDir)
        try {
            file.writeBytes(createSolidPngBytes(width = 200, height = 150))
            val result = AndroidAvatarImagePreparer(context.contentResolver).prepare(Uri.fromFile(file))
            assertTrue("Expected Prepared on API 27, got $result", result is AvatarPrepareResult.Prepared)
            val prepared = (result as AvatarPrepareResult.Prepared).avatar
            assertEquals("image/jpeg", prepared.mimeType)
            val decoded = BitmapFactory.decodeByteArray(prepared.bytes, 0, prepared.bytes.size)
            try {
                assertEquals(200, decoded.width)
                assertEquals(150, decoded.height)
            } finally {
                decoded.recycle()
            }
        } finally {
            file.delete()
        }
    }

    @Test
    @Config(sdk = [26])
    fun exifRotatedJpegIsNormalizedToUprightOrientationOnApi26() = runBlocking {
        val file = File.createTempFile("avatar_exif_api26_", ".jpg", context.cacheDir)
        try {
            val baseJpeg = createTexturedJpegBytes(width = 320, height = 160, twoTone = true)
            val rotatedJpeg = withExifOrientation(baseJpeg, ExifInterface.ORIENTATION_ROTATE_90)
            assertTrue("Test JPEG must exceed 5000 bytes for API 26 ExifInterface", rotatedJpeg.size > 5_000)
            file.writeBytes(rotatedJpeg)

            val result = AndroidAvatarImagePreparer(context.contentResolver).prepare(Uri.fromFile(file))
            assertTrue("Expected Prepared for EXIF rotated JPEG on API 26, got $result", result is AvatarPrepareResult.Prepared)
            val prepared = (result as AvatarPrepareResult.Prepared).avatar
            val decoded = BitmapFactory.decodeByteArray(prepared.bytes, 0, prepared.bytes.size)
            try {
                assertEquals("Rotated 320x160 must become width 160", 160, decoded.width)
                assertEquals("Rotated 320x160 must become height 320", 320, decoded.height)
                val topPixel = decoded.getPixel(80, 40)
                val bottomPixel = decoded.getPixel(80, 280)
                assertTrue("Left blue half must rotate to top half", Color.blue(topPixel) > Color.red(topPixel))
                assertTrue("Right red half must rotate to bottom half", Color.red(bottomPixel) > Color.blue(bottomPixel))
            } finally {
                decoded.recycle()
            }
        } finally {
            file.delete()
        }
    }

    @Test
    @Config(sdk = [26])
    fun largePngDownscalesToMaxDimensionOnApi26() = runBlocking {
        val file = File.createTempFile("avatar_large_api26_", ".png", context.cacheDir)
        try {
            file.writeBytes(createSolidPngBytes(width = 5000, height = 3000))
            val result = AndroidAvatarImagePreparer(context.contentResolver).prepare(Uri.fromFile(file))
            assertTrue("Expected Prepared for large PNG on API 26, got $result", result is AvatarPrepareResult.Prepared)
            val prepared = (result as AvatarPrepareResult.Prepared).avatar
            assertEquals("image/jpeg", prepared.mimeType)
            assertTrue(
                "Output bytes ${prepared.bytes.size} exceeded MAX_BYTES",
                prepared.bytes.size <= AndroidAvatarImagePreparer.MAX_BYTES,
            )
            val decoded = BitmapFactory.decodeByteArray(prepared.bytes, 0, prepared.bytes.size)
            try {
                assertTrue("Decoded width ${decoded.width} exceeded MAX_DIMENSION_PX", decoded.width <= AndroidAvatarImagePreparer.MAX_DIMENSION_PX)
                assertTrue("Decoded height ${decoded.height} exceeded MAX_DIMENSION_PX", decoded.height <= AndroidAvatarImagePreparer.MAX_DIMENSION_PX)
                assertEquals(AndroidAvatarImagePreparer.MAX_DIMENSION_PX, maxOf(decoded.width, decoded.height))
            } finally {
                decoded.recycle()
            }
        } finally {
            file.delete()
        }
    }

    @Test
    @Config(sdk = [26])
    fun unopenableAndCorruptInputsReturnUnreadableOnApi26() = runBlocking {
        val preparer = AndroidAvatarImagePreparer(context.contentResolver)
        val missing = File(context.cacheDir, "does_not_exist_avatar_api26.png")
        assertEquals(AvatarPrepareResult.Unreadable, preparer.prepare(Uri.fromFile(missing)))

        val corrupt = File.createTempFile("avatar_corrupt_api26_", ".png", context.cacheDir)
        try {
            corrupt.writeBytes("not-an-image".toByteArray())
            assertEquals(AvatarPrepareResult.Unreadable, preparer.prepare(Uri.fromFile(corrupt)))
        } finally {
            corrupt.delete()
        }
    }

    private fun createTexturedJpegBytes(width: Int, height: Int, twoTone: Boolean): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val noise = ((x * 73 + y * 137 + x * y * 17) and 0x3F)
                val rgb = if (!twoTone || x < width / 2) {
                    val r = noise / 2
                    val g = noise
                    val b = 200 + (noise % 56)
                    (r shl 16) or (g shl 8) or b
                } else {
                    val r = 200 + (noise % 56)
                    val g = noise
                    val b = noise / 2
                    (r shl 16) or (g shl 8) or b
                }
                image.setRGB(x, y, rgb)
            }
        }
        return ByteArrayOutputStream().use { out ->
            ImageIO.write(image, "jpg", out)
            out.toByteArray()
        }
    }

    private fun withExifOrientation(jpegBytes: ByteArray, orientation: Int): ByteArray {
        require(jpegBytes.size > 2 && jpegBytes[0] == 0xFF.toByte() && jpegBytes[1] == 0xD8.toByte())
        val out = ByteArrayOutputStream(jpegBytes.size + 36)
        DataOutputStream(out).use { dos ->
            dos.write(jpegBytes, 0, 2)
            dos.writeShort(0xFFE1)
            dos.writeShort(34)
            dos.write("Exif\u0000\u0000".toByteArray(Charsets.US_ASCII))
            dos.write("MM".toByteArray(Charsets.US_ASCII))
            dos.writeShort(0x002A)
            dos.writeInt(8)
            dos.writeShort(1)
            dos.writeShort(0x0112)
            dos.writeShort(3)
            dos.writeInt(1)
            dos.writeShort(orientation)
            dos.writeShort(0)
            dos.writeInt(0)
            dos.write(jpegBytes, 2, jpegBytes.size - 2)
        }
        return out.toByteArray()
    }

    private fun createSolidPngBytes(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val dos = DataOutputStream(out)
        dos.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))

        val ihdr = ByteArrayOutputStream().apply {
            DataOutputStream(this).apply {
                writeInt(width)
                writeInt(height)
                writeByte(8)
                writeByte(0)
                writeByte(0)
                writeByte(0)
                writeByte(0)
            }
        }.toByteArray()
        writePngChunk(dos, "IHDR", ihdr)

        val deflater = Deflater(Deflater.BEST_SPEED)
        val compressed = ByteArrayOutputStream()
        val row = ByteArray(width + 1)
        val buf = ByteArray(8192)
        for (y in 0 until height) {
            deflater.setInput(row)
            while (!deflater.needsInput()) {
                val n = deflater.deflate(buf)
                if (n > 0) compressed.write(buf, 0, n)
            }
        }
        deflater.finish()
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) compressed.write(buf, 0, n)
        }
        deflater.end()
        writePngChunk(dos, "IDAT", compressed.toByteArray())
        writePngChunk(dos, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun writePngChunk(dos: DataOutputStream, type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        dos.writeInt(data.size)
        dos.write(typeBytes)
        dos.write(data)
        val crc = CRC32().apply {
            update(typeBytes)
            update(data)
        }
        dos.writeInt(crc.value.toInt())
    }
}
