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
    r"주요연혁|회사 소개|제품정보|상품정보|월간 상담|도도의|handbook|ダウンロー(?!ド)|宿泊約款|地圖示記|合並|Synchronising folder|Can not open message|Could not close temporary folder",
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

# Reviewed localization equivalences. A group containing any unrelated new key is flagged.
same_meaning = (
    frozenset({" 个", " 笔", " 篇", " 项"}),
    frozenset({"想去", "想去地点", "想去的地点"}),
    frozenset({"手帐已封存", "手帐已封存。", "手帐已经封存。"}),
    frozenset({" 张照片", " 张照片。", "相册"}),
    frozenset({"PARTNER  ·  伴侣", "伴侣", "另一半"}), # app wordmark and equivalent neutral partner label
)
progress_or_confirmation = {
    "清除本地数据", # opens a choice/confirmation sheet
    "云端有新改动，正在核对版本。",
    "已开启采样，正在尝试获取第一个点位。",
    "正在从头下载并核对云端记录。",
    "正在发送共同手帐里的改动。",
    "正在同步新的照片。",
}
sentence_like_hint = {"可以拍照或从相册选图"}
def normalized_copy(value):
    return " ".join(value.casefold().strip().rstrip(".。").split())

errors = []
reviewed_short = 0
watched_errors = 0
for language, words in tables.items():
    if words.keys() != source.keys():
        errors.append(f"{language}: missing {sorted(source.keys()-words.keys())}, extra {sorted(words.keys()-source.keys())}")
    uses = collections.defaultdict(set)
    for key, value in words.items():
        if not isinstance(value, str) or not value.strip():
            errors.append(f"{language}: blank {key!r}")
            continue
        if signature(key) != signature(value):
            errors.append(f"{language}: placeholder mismatch {key!r} → {value!r}")
        if language != "zh-Hans":
            if han.search(key):
                uses[normalized_copy(value)].add(key)
            source_label = re.fullmatch(r"[㐀-鿿]{1,12}",key)
            if source_label:
                reviewed_short += 1
                if key not in progress_or_confirmation and key not in sentence_like_hint and value.strip().endswith((".", "。", "…")):
                    errors.append(f"{language}: short label has sentence or ellipsis punctuation {key!r} → {value!r}")
            if "*" not in key and ("*" in value or re.fullmatch(r"[.… ]+", value)):
                errors.append(f"{language}: extraneous decoration or placeholder {key!r} → {value!r}")
            if "…" not in key and "..." not in key and ("..." in value or "…" in value) and key not in progress_or_confirmation:
                errors.append(f"{language}: unexpected ellipsis {key!r} → {value!r}")
        if pollution.search(value):
            errors.append(f"{language}: suspected unrelated copy {key!r} → {value!r}")

    for copy, keys in uses.items():
        if len(keys)>=3 and not any(keys <= group for group in same_meaning):
            errors.append(f"{language}: identical copy for unrelated potential labels {copy!r}: {sorted(keys)}")

def decoded(lit):
    try:
        return json.loads(lit)
    except ValueError:
        return ""

def missing(path, text, match, raw, role):
    key=decoded(raw)
    if han.search(key) and key not in source:
        errors.append(f"{path.name}:{text.count(chr(10),0,match.start())+1}: {role} missing key {key!r}")

# Analyze only the displayed argument of native/formatted sinks. String literals inside
# t()/tf()/tr() are keys (validated separately), and fields such as get("kind") are not UI.
tokens = re.compile(literal+r"|[A-Za-z_$][A-Za-z0-9_$]*|[(){}\[\],]")
def unwrapped_literals(text, start, argument):
    stack=[]
    prior=""
    for token in tokens.finditer(text,start):
        v=token[0]
        if not stack and v in {",",")"}:
            if v==")" or argument==0:
                return
            argument-=1
        elif v in {"(","[","{"}:
            stack.append(prior)
        elif v in {")","]","}"}:
            if stack:
                stack.pop()
        elif v.startswith('"') and argument==0 and not stack:
            yield v
        prior=v

direct_sinks = {"toast":0,"error":0,"setText":0,"setTitle":0,"setMessage":0,
    "setHint":0,"setError":0,"setContentDescription":0,"setPositiveButton":0,
    "setNegativeButton":0,"setNeutralButton":0}
source_errors = re.compile(r"\bthrow\s+new\s+[A-Za-z0-9_.]*Exception\(\s*("+literal+r")\s*([+,)])")
scope_stems = {"DiaryStore","DiaryModel","DiaryBackup","BackupCipher","SyncPilot","SharedCipher","MainActivity",
    "SharedSpaceActivity","AccountActivity","AccountDetails","AccountAvatar","AccountPassword","Enrollment"}
# These are literal localization keys and native UI sinks, not every Chinese-looking
# literal in business logic. For example, persisted "约会" and "已完成" stay unchanged.
key_use = re.compile(r"\b(?:t|tr|tf|format|reportFormat)\(\s*("+literal+r")")
sink_call = re.compile(r"\b("+"|".join(direct_sinks)+r")\(")
surfaces = {"MainActivity","AccountActivity","SharedSpaceActivity","DateFootprintActivity","PartnerContactActivity",
            "PrivatePartnerActivity","ReminderReceiver","ContactMediaUi"}
for path in app.glob("*.java"):
    text = path.read_text(encoding="utf-8")
    for m in key_use.finditer(text):
        try:
            direct = json.loads(m[1])
        except ValueError:
            continue # Java-specific escaping; not a catalog string literal
        if han.search(direct) and direct not in source:
            errors.append(f"{path.name}:{text.count(chr(10),0,m.start())+1}: missing key {direct!r}")
    if path.stem in scope_stems or path.stem.startswith("DiaryJournal"):
        exception_names=list(source_errors.finditer(text))
        if path.stem=="SyncPilot":
            exception_names+=list(re.finditer(r"\breturn\s*("+literal+r")\s*(;)",text.split("private static String problemKey",1)[1]))
            for m in re.finditer(r"LocalCopy\.presentError\(language,error,("+literal+r")",text):
                missing(path,text,m,m[1],"safe fallback")
        for m in exception_names:
            if han.search(decoded(m[1])):
                watched_errors += 1
                if m[2]=="+":
                    errors.append(f"{path.name}:{text.count(chr(10),0,m.start())+1}: use static or typed error copy instead of concatenation")
                missing(path,text,m,m[1],"user-safe exception")
    if path.stem in {"ContactMediaUi","PartnerContactActivity"}:
        for m in re.finditer(r"\b(?:mediaFormat|show|composerIcon)\(\s*(?:R\.drawable\.[a-z_]+,)?("+literal+r")",text):
            missing(path,text,m,m[1],"native media UI")
    if path.stem in surfaces:
        for m in sink_call.finditer(text):
            for word in unwrapped_literals(text,m.end(),direct_sinks[m[1]]):
                if not han.search(decoded(word)):
                    continue
                errors.append(f"{path.name}:{text.count(chr(10),0,m.start())+1}: untranslated UI in {m[1]}: {word}")
if errors:
    raise AssertionError("\n".join(errors))
print(f"PASS Android localization: {len(source)} keys × {len(tables)} locales; {reviewed_short} translated short-label checks, {watched_errors} user-safe exception literals, placeholders, collision groups, and targeted display sinks.")

