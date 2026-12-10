'use strict';
const $=id=>document.getElementById(id), fmt=n=>n==null?'—':new Intl.NumberFormat('ru-RU',{maximumFractionDigits:1}).format(n), date=t=>t?new Date(t*1000).toLocaleString('ru-RU'):'неизвестно';
let diagnosticBefore=null,diagnosticGeneration=0;
let before=null,interval=300,generation=0,chartGeneration=0,readingGeneration=0,readingSignals=[];
function text(tag,value,cls){const e=document.createElement(tag);e.textContent=value;if(cls)e.className=cls;return e;}
async function api(path,params={},signal){const r=await fetch(path+'?'+new URLSearchParams(params),{cache:'no-store',redirect:'error',signal});if(!r.ok)throw Error('Не удалось получить данные ('+r.status+').');return r.json();}
function params(extra={}){return {device:$('device').value,...extra};}
async function guard(work){$('error').hidden=true;try{await work();}catch(e){$('error').textContent=e.message;$('error').hidden=false;}}
let warningBook={},warningLimit=12;
function describeReading(s){return SignalGuide.describeWithWarnings(s,warningBook);}
function renderBook(){
 const norm=v=>v.toLowerCase().replace(/ё/g,'е');
 const q=norm($('warningQuery').value.trim()),byNumber=/^\d+$/.test(q);
 const rows=Object.entries(warningBook).filter(([k,v])=>byNumber?k===q:norm(v).includes(q));
 const list=$('warningMatches');list.replaceChildren();
 $('warningResult').textContent=rows.length?'Найдено · '+rows.length:'В справочнике мультимедиа такого сообщения нет.';
 for(const [k,v] of rows.slice(0,warningLimit)){
  const row=text('div','','bookRow');row.append(text('strong',k),text('span',v));list.append(row);
 }
 $('moreWarnings').hidden=rows.length<=warningLimit;
}
async function loadBook(){
 try{warningBook=await api('/api/warning-texts');}catch{warningBook={};}
 const n=Object.keys(warningBook).length;
 $('warningBook').hidden=!n;
 $('warningBookCount').textContent=' · '+n;
 if(n)renderBook();
}
$('warningQuery').oninput=()=>{warningLimit=12;renderBook();};
$('moreWarnings').onclick=()=>{warningLimit+=24;renderBook();};
let latestId=null;
async function latest(){
 const token=generation,d=await api('/api/latest',params());
 if(token!==generation)return;
 const s=d.sample,m=s?.metrics||{},ev=d.event;
 interval=ev?.metadata?.interval_seconds||300;
 latestId=s?.sample_id;
 $('latestReadings').disabled=!s;
 $('status').textContent=s?'Снимок от '+date(s.captured_at):'Снимков пока нет';
 $('summary').textContent=ev?'Последнее событие · '+({vehicle_off:'Автомобиль выключен',vehicle_on:'Автомобиль включён',parked:'Перевод в P',periodic:'Автообновление',resume:'Запуск приложения'}[ev.kind]||ev.kind)+' · '+date(ev.observed):'';
 renderPosition(d.location);
 renderSnapshot(m,[]);
 const raw=s?await loadReadings(latestId,token):null;
 if(token!==generation)return;
 renderSnapshot(m,raw?.signals||[],()=>show('startup'));
}
function renderPosition(f){
 const link=$('maps'),map=$('positionMap');
 link.hidden=!f;
 if(!f){
  $('position').textContent='Точка пока не получена';
  $('positionTime').textContent='';
  link.removeAttribute('href');
  map.hidden=true;map.replaceChildren();
  return;
 }
 $('position').textContent=f.latitude.toFixed(6)+', '+f.longitude.toFixed(6);
 const stamp=f.fix_time>f.received_at?'Получено '+date(f.received_at):date(f.fix_time);
 $('positionTime').textContent=stamp+' · точность ± '+fmt(f.accuracy_m)+' м';
 link.href='https://yandex.ru/maps/?'+new URLSearchParams({rtext:'~'+f.latitude+','+f.longitude,rtt:'auto'});
 renderPositionMap(f);
}
let yandexMapsPromise=null;
async function yandexMaps(){
 if(window.ymaps3){await window.ymaps3.ready;return window.ymaps3;}
 if(!yandexMapsPromise)yandexMapsPromise=(async()=>{
  const config=await api('/api/map-config');
  if(!config.enabled)throw Error('Карта пока не настроена.');
  const script=document.createElement('script');
  script.src='https://api-maps.yandex.ru/v3/?'+new URLSearchParams({apikey:config.key,lang:'ru_RU'});
  script.referrerPolicy='origin';
  script.async=true;
  const loaded=new Promise((resolve,reject)=>{script.onload=resolve;script.onerror=()=>reject(Error('Не удалось загрузить Яндекс Карты.'));});
  document.head.append(script);await loaded;await window.ymaps3.ready;return window.ymaps3;
 })().catch(error=>{yandexMapsPromise=null;throw error;});
 return yandexMapsPromise;
}
function mapPin(kind,label){
 const labels={start:'Старт',finish:'Финиш',vehicle:'Автомобиль'};
 const pin=text('div',labels[kind]||'Точка','mapPin '+kind);
 pin.title=label;return pin;
}
async function renderYandexMap(root,options){
 root.replaceChildren(text('p','Загружаю карту…','muted'));
 try{
  const ymaps=await yandexMaps();
  const {YMap,YMapDefaultSchemeLayer,YMapDefaultFeaturesLayer,YMapFeature,YMapMarker}=ymaps;
  const canvas=text('div','','yandexMap');root.replaceChildren(canvas);
  root._yandexMap?.destroy?.();
  const map=new YMap(canvas,{location:options.location,showScaleInCopyrights:true});
  map.addChild(new YMapDefaultSchemeLayer({}));
  map.addChild(new YMapDefaultFeaturesLayer({}));
  root._yandexMap=map;
  if(options.route)map.addChild(new YMapFeature({geometry:{type:'LineString',coordinates:options.route},style:{stroke:[{color:'#d6fa84',width:5}]}}));
  for(const marker of options.markers||[])map.addChild(new YMapMarker({coordinates:marker.coordinates},mapPin(marker.kind,marker.label)));
 }catch(error){
  root.replaceChildren(text('p',error.message,'note'));
 }
}
function renderPositionMap(f){
 const root=$('positionMap');root.hidden=false;
 renderYandexMap(root,{location:{center:[f.longitude,f.latitude],zoom:15},markers:[{coordinates:[f.longitude,f.latitude],kind:'vehicle',label:'Автомобиль · '+f.latitude.toFixed(6)+', '+f.longitude.toFixed(6)}]});
}
// OVERVIEW_START
function overviewRows(signals){
 const rows=SignalGuide.seatStates(signals);
 function add(key,group,label,field,area,state){
  const source=area==null?'meter':'property';
  const s=signals.find(x=>x.source===source&&x.key===field&&(area==null?x.topic==='0x8001':x.area===area));
  const d=SignalGuide.describe(s||{key:field});
  rows.push({key,group,label,value:d.known?d.text+(d.unit?' '+d.unit:''):'Нет данных',
   state:!d.known?'unknown':state?state(Number(s.value),d):'value',explanation:d.explanation});
 }
 for(const [area,label] of [[1,'Передняя левая'],[4,'Передняя правая'],[16,'Задняя левая'],[64,'Задняя правая']])
  add('door_'+area,'doors',label,'ID_DOOR_OPEN_STATUS',area,n=>n===1?'open':'closed');
 for(const [area,label,tire] of [[16,'Переднее левое','fl'],[64,'Переднее правое','fr'],[256,'Заднее левое','rl'],[1024,'Заднее правое','rr'],[65536,'Люк']]){
  add('window_'+area,'windows',label,'ID_WINDOW_POSITION',area,(_,d)=>d.percent?'open':'closed');
  if(tire)add('tpms'+tire+'.p','tires',label,'tpms'+tire+'.p');
 }
 add('trunk','trunk','Багажник','ID_DOOR_TRUNK_STATUS',0,n=>n===1?'open':'closed');
 for(const [area,zone] of [[1,'driver'],[4,'passenger'],[16,'rear_left'],[64,'rear_right']])
  add('occupancy_'+zone,'seats','Занятость кресла','ID_SEAT_PERSON_DETECTION',area,n=>n===0?'occupied':'free');
 for(const area of [1,4])add('temperature_'+area,'climate','Задано','ID_AC_TMP_VALUE',area);
 add('ac','climate','Кондиционер','ID_AC_ON_SWITCH',1,n=>n?'on':'off');
 add('fan','climate','Вентилятор','ID_AC_FAN_SPEED_VALUE',1);
 add('outside_temperature','climate','Снаружи','temperature');
 for(const [key,label] of [['ID_AC_TEMP_REGION_SYNC_MODE','Синхронизация зон'],['ID_AC_MAX_REFRIGERATION_MODE','Максимальное охлаждение']])
  add(key,'modes',label,key,0,n=>n?'on':'off');
 return rows;
}

