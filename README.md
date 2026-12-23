# Leaf

Leaf is a private guide that lives only on your phone (built for a Galaxy S24 Ultra). It is one app with five parts that talk only to each other, and it grows within a locked core.

**The privacy wall.** Leaf has no `INTERNET` permission (it is stripped even if a library asks for it), so Android itself blocks any network access. Every database is encrypted (SQLCipher, key held by the Android Keystore). Cloud backup and device transfer are off; Settings › Backup saves an encrypted file you keep, and restores from it. Exact location is stripped; it only ever uses approximate location. Leaf never pays, never messages anyone, never deletes anything of yours.

## What's new

- **Better than scrolling:** when you've been scrolling a while, Leaf can offer one small thing instead: a few quiz cards, an open habit, a bit of training or your project's next step. Tap it and you're there. It's off until you switch on "Offer something better" in Mind, where you also choose which apps count and how often. Messaging no longer counts as scrolling. It shares your daily nudges, goes quiet for wind-down, backs off when you ignore it, and every one has a "Turn off" button.
- **Habits:** a Habits list in Mind and on Today. Tick a habit done, undo a tick, add or drop one, or just tell Leaf ("add habit: read 20 minutes", "did my stretches"). The evening check-in mentions any still open, and the Sunday review says which days they stick best.
- **Lighter weeks:** after six steady weeks of training, Leaf gives you a deload week with two sets of each exercise, so your body catches up. The Sunday review now includes your training week.
- **"When did I last…?":** Leaf answers from your most recent matching memories, with dates.
- **New starter knowledge:** bush first aid and cutting cabochons, each with a card deck to quiz on.

### Earlier

- **Training:** a bodyweight program with four ladders (push, pull, legs, core). Today's session follows how rested you are, and you move up a rung when every set hits the top. Log sets on the Training screen, or just tell Leaf ("push-ups 12, 11, 10").
- **Learning:** say "quiz me on rocks" and Leaf asks your due cards in conversation, marks your answer and asks the next. "Teach me …" plans a learning path.
- **Field trips:** tell Leaf where and when you're going. It sends the kit list and safety reminders the day before, and "found red jasper" logs a find.
- **Mornings:** the briefing opens with one top priority and is written when you wake, so it uses last night's sleep.
- **Daily Log:** after you log a session, Leaf offers to copy it into Daily Log. Nothing is written until you approve.

## The five parts

| Part | What it does |
|---|---|
| **Core** | The guide you talk to (Gemma 4 on the phone). Tools, photos, briefings, goals, people, skill tree, voice through your Buds. Governs every change. |
| **Memory** | A self-linking web of memories, linked by shared words and by meaning (EmbeddingGemma). Hot, warm and compressed tiers. |
| **Body** | Sleep, steps, heart rate, food and exercise from Health Connect. Readiness and workout coach, wind-down before bed, water and workout logs, Rest points. |
| **Mind** | Mood, notes, places, screen time. Finds patterns. Focus blocks (optional Do Not Disturb), a gentle scroll interrupter that can offer something better, learns when your mornings start. |
| **Knowledge** | Offline library. Tutor with FSRS review cards (hint first, answer when asked), learning paths, teach-back, hobby projects. |

## How Leaf grows (and why it stays safe)

- Each part has a **genome** (numbers with bounds written in code), **skills** (data it knows how to run) and a **playbook** (short plain-language guidance it refines one line at a time).
- Parts send **proposals**. Overnight, while the phone charges, a **council** of five independent votes decides (3 of 5 needed). A kept change goes on a **24-hour trial** and is rolled back automatically if that part's fitness drops. At most 2 changes per part per day.
- **New kinds** of ability (a new skill type, new data access, a new kind of notification) wait for your tap. Tuning and new skills of existing types are automatic.
- Hard limits you control in Settings: pause, quiet hours, a daily nudge budget, which part may use which source, and tool levels (auto, ask, never). Paying, messaging, calling and deleting are locked to never.
- Every change is in each part's journal; "What Leaf saw today" lists every read.

## Voice

Leaf speaks only through Galaxy Buds (never the phone speaker or a watch). Say "Leaf, stop" while it speaks to stop it. Push-to-talk: the Talk button, the quick-settings tile, the home widget, or a Buds long-press once Leaf is your default digital assistant (Settings › Apps › Default apps › Digital assistant app, then set the Buds long-press to Voice assistant in Galaxy Wearable).

## Your apps

Nightwise, Daily Log, Rock & Gem Guide and Workshop can each add a small "Seedling door" that only Leaf can open (see `seedling-kit/`). Leaf reads summaries from them, adapts when they update (new kinds of data or actions wait for your tap), and its mascot can show short notes inside each app, only about that app's own subject. Leaf never writes into them except actions you approve one by one.

## Getting it onto your phone

Every push to this private repository builds `leaf.apk` on GitHub Actions, signed with your seed key from the encrypted secrets (see SIGNING.md), and publishes it on the **Releases** page as **leaf-latest**. Download it on the phone and tap to install. Updates install over the top and keep your data.

## First run

1. Open Leaf and tap **Start**, then open Body and Mind once to grant their permissions.
2. Settings › **Load thinking model**: a Gemma 4 `.litertlm` file (E4B recommended, E2B if you want it lighter). Settings › **Load meaning model**: an EmbeddingGemma `.litertlm` file. Download them in your browser first; Leaf copies them in and never goes online itself.
3. Optional: make Leaf your digital assistant, add the tiles and the widget, and give Do Not Disturb access for focus and wind-down.

Patterns need at least a week of data. Leaf gets more useful after the first couple of weeks.

## Honest limits

- Not yet tested on a real device; first runs may need fixes.
- The Buds long-press relies on Samsung passing it to the default assistant; if it doesn't, use the tile or widget.
- Speech recognition and the voice use the phone's own on-device engines.
- Location is approximate (about 2 km), and patterns are correlations, not proof. Leaf is not a doctor.
