import copy
import io
import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

from fixtures import clog, item, recipe, sources

import clog_dependency_builder as builder
from clog_dependency_builder import (
    MAX_DEPENDENCY_SETS, Model, WikiClient, build_output, canonical, parse_infobox_options, validate_output,
)

GENERATOR = Path(__file__).resolve().parent.parent
GENERATED = "2026-01-01T00:00:00Z"


def build(src, manual=None, revision=0):
    return build_output(src, manual or {}, revision, GENERATED)


def derived(output, name):
    """The derived entry of that name, or None if the item is not restricted."""
    matches = [e for e in output["derivedItems"] if e["name"] == name]
    assert len(matches) <= 1, matches
    return matches[0] if matches else None


def owner(output, item_id):
    """Where an item ID ends up: ("clog", id) or ("derived", name) or None."""
    for clog_id, entry in output["collectionLogItems"].items():
        if item_id in entry["all_ids"]:
            return "clog", int(clog_id)
    for entry in output["derivedItems"]:
        if item_id in entry["item_ids"]:
            return "derived", entry["name"]
    return None


def entry_of(output, item_id):
    """The derived entry that owns an item ID."""
    return next(e for e in output["derivedItems"] if item_id in e["item_ids"])


def fs(*sets):
    return [frozenset(s) for s in sets]


class TestCanonical(unittest.TestCase):
    def test_keeps_subset_minimal_sets_only(self):
        self.assertEqual(canonical(fs({1}, {2, 3}, {1, 2})), fs({1}, {2, 3}))

    def test_sorted_by_size_then_members(self):
        self.assertEqual(canonical(fs({5, 6}, {9}, {2, 3}, {4})), fs({4}, {9}, {2, 3}, {5, 6}))

    def test_empty_set_absorbs_everything(self):
        self.assertEqual(canonical(fs({1}, set())), fs(set()))


# Clog items A (1), B (2), C (3), on pages of their own
ABC_ITEMS = [item("A", [1]), item("B", [2]), item("C", [3])]
ABC_CLOGS = [clog(1, "A"), clog(2, "B"), clog(3, "C")]


class TestResolution(unittest.TestCase):
    def test_alternatives_of_different_sizes_are_all_kept(self):
        src = sources(items=ABC_ITEMS + [item("X", [10], tradeable=True)], clogs=ABC_CLOGS,
                      recipes=[recipe("X", ["A"]), recipe("X", ["B", "C"]), recipe("X", ["A", "B"])])
        self.assertEqual(derived(build(src), "X")["clog_dependencies"], [[1], [2, 3]])

    def test_any_clog_free_recipe_frees_the_item(self):
        src = sources(items=ABC_ITEMS + [item("X", [10], tradeable=True), item("Log", [20])], clogs=ABC_CLOGS,
                      recipes=[recipe("X", ["A"]), recipe("X", ["Log"])])
        self.assertIsNone(derived(build(src), "X"))

    def test_dependencies_are_transitive(self):
        src = sources(items=ABC_ITEMS + [item("X", [10], tradeable=True), item("Y", [11], tradeable=True)], clogs=ABC_CLOGS,
                      recipes=[recipe("X", ["A", "Coins"]), recipe("Y", ["X", "B"])])
        self.assertEqual(derived(build(src), "Y")["clog_dependencies"], [[1, 2]])

    def test_sets_are_sorted_before_the_cap(self):
        clogs = [clog(i, f"Clog {i}") for i in range(1, 61)]
        items = [item(f"Clog {i}", [i]) for i in range(1, 61)] + [item("X", [100], tradeable=True)]
        recipes = [recipe("X", [f"Clog {i}"]) for i in range(60, 0, -1)] + [recipe("X", ["Clog 1", "Clog 2"])]
        deps = derived(build(sources(items=items, clogs=clogs, recipes=recipes)), "X")["clog_dependencies"]
        self.assertEqual(deps, [[i] for i in range(1, MAX_DEPENDENCY_SETS + 1)])

    def test_a_recipe_cannot_satisfy_itself(self):
        # Crystal helm <-> Crystal helm (Iorwerth): reverting the recolour
        # needs the recolour, which needs the helm, which needs the seed
        items = [item("Crystal armour seed", [23956]), item("Crystal helm", [23971], tradeable=True),
                 item("Crystal helm (Iorwerth)", [23911], name="Crystal helm")]
        recipes = [
            recipe("Crystal helm", ["Crystal armour seed", "Crystal shard"]),
            recipe("Crystal helm", ["Crystal helm (Iorwerth)"]),
            recipe("Crystal helm (Iorwerth)", ["Crystal helm", "Iorwerth crystal"]),
        ]
        output = build(sources(items=items, recipes=recipes, clogs=[clog(23956, "Crystal armour seed")], ge=[23971]))
        self.assertEqual(owner(output, 23971), ("derived", "Crystal helm"))
        self.assertEqual(derived(output, "Crystal helm")["clog_dependencies"], [[23956]])
        self.assertEqual(derived(output, "Crystal helm (Iorwerth)")["clog_dependencies"], [[23956]])

    def test_self_loop_alone_is_no_way_to_make_an_item(self):
        src = sources(items=ABC_ITEMS + [item("X", [10], tradeable=True)], clogs=ABC_CLOGS,
                      recipes=[recipe("X", ["X", "Coins"]), recipe("X", ["A"])])
        self.assertEqual(derived(build(src), "X")["clog_dependencies"], [[1]])


