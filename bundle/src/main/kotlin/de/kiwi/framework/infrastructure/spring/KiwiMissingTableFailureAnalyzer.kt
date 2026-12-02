package de.kiwi.framework.infrastructure.spring

import org.hibernate.tool.schema.spi.SchemaManagementException
import org.springframework.boot.diagnostics.AbstractFailureAnalyzer
import org.springframework.boot.diagnostics.FailureAnalysis

/**
 * Explains a failed schema validation caused by a missing table of a Kiwi module (e.g. `kiwi_background_task`):
 * The module is on the classpath, but its Liquibase changelog is not included in the application's master changelog.
 * Registered in `META-INF/spring.factories`.
 */
class KiwiMissingTableFailureAnalyzer : AbstractFailureAnalyzer<SchemaManagementException>() {

    /** Kiwi module owning tables with a name prefix, with its changelog and documentation reference */
    internal data class KiwiModuleInfo(
        /** Prefix of the module's table names */
        val tablePrefix: String,
        /** Artifact name of the module */
        val artifact: String,
        /** Liquibase master changelog of the module */
        val changelog: String,
        /** Property disabling the module */
        val enabledProperty: String,
    )

    internal companion object {
        private val MISSING_TABLE = Regex("""missing table \[(?:[^]]*\.)?([A-Za-z0-9_]+)]""")

        val KNOWN_MODULES = listOf(
            KiwiModuleInfo(
                tablePrefix = "kiwi_background_task",
                artifact = "kiwi-background-tasks",
                changelog = "classpath:db/changelog/db.background-tasks-master.xml",
                enabledProperty = "kiwi.background-task.enabled",
            ),
            KiwiModuleInfo(
                tablePrefix = "kiwi_audit_log",
                artifact = "kiwi-audit-log",
                changelog = "classpath:db/changelog/db.audit-log-master.xml",
                enabledProperty = "kiwi.audit-log.enabled",
            ),
            KiwiModuleInfo(
                tablePrefix = "kiwi_file",
                artifact = "kiwi-storage",
                changelog = "classpath:db/changelog/db.storage-master.xml",
                enabledProperty = "kiwi.storage.enabled",
            ),
        )

        fun findModule(message: String): Pair<String, KiwiModuleInfo>? {
            val match = MISSING_TABLE.find(message) ?: return null
            val tableName = match.groupValues[1]
            val module = KNOWN_MODULES
                .firstOrNull { tableName.startsWith(it.tablePrefix, ignoreCase = true) }
                ?: return null

            return tableName to module
        }
    }

    override fun analyze(rootFailure: Throwable, cause: SchemaManagementException): FailureAnalysis? {
        val (table, module) = cause.message
            ?.let { message -> findModule(message) }
            ?: return null

        val description = "Schema validation failed: Table '$table' of the Kiwi module ${module.artifact} is missing."
        val action = buildString {
            appendLine("The ${module.artifact} module is on the classpath, but its database migrations didn't run.")
            appendLine("Include its changelog in your Liquibase master changelog (src/main/resources/db/changelog/db.changelog-master.yaml by default), before your application changelogs:")
            appendLine()
            appendLine("    - include: { file: \"${module.changelog}\" }")
            appendLine()
            appendLine("If the application doesn't use the module, remove the dependency or set ${module.enabledProperty}=false.")
        }
        return FailureAnalysis(description, action, cause)
    }
}
