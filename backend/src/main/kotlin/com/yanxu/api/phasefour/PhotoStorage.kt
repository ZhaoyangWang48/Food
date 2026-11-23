package com.yanxu.api.phasefour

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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.security.MessageDigest
import java.sql.Statement
import java.util.UUID
import javax.imageio.ImageIO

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

data class PhotoView(val id: Long, val mealId: Long, val mimeType: String, val byteSize: Int, val sha256: String, val status: String)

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

    @DeleteMapping("/{photoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable mealId: Long, @PathVariable photoId: Long) = photos.delete(mealId, photoId)
}

@Service
@ConditionalOnProperty(name = ["yanxu.storage.enabled"], havingValue = "true")
class PhotoService(private val jdbc: JdbcTemplate, private val meals: MealService, private val store: PrivatePhotoStore) {
    @EventListener(ApplicationReadyEvent::class)
    fun retryPendingDeletes() {
        jdbc.query("SELECT id,object_key FROM meal_photos WHERE status='DELETE_PENDING'", { rs, _ -> rs.getLong(1) to rs.getString(2) })
            .forEach { (id, key) -> runCatching { purgeDerivedData(id); store.delete(key); jdbc.update("UPDATE meal_photos SET status='DELETED',deleted_at=CURRENT_TIMESTAMP WHERE id=?", id) } }
    }

    fun upload(mealId: Long, file: MultipartFile): PhotoView {
        meals.getMeal(mealId)
        require(!file.isEmpty && file.size <= 8L * 1024 * 1024) { "仅允许不超过8MB的照片" }
        val (bytes, mimeType) = normalize(file.bytes)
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
        return PhotoView(requireNotNull(holder.key).toLong(), mealId, mimeType, bytes.size, hash, "ACTIVE")
    }

    fun list(mealId: Long): List<PhotoView> {
        meals.getMeal(mealId)
        return jdbc.query("SELECT id,meal_id,mime_type,byte_size,sha256,status FROM meal_photos WHERE meal_id=? AND status='ACTIVE' ORDER BY id", { rs, _ ->
            PhotoView(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getInt(4), rs.getString(5), rs.getString(6))
        }, mealId)
    }

    fun download(mealId: Long, photoId: Long): Pair<PhotoView, ByteArray> {
        val (view, key) = findActive(mealId, photoId)
        return view to store.get(key)
    }

    fun delete(mealId: Long, photoId: Long) {
        val (_, key) = findActive(mealId, photoId)
        jdbc.update("UPDATE meal_photos SET status='DELETE_PENDING' WHERE id=? AND status='ACTIVE'", photoId)
        purgeDerivedData(photoId)
        store.delete(key)
        jdbc.update("UPDATE meal_photos SET status='DELETED',deleted_at=CURRENT_TIMESTAMP WHERE id=?", photoId)
    }

    private fun purgeDerivedData(photoId: Long) {
        jdbc.update("DELETE FROM photo_food_entries WHERE photo_id=?", photoId)
        jdbc.update("DELETE FROM photo_analyses WHERE photo_id=?", photoId)
    }

    private fun findActive(mealId: Long, photoId: Long): Pair<PhotoView, String> {
        meals.getMeal(mealId)
        return jdbc.query(
        "SELECT id,meal_id,mime_type,byte_size,sha256,status,object_key FROM meal_photos WHERE id=? AND meal_id=? AND status='ACTIVE'",
        { rs, _ -> PhotoView(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getInt(4), rs.getString(5), rs.getString(6)) to rs.getString(7) }, photoId, mealId
    ).firstOrNull() ?: throw NoSuchElementException("照片不存在或已删除")
    }

    private fun normalize(raw: ByteArray): Pair<ByteArray, String> {
        val stream = ImageIO.createImageInputStream(ByteArrayInputStream(raw)) ?: throw IllegalArgumentException("无法读取照片")
        stream.use {
            val reader = ImageIO.getImageReaders(stream).asSequence().firstOrNull() ?: throw IllegalArgumentException("仅支持 JPEG 或 PNG 照片")
            try {
                val format = reader.formatName.lowercase()
                require(format == "jpeg" || format == "jpg" || format == "png") { "仅支持 JPEG 或 PNG 照片" }
                reader.input = stream
                val width = reader.getWidth(0)
                val height = reader.getHeight(0)
                require(width in 32..4096 && height in 32..4096 && width.toLong() * height <= 12_000_000) { "照片尺寸超出限制" }
                val image = reader.read(0)
                val normalizedFormat = if (image.colorModel.hasAlpha()) "png" else "jpg"
                val output = ByteArrayOutputStream()
                require(ImageIO.write(image, normalizedFormat, output)) { "照片编码失败" }
                val bytes = output.toByteArray()
                require(bytes.size <= 8 * 1024 * 1024) { "处理后照片超过8MB" }
                return bytes to if (normalizedFormat == "png") "image/png" else "image/jpeg"
            } finally {
                reader.dispose()
            }
        }
    }
}
