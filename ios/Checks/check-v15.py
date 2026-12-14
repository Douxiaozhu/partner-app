"""Check the 1.5 source and asset contract without requiring Xcode."""
import json
import re
from pathlib import Path
from struct import unpack

root = Path(__file__).resolve().parents[1]
app = root / 'BetweenUs'
prefs = (app / 'Settings.swift').read_text()
editor = prefs.split('struct ProfileEditor:', 1)[1].split('struct SpecialDaysView:', 1)[0]
look = (app / 'Appearance.swift').read_text()
assert 'L("昵称与头像")' in prefs and prefs.count('L("语言与颜色")') == 1
assert 'theme' not in editor and '$0.profile =' not in editor
assert all(x in editor for x in ['$profile.first', '$profile.second', 'data.profile.firstPhoto', 'data.profile.secondPhoto', 'data.profile.start'])
assert look.count('L("主题颜色")') == 1 and look.index('L("界面语言")') < look.index('L("主题颜色")')
device = (app / 'Store.swift').read_text().split('final class DeviceSettings', 1)[1].split('final class DiaryWorkspace', 1)[0]
load = look.split('private func load()', 1)[1].split('private func apply()', 1)[0]
apply, finish = look.split('private func apply()', 1)[1].split('private func finish(', 1)
finish = finish.split('\n}\n', 1)[0]
assert 'theme = workspace.device.theme' in load and 'locale = workspace.device.language' in load
assert 'guard ready, !working else { return }' in apply
assert 'workspace.device.applyAppearance(theme:theme,language:language)' in finish
assert look.count('workspace.device.applyAppearance(') == 1 and '.onAppear { load() }' in look
assert 'store.edit' not in look and 'profile.theme =' not in look and 'profile.language =' not in look
persist = device.split('func applyAppearance(', 1)[1]
assert 'AppCopy.current=language' in persist
assert 'defaults.set(language.rawValue,forKey:"partner.device.language")' in persist
assert 'defaults.set(theme,forKey:"partner.device.theme")' in persist
assert 'ThemePalette.find(theme).id' in persist
assert look.count('previewName(dark: previewDark)') == 2
assert look.count('action: apply') == 1
toolbar = look.split('.toolbar {', 1)[1].split('.alert(', 1)[0]
assert '.topBarTrailing' in toolbar and 'Button(L("确定"), action: apply)' in toolbar
assert '.disabled(!ready || working)' in toolbar
review = prefs.split('Section(L("回顾与收藏"))', 1)[1].split('.listStyle(', 1)[0]
labels = ('年度恋爱报告', '恋爱成就', '恋爱日记', '那年今日', '时光胶囊', '恋爱统计卡')
positions = [review.index('L("' + title + '")') for title in labels]
assert positions == sorted(positions)
for row in ('JournalsView(capsules: true).environment(workspace.original) } label: { Label(L("时光胶囊"), systemImage: "clock")',
            'LoveCardView() } label: { Label(L("恋爱统计卡"), systemImage: "heart")'):
    assert row in review
card = (app / 'LoveCard.swift').read_text()
assert 'UIGraphicsImageRenderer' in card and 'format.scale = 1' in card
assert 'rounded: true' in card and 'rounded: false' in card
assert '.fileExporter(' in card and 'contentType: .png' in card

translations = json.loads((app / 'Translations.json').read_text())
assert set(translations) == {'zh-Hans', 'en', 'zh-Hant', 'ja', 'ko'}
for strings in translations.values():
    assert all(strings.get(k) for k in ('昵称与头像', '恋爱开始日期', '语言与颜色', '主题颜色', '经典红心', '雾靛蓝', '午夜', '薄荷青'))
assets = app / 'Assets.xcassets'
for key in ('Rose', 'Indigo', 'Pearl', 'Mint', 'Night', 'Apricot'):
    for suffix, count, size in [('appiconset', 2, 1024), ('imageset', 1, 360), ('dark preview', 1, 360)]:
        folder = assets / (('AppIcon' if key == 'Rose' else 'Icon'+key)+'.appiconset' if suffix == 'appiconset'
                           else 'Preview'+key+('Dark' if suffix == 'dark preview' else '')+'.imageset')
        images = json.loads((folder / 'Contents.json').read_text())['images']
        filenames = [entry['filename'] for entry in images if 'filename' in entry]
        assert len(filenames) == count
        for fn in filenames:
            raw = (folder / fn).read_bytes()
            assert raw[:16] == b'\x89PNG\r\n\x1a\n\0\0\0\rIHDR'
            assert unpack('>IIBB', raw[16:26]) == (size, size, 8, 2)
        if count == 2:
            assert any({'appearance': 'luminosity', 'value': 'dark'} in x.get('appearances', []) for x in images)
            assert len(set((folder / name).read_bytes() for name in filenames)) == (1 if key == "Rose" else 2)
for item in (root / 'BetweenUs.xcodeproj').glob('project.pbxproj'):
    pbx = item.read_text()
    versions = re.findall(r'MARKETING_VERSION = "([0-9.]+)";', pbx)
    assert len(versions) == 2 and versions[0] == versions[1]
    assert any((root / f"RELEASE-{versions[0]}.{ext}").exists() for ext in ("md", "txt"))
    assert pbx.count('PRODUCT_BUNDLE_IDENTIFIER = "app.betweenus.offlinediary";') == 2
print('PASS: one color entry, separate profile edits, translations, 12 launcher icons, 12 icon previews, production app ID.')

# First Swift literal of each L/LF call. The fallback will hide missing keys at runtime, so reject them here.
literal = re.compile(r'(?<![A-Za-z0-9_])L(F?)\(\s*"((?:\\.|[^"\\])*)"')
problems = []
keys = set()
for source in sorted(app.glob('*.swift')):
    code = source.read_text()
    for match in literal.finditer(code):
        key = match.group(2)
        line = code.count('\n', 0, match.start()) + 1
        location = f'{source.name}:{line}'
        if r'\(' in key:
            problems.append(f'{location}: interpolated translation key; use LF + positional arguments')
            continue
        key = json.loads('"' + key + '"')
        keys.add(key)
        for locale, strings in translations.items():
            if not strings.get(key):
                problems.append(f'{location}: missing {locale} for {key!r}')
                continue
            if sorted(set(re.findall(r'\{[0-9]+\}', key))) != sorted(set(re.findall(r'\{[0-9]+\}', strings[key]))):
                problems.append(f'{location}: placeholder mismatch in {locale} for {key!r}')
if problems:
    raise AssertionError('\n'.join(problems))
print(f'PASS: {len(keys)} literal L/LF keys exist in each of the five translation tables; interpolation is banned.')
