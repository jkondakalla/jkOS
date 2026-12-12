"""Tests for zh_hsk_pack.py on small made-up inputs, so they run anywhere.

    python3 -I -m unittest discover -s apps/sylibos/ingest/test
"""
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
import zh_hsk_pack as z  # noqa: E402

HSK = """ID,Simplified,Traditional,Pinyin,POS,Level,WebNo,WebPinyin,OCR,Variants,CEDICT
L1-0001,好,好,hǎo,A,1,1,hǎo,好,,好|好[hao3]
L1-0002,你,你,nǐ,R,1,2,nǐ,你,,你|你[ni3]
L1-0003,你好,你好,nǐ hǎo,IJ,1,3,nǐ hǎo,你好,,你好|你好[ni3 hao3]
L1-0004,妈妈,媽媽,māma,N,1,4,māma,妈妈,,媽媽|妈妈[ma1 ma5]
L1-0005,大,大,dà,A,1,5,dà,大,,大|大[da4]
L1-0006,朋友,朋友,péngyou,N,1,6,péngyou,朋友,,朋友|朋友[peng2 you5]
L1-0007,的,的,de,Aux,1,7,de,的,,的|的[de5]
L1-0008,地,地,de,Aux,1,8,de,地,,地|地[de5]
L1-0009,地,地,dì,N,1,9,dì,地,,地|地[di4]
L1-0010,一样,一樣,yīyàng,A,1,10,yīyàng,一样,,一樣|一样[yi1 yang4]
L1-0011,一起,一起,yīqǐ,Adv,1,11,yīqǐ,一起,,一起|一起[yi1 qi3]
L1-0012,不是,不是,bù shì,V,1,12,bù shì,不是,,不是|不是[bu4 shi4]
L1-0013,二,二,èr,Num,1,13,èr,二,,二|二[er4]
L1-0014,两,兩,liǎng,Num,1,14,liǎng,两,,兩|两[liang3]
L1-0015,女儿,女兒,nǚ'ér,N,1,15,nǚ'ér,女儿,,女兒|女儿[nu:3 er2]
L1-0016,一会儿,一會兒,yīhuìr,N,1,16,yīhuìr,一会儿,,一會兒|一会儿[yi1 hui4 r5]
L1-0017,爸爸|爸,爸爸|爸,bàba|bà,N,1,17,bàba|bà,爸爸｜爸,"[{""Simplified"": ""爸爸"", ""Pinyin"": ""bàba"", ""POS"": ""N"", ""Traditional"": ""爸爸"", ""CEDICT"": ""爸爸|爸爸[ba4 ba5]""}, {""Simplified"": ""爸"", ""Pinyin"": ""bà"", ""POS"": ""N"", ""Traditional"": ""爸"", ""CEDICT"": ""爸|爸[ba4]""}]",爸爸|爸爸[ba4 ba5]
L2-0001,爱好,愛好,àihào,N,2,1,àihào,爱好,,愛好|爱好[ai4 hao4]
L2-0002,你好,你好,nǐ hǎo,IJ,2,2,nǐ hǎo,你好,,你好|你好[ni3 hao3]
L3-0001,目的,目的,mùdì,N,3,1,mùdì,目的,,目的|目的[mu4 di4]
L3-0002,友好,友好,yǒuhǎo,A,3,2,yǒuhǎo,友好,,友好|友好[you3 hao3]
"""
CHARS = """Hanzi,Level,WritingLevel,Traditional,Freq,Examples
好,1,1,,1,
你,1,1,,1,
妈,1,,,1,
大,1,2,,1,
"""
DICT = [
    {'character': '好', 'definition': 'good, excellent', 'pinyin': ['hǎo'], 'radical': '女', 'decomposition': '⿰女子'},
    {'character': '你', 'definition': 'you', 'pinyin': ['nǐ']},
    {'character': '妈', 'definition': 'mother, mama', 'pinyin': ['mā']},
    {'character': '大', 'definition': 'big, great', 'pinyin': ['dà']},
    {'character': '朋', 'definition': 'friend, pal', 'pinyin': ['péng']},
    {'character': '友', 'definition': 'friend, companion', 'pinyin': ['yǒu']},
    {'character': '的', 'definition': 'aim, goal; of; possessive particle', 'pinyin': ['de']},
    {'character': '地', 'definition': 'earth, ground; structural particle', 'pinyin': ['de']},
    {'character': '一', 'definition': 'one; a, an', 'pinyin': ['yī']},
    {'character': '样', 'definition': 'shape, form, pattern', 'pinyin': ['yàng']},
    {'character': '起', 'definition': 'to rise, to stand up', 'pinyin': ['qǐ']},
    {'character': '不', 'definition': 'no, not; un-', 'pinyin': ['bù']},
    {'character': '是', 'definition': 'to be; yes, right', 'pinyin': ['shì']},
    {'character': '二', 'definition': 'two; twice', 'pinyin': ['èr']},
    {'character': '两', 'definition': 'two, both', 'pinyin': ['liǎng']},
    {'character': '女', 'definition': 'woman, girl', 'pinyin': ['nǚ']},
    {'character': '儿', 'definition': 'son, child', 'pinyin': ['ér']},
    {'character': '会', 'definition': 'can; meeting', 'pinyin': ['huì']},
    {'character': '爸', 'definition': 'father, papa', 'pinyin': ['bà']},
    {'character': '爱', 'definition': 'to love, to like', 'pinyin': ['ài']},
]
GRAPHICS = [
    {'character': '好', 'strokes': ['M 1 1'] * 6, 'medians': [[[0, 0], [1, 1]]] * 6},
    {'character': '你', 'strokes': ['M 1 1'] * 7, 'medians': [[[0, 0], [1, 1]]] * 7},
    {'character': '大', 'strokes': ['M 1 1'] * 3, 'medians': [[[0, 0], [1, 1]]] * 3},
]
CEDICT = """# made up
好 好 [hao3] /good/well/proper/
你好 你好 [ni3 hao3] /hello/hi/
媽媽 妈妈 [ma1 ma5] /mama/mommy/mother/
"""


