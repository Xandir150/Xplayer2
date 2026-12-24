package com.teleteh.xplayer2.ui.network

import com.teleteh.xplayer2.data.network.SmbLoginRequired
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** A destination includes its entire return path. Proposing a visit never mutates the visible path. */
internal class SmbFolder(
    val uri: String,
    val parent: SmbFolder? = null,
    /** What the source is called in the list, where the address would say less. */
    val name: String? = null,
)

/** Main-thread owner of the one list shared by SMB and DLNA. */
internal class FolderNavigation {
    private var task: Job? = null
    val loading: Boolean get() = task?.isActive == true
    var smb: SmbFolder? = null
        private set

    fun cancel() {
        task?.cancel()
        task = null
    }

    fun reset() {
        cancel()
        smb = null
    }

    fun navigate(scope: CoroutineScope, action: suspend CoroutineScope.() -> Unit) {
        cancel()
        task = scope.launch(block = action)
    }

    /** Retry the same destination after authentication. Null means the user dismissed the prompt. */
    suspend fun <T : Any> loadSmb(
        target: SmbFolder,
        login: suspend (String) -> Boolean,
        read: suspend (String) -> T
    ): T? {
        while (true) {
            currentCoroutineContext().ensureActive()
            val rows = try {
                read(target.uri)
            } catch (e: SmbLoginRequired) {
                currentCoroutineContext().ensureActive()
                if (!login(e.host)) return null
                continue
            }
            // A blocking file client may finish after a different navigation or view destruction.
            currentCoroutineContext().ensureActive()
            smb = target
            return rows
        }
    }
}
