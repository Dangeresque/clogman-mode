#!/usr/bin/env python3
"""
Regenerates the restriction data from the wiki and decides, with nobody looking,
whether to publish it. Run daily by .github/workflows/publish-data.yml.

Besides "unchanged" there are three outcomes:
- published: the new data replaces the published data, with the next revision
- held: the data looks suspicious, so the published data stays. If it still
  looks suspicious HOLD_DAYS later it is not a passing wiki problem, and it is
  published after all. Nothing ever waits for a person.
- failed: the data is unusable. Never published, however often it happens.

The published directory is a checkout of the data branch:
  v2/clog_restrictions.json  what the plugin downloads
  CHANGELOG.md               what changed in each revision
  README.md                  what the branch is, and the wiki licence
  state.json                 what this script remembers between runs

docs/BLOCKING_RULES.md section 5 lists the checks.
"""
import argparse
import datetime
import json
import os
import subprocess
import sys
import tempfile
from dataclasses import dataclass, field
from pathlib import Path
from typing import Dict, List, Optional, Set

from clog_dependency_builder import SCHEMA_VERSION, validate_output

ROOT = Path(__file__).resolve().parent
BUILDER = ROOT / "clog_dependency_builder.py"

# The schema version is the directory, so an older plugin never misreads newer data
DATA_FILE = Path(f"v{SCHEMA_VERSION}") / "clog_restrictions.json"
CHANGELOG_FILE = Path("CHANGELOG.md")
README_FILE = Path("README.md")
STATE_FILE = Path("state.json")

# A source that shrinks this much was not read in full: never published
MAX_SOURCE_LOSS = 0.5
# Changes larger than these are held
MAX_SOURCE_SHRINK = 0.02
MAX_IDS_ADDED = 0.05
MAX_IDS_REMOVED = 0.02
MAX_ENTRIES_CHANGED = 0.05

HOLD_DAYS = 3
# state.json is written at least this often, as GitHub turns off the schedule
# of a repository with no activity for 60 days
HEARTBEAT_DAYS = 20

# Fields that only describe an entry; any other field restricts something
DESCRIPTIVE_FIELDS = frozenset({"name", "tabs", "all_ids", "item_ids"})
CHANGELOG_LIMIT = 100  # lines per changelog section

README = """# Clogman Mode restriction data

Generated daily from the [Old School RuneScape Wiki](https://oldschool.runescape.wiki/) for the
[Clogman Mode](https://github.com/Dangeresque/clogman-mode) RuneLite plugin, which downloads
`v2/clog_restrictions.json`. `CHANGELOG.md` lists what changed in each revision.

Don't edit anything on this branch: the next run replaces it. `docs/BLOCKING_RULES.md` on the
main branch describes the format and how the data is built.

The data is derived from OSRS Wiki content, licensed under
[CC BY-NC-SA 3.0](https://creativecommons.org/licenses/by-nc-sa/3.0/), and is shared under the
same licence.
"""

CHANGELOG_HEADER = """# Changelog

Every published revision of `v2/clog_restrictions.json`. The format is based on
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/).
"""


# --- looking at the data ---

def content(data: dict) -> dict:
    """The part of the data that restricts anything."""
    return {"collectionLogItems": data["collectionLogItems"], "derivedItems": data["derivedItems"]}


def derived_by_key(data: dict) -> Dict[int, dict]:
    """Derived entries keyed by min(item_ids), which is unique as every item ID has one owner."""
    return {min(e["item_ids"]): e for e in data["derivedItems"]}


def restricted_ids(data: dict) -> Set[int]:
    ids = {int(i) for i in data["collectionLogItems"]}
    for entry in data["collectionLogItems"].values():
        ids.update(entry["all_ids"])
    for entry in data["derivedItems"]:
        ids.update(entry["item_ids"])
    return ids


def requirements_differ(before: dict, after: dict) -> bool:
    fields = (before.keys() | after.keys()) - DESCRIPTIVE_FIELDS
    return any(before.get(f) != after.get(f) for f in fields)


def find_lost_sources(old: dict, new: dict) -> List[str]:
    """Sources of which much less was read than before."""
    sources = new["stats"].get("sources", {})
    return [
        f"{source} shrank from {before} to {sources.get(source, 0)} rows"
        for source, before in sorted(old["stats"].get("sources", {}).items())
        if sources.get(source, 0) < before * (1 - MAX_SOURCE_LOSS)
    ]


