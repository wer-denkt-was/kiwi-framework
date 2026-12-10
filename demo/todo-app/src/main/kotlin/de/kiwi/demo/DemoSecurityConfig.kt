package de.kiwi.demo

import de.kiwi.api.domain.Roles
import de.kiwi.storage.infrastructure.local.LocalFileStorageService
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.core.userdetails.User
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.provisioning.InMemoryUserDetailsManager
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.csrf.CookieCsrfTokenRepository
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler
import org.springframework.web.servlet.config.annotation.CorsRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

@Configuration
@EnableWebSecurity
class DemoSecurityConfig : WebMvcConfigurer {
    @Bean
    fun passwordEncoder(): PasswordEncoder {
        return BCryptPasswordEncoder()
    }

    @Bean
    fun userDetailsService(passwordEncoder: PasswordEncoder): UserDetailsService {
        return InMemoryUserDetailsManager(
            User.withUsername("user")
                .password(passwordEncoder.encode("user"))
                .roles(Roles.USER)
                .build(),

            User.withUsername("admin")
                .password(passwordEncoder.encode("admin"))
                .roles(Roles.USER, Roles.ADMIN) // Granted authorities ROLE_USER and ROLE_ADMIN
                .build()
        )
    }

    /**
     * Security of the demo:
     * - Users authenticate with a session (form login), or HTTP Basic (e.g. for API tools).
     * - CSRF protection is enabled, as the session cookie (and cached HTTP Basic credentials) are sent by browsers
     *   automatically: The token is provided in the `XSRF-TOKEN` cookie, clients send it back in the `X-XSRF-TOKEN`
     *   header with each modifying request (e.g. Axios does so by default).
     * - Files of the local file storage are authorized by their signed URI (or public access), not by the user, so
     *   links to files work without a session, e.g. in e-mails.
     */
    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain {
        http {
            cors { }
            httpBasic { }
            formLogin { permitAll = true }
            logout { permitAll = true }
            csrf {
                csrfTokenRepository = CookieCsrfTokenRepository.withHttpOnlyFalse()
                csrfTokenRequestHandler = CsrfTokenRequestAttributeHandler()
            }
            authorizeHttpRequests {
                authorize("${LocalFileStorageService.LOCAL_STORAGE_ENDPOINT}/**", permitAll)
                authorize(anyRequest, authenticated)
            }
        }
        return http.build()
    }
}
