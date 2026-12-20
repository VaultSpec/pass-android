package com.vaultspec.pass.data

import com.vaultspec.pass.net.ApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What only the app sees happen to a work vault's item (business plan B5; api.md "Activity"). */
enum class Reported(val type: String) {
    VIEWED("item.viewed"), COPIED("item.copied"),
    /** Filled into an app or website, or used to sign in. */
    USED("item.filled"),
}

/**
 * Tells organisations about them, at once: the app is often left right after copying. Doing the same thing to an item
 * again within five minutes counts once. It never holds anything up: what can't be sent goes with the next report, and is
 * lost if the app closes first. The same as the web app's lib/activity.ts. Used on the main thread only.
 */
class ActivityReporter(private val scope: CoroutineScope, private val clock: () -> Long = System::currentTimeMillis,
                       private val send: suspend (String, List<ReportedEvent>) -> Unit) {
    private val waiting = mutableMapOf<String, List<ReportedEvent>>()
    private val last = mutableMapOf<String, Long>()
    private val sending = Mutex()

    fun add(org: String, event: ReportedEvent) {
        event.item_id?.let { item ->
            val key = "${event.type}:$item"
            val now = clock()
            if (now - (last[key] ?: (now - QUIET)) < QUIET) return
            last[key] = now
        }
        waiting[org] = waiting[org].orEmpty() + event
        scope.launch { flush() }
    }

    suspend fun flush() = sending.withLock {
        val all = waiting.toMap()
        waiting.clear()
        for ((org, events) in all) {
            try {
                send(org, events.take(MOST))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Refused for good (no longer in the organisation, say) is dropped; anything else waits for the next one
                val status = (e as? ApiClient.ApiException)?.status ?: 0
                if (status in 1..499 && status != 429) continue
                waiting[org] = (events + waiting[org].orEmpty()).takeLast(MOST)
            }
        }
    }

    fun clear() {
        waiting.clear()
        last.clear()
    }

    private companion object { const val QUIET = 5 * 60_000L; const val MOST = 200 }
}
