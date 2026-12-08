#!/usr/bin/env python3
"""
Builds Clogman Mode's restriction data (schema v2) from the OSRS Wiki.

docs/BLOCKING_RULES.md is the specification this implements. In short: an item
is restricted if every way to obtain it needs a Collection Log item, and the
output lists, for every restricted item, the sets of Collection Log items that
unlock it.

Usage:
    python clog_dependency_builder.py                 # build from cache, fetching what is missing
    python clog_dependency_builder.py --refresh       # fetch every source again
    python clog_dependency_builder.py --output PATH --revision N --generated ISO_TIME --manual PATH

If the output breaks an invariant (see validate_output), nothing is written
and the exit status is 1.
"""
import argparse
import json
import re
import sys
import time
from collections import defaultdict, deque
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path
from typing import Dict, FrozenSet, Iterable, List, Optional, Set, Tuple

import requests

from item_identity import ItemIndex, clean, identity_key

SCHEMA_VERSION = 2

WIKI_API = "https://oldschool.runescape.wiki/api.php"
CLOG_DATA_URL = "https://oldschool.runescape.wiki/w/Module:Collection_log/data.json?action=raw"
PRICES_MAPPING_URL = "https://prices.runescape.wiki/api/v1/osrs/mapping"
USER_AGENT = "ClogmanModeGenerator/2.0 (RuneLite plugin data generator)"
REQUEST_DELAY = 1.0  # seconds between requests
REQUEST_TIMEOUT = 60  # seconds
BUCKET_PAGE_SIZE = 5000  # the most rows the Bucket API returns at once
WIKITEXT_BATCH_SIZE = 50  # the most titles one revisions query takes

ROOT = Path(__file__).resolve().parent
CACHE_DIR = ROOT / "cache"
OUTPUT_FILE = ROOT / "output" / "clog_restrictions.json"
MANUAL_RECIPE_ADDITIONS_FILE = ROOT / "manual_recipe_additions.json"

MAX_DEPENDENCY_SETS = 50

# Collection Log slots that are on no wiki item page under any ID or name, so
# they can only be mapped to their own ID. CI fails if this set grows.
KNOWN_SELF_ID_CLOG_SLOTS = frozenset({24868, 24869, 24870, 24871})  # Golden special attacks

# Restricted recipe outputs without an item ID are only expected for things
# that are built rather than carried, which never sit in an inventory.
FACILITY_SKILLS = frozenset({"construction", "sailing"})

UNLOCK_OPTIONS = ("revert", "dismantle")


# ---------------------------------------------------------------------------
# Fetching
# ---------------------------------------------------------------------------

