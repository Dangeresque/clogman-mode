import copy
import datetime
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import fixtures  # noqa: F401  (puts the generator on sys.path)

import publish
from clog_dependency_builder import CACHE_DIR

GENERATOR = Path(__file__).resolve().parent.parent
NOW = datetime.datetime(2026, 12, 1, 4, 43, tzinfo=datetime.timezone.utc)
SOURCES = {"recipes": 1000, "items": 1000}
SOURCE_FILES = ("collection_log", "recipes", "items", "shop_lines", "drop_lines", "ge_items", "item_options")


def day(n):
    return NOW + datetime.timedelta(days=n)


def make_data(clog=1000, derived=500):
    """Valid v2 data: 1000 Collection Log items and 500 derived items, 1500 restricted IDs."""
    return {
        "schemaVersion": 2,
        "revision": 0,
        "generated": "2026-01-01T00:00:00Z",
        "stats": {
            "sources": dict(SOURCES),
            "counts": {"collection_log_items": clog, "derived_items": derived},
            "unsourced_cycles": ["Black cape", "Red cape"],
            "self_id_clog_slots": [],
            "ambiguous_clog_materials": {},
            "id_conflicts": [7],
            "unresolved_manual_entries": [],
            "unexpected_no_id_derived_items": [],
        },
        "collectionLogItems": {str(i): {"name": f"Item {i}", "tabs": ["T"], "all_ids": [i]} for i in range(1, clog + 1)},
        "derivedItems": [
            {"name": f"Derived {i}", "item_ids": [10000 + i], "clog_dependencies": [[i % clog + 1]]}
            for i in range(derived)
        ],
    }


def add_derived(data, count, start=50000):
    for i in range(start, start + count):
        data["derivedItems"].append({"name": f"New {i}", "item_ids": [i], "clog_dependencies": [[1]]})


def change_requirements(data, count):
    for entry in data["derivedItems"][:count]:
        entry["clog_dependencies"] = [[1, 2]]


class DataTest(unittest.TestCase):
    def setUp(self):
        self.old = make_data()
        self.new = copy.deepcopy(self.old)


class SuspicionTest(DataTest):
    def kinds(self):
        return sorted(publish.find_suspicions(self.old, self.new))

    def test_ordinary_changes_are_fine(self):
        add_derived(self.new, 70)
        change_requirements(self.new, 70)
        self.new["derivedItems"][-1]["name"] = "Renamed"
        self.new["stats"]["sources"]["items"] = 990
        self.assertEqual(self.kinds(), [])

    def test_source_shrank(self):
        self.new["stats"]["sources"]["items"] = 970
        self.assertEqual(self.kinds(), ["source:items"])

    def test_source_that_was_not_recorded_before(self):
        self.new["stats"]["sources"]["shop_lines"] = 5
        self.assertEqual(self.kinds(), [])

    def test_many_ids_added(self):
        add_derived(self.new, 76)
        self.assertEqual(self.kinds(), ["ids_added"])

    def test_many_ids_removed(self):
        del self.new["derivedItems"][:31]
        self.assertEqual(self.kinds(), ["ids_removed"])
        self.new = copy.deepcopy(self.old)
        del self.new["derivedItems"][:30]
        self.assertEqual(self.kinds(), [])

    def test_variant_ids_count_too(self):
        for clog_id in range(1, 77):
            self.new["collectionLogItems"][str(clog_id)]["all_ids"].append(90000 + clog_id)
        self.assertEqual(self.kinds(), ["ids_added"])

    def test_any_clog_slot_removed(self):
        del self.new["collectionLogItems"]["1000"]
        self.assertEqual(self.kinds(), ["clog_items_removed"])

    def test_many_requirements_changed(self):
        change_requirements(self.new, 76)
        self.assertEqual(self.kinds(), ["entries_changed"])

    def test_flags_count_as_requirements(self):
        for clog_id in range(1, 77):
            self.new["collectionLogItems"][str(clog_id)]["shop_buyable"] = True
        self.assertEqual(self.kinds(), ["entries_changed"])

    def test_renaming_is_not_a_changed_requirement(self):
        for entry in self.new["derivedItems"][:100]:
            entry["name"] += " (renamed)"
        for entry in list(self.new["collectionLogItems"].values())[:100]:
            entry["tabs"] = ["Other"]
        self.assertEqual(self.kinds(), [])

    def test_new_id_conflict(self):
        self.new["stats"]["id_conflicts"] = [7, 8]
        self.assertEqual(self.kinds(), ["id_conflicts"])
        self.new["stats"]["id_conflicts"] = []  # a resolved conflict is fine
        self.assertEqual(self.kinds(), [])

    def test_unsourced_cycles_changed(self):
        self.new["stats"]["unsourced_cycles"] = ["Black cape"]
        self.assertEqual(self.kinds(), ["unsourced_cycles"])
        self.new["stats"]["unsourced_cycles"] = ["Black cape", "Red cape", "Blue cape"]
        self.assertEqual(self.kinds(), ["unsourced_cycles"])
        self.new["stats"]["unsourced_cycles"] = ["Red cape", "Black cape"]
        self.assertEqual(self.kinds(), [])


