package de.kiwi.framework.infrastructure.bus.query

import de.kiwi.api.application.query.QueryBus
import de.kiwi.api.application.query.QueryHandler
import de.kiwi.api.util.slf4j
import org.springframework.beans.factory.BeanFactory
import org.springframework.beans.factory.BeanFactoryAware
import org.springframework.beans.factory.ListableBeanFactory
import org.springframework.beans.factory.SmartInitializingSingleton

private val log = slf4j<BeanAwareQueryBus>()

class BeanAwareQueryBus(
    private val delegate: QueryBus.Configurable,
) : QueryBus by delegate, BeanFactoryAware, SmartInitializingSingleton {
    private lateinit var beanFactory: ListableBeanFactory

    override fun setBeanFactory(beanFactory: BeanFactory) {
        this.beanFactory = beanFactory as ListableBeanFactory
    }

    /**
     * Register the query handlers once all singletons have been instantiated, not while the bus itself is created:
     * Handlers and subscribers may depend on the buses then (e.g. a subscriber dispatching a command), which would be a
     * circular dependency otherwise.
     */
    override fun afterSingletonsInstantiated() {
        registerQueryHandlers()
    }

    private fun registerQueryHandlers() = beanFactory
        .getBeanProvider(QueryHandler::class.java)
        .forEach {
            log.debug("Registered QueryHandler: ${it.javaClass.name}")
            delegate.register(it)
        }
}
