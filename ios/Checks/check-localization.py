#!/usr/bin/env python3
"""Check runtime Swift copy and the five tables. No network or machine translation."""
import argparse
from collections import Counter, defaultdict
import json
from pathlib import Path
import re

parser=argparse.ArgumentParser()
parser.add_argument("--update-reviewed-rows",action="store_true")
args=parser.parse_args()
root=Path(__file__).resolve().parents[1]
app=root/"BetweenUs"
file=app/"Translations.json"
langs=("en","zh-Hant","ja","ko")
han=re.compile(r"[\u3400-\u9fff]")
string=r'"((?:\\.|[^"\\])*)"'
lit=re.compile(string)
localized=re.compile(r"\b(?:L|LF)\(\s*"+string)
ui=re.compile(r"\b(?:Text|Button|Label|ProgressView|Section|TextField|SecureField|NavigationLink|ContentUnavailableView|LabeledContent|Link|navigationTitle|confirmationDialog|alert|toast|accessibilityLabel|accessibilityHint|value)\(\s*"+string)
error=re.compile(r"\b(?:DiaryError\.invalid|(?:SharedCipher\.)?Failure)\(\s*(?:reason:\s*)?"+string)
generated_copy=re.compile(r"\blegacyTitleKey\s*=\s*"+string)
severity=re.compile(r"[。！？!?]$")
ellipsis=re.compile(r"\.{3,}|…")
emphasis=re.compile(r"\*")
placeholder=re.compile(r"\{[0-9]+\}|%(?:[1-9][0-9]*\$)?(?:[-+ #0]*\d*(?:\.\d+)?)(?:lld|llu|ld|lu|[dfiosu@])")
pollution=re.compile(r"_(?:Other|その他|기타)|\bfolder:|organis[ez]er|synchronising folder|could not close temporary folder|can not (?:open|get) (?:message|folder)|\bCREDIT\b|^Organisation$|^Submission$|\{0\} Chang\b|組織体制|フォルダを閉じない|同期フォルダ|おすすめ商品|高知県|定休日:無休|免責事項|ふりがな|\(주\)|관련 기사|회사연혁|자주 묻는 질문|팟캐스트|뚱 베어|이름 \*|임시 폴더|동기화 폴더|地圖示記|合並|\bSensions\b|\bVerifyed\b|Flying Year|부패 및 재조합|본문 바로가기|신청 자물쇠|도도스\b|(?:\bExpenditure\s*[를の])|이 조약은|この日付の有効期限",re.I)

def duplicate_checked(pairs):
    result={}
    for k,v in pairs:
        if k in result: raise ValueError("Duplicate JSON key: "+k)
        result[k]=v
    return result

def is_short_label(key):
    key=key.strip()
    return len(key)<=10 and bool(han.search(key)) and not severity.search(key) and not ellipsis.search(key)

def normalized_label(value):
    return " ".join(value.strip().strip("。.").casefold().split())

tables=json.loads(file.read_text(encoding="utf8"),object_pairs_hook=duplicate_checked)
if args.update_reviewed_rows:
    for review in ("LocaleReview.tsv","LocaleModule5.tsv"):
        seen=set()
        for i,line in enumerate((root/"Checks"/review).read_text(encoding="utf8").splitlines(),1):
            if not line.strip() or line.startswith("#"): continue
            columns=[item.replace(r"\n", "\n") for item in line.split("|")]
            if len(columns)!=5 or not all(c.strip() for c in columns):
                raise ValueError(f"{review}:{i}: expected 5 nonempty columns")
            k,*values=columns
            if k in seen: raise ValueError(f"{review}:{i}: repeated key {k}")
            seen.add(k)
            for lang,value in zip(langs,values): tables[lang][k]=value
    for language in ("en","ja","ko"):
        table=tables[language]
        for key,value in tuple(table.items()):
            if is_short_label(key) and value.endswith((".", "。")) and not ellipsis.search(value):
                table[key]=value[:-1].rstrip()
    tables["zh-Hant"]={k:v.replace("合並","合併").replace("地圖示記","地圖標記") for k,v in tables["zh-Hant"].items()}
    tables["zh-Hans"]={k:k for k in tables["en"]}
    file.write_text(json.dumps(tables,ensure_ascii=False,sort_keys=True,indent=2)+"\n",encoding="utf8")

problems=[]
expected=set(tables.get("zh-Hans",{}))
if set(tables)!={"zh-Hans",*langs} or not expected:
    problems.append("Expected five nonempty language tables")
