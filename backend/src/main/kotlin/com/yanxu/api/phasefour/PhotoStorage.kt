package com.yanxu.api.phasefour

import com.yanxu.api.ops.WorkspaceRequestContext
import com.yanxu.api.phasetwo.MealService
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.event.EventListener
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.CreateBucketRequest
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.HeadBucketRequest
import software.amazon.awssdk.services.s3.model.PutObjectRequest
import software.amazon.awssdk.services.s3.model.S3Exception
import software.amazon.awssdk.core.sync.RequestBody
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigDecimal
import java.net.URI
import java.security.MessageDigest
import java.sql.ResultSet
import java.sql.Statement
import java.time.Instant
import java.util.UUID
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.MemoryCacheImageInputStream
import javax.imageio.stream.MemoryCacheImageOutputStream
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val THUMBNAIL_EDGE = 256
private const val THUMBNAIL_CACHE_ENTRIES = 128
private const val MAX_PHOTO_BYTES = 8 * 1024 * 1024
private const val MAX_SOURCE_EDGE = 8192
private const val MAX_SOURCE_PIXELS = 50_000_000L
private const val MAX_STORED_EDGE = 4096
private const val MAX_STORED_PIXELS = 12_000_000L

interface PrivatePhotoStore {
    fun put(key: String, bytes: ByteArray, mimeType: String)
    fun get(key: String): ByteArray
    fun delete(key: String)
}

@Configuration
@ConditionalOnProperty(name = ["yanxu.storage.enabled"], havingValue = "true")
class PhotoStorageConfig {
    @Bean
    fun photoStore(
        @Value("\${yanxu.storage.endpoint}") endpoint: String,
        @Value("\${yanxu.storage.bucket}") bucket: String,
        @Value("\${yanxu.storage.access-key}") accessKey: String,
        @Value("\${yanxu.storage.secret-key}") secretKey: String,
    ): PrivatePhotoStore {
        require(accessKey.isNotBlank() && secretKey.isNotBlank()) { "照片存储已启用，但缺少本地 S3 凭据" }
        val client = S3Client.builder().endpointOverride(URI.create(endpoint)).region(Region.US_EAST_1)
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
            .forcePathStyle(true).build()
        return S3PrivatePhotoStore(client, bucket)
    }
}

private class S3PrivatePhotoStore(private val client: S3Client, private val bucket: String) : PrivatePhotoStore {
    private var bucketReady = false

    @Synchronized
    private fun ensureBucket() {
        if (bucketReady) return
        try {
            client.headBucket(HeadBucketRequest.builder().bucket(bucket).build())
        } catch (error: S3Exception) {
            if (error.statusCode() != 404) throw error
            client.createBucket(CreateBucketRequest.builder().bucket(bucket).build())
        }
        bucketReady = true
    }

    override fun put(key: String, bytes: ByteArray, mimeType: String) {
        ensureBucket()
        client.putObject(PutObjectRequest.builder().bucket(bucket).key(key).contentType(mimeType).build(), RequestBody.fromBytes(bytes))
    }

    override fun get(key: String): ByteArray = client.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(key).build()).asByteArray()

    override fun delete(key: String) {
        client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build())
    }
}

data class PhotoFoodSummary(val recipeId: Long, val recipeName: String, val consumedServings: BigDecimal)
data class PhotoView(
    val id: Long, val mealId: Long, val mimeType: String, val byteSize: Int, val sha256: String, val status: String,
    val createdAt: Instant, val analysisStatus: String, val foodEntry: PhotoFoodSummary?,
)

@RestController
@RequestMapping("/api/v1/meals/{mealId}/photos")
@ConditionalOnProperty(name = ["yanxu.storage.enabled"], havingValue = "true")
class PhotoController(private val photos: PhotoService) {
    @PostMapping(consumes = ["multipart/form-data"])
    @ResponseStatus(HttpStatus.CREATED)
    fun upload(@PathVariable mealId: Long, @RequestParam("file") file: MultipartFile) = photos.upload(mealId, file)

    @GetMapping fun list(@PathVariable mealId: Long) = photos.list(mealId)

    @GetMapping("/{photoId}")
    fun download(@PathVariable mealId: Long, @PathVariable photoId: Long): ResponseEntity<ByteArray> {
        val (view, bytes) = photos.download(mealId, photoId)
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(view.mimeType)).cacheControl(CacheControl.noStore()).body(bytes)
    }

    @GetMapping("/{photoId}/thumbnail", produces = [MediaType.IMAGE_JPEG_VALUE])
    fun thumbnail(@PathVariable mealId: Long, @PathVariable photoId: Long): ResponseEntity<ByteArray> =
        ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore()).body(photos.thumbnail(mealId, photoId))

    @DeleteMapping("/{photoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable mealId: Long, @PathVariable photoId: Long) = photos.delete(mealId, photoId)
}