function renderLampPanel(signals){
 const panel=$('lampPanel');
 if(!panel)return;
 const rows=SignalGuide.lampRows(signals);
 const count=rows.filter(r=>r.lampCode!==undefined).length;
 const head=text('div','','lampHead');
 head.append(text('h2','Индикаторы приборной панели'),text('span','Получено '+count+' из '+rows.length,'lampCount'));
 const grid=text('div','','lampGrid');
 for(const row of rows){
  const item=text('details','',row.lampCode>0?'lampItem lampAlert':'lampItem');
  const line=text('summary','');
  line.append(text('span',row.title),text('strong',row.text));
  item.append(line,text('p',row.explanation),text('small',row.key));
  grid.append(item);
 }
 panel.replaceChildren(head,text('p','Здесь показаны коды индикаторов. По одному коду нельзя определить неисправность. Ориентируйся на предупреждения приборной панели.','lampNote'),grid);
}
function renderSnapshot(metrics,signals,openDiagnostics){
 const expanded=SignalGuide.expand(signals);
 const read=(key,source='derived')=>SignalGuide.describe(expanded.find(s=>s.key===key&&s.source===source&&(source!=='property'||s.area===0))||{key});
 const rows=overviewRows(signals);
 renderEnergy(metrics,read);
 const strip=$('snapshotFlags')||text('div','');
 strip.replaceChildren();
 renderLampPanel(signals);
 const alerts=SignalGuide.lampRows(signals).filter(r=>r.lampCode>0);
 if(alerts.length){
  const button=text('button','','lampBanner');
  button.type='button';
  button.append(text('strong','Проверьте приборную панель'),text('span',alerts.map(r=>r.title+' · '+r.text.toLowerCase()).join('  /  ')),text('b','Диагностика ›'));
  button.onclick=openDiagnostics;
  strip.append(button);
 }
 const energyMode=read('ID_ENERGY_MANAGER_MODE','property');
 const combined=read('ID_ENERGY_REEV_OPER_STATUS','property');
 const ranges=[metrics.ev_range_km,metrics.fuel_range_km];
 const total=ranges.every(v=>Number.isFinite(v)&&v>=0&&v<=2046)?ranges[0]+ranges[1]:combined.km;
 if(Number.isFinite(total))strip.append(text('strong','Общий запас хода · '+fmt(total)+' км','gear'));
 if(energyMode.known)strip.append(text('span','Режим · '+energyMode.text,'gear'));
 const regen=read('ID_ENERGY_RECYCLER_PERCENT_VALUE','property');
 const brakeMode=read('ID_DRIVE_BRAKING_MODE','property');
 const settings=[];
 if(regen.known)settings.push('Рекуперация · '+regen.text+' %');
 if(brakeMode.known)settings.push('Торможение · '+brakeMode.text.toLowerCase());
 if(settings.length){
  const details=text('details','','driveSettings');
  details.append(text('summary',settings.join('  /  ')));
  for(const d of [regen,brakeMode])if(d.known)details.append(text('p',d.explanation));
  strip.append(details);
 }
 const gear=read('ID_DRIVE_GEAR_VALUE','property');
 if(gear.known)strip.append(text('strong',gear.text,'gear'));
 const indicator=(key,topic)=>SignalGuide.describe(signals.find(s=>s.source==='meter'&&s.key===key&&s.topic===topic)||{key});
 const ready=SignalGuide.describe(expanded.find(s=>s.readyReading)||{key:'ID_DRIVE_READY_STATUS'});
 if(ready.quality==='conflict'){
  strip.append(text('span','Готовность · показания расходятся','unknown'));
 }else if(ready.known){
  strip.append(text('span',ready.text,'gear'));
 }
 const hold=read('ID_DRIVE_AUTO_HOLD_STATE','property');
 if(hold.known)strip.append(text('span','Auto Hold · '+hold.text.toLowerCase(),'gear'));
 const brake=indicator('led.epb','0x801a');
 if(brake.known)strip.append(text('span','Стояночный тормоз · '+brake.text.toLowerCase(),'gear'));
 const port=read('ID_EV_CHARGE_PORT_OPEN','property');
 if(port.known&&port.text==='Открыта')strip.append(text('span','Крышка зарядного порта открыта','open'));
 const ac=read('part.charge_ac').connected,dc=read('part.charge_dc').connected;
 const charging=read('part.charging_display');
 const chargeCode=expanded.find(s=>s.source==='derived'&&s.key==='part.charging_display')?.value;
 if(ac&&dc)strip.append(text('span','Тип кабеля не определён','unknown'));
 else if(ac||dc)strip.append(text('span','Кабель '+(ac?'AC':'DC')+' подключён','gear'));
 const redundant=(ac||dc)&&[1,4,5].includes(Number(chargeCode));
 if(charging.known&&Number(chargeCode)>0&&!redundant)strip.append(text('strong',charging.text,'on'));
 const estimate=read('ID_ENERGY_BCU_PARAMS_STATUS[5]','property');
 if(charging.known&&[2,3].includes(chargeCode)&&estimate.known){
  const m=estimate.minutes,h=Math.floor(m/60),rest=m%60;
  const duration=h?h+' ч'+(rest?' '+rest+' мин':''):m+' мин';
  strip.append(text('strong','До конца зарядки · '+duration,'on'));
 }
 for(const r of rows){
  if(r.state==='open'){
   const suffix=r.group==='doors'?' дверь':r.group==='windows'&&r.label!=='Люк'?' окно':'';
   strip.append(text('span',r.label+suffix+' · '+r.value.toLowerCase(),'open'));
  }else if(r.group==='seats'&&r.state==='on'){
   strip.append(text('span',r.label+' · '+r.value.toLowerCase(),'activeSeat'));
  }else if(r.key==='ac'&&r.state==='on')strip.append(text('span','Кондиционер включён','cool'));
 }
 renderStates(rows,alerts);
}