for lang,table in tables.items():
    for k in sorted(expected-set(table)): problems.append(f"{lang}: missing table key {k!r}")
    for k in sorted(set(table)-expected): problems.append(f"{lang}: unexpected table key {k!r}")
    for k,v in table.items():
        if not isinstance(v,str) or not v.strip(): problems.append(f"{lang}: empty translation for {k!r}");continue
        if lang=="zh-Hans" and k!=v: problems.append(f"zh-Hans: changed source key {k!r}")
        if pollution.search(v) or pollution.search(k): problems.append(f"{lang}: contaminated {k!r}: {v!r}")
        if Counter(placeholder.findall(k))!=Counter(placeholder.findall(v)): problems.append(f"{lang}: placeholders differ for {k!r}: {v!r}")
        if lang=="zh-Hans": continue
        if lang in {"en","ja","ko"} and is_short_label(k) and v.rstrip().endswith((".", "。")):
            problems.append(f"{lang}: short label ending in a sentence period for {k!r}: {v!r}")
        if emphasis.search(v) and not emphasis.search(k):
            problems.append(f"{lang}: unexpected asterisk for {k!r}: {v!r}")
        if ellipsis.search(v) and not ellipsis.search(k):
            problems.append(f"{lang}: unexpected ellipsis for {k!r}: {v!r}")
    if lang=="zh-Hans": continue
    groups=defaultdict(list)
    for key,value in table.items():
        if isinstance(value,str) and value.strip() and han.search(key):
            groups[normalized_label(value)].append(key)
    # Exempt only an explicitly reviewed set of genuinely equivalent labels, not a blanket translation.
    equivalent=json.loads((root/"Checks"/"LocaleEquivalentLabels.json").read_text(encoding="utf8")).get(lang,[])
    approved={frozenset(group) for group in equivalent}
    for value,keys in groups.items():
        if len(keys)>=3 and frozenset(keys) not in approved:
            problems.append(f"{lang}: suspicious translation shared by {len(keys)} labels {keys!r}: {value!r}")
    actual={frozenset(group) for group in groups.values() if len(group)>=3}
    for keys in approved-actual:
        problems.append(f"{lang}: stale equivalent-label allowlist {sorted(keys)!r}")


# These screens route their state-variable copy through L() at presentation time.
# Scan their literal candidates in addition to direct L()/LF() calls across the app.
state_screens={"ContactChatPanel.swift","ContactChat.swift","ContactFeatureView.swift","DateFootprintPanel.swift",
    "MeetLocationPanel.swift","SharedSpaceView.swift","WholeDiaryCoordinator.swift"}
for path in sorted(app.glob("*.swift")):
    # This disconnected synthetic server harness is DEBUG-only, not a production screen.
    if path.name=="SyncPilotView.swift":
        if not path.read_text(encoding="utf8").startswith("#if DEBUG\n"): problems.append("Test sync screen must be debug-only")
        continue
    for number,line in enumerate(path.read_text(encoding="utf8").splitlines(),1):
        if line.lstrip().startswith("//"):continue
        for m in ui.finditer(line):
            if han.search(m[1]): problems.append(f"{path.name}:{number}: unlocalized UI {m[1]!r}")
        required=[*localized.finditer(line),*error.finditer(line),*generated_copy.finditer(line)]
        if path.name in state_screens:required+=list(lit.finditer(line))
        if path.name=="SyncPilotWire.swift" and re.search(r"\b(?:case[^:]*:|default:)\s*(?:diagnostic\.map\s*\{\s*)?"+string,line):
            if any(han.search(m[1]) for m in lit.finditer(line)) and not localized.search(line):
                problems.append(f"{path.name}:{number}: wire error must use L/LF")
        for m in required:
            raw=m[1]
            if not han.search(raw):continue
            if r"\(" in raw:
                problems.append(f"{path.name}:{number}: use LF for interpolated copy {raw!r}")
                continue
            try:k=json.loads('"'+raw+'"')
            except ValueError:
                problems.append(f"{path.name}:{number}: unrecognized string escape {raw!r}");continue
            if k not in expected: problems.append(f"{path.name}:{number}: missing source key {k!r}")
if problems:raise SystemExit("\n".join(dict.fromkeys(problems)))
print(f"PASS: {len(expected)} aligned keys in five languages; no empty strings, known contamination, placeholder drift, anomalous label punctuation or unlocalized text in checked sinks")
