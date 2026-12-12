#!/usr/bin/env python3
"""zh_hsk_pack.py: build a SylibOS course pack for an HSK 3.0 level, from open data.

Standard library only. Deterministic: the same inputs give the same pack, byte for byte,
so a re-import changes nothing unless the data did.

Inputs (download them yourself; the script never fetches anything):
  --hsk        hsk30.csv        github.com/ivankra/hsk30 (MIT)
  --chars      hsk30-chars.csv  same repo
  --mmah-dict  dictionary.txt   github.com/skishore/makemeahanzi (LGPL-3.0)
  --mmah-graphics graphics.txt  same repo (stroke paths: Arphic Public License)
  --cedict     cedict_ts.u8     optional, CC-CEDICT from mdbg.net (CC BY-SA 4.0).
                                Without it, multi-character words get no meaning facet,
                                because the other sources only define single characters.

  python3 -I zh_hsk_pack.py --level 1 --hsk ... --chars ... --mmah-dict ... \\
      --mmah-graphics ... [--cedict ...] --out out/zh-hsk1

writes out/zh-hsk1/pack.json, then:
  node apps/sylibos/backend/scripts/import-pack.js out/zh-hsk1/pack.json

What it builds, per character (in order of first use in the word list):
  meaning   multiple choice both ways (character to meaning, meaning to character)
  reading   multiple choice: its pinyin; which tone
  speaking  say it (speech) and match its tone (tone); needs reading first
  writing   draw it (ink), only for the HSK writing list; needs meaning first
and per multi-character word, which waits for its characters:
  meaning   both ways (only with CC-CEDICT)
  reading   its pinyin
  speaking  say it; needs reading first
"""
import argparse
import csv
import hashlib
import json
import os
import random
import re
import sys

COURSE_VERSION = 1
UNIT_SIZE = 12
TONE_MARKS = {
    'a': 'āáǎà', 'e': 'ēéěè', 'i': 'īíǐì', 'o': 'ōóǒò', 'u': 'ūúǔù', 'ü': 'ǖǘǚǜ',
}
TONE_NAMES = ['first tone (high, level)', 'second tone (rising)', 'third tone (dipping)',
              'fourth tone (falling)', 'neutral tone']


def numbered_to_marked(syl):
    """'hao3' -> 'hǎo', 'lu:4' -> 'lǜ', 'ma5' -> 'ma'. The standard placement rule:
    a or e takes the mark; in 'ou' the o does; otherwise the last vowel."""
    m = re.fullmatch(r"([a-zü:]+)([1-5])", syl.lower())
    if not m:
        return syl
    base, tone = m.group(1).replace('u:', 'ü').replace('v', 'ü'), int(m.group(2))
    if tone == 5:
        return base
    if 'a' in base:
        i = base.index('a')
    elif 'e' in base:
        i = base.index('e')
    elif 'ou' in base:
        i = base.index('o')
    else:
        i = max(base.rfind(v) for v in 'iouü')
        if i < 0:
            return base
    return base[:i] + TONE_MARKS[base[i]][tone - 1] + base[i + 1:]


def seeded(key):
    return random.Random(int(hashlib.sha256(key.encode('utf-8')).hexdigest()[:16], 16))


def mcq(eid, text, correct, pool, rng, n=4, near=()):
    """A multiple choice with up to n-1 distractors, shuffled deterministically: up to two
    from `near` first (the confusable ones, like the same syllable in another tone), the rest
    from pool. None if there is not even one distractor."""
    close = sorted({p for p in near if p and p != correct})
    picks = rng.sample(close, min(2, len(close), n - 1))
    others = sorted({p for p in pool if p and p != correct and p not in picks})
    picks += rng.sample(others, min(n - 1 - len(picks), len(others)))
    if not picks:
        return None
    choices = picks + [correct]
    rng.shuffle(choices)
    return {'id': eid, 'kind': 'mcq', 'prompt': {'text': text},
            'answer': {'choices': choices, 'correct': choices.index(correct)}}


def short_definition(defs, limit=60):
    """The first useful senses of a dictionary entry, short enough for a watch."""
    keep = []
    for d in defs:
        d = d.strip()
        if not d or d.startswith(('CL:', 'variant of', 'old variant of', 'see ', 'surname ', 'used in ', 'abbr. for')):
            continue
        d = re.sub(r'\s*\(.*?\)', '', d).strip()
        if d and d not in keep:
            keep.append(d)
        if len('; '.join(keep)) >= limit or len(keep) == 3:
            break
    out = '; '.join(keep)
    return out[:limit].rstrip(' ;,') if out else None