class TestUnsourcedCycles(unittest.TestCase):
    CAPES = [item("Red cape", [1007], tradeable=True), item("Blue cape", [1021], tradeable=True)]
    CAPE_RECIPES = [recipe("Red cape", ["Blue cape", "Red dye"]), recipe("Blue cape", ["Red cape", "Blue dye"])]

    def test_items_only_made_from_each_other_are_base_items(self):
        output = build(sources(items=self.CAPES, recipes=self.CAPE_RECIPES))
        self.assertIsNone(derived(output, "Red cape"))
        self.assertEqual(output["stats"]["unsourced_cycles"], ["Blue cape", "Red cape"])

    def test_something_made_from_a_circle_member_still_counts_its_other_materials(self):
        items = self.CAPES + [item("A", [1]), item("Cape of A", [50], tradeable=True)]
        output = build(sources(items=items, clogs=[clog(1, "A")],
                               recipes=self.CAPE_RECIPES + [recipe("Cape of A", ["Red cape", "A"])]))
        self.assertEqual(derived(output, "Cape of A")["clog_dependencies"], [[1]])
        self.assertNotIn("Cape of A", output["stats"]["unsourced_cycles"])

    def test_crystal_crown_circle(self):
        names = ["Ithell", "Cadarn", "Amlodd"]
        items = [item(f"Crystal crown ({n})", [27000 + i], name="Crystal crown") for i, n in enumerate(names)]
        recipes = [recipe(f"Crystal crown ({n})", [f"Crystal crown ({o})", f"Crystal of {n}"])
                   for n in names for o in names if o != n]
        output = build(sources(items=items, recipes=recipes))
        self.assertEqual(output["stats"]["unsourced_cycles"], ["Crystal crown (Amlodd)", "Crystal crown (Cadarn)", "Crystal crown (Ithell)"])
        # A shop selling one crown is the circle's way in, so it is no circle
        output = build(sources(items=items, recipes=recipes, shops=["Crystal crown (Ithell)"]))
        self.assertEqual(output["stats"]["unsourced_cycles"], [])
        self.assertEqual(output["derivedItems"], [])


class TestShops(unittest.TestCase):
    def test_shop_sold_non_clog_items_are_free(self):
        items = [item("Crystal weapon seed", [4207]), item("Crystal bow", [23983], tradeable=True),
                 item("Crystal shield", [23991], tradeable=True), item("Onyx", [6573]),
                 item("Onyx bolt tips", [9194], tradeable=True), item("Onyx bolts", [9342], tradeable=True)]
        recipes = [recipe("Crystal bow", ["Crystal weapon seed", "Crystal shard"]),
                   recipe("Crystal shield", ["Crystal weapon seed", "Crystal shard"]),
                   recipe("Onyx bolt tips", ["Onyx"]), recipe("Onyx bolts", ["Onyx bolt tips", "Runite bolts"])]
        clogs = [clog(4207, "Crystal weapon seed"), clog(6573, "Onyx")]
        strict = build(sources(items=items, recipes=recipes, clogs=clogs))
        self.assertEqual([e["name"] for e in strict["derivedItems"]], ["Onyx bolt tips", "Onyx bolts", "Crystal bow", "Crystal shield"])
        output = build(sources(items=items, recipes=recipes, clogs=clogs, shops=["Crystal bow", "Crystal shield", "Onyx bolt tips"]))
        self.assertEqual(output["derivedItems"], [])

    def test_shop_buyable_clog_items_are_flagged_not_freed(self):
        items = [item("Uncut onyx", [6571]), item("Onyx", [6573]), item("Onyx amulet", [6581], tradeable=True)]
        recipes = [recipe("Onyx", ["Uncut onyx", "Chisel"]), recipe("Onyx amulet", ["Onyx", "Gold bar"])]
        output = build(sources(items=items, recipes=recipes, clogs=[clog(6571, "Uncut onyx"), clog(6573, "Onyx")],
                               shops=["Uncut onyx", "Uncut onyx"]))
        self.assertTrue(output["collectionLogItems"]["6571"]["shop_buyable"])
        self.assertNotIn("shop_buyable", output["collectionLogItems"]["6573"])
        self.assertEqual(derived(output, "Onyx amulet")["clog_dependencies"], [[6573]])
        self.assertEqual(output["collectionLogItems"]["6573"]["craftable_from"], [[6571]])

    def test_only_lines_with_a_seller_count(self):
        src = sources(items=[item("Uncut onyx", [6571])], clogs=[clog(6571, "Uncut onyx")])
        src.shop_lines = [{"sold_item": "Uncut onyx", "sold_by": ""}]
        self.assertNotIn("shop_buyable", build(src)["collectionLogItems"]["6571"])

    def test_same_named_slots_are_flagged_separately(self):
        items = [item("Graceful hood", [11850]), item("Graceful hood (Agility Arena)", [21061], name="Graceful hood")]
        output = build(sources(items=items, clogs=[clog(11850, "Graceful hood"), clog(21061, "Graceful hood")], shops=["Graceful hood"]))
        self.assertTrue(output["collectionLogItems"]["11850"].get("shop_buyable"))
        self.assertNotIn("shop_buyable", output["collectionLogItems"]["21061"])