class WikiClient:
    """Fetches the wiki sources, failing loudly instead of returning partial data."""

    def __init__(self, cache_dir: Path = CACHE_DIR, refresh: bool = False):
        self.cache_dir = cache_dir
        self.refresh = refresh
        self.session = requests.Session()
        self.session.headers["User-Agent"] = USER_AGENT
        self._last_request = 0.0
        self._options: Optional[Dict[str, Dict[str, List[str]]]] = None

    def _get(self, url: str, params: Optional[dict] = None):
        wait = REQUEST_DELAY - (time.monotonic() - self._last_request)
        if wait > 0:
            time.sleep(wait)
        self._last_request = time.monotonic()
        response = self.session.get(url, params=params, timeout=REQUEST_TIMEOUT)
        response.raise_for_status()
        return response.json()

    def _cached(self, name: str, fetch):
        path = self.cache_dir / f"{name}.json"
        if path.exists() and not self.refresh:
            return json.loads(path.read_text())
        print(f"Fetching {name}...", file=sys.stderr)
        data = fetch()
        self.cache_dir.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(data))
        return data

    def bucket(self, bucket: str, fields: List[str]) -> List[dict]:
        """Every row of a Bucket API table."""
        select = ",".join(f"'{f}'" for f in fields)
        rows: List[dict] = []
        while True:
            query = f"bucket('{bucket}').select({select}).offset({len(rows)}).limit({BUCKET_PAGE_SIZE}).run()"
            data = self._get(WIKI_API, {"action": "bucket", "query": query, "format": "json"})
            # Errors come in the body of a successful response
            if "error" in data or not isinstance(data.get("bucket"), list):
                raise RuntimeError(f"Bucket '{bucket}' failed at row {len(rows)}: {data.get('error', 'no rows in response')}")
            # Only an empty page ends the table: a short one may just mean the
            # API now returns fewer rows at once
            if not data["bucket"]:
                return rows
            rows.extend(data["bucket"])

    def collection_log(self) -> List[dict]:
        def fetch():
            data = self._get(CLOG_DATA_URL)
            if not isinstance(data, list) or not data:
                raise RuntimeError("Collection log data is empty or malformed")
            return [{"id": e["id"], "name": e["name"], "tabs": e.get("tabs", [])} for e in data]
        return self._cached("collection_log", fetch)

    def recipes(self) -> List[dict]:
        return self._cached("recipes", lambda: self.bucket("recipe", ["page_name", "page_name_sub", "production_json"]))

    def items(self) -> List[dict]:
        return self._cached("items", lambda: self.bucket(
            "infobox_item", ["page_name", "item_name", "item_id", "version_anchor", "default_version", "tradeable"]))

    def shop_lines(self) -> List[dict]:
        return self._cached("shop_lines", lambda: self.bucket("storeline", ["sold_item", "sold_by"]))

    def drop_lines(self) -> List[dict]:
        return self._cached("drop_lines", lambda: self.bucket("dropsline", ["item_name"]))

    def ge_items(self) -> List[dict]:
        def fetch():
            data = self._get(PRICES_MAPPING_URL)
            if not isinstance(data, list) or not data:
                raise RuntimeError("GE item mapping is empty or malformed")
            return [{"id": e["id"], "name": e["name"]} for e in data]
        return self._cached("ge_items", fetch)

    def item_options(self, titles: Iterable[str]) -> Dict[str, Dict[str, List[str]]]:
        """
        The infobox `options` of each page: page title -> item name -> options,
        all lowercase. Fetches only titles that are not cached yet.
        """
        path = self.cache_dir / "item_options.json"
        if self._options is None:
            self._options = {} if self.refresh or not path.exists() else json.loads(path.read_text())
        cached = self._options
        wanted = sorted(set(titles))
        missing = [t for t in wanted if t not in cached]
        if missing:
            print(f"Fetching infobox options of {len(missing)} pages...", file=sys.stderr)
        for start in range(0, len(missing), WIKITEXT_BATCH_SIZE):
            batch = missing[start:start + WIKITEXT_BATCH_SIZE]
            data = self._get(WIKI_API, {
                "action": "query", "prop": "revisions", "rvprop": "content", "rvslots": "main",
                "titles": "|".join(batch), "format": "json", "formatversion": "2",
            })
            if "error" in data or "query" not in data:
                raise RuntimeError(f"Wikitext query failed: {data.get('error', 'no query in response')}")
            # The API capitalises titles; map them back to the ones asked for
            asked = {clean(t): t for t in batch}
            for page in data["query"].get("pages", []):
                title = asked.get(clean(page["title"]))
                if title is None:
                    continue
                if page.get("missing") or not page.get("revisions"):
                    cached[title] = {}
                    continue
                cached[title] = parse_infobox_options(page["revisions"][0]["slots"]["main"]["content"])
            unanswered = [t for t in batch if t not in cached]
            if unanswered:
                raise RuntimeError(f"Wikitext query returned no page for {unanswered}")
        if missing:
            self.cache_dir.mkdir(parents=True, exist_ok=True)
            path.write_text(json.dumps(cached, sort_keys=True))
        return {t: cached[t] for t in wanted}


_INFOBOX_START = re.compile(r"\{\{\s*Infobox\s+Item\b", re.IGNORECASE)
_INFOBOX_PARAM = re.compile(r"\|\s*(name|options)(\d*)\s*=\s*([^|\n]*)")


def parse_infobox_options(wikitext: str) -> Dict[str, List[str]]:
    """Item name -> menu options, from the first Infobox Item of a page."""
    match = _INFOBOX_START.search(wikitext)
    if match is None:
        return {}
    start = match.start()
    end = wikitext.find("\n}}", start)
    infobox = wikitext[start:end if end >= 0 else len(wikitext)]

    names: Dict[str, str] = {}
    options: Dict[str, str] = {}
    for param, version, value in _INFOBOX_PARAM.findall(infobox):
        (names if param == "name" else options)[version] = value.strip()

    result: Dict[str, List[str]] = defaultdict(list)
    for version in sorted(set(names) | set(options)):
        if not version and (len(names) > 1 or len(options) > 1):
            continue  # A default that numbered versions override
        name = clean(names.get(version, names.get("", "")))
        value = options.get(version, options.get("", ""))
        if name:
            for option in value.split(","):
                option = clean(option)
                if option and option not in result[name]:
                    result[name].append(option)
    return {name: sorted(opts) for name, opts in sorted(result.items())}


