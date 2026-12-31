#!/usr/bin/env python3
"""Adds the original Allo's Cyrillic letters to Allo Hebrew (app/src/main/assets/fonts/allo_hebrew.ttf).

The source is Allo by Josh Puckett (OFL), the npm package allo-font@1.2.5,
fonts/webfonts/AlloVariable.woff2: the same axes (opsz, wght, ROND), avar and units per em, so its
glyphs and their gvar deltas are copied as they are. Only what is new is added, at the end of the
font: the Cyrillic glyphs, their advances (HVAR), and their kerning. Every glyph the font already had
keeps its number, outline, deltas and kerning.

Run once, from the repository root (needs fonttools and brotli):
    python3 -I scripts/add_allo_cyrillic.py AlloVariable.woff2
"""
import copy
import sys

from fontTools import subset
from fontTools.ttLib import TTFont, newTable
from fontTools.ttLib.tables import otTables

FONT = "app/src/main/assets/fonts/allo_hebrew.ttf"
VERSION = "1.100"


def wanted(cmap, have):
    return sorted(u for u in cmap if (0x0400 <= u <= 0x052F or u in (0x2116, 0x20B4, 0x20B8, 0x20BD)) and u not in have)


class VarMerge:
    """Appends another item variation store's data to [into], with its regions."""

    def __init__(self, into, other):
        def key(r):
            return tuple((a.StartCoord, a.PeakCoord, a.EndCoord) for a in r.VarRegionAxis)

        regions = into.VarRegionList.Region
        index = {key(r): i for i, r in enumerate(regions)}
        remap = []
        for r in other.VarRegionList.Region:
            if key(r) not in index:
                index[key(r)] = len(regions)
                regions.append(copy.deepcopy(r))
            remap.append(index[key(r)])
        into.VarRegionList.RegionCount = len(regions)
        self.first = len(into.VarData)
        for data in other.VarData:
            d = copy.deepcopy(data)
            d.VarRegionIndex = [remap[i] for i in d.VarRegionIndex]
            into.VarData.append(d)
        into.VarDataCount = len(into.VarData)


def main(source_path):
    font = TTFont(FONT, recalcTimestamp=False)
    source = TTFont(source_path)
    for table in ("fvar",):
        a = [(x.axisTag, x.minValue, x.defaultValue, x.maxValue) for x in font[table].axes]
        b = [(x.axisTag, x.minValue, x.defaultValue, x.maxValue) for x in source[table].axes]
        assert a == b, "the axes differ"
    assert font["avar"].segments == source["avar"].segments, "avar differs"
    assert font["head"].unitsPerEm == source["head"].unitsPerEm
    codes = wanted(source.getBestCmap(), font.getBestCmap())
    if not codes:
        sys.exit("nothing to add")
    cmap = source.getBestCmap()

    # ---- glyphs: the new ones and their components; a component the font has under the same name is its own.
    for t in ("glyf", "gvar", "hmtx", "HVAR", "GDEF", "GPOS", "cmap"):
        font[t]  # decompile before the glyph order grows
    had = set(font.getGlyphOrder())
    new = []

    def take(name):
        if name in had or name in new:
            return
        g = source["glyf"][name]
        if g.isComposite():
            for c in g.components:
                take(c.glyphName)
        new.append(name)

    for u in codes:
        assert cmap[u] not in had, f"{cmap[u]}: the name is taken by another character"
        take(cmap[u])
    order = font.getGlyphOrder() + new
    font.setGlyphOrder(order)
    font["glyf"].glyphOrder = order
    for name in new:
        g = copy.deepcopy(source["glyf"][name])
        font["glyf"].glyphs[name] = g
        font["hmtx"].metrics[name] = source["hmtx"][name]
        font["gvar"].variations[name] = copy.deepcopy(source["gvar"].variations.get(name, []))
    for t in font["cmap"].tables:
        if t.isUnicode():
            for u in codes:
                t.cmap[u] = cmap[u]

    # ---- advance variations.
    hvar, other = font["HVAR"].table, source["HVAR"].table
    merged = VarMerge(hvar.VarStore, other.VarStore)
    mapping = hvar.AdvWidthMap.mapping
    order_index = {n: i for i, n in enumerate(source.getGlyphOrder())}
    for name in new:
        idx = other.AdvWidthMap.mapping[name] if other.AdvWidthMap else order_index[name]
        mapping[name] = ((merged.first + (idx >> 16)) << 16) | (idx & 0xFFFF)

    # ---- marks and bases.
    classes = font["GDEF"].table.GlyphClassDef.classDefs
    for name in new:
        c = source["GDEF"].table.GlyphClassDef.classDefs.get(name)
        if c:
            classes[name] = c

    add_kerning(font, source_path, set(new), had, codes)

    font["OS/2"].recalcUnicodeRanges(font)
    font["head"].fontRevision = float(VERSION)
    for r in font["name"].names:
        if r.nameID == 5:
            r.string = "Version " + VERSION
    font.save(FONT)
    print(f"added {len(codes)} characters, {len(new)} glyphs")