@Service
@ConditionalOnProperty(name = ["yanxu.storage.enabled"], havingValue = "true")
class PhotoService(private val jdbc: JdbcTemplate, private val meals: MealService, private val store: PrivatePhotoStore) {
    private val photoMetadata = """SELECT p.id,p.meal_id,p.mime_type,p.byte_size,p.sha256,p.status,UNIX_TIMESTAMP(p.created_at) AS created_at_epoch,p.object_key,
        COALESCE(a.status,'NONE') AS analysis_status,e.recipe_id,r.name AS recipe_name,e.consumed_servings
        FROM meal_photos p JOIN meals m ON m.id=p.meal_id
        LEFT JOIN photo_analyses a ON a.photo_id=p.id AND a.meal_id=p.meal_id
        LEFT JOIN photo_food_entries e ON e.photo_id=p.id AND e.meal_id=p.meal_id
        LEFT JOIN recipes r ON r.id=e.recipe_id
        WHERE p.meal_id=? AND p.status='ACTIVE' AND m.workspace_id=?"""
    private val thumbnailCache = object : LinkedHashMap<String, ByteArray>(THUMBNAIL_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > THUMBNAIL_CACHE_ENTRIES
    }
    private val thumbnailLocks = Array(8) { Any() }

    @EventListener(ApplicationReadyEvent::class)
    fun retryPendingDeletes() {
        jdbc.query("SELECT id,object_key FROM meal_photos WHERE status='DELETE_PENDING'", { rs, _ -> rs.getLong(1) to rs.getString(2) })
            .forEach { (id, key) -> runCatching { purgeDerivedData(id); store.delete(key); jdbc.update("UPDATE meal_photos SET status='DELETED',deleted_at=CURRENT_TIMESTAMP WHERE id=?", id) } }
    }

    fun upload(mealId: Long, file: MultipartFile): PhotoView {
        meals.getMeal(mealId)
        require(!file.isEmpty && file.size <= MAX_PHOTO_BYTES) { "仅允许不超过8MB的照片" }
        val raw = file.inputStream.use { it.readNBytes(MAX_PHOTO_BYTES + 1) }
        require(raw.size in 1..MAX_PHOTO_BYTES) { "仅允许不超过8MB的照片" }
        val (bytes, mimeType) = normalize(raw)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val extension = if (mimeType == "image/png") "png" else "jpg"
        val key = "meals/$mealId/${UUID.randomUUID()}.$extension"
        store.put(key, bytes, mimeType)
        val holder = GeneratedKeyHolder()
        try {
            jdbc.update({ connection -> connection.prepareStatement(
                "INSERT INTO meal_photos(meal_id,object_key,mime_type,byte_size,sha256,status) VALUES(?,?,?,?,?,'ACTIVE')",
                Statement.RETURN_GENERATED_KEYS
            ).apply {
                setLong(1, mealId); setString(2, key); setString(3, mimeType); setInt(4, bytes.size); setString(5, hash)
            } }, holder)
        } catch (error: Exception) {
            runCatching { store.delete(key) }
            throw error
        }
        return requireActive(mealId, requireNotNull(holder.key).toLong())
    }

    fun list(mealId: Long): List<PhotoView> {
        meals.getMeal(mealId)
        return jdbc.query("$photoMetadata ORDER BY p.id", { rs, _ -> view(rs) }, mealId, WorkspaceRequestContext.workspaceId())
    }

    fun download(mealId: Long, photoId: Long): Pair<PhotoView, ByteArray> {
        val (view, key) = findActive(mealId, photoId)
        return view to store.get(key)
    }

    fun requireActive(mealId: Long, photoId: Long): PhotoView = findActive(mealId, photoId).first

    fun thumbnail(mealId: Long, photoId: Long): ByteArray = synchronized(thumbnailLock(photoId)) {
        val (_, key) = findActive(mealId, photoId)
        synchronized(thumbnailCache) { thumbnailCache[key] } ?: createThumbnail(store.get(key)).also { bytes ->
            synchronized(thumbnailCache) { thumbnailCache[key] = bytes }
        }
    }

    fun delete(mealId: Long, photoId: Long) {
        val key = synchronized(thumbnailLock(photoId)) {
            val (_, key) = findActive(mealId, photoId)
            val changed = jdbc.update("UPDATE meal_photos SET status='DELETE_PENDING' WHERE id=? AND status='ACTIVE'", photoId)
            if (changed == 0) throw NoSuchElementException("照片不存在或已删除")
            synchronized(thumbnailCache) { thumbnailCache.remove(key) }
            key
        }
        purgeDerivedData(photoId)
        store.delete(key)
        jdbc.update("UPDATE meal_photos SET status='DELETED',deleted_at=CURRENT_TIMESTAMP WHERE id=?", photoId)
    }