# ---------------------------------------------------------------------------
# Sources
# ---------------------------------------------------------------------------

@dataclass
class Sources:
    """The raw wiki data one build works from."""
    collection_log: List[dict]
    recipes: List[dict]
    items: List[dict]
    shop_lines: List[dict]
    drop_lines: List[dict]
    ge_items: List[dict]
    item_options: Dict[str, Dict[str, List[str]]] = field(default_factory=dict)

    def counts(self) -> Dict[str, int]:
        return {
            "collection_log": len(self.collection_log), "recipes": len(self.recipes),
            "items": len(self.items), "shop_lines": len(self.shop_lines),
            "drop_lines": len(self.drop_lines), "ge_items": len(self.ge_items),
            "item_option_pages": len(self.item_options),
        }


def load_sources(client: WikiClient, manual: Dict[str, dict]) -> Sources:
    sources = Sources(
        collection_log=client.collection_log(), recipes=client.recipes(), items=client.items(),
        shop_lines=client.shop_lines(), drop_lines=client.drop_lines(), ge_items=client.ge_items(),
    )
    # Which pages' options matter depends on the links made so far, so link
    # once here, fetching options as they come up
    Model(sources, manual, fetch_options=client.item_options).link()
    return sources


# ---------------------------------------------------------------------------
# Dependency resolution
# ---------------------------------------------------------------------------

DepSets = List[FrozenSet[int]]
Recipes = Dict[str, List[Tuple[str, ...]]]


def canonical(sets: Iterable[FrozenSet[int]]) -> DepSets:
    """The subset-minimal sets, smallest first: a set is dropped only if another is a strict subset of it."""
    result: DepSets = []
    for s in sorted(set(sets), key=lambda s: (len(s), sorted(s))):
        if not any(kept <= s for kept in result):
            result.append(s)
    return result


class Resolver:
    """
    Works out which sets of Collection Log items unlock each item.

    An item's value is a list of alternative sets: unlocking every item of any
    one set makes the item obtainable. [frozenset()] means it needs nothing.
    """

    def __init__(self, index: ItemIndex, recipes: Recipes, free: Set[str] = frozenset()):
        """
        Args:
            recipes: output key -> recipes, each a tuple of material keys
            free: keys obtainable without any Collection Log item, whatever
                their recipes need (shop stock, drops in the drop-free pass)
        """
        self.index = index
        self.recipes = recipes
        self.free = free
        self._values: Optional[Dict[str, DepSets]] = None
        self.unsourced: Set[str] = set()

    def fixed(self, key: str) -> Optional[DepSets]:
        """An item's sets if they don't depend on its recipes, else None."""
        clog_ids = self.index.clog_ids_of(key)
        if clog_ids:
            # A Collection Log item needs itself, however else it can be made
            return [frozenset({i}) for i in clog_ids]
        if key in self.free or not self.recipes.get(key):
            return [frozenset()]
        return None

    def deps(self, key: str) -> DepSets:
        fixed = self.fixed(key)
        return fixed if fixed is not None else self.resolve_all()[key]

    def is_restricted(self, key: str) -> bool:
        return frozenset() not in self.deps(key)

    def recipe_options(self, recipe: Tuple[str, ...], values: Optional[Dict[str, DepSets]] = None) -> Optional[DepSets]:
        """The sets that satisfy one recipe, or None while a material is unresolved."""
        values = self.resolve_all() if values is None else values
        combined: DepSets = [frozenset()]
        for material in recipe:
            sets = self.fixed(material)
            if sets is None:
                sets = values.get(material)
            if sets is None:
                return None
            combined = canonical(a | b for a in combined for b in sets)
        return combined

    def resolve_all(self) -> Dict[str, DepSets]:
        """
        Least fixpoint over the recipe graph. An item starts with no value and
        a recipe counts only once all its materials have one, so a recipe that
        needs its own output (reverting a recolour) never makes that output.
        Values only ever improve, and each is capped at MAX_DEPENDENCY_SETS
        after canonical sorting, so this ends.
        """
        if self._values is not None:
            return self._values
        pending = sorted(k for k in self.recipes if self.fixed(k) is None)
        self.unsourced = find_unsourced(self.recipes, set(pending))
        values: Dict[str, DepSets] = {k: [frozenset()] for k in self.unsourced}

        users: Dict[str, Set[str]] = defaultdict(set)
        for key in pending:
            for recipe in self.recipes[key]:
                for material in recipe:
                    users[material].add(key)

        queue = deque(k for k in pending if k not in self.unsourced)
        queued = set(queue)
        while queue:
            key = queue.popleft()
            queued.discard(key)
            options: List[FrozenSet[int]] = []
            usable = False
            for recipe in self.recipes[key]:
                sets = self.recipe_options(recipe, values)
                if sets is not None:
                    usable = True
                    options.extend(sets)
            if not usable:
                continue
            value = canonical(options)[:MAX_DEPENDENCY_SETS]
            if value != values.get(key):
                values[key] = value
                for user in sorted(users[key]):
                    if user not in queued and user not in self.unsourced:
                        queue.append(user)
                        queued.add(user)

        unresolved = [k for k in pending if k not in values]
        if unresolved:
            raise RuntimeError(f"{len(unresolved)} items could not be resolved, e.g. {unresolved[:5]}")
        self._values = values
        return values

    def is_made_from(self, key: str, material: str) -> bool:
        """Whether some recipe chain for key uses material. Collection Log items are leaves."""
        seen: Set[str] = set()
        stack = [key]
        while stack:
            current = stack.pop()
            if current in seen or self.index.clog_ids_of(current):
                continue
            seen.add(current)
            for recipe in self.recipes.get(current, []):
                if material in recipe:
                    return True
                stack.extend(recipe)
        return False


