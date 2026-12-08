"""
Tells apart items that share a display name.

The wiki's recipes, shops and drops refer to items by text, and several items
can share that text: "Graceful hood" is a Rooftop Agility item, an Agility Arena
recolour and a Varlamore recolour, each on its own page. Here an item is an
identity, (page title, item name), and every lookup returns a graph key:

    "<page>|<name>"   an item identity (page titles cannot contain "|")
    "clog:<id>"       a Collection Log slot that no wiki item carries
    "any:<name>"      a material naming several Collection Log items at once
    "text:<name>"     text that is no item at all (coins, a facility, a typo)

Each item ID belongs to exactly one identity, and each Collection Log slot to
one identity or to its own "clog:<id>" key.
"""
import html
import json
from collections import defaultdict
from typing import Dict, Iterable, List, Optional, Set, Tuple

# (page title, item name), both cleaned
Identity = Tuple[str, str]


def clean(text) -> str:
    """The form names are compared in: unescaped, spaces for underscores, lowercase."""
    return html.unescape(str(text or "")).replace("_", " ").strip().lower()


def identity_key(identity: Identity) -> str:
    return f"{identity[0]}|{identity[1]}"


def _parse_ids(raw) -> List[int]:
    """Item IDs of an infobox row. Values such as "beta123" are not in the game."""
    values = raw if isinstance(raw, list) else [raw]
    return [int(v) for v in values if str(v).strip().isdigit()]


