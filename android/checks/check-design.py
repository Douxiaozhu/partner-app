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
