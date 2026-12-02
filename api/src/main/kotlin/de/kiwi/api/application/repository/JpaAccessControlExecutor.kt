package de.kiwi.api.application.repository

import de.kiwi.api.domain.AccessControl
import de.kiwi.api.domain.AccessDenied
import de.kiwi.api.domain.UserDescriptor
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.jpa.domain.PredicateSpecification
import org.springframework.data.jpa.domain.Specification
import org.springframework.data.jpa.repository.JpaSpecificationExecutor
import org.springframework.data.jpa.repository.JpaSpecificationExecutor.SpecificationFluentQuery
import org.springframework.transaction.annotation.Transactional
import java.util.*
import kotlin.jvm.optionals.getOrNull

/**
 * Repository fragment providing queries restricted by an [AccessControl] for a given [UserDescriptor].
 * Add it to a Spring Data JPA repository interface to use it, the implementation is contributed to the repository
 * by the auto-configuration `KiwiJpaAccessControlAutoConfiguration` of the Kiwi framework:
 * ```kotlin
 * interface ExampleRepository : JpaRepository<Example, ExampleId>, JpaAccessControlExecutor<Example, ExampleId>
 * ```
 *
 * The methods correspond to the methods of [JpaRepository][org.springframework.data.jpa.repository.JpaRepository] and
 * [JpaSpecificationExecutor], with `Authorized` inserted after the verb (`find`, `findAll`, `findOne`, `count`,
 * `exists`) and before a `By…` suffix, e.g. `findAll` → `findAllAuthorized`, `findById` → `findAuthorizedById`.
 * Each method combines its query with the [AccessControl] restriction using conjunction, so only entities matching
 * both are returned, counted, or checked. This applies to the count query of a page as well.
 *
 * Every method accepts these parameters:
 * - `accessControl`: The [AccessControl] restricting the entities accessible to the user
 * - `user`: The user to check the access for. If `null`, the current user of the
 *   [UserDescriptorProvider][de.kiwi.api.application.service.UserDescriptorProvider] is used,
 *   or [UserDescriptor.ANONYMOUS] if there is none.
 * - `allowAdmin`: If `true` (default), admin users ([UserDescriptor.isAdmin]) are granted unrestricted access,
 *   see [AccessControl.adminOrCheckAuthorized].
 *
 * The queries are executed by Spring Data JPA, within a read-only transaction unless called within an existing
 * transaction. Repository method annotations like `@Lock`, `@QueryHints`, `@EntityGraph` and `@Meta` are applied
 * if a method of this interface is redeclared with these annotations in the repository interface.
 *
 * The `-ById` methods require an entity with a single ID attribute (e.g. an `@EmbeddedId`), not an `@IdClass`.
 *
 * @param T Entity type
 * @param ID Entity ID type
 */
@Transactional(readOnly = true)
interface JpaAccessControlExecutor<T : Any, ID : Any> {

    //#region Methods corresponding to JpaRepository

    /** Find all entities accessible to the user */
    fun findAllAuthorized(
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): List<T> = findAllAuthorized(
        specification = Specification.unrestricted(),
        accessControl = accessControl,
        user = user,
        allowAdmin = allowAdmin,
    )

    /** Find all entities accessible to the user, ordered by the given [sort] */
    fun findAllAuthorized(
        sort: Sort,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): List<T> = findAllAuthorized(
        specification = Specification.unrestricted(),
        sort = sort,
        accessControl = accessControl,
        user = user,
        allowAdmin = allowAdmin,
    )

    /** Find a page of the entities accessible to the user */
    fun findAllAuthorized(
        pageable: Pageable,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): Page<T> = findAllAuthorized(
        specification = Specification.unrestricted(),
        pageable = pageable,
        accessControl = accessControl,
        user = user,
        allowAdmin = allowAdmin,
    )

    /**
     * Find an entity by its [id], if it exists and is accessible to the user.
     * @return The entity, or [Optional.empty] if it doesn't exist or is not accessible
     */
    fun findAuthorizedById(
        id: ID,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): Optional<T>

