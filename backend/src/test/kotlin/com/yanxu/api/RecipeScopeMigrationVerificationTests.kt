package com.yanxu.api

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.nio.file.Path
import java.security.MessageDigest
import java.sql.DriverManager

/** Explicit opt-in, fixed dedicated account/schema/port. Never consults the application datasource. */
@EnabledIfEnvironmentVariable(named = "YANXU_SCOPE_VERIFY", matches = "true")
class RecipeScopeMigrationVerificationTests {
    private val schema = "yanxu_scope_upgrade_20261031"
    private val user = "yanxu_scope_verify"
    private val url = "jdbc:mysql://127.0.0.1:3509/$schema?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&connectTimeout=5000&socketTimeout=15000"
    private val password by lazy { Path.of("../.local/featured-pixel-stage3-20261031/backend/app-password.txt").toFile().readText().trim().also { require(it.length == 64) } }
    private fun rows(sql: String): List<List<String?>> = DriverManager.getConnection(url, user, password).use { c ->
        c.createStatement().use { s -> s.executeQuery(sql).use { r -> buildList {
            while (r.next()) add((1..r.metaData.columnCount).map { r.getString(it) })
        } } }
    }
    private fun execute(sql: String) = DriverManager.getConnection(url, user, password).use { c -> c.createStatement().use { it.executeUpdate(sql) } }
    private fun migrate(target: String? = null): Flyway {
        val config = Flyway.configure().dataSource(url, user, password).locations("classpath:db/migration").cleanDisabled(true)
        target?.let(config::target)
        return config.load()
    }
    private fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    @Test fun v22HistoricalSessionsUpgradeToAllWithoutChangingStateOrOperationReceiptsAndRepeatIsNoOp() {
        assertTrue(rows("SHOW TABLES").isEmpty(), "Requires a new isolated schema; never repairs or cleans an existing database")
        assertEquals(listOf(schema, "$user@%"), rows("SELECT DATABASE(),CURRENT_USER()").single())
        assertTrue(rows("SELECT VERSION()").single().single()!!.startsWith("8.4.11"))
        assertEquals(22, migrate("22").migrate().migrationsExecuted)
        execute("INSERT INTO meals(title,occasion,status) VALUES('V22 historical scope fixture','家庭聚餐','DRAFT')")
        val meal = rows("SELECT MAX(id) FROM meals").single().single()!!.toLong()
        val createHash = sha("""{"operationKey":"legacy-create","expectedMealVersion":0}""")
        execute("""INSERT INTO menu_planning_sessions(meal_id,create_operation_key,create_input_hash,meal_version,state_json)
            VALUES($meal,'legacy-create','$createHash',0,'{"answers":{"occasion":"家庭聚餐"},"items":[],"lastText":"保留旧草稿"}')""")
        val session = rows("SELECT MAX(id) FROM menu_planning_sessions").single().single()!!.toLong()
        val turnHash = sha("""TURN:{"operationKey":"legacy-turn","expectedSessionVersion":0,"action":"ANSWER","answer":null,"recipeId":null,"replacementRecipeId":null,"servings":null,"locked":null,"text":null,"useAi":false}""")
        execute("""INSERT INTO menu_planning_operations(session_id,operation_key,input_hash,response_json)
            VALUES($session,'legacy-turn','$turnHash','{"id":$session,"mealId":$meal,"version":1,"mealVersion":0,"currentMealVersion":0,"stage":"CONSTRAINTS","mode":"RULES","runStatus":"IDLE","runId":null,"message":null,"question":"旧回执","choices":[],"answers":{},"items":[],"candidates":[],"review":{},"changes":[],"context":{}}')""")
        val oldSessions = rows("SELECT id,meal_id,create_operation_key,create_input_hash,meal_version,version,stage,state_json,mode,run_status,run_id,message,created_at,updated_at FROM menu_planning_sessions ORDER BY id")
        val oldOperations = rows("SELECT * FROM menu_planning_operations ORDER BY id")
        val flyway = migrate()
        assertEquals(1, flyway.migrate().migrationsExecuted)
        flyway.validate()
        assertEquals(oldSessions, rows("SELECT id,meal_id,create_operation_key,create_input_hash,meal_version,version,stage,state_json,mode,run_status,run_id,message,created_at,updated_at FROM menu_planning_sessions ORDER BY id"))
        assertEquals(oldOperations, rows("SELECT * FROM menu_planning_operations ORDER BY id"))
        assertEquals(listOf("ALL"), rows("SELECT recipe_scope FROM menu_planning_sessions WHERE id=$session").single())
        assertEquals("0", rows("SELECT JSON_CONTAINS_PATH(state_json,'one','$.recipeScope') FROM menu_planning_sessions WHERE id=$session").single().single())
        assertEquals(0, flyway.migrate().migrationsExecuted)
        assertEquals("23", rows("SELECT version FROM flyway_schema_history WHERE success=1 ORDER BY installed_rank DESC LIMIT 1").single().single())
        val grants = rows("SHOW GRANTS").map { it.single().orEmpty().replace("\\", "") }
        assertTrue(grants.all { it.startsWith("GRANT USAGE ") || it.contains("`yanxu_scope_fresh_20261031`.*") || it.contains("`$schema`.*") })
    }
}
