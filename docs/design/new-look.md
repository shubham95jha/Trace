# New look: Material 3 Expressive (22 Dec 2026)

**The ask (22 Dec):** "its time to update the look of the app, lets create something thats not boring, make it look
like an app google designed."

**Mockup:** open `docs/design/mockups/new-look.html` in a browser. It shows five screens in light and dark, and the
buttons at the top switch between four colour sources. All text in it is placeholder.

**Decisions:** 610–619, all "(decided while you were away; review)".

**Status: built on 22 Dec.** What came out differently is under "As built" in Decision 616. Since then the toolbar holds
Search, Ask, Tasks and People (Chat moved to ⋮), and Home shows cards (`home-notes-redesign.md`). Today's screens:
`docs/map/home-and-notes.md`.

## The idea in one paragraph

Google's own apps on Android 16 (Phone, Messages, Clock, Settings) moved to **Material 3 Expressive** in 2025. It
has four signatures:
- **Bold shapes.** Corners vary, and some icons sit in playful shapes such as scallops, clovers and bursts.
- **Big, heavy titles.**
- **Springy motion.** Things overshoot a little and settle.
- **Floating controls.** Instead of a bar glued to the bottom, a floating toolbar and a "+" button that opens
  into a menu.

Trace takes all four, with one rule to keep it calm enough for a notes app: **only things you touch bounce.** Text,
lists and streamed answers fade quietly, while buttons, rows and menus spring.

## Good news on dependencies: nothing to download

Trace already builds with Compose BOM `2026.12.00`, which pins **`androidx.compose.material3:material3:1.5.0`**. I
opened that exact file in the Gradle cache (`material3.aar`, 4.8 MB, already on this PC) and checked each piece:

| Piece | In 1.5.0? | Needs opt-in? |
|---|---|---|
| `MaterialExpressiveTheme` | yes | no (stable) |
| `MotionScheme.expressive()` / `.standard()` | yes | no |
| `HorizontalFloatingToolbar` (+ FAB variant, exit-on-scroll) | yes | no |
| `FloatingActionButtonMenu`, `ToggleFloatingActionButton` | yes | no |
| `ButtonGroup`, toggle buttons, split button, `ButtonDefaults.shapes()` (press morph) | yes | no |
| `LargeFlexibleTopAppBar`, `MediumFlexibleTopAppBar` | yes | no |
| Emphasized type (`titleLargeEmphasized`, `headlineMediumEmphasized`…) | yes | no |
| Expressive shape scale (`largeIncreased`, `extraLargeIncreased`, `extraExtraLarge`) | yes | no |
| `LoadingIndicator`, `ContainedLoadingIndicator` | yes | **yes**, `@ExperimentalMaterial3ExpressiveApi` |
| `MaterialShapes` (Cookie9Sided, Clover4Leaf, SoftBurst… 35 shapes) | yes | **yes** |
| `LinearWavyProgressIndicator`, `CircularWavyProgressIndicator` | yes | **yes** |

Shape morphing uses `androidx.graphics:graphics-shapes:1.0.1`. material3 already depends on it, and it is
already in the cache.

**Download list: none.** The three "opt-in" parts are marked experimental, meaning Google may still rename them.
Their calls are kept together in one file (`ui/theme/Expressive.kt`), so a future BOM upgrade means fixing one
file.

**Fonts: none bundled.** See decision 614. If the Pixel's built-in Google Sans Flex can't be reached, the fallback
is Roboto, the default. Bundling a font would be a separate download that I'd ask about first (Roboto Flex, about
1.7 MB, OFL licence). I don't recommend it.

## Colour (decision 611)

- **The wallpaper stays the default** (`dynamicLight/DarkColorScheme`, as today). Trace's minSdk is 33, so every
  phone it runs on has Material You.
- **New "Trace ink" palette**, chosen in Settings → Look → Colours: "From your wallpaper" or "Trace ink". The brief
  asked for a fallback with personality. Since a fallback would never show by itself on Android 12+, it becomes a
  choice instead. Ink has three parts:
  - **Indigo** primary, the colour of ink;
  - **Warm coral** tertiary, the colour of a highlighter, used for "Today" and other highlights;
  - **Slightly warm paper** neutrals, `#FBF8F4` instead of grey-white.

  The dark version uses soft indigo on near-black `#141316`. Click "Trace ink" in the mockup to see it.
- **Fewer outlines, more tone.** The 8 Dec look used thin outlines around cards. Expressive uses tonal fills
  instead: rows are `surfaceContainerLowest` on a `surface` background in light mode, and `surfaceContainer` in
  dark mode. This gives a "cards on paper" feel without borders.
