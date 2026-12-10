package de.kiwi.framework.infrastructure.security

import de.kiwi.api.domain.withUserId
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.userdetails.User

class SpringUserDescriptorTest {
    private val userId = 12345L
    private val user = User(
        "test@localhost",
        "this is not a password!",
        setOf(SimpleGrantedAuthority("ROLE_USER"), SimpleGrantedAuthority("ROLE_AUDITOR")),
    )

    @Test
    fun userDescriptorWithId() {
        val userWithId = user.withUserId(userId)
        val userDescriptor = SpringUserDescriptor(userWithId)

        assertEquals(userId, userDescriptor.userId)
        assertEquals("test@localhost", userDescriptor.username)
        assertEquals(true, userDescriptor.authenticated)
        assertEquals(setOf("USER", "AUDITOR"), userDescriptor.roles)
        assertSame(userWithId, userDescriptor.principal)
    }

    @Test
    fun rolePrefixIsRemoved() {
        val springUser = User.withUsername("admin").password("-").roles("USER", "ADMIN").build()
        assertEquals(setOf("ROLE_USER", "ROLE_ADMIN"), springUser.authorities.map { it.authority }.toSet())

        val userDescriptor = SpringUserDescriptor(springUser)
        assertEquals(setOf("USER", "ADMIN"), userDescriptor.roles)
        assertTrue(userDescriptor.isAdmin)

        // Authorities are kept as-is with an empty prefix
        assertEquals(setOf("ROLE_USER", "ROLE_ADMIN"), SpringUserDescriptor(springUser, rolePrefix = "").roles)
    }

    @Test
    fun onlyPrefixedAuthoritiesAreRoles() {
        // Bare authorities, and authorities of Spring Security's factors and OAuth2 scopes, aren't roles
        val springUser = User.withUsername("user").password("-")
            .authorities("ROLE_USER", "ADMIN", "FACTOR_PASSWORD", "SCOPE_read", "ROLE_")
            .build()

        val userDescriptor = SpringUserDescriptor(springUser)
        assertEquals(setOf("USER"), userDescriptor.roles)
        assertFalse(userDescriptor.isAdmin)

        // All authorities are roles with an empty prefix
        assertEquals(
            setOf("ROLE_USER", "ADMIN", "FACTOR_PASSWORD", "SCOPE_read", "ROLE_"),
            SpringUserDescriptor(springUser, rolePrefix = "").roles,
        )
    }

    @Test
    fun userDescriptorWithoutId() {
        val userDescriptor = SpringUserDescriptor(user)

        assertNull(userDescriptor.userId)
        assertEquals("test@localhost", userDescriptor.username)
        assertEquals(true, userDescriptor.authenticated)
        assertEquals(setOf("USER", "AUDITOR"), userDescriptor.roles)
        assertSame(user, userDescriptor.principal)
    }
}
