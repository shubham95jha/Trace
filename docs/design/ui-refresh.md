# UI refresh (8 Dec 2026)

**Replaced by `new-look.md` on 22 Dec.** Kept only for history.

The user liked the mockup shown during planning on 2 Dec: `docs/design/ui-mockup-2026-12-02.html` (three phone
screens drawn in HTML; open it in a browser, colours there are placeholders). Trace's screens move toward it,
keeping every feature that exists today. Three chats work in parallel, one per area, on their own branches.

## The look (shared by all three areas)
- Calm and flat: Material 3 with Material You colours (Theme.kt), no hard-coded colours. Light and dark both.
- Surfaces with thin outlines (`outlineVariant`) and rounded corners (12–16 dp), little elevation.
- Small muted section labels above groups: "Recent", "Sources", "Summary", "Transcript", "Related".
- Every note kind has an icon: text, voice note, conversation, screenshot. Lists show the icon, a title (first line,
  or the conversation's title) and one meta line: kind · length · date (e.g. "Voice · 0:42 · 1 Dec") plus #tags.
- One accent banner for a highlight (e.g. "Today: 3 older notes related to …"); a warning-tinted banner for a
  found task.
- "Runs on this phone" with a lock icon wherever the AI answers (Ask), as reassurance.
- Text is English; note content may be Hindi, Devanagari or Roman. Big touch targets (48 dp).

## Areas and file owners
| Area | Mockup screen | Owns (only this chat edits these) |
|---|---|---|
| Home | 1: capture box, quick buttons, "Today" banner, Recent list | `MainActivity`, `ui/NotesScreen`, `ui/NotesViewModel`, `ui/SearchBar`, `ui/NoteLabels`, `ui/RelatedResults`, `ui/DateFormat`, `ui/theme/*`, new `ui/components/*` |
| Note screens | 3: title, meta, summary, transcript, related notes | `ui/NoteEditorScreen`, `conversation/ConversationActivity` (screen code only) |
| Ask | 2: question bubble, answer, source cards, input with mic at the bottom | `ask/*` |

New drawables start with the area's prefix (`ic_home_*`, `ic_detail_*`, `ic_ask_*`) so branches never clash;
duplicates are merged afterwards. No new libraries (a download needs the user's OK), no Room schema change.
