package de.kiwi.storage.application

import de.kiwi.api.application.event.EventSubscriber
import de.kiwi.api.application.service.FileStorageService
import de.kiwi.api.domain.DomainResult
import de.kiwi.api.domain.UserDescriptor
import de.kiwi.api.util.TransactionUtils
import de.kiwi.storage.domain.FileDeleted

/**
 * Removes the stored data of a deleted [FileEntity][de.kiwi.storage.domain.FileEntity] from the storage, after the
 * transaction deleting the entity has been committed: If it is rolled back (e.g. the file is still referenced by a
 * foreign key), the data is kept. A failure removing the data is logged, the data is orphaned then.
 */
class WhenFileDeletedThenRemoveFromStorage(
    val enabled: Boolean,
    val fileStorageService: FileStorageService,
) : EventSubscriber<FileDeleted> {
    override fun handle(event: FileDeleted, user: UserDescriptor) = DomainResult { _ ->
        if (enabled) {
            val fileUri = event.file.storageUri
            TransactionUtils.afterCommit("Remove data of deleted file from storage") {
                fileStorageService.deleteFileData(fileUri)
            }
        }
    }
}
