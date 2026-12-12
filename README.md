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
   (Android warns that keyboards can read what you type; this app has no internet permission
   and stores only your stickers), then **Add**.
2. Add stickers (the **Add stickers** button):
   - **Sync with WhatsApp**: shows only stickers received or used in WhatsApp since your last
     sync that aren't in the library yet. Pick some and tap **Add**, or **Mark as seen**.
     The ⟳ button at the top and the "N new in WhatsApp" card open the same screen.
   - **Choose from WhatsApp**: every sticker in WhatsApp's folder, most recently used first,
     with "Select my favourites". Linked stickers aren't copied.
   - **From gallery or files**: any PNG, JPEG, GIF or WebP, converted to 512×512 WebP.
     Sharing images to Sticker Search does the same.
   The first WhatsApp visit asks for the folder
   `Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Stickers`: tap "Use this folder".
3. Tap a sticker to edit its description. **Save & next** jumps to the next one without one.
4. In a WhatsApp chat, switch to the Sticker Search keyboard, type a few letters, tap a sticker.
   It works only in WhatsApp and WhatsApp Business: opened in any other app, it switches back
   to your usual keyboard right away.

The keyboard follows Gboard's layout and Material You colours (light and dark): the globe
switches Hebrew/English, holding the space bar opens the keyboard picker, holding a top-row
letter types its digit, ?123 has numbers and symbols, delete repeats when held, the ⌨ key at
the top left returns to your usual keyboard, and the blue ↓ key hides the keys to show more
stickers (tap the search bar to bring them back).

Search: every typed word must appear in the description, in any order, partial words count.
Hebrew final letters match their regular forms. Most-used stickers come first.

## Build

Needs the Android SDK (`~/Library/Android/sdk`) and JDK 17+ (Android Studio's bundled JDK works).

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug
~/Library/Android/sdk/platform-tools/adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Libraries: Jetpack Compose with Material 3 (app screens). The keyboard uses plain Android views.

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