class DecisionTest(DataTest):
    def decide(self, hold=None, days=0, publish_now=False):
        return publish.decide(self.old, self.new, hold, day(days).date(), publish_now)

    def test_nothing_changed(self):
        self.assertEqual(self.decide().outcome, "unchanged")

    def test_ordinary_change_is_published(self):
        add_derived(self.new, 1)
        self.assertEqual(self.decide().outcome, "published")

    def test_first_publication(self):
        decision = publish.decide(None, self.new, None, NOW.date())
        self.assertEqual((decision.outcome, decision.reasons), ("published", ["first publication"]))

    def test_suspicious_change_is_held_then_published(self):
        add_derived(self.new, 100)
        decision = self.decide()
        self.assertEqual(decision.outcome, "held")
        self.assertEqual(decision.hold, {"since": "2026-12-01", "kinds": ["ids_added"]})
        self.assertEqual(self.decide(decision.hold, days=2).outcome, "held")
        decision = self.decide(decision.hold, days=3)
        self.assertEqual(decision.outcome, "published")
        self.assertIsNone(decision.hold)

    def test_another_kind_of_problem_restarts_the_hold(self):
        add_derived(self.new, 100)
        hold = self.decide().hold
        self.new["stats"]["id_conflicts"] = [7, 8]
        decision = self.decide(hold, days=2)
        self.assertEqual(decision.hold, {"since": "2026-12-03", "kinds": ["id_conflicts", "ids_added"]})
        self.assertEqual(self.decide(decision.hold, days=4).outcome, "held")
        self.assertEqual(self.decide(decision.hold, days=5).outcome, "published")

    def test_problem_that_goes_away_is_forgotten(self):
        add_derived(self.new, 100)
        hold = self.decide().hold
        self.new = copy.deepcopy(self.old)
        decision = self.decide(hold, days=1)
        self.assertEqual((decision.outcome, decision.hold), ("unchanged", None))

    def test_suspicious_stats_alone_are_published_after_the_hold(self):
        # Otherwise the hold would clear and start again forever
        self.new["stats"]["unsourced_cycles"] = ["Black cape"]
        hold = self.decide().hold
        self.assertEqual(self.decide(hold, days=1).outcome, "held")
        self.assertEqual(self.decide(hold, days=3).outcome, "published")

    def test_publish_now_skips_the_hold(self):
        add_derived(self.new, 100)
        decision = self.decide(publish_now=True)
        self.assertEqual(decision.outcome, "published")
        self.assertEqual(decision.reasons, ["100 item IDs become restricted"])

    def test_source_that_was_not_read_in_full_is_never_published(self):
        self.new["stats"]["sources"]["recipes"] = 499
        for days in (0, 30):
            decision = self.decide(days=days, publish_now=True)
            self.assertEqual(decision.outcome, "failed")
            self.assertIn("recipes shrank from 1000 to 499", decision.reasons[0])

    def test_invalid_data_is_never_published(self):
        self.new["derivedItems"][0]["clog_dependencies"] = [[99999]]
        decision = self.decide(publish_now=True)
        self.assertEqual(decision.outcome, "failed")
        self.assertIn("unknown Collection Log item 99999", decision.reasons[0])
        # Also on the first publication
        self.assertEqual(publish.decide(None, self.new, None, NOW.date()).outcome, "failed")

    def test_failure_keeps_the_hold(self):
        hold = {"since": "2026-11-30", "kinds": ["ids_added"]}
        self.new["stats"]["sources"]["recipes"] = 0
        self.assertEqual(self.decide(hold).hold, hold)


