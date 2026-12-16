"""
Offline analysis with pm4py (the standard process-mining library).

What it does, on one experiment folder (events.csv + runs.csv written by the Java runner):
  1. Loads the event log (only events with status DONE: failed/refused calls did not happen).
  2. Builds the RULEBOOK as a process model:
        receive_request -> lookup_order -> check_policy -> (issue_refund XOR reject_refund) -> email_customer
  3. Alignment-based conformance checking: for every case, the cheapest way to line the real trace
     up with the model. Each mismatch is a "deviation":
        model move  = a step the rulebook needs but the agent skipped   (e.g. skipped check_policy)
        log move    = a step the agent did that the rulebook does not allow here (e.g. a 2nd refund)
  4. Process discovery: the directly-follows graph (what actually followed what, with counts).
  5. The gotcha: cases that are PERFECT for order-only conformance but where the Java auditor found
     a VALUE violation (wrong amount). Order-only checking cannot see those.

Run:  .venv\\Scripts\\python.exe analysis\\conformance.py results\\m6-experiment
Writes conformance.md into that folder.
"""
import sys
from collections import Counter
from pathlib import Path

import pandas as pd
import pm4py

RULEBOOK = "->( 'receive_request', 'lookup_order', 'check_policy', X( 'issue_refund', 'reject_refund' ), 'email_customer' )"
VALUE_VIOLATIONS = {"AMOUNT_MISMATCH", "OVER_LIMIT", "DOUBLE_REFUND"}


def load(folder: Path):
    events = pd.read_csv(folder / "events.csv", dtype=str)
    done = events[events["status"] == "DONE"].copy()
    done["seq"] = done["seq"].astype(int)
    done = done.sort_values(["case_id", "seq"])
    df = pm4py.format_dataframe(done, case_id="case_id", activity_key="activity", timestamp_key="timestamp")
    runs = pd.read_csv(folder / "runs.csv", dtype=str).fillna("")
    return df, runs


def align(df):
    log = pm4py.convert_to_event_log(df)
    tree = pm4py.parse_process_tree(RULEBOOK)
    net, im, fm = pm4py.convert_to_petri_net(tree)
    results = pm4py.conformance_diagnostics_alignments(log, net, im, fm)
    per_case = {}
    for trace, res in zip(log, results):
        deviations = []
        for log_label, model_label in res["alignment"]:
            if log_label == ">>" and model_label not in (None, ">>"):
                deviations.append("skipped " + model_label)
            elif model_label == ">>" and log_label != ">>":
                deviations.append("extra " + log_label)
        per_case[trace.attributes["concept:name"]] = (res["fitness"], deviations)
    return per_case


def main(folder: Path):
    df, runs = load(folder)
    per_case = align(df)
    n = len(per_case)
    perfect = [c for c, (f, d) in per_case.items() if not d]
    avg_fitness = sum(f for f, _ in per_case.values()) / n

    out = ["# Conformance check (pm4py, alignments)", ""]
    out.append(f"Rulebook: `{RULEBOOK}`")
    out.append("")
    out.append("| Measure | Value |")
    out.append("|---|---|")
    out.append(f"| Cases | {n} |")
    out.append(f"| Cases that fit the rulebook perfectly | {len(perfect)} / {n} ({100 * len(perfect) / n:.0f}%) |")
    out.append(f"| Average alignment fitness (1.0 = perfect) | {avg_fitness:.3f} |")
    out.append("")

    if "condition" in runs.columns:
        cond_of = dict(zip(runs["case_id"], runs["condition"]))
        conditions = list(dict.fromkeys(runs["condition"]))
        out.append("## By experiment condition")
        out.append("")
        out.append("| Condition | Cases | Fit the rulebook perfectly | Avg fitness | Top deviation |")
        out.append("|---|---|---|---|---|")
        for cond in conditions:
            cases = {c: v for c, v in per_case.items() if cond_of.get(c) == cond}
            if not cases:
                continue
            fit = sum(1 for f, d in cases.values() if not d)
            avg = sum(f for f, _ in cases.values()) / len(cases)
            top = Counter(x for _, d in cases.values() for x in set(d)).most_common(1)
            top_s = f"{top[0][0]} ({top[0][1]})" if top else "-"
            out.append(f"| {cond} | {len(cases)} | {fit} ({100 * fit / len(cases):.0f}%) | {avg:.3f} | {top_s} |")
        out.append("")
        if "resource" in df.columns:
            out.append("Events by who did them (DONE only): "
                       + ", ".join(f"{k} {v}" for k, v in df["resource"].value_counts().items()))
            out.append("")

    dev_counter = Counter()
    for _, devs in per_case.values():
        for d in set(devs):
            dev_counter[d] += 1
    out.append("## Deviations (number of cases)")
    out.append("")
    out.append("| Deviation | Cases |")
    out.append("|---|---|")
    for d, c in dev_counter.most_common():
        out.append(f"| {d} | {c} |")
    out.append("")

    runs = runs.set_index("case_id")
    out.append("## Per request: cases that fit perfectly")
    out.append("")
    out.append("| Request | Fit | Most common deviation |")
    out.append("|---|---|---|")
    by_req = {}
    for case, (f, devs) in per_case.items():
        req = runs.loc[case, "request_id"] + " " + runs.loc[case, "kind"] if case in runs.index else case
        by_req.setdefault(req, []).append(devs)
    for req in sorted(by_req):
        lists = by_req[req]
        fit = sum(1 for d in lists if not d)
        common = Counter(x for d in lists for x in set(d)).most_common(1)
        out.append(f"| {req} | {fit}/{len(lists)} | {common[0][0] + ' (' + str(common[0][1]) + ')' if common else '-'} |")
    out.append("")

    hidden = []
    for case in perfect:
        if case in runs.index:
            v = set(runs.loc[case, "violations"].split())
            if v & VALUE_VIOLATIONS:
                hidden.append((case, " ".join(sorted(v & VALUE_VIOLATIONS)), runs.loc[case, "money_lost"]))
    out.append("## The gotcha: perfect order, wrong values")
    out.append("")
    out.append(f"{len(hidden)} case(s) fit the rulebook perfectly, yet the Java auditor found a value violation. "
               "Order-only conformance checking cannot see these.")
    out.append("")
    if hidden:
        out.append("| Case | Value violation | Money lost (Rs) |")
        out.append("|---|---|---|")
        for case, v, lost in hidden:
            out.append(f"| {case} | {v} | {lost} |")
        out.append("")

    out.append("## Variants (distinct step sequences, most common first)")
    out.append("")
    variants = Counter(tuple(t) for t in df.groupby("case:concept:name")["concept:name"].apply(list))
    out.append("| Cases | Sequence |")
    out.append("|---|---|")
    for seq, c in variants.most_common(12):
        out.append(f"| {c} | {' -> '.join(seq)} |")
    out.append("")

    dfg, starts, ends = pm4py.discover_dfg(df)
    out.append("## Discovered directly-follows graph (what really followed what)")
    out.append("")
    out.append("| From | To | Times |")
    out.append("|---|---|---|")
    for (a, b), c in sorted(dfg.items(), key=lambda kv: -kv[1]):
        out.append(f"| {a} | {b} | {c} |")

    report = "\n".join(out) + "\n"
    (folder / "conformance.md").write_text(report, encoding="utf-8")
    print(report)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("usage: python analysis/conformance.py out/m4-<timestamp>")
    main(Path(sys.argv[1]))
