package com.teleteh.xplayer2.player

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * The player as the controls and the media session see it when the film has neighbours in a list:
 * their "previous" and "next" buttons open those films. The player itself holds one film at a time,
 * with everything that is set up for it.
 */
@UnstableApi
class QueuePlayer(
    player: Player,
    private val queue: PlayQueue,
    private val open: (step: Int) -> Unit,
) : ForwardingPlayer(player) {

    override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
        .add(Player.COMMAND_SEEK_TO_PREVIOUS)
        .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        .addIf(Player.COMMAND_SEEK_TO_NEXT, queue.hasNext)
        .addIf(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, queue.hasNext)
        .build()

    override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

    override fun hasNextMediaItem(): Boolean = queue.hasNext
    override fun hasPreviousMediaItem(): Boolean = queue.hasPrevious

    override fun seekToNext() {
        if (queue.hasNext) open(1)
    }

    override fun seekToNextMediaItem() = seekToNext()

    /** As media players do: from the middle of a film, "previous" first goes to its start. */
    override fun seekToPrevious() {
        if (queue.hasPrevious && currentPosition <= maxSeekToPreviousPosition) open(-1) else seekTo(0)
    }

    override fun seekToPreviousMediaItem() {
        if (queue.hasPrevious) open(-1) else seekTo(0)
    }
}
