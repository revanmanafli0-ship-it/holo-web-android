/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.net

import android.annotation.TargetApi
import android.content.Context
import android.os.Build
import android.system.Os
import dalvik.system.BaseDexClassLoader
import io.matthewnelson.kmp.tor.resource.exec.tor.ResourceLoaderTorExec
import io.matthewnelson.kmp.tor.runtime.Action.Companion.startDaemonSync
import io.matthewnelson.kmp.tor.runtime.Action.Companion.stopDaemonSync
import io.matthewnelson.kmp.tor.runtime.RuntimeEvent
import io.matthewnelson.kmp.tor.runtime.TorRuntime
import io.matthewnelson.kmp.tor.runtime.core.OnEvent
import io.matthewnelson.kmp.tor.runtime.core.config.TorOption
import io.matthewnelson.kmp.tor.runtime.core.config.TorSetting
import io.matthewnelson.kmp.tor.runtime.core.ctrl.TorCmd
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Isolated API 21+ embedded Tor daemon wrapper backed by kmp-tor + resource-exec-tor-gpl.
 * NEVER load or reference this class directly on Android API < 21; access only via
 * TorDaemonManager after Build.VERSION.SDK_INT >= 21 check.
 */
internal class EmbeddedTorEngine(
    context: Context,
    private val onStateUpdate: (bootstrapPercent: Int, isBootstrapped: Boolean, isRunning: Boolean, socksHost: String?, socksPort: Int, lastError: String?) -> Unit,
) {
    private val appContext = context.applicationContext
    private val lock = Any()
    private val startLock = Any()

    @Volatile
    private var runtime: TorRuntime? = null

    @Volatile
    private var currentBootstrap: Int = 0

    @Volatile
    private var currentBootstrapped: Boolean = false

    @Volatile
    private var currentRunning: Boolean = false

    @Volatile
    private var currentSocksHost: String? = null

    @Volatile
    private var currentSocksPort: Int = -1

    @Volatile
    private var currentError: String? = null

    @Volatile
    private var readyLatch = CountDownLatch(1)

    @Volatile
    private var activeBootstrapLatch: CountDownLatch? = null

    companion object {
        private const val ENV_LIBTOR = "io_matthewnelson_kmp_tor_resource_compilation_lib_tor_LIBTOR"
        private const val ENV_LIBTOREXEC = "io_matthewnelson_kmp_tor_resource_compilation_exec_tor_LIBTOREXEC"

        internal fun makeTorSetting(
            option: TorOption,
            argument: String,
            optionals: Set<String> = emptySet(),
        ): TorSetting? {
            return try {
                val lineItemCtor = TorSetting.LineItem::class.java.getDeclaredConstructor(
                    TorOption::class.java,
                    String::class.java,
                    Set::class.java,
                    kotlin.jvm.internal.DefaultConstructorMarker::class.java
                ).apply { isAccessible = true }
                val lineItem = lineItemCtor.newInstance(
                    option,
                    argument,
                    Collections.unmodifiableSet(HashSet(optionals)),
                    null
                ) as TorSetting.LineItem

                val settingCtor = TorSetting::class.java.getDeclaredConstructor(
                    Set::class.java,
                    Map::class.java,
                    kotlin.jvm.internal.DefaultConstructorMarker::class.java
                ).apply { isAccessible = true }
                settingCtor.newInstance(
                    Collections.singleton(lineItem),
                    Collections.emptyMap<String, Any>(),
                    null
                ) as TorSetting
            } catch (_: Throwable) {
                null
            }
        }
    }

    @TargetApi(21)
    private object Api21EnvHelper {
        fun ensureNativeLibsEnvConfigured(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return
            val needed = arrayOf(
                ENV_LIBTOR to "tor",
                ENV_LIBTOREXEC to "torexec"
            )
            for ((envKey, libShort) in needed) {
                val existing = try {
                    Os.getenv(envKey)
                } catch (_: Throwable) {
                    null
                }
                if (!existing.isNullOrBlank() && File(existing).exists()) continue

                var resolved: String? = null
                var loader: ClassLoader? = context.classLoader
                while (loader != null && resolved.isNullOrBlank()) {
                    if (loader is BaseDexClassLoader) {
                        val candidate = try {
                            loader.findLibrary(libShort)
                        } catch (_: Throwable) {
                            null
                        }
                        if (!candidate.isNullOrBlank() && File(candidate).exists()) {
                            resolved = candidate
                            break
                        }
                    }
                    loader = loader.parent
                }
                if (resolved.isNullOrBlank()) {
                    val nativeDir = context.applicationInfo?.nativeLibraryDir
                    if (!nativeDir.isNullOrBlank()) {
                        val fallbackFile = File(nativeDir, "lib${libShort}.so")
                        if (fallbackFile.exists()) {
                            resolved = fallbackFile.absolutePath
                        }
                    }
                }
                if (!resolved.isNullOrBlank()) {
                    try {
                        Os.setenv(envKey, resolved, true)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    private fun normalizeHost(raw: String?): String? {
        val clean = raw?.trim()?.trimStart('[')?.trimEnd(']')
        return if (clean.isNullOrBlank()) null else clean
    }

    private fun getOrCreateRuntime(): TorRuntime {
        runtime?.let { return it }
        synchronized(lock) {
            runtime?.let { return it }
            Api21EnvHelper.ensureNativeLibsEnvConfigured(appContext)
            val workDir = File(appContext.filesDir, "holo_tor_work").apply { mkdirs() }
            val cacheDir = File(appContext.cacheDir, "holo_tor_cache").apply { mkdirs() }
            val env = TorRuntime.Environment.Builder(
                workDirectory = workDir,
                cacheDirectory = cacheDir,
                loader = ResourceLoaderTorExec::getOrCreate,
            )
            val created = TorRuntime.Builder(env) {
                config {
                    TorOption.SocksPort.configure {
                        auto()
                    }
                    TorOption.AvoidDiskWrites.configure(true)
                    if (org.holo.web.BrowserPreferences.isTorBridgesEnabled(appContext)) {
                        val custom = org.holo.web.BrowserPreferences.getTorBridgeLines(appContext)
                        val transport = org.holo.web.BrowserPreferences.getTorBridgeTransport(appContext)
                        val candidateLines = if (custom.isNotBlank()) {
                            TorBridgeConfig.sanitizeBridgeLines(custom)
                        } else {
                            TorBridgeConfig.getDefaultBridgesForTransport(transport)
                        }
                        val runnableBridges = TorBridgeConfig.filterRunnableBridges(appContext, candidateLines)
                        if (runnableBridges.isNotEmpty()) {
                            val shimPort = TorTransportShim.start(appContext, runnableBridges)
                            makeTorSetting(TorOption.UseBridges, "1")?.let { put(it) }

                            val distinctTransports = runnableBridges.mapNotNull {
                                TorBridgeConfig.parseBridge(it)?.transport?.lowercase()
                            }.distinct()

                            for (tr in distinctTransports) {
                                val nativeBin = TorBridgeConfig.findNativePtBinary(appContext, tr)
                                val ptSetting = if (nativeBin != null) {
                                    makeTorSetting(TorOption.ClientTransportPlugin, "$tr exec ${nativeBin.absolutePath}")
                                } else {
                                    makeTorSetting(TorOption.ClientTransportPlugin, "$tr socks5 127.0.0.1:$shimPort")
                                }
                                ptSetting?.let { put(it) }
                            }

                            for (bl in runnableBridges) {
                                makeTorSetting(TorOption.Bridge, bl)?.let { put(it) }
                            }
                        } else if (custom.isBlank()) {
                            currentError = "Tor Bridges enabled without real bridge lines; disable Bridges or paste valid bridges"
                        }
                    }
                }
                observerStatic(RuntimeEvent.STATE, OnEvent.Executor.Immediate) { state ->
                    val pct = state.daemon.bootstrap.toInt().coerceIn(0, 100)
                    currentBootstrap = pct
                    currentBootstrapped = state.daemon.isBootstrapped
                    currentRunning = state.daemon.isOn || state.daemon.isStarting
                    if (state.daemon.isOff) {
                        currentSocksHost = null
                        currentSocksPort = -1
                    }
                    emitUpdate()
                    checkReadyLatch()
                }
                observerStatic(RuntimeEvent.LISTENERS, OnEvent.Executor.Immediate) { listeners ->
                    val socks = listeners.socks.firstOrNull {
                        val h = normalizeHost(it.address.canonicalHostName()) ?: ""
                        h.contains('.')
                    } ?: listeners.socks.firstOrNull()
                    if (socks != null) {
                        currentSocksHost = normalizeHost(socks.address.canonicalHostName())
                        currentSocksPort = socks.port.value
                    } else if (!currentRunning) {
                        currentSocksHost = null
                        currentSocksPort = -1
                    }
                    emitUpdate()
                    checkReadyLatch()
                }
                observerStatic(RuntimeEvent.READY, OnEvent.Executor.Immediate) { _ ->
                    currentBootstrapped = true
                    currentBootstrap = 100
                    currentError = null
                    emitUpdate()
                    checkReadyLatch()
                }
                observerStatic(RuntimeEvent.ERROR, OnEvent.Executor.Immediate) { err ->
                    val msg = err.message ?: err::class.java.simpleName
                    currentError = msg
                    emitUpdate()
                    if (!currentRunning && !currentBootstrapped) {
                        readyLatch.countDown()
                    }
                }
            }
            runtime = created
            return created
        }
    }

    private fun checkReadyLatch() {
        if (currentBootstrapped && !currentSocksHost.isNullOrBlank() && currentSocksPort in 1..65535) {
            readyLatch.countDown()
            activeBootstrapLatch?.countDown()
        }
    }

    private fun emitUpdate() {
        onStateUpdate(
            currentBootstrap,
            currentBootstrapped,
            currentRunning,
            currentSocksHost,
            currentSocksPort,
            currentError,
        )
    }

    fun startAndAwaitReady(timeoutMs: Long): Pair<String, Int>? {
        val rt = try {
            getOrCreateRuntime()
        } catch (t: Throwable) {
            currentError = t.message ?: t::class.java.simpleName
            emitUpdate()
            return null
        }

        isReadyPair()?.let { return it }

        var isStarter = false
        val latchToAwait: CountDownLatch
        synchronized(startLock) {
            isReadyPair()?.let { return it }
            val inFlight = activeBootstrapLatch
            if (inFlight != null && inFlight.count > 0L) {
                latchToAwait = inFlight
            } else {
                val freshLatch = CountDownLatch(1)
                readyLatch = freshLatch
                activeBootstrapLatch = freshLatch
                latchToAwait = freshLatch
                isStarter = true
                currentError = null
                currentRunning = true
                emitUpdate()
            }
        }

        try {
            if (isStarter) {
                try {
                    rt.startDaemonSync()
                } catch (t: Throwable) {
                    currentError = t.message ?: t::class.java.simpleName
                    currentRunning = false
                    emitUpdate()
                    latchToAwait.countDown()
                }
            }

            isReadyPair()?.let { return it }

            val waited = try {
                latchToAwait.await(timeoutMs.coerceAtLeast(5_000L), TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
            if (waited) {
                isReadyPair()?.let { return it }
            }

            // Check listeners directly on TorRuntime in case observer callbacks lagged
            val socksList = try {
                rt.listeners().socks
            } catch (_: Throwable) {
                emptySet()
            }
            val directSocks = socksList.firstOrNull {
                val h = normalizeHost(it.address.canonicalHostName()) ?: ""
                h.contains('.')
            } ?: socksList.firstOrNull()
            val directState = try {
                rt.state()
            } catch (_: Throwable) {
                null
            }
            if (directState != null && directState.daemon.isBootstrapped && directSocks != null) {
                val resolvedHost = normalizeHost(directSocks.address.canonicalHostName()) ?: "127.0.0.1"
                currentBootstrap = directState.daemon.bootstrap.toInt().coerceIn(0, 100)
                currentBootstrapped = true
                currentRunning = true
                currentSocksHost = resolvedHost
                currentSocksPort = directSocks.port.value
                currentError = null
                emitUpdate()
                return resolvedHost to currentSocksPort
            }
            return null
        } finally {
            if (isStarter) {
                synchronized(startLock) {
                    if (activeBootstrapLatch === latchToAwait) {
                        activeBootstrapLatch = null
                    }
                }
            }
        }
    }

    fun isReadyPair(): Pair<String, Int>? {
        val host = currentSocksHost
        val port = currentSocksPort
        return if (currentBootstrapped && !host.isNullOrBlank() && port in 1..65535) {
            host to port
        } else {
            null
        }
    }

    fun requestNewIdentity(timeoutMs: Long = 8_000L): Boolean {
        val rt = runtime ?: return false
        val latch = CountDownLatch(1)
        val ok = AtomicReference(false)
        return try {
            rt.enqueue(
                cmd = TorCmd.Signal.NewNym,
                onFailure = { err ->
                    currentError = err.message ?: "NEWNYM failed"
                    emitUpdate()
                    latch.countDown()
                },
                onSuccess = { _ ->
                    ok.set(true)
                    latch.countDown()
                },
            )
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            ok.get()
        } catch (t: Throwable) {
            currentError = t.message ?: t::class.java.simpleName
            emitUpdate()
            false
        }
    }

    fun restartWithNewConfig() {
        synchronized(lock) {
            stop()
            runtime = null
        }
    }

    fun stop() {
        val rt = runtime ?: return
        try {
            rt.stopDaemonSync()
        } catch (_: Throwable) {
        }
        TorTransportShim.stop()
        currentRunning = false
        currentBootstrapped = false
        currentBootstrap = 0
        currentSocksHost = null
        currentSocksPort = -1
        readyLatch = CountDownLatch(1)
        emitUpdate()
    }
}