class Inputs:
    def __init__(self, cedict=False, level=1):
        self.dir = tempfile.TemporaryDirectory()
        d = self.dir.name
        def put(name, text):
            path = os.path.join(d, name)
            with open(path, 'w', encoding='utf-8') as f:
                f.write(text)
            return path
        argv = ['--level', str(level),
                '--hsk', put('hsk.csv', HSK), '--chars', put('chars.csv', CHARS),
                '--mmah-dict', put('dict.txt', '\n'.join(json.dumps(x, ensure_ascii=False) for x in DICT)),
                '--mmah-graphics', put('graphics.txt', '\n'.join(json.dumps(x, ensure_ascii=False) for x in GRAPHICS)),
                '--out', os.path.join(d, 'out')]
        if cedict:
            argv += ['--cedict', put('cedict.u8', CEDICT)]
        self.argv = argv

    def run(self):
        with open(os.devnull, 'w') as devnull:
            old, sys.stdout = sys.stdout, devnull
            try:
                z.main(self.argv)
            finally:
                sys.stdout = old
        with open(os.path.join(self.dir.name, 'out', 'pack.json'), encoding='utf-8') as f:
            return json.load(f)


def by_id(pack):
    return {i['id']: i for i in pack['items']}


def exercise(item, suffix):
    return next(e for f in item['facets'] for e in f['exercises'] if e['id'].endswith(suffix))


