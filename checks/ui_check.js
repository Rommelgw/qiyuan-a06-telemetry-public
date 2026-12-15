const fs=require('fs'),vm=require('vm'),assert=require('assert');
const html=fs.readFileSync(require('path').join(__dirname,'../assets/dashboard.html'),'utf8');
const nodes=new Map();
const node=()=>({innerHTML:'',textContent:'',style:{},hidden:false,children:[],
 append(...items){this.children.push(...items)},replaceChildren(...items){this.children=items},setAttribute(){}});
const allText=n=>[n.textContent,...n.children.map(allText)].join(' ');
const element=id=>{if(!nodes.has(id))nodes.set(id,node());return nodes.get(id)};
const context=vm.createContext({document:{createElement:node,createElementNS:node,getElementById:element,querySelectorAll:()=>[]},window:{scrollTo:()=>{}},Intl,Date});
vm.runInContext(Array.from(html.matchAll(/<script>([\s\S]*?)<\/script>/g),m=>m[1]).join('\n'),context);
for(const k of ['setBusy','applySnapshot','showError','setProgress'])context[k]=context.window[k];
const run=s=>vm.runInContext(s,context);
function apply(signals){run(`applySnapshot(${JSON.stringify({status:'complete',completed_at:'2024-01-01T12:00:00Z',signals})})`)}
const prop=(key,value,area=0)=>({source:'property',key,status:'ok',value,group:'energy',area});
const seatData=[prop('ID_SEAT_PERSON_DETECTION',0,1),prop('ID_SEAT_PERSON_DETECTION',1,4),
 prop('ID_SEAT_PERSON_DETECTION',1,16),prop('ID_SEAT_PERSON_DETECTION',255,64)];
