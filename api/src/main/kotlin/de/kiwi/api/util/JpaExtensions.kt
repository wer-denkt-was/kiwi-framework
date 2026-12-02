package de.kiwi.api.util

import de.kiwi.api.domain.AccessControlSpecification
import de.kiwi.api.domain.EntityNotFound
import jakarta.persistence.EntityManager
import jakarta.persistence.criteria.*
import jakarta.persistence.metamodel.CollectionAttribute
import jakarta.persistence.metamodel.ListAttribute
import jakarta.persistence.metamodel.MapAttribute
import jakarta.persistence.metamodel.SetAttribute
import jakarta.persistence.metamodel.SingularAttribute
import org.hibernate.query.sqm.tree.domain.SqmPath
import org.springframework.data.jpa.domain.PredicateSpecification
import org.springframework.data.jpa.domain.Specification
import org.springframework.data.repository.CrudRepository
import org.springframework.util.ClassUtils
import kotlin.jvm.optionals.getOrNull
import kotlin.reflect.KProperty1

/**
 * Retrieve an entity by its [ID] using [CrudRepository.findById],
 * or throw an [EntityNotFound] exception if none was found.
 * @see CrudRepository.findById
 * @see EntityNotFound
 */
inline fun <reified T : Any, ID : Any> CrudRepository<T, ID>.requireById(id: ID): T =
    findById(id).getOrNull() ?: throw EntityNotFound<T>(id)

/**
 * Reified version of [EntityManager.find].
 */
inline fun <reified T> EntityManager.find(id: Any): T? = find(T::class.java, id)

/**
 * Execute [EntityManager.flush] followed by [EntityManager.clear].
 */
fun EntityManager.flushAndClear() {
    flush()
    clear()
}

/**
 * Convenience function for creating [Specification]s using a [CriteriaDsl] (extending [CriteriaBuilder]) as context.
 * The resulting specification is an [AccessControlSpecification], so it can also be applied within subqueries,
 * in which case [CriteriaDsl.abstractQuery] is the enclosing subquery, and [CriteriaDsl.queryOrNull] is `null`.
 * Use [CriteriaDsl.abstractQuery] to create subqueries, which works for queries and subqueries alike.
 * @see predicate
 */
fun <E : Any> where(filter: DslSpecification<E>): Specification<E> =
    AccessControlSpecification { from, abstractQuery, builder ->
        CriteriaDsl(builder, abstractQuery).filter(from)
    }

/**
 * Specification function with a [CriteriaDsl] receiver, creating a [Predicate] for a query [Root].
 * Returning `null` specifies no restriction.
 * @see where
 */
typealias DslSpecification<E> = CriteriaDsl.(Root<E>) -> Predicate?

/**
 * Convenience function for creating query-independent [PredicateSpecification]s using the [CriteriaBuilder] as context.
 *
 * Use this for leaf conditions which don't need access to the query, e.g. to create subqueries:
 * A [PredicateSpecification] can be applied to queries, subqueries (e.g. as part of an access control),
 * and also to joined paths, because it accepts any [From] instead of a query [Root].
 * @see where
 */
fun <E : Any> predicate(filter: DslPredicateSpecification<E>): PredicateSpecification<E> =
    PredicateSpecification { from, builder -> builder.filter(from) }

/**
 * Predicate function with a [CriteriaBuilder] receiver, creating a [Predicate] for a [From] path,
 * which may be a query [Root] or a [Join]. Returning `null` specifies no restriction.
 * @see predicate
 */
typealias DslPredicateSpecification<E> = CriteriaBuilder.(From<*, E>) -> Predicate?

private val hibernateSqmPathPresent =
    ClassUtils.isPresent("org.hibernate.query.sqm.tree.domain.SqmPath", null)

/**
 * Resolve an attribute path by name, which may also be declared by a subtype of this path's entity type.
 * Since Hibernate 7, subtype attributes are only resolved when requested explicitly using [SqmPath.get],
 * otherwise this falls back to the standard [Path.get].
 */
@Suppress("UNCHECKED_CAST")
internal fun <Y> Path<*>.getIncludingSubtypes(attributeName: String): Path<Y> =
    if (hibernateSqmPathPresent && this is SqmPath<*>) get(attributeName, true) as Path<Y>
    else get(attributeName)

/**
 * Extension of [CriteriaBuilder] that marks the implementor is wrapping an underlying
 * CriteriaBuilder delegate, which can be accessed using [unwrap].
 */
interface CriteriaBuilderWrapper : CriteriaBuilder {
    fun unwrap(): CriteriaBuilder
}

/**
 * Convenience extension of [CriteriaBuilder] providing access to the associated query.
 *
 * The query is an [AbstractQuery], which is either a top-level [CriteriaQuery],
 * or a [Subquery] if the predicate is created within a subquery (e.g. as part of an access-control rule).
 */
