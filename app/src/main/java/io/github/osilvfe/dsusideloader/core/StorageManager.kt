package io.github.osilvfe.dsusideloader.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.net.toUri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import io.github.osilvfe.dsusideloader.preferences.AppPrefs
import io.github.osilvfe.dsusideloader.service.PrivilegedProvider
import io.github.osilvfe.dsusideloader.util.DataStoreUtils
import io.github.osilvfe.dsusideloader.util.FilenameUtils

class StorageManager(
    private val appContext: Context,
    private val preferences: DataStore<Preferences>,
) {

    object Constants {
        const val WORKSPACE_FOLDER = "workspace_dsuhelper"
    }

    private companion object {
        val SUPPORTED_URL_EXTENSIONS = listOf("zip", "gz", "gzip")
        const val COPY_BUFFER_SIZE = 1 shl 20

        // Providers that expose MediaStore rows as documents ("document:<row id>") or as
        // "msf:<row id>" (Downloads). Their document ids carry no path, only the row knows it.
        val MEDIA_DOCUMENT_AUTHORITIES = listOf(
            "com.android.providers.media.documents",
            "com.android.providers.downloads.documents",
        )
    }

    private var rwPathAllowedByUser: String = ""
    private lateinit var workspaceFolder: DocumentFile

    init {
        val coroutineScope = CoroutineScope(Dispatchers.IO)
        coroutineScope.launch {
            DataStoreUtils.readStringPref(preferences, AppPrefs.SAF_PATH, "") {
                arePermissionsGrantedToFolder(it)
            }
        }
    }

    fun arePermissionsGrantedToFolder(path: String): Boolean {
        val foldersUriPermissions = appContext.contentResolver.persistedUriPermissions
        for (folder in foldersUriPermissions) {
            val persistedUriString = folder.uri.toString()
            if (path == persistedUriString) {
                // If folder with granted permissions doesn't exists
                // (eg. user deleted folder, or apk data restored externally from a backup)
                // then, we should ask user to grant permissions to a folder again
                if (!DocumentFile.fromTreeUri(appContext, folder.uri)!!.exists()) {
                    return false
                }

                // check if uri has r/w permission
                if (folder.isWritePermission && folder.isReadPermission) {
                    rwPathAllowedByUser = path
                    return true
                }
            } else {
                // if we have permission in some folder we don't need to, permission to it will be revoked
                appContext.revokeUriPermission(
                    folder.uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        return false
    }

    // Create/obtains a subfolder localized in path selected by user
    // this path will be used to store images that will be utilized by DSU
    @Throws(Exception::class)
    private fun getWorkspaceFolder(): DocumentFile {
        if (this::workspaceFolder.isInitialized && workspaceFolder.canRead()) {
            return workspaceFolder
        }

        if (rwPathAllowedByUser.isEmpty()) {
            throw Exception("Allowed path by user is empty, ask user to allow storage permission again.")
        }

        val writeableDir =
            DocumentFile.fromTreeUri(appContext, rwPathAllowedByUser.toUri())
                ?: throw Exception("Workspace folder cannot be null.")

        workspaceFolder = writeableDir.findFile(Constants.WORKSPACE_FOLDER)
            ?: writeableDir.createDirectory(Constants.WORKSPACE_FOLDER)!!

        return workspaceFolder
    }

    fun cleanWorkspaceFolder(deleteAlsoGzFile: Boolean) {
        for (file in getWorkspaceFolder().listFiles()) {
            if (deleteAlsoGzFile || !file.name.toString().endsWith("gz")) {
                file.delete()
            }
        }
    }

    private fun copyFileToSafFolder(inputFile: Uri): Uri {
        val filename = getFilenameFromUri(inputFile)
        // Overwrite an earlier copy instead of accumulating "file (1).zip" duplicates.
        getWorkspaceFolder().findFile(filename)?.delete()
        val clone: DocumentFile = createDocumentFile(filename)
        openInputStream(inputFile).use { input ->
            openOutputStream(clone.uri).use { output ->
                input.copyTo(output, COPY_BUFFER_SIZE)
            }
        }
        return clone.uri
    }

    fun writeStringToFile(content: String, filename: String): String {
        val file = createDocumentFile(filename)
        val outputStream = openOutputStream(file.uri)
        outputStream.write(content.toByteArray())
        outputStream.close()
        return FilenameUtils.getFilePath(file.uri, false).replace("file://", "")
    }

    fun writeStringToExternalFileDir(content: String, filename: String): String {
        val externalFilesDir = appContext.getExternalFilesDir(null)
            ?: throw IOException("externalFilesDir cannot be null.")
        val newFile = File(externalFilesDir.absolutePath + "/$filename")
        if (newFile.exists()) {
            newFile.delete()
        }
        newFile.createNewFile()
        newFile.writeBytes(content.toByteArray())
        return newFile.absolutePath
    }

    fun writeStringToUri(content: String, uri: Uri): String {
        val outputStream = appContext.contentResolver.openOutputStream(uri)!!
        outputStream.write(content.toByteArray())
        outputStream.close()
        return FilenameUtils.getFilePath(uri, false).replace("file://", "")
    }

    fun readFileFromAssets(filename: String): String {
        return appContext.assets.open(filename).bufferedReader()
            .use { it.readText() }
    }

    fun getFilenameFromUri(uri: Uri): String {
        val queried = FilenameUtils.queryName(appContext.contentResolver, uri)
        if (queried.contains('.')) {
            return queried
        }
        // Some providers hand out documents without a usable display name (a media row whose file
        // is gone, an opaque document id, ...). Sniff the archive header so the caller still gets
        // a name the rest of the pipeline (extension checks, system installer URL) understands.
        val sniffed = sniffArchiveExtension(uri) ?: return queried
        return "system.$sniffed"
    }

    /** Reads the first bytes of [uri] to guess the archive type; null when it cannot tell. */
    private fun sniffArchiveExtension(uri: Uri): String? {
        return runCatching {
            openInputStream(uri).use { input ->
                val header = ByteArray(4)
                if (input.read(header) < 2) {
                    return null
                }
                when {
                    header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte() -> "zip"
                    header[0] == 0x1f.toByte() && header[1] == 0x8b.toByte() -> "gz"
                    else -> null
                }
            }
        }.getOrNull()
    }

    fun getFilesizeFromUri(uri: Uri): Long {
        return FilenameUtils.getLengthFromFile(appContext, uri)
    }

    fun openInputStream(uri: Uri): InputStream {
        return appContext.contentResolver.openInputStream(uri)!!
    }

    fun openOutputStream(uri: Uri): OutputStream {
        return appContext.contentResolver.openOutputStream(uri)!!
    }

    fun createDocumentFile(filename: String): DocumentFile {
        return getWorkspaceFolder().createFile("application/octet-stream", filename)!!
    }

    fun getUriSafe(uri: Uri): Uri {
        if (isPathWrong(uri)) {
            return copyFileToSafFolder(uri)
        }
        return uri
    }

    /**
     * com.android.dynsystem decides between "streaming gz" and "package zip" from the URL string
     * itself (InstallationAsyncTask#verifyAndPrepare), so the URL handed over has to end with one
     * of the supported suffixes. Packages picked from the recent/media provider come back as
     * opaque document URIs ("content://.../document/document%3A123") without any suffix, which the
     * system installer rejects with ERROR_INVALID_URL.
     */
    fun isUriAcceptableForSystemInstaller(uri: Uri): Boolean {
        if (isPathWrong(uri)) {
            return false
        }
        val value = uri.toString().lowercase()
        return SUPPORTED_URL_EXTENSIONS.any { value.endsWith(".$it") }
    }

    /**
     * Returns a URL the system installer accepts, without copying the package: the external
     * storage provider embeds the real path in the document id, so it can be turned into a
     * file:// URL (which com.android.dynsystem opens as a plain file). Returns null when the
     * document id carries no usable path.
     */
    fun resolveSystemInstallerUri(uri: Uri): Uri? {
        if (isUriAcceptableForSystemInstaller(uri)) {
            return uri
        }
        Log.d(javaClass.simpleName, "URI has no archive suffix, resolving its path: $uri")
        val path = resolveDocumentPath(uri)
        if (path == null) {
            Log.w(javaClass.simpleName, "Cannot resolve a real path for $uri")
            return null
        }
        Log.d(javaClass.simpleName, "Resolved $uri to $path")
        return Uri.fromFile(File(path))
    }

    private fun resolveDocumentPath(uri: Uri): String? {
        if (uri.scheme == "file") {
            return uri.path?.let { File(it) }?.takeIf { it.canRead() }?.absolutePath
        }
        val documentId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            ?: return null
        resolveMediaStorePath(uri, documentId)?.let { return it }
        val volume = documentId.substringBefore(':', "")
        val relative = documentId.substringAfter(':', "")
        if (volume.isEmpty() || relative.isEmpty()) {
            return null
        }
        val root = when {
            volume.equals("primary", true) -> Environment.getExternalStorageDirectory().absolutePath
            // Removable volumes use their UUID as volume id: "1A2B-3C4D:Documents/system.zip".
            // Other document id shapes ("document:621") are not volume ids and must not end up as
            // a made up "/storage/<id>" path.
            volume.matches(Regex("^[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}$")) -> "/storage/$volume"
            else -> return null
        }
        val file = File(root, relative)
        // Never hand a path outside the storage volume to the system installer.
        if (!file.canonicalPath.startsWith(File(root).canonicalPath + File.separator)) {
            return null
        }
        // The app itself cannot read external storage (scoped storage), the system installer can,
        // so do not gate this on File.canRead().
        return file.absolutePath
    }

    /**
     * The media library ("Recent", "Documents" bucket) and Downloads hand out documents whose id is
     * just a MediaStore row number, so the path has to come from that row. The app itself is not
     * allowed to read MediaStore._data, but the privileged service (shell/root) is.
     */
    private fun resolveMediaStorePath(uri: Uri, documentId: String): String? {
        Log.d(javaClass.simpleName, "media document ${uri.authority} / $documentId")
        if (uri.authority !in MEDIA_DOCUMENT_AUTHORITIES) {
            return null
        }
        val rowId = documentId.substringAfter(':', "")
            .takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
            ?: return null
        // Readability is checked by com.android.dynsystem (uid 1000), not by this app.
        return queryMediaStorePath(rowId)
    }

    private fun queryMediaStorePath(rowId: String): String? {
        runCatching {
            val projection = arrayOf(MediaStore.MediaColumns.DATA)
            appContext.contentResolver.query(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                projection,
                "_id=?",
                arrayOf(rowId),
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotEmpty() }?.let { return it }
                }
            }
        }.onFailure {
            Log.d(javaClass.simpleName, "Cannot read the media path of row $rowId in-process", it)
        }
        if (!PrivilegedProvider.isConnected()) {
            Log.w(javaClass.simpleName, "Privileged service is not connected, cannot read _data")
            return null
        }
        return runCatching {
            val output = PrivilegedProvider.getService().runCommand(
                "content query --uri content://media/external/file/$rowId --projection _data",
            )
            Log.d(javaClass.simpleName, "media row $rowId -> ${output.trim()}")
            output.lineSequence().firstNotNullOfOrNull { line ->
                line.substringAfter("_data=", "").trimEnd().takeIf { it.startsWith("/") }
            }
        }.getOrNull()
    }

    private fun isPathWrong(uri: Uri): Boolean {
        return uri.path.toString().contains("msf:")
    }
}