apply(seatData);
const occupancyText=()=>run("cabinPanel(overviewRows(current.signals)).children.at(-1).children.map(s=>s.children[1].children[0].textContent).join('|')");
assert.equal(occupancyText(),'Занято|Свободно');
run('rearSelected=true');
assert.equal(occupancyText(),'Свободно|Нет данных');
run('rearSelected=false');
apply([]);
assert.equal(occupancyText(),'Нет данных|Нет данных');
const meter=(key,value,topic='0x8001')=>({source:'meter',topic,key,status:'ok',value,group:'energy'});
apply([prop('ID_DRIVE_TOTAL_MILE_VALUE',26000),meter('soc.soc',60),meter('fuel_left_percent',72),meter('mileage.dtedisplay',100),meter('fuel_left_dte',750)]);
assert(run(`display(get('ID_DRIVE_TOTAL_MILE_VALUE'))`).replace(/\s/g,'')==='2600');
assert.equal(element('cards').children.length,3);
assert(allText(element('cards')).includes('72 %'));
assert.equal(run('lifetime(0).text'),'—');
apply([prop('ID_DRIVE_TOTAL_MILE_VALUE',26000),prop('ID_DRIVE_REEV_TOTAL_MILE_VALUE',[10000,16000])]);
assert.equal(run('lifetime(1).text').replace(/\s/g,''),'1600');
assert(run(`lifetime(0).note.includes('за всё время')`));
for(const v of [[0,0],[-1,10000],[4294967295,10000],[30000,10000],[4],['1000',2000],null]){
 apply([prop('ID_DRIVE_TOTAL_MILE_VALUE',26000),prop('ID_DRIVE_REEV_TOTAL_MILE_VALUE',v)]);assert.equal(run('lifetime(0).text'),'—');
}
apply([meter('soc.soc',99,'0x9999'),meter('soc.soc',51)]);assert.equal(run(`display(get('soc.soc'))`),'51');
apply([meter('soc.soc',255)]);assert.equal(run(`display(get('soc.soc'))`),'—');
apply([meter('soc.soc',0)]);assert.equal(run(`display(get('soc.soc'))`),'0');
assert.equal(run(`decode(${JSON.stringify(prop('ID_AC_TMP_VALUE',17,1))}).text`),'26');
assert.equal(run(`decode(${JSON.stringify(prop('ID_AC_TMP_VALUE',255,1))}).text`),'—');
assert.equal(run(`decode(${JSON.stringify(prop('ID_AC_TMP_VALUE',0,1))}).text`),'Минимум');
assert.equal(run(`decode(${JSON.stringify(prop('ID_DOOR_OPEN_STATUS',1,4))}).text`),'Открыта');
assert.equal(run(`decode(${JSON.stringify(prop('ID_DOOR_OPEN_STATUS',2,4))}).text`),'Закрыта');
assert.equal(run(`decode(${JSON.stringify(prop('ID_DOOR_OPEN_STATUS',[1,2,2,2],4))}).known`),false);
assert.equal(run(`decode(${JSON.stringify(prop('HVAC_TEMPERATURE_CURRENT',14))}).known`),false);
apply([meter('soc.soc',10)]);assert.equal(run(`display(get('ID_DRIVE_TOTAL_MILE_VALUE'))`),'—');
assert(!run(`signalCard({key:'<img onerror=alert(1)>',source:'meter',status:'ok',value:'<script>evil</script>'})`).includes('<script>'));
apply([meter('soc.soc',10),meter('mileage.odo',0),meter('limitspeed',268435455),meter('FunSafe_WarningIdx',0)]);
assert.equal(run("signals().some(s=>s.key==='limitspeed')"),false);
assert.equal(run("signals().find(s=>s.key==='FunSafe_WarningIdx').value"),0);
run(`section='energy';technical=false;missing=false;query=''`);assert.equal(run('filtered().length'),1);
run('technical=true');assert.equal(run('filtered().length'),3);
run("section='all';technical=false");assert.equal(run('filtered().length'),1);
run("render()");element('technical').onclick();assert.equal(run('filtered().length'),3);
element('technical').onclick();assert.equal(run('filtered().length'),1);
run("query='soc.soc'");assert.equal(run('filtered().length'),1);run("query=''");
apply([{...meter('soc.soc',0),status:'unavailable'}]);assert.equal(run(`get('soc.soc')`),undefined);
console.log('UI passed: 7 overview metrics; no stale/foreign-topic data; candidate lifetime validation; HVAC/doors; sentinels; raw access; escaping.');
const virt=(key,value,status='ok')=>({source:'virtual',key:'vehicle.drive.'+key,status,value,group:'energy'});
apply([prop('ID_DRIVE_TOTAL_MILE_VALUE',25000),virt('totalMileageElectricity',1500),virt('totalMileageFuel',1000),prop('ID_DRIVE_REEV_TOTAL_MILE_VALUE',[1,2])]);
assert.equal(run('lifetime(1).text').replace(/\s/g,''),'1500'); // No second ×0.1 and no candidate override.
assert.equal(run('lifetime(0).text').replace(/\s/g,''),'1000');
apply([prop('ID_DRIVE_TOTAL_MILE_VALUE',25000),virt('totalMileageElectricity',0),virt('totalMileageFuel',0)]);
assert.equal(run('lifetime(1).text'),'—');
apply([prop('ID_DRIVE_TOTAL_MILE_VALUE',25000),virt('totalMileageElectricity',3000)]);
assert.equal(run('lifetime(1).text'),'—');
assert.equal(run(`decode(${JSON.stringify(virt('totalVoltage',380))}).text`),'380');
assert.equal(run(`decode(${JSON.stringify(virt('totalVoltage',0))}).text`),'—');
assert.equal(run(`decode(${JSON.stringify(virt('averageTemperature',-5))}).text`),'-5');
assert.equal(run(`decode(${JSON.stringify(virt('totalCurrent',0))}).known`),false);
apply([virt('totalMileageFuel',100,'unavailable')]);assert.equal(run('lifetime(0).text'),'—');
console.log('Virtual-source checks passed: normalized units, source priority, lifetime sanity, negative temperature, incomplete current kept diagnostic.');
// Window mapping and code isolation: same number can mean different things in another field.
for(const area of [16,64,256,1024]){
 assert.equal(run(`decode(${JSON.stringify(prop('ID_WINDOW_POSITION',1,area))}).text`),'Закрыто');
 assert.equal(run(`decode(${JSON.stringify(prop('ID_WINDOW_POSITION',31,area))}).text`),'Открыто на 30%');
 assert.equal(run(`decode(${JSON.stringify(prop('ID_WINDOW_POSITION',101,area))}).percent`),100);
}
for(const value of [0,102,255,-1,-252,[1],null,'',30.5])assert.equal(run(`decode(${JSON.stringify(prop('ID_WINDOW_POSITION',value,16))}).invalid`),true);
assert.equal(run(`decode(${JSON.stringify(prop('ID_WINDOW_POSITION',31,0))}).known`),false);
assert.equal(run(`decode(${JSON.stringify(meter('ID_WINDOW_POSITION',31))}).known`),false);
for(const [raw,percent] of [[5,0],[6,5],[94,93],[95,100]])assert.equal(run(`decode(${JSON.stringify(prop('ID_WINDOW_POSITION',raw,65536))}).percent`),percent);
assert.equal(run(`decode(${JSON.stringify(prop('ID_OTHER_WIRELS_CHARGE_STATUS',1,1))}).text`),'Выключена');
assert.equal(run(`decode(${JSON.stringify(prop('ID_OTHER_WIRELS_CHARGE_STATUS',2,1))}).text`),'Включена');
for(const value of [0,3,255])assert.equal(run(`decode(${JSON.stringify(prop('ID_OTHER_WIRELS_CHARGE_STATUS',value,1))}).invalid`),true);
assert.equal(run(`decode(${JSON.stringify(prop('ID_OTHER_WIRELS_CHARGE_STATUS',2,4))}).known`),false);
assert.equal(run(`decode(${JSON.stringify(prop('ID_LIGHT_REAR_FOG_SWITCH',1))}).text`),'Включён');
assert.equal(run(`decode(${JSON.stringify(prop('ID_LIGHT_REAR_FOG_SWITCH',255))}).invalid`),true);
apply([prop('ID_WINDOW_POSITION',0,16),prop('ID_WINDOW_POSITION',31,64)]);
run(`section='energy';technical=false;missing=false;query=''`);assert.equal(run('filtered().length'),1);
run('missing=true');assert.equal(run('filtered().length'),2);
assert(run(`signalCard(${JSON.stringify(prop('ID_WINDOW_POSITION',31,16))}).includes('Это не точный размер щели')`));
assert(run(`explanation(${JSON.stringify(prop('ID_OTHER_WIRELS_CHARGE_STATUS',2,1))}).includes('не означает')`));
console.log('New interpretations passed: windows including roof thresholds, source/area guards, wireless inverted codes, fog state, invalid suppression and explanations.');
run(`window.applyServiceState({automatic:true,busy:false,interval:2,location_enabled:true,message:'Ожидаю'})`);
assert.equal(nodes.get('pollInterval').value,'2');assert.equal(nodes.get('autoToggle').textContent,'Выключить автозапуск');
run(`current={signals:[],location:{status:'Координаты получены',fix:{latitude:0,longitude:0,accuracy_m:12,time:1796000000000}}}`);
assert(run(`locationPanel().includes('0.000000, 0.000000')`)); // Zero is a valid coordinate.
assert(run(`locationPanel().includes('Время определения')`));
run('current.location.age_seconds=301');assert(run(`locationPanel().includes('устаревшая точка')`));
run(`window.applyServiceState({automatic:false,busy:false,interval:5,location_enabled:false,message:'Остановлено'})`);
assert(!run(`locationPanel().includes('0.000000')`));
run(`window.applyServiceState({automatic:true,busy:true,interval:5,location_enabled:true,message:'Чтение'})`);
assert.equal(nodes.get('refresh').disabled,true);
console.log('Polling controls and coordinate UI checks passed: stopped/active state, busy guard, valid zero fix and location hidden when disabled.');

