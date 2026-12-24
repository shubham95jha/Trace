# Map: Home, the note screen, checklists, selection, sharing, capture, look

`MainActivity` shows two Compose screens: the list (`NotesScreen`) or one open note (`NoteEditorScreen`). `NotesRoute`
decides which, and connects them to `NotesViewModel`. Everything else is its own activity.

## Where things are (`app/…/ui/` unless noted)
| What | File |
|---|---|
| Home list, capture pill, floating toolbar, "+" menu, ⋮ menu | `NotesScreen` (1,250 lines: grep `NotesRoute`, `NotesTop`, `CaptureArea`, `HomeToolbar`, `CaptureMenu`) |
| State and actions (add, save, delete, undo, pin, select, export) | `NotesViewModel` |
| Card and compact row; the round tick while selecting | `NoteCards` |
| **What text a card or row shows**: title, preview, #tags | `NoteLabels` (pure: `cardText`, `rowText`, `conversationTitle`, `hashtags`) |
| Open note: reading, editing, title field | `NoteEditorScreen` (`ReadView`, `EditView`); its header words: `detail/DetailText` |
| Ticking several notes, pinned and day groups | `Selection`; sharing them: `SelectionShare` |
| Text handed to other apps | `ShareText` (pure), `Share` |
| Half-typed text; Undo and Redo while editing (806) | `Drafts`; `EditHistory` |
| Open note N from a reminder, a related note or a widget | `OpenNoteRequests`, `detail/RelatedNotes` (`OpenNoteRequest`) |
| Tick boxes | `app/…/checklist/`: `Checklist` (rules), `ListToChecklist`, `MakeChecklistBanner`; drawing: `ChecklistViews` |
| Cards above the list | `components/OnThisDayCard`, `components/TodayBanner`, `app/…/morning/MorningCard` |
| Shared look | `theme/`: `Theme`, `Colours`, `Expressive`; `components/HomeParts` |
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
- A checkbox is plain text: a line starting with "[ ] " or "[x] ". Toggle it with `Checklist.toggle`, then
  call `tickLog.boxTapped` and `tasks.noteTextChanged`, or the linked task and the tick time are missed (copy
  `setListLine` in `MorningCard`).
- **Nothing typed may be lost.** An open note saves itself when typing pauses (`OwnSaves`, 850), Trace leaves the screen
  or another note is asked for (320, 418); the capture and Correct boxes keep drafts (330–331). A new text box needs the same.
  A failed save must give the text back: `change(onFailed)` in `NotesViewModel`, `attempt` elsewhere (822).
- Delete is instant, with Undo (19, 336); a conversation's own page asks first and has no Undo. Undo must bring back everything tied to the note (`docs/map/data-and-backup.md`), and what was typed when the bin was pressed (804).
- An open note follows a tick made elsewhere, unless you typed something: `OpenNoteText` (800).
- Home and the note page write through `NoteRepository`, in the app scope, so closing a screen can't cancel them (23).
  Conversations and task ticks write notes through their own DAOs: a hook in `NoteRepository` misses those.
- **A title is worked out in five places.** Change a rule in all: `NoteLabels` (Home, search), `DetailText.title` (page,
  Related, reminders), `TimelineText.noteTitle`, `Morning.titleOf`, `AskTurns.sourceTitle` (Ask, widget).
- Read `searchQuery()` only inside the top bar, so typing doesn't redraw the list.
- Reuse the shared parts in `theme/Expressive.kt` and `components/HomeParts.kt`. New screen: `docs/map/app-and-privacy.md`.

## Look
Material 3 Expressive, wallpaper colours or "Trace ink" (610–619). Only things you touch bounce. Home: two-column cards or
a compact list (690–697). 

## Tests
`:app` `ui/*Test`: `NoteLabelsTest`, `CardTextTest`, `HomeSectionsTest`, `DayGroupsTest`, `SelectionRulesTest`,
`ShareTextTest`, `DraftsTest`, `ListScrollTest`, `OpenNoteTextTest`; `checklist/*Test`, `shortcuts/*Test`. No Compose UI tests:
check a screen on the phone (`docs/PHONE.md`).

## Decisions
Basics 19–25 · share 116, 210–214 · keep your place 230–235 · refresh 270–285, 300–304 · shortcuts and tile 308–309, 319 ·
saving and drafts 320, 328, 330–331, 800, 803–804, 806–807, 822 · checklists 332–334, 665, 678 · pin and select 335–339, 640–646 · widget, tile, lock-screen
note 410–418 · look 610–619 · titles 620–623 · cards 690–697.
