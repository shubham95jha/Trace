# Map: images on notes, screenshots, OCR

Two kinds of picture: a **screenshot note** (the note *is* the picture, its text is what the phone read) and **images
attached to a text note** (up to many, each with its own text). Only text notes can hold attached images.

## Where things are (`app/…/screenshots/` unless noted)
- `Screenshots`: the hub. `importPicked` (menu), `importOne` (Ask's "Save to Trace"), `attachToNote`, `scan` (auto-import),
  `processInbox`, `recoverAndClean` (at app start).
- `Inbox`: images waiting to be read. `ImageStore`: decoding, saving as WebP, thumbnails, deleting unused files.
- `Ocr`: ML Kit, one reader for Latin and one for Devanagari. `OcrLayout`: turns both results into one text (pure), after
  `PhotoTilt` has taken out the lean of a photo (pure).
- `ScreenshotRules`: file names, sizes, dates, what counts as a screenshot (pure). `SimilarScreenshots`: "3 similar" (pure).
- `ScreenshotTitles`: Gemma's title and details for a screenshot, kept in `notes.summary`; prompt in
  `ai/…/summary/ScreenshotNoteWriter.kt`.
- `ScreenshotWatch`: the background job for auto-import. `ScreenshotSettings`: its switch.
- UI: `NoteImageUi` (attached images on a note), `ScreenshotUi` (menu entries, thumbnail, full-screen zoom).
- Tables: `data/NoteImage.kt` (`note_images`), and on `notes`: `imageFile`, `imageHash`, `imageText`, `sourceApp`.
- Images in Ask: `ask/AskImages.kt` and `ai/…/ask/AskImage.kt`; see `docs/map/ask.md`.

## How an image arrives
1. It is copied into `files/screenshots-inbox/` under the SHA-256 of its bytes. The same picture twice is dropped here.
2. `processInbox` reads it, saves the note, and only then removes it from the inbox. So a crash loses nothing.
3. If Gemma is imported and Trace is on screen, a title and key details are written.

Attached images skip the inbox and are read while the note shows "Reading the image…".

## Rules you'd break by accident
- For attached images `note_images` is the truth. `notes.imageFile` and `imageText` only mirror it (first image, all texts),
  so older code and search keep working. Write through `NoteRepository` (`attachImage`, `removeImage`, `moveImage`).
- Text read from a picture is never mixed into what the user typed (the user asked for that).
- Images attached before database version 14 are moved into `note_images` each time the database opens, and after a
  restore. Not in the migration, because migrations here only add (625).
- Files are stored by name, never by path, so backups work on another phone. Files of deleted notes go at the next start.
- `Screenshots` reads one image at a time, for memory. Ask's image isn't under that lock.
- Side-by-side blocks are read row by row, so a bill keeps each item next to its price (372). Rows are joined by height, so a
  photo is straightened first, also when its rows fan out (970). Changing `OcrLayout` or `PhotoTilt` needs their tests, then
  the bill images (`scripts/make-ocr-test-images.py`) on the phone: the PC only knows made-up positions.
- "Similar" screenshots are only folded on Home, never hidden in search, never deleted (377).
- Auto-import is off by default.

## Weak spots
Handwriting is expected to be weak; Devanagari and blurred photos were never measured. Curled receipts and photos lying on
their side keep a wrong row order. Letting Gemma look at the picture was
worse than giving it perfect text (23 against 27 of 27, made-up images, on the PC) and slower (373). It could help with handwriting: idea "Look at the picture" button, needs the user's OK (374).

## Tests
`:app` `screenshots/*Test` (`OcrLayoutTest`, `PhotoTiltTest`, `ScreenshotRulesTest`, `InboxTest`, `SimilarScreenshotsTest`,
`AttachMessageTest`), `data/NoteImagesTest`, `ScreenshotNoteRepositoryTest`; `:ai` `ScreenshotNoteWriterTest`.

## Decisions
Screenshots and OCR 85–94, 106, 970 · one image per note, titles, similar, reading order 370–378 · several images 624–628 · images in
Ask 430–434.
