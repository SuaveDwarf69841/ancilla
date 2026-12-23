package com.ancilla.mind

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Bars
import com.ancilla.seed.Btn
import com.ancilla.seed.Dnd
import com.ancilla.seed.Look
import com.ancilla.seed.MOODS
import com.ancilla.seed.Ring
import com.ancilla.seed.SeedActivity
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.box
import com.ancilla.seed.btn
import com.ancilla.seed.card
import com.ancilla.seed.dp
import com.ancilla.seed.hideKeyboard
import com.ancilla.seed.input
import com.ancilla.seed.habitRow
import com.ancilla.seed.sheet
import com.ancilla.seed.confirm
import com.ancilla.seed.dayGrid
import com.ancilla.seed.addField
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.moodPicker
import com.ancilla.seed.navRow
import com.ancilla.seed.section
import com.ancilla.seed.segmented
import com.ancilla.seed.toggle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import com.ancilla.seed.R as S

private val DAY = DateTimeFormatter.ofPattern("EEEE d MMMM")

/** Mind: a focus timer, how you feel, thoughts worth keeping, and the patterns between them. */
class MainActivity : SeedActivity() {
    override val seedId = Seeds.MIND
    override val screenTitle = "Mind and focus"
    override val tagline = "Your focus, moods and thoughts, and the patterns between them."

    private val mind get() = brain as MindBrain
    private lateinit var focusBox: LinearLayout
    private lateinit var moodBox: LinearLayout
    private lateinit var habits: LinearLayout
    private lateinit var patterns: LinearLayout
    private lateinit var senses: LinearLayout
    private lateinit var scrolling: LinearLayout
    private var minutes = 25
    private var topic: EditText? = null
    private var word: EditText? = null
    private var clock: Job? = null
    private var focusing: Boolean? = null

    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (!SeedRuntime.isStarted(this)) startSeed()
        if (Senses.hasLocation(this) && !Senses.hasBackgroundLocation(this)) {
            toast("Next, choose \"Allow all the time\" so Mind can notice when you're out.")
            askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
        refresh()
    }

