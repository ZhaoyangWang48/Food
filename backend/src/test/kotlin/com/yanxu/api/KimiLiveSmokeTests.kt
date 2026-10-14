package com.yanxu.api

import com.yanxu.api.phasefour.AgentModel
import com.yanxu.api.phasefour.PhotoVisionModel
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/** Opt-in, at most two deliberately small paid calls. Never runs in the normal test suite. */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "YANXU_RUN_KIMI_LIVE", matches = "true")
class KimiLiveSmokeTests @Autowired constructor(
    private val textModel: AgentModel,
    private val visionModel: PhotoVisionModel,
) {
    @Test
    fun textAdapterReturnsContent() {
        assertTrue(textModel.available())
        val result = textModel.completeWithUsage("只返回一个 JSON 对象。", "返回 {\"ok\":true}，不要添加其他文字。")
        assertTrue(result.content.contains("ok"))
        assertTrue((result.promptTokens ?: 0) > 0)
        println("Kimi text tokens: input=${result.promptTokens}, output=${result.completionTokens}")
    }

    @Test
    fun visionAdapterAcceptsSmallImage() {
        assertTrue(visionModel.available())
        val image = BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB)
        val output = ByteArrayOutputStream()
        ImageIO.write(image, "jpg", output)
        val reply = visionModel.analyze(output.toByteArray(), "image/jpeg", emptyList())
        assertTrue(reply.content.isNotBlank())
        assertTrue((reply.promptTokens ?: 0) > 0)
        println("Kimi photo tokens: input=${reply.promptTokens}, output=${reply.completionTokens}")
    }
}
