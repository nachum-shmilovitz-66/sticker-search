# Sticker Search

*by Shmilovitz*

An Android keyboard for finding your WhatsApp stickers by your own descriptions, in Hebrew and
English, and sending them into a WhatsApp chat.

![Library screen and keyboard](docs/screenshots.jpg)

**Download:** the APK is attached to each [release](../../releases). **Plan:** see the
[issues](../../issues) and [milestones](../../milestones).

WhatsApp's own sticker search only matches emoji tags. This app keeps a separate library of
your stickers, each with a free-text description ("angry cat facepalm לא מאמין"), and a
keyboard that searches it.

## Use

1. Open **Sticker Search**. The "Get started" card walks through it: **Turn on** the keyboard
   (Android warns that keyboards can read what you type; this keyboard types only into its own
   search bar, and never stores or sends what you type), then **Add**. A red card
   appears whenever something Android-side is off (keyboard disabled, WhatsApp folder access
   lost, WhatsApp missing), with a button to the right screen.
2. Add stickers (the **Add stickers** button):
   - **Sync with WhatsApp**: shows only stickers received or used in WhatsApp since your last
     sync that aren't in the library yet. Pick some and tap **Add**, or **Mark as seen**.
     The ⟳ button at the top and the "N new in WhatsApp" card open the same screen.
   - **Choose from WhatsApp**: every sticker in WhatsApp's folder, most recently used first,
     with "Select my favourites". These are added as links to WhatsApp's files.
   - **From gallery or files**: any PNG, JPEG, GIF or WebP, converted to 512×512 WebP.
     Sharing images to Sticker Search does the same.
   The first WhatsApp visit asks for the folder
   `Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Stickers`: tap "Use this folder".
   - **Copy all into the app** (card, or ⋮ menu): turns the links into the app's own copies, so
     they stay even if WhatsApp deletes its files, and backups include them. Descriptions,
     use counts and WhatsApp's file names are kept; WhatsApp sync won't offer them again.
3. Descriptions: tap a sticker to edit it (**Save & next** jumps to the next one without a
   description), or turn on **Show descriptions** to read and fix them as a list. The
   **Needs description** and **Described** filters show only the stickers without or with one.
   **Describe** writes them for you with an AI, using your own API key, chosen in **Settings →
   Describe with**:
   - **Gemini** (free tier): create a free key at aistudio.google.com. Pick the model from the list
     in Settings, with each one's price and whether a free key can use it. The default,
     `gemini-flash-lite-latest`, allows about 500 stickers a day on a free key.
   - **Claude**: a key from platform.claude.com, paid per use from your Console credits (a claude.ai
     subscription doesn't include API use). Pick the model from the list in Settings, which shows
     each one's price and an estimate per 1,000 stickers and for your library (roughly: Haiku 5.5
     $0.16, Sonnet 5.5 $3.20, Opus 5.5 $6.40, Fable 5.2 $12.80 per 1,000). Describing with Claude
     shows the estimated cost and asks first, then works on several stickers at once: 8 by default,
     4 or 16 in Settings (Gemini: one at a time, to stay within its free limit).
   - **OpenAI**: a key from platform.openai.com, paid per use from your API credits (a ChatGPT
     subscription doesn't include API use). Works like Claude: a model list with prices (GPT-6 Luna,
     GPT-6 Sol, GPT-6.2 Astra; names and prices from published lists, since OpenAI's own site couldn't
     be checked), a cost confirmation, and several stickers at once.

   Every AI also has an **Other model name** field for a model that isn't listed. It keeps going when you
     leave the app or the screen turns off, with a progress notification that has a Stop button. A sticker the AI can't describe is skipped.

   Describing sends only the sticker images, to Google, Anthropic or OpenAI, and only when you tap Describe or
   Suggest. The **Describe** card on the main screen shows only while some stickers have no
   description, and describes only those. **Describe all** (⋮ menu) also describes stickers that already have a
   description from elsewhere; it shows how many and asks first:
   each AI's text is kept in its own field *beside* yours, never replacing it, so you can compare.
   **Show descriptions** lists "Gemini: …", "Claude: …" and "OpenAI: …" under each description where they
   differ, and the editor has **Use Gemini's** / **Use Claude's** / **Use OpenAI's**. Search finds words in every
   text. Stopping, or hitting a rate limit, is fine: starting again carries on from where it stopped
   next time. **Settings → Export Gemini's / Claude's / OpenAI's descriptions** saves those texts in the
   same JSON format.
   **Names**: hold a sticker, tap the others (or search and tap **Select all**), then **Add name** to give them all
   a character's or a series' name. Search finds stickers by name. Names are kept apart from the descriptions, so
   describing again never removes them, and backups include them. To take one off, open **Add name** again and tap it,
   or edit the sticker.
   **Find characters and series** (⋮ menu): the AI chosen in Settings suggests the series, film or show and the
   character for stickers without a name, from the caption, costume and setting, in Hebrew and English. It sends the
   stickers nine to a picture, with the names you already gave and a few words from the descriptions of stickers that
   have them. Nothing is added until you look at it: the **Review** card shows the suggestions by name; change them,
   tap a sticker that doesn't belong, then **Add** or **Skip**. Real people are named only if the name is printed on
   the sticker. In a small test with Claude, 37 stickers with a known character: Haiku found 17, Sonnet 27 and Opus 32, but
   only 3, 10 and 21 without the names given before; one to four were wrong. The testers may have seen some of the
   answers, so expect less. So name a few of each character first and use a stronger model.
   Gemini and OpenAI haven't been measured.
