package de.kiwi.storage.application

import de.kiwi.api.application.service.ClockProvider
import de.kiwi.api.application.service.FileStorageService
import de.kiwi.api.domain.UserDescriptor
import de.kiwi.storage.domain.FileDeleted
import de.kiwi.storage.domain.FileEntity
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.springframework.core.io.ByteArrayResource
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionSynchronizationUtils
import org.springframework.util.unit.DataSize
import java.net.URI

/**
 * Storage operations outside the database follow the transaction: Data of deleted files is only removed after the
 * commit, and uploaded data is removed again if the transaction is rolled back.
 */
class FileEntityTransactionTest {
    private val fileUri = URI("test://files/report.pdf")

    private val storageService = mock<FileStorageService> {
        on { uploadFileData(any()) } doReturn FileStorageService.UploadResult(fileUri, DataSize.ofBytes(4), "")
    }
    private val fileRepository = mock<FileEntityRepository> {
        on { save(any<FileEntity>()) } doAnswer { it.getArgument(0) }
    }
    private val fileEntityService = FileEntityService(fileRepository, storageService, ClockProvider.SystemUTC)
    private val deleteHandler = WhenFileDeletedThenRemoveFromStorage(enabled = true, storageService)

    @BeforeEach
    fun beginTransaction() {
        TransactionSynchronizationManager.initSynchronization()
    }

    @AfterEach
    fun endTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization()
        }
    }

    private fun upload() = fileEntityService.createFileEntity(
        filename = "report.pdf",
        contentType = "application/pdf",
        fileResource = ByteArrayResource(byteArrayOf(1, 2, 3, 4)),
        user = UserDescriptor.SYSTEM,
    ).value

    private fun commit() {
        TransactionSynchronizationUtils.triggerAfterCommit()
        complete(TransactionSynchronization.STATUS_COMMITTED)
    }

    private fun complete(status: Int) {
        val synchronizations = TransactionSynchronizationManager.getSynchronizations()
        TransactionSynchronizationManager.clearSynchronization()
        TransactionSynchronizationUtils.invokeAfterCompletion(synchronizations, status)
    }

    @Test
    fun deletedFileDataIsRemovedAfterCommit() {
        deleteHandler.handle(FileDeleted(upload()), UserDescriptor.SYSTEM)
        verify(storageService, never()).deleteFileData(any())

        commit()
        verify(storageService).deleteFileData(fileUri)
    }

    @Test
    fun deletedFileDataIsKeptOnRollback() {
        val file = upload()
        commit() // upload committed
        TransactionSynchronizationManager.initSynchronization()

        deleteHandler.handle(FileDeleted(file), UserDescriptor.SYSTEM)
        complete(TransactionSynchronization.STATUS_ROLLED_BACK)
        verify(storageService, never()).deleteFileData(any())
    }

    @Test
    fun uploadedFileDataIsRemovedOnRollback() {
        upload()
        complete(TransactionSynchronization.STATUS_ROLLED_BACK)
        verify(storageService).deleteFileData(fileUri)
    }

    @Test
    fun uploadedFileDataIsKeptOnCommit() {
        upload()
        commit()
        verify(storageService, never()).deleteFileData(any())
    }
}
