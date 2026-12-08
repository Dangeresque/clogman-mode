import json
import unittest

from fixtures import clog, item, recipe

from item_identity import ItemIndex, clean, identity_key, parse_key


GRACEFUL = [
    item("Graceful hood", [11850], version="Inventory"),
    item("Graceful hood", [11851], version="Worn", default=False),
    item("Graceful hood (Agility Arena)", [21061, 21063], name="Graceful hood"),
    item("Graceful hood (Varlamore)", [30045, 30047], name="Graceful hood"),
    item("Graceful hood (Arceuus)", [13579, 13580], name="Graceful hood"),
]
GRACEFUL_CLOGS = [clog(11850, "Graceful hood"), clog(21061, "Graceful hood"), clog(30045, "Graceful hood")]


class TestKeys(unittest.TestCase):
    def test_clean(self):
        self.assertEqual(clean(" Dinh&#39;s_bulwark "), "dinh's bulwark")
        self.assertEqual(clean(None), "")

    def test_parse_key(self):
        self.assertEqual(parse_key("graceful hood (varlamore)|graceful hood"),
                         ("item", ("graceful hood (varlamore)", "graceful hood")))
        self.assertEqual(parse_key("clog:24868"), ("clog", None))
        self.assertEqual(parse_key("any:rum"), ("any", None))
        # Text that is no item can contain "|" and is still text
        self.assertEqual(parse_key("text:anvil (amenity)#built|anvil"), ("text", None))
        self.assertEqual(identity_key(("a", "b")), "a|b")


class TestCollectionLogSlots(unittest.TestCase):
    def test_same_named_slots_stay_distinct(self):
        index = ItemIndex(GRACEFUL, GRACEFUL_CLOGS)
        self.assertEqual(index.clog_identity[11850], ("graceful hood", "graceful hood"))
        self.assertEqual(index.clog_identity[21061], ("graceful hood (agility arena)", "graceful hood"))
        self.assertEqual(index.clog_identity[30045], ("graceful hood (varlamore)", "graceful hood"))
        self.assertEqual(index.ids(index.clog_identity[11850]), [11850, 11851])
        self.assertEqual(index.ids(index.clog_identity[21061]), [21061, 21063])
        self.assertEqual(index.ids(index.clog_identity[30045]), [30045, 30047])
        for clog_id in (11850, 21061, 30045):
            self.assertEqual(index.clog_ids_of(index.clog_key(clog_id)), [clog_id])

    def test_a_recolour_is_not_a_slot(self):
        index = ItemIndex(GRACEFUL, GRACEFUL_CLOGS)
        self.assertEqual(index.clog_ids_of("graceful hood (arceuus)|graceful hood"), [])

    def test_placeholder_id_falls_back_to_the_default_item_of_that_name(self):
        rows = [item("Coal bag", [12019]), item("Coal bag (Animation item)", [25000], name="Coal bag")]
        index = ItemIndex(rows, [clog(25627, "Coal bag")])
        self.assertEqual(index.clog_identity[25627], ("coal bag", "coal bag"))
        self.assertEqual(index.clog_key(25627), "coal bag|coal bag")
        self.assertEqual(index.self_id_clog_slots, [])

    def test_slot_on_no_wiki_page_maps_to_its_own_id(self):
        index = ItemIndex([], [clog(24868, "Golden Armadyl special attack")])
        self.assertIsNone(index.clog_identity[24868])
        self.assertEqual(index.self_id_clog_slots, [24868])
        self.assertEqual(index.clog_key(24868), "clog:24868")
        self.assertEqual(index.clog_ids_of("clog:24868"), [24868])
        self.assertEqual(index.display_name("clog:24868"), "Golden Armadyl special attack")

    def test_the_id_decides_over_the_name(self):
        rows = [item("Rum", [8940]), item("Rum (Trouble Brewing)", [8941], name="Rum")]
        index = ItemIndex(rows, [clog(8940, "Rum"), clog(8941, "Rum")])
        self.assertEqual(index.clog_identity[8940], ("rum", "rum"))
        self.assertEqual(index.clog_identity[8941], ("rum (trouble brewing)", "rum"))

    def test_slots_sharing_one_identity(self):
        index = ItemIndex([item("Ancient page", [11341, 11342])], [clog(11341, "Ancient page"), clog(11342, "Ancient page")])
        self.assertEqual(index.clog_ids_of("ancient page|ancient page"), [11341, 11342])


class TestIdOwnership(unittest.TestCase):
    def test_default_version_then_lowest_page_title(self):
        rows = [
            item("Zeta", [500], default=True),
            item("Alpha", [500], default=False),
            item("Beta", [600]),
            item("Alpha two", [600]),
        ]
        index = ItemIndex(rows, [])
        self.assertEqual(index.ids(("zeta", "zeta")), [500])
        self.assertEqual(index.ids(("alpha", "alpha")), [])
        self.assertEqual(index.ids(("alpha two", "alpha two")), [600])
        self.assertEqual(index.ids(("beta", "beta")), [])
        self.assertEqual(index.id_conflicts, [500, 600])

    def test_a_slot_owns_its_own_id(self):
        rows = [item("Aardvark", [700]), item("Zebra", [700])]
        index = ItemIndex(rows, [clog(700, "Zebra")])
        self.assertEqual(index.ids(("zebra", "zebra")), [700])
        self.assertEqual(index.ids(("aardvark", "aardvark")), [])

    def test_no_conflicts_when_ids_are_unique(self):
        self.assertEqual(ItemIndex(GRACEFUL, GRACEFUL_CLOGS).id_conflicts, [])


