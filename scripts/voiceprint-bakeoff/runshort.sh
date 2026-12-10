#!/bin/bash
P="C:/Users/Shubham/Desktop/second/speech-test/.venv/Scripts/python.exe"; R="C:/Users/Shubham/Desktop/second"; A="$R/local-audio"; W="$A/voiceprint-2026-12-10"
tag=$1; model=$2; ths=$3
EN="$W/enroll-from-brothers.wav $W/enroll-from-friend.wav"
for pair in "brothers|$A/qa-voice-test1/qa-subhash-talk.wav" "friend|$A/qa-voice-test1/qa-friend-english.wav" "english|$R/test-audio/English.m4a" "five|$R/speech-test/samples/combined-5-voices.wav"; do
  n=${pair%%|*}; f=${pair#*|}
  "$P" extract.py "$model" "$f" "$W/pkl/$tag-$n.pkl" 4 $ths $EN >> "$W/logs/$tag.log" 2>&1
done
echo DONE-SHORT >> "$W/logs/$tag.log"