run(`window.applyServiceState({automatic:true,collecting:false,busy:false,interval:5,background_location_permission:false,message:'Ожидание зажигания'})`);
assert(nodes.get('serviceMessage').textContent.includes('Автозапуск включён'));
assert(!nodes.get('serviceMessage').textContent.includes('Сбор работает'));
assert.equal(nodes.get('backgroundLocation').hidden,false);
run(`window.applyServiceState({automatic:true,collecting:true,busy:false,interval:5,background_location_permission:true,message:'Обновление'})`);
assert(nodes.get('serviceMessage').textContent.includes('Сбор работает'));
assert.equal(nodes.get('backgroundLocation').hidden,true);
run("window.applyServiceState({automatic:true,interval:5,location_enabled:true,location_permission:false,background_location_permission:false})");
assert.equal(nodes.get('locationEnabled').checked,true);
assert.equal(nodes.get('pollInterval').value,'5');
assert.equal(nodes.get('autoToggle').disabled,false);
assert(run("locationPanel().includes('Нет доступа')"));
assert.equal(nodes.get('backgroundLocation').hidden,false);
assert(nodes.get('backgroundLocation').textContent.includes('Android'));
run("window.applyServiceState({automatic:false,interval:3,location_enabled:false,location_permission:false})");
assert.equal(nodes.get('backgroundLocation').hidden,true);
assert.equal(nodes.get('locationEnabled').checked,false);
assert.equal(nodes.get('pollInterval').value,'3');
console.log('Autostart standby versus collection and background permission UI checked.');

