package com.yanxu.api.phasefour

import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.ops.WorkspaceRequestContext
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.Semaphore
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import tools.jackson.databind.json.JsonMapper

data class PurchaseAppearanceView(val assessable: Boolean, val observations: List<String>)

interface PurchaseVisionModel {
    fun available(): Boolean
    fun analyzePurchase(image: ByteArray, ingredient: String): VisionReply
}

@RestController
@RequestMapping("/api/v1/meals/{mealId}/shopping/lines/{lineId}")
class PurchaseAppearanceController(private val appearance: PurchaseAppearanceService) {
    @PostMapping("/appearance", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun analyze(@PathVariable mealId: Long, @PathVariable lineId: Long, @RequestParam("file") file: MultipartFile) =
        appearance.analyze(mealId, lineId, file)
}

@Service
class PurchaseAppearanceService(
    private val meals: MealService,
    private val jdbc: JdbcTemplate,
    private val model: PurchaseVisionModel,
    private val json: JsonMapper,
    @Value("\${yanxu.ai.purchase-photo-daily-limit:3}") private val dailyLimit: Int,
) {
    private val slot = Semaphore(1)
    private val signals = mapOf(
        "WILTING" to "可见萎蔫或失水迹象",
        "BRUISING" to "可见碰伤或破损",
        "DISCOLORATION" to "部分区域颜色不同，需现场核对",
        "MOLD_LIKE" to "可见疑似霉斑，照片无法确认",
        "PACKAGE_DAMAGE" to "可见包装破损或异常形变",
    )

    fun analyze(mealId: Long, lineId: Long, file: MultipartFile): PurchaseAppearanceView {
        val line = meals.shopping(mealId).lines.firstOrNull { it.id == lineId && it.canPurchase }
            ?: throw NoSuchElementException("这项食材已不在待购买清单中")
        if (!model.available() || dailyLimit <= 0) throw AgentUnavailable("采购照片分析未启用，仍可正常采购")
        require(file.size in 1L..2_097_152L && file.contentType == MediaType.IMAGE_JPEG_VALUE) { "请上传不超过 2 MB 的 JPEG 照片" }
        if (!slot.tryAcquire()) throw AgentUnavailable("照片分析繁忙，请稍后再试")
        try {
            val bytes = file.bytes
            checkJpeg(bytes)
            val workspace = WorkspaceRequestContext.workspaceId()
            val day = jdbc.queryForObject("SELECT CURRENT_DATE()", java.sql.Date::class.java)
            jdbc.update("""INSERT INTO purchase_photo_daily_usage(workspace_id,usage_day,requests) VALUES(?,?,0)
                ON DUPLICATE KEY UPDATE requests=requests""", workspace, day)
            val reserved = jdbc.update(
                "UPDATE purchase_photo_daily_usage SET requests=requests+1 WHERE workspace_id=? AND usage_day=? AND requests<?",
                workspace, day, dailyLimit,
            )
            if (reserved != 1) throw AgentUnavailable("今日采购照片分析额度已用尽，仍可正常采购")
            val reply = try {
                model.analyzePurchase(bytes, line.ingredientName)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw AgentUnavailable("分析已中断，仍可正常采购")
            } catch (_: Exception) {
                throw AgentUnavailable("暂时无法分析这张照片，仍可正常采购")
            }
            return parse(reply.content)
        } finally {
            slot.release()
        }
    }

    private fun parse(raw: String): PurchaseAppearanceView {
        fun invalid(): Nothing = throw AgentUnavailable("模型未能给出可用的外观结果，仍可正常采购")
        val result = try { readAgentObject(json, raw, 1200) } catch (_: AgentOutputInvalid) { invalid() }
        val assessable = result.get("assessable") ?: invalid()
        val codes = result.get("signals") ?: invalid()
        if (!result.isObject || result.size() != 2 || !assessable.isBoolean || !codes.isArray || codes.size() > signals.size) invalid()
        val observations = codes.values().map {
            if (!it.isTextual) invalid()
            signals[it.asText()] ?: invalid()
        }.distinct()
        return PurchaseAppearanceView(assessable.booleanValue(), if (assessable.booleanValue()) observations else emptyList())
    }

    private fun checkJpeg(bytes: ByteArray) {
        try {
            MemoryCacheImageInputStream(ByteArrayInputStream(bytes)).use { input ->
                val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull()
                    ?: throw IllegalArgumentException("无法读取 JPEG 照片")
                try {
                    require(reader.formatName.equals("JPEG", true)) { "仅支持 JPEG 照片" }
                    reader.input = input
                    require(reader.getWidth(0) in 32..1600 && reader.getHeight(0) in 32..1600) { "照片尺寸超出限制，请重新拍摄" }
                    reader.read(0).flush()
                } finally { reader.dispose() }
            }
        } catch (_: IOException) {
            throw IllegalArgumentException("无法读取 JPEG 照片，请重新拍摄")
        }
    }
}
