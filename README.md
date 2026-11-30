# KdbxVault: a KeePassX-style password manager for Android

KdbxVault opens, edits and saves standard KeePass `.kdbx` databases, the same files KeePassX, KeePassXC, KeePass 2 and KeePassDX use. You can keep one database and use it on both your PC and your phone.

## Features (mapped to KeePassX)

| KeePassX | KdbxVault |
|---|---|
| Open database with password and/or key file | ✅ Unlock screen. It remembers the last database and key-file location, never the password |
| New database | ✅ KDBX 4, AES-256, Argon2d, with KeePassX's default groups (General, Windows, Network, Internet, eMail, Homebanking) |
| Group tree + entry list | ✅ One group per screen: sub-groups above entries, tap to open, back to go up |
| Add / edit / clone / delete entry | ✅ Title, user name, password + repeat, URL, notes, expiry, icon, tags, custom attributes (protected or plain) |
| Add / edit / move / delete group | ✅ Long-press a group |
| Recycle bin | ✅ Delete moves items to the recycle bin; you can empty it; can be turned off |
| Entry history | ✅ Each edit keeps the old version; view or restore it |
| Search | ✅ Searches all entries (title, user, URL, notes, tags), skipping the recycle bin |
| Password generator | ✅ Length 4–128, character groups, exclude look-alikes, every-group rule, entropy |
| Copy user name / password, clipboard cleared after 10 s | ✅ Also marked "sensitive" so Android 13+ hides it in clipboard previews |
| Lock database / auto-lock | ✅ Lock button; lock after a time in the background (default 1 min) and when the screen turns off |
| Database settings, change master key | ✅ Name, description, default user, recycle bin, history size; change password/key file |
| Save | ✅ Saves automatically after every change (encrypted in memory first, so a failed write never leaves a half-written file) |

**Formats:** KDBX 3.1 and 4.x, with AES-256, ChaCha20 or Twofish encryption and AES-KDF or Argon2d/id key derivation. Attachments and any fields the app doesn't show are kept unchanged on save.

**Security:**
- No internet permission and no storage permission. Files are opened only through Android's file picker.
- Screenshots and the recent-apps preview are blocked.
- App backup is disabled.
- No analytics and no Google libraries. The only dependency is [kotpass](https://github.com/keemobile/kotpass) (MIT), a pure-Kotlin KDBX library.

## Get the APK with GitHub (no PC tools needed)

1. Create a new **empty** repository on github.com (it can be private).
2. Upload this whole folder to it. The `.github` folder must be included: that's where the build workflow lives. The simplest way is from a computer:
   ```bash
   cd KdbxVault
   git init && git add . && git commit -m "KdbxVault"
   git branch -M main
   git remote add origin https://github.com/<you>/<repo>.git
   git push -u origin main
   ```
   If you use the GitHub website's "Upload files" instead, check that `.github/workflows/build-apk.yml` appears in the repo, because some browsers skip hidden folders. If it's missing, create that file in the website editor and paste in its contents.
3. Open the **Actions** tab. The **Build APK** workflow runs automatically (about 4–6 minutes). It first runs the encryption tests, then builds the app.
4. Open the finished run and download **KdbxVault-apk** under *Artifacts*. It's a zip containing the `.apk`.
5. On your phone, open the APK and allow "Install unknown apps" for your browser or file manager when asked.

To publish a downloadable release, push a tag: `git tag v1.0 && git push --tags`. The APK is then attached to a GitHub Release.

### Recommended: sign with your own key (so updates install over the old version)

Without this, each build is signed with a throwaway debug key. Android will then refuse to install a newer build over an older one, and you'd have to uninstall first (your `.kdbx` file is safe, since it lives in your own storage). To fix this, create a key once on any computer with Java:

```bash
keytool -genkeypair -v -keystore release.jks -alias kdbxvault -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 release.jks > release.jks.b64     # macOS: base64 -i release.jks > release.jks.b64
```

Then in GitHub, go to **Settings → Secrets and variables → Actions → New repository secret** and add:

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | contents of `release.jks.b64` |
| `KEYSTORE_PASSWORD` | the keystore password you chose |
| `KEY_ALIAS` | `kdbxvault` |
| `KEY_PASSWORD` | the key password (often the same as the keystore password) |

Keep `release.jks` and its passwords safe. Never commit them (`.gitignore` already excludes `*.jks`).

## Using it

- **First run:** tap *Open file…* to pick an existing `.kdbx` (from your phone, Google Drive, Syncthing, Nextcloud, etc.), or *New database…*.
- **Entries:** tap to view. Long-press for quick actions: copy user name or password, open URL, edit, clone, move, delete.
- **Groups:** long-press to edit, add a sub-group, move or delete. Long-press the recycle bin to empty it.
- **Menu (⋮):** add group, password generator, sort order, save now, database settings, app settings, lock.
- **Sync with your PC:** keep the `.kdbx` in a synced folder. The app always reads the file fresh on unlock. Avoid editing on both devices at the same time, because the last save wins (as in KeePassX).

## Build locally (optional)

Open the folder in Android Studio and press Run, or use `./gradlew assembleRelease` (needs JDK 17 and the Android SDK).

## Project layout

```
app/src/main/java/com/kdbxvault/
  core/Vault.kt              KDBX open/save/edit logic (plain Kotlin, unit-tested)
  core/PasswordGenerator.kt  generator + strength estimate
  App.kt                     session, auto-lock, clipboard clearing, settings, background saving
  ui/                        screens: Unlock, Group, Entry, EditEntry, Settings, generator dialog
app/src/test/                JVM tests run by CI against a real .kdbx file
.github/workflows/           the APK build
```

## Not included (yet)

Android Autofill (filling logins inside other apps), fingerprint unlock, KeePassX auto-type (a desktop-only feature), viewing or adding attachments (existing ones are preserved), changing KDF or cipher settings (use KeePassXC), and merging changes from two devices.
