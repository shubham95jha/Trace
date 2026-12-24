# 5. Finding things: by word and by meaning

*5 to 25 December 2026. About 5 minutes.*

## What we wanted

You write "doodh" in one note, a screenshot contains "दूध", and later you search for "milk". All three should come together. That
needs two kinds of search.

## Search by word

**The options:** a simple text search that looks through every note each time, or a *full-text index*, a prepared list of all
words, like the index at the back of a book.

We took the simple one. An index is faster, but only matters with something like ten thousand notes, and it's one more thing
that can get out of step. You had fewer than a hundred. The entry says when to change it: if a search takes longer than about a
tenth of a second. (Decisions 44 and 46)

**Your spelling isn't fixed, and that's fine.** Hindi in Roman letters has no official spelling: "tamatar", "tamaatar", "tamatr".
And a transcript may contain "टमाटर". So Trace makes a simplified key of every word, for notes and for your search: Devanagari
becomes Roman, "ee" becomes "i", "oo" becomes "u", "w" becomes "v", and double letters become single. Then it compares the keys.
It's like comparing with `toLowerCase()`, only with more rules. "bank" now finds "बैंक". (Decision 150)

The other way was to count how many letters differ. We didn't take it, because short words are too close to each other: "kal"
(tomorrow) and "kam" (less) differ by one letter. (Decision 150)

## Search by meaning

A second, small AI model turns every piece of text into 768 numbers, called a *vector*. Texts with similar meaning get similar
numbers, in any language. Searching means comparing the numbers of your question with those of every note.

**Choosing the model.** We took EmbeddingGemma 2, mostly because it runs in the same library as Gemma: one engine instead of
two. For none of the candidates did we find published results for Hindi in Roman letters. So we tested: with 26 made-up notes
and 15 searches in three languages and scripts, the right note was among the first five every time. Search by word alone managed 11.
(Decisions 48 and 99)

**Where to store the numbers.** The plan was to put them in the main database. We changed our mind before building it: they now live in a
second database file. They can always be calculated again, so they don't have to be in the backup, and if something is wrong
with the file, we delete it and rebuild it. (Decisions 50 and 97)

**No special vector database.** Comparing with ten thousand pieces is a loop over an array, and we calculated that it takes a few
milliseconds. That's an estimate, made before building. (Decision 50)

## Mixing the two, and the first complaint

The two lists were merged, so that a note high up in either list came out high. This is a well-known recipe. (Decision 52)

On the phone it looked silly. A search for "doctor" showed a note with "documentation" first. A search for "bank" showed the
right screenshot in ninth place. There were three causes:

1. **Very short notes are similar to everything.** With two or three words there is too little meaning, so they land in the middle
   and score fairly high against any search.
2. **The limit was relative.** Trace kept everything close to the best result, and the best result was one of those short
   notes.
3. **Long texts are watered down.** One word in a long screenshot hardly changes its numbers.

**What we did** on 6 December: notes that contain your words always come first. Notes found only by meaning stand below, under the
heading "Related". You approved this one yourself. And very short notes need a much higher score. The third cause was left
alone at first; the simplified spelling keys then solved it for "bank". (Decisions 135 to 137 and 150)

**The lesson:** an exact match is what you typed. It should never lose to a guess.

**Where our plan was wrong:** it said to hide results below a similarity of 0.3. In reality, notes that had nothing to do with
the search already scored 0.55 to 0.73, and good ones 0.67 to 0.85. The two ranges overlap. So the limit of 0.3 did nothing at
all, and no single limit can be right. (Decision 99)

## Slow typing

On 8 December you found the search box slow. Each letter went the long way through the app before it appeared, and the whole screen
was drawn again for each one. Now the letter appears at once, and the search waits until you pause for a quarter of a second and
then runs in the background. In JavaScript you'd call that *debouncing*. (Decision 322)

## Filters, and asking about the results

Since 10 December you can narrow a search to a kind of note, a date or a language. And "Ask about these" sends exactly the
notes on the screen to Gemma. That second one is stronger than it looks: in our tests, giving Gemma only the right notes fixed
answers that nothing else fixed. (Decisions 460, 465 and 491)

## How good is it now?

On 23 December we built a bigger test: 59 made-up notes, voice notes, tasks and pictures, hidden among 150 more, and 93
searches. The right one was among the first three in 86 of 93.

Most of the misses had one simple cause: tasks and reminders weren't searched at all. After adding them it was 91 of 93. That is
a good example of why testing is worth it. We could have spent days on clever ranking, and the real problem was a list
nobody had connected. (Decisions 711, 712, 718 and 737)

## Opening the right place

Until 25 December a result opened the note at the top, and in a conversation of 42 minutes you had to look for the words
yourself. Now it opens at the line that was found, and Back returns to your results. (Decisions 851 to 854)

## Still open

- **The line-exact opening is new** and still has to be checked on the phone.
- **The test notes are made up.** Your own notes are messier.
- **Photos without text** can't be found by what they show.
