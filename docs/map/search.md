# Map: search (keywords + meaning)

Two searches run together. Keywords are matched in memory. Meaning uses EmbeddingGemma 2 and vectors kept in a separate
`vectors.db`. Without the model, search still works on keywords alone.

## Where things are
- `app/…/search/`: `KeywordSearch` (splits the query into words; match positions), `NoteMatcher` (every word must be
  found), `LooseRoman` (tamatar = tamaatar = टमाटर), `SearchFilter` (type, date, language), `SearchFlow` (waits for a
  pause in typing, cancels the older search), `TaskMatcher` (the "Tasks" group).
- `app/…/ai/HybridSearch.kt`: joins keyword and meaning results for the notes screen; `SearchSteps` in it decides when.
- `ai/…/`: `Embedder` (text → vector), `Chunker` (about 200 tokens per piece), `NoteIndexer` (keeps vectors in step
  with the notes), `VectorIndex` (all vectors in memory, brute force), `SearchTiers` and `Rrf` (both in
  `VectorIndex.kt`), `SearchTuning` (thresholds, each with its reason), `db/VectorDatabase`.
- UI in `app/…/ui/`: `SearchBar`, `SearchFilterChips`, `SearchHighlight`, `RelatedResults`, `TaskResults`. State:
  `NotesViewModel` (`setSearchQuery`, `changeFilter`).
- "Related" under an open note: `ui/detail/RelatedNotes.kt`. "Today" and "On this day" cards: `ui/components/`.
- Ask picks its notes with `AskRetrieval`, not with `HybridSearch` (decision 138): see `docs/map/ask.md`.

## How a search runs
1. `SearchFlow.words`: the box shows each letter at once; the search starts after a short pause, off the main thread.
2. `SearchFilter.check` picks the notes, then `NoteMatcher.search` looks for every word in their text, title, text in
   images and summary (`NoteMatcher.searchedText`). Meaning reads the same parts from `Note.searchableText`.
3. `HybridSearch.search`: embeds the query and takes the nearest pieces (up to 30, or 4× that with a filter on).
4. `SearchTiers`: **every keyword match first**, ordered by RRF. Notes found only by meaning go under "Related".
5. `SearchSteps`: if meaning takes over 200 ms, word matches show alone and keep their places; "Related" comes below.
   If the search model fails, search and Ask go on with words (`QuestionVector`).

What counts as related: similarity at least 0.60 and within 0.10 of the best hit. Pieces of 24 letters or fewer need
0.75, because very short texts look similar to almost everything.

## Indexing
`NoteIndexer.sync` gets the whole notes list on every change and works out what is new, changed or gone. It waits while Gemma answers or summarises.

## Common jobs
- **New filter chip:** a field in `SearchFilter` (used in `active`, and in `matches` above the date check, which can return
  early), a chip in `SearchFilterChips`, a case in `SearchFilterTest`. The list and `HybridSearch` get it through `check`. Kinds combine with "or",
  different fields with "and". The "Tasks" group is hidden while any filter is on: chips are about notes. The timeline
  uses the date part of `SearchFilter` for its own chips. **Trap:** `NotesRoute` finds the open note in the filtered list, so
  if an open note stops matching (unpinned, say), its editor closes and unsaved typing can be lost.
- **Search one more text field:** in `NoteMatcher.searchedText` **and** `Note.textWithImage` (Ask reads that too), and in the
  copies in `CaptureTestBench` and `AskTestBench`. Only notes that have the field are embedded again.
- **What counts as related:** `SearchTuning`, which Ask uses too: `capturesearch` and `asktest` before and after. Under a
  note: `RelatedNotes.FLOOR`. "Today" card: `TODAY_FLOOR` in `NotesViewModel`.

## Don't break
- `AiServices.allNotes` is `null` until the notes are loaded. Passing an empty list instead would delete every vector.
- `vectors.db` can always be deleted and rebuilt, and isn't backed up. Never put anything in it that can't be recomputed.
- Only a new model file or changed note text embeds a note again. After a change to `Chunker` or a prompt prefix, old notes
  silently keep their old vectors until `vectors.db` is deleted.
- Exact matches always come before "Related" (135).
- `NoteRepository.search` (SQL LIKE) is the older path. It can't match loosely.
- Searches don't take `NativeModels.heavy`: typing never waits for Gemma.
- Ask splits words on `[^\p{L}\p{M}\p{N}]+`, the search box only at spaces (44). Never use `\W`: it cuts Hindi words.

## Tests and measuring
`:app`: `KeywordSearchTest`, `LooseRomanTest`, `SearchFilterTest`, `SearchFlowTest`, `SearchStepsTest`, `TaskMatcherTest`. `:ai`:
`ChunkerTest`, `VectorIndexTest`, `RrfTest`, `SearchQuietingTest`. PC bench: `captureindex` and `capturesearch`
(`docs/map/benches.md`). Right note in the top 3: 91 of 93.

## Dead ends
Full-text search tables (46), a stored romanized column (151), one fixed similarity floor (99:
related and unrelated overlap).

## Decisions
Keywords 44–47, 150–154 · meaning 48–52, 95–99, 104, 135–139 · screen 105, 322–323 · words at once 893 · filters 460–463 · Tasks group 736 ·
related notes 283. Design: `docs/design/semantic-search.md` ("Built" part only).