BARK_ITEMS = [
    item("Fine cloth", [3470]), item("Bloody notes", [25476]),
    item("Splitbark body", [3387], tradeable=True), item("Splitbark boots", [3393], tradeable=True),
    item("Bloodbark body", [25404]), item("Bloodbark boots", [25416]),
    item("Runescroll of bloodbark", [25481], tradeable=True),
]
BARK_RECIPES = [
    recipe("Splitbark body", ["Fine cloth", "Bark"]), recipe("Splitbark boots", ["Fine cloth", "Bark"]),
    recipe("Bloodbark body", ["Splitbark body", "Blood rune"]), recipe("Bloodbark boots", ["Splitbark boots", "Blood rune"]),
]
BARK_CLOGS = [clog(3470, "Fine cloth"), clog(25476, "Bloody notes")]
BARK_MANUAL = {
    "Runescroll of bloodbark": {"recipes": [["Bloody notes"]], "ignore_drop_sources": True},
    "Bloodbark body": {"extra_materials": ["Runescroll of bloodbark"]},
    "Bloodbark boots": {"extra_materials": ["Runescroll of bloodbark"]},
}


class TestDropFree(unittest.TestCase):
    def test_drop_free_dependencies(self):
        output = build(sources(items=BARK_ITEMS, recipes=BARK_RECIPES, clogs=BARK_CLOGS,
                               drops=["Splitbark body", "Runescroll of bloodbark"]), BARK_MANUAL)
        splitbark = derived(output, "Splitbark body")
        self.assertEqual(splitbark["clog_dependencies"], [[3470]])
        self.assertTrue(splitbark["drop_obtainable"])
        # Unrestricted when drops count as free
        self.assertEqual(splitbark["clog_dependencies_drop_free"], [])
        # Only the scroll is left, as its own drops are ignored
        bloodbark = derived(output, "Bloodbark body")
        self.assertEqual(bloodbark["clog_dependencies"], [[3470, 25476]])
        self.assertEqual(bloodbark["clog_dependencies_drop_free"], [[25476]])
        self.assertNotIn("drop_obtainable", bloodbark)
        # Unchanged, so omitted
        self.assertNotIn("clog_dependencies_drop_free", derived(output, "Bloodbark boots"))
        self.assertNotIn("clog_dependencies_drop_free", derived(output, "Runescroll of bloodbark"))
        self.assertTrue(derived(output, "Runescroll of bloodbark")["drop_obtainable"])
        self.assertEqual(output["stats"]["counts"]["derived_items_unrestricted_if_drops_free"], 1)

    def test_a_dropped_state_of_a_clog_item_is_not_free(self):
        # Getting the charged staff as a drop is what fills the slot
        items = [item("Tumeken's shadow", [27277], name="Tumeken's shadow (uncharged)", tradeable=True),
                 item("Tumeken's shadow", [27275], default=False)]
        output = build(sources(items=items, clogs=[clog(27277, "Tumeken's shadow (uncharged)")],
                               drops=["Tumeken's shadow (uncharged)", "Tumeken's shadow"]))
        entry = derived(output, "Tumeken's shadow")
        self.assertEqual(entry["clog_dependencies"], [[27277]])
        self.assertNotIn("clog_dependencies_drop_free", entry)


