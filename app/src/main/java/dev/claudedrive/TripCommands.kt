package dev.claudedrive

/** Exact phrases only. Other speech remains a question for the assistant. */
internal object TripCommands {
    val actions = listOf("compare","eta","charger","food","park","notify","home","work","parked","continue","stop","mute","unmute","quiet","cost","cheap","halfway","weather","scenic","traffic","tollfree","remember","calendar","accept","reject","coffee")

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
        "switch routes", "accept faster route" -> "accept"
        "keep my route", "keep current route" -> "reject"
        "avoid tolls for this trip only", "avoid tolls this trip" -> "tollfree"
        "find somewhere for lunch halfway there", "lunch halfway" -> "halfway"
        "find a coffee stop", "coffee stop" -> "coffee"
        "what's the cheapest charger nearby", "cheapest charger" -> "cheap"
        "how much will this trip cost", "trip cost" -> "cost"
        "take me somewhere scenic", "scenic route" -> "scenic"
        "remember this location" -> "remember"
        "show me what's causing the traffic", "traffic ahead" -> "traffic"
        "weather ahead", "weather along route" -> "weather"
        "navigate to my next calendar appointment", "next appointment" -> "calendar"
        "turn off all interruptions for 30 minutes", "quiet for thirty minutes", "quiet for 30 minutes" -> "quiet"
        else -> null
    }
}