    /**
     * Find all entities with the given [ids] which are accessible to the user, skipping unknown and inaccessible IDs.
     * All IDs are passed to a single `IN` predicate, so the number of IDs is limited by the database
     * (e.g. 1000 for Oracle, 2100 parameters for SQL Server), like for `CrudRepository.findAllById`.
     */
    fun findAllAuthorizedById(
        ids: Iterable<ID>,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): List<T>

    /** Check if an entity with the given [id] exists and is accessible to the user */
    fun existsAuthorizedById(
        id: ID,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): Boolean

    /** Count all entities accessible to the user */
    fun countAuthorized(
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): Long = countAuthorized(
        specification = Specification.unrestricted(),
        accessControl = accessControl,
        user = user,
        allowAdmin = allowAdmin,
    )

    //#endregion
    //#region Methods corresponding to JpaSpecificationExecutor

    /**
     * Find a single entity matching the [specification] and accessible to the user.
     * @return The entity, or [Optional.empty] if no accessible entity matches
     * @throws org.springframework.dao.IncorrectResultSizeDataAccessException if multiple accessible entities match
     * @see JpaSpecificationExecutor.findOne
     */
    fun findOneAuthorized(
        specification: PredicateSpecification<T>,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): Optional<T> = findOneAuthorized(
        specification = Specification.where(specification),
        accessControl = accessControl,
        user = user,
        allowAdmin = allowAdmin,
    )

    /**
     * Find a single entity matching the [specification] and accessible to the user.
     * @return The entity, or [Optional.empty] if no accessible entity matches
     * @throws org.springframework.dao.IncorrectResultSizeDataAccessException if multiple accessible entities match
     * @see JpaSpecificationExecutor.findOne
     */
    fun findOneAuthorized(
        specification: Specification<T>,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): Optional<T>

    /**
     * Find all entities matching the [specification] and accessible to the user.
     * @see JpaSpecificationExecutor.findAll
     */
    fun findAllAuthorized(
        specification: PredicateSpecification<T>,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): List<T> = findAllAuthorized(
        specification = Specification.where(specification),
        accessControl = accessControl,
        user = user,
        allowAdmin = allowAdmin,
    )

    /**
     * Find all entities matching the [specification] and accessible to the user.
     * @see JpaSpecificationExecutor.findAll
     */
    fun findAllAuthorized(
        specification: Specification<T>,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): List<T> = findAllAuthorized(
        specification = specification,
        sort = Sort.unsorted(),
        accessControl = accessControl,
        user = user,
        allowAdmin = allowAdmin,
    )

    /**
     * Find all entities matching the [specification] and accessible to the user, ordered by the given [sort].
     * @see JpaSpecificationExecutor.findAll
     */
    fun findAllAuthorized(
        specification: Specification<T>,
        sort: Sort,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): List<T>

    /**
     * Find a page of the entities matching the [specification] and accessible to the user.
     * @see JpaSpecificationExecutor.findAll
     */
    fun findAllAuthorized(
        specification: Specification<T>,
        pageable: Pageable,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): Page<T>

    /**
     * Find a page of the entities matching the [specification] and accessible to the user,
     * using a separate [countSpecification] for the total count query, e.g. if the [specification] contains fetch
     * joins. The access-control restriction is applied to the count query as well.
     * @see JpaSpecificationExecutor.findAll
     */
    fun findAllAuthorized(
        specification: Specification<T>,
        countSpecification: Specification<T>,
        pageable: Pageable,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): Page<T>

    /**
     * Count the entities matching the [specification] and accessible to the user.
     * @see JpaSpecificationExecutor.count
     */
    fun countAuthorized(
        specification: PredicateSpecification<T>,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): Long = countAuthorized(
        specification = Specification.where(specification),
        accessControl = accessControl,
        user = user,
        allowAdmin = allowAdmin,
    )

    /**
     * Count the entities matching the [specification] and accessible to the user.
     * @see JpaSpecificationExecutor.count
     */
    fun countAuthorized(
        specification: Specification<T>,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): Long

