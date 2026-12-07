# Signing the seeds

All five Ancilla apps are signed with one private key, the "seed key". It matters for two reasons:

1. **It is the lock on the seeds' private channel.** The seeds only accept messages from apps signed with this key. Anyone who has it could build an app that joins the channel and reads what the seeds share.
2. **Updates need it.** Android only installs an update over an app if both were signed with the same key. Lose the key and you have to uninstall (losing the seeds' data) before installing new builds.

So the key is **never** put in this repository. The `.gitignore` file blocks `*.keystore`, `*.jks`, `*.p12` and `keystore.properties` from being committed.

## Where the key lives

- **Your safe copy:** the `seed.keystore` file and its password, kept somewhere private, such as a USB stick and a password manager. This is the only copy you can always get back.
- **GitHub:** two encrypted repository secrets that the build uses. GitHub never shows a secret again once saved.

## Setting up GitHub (once)

In the repository, open **Settings → Secrets and variables → Actions → New repository secret** and add:

| Name | Value |
| --- | --- |
| `SEED_KEYSTORE_BASE64` | The whole contents of `seed.keystore.base64.txt` (the key file turned into text) |
| `SEED_STORE_PASSWORD` | The key's password |

Then open the **Actions** tab and run **Build the seeds**. The build stops with a clear message if a secret is missing.

## Building on a computer instead

Copy `seed.keystore` into the project folder and create a file called `keystore.properties` next to it:

```
storeFile=seed.keystore
storePassword=YOUR-PASSWORD
keyAlias=seed
```

Both files are ignored by git. Without them, Android Studio signs with its own debug key, which is fine for trying things out, but those apps can't be updated by the GitHub builds later.

## If the key ever leaks

Make a new key, replace both secrets, uninstall all five apps and install the new builds. The seeds start fresh, so export anything you want to keep first.