class TestPageSiblings(unittest.TestCase):
    SCYTHE = [
        item("Scythe of vitur", [22486], name="Scythe of vitur (uncharged)", version="Uncharged"),
        item("Scythe of vitur", [22325], version="Charged", default=False, tradeable=False),
        item("Scythe of vitur (rotten)", [22664], name="Scythe of vitur"),
    ]

    def test_a_charged_state_follows_its_slot_and_a_copy_elsewhere_does_not(self):
        output = build(sources(items=self.SCYTHE, clogs=[clog(22486, "Scythe of vitur (uncharged)")], ge=[22486],
                               options={"Scythe of vitur (rotten)": {"scythe of vitur": ["wield"]}}))
        self.assertEqual(derived(output, "Scythe of vitur")["clog_dependencies"], [[22486]])
        self.assertIsNone(owner(output, 22664))
        self.assertEqual(output["stats"]["counts"]["items_linked_to_page_siblings"], 1)

    def test_linking_repeats_until_nothing_changes(self):
        items = [item("A", [1]), item("Thing", [10], tradeable=True), item("Thing", [11], name="Thing (l)", default=False),
                 item("Other", [20], tradeable=True), item("Other", [21], name="Other (broken)", default=False)]
        recipes = [recipe("Thing", ["A"]), recipe("Other", ["Thing (l)"])]
        output = build(sources(items=items, clogs=[clog(1, "A")], recipes=recipes))
        self.assertEqual(derived(output, "Other (broken)")["clog_dependencies"], [[1]])

    def test_not_linked_when_a_sibling_is_free(self):
        items = [item("A", [1]), item("Pot", [10], tradeable=True), item("Pot", [11], name="Pot (free)", default=False),
                 item("Pot", [12], name="Pot (state)", default=False)]
        recipes = [recipe("Pot", ["A"]), recipe("Pot (free)", ["Water"])]
        self.assertIsNone(owner(build(sources(items=items, clogs=[clog(1, "A")], recipes=recipes)), 12))

    def test_not_linked_when_sold_in_a_shop(self):
        items = [item("A", [1]), item("Thing", [10], tradeable=True), item("Thing", [11], name="Thing (l)", default=False)]
        output = build(sources(items=items, clogs=[clog(1, "A")], recipes=[recipe("Thing", ["A"])], shops=["Thing (l)"]))
        self.assertIsNone(owner(output, 11))

    def test_not_linked_when_a_sibling_is_sold_in_a_shop(self):
        items = [item("A", [1]), item("Thing", [10], tradeable=True), item("Thing", [11], name="Thing (shop)", default=False),
                 item("Thing", [12], name="Thing (l)", default=False)]
        output = build(sources(items=items, clogs=[clog(1, "A")], recipes=[recipe("Thing", ["A"])], shops=["Thing (shop)"]))
        self.assertIsNone(owner(output, 12))

    def test_not_linked_to_what_it_is_an_ingredient_of(self):
        items = [item("A", [1]), item("Mix", [10], tradeable=True), item("Mix", [11], name="Herb", default=False)]
        output = build(sources(items=items, clogs=[clog(1, "A")], recipes=[recipe("Mix", ["Herb", "A"])]))
        self.assertIsNone(owner(output, 11))


TR_ITEMS = [
    item("Dragon axe", [6739], tradeable=True), item("Smouldering stone", [13233], tradeable=True),
    item("Infernal axe", [13241], version="Charged"),
    item("Infernal axe", [13242], name="Infernal axe (uncharged)", version="Uncharged", default=False, tradeable=True),
    item("Infernal axe (or)", [25066]),
    item("Infernal axe (or) (Trailblazer Reloaded)", [30347], name="Infernal axe (or)", version="Charged"),
    item("Infernal axe (or) (Trailblazer Reloaded)", [30348], name="Infernal axe (uncharged)", version="Uncharged", default=False),
    item("Crystal axe", [23673], tradeable=True), item("Crystal axe (The Gauntlet)", [23862], name="Crystal axe"),
    item("Crystal tool seed", [23953]),
]
TR_RECIPES = [
    recipe("Infernal axe", ["Dragon axe", "Smouldering stone"], sub="Infernal axe#Uncharged"),
    recipe("Infernal axe (or)", ["Infernal axe", "Infernal axe ornament kit"]),
    recipe("Crystal axe", ["Crystal tool seed", "Dragon axe"]),
]
TR_CLOGS = [clog(6739, "Dragon axe"), clog(13233, "Smouldering stone"), clog(23953, "Crystal tool seed")]
TR_OPTIONS = {
    "Infernal axe (or) (Trailblazer Reloaded)": {"infernal axe (or)": ["check", "revert", "wield"], "infernal axe (uncharged)": ["revert", "wield"]},
    "Crystal axe (The Gauntlet)": {"crystal axe": ["drop", "wield"]},
}


