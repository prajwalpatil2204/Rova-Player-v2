#!/usr/bin/env python3
"""Generate an infographic PDF: The Distribution Process of Amazon (E-Commerce)."""
from reportlab.lib.pagesizes import A4
from reportlab.lib.colors import HexColor, white
from reportlab.pdfgen import canvas
from reportlab.lib.utils import simpleSplit

W, H = A4  # 595.27 x 841.89

# ---------- Palette ----------
NAVY   = HexColor("#131921")
NAVY2  = HexColor("#232F3E")
ORANGE = HexColor("#FF9900")
ORANGE_D = HexColor("#E47911")
SKY    = HexColor("#00A8E1")
SKY_D  = HexColor("#0077A8")
LIGHT  = HexColor("#F3F3F3")
LIGHT2 = HexColor("#EAEDED")
GRAY   = HexColor("#565959")
DARK   = HexColor("#0F1111")
GREEN  = HexColor("#067D62")
PURPLE = HexColor("#7B5EA7")

M = 30  # margin
CW = W - 2 * M  # content width

c = canvas.Canvas("/home/user/Rova-Player-v2/Amazon_Distribution_Infographic.pdf", pagesize=A4)
c.setTitle("From Click to Doorstep - Amazon Distribution Process Infographic")
c.setAuthor("Basics of Marketing 504 - CIE 3 Assignment")

def rr(x, y, w, h, r, fill=None, stroke=None, sw=1):
    c.setLineWidth(sw)
    p = c.beginPath()
    p.roundRect(x, y, w, h, r)
    if fill and stroke:
        c.setFillColor(fill); c.setStrokeColor(stroke)
        c.drawPath(p, stroke=1, fill=1)
    elif fill:
        c.setFillColor(fill)
        c.drawPath(p, stroke=0, fill=1)
    elif stroke:
        c.setStrokeColor(stroke)
        c.drawPath(p, stroke=1, fill=0)

def text(x, y, s, font="Helvetica", size=10, color=DARK, align="left"):
    c.setFont(font, size)
    c.setFillColor(color)
    if align == "left":
        c.drawString(x, y, s)
    elif align == "center":
        c.drawCentredString(x, y, s)
    elif align == "right":
        c.drawRightString(x, y, s)

def wrap(s, font, size, width):
    return simpleSplit(s, font, size, width)

def arrow_right(x, y, color=ORANGE, size=8):
    c.setFillColor(color)
    p = c.beginPath()
    p.moveTo(x, y - size / 2)
    p.lineTo(x, y + size / 2)
    p.lineTo(x + size, y)
    p.close()
    c.drawPath(p, stroke=0, fill=1)

def section_title(y, num, title, subtitle=""):
    rr(M, y - 6, 26, 22, 4, fill=ORANGE)
    text(M + 13, y + 1.5, num, "Helvetica-Bold", 12, NAVY, "center")
    text(M + 34, y + 1.5, title, "Helvetica-Bold", 13.5, NAVY)
    if subtitle:
        text(M + 34, y - 10, subtitle, "Helvetica", 8.5, GRAY)
        return y - 22
    return y - 16

# =====================================================================
# HEADER
# =====================================================================
y = H
rr(0, y - 104, W, 104, 0, fill=NAVY)
c.setFillColor(ORANGE)
c.rect(0, y - 108, W, 4, stroke=0, fill=1)

text(M, y - 32, "FROM CLICK TO DOORSTEP", "Helvetica-Bold", 25, white)
text(M, y - 54, "The Distribution Process of Amazon", "Helvetica-Bold", 15, ORANGE)
text(M, y - 72, "How the world's largest e-commerce network moves products from warehouse to door",
     "Helvetica", 9.3, HexColor("#D5D9D9"))

# header right badge
bx, by, bw, bh = W - M - 150, y - 88, 150, 72
rr(bx, by, bw, bh, 8, fill=NAVY2)
text(bx + bw / 2, by + 53, "MARKETING INFOGRAPHIC", "Helvetica-Bold", 8, ORANGE, "center")
text(bx + bw / 2, by + 38, "Basics of Marketing 504", "Helvetica-Bold", 9.5, white, "center")
text(bx + bw / 2, by + 24, "CIE 3  |  MBA Sem I", "Helvetica", 8.5, HexColor("#D5D9D9"), "center")
text(bx + bw / 2, by + 10, "Pratibha Institute of Business Mgmt.", "Helvetica", 6.8, HexColor("#AAB7B8"), "center")

y = y - 108

# =====================================================================
# INTRO
# =====================================================================
y -= 12
intro = ("Distribution is the backbone of e-commerce marketing: it decides how fast, how reliably and at what cost a "
         "product reaches the customer. Amazon's system - 1,200+ logistics facilities, 750,000+ robots and regional "
         "fulfilment clusters - turns a one-click purchase into same-day delivery.")
