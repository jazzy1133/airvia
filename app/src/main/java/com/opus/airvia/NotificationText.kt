package com.opus.airvia

/** Text of the cast notification. */
object NotificationText {
    /** One line naming every speaker, empty when there is none; [speakers] is name to "is streaming". */
    fun speakers(speakers: List<Pair<String, Boolean>>): String {
        return speakers.joinToString(", ") { (name, streaming) ->
            if (streaming) name else "$name (connecting…)"
        }
    }
}
