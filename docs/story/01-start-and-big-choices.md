# 1. The start and the big choices

*2 to 5 December 2026. About 6 minutes.*

## What we wanted

A "second brain" on your Pixel 9: a place for notes, voice notes, long conversations and screenshots, which you can
search and ask questions about later. The oldest trace of it in the project is a sketch of the screens dated 2 December. The
first code was saved on 4 December at 01:03 at night.

The name was decided by a coin toss. "Trace" won against "Lore". It is short, and "Save to Trace" fits in the small menu that
Android shows when you select text. (Decision 1)

## Choice 1: everything on the phone

**The options:** let a server or a PC at home do the heavy work, or do everything on the phone.

A server can run a far bigger AI model, so its answers would be better. But the app would hold recordings of private conversations and,
if you allow it, every message that arrives. We chose the phone, because privacy is the whole point. The price is real and shows
up in almost every later chapter: the AI model that answers your questions is small, and it makes mistakes that a big one
would not. The entry says when to look again: if the small model turns out too weak for daily use. (Decision 2)

## Choice 2: no internet permission at all

An Android app must declare in a file, the *manifest*, what it wants to do. If the permission INTERNET isn't in there,
Android itself blocks every connection.

**The options:** ask for internet "only for downloading models", or never ask. We never ask. A promise ("we don't send
anything") can be broken by one careless line of code, or by a library we include. A missing permission can't.

There is a trap. Libraries bring their own manifests, and Android's build tool merges them all into one. It's as if an npm
package could add permissions to your app without telling you. So the build has a rule that removes INTERNET whoever adds it,
and the finished app file is checked too. (Decisions 4 and 13)

**What it costs:** the AI models have to be copied over by USB cable and imported in the app. Together they take about 2.9 GB.

**Where Claude was too confident:** the first text said this rule also stops all usage statistics. A security review on 7 December
found that this isn't quite true. The Google library that reads text in images can hand usage statistics to another app on
the phone, Google Play services, and that one does have internet. According to Google they contain things like "this
feature ran, it took this long", not your text. On 8 December we saw such entries waiting on the phone, none sent. The
decision was corrected instead of quietly left wrong. (Decisions 4 and 205)

## Choice 3: Kotlin, not JavaScript

You know Java, JavaScript and some Python. So the natural question was: why not React Native, where you write JavaScript?

- **React Native** draws the screens from JavaScript. But most of Trace isn't screens. It is a recorder that keeps running
  with the screen off, AI models, access to notifications, and jobs at night. In React Native each of those needs a piece
  written in Kotlin anyway, plus a bridge to JavaScript. And its JavaScript engine doesn't run while the app is closed, which
  is exactly when those jobs work.
- **Java** works, but nearly all current Android examples are in Kotlin.
- **Flutter** was on the list too. The entry gives no reason of its own against it.
- **Kotlin** runs on the same kind of machine as Java and can call Java code. If you can read Java, you can guess most of it.

The screens use *Jetpack Compose*. If you have seen React, you know the idea: a function describes the screen for a given
state, and when the state changes, the screen is drawn again. (Decision 3)

An iPhone version was never really possible: iOS doesn't let an app read other apps' notifications. (Decision 3)

## Choice 4: a real database, hidden from other apps

Many note apps keep plain text files in a folder you can see. That is nice, because you can open them anywhere. But any app
with the "all files" permission can read them too. So Trace keeps everything in its own private storage, and you can export
your notes as a text file whenever you like. (Decision 5)

Inside is SQLite, a small database in a single file. On top sits *Room*, a library that checks every SQL query while the
app is being built. A typo in a query then fails on the PC, not in your hand. A second library, SQLDelight, was close. Room
won because its documentation is better, which matters when you are learning. (Decision 10)

## Choice 5: which phones

Trace needs Android 13 or newer. A common default is Android 8, which reaches more phones. But those old phones
couldn't run the AI models well anyway, and supporting them means writing some things twice. (Decision 9)

## Choice 6: two buttons instead of guessing the language

You speak English to the app and Hindi with people. The app could try to detect the language by itself. We chose two buttons:
"Note" and "Conversation". Guessing on mixed speech is unreliable, and you always know which one you are doing. (Decision 6)

This choice held up. Two days later we needed a third case, a meeting in English, and it became one more button, not a
detector. (Decisions 145 and 149)

## Choice 7: reading messages without spying on the screen

To catch requests from messages there were three ways:

| Way | What it could see |
|---|---|
| Reading notifications | messages that arrive |
| An "accessibility service" | everything on every screen |
| Our own keyboard | everything you type |

We took the first, the least invasive. Its known gap: Trace never sees the messages you send yourself. (Decision 8)

## What went wrong early

- **Decision numbers collided.** Several Claude chats worked at the same time and used the same numbers. They were renumbered on 5
  and 6 December. Since then each chat gets its own range. (More in [chapter 9](09-how-we-work.md).)
- **Two apps from the first night on.** Within the first ten minutes of code there was a "Trace" for real notes and a "Trace dev" for
  trying things. The reason was a fear, not an accident: a bad change to the database can wipe it. That fear was right, as
  [chapter 6](06-never-losing-anything.md) shows. (Decision 17)

## Still open

- **The key.** Every Android app is signed, and only the same key can update it. Trace's key exists only on this PC, as far as
  we know. If the PC dies, the real Trace can never be updated again. It should be copied somewhere else, together with its
  password. (Decision 18)
- **The real Trace is old.** It still runs the version of 5 December. You wanted the app to be usable day to day first.
- **The Play Store** is a "maybe someday". Nothing has been prepared for it yet.