class ChangelogTest(DataTest):
    def entry(self, reasons=()):
        self.new["revision"] = 2
        return publish.changelog_entry(self.old, self.new, NOW.date(), list(reasons))

    def test_first_publication(self):
        self.new["revision"] = 1
        text = publish.changelog_entry(None, self.new, NOW.date(), ["first publication"])
        self.assertTrue(text.startswith("## [Revision 1] - 2026-12-01\n\n### Added\n"))
        self.assertIn("1000 Collection Log items and 500 derived items", text)

    def test_diff(self):
        self.new["collectionLogItems"]["1001"] = {"name": "Onyx", "tabs": ["T"], "all_ids": [1001]}
        del self.new["collectionLogItems"]["999"]
        self.new["collectionLogItems"]["5"]["craftable_from"] = [[6]]
        add_derived(self.new, 1, start=19544)
        self.new["derivedItems"][-1]["name"] = "Tormented bracelet"
        self.new["derivedItems"][-1]["clog_dependencies"] = [[1, 2]]
        self.new["derivedItems"][0]["clog_dependencies"] = [[2], [3]]
        self.new["derivedItems"][1]["name"] = "Renamed"
        del self.new["derivedItems"][2]
        text = self.entry()
        self.assertEqual(text.split("\n\n### ")[1:], [
            "Added\n\n- Collection Log item Onyx (1001)\n"
            "- Derived item Tormented bracelet (19544): needs `[[1,2]]`",
            "Changed\n\n- Collection Log item Item 5 (5): `craftable_from` `null` → `[[6]]`\n"
            "- Derived item Derived 0 (10000): `clog_dependencies` `[[1]]` → `[[2],[3]]`\n"
            "- Derived item Renamed (10001): `name` `\"Derived 1\"` → `\"Renamed\"`",
            "Removed\n\n- Collection Log item Item 999 (999)\n- Derived item Derived 2 (10002)\n",
        ])

    def test_long_sections_are_cut(self):
        change_requirements(self.new, 150)
        self.assertIn("- and 50 more", self.entry())

    def test_reasons_and_stats_only(self):
        text = self.entry(["Red cape no longer an unsourced cycle"])
        self.assertIn("> Published after review gates flagged: Red cape", text)
        self.assertIn("### Changed\n\n- Source statistics only", text)

    def test_new_entries_go_first(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp, "CHANGELOG.md")
            publish.prepend_changelog(path, "## [Revision 1] - 2026-12-01\n\n- one\n")
            publish.prepend_changelog(path, "## [Revision 2] - 2026-12-02\n\n- two\n")
            text = path.read_text()
        self.assertTrue(text.startswith(publish.CHANGELOG_HEADER))
        self.assertLess(text.index("Revision 2"), text.index("Revision 1"))
        self.assertTrue(text.endswith("- one\n"))
        self.assertNotIn("\n\n\n", text)


