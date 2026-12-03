package com.yanxu.api

import java.nio.file.Path
import java.sql.DriverManager

/** A historical run has its own account and empty schemas. The JDBC host, port and database names are constructed here. */
internal class HistoricalTestDatabase private constructor(
    val schema: String, val port: Int, val user: String, passwordSource: () -> String,
) {
    val password: String by lazy(passwordSource)
    val url = "jdbc:mysql://127.0.0.1:$port/$schema?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&connectTimeout=5000&socketTimeout=30000"

    fun requireFresh() {
        DriverManager.getConnection(url, user, password).use { connection ->
            connection.createStatement().use { sql ->
                sql.executeQuery("SELECT DATABASE(), CURRENT_USER(), VERSION()").use { row ->
                    check(row.next() && row.getString(1) == schema && row.getString(2).substringBefore('@') == user)
                    check(row.getString(3).startsWith("8.4.11"))
                }
                if (localRun) {
                    sql.executeQuery("SHOW GRANTS").use { rows ->
                        verifyGrants(buildList { while (rows.next()) add(rows.getString(1)) }, emptySet())
                    }
                }
                sql.executeQuery("SHOW TABLES").use { rows ->
                    check(!rows.next()) { "历史版本测试只接受全新空库 $schema" }
                }
            }
        }
    }

    fun verifyGrants(grants: List<String>, originalSchemas: Set<String>) {
        val allowed = if (localRun) cases.map(::localName).toSet() else originalSchemas
        check(grants.isNotEmpty() && grants.all { grant ->
            val target = grant.substringAfter(" ON ", "").substringBefore(" TO ")
            val database = target.removePrefix("`").removeSuffix("`.*").replace("\\_", "_")
            (grant.startsWith("GRANT USAGE ON *.* TO ") || (target.startsWith("`") && target.endsWith("`.*") && database in allowed)) &&
                !grant.contains("WITH GRANT OPTION")
        }) { "历史版本验证账号只能访问本次专用的测试库" }
    }

    companion object {
        private val cases = setOf("person", "scope", "s6", "pixel_fresh", "pixel_upgrade", "pixel_ambiguous", "legacy", "shadow")
        private val stamp = System.getenv("YANXU_HISTORY_TEST_STAMP")?.also {
            require(it.matches(Regex("[0-9]{17}"))) { "历史测试时间戳必须为 17 位数字" }
        }
        val localRun get() = stamp != null

        private fun localName(kind: String): String {
            require(kind in cases && stamp != null)
            return "yanxu_test_hist_${kind}_$stamp"
        }

        fun local(kind: String) = HistoricalTestDatabase(localName(kind), 3507, "yx_hist_$stamp") {
            requireNotNull(System.getenv("YANXU_HISTORY_TEST_PASSWORD")?.takeIf(String::isNotBlank)) {
                "缺少历史测试专用账号密码"
            }
        }

        fun migration(kind: String, originalSchema: String, originalPort: Int, originalUser: String, originalPasswordFile: String) =
            if (localRun) local(kind) else HistoricalTestDatabase(originalSchema, originalPort, originalUser) {
                Path.of(originalPasswordFile).toFile().readText().trim().also { require(it.length == 64) }
            }
    }
}
