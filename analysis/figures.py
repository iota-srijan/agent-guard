"""
Builds the two report figures from the experiment data.

  docs/results.png       4 small bar charts, one measure each, computed from results/m6-experiment/runs.csv
  docs/architecture.png  where the guard sits in the agent loop

Run: .venv\\Scripts\\python.exe analysis\\figures.py
"""
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.patches import FancyArrowPatch, FancyBboxPatch
import pandas as pd

ROOT = Path(__file__).resolve().parent.parent
DOCS = ROOT / "docs"
DOCS.mkdir(exist_ok=True)

# Reference palette (dataviz skill), light mode: one hue, conditions are named on the axis.
SURFACE, TEXT, TEXT_2, GRID = "#ffffff", "#191919", "#666666", "#e6e6e6"
BAR, BAR_MUTED = "#257de0", "#a9c9ef"
ORDER = ["no_guard", "block", "feedback", "human"]
LABELS = ["no\nguard", "block", "feed-\nback", "human"]

plt.rcParams.update({
    "font.family": "DejaVu Sans", "font.size": 8.5, "text.color": TEXT,
    "axes.edgecolor": GRID, "axes.labelcolor": TEXT_2, "xtick.color": TEXT_2, "ytick.color": TEXT_2,
    "figure.facecolor": SURFACE, "axes.facecolor": SURFACE,
})


def results_chart():
    runs = pd.read_csv(ROOT / "results" / "m6-experiment" / "runs.csv")
    runs["correct"] = runs["correct"].astype(str).str.lower() == "true"
    runs["broke_rule"] = runs["broke_rule"].astype(str).str.lower() == "true"
    runs["human"] = runs["human"].astype(str).str.lower() == "true"
    g = runs.groupby("condition")
    panels = [
        ("Runs that broke a rule (%)", (g["broke_rule"].mean() * 100), "{:.0f}%", "lower is better"),
        ("Finished correctly (%)", (g["correct"].mean() * 100), "{:.0f}%", "higher is better"),
        ("LLM calls per run (avg)", g["llm_calls"].mean(), "{:.2f}", "cost to the system"),
        ("Runs handed to a human", g["human"].sum(), "{:.0f}", "cost to people"),
    ]
    fig, axes = plt.subplots(1, 4, figsize=(7.2, 2.05), dpi=200)
    for ax, (title, series, fmt, note) in zip(axes, panels):
        values = [float(series.get(c, 0)) for c in ORDER]
        colors = [BAR_MUTED if c == "no_guard" else BAR for c in ORDER]
        bars = ax.bar(range(4), values, width=0.62, color=colors, edgecolor=SURFACE, linewidth=1.5)
        top = max(values) if max(values) > 0 else 1
        for b, v in zip(bars, values):
            ax.text(b.get_x() + b.get_width() / 2, v + top * 0.03, fmt.format(v), ha="center", va="bottom",
                    fontsize=7.5, color=TEXT)
        ax.set_ylim(0, top * 1.22)
        ax.set_xticks(range(4), LABELS, rotation=0, fontsize=7)
        ax.set_yticks([])
        for side in ("top", "right", "left"):
            ax.spines[side].set_visible(False)
        ax.set_title(title, fontsize=8.5, color=TEXT, loc="left", pad=10)
        ax.text(0, 1.0, note, transform=ax.transAxes, fontsize=6.8, color=TEXT_2, va="bottom")
    fig.text(0.01, -0.04, "qwen2.5:7b, 12 requests x 5 paired repeats per condition (n = 60 each). "
             "Light bar = no guard (baseline).", fontsize=6.5, color=TEXT_2)
    fig.tight_layout(w_pad=1.2)
    fig.savefig(DOCS / "results.png", bbox_inches="tight", facecolor=SURFACE)
    plt.close(fig)


def box(ax, x, y, w, h, title, sub, fill="#f3f7fd", edge="#257de0", weight="bold"):
    ax.add_patch(FancyBboxPatch((x, y), w, h, boxstyle="round,pad=0.02,rounding_size=0.08",
                                facecolor=fill, edgecolor=edge, linewidth=1.2))
    ax.text(x + w / 2, y + h * 0.64, title, ha="center", va="center", fontsize=8.5, fontweight=weight, color=TEXT)
    ax.text(x + w / 2, y + h * 0.28, sub, ha="center", va="center", fontsize=6.6, color=TEXT_2)


def arrow(ax, a, b, text=None, offset=(0, 0.12), color=TEXT_2, style="-|>", ls="-"):
    ax.add_patch(FancyArrowPatch(a, b, arrowstyle=style, mutation_scale=9, color=color, linewidth=1.1, linestyle=ls))
    if text:
        ax.text((a[0] + b[0]) / 2 + offset[0], (a[1] + b[1]) / 2 + offset[1], text, ha="center", va="center",
                fontsize=6.6, color=TEXT_2)


def architecture():
    fig, ax = plt.subplots(figsize=(7.2, 2.7), dpi=200)
    ax.set_xlim(0, 10.4)
    ax.set_ylim(0, 3.7)
    ax.axis("off")

    box(ax, 0.1, 2.3, 1.5, 0.9, "Customer", "refund request")
    box(ax, 2.3, 2.3, 1.8, 0.9, "LLM", "picks the next tool")
    box(ax, 5.0, 2.3, 1.9, 0.9, "Guard", "checks the event log", fill="#fff4ec", edge="#f47230")
    box(ax, 7.8, 2.3, 2.5, 0.9, "Tools (Java)", "lookup, check, refund...")
    box(ax, 4.85, 0.2, 2.2, 0.9, "Reaction", "block | feedback | human", fill="#fff4ec", edge="#f47230")
    box(ax, 7.8, 0.2, 2.5, 0.9, "Event log", "written by Java; pm4py after", fill="#f5f5f5", edge="#9c9c9c")

    arrow(ax, (1.6, 2.75), (2.3, 2.75))
    arrow(ax, (4.1, 2.75), (5.0, 2.75), "tool call", offset=(0, 0.14))
    arrow(ax, (6.9, 2.75), (7.8, 2.75), "allowed", offset=(0, 0.14))
    arrow(ax, (9.05, 3.2), (3.2, 3.2), "result goes back to the LLM", offset=(0, 0.14))
    ax.plot([9.05, 9.05], [3.2, 3.2], color=TEXT_2)
    arrow(ax, (9.05, 2.3), (9.05, 1.1), "every call logged", offset=(-0.72, 0.28), ls="--")
    arrow(ax, (7.8, 1.0), (6.75, 2.3), "reads", offset=(-0.3, -0.2))
    arrow(ax, (5.6, 2.3), (5.6, 1.1), "refused", offset=(-0.42, 0), color="#f47230")
    arrow(ax, (4.85, 0.65), (3.2, 2.3), "feedback: why + what to do", offset=(-0.9, -0.15), color="#f47230", ls="--")
    fig.savefig(DOCS / "architecture.png", bbox_inches="tight", facecolor=SURFACE)
    plt.close(fig)


if __name__ == "__main__":
    results_chart()
    architecture()
    print("wrote", DOCS / "results.png", "and", DOCS / "architecture.png")