    /**
     * Check if any entity matches the [specification] and is accessible to the user.
     * @see JpaSpecificationExecutor.exists
     */
    fun existsAuthorized(
        specification: PredicateSpecification<T>,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): Boolean = existsAuthorized(
        specification = Specification.where(specification),
        accessControl = accessControl,
        user = user,
        allowAdmin = allowAdmin,
    )

    /**
     * Check if any entity matches the [specification] and is accessible to the user.
     * @see JpaSpecificationExecutor.exists
     */
    fun existsAuthorized(
        specification: Specification<T>,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): Boolean

    /**
     * Query the entities matching the [specification] and accessible to the user using the fluent query API,
     * e.g. for projections, limits, sorting, paging, scrolling and streaming:
     * ```kotlin
     * val names = repository.findAuthorizedBy(specification, accessControl, user) { query ->
     *     query.sortBy(Sort.by("name")).limit(10).`as`(NameOnly::class.java).all()
     * }
     * ```
     * @see JpaSpecificationExecutor.findBy
     */
    fun <R> findAuthorizedBy(
        specification: PredicateSpecification<T>,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
        queryFunction: (SpecificationFluentQuery<T>) -> R,
    ): R = findAuthorizedBy(
        specification = Specification.where(specification),
        accessControl = accessControl,
        user = user,
        allowAdmin = allowAdmin,
        queryFunction = queryFunction,
    )

    /**
     * Query the entities matching the [specification] and accessible to the user using the fluent query API,
     * e.g. for projections, limits, sorting, paging, scrolling and streaming:
     * ```kotlin
     * val page = repository.findAuthorizedBy(specification, accessControl, user) { query -> query.page(pageable) }
     * ```
     * @see JpaSpecificationExecutor.findBy
     */
    fun <R> findAuthorizedBy(
        specification: Specification<T>,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
        queryFunction: (SpecificationFluentQuery<T>) -> R,
    ): R

    //#endregion
    //#region Deprecated

    @Deprecated(
        message = "Renamed for consistency with JpaRepository",
        replaceWith = ReplaceWith("findAllAuthorized(accessControl, user, allowAdmin)"),
    )
    fun findAuthorized(
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): List<T> = findAllAuthorized(accessControl, user, allowAdmin)

    @Deprecated(
        message = "Renamed for consistency with JpaRepository",
        replaceWith = ReplaceWith("findAllAuthorized(sort, accessControl, user, allowAdmin)"),
    )
    fun findAuthorized(
        sort: Sort,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): List<T> = findAllAuthorized(sort, accessControl, user, allowAdmin)

    @Deprecated(
        message = "Renamed for consistency with JpaRepository",
        replaceWith = ReplaceWith("findAllAuthorized(pageable, accessControl, user, allowAdmin)"),
    )
    fun findAuthorized(
        pageable: Pageable,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): Page<T> = findAllAuthorized(pageable, accessControl, user, allowAdmin)

    @Deprecated(
        message = "Renamed for consistency with JpaRepository",
        replaceWith = ReplaceWith("findAllAuthorizedById(ids, accessControl, user, allowAdmin)"),
    )
    fun findAuthorizedByIds(
        ids: Iterable<ID>,
        accessControl: AccessControl<T>,
        user: UserDescriptor? = null,
        allowAdmin: Boolean = true,
    ): List<T> = findAllAuthorizedById(ids, accessControl, user, allowAdmin)

    //#endregion
}

/**
 * Like [JpaAccessControlExecutor.findAuthorizedById], but throws [AccessDenied] if the entity doesn't exist or
 * is not accessible to the given [user].
 * @throws AccessDenied if the entity doesn't exist or is not accessible
 */
fun <T : Any, ID : Any> JpaAccessControlExecutor<T, ID>.requireAuthorizedById(
    id: ID,
    accessControl: AccessControl<T>,
    user: UserDescriptor,
    allowAdmin: Boolean = true,
): T {
    return findAuthorizedById(id, accessControl, user, allowAdmin)
        .getOrNull() ?: throw AccessDenied(user)
}
