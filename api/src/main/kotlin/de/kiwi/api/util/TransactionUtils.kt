package de.kiwi.api.util

import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

@PublishedApi
internal val log = slf4j<TransactionSynchronization>()

object TransactionUtils {
    inline fun beforeCommit(description: String, crossinline action: () -> Unit) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action()
            return
        }
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun beforeCommit(readOnly: Boolean) {
                    try {
                        action()
                    } catch (ex: Exception) {
                        log.warn("{} before commit failed: {}", description, ex.message, ex)
                    }
                }
            },
        )
    }

    /**
     * Run the [action] after the current transaction has been committed, or right away without a transaction.
     * Exceptions thrown by the action are logged, as the transaction has been committed already.
     */
    inline fun afterCommit(description: String, crossinline action: () -> Unit) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action()
            return
        }
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCommit() {
                    try {
                        action()
                    } catch (ex: Exception) {
                        log.warn("{} after commit failed: {}", description, ex.message, ex)
                    }
                }
            },
        )
    }

    /**
     * Run the [action] if the current transaction is rolled back, e.g. to compensate an operation outside the database.
     * Does nothing without a transaction. Exceptions thrown by the action are logged.
     */
    inline fun afterRollback(description: String, crossinline action: () -> Unit) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return
        }
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCompletion(status: Int) {
                    if (status == TransactionSynchronization.STATUS_ROLLED_BACK) {
                        try {
                            action()
                        } catch (ex: Exception) {
                            log.warn("{} after rollback failed: {}", description, ex.message, ex)
                        }
                    }
                }
            },
        )
    }
}
