package de.kiwi.storage.domain

import de.kiwi.api.domain.SubjectDomainEvent
import de.kiwi.api.schema.extend

/**
 * Details of the file events (e.g. audit-logged), without the [fileUri][FileSchema.fileUri]: With the `DataUri`
 * storage provider, the URI contains the whole file content
 */
internal val fileEventDetails = FileFieldsets.default.extend(name = "<file-event-details>") {
    exclude(FileSchema.fileUri)
}

data class FileCreated(val file: FileEntity) : SubjectDomainEvent<FileEntity>(file) {
    override val detailsProvider = fileEventDetails
    val id = file.id
}

data class FileDeleted(val file: FileEntity) : SubjectDomainEvent<FileEntity>(file) {
    override val detailsProvider = fileEventDetails
    val id = file.id
    override val details = fileEventDetails.extract(file)
}
