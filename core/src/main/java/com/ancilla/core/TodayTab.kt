package com.ancilla.core

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Ai
import com.ancilla.seed.Btn
import com.ancilla.seed.Bus
import com.ancilla.seed.LeafPresence
import com.ancilla.seed.Look
import com.ancilla.seed.Msg
import com.ancilla.seed.Proposals
import com.ancilla.seed.Ring
import com.ancilla.seed.SectionColumn
import com.ancilla.seed.Seeds
import com.ancilla.seed.Track
import com.ancilla.seed.addField
import com.ancilla.seed.asButton
import com.ancilla.seed.box
import com.ancilla.seed.btn
import com.ancilla.seed.btnRow
import com.ancilla.seed.card
import com.ancilla.seed.dp
import com.ancilla.seed.habitRow
import com.ancilla.seed.hideKeyboard
import com.ancilla.seed.iconButton
import com.ancilla.seed.input
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.moodPicker
import com.ancilla.seed.navRow
import com.ancilla.seed.section
import com.ancilla.seed.stat
import com.ancilla.seed.tickRow
import com.ancilla.seed.tiles
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.ancilla.seed.R as S

/** The first thing you see: Leaf, one honest line about today, and only what matters now. */
class TodayTab(private val a: MainActivity) : Tab {
    private val pal = Look.p(a)
    private val presence = LeafPresence(a)
    private val date: TextView
    private val hello: TextView
    private val line: TextView
    private val ask: View
    private val body: LinearLayout
    private var journalDraft = ""
    override val view: ScrollView

    init {
        val col = SectionColumn(a).apply { setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(28)) }
        date = col.label("", 13.5f, pal.muted, Look.medium(a)).apply { gravity = Gravity.CENTER }
        col.addView(presence, lp(a.dp(212), a.dp(212), top = a.dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        presence.setOnClickListener { a.startTalking() }
        presence.contentDescription = "Leaf. Tap to talk."
        hello = col.label("", 34f, face = Look.light(a)).apply { gravity = Gravity.CENTER; letterSpacing = -0.025f; setPadding(0, a.dp(2), 0, 0) }
        line = col.label("", 16f, pal.muted).apply { gravity = Gravity.CENTER; setPadding(a.dp(20), a.dp(6), a.dp(20), a.dp(4)) }
        ask = askBar()
        col.addView(ask, lp(-1, a.dp(56), top = a.dp(14), bottom = a.dp(4)))
        body = col.box()
        view = ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(col) }
    }