def find_suspicions(old: dict, new: dict) -> Dict[str, str]:
    """Kind of suspicious change -> what it is."""
    suspicions = {}
    old_stats, new_stats = old.get("stats", {}), new.get("stats", {})

    new_sources = new_stats.get("sources", {})
    for source, before in sorted(old_stats.get("sources", {}).items()):
        after = new_sources.get(source, 0)
        if after < before * (1 - MAX_SOURCE_SHRINK):
            suspicions[f"source:{source}"] = f"{source} shrank from {before} to {after} rows"

    old_ids, new_ids = restricted_ids(old), restricted_ids(new)
    added, removed = new_ids - old_ids, old_ids - new_ids
    if len(added) > len(old_ids) * MAX_IDS_ADDED:
        suspicions["ids_added"] = f"{len(added)} item IDs become restricted"
    if len(removed) > len(old_ids) * MAX_IDS_REMOVED:
        suspicions["ids_removed"] = f"{len(removed)} item IDs are no longer restricted"

    gone = sorted(old["collectionLogItems"].keys() - new["collectionLogItems"].keys(), key=int)
    if gone:
        suspicions["clog_items_removed"] = f"no longer in the Collection Log: {', '.join(gone)}"

    changed = 0
    for before_section, after_section in (
        (old["collectionLogItems"], new["collectionLogItems"]),
        (derived_by_key(old), derived_by_key(new)),
    ):
        changed += sum(requirements_differ(before_section[k], after_section[k])
                       for k in before_section.keys() & after_section.keys())
    total = len(old["collectionLogItems"]) + len(old["derivedItems"])
    if changed > total * MAX_ENTRIES_CHANGED:
        suspicions["entries_changed"] = f"{changed} items have different requirements"

    conflicts = sorted(set(new_stats.get("id_conflicts", [])) - set(old_stats.get("id_conflicts", [])))
    if conflicts:
        suspicions["id_conflicts"] = f"new item IDs claimed by several wiki items: {conflicts}"

    old_cycles, new_cycles = set(old_stats.get("unsourced_cycles", [])), set(new_stats.get("unsourced_cycles", []))
    if old_cycles != new_cycles:
        suspicions["unsourced_cycles"] = (f"unsourced cycle items added: {sorted(new_cycles - old_cycles)}, "
                                          f"removed: {sorted(old_cycles - new_cycles)}")
    return suspicions


# --- deciding ---

@dataclass
class Decision:
    outcome: str  # "unchanged", "published", "held" or "failed"
    reasons: List[str] = field(default_factory=list)
    hold: Optional[dict] = None  # to be remembered for the next run


def decide(old: Optional[dict], new: dict, hold: Optional[dict], today: datetime.date,
           publish_now: bool = False) -> Decision:
    """
    What to do with newly generated data.

    Args:
        old: the published data, if there is any
        hold: what the previous decision asked to be remembered
        publish_now: publish suspicious data without holding it
    """
    errors = validate_output(new)
    if old is not None:
        errors += find_lost_sources(old, new)
    if errors:
        return Decision("failed", errors, hold)
    if old is None:
        return Decision("published", ["first publication"])

    suspicions = find_suspicions(old, new)
    if suspicions and not publish_now:
        kinds = sorted(suspicions)
        # A new kind of problem needs its own time to go away
        since = today
        if hold and set(kinds) <= set(hold["kinds"]):
            since = datetime.date.fromisoformat(hold["since"])
        if (today - since).days < HOLD_DAYS:
            return Decision("held", list(suspicions.values()), {"since": since.isoformat(), "kinds": kinds})

    # Suspicions that outlasted the hold are published even if only the stats
    # changed, so the next run compares against the new normal
    if content(old) == content(new) and not suspicions:
        return Decision("unchanged")
    return Decision("published", list(suspicions.values()))


# --- the changelog ---

def _json(value) -> str:
    return json.dumps(value, separators=(",", ":"))


def _limited(lines: List[str]) -> List[str]:
    if len(lines) <= CHANGELOG_LIMIT:
        return lines
    return lines[:CHANGELOG_LIMIT] + [f"- and {len(lines) - CHANGELOG_LIMIT} more"]


def _changes(label: str, before: dict, after: dict) -> List[str]:
    return [f"- {label}: `{name}` `{_json(before.get(name))}` → `{_json(after.get(name))}`"
            for name in sorted(before.keys() | after.keys()) if before.get(name) != after.get(name)]


def changelog_entry(old: Optional[dict], new: dict, date: datetime.date, reasons: List[str]) -> str:
    """A Keep a Changelog section for the new revision."""
    lines = [f"## [Revision {new['revision']}] - {date.isoformat()}", ""]
    if old is None:
        counts = new["stats"]["counts"]
        lines += ["### Added", "",
                  f"- First publication: {counts['collection_log_items']} Collection Log items and "
                  f"{counts['derived_items']} derived items", ""]
        return "\n".join(lines)

    added, removed, changed = [], [], []
    old_clog, new_clog = old["collectionLogItems"], new["collectionLogItems"]
    for key in sorted(old_clog.keys() | new_clog.keys(), key=int):
        before, after = old_clog.get(key), new_clog.get(key)
        label = f"Collection Log item {(after or before)['name']} ({key})"
        if before is None:
            added.append(f"- {label}")
        elif after is None:
            removed.append(f"- {label}")
        else:
            changed += _changes(label, before, after)
    old_derived, new_derived = derived_by_key(old), derived_by_key(new)
    for key in sorted(old_derived.keys() | new_derived.keys()):
        before, after = old_derived.get(key), new_derived.get(key)
        entry = after or before
        label = f"Derived item {entry['name']} ({', '.join(map(str, entry['item_ids']))})"
        if before is None:
            added.append(f"- {label}: needs `{_json(after['clog_dependencies'])}`")
        elif after is None:
            removed.append(f"- {label}")
        else:
            changed += _changes(label, before, after)

    if reasons:
        lines += [f"> Published after review gates flagged: {'; '.join(reasons)}", ""]
    if not (added or changed or removed):
        changed.append("- Source statistics only")
    for title, section in (("Added", added), ("Changed", changed), ("Removed", removed)):
        if section:
            lines += [f"### {title}", ""] + _limited(section) + [""]
    return "\n".join(lines)


