package de.kiwi.framework.infrastructure.bus.query

import de.kiwi.api.application.query.QueryBus
import de.kiwi.api.application.query.QueryHandler
import de.kiwi.api.domain.Query
import de.kiwi.api.domain.UserDescriptor
import de.kiwi.framework.infrastructure.bus.HandlerCache
import java.util.concurrent.CopyOnWriteArrayList

class BasicQueryBus(private val enableCaching: Boolean) : QueryBus.Configurable {
    // Copy-on-write list allows lock-free handler lookups, as handlers are registered rarely
    private val handlers = CopyOnWriteArrayList<QueryHandler<*, *>>()
    private val cache = HandlerCache(::findHandler)

    val cacheHitRate: Double get() = cache.hitRate()

    override fun register(handler: QueryHandler<*, *>) {
        handlers.add(handler)
        cache.invalidate()
    }

    override fun <Q : Query<R>, R> resolve(query: Q, user: UserDescriptor): R {
        val handler = if (enableCaching) cache.compute(query) else findHandler(query)
        @Suppress("UNCHECKED_CAST") val typedHandler = handler as QueryHandler<Q, R>
        return typedHandler.handle(query, user)
    }

    /** Find the single handler of the query, failing if there is none, or several handlers match it */
    private fun findHandler(query: Query<*>): QueryHandler<*, *> {
        val matchingHandlers = handlers.filter { it.canHandle(query) }
        return when (matchingHandlers.size) {
            0 -> throw AssertionError("Missing QueryHandler for ${query.javaClass.name}")
            1 -> matchingHandlers.single()
            else -> throw IllegalStateException(
                "Ambiguous QueryHandlers for ${query.javaClass.name}: " +
                    matchingHandlers.joinToString { it.javaClass.name },
            )
        }
    }
}