class CriteriaDsl(
    val builder: CriteriaBuilder,
    /**
     * The query the predicate is created for: either a top-level [CriteriaQuery], or a [Subquery].
     * Use this to create subqueries using [AbstractQuery.subquery], or to access the query roots.
     */
    val abstractQuery: AbstractQuery<*>,
) : CriteriaBuilderWrapper, CriteriaBuilder by builder {

    /** The top-level [CriteriaQuery], or `null` if the predicate is created within a [Subquery] */
    val queryOrNull: CriteriaQuery<*>?
        get() = abstractQuery as? CriteriaQuery<*>

    /**
     * The top-level [CriteriaQuery], failing with an [IllegalStateException] if the predicate is created within a
     * [Subquery], e.g. as part of an access-control rule derived using `childAccess`.
     */
    @Deprecated(
        message = "Fails within subqueries, use abstractQuery (e.g. to create subqueries) or queryOrNull instead",
        replaceWith = ReplaceWith("abstractQuery"),
    )
    val query: CriteriaQuery<*>
        get() = checkNotNull(queryOrNull) { "Missing CriteriaQuery" }

    /**
     * `true` if the predicate is created for a top-level [CriteriaQuery] selecting the entities of one of its roots.
     * `false` for count-, exists-, projection- and tuple-queries, and within [Subquery]s.
     *
     * Fetch joins ([From.fetch]) are only valid in entity queries, so check this before adding them:
     * Spring Data JPA applies the same specification to the entity query and to the count query of a page.
     */
    val isEntityQuery: Boolean
        get() = queryOrNull
            ?.let { query -> query.roots.any { query.selectsEntity(it) } }
            ?: false

    override fun unwrap() = builder
}

/** Check if this query selects the entity of the given [From] path, judging by the query result type */
internal fun CriteriaQuery<*>.selectsEntity(from: From<*, *>): Boolean {
    val rt: Class<*> = resultType ?: return false
    return rt != Any::class.java && rt.isAssignableFrom(from.javaType)
}

/**
 * Convenience function to completely unwrap a [CriteriaBuilder] that may be wrapped
 * (e.g. as a [CriteriaBuilderWrapper] or [CriteriaDsl]) recursively, returning
 * the actual underlying CriteriaBuilder instance.
 */
fun CriteriaBuilder.unwrapCompletely(): CriteriaBuilder = when (this) {
    is CriteriaDsl -> builder.unwrapCompletely()
    is CriteriaBuilderWrapper -> unwrap().unwrapCompletely()
    else -> this
}

/**
 * Convenience function to [completely unwrap][unwrapCompletely] and attempt to cast this [CriteriaBuilder]
 * into a specialized sub-interface to access non-standard JPA functionality, i.e.
 * use the Hibernate-specific `org.hibernate.query.criteria.HibernateCriteriaBuilder`.
 */
inline fun <reified X : CriteriaBuilder> CriteriaBuilder.trySpecialized(): X? {
    val underlying = unwrapCompletely()
    return underlying as? X
}

/**
 * Get an existing [Join] for the given attribute, or add a new join to this [Path],
 * if this path is a [From] expression. Otherwise, [Path.get] the given attribute.
 */
fun <E : Any, R> Path<E>.reusableJoin(property: KProperty1<*, R>, joinType: JoinType): Path<R> {
    return reusableJoin(property.name, joinType)
}

/**
 * Get an existing [Join] for the given attribute, or add a new join to this [Path],
 * if this path is a [From] expression. Otherwise, [Path.get] the given attribute.
 */
fun <E, R> Path<E>.reusableJoin(attributeName: String, joinType: JoinType): Path<R> {
    // Only possible if the base path is a from- or join-expression
    if (this !is From<*, E>) {
        return get(attributeName)
    }

    // Reuse existing join path if join type and joined attribute match
    // Otherwise, add a new join to the from-expression
    val existing = joins.find { (it.joinType == joinType) && (it.attribute.name == attributeName) }

    @Suppress("UNCHECKED_CAST")
    return existing as Join<E, R>?
        ?: joinIncludingSubtypes(attributeName, joinType)
}

/**
 * Join an attribute by name, which may also be declared by a subtype of this path's entity type.
 * Since Hibernate 7, [From.join] by attribute name does not resolve subtype attributes,
 * so singular and plural attributes are resolved explicitly, and joined using the resolved attribute instead.
 * Without Hibernate, this falls back to the standard [From.join] by attribute name.
 */
@Suppress("UNCHECKED_CAST")
fun <E, R> From<*, E>.joinIncludingSubtypes(attributeName: String, joinType: JoinType): Join<E, R> {
    if (hibernateSqmPathPresent && this is SqmPath<*>) {
        when (val attribute = referencedPathSource.getSubPathSource(attributeName, true)) {
            is SingularAttribute<*, *> -> return join(attribute as SingularAttribute<in E, R>, joinType)
            is SetAttribute<*, *> -> return join(attribute as SetAttribute<in E, R>, joinType)
            is ListAttribute<*, *> -> return join(attribute as ListAttribute<in E, R>, joinType)
            is MapAttribute<*, *, *> -> return join(attribute as MapAttribute<in E, Any?, R>, joinType)
            is CollectionAttribute<*, *> -> return join(attribute as CollectionAttribute<in E, R>, joinType)
        }
    }
    return join(attributeName, joinType)
}
