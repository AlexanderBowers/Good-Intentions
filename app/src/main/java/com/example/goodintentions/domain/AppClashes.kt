package com.example.goodintentions.domain

/**
 * Apps a routine checks in on when they open, but that are also allowed: by another
 * routine, in Settings, or by this same routine. When those run together the app counts
 * as allowed (no check-in), which is easy to miss, so the routine editor warns about it.
 */
object AppClashes {

    enum class Kind {
        /** On-open here, allowed by [Clash.otherName]. */
        ON_OPEN_HERE_ALLOWED_THERE,
        /** Allowed here, on-open in [Clash.otherName]. */
        ALLOWED_HERE_ON_OPEN_THERE,
        /** On-open here, allowed everywhere in Settings. */
        ON_OPEN_HERE_ALLOWED_EVERYWHERE,
        /** Both on-open and allowed in this routine. */
        BOTH_HERE
    }

    data class Clash(val kind: Kind, val packages: Set<String>, val otherName: String? = null, val otherEmoji: String? = null)

    /**
     * @param onOpenHere    the edited routine's on-open apps
     * @param allowedHere   the edited routine's allowed apps
     * @param globalAllowed apps allowed everywhere (Settings)
     * @param others        the other routines, resolved (their own allowed / on-open lists, without the global list)
     */
    fun find(
        onOpenHere: Set<String>,
        allowedHere: Set<String>,
        globalAllowed: Set<String>,
        others: List<ResolvedRoutine>
    ): List<Clash> {
        val clashes = mutableListOf<Clash>()
        (onOpenHere intersect allowedHere).takeIf { it.isNotEmpty() }
            ?.let { clashes += Clash(Kind.BOTH_HERE, it) }
        ((onOpenHere - allowedHere) intersect globalAllowed).takeIf { it.isNotEmpty() }
            ?.let { clashes += Clash(Kind.ON_OPEN_HERE_ALLOWED_EVERYWHERE, it) }
        for (other in others.sortedBy { it.name.lowercase() }) {
            (onOpenHere - allowedHere - globalAllowed).intersect(other.excludedApps).takeIf { it.isNotEmpty() }
                ?.let { clashes += Clash(Kind.ON_OPEN_HERE_ALLOWED_THERE, it, other.name, other.emoji) }
            (allowedHere intersect other.onOpenPromptPackages).takeIf { it.isNotEmpty() }
                ?.let { clashes += Clash(Kind.ALLOWED_HERE_ON_OPEN_THERE, it, other.name, other.emoji) }
        }
        return clashes
    }
}