class TestPinyin(unittest.TestCase):
    def test_marks(self):
        self.assertEqual(z.numbered_to_marked('hao3'), 'hǎo')
        self.assertEqual(z.numbered_to_marked('lu:4'), 'lǜ')
        self.assertEqual(z.numbered_to_marked('gou3'), 'gǒu')
        self.assertEqual(z.numbered_to_marked('dui4'), 'duì')
        self.assertEqual(z.numbered_to_marked('ma5'), 'ma')
        self.assertEqual(z.numbered_to_marked('Zhong1'), 'zhōng')
        # iu and ui mark their last vowel; ü keeps its dots under the mark
        self.assertEqual(z.numbered_to_marked('liu4'), 'liù')
        self.assertEqual(z.numbered_to_marked('gui4'), 'guì')
        self.assertEqual(z.numbered_to_marked('nu:3'), 'nǚ')
        self.assertEqual(z.numbered_to_marked('lu:e4'), 'lüè')
        self.assertEqual(z.numbered_to_marked('xue2'), 'xué')
        self.assertEqual(z.numbered_to_marked('er2'), 'ér')
        self.assertEqual(z.numbered_to_marked('r5'), 'r')

    def test_marks_back_to_numbers(self):
        self.assertEqual(z.marked_to_numbered('hǎo'), 'hao3')
        self.assertEqual(z.marked_to_numbered('lǜ'), 'lü4')
        self.assertEqual(z.marked_to_numbered('de'), 'de5')

    def test_segment_and_retone_keep_the_writing(self):
        spans = z.segment("nǚ'ér", ['nu:3', 'er2'])
        self.assertEqual(spans, [(0, 2), (3, 5)])
        self.assertEqual(z.retone("nǚ'ér", spans, [4, 2]), "nǜ'ér")
        spans = z.segment('Běijīng', ['Bei3', 'jing1'])
        self.assertEqual(z.retone('Běijīng', spans, [2, 1]), 'Béijīng')
        spans = z.segment('yīhuìr', ['yi1', 'hui4', 'r5'])  # erhua: the r joins the syllable before
        self.assertEqual(spans, [(0, 2), (2, 5), (5, 6)])
        self.assertIsNone(z.segment('nǐ hǎo', ['ni3']))


class TestSandhi(unittest.TestCase):
    def test_third_tones(self):
        self.assertEqual(z.sandhi('你好', [3, 3]), [2, 3])
        self.assertEqual(z.sandhi('洗手间', [3, 3, 1]), [2, 3, 1])
        self.assertEqual(z.sandhi('姐姐', [3, 5]), [3, 5])  # a neutral tone after a third: no change

    def test_yi(self):
        self.assertEqual(z.sandhi('一样', [1, 4]), [2, 4])
        self.assertEqual(z.sandhi('一起', [1, 3]), [4, 3])
        self.assertEqual(z.sandhi('一边', [1, 1]), [4, 1])
        self.assertEqual(z.sandhi('一', [1]), [1])
        self.assertEqual(z.sandhi('第一', [4, 1]), [4, 1])
        self.assertEqual(z.sandhi('一月', [1, 4]), [1, 4])  # a date keeps yī
        self.assertEqual(z.sandhi('十一', [2, 1]), [2, 1])

    def test_bu(self):
        self.assertEqual(z.sandhi('不是', [4, 4]), [2, 4])
        self.assertEqual(z.sandhi('不好', [4, 3]), [4, 3])
        self.assertEqual(z.sandhi('对不起', [4, 5, 3]), [4, 5, 3])