def read_cedict(path):
    """{'trad|simp[pin1 yin1]': [defs]}"""
    entries = {}
    line_re = re.compile(r'^(\S+) (\S+) \[([^\]]+)\] /(.+)/\s*$')
    with open(path, encoding='utf-8') as f:
        for line in f:
            if line.startswith('#'):
                continue
            m = line_re.match(line.strip())
            if m:
                trad, simp, pin, defs = m.groups()
                entries.setdefault(f'{trad}|{simp}[{pin}]', []).extend(defs.split('/'))
    return entries


def read_jsonl(path, field='character'):
    out = {}
    with open(path, encoding='utf-8') as f:
        for line in f:
            line = line.strip()
            if line:
                row = json.loads(line)
                out[row[field]] = row
    return out


def clean_term(row):
    """HSK lists a few terms with variants or an example word; take the first clean one."""
    simp = row['Simplified']
    if row.get('Variants'):
        try:
            for v in json.loads(row['Variants']):
                if v.get('Example'):
                    return None
                if v.get('Simplified'):
                    return v['Simplified'], v.get('Pinyin', row['Pinyin']), v.get('CEDICT', row['CEDICT'])
        except json.JSONDecodeError:
            pass
    simp = re.sub(r'[（(].*?[)）]', '', simp.split('|')[0])
    simp = re.sub(r'[0-9…]', '', simp)
    return simp, row['Pinyin'], row['CEDICT']


def numbered_syllables(cedict_key):
    m = re.search(r'\[([^\]]+)\]', cedict_key or '')
    return m.group(1).split() if m else []


