package com.abdownloadmanager.selfupdate

import com.abdownloadmanager.selfupdate.UpdateInstallation.Outcome
import io.github.z4kn4fein.semver.Version
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.UnknownHostException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

sealed interface UpdateState {
    /** states that know about a newer version */
    sealed interface WithUpdate : UpdateState {
        val manifest: UpdateManifest
    }

    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class CheckFailed(val message: String) : UpdateState

    /** [downloaded] is more than 0 after a paused download; [error] tells why the last attempt to get or install it failed */
    data class Available(
        override val manifest: UpdateManifest,
        val downloaded: Long = 0,
        val error: String? = null,
    ) : WithUpdate

    data class Downloading(
        override val manifest: UpdateManifest, val done: Long, val total: Long, val speed: Long,
    ) : WithUpdate

    data class Verifying(override val manifest: UpdateManifest) : WithUpdate
    data class Ready(override val manifest: UpdateManifest, val file: File) : WithUpdate
    data class Installing(override val manifest: UpdateManifest) : WithUpdate
}

/** kept in `status.json` of the update folder */
@Serializable
data class UpdateMemory(
    val lastCheckedAt: Long = 0,
    val skippedVersion: String? = null,
    val remindVersion: String? = null,
    val remindAt: Long = 0,
)

/**
 * MyIDM (D-046): the only owner of the update state. The window, the badge and the settings page show [state].
 * Nothing is installed without a click: the settings only decide about checking, downloading and the popup.
 */
