package de.kiwi.storage.web

import de.kiwi.storage.KiwiStorageProperties
import de.kiwi.storage.infrastructure.local.LocalFileStorageService
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.core.io.Resource
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.nio.file.Files
import java.util.*

/**
 * Serves files of the [LocalFileStorageService], registered by the storage autoconfiguration
 * if the local file storage provider is configured.
 *
 * Files are served from the application origin, thus a file must never be rendered as an active document (e.g. an
 * uploaded HTML or SVG file running scripts with the user's session):
 * - The content type recorded on upload is used, the content type is only derived from the filename for files stored
 *   before content types were recorded.
 * - Only files with one of the [inlineMediaTypes] are served `inline`, all other files are served as `attachment`.
 * - All responses carry `X-Content-Type-Options: nosniff` and `Content-Security-Policy: sandbox`.
 */
@RestController
@Tag(name = "kiwi.FileEntity")
class LocalFileController(
    private val localFileStorageService: LocalFileStorageService,
    /** Media types (incl. wildcards) of files served `inline`, see [KiwiStorageProperties.LocalFileProperties] */
    private val inlineMediaTypes: Set<MediaType>,
) {
    @GetMapping("${LocalFileStorageService.LOCAL_STORAGE_ENDPOINT}/{uuid}/{filename}")
    fun loadFromLocalStorage(
        @PathVariable uuid: UUID,
        @PathVariable filename: String,
        @RequestParam(LocalFileStorageService.LOCAL_STORAGE_TOKEN_PARAM, required = false) signedToken: String?,
    ): ResponseEntity<Resource> {
        // access file-resource from storage, access is denied if no resource is returned
        val fileResource = localFileStorageService.accessFileResource(uuid, filename, signedToken)
            ?: return ResponseEntity.status(HttpStatus.FORBIDDEN).build()

        // wrap file-resource into response-entity, returns 404 if file doesn't actually exist
        return fileResource.toResponseEntity(filename)
    }

    private fun LocalFileStorageService.FileResourceHandle.toResponseEntity(filename: String): ResponseEntity<Resource> {
        if (!resource.exists()) {
            return ResponseEntity.notFound().build()
        }

        val mediaType = contentType ?: probeContentType(resource)
        val contentDisposition = contentDispositionOf(mediaType).filename(filename, Charsets.UTF_8).build()

        return ResponseEntity.ok()
            .headers { http ->
                http.contentType = mediaType
                http.contentLength = resource.contentLength()
                http.contentDisposition = contentDisposition
                http.add("X-Content-Type-Options", "nosniff")
                http.add("Content-Security-Policy", "sandbox")
            }
            .body(resource)
    }

    private fun contentDispositionOf(mediaType: MediaType): ContentDisposition.Builder {
        val isInline = inlineMediaTypes.any { it.includes(mediaType) }
        return if (isInline) ContentDisposition.inline() else ContentDisposition.attachment()
    }

    /** Fallback for files stored before their content type has been recorded */
    private fun probeContentType(resource: Resource): MediaType {
        val contentType = Files.probeContentType(resource.file.toPath()) ?: return MediaType.APPLICATION_OCTET_STREAM
        return MediaType.parseMediaType(contentType)
    }
}
