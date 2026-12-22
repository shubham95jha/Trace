# Home notes redesign: cards and list (22 Dec 2026)

**The ask:** "i dont like how notes are shown in main page… act as a professional designer, review the actual app
installed on my phone, then ask yourself how would google or apple or samsung would design this app".

**Decisions:** 690–697, all "(decided while you were away; review)". The user saw a mockup of both looks first and
said "i like the cards view".

## What the phone showed (Trace dev, 22 Dec 22:49, dark, wallpaper colours)

- **2 notes on the first screen.** The 44 sp title, the capture pill and two bright banners took more than half of
  it, and each note row was about 5 lines (2-line bold title, 2-line preview, meta line).
- **The same 40 dp icon block on every row.** 30 identical page icons in a column say nothing.
- **Doubled and broken words:** "#task" in the title and again in the meta line; "Note ·" on every row; long first
  lines cut at 80 characters with "…" and then continued in the preview ("…tonight …" / "22:40) · Trace dev…").
- **Lists flattened:** lines joined with " · ", so a todo list or a checklist became one run-on line.
- **The floating toolbar disappeared in dark mode:** its fill was the cards' own colour, so its icons floated over
  the note text under it.
- **An empty band above "Trace dev"** (the user noticed it): the large bar's icon row sits above the title.

## How Google, Apple and Samsung show notes

| App | Layout | What a note shows |
|---|---|---|
| Google Keep | staggered grid of cards (list optional) | the note itself: title, ~10 lines, checklists, picture on top, labels as chips |
| Apple Notes | grouped list by date (gallery optional) | bold title, then "time + first line" on one line, thumbnail at the end |
| Samsung Notes | grid of previews or list | a preview of the page, title, date |

All three offer both a grid and a list, and put the switch next to Search.

## What Trace does now

- **Cards (default):** a staggered grid, `StaggeredGridCells.Adaptive(168 dp)` (two columns on the Pixel, more on
  a wide screen). A card shows its picture, a chip with a recording's length, a bold title when there's a short
  first line (or your own title), then its own lines with line breaks, bullets as "•", boxes as ☐ / ☑ (ticked
  ones struck through), then the time and #tags as chips. 6 lines without a title, 4 under one, 3 for a
  conversation, 2 under a picture.
- **List:** one bold title line, then "time  #tags  start of the text" on one line; a small icon for recordings and
  screenshots, a 44 dp picture at the end. Search results always use the list, with two lines each and the matches
  marked.
- **Selecting:** a ring on every note, filled when ticked; a ticked card gets an outline.
- **Banners:** neutral fill, colour only in the badge, two lines at most.
- **Toolbar:** `surfaceContainerHighest`, one step above the cards.
- **Top bar:** the large title kept as it was (36 sp, date under it), moved up into the icons' row so the empty
  band above it is gone; it stays put while the notes scroll. Tried first and dropped: a one-row 72 / 88 dp bar
  with a smaller title (cramped) and the large bar 16 dp shorter (still the band).

## Code

- `ui/NoteCards.kt`: `NoteCard`, `NoteListRow`, `SelectCircle`, `fullBleed` (labels and banners reach past the
  grid's side padding so they line up as in the list).
- `ui/NoteLabels.kt`: `cardText`, `stripLeadingTags` (tested in `CardTextTest`).
- `ui/NotesScreen.kt`: `LazyVerticalStaggeredGrid` instead of `LazyColumn` (one column for the list, so the
  "keep your place" and scroll-to-top rules are unchanged), the switch in the top bar.
- `ui/theme/Colours.kt`: `LookSettings.noteLayout`, kept in the "look" preferences.

## Not done

- No per-note colours (Keep's): it would need a database column, and only one session may change the schema
  at a time.
- A note with several pictures shows only the first on its card (the count isn't in the `notes` row).
- Light mode, 200 % font size and TalkBack on the cards: still to check on the phone (decision 696).
