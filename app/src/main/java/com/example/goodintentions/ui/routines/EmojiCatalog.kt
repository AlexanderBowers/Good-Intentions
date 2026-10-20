package com.example.goodintentions.ui.routines

import java.text.BreakIterator

/**
 * File: app/src/main/java/com/example/goodintentions/ui/routines/EmojiCatalog.kt
 *
 * Emoji offered in the routine icon picker, with search words. Not every emoji: the
 * keyboard's own emoji search covers the rest, and [typedEmoji] picks up whatever the
 * user types there.
 */
object EmojiCatalog {

    data class Entry(val emoji: String, val words: String)

    val entries: List<Entry> = listOf(
        // Mind & focus
        Entry("🧠", "brain mind focus think default"),
        Entry("🎯", "target goal focus aim"),
        Entry("💡", "idea light bulb think"),
        Entry("🧘", "meditate yoga calm mindful breathe"),
        Entry("😌", "calm relaxed peace"),
        Entry("😴", "sleep tired bed rest nap"),
        Entry("🙏", "pray gratitude thanks faith church"),
        Entry("❤️", "heart love family"),
        Entry("✨", "sparkle magic clean new"),
        Entry("🔕", "quiet silent mute no phone"),
        Entry("📵", "no phone offline detox"),
        // Time
        Entry("🌅", "morning sunrise wake dawn"),
        Entry("☀️", "sun day afternoon"),
        Entry("🌆", "evening dusk sunset"),
        Entry("🌙", "night moon evening wind down"),
        Entry("⏰", "alarm clock wake time"),
        Entry("⏳", "time timer hourglass wait"),
        Entry("📅", "calendar schedule every day plan"),
        Entry("🗓️", "calendar week plan"),
        // Work & study
        Entry("💼", "work job office briefcase business weekday"),
        Entry("🖥️", "computer desktop work hours screen"),
        Entry("💻", "laptop computer code work"),
        Entry("⌨️", "keyboard type code"),
        Entry("📧", "email mail inbox"),
        Entry("📞", "phone call meeting"),
        Entry("🤝", "meeting handshake deal team"),
        Entry("📊", "chart data report analysis"),
        Entry("📈", "growth chart progress stocks"),
        Entry("📝", "notes write memo journal"),
        Entry("✏️", "pencil write draw homework"),
        Entry("📚", "books study read school library"),
        Entry("📖", "book read reading"),
        Entry("🎓", "graduate school college class university"),
        Entry("🏫", "school class"),
        Entry("🔬", "science lab research"),
        Entry("🧮", "math numbers count"),
        Entry("🗂️", "files organize admin"),
        // Fitness & health
        Entry("🏋️", "gym weights lift workout fitness"),
        Entry("💪", "strong muscle workout exercise"),
        Entry("🏃", "run running jog cardio"),
        Entry("🚴", "bike cycling ride"),
        Entry("🏊", "swim pool"),
        Entry("🥋", "martial arts jiu jitsu karate judo bjj"),
        Entry("🥊", "boxing fight kickboxing"),
        Entry("⚽", "soccer football sport"),
        Entry("🏀", "basketball sport"),
        Entry("🎾", "tennis sport"),
        Entry("⛳", "golf"),
        Entry("🧗", "climb climbing bouldering"),
        Entry("🚶", "walk walking steps"),
        Entry("🥾", "hike hiking trail"),
        Entry("🧘‍♀️", "yoga stretch"),
        Entry("💊", "medicine pills meds vitamins"),
        Entry("🩺", "doctor health appointment"),
        Entry("🦷", "dentist teeth brush"),
        Entry("💧", "water hydrate drink"),
        // Home & chores of daily life
        Entry("🏠", "home house"),
        Entry("🛏️", "bed bedroom sleep"),
        Entry("🛁", "bath bathroom relax"),
        Entry("🚿", "shower wash"),
        Entry("🧹", "clean sweep tidy house"),
        Entry("🧺", "laundry wash clothes"),
        Entry("🍽️", "dinner meal eat dishes"),
        Entry("🧽", "dishes clean sponge"),
        Entry("🪴", "plants garden water"),
        Entry("🐶", "dog pet walk"),
        Entry("🐱", "cat pet"),
        Entry("👶", "baby kids child family"),
        Entry("👨‍👩‍👧", "family kids parents"),
        Entry("🛒", "shopping groceries store costco"),
        Entry("💰", "money budget finance bills"),
        Entry("🧾", "bills receipt taxes budget"),
        Entry("🔧", "fix repair tools diy"),
        // Food
        Entry("🍳", "cook cooking breakfast kitchen"),
        Entry("☕", "coffee break cafe tea"),
        Entry("🍕", "pizza food lunch"),
        Entry("🥗", "salad healthy lunch diet"),
        Entry("🍎", "apple snack healthy"),
        // Travel & places
        Entry("🚗", "car drive driving commute"),
        Entry("🚌", "bus commute transit"),
        Entry("🚆", "train commute transit"),
        Entry("✈️", "travel flight plane airport trip"),
        Entry("🧳", "travel trip luggage vacation"),
        Entry("🏢", "office building work"),
        Entry("🏥", "hospital clinic"),
        Entry("⛪", "church worship"),
        Entry("🏖️", "beach vacation holiday"),
        Entry("🏕️", "camping outdoors"),
        Entry("🌲", "nature forest outdoors park"),
        Entry("📍", "place location pin"),
        // Hobbies & fun
        Entry("🎮", "games gaming play video"),
        Entry("🎲", "board games dice"),
        Entry("♟️", "chess strategy"),
        Entry("🎵", "music listen song"),
        Entry("🎸", "guitar music practice"),
        Entry("🎹", "piano music practice"),
        Entry("🎨", "art paint draw create"),
        Entry("📷", "photo camera photography"),
        Entry("🎬", "movie film video watch"),
        Entry("📺", "tv television watch"),
        Entry("🧩", "puzzle"),
        Entry("🧶", "knit craft yarn"),
        Entry("✍️", "write writing journal"),
        Entry("🎉", "party celebrate weekend fun"),
        Entry("👥", "friends social people"),
        Entry("💬", "chat talk social messages"),
        Entry("📱", "phone mobile apps screen"),
        Entry("🔋", "battery recharge energy rest"),
        Entry("🌿", "wind down relax herb calm"),
        Entry("⭐", "star favorite important"),
        Entry("🔥", "fire streak hot motivation"),
        Entry("🚀", "launch rocket project fast")
    )

    /** Entries whose emoji or words match [query]; every entry for a blank query. */
    fun search(query: String): List<String> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return entries.map { it.emoji }
        val terms = q.split(Regex("\\s+"))
        return entries.filter { e -> terms.all { t -> e.words.split(' ').any { it.startsWith(t) } || e.emoji == t } }
            .map { it.emoji }
    }

    /**
     * The first emoji in [text] if the user typed one (e.g. from the keyboard's emoji
     * search), so any emoji can be used, not just the ones listed. Null otherwise.
     */
    fun typedEmoji(text: String): String? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val it = BreakIterator.getCharacterInstance().apply { setText(t) }
        val first = t.substring(0, it.next().coerceAtLeast(1))
        return first.takeIf { isEmoji(it) }
    }

    private fun isEmoji(cluster: String): Boolean = cluster.codePoints().anyMatch { cp ->
        val type = Character.getType(cp)
        type == Character.OTHER_SYMBOL.toInt() || type == Character.SURROGATE.toInt() ||
            cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF
    }
}
