package de.kiwi.framework.infrastructure.spring

import de.kiwi.api.application.repository.JpaAccessControlExecutor
import de.kiwi.api.application.service.UserDescriptorProvider
import de.kiwi.api.domain.AccessControl
import de.kiwi.api.domain.UserDescriptor
import jakarta.persistence.EntityManager
import jakarta.persistence.metamodel.SingularAttribute
import org.springframework.beans.factory.ObjectProvider
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.jpa.domain.PredicateSpecification
import org.springframework.data.jpa.domain.Specification
import org.springframework.data.jpa.repository.JpaSpecificationExecutor.SpecificationFluentQuery
import org.springframework.data.jpa.repository.query.EscapeCharacter
import org.springframework.data.jpa.repository.support.CrudMethodMetadata
import org.springframework.data.jpa.repository.support.JpaEntityInformation
import org.springframework.data.jpa.repository.support.JpaRepositoryConfigurationAware
import org.springframework.data.jpa.repository.support.SimpleJpaRepository
import org.springframework.data.projection.ProjectionFactory
import java.util.*

/**
 * Repository fragment implementing [JpaAccessControlExecutor] for a single repository,
 * contributed by [JpaAccessControlExecutorContributor].
 *
 * The queries are executed by a [SimpleJpaRepository] of the repository's domain type, combining the given
 * specification with the access-control specification. As a [JpaRepositoryConfigurationAware] fragment, it receives the
 * repository configuration from Spring Data JPA, and passes it on to the [SimpleJpaRepository]: the [CrudMethodMetadata]
 * (lock mode, query hints, entity graph and comment of the invoked repository method), the escape character, and the
 * projection factory.
 *
 * This fragment is not a Spring bean, so it can't declare transactions itself: The repository proxy applies the
 * `@Transactional(readOnly = true)` declared by the [JpaAccessControlExecutor] interface, using the repository's
 * transaction manager.
 */
class SpringJpaAccessControlExecutor<T : Any, ID : Any>(
    entityInformation: JpaEntityInformation<T, ID>,
    entityManager: EntityManager,
    private val userDescriptorProvider: ObjectProvider<UserDescriptorProvider>,
) : JpaAccessControlExecutor<T, ID>, JpaRepositoryConfigurationAware {

    private val repository = SimpleJpaRepository<T, ID>(entityInformation, entityManager)

    /** Resolved on first use, so entities with an `@IdClass` can still use the methods not based on the ID */
    @Suppress("UNCHECKED_CAST")
    private val idAttribute by lazy { entityInformation.requiredIdAttribute as SingularAttribute<in T, ID> }

    override fun setRepositoryMethodMetadata(metadata: CrudMethodMetadata) {
        repository.setRepositoryMethodMetadata(metadata)
    }

    override fun setEscapeCharacter(escapeCharacter: EscapeCharacter) {
        repository.setEscapeCharacter(escapeCharacter)
    }

    override fun setProjectionFactory(projectionFactory: ProjectionFactory) {
        repository.setProjectionFactory(projectionFactory)
    }

    override fun findAuthorizedById(
        id: ID,
        accessControl: AccessControl<T>,
        user: UserDescriptor?,
        allowAdmin: Boolean,
    ): Optional<T> {
        return repository.findOne(byId(id).authorized(accessControl, user, allowAdmin))
    }

    override fun findAllAuthorizedById(
        ids: Iterable<ID>,
        accessControl: AccessControl<T>,
        user: UserDescriptor?,
        allowAdmin: Boolean,
    ): List<T> {
        val idList = ids.toList().ifEmpty { return emptyList() }
        return repository.findAll(byIds(idList).authorized(accessControl, user, allowAdmin))
    }

    override fun existsAuthorizedById(
        id: ID,
        accessControl: AccessControl<T>,
        user: UserDescriptor?,
        allowAdmin: Boolean,
    ): Boolean {
        return repository.exists(byId(id).authorized(accessControl, user, allowAdmin))
    }

    override fun findOneAuthorized(
        specification: Specification<T>,
        accessControl: AccessControl<T>,
        user: UserDescriptor?,
        allowAdmin: Boolean,
    ): Optional<T> {
        return repository.findOne(specification.authorized(accessControl, user, allowAdmin))
    }

    override fun findAllAuthorized(
        specification: Specification<T>,
        sort: Sort,
        accessControl: AccessControl<T>,
        user: UserDescriptor?,
        allowAdmin: Boolean,
    ): List<T> {
        return repository.findAll(specification.authorized(accessControl, user, allowAdmin), sort)
    }

    override fun findAllAuthorized(
        specification: Specification<T>,
        pageable: Pageable,
        accessControl: AccessControl<T>,
        user: UserDescriptor?,
        allowAdmin: Boolean,
    ): Page<T> {
        return repository.findAll(specification.authorized(accessControl, user, allowAdmin), pageable)
    }

    override fun findAllAuthorized(
        specification: Specification<T>,
        countSpecification: Specification<T>,
        pageable: Pageable,
        accessControl: AccessControl<T>,
        user: UserDescriptor?,
        allowAdmin: Boolean,
    ): Page<T> {
        val accessSpecification = accessControl.toSpecification(user, allowAdmin)
        val entitySpecification = specification.and(accessSpecification)
        val countEntitySpecification =
            if (specification === countSpecification) entitySpecification
            else countSpecification.and(accessSpecification)
        return repository.findAll(entitySpecification, countEntitySpecification, pageable)
    }

    override fun countAuthorized(
        specification: Specification<T>,
        accessControl: AccessControl<T>,
        user: UserDescriptor?,
        allowAdmin: Boolean,
    ): Long {
        return repository.count(specification.authorized(accessControl, user, allowAdmin))
    }

    override fun existsAuthorized(
        specification: Specification<T>,
        accessControl: AccessControl<T>,
        user: UserDescriptor?,
        allowAdmin: Boolean,
    ): Boolean {
        return repository.exists(specification.authorized(accessControl, user, allowAdmin))
    }

    override fun <R> findAuthorizedBy(
        specification: Specification<T>,
        accessControl: AccessControl<T>,
        user: UserDescriptor?,
        allowAdmin: Boolean,
        queryFunction: (SpecificationFluentQuery<T>) -> R,
    ): R {
        val authorizedSpecification = specification.authorized(accessControl, user, allowAdmin)
        return repository.findBy(authorizedSpecification) { query -> queryFunction(query) }
    }

    private fun PredicateSpecification<T>.authorized(
        accessControl: AccessControl<T>,
        user: UserDescriptor?,
        allowAdmin: Boolean,
    ): Specification<T> = Specification.where(this).authorized(accessControl, user, allowAdmin)

    private fun byId(id: ID) = PredicateSpecification<T> { from, builder ->
        builder.equal(from.get(idAttribute), id)
    }

    private fun byIds(ids: Collection<ID>) = PredicateSpecification<T> { from, _ ->
        from.get(idAttribute).`in`(ids)
    }

    private fun Specification<T>.authorized(
        accessControl: AccessControl<T>,
        user: UserDescriptor?,
        allowAdmin: Boolean,
    ): Specification<T> = and(accessControl.toSpecification(user, allowAdmin))

    private fun AccessControl<T>.toSpecification(
        givenUser: UserDescriptor?,
        allowAdmin: Boolean,
    ): Specification<T> {
        val actualUser = givenUser
            ?: userDescriptorProvider.ifAvailable?.currentUser()
            ?: UserDescriptor.ANONYMOUS
        return if (allowAdmin) adminOrCheckAuthorized(actualUser)
        else checkAuthorized(actualUser)
    }
}
