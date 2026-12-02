package de.kiwi.api.schema

import de.kiwi.api.application.service.UserDescriptorProvider
import de.kiwi.api.domain.UserDescriptor
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock

/**
 * Composition of field access controls, in particular of decorators like the negation, which must keep their
 * behaviour when composed (regression: interface delegation forwarded `or`/`and`/`not` to the negated delegate).
 */
class FieldAccessControlCompositionTest {
    private val context = mock<FieldAccessControl.Context<Any>>()
    private val user = UserDescriptor.SYSTEM

    private val allowed = FieldAccessControl<Any> { _, _ -> true }
    private val denied = FieldAccessControl<Any> { _, _ -> false }

    private fun FieldAccessControl<Any>.check() = checkAccess(context, user)

    @AfterEach
    fun cleanup() = UserDescriptorProvider.cleanupInstance()

    @Test
    fun negate() {
        assertFalse((!allowed).check())
        assertTrue((!denied).check())
    }

    @Test
    fun doubleNegation() {
        assertTrue((!!allowed).check())
        assertFalse((!!denied).check())
    }

    @Test
    fun negationComposedWithOr() {
        // (!denied) or denied == true, previously evaluated as (denied or denied)
        assertTrue(((!denied) or denied).check())
        assertFalse(((!allowed) or denied).check())
    }

    @Test
    fun negationComposedWithAnd() {
        // (!denied) and allowed == true, previously evaluated as (denied and allowed)
        assertTrue(((!denied) and allowed).check())
        assertFalse(((!allowed) and allowed).check())
    }

    @Test
    fun negationWithGlobalUser() {
        // One-argument checkAccess resolves the global user, and must apply the negation as well
        UserDescriptorProvider.provideInstance { user }
        assertFalse((!allowed).checkAccess(context))
        assertTrue((!denied).checkAccess(context))
    }

    @Test
    fun negationKeepsRequirements() {
        val column = mock<ColumnField<Any, String, String>>()
        val control = FieldAccessControl<Any>(require = { add(column) }) { _, _ -> true }
        assertEquals(control.requirements, (!control).requirements)
    }
}