class RunTest(unittest.TestCase):
    """Whole runs against a fake builder, which builds self.data."""

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.published = Path(tmp.name)
        self.data = make_data()
        self.calls = []
        patcher = mock.patch.object(publish, "generate", side_effect=self.fake_generate)
        patcher.start()
        self.addCleanup(patcher.stop)

    def fake_generate(self, out, refresh, hash_seed, revision, generated):
        self.calls.append((refresh, hash_seed))
        if isinstance(self.data, Exception):
            raise self.data
        data = {**self.data, "revision": revision, "generated": generated}
        if callable(getattr(self, "per_seed", None)):
            data = self.per_seed(data, hash_seed)
        return json.dumps(data, separators=(",", ":")).encode() + b"\n"

    def run_at(self, days=0, **kwargs):
        return publish.run(self.published, day(days), **kwargs)

    def published_data(self):
        return json.loads((self.published / publish.DATA_FILE).read_text())

    def state(self):
        return json.loads((self.published / publish.STATE_FILE).read_text())

    def snapshot(self):
        return {p.relative_to(self.published): p.read_bytes() for p in self.published.rglob("*") if p.is_file()}

    def test_first_publication(self):
        self.assertEqual(self.run_at().outcome, "published")
        data = self.published_data()
        self.assertEqual((data["schemaVersion"], data["revision"]), (2, 1))
        self.assertEqual(data["generated"], "2026-12-01T04:43:00Z")
        raw = (self.published / "v2" / "clog_restrictions.json").read_text()
        self.assertNotIn(", ", raw)
        self.assertIn("## [Revision 1] - 2026-12-01", (self.published / "CHANGELOG.md").read_text())
        readme = (self.published / "README.md").read_text()
        self.assertIn("CC BY-NC-SA 3.0", readme)
        self.assertIn("Dangeresque/clogman-mode", readme)
        self.assertEqual(self.state(), {"heartbeat": "2026-12-01"})

    def test_two_builds_one_refreshing_one_from_its_cache(self):
        self.run_at()
        self.assertEqual(self.calls, [(True, 1), (False, 2)])
        self.calls.clear()
        self.run_at(refresh=False)
        self.assertEqual(self.calls, [(False, 1), (False, 2)])

    def test_nothing_is_written_if_nothing_changed(self):
        self.run_at()
        before = self.snapshot()
        self.assertEqual(self.run_at(days=1).outcome, "unchanged")
        self.assertEqual(self.snapshot(), before)

    def test_a_change_raises_the_revision_and_is_logged(self):
        self.run_at()
        self.data["derivedItems"][0]["clog_dependencies"] = [[2]]
        self.assertEqual(self.run_at(days=1).outcome, "published")
        self.assertEqual(self.published_data()["revision"], 2)
        changelog = (self.published / "CHANGELOG.md").read_text()
        self.assertLess(changelog.index("[Revision 2] - 2026-12-02"), changelog.index("[Revision 1]"))
        self.assertIn("`clog_dependencies` `[[1]]` → `[[2]]`", changelog)
        self.assertEqual(self.state(), {"heartbeat": "2026-12-02"})

    def test_held_until_it_clears_itself(self):
        self.run_at()
        add_derived(self.data, 100)
        decision = self.run_at(days=1)
        self.assertEqual(decision.outcome, "held")
        self.assertEqual(self.published_data()["revision"], 1)
        self.assertEqual(self.state()["hold"], {"since": "2026-12-02", "kinds": ["ids_added"]})
        before = self.snapshot()
        self.assertEqual(self.run_at(days=2).outcome, "held")
        self.assertEqual(self.snapshot(), before)  # the same hold is not written again
        self.assertEqual(self.run_at(days=4).outcome, "published")
        self.assertEqual(self.published_data()["revision"], 2)
        self.assertEqual(self.state(), {"heartbeat": "2026-12-05"})
        self.assertIn("> Published after review gates flagged: 100 item IDs", (self.published / "CHANGELOG.md").read_text())

    def test_new_kind_of_suspicion_resets_the_timer(self):
        self.run_at()
        add_derived(self.data, 100)
        self.run_at(days=1)
        self.data["stats"]["unsourced_cycles"] = ["Black cape"]
        self.assertEqual(self.run_at(days=3).outcome, "held")
        self.assertEqual(self.state()["hold"]["since"], "2026-12-04")
        self.assertEqual(self.run_at(days=5).outcome, "held")
        self.assertEqual(self.run_at(days=6).outcome, "published")

    def test_hold_is_forgotten_once_things_are_back_to_normal(self):
        self.run_at()
        good = copy.deepcopy(self.data)
        self.data["stats"]["id_conflicts"] = [7, 8]
        self.run_at(days=1)
        self.data = good
        self.assertEqual(self.run_at(days=2).outcome, "unchanged")
        self.assertEqual(self.state(), {"heartbeat": "2026-12-03"})

    def test_publish_now(self):
        self.run_at()
        del self.data["collectionLogItems"]["1000"]
        self.data["derivedItems"] = [e for e in self.data["derivedItems"] if e["clog_dependencies"] != [[1000]]]
        self.assertEqual(self.run_at(days=1).outcome, "held")
        self.assertEqual(self.run_at(days=1, publish_now=True).outcome, "published")
        self.assertNotIn("1000", self.published_data()["collectionLogItems"])
        self.assertNotIn("hold", self.state())

    def assert_fails_touching_nothing(self, reason, days=1, **kwargs):
        before = self.snapshot()
        decision = self.run_at(days=days, **kwargs)
        self.assertEqual(decision.outcome, "failed")
        self.assertIn(reason, "\n".join(decision.reasons))
        self.assertEqual(self.snapshot(), before)

    def test_invalid_data_fails(self):
        self.run_at()
        self.data["stats"]["unresolved_manual_entries"] = ["Mystery output"]
        self.assert_fails_touching_nothing("unresolved manual recipe additions", publish_now=True)

    def test_lost_source_fails(self):
        self.run_at()
        self.data["stats"]["sources"]["items"] = 400
        self.assert_fails_touching_nothing("items shrank from 1000 to 400", publish_now=True)

    def test_builder_crash_fails(self):
        self.run_at()
        self.data = publish.BuildError("the builder exited with status 1")
        self.assert_fails_touching_nothing("exited with status 1")

    def test_result_that_depends_on_the_hash_seed_fails(self):
        def per_seed(data, seed):
            data = copy.deepcopy(data)
            data["derivedItems"][0]["clog_dependencies"] = [[seed]]
            return data
        self.per_seed = per_seed
        self.assert_fails_touching_nothing("different PYTHONHASHSEED", days=0)
        self.assertFalse((self.published / publish.STATE_FILE).exists())

    def test_failure_on_first_publication_publishes_nothing(self):
        self.data["collectionLogItems"] = {}
        self.assertEqual(self.run_at().outcome, "failed")
        self.assertEqual(self.snapshot(), {})

    def test_heartbeat(self):
        self.run_at()
        self.assertEqual(self.run_at(days=19).outcome, "unchanged")
        self.assertEqual(self.state(), {"heartbeat": "2026-12-01"})
        self.run_at(days=20)
        self.assertEqual(self.state(), {"heartbeat": "2026-12-21"})