4. In a WhatsApp chat, switch to the Sticker Search keyboard, type a few letters, tap a sticker.
   It works only in WhatsApp and WhatsApp Business: opened in any other app, it switches back
   to your usual keyboard right away.

The keyboard follows Gboard's layout and Material You colours (light and dark): the globe
switches Hebrew/English, holding the space bar opens the keyboard picker, holding a top-row
letter types its digit, ?123 has numbers and symbols, delete repeats when held, the ⌨ key at
the top left returns to your usual keyboard, and the blue ↓ key hides the keys to show more
stickers (tap the search bar to bring them back).

Search: every typed word must appear in the description or names, in any order, partial words count.
Hebrew final letters match their regular forms. Stickers with the whole word come
first, then words that begin with it, then parts of words; within each, the most used come first.

### Send feedback (⋮ → Send feedback)

Write what happened or what you'd like, pick Problem, Idea or Question, and optionally attach a
screenshot of the app. It goes straight to the developer through the shared feedback service,
with no account; the report is kept in the developer's private store (on Cloudflare) and deleted
after 12 months. The optional **Your name or email** lets the developer know who
sent it and reply; it's remembered for next time, and clearing the field forgets it. The optional
**How bad is it?** row (Can't work, Annoying, Just an idea) tells the developer how much it hurts;
tap the chosen one again to clear it, and it isn't remembered. While it sends, the dialog shows **Step 1 of 2: Packing your
report…**, then **Step 2 of 2: Uploading 1.2 MB to the developer…** with the seconds so far,
and closes by itself after **✓ Sent. Thank you.**

If it can't be sent (no connection, or the service is busy), the report is saved on the phone and sent by
itself when you're online, even if the app is closed. Until then the feedback window lists it under **Not sent
yet**, with **Send now**, **Send by email instead** and **Delete**. At most 5 reports (30 MB in all) wait, for up
to 14 days; after 10 failed answers from the service a report stops trying and waits for you there.

### New versions

Every time it starts, and once a day in the background, the app asks GitHub for the latest release. When there's
a newer one, a green dot appears on the gear at the top of the app and on the keyboard's gear, with a card in the
app and one notification. **Update** on the card opens **Settings → Updates** and starts the download: the app
downloads the APK itself, checks it, and Android asks before it installs. The first time, Android also asks you to
allow installs from Sticker Search. **Check now** checks at once; turning off **Look for updates when the app
opens** stops the checks at start and in the background, and the notification.

Before Android is asked, the file must have the size and SHA-256 digest GitHub published, this app's package name,
the installed app's signing certificate and a higher version code; otherwise it's deleted.

At the first start after an update, a card shows once what changed since the version you had.

### Settings (the gear at the top)

- **Look**: theme System, Light or Dark for the app; the keyboard always follows the phone.
- **Keyboard**: start language, key height, sticker size, number row, vibration, sound.
- **Describe with AI**: Gemini, Claude or OpenAI, with your API key and model for each.
- **Library**: back up and restore (one .zip; moving to a new phone; the file picker opens in Download), export stickers that
  still need a description (to describe on a computer), export and import descriptions,
  export Gemini's, Claude's or OpenAI's descriptions, and **Remove all stickers** to start over (WhatsApp's files
  are never touched; optionally also forgets the computer's descriptions so stickers added
  again start without any).
- **Updates**: the new version and its download, Check now, and looking for updates when the app opens (on or off).

## Privacy and security

- The keyboard works only in WhatsApp and WhatsApp Business; anywhere else it switches back.
  What you type stays in its search bar and is never stored or sent.
- Sent stickers carry the label "sticker", not your description.
- Android backup and device transfer are off for this app (the library and API key stay on the
  phone); use **Back up** instead.
