package com.opus.airvia

/** Text of the cast notification. */
object NotificationText {
    /** Manual "Take volume" is needed unless the volume-button service is enabled and running. */
    fun offerTakeVolume(enabled: Boolean, connected: Boolean): Boolean = !(enabled && connected)

    /** One line naming every speaker, empty when there is none; [speakers] is name to "is streaming". */
    fun speakers(speakers: List<Pair<String, Boolean>>): String {
        return speakers.joinToString(", ") { (name, streaming) ->
            if (streaming) name else "$name (connecting…)"
        }
    }
}
