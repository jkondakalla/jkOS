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
  speaking  say it (speech) and match its tone (tone, not for a neutral tone); needs reading first
  writing   draw it (ink), for characters on HSK's handwriting list; needs meaning first
and per multi-character word, which waits for its characters:
  meaning   both ways (only with CC-CEDICT)
  reading   its pinyin
  speaking  say it; needs reading first

Readings: a character is taught with its own reading (友 yǒu, not the neutral you of 朋友), and a
word's pinyin quiz offers the same syllables in other tones. Tone sandhi (你好 said níhǎo, 一样
yíyàng, 不是 búshì) is shown beside the written pinyin, and the said form is never a wrong answer.

A character or word that an earlier level teaches is left out (ids are global in SylibOS, and
it is learned already), so the six levels import side by side.
"""
import argparse
import csv
import hashlib
import json
import os
import random
import re
import sys

COURSE_VERSION = 2  # 2: readings, meanings, sandhi and tone-only pinyin choices (Dec 12)
UNIT_SIZE = 12
TONE_MARKS = {
    'a': 'āáǎà', 'e': 'ēéěè', 'i': 'īíǐì', 'o': 'ōóǒò', 'u': 'ūúǔù', 'ü': 'ǖǘǚǜ',
}
# Meanings for characters whose Make Me a Hanzi definition is not about the reading taught
# here (it gives one definition per character, mixing its readings: 的 'aim, goal' is dì, 呢
# 'wool' is ní, 着 'to make a move' is zhāo). Written by hand for the HSK 1 characters the
# build flagged, keyed by character and the numbered reading taught. CC-CEDICT, when given,
# covers the rest; the build prints any it still could not check.
CHAR_MEANINGS = {
    ('吧', 'ba5'): "particle for suggestions (let's...; ..., right?)",
    ('子', 'zi5'): 'noun suffix (as in 桌子 zhuōzi, table)',
    ('别', 'bie2'): "don't (do something); other",
    ('的', 'de5'): "possessive particle ('s; of)",
    ('大', 'da4'): 'big; great; large',
    ('差', 'cha4'): 'short of; lacking; poor (in quality)',
    ('打', 'da3'): 'to hit; to play (a ball game); to make (a call)',
    ('得', 'de2'): 'to get; to obtain',
    ('地', 'di4'): 'earth; ground; land',
    ('都', 'dou1'): 'all; both; already',
    ('少', 'shao3'): 'few; little; less',
    ('间', 'jian1'): 'between; among; room',
    ('假', 'jia4'): 'holiday; vacation; time off',
    ('分', 'fen1'): 'to divide; minute; cent; point',
    ('干', 'gan1'): 'dry',
    ('么', 'me5'): 'suffix of question words (什么 what, 怎么 how)',
    ('兴', 'xing4'): 'mood; interest (as in 高兴 happy)',
    ('给', 'gei3'): 'to give; for; to (someone)',
    ('还', 'hai2'): 'still; also; even more',
    ('看', 'kan4'): 'to look; to see; to read',
    ('喝', 'he1'): 'to drink',
    ('好', 'hao3'): 'good; well; very',
    ('和', 'he2'): 'and; with; peace',
    ('答', 'da2'): 'to answer; to reply',
    ('会', 'hui4'): 'can (know how to); will; meeting',
    ('几', 'ji3'): 'how many; a few; several',
    ('教', 'jiao1'): 'to teach',
    ('觉', 'jue2'): 'to feel; to sense (as in 觉得 to think)',
    ('了', 'le5'): 'particle: a completed action or a change',
    ('累', 'lei4'): 'tired; worn out',
    ('吗', 'ma5'): 'question particle (makes a yes or no question)',
    ('没', 'mei2'): 'not; did not; not have',
    ('系', 'xi4'): 'relation; system; department',
    ('们', 'men5'): 'plural suffix for people (我们 we, 你们 you all)',
    ('难', 'nan2'): 'hard; difficult',
    ('呢', 'ne5'): 'question particle (and...?; what about...?)',
    ('女', 'nu:3'): 'woman; female',
    ('谁', 'shei2'): 'who',
    ('同', 'tong2'): 'same; together; with',
    ('行', 'xing2'): 'OK; to go; capable',
    ('要', 'yao4'): 'to want; to need; will',
    ('着', 'zhe5'): 'particle: an ongoing action or state (-ing)',
    ('中', 'zhong1'): 'middle; center; in',
    ('重', 'zhong4'): 'heavy; important',
}
# The two characters whose tone changes by rule with the syllable after them; shown with them.
CHAR_NOTES = {
    '一': 'Said yī alone, in counting and in dates; yí before a fourth tone (一样 yíyàng), '
          'yì before the other tones (一起 yìqǐ).',
    '不': 'Said bù, but bú before a fourth tone (不是 búshì, 不对 búduì).',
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


TONE_OF_MARK = {m: t + 1 for marks in TONE_MARKS.values() for t, m in enumerate(marks)}
SEPARATORS = " '’-·"


def tone_of(syl):
    """'hao3' -> 3; anything without a tone digit counts as neutral (5)."""
    return int(syl[-1]) if syl and syl[-1] in '12345' else 5


def plain(text):
    """Pinyin without tone marks, lower case, ü kept: 'Nǚ'ér' -> "nü'er"."""
    out = []
    for ch in text:
        for base, marks in TONE_MARKS.items():
            if ch.lower() in marks:
                ch = base
                break
        out.append(ch.lower())
    return ''.join(out)


