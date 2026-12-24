# Watcher AI filter: measured, then built (decisions 680-689)

Your ask (17 Dec): send caught notifications to the AI several at a time, so it filters what's for you from
normal conversation.

## Test set
`tools/summary-bench/triage-cases/messages.tsv`: 165 invented messages (none from the phone), owner "Aman": 87
one-to-one, 78 in 5 groups (Family, College Gang, Office Team, Society Residents, Cricket Sunday); Hinglish, Hindi
(Devanagari) and English; 57 labelled "for you". Includes traps: asks to a named other person in a group,
promises ("I'll send"), things already done, adverts, OTPs, bank alerts, plan changes for everyone.

Run (Git Bash, repo root; needs `local-models/gemma-4-E2B-it.litertlm` and a JDK 25):

    ./gradlew --offline -p tools/summary-bench run "-Porg.gradle.java.installations.paths=<jdk-25>" \
      --args="triage <gemma.litertlm> <messages.tsv> <out.txt> [all,rules,loose] [owner|-]"

## Results (22-23 Dec, PC CPU, Gemma 4 E2B, temperature 0.2, 12 messages per call)

"For you" precision / recall (F1):

| Set-up | Precision | Recall | F1 |
|---|---|---|---|
| Rules alone (today) | 88 % (46/52) | 81 % (46/57) | 84 |
| Rules + addressee check (683) | **98 %** (46/47) | 81 % | 88 |
| Gemma reads only what the rules caught | 90 % (37/41) | 65 % | 76 |
| Gemma reads what scores ≥ 1 rule point | 86 % | 75 % | 80 |
| Gemma reads every message | 80 % (55/69) | 96 % (55/57) | 87 |
| **Gemma every message + addressee check (built)** | **90 %** (55/61) | **96 %** | **93** |
| Same, rules OR Gemma | 89 % | 98 % | 93 |
| Gemma + addressee, no owner name in the prompt | 78 % | 98 % | 87 |
| Gemma + addressee, "echo first two words" format | 75 % (12 undecided) | 96 % | 85 |

A second run gave identical answers. Time: 1.7 s per message on this PC; phone estimate ≤ 1.5 s per message
(6,912 tokens read, 2,859 written for 165 messages, at the Pixel's measured ≥ 150 tok/s reading and ~14 tok/s
writing); ≤ 2.0 s without the owner name.

Against the brief's bar (≥ 15 points better on for-you precision or recall, ≤ ~2 s per message): recall +15 points
over the best no-model version (98 % / 81 %), precision −8; time fits. A modest, real win, mostly recall.

## Where Gemma still goes wrong
- Remaining false alarms: chat questions ("Aaj match dekha?"), status messages ("stuck in traffic"), an advert
  ("personal loan"), a parked-car notice, and 2 lines where it answered about the neighbouring message.
- Missed: "Batana kaisa laga trailer", "Team, standup moved to 10:30 tomorrow".
- Asks to a named other person in a group: told not to, still flagged 8 times → the fixed addressee check.
- One emoji in a prompt aborts LiteRT-LM 0.20.1 on the PC (decision 685).

## What you see
Requests → "New: AI filter" card (Gemma imported, filter off). On: **For you** first (each with "To do: …",
"Gemma: <reason>", Make task / Done / Not for me, each with Undo: 841–843), then **Not sorted yet (N)** and **Just conversation
(N)**, collapsed, each with "For me". Settings: "AI filter (Gemma)", "Your name in chats", corrections kept.