    private val askBackground = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        SeedRuntime.tickNow(this)
        refresh()
    }

    override fun onStartPressed() = askLocation.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION))

    override fun buildDomain(col: LinearLayout) {
        focusBox = col.box()
        moodBox = col.box()
        habits = col.box()
        col.section("A thought or curiosity")
        col.card(top = 0) {
            val note = input("What's worth keeping?", lines = 3)
            label("Start with \"Remember\" and it's never compressed or forgotten.", 13.5f, Look.p(context).muted)
            btn("Keep it") {
                val t = note.text.toString().trim()
                if (t.isNotEmpty()) lifecycleScope.launch {
                    withContext(Dispatchers.IO) { mind.addNote(t) }
                    note.setText(""); hideKeyboard(); toast("Kept in Memory."); refresh()
                }
            }
        }
        patterns = col.box()
        col.section("What Mind can notice")
        senses = col.box()
        scrolling = col.box()
    }

    override fun onPause() { super.onPause(); clock?.cancel() }

    override fun onRefreshed() {
        lifecycleScope.launch {
            class Now(val end: Long, val start: Long, val topic: String, val today: Int, val mood: Int, val week: List<Pair<LocalDate, Double?>>, val found: List<Pair<Long, String>>, val habits: List<Routines.Item>)
            val n = withContext(Dispatchers.IO) {
                val f = Focus.active(this@MainActivity); val d = LocalDate.now()
                Now(f?.optLong("end") ?: 0L, f?.optLong("start") ?: 0L, f?.optString("topic") ?: "", Focus.minutesOn(this@MainActivity, d), mind.todayMood()?.first ?: 0,
                    (6 downTo 0).map { i -> d.minusDays(i.toLong()).let { it to mind.metric("mood", it) } }, mind.recentInsights(8), Routines.list(mind))
            }
            if (n.end > 0) running(n.end, n.start, n.topic) else if (focusing != false) ready(n.today)
            drawMood(n.mood, n.week)
            drawHabits(n.habits)
            drawPatterns(n.found)
            drawSenses()
            drawScrolling()
        }
    }

    // ---- focus

    private fun ready(today: Int) {
        focusing = false
        clock?.cancel()
        val pal = Look.p(this)
        focusBox.removeAllViews()
        focusBox.card(top = 14) {
            label("Focus", 22f, face = Look.medium(context)).letterSpacing = -0.01f
            label(if (today > 0) "$today minutes so far today." else "One thing, for a set time.", 14.5f, pal.muted)
            topic = input("On what? (optional)")
            segmented(listOf("15", "25", "50", "90").map { it to "$it min" }, minutes.toString()) { minutes = it.toInt() }
            btn("Start", Btn.PRIMARY, S.drawable.i_focus) {
                val t = topic?.text?.toString()?.trim() ?: ""
                hideKeyboard()
                lifecycleScope.launch { toast(withContext(Dispatchers.IO) { Focus.start(this@MainActivity, minutes, t) }); focusing = null; refresh() }
            }
            toggle("Do Not Disturb while you focus", "Off again as soon as you finish.", Focus.useDnd(this@MainActivity)) { on ->
                Focus.setUseDnd(this@MainActivity, on)
                if (on && !Dnd.canUse(this@MainActivity)) { toast("Allow Leaf in the list that opens."); startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
            }
            btn("See your focus this week", Btn.QUIET) { showFocus() }
        }
    }

    private fun showFocus() {
        lifecycleScope.launch {
            val today = LocalDate.now()
            val (week, before) = withContext(Dispatchers.IO) {
                (6L downTo 0L).map { today.minusDays(it).let { d -> d to Focus.minutesOn(this@MainActivity, d) } } to (13L downTo 7L).sumOf { Focus.minutesOn(this@MainActivity, today.minusDays(it)) }
            }
            val total = week.sumOf { it.second }
            sheet("Focus", "The last seven days") {
                label(hm(total), 26f, face = Look.light(context)).apply { letterSpacing = -0.02f; setPadding(0, dp(4), 0, 0) }
                label(if (total == 0) "Nothing yet this week. One short block is a fine start." else if (before > 0) "The seven days before had ${hm(before)}." else "Only blocks you finish or end yourself count.", 14.5f, Look.p(context).muted)
                if (total > 0) addView(Bars(context, hue, week.map { it.second.takeIf { m -> m > 0 }?.toDouble() }, week.map { it.first.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }) { hm(it.toInt()) }, lp(-1, dp(180), top = dp(14)))
            }
        }
    }

    private fun hm(m: Int) = if (m < 60) "${m}m" else "${m / 60}h" + if (m % 60 == 0) "" else " ${m % 60}m"

    private fun running(end: Long, start: Long, on: String) {
        focusing = true
        clock?.cancel()
        val ring = Ring(this, hue)
        focusBox.removeAllViews()
        focusBox.card(top = 14) {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(ring, lp(dp(220), dp(220)))
            label(if (on.isBlank()) "In focus" else on.replaceFirstChar { it.uppercase() }, 20f, face = Look.medium(context)).gravity = Gravity.CENTER
            btn("End early") { lifecycleScope.launch { withContext(Dispatchers.IO) { Focus.stop(this@MainActivity, completed = false) }; focusing = null; refresh() } }
        }
        clock = lifecycleScope.launch {
            while (true) {
                val left = end - System.currentTimeMillis()
                if (left <= 0) { focusing = null; refresh(); break }
                ring.big = "%d:%02d".format(left / 60_000, left / 1000 % 60); ring.small = "left"
                ring.value = left.toFloat() / (end - start).coerceAtLeast(1)
                delay(1000)
            }
        }
    }

    // ---- mood

    private fun drawMood(today: Int, week: List<Pair<LocalDate, Double?>>) {
        moodBox.removeAllViews()
        moodBox.section(if (today == 0) "How are you today?" else "How you've been")
        moodBox.card(pad = 10, top = 0) {
            moodPicker(today) { i ->
                val w = word?.text?.toString()?.trim() ?: ""
                lifecycleScope.launch { withContext(Dispatchers.IO) { mind.logMood(i, w) }; hideKeyboard(); refresh() }
            }
            if (today == 0) word = input("One word for it (optional)")
            if (week.count { it.second != null } >= 2)
                addView(Bars(context, hue, week.map { it.second }, week.map { it.first.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }) { MOODS[(it.toInt() - 1).coerceIn(0, 4)] },
                    lp(-1, dp(140), top = dp(12)))
            btn("See the last eight weeks", Btn.QUIET) { showMoods() }
        }
    }

    // ---- habits

    private fun drawHabits(list: List<Routines.Item>) {
        habits.removeAllViews()
        habits.section("Habits")
        habits.card(top = 0) {
            if (list.isEmpty()) label("Something small you'd like to do more often. There are no streaks to lose.", 14.5f, Look.p(context).muted)
            for (h in list) habitRow(h.name, h.perWeek, h.week, hue, onMore = { stopTracking(h.name) }, onOpen = { showHabit(h.name) }) {
                habit { if (h.doneToday) Routines.undo(mind, h.name) else Routines.done(mind, h.name) }
            }
            if (list.size < 8) addField("A habit, like \"stretch\"") { name -> hideKeyboard(); howOften(name) }
        }
    }

    /** Eight weeks of one habit. Tapping a day fills it in, for when you did it and forgot to say. */
    private fun showHabit(name: String) = sheet(name.replaceFirstChar { it.uppercase() }, "Tap a day you forgot to tick, or one ticked by mistake.") {
        val inside = box()
        val today = LocalDate.now()
        fun fill() {
            val days = Routines.history(mind, name)
            inside.removeAllViews()
            val month = days.count { it.isAfter(today.minusDays(28)) }
            inside.label("$month of the last 28 days", 22f, face = Look.light(this@MainActivity)).setPadding(0, dp(4), 0, 0)
            Routines.bestDays(days)?.let { inside.label("$it.", 14.5f, Look.p(this@MainActivity).muted) }
            inside.dayGrid(today, 8, hue, { if (it in days) 1f else null }, { it.format(DAY) + if (it in days) ", done" else ", not done" }) { day ->
                lifecycleScope.launch { withContext(Dispatchers.IO) { Routines.mark(mind, name, day, day !in days) }; fill(); refresh() }
            }
        }
        fill()
    }

    private fun showMoods() {
        lifecycleScope.launch {
            val today = LocalDate.now()
            val moods = withContext(Dispatchers.IO) { (0L..55L).map { today.minusDays(it) }.mapNotNull { d -> mind.metric("mood", d)?.let { d to it.toInt().coerceIn(1, 5) } }.toMap() }
            sheet("How you've been", "The stronger the colour, the better the day. Faint days have nothing logged.") {
                dayGrid(today, 8, hue, { d -> moods[d]?.let { (it - 1) / 4f } }, { d -> d.format(DAY) + ", " + (moods[d]?.let { MOODS[it - 1].lowercase() } ?: "nothing logged") })
            }
        }
    }

    private fun howOften(name: String) = sheet(name.replaceFirstChar { it.uppercase() }, "How many days a week would feel good, not just possible?") { d ->
        var days = "3"
        segmented((1..7).map { "$it" to "$it" }, days) { days = it }
        btn("Start", Btn.PRIMARY) { d.dismiss(); habit { Routines.add(mind, name, days.toInt()) } }
    }

    private fun stopTracking(name: String) = confirm("Stop tracking this?", "\"$name\" leaves your list. How often you did it is kept in Memory.", "Stop tracking") { habit { Routines.drop(mind, name) } }

    private fun habit(change: () -> String) {
        lifecycleScope.launch { toast(withContext(Dispatchers.IO) { change() }); refresh() }
    }

    private fun drawPatterns(found: List<Pair<Long, String>>) {
        val pal = Look.p(this)
        patterns.removeAllViews()
        patterns.section("Patterns")
        if (found.isEmpty()) patterns.card(top = 0) { label("Nothing yet. Mind never claims a pattern from less than a week of data.", 14.5f, pal.muted) }
        for ((ts, t) in found) patterns.card(Look.wash(hue, pal.surface, 0.08f), top = 8) {
            label(t, 16f); label(Text.ago(ts).replaceFirstChar { it.uppercase() }, 13f, pal.muted).setPadding(0, dp(4), 0, 0)
        }
    }

    private fun drawSenses() {
        senses.removeAllViews()
        senses.card(pad = 8, top = 0) {
            val a = this@MainActivity
            navRow(S.drawable.i_phone, "Screen time", if (Senses.hasUsageAccess(a)) "On. Only which app and how long, never what's in it" else "Off. Tap to allow usage access", hue) { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            navRow(S.drawable.i_pin, "Time away from home", when {
                Senses.hasBackgroundLocation(a) -> "On, roughly where you are and never exactly"
                Senses.hasLocation(a) -> "Only while Leaf is open. Tap for all the time"
                else -> "Off. Tap to allow approximate location"
            }, hue) {
                when {
                    !Senses.hasLocation(a) -> onStartPressed()
                    !Senses.hasBackgroundLocation(a) -> askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    else -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }
            }
            mind.store.get("wake")?.takeIf { it.isNotBlank() }?.let { navRow(S.drawable.i_clock, "You usually start around $it", "Learned from when your phone wakes up", hue, arrow = false) {} }
        }
    }

    // ---- scrolling

    private fun drawScrolling() {
        val a = this
        val pal = Look.p(this)
        scrolling.removeAllViews()
        scrolling.section("When scrolling runs long")
        scrolling.card(top = 0) {
            val on = Breaks.on(mind)
            toggle("Interrupt long scrolling", "A quiet word. Rarer if you ignore it.", on) { Breaks.setOn(mind, it); scrolling.post { drawScrolling() } }
            if (!on) return@card
            if (!Senses.hasUsageAccess(a)) label("This works once you allow screen time above.", 13.5f, pal.muted)
            toggle("Offer something better", "A few quiz cards, an open habit, a bit of training, or a project's next step.", Breaks.offering(mind)) { Breaks.setOffering(mind, it) }
            label("At most, each day", 15.5f, face = Look.medium(context)).setPadding(0, dp(10), 0, 0)
            segmented(listOf("1" to "Once", "2" to "Twice", "3" to "3 times"), Breaks.perDay(mind).toString()) { Breaks.setPerDay(mind, it.toInt()) }
            label("These count toward your daily nudges, and stop when you start winding down for bed.", 13.5f, pal.muted).setPadding(0, dp(8), 0, 0)
            btn("Which apps count") { pickApps() }
        }
    }

    private fun pickApps() {
        lifecycleScope.launch {
            val apps = withContext(Dispatchers.IO) { ScrollApps.list(mind) }
            sheet("Which apps count as scrolling?", "Leaf only sees which app is open, never what's in it.") { d ->
                if (apps.isEmpty()) label("Social, video, game and news apps you've used this week will show here" +
                    (if (Senses.hasUsageAccess(context)) "." else ", once you allow screen time."), 14.5f, Look.p(context).muted)
                for (app in apps) toggle(app.name, "", app.counts) { on -> lifecycleScope.launch(Dispatchers.IO) { ScrollApps.choose(mind, app.pkg, on) } }
                btn("Done", Btn.PRIMARY) { d.dismiss() }
            }
        }
    }
}