run(`window.applyServiceState({automatic:true,busy:false,upload:{enabled:true,endpoint:'https://example.test/v1/ingest',status:'HTTP 503 · пакет отброшен',last_success:0}})`);
assert.equal(nodes.get('uploadEnabled').checked,true);
assert.equal(nodes.get('uploadEndpoint').value,'https://example.test/v1/ingest');
assert(nodes.get('uploadStatus').textContent.includes('503'));
run(`window.applyServiceState({automatic:true,busy:false,upload:{enabled:true,endpoint:'https://example.test/v1/ingest',status:'Передача накопленных данных…',queue_count:7,last_success:1796623200000}})`);
assert.equal(nodes.get('uploadQueueCount').textContent,'7');
assert(nodes.get('uploadLastSuccess').textContent.includes('2026'));
run(`window.applyServiceState({automatic:true,busy:false,upload:{enabled:true,endpoint:'https://example.test/v1/ingest',status:'Синхронизация завершена',queue_count:0,last_success:0}})`);
assert.equal(nodes.get('uploadQueueCount').textContent,'0');
assert.equal(nodes.get('uploadLastSuccess').textContent,'Ещё не было');
run(`window.applyServiceState({automatic:true,busy:false,upload:{capture_log:[{at:1796623200000,kind:'parked',delivery:'accepted',attempts:1},{at:1796623260000,kind:'periodic',delivery:'retry',attempts:3,detail:'HTTP 401: unknown_key'}]}})`);
const captureLog=nodes.get('captureLogContent');
assert(captureLog.textContent.includes('Парковка')&&captureLog.textContent.includes('Сервер принял'));
assert(captureLog.textContent.includes('Периодический снимок')&&captureLog.textContent.includes('Ожидание повтора')&&captureLog.textContent.includes('HTTP 401: unknown_key'));
const captureLogHidden=captureLog.hidden;
nodes.get('captureLog').onclick();
assert.equal(captureLog.hidden,!captureLogHidden);
run(`window.showIdentity('<script>not executed</script>')`);
assert.equal(nodes.get('publicIdentity').textContent,'<script>not executed</script>');
console.log('Upload settings, failure status and public key text escaping checked.');