def find_unsourced(recipes: Recipes, craftable: Set[str]) -> Set[str]:
    """
    Items whose every recipe runs in a circle, e.g. capes only ever dyed from
    another cape. They enter the game from somewhere the recipes don't record,
    so they are base items. Only circle members are returned: something made
    from one is resolved from its recipes as usual.
    """
    unsourced: Set[str] = set()
    unreached = set(craftable)
    while True:
        progress = True
        while progress:
            progress = False
            for key in sorted(unreached):
                if any(unreached.isdisjoint(recipe) for recipe in recipes[key]):
                    unreached.discard(key)
                    progress = True
        if not unreached:
            return unsourced

        below: Dict[str, Set[str]] = {}
        for start in sorted(unreached):
            seen: Set[str] = set()
            stack = [start]
            while stack:
                for recipe in recipes[stack.pop()]:
                    fresh = unreached.intersection(recipe) - seen
                    seen |= fresh
                    stack.extend(fresh)
            below[start] = seen
        # A circle is a group where everything an item leads to leads back to
        # it. Following materials downwards always ends in one.
        members = {key for key, reach in below.items() if all(key in below[other] for other in reach)}
        unsourced |= members
        unreached -= members


# ---------------------------------------------------------------------------
# The model: graph construction (Rules 1-4)
# ---------------------------------------------------------------------------

@dataclass
class ManualAdditions:
    recipes: Dict[str, List[Tuple[str, ...]]] = field(default_factory=dict)
    extra_materials: Dict[str, List[str]] = field(default_factory=dict)
    ignore_drop_sources: Set[str] = field(default_factory=set)
    unresolved: List[str] = field(default_factory=list)


def load_manual_additions(index: ItemIndex, raw: Dict[str, dict]) -> ManualAdditions:
    """
    Resolve manual_recipe_additions.json. Every key and material must name a
    wiki item; anything else is reported as unresolved, which fails the build.
    """
    additions = ManualAdditions()

    def item_key(text: str, where: str) -> Optional[str]:
        key = index.resolve(text)
        if key is None or key.startswith(("text:", "any:")):
            additions.unresolved.append(f"{where}: {text}")
            return None
        return key

    for name, entry in sorted(raw.items()):
        key = item_key(name, "item")
        if key is None:
            continue
        recipes = []
        for recipe in entry.get("recipes", []):
            materials = [item_key(m, f"material of {name}") for m in recipe]
            if None not in materials and materials:
                recipes.append(tuple(sorted(set(materials))))
        if recipes:
            additions.recipes[key] = recipes
        extra = [item_key(m, f"extra material of {name}") for m in entry.get("extra_materials", [])]
        if extra and None not in extra:
            additions.extra_materials[key] = extra
        if entry.get("ignore_drop_sources"):
            additions.ignore_drop_sources.add(key)
        if not (entry.get("recipes") or entry.get("extra_materials")):
            additions.unresolved.append(f"item: {name} (no recipes or extra_materials)")
    return additions


