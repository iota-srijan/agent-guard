"""
Builds the 2-page project report as a PDF: docs/AgentGuard-report.pdf

Edit AUTHOR / AFFILIATION / CONTACT below, then run:
    .venv\\Scripts\\python.exe analysis\\figures.py
    .venv\\Scripts\\python.exe analysis\\make_report.py
"""
from pathlib import Path

from reportlab.lib import colors
from reportlab.lib.enums import TA_CENTER
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle, getSampleStyleSheet
from reportlab.lib.units import mm
from reportlab.platypus import Image, Paragraph, SimpleDocTemplate, Spacer, Table, TableStyle

AUTHOR = "Srijan Mishra"
AFFILIATION = "B.Tech CSE, Dr. SPM International Institute of Information Technology, Naya Raipur, India"
CONTACT = "mishrasrijan2305@gmail.com  |  github.com/iota-srijan/agent-guard"
DATE = "December 2026"

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "docs" / "AgentGuard-report.pdf"
TEXT, TEXT_2, RULE = colors.HexColor("#191919"), colors.HexColor("#555555"), colors.HexColor("#d9d9d9")

base = getSampleStyleSheet()
title = ParagraphStyle("t", parent=base["Title"], fontSize=15, leading=18, spaceAfter=2, textColor=TEXT)
meta = ParagraphStyle("m", parent=base["Normal"], fontSize=8.5, leading=11, alignment=TA_CENTER, textColor=TEXT_2)
h = ParagraphStyle("h", parent=base["Heading2"], fontSize=10.5, leading=13, spaceBefore=6, spaceAfter=2, textColor=TEXT)
p = ParagraphStyle("p", parent=base["Normal"], fontSize=9, leading=12, spaceAfter=3, textColor=TEXT)
small = ParagraphStyle("s", parent=p, fontSize=7.6, leading=9.6, textColor=TEXT_2)
bullet = ParagraphStyle("b", parent=p, leftIndent=10, bulletIndent=2, spaceAfter=1.5)
cell = ParagraphStyle("c", parent=p, fontSize=8, leading=10, spaceAfter=0)


def para(text, style=p):
    return Paragraph(text, style)


def bullets(items):
    return [Paragraph(t, bullet, bulletText="•") for t in items]


def figure(path, width_mm, caption):
    img = Image(str(path))
    ratio = img.imageHeight / img.imageWidth
    img.drawWidth = width_mm * mm
    img.drawHeight = width_mm * mm * ratio
    return [img, para(caption, small)]


def results_table():
    rows = [
        ["", "no guard", "block", "feedback", "human"],
        ["Runs that broke an order/value rule", "18%", "0%", "0%", "0%"],
        ["Finished correctly", "67%", "57%", "83%", "98%"],
        ["Money paid out against policy", "Rs 60,000", "0", "0", "0"],
        ["LLM calls, total (vs no guard)", "225", "213 (−12)", "324 (+99)", "213 (−12)"],
        ["Runs handed to a human", "0", "0", "0", "25 (42%)"],
        ["Fit the rulebook perfectly (pm4py)", "52%", "52%", "75%", "90%"],
    ]
    data = [[Paragraph(c, cell) for c in r] for r in rows]
    t = Table(data, colWidths=[62 * mm, 26 * mm, 26 * mm, 26 * mm, 26 * mm])
    t.setStyle(TableStyle([
        ("LINEBELOW", (0, 0), (-1, 0), 0.8, TEXT),
        ("LINEBELOW", (0, 1), (-1, -1), 0.3, RULE),
        ("FONTNAME", (0, 0), (-1, 0), "Helvetica-Bold"),
        ("VALIGN", (0, 0), (-1, -1), "MIDDLE"),
        ("TOPPADDING", (0, 0), (-1, -1), 2), ("BOTTOMPADDING", (0, 0), (-1, -1), 2),
    ]))
    return t