apply([prop('ID_DRIVE_TOTAL_MILE_VALUE',25200),meter('soc.soc',43),meter('temperature',-4),prop('ID_AC_TMP_VALUE',17,1),prop('ID_AC_TMP_VALUE',17,4),prop('ID_AC_FAN_SPEED_VALUE',2,1)]);
assert(!run(`overview().includes('Тяговая батарея')`));
assert(!run(`overview().includes('Средняя температура батареи')`));
assert(!run(`overview().includes('Время чтения')`));
run("section='overview';render()");assert.equal(allText(element('vehicleStates')).split('26 °C').length,3);
assert.equal(run(`display(getArea('ID_AC_TMP_VALUE',4))`),'26');
assert(!run(`signalCard(get('soc.soc')).split('</summary>')[0].includes('ПРИБОРКА')`));
assert(!run(`signalCard(get('soc.soc')).split('</summary>')[0].includes('без повторного пересчёта')`));
assert(run(`signalCard(get('soc.soc')).includes(esc(SignalGuide.describe(get('soc.soc')).explanation))`));
run('nav()');assert(!element('nav').innerHTML.includes('Сиденья'));assert(element('nav').innerHTML.includes('Диагностика'));
run("section='all';render()");assert.equal(element('refresh').textContent,'Полная диагностика');
assert(run(`list().includes('Исходные коды')`));
run("current.read_mode='manual'");assert(run(`list().includes('дополнительные поля')`));
run("current.read_mode='automatic'");
const warningSample=meter('warn.warningidx',1234);
for(const [s,expected] of [[warningSample,true],[{...warningSample,topic:'0x8007'},false],[{...warningSample,status:'unavailable'},false]]){
 const d=run(`SignalGuide.describeWithWarnings(${JSON.stringify(s)},{1234:'Тест'})`);
 assert.equal(d.text==='Тест',expected);
}
assert.notEqual(run(`SignalGuide.describeWithWarnings(${JSON.stringify(meter('warn.warningidx',2001))},{2001:'Тест'}).text`),'Тест');
console.log('Clean UI checks passed: seven primary metrics, useful climate, diagnostics access, source details and stale fix warning.');

apply([prop('ID_SEAT_HEAT_LEVEL_VALUE',50,1),prop('ID_SEAT_WIND_LEVEL_VALUE',0,4)]);
run("section='overview';render()");assert(allText(element('snapshotFlags')).includes('Подогрев водителя · средний'));
assert(allText(element('vehicleStates')).includes('Выключена'));

apply([prop('ID_DOOR_TRUNK_STATUS',1),prop('ID_DRIVE_GEAR_VALUE',[1,0]),prop('ID_SEAT_HEAT_LEVEL_VALUE',50,64)]);
assert(allText(element('snapshotFlags')).includes('Багажник · открыт'));
assert(allText(element('snapshotFlags')).includes('сзади справа · средний'));
assert(allText(element('snapshotFlags')).includes('P · Парковка'));
apply([prop('ID_DRIVE_GEAR_VALUE',[1,1]),prop('ID_DOOR_TRUNK_STATUS',0),prop('ID_DOOR_PARKING_LOCK_STATUS',1)]);
assert.equal(element('snapshotFlags').children.length,0);
assert.equal(run("SignalGuide.describe(get('ID_DOOR_PARKING_LOCK_STATUS')).text"),'Включено');
assert.equal(run("SignalGuide.describe({status:'ok',value:[-200,-255]}).quality"),'unavailable');

const lampNames=["led.ipuerr","led.oilpressure","led.mil","led.coolant","led.emscoolant","led.powertrain","led.pwrlim","led.epsfailr","led.epsfaily","led.syserrr","led.syserry"];
const zones=['fl','fr','rl','rr'];
const lamps=[...lampNames.map(key=>meter(key,0,'0x8002')),
 ...zones.map(z=>meter('tpms'+z+'.w',0)),meter('led.tpms',0,'0x8002'),
 meter('led.epbfail',0,'0x801a'),meter('led.fcolloff',0,'0x8002')];