class Model:
    """Every source tied together by graph key, with the recipe graph built per Rules 1-4."""

    def __init__(self, sources: Sources, manual: Optional[Dict[str, dict]] = None, fetch_options=None):
        """
        Args:
            fetch_options: called with page titles whose infobox options are
                needed but not in sources.item_options; without it, a missing
                page is an error
        """
        self.sources = sources
        self.fetch_options = fetch_options
        self.index = ItemIndex(sources.items, sources.collection_log, sources.recipes)
        index = self.index

        self.recipes: Recipes = defaultdict(list)
        facility_votes: Dict[str, List[bool]] = defaultdict(list)
        for output, materials, skills in index.recipes(sources.recipes):
            recipe = tuple(sorted(set(materials)))
            if recipe not in self.recipes[output]:
                self.recipes[output].append(recipe)
            facility_votes[output].append(bool(FACILITY_SKILLS.intersection(skills)))
        self.facilities = {k for k, votes in facility_votes.items() if all(votes)}

        self.shop_sold = self._resolve_texts(line.get("sold_item") for line in sources.shop_lines if clean(line.get("sold_by")))
        self.drop_obtainable = self._resolve_texts(line.get("item_name") for line in sources.drop_lines)
        self.clog_keys = {index.clog_key(i) for i in index.clog_identity}
        self.clog_variants: Set[str] = set()

        self.manual = load_manual_additions(index, manual or {})
        for key, recipes in self.manual.recipes.items():
            for recipe in recipes:
                if recipe not in self.recipes[key]:
                    self.recipes[key].append(recipe)
        for key, extra in self.manual.extra_materials.items():
            if not self.recipes.get(key):
                self.manual.unresolved.append(f"extra materials for {index.display_name(key)}, which has no recipe")
                continue
            self.recipes[key] = [tuple(sorted(set(recipe) | set(extra))) for recipe in self.recipes[key]]

        for key in self.recipes:
            self.recipes[key].sort()
        self.recipes = dict(sorted(self.recipes.items()))

        # Non-clog items a shop sells are free base items (Rule 4)
        self.shop_free = {k for k in self.shop_sold if k not in self.clog_keys}
        self.linked_by_page = 0
        self.linked_by_revert = 0

    def _resolve_texts(self, texts: Iterable[str]) -> Set[str]:
        keys = set()
        for text in texts:
            if clean(text):
                key = self.index.resolve(text)
                if key is not None and not key.startswith(("text:", "any:")):
                    keys.add(key)
        return keys

    def strict(self) -> Resolver:
        return Resolver(self.index, self.recipes, self.shop_free)

    def drop_free(self) -> Resolver:
        free = self.drop_obtainable - self.clog_keys - self.clog_variants - self.manual.ignore_drop_sources
        return Resolver(self.index, self.recipes, self.shop_free | free)

    def has_origin(self, key: str) -> bool:
        return key in self.clog_keys or bool(self.recipes.get(key))

    def revert_candidates(self) -> List[str]:
        """
        Items that only a Revert/Dismantle link could explain: no recipe, shop
        or drop of their own, and named like an item on another page.
        """
        index = self.index
        candidates = []
        for identity in index.identities():
            key = identity_key(identity)
            name = identity[1].split("#", 1)[0]
            if (self.has_origin(key) or key in self.shop_sold or key in self.drop_obtainable
                    or not index.ids(identity)):
                continue
            if any(self.has_origin(identity_key((page, name))) for page in index.pages_with_name(name) - {identity[0]}):
                candidates.append(key)
        return candidates

    def link(self):
        """Rule 2 sources 3 and 4: page siblings and Revert/Dismantle, repeated until nothing changes."""
        while True:
            resolver = self.strict()
            links = self._page_links(resolver)
            by_page = len(links)
            for key, targets in self._revert_links(resolver).items():
                links.setdefault(key, targets)
            if not links:
                return
            self.linked_by_page += by_page
            self.linked_by_revert += len(links) - by_page
            for key, targets in sorted(links.items()):
                self.recipes[key] = [(t,) for t in sorted(targets)]
                if any(t in self.clog_keys or t in self.clog_variants for t in targets):
                    self.clog_variants.add(key)
            self.recipes = dict(sorted(self.recipes.items()))

    def _page_links(self, resolver: Resolver) -> Dict[str, List[str]]:
        """
        Items with no recipe that can only come from another item on their
        wiki page (charging, imbuing, decanting, pet transmogs, (l) and
        (broken) states): every sibling with a known origin is restricted.
        """
        index = self.index
        used = {m for recipes in self.recipes.values() for recipe in recipes for m in recipe}
        links: Dict[str, List[str]] = {}
        for page in index.pages():
            keys = [identity_key(i) for i in index.identities_on_page(page)]
            for key in keys:
                if self.has_origin(key) or key in self.shop_sold or not index.ids(index.identity_of(key)):
                    continue
                # A sibling a shop sells has an origin too: a clog-free one
                siblings = [s for s in keys if s != key and (self.has_origin(s) or s in self.shop_sold)]
                if not siblings or not all(resolver.is_restricted(s) for s in siblings):
                    continue
                # An ingredient of its siblings rather than something made from them
                if key in used and any(resolver.is_made_from(s, key) for s in siblings):
                    continue
                links[key] = siblings
        return links

    def _revert_links(self, resolver: Resolver) -> Dict[str, List[str]]:
        """
        An item with no origin of its own whose infobox offers Revert or
        Dismantle, named like restricted items on other pages, comes from one
        of them (Trailblazer Reloaded ornament variants, for example).
        """
        index = self.index
        candidates = self.revert_candidates()
        titles = {index.page_title(index.identity_of(k)[0]) for k in candidates}
        missing = sorted(titles - self.sources.item_options.keys())
        if missing:
            if self.fetch_options is None:
                raise RuntimeError(f"Infobox options of {len(missing)} pages are missing, e.g. {missing[:3]}")
            self.sources.item_options.update(self.fetch_options(missing))
        links: Dict[str, List[str]] = {}
        for key in candidates:
            page, name = index.identity_of(key)
            name = name.split("#", 1)[0]
            title = index.page_title(page)
            if not set(UNLOCK_OPTIONS).intersection(self.sources.item_options[title].get(name, [])):
                continue
            matches = sorted(
                identity_key((other, name)) for other in index.pages_with_name(name)
                if other != page and resolver.is_restricted(identity_key((other, name)))
            )
            if matches:
                links[key] = matches
        return links

    def ambiguous_clog_materials(self) -> Dict[str, List[int]]:
        """Materials that name several Collection Log items at once: name -> the slots any of which will do."""
        used = {m for recipes in self.recipes.values() for recipe in recipes for m in recipe if m.startswith("any:")}
        return {key[4:]: self.index.clog_ids_of(key) for key in sorted(used)}

    def unexpected_no_id_items(self, resolver: Resolver) -> List[str]:
        """Restricted recipe outputs without an item ID, other than built facilities."""
        result = []
        for key in self.recipes:
            if key in self.clog_keys or key in self.facilities:
                continue
            identity = self.index.identity_of(key)
            if identity is not None and self.index.ids(identity):
                continue
            if resolver.is_restricted(key):
                result.append(self.index.display_name(key))
        return sorted(set(result))