class UpdateService(
    private val currentVersion: Version,
    private val folder: File,
    private val manifestUrl: String,
    private val verifier: ManifestVerifier,
    private val client: () -> OkHttpClient,
    private val autoCheck: StateFlow<Boolean>,
    private val autoDownload: StateFlow<Boolean>,
    private val showPopup: StateFlow<Boolean>,
    /** null: not installed by the installer (portable or run from source), the user updates by hand */
    private val installation: UpdateInstallation?,
    private val scope: CoroutineScope,
    private val exitApp: suspend () -> Unit,
    private val checkInterval: Duration = 24.hours,
    private val startDelay: Duration = 15.seconds,
    private val downloader: PackageDownloader = PackageDownloader(folder, client),
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = _state.asStateFlow()
    private val memoryFile = File(folder, "status.json")
    private val manifestFile = File(folder, "update.json")
    private val _memory = MutableStateFlow(readMemory())
    val memory = _memory.asStateFlow()
    val windowOpen = MutableStateFlow(false)

    val canInstall get() = installation != null

    /** the badge: an update the user has not skipped */
    val badge: StateFlow<UpdateState.WithUpdate?> = combine(state, memory) { s, m ->
        (s as? UpdateState.WithUpdate)?.takeIf { it.manifest.version != m.skippedVersion }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private val checkLock = Mutex()
    private var downloadJob: Job? = null
    private var started = false

    @Synchronized
    fun start(automatic: Boolean = true) {
        if (started) return
        started = true
        scope.launch(Dispatchers.IO) {
            folder.mkdirs()
            val outcome = runCatching { installation?.onAppStarted(currentVersion.toString()) }.getOrNull() ?: Outcome.None
            restore((outcome as? Outcome.Failed)?.reason)
            if (outcome is Outcome.Failed && state.value is UpdateState.WithUpdate) {
                remindLater()
                windowOpen.value = true
            }
            if (!automatic) return@launch
            delay(startDelay)
            launch { autoDownload.collect { if (it) downloadIfWanted() } }
            popupIfWanted()
            // turning the setting off cancels the waiting loop
            autoCheck.collectLatest { enabled -> if (enabled) checkPeriodically() }
        }
    }

    private suspend fun checkPeriodically() {
        var failures = 0
        while (true) {
            val age = System.currentTimeMillis() - memory.value.lastCheckedAt
            val wait = when {
                failures > 0 -> RETRY_DELAYS[minOf(failures, RETRY_DELAYS.size) - 1]
                age < 0 -> Duration.ZERO // the clock was changed
                else -> (checkInterval.inWholeMilliseconds - age).coerceAtLeast(0).milliseconds
            }
            // wakes up now and then: delay() does not count the time the PC sleeps
            if (wait > Duration.ZERO) {
                val step = minOf(wait, 30.minutes)
                delay(step)
                if (step < wait) continue
            }
            failures = if (check(automatic = true)) 0 else failures + 1
        }
    }

    /** @return false if it failed */
    private suspend fun check(automatic: Boolean): Boolean {
        val before = state.value
        if (isBusy(before) || !checkLock.tryLock()) return true
        try {
            // a known update stays visible during an automatic check
            val quiet = automatic && before is UpdateState.WithUpdate
            if (!quiet) _state.value = UpdateState.Checking
            try {
                val text = fetchManifest()
                val manifest = verifier.open(text)
                withContext(Dispatchers.IO) { writeSafely(manifestFile, text) }
                remember { it.copy(lastCheckedAt = System.currentTimeMillis()) }
                _state.compareAndSet(if (quiet) before else UpdateState.Checking, stateFor(manifest, null))
            } catch (e: CancellationException) {
                _state.compareAndSet(UpdateState.Checking, before)
                throw e
            } catch (e: Exception) {
                if (!quiet) {
                    _state.value = when {
                        before is UpdateState.Available -> before.copy(error = messageOf(e))
                        before is UpdateState.WithUpdate || automatic -> before
                        else -> UpdateState.CheckFailed(messageOf(e))
                    }
                }
                return false
            }
        } finally {
            checkLock.unlock()
        }
        if (automatic) popupIfWanted()
        downloadIfWanted()
        return true
    }

    private suspend fun fetchManifest(): String = withContext(Dispatchers.IO) {
        val quickClient = client().newBuilder().callTimeout(java.time.Duration.ofSeconds(30)).build()
        val request = Request.Builder().url(manifestUrl).header("Cache-Control", "no-cache").build()
        runInterruptible {
            quickClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw HttpStatusException(response.code)
                val source = response.body!!.source()
                if (source.request(MAX_MANIFEST_SIZE + 1)) throw UpdateException("The update information is too large.")
                source.readUtf8()
            }
        }
    }

    private fun packageOf(manifest: UpdateManifest) = manifest.packages.find {
        it.platform == "windows" && it.arch == "x64" && it.kind == "installer" && it.name.endsWith(".exe")
    }

    private fun stateFor(manifest: UpdateManifest, error: String?): UpdateState {
        // also refuses a replayed older manifest
        if (manifest.parsedVersion <= currentVersion) return UpdateState.UpToDate
        val item = packageOf(manifest) ?: throw UpdateException("The new version is not available for this PC.")
        val file = downloader.finishedFile(item)
        return if (installation != null && PackageDownloader.matches(file, item)) {
            if (error == null) UpdateState.Ready(manifest, file) else UpdateState.Available(manifest, item.size, error)
        } else UpdateState.Available(manifest, downloader.downloadedSize(item), error)
    }

    /** what was known when the app was closed; the saved file is verified again */
    private fun restore(error: String?) {
        if (!manifestFile.exists()) return
        runCatching { _state.value = stateFor(verifier.open(manifestFile.readText()), error) }
            .onFailure { manifestFile.delete() }
        if (state.value == UpdateState.UpToDate) {
            folder.listFiles { f -> f.extension == "exe" || f.extension == "part" }?.forEach { it.delete() }
        }
    }

    // region: actions of the user

    fun checkNow() {
        scope.launch { check(automatic = false) }
    }

    @Synchronized
    fun download() {
        val current = state.value as? UpdateState.Available ?: return
        if (installation == null || downloadJob?.isActive == true) return
        val manifest = current.manifest
        val item = packageOf(manifest) ?: return
        _state.value = UpdateState.Downloading(manifest, current.downloaded.coerceAtMost(item.size), item.size, 0)
        downloadJob = scope.launch {
            try {
                val file = downloader.download(
                    item,
                    onProgress = { done, speed ->
                        _state.value = UpdateState.Downloading(manifest, done, item.size, speed)
                    },
                    onVerify = { _state.value = UpdateState.Verifying(manifest) },
                )
                _state.value = UpdateState.Ready(manifest, file)
                popupIfWanted()
            } catch (e: CancellationException) {
                _state.value = UpdateState.Available(manifest, downloader.downloadedSize(item))
                throw e
            } catch (e: Exception) {
                _state.value = UpdateState.Available(manifest, downloader.downloadedSize(item), messageOf(e))
            }
        }
    }

    /** keeps what was downloaded; the next [download] continues */
    fun pauseDownload() {
        downloadJob?.cancel()
    }

    fun installAndRestart() {
        val ready = state.value as? UpdateState.Ready ?: return
        val installation = installation ?: return
        if (!_state.compareAndSet(ready, UpdateState.Installing(ready.manifest))) return
        scope.launch(Dispatchers.IO) {
            try {
                val item = packageOf(ready.manifest)
                if (item == null || !PackageDownloader.matches(ready.file, item)) {
                    ready.file.delete()
                    throw UpdateException("The downloaded update was changed. Download it again.")
                }
                installation.launch(ready.file, ready.manifest.version)
            } catch (e: Exception) {
                _state.value = UpdateState.Available(ready.manifest, error = messageOf(e))
                return@launch
            }
            exitApp()
        }
    }

    fun remindLater() {
        val version = (state.value as? UpdateState.WithUpdate)?.manifest?.version
        if (version != null) {
            remember { it.copy(remindVersion = version, remindAt = System.currentTimeMillis() + 24.hours.inWholeMilliseconds) }
        }
        windowOpen.value = false
    }

    fun skipVersion() {
        val version = (state.value as? UpdateState.WithUpdate)?.manifest?.version ?: return
        remember { it.copy(skippedVersion = version) }
        pauseDownload()
        windowOpen.value = false
    }

    // endregion

    private fun isBusy(state: UpdateState) =
        state is UpdateState.Downloading || state is UpdateState.Verifying || state is UpdateState.Installing

    private fun downloadIfWanted() {
        val available = state.value as? UpdateState.Available ?: return
        if (autoDownload.value && available.manifest.version != memory.value.skippedVersion) download()
    }

    /** one popup per version, again after "remind me later"; with automatic downloads only when it is ready to install */
    private fun popupIfWanted() {
        val current = badge(state.value) ?: return
        val now = memory.value
        val waiting = now.remindVersion == current.manifest.version && System.currentTimeMillis() < now.remindAt
        if (!showPopup.value || waiting) return
        if (current is UpdateState.Ready || (current is UpdateState.Available && !(autoDownload.value && canInstall))) {
            windowOpen.value = true
        }
    }

    private fun badge(state: UpdateState) =
        (state as? UpdateState.WithUpdate)?.takeIf { it.manifest.version != memory.value.skippedVersion }

    private fun readMemory(): UpdateMemory =
        runCatching { json.decodeFromString<UpdateMemory>(memoryFile.readText()) }.getOrDefault(UpdateMemory())

    private fun remember(change: (UpdateMemory) -> UpdateMemory) {
        val value = _memory.updateAndGet(change)
        runCatching { writeSafely(memoryFile, json.encodeToString(value)) }
    }

    @Synchronized
    private fun writeSafely(file: File, text: String) {
        file.parentFile.mkdirs()
        val temporary = File(file.path + ".tmp")
        temporary.writeText(text)
        java.nio.file.Files.move(
            temporary.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
        )
    }

    companion object {
        private const val MAX_MANIFEST_SIZE = 1024L * 1024
        private val RETRY_DELAYS = listOf(10.minutes, 30.minutes, 2.hours, 6.hours)
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        private fun messageOf(e: Exception): String = when {
            e is UpdateException -> e.message.orEmpty()
            e is HttpStatusException && e.code == 404 -> "The latest release has no update information."
            e is HttpStatusException -> "The update server is not available now (error ${e.code}). Try again later."
            e is UnknownHostException -> "No internet connection."
            e is IOException -> "The connection to the update server failed. Try again later."
            else -> e.message ?: e.toString()
        }
    }
}
