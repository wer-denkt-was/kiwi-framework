package de.kiwi.framework.infrastructure.bus.command

import de.kiwi.api.application.command.CommandBus
import de.kiwi.api.application.command.CommandHandler
import de.kiwi.api.util.slf4j
import org.springframework.beans.factory.BeanFactory
import org.springframework.beans.factory.BeanFactoryAware
import org.springframework.beans.factory.ListableBeanFactory
import org.springframework.beans.factory.SmartInitializingSingleton

private val log = slf4j<BeanAwareCommandBus>()

class BeanAwareCommandBus(
    private val delegate: CommandBus.Configurable,
) : CommandBus by delegate, SmartInitializingSingleton, BeanFactoryAware {

    private lateinit var beanFactory: ListableBeanFactory

    override fun setBeanFactory(beanFactory: BeanFactory) {
        this.beanFactory = beanFactory as ListableBeanFactory
    }

    /**
     * Register the command handlers once all singletons have been instantiated, not while the bus itself is created:
     * Handlers and subscribers may depend on the buses then (e.g. a subscriber dispatching a command), which would be a
     * circular dependency otherwise.
     */
    override fun afterSingletonsInstantiated() {
        registerCommandHandlers()
    }

    private fun registerCommandHandlers() = beanFactory
        .getBeanProvider(CommandHandler::class.java)
        .forEach {
            log.debug("Registered CommandHandler: ${it.javaClass.name}")
            delegate.register(it)
        }
}