    /** Looks like a message box; opens the conversation. */
    private fun askBar() = LinearLayout(a).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = Look.pressable(a, pal.surface, a.dp(28).toFloat())
        setPadding(a.dp(20), 0, a.dp(4), 0)
        contentDescription = "Ask Leaf anything"; asButton()
        setOnClickListener { a.startTalking() }
        label("Ask Leaf anything", 16f, pal.muted).layoutParams = lp(0, -2, 1f)
        addView(a.iconButton(S.drawable.i_mic, "Talk out loud", pal.onPrimary, pal.primary) { a.open(VoiceActivity::class.java) }, lp(a.dp(48), a.dp(48)))
    }

    override fun render(s: Snapshot) {
        val now = LocalTime.now()
        date.text = LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM"))
        hello.text = when { now.hour < 5 -> "Late night"; now.hour < 12 -> "Good morning"; now.hour < 17 -> "Good afternoon"; else -> "Good evening" }
        for (id in Seeds.ALL) presence.setHealth(id, if (s.started) s.fitness(id) else 0.0)
        presence.mood = if (s.paused || !s.started) LeafPresence.Mood.ASLEEP else LeafPresence.Mood.IDLE
        line.text = headline(s, now)

        // Nothing can answer while Leaf is asleep, and without the box the Wake button is in view.
        ask.visibility = if (s.started) View.VISIBLE else View.GONE
        body.removeAllViews()
        setup(s)
        if (!s.started) return
        waiting()
        // The day has a shape: the briefing and the plan come first in the morning, looking back comes first at night.
        when (now.hour) {
            in 5..11 -> { briefing(); today(s, first = false); steps(s); habits(s); next(s); mood(s); question() }
            in 12..17 -> { today(s); steps(s); habits(s); next(s); mood(s); question(); briefing() }
            else -> { mood(s); habits(s); question(); steps(s); today(s, first = false); next(s); briefing() }
        }
    }

    /** One sentence, from the parts' own numbers. */
    private fun headline(s: Snapshot, now: LocalTime): String {
        if (!s.started) return "Leaf is asleep. Wake it and it starts learning your days, only on this phone."
        if (s.loading) return "One moment, gathering your day."
        if (s.paused) return "Leaf is paused. It isn't reading anything and won't nudge you."
        val b = s.detail(Seeds.BODY)
        val focusEnd = s.detail(Seeds.MIND).optLong("focusEnd")
        if (focusEnd > System.currentTimeMillis()) return "In focus until ${clock(focusEnd)}."
        val bed = b.optString("bedtime")
        if (now.hour >= 19 && bed.isNotBlank()) return "Wind down soon. Bed at $bed tonight."
        val r = b.optJSONObject("readiness")?.optInt("score") ?: return "Ask me something, or pick up where you left off."
        return when {
            r >= 80 -> "You're well rested. A good day to push."
            r >= 60 -> "Rested enough for a normal day."
            r >= 40 -> "A bit short on rest. Keep today easy."
            else -> "Low on rest. Let today be a quiet one."
        }
    }

    private fun clock(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

    // ---- first run

    private fun setup(s: Snapshot) {
        val st = a.core.store
        if (s.started && st.get("setup:hidden") == "1") return
        class Step(val title: String, val why: String, val action: String, val done: Boolean, val go: () -> Unit)
        val steps = listOf(
            Step("Wake the five parts", "Memory, Body, Mind, Knowledge and Core start learning, within the limits you set.", "Wake Leaf", s.started) { a.onStartPressed() },
            Step("Give Leaf a mind to think with", "Load a thinking model from a file. Without one, Leaf can look things up but can't talk.", "Load a model", Ai.canThink(a)) { a.open(SettingsActivity::class.java, "models") },
            Step("Share your sleep and activity", "Body reads them from Health Connect and never changes them.", "Open Body", st.get("setup:perms") == "1") { st.put("setup:perms", "1"); a.openPart("com.ancilla.body.MainActivity") },
            Step("Add starter knowledge", "Offline guides and study cards on rocks, sleep, training and business.", "Open Library", st.get("setup:packs") == "1") { st.put("setup:packs", "1"); a.openPart("com.ancilla.knowledge.MainActivity") },
            Step("Choose Leaf's voice", "It only ever speaks through your Buds.", "Choose a voice", Voice.chosen(a) != null) { a.open(SettingsActivity::class.java, "voice") },
            Step("Sharpen its memory", "An optional meaning model links memories by what they mean, not just shared words.", "Load a meaning model", Ai.canEmbed(a)) { a.open(SettingsActivity::class.java, "models") },
        )
        val next = steps.firstOrNull { !it.done } ?: return
        body.card(Look.tint(a, pal.primary), top = 14) {
            label("Getting started, ${steps.count { it.done }} of ${steps.size} done", 13.5f, pal.muted, Look.medium(a))
            addView(Track(a, pal.primary, steps.count { it.done } / steps.size.toFloat()), lp(-1, a.dp(20), top = a.dp(2)))
            label(next.title, 20f, face = Look.medium(a)).setPadding(0, a.dp(8), 0, a.dp(2))
            label(next.why, 14.5f, pal.muted)
            btn(next.action, Btn.PRIMARY) { next.go() }
            if (!s.started) btn("Restore from a backup", Btn.QUIET) { a.open(SettingsActivity::class.java, "backup") }
            if (s.started) btn("Hide these steps", Btn.QUIET) { st.put("setup:hidden", "1"); a.refresh() }
        }
    }

    // ---- things that need a yes or no

    private fun waiting() {
        fun ask(from: String, title: String, why: String, yes: String, no: String, decide: suspend (Boolean) -> Unit) {
            val hue = Look.part(a, from)
            body.card(Look.tint(a, hue), top = 10) {
                label("${if (from == Seeds.CORE) "Leaf" else Seeds.name(from)} is asking", 13.5f, hue, Look.semibold(a))
                label(title, 17.5f, face = Look.medium(a)).setPadding(0, a.dp(4), 0, 0)
                if (why.isNotBlank()) label(why, 14f, pal.muted).setPadding(0, a.dp(4), 0, 0)
                fun act(ok: Boolean) { a.lifecycleScope.launch { decide(ok); a.refresh() } }
                btnRow(Triple(no, Btn.QUIET) { act(false) }, Triple(yes, Btn.PRIMARY) { act(true) })
            }
        }
        for (p in Tools.pending(a)) ask(Seeds.CORE, sentence(p), if (p.tool == "app_write") Connect.sentence(a, p.args).second else "", "Yes, do it", "No") { ok -> Tools.decide(a, p.id, ok).let { if (ok) a.tell(it) } }
        for ((key, p) in a.core.governor.approvals()) {
            val t = p.optString("target")
            ask(t, "A new kind of ability for ${Seeds.name(t)}: ${Proposals.describe(p)}", p.optString("reason"), "Allow", "No") { ok ->
                a.core.governor.decideApproval(key, ok).let { if (ok) a.tell(it) }
            }
        }
        for ((app, title, why) in Connect.pendingApprovals(a)) ask(app.part, title, why, "Allow", "Not now") { ok -> Connect.approve(a, app, ok) }
    }

    private fun sentence(p: Tools.Pending): String {
        val g = p.args
        return when (p.tool) {
            "set_alarm" -> "Set an alarm for %02d:%02d".format(g.optInt("hour"), g.optInt("minute")) + g.optString("label").let { if (it.isBlank()) "?" else ", \"$it\"?" }
            "add_goal" -> "Add a goal for this ${g.optString("level", "year")}: \"${g.optString("title")}\"?"
            "app_write" -> Connect.sentence(a, g).first
            else -> p.summary.replaceFirstChar { it.uppercase() } + "?"
        }
    }

    // ---- your day

    private fun today(s: Snapshot, first: Boolean = true) {
        if (s.loading) return
        if (!first) body.section("Your body today")
        val top = if (first) 14 else 0
        val d = s.detail(Seeds.BODY)
        val t = d.optJSONObject("today") ?: JSONObject()
        val hue = Look.part(a, Seeds.BODY)
        val open = { a.openPart("com.ancilla.body.MainActivity") }
        val r = d.optJSONObject("readiness")
        if (r == null && t.length() == 0) {
            body.card(pad = 8, top = top) { navRow(S.drawable.i_body, "No health data yet", "Open Body to connect your sleep, steps and heart rate.", hue) { open() } }
            return
        }
        if (r != null) body.card(onClick = open, top = top) {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(Ring(a, hue).apply { value = r.optInt("score") / 100f; big = r.optInt("score").toString(); small = "Readiness" }, lp(a.dp(104), a.dp(104), end = a.dp(16)))
            val words = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            words.label(r.optString("plan"), 15.5f, face = Look.medium(a))
            words.label(r.optString("why").replaceFirstChar { it.uppercase() }, 13.5f, pal.muted).setPadding(0, a.dp(6), 0, 0)
            addView(words, lp(0, -2, 1f))
        }
        fun num(k: String, f: String) = if (t.has(k)) f.format(t.optDouble(k)) else "–"
        body.tiles(
            { stat(S.drawable.i_sleep, hue, num("sleep_h", "%.1f"), "h", "Sleep", open) },
            { stat(S.drawable.i_steps, hue, num("steps", "%,.0f"), "", "Steps", open) },
            { stat(S.drawable.i_water, hue, "%.0f".format(d.optDouble("water", 0.0)), "", "Water, tap: +1") { act(Seeds.BODY, "log_water", JSONObject().put("glasses", 1)) } },
        )
    }

    private fun act(part: String, tool: String, args: JSONObject) {
        a.lifecycleScope.launch {
            val r = Bus.request(a.core.ctx, part, Msg.ACT, JSONObject().put("tool", tool).put("args", args))
            r?.optString("message")?.takeIf { it.isNotBlank() }?.let { a.tell(it) }
            a.refresh()
        }
    }

    private fun mood(s: Snapshot) {
        val m = s.detail(Seeds.MIND).optInt("mood")
        body.section(if (m == 0) "How are you today?" else "Today feels ${com.ancilla.seed.MOODS[m - 1].lowercase().replace("ok", "OK")}")
        body.card(pad = 8, top = 0) { moodPicker(m) { act(Seeds.MIND, "log_mood", JSONObject().put("score", it)) } }
    }

    private fun habits(s: Snapshot) {
        val list = s.detail(Seeds.MIND).optJSONArray("habits") ?: return
        if (list.length() == 0) return
        val mind = { a.openPart("com.ancilla.mind.MainActivity") }
        body.section("Habits", "All habits") { mind() }
        body.card(top = 0) {
            for (i in 0 until list.length()) {
                val h = list.getJSONObject(i)
                val w = h.optJSONArray("week") ?: continue
                val week = (0 until w.length()).map { w.optBoolean(it) }
                if (week.isEmpty()) continue
                // Taking a tick back happens in Mind, so a stray tap here can't undo one.
                habitRow(h.optString("name"), h.optInt("perWeek", 7), week, Look.part(a, Seeds.MIND)) {
                    if (week.last()) mind() else act(Seeds.MIND, "habit_done", JSONObject().put("name", h.optString("name")))
                }
            }
        }
    }

    private val sheets by lazy { GoalSheets(a, a.core) { a.refresh() } }

    /** Today's steps, settled once a day to suit it. When they're done, that's enough: more only if you ask for it. */
    private fun steps(s: Snapshot) {
        val kind = Goals.kind(s.detail(Seeds.BODY), s.detail(Seeds.KNOWLEDGE))
        if (!s.loading) Goals.plan(a.core, kind)
        val all = a.core.db.ladder()
        val today = Goals.today()
        val on = StepPlan.on(all, today)
        val history = StepPlan.finished(all)
        val more = StepPlan.waiting(all, on)
        val stuck = StepPlan.stuck(all).firstOrNull()
        val did = Goals.finishedOn(all, today).size
        body.section(if (on.size > 1) "Next steps" else "Next step", "All goals") { a.open(GuideActivity::class.java) }
        body.card(top = 0) {
            for (g in on) tickRow(g.title, sheets.about(all, g, day = false), onTap = { sheets.step(g) }) {
                Goals.finish(a.core, g); a.refresh()
            }
            val usual = StepPlan.usualTime(history, today)
            val word = when {
                on.isNotEmpty() -> when {
                    kind.low -> "Low on rest today, so ten minutes of it is plenty."
                    usual != null && LocalTime.now().isBefore(usual) -> "You usually get to these around ${StepPlan.clock(usual)}."
                    else -> ""
                }
                did > 0 -> if (did == 1) "That's today's step done." else "$did steps done today."
                kind.trip -> "Field trip today. Your goals can wait."
                more.isNotEmpty() && today.dayOfWeek in StepPlan.offDays(history, today) -> "${StepPlan.name(today.dayOfWeek)}s are usually free of this."
                more.isEmpty() && stuck == null -> "Nothing set for today. One small step is enough."
                else -> "Nothing set for today."
            }
            if (word.isNotEmpty()) label(word, 14.5f, pal.muted).setPadding(0, if (on.isEmpty()) 0 else a.dp(6), 0, 0)
            if (on.isEmpty() && more.isNotEmpty()) btn(when { did > 0 -> "One more"; word.startsWith("Nothing") -> "Pick a step"; else -> "Pick one anyway" }, Btn.TONAL) { Goals.oneMore(a.core); a.refresh() }
            if (stuck != null) tickRow(stuck.title, "Keeps moving on. Make it smaller?", onTap = { sheets.step(stuck) }) { Goals.finish(a.core, stuck); a.refresh() }
            addField("Add a step for today") { Goals.addToday(a.core, it); a.hideKeyboard(); a.refresh() }
        }
    }

    private fun next(s: Snapshot) {
        val k = s.detail(Seeds.KNOWLEDGE)
        val due = k.optInt("due")
        val focus = s.detail(Seeds.MIND).optInt("focusToday")
        val t = System.currentTimeMillis()
        val people = a.core.db.people().filter { t - it.last > it.everyDays * 86_400_000L }
        body.section("Pick something good")
        body.card(pad = 8, top = 0) {
            if (due > 0) navRow(S.drawable.i_learn, "Review $due card${if (due == 1) "" else "s"}", "About ${maxOf(1, due / 3)} min", Look.part(a, Seeds.KNOWLEDGE)) { a.openPart("com.ancilla.knowledge.LearnActivity", "review") }
            k.optJSONObject("lesson")?.let { l -> navRow(S.drawable.i_library, l.optString("title"), "A ${l.optInt("minutes")} minute lesson from ${l.optString("guide")}", Look.part(a, Seeds.KNOWLEDGE)) { a.openPart("com.ancilla.knowledge.LearnActivity", "lesson") } }
            k.optString("step").takeIf { it.isNotBlank() }?.let { navRow(S.drawable.i_journal, it, "Next on your learning path", Look.part(a, Seeds.KNOWLEDGE)) { a.openPart("com.ancilla.knowledge.LearnActivity") } }
            s.detail(Seeds.BODY).optString("training").takeIf { it.isNotBlank() }?.let {
                navRow(S.drawable.i_workout, "Train", it.replaceFirstChar { c -> c.uppercase() }, Look.part(a, Seeds.BODY)) { a.openPart("com.ancilla.body.TrainingActivity") }
            }
            navRow(S.drawable.i_focus, "Start a focus block", if (focus > 0) "$focus min focused today" else "25 minutes, notifications quiet if you like", Look.part(a, Seeds.MIND)) { a.openPart("com.ancilla.mind.MainActivity") }
            for (p in people.take(2)) navRow(S.drawable.i_people, "Say hello to ${p.name}", p.note.ifBlank { "It's been ${(t - p.last) / 86_400_000L} days" }) { a.open(GuideActivity::class.java, "people") }
        }
    }

    private fun question() {
        val q = a.core.store.get("journal:question") ?: return
        body.section("Tonight's question")
        body.card(top = 0) {
            label(q, 20f, face = Look.light(a)).setPadding(0, 0, 0, a.dp(8))
            val e = input("Write as much or as little as you like", lines = 3)
            e.setText(journalDraft)
            e.doAfterTextChanged { journalDraft = it.toString() }
            btn("Keep it", Btn.PRIMARY) {
                val t = e.text.toString().trim()
                if (t.isNotEmpty()) { Daily.answerJournal(a.core, t); journalDraft = ""; a.hideKeyboard(); a.tell("Kept in Memory."); a.refresh() }
            }
        }
    }

    private fun briefing() {
        val dayAgo = System.currentTimeMillis() - 86_400_000L
        val b = (a.core.db.reviews("morning", 1) + a.core.db.reviews("evening", 1)).filter { it.first > dayAgo }.maxByOrNull { it.first } ?: return
        body.section("Leaf's briefing")
        body.card(top = 0) {
            val r = LinearLayout(a).apply { gravity = Gravity.TOP }
            r.label(b.second, 15.5f).apply {
                maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END; layoutParams = lp(0, -2, 1f, end = a.dp(8))
                setOnClickListener { maxLines = if (maxLines == 4) 99 else 4 }
            }
            r.addView(a.iconButton(S.drawable.i_play, "Hear the briefing", pal.onTonal, pal.tonal) {
                if (!Voice.sayIfBuds(a, b.second)) a.tell("Connect your Buds to hear it.")
            }, lp(a.dp(48), a.dp(48)))
            addView(r)
        }
    }

}