def syllable_letters(syl):
    """'lu:3' -> 'lü', 'r5' -> 'r'."""
    return re.sub(r'[1-5]$', '', syl.lower()).replace('u:', 'ü').replace('v', 'ü')


def segment(display, syls):
    """Where each numbered syllable sits in a written pinyin string, as (start, end) spans, or
    None when they do not line up. 'nǐ hǎo' with [ni3, hao3] -> [(0, 2), (3, 6)]. An erhua
    'r5' is the r written onto the syllable before it (yīhuìr)."""
    spans, i = [], 0
    low = plain(display)
    for syl in syls:
        while i < len(low) and low[i] in SEPARATORS:
            i += 1
        letters = syllable_letters(syl)
        if not letters or low[i:i + len(letters)] != letters:
            return None
        spans.append((i, i + len(letters)))
        i += len(letters)
    while i < len(low) and low[i] in SEPARATORS:
        i += 1
    return spans if i == len(low) else None


def written_tones(display, spans):
    """The tone each span of a written pinyin string carries: its mark, or neutral."""
    return [next((TONE_OF_MARK[c.lower()] for c in display[a:b] if c.lower() in TONE_OF_MARK), 5) for a, b in spans]


def retone(display, spans, tones):
    """The written pinyin with each syllable given the tone in `tones`, keeping its spacing and
    capitals: retone('nǐ hǎo', spans, [2, 3]) -> 'ní hǎo'."""
    out, last = [], 0
    for (a, b), tone in zip(spans, tones):
        out.append(display[last:a])
        part = numbered_to_marked(f'{plain(display[a:b])}{tone}')
        if display[a].isupper():
            part = part[0].upper() + part[1:]
        out.append(part)
        last = b
    out.append(display[last:])
    return ''.join(out)


# 一 keeps yī where it is a number in a sequence (第一, 一月, 一号) or ends the word (十一).
YI_KEEPS_BEFORE = set('月号日楼')