    private fun thumbnailLock(photoId: Long) = thumbnailLocks[Math.floorMod(photoId, thumbnailLocks.size)]

    private fun purgeDerivedData(photoId: Long) {
        jdbc.update("DELETE FROM photo_food_entries WHERE photo_id=?", photoId)
        jdbc.update("DELETE FROM photo_analyses WHERE photo_id=?", photoId)
    }

    private fun findActive(mealId: Long, photoId: Long): Pair<PhotoView, String> = jdbc.query(
        "$photoMetadata AND p.id=?",
        { rs, _ -> view(rs) to rs.getString("object_key") },
        mealId, WorkspaceRequestContext.workspaceId(), photoId,
    ).firstOrNull() ?: throw NoSuchElementException("照片不存在或已删除")

    private fun view(rs: ResultSet): PhotoView {
        val recipeId = rs.getLong("recipe_id").takeUnless { rs.wasNull() }
        val food = recipeId?.let { PhotoFoodSummary(it, rs.getString("recipe_name"), rs.getBigDecimal("consumed_servings")) }
        return PhotoView(rs.getLong("id"), rs.getLong("meal_id"), rs.getString("mime_type"), rs.getInt("byte_size"),
            rs.getString("sha256"), rs.getString("status"), Instant.ofEpochSecond(rs.getLong("created_at_epoch")), rs.getString("analysis_status"), food)
    }

    private fun normalize(raw: ByteArray): Pair<ByteArray, String> {
        val image = decodePhoto(raw)
        val normalizedFormat = if (image.colorModel.hasAlpha()) "png" else "jpg"
        val output = ByteArrayOutputStream()
        MemoryCacheImageOutputStream(output).use { stream ->
            require(ImageIO.write(image, normalizedFormat, stream)) { "照片编码失败" }
        }
        val bytes = output.toByteArray()
        require(bytes.size <= MAX_PHOTO_BYTES) { "处理后照片超过8MB" }
        return bytes to if (normalizedFormat == "png") "image/png" else "image/jpeg"
    }

    private fun createThumbnail(raw: ByteArray): ByteArray {
        val source = decodePhoto(raw, THUMBNAIL_EDGE)
        val scale = minOf(1.0, THUMBNAIL_EDGE.toDouble() / maxOf(source.width, source.height))
        val width = maxOf(1, (source.width * scale).roundToInt())
        val height = maxOf(1, (source.height * scale).roundToInt())
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            graphics.drawImage(source, 0, 0, width, height, Color.WHITE, null)
        } finally {
            graphics.dispose()
        }
        val output = ByteArrayOutputStream()
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        try {
            MemoryCacheImageOutputStream(output).use { stream ->
                writer.output = stream
                val params = writer.defaultWriteParam.apply {
                    compressionMode = ImageWriteParam.MODE_EXPLICIT
                    compressionQuality = 0.72f
                }
                writer.write(null, IIOImage(image, null, null), params)
            }
        } finally {
            writer.dispose()
        }
        return output.toByteArray()
    }

    private fun decodePhoto(raw: ByteArray, targetEdge: Int? = null): BufferedImage = try {
        MemoryCacheImageInputStream(ByteArrayInputStream(raw)).use { stream ->
            val reader = ImageIO.getImageReaders(stream).asSequence().firstOrNull() ?: throw IllegalArgumentException("仅支持 JPEG 或 PNG 照片")
            try {
                val format = reader.formatName.lowercase()
                require(format == "jpeg" || format == "jpg" || format == "png") { "仅支持 JPEG 或 PNG 照片" }
                reader.setInput(stream, true, true)
                val width = reader.getWidth(0)
                val height = reader.getHeight(0)
                val pixels = width.toLong() * height
                require(width in 32..MAX_SOURCE_EDGE && height in 32..MAX_SOURCE_EDGE && pixels <= MAX_SOURCE_PIXELS) { "照片尺寸超出限制" }
                val edge = maxOf(width, height)
                val subsampling = if (targetEdge != null) {
                    maxOf(1, edge / targetEdge)
                } else {
                    val edgeFactor = (edge + MAX_STORED_EDGE - 1) / MAX_STORED_EDGE
                    val pixelFactor = ceil(sqrt(pixels.toDouble() / MAX_STORED_PIXELS)).toInt()
                    var factor = maxOf(edgeFactor, pixelFactor)
                    while ((width + factor - 1L) / factor * ((height + factor - 1L) / factor) > MAX_STORED_PIXELS) factor++
                    require((minOf(width, height) + factor - 1) / factor >= 32) { "照片尺寸超出限制" }
                    factor
                }
                val params = reader.defaultReadParam
                params.setSourceSubsampling(subsampling, subsampling, 0, 0)
                reader.read(0, params)
            } finally {
                reader.dispose()
            }
        }
    } catch (error: IOException) {
        throw IllegalArgumentException("无法读取照片", error)
    }
}