def prepend_changelog(path: Path, entry: str):
    text = path.read_text() if path.exists() else CHANGELOG_HEADER
    head, separator, rest = text.partition("\n## ")
    path.write_text(f"{head.rstrip()}\n\n{entry.rstrip()}\n" + (f"\n## {rest}" if separator else ""))


# --- generating ---

class BuildError(Exception):
    pass


def generate(out: Path, refresh: bool, hash_seed: int, revision: int, generated: str) -> bytes:
    """Run the builder into out and return what it wrote."""
    command = [sys.executable, str(BUILDER), "--output", str(out),
               "--revision", str(revision), "--generated", generated]
    if refresh:
        command.append("--refresh")
    env = {**os.environ, "PYTHONHASHSEED": str(hash_seed)}
    result = subprocess.run(command, cwd=ROOT, env=env, stdin=subprocess.DEVNULL)
    if result.returncode != 0:
        raise BuildError(f"the builder exited with status {result.returncode}")
    return out.read_bytes()


def run(published: Path, now: datetime.datetime, publish_now: bool = False, refresh: bool = True) -> Decision:
    """Generate twice, decide, and update the published directory accordingly."""
    today = now.date()
    data_file, state_file = published / DATA_FILE, published / STATE_FILE
    old = json.loads(data_file.read_text()) if data_file.exists() else None
    state = json.loads(state_file.read_text()) if state_file.exists() else {}
    revision = old["revision"] + 1 if old else 1
    generated = now.strftime("%Y-%m-%dT%H:%M:%SZ")

    with tempfile.TemporaryDirectory() as tmp:
        try:
            first = generate(Path(tmp, "1.json"), refresh, 1, revision, generated)
            # From the cache the first run filled, so only the hash seed differs
            second = generate(Path(tmp, "2.json"), False, 2, revision, generated)
        except BuildError as e:
            return Decision("failed", [str(e)], state.get("hold"))
    if first != second:
        return Decision("failed", ["two runs with different PYTHONHASHSEED values differ"], state.get("hold"))

    new = json.loads(first)
    decision = decide(old, new, state.get("hold"), today, publish_now)
    if decision.outcome == "published":
        data_file.parent.mkdir(parents=True, exist_ok=True)
        data_file.write_bytes(first)
        prepend_changelog(published / CHANGELOG_FILE, changelog_entry(old, new, today, decision.reasons))
        (published / README_FILE).write_text(README)
    if decision.outcome != "failed":
        update_state(state_file, state, decision, today)
    return decision


def update_state(path: Path, state: dict, decision: Decision, today: datetime.date):
    """Only touch the file if there is something new to remember, as that makes a commit."""
    heartbeat = state.get("heartbeat")
    due = not heartbeat or (today - datetime.date.fromisoformat(heartbeat)).days >= HEARTBEAT_DAYS
    if due or decision.outcome == "published" or decision.hold != state.get("hold"):
        new_state = {"heartbeat": today.isoformat()}
        if decision.hold:
            new_state["hold"] = decision.hold
        path.write_text(json.dumps(new_state, indent=2) + "\n")


def report(decision: Decision) -> str:
    lines = [f"Data {decision.outcome}"]
    if decision.hold and decision.outcome == "held":
        until = datetime.date.fromisoformat(decision.hold["since"]) + datetime.timedelta(days=HOLD_DAYS)
        lines[0] += f", to be published on {until} if this doesn't go away"
    lines += [f"- {reason}" for reason in decision.reasons[:50]]
    if len(decision.reasons) > 50:
        lines.append(f"- and {len(decision.reasons) - 50} more")
    return "\n".join(lines)


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Regenerate the restriction data and publish it if it looks right")
    parser.add_argument("published", type=Path, help="directory with the published files (a data branch checkout)")
    parser.add_argument("--publish-now", action="store_true", help="publish suspicious data without holding it first")
    parser.add_argument("--use-cache", action="store_true", help="build from the cache instead of fetching again")
    args = parser.parse_args(argv)

    now = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0)
    decision = run(args.published, now, args.publish_now, refresh=not args.use_cache)
    text = report(decision)
    print(f"\n{text}")

    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a") as f:
            f.write(text + "\n")
        if decision.outcome == "held":
            print(f"::warning::{text.splitlines()[0]}")
    return 1 if decision.outcome == "failed" else 0


if __name__ == "__main__":
    sys.exit(main())