- **Speaker colours stop being hard-coded.** Today, `ConversationActivity` has five fixed colours, the app's only
  `Color(0x…)`. Under the new rules:
  - "Me" uses `primaryContainer`;
  - speakers 1 and 2 use `tertiaryContainer` and `secondaryContainer`;
  - speakers 3–5 get light and dark tone pairs of three extra hues, made from the current fixed colours and toned
    so their contrast matches the scheme's containers.

  So speakers follow the wallpaper too, and in dark mode they are no longer bright text on black.

## Shapes (decisions 612, 613)

- **Expressive shape scale** in `TraceShapes`: 8 / 12 / 16 / 20 / 28 / 32 / 48 dp, from extraSmall to
  extraExtraLarge. Today it tops out at 24.
- **Press morph:** buttons become squarer when pressed (`ButtonDefaults.shapes()`), and a selected toggle becomes
  a full pill. List rows round off a little when pressed. You can try it in the mockup by holding down on any
  button.
- **Grouped lists, Android 16 style:** rows of one group (Today, Yesterday, Pinned) join into one card. Its outer
  corners are 24 dp and the inner ones 6 dp, with a 2 dp gap between rows. These replace today's dividers.
- **Each note kind gets a shape and colour** from `MaterialShapes`, so you can tell kinds apart without reading:

  | Kind | Shape | Colour role |
  |---|---|---|
  | Note | Square (soft) | secondaryContainer |
  | Voice note | Circle | tertiaryContainer |
  | Conversation | Clover4Leaf | primaryContainer |
  | Screenshot | Cookie4Sided | surfaceContainerHighest |
  | Ask / Trace's answers | SoftBurst | primaryContainer / tertiary |
  | Person | Cookie9Sided | per-person tone |

## Type (decision 614)

- **Bigger, bolder titles** with the emphasized styles:
  - the home title "Trace" is `displaySmallEmphasized` (about 44 sp, bold);
  - note and conversation titles are `headlineMediumEmphasized`;
  - section labels such as "Today" and "Related" are `labelLargeEmphasized` in `primary`.
- **Body text for reading is bigger:** notes and transcripts move from bodyMedium to `bodyLarge` with 1.5× line
  height. Lists keep their current sizes, so as many rows fit.
- **Font:** Pixel phones ship Google Sans as a system font (and Google Sans Flex on newer builds; not yet checked on
  this phone). Compose can ask for it by name
  (`DeviceFontFamilyName("google-sans-flex")`, then `"google-sans"`), and it falls back to Roboto if the phone
  doesn't share it. No file is bundled, so there is no licence question and no download. Whether the Pixel shares
  it with apps needs a phone check in phase 2. If it doesn't, Roboto at the bold weights still reads as "Google".

## Motion (decision 615)

- `MaterialExpressiveTheme(motionScheme = MotionScheme.expressive())`. Spatial movements use springs that
  overshoot slightly: the FAB menu, sheets, the toolbar showing and hiding, and button shape changes. Colour and
  opacity changes don't overshoot.
- **Calm rule:** nothing bounces unless you touched it. The following just fade:
  - the streamed Ask answer (a soft blinking caret while it streams, no bouncing words);
  - list updates;
  - banners appearing.
- **Respects "Remove animations"** in Android's accessibility settings. Compose already honours the system
  animator scale, and the morphing loading shape freezes to one shape.
- Today Trace has no animations apart from scroll-to-top. Every motion above is new.

## The parts, screen by screen (decisions 616–618)

Theme changes reach every screen through one function. `TraceTheme` is called from `lock/LockGate.kt`
(`setLockedContent`, used by 15 activities) and from the two capture activities. Today every top bar is a hand-made
`Row`, and there is no `Scaffold`, FAB or `Card`. So each screen below is a real rewrite of its chrome, not just a
colour change. Features and behaviour stay as they are.

### Home (`ui/NotesScreen.kt`, `ui/components/HomeParts.kt`, `TodayBanner`, `OnThisDayCard`)
- **Top:** a `LargeFlexibleTopAppBar` with the title "Trace" and a subtitle such as "Tuesday, 22 December · 3 new
  today". Search and ⋮ are on the right. The bar collapses to a normal one when you scroll.
- **Capture box stays,** restyled as a 60 dp pill (`surfaceContainerHigh`) with a filled mic button inside it. The
  "Save" button appears only once you've typed something.
- **The four quick buttons go.** Their jobs move to the **"+" FAB menu**: Text note, Voice note, Record
  conversation, Screenshot and Import audio. Its items are 56 dp pills that spring out, and "+" turns into ×.
