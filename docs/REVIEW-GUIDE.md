# Review guide: decisions made while you were away

To give feedback, tell me the number and what you'd change (for example: "#68: make it 5 minutes").

This page covers only the decisions that change what you see or do each day. The full reasoning for each one
is in `docs/DECISIONS.md` (search for `## 68.` and so on). Technical decisions are listed at the end.

---

## Privacy and lock

### #68, #70: when Trace locks
- **What it does:** Trace asks for your fingerprint when it starts, and again when you come back after being away
  for 1 minute or more. You can change the timeout under ⋮ → App lock: Immediately, 30 s, 1 min, 5, 15 or 60 min.
- **Main alternative:** "Immediately", or a longer default such as 5 to 15 minutes.
- **Why this way:** "Immediately" would ask again after every file picker (export, backup, model import). A long
  default would show your notes to someone you hand the phone to a minute later.
- **Change it if…** it asks too often, or not often enough, in daily use.

### #69: "Save to Trace" works while locked
- **What it does:** when you share text into Trace, it saves without a fingerprint. The popup shows only the text
  you just shared and can't open other notes.
- **Main alternative:** ask for the fingerprint on every save.
- **Why this way:** the popup is meant to be instant. Someone holding your unlocked phone could add a note, but
  they couldn't read any.
- **Change it if…** the popup ever shows existing notes (for example "add to an existing note").

### #71: screenshots blocked by default
- **What it does:** Trace screens block screenshots, screen recording and casting (FLAG_SECURE). The setting is
  ⋮ → App lock → "Block screenshots". While the lock is on, Recents shows only the app icon, not your notes.