def sandhi(word, tones):
    """The tones as they are said, from the tones a dictionary writes (citation tones):
      3 3  -> 2 3   (你好 nǐhǎo is said níhǎo; each third tone before a third tone)
      不   -> bú before a fourth tone (不是 búshì)
      一   -> yí before a fourth tone, yì before a first, second or third (一样 yíyàng, 一起 yìqǐ),
              but yī at the end, after 第, and before 月, 号, 日 or 楼 (dates, floors).
    A neutral tone after 一 or 不 counts as the tone it carries underneath, which the dictionary
    does not give, so those stay as written. `word` and `tones` line up one to one."""
    said = list(tones)
    for i, t in enumerate(tones[:-1]):
        nxt = tones[i + 1]
        ch = word[i] if i < len(word) else ''
        if t == 3 and nxt == 3:
            said[i] = 2
        elif ch == '不' and t == 4 and nxt == 4:
            said[i] = 2
        elif ch == '一' and t == 1 and nxt in (1, 2, 3, 4):
            if (i > 0 and word[i - 1] == '第') or word[i + 1] in YI_KEEPS_BEFORE:
                continue
            said[i] = 2 if nxt == 4 else 4
    return said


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


def senses(meaning):
    """The separate senses of a short definition, compared loosely: 'to read; to study (books)'
    -> {'read', 'study'}."""
    return {re.sub(r'^to ', '', re.sub(r'\s*\(.*?\)', '', x).strip().lower()) for x in (meaning or '').split(';')} - {''}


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


def word_sound(word, display, all_syls):
    """How a word's written pinyin lines up with its dictionary syllables, and how it is said.
    None when they do not line up (then only the written form is known). Otherwise:
      spans    where each syllable sits in the written pinyin
      valid    every tone sequence that is right for it: as HSK writes it, as each dictionary
               reading writes it, and both as said (after tone sandhi). None of these may ever
               be offered as a wrong answer.
      tones    the tones as written
      spoken   the written pinyin with sandhi applied, when that differs (你好 -> ní hǎo)
      note     why it differs"""
    for syls in all_syls:
        spans = segment(display, syls)
        if spans:
            break
    else:
        return None
    written = written_tones(display, spans)
    valid = {tuple(written)}
    for syls in all_syls:
        if len(syls) == len(spans):
            valid.add(tuple(tone_of(x) for x in syls))
    aligned = len(word) == len(spans)
    if aligned:
        for seq in list(valid):
            valid.add(tuple(sandhi(word, list(seq))))
    out = {'spans': spans, 'tones': written, 'valid': valid}
    said = sandhi(word, written) if aligned else written
    if said != written:
        out['spoken'] = retone(display, spans, said)
        why = []
        for i, (a, b) in enumerate(zip(written, said)):
            if a != b:
                if word[i] == '一':
                    why.append('一 is yí before a fourth tone' if b == 2 else '一 is yì before a first, second or third tone')
                elif word[i] == '不':
                    why.append('不 is bú before a fourth tone')
                else:
                    why.append('a third tone before another third tone is said as a second')
        out['note'] = f"Said {out['spoken']}: " + '; '.join(dict.fromkeys(why)) + '.'
    return out


def word_pinyin_mcq(eid, word, display, sound, pool, rng):
    """Pick the right pinyin for a word. The wrong answers are the same syllables with one tone
    changed (àihào: āihào, àihǎo, ...), because tones are what a learner confuses, and because
    they look exactly like the answer: other words' pinyin would differ in length and spacing,
    which gives the answer away. A syllable that is neutral in any right reading is left alone
    (kèqi and kèqì are both heard). Falls back to other words' pinyin, with the same number of
    spaces, when the syllables do not line up."""
    wrong = []
    if sound:
        changeable = [i for i, tone in enumerate(sound['tones'])
                      if all(seq[i] in (1, 2, 3, 4) for seq in sound['valid'])]
        for i in changeable:
            for tone in (1, 2, 3, 4):
                seq = list(sound['tones'])
                seq[i] = tone
                if tuple(seq) not in sound['valid']:
                    wrong.append(retone(display, sound['spans'], seq))
    wrong = sorted(set(wrong) - {display})
    picks = rng.sample(wrong, min(3, len(wrong)))
    if len(picks) < 3:
        same_shape = sorted({p for p in pool if p != display and p not in picks and p.count(' ') == display.count(' ')
                             and plain(p) != plain(display)})
        picks += rng.sample(same_shape, min(3 - len(picks), len(same_shape)))
    if not picks:
        return None
    choices = picks + [display]
    rng.shuffle(choices)
    return {'id': eid, 'kind': 'mcq', 'prompt': {'text': word},
            'answer': {'choices': choices, 'correct': choices.index(display)}}