class TestRevertLinks(unittest.TestCase):
    def test_trailblazer_reloaded_items_follow_what_they_revert_to(self):
        output = build(sources(items=TR_ITEMS, recipes=TR_RECIPES, clogs=TR_CLOGS, options=TR_OPTIONS))
        for item_id in (30347, 30348):
            self.assertEqual(entry_of(output, item_id)["clog_dependencies"], [[6739, 13233]], item_id)
        self.assertEqual(entry_of(output, 30347)["name"], "Infernal axe (or) (Trailblazer Reloaded)")
        self.assertEqual(entry_of(output, 30348)["item_ids"], [30348])
        # The uncharged state then follows the charged one as its page sibling
        self.assertEqual(output["stats"]["counts"]["items_linked_by_revert"], 1)

    def test_no_revert_option_no_link(self):
        output = build(sources(items=TR_ITEMS, recipes=TR_RECIPES, clogs=TR_CLOGS, options=TR_OPTIONS))
        self.assertEqual(owner(output, 23673), ("derived", "Crystal axe"))
        self.assertIsNone(owner(output, 23862))

    def test_missing_options_fail_loudly(self):
        with self.assertRaises(RuntimeError):
            build(sources(items=TR_ITEMS, recipes=TR_RECIPES, clogs=TR_CLOGS, options={}))

    def test_options_are_fetched_when_a_fetcher_is_given(self):
        src = sources(items=TR_ITEMS, recipes=TR_RECIPES, clogs=TR_CLOGS, options={})
        asked = []

        def fetch(titles):
            asked.extend(titles)
            return {t: TR_OPTIONS.get(t, {}) for t in titles}

        Model(src, {}, fetch_options=fetch).link()
        self.assertIn("Infernal axe (or) (Trailblazer Reloaded)", asked)
        self.assertIn("Crystal axe (The Gauntlet)", asked)
        self.assertEqual(derived(build(src), "Infernal axe (or) (Trailblazer Reloaded)")["clog_dependencies"], [[6739, 13233]])


class TestManualAdditions(unittest.TestCase):
    def test_unresolved_entries_fail_validation(self):
        manual = {"No such item": {"recipes": [["A"]]}, "A": {"recipes": [["No such material"]]}}
        output = build(sources(items=ABC_ITEMS, clogs=ABC_CLOGS), manual)
        self.assertEqual(output["stats"]["unresolved_manual_entries"], ["item: No such item", "material of A: No such material"])
        self.assertTrue(any("unresolved manual" in e for e in validate_output(output)))

    def test_extra_materials_need_an_existing_recipe(self):
        output = build(sources(items=ABC_ITEMS + [item("X", [10])], clogs=ABC_CLOGS), {"X": {"extra_materials": ["A"]}})
        self.assertEqual(output["stats"]["unresolved_manual_entries"], ["extra materials for X, which has no recipe"])

    def test_an_entry_must_change_something(self):
        output = build(sources(items=ABC_ITEMS, clogs=ABC_CLOGS), {"A": {"reason": "nothing"}})
        self.assertEqual(output["stats"]["unresolved_manual_entries"], ["item: A (no recipes or extra_materials)"])

    def test_the_shipped_file_resolves_against_the_items_it_names(self):
        manual = json.loads((GENERATOR / "manual_recipe_additions.json").read_text())
        names = set(manual)
        for entry in manual.values():
            self.assertIn("reason", entry)
            for recipe_materials in entry.get("recipes", []):
                names.update(recipe_materials)
            names.update(entry.get("extra_materials", []))
        items = [item(name, [1000 + i]) for i, name in enumerate(sorted(names))]
        # Give the armour pieces the splitbark recipe the wiki has
        recipes = [recipe(n, ["Splitbark body"]) for n in manual if "bark " in n]
        output = build(sources(items=items + [item("Splitbark body", [999])], recipes=recipes), manual)
        self.assertEqual(output["stats"]["unresolved_manual_entries"], [])
        for retired in ("manual_recipes.json", "manual_dependency_overrides.json", "manual_candidate_decisions.json"):
            self.assertFalse((GENERATOR / retired).exists(), retired)


class TestPruning(unittest.TestCase):
    def _output(self, **overrides):
        items = [
            item("Quiver", [1], tradeable=overrides.get("clog_tradeable", False)),
            item("Quiver (l)", [2], tradeable=overrides.get("item_tradeable", False)),
        ]
        return build(sources(items=items, clogs=[clog(1, "Quiver")], recipes=[recipe("Quiver (l)", ["Quiver"])],
                             shops=["Quiver"] if overrides.get("shop") else [], ge=overrides.get("ge", [])))

    def test_untradeable_from_untradeable_is_pruned(self):
        output = self._output()
        self.assertIsNone(derived(output, "Quiver (l)"))
        self.assertEqual(output["stats"]["counts"]["redundant_untradeable_items_pruned"], 1)

    def test_kept_when_tradeable(self):
        self.assertIsNotNone(derived(self._output(item_tradeable=True), "Quiver (l)"))

    def test_kept_when_a_dependency_is_tradeable(self):
        self.assertIsNotNone(derived(self._output(clog_tradeable=True), "Quiver (l)"))

    def test_kept_when_a_dependency_is_shop_buyable(self):
        self.assertIsNotNone(derived(self._output(shop=True), "Quiver (l)"))

    def test_ge_items_count_as_tradeable_without_the_wiki_flag(self):
        output = self._output(ge=[2])
        self.assertIsNotNone(derived(output, "Quiver (l)"))
        self.assertEqual(output["stats"]["counts"]["ge_items_without_wiki_tradeable_flag"], 1)

    def test_kept_when_a_tradeable_intermediate_is_gated(self):
        items = [item("Leviathan's lure", [1]), item("Soulreaper axe", [28338], tradeable=True), item("Soulreaper axe (o)", [33000])]
        recipes = [recipe("Soulreaper axe", ["Leviathan's lure"]), recipe("Soulreaper axe (o)", ["Soulreaper axe", "Ornament kit"])]
        output = build(sources(items=items, recipes=recipes, clogs=[clog(1, "Leviathan's lure")]))
        self.assertEqual(derived(output, "Soulreaper axe (o)")["clog_dependencies"], [[1]])


