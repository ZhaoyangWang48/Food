package com.yanxu.android.ui.records

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.annotation.RequiresApi
import java.io.IOException
import java.io.InputStream
import kotlin.math.roundToInt

@RequiresApi(28)
internal fun decodeMealPhoto(source: ImageDecoder.Source, edge: Int): Bitmap =
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val scale = minOf(1.0, edge.toDouble() / maxOf(info.size.width, info.size.height))
        decoder.setTargetSize(
            (info.size.width * scale).roundToInt().coerceAtLeast(1),
            (info.size.height * scale).roundToInt().coerceAtLeast(1),
        )
        // Canvas export needs software pixels. ImageDecoder also applies the stored orientation.
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
    }

internal fun decodeLegacyMealPhoto(edge: Int, open: () -> InputStream): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open().use { BitmapFactory.decodeStream(it, null, bounds) }
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "所选照片格式无法识别，请重新选择" }
    val longest = maxOf(bounds.outWidth, bounds.outHeight)
    val scale = minOf(1.0, edge.toDouble() / longest)
    val width = (bounds.outWidth * scale).roundToInt().coerceAtLeast(1)
    val height = (bounds.outHeight * scale).roundToInt().coerceAtLeast(1)
    val orientation = try {
        open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
    } catch (_: IOException) {
        ExifInterface.ORIENTATION_NORMAL
    }
    var sample = 1
    while (longest / (sample * 2L) >= edge ||
        (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > 4_194_304L) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
    }
    val raw = open().use { BitmapFactory.decodeStream(it, null, options) } ?: error("无法解码照片，请重新选择")
    val rotation = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSVERSE -> 90f
        ExifInterface.ORIENTATION_ROTATE_180, ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180f
        ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSPOSE -> 270f
        else -> 0f
    }
    val flip = orientation == ExifInterface.ORIENTATION_FLIP_HORIZONTAL || orientation == ExifInterface.ORIENTATION_FLIP_VERTICAL ||
        orientation == ExifInterface.ORIENTATION_TRANSPOSE || orientation == ExifInterface.ORIENTATION_TRANSVERSE
    val matrix = Matrix().apply {
        setScale((if (flip) -width else width).toFloat() / raw.width, height.toFloat() / raw.height)
        postRotate(rotation)
    }
    if (matrix.isIdentity) return raw
    return try {
        Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    } finally {
        raw.recycle()
    }
}