def build(args):
    level = str(args.level)
    with open(args.hsk, encoding='utf-8') as f:
        all_rows = list(csv.DictReader(f))
    words = [r for r in all_rows if r['Level'] == level]
    # every reading each character has anywhere in HSK (all levels), so a character with two
    # readings (好 hǎo in 你好, hào in 爱好) never offers its other one as a wrong answer
    readings = {}
    for r in all_rows:
        for key in (r.get('CEDICT') or '').split('/'):
            syls = numbered_syllables(key)
            simp = key.split('|')[-1].split('[')[0]
            if len(syls) == len(simp):
                for ch, syl in zip(simp, syls):
                    readings.setdefault(ch, set()).add(numbered_to_marked(syl))
    with open(args.chars, encoding='utf-8') as f:
        char_rows = {r['Hanzi']: r for r in csv.DictReader(f)}
    mmah = read_jsonl(args.mmah_dict)
    graphics = read_jsonl(args.mmah_graphics)
    cedict = read_cedict(args.cedict) if args.cedict else {}

    # one pass over the word list: each term, its clean form, readings and meaning
    terms = []
    for r in words:
        t = clean_term(r)
        if not t:
            continue
        simp, pinyin, ced = t
        first_key = (ced or '').split('/')[0]
        syls = numbered_syllables(first_key)
        meaning = short_definition(cedict.get(first_key, [])) if cedict else None
        if not meaning and len(simp) == 1 and simp in mmah:
            meaning = short_definition(re.split(r'[;,]', mmah[simp].get('definition', '')))
        terms.append({'hsk': r['ID'], 'simp': simp, 'pinyin': pinyin, 'syls': syls, 'meaning': meaning,
                      'pos': r['POS']})

    # characters, in order of first appearance, with what we know of each
    chars = {}
    for t in terms:
        for i, ch in enumerate(t['simp']):
            if ch in chars or not ('一' <= ch <= '鿿'):
                continue
            # a word's syllables line up with its characters when the counts agree
            syl = t['syls'][i] if len(t['syls']) == len(t['simp']) else None
            mm = mmah.get(ch, {})
            single = next((x for x in terms if x['simp'] == ch), None)
            meaning = (single or {}).get('meaning') or short_definition(re.split(r'[;,]', mm.get('definition', '')))
            if single and single['syls']:
                syl = single['syls'][0]
            chars[ch] = {'ch': ch, 'syl': syl, 'meaning': meaning, 'mm': mm,
                         'writing': (char_rows.get(ch) or {}).get('WritingLevel') == level,
                         'graphics': graphics.get(ch)}

    char_meanings = [c['meaning'] for c in chars.values() if c['meaning']]
    word_meanings = [t['meaning'] for t in terms if t['meaning'] and len(t['simp']) > 1]
    char_list = list(chars)
    word_forms = [t['simp'] for t in terms if len(t['simp']) > 1]
    pinyins = [numbered_to_marked(c['syl']) for c in chars.values() if c['syl']]
    word_pinyins = [t['pinyin'] for t in terms if len(t['simp']) > 1]

    items = []
    seen_chars = set()
    report = {'chars': 0, 'words': 0, 'words_without_meaning': 0, 'chars_without_strokes': 0}

    def char_item(c):
        ch = c['ch']
        base = f'zh.c.{ch}'
        rng = seeded(base)
        marked = numbered_to_marked(c['syl']) if c['syl'] else None
        payload = {'hanzi': ch}
        if marked:
            payload['pinyin'] = marked
            payload['numbered'] = c['syl']
        if c['meaning']:
            payload['meaning'] = c['meaning']
        if c['mm'].get('radical'):
            payload['radical'] = c['mm']['radical']
        if c['mm'].get('decomposition'):
            payload['decomposition'] = c['mm']['decomposition']
        hint = (c['mm'].get('etymology') or {}).get('hint')
        if hint:
            payload['hint'] = hint
        if c['graphics']:
            payload['strokes'] = c['graphics']['strokes']
            payload['medians'] = c['graphics']['medians']
        else:
            report['chars_without_strokes'] += 1
        facets = []
        if c['meaning']:
            exs = [e for e in [
                mcq(f'{base}.meaning.c2m', ch, c['meaning'], char_meanings, rng),
                mcq(f'{base}.meaning.m2c', c['meaning'], ch, char_list, rng),
            ] if e]
            if exs:
                facets.append({'id': f'{base}.meaning', 'name': 'meaning', 'exercises': exs})
        if marked:
            tone = int(c['syl'][-1])
            letters = re.sub(r'[1-5]$', '', c['syl'])
            # a character with two readings (好 hǎo and hào) must not offer its other one as wrong
            valid = set(c['mm'].get('pinyin') or []) | readings.get(ch, set()) | {marked}
            same_syllable = [p for p in (numbered_to_marked(f'{letters}{t}') for t in range(1, 5)) if p not in valid]
            exs = [e for e in [
                mcq(f'{base}.reading.pinyin', ch, marked, [p for p in pinyins if p not in valid], rng, near=same_syllable),
                {'id': f'{base}.reading.tone', 'kind': 'mcq', 'prompt': {'text': f'{ch}: which tone?'},
                 'answer': {'choices': TONE_NAMES, 'correct': tone - 1}},
            ] if e]
            facets.append({'id': f'{base}.reading', 'name': 'reading', 'exercises': exs})
            facets.append({'id': f'{base}.speaking', 'name': 'speaking', 'requires': [f'{base}.reading'], 'exercises': [
                {'id': f'{base}.speaking.say', 'kind': 'speech', 'prompt': {'text': f'Say {ch}'},
                 'answer': {'target': ch, 'pinyin': marked}},
                {'id': f'{base}.speaking.tone', 'kind': 'tone', 'prompt': {'text': f'Say {ch} ({marked}) with its tone'},
                 'answer': {'target': c['syl'], 'tone': tone}},
            ]})
        if c['writing'] and c['graphics'] and any(f['name'] == 'meaning' for f in facets):
            facets.append({'id': f'{base}.writing', 'name': 'writing', 'requires': [f'{base}.meaning'], 'exercises': [
                {'id': f'{base}.writing.draw', 'kind': 'ink', 'prompt': {'text': f'Write {c["meaning"]}' + (f' ({marked})' if marked else '')},
                 'answer': {'target': ch, 'strokeCount': len(c['graphics']['strokes'])}},
            ]})
        if not facets:
            return None
        report['chars'] += 1
        return {'id': base, 'kind': 'hanzi', 'title': ch, 'payload': payload, 'facets': facets}

    for t in terms:
        for ch in t['simp']:
            if ch in chars and ch not in seen_chars:
                seen_chars.add(ch)
                it = char_item(chars[ch])
                if it:
                    items.append(it)
        if len(t['simp']) < 2:
            continue
        w = t['simp']
        base = f'zh.w.{w}'
        if any(i['id'] == base for i in items):
            continue
        rng = seeded(base)
        facets = []
        if t['meaning']:
            exs = [e for e in [
                mcq(f'{base}.meaning.w2m', w, t['meaning'], word_meanings, rng),
                mcq(f'{base}.meaning.m2w', t['meaning'], w, word_forms, rng),
            ] if e]
            if exs:
                facets.append({'id': f'{base}.meaning', 'name': 'meaning', 'exercises': exs})
        else:
            report['words_without_meaning'] += 1
        rp = mcq(f'{base}.reading.pinyin', w, t['pinyin'], word_pinyins, rng)
        if rp:
            facets.append({'id': f'{base}.reading', 'name': 'reading', 'exercises': [rp]})
            facets.append({'id': f'{base}.speaking', 'name': 'speaking', 'requires': [f'{base}.reading'], 'exercises': [
                {'id': f'{base}.speaking.say', 'kind': 'speech', 'prompt': {'text': f'Say {w}'},
                 'answer': {'target': w, 'pinyin': t['pinyin']}}]})
        if not facets:
            continue
        payload = {'hanzi': w, 'pinyin': t['pinyin'], 'pos': t['pos'], 'hsk': t['hsk']}
        if t['meaning']:
            payload['meaning'] = t['meaning']
        requires = sorted({f'zh.c.{ch}' for ch in w if any(i['id'] == f'zh.c.{ch}' for i in items)})
        items.append({'id': base, 'kind': 'word', 'title': w, 'payload': payload, 'requires': requires, 'facets': facets})
        report['words'] += 1

    nodes = []
    for n, start in enumerate(range(0, len(items), UNIT_SIZE), 1):
        nid = f'zh.hsk{level}.u{n:02d}'
        chunk = items[start:start + UNIT_SIZE]
        nodes.append({'id': nid, 'title': f'Unit {n}', 'description': ' '.join(i['title'] for i in chunk)})
        for i in chunk:
            i['node'] = nid
    items = [{'id': i['id'], 'node': i['node'], **{k: v for k, v in i.items() if k not in ('id', 'node')}} for i in items]

    sources = [
        {'id': 'hsk30', 'title': 'HSK 3.0 vocabulary (ivankra/hsk30)', 'url': 'https://github.com/ivankra/hsk30', 'license': 'MIT',
         'attribution': 'Word and character lists, levels and pinyin. Copyright (c) 2023 Ivan Krasilnikov.'},
        {'id': 'mmah-dictionary', 'title': 'Make Me a Hanzi dictionary', 'url': 'https://github.com/skishore/makemeahanzi', 'license': 'LGPL-3.0',
         'attribution': 'Character definitions, decompositions and etymology hints.'},
        {'id': 'mmah-graphics', 'title': 'Make Me a Hanzi stroke graphics', 'url': 'https://github.com/skishore/makemeahanzi', 'license': 'Arphic Public License',
         'attribution': 'Stroke outlines and medians, derived from fonts by Arphic Technology.'},
    ]
    if cedict:
        sources.append({'id': 'cc-cedict', 'title': 'CC-CEDICT', 'url': 'https://www.mdbg.net/chinese/dictionary?page=cc-cedict',
                        'license': 'CC BY-SA 4.0', 'attribution': 'Word definitions. Shared alike: this pack is CC BY-SA 4.0 as a whole.'})

    pack = {
        'format': 'sylibos.pack/1',
        'subject': {'id': 'zh', 'title': 'Mandarin Chinese', 'description': 'Reading, writing, listening and speaking Mandarin, from zero.'},
        'course': {'id': f'zh.hsk{level}', 'title': f'HSK {level} (HSK 3.0)', 'version': args.version,
                   'description': f'Every word and character of HSK 3.0 level {level}, characters before the words built from them.'},
        'sources': sources,
        'nodes': nodes,
        'items': items,
    }
    return pack, report


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    p.add_argument('--level', type=int, default=1, choices=[1, 2, 3, 4, 5, 6])
    p.add_argument('--version', type=int, default=COURSE_VERSION, help='course version; raise it on every re-import with new data')
    p.add_argument('--hsk', required=True)
    p.add_argument('--chars', required=True)
    p.add_argument('--mmah-dict', required=True)
    p.add_argument('--mmah-graphics', required=True)
    p.add_argument('--cedict')
    p.add_argument('--out', required=True)
    args = p.parse_args(argv)
    pack, report = build(args)
    os.makedirs(args.out, exist_ok=True)
    path = os.path.join(args.out, 'pack.json')
    with open(path, 'w', encoding='utf-8') as f:
        json.dump(pack, f, ensure_ascii=False, separators=(',', ':'), sort_keys=False)
    facets = sum(len(i['facets']) for i in pack['items'])
    print(f"wrote {path}: {len(pack['items'])} items ({report['chars']} characters, {report['words']} words), "
          f"{facets} facets, {len(pack['nodes'])} units; "
          f"{report['words_without_meaning']} words without a meaning (no CC-CEDICT), "
          f"{report['chars_without_strokes']} characters without stroke data")
    return 0


if __name__ == '__main__':
    sys.exit(main())