- **Main alternative:** always blocked with no setting, or allowed by default.
- **Why this way:** private by default, with one switch for when you want to screenshot a note.
- **Change it if…** you often screenshot notes to send them (Share, #116, may be enough).

## Requests from messages (notification watcher)

### #120, #123: the watcher, and which apps it watches
- **What it does:** this is off until you turn it on. Once on, Trace reads new message notifications and keeps
  only the ones that ask you for something, each with Save as note, Done or Dismiss. It never replies and never
  sets reminders for you. Watched by default: WhatsApp, WhatsApp Business, Google Messages and Samsung Messages.
  Group chats are off by default.
- **Main alternative:** a reminder for each request as it arrives, or watching group chats too.
- **Why this way:** you asked for one evening list. Group chats are full of requests meant for someone else.
- **Change it if…** the list is mostly noise or misses obvious requests, or you want groups only when your name
  is mentioned.

### #125: evening reminder at 21:00
- **What it does:** once a day, at 21:00 by default (you can change it), you get "N requests to review", but
  only if something is waiting. The notification shows no names or message text.
- **Main alternative:** exact alarms, which are punctual but need an extra permission.
- **Why this way:** it needs no new permission, and a few minutes late is fine for an evening list.
- **Change it if…** it often arrives much later than the time you chose.

### #126: requests are kept for 7 days and not backed up
- **What it does:** requests you haven't reviewed are deleted after 7 days (you can pick 3, 7 or 14). The list
  is never in backups. Turning the watcher off deletes the list at once.
- **Main alternative:** back the list up like notes.
- **Why this way:** these are other people's words, kept briefly on purpose. Anything you saved as a note is
  backed up anyway.
- **Change it if…** you leave requests for weeks and want them to survive a phone change.

## Sharing, screenshots, backups

### #116, #117: what Share sends
- **What it does:** Share opens Android's share sheet with plain text. Notes have a share icon in the editor.
  Conversations use ⋮ → Share, which sends a heading, the summary (if there is one) and the transcript as shown
  on screen. The text is cut at 200,000 characters, which is about 3 hours of talk.
- **Main alternative:** send a file, or add Claude- or ChatGPT-specific buttons.
- **Why this way:** Trace itself sends nothing (it still has no internet permission). Chat apps take text more
  easily than files.
- **Change it if…** you'd rather get a file, or always want Roman letters.

### #85: screenshot auto-import is off by default
- **What it does:** ⋮ → "Auto-import screenshots" is off until you turn it on. Once on, new screenshots are
  imported when Trace opens, and also by a background job. Older ones come in only through ⋮ → "Import images".
- **Main alternative:** import all old screenshots, or check only when Trace opens.
- **Why this way:** old screenshots could mean thousands of text scans you never wanted. The permission can see
  all your photos, so turning it on is your choice.
- **Change it if…** the background import turns out to be delayed for hours.

### #42: nightly backup at about 02:00, newest 7 kept
- **What it does:** ⋮ → Automatic backups → choose a folder. Every night from about 02:00 (when the battery isn't
  low), Trace writes an encrypted backup, checks it, and keeps the newest 7. Manual backups are never deleted.
- **Main alternative:** keep only one backup, or keep every backup.
- **Why this way:** a week of backups covers "deleted on Monday, noticed on Friday". A folder on the phone is
  lost with the phone, so copy backups off it now and then.
- **Change it if…** you want a notification when a backup fails (today failures show only in that dialog).

### #91, #104, #62, #70, #126: what's in and out of backups
- **What it does:** **in:** notes, voice recordings, screenshot images and conversation summaries. **Out:** search
  vectors and AI caches (rebuilt automatically), your voiceprint, lock settings, and the requests list.
- **Main alternative:** back up everything.
- **Why this way:** what's left out can be rebuilt, takes seconds to redo (re-enroll your voice), or is meant to
  be short-lived.
- **Change it if…** backups get too big (then add a "back up without images" switch, #91).

### #41: restore adds notes and never deletes
- **What it does:** a restore adds only the notes that aren't already in Trace. Nothing is deleted or overwritten.
- **Main alternative:** wipe Trace, then load the backup.
- **Why this way:** a restore can never lose a note. The cost: a note you edited after the backup comes back as
  a second, older copy that you can delete.
- **Change it if…** those duplicate copies become annoying.

## Conversations

### #74, #130, #131: speaker labels and "?"
- **What it does:** speakers who talk very little (under 20 s, or under 10% of the talk) are merged into the main
  speaker whose voice is closest, but only if the voices are at least 0.5 alike. Otherwise their lines show "?".
  One voice that got split in two is joined back when the two halves are at least 0.8 alike.
- **Main alternative:** label every minor speaker "?", or always merge them into the nearest speaker.
- **Why this way:** a wrong name is worse than "?".
- **Change it if…** "?" lines are mostly one known person (lower 0.5), or two similar voices show as one person
  (raise 0.8 towards 0.85).

### #62: "Me" from "Enroll my voice"
- **What it does:** you record 12 seconds once. Only a voiceprint is kept (the audio is deleted), and in each
  conversation the closest matching voice is labelled "Me".
- **Main alternative:** "Me" = whoever talks the most.
- **Why this way:** someone else often talks more than you.
- **Change it if…** "Me" is missed in noisy places (enroll where you usually record).

### #111, #114, #115: conversation summaries
- **What it does:** after transcribing, Gemma writes an **English** summary on the phone: one or two sentences,
  then up to 8 bullets with decisions, tasks, dates, amounts and names. It appears above the turns (marked as
  possibly wrong) and on the list card, and search can find it.
- **Main alternative:** write summaries only while the Ask screen is open, or replace the transcript on the card
  with the summary.
- **Why this way:** you get summaries without opening Ask, and search hits in the transcript stay visible.
- **Change it if…** you want summaries in Hindi or Hinglish (only one line of the prompt changes).

### #83, #84: punctuation, and "Show exact model text"
- **What it does:** Hindi transcripts are tidied by fixed rules: "।" at pauses, "?" only when clearly a question,
  digits for times and money ("10 बजे", "11:30", "₹350"). Other numbers stay as words. The model's exact words are
  kept, and ⋮ → "Show exact model text" shows them.
- **Main alternative:** a punctuation model (none found that runs offline for this).
- **Why this way:** a wrong digit changes the meaning, while a word only reads more slowly. Search finds the
  tidied form, so search "11:30", not "gyarah".
- **Change it if…** "?" shows up on statements, or you miss finding numbers by their Hindi word.

## Search and Ask

### #99: "Related" results in search
- **What it does:** once the search model is imported, search shows your keyword matches plus up to 30 notes
  that are close in meaning, ranked together.
- **Main alternative:** keyword search only.
- **Why this way:** in tests, search by meaning found the right note in the top 5 for 15 of 15 questions, and
  keyword search alone for 11 of 15.
- **Change it if…** the related results are noisy on your real notes (the cut-off can be tuned).

### #54, #101, #102, #111: how Ask behaves, and its memory use
- **What it does:** Ask answers only from up to 6 of your notes, with [n] links you can tap to open the note.
  Each question starts fresh, with no chat history, and answers are never saved. Gemma loads when Ask opens and
  closes when you leave (unless a summary is being written). It uses about 2.3 GB of RAM on the GPU, or about
  1.45 GB on the CPU.
- **Main alternative:** let it answer from its own knowledge, or keep a chat history.
- **Why this way:** a small model is good at reading and poor at remembering. A long history makes prompts
  bigger, and old answers leak in.
- **Change it if…** you want follow-up questions, or Android closes Trace while Ask and transcription both run.

### #100: model import
- **What it does:** the "Models" screen imports speech and AI models from files you pick, checks each one's size
  and fingerprint (SHA-256) while copying, and shows progress with a Cancel button. Trace never downloads models.
- **Main alternative:** allow a model whose fingerprint isn't known, after a warning.
- **Why this way:** a wrong or tampered file can't sneak in. A newer model version comes with a catalog update.
- **Change it if…** you want to try new model versions before Trace knows about them.

---

## Technical decisions you can skim

- **Voice notes and recording files:** 30, 32, 33, 34, 36, 81
- **Conversation mode and speech pipeline:** 57, 59, 60, 63, 64, 65, 66, 132, 133, 134
- **Google's recognizer study:** 75, 76, 77, 78, 79
- **Backup format and password:** 38, 39, 43
- **Lock internals:** 67, 72
- **Search and Ask internals:** 44, 45, 46, 48, 49, 50, 51, 52, 53, 55, 56, 96, 97, 98, 103, 105, 119
- **Summary internals:** 112, 113, 118
- **Screenshots and text scanning (OCR):** 86, 87, 89, 90, 92, 93, 106
- **Watcher internals:** 121, 122, 124
- **Database versions:** 31, 58, 88, 110
- **Build, libraries, tests, small fixes:** 35, 37, 40, 47, 61, 80, 82, 94, 95
