package app.telesched

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The whole app UI (login, chat icons, 3 input boxes, running jobs). Used both in the activity and in the floating overlay. */
class Panel(private val c: Context, private val onClose: (() -> Unit)? = null) : LinearLayout(c) {

    companion object {
        const val BG = 0xFF17212B.toInt()
        const val CARD = 0xFF242F3D.toInt()
        const val ACCENT = 0xFF5288C1.toInt()
        const val HINT = 0xFF7F91A4.toInt()
        private val bmpCache = HashMap<String, Bitmap?>()
        private val colors = intArrayOf(0xFFE17076.toInt(), 0xFFFAA774.toInt(), 0xFFA695E7.toInt(), 0xFF7BC862.toInt(), 0xFF6EC9CB.toInt(), 0xFF65AADD.toInt(), 0xFFEE7AAE.toInt())
    }

    private var ui: CoroutineScope? = null
    private val h = Handler(Looper.getMainLooper())
    private val refreshRun = Runnable { fillGrid() }

    private var cur = ""
    private val selected = LinkedHashSet<Long>()
    private var showPrivate = false
    private var query = ""
    private var grid: GridLayout? = null
    private var sendBtn: Button? = null
    private var statusTv: TextView? = null

    private fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()

    init {
        orientation = VERTICAL
        layoutDirection = LAYOUT_DIRECTION_RTL
        setBackgroundColor(BG)
        setPadding(dp(12), dp(10), dp(12), dp(10))
    }

