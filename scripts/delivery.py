#!/usr/bin/env python3
"""Turn a PM brief into bounded assignments and check independent QA decisions."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys

sys.dont_write_bytecode = True
import release


RELEASE_TEAMS = {"android", "macos", "linux", "companions"}
VERDICTS = ("approve", "reject", "blocked")


def require(ok, message):
    if not ok:
        sys.exit(message)


def git(*args):
    return subprocess.check_output(["git", "--no-optional-locks", *args])


def key(value):
    require(isinstance(value, str) and re.fullmatch(r"[a-z0-9][a-z0-9._-]*", value),
            f"Use a short lowercase name, got {value!r}")
    return value


def filled(value):
    return isinstance(value, str) and value.strip()


def folder(name):
    return Path("artifacts/delivery") / key(name)


def start(args):
    teams = {key(t): dict(owner="", paths=[], accept="") for t in args.teams}
    require(len(teams) == len(args.teams), "Duplicate team")
    plan = dict(goal=args.goal, base=git("rev-parse", "HEAD").decode().strip(),
                outside="", design="", rollback="", teams=teams)
    directory = folder(args.name)
    directory.mkdir(parents=True, exist_ok=False)
    path = directory / "plan.json"
    path.write_text(json.dumps(plan, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("Fill in", path)


def load(name):
    plan = json.loads((folder(name) / "plan.json").read_text(encoding="utf-8"))
    for field in ("goal", "outside", "design", "rollback"):
        require(filled(plan[field]), f"Complete {field} in the brief")
    require(re.fullmatch(r"[0-9a-f]{40}|[0-9a-f]{64}", plan["base"]), "Use a full base commit")
    require(isinstance(plan["teams"], dict) and plan["teams"], "Assign at least one team")
    owned = {}
    for team, job in plan["teams"].items():
        key(team)
        require(filled(job["owner"]) and filled(job["accept"]) and isinstance(job["paths"], list),
                f"Complete owner, paths and acceptance for {team}")
        for raw in job["paths"]:
            path = PurePosixPath(raw)
            require(path.parts and not path.is_absolute() and ".." not in path.parts
                    and ".git" not in path.parts and not set("*?[]\\").intersection(raw),
                    f"Use literal repository paths, got {raw!r}")
            for other, owner in owned.items():
                if path.is_relative_to(other) or other.is_relative_to(path):
                    require(owner == team, f"Overlapping assignments: {owner} {other} and {team} {path}")
            owned[path] = team
    return plan, owned


def brief(args, plan, owned):
    if args.qa:
        print("Independent read-only QA for candidate", candidate(plan, owned))
    print(plan["goal"])
    print("Integration base", plan["base"])
    for field in ("outside", "design", "rollback"):
        print(field.capitalize(), "—", plan[field])
    for name in [args.team] if args.team else plan["teams"]:
        job = plan["teams"][name]
        print(f"\n{name} ({job['owner']}) —", ", ".join(job["paths"]) or "read only")
        print("Acceptance —", job["accept"])
    for (team, reviewer), entry in latest_reviews(args.name).items():
        if (not args.team or team == args.team) and entry["verdict"] != "approve":
            print("Recheck", team, reviewer, entry["verdict"], "—", entry["evidence"])
    if args.qa:
        print("Reproduce each case. Return approve, reject or blocked per team with environment, "
              "observations, evidence and gaps. Do not edit the candidate.")
    else:
        print("Follow AGENTS.md as a worker. Return evidence and gaps to the PM. No commits or publication.")


def candidate(plan, owned, for_release=False):
    require(not git("status", "--porcelain", "--untracked-files=all", "--ignore-submodules=none"),
            "QA needs a clean integrated checkout")
    head = git("rev-parse", "HEAD").decode().strip()
    require(git("merge-base", plan["base"], head).decode().strip() == plan["base"],
            "The plan base must be an ancestor of the candidate")
    changes = git("diff", "--no-renames", "--name-only", "-z", plan["base"], head, "--")
    for raw in changes.split(b"\0"):
        if raw:
            path = PurePosixPath(os.fsdecode(raw))
            require(any(path.is_relative_to(root) for root in owned), f"Unassigned change: {path}")
    digest = hashlib.sha256(json.dumps(plan, sort_keys=True).encode())
    packages = Path("artifacts/release") / head / "packages"
    if for_release:
        missing = RELEASE_TEAMS.difference(plan["teams"])
        require(not missing, "Missing release teams: " + ", ".join(sorted(missing)))
        require(packages.is_dir(), "Stage packages before final release QA")
    if packages.is_dir():
        digest.update(b"\0" + release.verified_manifest(packages, release.stable_version()))
    return f"{head}.{digest.hexdigest()}"


def validate_review(plan, entry):
    require(entry["team"] in plan["teams"], "Unknown QA team")
    require(entry["verdict"] in VERDICTS and filled(entry["evidence"]), "Need verdict and evidence")
    writers = {job["owner"].strip().casefold() for job in plan["teams"].values()}
    require(filled(entry["by"]) and entry["by"].strip().casefold() not in writers | {"pm"},
            "Use independent QA, separate from the PM and implementation owners")


def review(args, plan, owned):
    require(args.at == candidate(plan, owned), "Candidate changed. Send it back to QA.")
    entry = dict(at=args.at, team=args.team, by=args.by.strip(), verdict=args.verdict,
                 evidence=args.evidence, recorded=datetime.now(timezone.utc).isoformat())
    validate_review(plan, entry)
    with (folder(args.name) / "reviews.jsonl").open("a", encoding="utf-8") as log:
        print(json.dumps(entry, ensure_ascii=False), file=log)
    print(args.team, args.verdict, "recorded")


def latest_reviews(name):
    latest = {}
    log = folder(name) / "reviews.jsonl"
    if log.exists():
        with log.open(encoding="utf-8") as entries:
            for line in entries:
                entry = json.loads(line)
                latest[entry["team"], entry["by"].strip().casefold()] = entry
    return latest


def gate(name, for_release=False):
    plan, owned = load(name)
    token = candidate(plan, owned, for_release)
    decisions = {team: {} for team in plan["teams"]}
    for (team, reviewer), entry in latest_reviews(name).items():
        # Approvals expire on change. Open objections survive until their reviewer retests.
        if entry["at"] == token:
            validate_review(plan, entry)
        elif entry["verdict"] == "approve":
            continue
        decisions.setdefault(team, {})[reviewer] = entry["verdict"]
    passed = True
    for team, reviews in decisions.items():
        print(team, ", ".join(f"{who} {v}" for who, v in reviews.items()) or "missing current QA")
        if not reviews or set(reviews.values()) != {"approve"}:
            passed = False
    require(passed, "QA incomplete. Resolve findings and recheck this candidate.")
    print("QA approved", token)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    steps = parser.add_subparsers(dest="step", required=True)
    commands = {
        "start": steps.add_parser("start", help="create a local plan for the PM to complete"),
        "brief": steps.add_parser("brief", help="check ownership and print a worker or QA assignment"),
        "candidate": steps.add_parser("candidate", help="print the exact token for independent QA"),
        "review": steps.add_parser("review", help="append a returned QA verdict with evidence"),
        "gate": steps.add_parser("gate", help="check current approvals and unresolved objections"),
    }
    for command in commands.values():
        command.add_argument("name", help="work item under artifacts/delivery")
    commands["start"].add_argument("goal")
    commands["start"].add_argument("teams", nargs="+")
    commands["brief"].add_argument("team", nargs="?")
    commands["brief"].add_argument("--qa", action="store_true", help="include candidate and retests for QA")
    record = commands["review"]
    record.add_argument("team")
    record.add_argument("verdict", choices=VERDICTS)
    record.add_argument("--at", required=True, help="exact token sent to QA")
    record.add_argument("--by", required=True, help="independent reviewer ID")
    record.add_argument("--evidence", required=True)
    commands["gate"].add_argument("--release", action="store_true", help="require staged packages and all platforms")
    args = parser.parse_args()
    os.chdir(os.fsdecode(git("rev-parse", "--show-toplevel").rstrip(b"\n")))
    if args.step == "start":
        start(args)
    elif args.step == "gate":
        gate(args.name, args.release)
    else:
        plan, owned = load(args.name)
        if args.step == "brief":
            brief(args, plan, owned)
        elif args.step == "candidate":
            print(candidate(plan, owned))
        else:
            review(args, plan, owned)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError, TypeError, subprocess.CalledProcessError) as error:
        sys.exit(f"Delivery record unavailable or invalid: {error}")
