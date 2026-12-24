package app.trace.android.watcher

import app.trace.ai.triage.Addressee
import app.trace.ai.triage.TriageLabel
import app.trace.ai.triage.TriageMessage
import app.trace.ai.triage.TriageResult

/** How much power a Gemma run may use (decisions 687, 840). */
enum class SortPower {
    /** The night job, and the list opening. */
    CHARGER,

    /** Right before the evening reminder: the charger, or at least [FilterRules.MIN_BATTERY] % battery. */
    CHARGER_OR_BATTERY,

    /** "Sort now": you asked for it. */
    ANY,
}

/**
 * The AI filter's plain-Kotlin parts (decisions 680-689), apart from Android so FilterRulesTest runs them
 * on the PC: the fixed check before Gemma, how Gemma's answer becomes a pile, and the review list's sections.
 */
object FilterRules {

    /** What the review list shows, in this order (decision 682). */
    data class Sections(
        val forYou: List<RequestItem>,
        /** Kept for the AI filter, not sorted yet: hidden behind one row until Gemma runs. */
        val unsorted: List<RequestItem>,
        /** "Just conversation": collapsed, each can be put back with "For me". */
        val conversation: List<RequestItem>,
    )

    fun sections(items: List<RequestItem>): Sections {
        val byPile = items.groupBy { it.pile }
        return Sections(
            forYou = byPile[TriagePile.FOR_YOU].orEmpty(),
            unsorted = byPile[null].orEmpty(),
            conversation = byPile[TriagePile.CONVERSATION].orEmpty(),
        )
    }

    /** Below this, sorting before the reminder waits for the charger (decision 840). */
    const val MIN_BATTERY = 30

    /** [batteryPercent] is negative when Android can't say: then only the charger counts. */
    fun powerAllows(power: SortPower, charging: Boolean, batteryPercent: Int): Boolean = when (power) {
        SortPower.CHARGER -> charging
        SortPower.CHARGER_OR_BATTERY -> charging || batteryPercent >= MIN_BATTERY
        SortPower.ANY -> true
    }

    /**
     * The fixed check that runs before Gemma, with or without it (decision 683): a group message that starts
     * with someone else's name. Returns the reason to show, or null when the message goes on to Gemma.
     * [members]: senders seen in that group.
     */
    fun someoneElse(item: RequestItem, members: Collection<String>, owner: String?): String? {
        if (!Addressee.toSomeoneElse(item.text, item.isGroup, owner, Addressee.memberNames(members))) return null
        val name = Regex("""^[\s@]*([\p{L}][\p{L}\p{M}'-]*)""").find(item.text)?.groupValues?.get(1)?.replaceFirstChar { it.uppercase() }
        return if (name != null) "Asked of $name, not you" else "Asked of someone else"
    }

    /** An inbox item as Gemma sees it. */
    fun message(item: RequestItem) = TriageMessage(
        id = item.id,
        chat = item.conversation,
        sender = item.sender,
        isGroup = item.isGroup,
        text = item.text,
        receivedAt = item.receivedAt,
    )

    fun pileOf(result: TriageResult): TriagePile =
        if (result.label == TriageLabel.FOR_YOU) TriagePile.FOR_YOU else TriagePile.CONVERSATION

    /** The note made by "Save as note" starts with the AI's to-do when there is one. */
    fun noteText(base: String, todo: String?): String = if (todo.isNullOrBlank()) base else "To do: ${todo.trim().trimEnd('.')}\n$base"
}
