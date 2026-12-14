"""Validate Android UI translations without changing domain values or the wire format."""
import collections
import json
import re
from pathlib import Path

root = Path(__file__).resolve().parents[1]
app = root / "app/src/main/java/app/betweenus/diary"
ct = root / "app/src/main/res/raw/partner_copy.json"
langs = {"zh-Hans", "zh-Hant", "en", "ja", "ko"}

def distinct(pairs):
    values = {}
    for key, value in pairs:
        if key in values:
            raise AssertionError(f"duplicate catalog key: {key!r}")
        values[key] = value
    return values

tables = json.loads(ct.read_text(encoding="utf-8"), object_pairs_hook=distinct)
assert set(tables) == langs
source = tables["zh-Hans"]
assert all(key and val == key for key, val in source.items())

literal = r'"(?:[^"\\\n]|\\.)*"'
han = re.compile(r"[\u3400-\u9fff]")
java_fmt = re.compile(r"%(?:([1-9]\d*)\$)?[-+0# ]*\d*(?:\.\d+)?([dsf])")
brace_fmt = re.compile(r"\{(\d+)\}")
pollution = re.compile(
    r"_Other|folder:|\(주\)|(?:^|\W)CREDIT(?: Chinese| 中国語| 중국어)|\bChang\b|\bSubmission\b|"
    r"おすすめ商品|高知県|定休日|免責事項|ふりがな|관련 기사|뚱 베어|회사연혁|자주 묻는 질문|팟캐스트|"
    r"地圖示記|合並|Synchronising folder|Can not open message|Could not close temporary folder",
    re.IGNORECASE)
def signature(value):
    index = 1
    result = collections.Counter()
    for position, kind in java_fmt.findall(value.replace("%%", "")):
        if not position:
            position = index
            index += 1
        result[(int(position),kind)] += 1
    return result,collections.Counter(brace_fmt.findall(value))

errors = []
for language, words in tables.items():
    if words.keys() != source.keys():
        errors.append(f"{language}: missing {sorted(source.keys()-words.keys())}, extra {sorted(words.keys()-source.keys())}")
    for key, value in words.items():
        if not isinstance(value, str) or not value.strip():
            errors.append(f"{language}: blank {key!r}")
            continue
        if signature(key) != signature(value):
            errors.append(f"{language}: placeholder mismatch {key!r} → {value!r}")
        if pollution.search(value):
            errors.append(f"{language}: suspected unrelated copy {key!r} → {value!r}")

# These are literal localization keys and native UI sinks, not every Chinese-looking
# literal in business logic. For example, persisted "约会" and "已完成" stay unchanged.
key_use = re.compile(r"\b(?:t|tr|tf|format|reportFormat)\(\s*("+literal+r")")
sink = re.compile(r"\b(?:setText|setTitle|setMessage|setHint|setError|setContentDescription|"
                  r"setPositiveButton|setNegativeButton|setNeutralButton)\(\s*(?:[^\"()\n]{1,70}\?\s*)?("+literal+r")")
surfaces = {"MainActivity","AccountActivity","SharedSpaceActivity","DateFootprintActivity","PartnerContactActivity",
            "PrivatePartnerActivity","ReminderReceiver"}
for path in app.glob("*.java"):
    text = path.read_text(encoding="utf-8")
    for m in key_use.finditer(text):
        try:
            direct = json.loads(m[1])
        except ValueError:
            continue # Java-specific escaping; not a catalog string literal
        if han.search(direct) and direct not in source:
            errors.append(f"{path.name}:{text.count(chr(10),0,m.start())+1}: missing key {direct!r}")
    if path.stem in surfaces:
        for m in sink.finditer(text):
            if han.search(m[1]):
                errors.append(f"{path.name}:{text.count(chr(10),0,m.start())+1}: untranslated native UI {m[1]}")
if errors:
    raise AssertionError("\n".join(errors))
print(f"PASS Android localization: {len(source)} keys × {len(tables)} locales, placeholder multiplicity, pollution and native UI sink checks.")

