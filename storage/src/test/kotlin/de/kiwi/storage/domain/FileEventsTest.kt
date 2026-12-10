package de.kiwi.storage.domain

import de.kiwi.api.domain.UserDescriptor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.util.unit.DataSize
import java.net.URI
import java.time.Clock

class FileEventsTest {
    private val file = FileEntity.create(
        filename = "hello.txt",
        fileSize = DataSize.ofBytes(5),
        fileUri = URI("data:text/plain;base64,aGVsbG8="),
        contentType = "text/plain",
        uploader = UserDescriptor.SYSTEM,
        clock = Clock.systemUTC(),
    ).value

    @Test
    fun detailsDontContainTheFileUri() {
        listOf(FileCreated(file), FileDeleted(file)).forEach { event ->
            @Suppress("UNCHECKED_CAST")
            val details = event.details as Map<String, Any?>
            assertFalse(FileSchema.fileUri.fieldName in details) { details.toString() }
            assertEquals("hello.txt", details[FileSchema.filename.fieldName])
        }
    }
}
