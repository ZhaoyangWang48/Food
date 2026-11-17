package com.yanxu.api.foodcatalog

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.support.TransactionTemplate

/** Local maintenance entry point. It never starts the server or runs schema migrations. */
object FoodCatalogOperator {
    @JvmStatic fun main(args: Array<String>) {
        val url = requireNotNull(System.getenv("SPRING_DATASOURCE_URL")) { "请设置 SPRING_DATASOURCE_URL" }
        val expected = requireNotNull(System.getenv("YANXU_CATALOG_OPERATOR_DATABASE")) { "请明确指定 YANXU_CATALOG_OPERATOR_DATABASE" }
        require(url.startsWith("jdbc:mysql://") && expected.matches(Regex("[A-Za-z0-9_]+")) &&
            url.substringBefore('?').substringAfterLast('/') == expected) { "连接地址与指定数据库不一致" }
        val ds = DriverManagerDataSource(url, requireNotNull(System.getenv("SPRING_DATASOURCE_USERNAME")),
            requireNotNull(System.getenv("SPRING_DATASOURCE_PASSWORD")))
        val jdbc = JdbcTemplate(ds)
        val curation = FoodCatalogCuration(jdbc)
        val tx = TransactionTemplate(DataSourceTransactionManager(ds))
        fun arg(i: Int): String = args.getOrNull(i) ?: throw IllegalArgumentException("缺少操作参数，请查阅维护说明")
        fun id(i: Int): Long = arg(i).toLong().also { require(it > 0) }
        val result = tx.execute {
            when (arg(0)) {
                "requests" -> jdbc.queryForList("SELECT id,requested_name,context_note FROM food_catalog_requests WHERE status='PENDING' ORDER BY id")
                "drafts" -> jdbc.queryForList("SELECT id,ingredient_id,display_name FROM food_concepts WHERE status='DRAFT' ORDER BY id")
                "aliases" -> jdbc.queryForList("SELECT id,concept_id,alias_name FROM food_concept_aliases WHERE status='DRAFT' ORDER BY id")
                "backfill-status" -> jdbc.queryForList("SELECT migration_status,COUNT(*) AS fields FROM food_legacy_requirement_fields GROUP BY migration_status")
                "backfill-batch" -> LegacyRequirementBackfill(jdbc, FoodCatalogService(jdbc)).process(arg(1).toInt())
                "create-ingredient" -> curation.createIngredient(arg(1), arg(2), arg(3), arg(4), arg(5))
                "publish-ingredient" -> curation.publishIngredient(id(1), arg(2), arg(3))
                "create-category" -> curation.createCategory(arg(1), arg(2), arg(3))
                "publish-alias" -> curation.publishAlias(id(1), arg(2), arg(3))
                "add-alias" -> curation.addAlias(id(1), arg(2), arg(3), arg(4))
                "relation" -> curation.publishRelation(id(1), id(2), arg(3), arg(4), arg(5))
                "composition" -> curation.reviewComposition(id(1), arg(2), arg(3).takeUnless { it == "-" }, arg(4), arg(5))
                "approve-request" -> curation.resolveRequest(id(1), id(2), arg(3), arg(4))
                "reject-request" -> curation.resolveRequest(id(1), null, arg(2), arg(3))
                else -> throw IllegalArgumentException("未知操作，请查阅维护说明")
            }
        }
        println(result)
    }
}
