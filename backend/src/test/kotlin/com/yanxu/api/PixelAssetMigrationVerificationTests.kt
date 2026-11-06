package com.yanxu.api

import com.yanxu.api.phaseone.PhaseOneController
import com.yanxu.api.phaseone.RecipeStatus
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.boot.Banner
import org.springframework.boot.WebApplicationType
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.env.MapPropertySource
import java.nio.file.Path
import java.security.MessageDigest
import java.sql.Connection
import java.sql.DriverManager
import java.sql.Statement
import java.util.Base64

/** Explicit opt-in and fixed isolated endpoint. Never reads the normal application datasource/password. */
@EnabledIfEnvironmentVariable(named="YANXU_PIXEL_MIGRATION_VERIFY", matches="true")
class PixelAssetMigrationVerificationTests {
    private val fresh="yanxu_pixel_empty_20261031"
    private val upgrade="yanxu_pixel_upgrade_20261031"
    private val ambiguous="yanxu_pixel_ambiguous_20261031"
    private val schemas get()=setOf(fresh,upgrade,ambiguous)
    private val user="yanxu_pixel_verify"
    private val password by lazy { Path.of("../.local/featured-pixel-stage2-20261031/mysql-verify/app-password.txt").toFile().readText().trim().also{require(it.length==64)} }
    private fun url(schema:String):String {
        require(System.getenv("YANXU_PIXEL_MIGRATION_VERIFY")=="true" && schema in schemas)
        return "jdbc:mysql://127.0.0.1:3508/$schema?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&connectTimeout=5000&socketTimeout=15000"
    }
    private fun <T> database(schema:String, block:(Connection)->T):T=DriverManager.getConnection(url(schema),user,password).use{connection->
        connection.createStatement().use{statement->statement.executeQuery("SELECT DATABASE(),CURRENT_USER(),VERSION()").use{r->
            assertTrue(r.next());assertEquals(schema,r.getString(1));assertTrue(r.getString(2).startsWith("$user@"));assertTrue(r.getString(3).startsWith("8.4.11"))
        }}
        block(connection)
    }
    private fun rows(schema:String,sql:String):List<List<String?>> = database(schema){c->c.createStatement().use{s->s.executeQuery(sql).use{r->
        buildList { while(r.next())add((1..r.metaData.columnCount).map{r.getString(it)}) }
    }}}
    private fun scalar(schema:String,sql:String)=rows(schema,sql).single().single()
    private fun insert(schema:String,sql:String,vararg values:Any?):Long=database(schema){c->c.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS).use{s->
        values.forEachIndexed{i,value->s.setObject(i+1,value)};s.executeUpdate();s.generatedKeys.use{r->assertTrue(r.next());r.getLong(1)}
    }}
    private fun migrate(schema:String,version:String?=null):Flyway {
        val config=Flyway.configure().dataSource(url(schema),user,password).locations("classpath:db/migration").cleanDisabled(true)
        version?.let{config.target(it)}
        return config.load()
    }
    private fun assertV22(schema:String){
        assertEquals("22",scalar(schema,"SELECT version FROM flyway_schema_history WHERE success=1 ORDER BY installed_rank DESC LIMIT 1"))
        assertEquals("8",scalar(schema,"SELECT COUNT(DISTINCT catalog_key) FROM recipes WHERE catalog_key IS NOT NULL"))
        assertEquals("8",scalar(schema,"SELECT COUNT(DISTINCT asset_key) FROM recipes WHERE asset_key IS NOT NULL"))
        assertEquals("23",scalar(schema,"SELECT COUNT(*) FROM ingredients WHERE asset_key IS NOT NULL"))
        assertEquals("0",scalar(schema,"SELECT COUNT(*) FROM (SELECT COALESCE(parent_recipe_id,id) family FROM recipes WHERE catalog_key IS NOT NULL GROUP BY family HAVING COUNT(DISTINCT catalog_key)<>1 OR COUNT(DISTINCT asset_key)<>1) t"))
        assertEquals("0",scalar(schema,"SELECT ovens FROM kitchen_configs ORDER BY id LIMIT 1"))
        val grants=rows(schema,"SHOW GRANTS").map{it.single().orEmpty().replace("\\","")}
        assertTrue(grants.all{it.startsWith("GRANT USAGE ") || schemas.any{schemaName->it.contains("`$schemaName`.*")}})
    }
    /** Hash every pre-existing business value, excluding only the two new nullable logical columns. */
    private fun snapshot(schema:String):Map<String,String> = database(schema){c->
        val tables=c.createStatement().use{s->s.executeQuery("SHOW TABLES").use{r->buildList{while(r.next())if(r.getString(1)!="flyway_schema_history")add(r.getString(1))}}}
        tables.associateWith{table->
            require(table.matches(Regex("[a-z_]+")))
            val columns=c.createStatement().use{s->s.executeQuery("SHOW COLUMNS FROM `$table`").use{r->buildList{while(r.next())if(r.getString(1) !in setOf("asset_key","catalog_key"))add(r.getString(1))}}}
            val values=c.createStatement().use{s->s.executeQuery("SELECT "+columns.joinToString(","){"`$it`"}+" FROM `$table`").use{r->buildList{
                while(r.next())add((1..columns.size).joinToString("|"){i->r.getBytes(i)?.let{Base64.getEncoder().encodeToString(it)}?:"<NULL>"})
            }}}
            MessageDigest.getInstance("SHA-256").digest(values.sorted().joinToString("\n").toByteArray()).joinToString(""){"%02x".format(it)}
        }
    }
    @Test fun freshV1To22AndExplicitIsolatedSpringJpaValidation(){
        assertTrue(rows(fresh,"SHOW TABLES").isEmpty(),"This test only accepts a newly created isolated schema")
        val flyway=migrate(fresh);assertEquals(22,flyway.migrate().migrationsExecuted);flyway.validate();assertV22(fresh)
        assertEquals(0,flyway.migrate().migrationsExecuted)
        val properties=mapOf<String,Any>(
            "server.address" to "127.0.0.1","server.port" to "0",
            "spring.datasource.url" to url(fresh),"spring.datasource.username" to user,"spring.datasource.password" to password,
            "spring.flyway.url" to url(fresh),"spring.flyway.user" to user,"spring.flyway.password" to password,
            "spring.flyway.enabled" to "true","spring.flyway.target" to "22",
            "spring.jpa.hibernate.ddl-auto" to "validate",
            "spring.ai.model.chat" to "none","spring.ai.model.embedding" to "none","spring.ai.model.image" to "none",
            "yanxu.storage.enabled" to "false","yanxu.market.refresh.enabled" to "false","logging.level.root" to "WARN",
        )
        val initializer=ApplicationContextInitializer<ConfigurableApplicationContext>{context->context.environment.propertySources.addFirst(MapPropertySource("isolated-pixel-migration",properties))}
        SpringApplicationBuilder(YanxuApiApplication::class.java).bannerMode(Banner.Mode.OFF).web(WebApplicationType.SERVLET).initializers(initializer).run().use{context->
            assertNotNull(context.getBean("entityManagerFactory"))
            assertEquals("validate",context.environment.getProperty("spring.jpa.hibernate.ddl-auto"))
            val controller=context.getBean(PhaseOneController::class.java)
            assertEquals(8,controller.listRecipes().mapNotNull{it.catalogKey}.toSet().size)
            assertEquals(23,controller.listIngredients().count{it.assetKey!=null})
            val source=controller.listRecipes().first{it.catalogKey=="recipe.tomato_egg" && it.status==RecipeStatus.USABLE}
            val copied=controller.newVersion(source.id)
            assertEquals(source.catalogKey,copied.catalogKey);assertEquals(source.assetKey,copied.assetKey)
            assertEquals(source.familyId,copied.familyId);assertEquals(RecipeStatus.DRAFT,copied.status)
            assertEquals(source.steps,controller.getRecipe(source.id).steps)
        }
    }
    @Test fun v21UpgradePreservesCustomSameNameOldMenuAndAllExistingBusinessValues(){
        assertTrue(rows(upgrade,"SHOW TABLES").isEmpty())
        migrate(upgrade,"21").migrate()
        val oldRoot=scalar(upgrade,"SELECT id FROM recipes WHERE name='番茄炒蛋' AND parent_recipe_id IS NULL AND catalog_origin='BUILTIN'")!!.toLong()
        val custom=insert(upgrade,"INSERT INTO recipes(name,category,cuisine,difficulty,servings,status,catalog_origin) VALUES(?,'热菜','自建','初级',2,'USABLE','USER')","番茄炒蛋")
        val customChild=insert(upgrade,"INSERT INTO recipes(name,category,cuisine,difficulty,servings,status,catalog_origin,parent_recipe_id,version_number) VALUES(?,'热菜','自建','初级',2,'USABLE','USER',?,2)","自建番茄炒蛋第二版",custom)
        val meal=insert(upgrade,"INSERT INTO meals(title,occasion,status) VALUES('像素迁移旧菜单夹具','家庭','DRAFT')")
        insert(upgrade,"INSERT INTO menu_items(meal_id,recipe_id,servings,locked_item) VALUES(?,?,2,TRUE)",meal,oldRoot)
        val before=snapshot(upgrade)
        val flyway=migrate(upgrade);assertEquals(1,flyway.migrate().migrationsExecuted);flyway.validate();assertV22(upgrade)
        assertEquals(before,snapshot(upgrade),"V22 must not alter existing business values or row identities")
        assertEquals("dish.tomato_egg",scalar(upgrade,"SELECT asset_key FROM recipes WHERE id=$oldRoot"))
        assertEquals("2",scalar(upgrade,"SELECT COUNT(*) FROM recipes WHERE id IN ($custom,$customChild) AND asset_key IS NULL AND catalog_key IS NULL"))
        assertEquals(oldRoot.toString(),scalar(upgrade,"SELECT recipe_id FROM menu_items WHERE meal_id=$meal"))
        assertEquals(0,flyway.migrate().migrationsExecuted);assertEquals(before,snapshot(upgrade))
    }
    @Test fun ambiguousBuiltinFamiliesFailBeforePermanentColumnsAreAdded(){
        assertTrue(rows(ambiguous,"SHOW TABLES").isEmpty())
        migrate(ambiguous,"21").migrate()
        insert(ambiguous,"INSERT INTO recipes(name,category,cuisine,difficulty,servings,status,catalog_origin) VALUES('番茄炒蛋','热菜','家常','初级',2,'USABLE','BUILTIN')")
        val before=snapshot(ambiguous)
        val failure=assertThrows(Exception::class.java){migrate(ambiguous).migrate()}
        val messages=generateSequence(failure as Throwable){it.cause}.joinToString(" | "){it.message.orEmpty()}
        assertTrue(messages.contains("Duplicate entry") && messages.contains("recipe.tomato_egg"),messages.take(300))
        assertEquals("0",scalar(ambiguous,"SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND column_name IN ('asset_key','catalog_key')"))
        assertEquals(before,snapshot(ambiguous),"Expected ambiguity failure must not change existing business rows")
        assertEquals("21",scalar(ambiguous,"SELECT version FROM flyway_schema_history WHERE success=1 ORDER BY installed_rank DESC LIMIT 1"))
        // Preserve the failed history/fixture for audit. Never repair, clean, or rewrite a migration here.
    }
}