class TestCraftableFrom(unittest.TestCase):
    def test_self_loops_are_excluded(self):
        items = [item("Oathplate shards", [30765]), item("Oathplate helm", [30750]),
                 item("Dragon pickaxe", [11920], version="Normal"),
                 item("Dragon pickaxe", [12297], name="Dragon pickaxe (broken)", version="Broken", default=False)]
        recipes = [recipe("Oathplate helm", ["Oathplate shards"]), recipe("Oathplate shards", ["Oathplate helm"]),
                   recipe("Dragon pickaxe", ["Dragon pickaxe (broken)", "Coins"])]
        clogs = [clog(30765, "Oathplate shards"), clog(30750, "Oathplate helm"), clog(11920, "Dragon pickaxe")]
        output = build(sources(items=items, recipes=recipes, clogs=clogs))
        self.assertEqual(output["collectionLogItems"]["30765"]["craftable_from"], [[30750]])
        self.assertEqual(output["collectionLogItems"]["30750"]["craftable_from"], [[30765]])
        self.assertNotIn("craftable_from", output["collectionLogItems"]["11920"])


class TestNoIdItems(unittest.TestCase):
    def test_facilities_are_expected_other_items_are_not(self):
        recipes = [recipe("Oak larder", ["A"], skills=["Construction"]), recipe("Mystery thing", ["A"], skills=["Crafting"])]
        output = build(sources(items=ABC_ITEMS, clogs=ABC_CLOGS, recipes=recipes))
        self.assertEqual(output["stats"]["unexpected_no_id_derived_items"], ["mystery thing"])
        self.assertTrue(any("without an item ID" in e for e in validate_output(output)))


