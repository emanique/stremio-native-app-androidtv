package com.stremio.mobile.server

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Uses the server built into the app only when it is the selected one; otherwise the remote server. */
class SelectableServerController(
    private val local: StreamingServerController,
    private val store: ServerSelectionStore,
) : StreamingServerController {
    private val mutableState = MutableStateFlow<StreamingServerState>(StreamingServerState.Stopped)
    private val mutex = Mutex()
    override val state: StateFlow<StreamingServerState> = mutableState

    override suspend fun start() = mutex.withLock {
        val selection = store.selection.value
        if (selection.isLocal) {
            if (local.state.value !is StreamingServerState.Ready) mutableState.value = StreamingServerState.Starting
            local.start()
            mutableState.value = local.state.value
            return@withLock
        }

        if (local.state.value !is StreamingServerState.Stopped) local.stop()
        val ready = StreamingServerState.Ready(selection.selected)
        if (mutableState.value != ready) mutableState.value = StreamingServerState.Starting
        repeat(ATTEMPTS) { attempt ->
            if (isReachable(selection.selected)) {
                mutableState.value = ready
                return@withLock
            }
            if (attempt < ATTEMPTS - 1) delay(500)
        }
        mutableState.value = StreamingServerState.Failed("Server ${selection.selected} is not reachable from this device.")
    }

    override suspend fun stop() = mutex.withLock {
        local.stop()
        mutableState.value = StreamingServerState.Stopped
    }

    private suspend fun isReachable(baseUrl: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val connection = URL("$baseUrl/settings").openConnection() as HttpURLConnection
            connection.connectTimeout = 3_000
            connection.readTimeout = 3_000
            try {
                connection.responseCode == 200
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(false)
    }

    private companion object {
        const val ATTEMPTS = 3
    }
}