def row_keys(row):
    """Every CC-CEDICT key an HSK row names: its own, then its variants'."""
    keys = [k for k in (row.get('CEDICT') or '').split('/') if k]
    if row.get('Variants'):
        try:
            keys += [v['CEDICT'] for v in json.loads(row['Variants']) if v.get('CEDICT') and not v.get('Example')]
        except (json.JSONDecodeError, TypeError):
            pass
    return keys


def key_parts(key):
    """'媽媽|妈妈[ma1 ma5]' -> ('妈妈', ['ma1', 'ma5'])."""
    return key.split('|')[-1].split('[')[0], numbered_syllables(key)


def marked_to_numbered(marked):
    """'hǎo' -> 'hao3', 'lǜ' -> 'lü4', 'de' -> 'de5'."""
    tone = next((TONE_OF_MARK[c] for c in marked.lower() if c in TONE_OF_MARK), 5)
    return f'{plain(marked)}{tone}'


def build(args):
    level = str(args.level)
    with open(args.hsk, encoding='utf-8') as f:
        all_rows = list(csv.DictReader(f))
    words = [r for r in all_rows if r['Level'] == level]
    # every reading each character has anywhere in HSK (all levels), so a character with two
    # readings (好 hǎo in 你好, hào in 爱好) never offers its other one as a wrong answer
    readings = {}
    for r in all_rows:
        for key in row_keys(r):
            simp, syls = key_parts(key)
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
        all_syls = [numbered_syllables(k) for k in (ced or '').split('/') if numbered_syllables(k)]
        terms.append({'hsk': r['ID'], 'simp': simp, 'pinyin': pinyin, 'syls': syls, 'meaning': meaning,
                      'pos': r['POS'], 'all_syls': all_syls})

    # Which reading to teach for each character. A word's dictionary key gives the reading the
    # character has IN THAT WORD, which is often not its own: 友 is yǒu, but neutral in 朋友
    # péngyou, and 地 is the particle de as well as dì (ground). So, in order:
    #   1. the character's own HSK entry at this level (a toned reading over a neutral one; of
    #      two toned ones, the one this level's words use more),
    #   2. the toned reading this level's words use most,
    #   3. its own entry, then words, at any level, then Make Me a Hanzi,
    #   4. neutral when its own entry here is neutral (的, 吗, 了: particles and suffixes), or when
    #      nothing gives it a tone.
    singles, in_words = {}, {}
    for r in all_rows:
        here = r['Level'] == level
        for key in row_keys(r):
            simp, syls = key_parts(key)
            if len(syls) != len(simp):
                continue
            if len(simp) == 1:
                singles.setdefault(simp, []).append((here, syls[0].lower()))
            else:
                for ch, syl in zip(simp, syls):
                    in_words.setdefault(ch, []).append((here, syl.lower()))
    cedict_by_reading = {}
    for key, defs in cedict.items():
        simp, syls = key_parts(key)
        cedict_by_reading.setdefault((simp, ' '.join(syls).lower()), []).extend(defs)

    def pick(found, level_only):
        syls = [syl for here, syl in found if here or not level_only]
        toned = [syl for syl in syls if tone_of(syl) != 5]
        return toned, syls

    def reading_of(ch):
        word_use = [syl for here, syl in in_words.get(ch, []) if here]
        for level_only in (True, False):
            toned, syls = pick(singles.get(ch, []), level_only)
            if toned:
                return max(dict.fromkeys(toned), key=lambda x: (word_use.count(x) + toned.count(x), -toned.index(x)))
            if level_only and syls:
                return syls[0]  # its own entry here is neutral: a particle or suffix (的, 吗, 们)
            if level_only:
                wt, _ = pick(in_words.get(ch, []), True)
                if wt:
                    return max(dict.fromkeys(wt), key=lambda x: (wt.count(x), -wt.index(x)))
        wt, _ = pick(in_words.get(ch, []), False)
        if wt:
            return max(dict.fromkeys(wt), key=lambda x: (wt.count(x), -wt.index(x)))
        mm_toned = [marked_to_numbered(p) for p in (mmah.get(ch, {}).get('pinyin') or []) if tone_of(marked_to_numbered(p)) != 5]
        if mm_toned:
            return mm_toned[0]
        _, syls = pick(singles.get(ch, []) + in_words.get(ch, []), False)
        return syls[0] if syls else None

    # What earlier levels' packs already teach. Item ids are global in SylibOS, so a level 2 pack
    # that made zh.c.好 again would be refused once level 1 is imported (and would teach a
    # character a second time). A word listed at two levels is taught at the lower one.
    earlier_terms = [clean_term(r) for r in all_rows if r['Level'].isdigit() and int(r['Level']) < int(level)]
    earlier_words = {t[0] for t in earlier_terms if t and len(t[0]) > 1}
    earlier_chars = {ch for t in earlier_terms if t for ch in t[0]}

    # characters, in order of first appearance, with what we know of each
    chars = {}
    report_meanings = []
    for t in terms:
        for ch in t['simp']:
            if ch in chars or ch in earlier_chars or not ('一' <= ch <= '鿿'):
                continue
            mm = mmah.get(ch, {})
            syl = reading_of(ch)
            meaning, checked = None, False
            if syl and (ch, syl) in CHAR_MEANINGS:
                meaning, checked = CHAR_MEANINGS[(ch, syl)], True
            elif syl and cedict_by_reading.get((ch, syl)):
                meaning, checked = short_definition(cedict_by_reading[(ch, syl)]), True
            if not meaning:
                meaning = short_definition(re.split(r'[;,]', mm.get('definition', '')))
                # Make Me a Hanzi gives one definition per character, mixing its readings'
                # senses (的 'aim; goal' is dì, 呢 'wool' is ní). Trust it only for a character
                # with one reading, the one taught here.
                readings_seen = {s for _, s in singles.get(ch, []) + in_words.get(ch, []) if tone_of(s) != 5}
                mm_readings = {marked_to_numbered(p) for p in (mm.get('pinyin') or [])}
                checked = bool(syl) and tone_of(syl) != 5 and readings_seen <= {syl} and syl in mm_readings
                if meaning and not checked:
                    report_meanings.append(f'{ch} {numbered_to_marked(syl) if syl else "?"}')
            chars[ch] = {'ch': ch, 'syl': syl, 'meaning': meaning, 'mm': mm,
                         # on HSK's handwriting list at any level: it is written where it is first
                         # taught, since an earlier level's pack skips it and a later one never has it
                         'writing': bool((char_rows.get(ch) or {}).get('WritingLevel')),
                         'graphics': graphics.get(ch)}

    char_meanings = [c['meaning'] for c in chars.values() if c['meaning']]
    word_meanings = [t['meaning'] for t in terms if t['meaning'] and len(t['simp']) > 1]
    char_list = list(chars)
    word_forms = [t['simp'] for t in terms if len(t['simp']) > 1]
    word_meaning = {t['simp']: t['meaning'] for t in terms if len(t['simp']) > 1}
    pinyins = [numbered_to_marked(c['syl']) for c in chars.values() if c['syl']]
    word_pinyins = [t['pinyin'] for t in terms if len(t['simp']) > 1]

    items = []
    seen_chars = set()
    report = {'chars': 0, 'words': 0, 'words_without_meaning': 0, 'chars_without_strokes': 0,
              'meanings_to_check': report_meanings}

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
        if ch in CHAR_NOTES:
            payload['note'] = CHAR_NOTES[ch]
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
            # a wrong answer that shares a sense with the right one (两 and 二 are both 'two',
            # 门 and 口 both 'gate') would be right too, so it is never offered
            own = senses(c['meaning'])
            exs = [e for e in [
                mcq(f'{base}.meaning.c2m', ch, c['meaning'], [m for m in char_meanings if not senses(m) & own], rng),
                mcq(f'{base}.meaning.m2c', c['meaning'], ch,
                    [x for x in char_list if not senses(chars[x]['meaning'] or '') & own], rng),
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
            speaking = [{'id': f'{base}.speaking.say', 'kind': 'speech', 'prompt': {'text': f'Say {ch}'},
                         'answer': {'target': ch, 'pinyin': marked}}]
            if ch in CHAR_NOTES:  # shown with the verdict
                speaking[0]['answer']['note'] = CHAR_NOTES[ch]
                for e in exs:
                    if e['id'].endswith('.reading.pinyin'):
                        e['answer']['note'] = CHAR_NOTES[ch]
            # a neutral tone has no shape of its own: it is short and takes its pitch from the
            # syllable before it, so there is nothing to match when the syllable is said alone
            if tone != 5:
                speaking.append({'id': f'{base}.speaking.tone', 'kind': 'tone',
                                 'prompt': {'text': f'Say {ch} ({marked}) with its tone'},
                                 'answer': {'target': c['syl'], 'tone': tone}})
            facets.append({'id': f'{base}.speaking', 'name': 'speaking', 'requires': [f'{base}.reading'],
                           'exercises': speaking})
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
        if w in earlier_words or any(i['id'] == base for i in items):
            continue
        rng = seeded(base)
        facets = []
        if t['meaning']:
            own = senses(t['meaning'])
            exs = [e for e in [
                mcq(f'{base}.meaning.w2m', w, t['meaning'], [m for m in word_meanings if not senses(m) & own], rng),
                mcq(f'{base}.meaning.m2w', t['meaning'], w,
                    [x for x in word_forms if not senses(word_meaning.get(x) or '') & own], rng),
            ] if e]
            if exs:
                facets.append({'id': f'{base}.meaning', 'name': 'meaning', 'exercises': exs})
        else:
            report['words_without_meaning'] += 1
        sound = word_sound(w, t['pinyin'], t['all_syls'])
        rp = word_pinyin_mcq(f'{base}.reading.pinyin', w, t['pinyin'], sound, word_pinyins, rng)
        say = {'target': w, 'pinyin': t['pinyin']}
        if sound and sound.get('spoken'):
            say['spoken'] = sound['spoken']
            say['note'] = sound['note']  # the watch shows an answer's note with the verdict
            if rp:
                rp['answer']['note'] = sound['note']
        if rp:
            facets.append({'id': f'{base}.reading', 'name': 'reading', 'exercises': [rp]})
            facets.append({'id': f'{base}.speaking', 'name': 'speaking', 'requires': [f'{base}.reading'], 'exercises': [
                {'id': f'{base}.speaking.say', 'kind': 'speech', 'prompt': {'text': f'Say {w}'}, 'answer': say}]})
        if not facets:
            continue
        payload = {'hanzi': w, 'pinyin': t['pinyin'], 'pos': t['pos'], 'hsk': t['hsk']}
        if sound and sound.get('spoken'):
            payload['spoken'] = sound['spoken']
            payload['note'] = sound['note']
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
    if report['meanings_to_check']:
        print(f"{len(report['meanings_to_check'])} character meanings may describe another reading "
              f"(add CC-CEDICT or CHAR_MEANINGS): {', '.join(report['meanings_to_check'])}")
    return 0


if __name__ == '__main__':
    sys.exit(main())
