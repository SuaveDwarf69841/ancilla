package com.ancilla.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.PersistableBundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Ai
import com.ancilla.seed.Btn
import com.ancilla.seed.Bus
import com.ancilla.seed.Feedback
import com.ancilla.seed.LeafPresence
import com.ancilla.seed.Look
import com.ancilla.seed.Msg
import com.ancilla.seed.Prose
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.addField
import com.ancilla.seed.asButton
import com.ancilla.seed.btn
import com.ancilla.seed.chip
import com.ancilla.seed.confirm
import com.ancilla.seed.dp
import com.ancilla.seed.flow
import com.ancilla.seed.hideKeyboard
import com.ancilla.seed.icon
import com.ancilla.seed.iconButton
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.navRow
import com.ancilla.seed.sheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.ancilla.seed.R as S

/** The conversation. Your words sit in a bubble; Leaf's sit straight on the page. */
class TalkTab(private val a: MainActivity) : Tab {
    private val pal = Look.p(a)
    private val small = LeafPresence(a).apply { ambient = false }
    private val state: TextView
    private val modeChip: TextView
    private val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(20), a.dp(8), a.dp(20), a.dp(20)) }
    private val scroll = ScrollView(a).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; addView(list) }
    private val box: EditText
    private val go: ImageButton
    private var mode = Persona.MODE_GUIDE
    private var thinking = false
    private var pending: String? = null
    private var writing: TextView? = null
    private var waitingRow: View? = null
    private var lastReplyId = -1L
    private var rated = false
    private var kept = false
    private var shown = -1
    private var room = PAGE
    override val view = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }

    init {
        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(a.dp(16), a.dp(8), a.dp(12), a.dp(8)) }
        head.addView(small, lp(a.dp(48), a.dp(48), end = a.dp(10)))
        val words = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        words.label("Leaf", 18f, face = Look.semibold(a))
        state = words.label("", 13f, pal.muted)
        head.addView(words, lp(0, -2, 1f))
        modeChip = chip(a, "Guide") { chooseMode() }
        head.addView(modeChip)
        view.addView(head, lp(-1, -2))
        view.addView(scroll, lp(-1, 0, 1f))

        val composer = LinearLayout(a).apply {
            gravity = Gravity.BOTTOM
            background = Look.rounded(pal.surface, a.dp(28).toFloat())
            setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4))
        }
        composer.addView(a.iconButton(S.drawable.i_camera, "Ask about a photo", pal.muted) { photoSheet() }, lp(a.dp(48), a.dp(48)))
        box = EditText(a).apply {
            hint = "Ask or tell Leaf anything"; background = null; imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING; textSize = 16f; typeface = Look.regular(a)
            setTextColor(pal.ink); setHintTextColor(pal.muted); maxLines = 5; minHeight = a.dp(48)
            setPadding(a.dp(4), a.dp(12), a.dp(4), a.dp(12)); gravity = Gravity.CENTER_VERTICAL
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            doAfterTextChanged { drawGo() }
            setOnFocusChangeListener { _, has -> if (has) { toEnd(); Ai.warm(a) } }
        }
        composer.addView(box, lp(0, -2, 1f))
        go = a.iconButton(S.drawable.i_mic, "Talk out loud", pal.onPrimary, pal.primary) { pressGo() }
        composer.addView(go, lp(a.dp(48), a.dp(48)))
        view.addView(composer, lp(-1, -2, start = a.dp(12), end = a.dp(12), top = a.dp(4), bottom = a.dp(8)))
        scroll.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t < ob - ot) toEnd() }
    }

    fun focus() {
        box.requestFocus()
        box.postDelayed({ a.getSystemService(InputMethodManager::class.java)?.showSoftInput(box, InputMethodManager.SHOW_IMPLICIT) }, 80)
    }

    private fun toEnd() = scroll.post { scroll.scrollTo(0, list.height) }

    private fun drawGo() {
        val typing = box.text.isNotBlank()
        go.setImageDrawable(a.icon(when { typing -> S.drawable.i_send; !Talk.on && Voice.isSpeaking() -> S.drawable.i_stop; else -> S.drawable.i_mic }, pal.onPrimary))
        go.contentDescription = when { typing -> "Send"; Talk.on -> "Back to the hands-free conversation"; Voice.isSpeaking() -> "Stop speaking"; else -> "Talk out loud" }
        go.alpha = if (thinking && typing) 0.4f else 1f
    }

    private fun pressGo() {
        val t = box.text.toString().trim()
        when {
            t.isNotEmpty() -> send(t)
            !Talk.on && Voice.isSpeaking() -> { Voice.stop(); box.postDelayed({ drawGo() }, 200) }
            else -> a.open(VoiceActivity::class.java)
        }
    }

    override fun render(s: Snapshot) {
        for (id in Seeds.ALL) small.setHealth(id, if (s.started) s.fitness(id) else 0.0)
        small.mood = when { thinking -> LeafPresence.Mood.THINKING; s.paused || !s.started -> LeafPresence.Mood.ASLEEP; else -> LeafPresence.Mood.IDLE }
        state.text = when {
            thinking -> "Thinking"
            Talk.on -> "Hands-free is on"
            !Ai.canThink(a) -> "No thinking model yet"
            Voice.budsName(a) != null -> "Speaking through your Buds"
            else -> "On this phone only"
        }
        draw()
        drawGo()
    }

    // ---- the conversation

    private fun draw() {
        val all = a.core.db.chat(room + 1)
        val chat = all.takeLast(room)
        list.removeAllViews()
        if (chat.isEmpty() && pending == null) { empty(); return }
        var day: LocalDate? = null
        if (all.size > chat.size) list.btn("Show earlier", Btn.QUIET) { earlier() }
        for ((i, l) in chat.withIndex()) {
            val d = Instant.ofEpochMilli(l.ts).atZone(ZoneId.systemDefault()).toLocalDate()
            if (d != day) { day = d; list.label(dayName(d), 13f, pal.muted, Look.medium(a)).apply { gravity = Gravity.CENTER; setPadding(0, a.dp(14), 0, a.dp(4)) } }
            if (l.mine) mine(l.text) { about(l, chat.getOrNull(i + 1)?.takeIf { !it.mine }) } else theirs(l.text)
        }
        pending?.let { mine(it); waiting() } ?: rate()
        // Says so until it has been found once.
        if (pending == null && a.core.store.get(FOUND) == null) list.label("Tap something you said to ask it again, change it or delete it.", 13.5f, pal.muted).setPadding(0, a.dp(14), 0, 0)
        if (chat.size != shown || pending != null) { shown = chat.size; toEnd() }
    }

    /** Adds older messages above, and leaves what was on screen where it was. */
    private fun earlier() {
        val was = list.height - scroll.scrollY
        room += PAGE
        shown = a.core.db.chat(room).size
        draw()
        list.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                v.removeOnLayoutChangeListener(this)
                scroll.post { scroll.scrollTo(0, list.height - was) }
            }
        })
    }

    /** What you can do with something you said, and the answer it got. */
    private fun about(q: CoreDb.Line, answer: CoreDb.Line?) {
        a.hideKeyboard()
        if (a.core.store.get(FOUND) == null) { a.core.store.put(FOUND, "1"); draw() }
        val photo = PHOTO_ASKS.any { it.ask == q.text }
        a.sheet("You said", Text.clip(PHOTO_ASKS.firstOrNull { it.ask == q.text }?.short ?: q.text, 160)) { d ->
            // A photo is deleted once it's answered, so there's nothing left to ask about.
            if (!photo) {
                navRow(S.drawable.i_talk, "Ask it again", arrow = false) { d.dismiss(); send(q.text) }
                navRow(S.drawable.i_note, "Change it first", "Puts it back in the box", arrow = false) { d.dismiss(); box.setText(q.text); box.setSelection(box.text.length); focus() }
            }
            navRow(S.drawable.i_file, if (answer == null) "Copy it" else "Copy both", arrow = false) { d.dismiss(); copy(listOfNotNull(q.text, answer?.text).joinToString("\n\n")) }
            navRow(S.drawable.i_trash, if (answer == null) "Delete it" else "Delete both", "Only from this page. Memory keeps its own note.", arrow = false) {
                d.dismiss()
                a.confirm("Delete this from Talk?", "This can't be undone. To forget what Memory kept, open it there.", "Delete", danger = true) {
                    a.core.db.deleteChat(*listOfNotNull(q.id, answer?.id).toLongArray())
                    if (answer?.id == lastReplyId) lastReplyId = -1
                    draw()
                }
            }
        }
    }

    private fun copy(s: String) {
        val clip = ClipData.newPlainText("Talk with Leaf", s)
        // Keeps the words out of the little preview Android shows, and out of keyboards' clipboard history.
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        a.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
        if (android.os.Build.VERSION.SDK_INT < 33) a.tell("Copied.")
    }

    private fun dayName(d: LocalDate) = when (d) {
        LocalDate.now() -> "Today"
        LocalDate.now().minusDays(1) -> "Yesterday"
        else -> d.format(DateTimeFormatter.ofPattern("EEEE d MMMM"))
    }

    private fun mine(text: String, onTap: (() -> Unit)? = null) {
        val r = a.dp(20).toFloat()
        val t = TextView(a).apply {
            this.text = PHOTO_ASKS.firstOrNull { it.ask == text }?.let { it.short } ?: text
            textSize = 16f; typeface = Look.regular(a); setTextColor(pal.onTonal); setLineSpacing(0f, 1.15f)
            background = GradientDrawable().apply { setColor(pal.tonal); cornerRadii = floatArrayOf(r, r, r, r, a.dp(6).toFloat(), a.dp(6).toFloat(), r, r) }
            setPadding(a.dp(16), a.dp(10), a.dp(16), a.dp(10)); minHeight = a.dp(44)
            if (onTap != null) { background = RippleDrawable(ColorStateList.valueOf(pal.line), background, null); setOnClickListener { onTap() }; asButton() }
            maxWidth = (a.resources.displayMetrics.widthPixels * 0.78).toInt()
        }
        list.addView(t, lp(-2, -2, top = a.dp(14)).apply { gravity = Gravity.END })
    }

    private fun theirs(text: String): TextView =
        list.label(Prose.render(a, text), 16f).apply { setLineSpacing(0f, 1.25f); setPadding(0, a.dp(12), a.dp(16), 0); setTextIsSelectable(true) }

    private fun waiting() {
        val r = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        r.addView(LeafPresence(a).apply { ambient = false; mood = LeafPresence.Mood.THINKING }, lp(a.dp(44), a.dp(44), end = a.dp(8)))
        r.label("Asking the other parts what they know", 14.5f, pal.muted).layoutParams = lp(0, -2, 1f)
        list.addView(r, lp(-1, -2, top = a.dp(12)))
        waitingRow = r; writing = null
    }

    /** Shows the reply as it's being written, in place of the waiting line. */
    private fun write(soFar: String) {
        if (!thinking) return
        val t = writing ?: theirs("").also { writing = it; list.removeView(waitingRow); state.text = "Answering" }
        val atEnd = scroll.scrollY + scroll.height >= list.height - a.dp(48)
        t.text = Prose.render(a, soFar)
        if (atEnd) toEnd()
    }

    private fun rate() {
        if (lastReplyId < 0) return
        val keep = if (kept) null else chip(a, "Keep this", S.drawable.i_journal) { keep() }
        if (rated) {
            list.label("Noted. Leaf learns from this.", 13.5f, pal.muted).setPadding(0, a.dp(10), 0, 0)
            keep?.let { list.flow(it) }
            return
        }
        fun mark(kind: String, good: Boolean) { Feedback.record(a, Seeds.CORE, kind, "chat:$lastReplyId", good); rated = true; draw(); toEnd() }
        list.flow(*listOfNotNull(
            keep,
            chip(a, "Helpful", S.drawable.i_good) { mark("thumb", true) },
            chip(a, "Not helpful", S.drawable.i_bad) { mark("thumb", false) },
            // Without a model the answer is only what was found, so its length isn't something Leaf can learn.
            if (Ai.canThink(a)) chip(a, "Shorter") { mark("shorter", false) } else null,
            if (Ai.canThink(a)) chip(a, "More detail") { mark("longer", false) } else null,
            if (Ai.canThink(a)) null else chip(a, "Load a thinking model", S.drawable.i_model) { a.open(SettingsActivity::class.java, "models") },
        ).toTypedArray())
    }

    /** Puts the last reply in Memory as a note, so it stays vivid and joins the web. */
    private fun keep() {
        val t = a.core.db.recent("chat", 6).lastOrNull { it.second != "user" }?.third ?: return
        kept = true
        Bus.send(a.core.ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "note").put("importance", 0.7).put("text", t))
        a.tell("Kept in Memory."); draw(); toEnd()
    }

    private fun empty() {
        list.addView(View(a), lp(1, 0, 1f))
        list.addView(LeafPresence(a), lp(a.dp(180), a.dp(180)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        list.label("What's on your mind?", 26f, face = Look.light(a)).apply { gravity = Gravity.CENTER; letterSpacing = -0.02f; setPadding(0, a.dp(12), 0, a.dp(6)) }
        list.label("Leaf answers from your own days, notes and library.", 15f, pal.muted).gravity = Gravity.CENTER
        val ideas = when (java.time.LocalTime.now().hour) {
            in 5..11 -> listOf("What should I focus on today?", "How did I sleep?", "What should I train today?")
            in 12..17 -> listOf("What's my next small step?", "How have I been sleeping?", "Quiz me on something I'm learning")
            else -> listOf("How did today go?", "Help me wind down", "What's worth remembering from today?")
        }
        for (q in ideas)
            list.btn(q, Btn.TONAL) { send(q) }
        list.addView(View(a), lp(1, 0, 1f))
    }

    private fun send(q: String, imagePath: String? = null) {
        if (q.isEmpty() || thinking) { imagePath?.let { File(it).delete() }; return }
        thinking = true; pending = q; rated = false; kept = false; lastReplyId = -1
        box.setText("")
        small.mood = LeafPresence.Mood.THINKING; state.text = "Thinking"
        draw()
        a.lifecycleScope.launch {
            try {
                val r = Chat.answer(a, q, mode, imagePath) { soFar -> a.runOnUiThread { write(soFar) } }
                lastReplyId = r.id
                Voice.sayIfBuds(a, r.text)
            } catch (e: Exception) {
                a.tell("Couldn't answer: ${e.message}")
            } finally { imagePath?.let { File(it).delete() } }
            thinking = false; pending = null; writing = null
            draw(); toEnd()
            a.refresh()
        }
    }

    // ---- how Leaf answers

    private fun chooseMode() {
        a.sheet("How should Leaf help?") { d ->
            for ((key, name, what) in MODES) navRow(if (key == mode) S.drawable.i_check else S.drawable.i_talk, name, what, if (key == mode) pal.primary else pal.muted, arrow = false) {
                mode = key; modeChip.text = name; d.dismiss()
            }
        }
    }

    // ---- photos (camera helper and field guide)

    private fun photoSheet() {
        a.sheet("Show Leaf something", "A rock, plant or bird for the field guide, or a receipt or label to read. The photo stays on this phone, and Leaf's copy is deleted once it has answered.") { d ->
            navRow(S.drawable.i_camera, "Take a photo", arrow = false) { d.dismiss(); a.snap() }
            navRow(S.drawable.i_image, "Choose a photo", arrow = false) { d.dismiss(); a.choosePhoto() }
        }
    }

    fun askAboutPhoto(f: File) {
        Ai.warm(a)
        a.go(MainActivity.TALK)
        var asked = false
        a.sheet("What's in the photo?") { d ->
            d.setOnDismissListener { if (!asked) f.delete() }
            for (p in PHOTO_ASKS) navRow(null, p.name, p.what, arrow = false) {
                asked = true
                d.dismiss()
                send(p.ask, f.absolutePath)
                if (p.find != null) confirmFind(p.find)
            }
        }
    }

    private fun confirmFind(kind: String) {
        a.sheet("Once you've checked it", "When a field test confirms what it is, tell Leaf and it counts toward Fieldcraft.") { d ->
            addField("What was it?", S.drawable.i_check, "Save") { n ->
                Bus.send(a.core.ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", kind).put("importance", 0.5).put("text", "Field find confirmed: $n"))
                a.lifecycleScope.launch { withContext(Dispatchers.IO) { Stats.award(a, "fieldcraft", 1.5, "confirmed $n") }; a.tell("Saved: $n."); d.dismiss() }
            }
            btn("Later", Btn.QUIET) { d.dismiss() }
        }
    }

    private class PhotoAsk(val name: String, val what: String, val short: String, val find: String?, val ask: String)

    private companion object {
        const val PAGE = 60
        const val FOUND = "talk:tapped"
        val MODES = listOf(
            Triple(Persona.MODE_GUIDE, "Guide", "Straight answers, and one next step when it helps."),
            Triple(Persona.MODE_SOCRATIC, "Socratic", "Questions that lead you to the answer yourself."),
            Triple(Persona.MODE_TUTOR, "Tutor", "Hints first. Say \"just tell me\" for the answer."),
        )
        val PHOTO_ASKS = listOf(
            PhotoAsk("Rock or gem", "Likely matches and the field tests that tell them apart", "What rock or gem is this? (photo)", "find",
                "Field guide: what rock, mineral or gem could this be? Give your top 3 likely matches, and the field tests that tell them apart (streak, hardness, lustre, cleavage). If Rock & Gem Guide data is in the facts, prefer its entries. You suggest; I confirm."),
            PhotoAsk("Plant or bird", "Likely matches and how to tell them apart", "What plant or bird is this? (photo)", "field",
                "Field guide: what plant or bird could this be? Give your top 3 likely matches and how to tell them apart in the field. You suggest; I confirm."),
            PhotoAsk("Receipt or label", "Items and totals, read out plainly", "Read this for me. (photo)", null,
                "Read this receipt or label. List the items and totals plainly, and say what you'd log and where. Don't log anything yet."),
        )
    }
}
