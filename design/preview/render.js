const fs=require('fs'),{createCanvas,Path2D}=require('@napi-rs/canvas')
const data = JSON.parse(fs.readFileSync('preview/d.json'))
const {subtitle,nod,nousb,na,md,gesture,modes,wm,wn,mn,access,steps,labels,tabs,apps}=data
let c,g,W,H,p,y
const old={panel:'#15181d',text:'#f1f3f5',dim:'#a3abb5',card:'#20252c',stroke:'#39414d',accent:'#4c8dff',ink:'#f1f3f5',warn:'#f2b33d',danger:'#ef5a5f'}
function start(pal,wide=false){p=pal;W=wide?1066:390;H=wide?600:808;c=createCanvas(W*2,H*2);g=c.getContext('2d');g.scale(2,2);box(0,0,W,H,p.panel);y=18}
function box(x,y,w,h,b,r=0,s=null,l=1){g.beginPath();g.roundRect(x,y,w,h,r);if(b){g.fillStyle=b;g.fill()}if(s){g.strokeStyle=s;g.lineWidth=l;g.stroke()}}
function line(x,y,a,b,col,width=1){g.beginPath();g.moveTo(x,y);g.lineTo(a,b);g.strokeStyle=col;g.lineWidth=width;g.stroke()}
function font(z=15,b=0){g.font=(b?'bold ':'')+z+'px "Liberation Sans", "DejaVu Sans"'}
function text(s,x,y,z=15,col=p.text,b=0,align='left'){font(z,b);g.textBaseline='middle';g.textAlign=align;g.fillStyle=col;g.fillText(s,x,y)}
function lines(s,w,z,b){font(z,b);let a=[]
for(let l of s.split('<br>')){let t='';for(let q of l.split(' ')){let n=t?t+' '+q:q;if(t&&g.measureText(n).width>w){a.push(t);t=q}else t=n}a.push(t)}return a}
function para(s,x,y,w,z=14,col=p.dim,b=0,h=1.32,center=false){for(let l of lines(s,w,z,b)){text(l,x+(center?w/2:0),y+z*.6,z,col,b,center?'center':'left');y+=z*h}return y}
function btn(t,x,y,w,on=false,z=14,h=p==old?40:48){box(x,y,w,h,on?p.accent:p.card,p==old?12:14,on?null:p.stroke);text(t,x+w/2,y+h/2,z,on?p.ink:p.text,on?1:0,'center')}
function chips(ts,on=0,x=18,w=354,at=y,wrap=false){let left=x;ts.split('|').forEach((t,i)=>{font(14,i==on);let v=Math.max(48,g.measureText(t).width+26);if(wrap&&left+v>x+w){left=x;at+=54}btn(t,left,at,v,i==on);left+=v+7});return at+(p==old?48:56)}
function save(n,dir='before'){fs.mkdirSync('preview/'+dir,{recursive:true});fs.writeFileSync('preview/'+dir+'/'+n+'.png',c.toBuffer('image/png'))}
function olditem(t,d,action='',m='!'){let width=285-(action?112:0),h=lines(t,width,15,1).length*19+lines(d,width,13).length*17+28;box(18,y,354,h,p.card,14);text(m,32,y+h/2,18,m=='×'?p.danger:p.warn,1);para(d,58,para(t,58,y+12,width,15,p.text,1)+4,width,13);if(action)btn(action,255,y+h/2-20,103,false,13);y+=h+8}
function oldhead(t){text(t,18,38,22,p.text,1);btn('Готово',285,18,87);y=72}
function oldstep(t,v){box(18,y,354,64,p.card,12);para(t,30,y+10,123,14,p.text);btn('−',160,y+12,46);text(v,260,y+32,14,p.text,1,'center');btn('+',314,y+12,46);y+=70}
function oldchoice(t,row){box(18,y,354,96,p.card,12);text(t,32,y+20,14);chips(row,0,32,350,y+39);y+=102}
start(old);text('Unreal Vision',18,32,26,p.text,1);y=para(subtitle,18,56,354)+14;btn('Запустить',18,y,354,true,17,44);btn('Настройки',18,y+52,354);y+=110;olditem('Очки',nod,'','×');olditem('Управление очками по USB',nousb,'','·');olditem('Встроенный доступ',na,'Настроить');olditem('Мультидисплей',md,'Экраны');save('home')
start(old);text('1920×1080 · 60 Гц',14,30,13,p.dim);btn('Настройки',195,10,100,false,13);btn('Стоп',305,10,75,false,13);chips(modes,0,14,350,58);box(10,116,370,610,null,22,p.stroke,1.5);para(gesture,32,421-lines(gesture,326,14).length*11,326,14,p.dim,0,1.53,true);labels.forEach((t,i)=>{let x=10+i*63;btn('◀⌂⧉▦⌨☾'[i],x,742,55,false,13,22);para(t,x,764,55,10,p.text,0,1.2,true)});save('pad')
start(old);oldhead('Экраны');text('Мультидисплей',18,93,20,p.text,1);para('Выключен. Настройте экраны и нажмите «Включить».',18,110,354,13);for(let i=0;i<3;i++){let x=28+i*114;box(x,181,106,60,p.card,6,i==0?p.accent:p.stroke,2);text((i+1)+(i==1?' ★':''),x+53,206,13,p.text,0,'center');text('16:9',x+53,221,10,p.text,0,'center')}g.setLineDash([5,4]);box(142,181,106,60,null,5,p.dim,2);g.setLineDash([]);y=para(mn,18,310,354,12)+24;for(let [t,l,i] of [['Количество экранов','1|2|3|4|5|6',2],['Расположение','Дугой|Плоско|Два ряда|Столбиком',0]]){text(t,18,y,14,p.text,1);y=chips(l,i,18,354,y+19)+14}oldstep('Промежуток между экранами','3°');text('Экран 1',18,y+12,14,p.text,1);y=chips('1|2|3',0,18,354,y+32);y=chips('16:9|9:16|21:9|4:3|1:1');oldstep('Размер (высота от поля зрения)','100 %');save('layout')
start(old);oldhead('Настройки');text('Экран очков',18,95,13,p.accent,1);y=115;oldchoice('Режим окон',wm);y=para(wn,24,y+4,342,12)+12;oldchoice('Частота обновления','60 Гц|72 Гц|90 Гц|120 Гц');oldstep('Плотность в прямом режиме (DPI)','Авто');oldstep('Размер интерфейса лаунчера','100%');text('Виртуальный экран',18,y+24,13,p.accent,1);y+=43;oldchoice('Разрешение','1280×720|1600×900|1920×1080');oldstep('Ширина','1920 px');save('prefs')
start(old);oldhead('Встроенный доступ');y=para(access,18,y,354,13)+25;text('Настройка — один раз',18,y,17,p.text,1);y+=20;steps.slice(0,3).forEach(a=>olditem(...a,'',''));btn('Открыть настройки для разработчиков',18,y,354);y+=54;olditem(...steps[3],'','');save('access')
function grid(top){apps.forEach((t,i)=>{let x=82+i%8*128,q=top+Math.floor(i/8)*112;box(x-27,q,54,54,['#327393','#46606c','#9b4933','#766992','#417d71'][i%5],15);text(t[0],x,q+27,25,'#fff',1,'center');text(t,x,q+72,14,p.text,0,'center')})}
start(old,true);y=chips(tabs);y=chips(modes);text('1920×1080 · 60 Гц',18,y+8,13,p.dim);grid(y+50);save('launcher')
const [icons,logo,paths]=JSON.parse(fs.readFileSync('preview/assets.json'))
const day={panel:'#f1f5f0',card:'#ffffff',down:'#dcece3',stroke:'#c2d3ca',text:'#102825',dim:'#435c57',accent:'#173f35',ink:'#f5ffed',signal:'#255d41',warn:'#804400',ok:'#006549',danger:'#a32330',grid:'#d9e5dd'}
const night={panel:'#0a1417',card:'#142328',down:'#253d40',stroke:'#344b4f',text:'#f1f7f4',dim:'#adc2c4',accent:'#c6f66b',ink:'#122113',signal:'#c6f66b',warn:'#ffc378',ok:'#7ae5c6',danger:'#ffa39b',grid:'#243537'}
const dir=process.argv[2]||'round1'
const round=Number(dir.slice(-1))||3
function icon(id,x,y,size=22,color=p.text){
 g.save();g.translate(x-size/2,y-size/2);g.scale(size/24,size/24);g.lineWidth=1.8;g.lineJoin='round';g.lineCap='round';g.strokeStyle=color;g.stroke(new Path2D(icons[id]));g.restore()
}
function air(x,y,w){g.save();g.translate(x,y);g.scale(w/360,w/360);g.lineJoin='round';g.lineCap='round';for(let [fill,col,z,d] of paths){let a=new Path2D(d);if(fill!='none'){g.fillStyle=fill;g.fill(a)}g.strokeStyle=col;g.lineWidth=z;g.stroke(a)}g.restore()}
function ibtn(id,x,y,w=48,h=48,col=p.text){box(x,y,w,h,p.card,14);icon(id,x+w/2,y+h/2,22,col)}
function navitem(t,x,y,w,on){text(t,x+w/2,y+23,14,on?p.signal:p.dim,1,'center');if(on)box(x+12,y+42,w-24,2,p.signal,1)}
function tabrow(ts,on,x,y){for(let [i,t] of ts.split('|').entries()){font(14,true);let w=g.measureText(t).width+26;navitem(t,x,y,w,i==on);x+=w+5}return y+48}
function dhead(t){text(t,20,36,t.length>14?20:28,p.text,1);btn('Готово',288,12,82,false,14);y=72}
function item(t,d,a,ic,col){icon(ic,31,y+10,22,col);text(t,54,y+10,17,p.text,1);y=para(d,52,y+29,315,14)+8;if(a){font(14,1);let w=g.measureText(a).width+30;btn(a,52,y,w);y+=48}y+=16;line(20,y,370,y,p.stroke);y+=16}
function home(live=false){text('Unreal Vision',20,40,28,p.text,1);ibtn('settings',322,16);y=para('Экран, окна и управление для очков<br>Nreal / XREAL Air',20,68,350,14)+16;let end=y+156+20+4+(live?19:56)+20
box(20,y,350,end-y,night.panel,24,night.stroke);air(20,y,350);y+=156;icon(live?'check':'warning',51,y+10,22,live?night.ok:night.warn);text('Очки',70,y+11,17,night.text,1);para(live?'Экран 1920×1080, 120 Гц':nod,40,y+27,310,14,night.dim);y=end+8;let w=live?220:350;box(20,y,w,56,p.accent,14);text(live?'Открыть пульт':'Запустить',40,y+28,17,p.ink,1);icon('play',w-10,y+28,22,p.ink);if(live)btn('Остановить',248,y,122,false,14,56);y+=86
item('Мультидисплей',live?'Включён: 3 экр., дугой. Окна, панель задач, курсор между экранами.':md,'Экраны','displays',live?p.ok:p.warn)
item('Встроенный доступ',live?'Работает: виртуальные экраны, окна, стабилизация, ввод в любые приложения, выключение панели телефона.':na,live?'Подробнее':'Настроить',live?'check':'info',live?p.ok:p.warn)
item('Управление очками по USB',nousb,'','info',p.dim)}
function dots(x,y,w,h,gap,col){for(let a=x+gap;a<x+w-8;a+=gap)for(let b=y+gap;b<y+h-8;b+=gap)box(a,b,2,2,col,1)}
function ring(x,y,r,col,z=2){g.strokeStyle=col;g.lineWidth=z;g.beginPath();g.arc(x,y,r,0,2*Math.PI);g.stroke()}
const hints={pad:'Один палец — курсор, тап — нажатие',head:'Курсор ведёт голова — телефон можно убрать в карман',air:'Наведите телефон на экран, как пульт',pocket:'Датчик приближения закрыт — касания отключены,<br>чтобы телефон в кармане ничего не нажал'}
function pad(kind='pad',multi=false){
 let lock=kind==='pocket';y=8
 if(!lock){para('Nreal Air · 1920×1080 · 120 Гц · доступ ✓',12,16,206,13);ibtn('help',226,8);ibtn('settings',278,8);ibtn('stop',330,8,48,48,p.danger)
 modes.split('|').forEach((v,i)=>btn(v,12+123*(i%3),64+Math.floor(i/3)*52,119,i==(multi?4:0),13));y=172;if(multi){for(let j=0;j<3;j++)navitem(String(j+1),12+52*j,y,48,j==1);y+=56}
 let st=kind=='air'?'Аэромышь (телефон как пульт)':kind=='head'?'Головой (без рук)':'Тачпад';btn('',12,y,multi?310:366);text(st,24,y+24,14,p.text,1);icon('down',multi?300:350,y+24);if(multi)ibtn('focus',330,y,48,48,p.signal);y+=56
 if(kind=='air'){box(12,y,366,56,p.card,14,p.stroke);para('Удерживайте, чтобы перехватить телефон — курсор замрёт',26,y+11,336,13,p.text,1,1.25,true);y+=64}}
 let bottom=lock?800:668,cy=(y+bottom)/2,cx=W/2
 box(12,y,366,bottom-y,p.card,24,p.stroke);dots(12,y,366,bottom-y,20,p.grid);line(20,cy-32,20,cy+32,p.signal,3);line(370,cy-32,370,cy+32,p.signal,3);line(cx-32,bottom-8,cx+32,bottom-8,p.signal,3)
 ring(cx,cy-20,24,p.signal);if(lock)icon('lock',cx,cy-20,24,p.signal);else{line(cx-8,cy-20,cx+8,cy-20,p.signal,2);line(cx,cy-28,cx,cy-12,p.signal,2)}
 para(hints[kind],32,cy+24,326,14,p.dim,0,1.4,true)
 if(!lock){['','←','↑','↓','→','Tab','Enter'].forEach((t,i)=>btn(t,12+52*i,684,i==6?54:48));icon('erase',36,708);['back','home','tasks','apps','keyboard','moon'].forEach((t,i)=>ibtn(t,12+61.5*i,740,57.5,56))}
}
function group(title,num){text(num,20,y+10,13,p.signal,1);text(title,49,y+10,20,p.text,1);y+=33}
function choice(t,s,n){line(20,y,370,y,p.stroke);text(t,20,y+22,15,p.text,1);y=chips(s,n,20,350,y+43,true)+4}
function stepper(t,v){line(20,y,370,y,p.stroke);text(t,20,y+22,15,p.text,1);y+=40;btn('−',20,y,56);btn('+',314,y,56);text(v,195,y+24,15,p.signal,1,'center');y+=60}
function prefs(){dhead('Настройки');y=tabrow('Экран очков|Виртуальный экран|Экран в пространстве (стабилизация)',0,20,y)+24;group('Экран очков','01');choice('Режим окон',wm,0);y=para(wn,20,y,350,13)+14;choice('Частота обновления','60 Гц|72 Гц|90 Гц|120 Гц',3);stepper('Плотность в прямом режиме (DPI)','Авто');stepper('Размер интерфейса лаунчера','100%');y+=24;group('Виртуальный экран','02');choice('Разрешение','1280×720|1600×900|1920×1080',2)}
function map(x,y,w,h,on=true){box(x,y,w,h,night.panel,24,night.stroke);dots(x,y,w,h,16,night.stroke);let width=Math.min((w-60)/3,170),sx=x+w/2-1.5*width-8
for(let i=0;i<3;i++){let cx=sx+(width+8)*i+width/2,cy=y+h/2,bh=width*.59;box(cx-width/2,cy-bh/2,width,bh,i==1?night.down:night.card,8,i==1?night.accent:'#7e999e',i==1?2.5:1.2);text(String(i+1),cx,cy-8,17,i==1?night.accent:night.text,1,'center');text('16:9',cx,cy+12,12,night.dim,0,'center');if(i==1){g.setLineDash([5,4]);box(cx-width/2-4,cy-bh/2-4,width+8,bh+8,null,8,night.dim,1.5);g.setLineDash([])}if(on&&i==0)box(cx-4,cy+bh/2+5,8,8,night.ok,4)}}
function layout(live){dhead('Экраны');text('Мультидисплей',20,y+12,20,p.text,1);y=para(live?'Включён: 3 экрана, дугой.':'Выключен. Настройте экраны и нажмите «Включить».',20,y+30,350,13,live?p.ok:p.dim)+10;map(20,y,350,176,live);y+=185;for(let j=0;j<3;j++)navitem(String(j+1),20+118*j,y,114,j==1);y+=56;if(live){y=para('Экран 2 · пусто<br>Экран 1 · курсор здесь',20,y,350,13)+10;y=chips('Показать|Открыть здесь|Перенести · Браузер',0,20,350,y,true)}
y=para(mn,20,y+6,350,13)+15;if(live)y=chips('Центрировать|Выключить',-1,20,350,y,true);else{btn('Включить мультидисплей',20,y,350,true,15,56);y+=68}choice('Количество экранов','1|2|3|4|5|6',2);choice('Расположение','Дугой|Плоско|Два ряда|Столбиком',0);stepper('Промежуток между экранами','3°')}
function accrow(title,body,col=p.text,act=null){line(20,y,370,y,p.stroke);y=para(title,20,y+15,350,17,col,1)+7;y=para(body,20,y,350)+15;if(act){btn(act,20,y,225);y+=60}}
function accessPage(kind){dhead('Встроенный доступ');if(kind=='access')y=para('Виртуальные экраны, окна, стабилизация и выключение панели телефона требуют прав, которых у обычных приложений нет. Unreal Vision получает их сам, через отладку этого же телефона, и запускает собственный служебный процесс. Он работает до перезагрузки, без Wi‑Fi и без компьютера.',20,y,350,13)+11;btn('',20,y,350);text('Подробнее',32,y+24,14,p.text,1);icon('down',346,y+24);y+=65
if(kind=='access'||kind=='failed'){if(kind=='failed')accrow('Не запущен','Нет подключения к Wi‑Fi',p.warn,'Запустить')
group('Настройка — один раз','01');steps.slice(0,3).forEach(([t,d],i)=>accrow((i==0?'✓ ':'')+t,d,i==0?p.ok:p.text));btn('Открыть настройки для разработчиков',20,y,350);y+=60;accrow(...steps[3]);btn('Начать сопряжение',20,y,350,true,15,56)}
if(kind=='ready'){accrow('✓ Работает','Служебный процесс запущен и останется запущенным до перезагрузки телефона.',p.ok);accrow('После перезагрузки','Откройте приложение при включённой «Отладке по Wi‑Fi» — процесс запустится заново.');btn('Остановить служебный процесс',20,y,350);y+=74;group('Без Wi‑Fi','02');accrow('Локальный порт adb','Сейчас порт закрыт.',p.text,'Включить')}
if(kind=='code'){accrow(...steps[3]);y=para('Окно с кодом найдено (порт 37219). Введите код в уведомлении или ниже.',20,y,350,14,p.signal)+10;btn('Открыть настройки и ввести код',20,y,350,true,14,56);btn('Отмена',20,y+64,350);y+=128;y=para('Другой способ: откройте настройки и это приложение в режиме разделённого экрана и введите код здесь.',20,y,350)+14;for(let t of ['Код','авто: 37219']){box(20,y,350,56,p.card,14,p.dim);text(t,36,y+28,17,p.dim);y+=64}btn('Сопрячь',20,y,350)}
if(kind=='journal'){group('Журнал','03');box(20,y,350,64,p.card,12);text('Пока пусто.',34,y+31,14,p.dim);y=chips('Скопировать журнал|Поделиться|Очистить',-1,20,350,y+75,true)}}
const dialogs={
stop:['Остановить вывод на очки?','Окна на очках закроются, экран телефона включится.','Остановить|Отмена'],
sleep:['Выключить экран телефона','Экран телефона погаснет, а изображение на очках останется. Тачпад продолжит работать вслепую.<br><br>Чтобы включить экран обратно, удерживайте на нём три пальца. Запасной способ — дважды нажать кнопку питания.','Выключить|Отмена'],
text:['Ввод текста','','Вставить|Вставить и Enter|Закрыть'],
noaccess:['Ввод текста','Отправка текста и клавиш работает через встроенный доступ (настраивается на главном экране).<br><br>Без него просто выберите курсором поле ввода в приложении на очках — системная клавиатура появится здесь, на телефоне.','Понятно'],
help:['Жесты','Nreal Air · 1920×1080 · 120 Гц · доступ ✓<br><br>'+gesture,'Понятно'],
source:['Способ','','Закрыть'],list:['Запустить на очках','','Закрыть'],empty:['Запустить на очках','','Закрыть'],loading:['Запустить на очках','','Закрыть']}
function dialog(k){pad();box(0,0,W,H,'#000000a6');let [title,body,actions]=dialogs[k],extra={text:98,list:398,empty:398,loading:398,source:261}[k]||0
let height=lines(title,318,20,1).length*26+(body?lines(body,318,15).length*20:0)+extra+131+(k=='text'?55:0)
y=(H-height)/2;box(16,y,358,height,p.card,24,p.stroke);y=para(title,36,y+20,318,20,p.text,1)+14;if(body)y=para(body,36,y,318,15)+20
if(k=='source'){for(let [i,t] of ['Тачпад','Аэромышь (телефон как пульт)','Головой (без рук)','Не реагировать на касания в кармане'].entries()){if(i==3){line(36,y+5,354,y+5,p.stroke);para(t,36,y+28,224,14,p.text);btn('Вкл',284,y+18,70,true);y+=14}else btn(t,36,y,318,i==0);y+=56}y+=20}
if(extra&&k!='source'){let top=y;box(36,y,318,k=='text'?75:56,null,14,p.dim);text(k=='text'?'Текст для приложения на очках':k=='empty'?'Нет совпадений':'Поиск',52,y+27,16,p.dim)
if(k=='list'){apps.slice(0,5).forEach((v,i)=>{let q=y+68+i*60;box(40,q,40,40,['#327393','#46606c','#9b4933','#766992','#417d71'][i],12);text(v,94,q+20)})}
if(k=='loading'||k=='empty')text(k=='loading'?'Загрузка списка приложений…':'Ничего не найдено',195,y+106,14,p.dim,0,'center');y=top+extra}
if(k=='stop'){box(36,y,118,48,null,14,p.danger);text('Остановить',95,y+24,14,p.danger,1,'center');btn('Отмена',162,y,88)}else chips(actions,['list','source','empty','loading'].includes(k)?-1:0,36,318,y,true)}
function glasses(k){start(night,true);let tab=['launcher','running','glassmap','glassprefs'].indexOf(k)
if(tab>=0){icon('mark',40,38,30,p.accent);tabrow(tabs,tab,78,14);btn('Скрыть',949,14,92);text('Режим:',18,96,13,p.dim);chips(modes,tab>0?4:0,80,970,72);text('Экран 01   /   Nreal Air · 1920×1080 · 120 Гц · доступ ✓',18,140,13,p.dim);line(18,158,1048,158,p.stroke)
if(!tab)grid(181)
if(tab==1){text('Рабочие столы',18,185,17,p.dim,1);for(let i=0;i<3;i++){let yy=211+i*116;box(18,yy,1030,66,i==0?p.down:p.card,12);text('Экран '+(i+1)+(i==0?' · курсор здесь':''),34,yy+21);text(['Браузер','пусто','Галерея'][i],34,yy+44,13,p.dim);btn('Показать',795,yy+9,100);btn('Открыть здесь',904,yy+9,135)}}
if(tab==2){text('Мультидисплей',20,184,20,p.text,1);text('Включён: 3 экрана, дугой.',20,210,14,p.ok);map(20,224,1026,176);[1,2,3].forEach((n,i)=>{text(String(n),44+i*52,432,14,i==1?p.signal:p.dim,1,'center');if(i==1)box(84,450,24,2,p.signal,1)});text('Экран 2 · пусто',20,475,14,p.dim);text('Экран 1 · курсор здесь',20,500,14,p.dim);chips('Показать|Открыть здесь|Перенести · Браузер',0,20,1030,520)}
if(tab==3){tabrow('Экран очков|Виртуальный экран|Экран в пространстве (стабилизация)|Мультидисплей|Плавающие окна|Разделённый экран',0,20,170);y=244;group('Экран очков','01');text('Режим окон',20,305,16,p.text,1);chips(wm,4,20,1010,328);y=para(wn,20,394,1020,14)+31;text('Частота обновления',20,y,16,p.text,1);chips('60 Гц|72 Гц|90 Гц|120 Гц',3,20,1020,y+22)}
}else{box(0,0,W,H,'#000');box(1,1,1064,597,'#071013',14,p.stroke);if(k=='desktop'){text('Экран 2',533,272,19,p.dim,1,'center');text('Нажмите «⊞ Пуск» внизу — приложение откроется здесь',533,303,17,p.dim,0,'center')}
else{for(let i=0;i<2;i++){let x=50+430*i,yy=44+i*98;box(x,yy,526,329,'#18292e',4,p.stroke);box(x,yy,526,48,i?p.down:p.card);text(['Браузер','Галерея'][i],x+16,yy+24);['left','right','stop','transfer','close'].forEach((id,j)=>icon(id,x+310+j*48,yy+24));text('·  ·  ·',x+263,yy+184,30,p.dim,1,'center')}
let ptr=new Path2D('M740 374L740 420L752 409L762 430L770 425L761 405L780 405Z');g.fillStyle=p.text;g.fill(ptr);g.strokeStyle='#000';g.stroke(ptr);ring(740,374,25,p.accent,4)}
box(0,544,W,56,p.panel);btn('⊞  Пуск',6,548,93,true);text('02',112,572,14,p.signal,1);if(k!='desktop'){btn('Браузер',145,548,130);btn('Галерея',281,548,130)}ibtn('focus',885,548);ibtn('displays',939,548);text('12:40',1004,572,14)}save(k,dir)}
for(const pal of [day,night]){const suffix=pal===day?'day':'night'
for(let [k,f] of Object.entries({home:()=>home(),connected:()=>home(true),pad:()=>pad(),head:()=>pad('head',true),air:()=>pad('air'),pocket:()=>pad('pocket'),layout:()=>layout(false),live:()=>layout(true),prefs,access:()=>accessPage('access'),code:()=>accessPage('code'),ready:()=>accessPage('ready'),failed:()=>accessPage('failed'),journal:()=>accessPage('journal'),...Object.fromEntries(Object.keys(dialogs).map(t=>[t,()=>dialog(t)]))})){start(pal);f();save(k+'-'+suffix,dir)}}
for(let k of ['launcher','running','glassmap','glassprefs','desktop','windows'])glasses(k)
const sects=JSON.parse(fs.readFileSync('preview/settings.json'))
function settingsSection(s,i){
 dhead('Настройки')
 tabrow(s.title,0,20,76)
 text((i+1).toString().padStart(2,'0'),20,155,13,p.signal,1)
 y=para(s.title,52,143,318,20,p.text,1)+9
 for(let v of s.items){
  if(v.kind=='note'){y=para(v.title,20,y+3,350,13)+14;continue}
  line(20,y,370,y,p.stroke);y+=12
  if(v.kind=='toggle'){
   let h=Math.max(48,lines(v.title,263,15).length*20)
   para(v.title,20,y+(h-lines(v.title,263,15).length*20)/2,263,15,p.text)
   btn(v.val?'Вкл':'Выкл',298,y+(h-48)/2,72,v.val);y+=h+12;continue
  }
  y=para(v.title,20,y,350,15,p.text,1)+8
  if(v.kind=='action'){font(15,1);btn(v.val,20,y,g.measureText(v.val).width+30);y+=60;continue}
  if(v.kind=='choice'){
   if(v.title=='Положение'){
    v.opts.forEach((v,i)=>btn(v,20+(i%3)*118,y+Math.floor(i/3)*52,114,i==8));y+=164
   }else y=chips(v.opts.join('|'),v.selected,20,350,y,true)+5
   continue
  }
  btn('−',20,y,56);btn('+',314,y,56);text(v.val,195,y+24,15,p.signal,1,'center');y+=60
 }
 return Math.max(355,Math.ceil(y+24))
}
function stretch(pal,height){p=pal;W=390;H=height;c=createCanvas(W*2,H*2);g=c.getContext('2d');g.scale(2,2);box(0,0,W,H,p.panel);y=18}
for(let color of [night,day]){
 let mode=color==day?'day':'night'
 sects.forEach((section,i)=>{
  start(color);let h=settingsSection(section,i);stretch(color,h);settingsSection(section,i);save('pref'+(i+1)+'-'+mode,dir)
 })
 start(color);box(0,0,W,H,night.panel);g.save();g.translate((W-156)/2,(H-156)/2);g.scale(156/108,156/108);g.fillStyle=night.accent;g.fill(new Path2D(logo),'evenodd');g.restore();save('splash-'+mode,dir)
 start(color);y=38
 for(let [t,d,a] of [['Unreal Vision работает','Нажмите, чтобы открыть пульт управления','Включить экран|Остановить'],['Введите код сопряжения','Нажмите «Ввести код» и наберите шесть цифр из окна в настройках.','Ввести код|Отмена'],['Готово: встроенный доступ работает','Настройки можно закрыть. Нажмите, чтобы вернуться в Unreal Vision.','']]){
 let top=y;const h=85+lines(d,316,14).length*19+(a?49:0)+20*(lines(t,316,16,1).length-1)
 box(15,y,360,h,p.card,24,p.stroke);icon('mark',44,y+22,23,p.signal);text('Unreal Vision',66,y+22,13,p.dim,1);y=para(t,35,y+43,316,16,p.text,1)+5;y=para(d,35,y,316)
 let x=35;if(a)for(let z of a.split('|')){text(z,x,y+25,14,p.signal,1);x+=g.measureText(z).width+24}
 y=top+h+14
 }save('notification-'+mode,dir)
}
start(night,true);box(0,0,W,H,'#000000')
box(11,48,68,505,night.panel,16)
;['Назад','Домой','Окна','Вверх','Вниз','Тянуть','Центр','Пауза'].forEach((t,i)=>{
 let yy=54+i*62
 box(17,yy,56,56,i==5?p.accent:p.card,12,i==1?p.accent:null,2)
 const col=i==5?p.ink:p.text
 if(i==3||i==4||i==5||i==7)text(['','', '', '⌃','⌄','✥','','Ⅱ'][i],45,yy+19,22,col,1,'center')
 else icon(['back','home','tasks','','','','focus'][i],45,yy+21,22,col)
 text(t,45,yy+44,11,i==5?p.ink:p.dim,0,'center')})
g.save();g.translate(-701,-235);let ptr=new Path2D('M740 374L740 420L752 409L762 430L770 425L761 405L780 405Z');g.fillStyle=p.text;g.fill(ptr);ring(740,374,25,p.accent,4);g.restore();save('dock',dir)
