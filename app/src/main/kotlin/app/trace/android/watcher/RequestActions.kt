package app.trace.android.watcher

import app.trace.android.data.Task
import app.trace.android.tasks.Tasks
import java.time.LocalDate
import java.time.ZoneId

/**
 * What the buttons on a request do, and their Undo (decisions 841-843). A handled request loses its words in the
 * database at once (decision 200), so each Undo gets the [RequestItem] back from the screen, which holds it in memory
 * only while it is open.
 */
class RequestActions(
    private val dao: RequestDao,
    private val tasks: Tasks,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /**
     * "Make task" (decision 841): on the Tasks screen, for the day the message names, if any. The task is saved before
     * the request goes, so nothing is lost if Android closes Trace in between.
     */
    suspend fun makeTask(item: RequestItem): Task? {
        val today = java.time.Instant.ofEpochMilli(now()).atZone(zone()).toLocalDate()
        val task = tasks.add(RequestTask.title(item), dueDay = RequestTask.day(item.text, item.receivedAt, today, zone())) ?: return null
        dao.resolve(item.id, RequestStatus.SAVED, now())
        return task
    }

    /** Another day (null = no date) for a task just made. Read again first: it may have changed on the Tasks screen. */
    suspend fun setDay(task: Task, day: LocalDate?): Task? {
        val current = tasks.get(task.id) ?: return null
        val changed = current.copy(dueDay = day?.toString(), remindAt = if (day == null) null else current.remindAt)
        tasks.update(changed)
        return changed
    }

    /** False = the request can't come back (the watcher was turned off meanwhile); the task then stays. */
    suspend fun undoTask(item: RequestItem, task: Task): Boolean {
        if (!putBack(item)) return false
        tasks.delete(task)
        return true
    }

    suspend fun done(item: RequestItem) {
        dao.resolve(item.id, RequestStatus.DONE, now())
    }

    suspend fun undoDone(item: RequestItem): Boolean = putBack(item)

    /**
     * "Not for me". With the AI filter on it moves to "Just conversation" and teaches ([correct]); the result is the
     * example kept for it. With the filter off there is nothing to teach: it goes for good and its words are wiped,
     * like "Dismiss" before (decision 843).
     */
    suspend fun notForMe(item: RequestItem, filterOn: Boolean): Long? {
        if (filterOn) return correct(item, TriagePile.CONVERSATION)
        dao.resolve(item.id, RequestStatus.DISMISSED, now())
        return null
    }

    /** [exampleId]: what [notForMe] gave back; that example goes too. */
    suspend fun undoNotForMe(item: RequestItem, exampleId: Long?): Boolean {
        val back = putBack(item) || dao.setUserLabel(item.id, item.userLabel) > 0
        exampleId?.let { dao.deleteExample(it) }
        return back
    }

    /**
     * "Not for me" / "For me": your label wins, and the message is kept as a test example (decision 686). Returns the
     * example's id; null when none was needed.
     */
    suspend fun correct(item: RequestItem, pile: TriagePile): Long? {
        dao.setUserLabel(item.id, pile.name)
        if (item.pile == pile || item.text.isBlank()) return null
        val id = dao.insertExample(
            TriageExample(text = item.text, isGroup = item.isGroup, label = pile.name, aiLabel = item.aiLabel, ruleCaught = item.ruleCaught, createdAt = now()),
        )
        dao.trimExamples(WatchRules.MAX_EXAMPLES)
        return id
    }

    private suspend fun putBack(item: RequestItem): Boolean =
        dao.restore(item.id, item.text, item.sender, item.conversation, item.aiReason, item.aiTodo) > 0
}
