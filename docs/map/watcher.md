# Map: notification watcher ("Requests from messages")

Reads notifications of the messaging apps the user allowed, keeps the ones that ask for something ("kal call karna"), and
shows them once in the evening. Off by default. Everything stays in its own `inbox.db`, never in backups.

## Where things are (`app/…/watcher/`)
- `RequestListenerService`: Android hands it every notification except silent and ongoing ones (manifest). `WatchRules` (pure): keep it or not, what is stored, how
  long. `RequestDetector` (pure): points for request words in English, Hinglish and Hindi. Also used by "Task found".
- `InboxDatabase`: `requests` and `triage_examples` tables (version 2). `Watcher`: the shared object behind the screens.
- `EveningReview`: the daily notification, after sorting. `ReviewActivity`: the list; `HandledRequest`: a handled row with
  Undo. `RequestActions`: what the buttons and Undo do. `RequestTask` (pure): a task's words and day. `WatcherSettings`,
  `WatcherSettingsActivity`.
- **AI filter** (off by default): `AiFilter` (when it runs), `FilterRules` (pure), and in `ai/…/triage/`: `MessageTriage`
  (prompt, batches of 12, parsing), `Addressee` ("Ritu, can you…" is not for you).

## How a message goes through
1. `WatchRules.decide`: allowed app? a real message? new enough? not Trace's own?
2. Filter off: only messages `RequestDetector` counts as a request are stored.
   Filter on and Gemma imported: every message except adverts and OTPs is stored, because Gemma's gain is in what the
   rules miss. Chatter goes after 2 days, requests after 7 (or 3 or 14, in the settings).
3. The fixed "asked of someone else" check runs first, with or without Gemma (683).
4. Gemma sorts right before the evening reminder (on the charger or from 30 % battery, 4 minutes at most, then the reminder
   says how many are left: 840), while charging and idle, when the list is opened on the charger, or on "Sort now". Never
   while Trace records, transcribes, summarises or answers.
5. Make task, Done or Not for me, each with Undo while the list is open (841–843). "Not for me" and "For me" are kept as
   test examples inside `inbox.db`; with the filter off, "Not for me" only wipes the item.

## Common jobs
- **It misses a request or shows chatter:** the word lists in `RequestDetector` (`STRONG`, `HINGLISH_IMPERATIVE`, `REJECT`…), with
  a case in `RequestDetectorTest`, then the `triage` bench. "Task found" uses the same lists.
- **One more app:** `WatchRules.DEFAULT_APPS` **and** `<queries>` in the manifest, or it is read but has no off switch.
- **It picks the wrong day for a task:** the word lists in `RequestTask`, with a case in `RequestTaskTest`.
- **Wording of the AI filter:** `MessageTriage`, with `triage` before and after.

## Rules you'd break by accident
- Store only app, chat, sender, text (at most 500 letters), time, labels, and Gemma's reason and to-do. `resolve`
  wipes all words and names of a handled item at once: add any new text column there and in `restore` (Undo).
- WhatsApp posts the whole chat again with every message. The key (app + chat + sender + message time) prevents doubles.
- Watcher off deletes everything. Filter off deletes what was kept only for it; corrections stay. Keep it that way.
- Nothing becomes a task or a reminder by itself.
- `RequestStatus.SAVED` means "made into a task". Handled rows go after 2 days, so taps can't be counted later (844).
- The evening job must always end in the reminder: anything slow or risky goes inside `EveningReview.sortFirst`.
- Emoji go through `GemmaText` like every Gemma prompt.
- Any change to what is stored needs a new look at the privacy rules: `docs/map/app-and-privacy.md`.

## Numbers
On 165 made-up messages: rules plus the "someone else" check 98 % precision, 81 % recall (rules alone 88 % and
81 %); Gemma plus the check 90 % and 96 %. Without the user's name set, Gemma's
precision drops to 78 %. **Not yet tried on real messages.** Bench: `triage` in `docs/map/benches.md`.

## Tests
`:app` `watcher/*Test` (rules, detector, filter, reminder, buttons on a real database, `inbox.db` migration), `:ai` `triage/MessageTriageTest`, `AddresseeTest`.

## Decisions
Watcher 120–127 · privacy fixes 200–201 · AI filter 680–689 · sorted before the reminder, tasks, Undo 840–844. Design: `docs/design/watcher-ai-filter.md` (short, still true).
