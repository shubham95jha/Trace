"""Synthetic test images for "attach an image in Ask" (decision 375): printed Hindi and English bills with numbers.

Writes, into the folder given as the only argument (use local-audio/images-2026-12-10/, gitignored):
  <name>.html            the page, rendered to <name>.png by Microsoft Edge (headless), so Hindi is shaped correctly
  <name>-photo.jpg       a "phone photo" of the bill: tilted, slightly blurred, JPEG 60 (made with Pillow)
  cases.json             per image: the true text, two OCR-like texts (row by row / column blocks), questions + answers

Nothing here is real: invented shops, items, numbers. Handwriting is NOT simulated: a script font is not handwriting,
so the one "handwritten-looking" English list (Ink Free font) is only a weak stand-in and is labelled so.

Run (Git Bash):  python scripts/make-ocr-test-images.py ../../local-audio/images-2026-12-10
"""
import json
import subprocess
import sys
from pathlib import Path

EDGE = r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"
DEV_DIGITS = str.maketrans("0123456789", "०१२३४५६७८९")

CSS = """
body { margin: 0; background: #fff; font-family: 'Nirmala UI', 'Segoe UI', sans-serif; color: #111; }
.page { width: 1000px; padding: 40px; }
h1 { font-size: 46px; margin: 0 0 6px; text-align: center; }
.sub { font-size: 30px; text-align: center; margin-bottom: 18px; color: #333; }
.meta { font-size: 30px; display: flex; justify-content: space-between; margin: 6px 0; }
table { width: 100%; border-collapse: collapse; font-size: 32px; margin-top: 16px; }
th, td { padding: 10px 6px; border-bottom: 1px solid #bbb; }
th { text-align: left; border-bottom: 2px solid #333; }
td.n, th.n { text-align: right; }
.total { font-size: 38px; font-weight: bold; text-align: right; margin-top: 18px; }
.foot { font-size: 26px; text-align: center; margin-top: 22px; color: #333; }
p { font-size: 32px; line-height: 1.5; }
"""


def bill(title, sub, meta, header, rows, totals, foot, digits=lambda s: s):
    """A shop bill: HTML, the true text row by row, and the column-block text ML Kit tends to return for tables."""
    d = digits
    html = [f"<div class='page'><h1>{title}</h1><div class='sub'>{sub}</div>"]
    for left, right in meta:
        html.append(f"<div class='meta'><span>{d(left)}</span><span>{d(right)}</span></div>")
    html.append("<table><tr>" + "".join(f"<th class='{'n' if i >= 2 else ''}'>{h}</th>" for i, h in enumerate(header)) + "</tr>")
    for r in rows:
        html.append("<tr>" + "".join(f"<td class='{'n' if i >= 2 else ''}'>{d(c)}</td>" for i, c in enumerate(r)) + "</tr>")
    html.append("</table>")
    for t in totals:
        html.append(f"<div class='total'>{d(t)}</div>")
    html.append(f"<div class='foot'>{d(foot)}</div></div>")
    rowwise = [title, sub] + [f"{d(a)}  {d(b)}" for a, b in meta] + ["  ".join(header)]
    rowwise += ["  ".join(d(c) for c in r) for r in rows] + [d(t) for t in totals] + [d(foot)]
    # Column blocks: what a table often looks like after OCR that groups text into paragraphs (one block per column).
    blocks = [title + "\n" + sub, "\n".join(d(a) for a, _ in meta), "\n".join(d(b) for _, b in meta)]
    for i, h in enumerate(header):
        blocks.append("\n".join([h] + [d(r[i]) for r in rows]))
    blocks.append("\n".join(d(t) for t in totals))
    blocks.append(d(foot))
    return "".join(html), "\n".join(rowwise), "\n\n".join(blocks)