lines = wrap(intro, "Helvetica", 9.3, CW)
for i, line in enumerate(lines):
    text(M, y - i * 12, line, "Helvetica", 9.3, HexColor("#333333"))
y -= len(lines) * 12 + 6

# =====================================================================
# SECTION 1 - THE 7-STEP JOURNEY
# =====================================================================
y = section_title(y, "1", "The 7-Step Journey Inside a Fulfillment Center",
                  "Every order passes through seven stages - powered by robotics and AI-driven inventory placement")

steps = [
    ("INBOUND", "Products arrive and are unloaded into yellow totes."),
    ("STOW", "Items go into coded bins in yellow storage 'pods'."),
    ("PICK", "Robots bring the pod; picker checks and totes the item."),
    ("PACK", "System picks the right box; order is packed & sealed."),
    ("SLAM", "Parcel is weighed and a shipping label applied."),
    ("SORT", "Scanner routes the parcel to its destination chute."),
    ("OUTBOUND", "Trucks loaded floor-to-ceiling head to delivery stations."),
]

col_w = (CW - 6 * 14) / 7
step_top = y - 4
row_h = 88
for idx, (title, desc) in enumerate(steps):
    x = M + idx * (col_w + 14)
    rr(x, step_top - row_h, col_w, row_h, 7, fill=white, stroke=LIGHT2, sw=1)
    cx, cy = x + col_w / 2, step_top - 18
    c.setFillColor(ORANGE)
    c.circle(cx, cy, 13, stroke=0, fill=1)
    text(cx, cy - 4, str(idx + 1), "Helvetica-Bold", 12, NAVY, "center")
    text(x + col_w / 2, step_top - 40, title, "Helvetica-Bold", 9.5, NAVY, "center")
    lines = wrap(desc, "Helvetica", 7.3, col_w - 10)
    for j, ln in enumerate(lines[:4]):
        text(x + col_w / 2, step_top - 50 - j * 9, ln, "Helvetica", 7.3, GRAY, "center")
    if idx < 6:
        arrow_right(x + col_w + 3, step_top - row_h / 2, ORANGE, 8)

y = step_top - row_h - 14

# =====================================================================
# SECTION 2 - THE LOGISTICS NETWORK
# =====================================================================
y = section_title(y, "2", "The Logistics Network - Four Types of Facilities",
                  "Regionalization: the US network is split into ~10 clusters so stock sits closer to customers")

net = [
    ("FULFILLMENT CENTERS", "~350+", "Core pick-pack-ship buildings. Largest: 3.8M sq ft - 66 football fields!", SKY),
    ("SORTATION CENTERS", "~180", "Sort parcels by destination and consolidate them onto trucks.", ORANGE),
    ("DELIVERY STATIONS", "~550", "Last-mile hubs serving a ~45-mile radius for the final leg home.", GREEN),
    ("RECEIVE CENTERS", "~45", "Take in bulk orders of fast-selling stock for fulfillment centers.", PURPLE),
]
nw = (CW - 3 * 12) / 4
net_top = y - 4
net_h = 84
for idx, (title, big, desc, col) in enumerate(net):
    x = M + idx * (nw + 12)
    rr(x, net_top - net_h, nw, net_h, 7, fill=LIGHT, stroke=None)
    c.setFillColor(col)
    c.roundRect(x, net_top - 8, nw, 8, 2, stroke=0, fill=1)
    c.rect(x, net_top - 8, nw, 4, stroke=0, fill=1)
    text(x + nw / 2, net_top - 29, big, "Helvetica-Bold", 17, col, "center")
    text(x + nw / 2, net_top - 43, title, "Helvetica-Bold", 8.2, NAVY, "center")
    lines = wrap(desc, "Helvetica", 7.4, nw - 12)
    for j, ln in enumerate(lines[:3]):
        text(x + nw / 2, net_top - 56 - j * 9.5, ln, "Helvetica", 7.4, GRAY, "center")

y = net_top - net_h - 10
note = ("Carriers: Amazon Logistics (AMZL) delivers ~46% of parcels, supported by UPS, FedEx & USPS.  "
        "For sellers: FBA stores inventory and handles pick-pack-ship; AWD offers low-cost bulk storage.")
nlines = wrap(note, "Helvetica-Oblique", 8.2, CW)
for i, line in enumerate(nlines):
    text(M, y - i * 11, line, "Helvetica-Oblique", 8.2, SKY_D)
y -= len(nlines) * 11 + 8

# =====================================================================
# SECTION 3 - BY THE NUMBERS + CHART
# =====================================================================
y = section_title(y, "3", "By the Numbers - Speed Is the New Marketing",
                  "Faster delivery measurably increases conversion and repeat purchases")

