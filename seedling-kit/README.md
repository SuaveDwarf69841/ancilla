# Seedling kit

What each of your apps needs so Leaf can read a summary, add something you've approved, and show its mascot.

- `add_door.py`: adds the link to an app, whatever version of the app is there. It never replaces your app's files with older copies: it adds Leaf's own files and a few marked lines, and running it again brings an older link up to date. If the app has changed so much that a piece no longer fits, it says so and changes nothing. `python3 add_door.py auto <the app's folder>`
- `leaf-link.yml`: one small workflow that runs `add_door.py` inside the app's own repository. The same file works in all four.
- `SeedlingProvider.java`: the door. Only an app signed with Leaf's key can open it (permission `<package>.permission.SEEDLING`, protection level `signature|knownSigner`, with Leaf's certificate SHA-256 in `res/values/seedling.xml`). Leaf's notes are kept in the app's no-backup folder, away from the app's own data.
- `SeedlingNative.java`: added to the app's WebView as `window.SeedlingNative`.
- `seedling.js`: publishes the summary every minute and when the app opens, runs actions you approved in Leaf and says what became of them, and draws the mascot bubble.
- `adapter-*.js`: what each app shares and takes.
- `dailylog/`: what Capacitor runs to put the door into Daily Log's Android project.
- `test/standins.py`: small stand-ins for the four apps, for `.github/scripts/link_check.py`.

| App | Shares | Can take, when you say yes |
|---|---|---|
| Nightwise | last night's sleep and its day, tonight's bedtime, 14-day sleep debt, morning rating, nights logged | nothing |
| Daily Log | today's totals, water, workouts, latest weight, habits, your six stats | water, a note, a bodyweight exercise |
| Rock & Gem Guide | your last 20 finds with their mineral properties, how many finds, your next trip | a find |
| Workshop | open and overdue jobs, approvals due, slow and low stock, overdue invoices, sales this week, the next BAS (when GST is on), and a contact list (name, id, birthday, last sale) | nothing |

Sample data is never shared as if it were real, and map coordinates, phone numbers and email addresses are never shared at all.

## The contract

`contract()` lists `offers` (`key`, `kind`, `what`) and `actions` (`name`, `what`). Leaf shows the `what` words to you. New offers of a kind Leaf knows join by themselves, new kinds and new actions wait for your OK, and a new first number in `version` stops the link until you check it.

`summary()` returns the figures under those keys, or `null` while the app is still loading. `seedling.js` adds `_at` (when) and `_done` (what became of the last ten actions). An action gets `(details, day)`, where `day` is the day you approved it, and returns a few words about what it did.

Two apps keep their records out of other scripts' reach, so the kit adds `window.LeafHook` to them: Nightwise's plan for tonight (and whether its nights are samples) and Workshop's records.
