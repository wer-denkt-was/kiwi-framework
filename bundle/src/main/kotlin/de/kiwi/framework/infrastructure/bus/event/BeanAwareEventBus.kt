package de.kiwi.framework.infrastructure.bus.event

import de.kiwi.api.application.event.EventBus
import de.kiwi.api.application.event.EventSubscriber
import de.kiwi.api.util.slf4j
import org.springframework.beans.factory.BeanFactory
import org.springframework.beans.factory.BeanFactoryAware
import org.springframework.beans.factory.ListableBeanFactory
import org.springframework.beans.factory.SmartInitializingSingleton

private val log = slf4j<BeanAwareEventBus>()

class BeanAwareEventBus(
    private val delegate: EventBus.Configurable,
) : EventBus by delegate, BeanFactoryAware, SmartInitializingSingleton {
    private lateinit var beanFactory: ListableBeanFactory

    override fun setBeanFactory(beanFactory: BeanFactory) {
        this.beanFactory = beanFactory as ListableBeanFactory
    }

    /**
     * Register the event subscribers once all singletons have been instantiated, not while the bus itself is created:
     * Handlers and subscribers may depend on the buses then (e.g. a subscriber dispatching a command), which would be a
     * circular dependency otherwise.
     */
    override fun afterSingletonsInstantiated() {
        registerEventSubscribers()
    }

    private fun registerEventSubscribers() = beanFactory
        .getBeanProvider(EventSubscriber::class.java)
        .forEach {
            log.debug("Registered EventSubscriber: ${it.javaClass.name}")
            delegate.subscribe(it)
        }
}
