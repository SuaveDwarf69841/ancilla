# Seedling kit

The pieces each of your apps needs so Leaf can read a summary and show its mascot.

- `SeedlingProvider.java`: the door. Only an app signed with Leaf's key can open it (permission `<package>.permission.SEEDLING`, protection level `signature|knownSigner`, with Leaf's certificate SHA-256 in `res/values/seedling.xml`). Leaf's notes are kept in the app's no-backup folder, away from the app's own data.
- `SeedlingNative.java`: added to the app's WebView as `window.SeedlingNative`.
- `seedling.js`: publishes the summary every minute and when the app opens, runs actions you approved in Leaf, and draws the mascot bubble.
- `adapter-*.js`: what each app shares.

Ready-to-upload copies of the changed files for each app are in the project files (`leaf-seedling/`).