class TestPack(unittest.TestCase):
    def setUp(self):
        self.inputs = Inputs()
        self.pack = self.inputs.run()
        self.items = by_id(self.pack)

    def tearDown(self):
        self.inputs.dir.cleanup()

    def test_shape(self):
        self.assertEqual(self.pack['format'], 'sylibos.pack/1')
        self.assertEqual(self.pack['course']['id'], 'zh.hsk1')
        self.assertEqual(self.pack['subject']['id'], 'zh')
        self.assertTrue(all(s['license'] for s in self.pack['sources']))
        self.assertNotIn('cc-cedict', [s['id'] for s in self.pack['sources']])

    def test_characters_before_the_words_built_from_them(self):
        order = [i['id'] for i in self.pack['items']]
        self.assertLess(order.index('zh.c.你'), order.index('zh.w.你好'))
        self.assertLess(order.index('zh.c.好'), order.index('zh.w.你好'))
        self.assertEqual(self.items['zh.w.你好']['requires'], ['zh.c.你', 'zh.c.好'])
        self.assertNotIn('zh.w.爱好', self.items)  # level 2

    def test_character_facets(self):
        hao = self.items['zh.c.好']
        self.assertEqual([f['name'] for f in hao['facets']], ['meaning', 'reading', 'speaking', 'writing'])
        self.assertEqual(hao['payload']['numbered'], 'hao3')
        self.assertEqual(len(hao['payload']['medians']), 6)
        writing = next(f for f in hao['facets'] if f['name'] == 'writing')
        self.assertEqual(writing['requires'], ['zh.c.好.meaning'])
        # 大 is on the handwriting list from level 2, but level 1 teaches it, so it is written here
        self.assertIn('writing', [f['name'] for f in self.items['zh.c.大']['facets']])
        self.assertEqual(exercise(hao, 'writing.draw')['answer'], {'target': '好', 'strokeCount': 6})
        self.assertEqual(exercise(hao, 'speaking.tone')['answer'], {'target': 'hao3', 'tone': 3})
        tone = exercise(hao, 'reading.tone')['answer']
        self.assertEqual(tone['correct'], 2)

    def test_no_writing_without_strokes_or_off_the_writing_list(self):
        ma = self.items['zh.c.妈']  # not on the writing list and no graphics
        self.assertNotIn('writing', [f['name'] for f in ma['facets']])

    def test_another_reading_is_never_a_wrong_answer(self):
        # 好 is hào in 爱好 (level 2), so hào must not be offered as wrong for 好
        choices = exercise(self.items['zh.c.好'], 'reading.pinyin')['answer']['choices']
        self.assertIn('hǎo', choices)
        self.assertNotIn('hào', choices)

    def test_mcq_answers_are_right(self):
        for item in self.pack['items']:
            for f in item['facets']:
                for e in f['exercises']:
                    if e['kind'] == 'mcq':
                        a = e['answer']
                        self.assertEqual(len(set(a['choices'])), len(a['choices']), e['id'])
                        self.assertTrue(0 <= a['correct'] < len(a['choices']), e['id'])

    def test_a_character_is_taught_with_its_own_reading(self):
        # 友 is neutral in 朋友 péngyou, but it is yǒu
        you = self.items['zh.c.友']
        self.assertEqual(you['payload']['pinyin'], 'yǒu')
        self.assertEqual(exercise(you, 'speaking.tone')['answer'], {'target': 'you3', 'tone': 3})
        # 地 is the particle de and dì (ground): the toned one is taught
        self.assertEqual(self.items['zh.c.地']['payload']['pinyin'], 'dì')
        # 的 is dì in 目的 (level 3), but level 1 lists it as the particle de, so de it is
        de = self.items['zh.c.的']
        self.assertEqual(de['payload']['pinyin'], 'de')
        self.assertEqual(de['payload']['meaning'], z.CHAR_MEANINGS[('的', 'de5')])
        tone = exercise(de, 'reading.tone')['answer']
        self.assertEqual(tone['choices'][tone['correct']], 'neutral tone')
        # a neutral tone has no contour to match on its own
        self.assertNotIn('speaking.tone', [e['id'][-13:] for f in de['facets'] for e in f['exercises']])
        # a variant pair (爸爸|爸) still gives the character its reading
        self.assertEqual(self.items['zh.c.爸']['payload']['pinyin'], 'bà')

    def test_sandhi_is_shown_and_never_a_wrong_answer(self):
        cases = {'zh.w.你好': 'ní hǎo', 'zh.w.一样': 'yíyàng', 'zh.w.一起': 'yìqǐ', 'zh.w.不是': 'bú shì',
                 'zh.w.一会儿': 'yíhuìr'}
        for wid, said in cases.items():
            item = self.items[wid]
            self.assertEqual(item['payload']['spoken'], said, wid)
            self.assertTrue(item['payload']['note'].startswith(f'Said {said}:'), wid)
            self.assertEqual(exercise(item, 'speaking.say')['answer']['spoken'], said)
            self.assertNotIn(said, exercise(item, 'reading.pinyin')['answer']['choices'], wid)
            self.assertEqual(exercise(item, 'reading.pinyin')['answer']['note'], item['payload']['note'])
        self.assertNotIn('spoken', self.items['zh.w.妈妈']['payload'])
        self.assertIn('fourth tone', self.items['zh.c.一']['payload']['note'])
        self.assertIn('bú', self.items['zh.c.不']['payload']['note'])
        self.assertEqual(exercise(self.items['zh.c.一'], 'speaking.say')['answer']['note'], z.CHAR_NOTES['一'])

    def test_word_pinyin_choices_differ_only_in_tone(self):
        for wid in ('zh.w.你好', 'zh.w.妈妈', 'zh.w.女儿', 'zh.w.一会儿', 'zh.w.朋友'):
            a = exercise(self.items[wid], 'reading.pinyin')['answer']
            right = a['choices'][a['correct']]
            self.assertEqual(len(a['choices']), 4, wid)
            for c in a['choices']:
                self.assertEqual(z.plain(c), z.plain(right), (wid, c))
        # 朋友's neutral you is never given a tone as a wrong answer (péngyou vs péngyǒu)
        self.assertTrue(all(c.endswith('you') for c in exercise(self.items['zh.w.朋友'], 'reading.pinyin')['answer']['choices']))

    def test_a_shared_sense_is_never_a_wrong_answer(self):
        # 二 and 两 both mean two
        for ch, other in (('二', '两'), ('两', '二')):
            item = self.items[f'zh.c.{ch}']
            self.assertNotIn(other, exercise(item, 'meaning.m2c')['answer']['choices'])
            self.assertNotIn(self.items[f'zh.c.{other}']['payload']['meaning'],
                             exercise(item, 'meaning.c2m')['answer']['choices'])

    def test_words_have_no_meaning_without_cedict(self):
        self.assertNotIn('meaning', [f['name'] for f in self.items['zh.w.你好']['facets']])
        self.assertEqual(exercise(self.items['zh.w.你好'], 'reading.pinyin')['answer']['choices'][
            exercise(self.items['zh.w.你好'], 'reading.pinyin')['answer']['correct']], 'nǐ hǎo')

    def test_deterministic(self):
        again = Inputs()
        try:
            self.assertEqual(again.run(), self.pack)
        finally:
            again.dir.cleanup()