- **Floating toolbar** at the bottom: Search, **Ask** (a labelled pill, because it's the main feature), Chat and
  People, with the "+" FAB beside it. It hides while you scroll down and comes back when you scroll up
  (`FloatingToolbarDefaults.exitAlwaysScrollBehavior`).
- **⋮ menu:** loses Ask, Chat and People, which move to the toolbar. Everything else stays, including the timeline
  entry being added in another session.
- **List:** rows are grouped by day (Pinned, Today, Yesterday, This week, Older). Each row has the kind shape icon,
  a semibold title, a 2-line preview and a meta line. A conversation being processed shows a small
  `LoadingIndicator` and a wavy progress line.
- **Banners:** "Today: N older notes related to…" becomes a `tertiaryContainer` card with 28 dp corners and a
  SoftBurst icon. "On this day" becomes a `secondaryContainer` card in the same style.
- **Selection mode** turns the floating toolbar into the selection actions (pin, delete, select all) instead of
  covering the top bar.
- **Search** opens as a full-screen `SearchBar`. The filter chips stay, with the type filter as a connected button
  group. Results show "Exact" and "Related" as two groups.

### A note (`ui/NoteEditorScreen.kt`, `ui/detail/*`)
- **Top bar** shows only back, pin, share and ⋮. Today it has seven icons. The rest move to the bottom.
- **Header:** kind shape and date, then a big emphasized title, then tag chips (`surfaceContainerHigh`, 10 dp
  corners).
- **Body** is `bodyLarge` with roomy line spacing. Checklist boxes become rounded, and a ticked box turns into a
  circle.
- **Related:** a sideways row of cards, replacing the divided list.
- **Bottom:**
  - a floating toolbar with **Ask this note**, Remind and Share, plus checklist and image while editing;
  - an **Edit** FAB, extended ("✎ Edit") at the top of the note and collapsed to ✎ once you scroll;
  - while editing, the FAB becomes ✓ Done.

### Conversation (`conversation/ConversationActivity.kt`)
- **Header:** a big title with a meta line ("42 min · 3 speakers").
- **Summary | Transcript** becomes a connected `ButtonGroup`, and the selected half turns into a pill. Today it's
  one long page. The toggle jumps to the section, so nothing is hidden.
- **Speaker chips:** a row of chips (Me, Speaker 1…), each with a Cookie9Sided avatar in its speaker colour.
  - Tapping a chip highlights that speaker's lines.
  - Each line's speaker label becomes a small tinted chip instead of coloured bold text.
  - Tapping the label still opens "Who said this?".
- **Lines:** each is a 20 dp rounded block, and the playing line gets `surfaceContainerHigh`.
- **Unsure words:** unchanged from decision 543 (a faint 2 dp underline in `onSurfaceVariant`; tapping one opens
  Correct). The look keeps it quiet on purpose.
- **Player bar:** a floating pill at the bottom.
  - The play button is a circle when paused and a rounded square while playing.
  - A `LinearWavyProgressIndicator` replaces the Slider. It waves while audio plays and is flat when paused. You
    can still drag it.
  - Then the time, a 1× speed chip and the ★ mark.
  - The correction banners and Undo bar stay just above it.
- **Recording screen** (`ConversationModeActivity`): a big, slowly morphing shape around the record time instead
  of the three linear bars. The level meter becomes a wavy line whose height follows the voice.
- **Dialogs** (Correct, Speaker…) keep their content. They pick up 28 dp corners and the new buttons.

### Ask (`ask/AskActivity.kt`, `ask/AskParts.kt`, `feedback/FeedbackUi.kt`)
- **Top bar:** "Ask your notes" with "🔒 Runs on this phone" under it.
- **Question:** a `primaryContainer` bubble with 24/24/6/24 corners.
- **While Trace reads:** a `ContainedLoadingIndicator` with "Reading 6 notes…" replaces the 16 dp spinner. The
  existing progress text stays.
- **Answer:** no bubble, so long answers read like text. A small SoftBurst "Trace" label sits above it. While the
  answer streams, a soft caret blinks at its end. Citations become small tonal number badges.
- **Sources:** cards with 20 dp corners, a number badge and the kind shape, in a sideways row when there are more
  than two.
- **👍 / 👎:** a connected toggle pair with icon buttons. The chosen one fills and becomes a pill. The "right
  answer" dialog is unchanged.
- **Follow-up suggestions:** chips.
- **Input:** a 64 dp pill (`surfaceContainerHigh`) with image, mic and send. The send button squares off when
  pressed and becomes Stop while answering. The listening state shows a wavy level line.

### General chat (`chat/ChatActivity.kt`)
- Same parts as Ask, without sources.
- "Thinking…" and "Loading Gemma…" get the loading indicator. Today they are text only.
- "New chat" becomes a tonal button in the top bar.

### People (`people/PeopleActivity.kt`)
- **The list** uses grouped rows with Cookie9Sided initials avatars.
- **A person's page:**
  - a big avatar shape and name (large flexible top bar);
  - "Rename" as a tonal button;
  - their notes as grouped rows;
  - "Looking…" gets the loading indicator.

### App lock (`lock/LockGate.kt`) and settings screens
- **Lock screen:** a large lock in a Cookie9Sided `primaryContainer` shape, "Trace is locked" in
  headlineMediumEmphasized, and a big 56 dp "Unlock" button.
  - **The logic is untouched:** `AppLock.applyWindowFlags` and FLAG_SECURE stay exactly as they are, and so does
    `setRecentsScreenshotEnabled`.
- **Settings-type screens** (Models, Backup, Lock, Watcher, My fixes, Error log) only get the shared parts: top
  bar, grouped rows, buttons and loading indicators. No layout redesign.

### Not in phase 2
- **The home-screen widget** uses RemoteViews, not Compose. It keeps its look for now, and the colours can follow
  later.
- **"Save to Trace" popup and the lock-screen note:** these get the theme automatically, and only their buttons
  change.

## Loading (decision 617)
- **When there's no percentage** (Ask reading, Gemma loading, People "Looking…", OCR), the wait shows the
  **`LoadingIndicator`**: a shape that morphs through seven forms while turning. This replaces all seven
  `CircularProgressIndicator`s.
- **When there is a percentage** (transcription, summary, model import, backup, playback), it shows a
  **`LinearWavyProgressIndicator`**, which replaces the nine `LinearProgressIndicator`s.
- Short waits under about 300 ms show nothing, so nothing flashes.

## Keeping what matters
- **App lock and FLAG_SECURE:** not touched. Only the lock screen's look changes.
- **Readable dark mode:** dark surfaces are near-black tones, not pure black (so OLED smearing doesn't show).
  - Body text is `onSurface` on `surface`: 16:1 in light mode and 14:1 in dark (measured on the Trace ink values).
  - The faint unsure-word underline keeps the contrast decision 543 chose.
  - Every text/background pair in the Trace ink palette measures at least 6:1, above the WCAG AA minimum of 4.5:1.
    The wallpaper palettes come from Google's own tone system, which is built for this.
- **Big tap targets:** every icon button is 48 dp, toolbar items 48 dp, FAB 64 dp, FAB-menu items 56 dp, and the
  capture box 60 dp.
- **Big text:** the large top bar collapses, and rows grow rather than cut text. Phase 2 checks every screen at
  200 % font size.
- **The keyboard-doesn't-learn wrapper** (`NoKeyboardLearning`, decision 260) stays inside `TraceTheme`.
- **Calm:**
  - there is one accent colour per screen at most;
  - bounces happen only under your finger;
  - the morphing shapes appear only while Trace is working, so a calm screen means "done".

## Phase 2 plan (after your OK)

One commit per step, each building and passing `./gradlew test assembleDebug assembleRelease`:
1. **Theme** (`ui/theme/`):
   - switch to `MaterialExpressiveTheme`;
   - add the expressive shape and type scales, `MotionScheme.expressive()`, the Trace ink palette with its
     setting, and the speaker tone pairs;
   - create `ui/theme/Expressive.kt`, the one place for the experimental opt-ins;
   - add shared parts: `KindShape`, `GroupedRows`, `TraceTopBar`, `TraceLoading`, `WavyProgress`.
2. **Home**, including search and the capture FAB menu.
3. **Note screen.**
4. **Conversation and recording screens.**
5. **Ask and General chat**, including ratings.
6. **People, lock screen and the settings screens.**
7. **Checks:** dark mode, 200 % font, reduced motion, TalkBack labels on the new FAB menu and toolbar, and a
   uiautomator dump of each screen on Trace dev (screenshots are black because of FLAG_SECURE).

Phase 2 changes no Room schema, no `:speech` code and no engine code. If a step breaks something, git can revert
it cleanly, since each screen is its own commit.

## Honest trade-offs
- **Moving the quick buttons into "+" adds one tap** for Voice note, Conversation and Screenshot (two taps
  instead of one).
  - I think it's worth it: the list gets a whole row back, and the mic in the capture box still gives one-tap voice
    notes.
  - The long-press shortcuts and the widget still give one-tap recording.
  - If you miss the buttons after a week, they can come back as a connected button group under the capture box.
- **Experimental APIs** (loading indicator, shapes, wavy progress) may change in a future Compose update. The risk
  is small and kept in one file.
- **More motion means more drawing.** A spring animation is cheap for a Pixel 9. The morphing indicator runs only
  while something is loading, so it costs nothing at rest.
- **The Trace ink palette is my taste** (indigo plus coral on warm paper). The wallpaper stays the default, so
  you'll only see ink if you pick it.
