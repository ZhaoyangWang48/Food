package com.yanxu.api

import org.flywaydb.core.Flyway
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.env.MapPropertySource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource

/** Check the target before Spring can start Flyway or open an application connection. */
internal abstract class CatalogRehearsalDatabase(private val kind: String, private val optIn: String) :
    ApplicationContextInitializer<ConfigurableApplicationContext> {
    override fun initialize(context: ConfigurableApplicationContext) {
        require(System.getenv(optIn) == "true")
        val environment = context.environment
        val properties = mutableMapOf<String, Any>(
            "spring.datasource.hikari.minimum-idle" to 0, "spring.datasource.hikari.maximum-pool-size" to 3,
            "spring.ai.model.chat" to "none", "spring.ai.openai.api-key" to "",
            "yanxu.ai.menu-mock-base-url" to "", "yanxu.storage.enabled" to false,
            "yanxu.market.refresh.enabled" to false, "yanxu.food-catalog.enforce" to false,
        )
        if (HistoricalTestDatabase.localRun) {
            val db = HistoricalTestDatabase.local(kind)
            db.requireFresh()
            val source = DriverManagerDataSource(db.url, db.user, db.password)
            val previous = Flyway.configure().dataSource(source).cleanDisabled(true).target("26").load()
            check(previous.migrate().migrationsExecuted == 26)
            previous.validate()
            seedHistoricalMenus(JdbcTemplate(source))
            properties += mapOf(
                "spring.datasource.url" to db.url, "spring.datasource.username" to db.user, "spring.datasource.password" to db.password,
                "spring.flyway.url" to db.url, "spring.flyway.user" to db.user, "spring.flyway.password" to db.password,
                "spring.flyway.enabled" to true, "spring.flyway.target" to "latest", "spring.jpa.hibernate.ddl-auto" to "validate",
            )
        } else {
            val url = environment.getRequiredProperty("spring.datasource.url")
            require(restoreUrl.matches(url)) { "恢复演练只能访问 3517 端口的专用恢复副本" }
            val flywayUrl = environment.getProperty("spring.flyway.url")?.takeIf(String::isNotBlank)
            require(flywayUrl == null || flywayUrl == url) { "Flyway 和应用必须连接同一恢复副本" }
            properties["spring.flyway.url"] = url
        }
        environment.propertySources.addFirst(MapPropertySource("historical-$kind", properties))
    }

    companion object {
        private val restoreUrl = Regex("""jdbc:mysql://127\.0\.0\.1:3517/yanxu_catalog_restore_[0-9a-f]{12}\?.*""")
    }
}

internal class LegacyCatalogDatabase : CatalogRehearsalDatabase("legacy", "YANXU_CATALOG_REHEARSAL")
internal class ShadowCatalogDatabase : CatalogRehearsalDatabase("shadow", "YANXU_CATALOG_SHADOW")

private fun seedHistoricalMenus(jdbc: JdbcTemplate) {
    // Write only the V26 free text, menus and participant snapshots. V27 creates all staged fields itself.
    jdbc.update("INSERT INTO person_profiles(display_name,age_group,allergies,dietary_restrictions) VALUES('历史档案','成人','西红柿|自家香料','无')")
    val profile = jdbc.queryForObject("SELECT id FROM person_profiles WHERE display_name='历史档案'", Long::class.java)!!
    fun menu(title: String, allergy: String, dish: String, linkedProfile: Long? = null) {
        jdbc.update("INSERT INTO meals(title,occasion,status,restrictions_confirmed) VALUES(?,'历史测试','DRAFT',TRUE)", title)
        val meal = jdbc.queryForObject("SELECT id FROM meals WHERE title=?", Long::class.java, title)!!
        jdbc.update("""INSERT INTO meal_participants(meal_id,profile_id,display_name,age_group,allergies,dietary_restrictions)
            VALUES(?,?,'本餐来宾','成人',?,'无')""", meal, linkedProfile, allergy)
        check(jdbc.update("""INSERT INTO menu_items(meal_id,recipe_id,servings,locked_item)
            SELECT ?,id,2,TRUE FROM recipes WHERE name=? AND status='USABLE' AND catalog_origin='BUILTIN'
            ORDER BY version_number DESC,id DESC LIMIT 1""", meal, dish) == 1)
    }
    menu("历史无忌口", "无", "白米饭")
    menu("历史鸡蛋过敏", "鸡蛋", "番茄炒蛋", profile)
    menu("历史民间别称", "私房香料", "白米饭")
    menu("历史未填写", "", "白米饭")
    jdbc.update("""INSERT INTO recipes(name,category,cuisine,difficulty,servings,status,catalog_origin)
        VALUES('蒸蛋羹','热菜','家常菜','初级',2,'USABLE','USER')""")
}
