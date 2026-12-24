# 6. Never losing anything

*4 to 25 December 2026. About 7 minutes.*

## What we wanted

An app that remembers for you may be ugly or slow. It may not lose things. This chapter is about how that was planned from the first
day, and how it still went wrong in places nobody looked at.

## The database changes shape

The notes live in a database with tables and columns. When a feature needs a new column, the table changes, and the notes that
are already there must survive the change. Such a step is called a *migration*. Think of changing a Java class while
thousands of saved objects of the old class still have to load.

**The options:** the usual shortcut is one line that says "if the version doesn't fit, delete everything and start fresh". Many
tutorials use it. We ruled it out on the first day. Instead, every change comes with a migration, and the shape of every version is
kept in the project. (Decision 11)

Between 4 and 22 December the database went from version 1 to version 15. A test on the PC builds every old version, fills it with difficult
notes (emoji, Hindi, a very long one), upgrades it to the newest, and checks that every value is the same. (Decision 192)

Two rules came out of this. Only one chat at a time may change the database. And where possible a change only adds
something and leaves old tables alone. (Decisions 390 and 674)

## Backups

Android can back up apps to Google Drive. We switched that off, because of the privacy rule. So Trace needs its own backup.
(Decision 12)

**The puzzle:** a backup should be encrypted with your password. But a backup at two in the morning can't ask you for a password.
And if the password were stored on the phone, it would protect nothing.

**The answer** is a pair of keys. The phone keeps an open key that can only lock. The key that unlocks is itself locked with your
password. So the phone can make backups every night, but only you can open them. It's the same idea as HTTPS or SSH keys.
(Decision 38)

Other choices:

- **Restoring adds and never deletes.** Notes that are already there are skipped. The other way, replacing everything, would lose
  what you wrote since the backup. (Decision 41)
- **Seven nights are kept.** With only one, a backup made after an accident would overwrite the good one. (Decision 42)
- **Recordings and pictures are included.** The search numbers aren't, because they can be calculated again. (Decisions 91 and 104)

## The backup that stopped, and nobody knew

On 7 December at 02:32 the first nightly backup appeared. It was also the last one for a while.

It had been set up with a test folder. Then Claude put "delete the test folder" on your list. You did. The backup had nowhere
to write any more. It tried three times each night, noted the error in a line nobody looks at, and gave up.

We found it on 8 December and changed three things. A missing folder is now reported at once. There is a warning if
nothing has been saved for more than three days, for whatever reason. And the problem is shown in red. **The lesson:** a backup that
fails quietly is worse than none, because you rely on it. (Decisions 305, 306 and 317)

## The crash of 22 December

On the evening of 22 December many new versions were put on your phone, in "Trace dev", the copy you use every day: 11 installs
in 71 minutes. At 23:08 one of them was *older* than the data. It had been built from a branch that didn't know the newest database yet.
Trace crashed every time it started.

No notes were lost. That is thanks to the first decision in this chapter: the app refused to open what it didn't understand. With the
usual shortcut, it could have deleted everything at that moment.

What changed afterwards:

- **Android itself now refuses it.** Every app has a build number, and Android won't put a lower one over a higher one. Ours was always
  1. Now it is made from the database version (15 and 2 give 1502), and it's read from the code, so nobody can forget it. (Decision 820)
- **One script does the install.** It checks for calls and recordings, copies the database first, counts the notes before and after,
  and allows one install a day. (Decision 828)
- **A third app, "Trace test",** with made-up notes only. New versions go there first. (Decision 826)

## Reading the code with one question

After that evening one chat read the whole code with a single question: how can something you made disappear? It found nine
ways. Some of them:

| What could happen | What happens now |
|---|---|
| You tick a task in the widget while its note is open. Leaving the note removes the tick | The note takes over changes made elsewhere |
| "Transcribe again" fails, and the old transcript is gone | The old one stays until the new one is complete |
| The phone is full when a recording ends, and the audio is deleted later | The audio is kept and tried again |
| Saving a note fails, and the text is gone | The text comes back into the box |
| One tap on ✕ throws away ten minutes of recording | There is an Undo |

The worst one was rare. If the database file gets damaged, Android's own library deletes it and starts an empty one. Trace would then
have seen every recording as "belongs to no note" and deleted it. And after seven nights the good backups would have been
replaced by backups of nothing. Three sensible rules, together a disaster. Now the damaged file is kept, all cleaning up stops, and
Trace tells you. (Decisions 800 to 804 and 820 to 825)

**Why weren't these found earlier?** Each feature had been tested alone, and each one worked. The losses sat between two features, or in
the moment when something fails.

On 25 December two more were closed. An open note is saved one second after you stop typing. And a long transcription goes on where
it stopped, not from the beginning. (Decisions 850 and 860)

## Knowing what went wrong

Android's own log only keeps about three minutes. So since 10 December Trace writes its own small list of crashes and failures. It
never contains words from your notes, and it stays on the phone until it is copied to the PC over the cable. (Decisions 450 to 459)

## Still open

- **The real Trace is still on version 3 of the database,** from 5 December. The upgrade to 15 is tested on the PC, not done.
- **A damaged database** was only tried on the PC.
- **Encrypting the database itself** was approved by you on 9 December and hasn't been started. Today it's protected by Android and
  by the app lock.