HI_ROWS = [
    ("1", "बासमती चावल", "5 किलो", "96", "480"),
    ("2", "अरहर दाल", "2 किलो", "142", "284"),
    ("3", "चीनी", "3 किलो", "44", "132"),
    ("4", "सरसों तेल", "1 लीटर", "178", "178"),
    ("5", "आटा", "10 किलो", "38", "380"),
    ("6", "हल्दी पाउडर", "200 ग्राम", "65", "65"),
    ("7", "चाय पत्ती", "500 ग्राम", "260", "260"),
]
HI_ARGS = dict(
    title="शर्मा किराना स्टोर",
    sub="मेन बाज़ार, सेक्टर 14, पुणे · फ़ोन 98230 41756",
    meta=[("बिल नं. 2417", "दिनांक 08/12/2026"), ("ग्राहक: रमेश जी", "समय 6:45 शाम")],
    header=["क्र.", "सामान", "मात्रा", "दर", "राशि"],
    rows=HI_ROWS,
    totals=["कुल योग: ₹1779", "छूट: ₹79", "देय राशि: ₹1700"],
    foot="धन्यवाद! फिर पधारें। UPI: sharmakirana@okbank",
)
HI_QA = [
    ("कुल कितना देना है? / How much has to be paid in the end?", ["1700"]),
    ("चीनी कितने की आई? / What did the sugar (चीनी) cost in total?", ["132"]),
    ("अरहर दाल का दर क्या है? / What is the rate per kilo of arhar dal?", ["142"]),
    ("बिल नंबर और दिनांक क्या है? / What are the bill number and the date?", ["2417", "08/12/2026"]),
    ("दुकान का फ़ोन नंबर क्या है? / What is the shop's phone number?", ["9823041756"]),
]

EN_ROWS = [
    ("1", "Paracetamol 650 (15 tabs)", "2", "33.50", "67.00"),
    ("2", "Vitamin D3 60K (4 caps)", "1", "128.00", "128.00"),
    ("3", "ORS sachet", "6", "21.00", "126.00"),
    ("4", "Cough syrup 100 ml", "1", "112.75", "112.75"),
    ("5", "Bandage roll 7.5 cm", "3", "18.40", "55.20"),
]
EN_ARGS = dict(
    title="CityCare Pharmacy",
    sub="Shop 7, FC Road, Pune 411004 · GSTIN 27ABCDE1234F1Z5",
    meta=[("Invoice No: PH/26/08813", "Date: 09-12-2026 21:14"), ("Patient: A. Kulkarni", "Dr. S. Joshi")],
    header=["#", "Item", "Qty", "Rate", "Amount"],
    rows=EN_ROWS,
    totals=["Subtotal: 488.95", "GST 12%: 58.67", "Grand Total: Rs 547.62"],
    foot="Paid by UPI · Ref 634512987701 · Get well soon",
)
EN_QA = [
    ("What is the grand total?", ["547.62"]),
    ("How much did the ORS sachets cost in total?", ["126"]),
    ("What is the rate of the cough syrup?", ["112.75"]),
    ("What is the invoice number?", ["PH/26/08813"]),
    ("What is the UPI reference number?", ["634512987701"]),
]

NOTICE_HI = (
    "<div class='page'><h1>सूचना</h1><p>सभी अभिभावकों को सूचित किया जाता है कि कक्षा 5 की पेरेंट-टीचर मीटिंग "
    "शनिवार, 13 दिसंबर 2026 को सुबह 10:30 बजे होगी। तीसरी तिमाही की फीस ₹8,450 है, जो 20 दिसंबर तक जमा करनी है। "
    "देर से जमा करने पर ₹150 का विलंब शुल्क लगेगा। बस शुल्क ₹2,300 अलग से देना है। किसी भी प्रश्न के लिए "
    "कार्यालय में 020-2456 7890 पर संपर्क करें।</p><p style='text-align:right'>प्रधानाचार्य<br>सरस्वती विद्या मंदिर</p></div>"
)
NOTICE_TEXT = (
    "सूचना\nसभी अभिभावकों को सूचित किया जाता है कि कक्षा 5 की पेरेंट-टीचर मीटिंग शनिवार, 13 दिसंबर 2026 को सुबह 10:30 बजे होगी। "
    "तीसरी तिमाही की फीस ₹8,450 है, जो 20 दिसंबर तक जमा करनी है। देर से जमा करने पर ₹150 का विलंब शुल्क लगेगा। "
    "बस शुल्क ₹2,300 अलग से देना है। किसी भी प्रश्न के लिए कार्यालय में 020-2456 7890 पर संपर्क करें।\nप्रधानाचार्य\nसरस्वती विद्या मंदिर"
)
NOTICE_QA = [
    ("मीटिंग कब है? / When is the meeting (date and time)?", ["13", "10:30"]),
    ("फीस कितनी है और कब तक? / How much is the fee and by when?", ["8450", "20"]),
    ("विलंब शुल्क कितना है? / What is the late fee?", ["150"]),
    ("कार्यालय का नंबर क्या है? / What is the office phone number?", ["02024567890"]),
]