class TestOutput(unittest.TestCase):
    def setUp(self):
        items = [item("Graceful hood", [11850]), item("Graceful hood", [11851], version="Worn", default=False),
                 item("Graceful hood (Varlamore)", [30045], name="Graceful hood"),
                 item("Coal bag", [12019]), item("Zenyte shard", [19529], tradeable=True), item("Onyx", [6573], tradeable=True),
                 item("Tormented bracelet", [19544], tradeable=True), item("Amulet of fury", [6585], tradeable=True),
                 item("Ancient page", [11341, 11342, 11399])]
        clogs = [clog(11850, "Graceful hood", ["Rooftop Agility"]), clog(30045, "Graceful hood", ["Colossal Wyrm Agility"]),
                 clog(25627, "Coal bag", ["Motherlode Mine"]), clog(24868, "Golden Armadyl special attack", ["Last Man Standing"]),
                 clog(19529, "Zenyte shard"), clog(6573, "Onyx"), clog(11341, "Ancient page"), clog(11342, "Ancient page")]
        recipes = [recipe("Tormented bracelet", ["Zenyte shard", "Onyx"]), recipe("Amulet of fury", ["Onyx", "Gold bar"])]
        self.output = build(sources(items=items, clogs=clogs, recipes=recipes))

    def test_shape(self):
        o = self.output
        self.assertEqual(list(o), ["schemaVersion", "revision", "generated", "stats", "collectionLogItems", "derivedItems"])
        self.assertEqual((o["schemaVersion"], o["revision"], o["generated"]), (2, 0, GENERATED))
        self.assertEqual(o["collectionLogItems"]["11850"], {"name": "Graceful hood", "tabs": ["Rooftop Agility"], "all_ids": [11850, 11851]})
        self.assertEqual(o["collectionLogItems"]["30045"]["all_ids"], [30045])
        self.assertEqual(o["collectionLogItems"]["25627"]["all_ids"], [12019, 25627])
        self.assertEqual(o["collectionLogItems"]["24868"]["all_ids"], [24868])
        self.assertEqual(o["derivedItems"], [
            {"name": "Amulet of fury", "item_ids": [6585], "clog_dependencies": [[6573]]},
            # An ID that slots sharing one item can't tell apart: any slot is it
            {"name": "Ancient page", "item_ids": [11399], "clog_dependencies": [[11341], [11342]]},
            {"name": "Tormented bracelet", "item_ids": [19544], "clog_dependencies": [[6573, 19529]]},
        ])
        self.assertEqual(o["stats"]["self_id_clog_slots"], [24868])
        self.assertEqual(validate_output(o), [])

    def test_revision_is_recorded(self):
        self.assertEqual(build(sources(items=ABC_ITEMS, clogs=ABC_CLOGS), revision=7)["revision"], 7)

    def test_validation_catches_broken_invariants(self):
        def errors(change):
            broken = copy.deepcopy(self.output)
            change(broken)
            return validate_output(broken)

        self.assertTrue(errors(lambda o: o.update(schemaVersion=1)))
        self.assertTrue(errors(lambda o: o.update(revision=-1)))
        self.assertTrue(errors(lambda o: o["derivedItems"][0]["item_ids"].append(11850)))
        self.assertTrue(errors(lambda o: o["derivedItems"][0]["clog_dependencies"].append([999])))
        self.assertTrue(errors(lambda o: o["derivedItems"][0].update(clog_dependencies_drop_free=[[999]])))
        self.assertTrue(errors(lambda o: o["derivedItems"][0].update(clog_dependencies=[[]])))
        self.assertTrue(errors(lambda o: o["derivedItems"].reverse()))
        self.assertTrue(errors(lambda o: o["collectionLogItems"]["6573"].update(craftable_from=[[999]])))
        self.assertTrue(errors(lambda o: o["collectionLogItems"]["6573"].update(all_ids=[6574])))
        self.assertTrue(errors(lambda o: o["stats"].update(self_id_clog_slots=[24868, 99999])))
        self.assertTrue(errors(lambda o: o.update(revision=True)))
        self.assertTrue(errors(lambda o: o["stats"].update(ambiguous_clog_materials={"chompy bird hat": [1, 2]})))
        self.assertTrue(errors(lambda o: o.update(collectionLogItems={})))

    def test_known_self_id_slots_are_fine(self):
        o = copy.deepcopy(self.output)
        o["stats"]["self_id_clog_slots"] = [24868, 24869, 24870, 24871]
        self.assertEqual(validate_output(o), [])


def write_cache(src, directory):
    """Write sources where WikiClient looks for its cache, so main() runs without the network."""
    directory.mkdir()
    for name, data in (("collection_log", src.collection_log), ("recipes", src.recipes), ("items", src.items),
                       ("shop_lines", src.shop_lines), ("drop_lines", src.drop_lines), ("ge_items", src.ge_items),
                       ("item_options", src.item_options)):
        (directory / f"{name}.json").write_text(json.dumps(data))