function renderEnergy(m,read){
 const cards=$('cards');cards.replaceChildren();
 function card(title,key,cls,keys){
  const el=text('article','','card '+cls),help=text('details','','metricHelp'),line=text('summary',title);
  line.append(text('span','ⓘ'));help.append(line,...keys.map(k=>text('p',metricExplanation(k))));
  const n=text('div',fmt(m[key]),'number');n.append(text('span','км','unit'));
  el.append(help,n);cards.append(el);return el;
 }
 for(const [title,range,level,label,cls] of [
  ['Запас хода · электро','ev_range_km','soc_pct','Заряд','electric'],
  ['Запас хода · топливо','fuel_range_km','fuel_pct','Бак','fuel']]){
   const el=card(title,range,cls,cls==='fuel'?[range,level,'part.fuel_liters']:[range,level]),v=m[level],line=text('div',label,'pair');
   const liters=cls==='fuel'?read('part.fuel_liters'):null;
   const showLiters=liters?.known&&(v==null||Math.abs(liters.liters-0.6*v)<=2);
   const levelText=[v==null?'':fmt(v)+' %',showLiters?liters.text+' л':''].filter(Boolean).join(' · ');
   line.append(text('strong',levelText||'Нет данных'));
   el.append(line);
   if(v!=null){const bar=text('progress','');bar.max=100;bar.value=v;bar.setAttribute('aria-label',label);el.append(bar);}
   const trip=read(cls==='electric'?'part.electric_trip':'part.fuel_trip');
   const detail=text('details','','trip'),head=text('summary','');
   head.append(text('span','Расход за поездку'),text('strong',trip.known?trip.text+' '+trip.unit:'Нет данных'));
   detail.append(head,text('p',trip.explanation));el.append(detail);
 }
 const odo=card('Общий пробег','odometer_km','odo',['odometer_km','ev_lifetime_km']);
 for(const [label,key]of [['Электро','ev_lifetime_km'],['ДВС','ice_lifetime_km']]){
  const line=text('div',label,'pair');line.append(text('strong',fmt(m[key])+' км'));odo.append(line);
 }
}
function svg(tag,attrs,content){const n=document.createElementNS('http://www.w3.org/2000/svg',tag);for(const[k,v]of Object.entries(attrs))n.setAttribute(k,v);if(content!==undefined)n.textContent=content;return n;}
function stateRows(panel,rows){
 for(const row of rows){
  const line=text('details','','stateDetail'),summary=text('summary','','stateRow');
  summary.append(text('span',row.label),text('strong',row.value,'state '+row.state));
  line.append(summary,text('p',stateExplanation(row)));panel.append(line);
 }
}
function renderStates(rows,alerts=[]){
 const by=group=>rows.filter(r=>r.group===group);
 const body=text('section','','statePanel bodyPanel');
 body.append(text('h2','Кузов и шины'));
 for(const [group,label,count]of [['doors','Двери',4],['windows','Окна и люк',5]]){
  const items=by(group),open=items.filter(r=>r.state==='open').length;
  const closed=items.length===count&&items.every(r=>r.state==='closed');
  const detail=text('details','','stateDetail'),line=text('summary','','stateRow');
  line.append(text('span',label),text('strong',open?'Открыто · '+open:closed?'Все закрыты':'Нет полных данных','state '+(open?'open':closed?'closed':'unknown')));
  detail.append(line);detail.open=!!open;stateRows(detail,items);body.append(detail);
 }
 stateRows(body,by('trunk'));
 const tires=text('div','','tires');
 const car=svg('svg',{viewBox:'0 0 112 215','aria-hidden':'true'});
 const wheels=['fl','fr','rl','rr'].map((zone,i)=>({
  pressure:rows.find(r=>r.key==='tpms'+zone+'.p'),
  warning:alerts.find(r=>r.key==='tpms'+zone+'.w'),
  x:i%2?93:7,y:i<2?41:151
 }));
 for(const {x,y,warning} of wheels){
  car.append(svg('rect',{x,y,width:12,height:32,rx:4,fill:warning?'#ffbd62':'#8899ac'}));
 }
 for(const [d,fill,stroke] of [
  ['M17 28Q19 5 56 5T95 28L99 74L97 181Q96 209 79 209H33Q16 209 15 181L13 74Z','#566679','#afbfce'],
  ['M24 66Q56 53 88 66L80 91Q56 87 32 91ZM32 150H80L87 178Q56 184 25 178ZM20 75L28 94V149L20 170ZM92 75L84 94V149L92 170Z','#15212e','#99abbf'],
  ['M34 96H78V143H34Z','#273545','#435467'],
  ['M22 28L28 19L42 16M90 28L84 19L70 16','none','#effaff'],
  ['M23 195Q56 202 89 195','none','#ff978b']
 ])car.append(svg('path',{d,fill,stroke,'stroke-width':2}));
 tires.append(car);
 for(const {pressure,warning} of wheels){
  const cell=text('div','',warning?'wheel wheelAlert':'wheel');
  cell.append(text('small',pressure?.label||''),text('strong',pressure?.value?.replace('.',',')||'—'));
  if(warning)cell.append(text('span','TPMS · '+warning.text.toLowerCase()));
  tires.append(cell);
 }
 body.append(text('h3','Давление в шинах'),tires);
 $('vehicleStates').replaceChildren(body,cabinPanel(rows));
}
let rearSelected=false;
function seatDrawing(heat,vent,massage){
 const drawing=svg('svg',{viewBox:'0 0 110 130',class:'chair','aria-hidden':'true'});
 const path=(d,fill,stroke='#91a5b8',weight=1.5)=>drawing.append(svg('path',{d,fill,stroke,'stroke-width':weight,'stroke-linecap':'round','stroke-linejoin':'round'}));
 path('M15 91L19 38Q20 21 33 20H77Q90 21 91 38L95 91Z','#44556a');
 path('M30 30Q55 24 80 30L76 82H34Z',heat?'#794433':'#29394a');
 path('M33 24L35 10Q36 4 42 4H68Q74 4 75 10L77 24Q55 29 33 24Z','#566a80');
 path('M17 80Q55 74 93 80L101 113Q102 125 90 125H20Q8 125 9 113Z','#495d73');
 path('M31 83H79L85 114Q55 118 25 114Z',vent?'#215872':'#2d4053');
 for(let i=0;i<heat;i++)path('M'+(55+(i-(heat-1)/2)*12)+' 68q5 -7 0 -14t0 -14','none','#ffa572',3);
 for(let i=0;i<vent;i++)path('M'+(55+(i-(vent-1)/2)*14)+' 108v-16m-4 5l4 -5l4 5','none','#7edcff',3);
 if(massage)path('M10 38Q1 53 8 68M100 38Q109 53 102 68','none','#ceb0ff',4);
 return drawing;
}
function cabinPanel(rows){
 const panel=text('section','','statePanel cabin');
 const row=key=>rows.find(r=>r.key===key)||{key,state:'unknown',value:'Нет данных'};
 function fact(r,label,cls='',count=0,level=0){
  const detail=text('details','','cabinFact '+cls+' '+r.state);
  const head=text('summary','');
  head.append(text('small',label),text('strong',r.value.replace('.',',')));
  if(count&&r.state!=='unknown'){
   const bars=text('span','','steps');bars.setAttribute('aria-hidden','true');
   for(let i=0;i<count;i++)bars.append(text('i','',i<level?'lit':''));
   head.append(bars);
  }
  detail.append(head,text('p',stateExplanation(r)));return detail;
 }
 const strip=text('div','','climateStrip'),fan=row('fan');
 strip.append(fact(row('ac'),'❄ A/C','vent'),fact(fan,'Вентилятор','vent',9,parseInt(fan.value,10)),fact(row('outside_temperature'),'Снаружи'));
 panel.append(text('h2','Климат и сиденья'),strip);
 const modes=text('details','','modes');
 modes.append(text('summary','Режимы климата'));
 stateRows(modes,rows.filter(r=>r.group==='modes'));panel.append(modes);
 const toggle=text('div','','rowSelector'),grid=text('div','','chairs');
 const buttons=['Передний ряд','Задний ряд'].map((label,i)=>{
  const button=text('button',label);button.onclick=()=>{rearSelected=!!i;draw();};
  toggle.append(button);return button;
 });
 function draw(){
  buttons.forEach((button,i)=>button.setAttribute('aria-pressed',String(!!i===rearSelected)));
  grid.replaceChildren();
  const seats=rearSelected?[['rear_left','Слева'],['rear_right','Справа']]:[['driver','Водитель',1],['passenger','Пассажир',4]];
  for(const [zone,name,area] of seats){
   const section=text('section',''),heat=row('seat_heat_'+zone),vent=row('seat_vent_'+zone),massage=row('seat_massage_'+zone);
   const occupancy=row('occupancy_'+zone);
   const badge=text('details','','occupancy '+occupancy.state);
   const summary=text('summary',occupancy.value);
   summary.setAttribute('aria-label',name+' · занятость кресла · '+occupancy.value);
   badge.append(summary,text('p',stateExplanation(occupancy)));
   section.append(text('h3',name),badge);
   if(area)section.append(fact(row('temperature_'+area),'Задано','target'));
   section.append(seatDrawing(heat.level,vent.level,massage.level),
    fact(heat,'Подогрев','heat',3,heat.level),fact(vent,'Вентиляция','vent',3,vent.level),fact(massage,'Массаж','massage'));
   grid.append(section);
  }
 }
 draw();panel.append(toggle,grid);return panel;
}
function metricExplanation(key){if(key==='part.fuel_liters')return SignalGuide.describe({key}).explanation;if(key.includes('lifetime'))return 'Пробег на электричестве и с ДВС за всё время по отдельным счётчикам автомобиля.';const keys={odometer_km:'ID_DRIVE_TOTAL_MILE_VALUE',soc_pct:'soc.soc',ev_range_km:'mileage.dtedisplay',fuel_pct:'fuel_left_percent',fuel_range_km:'fuel_left_dte'};return SignalGuide.describe({key:keys[key]}).explanation;}
function stateExplanation(row){
 if(row.group==='windows')return 'Положение окна или люка на момент снимка. Процент показывает шкалу открытия автомобиля; это не размер щели в сантиметрах.';
 if(row.group==='doors')return 'Положение двери на момент снимка. «Закрыта» не означает, что центральный замок заперт.';
 if(row.group==='seats')return row.explanation||'Выбранный режим сиденья. «Нет данных» не означает «выключено».';
 if(row.group==='tires')return 'Давление в указанном колесе, в барах. Это последнее полученное показание, не проверка исправности шины.';
 if(row.explanation)return row.explanation;
 const key=row.key==='ac'?'ID_AC_ON_SWITCH':row.key==='fan'?'ID_AC_FAN_SPEED_VALUE':row.key==='outside_temperature'?'temperature':'ID_AC_TMP_VALUE';return SignalGuide.describe({key}).explanation;
}
// OVERVIEW_END
// Private history. Only decoded observations become points. Missing values break the series.
const basics=[
 ['soc_pct','Заряд батареи','%','energy'],['fuel_pct','Топливо в баке','%','energy'],
 ['ev_range_km','Запас хода на электричестве','км','energy'],['fuel_range_km','Запас хода на бензине','км','energy'],
 ['odometer_km','Общий пробег','км','drive'],['ev_lifetime_km','Пробег на электричестве','км','drive'],
 ['ice_lifetime_km','Пробег с ДВС','км','drive']
];
const featured=[...basics.map(b=>b[0]),'part.fuel_liters','part.electric_trip','part.fuel_trip','temperature','ID_DRIVE_SPEED_VALUE'];
const summaryKeys=new Set(['soc.soc','fuel_left_percent','mileage.dtedisplay','fuel_left_dte','ID_DRIVE_TOTAL_MILE_VALUE','ID_DRIVE_REEV_TOTAL_MILE_VALUE']);
const amount=new Intl.NumberFormat('ru-RU',{maximumFractionDigits:2});
let trends=[],currentTrend='soc_pct',trendMode='popular',historyLoaded=false,historyBusy=false;
let trendSampled=false,selectedPoint=0,historyAbort=null,bySample=true;
function seriesFor(data){
 const index=new Map();
 function add(id,key,title,group,help,unit,value,label,sample){
  if(!index.has(id))index.set(id,{id,key,title,group,help,unit,points:[],rank:featured.indexOf(key)});
  const series=index.get(id);
  if(series.points.at(-1)?.i===sample.i)return;
  if(!Number.isFinite(value)||series.unit!==unit)series.unit='';
  series.points.push({...sample,value,label});
 }
 const fields=data.fields.map(([source,key,zone,group])=>({source,key,group,status:'ok',...(source==='meter'?{topic:zone}:{area:zone})}));
 data.rows.forEach(([time,sampleId,values,metrics],i)=>{
  const sample={time,sampleId,i};
  for(const [k,title,unit,group]of basics){
   const v=metrics[k];
   if(Number.isFinite(v))add(k,k,title,group,metricExplanation(k),unit,v,amount.format(v)+' '+unit,sample);
  }
  const signals=Object.keys(values).map(n=>({...fields[n],value:values[n]}));
  for(const s of SignalGuide.expand(signals)){
   if(summaryKeys.has(s.key))continue;
   const d=describeReading(s);
   if(!d.known)continue;
   const unit=d.percent!=null?'%':d.unit;
   const value=d.percent??d.liters??(unit?Number(d.text.replace(/[\s\u00a0\u202f]/g,'').replace(',','.')):null);
   const label=d.text+(d.unit?' '+d.unit:'');
   const id=s.readyReading?'drive.ready':JSON.stringify([s.source,s.key,s.area??s.topic??null]);
   const title=s.key==='ENV_OUTSIDE_TEMPERATURE'?d.title+' · датчик кузова':d.title;
   add(id,s.readyReading?'drive.ready':s.key,title,d.group,d.explanation,unit,value,label,sample);
  }
 });
 return [...index.values()].sort((a,b)=>(a.rank<0?999:a.rank)-(b.rank<0?999:b.rank)||a.title.localeCompare(b.title,'ru'));
}
function resetTrends(){
 historyAbort?.abort();chartGeneration++;historyBusy=false;historyLoaded=false;
 trends=[];currentTrend='soc_pct';trendMode='popular';$('trendLayout').hidden=true;
 $('periodStatus').textContent='';$('metricSearch').value='';$('changesOnly').checked=false;$('metricList').replaceChildren();
 $('openPoint').onclick=null;$('chart').onpointermove=$('chart').onclick=null;
}
const local=d=>new Date(d.getTime()-d.getTimezoneOffset()*60000).toISOString().slice(0,10);
function setPeriod(days){
 const now=new Date();$('to').value=local(now);$('from').value=local(new Date(now.getFullYear(),now.getMonth(),now.getDate()-days+1));
 for(const b of $('presets').children)b.setAttribute('aria-pressed',String(+b.dataset.days===days));
 $('customPeriod').open=false;
}
async function history(){
 const start=Date.parse($('from').value+'T00:00:00')/1000,end=Date.parse($('to').value+'T23:59:59.999')/1000;
 if(!Number.isFinite(start+end)||start<0||end<=start||end-start>366*86400)throw Error('Выбери период от одного дня до 366 дней.');
 const device=$('device').value;if(!device)return;
 const ticket=++chartGeneration,token=generation;
 historyAbort?.abort();historyAbort=new AbortController();
 historyBusy=true;historyLoaded=false;$('trendLayout').hidden=true;
 $('periodStatus').textContent='Загружаю показания…';
 try{
  const data=await api('/api/series',{device,start,end},historyAbort.signal);
  if(token!==generation||ticket!==chartGeneration)return;
  trends=seriesFor(data);trendSampled=data.sampled;historyLoaded=true;
  const dates=new Date(start*1000).toLocaleDateString('ru-RU')+' — '+new Date(end*1000).toLocaleDateString('ru-RU');
  $('periodStatus').textContent=dates+' · '+(data.sampled?'Выборка из '+data.rows.length+' снимков, всего '+data.total:'Снимков: '+data.total)+' · Показателей: '+trends.length;
  if(!trends.length){$('periodStatus').textContent+=' · '+(data.total?'Нет расшифрованных значений':'За этот период снимков нет');return;}
  const groups=new Set(trends.filter(t=>t.rank<0).map(t=>t.group));
  const prevGroup=$('metricGroup').value;
  $('metricGroup').replaceChildren(new Option('Все разделы',''),...Object.entries(SignalGuide.groups).filter(([key])=>groups.has(key)).map(([k,t])=>new Option(t,k)));
  if(groups.has(prevGroup))$('metricGroup').value=prevGroup;
  const old=trends.find(t=>t.id===currentTrend);
  if(!old){
   currentTrend=trends[0].id;trendMode=trends[0].rank>=0?'popular':'other';
   $('metricSearch').value='';$('metricGroup').value='';
  }
  $('trendLayout').hidden=false;renderCatalog();drawTrend();
 }catch(e){
  if(ticket!==chartGeneration||token!==generation||e.name==='AbortError')return;
  $('periodStatus').textContent='Загрузка не удалась. Попробуй обновить страницу.';throw e;
 }finally{if(ticket===chartGeneration)historyBusy=false;}
}
function renderCatalog(){
 const query=$('metricSearch').value.trim().toLocaleLowerCase('ru');
 const group=$('metricGroup').value;
 $('metricGroup').hidden=!!query||trendMode==='popular';
 for(const b of $('metricTabs').children)b.setAttribute('aria-pressed',String(!query&&b.dataset.mode===trendMode));
 const list=$('metricList');list.replaceChildren();
 for(const t of trends){
  if($('changesOnly').checked&&!t.points.some(p=>p.label!==t.points[0].label))continue;
  if(query?![t.title,t.key,SignalGuide.groups[t.group]].join(' ').toLocaleLowerCase('ru').includes(query)
       :trendMode==='popular'?t.rank<0:t.rank>=0||group&&t.group!==group)continue;
  const button=text('button','','metricOption');
  button.setAttribute('aria-pressed',String(t.id===currentTrend));
  button.append(text('span',t.title),text('strong',t.points.at(-1).label));
  button.onclick=()=>{
   currentTrend=t.id;
   for(const b of list.querySelectorAll('button'))b.setAttribute('aria-pressed',String(b===button));
   drawTrend();
   if(window.innerWidth<800)$('plot').scrollIntoView({block:'nearest'});
  };
  list.append(button);
 }
 if(!list.childElementCount)list.append(text('p',query?'Совпадений нет. Попробуй другое название.':$('changesOnly').checked?'В разделе нет изменений за период.':'За этот период показаний в разделе нет.','muted'));
}
function drawTrend(keep=false){
 const t=trends.find(x=>x.id===currentTrend);
 if(!t||$('historyView').hidden||$('trendLayout').hidden)return;
 const chart=$('chart'),points=t.points,n=points.length,numeric=!!t.unit;
 const first=points[0],last=points.at(-1),distinct=[...new Set(points.map(p=>p.label))];
 const bounds=points.map(p=>p.value),min=numeric?Math.min(...bounds):0,max=numeric?Math.max(...bounds):distinct.length-1;
 const stats=$('chartStats');stats.replaceChildren();
 function stat(label,v){const item=text('div','');item.append(text('small',label),text('strong',v));stats.append(item);}
 stat('Последнее',last.label);
 if(numeric){
  stat('Минимум',amount.format(min)+' '+t.unit);stat('Максимум',amount.format(max)+' '+t.unit);
 }else{
  stat('Состояний',distinct.length);
  stat('Смен между замерами',points.filter((p,i)=>i&&p.label!==points[i-1].label).length);
 }
 $('metricTitle').textContent=t.title;$('metricHelp').textContent=t.help;
 $('rangeInfo').textContent='Замеров: '+n;
 $('chartHint').textContent=(bySample&&n>1?'Шаг между снимками одинаковый. ':'')+(trendSampled?'Показана выборка. Краткие изменения могут быть пропущены. ':'')+
  (n===1?'За период есть только один замер.':(numeric?min===max:distinct.length===1)?'Во всех показанных замерах значение одинаковое.':
   numeric?'Разрывы линии означают пропуски между замерами.':'Точки показывают состояние в момент опроса. Точное время переключения неизвестно.');
 chart.replaceChildren();chart.setAttribute('aria-label',t.title+' · '+last.label);
 const width=Math.max(250,Math.round(chart.getBoundingClientRect().width));
 const steps=!numeric||min===max?0:Math.min(4,Math.max(1,Math.round((max-min)*100)));
 const ticks=Array.from({length:steps+1},(_,i)=>steps?min+(max-min)*i/steps:min);
 const short=v=>v.length>18?v.slice(0,17)+'…':v;
 const labels=numeric?[]:distinct.map(short);
 const margin=numeric?Math.max(39,Math.max(...ticks.map(v=>amount.format(v).length))*8+17):Math.min(width*.43,Math.max(...labels.map(s=>s.length))*7+20);
 const end=width-13,top=24,bottom=numeric?206:Math.max(156,top+Math.max(1,distinct.length-1)*34);
 chart.setAttribute('viewBox','0 0 '+width+' '+(bottom+44));
 const position=p=>bySample?p.i:p.time;
 const span=position(last)-position(first);
 const x=p=>span?margin+(position(p)-position(first))/span*(end-margin):(margin+end)/2;
 const y=v=>max===min?(top+bottom)/2:bottom-(v-min)/(max-min)*(bottom-top);
 const yOf=p=>y(numeric?p.value:distinct.indexOf(p.label));
 function tick(v,label){
  const line=svg('line',{x1:margin,y1:y(v),x2:end,y2:y(v)});
  const txt=svg('text',{x:margin-9,y:y(v)+4,'text-anchor':'end'},label);
  chart.append(line,txt);
  if(txt.getComputedTextLength()>margin-10){
   const full=label;while(label.length>1&&txt.getComputedTextLength()>margin-10){label=label.slice(0,-1);txt.textContent=label+'…';}
   txt.append(svg('title',{},full));
  }
 }
 if(numeric){
  for(const v of ticks)tick(v,amount.format(v));
 }else labels.forEach((s,i)=>tick(i,s));
 const clock=t=>new Date(t*1000).toLocaleString('ru-RU',{day:'2-digit',month:'2-digit',hour:'2-digit',minute:'2-digit'});
 chart.append(svg('text',{x:0,y:bottom+32},clock(first.time)));
 if(first.time!==last.time)chart.append(svg('text',{x:width,y:bottom+32,'text-anchor':'end'},clock(last.time)));
 let path='',prev=null;
 for(const p of points){
  const join=prev&&p.i===prev.i+1&&p.time-prev.time<=Math.max(600,interval*2);
  path+=join?(numeric?'L'+x(p)+' '+yOf(p):'H'+x(p)+'V'+yOf(p)):'M'+x(p)+' '+yOf(p);
  prev=p;
 }
 chart.append(svg('path',{d:path}));
 for(const p of points){
  const dot=svg('circle',{cx:x(p),cy:yOf(p),r:n>200?2:3.2});
  dot.append(svg('title',{},date(p.time)+' · '+p.label));chart.append(dot);
 }
 const guide=svg('line',{class:'pointGuide',y1:top-8,y2:bottom+8}),marker=svg('circle',{class:'marker',r:6});
 chart.append(guide,marker);
 function select(i){
  selectedPoint=Math.max(0,Math.min(n-1,i));
  const p=points[selectedPoint];
  guide.setAttribute('x1',x(p));guide.setAttribute('x2',x(p));
  marker.setAttribute('cx',x(p));marker.setAttribute('cy',yOf(p));
  $('chartPoint').replaceChildren(text('strong',p.label),text('small',date(p.time)));
  $('previousPoint').disabled=!selectedPoint;$('nextPoint').disabled=selectedPoint===n-1;
  $('openPoint').onclick=()=>guard(async()=>{show('readings');$('readingsView').scrollIntoView();await loadReadings(p.sampleId,generation);});
 }
 select(keep?selectedPoint:n-1);
 $('previousPoint').onclick=()=>select(selectedPoint-1);$('nextPoint').onclick=()=>select(selectedPoint+1);
 // Click or tap to choose a snapshot without losing it when moving to the open button.
 chart.onpointermove=null;
 chart.onclick=e=>{
  if(e.type==='pointermove'&&e.pointerType==='touch')return;
  const px=new DOMPoint(e.clientX,e.clientY).matrixTransform(chart.getScreenCTM().inverse()).x;
  select(points.reduce((a,p,i)=>Math.abs(x(p)-px)<Math.abs(x(points[a])-px)?i:a,0));
 };
}
for(const b of $('metricTabs').children)b.onclick=()=>{trendMode=b.dataset.mode;$('metricSearch').value='';$('metricGroup').value='';renderCatalog();};
$('changesOnly').onchange=renderCatalog;
for(const button of $('chartScale').children)button.onclick=()=>{
 bySample=button.dataset.scale==='sample';
 for(const b of $('chartScale').children)b.setAttribute('aria-pressed',String(button===b));
 drawTrend(true);
};
$('metricSearch').oninput=renderCatalog;$('metricGroup').onchange=renderCatalog;
for(const b of $('presets').children)b.onclick=()=>{setPeriod(+b.dataset.days);guard(history);};
$('history').onclick=()=>{for(const b of $('presets').children)b.setAttribute('aria-pressed','false');guard(history);};
let resizeTimer;
window.addEventListener('resize',()=>{clearTimeout(resizeTimer);resizeTimer=setTimeout(()=>drawTrend(true),120);});
// Calendar reports read all samples for the period, independent of chart selection.
const utcDay=()=>new Date().toISOString().slice(0,10);
const tripTime=(time,withDay=true)=>new Date(time*1000).toLocaleString('ru-RU',{
 ...(withDay?{day:'2-digit',month:'short'}:{}),hour:'2-digit',minute:'2-digit'});
