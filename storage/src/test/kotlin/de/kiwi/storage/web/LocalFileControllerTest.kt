package de.kiwi.storage.web

import java.time.Duration
import de.kiwi.api.application.service.ClockProvider
import de.kiwi.api.application.service.FileStorageService
import de.kiwi.storage.KiwiStorageProperties
import de.kiwi.storage.infrastructure.local.HmacLocalFileTokenService
import de.kiwi.storage.infrastructure.local.LocalFileStorageService
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.core.io.ByteArrayResource
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.mock.web.MockServletContext
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.util.FileSystemUtils
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/**
 * Files are served with their stored content type, and are never rendered as active documents in the application
 * origin (stored XSS via uploaded HTML/SVG files).
 */
class LocalFileControllerTest {

    private lateinit var parentDirectory: Path
    private lateinit var storageService: LocalFileStorageService

    @BeforeEach
    fun setUp() {
        parentDirectory = Files.createTempDirectory("test-local-file-controller-")

        val secretKey = ByteArray(32) { it.toByte() }
        val tokenService = HmacLocalFileTokenService(secretKey, ClockProvider.SystemUTC)
        val fileServerOrigin = URI("http://localhost")
        val fileStorageProps = KiwiStorageProperties.LocalFileProperties(
            parentDirectory = parentDirectory,
            fileServerOrigin = fileServerOrigin,
        )
        storageService = LocalFileStorageService(
            tokenService = tokenService,
            props = fileStorageProps,
            servletContext = MockServletContext(),
        )
        storageService.afterPropertiesSet()
    }

    @AfterEach
    fun tearDown() {
        FileSystemUtils.deleteRecursively(parentDirectory)
    }

    private val defaultInlineMediaTypes = KiwiStorageProperties.LocalFileProperties.DEFAULT_INLINE_MEDIA_TYPES
        .map { MediaType.parseMediaType(it) }
        .toSet()

    private fun mockMvc(
        controller: LocalFileController = LocalFileController(storageService, defaultInlineMediaTypes),
    ): MockMvc {
        return MockMvcBuilders.standaloneSetup(controller).build()
    }

    private fun upload(
        filename: String,
        contentType: String,
        content: String = "<svg><script>alert(1)</script></svg>",
    ): URI =
        storageService.uploadFileData(
            FileStorageService.FileUpload(
                filename = filename,
                contentType = contentType,
                resource = ByteArrayResource(content.toByteArray()),
                publicAccess = true,
            ),
        ).uri

    private fun MockMvc.request(uri: URI): ResultActionsDsl = get(uri.path).andExpect { status { isOk() } }

    private fun ResultActionsDsl.andExpectSecurityHeaders(): ResultActionsDsl = andExpect {
        header { string("X-Content-Type-Options", "nosniff") }
        header { string("Content-Security-Policy", "sandbox") }
    }

    @Test
    fun svgServedAsAttachment() {
        val uri = upload("image.svg", "image/svg+xml")
        mockMvc().request(uri).andExpectSecurityHeaders().andExpect {
            content { contentType("image/svg+xml") }
            header { string(HttpHeaders.CONTENT_DISPOSITION, startsWith("attachment; filename=\"image.svg\"")) }
        }
    }

    @Test
    fun htmlServedAsAttachment() {
        val uri = upload("page.html", "text/html")
        mockMvc().request(uri).andExpectSecurityHeaders().andExpect {
            content { contentType("text/html") }
            header { string(HttpHeaders.CONTENT_DISPOSITION, startsWith("attachment; filename=\"page.html\"")) }
        }
    }

    @Test
    fun rasterImageServedInline() {
        val uri = upload("image.png", "image/png", content = "png")
        mockMvc().request(uri).andExpectSecurityHeaders().andExpect {
            content { contentType("image/png") }
            header { string(HttpHeaders.CONTENT_DISPOSITION, startsWith("inline; filename=\"image.png\"")) }
        }
    }

    @Test
    fun storedContentTypeTakesPrecedenceOverFilename() {
        // The filename extension suggests HTML, the stored content type is used instead
        val uri = upload("document.html", "application/pdf")
        mockMvc().request(uri).andExpectSecurityHeaders().andExpect {
            content { contentType("application/pdf") }
            header { string(HttpHeaders.CONTENT_DISPOSITION, startsWith("inline; filename=\"document.html\"")) }
        }
    }

    @Test
    fun invalidContentTypeServedAsOctetStream() {
        val uri = upload("image.svg", "not a media type")
        mockMvc().request(uri).andExpectSecurityHeaders().andExpect {
            content { contentType("application/octet-stream") }
            header { string(HttpHeaders.CONTENT_DISPOSITION, startsWith("attachment; filename=\"image.svg\"")) }
        }
    }

    @Test
    fun configuredInlineMediaTypeWildcard() {
        val uri = upload("notes.txt", "text/plain", content = "Hello")
        val inlineMediaTypes = setOf(MediaType.parseMediaType("text/*"))
        mockMvc(LocalFileController(storageService, inlineMediaTypes)).request(uri)
            .andExpectSecurityHeaders()
            .andExpect {
                header { string(HttpHeaders.CONTENT_DISPOSITION, startsWith("inline; filename=\"notes.txt\"")) }
            }
    }

    @Test
    fun privateFileRequiresSignedToken() {
        val uri = storageService.uploadFileData(
            FileStorageService.FileUpload(
                filename = "private.pdf",
                contentType = "application/pdf",
                resource = ByteArrayResource("%PDF".toByteArray()),
                publicAccess = false,
            ),
        ).uri
        mockMvc().get(uri.path).andExpect { status { isForbidden() } }

        val signedUri = storageService.signFileUri(uri, Duration.ofMinutes(5)).signedUri
        mockMvc().get(signedUri).andExpect { status { isOk() } }
    }

    @Test
    fun deletedPublicFileNotFound() {
        val uri = upload("gone.txt", "text/plain", content = "Gone")
        Files.delete(storageService.downloadTemporaryFileData(uri) { it.file.toPath() }.value)
        mockMvc().get(uri.path).andExpect { status { isNotFound() } }
    }
}
