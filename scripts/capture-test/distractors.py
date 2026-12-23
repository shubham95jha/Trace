"""Everyday distractor notes for the capture test's grown set (build.py --grow N, decision 712).

Invented, seeded, and written to hold none of the 102 answers: no other bills, flights, PNRs, prices of the same
things, task lists or reminders. They do share words and people (Riya, Papa, Neha, Goa, doctor, train, class…),
which is what makes search harder as notes pile up. Only TEXT notes and a few conversations: the counting questions
ask about voice notes and screenshots, and no distractor falls on 18, 20 or 22 December (the date questions).
"""
import datetime
import random

PEOPLE = ["Riya", "Papa", "Mummy", "Priya", "Neha", "Ankit", "Vikas", "Karan", "Sahil", "Arjun", "Rohit", "Meena aunty"]
PLACES = ["Lodhi garden", "the society park", "Hazratganj", "the office canteen", "Gomti riverfront", "the gym", "Phoenix mall"]
FOODS = ["rajma chawal", "aloo paratha", "poha", "masala dosa", "chole bhature", "khichdi", "paneer tikka", "maggi"]
FILMS = ["an old Hindi comedy", "a cricket documentary", "a thriller series", "a cartoon with Riya", "a cooking show"]
TOPICS = ["the new office chairs", "cricket on Sunday", "the society Holi plans", "Riya's drawing competition",
          "a podcast about money", "the neighbour's new puppy", "a broken umbrella", "winter clothes for the kids"]
FEELINGS = ["tired but happy", "a bit low", "very productive", "relaxed", "stressed about work", "sleepy all day"]

TEMPLATES = [
    lambda r: (None, f"Morning walk {r.randint(2, 7)} km in {r.choice(PLACES)}. Weather {r.choice(['cold', 'foggy', 'nice', 'humid'])}."),
    lambda r: (None, f"Dinner was {r.choice(FOODS)}. {r.choice(PEOPLE)} liked it."),
    lambda r: (None, f"Watched {r.choice(FILMS)} tonight. Felt {r.choice(FEELINGS)}."),
    lambda r: (None, f"Talked to {r.choice(PEOPLE)} about {r.choice(TOPICS)}."),
    lambda r: (f"Thought about {r.choice(TOPICS)}", f"Maybe I should spend less time on the phone after 10 pm. {r.choice(FEELINGS).capitalize()} today."),
    lambda r: (None, f"aaj {r.choice(PEOPLE)} ke saath {r.choice(PLACES)} gaye, {r.choice(FOODS)} khaya"),
    lambda r: (None, f"Read {r.randint(10, 40)} pages before bed. Slept at {r.randint(10, 12)}:{r.choice(['00', '15', '30', '45'])}."),
    lambda r: (f"Quote", r.choice(["Small steps every day.", "Done is better than perfect.", "Kal kare so aaj kar.",
                                    "The best time to plant a tree was 20 years ago."])),
    lambda r: (None, f"Office: discussed {r.choice(['hiring', 'the roadmap', 'appraisals', 'the new intern', 'server costs'])} with {r.choice(['Neha', 'Ankit', 'Arjun', 'Rohit'])}. Nothing decided."),
    lambda r: (None, f"{r.choice(PEOPLE)} ka phone aaya, {r.choice(TOPICS)} ke baare mein baat hui"),
]


def _conversation(r):
    a, b = r.sample(["Priya", "Rohit", "Neha", "Karan", "Mummy"], 2)
    topic = r.choice(TOPICS)
    text = (f"[0:00] Me: {topic} ke baare mein kya socha\n[0:05] {a}: abhi kuch decide nahi kiya\n"
            f"[0:11] {b}: agle hafte dekhte hain\n[0:16] Me: thik hai")
    return None, text, f"A short chat about {topic}; nothing was decided."


BLOCKED_DAYS = {(12, 18), (12, 20), (12, 22), (12, 23)}


def distractors(n, seed=710):
    r = random.Random(seed)
    start = datetime.datetime(2026, 9, 1, 7, 0)
    out = []
    while len(out) < n:
        at = start + datetime.timedelta(minutes=r.randint(0, 112 * 24 * 60))  # 1 Sep - 21 Dec
        if (at.month, at.day) in BLOCKED_DAYS or at > datetime.datetime(2026, 12, 22, 23, 0):
            continue
        if r.random() < 0.08:
            title, text, summary = _conversation(r)
            out.append({"type": "CONVERSATION", "title": title, "text": text, "summary": summary, "at": at.isoformat(timespec="minutes")})
        else:
            title, text = r.choice(TEMPLATES)(r)
            out.append({"type": "TEXT", "title": title, "text": text, "at": at.isoformat(timespec="minutes")})
    return out