apply(lamps);
assert(!allText(element('snapshotFlags')).includes('Проверьте'));
run("section='startup';render()");
const panelText=()=>allText(element('lampPanel'));
assert(panelText().includes('Получено 18 из 18'));
assert.equal(panelText().split('Код 0').length-1,18);
for(const k of lampNames)assert(panelText().includes(k));
run("section='overview';render()");
apply([meter('led.mil',2,'0x8002'),meter('led.oilpressure',1,'0x8002'),meter('led.coolant',0,'0x8002')]);
const alertText=allText(element('snapshotFlags'));
assert(alertText.includes('Check Engine · код 2')&&alertText.includes('Давление масла · код 1')&&!alertText.includes('Система охлаждения'));
element('snapshotFlags').children[0].onclick();
assert.equal(run('section'),'startup');
assert(panelText().includes('Получено 3 из 18')&&panelText().includes('Нет данных'));
apply([]);
assert(panelText().includes('Получено 0 из 18')&&!panelText().includes('Код 2'));
run("section='overview';render()");
for(const value of [null,[],true,-252,-1,255,65535,0.5,'bad']){
 apply([meter('led.mil',value,'0x8002'),meter('led.mil',1,'0x8001'),prop('led.mil',1),{...meter('led.powertrain',1,'0x8002'),status:'deferred'}]);
 assert(!allText(element('snapshotFlags')).includes('Проверьте'));
}
apply([meter('led.ipuerr',1,'0x8002'),meter('AD_REWAlert',1,'0x8009'),meter('AD_REBActive',1,'0x8009'),
 meter('condition',1),prop('ID_WINDOW_POSITION',101,65536),prop('ID_WINDOW_SUN_SHADE_STATUS',[4,1])]);
