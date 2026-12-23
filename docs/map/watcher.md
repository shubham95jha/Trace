# Map: notification watcher ("Requests from messages")

Reads notifications of the messaging apps the user allowed, keeps the ones that ask for something ("kal call karna"), and
shows them once in the evening. Off by default. Everything stays in its own `inbox.db`, never in backups.

## Where things are (`app/…/watcher/`)
- `RequestListenerService`: Android hands it every notification. `WatchRules` (pure): keep it or not, what is stored, how
  long. `RequestDetector` (pure): points for request words in English, Hinglish and Hindi. Also used by "Task found".
- `InboxDatabase`: `requests` and `triage_examples` tables (version 2). `Watcher`: the shared object behind the screens.
- `EveningReview`: the daily notification. `ReviewActivity`: the list. `WatcherSettings`, `WatcherSettingsActivity`.
- **AI filter** (off by default): `AiFilter` (when it runs), `FilterRules` (pure), and in `ai/…/triage/`: `MessageTriage`
  (prompt, batches of 12, parsing), `Addressee` ("Ritu, can you…" is not for you).

## How a message goes through
1. `WatchRules.decide`: allowed app? a real message? new enough? not Trace's own?
2. Filter off: only messages `RequestDetector` counts as a request are stored.
   Filter on: every message from the allowed apps is stored for up to 2 days, because Gemma's gain is in what the rules miss.
3. The fixed "asked of someone else" check runs first, with or without Gemma (683).
4. Gemma sorts only while charging and idle, when the list is opened on the charger, or on "Sort now". Never while Trace
   records, transcribes, summarises or answers.
5. The user saves an item as a note, or marks it done, dismissed, "For me" or "Not for me". Corrections are kept as test
   examples inside `inbox.db`.

## Common jobs
- **It misses a request or shows chatter:** the word lists in `RequestDetector` (`STRONG`, `HINGLISH_IMPERATIVE`, `REJECT`…), with
  a case in `RequestDetectorTest`, then the `triage` bench. "Task found" uses the same lists.
- **One more app:** `WatchRules.DEFAULT_APPS`. The settings also list every app it has seen.
- **Wording of the AI filter:** `MessageTriage`, with `triage` before and after.

## Rules you'd break by accident
- Store only app, chat, sender, text (at most 500 letters), time and label. Handled items lose their text at once.
- WhatsApp posts the whole chat again with every message. The key (app + chat + sender + message time) prevents doubles.
- Turning the watcher or the filter off deletes what it kept. Keep it that way.
- Nothing becomes a task or a reminder by itself.
- Emoji go through `GemmaText` like every Gemma prompt.
- Any change to what is stored needs a new look at the privacy rules: `docs/map/app-and-privacy.md`.

## Numbers
On 165 made-up messages: rules 98 % precision, 81 % recall; with Gemma 90 % and 96 %. Without the user's name set, Gemma's
precision drops to 78 %. **Not yet tried on real messages.** Bench: `triage` in `docs/map/benches.md`.

## Tests
`:app` `watcher/*Test` (rules, detector, filter, `inbox.db` migration), `:ai` `triage/MessageTriageTest`, `AddresseeTest`.

## Decisions
Watcher 120–127 · privacy fixes 200–201 · AI filter 680–689. Design: `docs/design/watcher-ai-filter.md` (short, still true).