class MainTest(unittest.TestCase):
    def test_exit_status_and_summary(self):
        with tempfile.TemporaryDirectory() as tmp:
            summary = Path(tmp, "summary.md")
            for outcome, status in (("published", 0), ("held", 0), ("failed", 1)):
                hold = {"since": "2026-12-01", "kinds": ["ids_added"]} if outcome == "held" else None
                decision = publish.Decision(outcome, ["why"], hold)
                with mock.patch.object(publish, "run", return_value=decision), \
                        mock.patch.dict("os.environ", {"GITHUB_STEP_SUMMARY": str(summary)}), \
                        mock.patch("sys.stdout"):
                    self.assertEqual(publish.main([tmp]), status)
            text = summary.read_text()
        self.assertIn("Data held, to be published on 2026-12-04", text)
        self.assertIn("Data failed\n- why", text)

    def test_long_lists_are_cut(self):
        text = publish.report(publish.Decision("failed", [str(i) for i in range(60)]))
        self.assertTrue(text.endswith("- 49\n- and 10 more"))


@unittest.skipUnless(all((CACHE_DIR / f"{name}.json").exists() for name in SOURCE_FILES), "no cached wiki data")
class LiveDryRunTest(unittest.TestCase):
    """publish.py --use-cache on the real cached wiki data, into an empty data branch, twice."""

    def test_publishes_revision_1_then_nothing(self):
        with tempfile.TemporaryDirectory() as tmp:
            command = [sys.executable, str(GENERATOR / "publish.py"), tmp, "--use-cache"]
            first = subprocess.run(command, cwd=GENERATOR, capture_output=True, text=True)
            self.assertEqual(first.returncode, 0, first.stdout + first.stderr)
            self.assertIn("Data published", first.stdout)
            data = json.loads(Path(tmp, "v2", "clog_restrictions.json").read_text())
            self.assertEqual((data["schemaVersion"], data["revision"]), (2, 1))
            self.assertIn("[Revision 1]", Path(tmp, "CHANGELOG.md").read_text())
            files = {p.name: p.read_bytes() for p in Path(tmp).rglob("*") if p.is_file()}

            second = subprocess.run(command, cwd=GENERATOR, capture_output=True, text=True)
            self.assertEqual(second.returncode, 0, second.stdout + second.stderr)
            self.assertIn("Data unchanged", second.stdout)
            self.assertEqual({p.name: p.read_bytes() for p in Path(tmp).rglob("*") if p.is_file()}, files)


if __name__ == "__main__":
    unittest.main()