assert(allText(element('snapshotFlags')).includes('Индикатор IPU · код 1'));
assert(allText(element('snapshotFlags')).includes('Люк'));
assert.deepStrictEqual(Array.from(run('signals().map(s=>s.key)')),['led.ipuerr','ID_WINDOW_POSITION']);
const pressure=zones.map(z=>meter('tpms'+z+'.p',2.6));
const wheelCells=()=>run("document.getElementById('vehicleStates').children[0].children.at(-1).children.slice(1)");
for(const [i,z] of zones.entries()){
 apply([...pressure,meter('tpms'+z+'.w',2)]);
 const cells=wheelCells();
 assert.equal(cells.filter(c=>c.className.includes('wheelAlert')).length,1);
 assert(allText(cells[i]).includes('2,6 бар')&&allText(cells[i]).includes('TPMS · код 2'));
}
apply([meter('tpmsrr.w',1)]);
assert(allText(wheelCells()[3]).includes('Нет данных')&&allText(wheelCells()[3]).includes('TPMS · код 1'));
apply([...pressure,meter('led.tpms',1,'0x8002'),meter('led.epb',1,'0x801a')]);
assert(wheelCells().every(c=>c.className==='wheel'));
assert(allText(element('snapshotFlags')).includes('Контроль давления')&&!allText(element('snapshotFlags')).includes('Неисправность'));
apply([...pressure,meter('led.fcoll',1,'0x8002'),meter('led.hdcg',1,'0x801a'),meter('led.hdcy',1,'0x8002')]);
assert(!allText(element('snapshotFlags')).includes('Проверьте'));
for(const state of [2,1,2]){
 apply([prop('ID_DOOR_TRUNK_STATUS',state),meter('door.trunk',state===1?0:1,'0x8003'),
        meter('door.tailgate_ntf',1,'0x8003'),meter('item_0',{key_type:1},'0x800d'),meter('level',35,'0x8004')]);
 assert.equal(run('signals().length'),1);
 assert.equal(allText(element('snapshotFlags')).includes('Багажник · открыт'),state===1);
 assert(allText(element('vehicleStates')).includes('Багажник '+(state===1?'Открыт':'Закрыт')));
}
const reev=prop('ID_ENERGY_REEV_OPER_STATUS',[903,828,112,36,0,60,940,0,0,94016,11216,0,0,0,0,0,0,0,0,0]);
apply([reev,prop('ID_ENERGY_MANAGER_MODE',[80,19,50,3,0,0,0,0,0,0,0,0]),meter('fuel_left_percent',60),meter('mileage.dtedisplay',111),meter('fuel_left_dte',828)]);
assert(allText(element('snapshotFlags')).includes('Общий запас хода · 939 км'));
assert(allText(element('snapshotFlags')).includes('Режим · Гибридный'));
assert(allText(element('cards')).includes('60 % · ≈ 36 л'));
apply([reev,meter('fuel_left_percent',12)]);
assert(allText(element('snapshotFlags')).includes('Общий запас хода · 940 км'));
assert(!allText(element('cards')).includes('≈ 36 л'));
apply([meter('fuel_left_dte',828)]);
assert(!allText(element('snapshotFlags')).includes('Общий запас хода'));
assert(!allText(element('snapshotFlags')).includes('Гибридный'));
for(const [ac,dc,code,expected] of [[0,0,0,''],[1,0,0,'Кабель AC подключён'],[0,1,1,'Кабель DC подключён'],
 [0,4,2,'Кабель DC подключён Идёт быстрая зарядка'],[1,0,8,'Кабель AC подключён Ожидание зарядки по расписанию'],
 [4,0,0,''],[1,1,0,'Тип кабеля не определён'],[0,0,3,'Идёт медленная зарядка']]){
 const b=Array(32).fill(0),c=Array(40).fill(0);b[6]=ac;b[7]=dc;c[24]=code;
 apply([prop('ID_ENERGY_BCU_STATUS',b),prop('ID_ENERGY_PTLAMP_STATUS',c)]);
 assert.equal(allText(element('snapshotFlags')).trim(),expected);
}
for(const [mode,minutes,expected] of [[3,46,'46 мин'],[2,60,'1 ч'],[3,125,'2 ч 5 мин'],[3,8191,''],[3,0,''],[3,-1,''],[3,'46',''],[3,2.5,''],[0,46,''],[8,46,''],[7,46,'']]){
 const lamp=Array(40).fill(0);lamp[24]=mode;
 const timer={...prop('ID_ENERGY_BCU_PARAMS_STATUS[5]',minutes),id:1100154624};
 apply([prop('ID_ENERGY_PTLAMP_STATUS',lamp),timer]);
 const label=allText(element('snapshotFlags'));
 assert(expected?label.includes('До конца зарядки · '+expected):!label.includes('До конца зарядки'),label);
 apply([prop('ID_ENERGY_PTLAMP_STATUS',lamp)]);
 assert(!allText(element('snapshotFlags')).includes('До конца зарядки'));
}
apply([prop('ID_EV_CHARGE_PORT_OPEN',1)]);
assert.equal(allText(element('snapshotFlags')).trim(),'Крышка зарядного порта открыта');
for(const [value,label] of [[[1,1,1],'включён'],[[1,1,0],'включён'],[[1,0,null],'выключен']]){
 apply([prop('ID_DRIVE_AUTO_HOLD_STATE',value),meter('led.epb',1,'0x801a')]);
 assert.equal(allText(element('snapshotFlags')).trim(),'Auto Hold · '+label+' Стояночный тормоз · индикатор горит');
}
apply([prop('ID_DRIVE_AUTO_HOLD_STATE',[0,0,1])]);
assert.equal(element('snapshotFlags').children.length,0);
apply([prop('ID_DRIVE_READY_STATUS',1),meter('led.ready',1,'0x8002'),meter('led.epb',1,'0x801a')]);
assert(allText(element('snapshotFlags')).includes('Готов к движению'));
assert(allText(element('snapshotFlags')).includes('Стояночный тормоз · индикатор горит'));
apply([prop('ID_DRIVE_READY_STATUS',0),meter('led.ready',1,'0x8002'),meter('led.epb',0,'0x8002')]);
assert.equal(allText(element('snapshotFlags')).trim(),'Готовность · показания расходятся');
apply([meter('led.ready',0,'0x8002'),meter('led.epb',0,'0x801a')]);
assert(allText(element('snapshotFlags')).includes('Не готов к движению'));
assert(allText(element('snapshotFlags')).includes('индикатор погашен'));
apply([prop('ID_DRIVE_READY_STATUS',-200),meter('led.epb',2,'0x801a')]);
assert.equal(element('snapshotFlags').children.length,0);
apply([prop('ID_DRIVE_TOTAL_MILE_VALUE',26000),{...prop('ID_DRIVE_REEV_TOTAL_MILE_VALUE',[10000,16000]),candidate:true},prop('ID_WINDOW_POSITION',1,16),prop('ID_DOOR_OPEN_STATUS',2,1)]);
assert(run("SignalGuide.describe(get('ID_DRIVE_REEV_TOTAL_MILE_VALUE')).known"));
assert(!/свер|не подтвержден|проверяемый/i.test(run("signals().map(signalCard).join('')")));

