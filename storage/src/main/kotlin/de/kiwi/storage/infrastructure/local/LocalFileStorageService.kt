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

/** Name prefix reserved for metafiles stored next to a file, see [isValidStoredFilename] */
private const val METAFILE_PREFIX = ".__"

class LocalFileStorageService(
    private val tokenService: LocalFileTokenService,
    private val props: KiwiStorageProperties.LocalFileProperties,
    private val servletContext: ServletContext?,
) : FileStorageService, InitializingBean {

    companion object {
        const val LOCAL_STORAGE_ENDPOINT = "/file/storage"
        const val LOCAL_STORAGE_TOKEN_PARAM = "_signedToken"

        private val FILE_PATH_REGEX = "/(?<uuid>[0-9a-f\\-]+)/(?<filename>.+)".toRegex(RegexOption.IGNORE_CASE)

        private const val PUBLIC_ACCESS_METAFILE = "${METAFILE_PREFIX}public__."
        private const val CONTENT_TYPE_METAFILE = "${METAFILE_PREFIX}content-type__."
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
        // Deny paths (e.g. `..`, or encoded separators passed through by the servlet container) and metafiles
        if (!isValidStoredFilename(filename)) return null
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
        val filename = fileUpload.filename.toStoredFilename()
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
        require(isValidStoredFilename(filename)) { "Invalid local file name" }

        val directoryName = uuid.toString().replace("-", "")
        val firstPartition = directoryName.take(2)
        val secondPartition = directoryName.substring(2, 4)
        val container = directoryName.drop(4)

        val containerDirectory = props.parentDirectory
            .resolve(firstPartition)
            .resolve(secondPartition)
            .resolve(container)
            .normalize()
        val filePath = containerDirectory.resolve(filename).normalize()

        // Defense in depth: The file must be located directly in the file's container directory
        require(filePath.parent == containerDirectory) { "Invalid local file name" }
        return filePath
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
 * Filename of a stored file: A single path segment, which isn't a metafile.
 * Names not complying (e.g. from a manipulated URL) are rejected, uploaded names are converted by [toStoredFilename].
 */
private fun isValidStoredFilename(filename: String): Boolean = when {
    filename.isBlank() || filename == "." || filename == ".." -> false
    filename.any { it == '/' || it == '\\' || it.isISOControl() } -> false
    filename.startsWith(METAFILE_PREFIX) -> false
    else -> true
}

/**
 * Convert an uploaded filename into the name of the stored file: Replaces separators and other special characters,
 * and escapes names starting with the reserved metafile prefix (e.g. `.__public__.report.pdf`, which would make
 * `report.pdf` public) by prepending an underscore
 */
private fun String.toStoredFilename(): String {
    val slug = replace("[&$+,/:;=?@#<>\\[\\]{}|\\\\^%\\p{Cntrl}]+".toRegex(), "_").take(255)
    return when {
        slug.isBlank() || slug == "." || slug == ".." -> "_" + slug.trim().replace('.', '_')
        slug.startsWith(METAFILE_PREFIX) -> "_$slug".take(255)
        else -> slug
    }
}
