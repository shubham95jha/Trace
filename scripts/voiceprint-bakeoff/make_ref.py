"""Reference speaker segments for sep.py:
 brothers, friend: today's pipeline (CAM++, diarization 0.8, real 7 Dec enrolment) = decision 222 result
 family: the phone's own labels for the 42-min recording (Trace dev, Me + 3), from the DB copy."""
import pickle, sqlite3, sys
sys.path.insert(0, r"C:\Users\Shubham\AppData\Local\Temp\claude\s\937953475648\scratchpad\vp")
from label import label, read_tvp, ME, UNK  # noqa: E402

R = r"C:\Users\Shubham\Desktop\second"
W = R + r"\local-audio\voiceprint-2026-12-10"
me = read_tvp(R + r"\local-audio\qa-voice-test1\me.voiceprint.2026-12-07")
for rec, f in [("brothers", "qa-subhash-talk"), ("friend", "qa-friend-english")]:
    D = pickle.load(open(f"{W}\\pkl\\cam-{f}.pkl", "rb"))
    segs = [(s, e, k) for s, e, k in label(D["runs"][0.8], me)["segs"] if k != UNK]
    pickle.dump(dict(audio=f"{R}\\local-audio\\qa-voice-test1\\{f}.wav", segs=segs), open(f"{W}\\ref-{rec}.pkl", "wb"))
c = sqlite3.connect(W + r"\db\trace.db")
segs = [(a / 1000, b / 1000, k) for a, b, k in c.execute(
    "select startMs, endMs, speaker from conversation_segments where noteId=104 and speaker>=0 order by startMs")]
pickle.dump(dict(audio=R + r"\local-audio\family-2026-12-05.m4a", segs=segs), open(W + r"\ref-family.pkl", "wb"))
print("refs written")