# ---------------------------------------------------------------------------
# Output (schema v2)
# ---------------------------------------------------------------------------

def _sets_json(sets: DepSets) -> List[List[int]]:
    return [sorted(s) for s in canonical(sets)]


def build_output(sources: Sources, manual: Dict[str, dict], revision: int = 0, generated: Optional[str] = None) -> dict:
    model = Model(sources, manual)
    model.link()
    index = model.index
    strict = model.strict()
    drop_free = model.drop_free()
    strict.resolve_all()  # also finds the unsourced circles

    ge_ids = {int(item["id"]) for item in sources.ge_items}
    # The wiki's tradeable flag misses some GE items; a missing flag would let
    # Rule 5 prune a tradeable item, so GE items always count as tradeable
    tradeable_ids = index.tradeable_ids | ge_ids

    # --- Collection Log items ---
    clog_ids = sorted(index.clog_identity)
    tabs = {int(e["id"]): list(e.get("tabs", [])) for e in sources.collection_log}
    all_clog_ids = set(clog_ids)
    clog_items: Dict[str, dict] = {}
    slot_ids: Dict[int, List[int]] = {}
    shop_buyable: Set[int] = set()
    leftovers: Dict[str, List[int]] = {}
    for clog_id in clog_ids:
        identity = index.clog_identity[clog_id]
        ids = {clog_id}
        if identity is not None:
            others = set(index.ids(identity)) - all_clog_ids
            if len(index.clog_ids_by_identity[identity]) == 1:
                ids |= others
            elif others:
                leftovers[identity_key(identity)] = sorted(others)
        slot_ids[clog_id] = sorted(ids)
        entry = {"name": index.clog_names[clog_id], "tabs": tabs[clog_id], "all_ids": sorted(ids)}

        key = index.clog_key(clog_id)
        own = set(index.clog_ids_of(key))
        options: List[FrozenSet[int]] = []
        for recipe in model.recipes.get(key, []):
            options.extend(s for s in strict.recipe_options(recipe) or [] if s and not s & own)
        if options:
            entry["craftable_from"] = _sets_json(options)[:MAX_DEPENDENCY_SETS]
        if key in model.shop_sold:
            entry["shop_buyable"] = True
            shop_buyable.add(clog_id)
        clog_items[str(clog_id)] = entry

    # --- derived items ---
    def tradeable_gated_intermediate(key: str) -> bool:
        """Whether a recipe chain below key passes through a tradeable, restricted non-clog item."""
        seen, stack = {key}, [key]
        while stack:
            for recipe in model.recipes.get(stack.pop(), []):
                for material in recipe:
                    if material in seen or material in model.clog_keys:
                        continue
                    seen.add(material)
                    if not strict.is_restricted(material):
                        continue
                    identity = index.identity_of(material)
                    if identity is not None and not tradeable_ids.isdisjoint(index.ids(identity)):
                        return True
                    stack.append(material)
        return False

    def redundant(key: str, ids: List[int], sets: DepSets) -> bool:
        """Rule 5: restricting the item can never block anything."""
        needed = set().union(*sets)
        return (
            tradeable_ids.isdisjoint(ids)
            and all(tradeable_ids.isdisjoint(slot_ids[c]) for c in needed)
            and not tradeable_gated_intermediate(key)
            and not needed & shop_buyable
        )

    derived: List[dict] = []
    pruned = 0
    for key in model.recipes:
        identity = index.identity_of(key)
        if identity is None or key in model.clog_keys or not index.ids(identity):
            continue
        sets = strict.deps(key)
        if frozenset() in sets:
            continue
        ids = index.ids(identity)
        if redundant(key, ids, sets):
            pruned += 1
            continue
        entry = {"name": index.display_name(key), "item_ids": ids, "clog_dependencies": _sets_json(sets)}
        if key in model.drop_obtainable:
            entry["drop_obtainable"] = True
        free_sets = drop_free.deps(key)
        free_json = [] if frozenset() in free_sets else _sets_json(free_sets)
        if free_json != entry["clog_dependencies"]:
            entry["clog_dependencies_drop_free"] = free_json
        derived.append(entry)
    # Items several Collection Log slots share by name: any one slot is the item
    for key, ids in leftovers.items():
        derived.append({"name": index.display_name(key), "item_ids": ids,
                        "clog_dependencies": [[c] for c in index.clog_ids_of(key)]})
    derived.sort(key=lambda e: (min(e["item_ids"]), e["name"]))

    stats = {
        "sources": sources.counts(),
        "counts": {
            "collection_log_items": len(clog_items),
            "derived_items": len(derived),
            "clog_items_craftable_from_other_clogs": sum("craftable_from" in e for e in clog_items.values()),
            "clog_items_shop_buyable": len(shop_buyable),
            "derived_items_drop_obtainable": sum("drop_obtainable" in e for e in derived),
            "derived_items_unrestricted_if_drops_free": sum(e.get("clog_dependencies_drop_free") == [] for e in derived),
            "derived_items_reduced_if_drops_free": sum(bool(e.get("clog_dependencies_drop_free")) for e in derived),
            "redundant_untradeable_items_pruned": pruned,
            "items_linked_to_page_siblings": model.linked_by_page,
            "items_linked_by_revert": model.linked_by_revert,
            "recipe_texts_not_items": len(index.unresolved),
            "ge_items_without_wiki_tradeable_flag": len(ge_ids - index.tradeable_ids),
        },
        "unsourced_cycles": sorted({index.display_name(k) for k in strict.unsourced}),
        "self_id_clog_slots": list(index.self_id_clog_slots),
        "ambiguous_clog_materials": model.ambiguous_clog_materials(),
        "id_conflicts": list(index.id_conflicts),
        "unresolved_manual_entries": sorted(model.manual.unresolved),
        "unexpected_no_id_derived_items": model.unexpected_no_id_items(strict),
    }
    return {
        "schemaVersion": SCHEMA_VERSION,
        "revision": revision,
        "generated": generated or datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "stats": stats,
        "collectionLogItems": clog_items,
        "derivedItems": derived,
    }


