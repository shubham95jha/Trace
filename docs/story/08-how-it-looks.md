# 8. How it looks

*2 to 24 December 2026. About 4 minutes.*

## What we wanted

The first design was calm and flat. Three weeks later you wanted something "not boring". So the app has been redesigned
twice.

## The starting point

On 2 December, before any code, three phone screens were drawn as a web page: the home screen, a question with its answer, and a
conversation. You liked them. The colours were only placeholders.

Then for four days the app looked like a list with a text box at the bottom, because what it could do came first.

## First redesign: the drawing becomes real (8 December)

In one night, three chats worked at the same time, one per screen.

- **Home** got a box "What's on your mind?" on top, and one row per note with a small picture for its kind. (Decisions 271 and 273)
- **Notes open for reading,** and a tap on the text starts editing at that spot. Before, a note was one big text field, with no
  place for a title or related notes. (Decision 282)
- **Ask** became a chat with little cards for its sources. (Decision 290)

Working in parallel had a price. Each chat had made its own version of the same small parts: icons, dates, titles. A
fourth step was needed to bring them together. (Decisions 300 to 304)

And there was a mistake: in dark mode the text of the new Ask screen was black on nearly black. The colour is
inherited from the surface around it, a bit like CSS, and that surface was missing. It was fixed the same day.
(Decision 321)

## Second redesign: "like an app Google designed" (22 December)

You asked for something that isn't boring and looks as if Google had made it.

**The options:** invent our own style, or use Google's newest one, called *Material 3 Expressive*: big titles, bold shapes,
springy movement, and buttons that float over the content. We took Google's. That is what you had asked for. It was also already
part of the library Trace uses, so nothing had to be downloaded. (Decision 610)

One rule keeps it calm: **only things you touch may bounce.** Text and answers just fade in. If you switched off animations on your
phone, Trace respects that. (Decision 615)

**Colours:** by default they still come from your wallpaper. Our own colours, "Trace ink", are there as a choice in the settings. The entry
gives no reason for this order. In the first redesign the reason was that own colours lose the match with your wallpaper and need a
dark version tuned by hand. (Decisions 270 and 611)

**What had to go:** four buttons on the home screen disappeared behind one "+". Search, Ask, the general chat and People moved to a
floating bar at the bottom. Later that night Tasks took the place of the chat there, because you'd open tasks every day
and the chat rarely. (Decisions 616 and 666)

## The home screen, again, the same night

The new home screen lasted a few hours. You looked at it and didn't like how the notes were shown. You asked how Google, Apple
or Samsung would do it.

You were right, and the reasons were easy to count: only two notes fit on the first screen, every row had the same big icon, and
checklists were squashed into one line. Now notes are cards in two columns, each as tall as its content, and the card shows the
note itself: its lines, its picture, its boxes. With one tap you get a compact list instead. (Decisions 690 and 691)

**Why hadn't we seen it?** The drawings were made with short, tidy sample text. Your real notes are long lists. The review that led to the
cards looked at the real screen on your phone, with your real notes. That should have come first.

Two details from that night:

- **The title took three tries.** You wanted less empty space above it. We made it smaller, twice, and both felt cramped. Then you said
  it: keep it as it is, just move it up. That was the answer. (Decision 697)
- **The floating bar was invisible in dark mode.** It had exactly the same colour as the cards under it. (Decision 695)

## Small things that count more than style

- **Titles and several pictures per note,** as in Google Keep, since 22 December. (Decisions 620 and 624)
- **Undo and Redo while writing,** since 24 December, because you asked. One step back is a stretch of typing,
  not a single letter. (Decision 806)
- **Going back brings you back** to the same place in the list, since 7 December. (Decision 234)
- **Speed.** Until 24 December the copy you used every day was a slow development build. The same app, built like a finished one, opens in
  about 0.18 seconds instead of 0.55, and stutters far less when scrolling. That may be the biggest improvement in this
  chapter, and it has nothing to do with design. You have had it since 25 December. (Decision 829)

## Still open

- **The ⋮ menu has 17 entries,** and the settings are scattered in it. One settings screen is planned.
- Much of the new look was checked by looking at screens, not by using it for a week.
