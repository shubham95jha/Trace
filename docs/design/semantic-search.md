# Semantic search: design (proposed, 2026-12-05)

Status: **built on 2026-12-06** (session AI, decisions #100–#109), with the changes listed in "What changed
while building" below. The original proposal follows unchanged after that section; where it and the
"built" section disagree, the built section wins.

## Built: what changed while building, and what was measured (2026-12-06)

Measured on the Pixel 9 (Tensor G4, Android 17) with the separate `:ai-bench` app
(`app.trace.aibench`), synthetic notes in `ai-bench/.../BenchData.kt` (26 notes: English, Devanagari Hindi,
Roman Hinglish, one conversation, one long note, one prompt-injection note; never the user's notes),
run as a foreground service with the screen off or showing another app. **[measured]** = these runs;
everything else keeps its old mark.

### Embedding speed and memory [measured]
| | CPU (chosen) | GPU |
|---|---|---|
| Model load | **1.46 s** | 4.7 s |
| Short note (~8–25 tokens) | **~120 ms** | ~105 ms |
| ~140-token note | **~290 ms** | ~175 ms |
| Indexing the 26 notes (26 chunks) | 3.3 s (128 ms/chunk) | 2.8 s |
| Memory (PSS) with the model loaded | **~410–450 MB** | **~2,100 MB** |

The GPU saves ~15 ms per short note but costs 3 s more to load and five times the memory, so the
embedder runs on the CPU (decision 104). The design's estimate (0.1–0.3 s per short note) held; the S26 Ultra's
published 27 ms is 4x faster than the Pixel 9 here. Thermal status stayed 0 (none) throughout.
Rough first-index time: 1,000 short notes ≈ 2–3 minutes.

### Search speed [measured]
Brute force over random 768-number vectors: 1,000 chunks ~11 ms, 10,000 ~32 ms, 50,000 ~131 ms. Slower than the
"under 10 ms" arithmetic (plain Kotlin, no SIMD), still far below the ~120 ms it takes to embed the query.

### Quality on the synthetic set [measured]
Top-5 hit rate over 15 queries: **vector 15/15, keyword 11/15, hybrid (RRF) 15/15**. Cross-language works:
"doctor appointment" finds the Hinglish note "Kal Dr. Mehta ke paas jaana hai" first (cos 0.80); the Devanagari
query "डॉक्टर के पास कब जाना है" finds the same note first (0.81); "mom's birthday" finds the Devanagari
"मम्मी का जन्मदिन" note (0.85); "bijli bill" finds both the English and the Hindi electricity notes.
26 notes is far too small to call this a quality result; it shows the pipeline works across scripts. The
real test is QA with the user's own notes (`AI-phone-checklist.md`).

### Similarity scores are bunched together [measured] → the floor changed (decision 104)
EmbeddingGemma 2's cosine scores sit in a narrow band: every note scores 0.55–0.73 against an unrelated query,
relevant notes 0.67–0.85. A nonsense query ("qwxz blorft zzkj") still had a top hit of 0.73, and one relevant
note ("who owes me money" → the Hinglish loan note) scored only 0.67. **No fixed floor separates them**, so the
design's 0.3 floor does nothing. Built instead: floor **0.60** (drops only the clearly unrelated) plus a
**relative window**: keep vector hits within **0.10** of the best one. In the notes screen this mainly limits
how many "related" notes are added; for Ask, the gate on "nothing relevant" can no longer rely on scores, so the
model's fixed "I couldn't find that in your notes" sentence carries that weight (measured in ask.md).

### Other changes from the proposal
- **Vectors live in their own database, `vectors.db`** (decision 102), not a `chunks` table in trace.db: another
  session owns trace.db's schema (v5), and vectors are a rebuildable cache. Same columns as §7, except the
  "note version" is a **64-bit fingerprint of the note's text** instead of `editedAt ?: createdAt`, because a
  voice note's transcript arriving changes the text but not `editedAt`. No foreign key (different database): the
  indexer removes rows of deleted notes itself. **Not in Trace's backup**: after a restore it is rebuilt.
- **When embeddings are computed** (decision 103): not by hooking each save path. The app watches the notes list
  (Room re-emits it after every write) and the indexer diffs it against vectors.db: new, edited, transcribed,
  restored or un-deleted notes get embedded, deleted ones removed, newest first. No WorkManager.
- **Chunker** as proposed (~200 tokens, sentence ends incl. `।` `॥`, one sentence of overlap, long run-on
  transcripts cut between words). Voice notes don't use the speech detector's pieces (the transcript has no
  timing left in it); sentence ends are good enough.
- The model file is `embeddinggemma-2-text-270m.litertlm` from `litert-community/embeddinggemma-2-text-270m-litert-lm`
  (164,626,432 bytes, SHA-256 `2d079ee2…ab286fb`), Apache 2.0. There is a `_Google_Tensor_G5` variant but none
  for the Pixel 9's G4, so the generic file is used.
- Output size: the full 768 numbers are stored (LiteRT-LM's `EmbeddingOptions(outputSize)` could cut them;
  not needed at this scale).


## What it is, in one paragraph

Keyword search (being built now) finds notes that contain the words you typed. Semantic search finds
notes that *mean* the same thing, even with different words or a different language: searching
"doctor appointment" should find "kal Dr. Mehta ke paas jaana hai". It works like this: a small
**embedding model** turns any text into a list of numbers (a *vector*, e.g. 768 numbers) so that texts
with similar meaning get vectors that point in similar directions. We store one vector per note (or per
piece of a long note). At search time we turn the query into a vector and pick the stored vectors that
point most nearly the same way (*cosine similarity*: a number from −1 to 1). The same machinery is the
"find relevant notes" half of Ask (`ask.md`).

## How to read the evidence marks

- **[verified]** = read on the linked page on 2026-12-05.
- **[estimate]** = my reasoning or extrapolation; must be measured on the Pixel 9.
- No Pixel 9 / Tensor G4 numbers were published for any model below. Every phone number in the sources is
  from other phones (Samsung S25/S26 Ultra, Pixel 11 Pro). Tensor G4 is slower than those, so all speeds
  here are estimates until measured.

---

## 1. Which embedding model

### Options

| | EmbeddingGemma 2, text-only | EmbeddingGemma (v1) 300M | Granite Embedding 97M multilingual R2 | Qwen3-Embedding-0.6B |
|---|---|---|---|---|
| Released | 6 Oct 2026 [verified, blog2] | 4 Sep 2025 [verified, blog1] | 29 Apr 2026 [verified, granite] | 2025 |
| Size of the phone file | **165 MB** (text-only 270M variant; the full multimodal 740M is 485 MB) [verified, ltc2] | 179–196 MB `.tflite` [verified, ltc1] | ~100 MB+ ONNX [estimate] | ~600 MB+ [estimate] |
| Vector size | 768, cut to 512/256/128 (Matryoshka) [verified, ltc2] | 768 → 512/256/128 [verified, hf1] | 384 [verified, granite] | up to 1024, 32–1024 [verified, qwen] |
| Max input | 8,192 tokens (signatures 128…8192) [verified, ltc2] | 2,048 tokens [verified, hf1] | 32,768 [verified, granite] | 32k [verified, qwen] |
| Hindi | not named; "multiple languages" [verified, blog2] | "100+ languages", Hindi not named [verified, hf1] | **Hindi explicitly listed** among 52 languages [verified, granite] | "100+ languages", not named [verified, qwen] |
| Quality signal | none published for v2 text yet | MTEB multilingual 61.15 (768d), 59.68 (256d); best open model under 500M at launch [verified, hf1] | none read | MTEB multilingual 64.33 [verified, qwen] |
| Speed on a phone | 27 ms CPU / 26 ms GPU per 128-token text (740M, S26 Ultra); 8.3 ms on Pixel 11 Pro TPU [verified, ltc2] | 66 ms CPU for 256 tokens, 169 ms for 512 (S25 Ultra) [verified, ltc1] | not published | not published |
| Memory | ~191 MB for text-only weights (Pixel 11 Pro) [verified, blog2] | 110–333 MB RSS [verified, ltc1] | small [estimate] | large [estimate] |
| Runtime | LiteRT-LM `EmbeddingEngine` (Kotlin) [verified, ltdoc] | LiteRT `.tflite` (plain LiteRT + own tokenizer) | ONNX Runtime (ONNX files published) [verified, granite] | ONNX / llama.cpp |
| Licence | **Apache 2.0** [verified, ltc2] | Gemma terms (custom, use restrictions) [verified, hf1] | Apache 2.0 [verified, granite] | Apache 2.0 [verified, qwen] |

### Recommendation: **EmbeddingGemma 2, text-only variant** (decision #48)

Why:
- **Same library as the Ask model.** LiteRT-LM runs both Gemma 4 (Ask) and EmbeddingGemma 2 through one
  Kotlin API, one native library, one model file format (`.litertlm`). Any other choice means a second
  inference library in the app (ONNX Runtime) next to LiteRT-LM.
- **One file, no tokenizer code.** The `.litertlm` bundle contains the tokenizer. With v1's plain `.tflite`
  we'd have to run SentencePiece ourselves.
- Apache 2.0 (v1 is under Gemma's custom terms), 8k input instead of 2k, smallest file of the Google options.
- Matryoshka: the first 256 of the 768 numbers are themselves a usable (slightly worse) vector, so we can
  shrink storage later without recomputing anything.

Honest caveat: **nobody has published how well it handles Hindi, let alone Roman-script Hinglish**
("kal meeting hai"). Embedding models are trained mostly on Devanagari Hindi; Roman Hinglish is the most
likely weak spot of every option. That's why step 1 of the build order is a small test with your own
notes, and why keyword search stays in the mix (section 6).

Runner-up: **Granite 97M multilingual R2** if EmbeddingGemma 2 does badly on Hindi in our test. It names
Hindi explicitly and is tiny, but it needs ONNX Runtime as a second engine. (sherpa-onnx already contains
ONNX Runtime, but linked *inside* its own `.so` and not reachable from Kotlin, so we couldn't reuse it.)
Rejected: Qwen3-Embedding-0.6B (best score, but 3–4x bigger and slower for a personal note count), v1
(older, shorter input, custom licence; only if v2's file won't run).

### What to measure on the phone
1. **Quality test (the deciding one):** 30 real-style queries against ~200 notes (English, Devanagari
   Hindi, Roman Hinglish, mixed). For each query, is the right note in the top 5? Compare v2 at 768 and 256
   dims, and keyword search alone. Run it on the PC first (LiteRT-LM has a Python/desktop build), then on
   the phone.
2. Time per note for 1 short note (~30 tokens), a 300-token note and a 2,000-token transcript; CPU vs GPU;
   screen on vs off (decision #29 showed background work runs on slow cores only).
3. Memory while loaded (PSS), load time.

---

## 2. Which runtime on Android

| Option | Status (Dec 2026) | Fit |
|---|---|---|
| **LiteRT-LM** `com.google.ai.edge.litertlm:litertlm-android` | **0.20.1, released 3 Dec 2026** [verified, maven]; embedding support since 0.18.0 [verified, ltrel] | Runs Gemma 4 and EmbeddingGemma 2; Kotlin API; model from a file path. |
| MediaPipe Tasks (Text Embedder / Semantic Retriever) | Supported for EmbeddingGemma 2 [verified, blog2]; MediaPipe's LLM Inference API is "maintenance-only" on Android, LiteRT-LM recommended instead [verified, search result of the MediaPipe LLM guide] | A second Google library on the same engine; fine, but no reason to have both. |
| ML Kit service (EmbeddingGemma 2 as a system service) | "In the coming weeks" as of Oct 2026 [verified, blog2]; not confirmed shipped | Nothing to import, but the model and its updates are Google's choice, and output might change under us (all stored vectors would silently become incompatible). |
| ONNX Runtime Android | mature | Only if we pick Granite. |
| llama.cpp | very active (v1.1.1, 4 Dec 2026) [verified, llamacpp] | Embeddings work, but needs a native build (NDK) and our own JNI. |

**Recommendation: LiteRT-LM** (decision #49), in a new Gradle module `:ai`, like `:speech`: the app only
sees a small Trace API (`Embedder.embed(text): FloatArray`, later `Answerer`). Pin an exact version (not
`latest.release`, which the Google docs suggest) and record it in the catalog.

The documented Kotlin shape [verified, ltdoc] (example simplified):
```kotlin
val config = EmbeddingEngineConfig(modelPath = "/data/.../files/models/embeddinggemma-2/model.litertlm",
                                   backend = Backend.CPU())
EmbeddingEngine(config).use { engine ->
    engine.initialize()
    val vector = engine.computeEmbedding(listOf(InputData.Text("task: search result | text: " + note))).embedding
}
```
Unknowns to settle at build time: how to pick the output size (the Kotlin example doesn't show it; if
it isn't an option, we cut the 768 numbers ourselves and re-normalise), and whether the library's manifest
adds INTERNET (our manifest strips it regardless, decision #13; check the merged manifest).

**Task prefixes are required** [verified, ltdoc]: notes are embedded as `task: search result | text: …`,
queries as `task: search query | text: …`, after trimming spaces. Forgetting them quietly lowers quality.

What to measure: APK size added by the native library (estimate 10–30 MB), 16 KB page alignment (Android
requires it on new phones), CPU vs GPU speed for short texts (for tiny inputs CPU is often as fast).

---

## 3. How vectors are stored and searched

### The maths (why brute force is enough)
[estimate, simple arithmetic]
- 5,000 notes, most short; long transcripts split into pieces → say **10,000 chunks**.
- 768 numbers × 4 bytes = **3 KB per chunk** → 30 MB on disk for 10,000 chunks; in memory the same.
- One search = 10,000 dot products of 768 numbers = 7.7 million multiply-adds. A phone CPU does well over
  1 billion per second even in plain Kotlin → **under 10 ms**. Embedding the query itself (~30–100 ms)
  costs more than the search.
- At 100,000 chunks (decades of notes) it's ~300 MB and ~100 ms: time to switch to 256-number vectors
  (100 MB, ~30 ms) or an index. Not a problem we have.

### Options
| Option | Notes |
|---|---|
| **BLOB column in Room + brute force in Kotlin** | No new library. Room stores `ByteArray`; we convert to `FloatArray`. |
| sqlite-vec | Latest stable **v0.1.9 (31 Mar 2026)**, still "pre-v1, expect breaking changes"; Android `.so` builds exist; ANN indexes only in alpha [verified, sqlitevec]. Android's built-in SQLite can't load extensions, so it would mean switching Room to its bundled SQLite driver: a big change for no speed we need. |
| ObjectBox (built-in vector index) | Already rejected in decision #10. |
| A vector file next to the DB | Faster to load, but then backup, delete and undo have two stores to keep in step. |

**Recommendation: BLOB column + brute force** (decision #50). Vectors live in the same database as the
notes, so the encrypted backup, delete-with-undo and export all keep working without special cases. On
the first search, load all vectors into one big `FloatArray` in memory (30 MB) and keep it up to date as
notes change; drop it when the app is in the background.

Store vectors **normalised** (length 1), so cosine similarity is just a dot product, and store the full
768 numbers so we can cut to 256 later without re-running the model.

What to measure: search time at 1k / 10k / 50k fake chunks on the phone; memory of the cached array.

---

## 4. Chunking long notes

Most notes are a sentence or a paragraph: **one note = one chunk**. Long ones (voice transcripts, pasted
articles, conversation transcripts) get split, because one vector for a 20-minute conversation blurs
everything in it together, and Ask needs short pieces to quote.

Proposal (decision #51):
- Split at paragraph breaks, then sentence ends (`.` `?` `!` `।` the Devanagari full stop), packing pieces
  up to **~200 tokens**; overlap one sentence with the previous chunk so an idea split across the boundary
  is still found.
- Tokens are counted roughly (English ~4 chars/token; Devanagari uses more tokens per character); exact
  counts don't matter much since the model takes 8k. Short chunks use the model's 128/256 signatures,
  which are faster [verified that signatures exist, ltc2; speed difference is an estimate].
- Voice notes: use the speech detector's pieces (decision #29) as natural boundaries.
- Each chunk remembers `startChar`/`endChar` in the note, so search and Ask can highlight the exact place.

What to measure: in the quality test, does splitting at 200 vs 400 tokens change hits for long notes?

---

## 5. When embeddings are computed

- **On save**, right after the note is written, in the app-wide scope (decision #23): ~0.1–0.3 s per short
  note on the phone [estimate]. The note appears instantly; its vector arrives a moment later.
- **On edit**: delete the note's chunks and re-embed (edits change `editedAt`, decision #21).
- **Catch-up pass** when Trace opens: any note whose chunks are missing or older than its last edit, or were
  made by a different model version, gets (re-)embedded, a few at a time, low priority. This covers notes
  saved while the model wasn't imported yet, and the very first index.
- **First full index / model change** (thousands of notes): run while the phone is charging and Trace is on
  screen, or in a foreground service with a notification, because background work only gets the slow cores
  (decision #29). Example: 5,000 notes × 0.2 s ≈ 17 minutes [estimate]. WorkManager (an androidx library,
  a new dependency) can schedule "while charging" later; not needed for step one.
- **Model not imported:** search silently falls back to keyword only, with a hint "Import the search model
  for smarter results".

Load the embedding model lazily and close it after ~1 minute idle; it's small (~200 MB) but no reason to
hold it.

---

## 6. Combining with keyword search ("hybrid")

Neither search alone is enough. Keywords are exact (names, numbers, "Ratlam", a phone number) but miss
synonyms and the other language. Vectors catch meaning but can miss rare exact words, and may be weak on
Roman Hinglish.

**Recommendation: Reciprocal Rank Fusion (RRF)** (decision #52). Run both searches, take the top ~30 of
each, and give every note a score `1/(60 + rank in keyword list) + 1/(60 + rank in vector list)` (a note
missing from a list gets nothing from it). Sort by the sum. Why RRF: it only uses *positions*, so we never
have to compare a keyword match score with a cosine similarity (different scales). It's ~15 lines of Kotlin
and is what most search engines use for hybrid search. 60 is the standard constant from the original
paper; we can tune it with the quality test.

Also: drop vector results below a similarity floor (start at ~0.3, tune with the test) so a search for
nonsense doesn't return "the least bad" notes. The keyword search session (C) builds the keyword half
now, without schema changes; the hybrid layer sits on top of it later.

---

## 7. The database change (for whoever owns the schema; not done here)

Only session A changes the schema while you're away; this is a proposal for later. One new table:

```
chunks
  id          INTEGER PRIMARY KEY AUTOINCREMENT
  noteId      INTEGER NOT NULL  REFERENCES notes(id) ON DELETE CASCADE   -- index on noteId
  ordinal     INTEGER NOT NULL  -- 0, 1, 2… within the note
  startChar   INTEGER NOT NULL
  endChar     INTEGER NOT NULL
  embedding   BLOB    NOT NULL  -- 768 float32, little-endian, normalised (3,072 bytes)
  model       TEXT    NOT NULL  -- e.g. "embeddinggemma-2-text@<sha256 prefix>"
  noteVersion INTEGER NOT NULL  -- the note's editedAt ?: createdAt when this chunk was made
```
- `ON DELETE CASCADE`: deleting a note deletes its chunks. **But** delete-with-undo (decision #19) puts the
  note back with the same id and no chunks; the catch-up pass simply re-embeds it. Simpler than
  restoring chunks.
- Chunk text isn't stored: it's `note.text.substring(startChar, endChar)`, so it can't drift from the note.
- Stale check: `noteVersion != (editedAt ?: createdAt)` or `model != current model` → re-embed.
- An `AutoMigration` (new table only) is enough; Room generates it.
- Backup (session B) includes the table automatically if it backs up the whole DB; vectors can also be
  rebuilt, so a backup format may skip them to save space.

---

## Sources
- blog2: https://developers.googleblog.com/en/google-ai-edge-with-embeddinggemma-2/
- ltc2: https://huggingface.co/litert-community/embeddinggemma-2-740m-litert-lm
- ltdoc: https://developers.google.com/edge/litert-lm/embedding_models
- ltc1: https://huggingface.co/litert-community/embeddinggemma-300m
- hf1: https://huggingface.co/google/embeddinggemma-300m
- blog1: https://developers.googleblog.com/en/introducing-embeddinggemma/
- granite: https://huggingface.co/ibm-granite/granite-embedding-97m-multilingual-r2
- qwen: https://huggingface.co/Qwen/Qwen3-Embedding-0.6B
- maven: https://dl.google.com/android/maven2/com/google/ai/edge/litertlm/litertlm-android/maven-metadata.xml
- ltrel: https://github.com/google-ai-edge/LiteRT-LM/releases
- sqlitevec: https://github.com/asg017/sqlite-vec/releases
- llamacpp: https://github.com/ggml-org/llama.cpp/releases
- MediaPipe LLM Inference guide (maintenance notice): https://developers.google.com/edge/mediapipe/solutions/genai/llm_inference/android

Not verified (couldn't read): the EmbeddingGemma 2 base model card (`google/embeddinggemma-2`, HTTP 401),
so its language list and MTEB scores are unknown; the exact repo/file name of the 165 MB text-only variant
(the 740M card's table lists it; confirm the file and its SHA-256 when downloading on the PC).
