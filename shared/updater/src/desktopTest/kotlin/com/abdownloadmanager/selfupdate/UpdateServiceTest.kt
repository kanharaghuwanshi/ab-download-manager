package com.abdownloadmanager.selfupdate

import com.sun.net.httpserver.HttpServer
import io.github.z4kn4fein.semver.Version
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.ArrayDeque
import java.util.Base64
import java.util.Collections
import java.util.Random
import kotlin.test.*
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class UpdateServiceTest {
    private val keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val folder: File = Files.createTempDirectory("myidm-update").toFile()
    private val data = ByteArray(3_000_000).also { Random(1).nextBytes(it) }
    private var served = data
    private var manifestText: String? = null
    private var ranges = true
    private val cuts = ArrayDeque<Int>() // bytes to send before the connection is cut
    private var chunkDelay = 0L
    private val requestedRanges = Collections.synchronizedList(mutableListOf<String?>())
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = java.util.concurrent.Executors.newCachedThreadPool()
        createContext("/update.json") { exchange ->
            val bytes = manifestText?.toByteArray()
            if (bytes == null) exchange.sendResponseHeaders(503, -1)
            else {
                exchange.sendResponseHeaders(200, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                if (bytes.isNotEmpty()) exchange.responseBody.write(bytes)
            }
            exchange.close()
        }
        createContext("/file") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            requestedRanges += range
            val start = if (ranges) range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0 else 0
            if (ranges && range != null) {
                exchange.responseHeaders.add("Content-Range", "bytes $start-${served.size - 1}/${served.size}")
            }
            exchange.sendResponseHeaders(if (ranges && range != null) 206 else 200, (served.size - start).toLong())
            val end = cuts.poll()?.let { start + it } ?: served.size
            runCatching {
                for (from in start until end step 65536) {
                    exchange.responseBody.write(served, from, minOf(65536, end - from))
                    if (chunkDelay > 0) Thread.sleep(chunkDelay)
                }
            }
            exchange.close()
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"

    @AfterTest
    fun cleanup() {
        scope.cancel()
        server.stop(0)
        folder.deleteRecursively()
    }

    private fun manifest(version: String, schema: Int = 1, key: java.security.PrivateKey = keys.private): String {
        val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        val payload = """{"schema":$schema,"version":"$version","pageUrl":"x","future":1,"packages":[{"platform":"windows",
            "arch":"x64","kind":"installer","name":"MyIDM_$version.exe","url":"$base/file","size":${data.size},"sha256":"$sha"}]}""".toByteArray()
        val signature = Signature.getInstance("Ed25519").run { initSign(key); update(payload); sign() }
        val base64 = Base64.getEncoder()
        return """{"payload":"${base64.encodeToString(payload)}","signature":"${base64.encodeToString(signature)}"}"""
    }

    private var helperWorks = true
    private val launched = mutableListOf<List<String>>()
    private val autoCheck = MutableStateFlow(false)
    private val autoDownload = MutableStateFlow(false)
    private val exited = CompletableDeferred<Unit>()

    private fun service(current: String = "1.11.3-myidm.9") = UpdateService(
        currentVersion = Version.parse(current),
        folder = folder,
        manifestUrl = "$base/update.json",
        verifier = ManifestVerifier(Base64.getEncoder().encodeToString(keys.public.encoded), allowHttp = true),
        client = { OkHttpClient() },
        autoCheck = autoCheck,
        autoDownload = autoDownload,
        showPopup = MutableStateFlow(true),
        installation = UpdateInstallation(folder, File(folder, "app").apply { mkdirs() }, "MyIDM.exe", 300) { _, args ->
            launched += args
            if (helperWorks) File(folder, "helper.log").writeText("start")
        },
        scope = scope,
        exitApp = { exited.complete(Unit) },
        checkInterval = 24.hours,
        startDelay = 10.milliseconds,
        downloader = PackageDownloader(folder, { OkHttpClient() }, List(3) { 20.milliseconds }),
    )

    private suspend inline fun <reified T : UpdateState> UpdateService.await(): T =
        withTimeout(15.seconds) { state.first { it is T } as T }

    private fun run(block: suspend CoroutineScope.() -> Unit) = runBlocking { block() }

    @Test
    fun `versions are compared by number`() = run {
        for ((version, isNew) in listOf(
            "1.11.3-myidm.10" to true, "1.12.0-myidm.1" to true, "1.11.3" to true,
            "1.11.3-myidm.9" to false, "1.11.3-myidm.8" to false, "1.9.9-myidm.99" to false,
        )) {
            manifestText = manifest(version)
            val service = service()
            service.checkNow()
            if (isNew) service.await<UpdateState.Available>() else service.await<UpdateState.UpToDate>()
        }
    }

    @Test
    fun `foreign, changed, broken and unknown manifests are refused`() = run {
        val other = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().private
        val changed = manifest("2.0.0").let { it.replaceRange(40, 41, if (it[40] == 'A') "B" else "A") }
        for (text in listOf(manifest("2.0.0", key = other), changed, "<html>", "", manifest("2.0.0", schema = 2), manifest("new"), null)) {
            manifestText = text
            val service = service()
            service.checkNow()
            service.await<UpdateState.CheckFailed>()
            assertFalse(File(folder, "update.json").exists())
        }
    }

    @Test
    fun `download continues after cuts, pause and restart, then installs`() = run {
        manifestText = manifest("2.0.0")
        cuts += 500_000
        cuts += 700_000
        chunkDelay = 20
        val first = service()
        first.checkNow()
        first.await<UpdateState.Available>()
        first.download()
        withTimeout(15.seconds) { first.state.first { it is UpdateState.Downloading && it.done > 1_500_000 } }
        first.pauseDownload()
        val paused = first.await<UpdateState.Available>()
        assertTrue(paused.downloaded > 1_500_000)

        val second = service() // the app was restarted; nothing is asked from the server
        manifestText = null
        second.start(automatic = false)
        assertEquals(paused.downloaded, second.await<UpdateState.Available>().downloaded)
        second.download()
        val ready = second.await<UpdateState.Ready>()
        assertContentEquals(data, ready.file.readBytes())
        assertEquals("bytes=${paused.downloaded}-", requestedRanges.last())

        val third = service()
        third.start(automatic = false)
        third.await<UpdateState.Ready>()
        helperWorks = false // then the app stays open
        third.installAndRestart()
        assertNotNull(third.await<UpdateState.Available>().error)
        assertFalse(exited.isCompleted)
        helperWorks = true
        launched.clear()
        third.download() // finds the finished file
        third.await<UpdateState.Ready>()
        third.installAndRestart()
        withTimeout(5.seconds) { exited.await() }
        assertTrue(launched.single().containsAll(listOf("-Target", "2.0.0", "-Installer", ready.file.path)))

        val updated = service("2.0.0") // the new version starts
        updated.start(automatic = false)
        updated.await<UpdateState.UpToDate>()
        assertEquals("2.0.0", File(folder, "started.txt").readText())
        assertFalse(File(folder, "install.json").exists())
    }

    @Test
    fun `server without ranges starts again`() = run {
        manifestText = manifest("2.0.0")
        ranges = false
        cuts += 500_000
        val service = service()
        service.checkNow()
        service.await<UpdateState.Available>()
        service.download()
        assertContentEquals(data, service.await<UpdateState.Ready>().file.readBytes())
    }

    @Test
    fun `changed package is never installed`() = run {
        manifestText = manifest("2.0.0")
        served = data.clone().also { it[100] = (it[100] + 1).toByte() }
        val service = service()
        service.checkNow()
        service.await<UpdateState.Available>()
        service.download()
        withTimeout(15.seconds) { service.state.first { it is UpdateState.Available && it.error != null } }
        assertTrue(folder.listFiles()!!.none { it.extension in listOf("exe", "part") })

        served = data // now a good one, changed after the download
        delay(100)
        service.download()
        val ready = service.await<UpdateState.Ready>()
        ready.file.writeBytes(data.clone().also { it[0] = (it[0] + 1).toByte() })
        service.installAndRestart()
        service.await<UpdateState.Available>()
        assertTrue(launched.isEmpty())
    }

    @Test
    fun `failed installation is reported`() = run {
        manifestText = manifest("2.0.0")
        val first = service()
        first.checkNow()
        first.await<UpdateState.Available>()
        first.download()
        first.await<UpdateState.Ready>()
        first.installAndRestart()
        withTimeout(5.seconds) { exited.await() }
        File(folder, "result.txt").writeText("The new version did not start.")
        val again = service()
        again.start(automatic = false)
        assertEquals("The new version did not start.", again.await<UpdateState.Available>().error)
        withTimeout(5.seconds) { again.windowOpen.first { it } }
        Unit
    }

    @Test
    fun `automatic check, popup, remind later and skip`() = run {
        manifestText = manifest("2.0.0")
        autoCheck.value = true
        val first = service()
        first.start()
        withTimeout(5.seconds) { first.windowOpen.first { it } }
        first.remindLater()

        val second = service()
        second.start()
        second.await<UpdateState.Available>()
        delay(300)
        assertFalse(second.windowOpen.value)
        assertNotNull(second.badge.value)
        second.skipVersion()
        withTimeout(5.seconds) { second.badge.first { it == null } }

        autoDownload.value = true // not for the skipped version, but for a later one
        delay(200)
        assertIs<UpdateState.Available>(second.state.value)
        manifestText = manifest("2.0.1")
        second.checkNow()
        second.await<UpdateState.Ready>()
        withTimeout(5.seconds) { second.windowOpen.first { it } }
        Unit
    }
}
