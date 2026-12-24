# Map: Home, the note screen, checklists, selection, sharing, capture, look

`MainActivity` shows two Compose screens: the list (`NotesScreen`) or one open note (`NoteEditorScreen`). `NotesRoute`
decides which, and connects them to `NotesViewModel`. Everything else (Ask, conversations, Tasks…) is its own activity.

## Where things are (`app/…/ui/` unless noted)
| What | File |
|---|---|
| Home list, capture pill, floating toolbar, "+" menu, ⋮ menu | `NotesScreen` (1,250 lines: grep `NotesRoute`, `NotesTop`, `CaptureArea`, `HomeToolbar`, `CaptureMenu`) |
| State and actions (add, save, delete, undo, pin, select, export) | `NotesViewModel` |
| Card and compact row; the round tick while selecting | `NoteCards` |
| **What text a card or row shows**: title, preview, #tags | `NoteLabels` (pure: `cardText`, `rowText`, `conversationTitle`, `hashtags`) |
| Open note: reading, editing, title field | `NoteEditorScreen` (`ReadView`, `EditView`); its header words: `detail/DetailText` |
| Ticking several notes, pinned and day groups | `Selection`; sharing them: `SelectionShare` |
| Text handed to other apps ("Context: … Ask:") | `ShareText` (pure), `Share` |
| Half-typed text that must survive | `Drafts` |
| Open note N from a reminder, a related note or a widget | `OpenNoteRequests`, `detail/RelatedNotes` (`OpenNoteRequest`) |
| Tick boxes | `app/…/checklist/`: `Checklist` (rules), `ListToChecklist`, `MakeChecklistBanner`; drawing: `ChecklistViews` |
| Cards above the list | `components/OnThisDayCard`, `components/TodayBanner`, `app/…/morning/MorningCard` |
| Shared look: colours, shapes, top bars, back button | `theme/`: `Theme`, `Colours`, `Expressive`; `components/HomeParts` |
| "Save to Trace" popup, lock-screen note | `app/…/capture/` |
| Home-screen widget, Quick Settings tiles, shortcuts | `app/…/shortcuts/`, `res/xml/shortcuts.xml` |

## Common jobs
- **New ⋮ entry on Home:** write `XMenuItem(closeMenu)` in your feature's own package, add one line in `NotesRoute`'s
  `extraMenuItems`. Keep feature code out of `NotesScreen`.
- **New ⋮ entry on a note:** pass it in `extraItems` of `ReminderMenuButton` (called in `NoteEditorScreen`). Conversations
  have their own ⋮ menu, in `ConversationActivity`.
- **New action on ticked notes:** `SelectionActions` in `Selection` (four icons fit, the rest goes in its ⋮: 641), passed
  through `NotesRoute`; the work in `NotesViewModel`, like `pinSelected`.
- **New card above the list:** `ListTop` in `NotesScreen`; use `HighlightCard` from `theme/Expressive`.
- **New note kind or field on a card:** text goes in `NoteLabels` first (with a test), then `NoteCards`. Fill and outline:
  only `NoteCards` and `rowColour`.

## Rules you'd break by accident
- A checkbox is plain text: a line starting with "[ ] " or "[x] ". Toggle it only through `Checklist`. Tasks and the
  timeline's tick times hang on it.
- **Nothing typed may be lost.** An open note saves itself when Trace leaves the screen or another note is asked for
  (320, 418); the capture box and the Correct box keep drafts (330–331). A new text box needs the same.
- Delete is instant, with Undo (19, 336), except on a conversation's own page, which asks first and has no Undo. Undo must
  bring back everything tied to the note (`docs/map/data-and-backup.md`), and what was typed when the bin was pressed (804).
- An open note follows a tick made elsewhere, unless you typed something: `OpenNoteText` (800).
- Writes go through `NoteRepository` in the app scope, so closing a screen can't cancel them (23).
- Home, Related, timeline and search must call a note by the same title: use the functions in `NoteLabels`.
- Search text comes from a function (`searchQuery()`), read only inside the top bar, so typing doesn't redraw the list.
- Quick capture has no title field, on purpose (623).
- Reuse the shared bars, rows, shapes and loaders in `theme/Expressive.kt` and `components/HomeParts.kt`; don't write a
  second version in a feature.
- Every screen needs the app lock and `TraceTheme`: see `docs/map/app-and-privacy.md`.

## Look
Material 3 Expressive, wallpaper colours by default, "Trace ink" as a choice (610–619). Only things you touch bounce. Home is
a two-column card grid with a switch to a compact list (690–697). Mock-ups: `docs/design/mockups/`.

## Tests
`:app` `ui/*Test`: `NoteLabelsTest`, `CardTextTest`, `HomeSectionsTest`, `DayGroupsTest`, `SelectionRulesTest`,
`ShareTextTest`, `DraftsTest`, `ListScrollTest`, `OpenNoteTextTest`; `checklist/*Test`, `shortcuts/*Test`. There are no Compose UI tests: check
a screen with `uiautomator dump` on the phone (`docs/PHONE.md`).

## Decisions
Basics 19–25 · share 116, 210–214 · keep your place 230–235 · refresh 270–285, 300–304 · shortcuts and tile 308–309, 319 ·
saving and drafts 320, 328, 330–331, 800, 803–804 · checklists 332–334, 665, 678 · pin and select 335–339, 640–646 · widget, tile, lock-screen
note 410–418 · look 610–619 · titles 620–623 · cards 690–697.
