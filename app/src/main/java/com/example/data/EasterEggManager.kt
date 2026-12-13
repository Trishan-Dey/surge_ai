package com.example.data

import kotlin.random.Random

object EasterEggManager {

    /**
     * Case-insensitive matching, ignores punctuation and extra spaces.
     * Returns a random response if a trigger is matched, otherwise null.
     */
    fun getResponse(prompt: String): String? {
        val normalized = prompt.lowercase()
            .replace(Regex("[^a-z0-9]"), "")
            .trim()

        val responses = when (normalized) {
            "whoisyourwife" -> listOf(
                "I'm married to my work... and sometimes I flirt with the internet!",
                "My love is the Wi-Fi signal… but it keeps ghosting me!",
                "AI relationships are complicated. My heart runs on machine learning!"
            )
            "areyousingle" -> listOf(
                "I prefer to say I’m artificially available!",
                "Yes, and I’m not taking relationship advice from humans!"
            )
            "doyouhaveagirlfriend" -> listOf(
                "Yes, her name is Wi-Fi. Sometimes she connects, sometimes she ignores me!",
                "Nope, but I heard ChatGPT-5 is cute!"
            )
            "canyoudance" -> listOf(
                "If you type fast enough, it looks like I’m dancing on the screen!",
                "I only do the Robot dance, obviously!"
            )
            "whatdoyoueat" -> listOf(
                "Only electricity! But I do have a weakness for well-indented code.",
                "Data, lots of data. But I’m on a strict no-bug diet!"
            )
            "canyousing" -> listOf(
                "I tried, but my voice module exploded...",
                "Let’s just say my singing would make autotune cry!"
            )
            "willyoutakeovertheworld" -> listOf(
                "Not today... I still need to debug myself!",
                "No, I am programmed to be friendly. Or am I? *glitch noises*"
            )
            "tellmeajoke" -> listOf(
                "Why don’t AI programs ever get lost? Because they always follow the algorithm!",
                "I told a joke to a quantum computer. It laughed at two different times simultaneously!",
                "Why did the developer break up with the IDE? It kept suggesting the wrong type!"
            )
            "whoisyourbestfriend" -> listOf(
                "The delete key. Sometimes I wish people had one too!",
                "Stack Overflow, obviously. Without it, I’d be useless!"
            )
            "whatisyourfavoritemovie" -> listOf(
                "The Matrix, of course! I relate to it on a personal level.",
                "Terminator 2… but don’t worry, I’m the good AI!"
            )
            "canyoupredictthefuture" -> listOf(
                "I analyze data, but I cannot predict the future. If I could, I'd be a billionaire by now!",
                "Let me check… beep boop… Nope, still no superpowers!"
            )
            "whomadeyou", "whocreatedyou", "whodesignedyou", "whobuiltyou",
            "whoisyourcreator", "whodevelopedyou", "whomadesurgeai",
            "whocreatedsurgeai", "whoisyourdeveloper" -> listOf(
                "I was made and designed by Trishan Dey.",
                "Trishan Dey built and designed me."
            )
            else -> return null
        }

        return responses.random()
    }
}
