package dev.claudedrive

/** Exact phrases only. Other speech remains a question for the assistant. */
internal object TripCommands {
    val actions = listOf("compare","eta","charger","food","park","notify","home","work","parked","continue","stop","mute","unmute")

    fun parse(text: String): String? = when (text.lowercase().trim().trimEnd('.', '!', '?').replace("’", "'")) {
        "is my usual way faster", "compare routes" -> "compare"
        "when will i arrive", "how long to go", "what's my eta", "eta" -> "eta"
        "find a charger", "find a charger on the way", "find a charging station" -> "charger"
        "i'm hungry", "i am hungry", "find food on the way" -> "food"
        "remember where i parked", "save parking" -> "park"
        "tell home i'm ten minutes away", "tell home my eta", "send my eta home" -> "notify"
        "take me home", "take me home the quickest way", "navigate home" -> "home"
        "take me to work", "navigate to work" -> "work"
        "where did i park", "take me to my car" -> "parked"
        "continue trip", "continue my trip" -> "continue"
        "stop navigation", "end guidance" -> "stop"
        "mute directions", "mute navigation" -> "mute"
        "unmute directions", "unmute navigation" -> "unmute"
        "play music", "resume music" -> "play"
        "pause music", "pause playback" -> "pause"
        "next song", "next track" -> "next"
        "previous song", "previous track" -> "previous"
        else -> null
    }
}