const tripDateLabel=iso=>iso.split('-').reverse().join('.');
const kmText=n=>n==null?'—':fmt(n)+' км';
let tripPeriod='week',tripKind='trips',tripReport=null,tripTicket=0,tripRequest=null,tripLimit=15;
let routeGeneration=0,routeRequests=new Set();
$('tripDate').value=$('tripDate').max=utcDay();
function resetTrips(){
 tripTicket++;tripRequest?.abort();tripRequest=null;tripReport=null;
 routeGeneration++;for(const request of routeRequests)request.abort();routeRequests.clear();
 $('tripSummary').replaceChildren();$('journeyList').replaceChildren();
 $('tripPeriodLabel').textContent='';$('tripFeed').hidden=$('costBox').hidden=true;
 $('tripPrev').disabled=$('tripNext').disabled=true;
}
async function loadTrips(){
 const device=$('device').value,day=$('tripDate').value;
 if(!device)return;
 if(!day||day>utcDay()||day<'2000-01-01')throw Error('Выбери дату не позднее сегодняшней.');
 resetTrips();const ticket=tripTicket;
 tripRequest=new AbortController();$('tripPeriodLabel').textContent='Считаю пробег…';
 try{
  const d=await api('/api/trips',{device,day,period:tripPeriod},tripRequest.signal);
  if(ticket!==tripTicket)return;
  tripReport=d;tripLimit=15;
  const gpsTrips=d.trips.filter(t=>t.gps_only).length;
  $('tripPrev').disabled=d.previous<'2000-01-01';$('tripNext').disabled=d.following>utcDay();
  $('tripPeriodLabel').textContent=tripDateLabel(d.start)+(d.end===d.start?'':' — '+tripDateLabel(d.end))+' · UTC · Снимков: '+d.count+(gpsTrips?' · GPS-маршрутов: '+gpsTrips:'');
  if(!d.count&&!d.trips.length){
   $('tripSummary').append(text('p',d.stationary_energy_sessions?.length?'Обычных снимков и GPS-маршрутов за этот период нет. Ниже показаны отдельные замеры энергии.':'За этот период снимков и GPS-маршрутов нет. Выбери другую дату.','muted'));
   renderStationaryEnergy(d,$('tripSummary'));
   return;
  }
  renderTripSummary(d);$('tripFeed').hidden=false;$('costBox').hidden=!d.trips.some(t=>!t.gps_only);
  renderJourneys();renderCost();
 }catch(e){
  if(ticket!==tripTicket||e.name==='AbortError')return;
  $('tripPeriodLabel').textContent='Не удалось загрузить поездки.';throw e;
 }finally{if(ticket===tripTicket)tripRequest=null;}
}
function splitBar(t){
 const div=text('div','','splitMileage');
 if(t.ev==null||t.ice==null||!(t.ev+t.ice>0)){
  div.append(text('span',t.km===0?'Пробег не изменился':'Недостаточно данных для разделения пробега','muted'));return div;
 }
 const pct=Math.round(t.ev/(t.ev+t.ice)*1000)/10;
 const strip=svg('svg',{viewBox:'0 0 100 6',preserveAspectRatio:'none','aria-hidden':'true'});
 strip.append(svg('rect',{x:0,y:0,width:100,height:6,fill:'#a5b9ff'}),svg('rect',{x:0,y:0,width:pct,height:6,fill:'#d6fa84'}));
 const legend=text('div','','splitLegend');
 for(const [title,km,share] of [['Электро',t.ev,pct],['ДВС',t.ice,100-pct]]){
  const item=text('div','');item.append(text('span',title+' · '+fmt(share)+' %'),text('strong',kmText(km)));legend.append(item);
 }
 div.append(legend,strip);return div;
}
function duration(seconds){
 const mins=Math.round(seconds/60);
 return mins<1?'< 1 мин':(mins>=60?Math.floor(mins/60)+' ч ':'')+(mins%60?mins%60+' мин':'');
}
function renderTripSummary(d){
 const root=$('tripSummary'),t=d.total;
 const hero=text('div','','tripHero'),odo=text('div','','tripOdo');
 odo.append(text('small','Пробег по одометру'),text('strong',kmText(t.km)));
 hero.append(odo,splitBar(t));root.append(hero);
 if(t.km==null)root.append(text('p',d.broken?'Показания одометра расходятся. Итог за период не рассчитан.':'Нужны хотя бы два снимка с показанием одометра.','note'));
 else{
  const stats=text('div','','journeyStats');
  const hours=d.trips.reduce((v,t)=>v+t.end-t.start,0);
  for(const [title,v] of [['Поездок',d.trips.length],['В поездках',kmText(Math.max(0,t.km-t.unassigned))],['Между поездками',kmText(t.unassigned)],['Наблюдаемое время',hours?duration(hours):'—']]){
   const cell=text('div','');cell.append(text('small',title),text('strong',v));stats.append(cell);
  }
  root.append(stats);
  const complete=d.trips.filter(x=>x.fuel_delta!=null&&x.energy_delta!=null);
  if(complete.length){
   const sum=k=>complete.reduce((n,x)=>n+Math.round(x[k]*10),0)/10;
   const total=text('div','','usageTotal');
   total.append(text('span','По счётчикам · '+complete.length+' из '+d.trips.length+' поездок'),
     text('strong','Бензин '+fmt(sum('fuel_delta'))+' л'),text('strong','Баланс энергии '+fmt(sum('energy_delta'))+' кВт⋅ч'));
   root.append(total);
  }
  root.append(text('p','Данные с '+tripTime(d.first)+' по '+tripTime(d.last)+(t.unassigned>0?'. Часть пути прошла без наблюдения.':'.'),'muted'));
 }
 renderStationaryEnergy(d,root);
}
function renderStationaryEnergy(d,root){
 const sessions=d.stationary_energy_sessions||[];
 if(!sessions.length)return;
 const section=text('section','','stationaryEnergy');
 section.append(text('h2','Прогрев и стоянка'),text('p','Энергия по отдельным замерам после запуска и при стоянке в P.','muted'));
 const totals=text('div','','stationaryTotals');
 for(const [label,value,cls] of [['Всего',d.stationary_energy_kwh,'energyTotal'],['На оборудование',d.stationary_aux_kwh,'auxTotal']]){
  const item=text('div','',cls);item.append(text('small',label),text('strong',fmt(value)+' кВт⋅ч'));totals.append(item);
 }
 section.append(totals,text('p','Замеры сохраняются раз в минуту. После выключения мультимедиа последний интервал может не попасть в историю.','note'));
 const list=text('div','','stationaryList');
 for(const s of sessions){
  const row=text('div','','stationaryRow'),left=text('div',''),right=text('div','');
  left.append(text('strong',tripTime(s.start)),text('small','Наблюдалось: '+duration(s.observed_seconds)+(s.end?' · до '+tripTime(s.end):'')));
  right.append(text('strong',fmt(s.energy_kwh)+' кВт⋅ч'),text('small','оборудование: '+fmt(s.aux_kwh)+' кВт⋅ч'));
  row.append(left,right);list.append(row);
 }
 section.append(list);root.append(section);
}
function showTripSample(id,filter='decoded'){
 const b=text('button','Открыть снимок ↗','secondary');
 b.onclick=()=>guard(async()=>{
  $('readingSearch').value='';$('readingFilter').value=filter;
  show('readings');$('readingsView').scrollIntoView();
  await loadReadings(id,generation);
 });return b;
}
function journeyCard(t){
 const detail=text('details','','journey'),line=text('summary','');
 const when=text('div','');
 const sameDay=Math.floor(t.start/86400)===Math.floor(t.end/86400);
 when.append(text('strong',tripTime(t.start)+' — '+tripTime(t.end,!sameDay)),text('small',t.gps_only?'GPS-точек: '+t.count+' · Показания автомобиля не получены':'≈ '+duration(t.end-t.start)+' · Замеров: '+t.count+(t.parked?' · Парковка':'')));
 const share=text('div','','tripMini');
 if(t.gps_only)share.append(text('span','Только GPS'));
 else if(t.ev!=null&&t.ice!=null)share.append(text('span','Электро '+kmText(t.ev)),text('span','ДВС '+kmText(t.ice)));
 line.append(when,share,text('strong',t.gps_only?'GPS-маршрут':kmText(t.km),'distance'));detail.append(line);
 const params=text('div','','journeyStats');
 if(t.gps_only){
  for(const [title,value] of [['Источник','GPS-маршрут'],['Пробег и расход','Нет показаний автомобиля']]){
   const cell=text('div','');cell.append(text('small',title),text('strong',value));params.append(cell);
  }
 }else{
  const levels=a=>a.map(n=>n==null?'—':fmt(n)+' %').join(' → ');
  for(const [title,value]of [['Заряд',levels(t.soc)],['Бак',levels(t.fuel)],['Бензин на 100 км',t.liters==null?'—':fmt(t.liters)+' л'],['Энергия на 100 км',t.kwh==null?'—':fmt(t.kwh)+' кВт⋅ч']]){
   const cell=text('div','');cell.append(text('small',title),text('strong',value));params.append(cell);
  }
 }
 const route=text('section','','tripRoute');route.hidden=true;
 detail.addEventListener('toggle',()=>{
  if(detail.open&&!route.dataset.loaded){route.dataset.loaded='true';loadTripRoute(route,t);}
 });
 detail.append(params);
 if(t.fuel_delta!=null||t.energy_delta!=null){
  const grid=text('div','','usageGrid');
  function item(label,value,unit,hint){
   const cell=text('div','');cell.append(text('small',label),text('strong',fmt(value)+' '+unit));
   if(hint)cell.append(text('small',hint));grid.append(cell);
  }
  if(t.fuel_delta!=null)item('Бензин за участок',t.fuel_delta,'л',t.liters==null?'':'По среднему расходу ≈ '+fmt(t.liters*t.km/100)+' л');
  if(t.energy_delta!=null)item('Баланс электроэнергии',t.energy_delta,'кВт⋅ч',
   'Привод '+fmt(t.drive_kwh)+' · Оборудование '+fmt(t.aux_kwh)+' кВт⋅ч');
  detail.append(grid);
 }
 detail.append(route);
 if(!t.gps_only){
  const footer=text('div','','tripActions');
  const start=showTripSample(t.first_id),end=showTripSample(t.last_id);
  start.textContent='Первый снимок ↗';end.textContent='Последний снимок ↗';footer.append(start,end);
  detail.append(footer);
 }
 return detail;
}
async function loadTripRoute(root,trip){
 const token=routeGeneration,controller=new AbortController();routeRequests.add(controller);
 root.hidden=false;root.replaceChildren(text('p','Загружаю GPS-точки поездки…','muted'));
 try{
  const data=await api('/api/route',{device:$('device').value,start:trip.start,end:trip.end,points:400},controller.signal);
  if(token!==routeGeneration||controller.signal.aborted)return;
  renderTripRoute(root,data.points||[]);
 }catch(error){
  if(token!==routeGeneration||error.name==='AbortError')return;
  root.replaceChildren(text('p','Не удалось загрузить маршрут. Попробуй обновить страницу.','note'));
 }finally{routeRequests.delete(controller);}
}
function routePoints(points){
 return points.filter(p=>Number.isFinite(p.latitude)&&Number.isFinite(p.longitude)).filter((p,i,a)=>!i||p.latitude!==a[i-1].latitude||p.longitude!==a[i-1].longitude);
}
function renderTripRoute(root,rawPoints){
 const points=routePoints(rawPoints);
 if(points.length<2){root.replaceChildren(text('p','Для этой поездки недостаточно GPS-точек.','muted'));return;}
 const route=points.map(p=>[p.longitude,p.latitude]);
 const latitudes=points.map(p=>p.latitude),longitudes=points.map(p=>p.longitude);
 const minLat=Math.min(...latitudes),maxLat=Math.max(...latitudes),minLon=Math.min(...longitudes),maxLon=Math.max(...longitudes);
 const samePlace=Math.abs(maxLat-minLat)<.00002&&Math.abs(maxLon-minLon)<.00002;
 const location=samePlace?{center:route[0],zoom:16}:{bounds:[[minLon,minLat],[maxLon,maxLat]]};
 const legend=text('div','','routeLegend');
 legend.append(text('span','Старт · '+tripTime(points[0].time),'routeLegendStart'),text('span','Финиш · '+tripTime(points.at(-1).time),'routeLegendEnd'),text('span','GPS-точек: '+points.length));
 const map=text('div','','routeMap');
 root.replaceChildren(text('h3','Маршрут по GPS'),map,legend);
 renderYandexMap(map,{location,route,markers:[
  {coordinates:route[0],kind:'start',label:'Старт · '+date(points[0].time)},
  {coordinates:route.at(-1),kind:'finish',label:'Финиш · '+date(points.at(-1).time)}
 ]});
}
function fillCard(f){
 const charge=f.kind==='charge',delta=Math.max(0,f.after-f.before),estimate=charge?delta*28.39/100:delta*60.8/100;
 const item=text('div','','fillRow'),label=text('div','');
 label.append(text('strong',charge?'Возможная зарядка':'Возможная заправка'),text('small',tripTime(f.start)+' — '+tripTime(f.end)+' · ≈ '+duration(f.end-f.start)));
 const value=text('div','','fillAmount');
 value.append(text('strong','+'+fmt(delta)+' %','distance'),text('small','≈ '+fmt(estimate)+' '+(charge?'кВт⋅ч в батарею':'л в бак')));
 item.append(label,value,showTripSample(f.sample_id));return item;
}
function renderFillsSummary(items,list){
 const charges=items.filter(f=>f.kind==='charge'),fuels=items.filter(f=>f.kind!=='charge');
 const total=(rows,capacity)=>rows.reduce((sum,f)=>sum+Math.max(0,f.after-f.before)*capacity/100,0);
 const summary=text('div','','fillsSummary');
 for(const [label,rows,value,cls] of [['Заряжено в батарею',charges,total(charges,28.39),'chargeFill'],['Заправлено',fuels,total(fuels,60.8),'fuelFill']]){
  const cell=text('div','',cls);cell.append(text('small',label+' · '+rows.length),text('strong',rows.length?'≈ '+fmt(value)+' '+(cls==='chargeFill'?'кВт⋅ч':'л'):'—'));summary.append(cell);
 }
 list.append(summary);
}
function renderJourneys(){
 if(!tripReport)return;
 const items=tripReport[tripKind],list=$('journeyList'),fills=tripKind==='fills';
 list.replaceChildren();$('fillHint').hidden=!fills;
 $('tripCount').textContent='За период: '+items.length;
 if(fills)renderFillsSummary(items,list);
 for(const t of items.slice(0,tripLimit))list.append(fills?fillCard(t):journeyCard(t));
 if(!items.length)list.append(text('p',fills?'В полученных снимках нет заметного пополнения заряда или топлива.':'Не удалось выделить поездку по изменению одометра.','muted'));
 $('moreTrips').hidden=items.length<=tripLimit;
}
function renderCost(){
 if(!tripReport)return;
 const price=id=>{const s=$(id).value.trim().replace(',','.');return /^\d{1,6}(\.\d{1,4})?$/.test(s)?Number(s):null;};
 const gas=price('fuelPrice'),electric=price('powerPrice'),out=$('costResult');
 if(gas==null||electric==null){out.textContent='Укажи обе цены. Для бесплатной зарядки введи 0.';return;}
 const used=tripReport.trips.filter(t=>t.liters!=null&&t.kwh!=null&&t.kwh>=0);
 const distance=used.reduce((s,t)=>s+t.km,0);
 if(!distance){out.textContent='Нет поездок с полными данными о расходе.';return;}
 const sum=used.reduce((s,t)=>s+(gas*t.liters+electric*t.kwh)*t.km/100,0);
 out.textContent='≈ '+fmt(sum)+' ₽ · '+fmt(sum/distance)+' ₽/км · Учтено '+used.length+' из '+tripReport.trips.length+' поездок ('+kmText(distance)+').';
}
for(const id of ['fuelPrice','powerPrice'])$(id).oninput=renderCost;
for(const b of $('tripPeriod').children)b.onclick=()=>{
 tripPeriod=b.dataset.period;
 for(const el of $('tripPeriod').children)el.setAttribute('aria-pressed',String(el===b));
 guard(loadTrips);
};
for(const b of $('tripKinds').children)b.onclick=()=>{
 tripKind=b.dataset.kind;tripLimit=15;
 for(const el of $('tripKinds').children)el.setAttribute('aria-pressed',String(el===b));
 renderJourneys();
};
$('moreTrips').onclick=()=>{tripLimit+=15;renderJourneys();};
function chooseTripDate(day){$('tripDate').value=day;guard(loadTrips);}
$('tripNow').onclick=()=>chooseTripDate(utcDay());
$('tripDate').onchange=()=>guard(loadTrips);
$('tripPrev').onclick=()=>chooseTripDate(tripReport.previous);
$('tripNext').onclick=()=>chooseTripDate(tripReport.following);
async function events(reset=false){const token=generation;if(reset){before=null;$('events').replaceChildren();}const rows=await api('/api/events',params(before?{before,limit:10}:{limit:10}));if(token!==generation)return;const labels={vehicle_on:'Включение',vehicle_off:'Выключение',periodic:'Автообновление',resume:'Запуск приложения',parked:'Перевод в P'};for(const r of rows){const e=text('div','','event'),v=text('div',labels[r.kind]||r.kind);v.append(text('small','Событие '+date(r.observed)+' · принято '+date(r.received)));e.append(v);if(r.sample_id){const b=text('button','Показания и пояснения','secondary');b.onclick=()=>guard(async()=>{show('readings');$('readingsView').scrollIntoView();await loadReadings(r.sample_id,token);});e.append(b);}$('events').append(e);}before=rows.at(-1)?.id;$('more').hidden=rows.length<10;}
async function refresh(){resetTrips();$('observations').replaceChildren();generation++;historyAbort?.abort();chartGeneration++;historyBusy=false;historyLoaded=false;$('refresh').disabled=true;try{const selected=$('device').value,[devices]=await Promise.all([api('/api/devices'),loadBook()]);$('device').replaceChildren(...devices.map(d=>{const o=text('option',d);o.value=d;return o;}));$('picker').hidden=devices.length<2;if(devices.includes(selected))$('device').value=selected;if(!devices.length||!devices.includes(selected))clearView();if(!devices.length){$('status').textContent='Ожидаем первое сообщение автомобиля';$('more').hidden=true;return;}await latest();await Promise.all([$('tripsView').hidden||tripRequest?null:loadTrips(),$('historyView').hidden||historyBusy?null:history(),events(true),diagnostics(true),$('startupView').hidden?null:observations()]);}finally{$('refresh').disabled=false;}}

