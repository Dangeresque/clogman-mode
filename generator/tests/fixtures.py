"""Small wiki-shaped fixtures, so each rule can be tested on just the rows it needs."""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from clog_dependency_builder import Sources  # noqa: E402


def item(page, ids, name=None, version=None, default=True, tradeable=False):
    """One infobox_item row. name defaults to the page title."""
    row = {"page_name": page, "item_name": name or page, "item_id": [str(i) for i in ids]}
    if version:
        row["version_anchor"] = version
    if default:
        row["default_version"] = ""
    if tradeable:
        row["tradeable"] = ""
    return row


def recipe(output, materials, page=None, sub=None, skills=()):
    """One recipe row, made on `page` (default: the output's name) for page_name_sub `sub`."""
    page = page or output.split("#")[0]
    production = {
        "output": {"name": output, "quantity": "1"},
        "materials": [{"name": m, "quantity": "1"} for m in materials],
        "skills": [{"name": s, "level": "1"} for s in skills],
    }
    return {"page_name": page, "page_name_sub": sub or page, "production_json": json.dumps(production)}


def clog(clog_id, name, tabs=("Miscellaneous",)):
    return {"id": clog_id, "name": name, "tabs": list(tabs)}


def sources(items=(), recipes=(), clogs=(), shops=(), drops=(), ge=(), options=None):
    """
    Args:
        shops: names of items some shop sells
        drops: names of items that drop
        ge: GE-tradeable item IDs
        options: page title -> item name -> infobox options
    """
    return Sources(
        collection_log=list(clogs),
        recipes=list(recipes),
        items=list(items),
        shop_lines=[{"sold_item": s, "sold_by": "A shop"} for s in shops],
        drop_lines=[{"item_name": d} for d in drops],
        ge_items=[{"id": i, "name": str(i)} for i in ge],
        item_options={} if options is None else dict(options),
    )
