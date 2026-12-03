package com.yanxu.api

import com.yanxu.api.ops.OperationsAccounts
import com.yanxu.api.ops.PersonalWorkspaces
import com.yanxu.api.ops.WorkspaceRequestContext
import com.yanxu.api.phasefour.*
import com.yanxu.api.phasetwo.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockMultipartFile
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.UUID
import javax.imageio.ImageIO

@SpringBootTest
@Transactional
class PurchaseAppearanceQuotaIntegrationTests @Autowired constructor(
    private val accounts: OperationsAccounts, private val workspaces: PersonalWorkspaces,
    private val meals: MealService, private val jdbc: JdbcTemplate, private val json: JsonMapper,
) {
    @Test fun coveringAShoppingLineKeepsItsAttemptAndAnotherWorkspaceKeepsItsOwnAllowance() {
        var calls = 0
        val provider = object : PurchaseVisionModel {
            override fun available() = true
            override fun analyzePurchase(image: ByteArray, ingredient: String): VisionReply {
                calls++
                return VisionReply("```json\n{\"assessable\":true,\"signals\":[\"WILTING\"]}\n```", 3, 2)
            }
        }
        val service = PurchaseAppearanceService(meals, jdbc, provider, json, 1)
        val bytes = ByteArrayOutputStream().use { out ->
            ImageIO.write(BufferedImage(36, 36, BufferedImage.TYPE_INT_RGB), "jpeg", out)
            out.toByteArray()
        }
        val file = MockMultipartFile("file", "食材.jpg", "image/jpeg", bytes)
        val recipe = jdbc.queryForObject("""SELECT id FROM recipes WHERE catalog_key='recipe.tomato_egg'
            AND catalog_origin='BUILTIN' AND status='USABLE' ORDER BY id DESC LIMIT 1""", Long::class.java)!!
        repeat(2) {
            val account = accounts.register("produce-${UUID.randomUUID().toString().take(9)}", "produce-workspace-test")
            val workspace = workspaces.requireWorkspace(account.token)
            WorkspaceRequestContext.withWorkspace(workspace.workspaceId) {
                val dinner = meals.createMeal(MealInput("周末晚饭", "家庭聚餐",
                    guests = listOf(GuestInput("家人", "成人")), restrictionsConfirmed = true))
                meals.saveMenu(dinner.id, MenuInput(dinner.version, listOf(MenuItemInput(recipe, java.math.BigDecimal.ONE))))
                val lines = meals.confirmMenu(dinner.id).lines.filter { it.canPurchase }
                assertTrue(lines.size >= 2)
                val line = lines.first()
                val result = service.analyze(dinner.id, line.id, file)
                assertTrue(result.assessable)
                assertEquals(listOf("可见萎蔫或失水迹象"), result.observations)
                meals.adjustInventory(InventoryAdjustInput(line.ingredientId, line.requestedQuantity, UUID.randomUUID().toString(), "家里已有"))
                assertTrue(meals.shopping(dinner.id).lines.none { it.id == line.id && it.canPurchase })
                val another = meals.shopping(dinner.id).lines.first { it.canPurchase }
                assertTrue(assertThrows(AgentUnavailable::class.java) { service.analyze(dinner.id, another.id, file) }
                    .message.orEmpty().contains("额度"))
            }
        }
        assertEquals(2, calls)
    }
}
