package com.metrolist.shared.web

import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventInput
import kotlinx.browser.window
import org.w3c.dom.events.Event

/**
 * Sends the browser and mouse back buttons to the app's back handlers, the way the system back gesture does on phones.
 *
 * One extra history entry is kept while the app has something to go back to, so pressing back lands on that entry
 * instead of leaving the site. Compose already maps Escape to back.
 */
internal class WebBackInput : NavigationEventInput() {
    private var historyEntryPushed = false
    private var ignoreNextPopState = false
    private val popStateListener: (Event) -> Unit = { onPopState() }

    override fun onAdded(dispatcher: NavigationEventDispatcher) {
        window.addEventListener("popstate", popStateListener)
        syncHistoryEntry()
    }

    override fun onRemoved() {
        window.removeEventListener("popstate", popStateListener)
    }

    override fun onHasEnabledBackHandlersChanged(hasEnabledBackHandlers: Boolean) = syncHistoryEntry()

    private fun onPopState() {
        if (ignoreNextPopState) {
            ignoreNextPopState = false
            return
        }
        if (!historyEntryPushed) return
        historyEntryPushed = false
        if (hasEnabledBackHandlers) dispatchOnBackCompleted()
        // Back handlers change on the next recomposition, so the entry is restored once they have settled.
        window.setTimeout({
            syncHistoryEntry()
            null
        }, HISTORY_RESYNC_DELAY_MS)
    }

    private fun syncHistoryEntry() {
        if (hasEnabledBackHandlers && !historyEntryPushed) {
            window.history.pushState(null, "")
            historyEntryPushed = true
        } else if (!hasEnabledBackHandlers && historyEntryPushed) {
            historyEntryPushed = false
            ignoreNextPopState = true
            window.history.back()
        }
    }

    private companion object {
        const val HISTORY_RESYNC_DELAY_MS = 250
    }
}