def validate_output(output: dict) -> List[str]:
    """Every CI invariant of docs/BLOCKING_RULES.md that the output itself can show. Empty if all hold."""
    errors: List[str] = []
    if output.get("schemaVersion") != SCHEMA_VERSION:
        errors.append(f"schemaVersion is {output.get('schemaVersion')!r}, not {SCHEMA_VERSION}")
    revision = output.get("revision")
    if not isinstance(revision, int) or isinstance(revision, bool) or revision < 0:
        errors.append(f"revision {output.get('revision')!r} is not a non-negative integer")
    clog_items = output.get("collectionLogItems") or {}
    derived = output.get("derivedItems") or []
    stats = output.get("stats") or {}
    if not clog_items:
        errors.append("no Collection Log items")

    owners: Dict[int, str] = {}
    def own(item_id: int, owner: str):
        if item_id in owners:
            errors.append(f"item ID {item_id} belongs to both {owners[item_id]} and {owner}")
        owners[item_id] = owner

    for clog_id, entry in clog_items.items():
        if int(clog_id) not in entry.get("all_ids", []):
            errors.append(f"Collection Log item {clog_id} is missing from its own all_ids")
        for item_id in entry.get("all_ids", []):
            own(item_id, f"Collection Log item {clog_id} ({entry.get('name')})")
    previous = None
    for entry in derived:
        name = entry.get("name")
        if not entry.get("item_ids"):
            errors.append(f"derived item {name} has no item IDs")
            continue
        order = (min(entry["item_ids"]), name)
        if previous is not None and order < previous:
            errors.append(f"derived items are not sorted by min(item_ids) at {name}")
        previous = order
        for item_id in entry["item_ids"]:
            own(item_id, f"derived item {name}")
        sets = entry.get("clog_dependencies") or []
        if not sets or any(not s for s in sets):
            errors.append(f"derived item {name} is restricted by nothing")
        for field_name in ("clog_dependencies", "clog_dependencies_drop_free"):
            for s in entry.get(field_name) or []:
                for clog_id in s:
                    if str(clog_id) not in clog_items:
                        errors.append(f"derived item {name} {field_name} names unknown Collection Log item {clog_id}")
    for clog_id, entry in clog_items.items():
        for s in entry.get("craftable_from", []):
            for dep in s:
                if str(dep) not in clog_items:
                    errors.append(f"Collection Log item {clog_id} craftable_from names unknown item {dep}")

    new_self_ids = sorted(set(stats.get("self_id_clog_slots", [])) - KNOWN_SELF_ID_CLOG_SLOTS)
    if new_self_ids:
        errors.append(f"Collection Log slots with no wiki item: {new_self_ids}")
    for name, label in (
        ("unresolved_manual_entries", "unresolved manual recipe additions"),
        ("unexpected_no_id_derived_items", "restricted items without an item ID"),
        ("ambiguous_clog_materials", "materials naming several Collection Log items"),
    ):
        if stats.get(name):
            errors.append(f"{label}: {stats[name]}")
    return errors


def write_output(output: dict, path: Path):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(output, separators=(",", ":")) + "\n")


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--refresh", action="store_true", help="fetch every source again instead of using the cache")
    parser.add_argument("--cache-dir", type=Path, default=CACHE_DIR)
    parser.add_argument("--output", type=Path, default=OUTPUT_FILE)
    parser.add_argument("--manual", type=Path, default=MANUAL_RECIPE_ADDITIONS_FILE, help="manual recipe additions file")
    parser.add_argument("--revision", type=int, default=0)
    parser.add_argument("--generated", help="UTC timestamp to record instead of now")
    args = parser.parse_args(argv)

    manual = json.loads(args.manual.read_text())
    sources = load_sources(WikiClient(args.cache_dir, args.refresh), manual)
    output = build_output(sources, manual, args.revision, args.generated)

    errors = validate_output(output)
    if errors:
        for error in errors:
            print(f"ERROR: {error}", file=sys.stderr)
        print(f"Not writing {args.output}", file=sys.stderr)
        return 1
    write_output(output, args.output)
    counts = output["stats"]["counts"]
    print(f"Wrote {counts['collection_log_items']} Collection Log items and "
          f"{counts['derived_items']} derived items to {args.output}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