- Internet: only Google's Gemini API, Anthropic's Claude API or OpenAI's API over HTTPS, only with your key, only on request;
  and Send feedback, only when you tap Send: the message, the app and Android versions, the phone's name and
  model, the sticker count, your name or email if you typed one (and the screenshot if you tick it) go to the
  feedback service on Cloudflare (kept in the developer's private store, deleted after 12 months), nothing else. A report that
  couldn't be sent stays in the app's private storage until it's sent, and never enters a backup. At every start and once a day the app
  reads its latest version number from GitHub, which sends nothing about you (GitHub sees the request's IP address);
  Settings turns it off. An
  update is downloaded from GitHub only when you ask for it.
- Shared images are imported only after you confirm, and never from the app's own files; backups and
  images are size-checked, a backup's stickers are checked and converted as they are read, and its
  total unpacked size is capped (no zip bombs).
- An API key shown with **Show** can't be captured in screenshots, screen sharing or the Recents
  screen, and is hidden again when you leave Settings. Sent feedback files are deleted right away.
- Picking a new WhatsApp folder releases the app's access to the folder picked before.
- Every release gets a security review: manifest, secrets, dependency advisories (OSV), code review,
  and attack tests against the installed app. Known-vulnerable libraries are pinned to fixed versions.
- Release builds are minified and signed with the release key, which never leaves the build Mac.

## Tests

```bash
./gradlew testDebugUnitTest
```

JVM unit tests (Robolectric) cover search, the library store, backup and restore, description
files, the WhatsApp folder rules, keyboard settings, the Gemini request and reply handling, the AI provider settings,
image checks and the content provider. `testapp/` is an emulator-only chat box that accepts
stickers like WhatsApp's, for testing the keyboard end to end; never install it on a phone.

## Build

Needs the Android SDK (`~/Library/Android/sdk`) and JDK 17+ (Android Studio's bundled JDK works).

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug        # or assembleRelease: needs the release key (see app/build.gradle.kts)
~/Library/Android/sdk/platform-tools/adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Libraries: Jetpack Compose with Material 3 (app screens), AndroidX Core. The keyboard uses plain Android views.

Tests, builds and releases all run on the owner's Mac, not on GitHub Actions (the app is Android-only, and
Actions is used only for Windows builds, which this app has none of). A release: `./gradlew testDebugUnitTest
assembleRelease`, which signs the APK with the release key that never leaves the Mac, then a GitHub release with
that APK attached.

## Files

| File | What it does |
|---|---|
| `StickerKeyboardService.kt` | The keyboard: search bar, results grid, Gboard-style HE/EN/?123 keys, sending |
| `KeyView.kt` | One keyboard key, and the Material You keyboard palette |
| `MainActivity.kt` | Library screen (Compose): setup, search, filters, editor, add/sync |
| `PickerActivity.kt` | WhatsApp picker (Compose): New since last sync / Used again / All |
| `WhatsAppFolder.kt` | Reads WhatsApp's sticker folder; tracks the last sync |
| `ui/` | Theme (Material You), sticker tiles, previews |
| `StickerStore.kt` | Library: `files/stickers/*.webp` + `files/stickers.json` index, search |
| `Images.kt` | Conversion to WhatsApp sticker format, thumbnails |
| `StickerProvider.kt` | Serves a sticker file to the chat app when it is sent |
| `SettingsActivity.kt` | Settings screen: keyboard, Gemini, Claude or OpenAI key, library files, diagnostics |
| `KeyboardPrefs.kt` | Keyboard settings storage |
| `Describer.kt` | Provider choice and Google Gemini client for writing descriptions |
| `ClaudeDescriber.kt` | Claude client (official Anthropic Java SDK) for writing descriptions |
| `Feedback.kt`, `ui/FeedbackDialog.kt` | Send feedback: the report zip, the feedback service call, the mail fallback, and the dialog with its progress display |
| `Outbox.kt` | Feedback reports waiting to be sent, and the background job that sends them |
| `WhatChanged.kt` | What changed in each version, shown once after an update; every release adds its lines |
| `AppTheme.kt` | The Theme setting: System, Light or Dark |
| `Updates.kt` | The new-version check: when to ask GitHub, what's known, the notification |
| `UpdateDownload.kt`, `ApkCheck.kt` | Downloads an update, checks it, and hands it to Android's installer |
| `OpenAiDescriber.kt` | OpenAI client (Chat Completions over HTTPS) for writing descriptions |
| `Backup.kt` | Backup/restore zip, description files |
| `Labels.kt` | Names given to stickers: reading, joining, counting |
| `SearchText.kt` | Search matching (Hebrew final letters, punctuation) |
| `tools/` | Scripts used once to match the owner's WhatsApp favourites from screenshots (needs adb, numpy) |

## Sending and WhatsApp

Stickers are sent with Android's Commit Content API, as Gboard does. If WhatsApp's chat box
lists `image/webp.wasticker` among its accepted types, the sticker is sent with that type so
WhatsApp treats it as a sticker; otherwise as `image/webp`. The keyboard saves which types
the last chat box accepted (`last_target` in the app's preferences), to check this on a phone.

## Plan

The roadmap is tracked in the [issues](../../issues), grouped into milestones:
Android polish, iOS, WhatsApp Web, and WhatsApp Desktop (Mac, Windows). The `stickers.json`
index is plain JSON so the same library can be shared with the other versions.

## License

All rights reserved, Shmilovitz.
