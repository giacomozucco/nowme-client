package chat.schildi.revenge.ipc

import chat.schildi.revenge.UiState
import chat.schildi.revenge.actions.ActionResult
import chat.schildi.revenge.actions.DeferredActionResultCallback
import chat.schildi.revenge.config.ScAppDirs
import chat.schildi.revenge.config.keybindings.Action
import chat.schildi.revenge.util.escapeHtml
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.getString
import shire.res.generated.resources.Res
import shire.res.generated.resources.oauth_login_failure_details_title
import shire.res.generated.resources.oauth_login_failure_message
import shire.res.generated.resources.oauth_login_failure_title
import shire.res.generated.resources.oauth_login_success_message
import shire.res.generated.resources.oauth_login_success_title
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64
import kotlin.concurrent.thread
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.milliseconds

/**
 * Simple cross-platform single-instance guard.
 * Primary instance holds a file lock and accepts a few commands on a Unix socket private to the user.
 * The localhost TCP server only receives the browser redirect at the end of an OAuth login.
 * Secondary instance connects and sends a SHOW command to unminimize the UI and exits.
 */
object SingleInstance {
    private val log = Logger.withTag("SingleInstance")
    private const val CLIENT_TIMEOUT_MILLIS = 30_000

    private val dataDir = File(ScAppDirs.getUserDataDir()).also {
        it.mkdirs()
        restrictToOwner(it)
    }
    private val lockFile = File(dataDir, "app.lock")
    // Was used for commands over TCP, which any local program or user could send
    private val portFile = File(dataDir, "app.port")

    // Commands from a second launch: only this user can open the socket, and only these commands are accepted.
    private val commandSocket = File(dataDir, "app.sock")
    private val allowedCommands = setOf(Action.Global.SetMinimized.name, Action.Global.ConsumeLink.name)

    @Volatile
    private var lockChannel: FileChannel? = null

    @Volatile
    private var serverThread: Thread? = null

    private val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val commandScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val serverPort = CompletableDeferred<Int>()

    fun ensureSingleInstanceOrExit(openExistingInstance: Boolean) {
        if (tryAcquireLock()) {
            startServer()
            startCommandServer()
            return
        }
        // Another instance seems to be running; try to notify it and exit.
        log.i { "Another instance is already running" }
        if (openExistingInstance) {
            notifyExistingInstance("${Action.Global.SetMinimized.name} false")
        }
        exitProcess(0)
    }

    private fun tryAcquireLock(): Boolean {
        return try {
            lockChannel = FileChannel.open(
                lockFile.toPath(),
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE
            )
            val lock = lockChannel!!.tryLock()
            if (lock == null) {
                false
            } else {
                // Keep the lock and channel open for the lifetime of the process
                true
            }
        } catch (e: OverlappingFileLockException) {
            false
        } catch (e: Exception) {
            log.w("Failed to acquire lock, assuming another instance is running", e)
            false
        }
    }

