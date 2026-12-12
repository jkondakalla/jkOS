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
L2-0001,爱好,愛好,àihào,N,2,1,àihào,爱好,,愛好|爱好[ai4 hao4]
"""
CHARS = """Hanzi,Level,WritingLevel,Traditional,Freq,Examples
好,1,1,,1,
你,1,1,,1,
妈,1,,,1,
大,1,1,,1,
"""
DICT = [
    {'character': '好', 'definition': 'good, excellent', 'pinyin': ['hǎo'], 'radical': '女', 'decomposition': '⿰女子'},
    {'character': '你', 'definition': 'you', 'pinyin': ['nǐ']},
    {'character': '妈', 'definition': 'mother, mama', 'pinyin': ['mā']},
    {'character': '大', 'definition': 'big, great', 'pinyin': ['dà']},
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
    def __init__(self, cedict=False):
        self.dir = tempfile.TemporaryDirectory()
        d = self.dir.name
        def put(name, text):
            path = os.path.join(d, name)
            with open(path, 'w', encoding='utf-8') as f:
                f.write(text)
            return path
        argv = ['--level', '1',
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
