"""
Golden regression checks on real wiki data. They run when generator/cache
holds a fetched copy of every source (run clog_dependency_builder.py once) and
are skipped otherwise, so the suite needs no network.
"""
import json
import unittest
from pathlib import Path

import fixtures  # noqa: F401  (puts the generator on sys.path)

from clog_dependency_builder import CACHE_DIR, KNOWN_SELF_ID_CLOG_SLOTS, Model, Sources, build_output, validate_output

GENERATOR = Path(__file__).resolve().parent.parent

# The plugin's PohFixture table: each house fixture is locked by the item that builds it
POH_FIXTURE_ITEMS = {
    "text:ornate rejuvenation pool": 12905,  # Anti-venom(4)
    "text:occult altar": 26945,  # Pharaoh's sceptre (uncharged)
    "text:ancient altar": 26945,
    "text:obelisk (construction)": 21804,  # Ancient crystal
    "text:mounted xeric's talisman": 13392,  # Xeric's talisman (inert)
}

# Every item each curated Sailing facility in SailingFacility.java needs, by its facility key
SAILING_FACILITY_ITEMS = {
    "text:dragon cannon": (31406, 31996, 32115),  # Dragon nails, Dragon metal sheet, Dragon cannon barrel
    "text:dragon salvaging hook": (31406, 31961, 31996),  # + Broken dragon hook
    "text:cotton trawling net": (31959,),  # Ray barbs
    "text:hemp trawling net": (31959,),
    "text:gale catcher": (31952,),  # Swift albatross feather
    "text:fathom pearl": (31406, 31946, 31996),  # + Echo pearl
    "text:chum spreader": (31954,),  # Narwhal horn
    "text:greater teleport focus (facility)": (31949,),  # Bottled storm
    "text:dragon keel": (32017,),  # Dragon keel parts, which also drop
    "text:dragon helm": (31996,),
    "text:rosewood mast and cotton sails": (31406,),
    "text:fremennik sail": (35029,),  # Fremennik sail fabric
    "text:ghostly sail": (35031,),  # Ghostly sail fabric
    "text:rosewood cargo hold": (31406,),
}

SOURCE_FILES = ("collection_log", "recipes", "items", "shop_lines", "drop_lines", "ge_items", "item_options")


