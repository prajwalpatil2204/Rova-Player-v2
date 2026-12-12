package com.ppdev.rovaplayerv2.domain

import kotlinx.coroutines.flow.StateFlow

enum class Repeat(val label: String) { Off("Repeat off"), All("Repeat all"), One("Repeat one") }

data class QueueEntry(val index: Int, val track: Track)

data class Playback(
    val track: Track? = null,
    val durationMs: Long = 0,
    val playing: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Repeat = Repeat.Off,
    val upcoming: List<QueueEntry> = emptyList(),
    val canSkip: Boolean = false,
)

sealed interface PlayerAction {
    data class Play(val tracks: List<Track>, val start: Track? = null, val shuffle: Boolean = false) : PlayerAction
    data object Toggle : PlayerAction
    data object Next : PlayerAction
    data object Previous : PlayerAction
    data object Shuffle : PlayerAction
    data object CycleRepeat : PlayerAction
    data class Seek(val ms: Long) : PlayerAction
    data class Enqueue(val track: Track, val next: Boolean) : PlayerAction
    data class Jump(val index: Int) : PlayerAction
    data class Move(val from: Int, val to: Int) : PlayerAction
    data class Remove(val index: Int) : PlayerAction
    data object ClearUpcoming : PlayerAction
}

interface PlaybackController {
    val state: StateFlow<Playback>
    // Separate from state so a position tick doesn't invalidate the whole UI.
    val positionMs: StateFlow<Long>
    fun dispatch(action: PlayerAction)
}

/** A stale ID must not make the saved position apply to a different song. */
data class SavedQueue(val ids: List<String>, val index: Int, val positionMs: Long) {
    fun restore(library: Library): SavedQueue? {
        val current = ids.getOrNull(index) ?: return null
        val available = ids.filter { id -> library.byId[id]?.let { it.stream.problem == null } == true }
        if (current !in available) return null
        val before = ids.take(index).count { id -> library.byId[id]?.let { it.stream.problem == null } == true }
        val duration = library.byId.getValue(current).durationMs
        val position = if (duration > 0) positionMs.coerceIn(0, (duration - 1).coerceAtLeast(0))
            else positionMs.coerceAtLeast(0)
        return SavedQueue(available, before, position)
    }
}