class TestResolve(unittest.TestCase):
    def test_page_title_means_that_page(self):
        index = ItemIndex(GRACEFUL, GRACEFUL_CLOGS)
        self.assertEqual(index.resolve("Graceful hood"), "graceful hood|graceful hood")
        self.assertEqual(index.resolve("Graceful hood (Varlamore)"), "graceful hood (varlamore)|graceful hood")

    def test_page_context_wins(self):
        index = ItemIndex(GRACEFUL, GRACEFUL_CLOGS)
        self.assertEqual(index.resolve("Graceful hood", "Graceful hood (Arceuus)"), "graceful hood (arceuus)|graceful hood")

    def test_version_anchor(self):
        rows = [item("Potion", [1], version="4 dose"), item("Potion", [2], name="Potion(3)", version="3 dose", default=False)]
        index = ItemIndex(rows, [])
        self.assertEqual(index.resolve("Potion#3 dose"), "potion|potion(3)")
        self.assertEqual(index.resolve("Potion#Not a version"), "potion|potion")

    def test_shared_clog_name_without_a_page_of_its_own_is_any_of_them(self):
        rows = [item("Hat (red)", [1], name="Chompy hat"), item("Hat (blue)", [2], name="Chompy hat"), item("Hat (shop)", [3], name="Chompy hat")]
        index = ItemIndex(rows, [clog(1, "Chompy hat"), clog(2, "Chompy hat")])
        self.assertEqual(index.resolve("Chompy hat"), "any:chompy hat")
        self.assertEqual(index.clog_ids_of("any:chompy hat"), [1, 2])

    def test_shared_name_without_clog_items_is_the_main_item(self):
        rows = [item("Hat (b)", [1], name="Hat", default=False), item("Hat (a)", [2], name="Hat")]
        self.assertEqual(ItemIndex(rows, []).resolve("Hat"), "hat (a)|hat")

    def test_unknown_text(self):
        index = ItemIndex([], [])
        self.assertIsNone(index.resolve("Coins"))
        self.assertEqual(index.resolve_or_text("Coins"), "text:coins")
        self.assertIn("text:coins", index.unresolved)


class TestRecipeOutputs(unittest.TestCase):
    def test_or_page_outputs_to_its_own_item(self):
        rows = [item("Malediction ward", [11924]), item("Malediction ward (or)", [12806], name="Malediction ward")]
        recipes = [recipe("Malediction ward (or)", ["Malediction ward", "Ward upgrade kit"])]
        index = ItemIndex(rows, [], recipes)
        [(output, materials, _)] = index.recipes(recipes)
        self.assertEqual(output, "malediction ward (or)|malediction ward")
        self.assertEqual(materials, ["malediction ward|malediction ward", "text:ward upgrade kit"])
        self.assertEqual(index.display_name(output), "Malediction ward (or)")
        self.assertEqual(index.display_name("malediction ward|malediction ward"), "Malediction ward")

    def test_versions_sharing_a_name_split_when_a_recipe_targets_one(self):
        rows = [
            item("Granite maul", [4153], version="Normal"),
            item("Granite maul", [12848], version="Clamp", default=False),
            item("Granite maul (ornate handle)", [24225], name="Granite maul", version="Normal"),
            item("Granite maul (ornate handle)", [24227], name="Granite maul", version="Clamp", default=False),
        ]
        recipes = [
            recipe("Granite maul (clamp)", ["Granite maul", "Granite clamp"], page="Granite maul", sub="Granite maul#Clamp"),
            recipe("Granite maul (ornate handle, clamp)", ["Granite maul (clamp)", "Ornate maul handle"],
                   page="Granite maul (ornate handle)", sub="Granite maul (ornate handle)#Clamp"),
        ]
        index = ItemIndex(rows, [], recipes)
        keyed = index.recipes(recipes)
        self.assertEqual(keyed[0][0], "granite maul|granite maul#clamp")
        self.assertEqual(index.ids(("granite maul", "granite maul#clamp")), [12848])
        self.assertEqual(index.ids(("granite maul", "granite maul")), [4153])
        self.assertEqual(index.display_name(keyed[0][0]), "Granite maul (clamp)")
        # The recipe's name for a split version resolves to it
        self.assertEqual(keyed[1][0], "granite maul (ornate handle)|granite maul#clamp")
        self.assertIn("granite maul|granite maul#clamp", keyed[1][1])

    def test_worn_versions_without_a_recipe_stay_together(self):
        index = ItemIndex(GRACEFUL, GRACEFUL_CLOGS, [])
        self.assertEqual(index.ids(("graceful hood", "graceful hood")), [11850, 11851])

    def test_recipe_rows_without_output_or_materials_are_skipped(self):
        rows = [{"page_name": "Bridge", "production_json": json.dumps({"output": "", "materials": []})},
                {"page_name": "X", "production_json": "not json"},
                recipe("Nothing", [])]
        self.assertEqual(ItemIndex([], [], []).recipes(rows), [])


if __name__ == "__main__":
    unittest.main()
