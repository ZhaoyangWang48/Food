package com.yanxu.api

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.nio.file.Path
import java.security.MessageDigest
import java.sql.Connection
import java.sql.DriverManager
import java.sql.Statement
import java.util.Base64
import java.util.UUID

/** Stage6 new test schema/account/port, no Spring context or application datasource. Never repairs or cleans. */
@EnabledIfEnvironmentVariable(named = "YANXU_STAGE6_VERIFY", matches = "true")
class StageSixMigrationVerificationTests {
    private val schema = "yanxu_s6_upgrade_20261031"
    private val user = "yanxu_s6_upgrade"
    private val url = "jdbc:mysql://127.0.0.1:3511/$schema?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&connectTimeout=5000&socketTimeout=15000"
    private val password by lazy {
        Path.of("../.local/featured-pixel-stage6-20261031/backend/upgrade-password.txt").toFile().readText().trim().also { require(it.length == 64) }
    }
    private fun <T> database(block: (Connection) -> T): T {
        require(System.getenv("YANXU_STAGE6_VERIFY") == "true")
        return DriverManager.getConnection(url, user, password).use { c ->
            c.createStatement().use { s -> s.executeQuery("SELECT DATABASE(),CURRENT_USER(),VERSION()").use { r ->
                assertTrue(r.next()); assertEquals(schema, r.getString(1))
                assertTrue(r.getString(2).startsWith("$user@")); assertTrue(r.getString(3).startsWith("8.4.11"))
            } }
            block(c)
        }
    }
    private fun rows(sql: String): List<List<String?>> = database { c -> c.createStatement().use { s -> s.executeQuery(sql).use { r ->
        buildList { while (r.next()) add((1..r.metaData.columnCount).map { r.getString(it) }) }
    } } }
    private fun insert(sql: String, vararg values: Any?): Long = database { c -> c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS).use { s ->
        values.forEachIndexed { index, value -> s.setObject(index + 1, value) }; s.executeUpdate()
        s.generatedKeys.use { r -> assertTrue(r.next()); r.getLong(1) }
    } }
    private fun migrate(target: String? = null): Flyway {
        require(System.getenv("YANXU_STAGE6_VERIFY") == "true")
        val config = Flyway.configure().dataSource(url, user, password).locations("classpath:db/migration").cleanDisabled(true)
        target?.let(config::target)
        return config.load()
    }
    private fun columnsBeforeUpgrade(): Map<String, List<String>> = rows("SHOW TABLES").map { it.single()!! }
        .filter { it != "flyway_schema_history" }.associateWith { table ->
            require(table.matches(Regex("[a-z_]+")))
            rows("SHOW COLUMNS FROM `$table`").map { it.first()!! }
        }
    /** Compare all old fields of every existing business table, including IDs and feedback references. */
    private fun oldValueHashes(columns: Map<String, List<String>>): Map<String, String> = database { c -> columns.mapValues { (table, names) ->
        val data = c.createStatement().use { s -> s.executeQuery("SELECT " + names.joinToString(",") { "`$it`" } + " FROM `$table`").use { r ->
            buildList { while (r.next()) add(names.indices.joinToString("|") { index ->
                r.getBytes(index + 1)?.let { Base64.getEncoder().encodeToString(it) } ?: "<NULL>"
            }) }
        } }
        MessageDigest.getInstance("SHA-256").digest(data.sorted().joinToString("\n").toByteArray()).joinToString("") { "%02x".format(it) }
    } }

    @Test fun v21To24PreservesOldBusinessValuesSnapshotsAndFeedbackAndRepeatIsNoOp() {
        assertTrue(rows("SHOW TABLES").isEmpty(), "Requires a newly created isolated schema; an existing database is never reset or reused")
        assertEquals(21, migrate("21").migrate().migrationsExecuted)
        val profile = insert("""INSERT INTO person_profiles(display_name,age_group,hometown,cuisine_preferences,flavor_preferences,allergies,dietary_restrictions,notes)
            VALUES(?,?,?,?,?,?,?,?)""", "档案现名", "青年", "档案新家乡", "川菜", "香辣", "档案新过敏", "档案新禁食", "不喜欢花生；只是旧自由备注，不能自动转换为标准不喜欢食材")
        val meal = insert("INSERT INTO meals(title,occasion,status,restrictions_confirmed) VALUES(?,?,'DRAFT',TRUE)", "V23人员快照升级", "家庭聚餐")
        val linked = insert("""INSERT INTO meal_participants(meal_id,profile_id,display_name,age_group,allergies,dietary_restrictions,notes,hometown,cuisine_preferences,flavor_preferences)
            VALUES(?,?,?,?,?,?,?,?,?,?)""", meal, profile, "本餐旧称呼", "自由年龄旧文本", "本餐旧过敏", "本餐旧禁食", "本餐旧备注：不喜欢洋葱", null, "本餐旧菜系", "本餐旧口味")
        val guestOne = insert("INSERT INTO meal_participants(meal_id,display_name,age_group,allergies,dietary_restrictions,notes) VALUES(?,?,?,'','',?)", meal, "同名旧来宾", "成人", "第一位旧备注")
        val guestTwo = insert("INSERT INTO meal_participants(meal_id,display_name,age_group,allergies,dietary_restrictions,notes) VALUES(?,?,?,'','',?)", meal, "同名旧来宾", "成人", "第二位旧备注")
        val recipe = rows("SELECT id,version_number FROM recipes WHERE status='USABLE' ORDER BY id LIMIT 1").single()
        val menu = insert("INSERT INTO menu_items(meal_id,recipe_id,servings,locked_item) VALUES(?,?,2,TRUE)", meal, recipe[0]!!.toLong())
        val feedback = insert("""INSERT INTO person_recipe_feedback(meal_id,menu_item_id,meal_participant_id,recipe_id,recipe_version,sentiment,reason)
            VALUES(?,?,?,?,?,'LIKE','旧反馈必须保留同一参与者行')""", meal, menu, guestTwo, recipe[0]!!.toLong(), recipe[1]!!.toInt())
        val custom = insert("INSERT INTO recipes(name,category,cuisine,difficulty,servings,status,catalog_origin) VALUES('番茄炒蛋','热菜','自建','初级',2,'USABLE','USER')")
        val session = insert("""INSERT INTO menu_planning_sessions(meal_id,create_operation_key,create_input_hash,meal_version,state_json)
            VALUES(?,'s6-legacy-create',?,0,?)""", meal, "a".repeat(64), """{"answers":{"occasion":"家庭聚餐"},"items":[],"lastText":"V21旧草稿原样保存"}""")
        insert("""INSERT INTO menu_planning_operations(session_id,operation_key,input_hash,response_json)
            VALUES(?,'s6-legacy-turn',?,?)""", session, "b".repeat(64), """{"id":$session,"mealId":$meal,"recipeScope":null,"answers":{},"items":[]}""")
        val columns = columnsBeforeUpgrade()
        val before = oldValueHashes(columns)
        val oldIds = rows("SELECT id FROM meal_participants WHERE meal_id=$meal ORDER BY id")
        assertEquals(listOf(linked.toString(), guestOne.toString(), guestTwo.toString()), oldIds.map { it.single() })

        val flyway = migrate()
        assertEquals(3, flyway.migrate().migrationsExecuted)
        flyway.validate()
        assertEquals(before, oldValueHashes(columns))
        assertEquals(listOf("ALL"), rows("SELECT recipe_scope FROM menu_planning_sessions WHERE id=$session").single())
        assertEquals("0", rows("SELECT JSON_CONTAINS_PATH(state_json,'one','$.recipeScope') FROM menu_planning_sessions WHERE id=$session").single().single())
        assertEquals(listOf(null, null), rows("SELECT catalog_key,asset_key FROM recipes WHERE id=$custom").single())
        assertEquals("8", rows("SELECT COUNT(DISTINCT catalog_key) FROM recipes WHERE catalog_key IS NOT NULL").single().single())
        assertEquals("23", rows("SELECT COUNT(*) FROM ingredients WHERE asset_key IS NOT NULL").single().single())
        assertEquals("24", rows("SELECT version FROM flyway_schema_history WHERE success=1 ORDER BY installed_rank DESC LIMIT 1").single().single())
        assertEquals("0", rows("SELECT COUNT(*) FROM person_profiles WHERE gender<>'UNSPECIFIED' OR avatar_mode<>'AUTO' OR avatar_key IS NOT NULL").single().single())
        assertEquals("0", rows("SELECT COUNT(*) FROM meal_participants WHERE gender<>'UNSPECIFIED' OR avatar_mode<>'AUTO' OR avatar_key IS NOT NULL OR active=FALSE").single().single())
        assertEquals("0", rows("SELECT COUNT(*) FROM person_profile_dislikes").single().single())
        assertEquals("0", rows("SELECT COUNT(*) FROM meal_participant_dislikes").single().single())
        assertEquals(oldIds, rows("SELECT id FROM meal_participants WHERE meal_id=$meal AND active=TRUE ORDER BY sort_order,id"))
        val identities = rows("SELECT id,participant_key FROM meal_participants ORDER BY id")
        assertEquals(identities.size, identities.map { it[1] }.distinct().size)
        identities.forEach { identity ->
            val participantKey = requireNotNull(identity[1])
            assertEquals(UUID.fromString(participantKey).toString(), participantKey)
            assertNotEquals(identity[0], participantKey)
        }
        assertEquals(listOf("本餐旧称呼", "自由年龄旧文本", "本餐旧过敏", "本餐旧禁食", "本餐旧备注：不喜欢洋葱", null, "本餐旧菜系", "本餐旧口味"),
            rows("SELECT display_name,age_group,allergies,dietary_restrictions,notes,hometown,cuisine_preferences,flavor_preferences FROM meal_participants WHERE id=$linked").single())
        assertEquals(guestTwo.toString(), rows("SELECT f.meal_participant_id FROM person_recipe_feedback f JOIN meal_participants p ON p.id=f.meal_participant_id WHERE f.id=$feedback").single().single())
        assertEquals(0, flyway.migrate().migrationsExecuted)
        assertEquals(identities, rows("SELECT id,participant_key FROM meal_participants ORDER BY id"))
        assertEquals(before, oldValueHashes(columns))
        val grants = rows("SHOW GRANTS").map { it.single().orEmpty().replace("\\", "") }
        assertTrue(grants.all { it.startsWith("GRANT USAGE ") || it.contains("`$schema`.*") }, grants.toString())
    }
}
