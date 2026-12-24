package app.trace.android.timeline

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.trace.android.TraceApplication
import app.trace.android.data.PersonSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

data class TimelineState(
    val filter: TimelineFilter = TimelineFilter(),
    /** Everything loaded so far, in [TIMELINE_ORDER]. */
    val items: List<TimelineItem> = emptyList(),
    val loading: Boolean = true,
    /** Every row for this filter is loaded. */
    val done: Boolean = false,
    /** For the Person chip: the People list (decision 390). */
    val people: List<PersonSummary> = emptyList(),
    val error: String? = null,
)

/**
 * The timeline screen's state (decisions 600–606): the filter, the rows loaded so far, and the next page when the
 * list nears its end. Reminders, ticks and corrections are read once per filter ([extras]); notes a page at a time.
 */
class TimelineViewModel(
    private val source: TimelineSource,
    private val people: suspend () -> List<PersonSummary>,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val _state = MutableStateFlow(TimelineState())
    val state: StateFlow<TimelineState> = _state.asStateFlow()

    private var extras: List<TimelineItem> = emptyList()
    private var range: LongRange = 0L until Long.MAX_VALUE
    private var cursor: TimelinePages.Cursor? = null
    private var job: Job? = null

    init {
        viewModelScope.launch {
            val list = try { people() } catch (c: CancellationException) { throw c } catch (t: Throwable) { emptyList() }
            _state.update { it.copy(people = list) }
        }
        reload()
    }

    fun setFilter(filter: TimelineFilter) {
        if (filter == _state.value.filter) return
        _state.update { it.copy(filter = filter) }
        reload()
    }

    /** From the top again: a new filter, or back on the screen; then [atLeast] as many rows as you had, to keep your place. */
    fun reload(atLeast: Int = 0) {
        job?.cancel()
        job = viewModelScope.launch {
            // The rows shown stay until the new ones are ready: no blank flash when coming back to the screen.
            _state.update { it.copy(loading = true, error = null) }
            cursor = null
            val filter = _state.value.filter
            try {
                range = filter.millis(LocalDate.now(zone), zone)
                extras = withContext(Dispatchers.Default) { source.extras(filter, range, clock()) }
                loadPage(filter, atLeast)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "Timeline failed to load", t)
                _state.update { it.copy(loading = false, error = "Couldn't load the timeline.") }
            }
        }
    }

    /** The list is near its end: the next page, unless one is loading or everything is shown. */
    fun loadMore() {
        val s = _state.value
        if (s.loading || s.done || job?.isActive == true) return
        job = viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            try {
                loadPage(s.filter)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "Timeline page failed", t)
                _state.update { it.copy(loading = false, error = "Couldn't load more.") }
            }
        }
    }

    private suspend fun loadPage(filter: TimelineFilter, atLeast: Int = 0) {
        // The first page replaces what's shown, also when it comes after a reload that failed: added below the old
        // rows, the same rows would be there twice, which closes the app.
        val replace = cursor == null
        val items = mutableListOf<TimelineItem>()
        do {
            val after = cursor
            val page = withContext(Dispatchers.Default) {
                val (notes, notesDone) = source.notes(filter, range, after, PAGE)
                TimelinePages.page(notes, notesDone, extras, after)
            }
            cursor = page.next
            items += page.items
        } while (items.size < atLeast && cursor != null)
        _state.update { it.copy(items = (if (replace) emptyList() else it.items) + items, loading = false, done = cursor == null) }
    }

    private var shownBefore = false

    /** The screen is shown again (back from a note): reload, since a note may have changed. Not the first time. */
    fun onScreenShown() {
        if (shownBefore) reload(atLeast = _state.value.items.size) else shownBefore = true
    }

    companion object {
        private const val TAG = "TraceTimeline"
        /** Notes per page: about three screens of rows. */
        const val PAGE = 60

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as TraceApplication
                TimelineViewModel(
                    TimelineSource(app.database.timelineDao(), { app.reminders.state.value }, { app.tickLog.all() }, ZoneId.systemDefault(), tasks = { app.tasks.all() }),
                    people = { app.database.peopleDao().people() },
                )
            }
        }
    }
}
