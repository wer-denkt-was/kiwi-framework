package de.kiwi.framework.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.boot.WebApplicationType
import org.springframework.boot.builder.SpringApplicationBuilder

/**
 * A missing, blank or wrongly encoded management password fails the application startup.
 */
class KiwiManagementSecurityPasswordTest {

    private fun startupFailure(password: String): Throwable {
        val exception = assertThrows<Exception> {
            SpringApplicationBuilder(KiwiManagementSecurityConfigTest.KiwiManagementSecurityConfigTestApplicationConfig::class.java)
                .web(WebApplicationType.SERVLET)
                .properties(
                    "server.port=0",
                    "kiwi.web.management-security.enabled=true",
                    "kiwi.web.management-security.management-password=$password",
                    "spring.mustache.check-template-location=false",
                    "spring.jpa.open-in-view=false",
                )
                .run()
                .close()
        }
        return generateSequence<Throwable>(exception) { it.cause }.last()
    }

    @Test
    fun blankPasswordFailsStartup() {
        assertEquals("Missing kiwi.web.management-security.management-password", startupFailure("").message)
    }

    @Test
    fun bcryptHashStartsApplication() {
        SpringApplicationBuilder(KiwiManagementSecurityConfigTest.KiwiManagementSecurityConfigTestApplicationConfig::class.java)
            .web(WebApplicationType.SERVLET)
            .properties(
                "server.port=0",
                "kiwi.web.management-security.enabled=true",
                "kiwi.web.management-security.management-password=" +
                    "\$2a\$10\$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy",
                "spring.mustache.check-template-location=false",
                "spring.jpa.open-in-view=false",
            )
            .run()
            .close()
    }

    @Test
    fun plainPasswordWithBCryptEncodingFailsStartupWithoutDisclosingIt() {
        val message = startupFailure("my-plain-secret").message.orEmpty()
        assertTrue("is not a BCrypt hash" in message) { message }
        assertFalse("my-plain-secret" in message) { message }
    }
}
