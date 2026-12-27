"""Check account, home and date-control copy in all languages and the activity contract."""
import json, re
from pathlib import Path
root=Path(__file__).resolve().parents[1]
main=root/'app/src/main'
src=main/'java/app/betweenus/diary'
strings=json.loads((main/'res/raw/partner_copy.json').read_text())
assert set(strings)=={'zh-Hans','zh-Hant','en','ja','ko'}
keys=set()
for f in ('AccountActivity','AccountPassword','AccountDetails','Enrollment','AccountAvatar','GeminiActivity','CycleSharing','PartnerDateControls','MainActivity'):
    text=(src/(f+'.java')).read_text()
    if f=='MainActivity':
        home=text.split('private void home() {',1)[1].split('private void editHomeSummary()',1)[0]
        picker=text.split('private final class When {',1)[1].split('private JSONObject cloned',1)[0]
        shared=text.split('private void chatMusicHub(){',1)[1].split('private void chatCard(',1)[0]
        text='\n'.join((home,picker,shared))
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
print('PASS:',len(keys),'account, home, sharing and date labels in five locales, placeholders and activity flags.')

direct=(src/'GeminiActivity.java').read_text()
assert 'call.send(payload)' in direct and 'AIChat.Request.withImage' in direct
assert 'call.health(build)' in direct and 'outgoing.cancel(closer)' in direct
check=direct.split('private void checkConnection(){',1)[1].split('private void load(){',1)[0]
assert 'send(' not in check and 'question()' not in check and 'jpeg' not in check
assert 'threads.size()>20' in direct and 'turns.length()>24' in direct
assert 'Math.max(0,turns.length()-2)' in direct and 'Intent.ACTION_OPEN_DOCUMENT' in direct
assert all(word not in direct for word in ['getString("token")','CycleLog','DiaryModel','ContactChat','getSimCountryIso','getNetworkCountryIso'])
print("PASS direct internal chat sends no session, journal, cycle or location data automatically")

hub=(src/'MainActivity.java').read_text().split('private void chatMusicHub()',1)[1].split('private boolean canShareMusic()',1)[0]
dock=(src/'PartnerDock.java').read_text()
assert '"首页","计划","共享","回忆","我们"' in dock
assert 't("两人聊天")' in hub and 't("AI 聊天")' in hub and 't("经期共享")' in hub and 'CycleTrackingActivity.class' in hub
for table in strings.values():
    assert all(table[key] for key in ("共享","两人聊天","查看历史消息，继续和对方聊天。","AI 聊天","AI 对话不会共享给伴侣。","经期共享","记录和预测经期，按需与伴侣共享。"))
history=direct.split('private void ensureHistory()',1)[1].split('private String question()',1)[0]
assert 'root.addView(historyPage,-1,-1)' in history and 'query.find(thread)' in history
assert 'AIChat.History.shouldSwitch' in history and 'box.setSaveEnabled(false)' in history
assert 'scrollTurn=hit.index' in history and 'call.send(' not in history and 'vault.' not in history
print('PASS shared dock navigation, full-width history and local-only search')
