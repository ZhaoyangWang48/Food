package com.yanxu.android.ui.records

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ColorSpace
import android.media.ExifInterface
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class MealPhotoFormatTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun checkUpload(width: Int, height: Int, write: (File) -> Unit, checkPixels: (Bitmap) -> Unit = {}) {
        val source = File.createTempFile("album-test-", ".image", instrumentation.targetContext.cacheDir)
        val upload = File(source.parentFile, "upload-${source.name}.jpg")
        try {
            write(source)
            prepareCapture(source, upload).recycle()
            assertTrue(upload.length() in 1L..2L * 1024 * 1024)
            val exif = ExifInterface(upload.path)
            assertNull(exif.getAttribute(ExifInterface.TAG_MAKE))
            // Bitmap.compress encodes upright pixels without copying the camera's EXIF block.
            // The platform reader can report an absent orientation as UNDEFINED (0).
            val orientation = exif.getAttribute(ExifInterface.TAG_ORIENTATION)
            assertTrue("Encoded JPEG still requests a rotation or reflection: $orientation",
                orientation == null || orientation == ExifInterface.ORIENTATION_UNDEFINED.toString() ||
                    orientation == ExifInterface.ORIENTATION_NORMAL.toString())
            val options = BitmapFactory.Options()
            val bitmap = requireNotNull(BitmapFactory.decodeFile(upload.path, options))
            try {
                assertEquals("image/jpeg", options.outMimeType)
                assertEquals(width, bitmap.width)
                assertEquals(height, bitmap.height)
                assertEquals(true, bitmap.colorSpace?.isSrgb)
                checkPixels(bitmap)
            } finally { bitmap.recycle() }
        } finally {
            source.delete()
            upload.delete()
        }
    }

    @Test fun cameraHeicKeepsItsGrayscalePanelsWhenConvertedToJpeg() {
        assumeTrue(Build.VERSION.SDK_INT >= 28)
        checkUpload(64, 48, { file ->
            instrumentation.context.assets.open("capture-grayscale.heic").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
        }) {
            assertTrue(Color.red(it.getPixel(12, 24)) < 80)
            assertTrue(Color.red(it.getPixel(50, 24)) > 190)
        }
    }

    @Suppress("DEPRECATION")
    @Test fun webpAndDisplayP3AlbumPhotosBecomeStandardSrgbJpegs() {
        for (format in listOf(Bitmap.CompressFormat.WEBP, Bitmap.CompressFormat.PNG)) {
            checkUpload(1600, 800, { source ->
                val bitmap = Bitmap.createBitmap(2000, 1000, Bitmap.Config.ARGB_8888, false,
                    ColorSpace.get(ColorSpace.Named.DISPLAY_P3))
                try {
                    bitmap.eraseColor(Color.RED)
                    source.outputStream().use { assertTrue(bitmap.compress(format, 92, it)) }
                } finally { bitmap.recycle() }
            }) { assertTrue(Color.red(it.getPixel(800, 400)) > 220) }
        }
    }

    @Test fun rotatedJpegAppliesOrientationExactlyOnceAndClearsSourceMetadata() {
        checkUpload(48, 64, { source ->
            val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
            try {
                val canvas = android.graphics.Canvas(bitmap)
                canvas.drawColor(Color.RED)
                canvas.drawRect(32f, 0f, 64f, 48f, android.graphics.Paint().apply { color = Color.BLUE })
                source.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            } finally { bitmap.recycle() }
            ExifInterface(source.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                setAttribute(ExifInterface.TAG_MAKE, "private-test-camera")
                saveAttributes()
            }
        }) {
            val top = it.getPixel(24, 12)
            val bottom = it.getPixel(24, 52)
            assertTrue("Red sensor-left panel must be on top", Color.red(top) > 210 && Color.blue(top) < 50)
            assertTrue("Blue sensor-right panel must be below", Color.blue(bottom) > 210 && Color.red(bottom) < 50)
        }
    }
}
