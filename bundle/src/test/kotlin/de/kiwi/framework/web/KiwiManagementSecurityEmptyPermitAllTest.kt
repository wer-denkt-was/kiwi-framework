package de.kiwi.framework.web

import de.kiwi.api.application.service.UserDescriptorProvider
import de.kiwi.api.domain.UserDescriptor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Bean
import org.springframework.http.HttpStatus
import org.springframework.web.client.RestClient
import org.springframework.web.client.toEntity

private const val TEST_USERNAME = "management"
private const val TEST_PASSWORD = "Open Sesame!"

/**
 * An empty `permit-all-endpoints` set must require authentication for all endpoints.
 * Regression: `EndpointRequest.to()` without endpoint ids matches all endpoints, which made every endpoint public.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "kiwi.web.management-security.enabled=true",
        "kiwi.web.management-security.management-username=$TEST_USERNAME",
        "kiwi.web.management-security.management-password=$TEST_PASSWORD",
        "kiwi.web.management-security.management-password-encoding=plain",
        "kiwi.web.management-security.permit-all-endpoints=",
        "management.endpoints.web.exposure.include=*",
        "spring.mustache.check-template-location=false",
        "spring.jpa.open-in-view=false",
    ]
)
class KiwiManagementSecurityEmptyPermitAllTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    class KiwiManagementSecurityEmptyPermitAllTestApplicationConfig {

        @Bean
        fun userDescriptorProvider() = UserDescriptorProvider { UserDescriptor.ANONYMOUS }
    }

    @LocalServerPort
    private var localPort: Int = 0

    private lateinit var testClient: RestClient

    @BeforeEach
    fun setUp() {
        testClient = RestClient.builder()
            .baseUrl("http://127.0.0.1:$localPort")
            .defaultStatusHandler { _ -> true } // Don't throw Exception on HTTP error status
            .build()
    }

    @ParameterizedTest
    @ValueSource(strings = ["/actuator/health", "/actuator/info", "/actuator/env", "/actuator/loggers"])
    fun denyAnonymousRequest(endpoint: String) {
        val responseEntity = testClient.get().uri(endpoint).retrieve().toEntity<String>()
        assertEquals(HttpStatus.UNAUTHORIZED, responseEntity.statusCode)
    }

    @ParameterizedTest
    @ValueSource(strings = ["/actuator/health", "/actuator/info"])
    fun allowAuthenticatedRequest(endpoint: String) {
        val responseEntity = testClient.get().uri(endpoint)
            .headers { it.setBasicAuth(TEST_USERNAME, TEST_PASSWORD) }
            .retrieve().toEntity<String>()
        assertEquals(HttpStatus.OK, responseEntity.statusCode)
    }
}