class TestMain(unittest.TestCase):
    def test_invalid_output_is_not_written(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch("sys.stderr", io.StringIO()):
            cache, out, manual = Path(tmp) / "cache", Path(tmp) / "out.json", Path(tmp) / "manual.json"
            write_cache(sources(items=ABC_ITEMS, clogs=ABC_CLOGS), cache)
            out.write_text("previous")
            args = ["--cache-dir", str(cache), "--output", str(out), "--manual", str(manual), "--generated", GENERATED]
            manual.write_text(json.dumps({"No such item": {"recipes": [["A"]]}}))
            self.assertEqual(builder.main(args), 1)
            self.assertEqual(out.read_text(), "previous")
            manual.write_text("{}")
            self.assertEqual(builder.main(args), 0)
            self.assertEqual(json.loads(out.read_text())["schemaVersion"], 2)


class TestDeterminism(unittest.TestCase):
    def test_hash_seed_does_not_change_the_output(self):
        src = sources(items=TR_ITEMS + BARK_ITEMS, recipes=TR_RECIPES + BARK_RECIPES, clogs=TR_CLOGS + BARK_CLOGS,
                      drops=["Splitbark body"], options=TR_OPTIONS)
        with tempfile.TemporaryDirectory() as tmp:
            cache = Path(tmp) / "cache"
            write_cache(src, cache)
            manual = Path(tmp) / "manual.json"
            manual.write_text(json.dumps(BARK_MANUAL))
            outputs = []
            for seed in ("1", "2"):
                out = Path(tmp) / f"out{seed}.json"
                subprocess.run(
                    [sys.executable, str(GENERATOR / "clog_dependency_builder.py"), "--cache-dir", str(cache),
                     "--output", str(out), "--manual", str(manual), "--generated", GENERATED],
                    check=True, capture_output=True, env={**os.environ, "PYTHONHASHSEED": seed})
                outputs.append(out.read_bytes())
            self.assertEqual(outputs[0], outputs[1])
            self.assertEqual(json.loads(outputs[0])["schemaVersion"], 2)


class FakeResponse:
    def __init__(self, data):
        self.data = data

    def raise_for_status(self):
        pass

    def json(self):
        return self.data


class TestWikiClient(unittest.TestCase):
    def client(self, responses):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        client = WikiClient(Path(tmp.name), refresh=True)
        client.session.get = mock.Mock(side_effect=[FakeResponse(r) for r in responses])
        return client

    def setUp(self):
        for patcher in (mock.patch.object(builder, "REQUEST_DELAY", 0), mock.patch("sys.stderr", io.StringIO())):
            patcher.start()
            self.addCleanup(patcher.stop)

    def test_bucket_pages_until_an_empty_page(self):
        client = self.client([{"bucket": [{"a": 1}, {"a": 2}]}, {"bucket": [{"a": 3}]}, {"bucket": []}])
        self.assertEqual(client.bucket("recipe", ["a"]), [{"a": 1}, {"a": 2}, {"a": 3}])
        queries = [call.kwargs["params"]["query"] for call in client.session.get.call_args_list]
        self.assertIn(".offset(0)", queries[0])
        self.assertIn(".offset(3)", queries[2])

    def test_bucket_errors_fail_loudly(self):
        with self.assertRaises(RuntimeError):
            self.client([{"bucket": [{"a": 1}]}, {"error": "Too many requests"}]).bucket("recipe", ["a"])
        with self.assertRaises(RuntimeError):
            self.client([{"something": "else"}]).bucket("recipe", ["a"])

    def test_empty_sources_fail_loudly(self):
        with self.assertRaises(RuntimeError):
            self.client([[]]).collection_log()
        with self.assertRaises(RuntimeError):
            self.client([{}]).ge_items()

    def test_item_options_are_fetched_in_batches_and_cached(self):
        wikitext = "{{Infobox Item\n|name1 = Infernal axe (or)\n|name2 = Infernal axe (uncharged)\n|options1 = Wield, Revert\n|options2 = Revert\n}}"
        # Fetched in sorted order: the 50 "A page" titles first
        titles = [f"A page {i:02}" for i in range(builder.WIKITEXT_BATCH_SIZE)] + ["Infernal axe (or) (Trailblazer Reloaded)"]
        first = {"query": {"pages": [{"title": t.capitalize(), "missing": True} for t in titles[:-1]]}}
        second = {"query": {"pages": [{"title": titles[-1], "revisions": [{"slots": {"main": {"content": wikitext}}}]}]}}
        client = self.client([first, second])
        options = client.item_options(titles)
        self.assertEqual(client.session.get.call_count, 2)
        self.assertEqual(options[titles[-1]], {"infernal axe (or)": ["revert", "wield"], "infernal axe (uncharged)": ["revert"]})
        self.assertEqual(options["A page 00"], {})
        # Cached now: no more requests
        self.assertEqual(client.item_options(titles[-1:]), {titles[-1]: options[titles[-1]]})
        self.assertEqual(client.session.get.call_count, 2)

    def test_item_options_fail_when_a_page_is_not_answered(self):
        with self.assertRaises(RuntimeError):
            self.client([{"query": {"pages": []}}]).item_options(["Somewhere"])
        with self.assertRaises(RuntimeError):
            self.client([{"error": {"code": "ratelimited"}}]).item_options(["Somewhere"])


class TestInfoboxOptions(unittest.TestCase):
    def test_single_version(self):
        self.assertEqual(parse_infobox_options("{{Infobox Item\n|name = Crystal axe\n|options = Wield, Drop\n}}\n{{Infobox Bonuses\n|options = Ignored\n}}"),
                         {"crystal axe": ["drop", "wield"]})

    def test_shared_options_with_versioned_names(self):
        text = "{{Infobox Item\n|version1 = Inventory\n|version2 = Worn\n|name = Graceful hood\n|options = Wear, Drop\n}}"
        self.assertEqual(parse_infobox_options(text), {"graceful hood": ["drop", "wear"]})

    def test_versioned_options(self):
        text = "{{Infobox Item\n|name1 = Infernal axe (or)\n|name2 = Infernal axe (uncharged)\n|options1 = Wield, Check, Revert\n|options2 = Wield, Revert\n}}"
        self.assertEqual(parse_infobox_options(text), {"infernal axe (or)": ["check", "revert", "wield"], "infernal axe (uncharged)": ["revert", "wield"]})

    def test_infobox_name_in_any_case(self):
        self.assertEqual(parse_infobox_options("{{infobox item\n|name = Crystal axe\n|options = Wield\n}}"), {"crystal axe": ["wield"]})

    def test_no_infobox(self):
        self.assertEqual(parse_infobox_options("Just prose."), {})


if __name__ == "__main__":
    unittest.main()
