package de.kiwi.framework.infrastructure.spring

import org.hibernate.tool.schema.spi.SchemaManagementException
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.BeanCreationException
import org.springframework.boot.diagnostics.FailureAnalysis
import org.springframework.boot.diagnostics.FailureAnalyzer
import org.springframework.core.io.UrlResource
import org.springframework.core.io.support.PropertiesLoaderUtils
import org.springframework.core.io.support.SpringFactoriesLoader

class KiwiMissingTableFailureAnalyzerTest {
    private val analyzer = KiwiMissingTableFailureAnalyzer()

    private fun analyze(message: String): FailureAnalysis? {
        val cause = SchemaManagementException(message)
        val exception = BeanCreationException("entityManagerFactory", "failed", cause)
        return analyzer.analyze(exception)
    }

    @Test
    fun missingBackgroundTaskTable() {
        val analysis = checkNotNull(analyze("Schema validation: missing table [kiwi_background_task]"))
        analysis.assertInDescription("kiwi-background-tasks")
        analysis.assertInAction("classpath:db/changelog/db.background-tasks-master.xml")
        analysis.assertInAction("kiwi.background-task.enabled=false")
    }

    @Test
    fun missingQualifiedStorageTable() {
        val analysis = checkNotNull(analyze("Schema validation: missing table [app_db.kiwi_file]"))
        analysis.assertInAction("classpath:db/changelog/db.storage-master.xml")
    }

    @Test
    fun missingAuditLogTable() {
        val analysis = checkNotNull(analyze("Schema validation: missing table [kiwi_audit_log]"))
        analysis.assertInAction("classpath:db/changelog/db.audit-log-master.xml")
    }

    @Test
    fun ignoresApplicationTables() {
        assertNull(analyze("Schema validation: missing table [todo_item]"))
        assertNull(analyze("Schema validation: wrong column type encountered in column [id] in table [kiwi_file]"))
    }

    @Test
    fun registeredAsFailureAnalyzer() {
        // Other analyzers require constructor arguments, thus only resolve the factory names
        val registered = javaClass.classLoader.getResources(SpringFactoriesLoader.FACTORIES_RESOURCE_LOCATION)
            .toList()
            .map { url -> PropertiesLoaderUtils.loadProperties(UrlResource(url)) }
            .mapNotNull { properties -> properties.getProperty(FailureAnalyzer::class.java.name) }
            .flatMap { names -> names.split(',').map { it.trim() } }

        assertTrue(KiwiMissingTableFailureAnalyzer::class.java.name in registered, registered.toString())
    }

    private fun FailureAnalysis.assertInDescription(expected: String) {
        assertTrue(description.contains(expected, ignoreCase = true), description)
    }

    private fun FailureAnalysis.assertInAction(expected: String) {
        val actual = action.orEmpty()
        assertTrue(actual.contains(expected, ignoreCase = true), actual)
    }
}