async function loadReadings(id,token){const ticket=++readingGeneration,device=$('device').value;readingSignals=[];$('rawPanel').hidden=true;$('readings').replaceChildren();$('readingsTime').textContent='Загрузка снимка…';const s=await api('/api/samples/'+encodeURIComponent(id),{device});if(token!==generation||ticket!==readingGeneration||device!==$('device').value)return s;readingSignals=SignalGuide.expand(s.signals||[]);$('readingsTime').textContent='Снимок: '+new Date(s.captured_at).toLocaleString('ru-RU');$('raw').textContent=JSON.stringify(s,null,2);$('rawPanel').hidden=false;$('rawPanel').open=false;renderReadings();return s;}
function renderReadings(){const query=$('readingSearch').value.toLowerCase(),filter=$('readingFilter').value;const rows=readingSignals.map(s=>({s,d:describeReading(s)})).filter(({s,d})=>(filter==='all'||filter==='decoded'&&d.known||filter==='unknown'&&!d.known&&d.quality!=='packet')&&[d.title,d.explanation,d.text,s.key].join(' ').toLowerCase().includes(query));$('readingCount').textContent=rows.length+' из '+readingSignals.length;$('readings').replaceChildren();for(const [group,label]of Object.entries(SignalGuide.groups)){const items=rows.filter(({d})=>d.group===group);if(!items.length)continue;const section=text('section','','readingGroup');section.append(text('h3',label));for(const {s,d}of items){const card=text('details','','readingCard'),summary=text('summary');summary.append(text('span',d.title),text('strong',d.text+(d.unit?' '+d.unit:''),d.known?'decoded':'muted'));card.append(summary,text('h4','Что это значит'),text('p',d.explanation));if(!d.known)card.append(text('p',d.reason,'note'));const raw=text('details','','sourceDetail');raw.append(text('summary','Исходное поле и значение'),text('pre',JSON.stringify({поле:s.key,источник:s.source,зона:s.area,тема:s.topic,значение:s.value,статус:s.status,исходный_массив:s.origin},null,2)));card.append(raw);section.append(card);}$('readings').append(section);}if(!rows.length)$('readings').append(text('p','Нет подходящих показаний. Попробуй «Все полученные поля» или измени поиск.','muted'));}
$('readingSearch').oninput=renderReadings;$('readingFilter').onchange=renderReadings;

