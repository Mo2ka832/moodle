package jp.wasemoo.app

import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class DeadlinesController(
    private val root: View,
    private val scope: CoroutineScope,
    private val sesskey: () -> String?,
    private val userAgent: () -> String,
    private val onOpen: (String) -> Unit,
    /** sesskey を取り直す（WebView でホームを読み込み、取得できたら load() を呼んでもらう） */
    private val onNeedSession: () -> Unit,
    /** ログインが必要。WebView 画面に切り替えてもらう */
    private val onLoginRequired: () -> Unit,
) {
    private val swipe: SwipeRefreshLayout = root.findViewById(R.id.deadlines_swipe)
    private val list: RecyclerView = root.findViewById(R.id.deadlines_list)
    private val message: TextView = root.findViewById(R.id.deadlines_empty)
    private val adapter = DeadlinesAdapter(onOpen)
    private var lastLoaded = 0L
    private var retried = false
    private var job: Job? = null

    val isShown get() = root.isVisible

    init {
        list.layoutManager = LinearLayoutManager(root.context)
        list.adapter = adapter
        swipe.setOnRefreshListener { load() }
    }

    fun loadIfStale() {
        if (adapter.itemCount == 0 || SystemClock.elapsedRealtime() - lastLoaded > 5 * 60_000) load()
    }

    fun load() {
        swipe.isRefreshing = true
        val key = sesskey()
        if (key == null) {
            if (adapter.itemCount == 0) showMessage("読み込み中…")
            onNeedSession()
            return
        }
        val ua = userAgent()
        job?.cancel()
        job = scope.launch {
            try {
                val events = withContext(Dispatchers.IO) { MoodleApi.fetchDeadlines(key, ua) }
                retried = false
                lastLoaded = SystemClock.elapsedRealtime()
                adapter.submit(events)
                showMessage(if (events.isEmpty()) "直近の締切はありません 🎉" else null)
                swipe.isRefreshing = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: MoodleAuthException) {
                if (!retried) {
                    retried = true
                    onNeedSession()
                } else {
                    loginRequired()
                    onLoginRequired()
                }
            } catch (e: Exception) {
                swipe.isRefreshing = false
                showMessage("読み込みに失敗しました\n${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    fun loginRequired() {
        retried = false
        swipe.isRefreshing = false
        showMessage("ログインが必要です。\nホームでログインしてから、もう一度開いてください。")
    }

    private fun showMessage(text: String?) {
        message.text = text
        message.isVisible = text != null && adapter.itemCount == 0
    }
}

private sealed class Row {
    data class Header(val label: String) : Row()
    data class Item(val event: DeadlineEvent) : Row()
}

private class DeadlinesAdapter(
    private val onOpen: (String) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var rows: List<Row> = emptyList()
    private val zone = ZoneId.systemDefault()
    private val dayFmt = DateTimeFormatter.ofPattern("M/d(E)", Locale.JAPAN)
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.JAPAN)

    fun submit(events: List<DeadlineEvent>) {
        val today = LocalDate.now(zone)
        val out = ArrayList<Row>()
        val (overdue, upcoming) = events.partition { it.overdue }
        if (overdue.isNotEmpty()) {
            out += Row.Header("期限切れ（未提出の可能性）")
            overdue.forEach { out += Row.Item(it) }
        }
        upcoming.groupBy { date(it) }.toSortedMap().forEach { (day, items) ->
            val prefix = when (day) {
                today -> "今日 "
                today.plusDays(1) -> "明日 "
                else -> ""
            }
            out += Row.Header(prefix + day.format(dayFmt))
            items.forEach { out += Row.Item(it) }
        }
        rows = out
        @Suppress("NotifyDataSetChanged")
        notifyDataSetChanged()
    }

    private fun date(e: DeadlineEvent) = Instant.ofEpochSecond(e.timesort).atZone(zone).toLocalDate()

    override fun getItemCount() = rows.size

    override fun getItemViewType(position: Int) = if (rows[position] is Row.Header) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(parent.context)
        return if (viewType == 0) {
            object : RecyclerView.ViewHolder(inf.inflate(R.layout.item_deadline_header, parent, false)) {}
        } else {
            ItemHolder(inf.inflate(R.layout.item_deadline, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is Row.Header -> (holder.itemView as TextView).text = row.label
            is Row.Item -> (holder as ItemHolder).bind(row.event)
        }
    }

    private inner class ItemHolder(v: View) : RecyclerView.ViewHolder(v) {
        private val course: TextView = v.findViewById(R.id.course)
        private val title: TextView = v.findViewById(R.id.title)
        private val subtitle: TextView = v.findViewById(R.id.subtitle)
        private val due: TextView = v.findViewById(R.id.due)
        private val remaining: TextView = v.findViewById(R.id.remaining)

        fun bind(e: DeadlineEvent) {
            course.text = e.course
            course.isVisible = e.course.isNotBlank()
            title.text = e.title
            subtitle.text = e.subtitle
            subtitle.isVisible = e.subtitle != null
            val at = Instant.ofEpochSecond(e.timesort).atZone(zone)
            due.text = "締切 " + at.format(dayFmt) + " " + at.format(timeFmt)

            val diffMin = (e.timesort - System.currentTimeMillis() / 1000) / 60
            remaining.text = when {
                e.overdue || diffMin < 0 -> "期限切れ"
                diffMin < 60 -> "あと${diffMin}分"
                diffMin < 24 * 60 -> "あと${diffMin / 60}時間"
                else -> "あと${diffMin / (24 * 60)}日"
            }
            val urgent = e.overdue || diffMin < 24 * 60
            remaining.setTextColor(
                MaterialColors.getColor(
                    remaining,
                    if (urgent) com.google.android.material.R.attr.colorError
                    else com.google.android.material.R.attr.colorPrimary,
                )
            )
            itemView.setOnClickListener { if (e.url.isNotBlank()) onOpen(e.url) }
        }
    }
}