    suspend fun awaitIpcServerPort() = serverPort.await()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun startServer() {
        serverThread = thread(name = "single-instance-ipc", isDaemon = true) {
            try {
                ServerSocket(0, 0, InetAddress.getByName(null)).use { server ->
                    val port = server.localPort
                    if (!serverPort.complete(port)) {
                        throw RuntimeException("Started IPC server twice on ports ${serverPort.getCompleted()} and $port")
                    }
                    portFile.delete()
                    log.i("IPC server started on 127.0.0.1:$port")
                    while (!Thread.currentThread().isInterrupted) {
                        val socket = server.accept()
                        socket.soTimeout = CLIENT_TIMEOUT_MILLIS
                        serverScope.launch {
                            try {
                                handleClient(socket)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                log.w("IPC client error", e)
                                runCatching { socket.close() }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                log.e("IPC server error", e)
                serverPort.completeExceptionally(e)
            } finally {
                // Best effort cleanup
                serverScope.cancel()
            }
        }
        // Also add a shutdown hook to clean files
        Runtime.getRuntime().addShutdownHook(thread(start = false) {
            serverScope.cancel()
            commandScope.cancel()
            runCatching { commandSocket.delete() }
            runCatching { lockChannel?.close() }
            // Keep the lock file: deleting it lets two instances lock two different files with the same name
        })
    }

    private suspend fun handleClient(socket: Socket) {
        var speakHttp = false
        socket.use { s ->
            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
            val writer = PrintWriter(OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8), false)
            val line = reader.readLine()?.trim() ?: return
            if (!line.actionLooksLikeHttp()) {
                log.w("Rejected a command sent over TCP")
                return
            }
            speakHttp = true
            val deferredResult = DeferredActionResultCallback()
            val immediateResult = UiState.headlessKeyboardActionHandler?.executeCommandFromIpc(line, deferredResult)
            val result = if (immediateResult == null) {
                ActionResult.Failure("Not initialized")
            } else if ((immediateResult as? ActionResult.Success)?.async == true) {
                if (!speakHttp) {
                    writer.println("Processing...")
                    writer.flush()
                }
                withTimeoutOrNull(CLIENT_TIMEOUT_MILLIS.toLong().milliseconds) {
                    deferredResult.actionResult.await()
                } ?: ActionResult.Failure("Timed out waiting for action result")
            } else {
                immediateResult
            }
            if (speakHttp) {
                val respCode = when (result) {
                    is ActionResult.Success -> "200 OK"
                    else -> "400 Bad Request"
                }
                val body = renderHttpResult(result)
                writer.print("HTTP/1.1 $respCode\r\n")
                writer.print("Content-Type: text/html; charset=utf-8\r\n")
                writer.print("Content-Length: ${body.toByteArray(Charsets.UTF_8).size}\r\n")
                writer.print("Connection: close\r\n")
                writer.print("\r\n")
                writer.print(body)
            } else {
                val resultJson = Json.encodeToString(result)
                writer.println(resultJson)
            }
            writer.flush()
        }
    }

    private fun restrictToOwner(file: File) {
        runCatching {
            val mode = if (file.isDirectory) "rwx------" else "rw-------"
            Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString(mode))
        }.onFailure { log.w("Failed to restrict permissions of ${file.name}", it) }
    }

    private fun startCommandServer() {
        thread(name = "single-instance-commands", isDaemon = true) {
            try {
                // We hold the lock, so a socket left here belongs to a process that is gone
                commandSocket.delete()
                ServerSocketChannel.open(StandardProtocolFamily.UNIX).use { server ->
                    server.bind(UnixDomainSocketAddress.of(commandSocket.toPath()))
                    restrictToOwner(commandSocket)
                    while (!Thread.currentThread().isInterrupted) {
                        val channel = server.accept()
                        commandScope.launch {
                            try {
                                channel.use { handleCommand(it) }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                log.w("Command client error", e)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                log.e("Command server error", e)
            }
        }
    }

    private suspend fun handleCommand(channel: SocketChannel) {
        // Unix channels have no read timeout: closing the channel ends the read
        val timeout = commandScope.launch {
            delay(CLIENT_TIMEOUT_MILLIS.toLong().milliseconds)
            channel.close()
        }
        val line = try {
            Channels.newReader(channel, Charsets.UTF_8).buffered().readLine()?.trim() ?: return
        } finally {
            timeout.cancel()
        }
        val result = if (line.substringBefore(' ') !in allowedCommands) {
            ActionResult.Failure("Command not allowed")
        } else {
            val deferredResult = DeferredActionResultCallback()
            val immediateResult = UiState.headlessKeyboardActionHandler?.executeCommandFromIpc(line, deferredResult)
            when {
                immediateResult == null -> ActionResult.Failure("Not initialized")
                (immediateResult as? ActionResult.Success)?.async == true ->
                    withTimeoutOrNull(CLIENT_TIMEOUT_MILLIS.toLong().milliseconds) { deferredResult.actionResult.await() }
                        ?: ActionResult.Failure("Timed out waiting for action result")
                else -> immediateResult
            }
        }
        Channels.newWriter(channel, Charsets.UTF_8).apply {
            write(Json.encodeToString(result) + "\n")
            flush()
        }
    }

    private suspend fun renderHttpResult(result: ActionResult): String {
        val success = result is ActionResult.Success
        val template = Res.readBytes(
            if (success) "files/oauth-success.html" else "files/oauth-failure.html"
        ).decodeToString()
        return renderTemplate(
            template,
            mapOf(
                "iconSrc" to getOAuthIconData(success),
                "title" to getString(if (success) Res.string.oauth_login_success_title else Res.string.oauth_login_failure_title),
                "message" to getString(if (success) Res.string.oauth_login_success_message else Res.string.oauth_login_failure_message),
                "details_header" to getString(Res.string.oauth_login_failure_details_title),
                "details_content" to ((result as? ActionResult.Failure)?.message ?: result.toString()),
            )
        )
    }

    private suspend fun getOAuthIconData(success: Boolean): String {
        val iconBytes = Res.readBytes(
            if (success) "drawable-xxxhdpi/ic_launcher.png" else "files/turtle_error.png"
        )
        return "data:image/png;base64,${Base64.getEncoder().encodeToString(iconBytes)}"
    }

    private fun renderTemplate(template: String, values: Map<String, String>): String {
        return values.entries.fold(template) { rendered, (key, value) ->
            rendered.replace("{{$key}}", value.escapeHtml())
        }
    }

    private fun String.actionLooksLikeHttp() = startsWith("GET ")

    fun notifyExistingInstance(command: String): Boolean {
        return try {
            SocketChannel.open(UnixDomainSocketAddress.of(commandSocket.toPath())).use { channel ->
                // Never wait forever for an instance that is stuck
                thread(isDaemon = true) {
                    Thread.sleep(CLIENT_TIMEOUT_MILLIS + 5_000L)
                    channel.close()
                }
                Channels.newWriter(channel, Charsets.UTF_8).apply {
                    write(command.replace(Regex("[\r\n]+"), " ") + "\n")
                    flush()
                }
                val response = Channels.newReader(channel, Charsets.UTF_8).buffered().readLine()
                log.i("Result: $response")
                runCatching { Json.decodeFromString<ActionResult>(response) }.getOrNull() is ActionResult.Success
            }
        } catch (e: Exception) {
            log.w("Failed to notify existing instance", e)
            false
        }
    }
}
