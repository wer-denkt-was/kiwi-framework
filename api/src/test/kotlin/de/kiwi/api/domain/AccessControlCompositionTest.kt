package de.kiwi.api.domain

import jakarta.persistence.criteria.AbstractQuery
import jakarta.persistence.criteria.CriteriaBuilder
import jakarta.persistence.criteria.CriteriaQuery
import jakarta.persistence.criteria.Predicate
import jakarta.persistence.criteria.Root
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.springframework.data.jpa.domain.PredicateSpecification
import org.springframework.data.jpa.domain.Specification

/**
 * Composition of access controls, where a `null` predicate is unrestricted access as a whole,
 * but ignored as an operand of a disjunction (it never grants unrestricted access by itself).
 */
class AccessControlCompositionTest {
    private val restricted = mock<Predicate>()
    private val other = mock<Predicate>()
    private val disjunction = mock<Predicate>()
    private val conjunction = mock<Predicate>()
    private val alwaysFalse = mock<Predicate>()
    private val negated = mock<Predicate>()

    private val builder = mock<CriteriaBuilder> {
        on { or(restricted, other) } doReturn disjunction
        on { and(restricted, other) } doReturn conjunction
        on { disjunction() } doReturn alwaysFalse
        on { not(restricted) } doReturn negated
    }

    private val root = mock<Root<Any>>()
    private val query = mock<AbstractQuery<*>>()
    private val criteriaQuery = mock<CriteriaQuery<*>>()

    private val restrictedAccess = AccessControl { AccessControlSpecification { _, _, _ -> restricted } }
    private val otherAccess = AccessControl { AccessControlSpecification { _, _, _ -> other } }
    private val unrestrictedAccess = AccessControl { AccessControlSpecification { _, _, _ -> null } }

    private fun AccessControl<Any>.predicate(query: AbstractQuery<*> = this@AccessControlCompositionTest.query) =
        checkAuthorized(UserDescriptor.SYSTEM).accessControlPredicate(root, query, builder)

    @Test
    fun or() {
        assertSame(disjunction, (restrictedAccess or otherAccess).predicate())
        assertSame(restricted, (restrictedAccess or unrestrictedAccess).predicate())
        assertSame(restricted, (unrestrictedAccess or restrictedAccess).predicate())
        assertNull((unrestrictedAccess or unrestrictedAccess).predicate())
    }

    @Test
    fun orPreconditionReturningNullGrantsNoAccess() {
        // Spring Data idiom: a specification returns null if its condition doesn't apply
        val noCondition = Specification<Any> { _, _, _ -> null }
        val noPredicateCondition = PredicateSpecification<Any> { _, _ -> null }
        assertSame(restricted, (restrictedAccess or noCondition).predicate(criteriaQuery))
        assertSame(restricted, (restrictedAccess or noPredicateCondition).predicate())
    }

    @Test
    fun not() {
        assertSame(negated, (!restrictedAccess).predicate())
    }

    @Test
    fun and() {
        assertSame(conjunction, (restrictedAccess and otherAccess).predicate())
        assertSame(restricted, (restrictedAccess and unrestrictedAccess).predicate())
        assertSame(restricted, (unrestrictedAccess and restrictedAccess).predicate())
    }

    @Test
    fun anyOfAndAllOf() {
        assertSame(disjunction, AccessControl.anyOf(restrictedAccess, otherAccess).predicate())
        assertSame(restricted, AccessControl.anyOf(restrictedAccess).predicate())
        assertSame(restricted, AccessControl.anyOf(restrictedAccess, unrestrictedAccess).predicate())
        assertNull(AccessControl.anyOf(unrestrictedAccess, unrestrictedAccess).predicate())
        assertSame(alwaysFalse, AccessControl.anyOf<Any>().predicate())

        assertSame(conjunction, AccessControl.allOf(restrictedAccess, otherAccess).predicate())
        assertSame(restricted, AccessControl.allOf(restrictedAccess, unrestrictedAccess).predicate())
        assertNull(AccessControl.allOf<Any>().predicate())
    }

    @Test
    fun sideEffectKeptOnComposition() {
        // Regression: interface delegation forwarded `or`/`and` to the undecorated delegate, dropping the side effect.
        // Side effects only apply to queries selecting the root entity, so use an entity query.
        val entityRoot = mock<Root<Any>> { on { javaType } doReturn SideEffectEntity::class.java }
        val entityQuery = mock<CriteriaQuery<SideEffectEntity>> {
            on { resultType } doReturn SideEffectEntity::class.java
            on { roots } doReturn setOf(entityRoot)
        }
        var applied = 0
        val withSideEffect = restrictedAccess.withSideEffect { applied++ }

        fun AccessControl<Any>.entityPredicate() =
            checkAuthorized(UserDescriptor.SYSTEM).accessControlPredicate(entityRoot, entityQuery, builder)

        assertSame(restricted, withSideEffect.entityPredicate())
        assertEquals(1, applied)

        assertSame(disjunction, (withSideEffect or otherAccess).entityPredicate())
        assertEquals(2, applied)

        assertSame(conjunction, (withSideEffect and otherAccess).entityPredicate())
        assertEquals(3, applied)

        // Not applied to other queries, e.g. the count query of a page
        assertSame(restricted, withSideEffect.predicate(criteriaQuery))
        assertEquals(3, applied)
    }

    private class SideEffectEntity
}
