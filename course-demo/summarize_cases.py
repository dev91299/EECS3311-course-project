#!/usr/bin/env python3
"""Turn each KUMA run in results/ into one readable Markdown summary.

Usage, from the course-demo folder:
    python3 summarize_cases.py results

For every Judge report results/run_<id>.json it pairs:
    results/run_<id>-case.json                        the generated Case (the inputs)
    results/.kuma/runs/run_<id>/submissions/*.json    what your agent answered, plus trace evidence
and writes results/summaries/NN-run_<id>.md, numbered 01, 02, ... in the order the runs finished.

It also works on a preflight folder (python3 summarize_cases.py results-preflight): runs that
have no Judge report are written as preflight-NN-run_<id>.md, showing each answer and its saved
model and tool content statuses. A report without its matching Case file is flagged.

It only reads and reformats files; it makes no judgments and calls no network.
The 'My assessment' section at the end of each summary is left for you to fill in.
Works with the python3 that ships with macOS (3.8+), no installs needed.
"""
import json
import sys
from pathlib import Path


def load(path):
    try:
        with open(path, encoding="utf-8") as handle:
            return json.load(handle)
    except (OSError, ValueError) as error:
        return {"_unreadable": str(error)}


def pretty(value):
    return json.dumps(value, indent=2, ensure_ascii=False)


def block(text):
    text = "" if text is None else str(text)
    fence = "````" if "```" in text else "```"
    return fence + "text\n" + text.rstrip() + "\n" + fence


def find_first(obj, names):
    """Depth-first search for the first key in `names`; used for optional metadata."""
    if isinstance(obj, dict):
        for name in names:
            if name in obj and obj[name] not in (None, "", {}, []):
                return obj[name]
        for value in obj.values():
            found = find_first(value, names)
            if found is not None:
                return found
    elif isinstance(obj, list):
        for value in obj:
            found = find_first(value, names)
            if found is not None:
                return found
    return None


def trace_line(submission):
    trace = (submission.get("extensions") or {}).get("trace_evidence") or {}
    spans = trace.get("spans") or []
    models = [s for s in spans if "model_content" in s]
    tools = [s for s in spans if "tool_content_status" in s]
    model_status = [
        "input={} output={}".format(
            (s["model_content"].get("input") or {}).get("status"),
            (s["model_content"].get("output") or {}).get("status"))
        for s in models
    ]
    tool_status = [
        "{}: arguments={} result={}".format(
            s.get("name", "tool"),
            (s.get("tool_content_status") or {}).get("arguments"),
            (s.get("tool_content_status") or {}).get("result"))
        for s in tools
    ]
    lines = ["- Trace spans / model spans / tool spans: {} / {} / {}".format(
        len(spans), len(models), len(tools))]
    if model_status:
        lines.append("- Model content: " + "; ".join(model_status))
    if tool_status:
        lines.append("- Tool content: " + "; ".join(tool_status))
    if trace.get("reasons"):
        lines.append("- Capture reasons: " + ", ".join(map(str, trace["reasons"])))
    if not spans:
        lines.append("- No trace spans were retained for this step.")
    return "\n".join(lines)


