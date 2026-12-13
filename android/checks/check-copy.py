"""Check the platform app's embedded copy and placeholder signatures, without Android SDK."""
import collections
import json
import re
from pathlib import Path

root = Path(__file__).resolve().parents[1]
app = root / 'app/src/main/java/app/betweenus/diary'
tables = json.loads((root/'app/src/main/res/raw/partner_copy.json').read_text())
assert set(tables) == {'zh-Hant','en','ja','ko'}
literal = re.compile(r'"(?:[^"\\\n]|\\.)*"')
chinese = re.compile(r'[\u3400-\u9fff]')
java_format = re.compile(r'%(?:([1-9]\d*)\$)?[-+0# ]*\d*(?:\.\d+)?([dsf])')
brace_format = re.compile(r'\{(\d+)\}')

def signature(value):
    next_index = 1
    result = collections.Counter()
    for position, kind in java_format.findall(value):
        if not position:
            position = next_index
            next_index += 1
        result[(int(position),kind)] += 1
    return result

keys = set()
for path in app.glob('*.java'):
    for m in literal.finditer(path.read_text()):
        if not chinese.search(m[0]):
            continue
        try:
            raw = json.loads(m[0])
        except ValueError:
            continue
        if raw.strip():
            keys.add(raw)
for language, words in tables.items():
    missing = sorted(k for k in keys if not words.get(k))
    assert not missing, (language, missing)
    for k in keys:
        want = signature(k)
        braces = set(brace_format.findall(k))
        if want:
            assert signature(words[k]) == want, (language,k,words[k])
        if braces:
            assert set(brace_format.findall(words[k])) == braces, (language,k,words[k])
# Ensure visible tabs and absence of lost glyphs in generated language coverage.
assert all(words['首页'] and words['计划'] and words['足迹'] and words['回忆'] and words['我们'] for words in tables.values())
print(f'{len(keys)} CJK copy/enum/error literals present in all four alternate catalogs; placeholders match. Simplified Chinese uses source keys.')