LIST_EN = (
    "<div class='page' style=\"font-family:'Ink Free'; font-size:44px; line-height:1.6\">"
    "Sunday list<br>milk 2 L - 132<br>eggs 12 - 84<br>bread - 45<br>tomato 1.5 kg - 51<br>onion 2 kg - 76<br>"
    "total = 388<br>call plumber 98765 01234 at 4 pm</div>"
)
LIST_TEXT = "Sunday list\nmilk 2 L - 132\neggs 12 - 84\nbread - 45\ntomato 1.5 kg - 51\nonion 2 kg - 76\ntotal = 388\ncall plumber 98765 01234 at 4 pm"
LIST_QA = [
    ("What is the total on the list?", ["388"]),
    ("How much were the tomatoes?", ["51"]),
    ("What is the plumber's number?", ["9876501234"]),
]


def render(out: Path, name: str, body: str, height: int):
    page = out / f"{name}.html"
    page.write_text(f"<!doctype html><meta charset='utf-8'><style>{CSS}</style>{body}", encoding="utf-8")
    png = (out / f"{name}.png").resolve()
    subprocess.run([EDGE, "--headless=new", "--disable-gpu", "--hide-scrollbars", f"--window-size=1080,{height}",
                    f"--screenshot={png}", page.resolve().as_uri()], check=True, capture_output=True, timeout=120)
    return png


def photo(png: Path):
    """A phone photo of a printed page: slightly tilted, soft focus, uneven light, JPEG 60."""
    from PIL import Image, ImageFilter, ImageEnhance
    im = Image.open(png).convert("RGB")
    im = im.rotate(3.5, expand=True, fillcolor=(205, 200, 190), resample=Image.BICUBIC)
    im = im.filter(ImageFilter.GaussianBlur(1.3))
    im = ImageEnhance.Brightness(im).enhance(0.88)
    im = ImageEnhance.Contrast(im).enhance(0.8)
    im = im.resize((im.width * 3 // 4, im.height * 3 // 4))
    out = png.with_name(png.stem + "-photo.jpg")
    im.save(out, quality=60)
    return out


def main():
    out = Path(sys.argv[1])
    out.mkdir(parents=True, exist_ok=True)
    cases = []
    html, rowwise, blocks = bill(**HI_ARGS)
    png = render(out, "bill-hi", html, 1500)
    cases.append(dict(image=png.name, kind="printed Hindi bill", truth=rowwise, rows=rowwise, blocks=blocks, qa=HI_QA))
    cases.append(dict(image=photo(png).name, kind="photo of the Hindi bill", truth=rowwise, rows=rowwise, blocks=blocks, qa=HI_QA))
    html, rowwise, blocks = bill(**HI_ARGS, digits=lambda s: s.translate(DEV_DIGITS))
    png = render(out, "bill-hi-devdigits", html, 1500)
    cases.append(dict(image=png.name, kind="Hindi bill, Devanagari digits", truth=rowwise, rows=rowwise, blocks=blocks, qa=HI_QA))
    html, rowwise, blocks = bill(**EN_ARGS)
    png = render(out, "receipt-en", html, 1300)
    cases.append(dict(image=png.name, kind="printed English receipt", truth=rowwise, rows=rowwise, blocks=blocks, qa=EN_QA))
    png = render(out, "notice-hi", NOTICE_HI, 1000)
    cases.append(dict(image=png.name, kind="printed Hindi notice (prose)", truth=NOTICE_TEXT, rows=NOTICE_TEXT, blocks=NOTICE_TEXT, qa=NOTICE_QA))
    png = render(out, "list-scriptfont", LIST_EN, 900)
    cases.append(dict(image=png.name, kind="English list in a script FONT (not real handwriting)", truth=LIST_TEXT, rows=LIST_TEXT, blocks=LIST_TEXT, qa=LIST_QA))
    for c in cases:
        c["qa"] = [dict(q=q, expect=e) for q, e in c["qa"]]
    (out / "cases.json").write_text(json.dumps(cases, ensure_ascii=False, indent=1), encoding="utf-8")
    print(f"{len(cases)} cases -> {out}")


if __name__ == "__main__":
    main()
