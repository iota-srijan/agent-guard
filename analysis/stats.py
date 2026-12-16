"""
Paired statistics for the M6 experiment: results/m6-experiment/stats.md

Every request x repeat was run once in each condition with the same LLM seed, so runs are paired.
- 95% Wilson intervals for each rate.
- Exact McNemar tests (two-sided binomial test on the discordant pairs) for paired differences.
- Holm correction over all comparisons in one family.
- Paired bootstrap (10,000 resamples of the 60 request x repeat pairs) for the difference in rates.

Run:  .venv\\Scripts\\python.exe analysis\\stats.py
"""
import csv
import math
import random
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RUNS = ROOT / "results" / "m6-experiment" / "runs.csv"
OUT = ROOT / "results" / "m6-experiment" / "stats.md"
CONDITIONS = ["no_guard", "block", "feedback", "human"]
BOOT = 10_000


def wilson(k, n, z=1.959964):
    if n == 0:
        return (0.0, 0.0)
    p = k / n
    d = 1 + z * z / n
    centre = (p + z * z / (2 * n)) / d
    half = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / d
    return (centre - half, centre + half)


def binom_two_sided(k, n):
    """Exact two-sided p-value for k successes out of n at p = 0.5 (McNemar on discordant pairs)."""
    if n == 0:
        return 1.0
    probs = [math.comb(n, i) / 2 ** n for i in range(n + 1)]
    observed = probs[k]
    return min(1.0, sum(p for p in probs if p <= observed + 1e-12))


def holm(pvalues):
    order = sorted(range(len(pvalues)), key=lambda i: pvalues[i])
    adjusted = [0.0] * len(pvalues)
    running = 0.0
    m = len(pvalues)
    for rank, i in enumerate(order):
        running = max(running, min(1.0, (m - rank) * pvalues[i]))
        adjusted[i] = running
    return adjusted


def main():
    rows = list(csv.DictReader(RUNS.open(encoding="utf-8")))
    by = {}
    for r in rows:
        key = (r["request_id"], r["rep"])
        by.setdefault(key, {})[r["condition"]] = r
    pairs = sorted(k for k, v in by.items() if all(c in v for c in CONDITIONS))

    def flag(cond, key, field):
        return by[key][cond][field] == "true"

    out = ["# M6 statistics (paired)", "",
           f"{len(pairs)} request x repeat pairs, each run once in all {len(CONDITIONS)} conditions with the same seed.", "",
           "## Rates with 95% Wilson intervals", "",
           "| Condition | Broke a rule | Finished correctly |", "|---|---|---|"]
    for c in CONDITIONS:
        n = len(pairs)
        b = sum(flag(c, k, "broke_rule") for k in pairs)
        ok = sum(flag(c, k, "correct") for k in pairs)
        bl, bh = wilson(b, n)
        ol, oh = wilson(ok, n)
        out.append(f"| {c} | {b}/{n} = {b/n:.0%} [{bl:.0%}, {bh:.0%}] | {ok}/{n} = {ok/n:.0%} [{ol:.0%}, {oh:.0%}] |")

    comparisons = [
        ("broke_rule", "no_guard", "block"), ("broke_rule", "no_guard", "feedback"), ("broke_rule", "no_guard", "human"),
        ("correct", "no_guard", "block"), ("correct", "no_guard", "feedback"), ("correct", "no_guard", "human"),
        ("correct", "block", "feedback"), ("correct", "feedback", "human"), ("correct", "block", "human"),
    ]
    rng = random.Random(2026)
    results = []
    for field, a, b in comparisons:
        only_a = sum(flag(a, k, field) and not flag(b, k, field) for k in pairs)
        only_b = sum(flag(b, k, field) and not flag(a, k, field) for k in pairs)
        p = binom_two_sided(min(only_a, only_b), only_a + only_b)
        diffs = []
        for _ in range(BOOT):
            sample = [pairs[rng.randrange(len(pairs))] for _ in pairs]
            diffs.append(sum(flag(b, k, field) - flag(a, k, field) for k in sample) / len(sample))
        diffs.sort()
        lo, hi = diffs[int(0.025 * BOOT)], diffs[int(0.975 * BOOT) - 1]
        diff = sum(flag(b, k, field) - flag(a, k, field) for k in pairs) / len(pairs)
        results.append((field, a, b, only_a, only_b, diff, lo, hi, p))
    adjusted = holm([r[-1] for r in results])

    out += ["", "## Paired comparisons", "",
            "Difference = second condition minus first. Exact McNemar p-values, Holm-corrected over all 9 comparisons. "
            f"95% CI from a paired bootstrap ({BOOT:,} resamples).", "",
            "| Measure | First | Second | Only first | Only second | Difference [95% CI] | p | p (Holm) |",
            "|---|---|---|---:|---:|---|---:|---:|"]
    for (field, a, b, oa, ob, diff, lo, hi, p), ph in zip(results, adjusted):
        out.append(f"| {field} | {a} | {b} | {oa} | {ob} | {diff:+.0%} [{lo:+.0%}, {hi:+.0%}] | {p:.4f} | {ph:.4f} |")
    out += ["", "Note: pairs are not fully independent (5 repeats of the same 12 requests), so the p-values are a guide, "
            "not a confirmatory test."]
    OUT.write_text("\n".join(out) + "\n", encoding="utf-8")
    print("\n".join(out))


if __name__ == "__main__":
    main()
