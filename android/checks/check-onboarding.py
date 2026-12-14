"""Check all enrollment and home strings and the resource contract for 2.5."""
import json, re
from pathlib import Path
root=Path(__file__).resolve().parents[1]
main=root/'app/src/main'
src=main/'java/app/betweenus/diary'
strings=json.loads((main/'res/raw/partner_copy.json').read_text())
assert set(strings)=={'zh-Hans','zh-Hant','en','ja','ko'}
keys=set()
for f in ('AccountActivity','AccountPassword','AccountDetails','Enrollment','AccountAvatar','MainActivity'):
    text=(src/(f+'.java')).read_text()
    if f=='MainActivity': text=text.split('private void home() {',1)[1].split('private void editHomeSummary()',1)[0]
    for word in re.findall(r'"(?:[^"\\\n]|\\.)*"',text):
        if re.search('[一-鿿]',word):keys.add(json.loads(word))
for locale,table in strings.items():
    missing=[k for k in sorted(keys) if not table.get(k)]
    assert not missing, (locale,missing)
    for k in keys:
        fmt=r'%\d+\$[ds]'
        assert sorted(re.findall(fmt,k))==sorted(re.findall(fmt,table[k])),(locale,k)
assert 'FLAG_SECURE' in (src/'AccountActivity.java').read_text()
assert 'usesCleartextTraffic="false"' in (main/'AndroidManifest.xml').read_text()
assert 'android:exported="false"' in (main/'AndroidManifest.xml').read_text().split('diary.AccountActivity"',1)[1].split('/>',1)[0]
print('PASS:',len(keys),'account and home keys in all five supported locales, placeholders and activity flags.')
