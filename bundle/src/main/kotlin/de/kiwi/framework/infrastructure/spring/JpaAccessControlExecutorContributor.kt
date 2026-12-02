package de.kiwi.framework.infrastructure.spring

import de.kiwi.api.application.repository.JpaAccessControlExecutor
import de.kiwi.api.application.service.UserDescriptorProvider
import jakarta.persistence.EntityManager
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.data.jpa.repository.support.JpaEntityInformation
import org.springframework.data.jpa.repository.support.JpaRepositoryFactoryBean
import org.springframework.data.jpa.repository.support.JpaRepositoryFragmentsContributor
import org.springframework.data.querydsl.EntityPathResolver
import org.springframework.data.repository.core.RepositoryMetadata
import org.springframework.data.repository.core.support.RepositoryComposition.RepositoryFragments
import org.springframework.data.repository.core.support.RepositoryFragment

/**
 * Contributes a [SpringJpaAccessControlExecutor] fragment to each repository extending [JpaAccessControlExecutor].
 *
 * Unlike a fragment registered via `spring.factories`, a contributed fragment is created per repository, using the
 * repository's [EntityManager] and [JpaEntityInformation], and Spring Data JPA passes the repository configuration
 * (e.g. the method metadata) to it, see [SpringJpaAccessControlExecutor].
 */
class JpaAccessControlExecutorContributor(
    private val userDescriptorProvider: ObjectProvider<UserDescriptorProvider>,
) : JpaRepositoryFragmentsContributor {

    override fun contribute(
        metadata: RepositoryMetadata,
        entityInformation: JpaEntityInformation<*, *>,
        entityManager: EntityManager,
        resolver: EntityPathResolver,
    ): RepositoryFragments {
        if (!isAccessControlExecutor(metadata)) {
            return RepositoryFragments.empty()
        }

        @Suppress("UNCHECKED_CAST")
        val executor = SpringJpaAccessControlExecutor(
            entityInformation = entityInformation as JpaEntityInformation<Any, Any>,
            entityManager = entityManager,
            userDescriptorProvider = userDescriptorProvider,
        )

        return RepositoryFragments.of(
            RepositoryFragment.implemented(FRAGMENT_CLASS, executor),
        )
    }

    override fun describe(metadata: RepositoryMetadata): RepositoryFragments {
        if (!isAccessControlExecutor(metadata)) {
            return RepositoryFragments.empty()
        }

        return RepositoryFragments.of(
            RepositoryFragment.structural(FRAGMENT_CLASS, SpringJpaAccessControlExecutor::class.java),
        )
    }

    private fun isAccessControlExecutor(metadata: RepositoryMetadata): Boolean {
        return JpaAccessControlExecutor::class.java.isAssignableFrom(metadata.repositoryInterface)
    }

    private companion object {
        @Suppress("UNCHECKED_CAST")
        val FRAGMENT_CLASS = JpaAccessControlExecutor::class.java as Class<JpaAccessControlExecutor<Any, Any>>
    }
}

/**
 * Adds the [JpaAccessControlExecutorContributor] to every [JpaRepositoryFactoryBean], in addition to its configured
 * contributor. Spring Data JPA offers no other way to register a fragments contributor for all repositories:
 * `@EnableJpaRepositories` has no attribute for it.
 *
 * The contributor must be set before [JpaRepositoryFactoryBean.afterPropertiesSet] creates the repository,
 * so this is applied in [postProcessBeforeInitialization].
 */
class JpaAccessControlExecutorContributorPostProcessor(
    private val contributor: JpaRepositoryFragmentsContributor,
) : BeanPostProcessor {

    override fun postProcessBeforeInitialization(bean: Any, beanName: String): Any {
        if (bean is JpaRepositoryFactoryBean<*, *, *>) {
            bean.repositoryFragmentsContributor = bean.repositoryFragmentsContributor.andThen(contributor)
        }
        return bean
    }
}
