package de.kiwi.framework.infrastructure.olap

import de.kiwi.framework.infrastructure.util.ClassPathScannerUtil
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.persistence.autoconfigure.EntityScan
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

class SpringAnalyticalReportProviderTest {

    @Configuration
    @EntityScan("de.kiwi.testing.duplicates")
    class DuplicateReportsConfig {
        @Bean
        fun classPathScanner() = ClassPathScannerUtil()

        @Bean
        fun analyticalReportProvider(classPathScanner: ClassPathScannerUtil) =
            SpringAnalyticalReportProvider(classPathScanner)
    }

    @Test
    fun duplicateReportsFailStartup() {
        ApplicationContextRunner().withUserConfiguration(DuplicateReportsConfig::class.java).run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).rootCause()
                .isInstanceOf(IllegalStateException::class.java)
                .hasMessageContaining("Duplicate analytical report query classes found for entity types")
                .hasMessageContaining("de.kiwi.testing.duplicates.FirstPublisherReport")
                .hasMessageContaining("de.kiwi.testing.duplicates.SecondPublisherReport")
        }
    }
}
