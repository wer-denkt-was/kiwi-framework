package de.kiwi.framework.infrastructure.spring

import de.kiwi.api.application.service.UserDescriptorProvider
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.context.annotation.Bean
import org.springframework.data.jpa.repository.support.JpaRepositoryFactoryBean

/**
 * Registers the [JpaAccessControlExecutor][de.kiwi.api.application.repository.JpaAccessControlExecutor] repository
 * fragment for Spring Data JPA repositories. Also imported by `@DataJpaTest`.
 */
@AutoConfiguration
@ConditionalOnClass(JpaRepositoryFactoryBean::class)
class KiwiJpaAccessControlAutoConfiguration {
    
    companion object {
        /** Static, because a [org.springframework.beans.factory.config.BeanPostProcessor] is created early */
        @Bean
        @JvmStatic
        fun jpaAccessControlExecutorContributorPostProcessor(
            userDescriptorProvider: ObjectProvider<UserDescriptorProvider>,
        ) = JpaAccessControlExecutorContributorPostProcessor(
            JpaAccessControlExecutorContributor(userDescriptorProvider),
        )
    }
}