class TestLaterLevel(unittest.TestCase):
    def test_leaves_out_what_an_earlier_level_teaches(self):
        inputs = Inputs(level=2)
        try:
            items = by_id(inputs.run())
        finally:
            inputs.dir.cleanup()
        self.assertIn('zh.w.爱好', items)
        self.assertIn('zh.c.爱', items)
        self.assertNotIn('zh.c.好', items)  # taught at level 1; its id belongs to that course
        self.assertNotIn('zh.w.你好', items)  # listed at levels 1 and 2: taught at 1
        self.assertEqual(items['zh.w.爱好']['requires'], ['zh.c.爱'])


class TestWithCedict(unittest.TestCase):
    def test_word_meanings_and_attribution(self):
        inputs = Inputs(cedict=True)
        try:
            pack = inputs.run()
        finally:
            inputs.dir.cleanup()
        items = by_id(pack)
        self.assertEqual(items['zh.w.你好']['payload']['meaning'], 'hello; hi')
        self.assertEqual(items['zh.w.妈妈']['payload']['meaning'], 'mama; mommy; mother')
        self.assertIn('meaning', [f['name'] for f in items['zh.w.你好']['facets']])
        self.assertIn('cc-cedict', [s['id'] for s in pack['sources']])


if __name__ == '__main__':
    unittest.main()
