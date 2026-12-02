# Miscellany

An Android app for reading RSS feeds, saved articles and documents in one place, with highlights and notes that
export to Obsidian as Markdown.

I wrote it for my own reading: I wanted feeds, read-later and PDFs in the same app, offline, with my highlights
ending up in my notes rather than locked in a service. It has no account, server or tracking. Everything stays
on the phone apart from the optional desktop inbox, which runs in your own Google account.

## Features

- **Feeds**: add a site or feed address (RSS, Atom, RSS 1.0; the feed is found from a site's home page), or import
  an OPML file from another reader. Pull down to refresh; feeds also refresh in the background every 6 hours.
- **Save any link**: "Save link" in the Library, or Share > *Save to Miscellany* from a browser or any other app.
  The page is downloaded and reduced to the article text (a port of Mozilla's Readability), so it reads offline.
- **Save from a desktop browser**: a bookmark button sends the page you're on to a small inbox, and the app
  collects it the next time you open it. See [Desktop inbox](#desktop-inbox).
- **Read files**: open a PDF, Word (.docx), EPUB, HTML, Markdown or text file from the Library, share one to the
  app, or pick Miscellany under "Open with" in a file manager. PDFs need a text layer, so scanned PDFs won't work.
  Very long files (over about 700k characters) are refused.
- **Paywalls**: when a page marks itself as subscriber-only or fails to download, the reader offers a search on
  archive.ph. You can then load the text from an archived copy's link, or from a PDF saved from your browser. The
  article keeps its original link, highlights and notes.
- **Highlights and notes**: select text and tap **Highlight** or **Note**. Tap a highlight to change its colour,
  add a note or delete it. Each article also has its own notes, tags and a list of highlights you can jump to.
- **Library and Archive**: long-press an item to archive it, mark it read or delete it.
- **Search** across titles, article text, highlights, notes, tags, authors and sites, optionally including feed
  items you haven't saved.
- **Export to Obsidian**: **Finish & export** at the end of an article writes one Markdown note (YAML front
  matter, your notes, highlights, optionally the full text) to a folder on the phone, or straight to a Google
  Drive folder (see [Obsidian notes via Google Drive](#obsidian-notes-via-google-drive)), then archives the
  article. A note on a highlight becomes a footnote. Re-exporting overwrites the same file. Settings can
  batch-export the archive, and any note can be shared as Markdown instead.

### Example note

```markdown
---
title: "The article title"
author: "Jane Doe"
site: "Example"
source: "https://example.com/post"
published: 2026-11-20
saved: 2026-11-25
exported: 2026-11-26
tags:
  - "reading"
---

# The article title

[Example](https://example.com/post) · Jane Doe, 2026-11-20

## Notes

Your overall notes.

## Highlights

> A highlighted passage.[^1]

> Another passage, without a note.

## Full text
...

[^1]: Your note on the first passage.
```

### Getting notes into a vault on your computer

By default the app writes to a folder on the phone; to get the notes into your vault, sync that folder into the
vault (Syncthing, FolderSync or similar). If Google Drive for desktop syncs your vault, the app can instead send
each note straight to a folder of the vault in Drive: see
[Obsidian notes via Google Drive](#obsidian-notes-via-google-drive).

## Desktop inbox

Optional. A phone can't receive links from a computer directly, so they wait in a small Google Apps Script web app
that you deploy in your own Google account ([`inbox/Code.gs`](inbox/Code.gs)). A bookmark button adds the current
page to it. The app picks up waiting links when it comes to the front (at most once a minute), when you refresh
feeds, and during the background refresh, then removes them from the inbox.

### Setup (about 5 minutes)

1. Go to <https://script.new> while signed in to Google, and name the project "Miscellany inbox".
2. Replace the contents of `Code.gs` with [`inbox/Code.gs`](inbox/Code.gs) and save.
3. **Deploy > New deployment**. Click the gear next to "Select type", choose **Web app**, and set
   **Execute as: Me** and **Who has access: Anyone**. The app fetches links without signing in; a secret key in
   the address is what protects the inbox. Click **Deploy**, then **Authorize access**. Google will warn that the
   app isn't verified, because you wrote it yourself: choose Advanced > Go to Miscellany inbox.
4. Open the **Web app URL** (it ends in `/exec`). The first visit creates the key and shows a setup page; bookmark
   it, since its address (with `?key=...`) is your inbox. If you see "This inbox is already set up" instead, run
   `showSetupLink` from the Apps Script editor and open the link it prints in the execution log.
5. Drag **Save to Miscellany** from the setup page onto your bookmarks bar.
6. On the phone, scan the QR code on the setup page, open it in the browser and Share it to *Save to Miscellany*.
   The app recognises the address and connects. You can also paste it under Settings > Desktop inbox.

Keep the inbox address private: anyone who has it can add links, and, if you set up the notes folder below, save
`.md` files into that one folder (overwriting a note with the same name). It can do nothing else. If it leaks,
delete the `KEY` script property in the Apps Script project settings, open the web app again to get a new key, and
reconnect the phone. After changing `Code.gs`, use **Deploy > Manage deployments > Edit > New version** so the
address stays the same.

### Obsidian notes via Google Drive

The inbox can also save exported notes into a Google Drive folder, so they reach a vault that Google Drive for
desktop syncs without a sync app on the phone, and without the PC being on. The note is saved in Drive at once;
Drive for desktop downloads it into the vault the next time the PC is running. The folder can be in My Drive or
inside a computer backup under "Computers", as long as it's a folder within the backed-up folder rather than the
backed-up folder itself.

1. Set up the desktop inbox as above. If you set it up before notes existed, replace `Code.gs` with the current
   [`inbox/Code.gs`](inbox/Code.gs) and save.
2. Open the target folder (for example your vault's `notes_articles`) in Google Drive in a browser and copy its
   address (`https://drive.google.com/drive/folders/...`).
3. In the Apps Script project, **Project Settings > Script properties > Add script property**: name
   `NOTES_FOLDER`, value the folder address. Save.
4. In the editor, pick **checkNotesFolder** next to Run and click Run. Google asks you to allow access to your
   Drive (Advanced > Go to Miscellany inbox, as before). The Execution log should name the folder.
5. **Deploy > Manage deployments > Edit** (pencil) **> Version: New version > Deploy**. The address stays the same.
6. In the app, **Settings > Send notes to Google Drive**, then **Check Drive folder**. It should name the folder.

**Finish & export** now sends the note to that folder. Without a connection the article is still archived and
its note waits; waiting notes are sent when the app comes to the front, during the background refresh, or when
you tap Check Drive folder. Re-exporting an article overwrites its note in Drive, including any edits you made to
it in Obsidian.

## Building

You need JDK 17 and the Android SDK (API 35). Point Gradle at the SDK with `sdk.dir` in `local.properties`, or
set `ANDROID_HOME`. Then:

```sh
./gradlew testDebugUnitTest assembleDebug
```

(`gradlew.bat` on Windows.) The APK ends up in `app/build/outputs/apk/debug/app-debug.apk`.

To have every debug build copied somewhere your phone can reach, such as a synced cloud folder, add
`apk.copyDir=<folder>` to `local.properties`. The file is named `Miscellany-<versionName>.apk`.

## Installing

Miscellany isn't on the Play Store. Copy the APK to your phone, open it and allow installing from that source when
Android asks. It needs Android 8.0 or later.

Debug builds are signed with your local debug key (`~/.android/debug.keystore`). Keep that file: Android won't
install an update signed with a different key, and uninstalling to get around that deletes your saved articles.

## Code layout

The app is Kotlin with Jetpack Compose and Room. The package is still `app.marginalia`, from an earlier name.

- `data/`: Room database (feeds, articles, highlights), repository, settings.
- `net/`: HTTP, feed parsing (jsoup), article extraction (Readability4J), HTML cleaning, feed discovery, and the
  desktop inbox client.
- `files/`: reading PDF (PdfBox-Android), Word, EPUB, HTML, Markdown and text files.
- `export/`: Markdown note builder and folder/share export.
- `ui/`: Compose screens. `ReaderWebView` adds Highlight and Note to the text selection menu.
- `assets/reader.js`, `reader.css`: highlighting inside the article view and the reader's styles.
  `tools/reader-harness.html` loads them in a desktop browser for testing.
- `inbox/Code.gs`: the desktop inbox web app.
