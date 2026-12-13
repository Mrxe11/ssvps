package app.telesched

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class JobChat(val id: Long, val title: String, val ids: List<Long>)
data class SchedJob(
    val id: String, val text: String, val interval: Int, val count: Int,
    val startSec: Long, val endSec: Long, val chats: List<JobChat>, var notified: Boolean = false
)

class DoneReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val j = Sched.jobs().firstOrNull { it.id == id } ?: return
        if (!j.notified) { Notif.done(context, j); Sched.markNotified(id) }
    }
}

/** Creates native Telegram scheduled messages (server-side, so they are sent even if the phone is off). */
object Sched {
    const val MAX_PER_CHAT = 100
    val status = MutableStateFlow("")
    @Volatile var busy = false

    // ---------- storage ----------
    fun jobs(): List<SchedJob> {
        val arr = JSONArray(Prefs.jobsJson)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val cs = o.getJSONArray("chats")
            SchedJob(
                o.getString("id"), o.getString("text"), o.getInt("interval"), o.getInt("count"),
                o.getLong("start"), o.getLong("end"),
                (0 until cs.length()).map { k ->
                    val c = cs.getJSONObject(k)
                    val ids = c.getJSONArray("ids")
                    JobChat(c.getLong("id"), c.getString("title"), (0 until ids.length()).map { ids.getLong(it) })
                },
                o.optBoolean("notified", false)
            )
        }
    }

    private fun save(list: List<SchedJob>) {
        val arr = JSONArray()
        list.forEach { j ->
            arr.put(JSONObject().apply {
                put("id", j.id); put("text", j.text); put("interval", j.interval); put("count", j.count)
                put("start", j.startSec); put("end", j.endSec); put("notified", j.notified)
                put("chats", JSONArray().also { ca ->
                    j.chats.forEach { c ->
                        ca.put(JSONObject().apply {
                            put("id", c.id); put("title", c.title); put("ids", JSONArray(c.ids))
                        })
                    }
                })
            })
        }
        Prefs.jobsJson = arr.toString()
    }

    @Synchronized fun markNotified(id: String) = save(jobs().map { if (it.id == id) it.copy(notified = true) else it })
    @Synchronized private fun add(j: SchedJob) = save(jobs() + j)
    @Synchronized private fun remove(id: String) = save(jobs().filter { it.id != id })

    fun isFinished(j: SchedJob) = System.currentTimeMillis() / 1000 > j.endSec + 30

    /** Fallback if the alarm did not fire (reboot, battery restrictions). */
    fun checkFinished(c: Context) {
        jobs().filter { isFinished(it) && !it.notified }.forEach { Notif.done(c, it); markNotified(it.id) }
    }

    // ---------- alarm ----------
    private fun pi(c: Context, id: String) = PendingIntent.getBroadcast(
        c, id.hashCode(), Intent(c, DoneReceiver::class.java).putExtra("id", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun setAlarm(c: Context, j: SchedJob) {
        val am = c.getSystemService(AlarmManager::class.java)
        val at = (j.endSec + 30) * 1000
        try {
            if (android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms())
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(c, j.id))
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(c, j.id))
        } catch (_: Exception) {}
    }

    // ---------- create ----------
    fun start(c: Context, chatIds: List<Long>, body: String, intervalMin: Int, count: Int) {
        if (busy) return
        busy = true
        val app = c.applicationContext
        Tg.scope.launch {
            try { run(app, chatIds, body, intervalMin, count) }
            catch (e: Exception) { status.value = "خطأ: ${e.message}" }
            finally { busy = false }
        }
    }

    private suspend fun run(c: Context, chatIds: List<Long>, body: String, intervalMin: Int, count: Int) {
        val now = System.currentTimeMillis() / 1000
        val first = now + 60
        val step = intervalMin * 60L
        val last = first + (count - 1) * step
        if (last - now > 360L * 86400) { status.value = "المدة طويلة جدًا (الحد الأقصى ~سنة)"; return }

        val total = chatIds.size * count
        var done = 0
        val failed = mutableListOf<String>()
        val jobChats = mutableListOf<JobChat>()

        for (cid in chatIds) {
            val title = Tg.chats[cid]?.title ?: cid.toString()
            val ids = mutableListOf<Long>()
            try {
                val existing = Tg.call(TdApi.GetChatScheduledMessages().apply { chatId = cid }).messages.size
                if (existing + count > MAX_PER_CHAT) {
                    failed += "$title: مجدول لديها $existing، المتاح ${MAX_PER_CHAT - existing} فقط"
                    done += count; status.value = "جارٍ الجدولة… $done/$total"; continue
                }
                for (i in 0 until count) {
                    val m = sendOne(cid, body, (first + i * step).toInt())
                    ids += m.id
                    done++; status.value = "جارٍ الجدولة… $done/$total"
                    delay(250)
                }
            } catch (e: Exception) {
                failed += "$title: ${e.message}"
            }
            if (ids.isNotEmpty()) jobChats += JobChat(cid, title, ids)
        }

        if (jobChats.isNotEmpty()) {
            val job = SchedJob(UUID.randomUUID().toString(), body, intervalMin, count, first, last, jobChats)
            add(job); setAlarm(c, job)
        }
        val okMsgs = jobChats.sumOf { it.ids.size }
        status.value = buildString {
            append("تمت جدولة $okMsgs رسالة في ${jobChats.size} محادثة ✓")
            if (failed.isNotEmpty()) append("\nتعذّر:\n").append(failed.joinToString("\n"))
        }
    }

    private suspend fun sendOne(cid: Long, body: String, date: Int): TdApi.Message {
        var tries = 0
        while (true) {
            try {
                val req = TdApi.SendMessage().apply {
                    chatId = cid
                    options = TdApi.MessageSendOptions().apply {
                        schedulingState = TdApi.MessageSchedulingStateSendAtDate().apply { sendDate = date; repeatPeriod = 0 }
                    }
                    inputMessageContent = TdApi.InputMessageText().apply {
                        this.text = TdApi.FormattedText().apply { this.text = body; entities = emptyArray() }
                        clearDraft = false
                    }
                }
                return Tg.call(req)
            } catch (e: TdError) {
                val wait = Regex("retry after (\\d+)").find(e.message ?: "")?.groupValues?.get(1)?.toLongOrNull()
                if (e.code == 429 && wait != null && tries++ < 6) delay((wait + 1) * 1000) else throw e
            }
        }
    }

    // ---------- cancel / delete ----------
    fun cancel(c: Context, j: SchedJob, after: () -> Unit) {
        val app = c.applicationContext
        Tg.scope.launch {
            if (!isFinished(j)) {
                j.chats.forEach { ch ->
                    try {
                        Tg.call(TdApi.DeleteMessages().apply { chatId = ch.id; messageIds = ch.ids.toLongArray(); revoke = true })
                    } catch (_: Exception) {}
                }
            }
            try { app.getSystemService(AlarmManager::class.java).cancel(pi(app, j.id)) } catch (_: Exception) {}
            remove(j.id)
            after()
        }
    }
}
