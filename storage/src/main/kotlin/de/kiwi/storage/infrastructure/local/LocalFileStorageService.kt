package de.kiwi.storage.infrastructure.local

import de.kiwi.api.application.service.FileStorageService
import de.kiwi.storage.KiwiStorageProperties
import de.kiwi.storage.infrastructure.fileChecksumSha256
import de.kiwi.storage.infrastructure.formatChecksum
import jakarta.servlet.ServletContext
import org.springframework.beans.factory.InitializingBean
import org.springframework.core.io.FileSystemResource
import org.springframework.core.io.Resource
import org.springframework.http.InvalidMediaTypeException
import org.springframework.http.MediaType
import org.springframework.util.unit.DataSize
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import org.springframework.web.servlet.support.ServletUriComponentsBuilder
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.util.*
import kotlin.io.path.fileSize

class LocalFileStorageService(
    private val tokenService: LocalFileTokenService,
    private val props: KiwiStorageProperties.LocalFileProperties,
    private val servletContext: ServletContext?,
) : FileStorageService, InitializingBean {

    companion object {
        const val LOCAL_STORAGE_ENDPOINT = "/file/storage"
        const val LOCAL_STORAGE_TOKEN_PARAM = "_signedToken"

        private val FILE_PATH_REGEX = "/(?<uuid>[0-9a-f\\-]+)/(?<filename>.+)".toRegex(RegexOption.IGNORE_CASE)

        private const val PUBLIC_ACCESS_METAFILE = ".__public__."
        private const val CONTENT_TYPE_METAFILE = ".__content-type__."
    }

    /**
     * File resource of a stored file, together with its stored content type.
     * The content type is `null` for files stored before content types were recorded.
     */
    data class FileResourceHandle(
        /** Stored file */
        val resource: Resource,
        /** Content type of the file, recorded on upload */
        val contentType: MediaType?,
    )

    override fun afterPropertiesSet() {
        Files.createDirectories(props.parentDirectory)
    }

    fun accessFileResource(uuid: UUID, filename: String, signedToken: String?): FileResourceHandle? {
        val filePath = resolveFilePath(uuid, filename)
        val authorized = isFileAccessAuthorized(filePath, uuid, filename, signedToken)
        return if (!authorized) null else {
            val resource = FileSystemResource(filePath)
            val contentType = readContentType(filePath)
            FileResourceHandle(resource, contentType)
        }
    }

    override fun uploadFileData(fileUpload: FileStorageService.FileUpload): FileStorageService.UploadResult {
        // Generate UUID, filepath
        val uuid = createFileUploadUUID(fileUpload)
        val filename = fileUpload.filename.slugifyFilename()
        val filePath = resolveFilePath(uuid, filename)

        // Write file data to disk
        Files.createDirectories(filePath.parent)
        val fileLength = fileUpload.resource.inputStream.use { data -> Files.copy(data, filePath) }

        // Record the content type, used when serving the file
        writeContentTypeMetafile(filePath, fileUpload.contentType)

        // If file-upload has public access, generate a public-access metafile
        if (fileUpload.publicAccess) {
            createPublicAccessMetafile(filePath)
        }

        // Create URI for file retrieval
        val fileStorageUri = createFileStorageUri(uuid, filename)

        // Generate checksum over file-content and return upload result
        return FileStorageService.UploadResult(
            uri = fileStorageUri,
            size = DataSize.ofBytes(fileLength),
            sha256 = filePath.fileChecksumSha256().formatChecksum(),
        )
    }

    private fun createFileStorageUri(uuid: UUID, filename: String): URI {
        // Create URI "{scheme}://{origin}/file/storage/{uuid}/{filename}"
        val fileUriBuilder = createFileUriBuilder()
        props.forceScheme?.let { fileUriBuilder.scheme(it) }

        val storagePath = localFileStoragePath()
        return fileUriBuilder
            .replacePath("$storagePath/{uuid}/{filename}")
            .replaceQuery(null)
            .fragment(null)
            .build(mapOf("uuid" to uuid, "filename" to filename))
            .normalize()
    }

    private fun localFileStoragePath(): String {
        // Servlet context path is either empty or starts with "/", e.g. "/ctx"
        val contextPath = servletContext?.contextPath?.trim('/') ?: ""
        return if (contextPath.isEmpty()) LOCAL_STORAGE_ENDPOINT
        else "/$contextPath$LOCAL_STORAGE_ENDPOINT"
    }

    private fun createFileUriBuilder(): UriComponentsBuilder {
        // Create file-uri builder based on either configuration or current request
        val originUri = props.fileServerOrigin
        val requestAttributes = RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes
        return when {
            originUri != null -> UriComponentsBuilder.fromUri(originUri)
            requestAttributes != null -> ServletUriComponentsBuilder.fromRequest(requestAttributes.request)
            else -> throw IllegalStateException("Configuration kiwi.storage.local.file-server-origin is *required* for usage outside servlet requests")
        }
    }

    private fun createFileUploadUUID(fileUpload: FileStorageService.FileUpload): UUID {
        // Either generate new random UUID, or reuse UUID of sibling file URI
        return when (val sibling = fileUpload.siblingFileUri) {
            null -> UUID.randomUUID()
            else -> parseFileUri(sibling).first
        }
    }

    override fun deleteFileData(fileUri: URI) {
        val (uuid, filename) = parseFileUri(fileUri)
        val file = resolveFilePath(uuid, filename)
        Files.deleteIfExists(file)
        Files.deleteIfExists(resolveMetafile(file, CONTENT_TYPE_METAFILE))
    }

    override fun downloadFileData(fileUri: URI, destination: Path) =
        loadFileAction<Unit>(fileUri) { file -> Files.copy(file, destination, StandardCopyOption.REPLACE_EXISTING) }

    override fun <T> downloadTemporaryFileData(fileUri: URI, action: (Resource) -> T) =
        loadFileAction(fileUri) { file -> action(FileSystemResource(file)) }

    private fun <T> loadFileAction(fileUri: URI, action: (Path) -> T): FileStorageService.DownloadResult<T> {
        val (uuid, filename) = parseFileUri(fileUri)
        val file = resolveFilePath(uuid, filename)

        val size = DataSize.ofBytes(file.fileSize())
        val sha256 = file.fileChecksumSha256().formatChecksum()
        val value = action(file)

        return FileStorageService.DownloadResult(value = value, size = size, sha256 = sha256)
    }

    override fun signFileUri(fileUri: URI, duration: Duration): FileStorageService.SignedFileUri {
        val (uuid, filename) = parseFileUri(fileUri)
        val (signedToken, expiresOn) = tokenService.generateToken(uuid, filename, duration)

        val signedUri = UriComponentsBuilder
            .fromUri(fileUri)
            .replaceQueryParam(LOCAL_STORAGE_TOKEN_PARAM, signedToken)
            .build(true) // Already properly encoded in fromUri
            .toUri()

        return FileStorageService.SignedFileUri(signedUri, expiresOn)
    }

    private fun resolveFilePath(uuid: UUID, filename: String): Path {
        val directoryName = uuid.toString().replace("-", "")
        val firstPartition = directoryName.take(2)
        val secondPartition = directoryName.substring(2, 4)
        val container = directoryName.drop(4)

        return props.parentDirectory
            .resolve(firstPartition)
            .resolve(secondPartition)
            .resolve(container)
            .resolve(filename)
    }

    private fun parseFileUri(fileUri: URI): Pair<UUID, String> {
        // Strip the storage path including the servlet context path, or the storage endpoint only
        val endpointPath = fileUri.path
        val storagePath = localFileStoragePath()
        val filePath = when {
            endpointPath.startsWith("$storagePath/") -> endpointPath.removePrefix(storagePath)
            endpointPath.startsWith("$LOCAL_STORAGE_ENDPOINT/") -> endpointPath.removePrefix(LOCAL_STORAGE_ENDPOINT)
            else -> throw IllegalArgumentException("Invalid local file URI")
        }
        val pathMatch = FILE_PATH_REGEX.matchEntire(filePath)
            ?: throw IllegalArgumentException("Invalid local file URI")

        val uuid = UUID.fromString(pathMatch.groups["uuid"]!!.value)
        val filename = pathMatch.groups["filename"]!!.value
        return uuid to filename
    }

    private fun createPublicAccessMetafile(file: Path) {
        val publicAccessMetafile = resolveMetafile(file, PUBLIC_ACCESS_METAFILE)
        Files.createFile(publicAccessMetafile)
    }

    private fun writeContentTypeMetafile(file: Path, contentType: String) {
        // Only record valid media types, files with an invalid content type are served as application/octet-stream
        val mediaType = parseMediaTypeOrNull(contentType) ?: MediaType.APPLICATION_OCTET_STREAM
        Files.writeString(resolveMetafile(file, CONTENT_TYPE_METAFILE), mediaType.toString())
    }

    private fun readContentType(file: Path): MediaType? {
        val contentTypeMetafile = resolveMetafile(file, CONTENT_TYPE_METAFILE)
        if (!Files.exists(contentTypeMetafile)) return null
        val contentTypeData = Files.readString(contentTypeMetafile).trim()
        return parseMediaTypeOrNull(contentTypeData) ?: MediaType.APPLICATION_OCTET_STREAM
    }

    private fun parseMediaTypeOrNull(contentType: String): MediaType? = try {
        MediaType.parseMediaType(contentType).takeIf { it.isConcrete }
    } catch (_: InvalidMediaTypeException) {
        null
    }

    private fun isPublicAccessFile(file: Path): Boolean {
        val publicAccessMetafile = resolveMetafile(file, PUBLIC_ACCESS_METAFILE)
        return Files.exists(publicAccessMetafile)
    }

    private fun resolveMetafile(path: Path, metaPrefix: String): Path {
        // "/path/to/filename" ->
        // "/path/to/{meta}filename"
        return path.parent.resolve(metaPrefix + path.fileName)
    }

    private fun isFileAccessAuthorized(
        filePath: Path,
        fileUuid: UUID,
        filename: String,
        signedToken: String?,
    ): Boolean {
        // Skip authorization check if public-access metafile exists
        if (isPublicAccessFile(filePath)) return true

        // Check if given token grants access to the file
        return signedToken != null && tokenService.verifyToken(
            token = signedToken,
            fileUuid = fileUuid,
            filename = filename,
        )
    }
}

/**
 * Slugify filenames, such that they are universally valid.
 * Replaces reserved/unsafe characters with underscores, and limits the length to 255 characters.
 */
private fun String.slugifyFilename() =
    replace("[&$+,/:;=?@#<>\\[\\]{}|\\\\^%]+".toRegex(), "_")
        .take(255)
