import json,re
from pathlib import Path
u=Path('../app/src/main/java/com/unrealvision')
s=(u/'ui/SettingsPanel.kt').read_text().split('private fun build() {')[1].split('// --')[0]
defaults=dict(re.findall(r'var (\w+): \w+ by \w+Pref\("[^"]+", ([^)]+)\)',(u/'Prefs.kt').read_text()))
parts=re.split(r'^        (?=(?:section|choice|toggle|stepper|intStepper|floatStepper|note|action)\()',s,flags=re.M)[1:]
sections=[]
for part in parts:
 t=part[:part.index('(')]
 strings=re.findall(r'"([^"]*)"',part)
 title=strings[0]
 if t=='section':sections.append({'title':title,'items':[]});continue
 d=dict(kind=t,title=title)
 prefs=re.findall(r'prefs\.(\w+)',part)
 if t=='choice':
  opts=re.findall(r'"([^"]+)" to ',part)
  d.update(opts=opts,selected={'Положение':8,'Глаз':1,'Нажатие задержкой курсора':1,'Подавление дрожания и вибраций':2,'Частота обновления':3,'Разрешение':2}.get(title,0))
 if t=='toggle':d['val']=defaults[prefs[0]]=='true'
 if t=='action':d['val']=strings[1]
 if t.endswith('Stepper') or t=='stepper':
  k=prefs[0];v=defaults[k].rstrip('f')
  if t=='stepper' or k=='stabPredictionMs':v='Авто'
  elif k=='uiScale':v='100%'
  elif k=='gyroDeadZone':v='12 мрад/с'
  elif k in ['cursorAutoHideSeconds','headRestSeconds']:v=v+' с'
  elif k=='dwellMs':v='0,9 с'
  elif k=='gyroSmoothing':v='50%'
  elif t=='floatStepper':
   decimals=int(re.search(r'%\.(\d+)f',part)[1]);v=(('×' if '×' in part else '')+f'{float(v):.{decimals}f}'+(' с' if k=='stabFollowTime' else '')).replace('.',',')
  else:v=strings[1].replace('$it',v)
  d['val']=v
 sections[-1]['items'].append(d)
Path('preview/settings.json').write_text(json.dumps(sections,ensure_ascii=False))
print(len(sections),sum(len(s['items']) for s in sections))
