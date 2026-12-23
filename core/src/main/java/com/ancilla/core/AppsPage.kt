package com.ancilla.core

import android.content.Context
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Btn
import com.ancilla.seed.Look
import com.ancilla.seed.Mascot
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.btn
import com.ancilla.seed.btnRow
import com.ancilla.seed.card
import com.ancilla.seed.confirm
import com.ancilla.seed.dp
import com.ancilla.seed.label
import com.ancilla.seed.section
import com.ancilla.seed.sheet
import com.ancilla.seed.toggle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings, Your apps: which of your apps are linked, what each one shares, and how to fix one that isn't. */
internal object AppsPage {
    fun summary(ctx: Context): String {
        val asks = Connect.pendingApprovals(ctx).size
        return "${Connect.connected(ctx)} of ${Connect.APPS.size} connected" + (if (asks == 0) "" else if (asks == 1) ", 1 waiting for your OK" else ", $asks waiting for your OK")
    }

    private fun core(ctx: Context) = SeedRuntime.brain(ctx, Seeds.CORE) as CoreBrain

    /** Ask every app again, then show how each one stands. */
    fun lookAgain(a: ComponentActivity, done: () -> Unit) = work(a, done) { Connect.check(a.applicationContext, core(a), now = true) }

    private fun work(a: ComponentActivity, done: () -> Unit, what: suspend () -> Unit) {
        a.lifecycleScope.launch { withContext(Dispatchers.IO) { what() }; done() }
    }

    fun LinearLayout.show(a: ComponentActivity, redraw: () -> Unit) {
        for (app in Connect.APPS) one(a, Connect.look(a, app), redraw)
        card(top = 12) {
            label("Check again", 17f, face = Look.semibold(context))
            label("Leaf looks every half hour. An app only shares while it's open, so open it first if its news is old.", 14f, Look.p(context).muted)
            btn("Check now") { lookAgain(a) { redraw(); Toast.makeText(a, "Checked.", Toast.LENGTH_SHORT).show() } }
        }
        label("Leaf only reads from the real app, signed with the key it had when you connected it. A notice only appears in an app that already holds that kind of information, and it counts toward your daily nudges.",
            13.5f, Look.p(context).muted).setPadding(0, context.dp(12), 0, 0)
    }

    private fun LinearLayout.one(a: ComponentActivity, l: Connect.Look, redraw: () -> Unit) {
        val pal = Look.p(context)
        val hue = Look.part(context, l.app.part)
        val ask = Connect.pending(a, l.app)
        val works = Links.works(l.state)
        card(if (ask != null) Look.tint(context, hue) else null, top = 12) {
            label(l.app.label, 18f, face = Look.semibold(context))
            label(l.head, 14f, if (works) pal.primary else pal.muted, Look.medium(context))
            if (ask != null) {
                label(ask.why, 14.5f).setPadding(0, context.dp(8), 0, 0)
                btnRow(
                    Triple("Not now", Btn.QUIET) { work(a, redraw) { Connect.approve(a, l.app, false) } },
                    Triple(if (works) "Allow" else "Connect", Btn.PRIMARY) { work(a, redraw) { Connect.approve(a, l.app, true) } },
                )
            } else if (l.help.isNotBlank()) label(l.help, 14.5f, pal.muted).setPadding(0, context.dp(6), 0, 0)
            for (w in l.waiting) label("Waiting until you open ${l.app.label}: ${w.replaceFirstChar { it.lowercase() }}", 14f, pal.muted).setPadding(0, context.dp(6), 0, 0)
            if (ask == null) when (l.state) {
                Links.State.SILENT, Links.State.EMPTY, Links.State.OLD -> btn("Open ${l.app.label}", Btn.PRIMARY) { launch(a, l.app) }
                Links.State.OFF -> btn("Connect", Btn.PRIMARY) { work(a, redraw) { Connect.reconsider(a, l.app) } }
                Links.State.READ_OFF -> btn("What each part may read", Btn.PRIMARY) { a.startActivity(android.content.Intent(a, SettingsActivity::class.java).putExtra(SettingsActivity.SECTION, "reads")) }
                else -> {}
            }
            if (l.state in setOf(Links.State.NO_DOOR, Links.State.LOCKED, Links.State.EMPTY)) btn("How to link it") { how(a, l.app) }
            if (l.shares.isNotEmpty()) btn("What it shares") { shares(a, l, redraw) }
            if (works) toggle("Show Leaf inside it", "", Mascot.enabled(context, l.app.id)) { Mascot.setEnabled(context, l.app.id, it) }
        }
    }

    private fun launch(a: ComponentActivity, app: Connect.App) {
        a.packageManager.getLaunchIntentForPackage(app.pkg)?.let { a.startActivity(it) } ?: Toast.makeText(a, "${app.label} can't be opened from here.", Toast.LENGTH_SHORT).show()
    }

    private fun shares(a: ComponentActivity, l: Connect.Look, redraw: () -> Unit) {
        val pal = Look.p(a)
        a.sheet("What ${l.app.label} shares", "Only this, and it stays on your phone.") { d ->
            for ((what, now) in l.shares) {
                label(what, 15f, face = Look.medium(context)).setPadding(0, context.dp(8), 0, 0)
                label(now.ifBlank { "Nothing right now" }, 14f, pal.muted)
            }
            section("What Leaf can add")
            label(if (l.can.isEmpty()) "Nothing. Leaf only reads from ${l.app.label}." else "Only when you say yes, each time: ${l.can.joinToString("; ")}.", 14.5f, pal.muted)
            btn("Disconnect", Btn.QUIET) {
                d.dismiss()
                a.confirm("Disconnect ${l.app.label}?", "Leaf stops reading it and forgets the figures it copied" + (if (l.app.id == Mascot.WORKSHOP) ", contacts included" else "") +
                    ". Your cards, notes and logs in Leaf stay, and nothing in ${l.app.label} changes.", "Disconnect", danger = true) { work(a, redraw) { Connect.disconnect(a, l.app) } }
            }
        }
    }

    private fun how(a: ComponentActivity, app: Connect.App) = a.sheet("Link ${app.label}", "Its data stays where it is.") { d ->
        for ((i, s) in listOf(
            "In your Seedling project, ask for Leaf's link to be added to ${app.label}. It only adds Leaf's own pieces to the version you have.",
            "Install the new build over the one on your phone. If Android refuses, don't uninstall: that would delete ${app.label}'s data. Ask in your Seedling project first.",
            "Open ${app.label} for a few seconds, then come back here and tap Connect.",
        ).withIndex()) label("${i + 1}. $s", 15f).setPadding(0, context.dp(8), 0, 0)
        btn("OK", Btn.PRIMARY) { d.dismiss() }
    }
}
