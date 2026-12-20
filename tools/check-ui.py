"""Offline source-level checks. No Android toolchain required. Not a substitute for a build."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET
from collections import Counter

base = Path(__file__).resolve().parent.parent
main = base / 'app/src/main'
src = main / 'java/com/unrealvision'
res = main / 'res'
xml = list(main.rglob('*.xml'))
for f in xml:
    ET.parse(f)
print(f"XML parse: {len(xml)} files")
values = set()
for f in (res/'values').glob('*.xml'):
    for child in ET.parse(f).getroot():
        values.add((child.tag, child.attrib['name'].replace('.', '_')))
for group in ['drawable', 'mipmap-anydpi-v26', 'xml']:
    values.update((group.split('-')[0], f.stem) for f in (res/group).glob('*.xml'))
for f in xml:
    for k,n in re.findall(r'@(drawable|color|mipmap|style|string|xml)/([.\w]+)', f.read_text()):
        assert (k,n.replace('.', '_')) in values,(f,k,n)
design = (src/'ui/Design.kt').read_text()
tokens = set(re.findall(r'\bval (\w+)',design))
refs = set()
for f in src.rglob('*.kt'):
    s = f.read_text()
    imports = re.findall('^import .+$',s,re.M)
    assert len(set(imports)) == len(imports), f
    for kind, name in re.findall(r'(?<!android\.)\bR\.(\w+)\.(\w+)', s):
        assert (kind,name) in values,(f,kind,name)
        refs.add((kind,name))
    for token in re.findall(r'\b(?:D|Design|Palette|ui\.p)\.(\w+)',s):
        assert token in tokens or token == 'phone',(f,token)
print(f"Kotlin resources: {len(refs)} unique references. Design names and imports checked")
settings=(src/'ui/SettingsPanel.kt').read_text().split('private fun build() {')[1].split('// --')[0]
controls=Counter(re.findall(r'^        (section|choice|toggle|stepper|intStepper|floatStepper|note|action)\(',settings,re.M))
assert controls['section']==11 and sum(controls.values())-controls['note']-controls['section']==68,controls
print('Settings:',dict(controls))
def lum(rgb):
    cs=[v/255 for v in bytes.fromhex(rgb)]
    return .05 + sum(f*(v/12.92 if v<=.04045 else ((v+.055)/1.055)**2.4) for v,f in zip(cs,(.2126,.7152,.0722)))
names=dict(re.findall(r'const val (\w+) = 0xFF(\w{6})\.toInt',design))
for theme in ['day','night']:
    block=design.split('val '+theme+' = Scheme(')[1].split(')\n')[0]
    block=re.sub(r'0xFF(\w{6})\.toInt\(\)',r'\1',block)
    params=[names.get(t.strip(),t.strip()) for t in block.split(',')]
    assert len(params)==15, params
    pairs=[(a,b) for a in params[:3] for b in params[4:10]]+[(a,params[12]) for a in params[10:12]]
    ratios=[max(lum(a),lum(b))/min(lum(a),lum(b)) for a,b in pairs]
    assert min(ratios)>=4.5
    print(f"{theme}: {len(pairs)} solid foreground/background pairs, minimum {min(ratios):.3f} to 1")
assert 'const val HIT = 48' in design
for f in [base / 'gradlew',base / 'gradle/wrapper/gradle-wrapper.jar',base / 'keystore/debug.keystore']:
    assert f.stat().st_size > 0
print('Source checks passed. Android build, runtime and visual verification remain separate.')