$('refresh').onclick=()=>guard(refresh);$('device').onchange=()=>{clearView();guard(refresh)};$('more').onclick=()=>guard(()=>events());setPeriod(7);
guard(refresh);
const tabs=['telemetry','trips','history','readings','startup'];
function show(name){
 for(const tab of tabs){
  $(tab+'View').hidden=tab!==name;
  $(tab+'Tab').setAttribute('aria-pressed',String(tab===name));
 }
 if(name==='startup')guard(observations);
 if(name==='trips'&&!tripReport&&!tripRequest)guard(loadTrips);
 if(name==='history'){
  if(!historyLoaded&&!historyBusy)guard(history);
  else if(historyLoaded)drawTrend(true);
 }
 $('status').hidden=name!=='telemetry'&&name!=='startup';
}
for(const tab of tabs)$(tab+'Tab').onclick=()=>show(tab);
// Keep diagnostic history separate from the most recent instrument panel.
let observationTicket=0;
async function observations(){
 const device=$('device').value, ticket=++observationTicket, token=generation, panel=$('observations');
 if(!device)return;
 panel.replaceChildren(text('p','Проверяю историю кодов…','muted'));
 const data=await api('/api/observations',{device});
 if(ticket!==observationTicket||token!==generation||device!==$('device').value)return;
 const entries=[];
 for(const c of data.codes){
  const warning=c.key==='warn.warningidx';
  const d=describeReading({source:'meter',key:c.key,topic:c.topic,value:c.value,status:'ok'});
  if(warning&&d.known)continue;
  const title=c.index==null?d.title:c.key==='ID_ENERGY_BCU_STATUS'?'Подогрев тяговой батареи':
   (c.key==='ID_DRIVE_ENGINE_RUN_STATUS'?'Силовая установка':'Шасси')+' · поле '+c.index;
  entries.push({...c,title});
 }
 const head=text('div','','lampHead');
 head.append(text('h2','Коды без расшифровки'),text('span','Снимков · '+data.count,'lampCount'));
 panel.replaceChildren(head,text('p',data.count?'Различных кодов · '+entries.length:'Снимков пока нет.','muted'));
 if(data.overflow)panel.append(text('p','Достигнут лимит разных кодов. Список может быть неполным.','note'));
 if(entries.length)panel.append(text('p','Здесь собраны сообщения за всё время. Код мог появиться лишь однажды и уже исчезнуть.','muted'));
 const open=(point,label)=>{
  const b=showTripSample(point[1],'all');b.textContent=label;return b;
 };
 for(const e of entries){
  const item=text('div','','observedCode'),name=text('div',''),links=text('div','','tripActions');
  const when=e.count>1?date(e.first[0])+' — '+date(e.last[0]):date(e.first[0]);
  name.append(text('strong',e.title+' · '+e.value),text('small',when+' · Снимков: '+e.count));
  links.append(open(e.first,e.count>1?'Первый снимок':'Открыть снимок'));
  if(e.count>1)links.append(open(e.last,'Последний снимок'));
  item.append(name,links);panel.append(item);
 }
 if(data.fields.length){
  const detail=text('details','','trendHelp'),grid=text('div','','observedGrid');
  detail.append(text('summary','Данные двигателя и шасси · '+data.fields.length+' полей'),
    text('p','Показаны исходные значения. Для двух непрерывных полей указан диапазон, для остальных — сколько раз встретился каждый код. Нумерация с нуля. Единицы измерения пока не установлены.'));
  for(const [key,title] of [['ID_DRIVE_ENGINE_RUN_STATUS','Силовая установка'],['ID_OTHER_TANK_TURN_SWITCH','Шасси']]){
   const group=text('div','');group.append(text('h3',title));
   for(const f of data.fields.filter(f=>f.key===key).sort((a,b)=>a.index-b.index)){
    const line=text('div','','observedField'),values=Object.entries(f.values);
    const label=values.length?values.map(([v,n])=>v+' × '+n).join('  ·  '):f.low+'…'+f.high+' · '+f.count+' зам.';
    line.append(text('small','Поле '+f.index),text('span',label));group.append(line);
   }
   const facts=data.comparisons||{};
   const note=(k,label)=>{
    const pair=facts[k];
    if(pair?.[1])group.append(text('p',label+' — '+pair[0]+' из '+pair[1]+'.','observedFact'));
   };
   if(key==='ID_DRIVE_ENGINE_RUN_STATUS'){
    for(const mode of [2,0,1])note('ice'+mode,'Поле 2, код '+mode+' · пробег на ДВС вырос с предыдущего снимка');
   }else{
    note('same','Поля 1–4 · все четыре кода совпали');
    note('slow','Поле 0, код 1 · скорость до 3 км/ч');
    for(const i of [7,11])note('lights'+i,'Поле '+i+', код 1 · горели стоп-сигналы');
   }
   grid.append(group);
  }
  detail.append(grid,text('p','Сравниваются только доступные пары показаний. Для пробега берутся соседние снимки с интервалом до 20 минут. По совпадениям нельзя определить, работал ли двигатель в момент опроса или была ли нажата педаль тормоза.'));panel.append(detail);
 }
}