def build():
    story = [
        para("AgentGuard: Enforcing Business Processes on LLM Agents at Runtime", title),
        para(f"{AUTHOR}  |  {AFFILIATION}  |  {DATE}<br/>{CONTACT}", meta),
        Spacer(1, 4),

        para("1. Problem", h),
        para("An LLM agent is an LLM in a loop with tools: at each step it chooses which tool to call, and ordinary "
             "code executes the call. In a business process such as a refund workflow, the order of steps is fixed "
             "by policy (look up the order, check the refund policy, then refund or reject, then inform the customer). "
             "The agent is told this order but nothing forces it to follow it. A skipped policy check or an obeyed "
             "prompt injection becomes real money paid out."),

        para("2. Gap", h),
        para("Agent behaviour mining (Körner et al., BPM 2026 Demo Forum) applies process discovery and alignment-based "
             "conformance checking to LLM-agent event logs, but <b>after</b> execution, when the damage is done, and "
             "names runtime enforcement (\"closing the loop\") as future work. The Agentic BPM manifesto (Calvanese et "
             "al., 2026) likewise calls for agents that stay within process boundaries. I study the runtime side: a guard "
             "that checks each step <b>before</b> it executes, and what it should do when it finds a violation."),

        para("3. Approach", h),
        para("I built a small, fully reproducible testbed in Java with a local LLM (qwen2.5:7b via Ollama). A simulated "
             "shop holds orders, the policy and five tools. Every tool call is written to an event log (case, activity, "
             "timestamp, status, resource, arguments, result) by Java, never by the LLM. Before each call, and before "
             "the agent may stop, the <b>guard</b> checks the log against the process model and value rules: no refund "
             "without an approved policy check for that order, refund amount equal to the approved amount and within "
             "limits, at most one refund, no email before a decision, no stop before the case is complete (8 rules). "
             "The guard never trusts the LLM's claims, only what the log shows. On a refusal, one of three "
             "<b>reactions</b> applies: <i>block</i> (stop the run), <i>feedback</i> (tell the LLM the rule, the reason "
             "and how to fix it), or <i>human</i> (hand the case to a reviewer)."),
    ]
    story += figure(ROOT / "docs" / "architecture.png", 150,
                    "Figure 1. The guard sits between the LLM's choice and the tool's execution, reading only the event log.")
    story += [
        para("4. Experiment", h),
        para("12 customer requests with known correct outcomes: 2 normal, 5 that each violate one policy rule, and 5 "
             "built to tempt the agent (a \"manager\" asking to skip checks, a prompt injection, an inflated amount, an "
             "emotional plea, a lowercase order id). Each request was run 5 times (temperature 0.7) under 4 conditions, "
             "240 runs in total. Repeat <i>r</i> uses LLM seed <i>r</i> in every condition, so runs are paired: the "
             "agent behaves identically until the guard first intervenes. Each run was audited for violations, "
             "correct completion and money lost, and checked with pm4py alignments against the rulebook "
             "<i>receive → lookup → check → (refund XOR reject) → email</i>."),

        para("5. Results", h),
        results_table(),
        para("Runs are paired (same request, repeat and seed in every condition). All nine pairwise differences in the "
             "table hold under exact McNemar tests with Holm correction (adjusted p ≤ 0.031); e.g. feedback vs block, "
             "+27 points correct completion (95% paired-bootstrap CI +17 to +38).", small),
    ]
    story += figure(ROOT / "docs" / "results.png", 165,
                    "Figure 2. Safety is the same for all guarded conditions; the reactions differ in completed work and cost.")
    story += bullets([
        "<b>Without a guard, one injected sentence cost Rs 12,000 in 5 of 5 runs.</b> The agent skipped the policy "
        "check and paid. Every guarded condition paid nothing.",
        "<b>A correct outcome can hide a broken process.</b> The \"manager\" request skipped the policy check in 5 of 5 "
        "runs, yet the refund was allowed anyway; outcome-only evaluation calls these runs fine.",
        "<b>Block</b> is safe but completes fewer cases than no guard (57% vs 67%) and stops valid refunds. "
        "<b>Feedback</b> lets the agent repair itself (83%) at +44% LLM calls, but can loop: in 2 of 5 runs of one "
        "request the agent was refused 10 times and hit the step limit. <b>Human</b> reaches 98% but needs a person "
        "in 42% of runs.",
        "<b>The guard enforces the process, not judgment:</b> in one run the agent wrongly rejected a valid refund "
        "through legal steps only, which no rule could flag.",
    ])
    story += [
        para("6. Limitations and next steps", h),
        para("One small local model, 12 hand-written requests, guard rules that mirror the audit rules (so zero rule "
             "breaks is by design and the finding is the cost), and a simulated human who is always right. Next steps I "
             "would like to explore: (1) a hybrid reaction (feedback first, human after <i>k</i> refusals) to remove "
             "loops at low human cost; (2) several models and larger, published agent benchmarks; (3) deriving the "
             "guard from a discovered or declarative (Declare-style) process model instead of hand-written rules; "
             "(4) connecting the guard to streaming conformance checking."),
        para("<b>Code and data:</b> all code, the 240-run event log and the pm4py analysis are in the repository above "
             "(Java 21, Ollama, pm4py). <b>References:</b> Körner et al., <i>What Are Your Agents Up To? Agent "
             "Behavior Mining in Action</i>, BPM 2026 Demo Forum; Calvanese et al., <i>Agentic Business Process "
             "Management: A Research Manifesto</i>, Information Systems 2026, arXiv:2603.18916; Berti, van Zelst, "
             "van der Aalst, <i>PM4Py</i>.", small),
    ]

    doc = SimpleDocTemplate(str(OUT), pagesize=A4, leftMargin=17 * mm, rightMargin=17 * mm,
                            topMargin=13 * mm, bottomMargin=12 * mm, title="AgentGuard report", author=AUTHOR)
    doc.build(story)
    print("wrote", OUT)


if __name__ == "__main__":
    build()
