package com.ancilla.core

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import com.ancilla.seed.Look
import com.ancilla.seed.SectionColumn
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.asButton
import com.ancilla.seed.badge
import com.ancilla.seed.box
import com.ancilla.seed.card
import com.ancilla.seed.cardView
import com.ancilla.seed.dp
import com.ancilla.seed.iconView
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.navRow
import com.ancilla.seed.tiles
import com.ancilla.seed.R as S

/** Every area of your life Leaf helps with, each with one live fact. */
class LifeTab(private val a: MainActivity) : Tab {
    private val pal = Look.p(a)
    private val body: LinearLayout
    override val view: ScrollView

    init {
        val col = SectionColumn(a).apply { setPadding(a.dp(16), a.dp(24), a.dp(16), a.dp(28)) }
        col.label("Life", 34f, face = Look.light(a)).letterSpacing = -0.025f
        // Looks like the search box it opens, so it's clear what a tap does.
        col.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = a.dp(52); setPadding(a.dp(18), 0, a.dp(14), 0)
            background = Look.pressable(a, pal.surface, a.dp(28).toFloat())
            contentDescription = "Find anything"; asButton(); setOnClickListener { a.open(SearchActivity::class.java) }
            label("Find anything", 16f, pal.muted).apply { layoutParams = lp(0, -2, 1f); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            addView(a.iconView(S.drawable.i_search, pal.primary), lp(a.dp(24), a.dp(24)))
        }, lp(-1, -2, top = a.dp(12), bottom = a.dp(6)))
        body = col.box()
        view = ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(col) }
    }

    private fun LinearLayout.area(icon: Int, hue: Int, name: String, fact: String, go: () -> Unit) {
        val c = cardView(a, Look.tint(a, hue), go, 16)
        c.minimumHeight = a.dp(148)
        c.addView(badge(a, icon, hue), lp(a.dp(44), a.dp(44)))
        c.addView(android.view.View(a), lp(1, 0, 1f))
        c.label(name, 18f, face = Look.semibold(a)).setPadding(0, a.dp(14), 0, a.dp(2))
        c.label(fact, 14f, pal.muted)
        addView(c, lp(-1, -1))
    }

    override fun render(s: Snapshot) {
        val b = s.detail(Seeds.BODY); val m = s.detail(Seeds.MIND); val k = s.detail(Seeds.KNOWLEDGE); val w = s.detail(Seeds.MEMORY)
        val goals = a.core.db.goals()
        val people = a.core.db.people()
        val sleep = b.optJSONObject("today")?.optDouble("sleep_h") ?: Double.NaN
        val focus = m.optInt("focusToday"); val due = k.optInt("due"); val cards = k.optInt("cards")
        val memories = w.optInt("hot") + w.optInt("warm") + w.optInt("cold")
        val top = Stats.ALL.map { it to Stats.value(a, it.key) }.maxByOrNull { it.second }

        body.removeAllViews()
        body.tiles(
            { area(S.drawable.i_body, Look.part(a, Seeds.BODY), "Body", if (sleep.isNaN()) "Sleep, movement and heart" else "Slept %.1f h, bed at %s".format(sleep, b.optString("bedtime"))) { a.openPart("com.ancilla.body.MainActivity") } },
            { area(S.drawable.i_mind, Look.part(a, Seeds.MIND), "Mind and focus", if (focus > 0) "$focus min focused today" else "Mood, focus and patterns") { a.openPart("com.ancilla.mind.MainActivity") } },
        )
        body.tiles(
            { area(S.drawable.i_learn, Look.part(a, Seeds.KNOWLEDGE), "Learn", when { due > 0 -> "$due card${if (due == 1) "" else "s"} ready"; k.optJSONObject("lesson") != null -> "Next: ${k.getJSONObject("lesson").optString("title")}"; cards > 0 -> "All caught up"; else -> "Lessons, cards and projects" }) { a.openPart("com.ancilla.knowledge.LearnActivity") } },
            { area(S.drawable.i_goals, pal.primary, "Goals", if (goals.isEmpty()) "From this year down to today" else Goals.current(a.core)?.let { "Next: ${Text.clip(it.title, 48)}" } ?: "Ready for a first step") { a.open(GuideActivity::class.java) } },
        )
        body.card(pad = 8, top = 16) {
            navRow(S.drawable.i_skills, "Skill tree", top?.takeIf { it.second >= 11 }?.let { "${it.first.label} leads at %.0f".format(it.second) } ?: "What you practise grows here") { a.open(StatsActivity::class.java) }
            val open = Lists.names(a.core.store).mapNotNull { n -> Lists.entries(a.core.store, n).count { !it.ticked }.takeIf { it > 0 }?.let { "$n $it" } }
            navRow(S.drawable.i_note, "Lists", if (open.isEmpty()) "Shopping, workshop or anything else" else open.joinToString(", ").replaceFirstChar { it.uppercase() }) { a.open(ListsActivity::class.java) }
            navRow(S.drawable.i_people, "People", if (people.isEmpty()) "Keep in touch with the ones who matter" else people.joinToString(", ") { it.name }) { a.open(GuideActivity::class.java, "people") }
            navRow(S.drawable.i_decide, "Think a decision through", "Options and trade-offs, then it's your call") { a.open(GuideActivity::class.java, "decide") }
            navRow(S.drawable.i_journal, "Journal", "Write, and read back through your days") { a.openPart("com.ancilla.memory.JournalActivity") }
            navRow(S.drawable.i_memory, "Memory", if (memories == 0) "Your web of linked notes" else "$memories memories, ${w.optInt("edges")} links", Look.part(a, Seeds.MEMORY)) { a.openPart("com.ancilla.memory.MainActivity") }
            navRow(S.drawable.i_library, "Library", if (k.optInt("docs") == 0) "Guides and articles, offline" else "${k.optInt("docs")} documents, offline", Look.part(a, Seeds.KNOWLEDGE)) { a.openPart("com.ancilla.knowledge.MainActivity") }
        }
    }
}