def add_kerning(font, source_path, new, had, codes):
    """The source's kerning for pairs with a new glyph, as further lookups of the font's kern features."""
    options = subset.Options(layout_features=["kern"], glyph_names=True, notdef_outline=True, layout_scripts=["*"])
    options.drop_tables += ["gvar", "HVAR", "MVAR", "STAT"]
    part = TTFont(source_path)
    extra = [u for u in part.getBestCmap() if u in font.getBestCmap()]  # pairs with what both have
    s = subset.Subsetter(options)
    s.populate(unicodes=sorted(set(codes) | set(extra)))
    part = TTFont(source_path)
    s.subset(part)
    theirs = part["GPOS"].table
    used = sorted({i for f in theirs.FeatureList.FeatureRecord if f.FeatureTag == "kern" for i in f.Feature.LookupListIndex})
    store = getattr(part["GDEF"].table, "VarStore", None)
    merged = VarMerge(font["GDEF"].table.VarStore, store) if store else None

    def remap(obj, seen):
        if id(obj) in seen or not hasattr(obj, "__dict__"):
            return
        seen.add(id(obj))
        if type(obj).__name__ == "Device" and obj.DeltaFormat == 0x8000:
            obj.StartSize += merged.first
            return
        for v in obj.__dict__.values():
            for x in v if isinstance(v, list) else [v]:
                remap(x, seen)

    gid = font.getGlyphID  # coverage and pair records go in this font's glyph order

    def keep(sub, left_new):
        """[sub] with only the pairs whose left glyph is new ([left_new]), or whose right one is and left isn't."""
        sub = copy.deepcopy(sub)
        lefts = sorted((g for g in sub.Coverage.glyphs if (g in new) == left_new and (g in new or g in had)), key=gid)
        if sub.Format == 1:
            sets, glyphs = [], []
            by_left = dict(zip(sub.Coverage.glyphs, sub.PairSet))
            for g in lefts:
                ps = by_left[g]
                ps.PairValueRecord = sorted((r for r in ps.PairValueRecord if left_new or r.SecondGlyph in new), key=lambda r: gid(r.SecondGlyph))
                ps.PairValueCount = len(ps.PairValueRecord)
                if ps.PairValueRecord:
                    sets.append(ps)
                    glyphs.append(g)
            sub.Coverage.glyphs, sub.PairSet, sub.PairSetCount = glyphs, sets, len(sets)
            return sub if sets else None
        sub.Coverage.glyphs = lefts
        sub.ClassDef1.classDefs = {g: c for g, c in sub.ClassDef1.classDefs.items() if g in lefts}
        if not left_new:
            seconds = sub.ClassDef2.classDefs
            sub.ClassDef2.classDefs = {g: c for g, c in seconds.items() if g in new}
            if not sub.ClassDef2.classDefs:
                return None
        for rec in sub.Class1Record:
            zero = rec.Class2Record[0]
            for value in (getattr(zero, "Value1", None), getattr(zero, "Value2", None)):
                assert value is None or not any(getattr(value, k) for k in value.__dict__ if not k.endswith("Device")), "class 0 kerns"
        return sub if lefts else None

    ours = font["GPOS"].table
    added = []
    for i in used:
        lookup = theirs.LookupList.Lookup[i]
        subtables = [getattr(st, "ExtSubTable", st) for st in lookup.SubTable]
        assert all(type(st).__name__ == "PairPos" for st in subtables)
        for left_new in (True, False):
            kept = [k for k in (keep(st, left_new) for st in subtables) if k]
            if not kept:
                continue
            if merged:
                seen = set()
                for st in kept:
                    remap(st, seen)
            out = otTables.Lookup()
            out.LookupType, out.LookupFlag = 2, lookup.LookupFlag
            out.SubTable, out.SubTableCount = kept, len(kept)
            added.append(len(ours.LookupList.Lookup))
            ours.LookupList.Lookup.append(out)
    ours.LookupList.LookupCount = len(ours.LookupList.Lookup)
    for record in ours.FeatureList.FeatureRecord:
        if record.FeatureTag == "kern":
            record.Feature.LookupListIndex += added
            record.Feature.LookupCount = len(record.Feature.LookupListIndex)
    # A script record for Cyrillic, as Latin's.
    latin = next(s for s in ours.ScriptList.ScriptRecord if s.ScriptTag == "latn")
    cyrillic = copy.deepcopy(latin)
    cyrillic.ScriptTag = "cyrl"
    ours.ScriptList.ScriptRecord = sorted(ours.ScriptList.ScriptRecord + [cyrillic], key=lambda s: s.ScriptTag)
    ours.ScriptList.ScriptCount = len(ours.ScriptList.ScriptRecord)


if __name__ == "__main__":
    main(sys.argv[1])