    // ---------- lifecycle ----------
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        ui = s
        Sched.checkFinished(c)
        s.launch { Tg.auth.collect { route() } }
        s.launch { Tg.tick.collect { if (cur == "main") { h.removeCallbacks(refreshRun); h.postDelayed(refreshRun, 400) } } }
        s.launch { Sched.status.collect { statusTv?.text = it; sendBtn?.isEnabled = !Sched.busy; updateSendLabel() } }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        h.removeCallbacks(refreshRun)
        ui?.cancel(); ui = null
    }

    private fun target(): String {
        if (!Prefs.hasKeys) return "keys"
        return when (val a = Tg.auth.value) {
            null -> "wait"
            is TdApi.AuthorizationStateReady -> "main"
            else -> "a:" + a.javaClass.simpleName
        }
    }

    private fun route() {
        val t = target()
        if (t == cur || (cur == "jobs" && t == "main")) return
        build(t)
    }

    private fun build(t: String) {
        cur = t
        removeAllViews()
        grid = null; sendBtn = null; statusTv = null
        when {
            t == "keys" -> keysScreen()
            t == "wait" -> info("جارٍ الاتصال بتيليجرام…")
            t == "a:AuthorizationStateWaitPhoneNumber" -> authScreen("تسجيل الدخول", "رقم الجوال مع رمز الدولة، مثال: +9665xxxxxxxx", InputType.TYPE_CLASS_PHONE) { v ->
                TdApi.SetAuthenticationPhoneNumber().apply { phoneNumber = v; settings = null }
            }
            t == "a:AuthorizationStateWaitCode" -> authScreen("أدخل الكود الذي وصلك في تيليجرام", "الكود", InputType.TYPE_CLASS_NUMBER) { v ->
                TdApi.CheckAuthenticationCode().apply { code = v }
            }
            t == "a:AuthorizationStateWaitPassword" -> authScreen("كلمة المرور الثنائية", "كلمة المرور", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD) { v ->
                TdApi.CheckAuthenticationPassword().apply { password = v }
            }
            t == "a:AuthorizationStateWaitRegistration" -> info("هذا الرقم غير مسجّل في تيليجرام. سجّله أولًا من تطبيق تيليجرام الرسمي.")
            t == "a:AuthorizationStateWaitOtherDeviceConfirmation" -> info("أكّد تسجيل الدخول من جهاز آخر مفتوح عليه تيليجرام.")
            t == "a:AuthorizationStateClosed" || t == "a:AuthorizationStateClosing" || t == "a:AuthorizationStateLoggingOut" -> {
                info("جارٍ الإغلاق…")
                h.postDelayed({ if (Prefs.hasKeys) { Tg.start(c.applicationContext as android.app.Application) } }, 1500)
            }
            t == "main" -> mainScreen()
            t == "jobs" -> jobsScreen()
            else -> info("خطوة غير مدعومة: $t")
        }
    }

    // ---------- small view helpers ----------
    private fun label(text: String, sp: Float = 14f, color: Int = Color.WHITE, bold: Boolean = false) = TextView(c).apply {
        this.text = text; textSize = sp; setTextColor(color); gravity = Gravity.START
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun edit(hint: String, type: Int, lines: Int = 1) = EditText(c).apply {
        this.hint = hint; inputType = type; setTextColor(Color.WHITE); setHintTextColor(HINT)
        textSize = 15f; gravity = Gravity.START or Gravity.CENTER_VERTICAL
        if (lines > 1) { minLines = lines; maxLines = 5; gravity = Gravity.START or Gravity.TOP }
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(10).toFloat(); setStroke(dp(1), 0xFF3A4A5C.toInt()) }
    }

    private fun button(text: String, bg: Int = ACCENT, onClick: () -> Unit) = Button(c).apply {
        this.text = text; setTextColor(Color.WHITE); isAllCaps = false; textSize = 15f
        background = GradientDrawable().apply { setColor(bg); cornerRadius = dp(10).toFloat() }
        setOnClickListener { onClick() }
    }

    private fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, hh: Int = ViewGroup.LayoutParams.WRAP_CONTENT, top: Int = 0) =
        LayoutParams(w, hh).apply { topMargin = dp(top) }

    private fun info(msg: String) {
        addView(label(msg, 16f), lp(top = 40))
    }

    private fun header(title: String, back: (() -> Unit)? = null, extra: View? = null) {
        val row = LinearLayout(c).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (back != null) row.addView(button("→", CARD) { back() }, LayoutParams(dp(52), dp(44)))
        row.addView(label(title, 18f, bold = true), LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        if (extra != null) row.addView(extra)
        if (onClose != null && back == null) row.addView(button("✕", CARD) { onClose.invoke() }, LayoutParams(dp(52), dp(44)).apply { marginStart = dp(6) })
        addView(row, lp())
    }

    // ---------- screens ----------
    private fun keysScreen() {
        header("إعداد أولي (مرة واحدة)")
        addView(label("أدخل api_id و api_hash الخاصين بتطبيقك من my.telegram.org. يُحفظان على جوالك فقط.", 13f, HINT), lp(top = 8))
        val id = edit("api_id", InputType.TYPE_CLASS_NUMBER)
        val hash = edit("api_hash", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        addView(id, lp(top = 12)); addView(hash, lp(top = 8))
        addView(button("حفظ ومتابعة") {
            val i = id.text.toString().trim().toIntOrNull()
            val hs = hash.text.toString().trim()
            if (i == null || i <= 0 || hs.length < 16) { toast("تحقق من القيمتين"); return@button }
            Prefs.apiId = i; Prefs.apiHash = hs
            Tg.start(c.applicationContext as android.app.Application)
            route(); build(target())
        }, lp(hh = dp(50), top = 12))
    }

    private fun authScreen(title: String, hint: String, type: Int, make: (String) -> TdApi.Function<TdApi.Ok>) {
        header("جدولة تيليجرام")
        addView(label(title, 16f), lp(top = 24))
        val e = edit(hint, type)
        addView(e, lp(top = 12))
        val err = label("", 13f, 0xFFE17076.toInt())
        addView(err, lp(top = 6))
        val connTv = label(Tg.conn.value, 12f, HINT)
        addView(connTv, lp(top = 2))
        ui?.launch { Tg.conn.collect { connTv.text = it } }
        var pending = false
        val btn = button("التالي") {}
        btn.setOnClickListener {
            val v = e.text.toString().trim()
            if (v.isEmpty() || pending) return@setOnClickListener
            pending = true
            err.text = ""
            btn.isEnabled = false
            btn.text = "جارٍ الإرسال… انتظر لحظات"
            ui?.launch(Dispatchers.IO) {
                try {
                    Tg.call(make(v))
                } catch (ex: Exception) {
                    val m = ex.message ?: "خطأ"
                    if (!m.contains("Another authorization query")) h.post { err.text = m }
                } finally {
                    h.post { pending = false; btn.isEnabled = true; btn.text = "التالي" }
                }
            }
        }
        addView(btn, lp(hh = dp(50), top = 12))
    }

    private fun mainScreen() {
        val jobsBtn = button("الجدولات", CARD) { build("jobs") }
        header("جدولة تيليجرام", extra = jobsBtn.also { it.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)) })

        val search = edit("بحث…", InputType.TYPE_CLASS_TEXT)
        search.setText(query)
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { query = s.toString(); fillGrid() }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        val priv = CheckBox(c).apply {
            text = "إظهار المحادثات الخاصة"; setTextColor(HINT); isChecked = showPrivate
            setOnCheckedChangeListener { _, v -> showPrivate = v; fillGrid() }
        }
        addView(search, lp(top = 8)); addView(priv, lp())

        val g = GridLayout(c).apply { columnCount = 4; layoutDirection = LAYOUT_DIRECTION_RTL }
        grid = g
        addView(ScrollView(c).apply { addView(g) }, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val msg = edit("اكتب رسالتك", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 2)
        val interval = edit("كرر كل (دقيقة)", InputType.TYPE_CLASS_NUMBER)
        val count = edit("أعد الجدولة (مرة، حتى 100)", InputType.TYPE_CLASS_NUMBER)
        addView(msg, lp(top = 6))
        val row = LinearLayout(c).apply { orientation = HORIZONTAL }
        row.addView(interval, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        row.addView(count, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(row, lp(top = 6))

        val st = label(Sched.status.value, 12f, HINT)
        statusTv = st
        addView(st, lp(top = 4))

        val b = button("جدولة") {
            val body = msg.text.toString().trim()
            val iv = interval.text.toString().toIntOrNull()
            val n = count.text.toString().toIntOrNull()
            when {
                selected.isEmpty() -> toast("اختر محادثة واحدة على الأقل")
                body.isEmpty() -> toast("اكتب الرسالة")
                iv == null || iv < 1 -> toast("أدخل الفاصل بالدقائق (1 أو أكثر)")
                n == null || n < 1 || n > Sched.MAX_PER_CHAT -> toast("عدد المرات من 1 إلى 100")
                else -> Sched.start(c, selected.toList(), body, iv, n)
            }
        }
        sendBtn = b
        addView(b, lp(hh = dp(50), top = 4))
        updateSendLabel()
        addView(button("تسجيل الخروج", 0xFF3A4A5C.toInt()) { Tg.logout() }, lp(hh = dp(40), top = 6))
        fillGrid()
    }

    private fun updateSendLabel() {
        sendBtn?.text = if (Sched.busy) "جارٍ الجدولة…" else if (selected.isEmpty()) "جدولة" else "جدولة في ${selected.size} محادثة"
    }

    private fun fillGrid() {
        val g = grid ?: return
        g.removeAllViews()
        val q = query.trim().lowercase()
        val list = Tg.mainChats().filter { ch ->
            val priv = ch.type is TdApi.ChatTypePrivate || ch.type is TdApi.ChatTypeSecret
            (showPrivate || !priv) && (q.isEmpty() || ch.title.lowercase().contains(q))
        }.take(400)
        if (list.isEmpty()) {
            g.addView(label("لا توجد محادثات (قد يستغرق التحميل لحظات)…", 13f, HINT))
            return
        }
        list.forEach { ch ->
            Tg.ensurePhoto(ch)
            g.addView(chatItem(ch), GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0; setMargins(0, dp(4), 0, dp(4))
            })
        }
    }

    private fun bitmap(path: String): Bitmap? = bmpCache.getOrPut(path) {
        try { BitmapFactory.decodeFile(path) } catch (_: Throwable) { null }
    }

    private fun chatItem(ch: TdApi.Chat): View {
        val col = LinearLayout(c).apply { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val wrap = FrameLayout(c)
        val inner = FrameLayout(c).apply {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) { o.setOval(0, 0, v.width, v.height) }
            }
            clipToOutline = true
        }
        val path = ch.photo?.small?.let { Tg.files[it.id] }
        val bmp = path?.let { bitmap(it) }
        if (bmp != null) {
            inner.addView(ImageView(c).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.CENTER_CROP },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        } else {
            inner.setBackgroundColor(colors[(ch.id % colors.size).toInt().let { if (it < 0) -it else it }])
            inner.addView(label(ch.title.trim().take(1).uppercase(), 20f, bold = true).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        wrap.addView(inner, FrameLayout.LayoutParams(dp(50), dp(50), Gravity.CENTER))
        val badge = label("✓", 12f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ACCENT) }
            visibility = View.GONE
        }
        wrap.addView(badge, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.BOTTOM or Gravity.END))
        col.addView(wrap, LayoutParams(dp(58), dp(58)))
        col.addView(label(ch.title, 11f, Color.WHITE).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER
        }, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        fun paint() {
            val sel = ch.id in selected
            wrap.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(3), if (sel) ACCENT else Color.TRANSPARENT) }
            badge.visibility = if (sel) View.VISIBLE else View.GONE
        }
        paint()
        col.setOnClickListener {
            if (!selected.remove(ch.id)) selected.add(ch.id)
            paint(); updateSendLabel()
        }
        return col
    }

    private fun jobsScreen() {
        header("الجدولات", back = { build("main") })
        val box = LinearLayout(c).apply { orientation = VERTICAL }
        addView(ScrollView(c).apply { addView(box) }, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val fmt = SimpleDateFormat("HH:mm  dd/MM", Locale.getDefault())
        val list = Sched.jobs().sortedByDescending { it.startSec }
        if (list.isEmpty()) box.addView(label("لا توجد جدولات.", 14f, HINT), lp(top = 16))
        list.forEach { j ->
            val fin = Sched.isFinished(j)
            val card = LinearLayout(c).apply {
                orientation = VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(10).toFloat() }
            }
            card.addView(label("«" + j.text.take(70) + "»", 14f, bold = true))
            card.addView(label("كل ${j.interval} دقيقة × ${j.count} مرة · ${j.chats.size} محادثة", 12f, HINT), lp(top = 2))
            card.addView(label(j.chats.joinToString("، ") { it.title }.take(120), 12f, HINT), lp(top = 2))
            card.addView(label(if (fin) "✅ انتهت (${fmt.format(Date(j.endSec * 1000))})" else "⏳ جارية — آخر رسالة ${fmt.format(Date(j.endSec * 1000))}", 12f, if (fin) 0xFF7BC862.toInt() else 0xFFFAA774.toInt()), lp(top = 4))
            card.addView(button(if (fin) "حذف من القائمة" else "إلغاء الجدولة", 0xFFB0413E.toInt()) {
                Sched.cancel(c, j) { h.post { if (cur == "jobs") build("jobs") } }
            }, lp(hh = dp(42), top = 6))
            box.addView(card, lp(top = 8))
        }
    }

    private fun toast(s: String) = Toast.makeText(c, s, Toast.LENGTH_SHORT).show()
}
