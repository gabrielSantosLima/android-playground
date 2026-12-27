package com.example.voiceinputlab.core.models

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Downloads, verifies, stores and deletes speech models under [rootDir].
 *
 * Files are downloaded to `<name>.part` and resumed with HTTP Range requests. A file is
 * only moved into place after its size and SHA-256 match the pinned catalog values.
 */
class ModelManager(
    private val rootDir: File,
    private val client: OkHttpClient = defaultClient(),
) {
    fun modelDir(spec: ModelSpec): File = File(rootDir, spec.id)

    fun fileFor(spec: ModelSpec, file: ModelFile): File = File(modelDir(spec), file.name)

    /** Absolute path of a file that belongs to [spec]. */
    fun pathFor(spec: ModelSpec, fileName: String): String = File(modelDir(spec), fileName).absolutePath

    /** True when every file of [spec] exists with the expected size. */
    fun isInstalled(spec: ModelSpec): Boolean =
        spec.files.all { file -> fileFor(spec, file).let { it.isFile && it.length() == file.sizeBytes } }

    fun installedBytes(spec: ModelSpec): Long =
        spec.files.sumOf { file -> fileFor(spec, file).let { if (it.isFile) it.length() else 0L } }

    fun totalInstalledBytes(): Long = ModelCatalog.all.sumOf { installedBytes(it) }

    /** Removes every file of [spec], including partial downloads. */
    fun delete(spec: ModelSpec): Boolean {
        val dir = modelDir(spec)
        return !dir.exists() || dir.deleteRecursively()
    }

    /**
     * Downloads all missing files of [spec] and verifies size and SHA-256.
     * Already valid files are skipped, so calling this again after a failure resumes the work.
     * [onProgress] receives (bytes completed, total bytes) and is invoked from an IO thread.
     */
    suspend fun download(
        spec: ModelSpec,
        onProgress: (completedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val job = coroutineContext[Job]
        runCatching {
            val dir = modelDir(spec)
            if (!dir.exists() && !dir.mkdirs()) throw IOException("Cannot create model directory: $dir")

            val total = spec.totalBytes
            var completedBefore = 0L
            for (file in spec.files) {
                job?.ensureActive()
                val target = fileFor(spec, file)
                if (target.isFile && target.length() == file.sizeBytes && sha256(target) == file.sha256) {
                    completedBefore += file.sizeBytes
                    onProgress(completedBefore, total)
                    continue
                }
                if (target.exists()) target.delete()
                downloadFile(spec, file, dir, completedBefore, total, onProgress, job)
                completedBefore += file.sizeBytes
                onProgress(completedBefore, total)
            }
            if (!isInstalled(spec)) throw IOException("Model '${spec.id}' is incomplete after download")
            onProgress(total, total)
        }
    }

    private fun downloadFile(
        spec: ModelSpec,
        file: ModelFile,
        dir: File,
        completedBefore: Long,
        total: Long,
        onProgress: (Long, Long) -> Unit,
        job: Job?,
    ) {
        val target = fileFor(spec, file)
        val part = File(dir, file.name + ".part")
        var existing = if (part.isFile) part.length() else 0L
        if (existing > file.sizeBytes) {
            part.delete()
            existing = 0L
        }

        if (existing < file.sizeBytes) {
            val request = Request.Builder()
                .url(file.url)
                .apply { if (existing > 0) header("Range", "bytes=$existing-") }
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Download failed for ${file.name}: HTTP ${response.code}")
                }
                val body = response.body ?: throw IOException("Empty response for ${file.name}")
                val append = response.code == 206 && existing > 0
                if (!append) existing = 0L
                var lastReported = 0L
                FileOutputStream(part, append).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        var downloadedInCall = 0L
                        while (true) {
                            job?.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            existing += read
                            downloadedInCall += read
                            if (downloadedInCall - lastReported >= PROGRESS_STEP_BYTES) {
                                lastReported = downloadedInCall
                                onProgress(completedBefore + existing, total)
                            }
                        }
                    }
                }
            }
        }

        if (part.length() != file.sizeBytes) {
            throw IOException(
                "Size mismatch for ${file.name}: expected ${file.sizeBytes}, got ${part.length()}",
            )
        }
        val digest = sha256(part)
        if (!digest.equals(file.sha256, ignoreCase = true)) {
            part.delete()
            throw IOException("Checksum mismatch for ${file.name}")
        }
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) {
            part.copyTo(target, overwrite = true)
            part.delete()
        }
        if (!target.isFile || target.length() != file.sizeBytes) {
            throw IOException("Could not finalize ${file.name}")
        }
    }

    companion object {
        private const val BUFFER_SIZE = 256 * 1024
        private const val PROGRESS_STEP_BYTES = 512 * 1024

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