stats = [
    ("13 BILLION", "items delivered same/next day in 2025 - a world record"),
    ("92%", "of US Prime members live in a one-day delivery zone"),
    ("750,000+", "robots in Amazon's fulfillment network (200K in 2020)"),
    ("300M+", "items eligible for fast, free Prime delivery"),
    ("$105 BILLION", "saved by Prime members on fast, free delivery in 2025"),
    ("15 MIN 29 SEC", "fastest click-to-delivery time, by Prime Air drone"),
]
sw_ = (CW - 12) / 2
sh = 28
stats_top = y - 4
for idx, (big, small) in enumerate(stats):
    col = idx % 2
    row = idx // 2
    x = M + col * (sw_ + 12)
    yy = stats_top - row * (sh + 6)
    rr(x, yy - sh, sw_, sh, 6, fill=white, stroke=LIGHT2, sw=1)
    text(x + 10, yy - 18, big, "Helvetica-Bold", 11, ORANGE_D)
    text(x + 10, yy - 27, small, "Helvetica", 7.6, GRAY)

# --- Bar chart ---
chart_x = M
chart_w = CW
chart_top = stats_top - 3 * (sh + 6) - 12
chart_h = 86
chart_y = chart_top - chart_h
rr(chart_x, chart_y, chart_w, chart_h, 7, fill=NAVY)

text(chart_x + 14, chart_top - 17, "Same / Next-Day Deliveries Worldwide (billions of items)",
     "Helvetica-Bold", 9.5, white)

data = [("2023", 7), ("2024", 9), ("2025", 13)]
maxv = 14
base = chart_y + 20
max_bar_h = chart_h - 48
bar_w = 70
gap = (chart_w - 2 * 14 - 3 * bar_w) / 4
for i, (yr, val) in enumerate(data):
    bx = chart_x + 14 + gap + i * (bar_w + gap)
    bh = max_bar_h * val / maxv
    c.setFillColor(ORANGE if i == 2 else SKY)
    c.roundRect(bx, base, bar_w, bh, 3, stroke=0, fill=1)
    text(bx + bar_w / 2, base + bh + 6, f"{val}B", "Helvetica-Bold", 11, white, "center")
    text(bx + bar_w / 2, base - 13, yr, "Helvetica", 9, HexColor("#D5D9D9"), "center")

y = chart_y - 14

# =====================================================================
# SECTION 4 - WHY IT MATTERS (MARKETING EDGE) - 4 columns, 1 row
# =====================================================================
y = section_title(y, "4", "Why It Matters - The Marketing Edge",
                  "Distribution strategy directly drives customer acquisition, loyalty and sales")

points = [
    ("Speed converts browsers into buyers", "A faster delivery promise raises conversion on the product page and brings customers back sooner."),
    ("Regionalization cuts cost & distance", "Stock closer to customers means fewer miles and less air freight - faster and cheaper."),
    ("AI stocks the right item nearby", "ML forecasts enable same-day delivery in 140+ metro areas and 9,000+ cities & towns."),
    ("A growth engine for sellers", "FBA, AWD and Buy with Prime let any brand plug into this network - logistics as a marketing channel."),
]
pw = (CW - 3 * 12) / 4
ph = 64
pts_top = y - 4
for idx, (t, d) in enumerate(points):
    x = M + idx * (pw + 12)
    rr(x, pts_top - ph, pw, ph, 6, fill=LIGHT, stroke=None)
    c.setFillColor(ORANGE)
    c.circle(x + pw / 2, pts_top - 12, 4, stroke=0, fill=1)
    tlines = wrap(t, "Helvetica-Bold", 8.4, pw - 10)
    ty = pts_top - 24
    for j, ln in enumerate(tlines[:2]):
        text(x + pw / 2, ty - j * 10, ln, "Helvetica-Bold", 8.4, NAVY, "center")
    dlines = wrap(d, "Helvetica", 7.4, pw - 10)
    dy = ty - len(tlines[:2]) * 10 - 3
    for j, ln in enumerate(dlines[:3]):
        text(x + pw / 2, dy - j * 9.5, ln, "Helvetica", 7.4, GRAY, "center")

y = pts_top - ph - 12

# =====================================================================
# FOOTER
# =====================================================================
c.setFillColor(ORANGE)
c.rect(0, 0, W, 4, stroke=0, fill=1)
rr(0, 4, W, 34, 0, fill=NAVY)
text(M, 26, "Key takeaway: In e-commerce, distribution IS the marketing - speed & reliability win customers.",
     "Helvetica-Bold", 8.6, white)
text(M, 13, "Sources: Amazon Press Center (Feb 2026), aboutamazon.com, MWPVL International, Retail Brew (2025)  |  Submitted by: __________  |  Basics of Marketing 504 - CIE 3",
     "Helvetica", 7, HexColor("#AAB7B8"))

c.showPage()
c.save()
print("PDF saved.")
