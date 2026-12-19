package com.example.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.model.ModelLoadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.TimeUnit

/**
 * Manages MediaPipe .task model bundles with:
 * - Concurrent download serialization via Mutex (prevents .part file corruption)
 * - Fast uncompressed asset mapping from app/src/main/assets/ with compressed fallback
 * - ZIP magic-byte header & minimum size validation against corrupt/truncated downloads
 * - Automatic cleanup & recovery helper if a model fails MediaPipe native init
 */
class ModelAssetManager(private val context: Context) {

    enum class ModelSpec(
        val fileName: String,
        val downloadUrl: String,
        val displayName: String,
        val minValidBytes: Long
    ) {
        HAND(
            fileName = "hand_landmarker.task",
            downloadUrl = "https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/latest/hand_landmarker.task",
            displayName = "Hand Landmarker",
            minValidBytes = 1_000_000L
        ),
        FACE(
            fileName = "face_landmarker.task",
            downloadUrl = "https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/latest/face_landmarker.task",
            displayName = "Face Landmarker",
            minValidBytes = 1_000_000L
        ),
        POSE(
            fileName = "pose_landmarker_lite.task",
            downloadUrl = "https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/latest/pose_landmarker_lite.task",
            displayName = "Pose Landmarker (Lite)",
            minValidBytes = 1_000_000L
        )
    }

    companion object {
        // Process-wide mutex prevents two callers from writing the same .part file concurrently
        private val downloadMutex = Mutex()
        private const val MAX_DOWNLOAD_RETRIES = 2
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val modelsDir: File
        get() = File(context.filesDir, "mediapipe_models").apply {
            if (!exists()) mkdirs()
        }

    fun areAllModelsAvailable(): Boolean {
        return ModelSpec.entries.all { isModelAvailable(it) }
    }

    fun isModelAvailable(spec: ModelSpec): Boolean {
        if (hasBundledAsset(spec.fileName)) return true
        val localFile = File(modelsDir, spec.fileName)
        return isValidTaskBundle(localFile, spec.minValidBytes)
    }

    fun deleteCorruptModel(spec: ModelSpec) {
        runCatching {
            File(modelsDir, spec.fileName).delete()
            File(modelsDir, "${spec.fileName}.part").delete()
        }
    }

    fun clearAllCachedModels() {
        ModelSpec.entries.forEach { deleteCorruptModel(it) }
    }

    private fun hasBundledAsset(fileName: String): Boolean {
        return runCatching {
            context.assets.list("")?.contains(fileName) == true
        }.getOrDefault(false)
    }

    private fun isValidTaskBundle(file: File, minBytes: Long): Boolean {
        if (!file.exists() || !file.isFile || file.length() < minBytes) return false
        return runCatching {
            FileInputStream(file).use { fis ->
                val header = ByteArray(4)
                val read = fis.read(header)
                // MediaPipe .task bundles are ZIP archives starting with PK (0x50 0x4B)
                read >= 2 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()
            }
        }.getOrDefault(false)
    }

    private fun hasNetworkConnection(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    suspend fun ensureModelsReady(
        onProgress: (ModelLoadState) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        downloadMutex.withLock {
            runCatching {
                onProgress(ModelLoadState.Checking)
                val specs = ModelSpec.entries
                specs.forEachIndexed { index, spec ->
                    if (!isModelAvailable(spec)) {
                        // Purge any corrupt/partial leftovers before re-downloading
                        deleteCorruptModel(spec)
                        if (!hasNetworkConnection()) {
                            error("No internet connection to download ${spec.displayName}. Connect to Wi-Fi or bundle .task files in app/src/main/assets/.")
                        }
                        downloadModelWithRetry(spec) { fileProgress ->
                            val overall = (index + fileProgress) / specs.size.toFloat()
                            onProgress(ModelLoadState.Downloading(spec.displayName, overall))
                        }
                    }
                }
                onProgress(ModelLoadState.Ready)
            }.onFailure { err ->
                onProgress(
                    ModelLoadState.Error(
                        err.localizedMessage ?: "Failed to download MediaPipe vision models."
                    )
                )
            }
        }
    }

    private fun downloadModelWithRetry(spec: ModelSpec, onFileProgress: (Float) -> Unit) {
        var lastError: Throwable? = null
        repeat(MAX_DOWNLOAD_RETRIES) { attempt ->
            try {
                downloadModelOnce(spec, onFileProgress)
                return
            } catch (t: Throwable) {
                lastError = t
                deleteCorruptModel(spec)
                if (attempt + 1 < MAX_DOWNLOAD_RETRIES) {
                    Thread.sleep(600L * (attempt + 1))
                }
            }
        }
        throw lastError ?: IllegalStateException("Download failed for ${spec.displayName}")
    }

    private fun downloadModelOnce(spec: ModelSpec, onFileProgress: (Float) -> Unit) {
        val targetFile = File(modelsDir, spec.fileName)
        val tempFile = File(modelsDir, "${spec.fileName}.part")

        val request = Request.Builder().url(spec.downloadUrl).build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                error("HTTP ${response.code} downloading ${spec.displayName}")
            }
            val body = response.body ?: error("Empty response for ${spec.displayName}")
            val totalBytes = body.contentLength().coerceAtLeast(1L)

            body.byteStream().use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var downloaded = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        onFileProgress((downloaded.toFloat() / totalBytes).coerceIn(0f, 1f))
                    }
                    output.flush()
                    output.fd.sync()
                }
            }
        }

        if (!isValidTaskBundle(tempFile, spec.minValidBytes)) {
            tempFile.delete()
            error("Downloaded ${spec.fileName} is corrupt or incomplete.")
        }
        if (targetFile.exists()) targetFile.delete()
        if (!tempFile.renameTo(targetFile)) {
            tempFile.copyTo(targetFile, overwrite = true)
            tempFile.delete()
        }
    }

    /**
     * Loads a .task model into a read-only MappedByteBuffer (or direct ByteBuffer if compressed)
     * suitable for BaseOptions.builder().setModelAssetBuffer(buffer).
     */
    fun loadModelByteBuffer(spec: ModelSpec): ByteBuffer {
        if (hasBundledAsset(spec.fileName)) {
            // Fast zero-copy path when noCompress is active for .task assets
            runCatching {
                context.assets.openFd(spec.fileName).use { afd ->
                    FileInputStream(afd.fileDescriptor).channel.use { channel ->
                        return channel.map(
                            FileChannel.MapMode.READ_ONLY,
                            afd.startOffset,
                            afd.declaredLength
                        )
                    }
                }
            }
            // Fallback for compressed assets
            context.assets.open(spec.fileName).use { input ->
                val bytes = input.readBytes()
                return ByteBuffer.allocateDirect(bytes.size).apply {
                    put(bytes)
                    rewind()
                }
            }
        }
        val file = File(modelsDir, spec.fileName)
        require(isValidTaskBundle(file, spec.minValidBytes)) {
            "Model ${spec.fileName} is missing or corrupt."
        }
        FileInputStream(file).channel.use { channel ->
            return channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length())
        }
    }
}