class ItemIndex:
    """Every wiki item and Collection Log slot, looked up by ID, page or text."""

    def __init__(self, rows: Iterable[dict], clog_entries: Iterable[dict], recipe_rows: Iterable[dict] = ()):
        """
        Args:
            rows: infobox_item rows (page_name, item_name, item_id,
                version_anchor, default_version, tradeable)
            clog_entries: Collection Log slots ({"id", "name"})
            recipe_rows: recipe rows (page_name_sub, production_json), used
                to tell apart versions of a page that share a name
        """
        rows = [r for r in rows if clean(r.get("page_name")) and clean(r.get("item_name")) and _parse_ids(r.get("item_id"))]
        split = self._split_versions(rows, recipe_rows)

        self._row_ids: Dict[Identity, Set[int]] = defaultdict(set)
        self._display: Dict[Identity, str] = {}
        self._is_default: Dict[Identity, bool] = defaultdict(bool)
        self._identities_by_page: Dict[str, List[Identity]] = defaultdict(list)
        self._pages_by_name: Dict[str, Set[str]] = defaultdict(set)
        self._default_identity: Dict[str, Identity] = {}
        self._by_version: Dict[Tuple[str, str], Identity] = {}
        self._aliases: Dict[str, Identity] = {}
        self._page_title: Dict[str, str] = {}
        self.tradeable_ids: Set[int] = set()

        for row in rows:
            page, name = clean(row["page_name"]), clean(row["item_name"])
            ids = _parse_ids(row["item_id"])
            version = clean(row.get("version_anchor"))
            identity = (page, name)
            display = str(row["item_name"]).strip()
            if (page, version) in split:
                display = split[(page, version)]
                identity = (page, f"{name}#{version}")
                self._aliases.setdefault(clean(display), identity)
            self._page_title.setdefault(page, str(row["page_name"]).strip())
            if identity not in self._row_ids:
                self._identities_by_page[page].append(identity)
                if "#" not in identity[1]:
                    self._pages_by_name[name].add(page)
                self._display[identity] = display
            self._row_ids[identity].update(ids)
            # The field is only present on a page's default version
            if row.get("default_version") is not None:
                self._is_default[identity] = True
                self._default_identity.setdefault(page, identity)
            if version:
                self._by_version.setdefault((page, version), identity)
            # Likewise only present when the item is tradeable
            if row.get("tradeable") is not None:
                self.tradeable_ids.update(ids)
        for page, identities in self._identities_by_page.items():
            self._default_identity.setdefault(page, identities[0])
        # An alias only stands in for text that names nothing else
        self._aliases = {
            text: identity for text, identity in self._aliases.items()
            if text not in self._pages_by_name and text not in self._identities_by_page
        }

        self._map_clog_slots(list(clog_entries))
        self._assign_owners()
        self._any_slots: Dict[str, List[int]] = {}
        self.unresolved: Set[str] = set()

    @staticmethod
    def _split_versions(rows: List[dict], recipe_rows: Iterable[dict]) -> Dict[Tuple[str, str], str]:
        """
        Versions of a page that are items of their own although they share
        their name with other versions: those a recipe makes by version
        ("Granite maul#Clamp", "Dark bow#Green"). Maps (page, version) to the
        recipe's name for the output, e.g. "Granite maul (clamp)".
        """
        names: Dict[Tuple[str, str], Set[str]] = defaultdict(set)
        for row in rows:
            names[(clean(row["page_name"]), clean(row["item_name"]))].add(clean(row.get("version_anchor")))
        version_name = {
            (clean(r["page_name"]), clean(r.get("version_anchor"))): clean(r["item_name"])
            for r in rows if r.get("version_anchor")
        }
        split: Dict[Tuple[str, str], str] = {}
        for recipe in recipe_rows:
            sub = clean(recipe.get("page_name_sub"))
            if "#" not in sub:
                continue
            page, version = sub.split("#", 1)
            name = version_name.get((page, version))
            if name is None or len(names[(page, name)]) < 2:
                continue
            try:
                output = json.loads(recipe.get("production_json") or "").get("output")
            except (json.JSONDecodeError, AttributeError):
                continue
            display = str(output.get("name") or "").strip() if isinstance(output, dict) else ""
            if display and "#" not in display:
                split[(page, version)] = min(split.get((page, version), display), display)
        return split

    # --- Collection Log slots and ID ownership ---

    def _map_clog_slots(self, entries: List[dict]):
        identities_by_id: Dict[int, List[Identity]] = defaultdict(list)
        for identity in sorted(self._row_ids):
            for item_id in self._row_ids[identity]:
                identities_by_id[item_id].append(identity)

        self.clog_names: Dict[int, str] = {}
        self.clog_identity: Dict[int, Optional[Identity]] = {}
        self.clog_ids_by_identity: Dict[Identity, List[int]] = defaultdict(list)
        self.self_id_clog_slots: List[int] = []
        for entry in sorted(entries, key=lambda e: e["id"]):
            clog_id, name = int(entry["id"]), clean(entry["name"])
            self.clog_names[clog_id] = str(entry["name"])
            # The ID decides which item a slot is; the name only breaks ties.
            # Slots whose ID is a placeholder the wiki doesn't list (Coal bag
            # 25627 is the real 12019) are found by name instead.
            by_id = identities_by_id.get(clog_id, [])
            identity = (
                min(by_id, key=lambda i: (i[1] != name, not self._is_default[i], i[0])) if by_id
                else self._main_identity(name)
            )
            self.clog_identity[clog_id] = identity
            if identity is None:
                self.self_id_clog_slots.append(clog_id)
            else:
                self.clog_ids_by_identity[identity].append(clog_id)

    def _main_identity(self, name: str) -> Optional[Identity]:
        """The item people mean by a display name: the one on the page of that name, if any."""
        pages = self._pages_by_name.get(name)
        if not pages:
            return None
        identities = [(page, name) for page in pages]
        return min(identities, key=lambda i: (i[0] != name, not self._is_default[i], i[0]))

    def _assign_owners(self):
        """
        Give every item ID one owner. A Collection Log slot owns its own ID;
        otherwise the default version wins, then the lowest page title.
        """
        claims: Dict[int, List[Identity]] = defaultdict(list)
        for identity, ids in self._row_ids.items():
            for item_id in ids:
                claims[item_id].append(identity)
        self.id_conflicts = sorted(item_id for item_id, owners in claims.items() if len(owners) > 1)

        self._owner: Dict[int, Identity] = {}
        for item_id, owners in claims.items():
            self._owner[item_id] = min(owners, key=lambda i: (not self._is_default[i], i[0], i[1]))
        for clog_id, identity in self.clog_identity.items():
            if identity is not None and clog_id in claims:
                self._owner[clog_id] = identity

        self._owned: Dict[Identity, List[int]] = defaultdict(list)
        for item_id, identity in sorted(self._owner.items()):
            self._owned[identity].append(item_id)

    # --- lookups ---

    def identities(self) -> List[Identity]:
        return sorted(self._row_ids)

    def identities_on_page(self, page: str) -> List[Identity]:
        return list(self._identities_by_page.get(page, []))

    def pages(self) -> List[str]:
        return sorted(self._identities_by_page)

    def page_title(self, page: str) -> str:
        """A page's title as the wiki writes it."""
        return self._page_title[page]

    def pages_with_name(self, name: str) -> Set[str]:
        return set(self._pages_by_name.get(name, ()))

    def ids(self, identity: Identity) -> List[int]:
        """The item IDs an identity owns, sorted."""
        return list(self._owned.get(identity, []))

    def display_name(self, key: str) -> str:
        """The name a person would read for a graph key."""
        kind, identity = parse_key(key)
        if identity is not None:
            page, name = identity
            # The default item of a page such as "Malediction ward (or)" is
            # named like the plain item; its page title tells them apart
            if "#" not in name and page != name and self._is_default[identity] and len(self._pages_by_name[name]) > 1:
                return self._page_title[page]
            return self._display[identity]
        if kind == "clog":
            return self.clog_names[int(key[5:])]
        return key.split(":", 1)[1]

    def clog_ids_of(self, key: str) -> List[int]:
        """The Collection Log slots a graph key stands for: any one of them is that item."""
        kind, identity = parse_key(key)
        if identity is not None:
            return list(self.clog_ids_by_identity.get(identity, []))
        if kind == "clog":
            return [int(key[5:])]
        if kind == "any":
            return list(self._any_slots[key[4:]])
        return []

    def clog_key(self, clog_id: int) -> str:
        identity = self.clog_identity[clog_id]
        return identity_key(identity) if identity else f"clog:{clog_id}"

    def identity_of(self, key: str) -> Optional[Identity]:
        return parse_key(key)[1]

    # --- resolving wiki text ---

    def resolve(self, text: str, page: Optional[str] = None) -> Optional[str]:
        """
        Graph key of the item some wiki text refers to, or None.

        Args:
            text: a page title, "page#version" or item name
            page: the page the text appears on. An item of that name there
                is meant rather than one of the same name elsewhere.
        """
        text, page = clean(text), clean(page)
        if (page, text) in self._row_ids:
            return identity_key((page, text))
        if "#" in text:
            title, version = text.split("#", 1)
            identity = self._by_version.get((title, version))
            if identity:
                return identity_key(identity)
            text = title  # An anchor that isn't one of the page's versions
        if text in self._identities_by_page:
            on_page = (text, text) if (text, text) in self._row_ids else self._default_identity[text]
            return identity_key(on_page)
        if text in self._aliases:
            return identity_key(self._aliases[text])
        pages = self._pages_by_name.get(text)
        if not pages:
            return None
        if len(pages) == 1:
            return identity_key((next(iter(pages)), text))
        # Several pages carry this name and none is named after it. If any of
        # them is a Collection Log item, any one of those items will do.
        clog_ids = sorted(i for p in pages for i in self.clog_ids_by_identity.get((p, text), []))
        if clog_ids:
            self._any_slots[text] = clog_ids
            return f"any:{text}"
        return identity_key(self._main_identity(text))

    def resolve_or_text(self, text: str, page: Optional[str] = None) -> str:
        """Like resolve(), but text that is no item becomes a "text:" key and is noted."""
        key = self.resolve(text, page)
        if key is None:
            key = f"text:{clean(text)}"
            self.unresolved.add(key)
        return key

    def resolve_output(self, name: str, page: str, page_sub: str) -> str:
        """
        Graph key of a recipe's output. page_name_sub is the item page (and
        version) the recipe is for, which tells a recolour's recipe from the
        plain item's when both outputs have the same name.
        """
        sub = clean(page_sub)
        if "#" in sub:
            identity = self._by_version.get(tuple(sub.split("#", 1)))
            if identity:
                return identity_key(identity)
            sub = sub.split("#", 1)[0]
        if (sub, clean(name)) in self._row_ids:
            return identity_key((sub, clean(name)))
        key = self.resolve(name, page)
        if key is None and sub in self._identities_by_page:
            key = identity_key(self._default_identity[sub])
        return key or self.resolve_or_text(name)

    def recipes(self, rows: Iterable[dict]) -> List[Tuple[str, List[str], List[str]]]:
        """
        The wiki's recipes as (output key, material keys, skills), in the
        order given. Rows without an output or materials are skipped.
        """
        result = []
        for row in rows:
            try:
                production = json.loads(row.get("production_json") or "")
            except json.JSONDecodeError:
                continue
            output = production.get("output") if isinstance(production, dict) else None
            if not isinstance(output, dict) or not clean(output.get("name")):
                continue
            materials = [
                self.resolve_or_text(m["name"]) for m in production.get("materials") or []
                if isinstance(m, dict) and clean(m.get("name"))
            ]
            if not materials:
                continue
            key = self.resolve_output(output["name"], row.get("page_name") or "", row.get("page_name_sub") or "")
            skills = sorted({clean(s.get("name")) for s in production.get("skills") or [] if isinstance(s, dict)})
            result.append((key, materials, skills))
        return result


def parse_key(key: str) -> Tuple[str, Optional[Identity]]:
    """The kind of a graph key ("item", "clog", "any" or "text") and its identity, if an item."""
    kind = key.split(":", 1)[0]
    if kind in ("clog", "any", "text"):
        return kind, None
    page, name = key.split("|", 1)
    return "item", (page, name)