if(location.hash==='#trips')show('trips');
if(location.hash==='#diagnostics')show('startup');
$('latestReadings').onclick=()=>latestId&&guard(()=>loadReadings(latestId,generation));
$('backHistory').onclick=()=>{show('history');$('events').scrollIntoView();};
async function diagnostics(reset=false){
 const token=generation,ticket=++diagnosticGeneration;
 if(reset){diagnosticBefore=null;$('startupReports').replaceChildren();$('moreDiagnostics').hidden=true;}
 const data=await api('/api/diagnostics',params(diagnosticBefore?{before:diagnosticBefore}:{}));
 if(token!==generation||ticket!==diagnosticGeneration)return;
 if(reset&&!data.reports.length)$('startupReports').append(text('p','Отчёты ещё не поступали. Нужна версия приложения с диагностикой запуска и успешная отправка после двух минут работы.','panel'));
 for(const row of data.reports){const block=text('details','','panel startupReport');block.append(text('summary','Проверка '+new Date(row.report.checked_at).toLocaleString('ru-RU')));const body=text('div');body.innerHTML=StartupGuide.render(row.report);block.append(body);if(reset&&row===data.reports[0])block.open=true;$('startupReports').append(block);}
 diagnosticBefore=data.next_before;$('moreDiagnostics').hidden=!diagnosticBefore;
}
$('moreDiagnostics').onclick=()=>guard(()=>diagnostics());

function clearView(){
 resetTrends();
 latestId=null;readingSignals=[];$('latestReadings').disabled=true;
 for(const id of ['status','snapshotFlags','lampPanel','cards','summary','vehicleStates','chart','chartPoint','chartHint','rangeInfo','events','readings','readingsTime','readingCount','raw','startupReports'])$(id)?.replaceChildren();
 for(const id of ['rawPanel','more','moreDiagnostics'])$(id).hidden=true;
 renderPosition(null);
}