@unittest.skipUnless(all((CACHE_DIR / f"{name}.json").exists() for name in SOURCE_FILES), "no cached wiki data")
class TestLiveData(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        data = {name: json.loads((CACHE_DIR / f"{name}.json").read_text()) for name in SOURCE_FILES}
        sources = Sources(**data)
        manual = json.loads((GENERATOR / "manual_recipe_additions.json").read_text())
        cls.output = build_output(sources, manual, 0, "2026-01-01T00:00:00Z")
        cls.model = Model(sources, manual)
        cls.model.link()
        cls.clog = cls.output["collectionLogItems"]
        cls.derived = {i: e for e in cls.output["derivedItems"] for i in e["item_ids"]}

    def deps(self, item_id):
        return self.derived[item_id]["clog_dependencies"]

    def assertFree(self, *item_ids):
        for item_id in item_ids:
            self.assertNotIn(item_id, self.derived, item_id)
            self.assertFalse(any(item_id in e["all_ids"] for e in self.clog.values()), item_id)

    def test_every_invariant_holds(self):
        self.assertEqual(validate_output(self.output), [])
        self.assertEqual(self.output["stats"]["unresolved_manual_entries"], [])

    def test_trailblazer_reloaded_infernal_tools(self):
        stone = 13233
        for item_id, tool in ((30342, 21028), (30343, 21028), (30345, 11920), (30346, 11920), (30347, 6739), (30348, 6739)):
            self.assertEqual(self.deps(item_id), [sorted([tool, stone])], item_id)

    def test_charged_weapons_follow_their_slots(self):
        self.assertEqual(self.deps(22325), [[22486]])  # Scythe of vitur
        self.assertEqual(self.deps(27610), [[27614]])  # Venator bow
        self.assertEqual(self.deps(30434), [[27614]])  # Echo venator bow
        self.assertFree(22664)  # Scythe of vitur (rotten)

    def test_amulet_of_rancour_s(self):
        self.assertEqual(self.deps(29804), self.deps(29801))
        self.assertEqual(self.deps(29804), [[6573, 19529, 29799]])

    def test_ornament_kits_need_the_item_and_the_kit(self):
        self.assertEqual(self.deps(12806), [[11931, 11932, 11933, 12802]])  # Malediction ward (or)
        self.assertEqual(self.deps(12807), [[11928, 11929, 11930, 12802]])  # Odium ward (or)
        self.assertEqual(self.deps(12796), [[11787, 12798]])  # Mystic steam staff (or)
        self.assertEqual(self.deps(24227), [[4153, 12849, 24229]])  # Granite maul (ornate handle, clamp)
        self.assertEqual(self.derived[12765]["name"], "Dark bow (green)")

    def test_graceful_slots_do_not_share_ids(self):
        self.assertEqual(self.clog["11850"]["all_ids"], [11850, 11851])
        self.assertEqual(self.clog["21061"]["all_ids"], [21061, 21063])
        self.assertEqual(self.clog["30045"]["all_ids"], [30045, 30047])

    def test_placeholder_and_self_id_slots(self):
        self.assertIn(12019, self.clog["25627"]["all_ids"])  # Coal bag
        self.assertEqual(self.output["stats"]["self_id_clog_slots"], sorted(KNOWN_SELF_ID_CLOG_SLOTS))
        for clog_id in KNOWN_SELF_ID_CLOG_SLOTS:
            self.assertEqual(self.clog[str(clog_id)]["all_ids"], [clog_id])

    def test_shop_sold_items_are_free(self):
        self.assertFree(23983, 23991, 9194)  # Crystal bow, Crystal shield, Onyx bolt tips
        # A shop sells the Ithell crown, so no crown is restricted
        self.assertFree(23911, 23913, 23915, 23917, 23919, 23921, 23923, 23925)

    def test_manual_additions(self):
        self.assertEqual(self.deps(25481), [[25476]])  # Runescroll of bloodbark
        self.assertEqual(self.deps(25404), [[3470, 25476]])  # Bloodbark body
        self.assertEqual(self.derived[25404]["clog_dependencies_drop_free"], [[25476]])
        self.assertEqual(self.deps(30856), [[30765]])  # Malformed infernal blend

    def test_poh_fixtures_need_what_their_items_need(self):
        strict, drop_free = self.model.strict(), self.model.drop_free()
        for key, item_id in POH_FIXTURE_ITEMS.items():
            self.assertIn(key, self.model.facilities, key)
            if str(item_id) in self.clog:
                expected = expected_free = [[item_id]]
            else:
                entry = self.derived[item_id]
                expected = entry["clog_dependencies"]
                expected_free = entry.get("clog_dependencies_drop_free", expected)
            self.assertEqual(set(strict.deps(key)), {frozenset(s) for s in expected}, key)
            self.assertEqual(set(drop_free.deps(key)), {frozenset(s) for s in expected_free}, key)

    def _item_deps(self, item_id, drop_free):
        if str(item_id) in self.clog:
            return [frozenset([item_id])]
        entry = self.derived[item_id]
        deps = entry["clog_dependencies"]
        if drop_free:
            deps = entry.get("clog_dependencies_drop_free", deps)
        # The output writes "needs no Collection Log item" as no ways at all
        return [frozenset(s) for s in deps] or [frozenset()]

    @staticmethod
    def _all_of(options_per_item):
        # Needing every item: one way to get each, with any way that needs more than another dropped
        combined = {frozenset()}
        for options in options_per_item:
            combined = {have | option for have in combined for option in options}
        return {s for s in combined if not any(other < s for other in combined)}

    def test_sailing_facilities_need_what_their_items_need(self):
        strict, drop_free = self.model.strict(), self.model.drop_free()
        for key, item_ids in SAILING_FACILITY_ITEMS.items():
            self.assertIn(key, self.model.facilities, key)
            expected = self._all_of(self._item_deps(i, False) for i in item_ids)
            expected_free = self._all_of(self._item_deps(i, True) for i in item_ids)
            self.assertEqual(set(strict.deps(key)), expected, key)
            self.assertEqual(set(drop_free.deps(key)), expected_free, key)


if __name__ == "__main__":
    unittest.main()