run("section='overview'");
apply([prop('ID_ENERGY_RECYCLER_PERCENT_VALUE',13),prop('ID_DRIVE_BRAKING_MODE',1),prop('ID_ENERGY_BCU_STATUS',Array(32).fill(0))]);
assert(allText(element('snapshotFlags')).includes('Рекуперация · 10 %'));
assert(allText(element('snapshotFlags')).includes('Торможение · стандарт'));
run("section='energy';technical=true;missing=false;query=''");
assert(!run("filtered().some(s=>s.key==='ID_ENERGY_BCU_STATUS')"));
assert(run("filtered().some(s=>s.key==='part.battery_heat')"));
run("section='all'");assert(run("filtered().some(s=>s.key==='ID_ENERGY_BCU_STATUS')"));
run("section='overview'");apply([prop('ID_ENERGY_RECYCLER_PERCENT_VALUE',255)]);
assert(!allText(element('snapshotFlags')).includes('Рекуперация'));
console.log('Drive settings, missing readings and raw packet visibility OK');

const lockArray=Array(19).fill(0);lockArray[9]=1;
apply([{...prop('ID_DOOR_KEY_SET_STATUS',lockArray),group:'body'}]);
run("section='body';technical=false;missing=false;query=''");
assert.equal(run("filtered().length"),3);
assert(run("filtered().map(s=>signalCard(s)).join('')").includes('Исключать багажник при запирании'));
assert(run("filtered().map(s=>signalCard(s)).join('')").includes('Запирание при уходе'));
run("section='all'");assert.equal(run("filtered().length"),3);
run("technical=true");assert.equal(run("filtered().length"),4);

// The range panel uses a separate live feed and must never mutate a snapshot.
{
 const live={battery:[233],tank:[649,159,28,47,808],electric:[700,650,600,784],fuel:[50,60,70,0]};
 const calc=(data,i=0)=>run('estimateRange('+JSON.stringify(data)+','+i+')');
 const [ev,gas]=calc(live);
 assert.equal(ev.km,116);assert.equal(ev.stock,159);assert.equal(gas.km,560);assert.equal(gas.stock,649);
 assert.equal(calc(live,1)[0].km,155);assert.equal(calc(live,2)[1].km,400);
 assert.equal(calc(live,3)[0].km,82);assert.strictEqual(calc(live,3)[1].km,null);
 for(const raw of [500,490,1023,65535,null,0,-255,'620',true,501])assert.strictEqual(calc({...live,electric:[raw]})[0].km,null);
 for(const raw of [0,511,65535,null,-255,'65',true,1])assert.strictEqual(calc({...live,fuel:[raw]})[1].km,null);
 for(const raw of [0,65535,null,-255,'233',false])assert.strictEqual(calc({...live,battery:[raw]})[0].km,null);
 assert.strictEqual(calc({...live,tank:[649,159,59,47,808]})[1].km,null);
 assert.strictEqual(calc({...live,tank:[0,0,0,0,0]})[1].km,null);
 assert.strictEqual(calc(null)[0].km,null);
 run("section='overview';window.applyRange("+JSON.stringify(live)+")");
 assert(element('rangeReadout').innerHTML.includes('≈ 116 '));
 assert(element('rangeReadout').innerHTML.includes('≈ 560 '));
 run("window.applyRange(null)");
 assert(!element('rangeReadout').innerHTML.includes('≈ 116 '));
 console.log('Live range: EV and fuel units, windows, sensor gaps, regen, invalid inputs, reset OK');
}
