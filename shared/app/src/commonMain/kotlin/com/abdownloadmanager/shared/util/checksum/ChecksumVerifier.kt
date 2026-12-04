package com.abdownloadmanager.shared.util.checksum

import com.abdownloadmanager.shared.util.FileChecksum
import com.abdownloadmanager.shared.util.FileChecksumAlgorithm
import com.abdownloadmanager.shared.util.HashUtil
import ir.amirab.downloader.DownloadManagerEvents
import ir.amirab.downloader.DownloadManagerMinimalControl
import ir.amirab.downloader.db.TransactionalFileSaver
import ir.amirab.downloader.downloaditem.IDownloadItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * State of the checksum check of one download.
 * Only [ChecksumVerifyResult]s are saved; [Verifying] lives in memory.
 */
sealed interface ChecksumVerifyState {
    data class Verifying(val percent: Int) : ChecksumVerifyState
}

@Serializable
sealed interface ChecksumVerifyResult : ChecksumVerifyState {
    val algorithm: String

    @Serializable
    @SerialName("matched")
    data class Matched(
        override val algorithm: String,
    ) : ChecksumVerifyResult

    @Serializable
    @SerialName("mismatched")
    data class Mismatched(
        override val algorithm: String,
        val expected: String,
        val actual: String,
    ) : ChecksumVerifyResult

    /** the file could not be read or the algorithm is unknown */
    @Serializable
    @SerialName("failed")
    data class Failed(
        override val algorithm: String,
        val reason: String,
    ) : ChecksumVerifyResult
}

/**
 * Checks the expected checksum of a download (IDownloadItem.fileChecksum) when it completes.
 * Results are kept in one small JSON file so the list can show them after a restart.
 */
class ChecksumVerifier(
    private val downloadManager: DownloadManagerMinimalControl,
    private val scope: CoroutineScope,
    private val resultFile: File,
    private val fileSaver: TransactionalFileSaver,
    private val getOutputFile: (IDownloadItem) -> File,
) {
    private val _states = MutableStateFlow<Map<Long, ChecksumVerifyState>>(emptyMap())
    val states: StateFlow<Map<Long, ChecksumVerifyState>> = _states.asStateFlow()

    private val _finishedResults = MutableSharedFlow<Pair<IDownloadItem, ChecksumVerifyResult>>(extraBufferCapacity = 16)

    /** every finished check, for notifications */
    val finishedResults: SharedFlow<Pair<IDownloadItem, ChecksumVerifyResult>> = _finishedResults.asSharedFlow()

    private val runningChecks = ConcurrentHashMap<Long, Job>()
    private val saveLock = Mutex()
    private var listenJob: Job? = null

    private val serializer = MapSerializer(Long.serializer(), ChecksumVerifyResult.serializer())

    fun boot() {
        val saved = runCatching { fileSaver.readObject(resultFile, serializer) }.getOrNull().orEmpty()
        _states.value = saved
        listenJob?.cancel()
        listenJob = downloadManager.listOfJobsEvents.onEach { event ->
            when (event) {
                is DownloadManagerEvents.OnJobCompleted -> {
                    if (event.downloadItem.fileChecksum != null) {
                        verify(event.downloadItem)
                    } else {
                        forget(event.downloadItem.id)
                    }
                }
                // the file is being (re)written: an old result does not hold any more
                is DownloadManagerEvents.OnJobStarting -> forget(event.downloadItem.id)
                is DownloadManagerEvents.OnJobRemoved -> forget(event.downloadItem.id)
                else -> {}
            }
        }.launchIn(scope)
    }

    /**
     * (Re)checks [downloadItem] against its expected checksum. Does nothing when it has none.
     */
    fun verify(downloadItem: IDownloadItem) {
        val expected = runCatching { FileChecksum.fromNullableString(downloadItem.fileChecksum) }
            .getOrNull() ?: return
        val id = downloadItem.id
        runningChecks.remove(id)?.cancel()
        setState(id, ChecksumVerifyState.Verifying(0))
        runningChecks[id] = scope.launch {
            val result = withContext(Dispatchers.IO) {
                checkFile(getOutputFile(downloadItem), expected) { percent ->
                    setState(id, ChecksumVerifyState.Verifying(percent))
                }
            }
            setState(id, result)
            runningChecks.remove(id)
            save()
            _finishedResults.tryEmit(downloadItem to result)
        }
    }

    private fun forget(id: Long) {
        runningChecks.remove(id)?.cancel()
        if (_states.value.containsKey(id)) {
            _states.update { it - id }
            scope.launch { save() }
        }
    }

    private fun setState(id: Long, state: ChecksumVerifyState) {
        _states.update { it + (id to state) }
    }

    private suspend fun save() {
        saveLock.withLock {
            val results = _states.value
                .mapNotNull { (id, state) -> (state as? ChecksumVerifyResult)?.let { id to it } }
                .toMap()
            withContext(Dispatchers.IO) {
                resultFile.parentFile?.mkdirs()
                fileSaver.writeObject(resultFile, results, serializer)
            }
        }
    }

    companion object {
        /**
         * Hashes [file] and compares it with [expected]. Pure function, used by tests too.
         */
        fun checkFile(
            file: File,
            expected: FileChecksum,
            onPercent: (Int) -> Unit = {},
        ): ChecksumVerifyResult {
            val algorithm = normalizeAlgorithm(expected.algorithm)
                ?: return ChecksumVerifyResult.Failed(expected.algorithm, "Unknown algorithm")
            if (!file.isFile) {
                return ChecksumVerifyResult.Failed(algorithm, "File not found")
            }
            val actual = try {
                HashUtil.fileHash(algorithm, file, onPercent)
            } catch (e: Exception) {
                return ChecksumVerifyResult.Failed(algorithm, e.message ?: e::class.simpleName.orEmpty())
            }
            return if (actual.equals(expected.value.trim(), ignoreCase = true)) {
                ChecksumVerifyResult.Matched(algorithm)
            } else {
                ChecksumVerifyResult.Mismatched(algorithm, expected.value.trim(), actual)
            }
        }

        /** accepts "sha256", "SHA-256", "sha-256", ... */
        fun normalizeAlgorithm(name: String): String? {
            val key = name.replace("-", "").replace("_", "").trim().lowercase()
            return FileChecksumAlgorithm.all()
                .firstOrNull { it.algorithm.replace("-", "").lowercase() == key }
                ?.algorithm
        }
    }
}
