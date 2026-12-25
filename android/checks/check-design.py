#!/usr/bin/env python3
"""Lightweight structural checks. AAPT verifies resource compilation separately."""
from pathlib import Path
import xml.etree.ElementTree as ET

base = Path(__file__).resolve().parents[1] / 'app/src/main/res/drawable'
a = '{http://schemas.android.com/apk/res/android}'
count = 0
for tab in ('home', 'plans', 'places', 'memories', 'us'):
    line = ET.parse(base / f'tab_{tab}.xml').getroot()
    fill = ET.parse(base / f'tab_{tab}_filled.xml').getroot()
    assert line.find('path').get(a + 'strokeWidth') == '1.75'
    assert line.find('path').get(a + 'strokeLineCap') == 'round'
    assert fill.find('path').get(a + 'fillColor') == '#FFFFFFFF'
    assert fill.find('path').get(a + 'pathData') != line.find('path').get(a + 'pathData')
    count += 1
for icon in ('plus', 'check', 'chevron', 'back', 'heart', 'sparkle', 'photo',
             'wallet', 'journal', 'star', 'search', 'chart', 'clock', 'settings',
             'people', 'calendar', 'footprint'):
    vector = ET.parse(base / f'ic_{icon}.xml').getroot()
    assert vector.get(a + 'width') == vector.get(a + 'height') == '24dp'
    assert vector.get(a + 'viewportWidth') == vector.get(a + 'viewportHeight') == '24'
    assert all(e.get(a + 'strokeWidth') == '1.75' and e.get(a + 'strokeLineCap') == 'round'
               for e in vector.findall('path'))
    count += 1
print(f'PASS: {count} vector conventions (tab pairs and action/row symbols)')

# The draft watcher may update the label, but only the submit action may request a reply.
activity = (base.parents[1] / "java/app/betweenus/diary/MainActivity.java").read_text()
chat = activity.split("private final class AIChatPage {", 1)[1].split("private void memoryRecap()", 1)[0]
watcher = chat.split("void updateInput()", 1)[1].split("TextView control(", 1)[0]
assert 'AIChat.select(language,text,choice)' in watcher and 'remote(' not in watcher and 'submit(' not in watcher
assert chat.count('()->submit(input())') >= 2
submit = chat.split("void submit(String question)", 1)[1].split("void cancel(", 1)[0]
guided = submit.split('if(channel==AIChat.Channel.GUIDED && next!=null){', 1)[1].split('return;', 1)[0]
assert 'remote(question,' in guided and 'AIChat.TONES[toneIndex]' in guided and 'show(' not in guided
assert 'reviewPilot' not in chat and 'pending!=null' in submit and '!ready()' in submit
assert 'AIChat.fallback(language,question)' in submit and 'AIChat.Channel.ORIGINAL' in submit
print("PASS: direct topic send and retry with no network action from the route label")

assert 'add.setVisibility(asking()?View.GONE:View.VISIBLE)' in chat
assert 'draft.setText(otherDraft)' in chat and 'otherDraft=previous' in chat
assert 'issue=blocked(question);' in submit
assert submit.index('AIChat.Request.ask(language,question,publicQuestions') < submit.index('AIChat.select(language,question')
assert 'if(publicQuestions.size()>2)publicQuestions.remove(0);' in chat
print("PASS: private QA composer isolated from imported records and on-device drafts")

assert 'if(request.direct())' in chat and 'answer=PartnerAI.chat(request,null)' in chat
assert 'if(build==null)rows.add' in chat
print("PASS: private build skips account and activation flows")
