package com.yanxu.android.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.yanxu.android.data.PixelAssetRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.*

/** Generated furniture is UI artwork; it never changes seats, names or meal data. */
internal object DiningFurnitureSprites {
    const val TABLE = "furniture.round_table.v2"
    const val CHAIR = "furniture.chair.v2"
    const val PLATE = "furniture.plate.v2"
    const val CHOPSTICKS = "furniture.chopsticks.v2"
    val keys = listOf(TABLE, CHAIR, PLATE, CHOPSTICKS)
    private val lock = Mutex()
    private var images by mutableStateOf<Map<String, ImageBitmap>>(emptyMap())
    val ready: Boolean get() = images.size == keys.size
    fun image(key: String): ImageBitmap? = if (ready) images[key] else null

    suspend fun load(context: Context) = lock.withLock {
        if (ready) return@withLock
        val decoded = withContext(Dispatchers.IO) {
            keys.mapNotNull { key ->
                try {
                    val path = requireNotNull(PixelAssetRegistry.path(key))
                    val options = BitmapFactory.Options().apply {
                        inScaled = false
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    context.assets.open(path).use { stream -> BitmapFactory.decodeStream(stream, null, options) }
                        ?.takeIf { it.width in 1..2048 && it.height in 1..2048 }
                        ?.let { key to subjectBounds(it).asImageBitmap() }
                } catch (_: IOException) {
                    Log.w("DiningFurniture", "Cannot load $key")
                    null
                } catch (_: IllegalArgumentException) {
                    Log.w("DiningFurniture", "Invalid sprite $key")
                    null
                }
            }.toMap()
        }
        // Publish the matching set together, without mixing old and new furniture during load.
        if (decoded.size == keys.size) images = decoded
    }

    /** Rendering bounds ignore faint export pixels; the original generated PNG/alpha is retained. */
    private fun subjectBounds(bitmap: Bitmap): Bitmap {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        var left = bitmap.width; var top = bitmap.height; var right = -1; var bottom = -1
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
            if ((pixels[y * bitmap.width + x] ushr 24) >= 224) {
                left = min(left, x); top = min(top, y); right = max(right, x); bottom = max(bottom, y)
            }
        }
        if (right < left) return bitmap
        left = max(0, left - 2); top = max(0, top - 2)
        right = min(bitmap.width - 1, right + 2); bottom = min(bitmap.height - 1, bottom + 2)
        return Bitmap.createBitmap(bitmap, left, top, right - left + 1, bottom - top + 1)
    }
}

@Composable
internal fun PrepareDiningFurniture() {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(context) { DiningFurnitureSprites.load(context) }
}

/** Integer destinations and nearest-neighbour sampling keep the source pixel contours sharp. */
private fun DrawScope.furnitureImage(key: String, left: Float, top: Float, width: Float, height: Float) {
    val image = DiningFurnitureSprites.image(key) ?: return
    val scale = min(width / image.width, height / image.height)
    val w = (image.width * scale).roundToInt().coerceAtLeast(1)
    val h = (image.height * scale).roundToInt().coerceAtLeast(1)
    drawImage(image, srcOffset = IntOffset.Zero, srcSize = IntSize(image.width, image.height),
        dstOffset = IntOffset((left + (width - w) / 2).roundToInt(), (top + (height - h) / 2).roundToInt()),
        dstSize = IntSize(w, h), filterQuality = FilterQuality.None)
}

internal fun DrawScope.drawPixelDiningChair(center: Offset, width: Float) {
    if (!DiningFurnitureSprites.ready) {
        drawLegacyDiningChair(center, width)
        return
    }
    val u = width / 72f
    furnitureImage(DiningFurnitureSprites.CHAIR, center.x - width / 2, center.y - 21 * u, width, 50 * u)
}

internal fun DrawScope.drawPixelDiningTable(center: Offset, radius: Float, people: Int) {
    if (!DiningFurnitureSprites.ready) {
        drawLegacyDiningTable(center, radius, people)
        return
    }
    furnitureImage(DiningFurnitureSprites.TABLE, center.x - radius, center.y - radius, radius * 2, radius * 2)
    val u = radius / 128f
    val angles = if (people == 2) listOf(PI, 0.0) else List(people) { -PI / 2 + 2 * PI * it / people }
    angles.forEach { angle ->
        val plate = Offset(center.x + cos(angle).toFloat() * radius * .68f,
            center.y + sin(angle).toFloat() * radius * .68f)
        furnitureImage(DiningFurnitureSprites.PLATE, plate.x - 22.4f * u, plate.y - 22.4f * u, 44.8f * u, 44.8f * u)
        furnitureImage(DiningFurnitureSprites.CHOPSTICKS, plate.x + 26 * u, plate.y - 19 * u, 12 * u, 38 * u)
    }
}
