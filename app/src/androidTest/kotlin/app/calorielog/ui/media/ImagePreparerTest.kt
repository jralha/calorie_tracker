package app.calorielog.ui.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Needs a phone or emulator: the real Android image decoder is what is being tested. */
@RunWith(AndroidJUnit4::class)
class ImagePreparerTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun file(name: String): File = File(File(context.cacheDir, "camera").apply { mkdirs() }, name)

    private fun uri(file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    private fun photo(name: String, width: Int, height: Int, format: Bitmap.CompressFormat): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        return file(name).apply { outputStream().use { bitmap.compress(format, 90, it) } }
    }

    private fun sizeOf(jpeg: ByteArray?): Pair<Int, Int> {
        assertNotNull("the photo was dropped", jpeg)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg!!.size, options)
        assertEquals("image/jpeg", options.outMimeType)
        return options.outWidth to options.outHeight
    }

    @Test
    fun aSmallPhotoKeepsItsSize() {
        val source = photo("small.jpg", 640, 480, Bitmap.CompressFormat.JPEG)

        assertEquals(640 to 480, sizeOf(ImagePreparer.toJpeg(context, uri(source))))
    }

    @Test
    fun aLargePhotoIsScaledDown() {
        val source = photo("large.png", 4000, 3000, Bitmap.CompressFormat.PNG)

        assertEquals(1536 to 1152, sizeOf(ImagePreparer.toJpeg(context, uri(source))))
    }

    @Test
    fun aSidewaysCameraPhotoIsTurnedUpright() {
        val source = photo("sideways.jpg", 800, 600, Bitmap.CompressFormat.JPEG)
        ExifInterface(source.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }

        assertEquals(600 to 800, sizeOf(ImagePreparer.toJpeg(context, uri(source))))
    }

    @Test
    fun aFileThatIsNotAPictureIsRejected() {
        val source = file("notes.jpg").apply { writeText("not a picture") }

        assertNull(ImagePreparer.toJpeg(context, uri(source)))
    }

    @Test
    fun aFileThatIsMissingIsRejected() {
        val missing = uri(file("gone.jpg").apply { delete() })

        assertNull(runCatching { ImagePreparer.toJpeg(context, missing) }.getOrNull())
    }
}