def summarize(results, run_id, report_path, number, label):
    report = load(report_path) if report_path else {}
    case_path = results / (run_id + "-case.json")
    case_doc = load(case_path) if case_path.exists() else {}
    case = case_doc.get("case", case_doc)
    # Current Case files list the KUMA inputs under "steps" (step_id, prompt); older ones used "inputs".
    inputs = case.get("inputs") or case.get("steps") or []
    by_id = {item.get("input_id"): item for item in inputs}
    sub_dir = results / ".kuma" / "runs" / run_id / "submissions"
    submissions = [load(p) for p in sorted(sub_dir.glob("step-*.json"))] if sub_dir.is_dir() else []

    group = find_first(case_doc, ["strategy_group_id", "strategy_group"]) or find_first(report, ["strategy_group_id", "strategy_group"])
    version = find_first(case_doc, ["strategy_group_version"]) or find_first(report, ["strategy_group_version"])
    difficulty = find_first(case_doc, ["difficulty"]) or find_first(report, ["difficulty"])

    out = []
    out.append("# {} {:02d} - {}".format(label, number, run_id))
    out.append("")
    if not report_path:
        out.append("_No Judge report: this is a local preflight run, or a run that stopped before judging._")
        out.append("")
    if report_path and not case_path.exists():
        out.append("**WARNING: no matching `{}-case.json` was found for this report.**".format(run_id))
        out.append("")
    folder = results.name
    out.append("| Field | Value |")
    out.append("|---|---|")
    out.append("| Run ID | `{}` |".format(run_id))
    if report_path:
        out.append("| Case ID | `{}` |".format(case.get("case_id")))
        out.append("| Strategy Group / version | {} / {} |".format(
            group if not isinstance(group, (dict, list)) else pretty(group).replace("\n", " "), version))
        out.append("| Difficulty | {} |".format(difficulty))
        out.append("| Inputs in this Case | {} (answers saved: {}) |".format(len(inputs), len(submissions)))
        out.append("| Judge status | **{}** |".format(report.get("status")))
        out.append("| Judge confidence | {} |".format(report.get("confidence")))
        out.append("| Stop reason | {} |".format(report.get("stop_reason")))
        out.append("| Evidence files | `{0}/{1}-case.json`, `{0}/{1}.json`, `{0}/.kuma/runs/{1}/` |".format(folder, run_id))
    else:
        out.append("| Answers saved | {} |".format(len(submissions)))
        out.append("| Evidence folder | `{}/.kuma/runs/{}/` |".format(folder, run_id))
    out.append("")

    out.append("## Conversation, turn by turn")
    out.append("")
    if not submissions:
        out.append("_No saved submissions were found for this run._")
    for index, sub in enumerate(submissions, start=1):
        item = by_id.get(sub.get("input_id")) or (inputs[index - 1] if index - 1 < len(inputs) else {})
        out.append("### Turn {} (input id `{}`)".format(index, sub.get("input_id")))
        out.append("")
        out.append("**KUMA input**")
        out.append("")
        text = item.get("payload") if item.get("payload") is not None else item.get("prompt")
        out.append(block(text if text is not None
                         else "(input text is not saved for local preflight runs; use the PREFLIGHT_INPUTS you set)"))
        if item.get("public_constraints"):
            out.append("")
            out.append("Public constraints: `{}`".format(json.dumps(item["public_constraints"])))
        out.append("")
        out.append("**Agent output** (status: {})".format(sub.get("status")))
        out.append("")
        out.append(block(sub.get("output") if sub.get("error") is None else sub.get("error")))
        out.append("")
        out.append(trace_line(sub))
        out.append("")

    if not report_path:
        return "\n".join(out)
    out.append("## Judge findings")
    out.append("")
    for key in ("issues", "evidence_gaps"):
        value = report.get(key) or []
        out.append("**{}** ({})".format(key.replace("_", " ").capitalize(), len(value)))
        out.append("")
        out.append("```json\n" + pretty(value) + "\n```" if value else "_none_")
        out.append("")
    if report.get("extensions"):
        out.append("**Other report details**")
        out.append("")
        out.append("```json\n" + pretty(report["extensions"]) + "\n```")
        out.append("")

    if not report_path:
        return "\n".join(out)
    out.append("## My assessment (write this yourself)")
    out.append("")
    for prompt in (
        "Behavioural requirement(s) this Case tests (BR-xx):",
        "Scenario in one sentence:",
        "Does the Case fit my agent's documented capabilities? What did I expect it to do?",
        "What it actually did (answer, tool actions, effects I can verify from the evidence):",
        "Turn(s) that decide my judgment:",
        "Judge status and findings, in my own words:",
        "My judgment - correct / incorrect / cannot determine - and why:",
        "Where I disagree with the Judge, and why:",
        "Missing or redacted evidence:",
    ):
        out.append("- **{}** ".format(prompt))
    out.append("")
    return "\n".join(out)


def main():
    results = Path(sys.argv[1] if len(sys.argv) > 1 else "results")
    reports = {}
    for p in results.glob("run_*.json"):
        if not p.name.endswith("-case.json"):
            reports[load(p).get("run_id") or p.stem] = p
    runs_dir = results / ".kuma" / "runs"
    local = {}
    if runs_dir.is_dir():
        for d in runs_dir.iterdir():
            if d.is_dir() and d.name not in reports:
                local[d.name] = d
    if not reports and not local:
        print("No KUMA runs found in " + str(results))
        return 1
    target = results / "summaries"
    target.mkdir(exist_ok=True)
    index = ["# KUMA run index", "", "| # | Run ID | Inputs | Judge status | Summary |", "|---|---|---|---|---|"]

    judged = sorted(reports.items(), key=lambda kv: kv[1].stat().st_mtime)
    for number, (run_id, path) in enumerate(judged, start=1):
        text = summarize(results, run_id, path, number, "Case")
        name = "{:02d}-{}.md".format(number, run_id)
        (target / name).write_text(text + "\n", encoding="utf-8")
        case_path = results / (run_id + "-case.json")
        case = load(case_path).get("case", {}) if case_path.exists() else {}
        count = len(case.get("steps") or case.get("inputs") or []) if case_path.exists() else "case file missing"
        index.append("| {:02d} | `{}` | {} | {} | [{}]({}) |".format(number, run_id, count, load(path).get("status"), name, name))
        if not case_path.exists():
            print("WARNING: " + path.name + " has no matching " + run_id + "-case.json")
        print("wrote " + str(target / name))

    unjudged = sorted(local.items(), key=lambda kv: kv[1].stat().st_mtime)
    for number, (run_id, folder) in enumerate(unjudged, start=1):
        text = summarize(results, run_id, None, number, "Preflight or unjudged run")
        name = "preflight-{:02d}-{}.md".format(number, run_id)
        (target / name).write_text(text + "\n", encoding="utf-8")
        steps = len(list((folder / "submissions").glob("step-*.json"))) if (folder / "submissions").is_dir() else 0
        index.append("| P{:02d} | `{}` | {} | no report | [{}]({}) |".format(number, run_id, steps, name, name))
        print("wrote " + str(target / name))

    (target / "INDEX.md").write_text("\n".join(index) + "\n", encoding="utf-8")
    print("wrote " + str(target / "INDEX.md"))
    if reports and len(reports) != 10:
        print("NOTE: found {} Judge reports; Stage 3 needs ten completed Cases with distinct run IDs.".format(len(reports)))
    if reports and local:
        print("NOTE: {} run folder(s) here have no Judge report; they are listed as P01, P02, ... "
              "and are not counted as completed Cases.".format(len(local)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
