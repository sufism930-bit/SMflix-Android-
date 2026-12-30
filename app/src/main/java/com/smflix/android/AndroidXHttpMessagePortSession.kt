package com.smflix.android

import android.os.CancellationSignal
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.Message
import androidx.javascriptengine.MessagePort
import androidx.javascriptengine.MessagePortClient
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException

/**
 * Owns one AndroidX isolate-to-host HTTP message channel.
 *
 * The channel exposes only the versioned JSON protocol handled by
 * SandboxHttpMessageDispatcher. It does not expose Android objects or a generic
 * network API to JavaScript. Each session is scoped to one verified plugin execution.
 */
internal class AndroidXHttpMessagePortSession private constructor(
    private val appPort: MessagePort,
    private val executor: ExecutorService,
    private val cancellationSignal: CancellationSignal
) : AutoCloseable {

    override fun close() {
        cancellationSignal.cancel()
        runCatching { appPort.close() }
        executor.shutdownNow()
    }

    companion object {
        private const val MAX_INBOUND_BYTES = SandboxHostMessageProtocol.MAX_MESSAGE_BYTES
        private val CHANNEL_NAME = Regex("^[A-Za-z][A-Za-z0-9_]{0,47}$")

        /**
         * Creates the channel and retains its callback/client for the full session.
         * The supplied plugin must have passed SandboxPluginTrustVerifier.
         */
        fun open(
            isolate: JavaScriptIsolate,
            channelName: String,
            plugin: VerifiedSandboxPlugin,
            dispatcher: SandboxHttpMessageDispatcher
        ): AndroidXHttpMessagePortSession {
            require(CHANNEL_NAME.matches(channelName)) { "Invalid sandbox channel name" }

            val executor = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "smflix-js-http-" + plugin.metadata.pluginId.take(24)).apply {
                    isDaemon = true
                }
            }
            val cancellationSignal = CancellationSignal()
            val portReference = AtomicReference<MessagePort?>()

            try {
                val appPort = isolate.createMessageChannel(
                    channelName,
                    executor,
                    object : MessagePortClient {
                        override fun onMessage(message: Message) {
                            val response = try {
                                if (message.type != Message.TYPE_STRING) {
                                    SandboxHostMessageProtocol.encodeFailure("invalid", "MESSAGE_TYPE_UNSUPPORTED")
                                } else {
                                    val raw = message.string
                                    if (raw.toByteArray(Charsets.UTF_8).size > MAX_INBOUND_BYTES) {
                                        SandboxHostMessageProtocol.encodeFailure("invalid", "MESSAGE_TOO_LARGE")
                                    } else {
                                        dispatcher.dispatch(plugin, raw, cancellationSignal)
                                    }
                                }
                            } catch (_: CancellationException) {
                                return
                            } catch (_: Exception) {
                                SandboxHostMessageProtocol.encodeFailure("invalid", "HOST_REQUEST_FAILED")
                            }

                            // A closed/unentangled port silently drops messages; never retry on another channel.
                            portReference.get()?.let { port ->
                                runCatching {
                                    port.postMessage(Message.createStringMessage(response))
                                }
                            }
                        }
                    }
                )
                portReference.set(appPort)
                return AndroidXHttpMessagePortSession(appPort, executor, cancellationSignal)
            } catch (error: Throwable) {
                cancellationSignal.cancel()
                executor.shutdownNow()
                throw error
            }
        }
    }
}
