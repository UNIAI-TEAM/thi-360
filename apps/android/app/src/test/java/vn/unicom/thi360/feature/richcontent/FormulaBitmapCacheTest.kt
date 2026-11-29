package vn.unicom.thi360.feature.richcontent

import android.app.Application
import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vn.unicom.thi360.feature.richcontent.formula.FormulaBitmapCache

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FormulaBitmapCacheTest {

    private fun bitmap(): Bitmap = Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888)

    @Test
    fun boundsRetainedBitmapsByAllocatedBytesAndEvictsLeastRecentlyUsed() {
        val bytesPerBitmap = bitmap().allocationByteCount
        val cache = FormulaBitmapCache<String>(maxBytes = bytesPerBitmap * 3)

        repeat(5) { cache.put("f$it", bitmap()) }

        assertEquals(bytesPerBitmap * 3, cache.sizeBytes)
        assertNull(cache.get("f0"))
        assertNull(cache.get("f1"))
        assertNotNull(cache.get("f4"))

        cache.get("f2")
        cache.put("f5", bitmap())
        assertNotNull(cache.get("f2"))
        assertNull(cache.get("f3"))
        assertEquals(bytesPerBitmap * 3, cache.sizeBytes)
    }

    @Test
    fun bitmapLargerThanBudgetIsNotRetained() {
        val cache = FormulaBitmapCache<String>(maxBytes = bitmap().allocationByteCount - 1)

        cache.put("big", bitmap())

        assertNull(cache.get("big"))
        assertEquals(0, cache.sizeBytes)
    }

    @Test
    fun trimMemoryEvictsEveryRetainedBitmap() {
        val cache = FormulaBitmapCache<String>(maxBytes = FormulaBitmapCache.DEFAULT_MAX_BYTES)
        cache.put("a", bitmap())
        cache.put("b", bitmap())
        assertEquals(bitmap().allocationByteCount * 2, cache.sizeBytes)

        cache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)

        assertEquals(0, cache.sizeBytes)
        assertNull(cache.get("a"))
        assertNull(cache.get("b"))
    }

    @Test
    fun processCacheIsOneInstanceWithTheDefaultByteBudget() {
        val app = ApplicationProvider.getApplicationContext<Application>()

        assertSame(FormulaBitmapCache.process(app), FormulaBitmapCache.process(app))
        assertEquals(24 * 1024 * 1024, FormulaBitmapCache.DEFAULT_MAX_BYTES)
    }
}
