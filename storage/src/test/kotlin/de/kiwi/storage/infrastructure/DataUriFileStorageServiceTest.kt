package de.kiwi.storage.infrastructure

import de.kiwi.api.application.service.FileStorageService
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.core.io.ByteArrayResource

class DataUriFileStorageServiceTest {
    private val content = "Hello, World!".toByteArray(Charsets.UTF_8)

    private fun upload(contentType: String) = DataUriFileStorageService.uploadFileData(
        FileStorageService.FileUpload(
            filename = "hello.txt",
            contentType = contentType,
            resource = ByteArrayResource(content),
        ),
    )

    private fun download(result: FileStorageService.UploadResult): ByteArray {
        return DataUriFileStorageService.downloadTemporaryFileData(result.uri) { it.contentAsByteArray }.value
    }

    @Test
    fun contentTypeIsNormalized() {
        // Spaces, quotes and `,` in parameters are invalid in the URI, or end the media type
        val result = upload("""text/plain; charset=utf-8; name="a, b"""")
        assertTrue(result.uri.toString().startsWith("data:text/plain;charset=UTF-8;base64,")) { result.uri.toString() }
        assertArrayEquals(content, download(result))
    }

    @Test
    fun invalidContentTypeIsReplaced() {
        val result = upload("not a media type")
        assertTrue(result.uri.toString().startsWith("data:application/octet-stream;base64,")) { result.uri.toString() }
        assertArrayEquals(content, download(result))
    }
}
