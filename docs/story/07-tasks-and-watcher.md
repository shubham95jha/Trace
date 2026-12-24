# 7. Tasks, reminders and the watcher

*6 to 25 December 2026. About 5 minutes.*

## What we wanted

Notes often contain things to do. So do messages: "please send me…", "call me tomorrow". Trace should catch them without becoming
one more thing that rings all day.

## The watcher: requests from messages

If you allow it, Trace sees the notifications of messaging apps you choose, and keeps those that ask you for something. In the
evening it shows one list. It does nothing by itself: no reply, no reminder. (Decision 120)

**Reading other people's words is delicate,** so the rules are strict. It's off until you turn it on. The messages are kept in a separate
database and are never in the backup. After seven days at most, what you didn't look at is deleted. When you have dealt
with a request, its text is wiped. (Decisions 124 and 126)

A security review found a hole in this on 7 December: the text was wiped, but the names of the sender and of the chat stayed for two more
days. Now they go at the same time. (Decision 200)

### Rules or AI?

**First version, 6 December: fixed rules with points.** "Send me" gives 2 points, "please" gives 1, "I'll send it" takes 2 away. Two
points make a request. It's like a spam filter from the old days. Gemma would understand more, but takes seconds and more than 2 GB
of memory. Starting that for every message made no sense. (Decisions 121 and 122)

**On 17 December you asked for the AI after all,** with a better idea: collect the messages and let Gemma read several at once. So we
measured both, with 165 made-up messages of which 57 were real requests:

| | Of those shown, really for you | Of the real ones, found |
|---|---|---|
| Rules | 88 % | 81 % |
| Rules + "is someone else meant?" | **98 %** | 81 % |
| Gemma | 80 % | 96 % |
| Gemma + "is someone else meant?" | 90 % | **96 %** |

The extra check is one simple rule. If a message in a group starts with another person's name, it isn't for you. Gemma had been
told exactly that and still got it wrong 8 times. A few lines of code did better than an instruction to an AI.

So the AI filter was built. It's off by default, because it has a price in privacy: it has to keep all messages from the
chosen apps for up to two days, not only the requests. (Decisions 680, 681 and 683)

**It then came too late.** To save battery, Gemma only sorted while the phone was charging. On the evening of 23 December, nine messages were
still unsorted when you would have looked. Since 25 December it sorts right before the evening reminder, on battery too if
there is at least 30 % left, and for four minutes at most. (Decision 840)

## Reminders that may be late

**The options:** an exact alarm, on time to the minute, or a job that Android runs when it suits. The exact alarm needs one more
permission. We took the second. It survives a restart, and it can be a few minutes late. For "call the plumber" that's fine. For
catching a train, use your clock. (Decision 310)

## Tasks: the long way

Tasks weren't planned as a thing of their own. They grew in steps:

1. **8 December:** a note can have a reminder. If a line looks like something to do, Trace offers one. (Decisions 310 to 314)
2. **9 December:** checklists. A line that starts with `[ ]` gets a box you can tap. It's still plain text, so search, sharing and
   export work without any change. (Decision 332)
3. **22 December, morning:** "What are my tasks for today?" went wrong in Ask. Gemma picked a conversation from another day. It
   can't know which list is the newest, or that `[x]` means done. So normal code answers this question now. (Decision 560)
4. **22 December, night:** you asked for tasks as their own thing. They got their own table, screen, widget and reminders.

**The options for step 4:**

- *Hidden codes inside the text line.* No new table, but the codes would appear when you share or export a note.
- *A task as a kind of note.* Easy, but then your notes list fills up with tasks.
- *A table of its own.* More work, clean everywhere. We took this one. (Decision 660)

**What we did not do:** turn all existing boxes into tasks. A shopping list isn't twenty tasks. A line becomes a task only when you
press "Make task". Then the line and the task are ticked together. (Decisions 662 and 663)

This connection caused a mistake. If the note was open while you ticked the task in the widget, leaving the note took the
tick away again. It was found by reading the code on 24 December, and fixed. (Decision 800)

## The morning card

From 5 am until noon, a card on top of the list shows what is due today. We could have let Gemma write a friendly sentence. We
didn't: loading it takes about half a minute, it could be wrong, and a list already says it all. (Decisions 700 and 701)

## The pattern

Reading over this chapter, the same choice comes back again and again. **If the answer is written down somewhere, code should fetch it.
AI is for understanding language, not for looking things up.** Rules first, AI only where measuring shows that it finds more.

## Still open

- **The watcher has never been checked with your real messages.** All numbers above come from made-up ones.
- **Repeating tasks** ("every Sunday") don't exist. (Decision 676)
- **Is it useful?** We'd like to know if at least half of what's shown "for you" becomes a task or a "Done". The app
  only keeps that information for two days, so nobody has counted yet. (Decision 844)
