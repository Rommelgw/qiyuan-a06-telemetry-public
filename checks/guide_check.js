const fs=require('fs'),vm=require('vm'),assert=require('assert');
const read=path=>fs.readFileSync(path,'utf8').replace(/\r\n/g,'\n');
const root=require('path').join(__dirname,'..'),code=read(root+'/assets/signal-guide.js');
assert.equal(code,read(root+'/server/qiyuan/static/signal-guide.js'),'Android and server must ship exactly the same guide');
const app=read(root+'/assets/dashboard.html');assert(app.includes('<!-- SIGNAL_GUIDE_START -->\n<script>\n'+code+'\n</script>\n<!-- SIGNAL_GUIDE_END -->'),'inline WebView guide must match canonical file');
const c=vm.createContext({Intl});vm.runInContext(code,c);const g=c.SignalGuide;
const p=(key,value,area=0)=>({key,value,area,source:'property',status:'ok'});
for(const [key,area]of [['ID_AC_ON_SWITCH',1],['ID_AC_TEMP_REGION_SYNC_MODE',0],['ID_AC_MAX_REFRIGERATION_MODE',0]]){
 assert.equal(g.describe(p(key,0,area)).text,'Выключено');assert.equal(g.describe(p(key,1,area)).text,'Включено');
 for(const v of [2,-200,255,null,true,false,[],[1],'','foo'])assert(!g.describe(p(key,v,area)).known,`${key}: ${v}`);
 assert(!g.describe({...p(key,1,area),source:'meter',topic:'0x8001'}).known);
 assert(!g.describe(p(key,1,area+100)).known);
}
assert.equal(g.describe(p('ID_OTHER_WIRELS_CHARGE_STATUS',1,1)).text,'Выключена');
assert.equal(g.describe(p('ID_DOOR_OPEN_STATUS',1,1)).text,'Открыта');
assert.equal(g.describe(p('ID_DOOR_OPEN_STATUS',2,1)).text,'Закрыта');
assert(!g.describe(p('ID_DOOR_OPEN_STATUS',0,1)).known);
for(const [v,expected]of [[1,'Закрыто'],[31,'Открыто на 30%'],[101,'Полностью открыто']])assert.equal(g.describe(p('ID_WINDOW_POSITION',v,16)).text,expected);
assert.equal(g.describe(p('ID_WINDOW_POSITION',95,65536)).text,'Полностью открыто');
assert(!g.describe({source:'meter',topic:'0x801a',key:'soc.soc',value:50,status:'ok'}).known);
const raw=p('ID_ENERGY_BCU_STATUS',[0,0,0,0,0,0,0,1,0,0,0,0]);const parts=g.expand([raw]);assert.equal(parts.length,4);assert(!('origin'in raw));
for(const s of parts.slice(1))assert.equal(g.describe(s).quality,'unavailable');
assert.equal(g.describe(p('ID_EV_CHARGE_PORT_OPEN',2)).text,'Закрыта');
assert.equal(g.describe(p('ID_EV_CHARGE_PORT_OPEN',1)).text,'Открыта');
for(const code of [0,3,4,255,null])assert(!g.describe(p('ID_EV_CHARGE_PORT_OPEN',code)).known);
assert(!g.describe(p('ID_EV_CHARGE_PORT_OPEN',2,1)).known);
assert.equal(g.expand([{...raw,source:'meter'}]).length,1);
assert.equal(g.describe(p('NO_KNOWN_FIELD',0)).text,'Значение не расшифровано');
assert.equal(g.describe(p('NO_KNOWN_FIELD',-200)).text,'Нет данных');
assert(!g.describe({...p('ID_AC_ON_SWITCH',1,1),status:'unavailable'}).known);
console.log('Shared guide passed: identical shipping copies, source/area/topic guards, unknown != off, boolean/array/sentinel rejection, bounded windows, array expansion without mutating snapshot.');

for(const [topic,keys] of Object.entries({
 "0x8003":["color.lf","color.lr","color.rf","color.rr","color.hood","color.trunk","door.lf","door.lr","door.rf","door.rr","door.hood","door.trunk","door.trunkGlass","door.tailgate_ntf","door.config","door.charge_port_cover"],
 "0x8004":["display_num","enable","level","err"],
 "0x800d":["item_0","item_1","item_2","item_3","item_4","item_5","item_6","item_7","item_8","item_9","item_10","item_11","item_12","item_13"],
 "0x8001": [
  "tpmsfl.t",
  "tpmsfr.t",
  "tpmsrl.t",
  "tpmsrr.t",
  "VMCActrDisLeftSec",
  "ads_nidoutdis",
  "c2_timeout_sts",
  "key_untected_pop",
  "limitspeed",
  "FunSafe_Led_NID",
  "FunSafe_Led_ACC",
  "FunSafe_Led_IACC", "pwrmode", "drvmode", "veh_pwr_cnse", "condition"
 ],
 "0x8002": [
  "led.self_check_sts",
  "led.front_seatbelt_flash_sts",
  "led.rear_seatbelt_flash_sts",
  "led.abs_flash_sts",
  "led.epbfail_flash_sts",
  "led.hdcg_flash_sts",
  "led.esp_flash_sts",
  "led.airbag_flash_sts",
  "led.epbfun_flash_sts",
  "led.autoholdg",
  "led.espoff",
  "led.chrgcont", "led.charge", "led.discharge", "led.batheat", "led.fcoll", "led.hdcy"
 ],
 "0x8009": [
  "AD_ACCMode",
  "AD_IACCHWAMode",
  "LAS_OverspeedVisualWarning",
  "LAS_TSRHostSpdLimit",
  "ADS_SpdLimitedStatus",
  "LCDAR_BSD_LCAAlert",
  "LCDAR_Left_BSD_LCAAlert",
  "ACC_ADCNotice",
  "AD_LngTakeOverReq",
  "AD_LatTakeoverReq",
  "AD_RunRedLightWarning",
  "AD_FCWLatentWarning",
  "AD_FCWActive",
  "AD_FCTALeftAlert",
  "AD_FCTARightAlert",
  "AD_RCTALeftAlert",
  "AD_RCTARightAlert",
  "AD_ELKLeftInterventionMode",
  "AD_ELKRightInterventionMode",
  "AD_DOWLeftAlert",
  "AD_DOWRightAlert",
  "AD_RCWAlert",
  "AD_SEAleftAlert",
  "AD_SEARightAlert", "AD_REWAlert", "AD_REBActive", "AD_AEBActive", "AD_FCTBActive", "AD_RCTBActive", "ADS_OAStatus"
 ],
 "0x801a": ["led.seatbelt_status","led.esp","led.hdcg"]
})){
 const old=keys.map(key=>({source:'meter',topic,key,status:'ok',value:1}));
 assert.equal(g.expand(old).length,0);
 assert.equal(g.expand(old,true).length,old.length);
 assert.equal(g.expand(old.map(s=>({...s,topic:'other'}))).length,old.length);
}
for(const [key,abbr] of [['AD_AEBActive','AEB'],['AD_FCTBActive','FCTB'],['AD_RCTBActive','RCTB']]){
 const samples=[0,1,255].map(value=>({source:'meter',topic:'0x8009',key,status:'ok',value}));
 assert.equal(g.expand(samples).length,0);
 assert.deepStrictEqual(g.expand(samples,true),samples);
 for(const sample of samples){
  const d=g.describe(sample);
  assert(d.title.includes('('+abbr+')') && !d.known);
 }
}
for(const area of [1,4,16,64]){
 const seat=value=>p('ID_SEAT_PERSON_DETECTION',value,area);
 assert.equal(g.describe(seat(0)).text,'Занято');
 assert.equal(g.describe(seat(1)).text,'Свободно');
 for(const v of [-252,2,255,null,false,[],[1]])assert(!g.describe(seat(v)).known);
 assert(!g.describe({...seat(0),status:'unavailable'}).known);
 assert(!g.describe({...seat(1),source:'meter'}).known);
}
assert(!g.describe(p('ID_SEAT_PERSON_DETECTION',0,32)).known);
const lamp={source:'meter',topic:'0x801a',key:'led.front_seatbelt',status:'ok',value:1};
assert.equal(g.describe(lamp).text,'Индикатор горит');
assert.equal(g.describe({...lamp,value:0}).text,'Индикатор погашен');
assert(!g.describe({...lamp,topic:'0x8002'}).known);
for(const key of ['led.rear_seatbelt','led.airbag','led.psg_seat_belt_sts'])
 assert(!g.describe({...lamp,key,value:0}).known);
for(const k of ['INFO_DRIVER_SEAT','ID_DRIVE_POWER_STATUS','ID_BLICK_EXCT_STATUS','ID_WINDOW_SUN_SHADE_STATUS','ID_WINDOW_SUNSHADE_CONTROL_STATUS','ID_DOOR_BACK_MOT_STATUS','ID_DOOR_MOT_WIN_LOCK_STATUS','ID_OTHER_UNLOAD_QUIT_TIP_STATUS','ID_OTHER_VMC_ACTIVITY_STATUS','ID_OTHER_VMC_FAULT_STATUS','ID_ENERGY_REMAINING_MILEAGE_STATE','ID_ENERGY_EPB_STATUS','ID_DRIVE_BRAKE_STATE','ID_DRIVE_BRAKE_PEDAL_MODE']){
 const sample=p(k,0);
 assert.equal(g.expand([sample]).length,0);
 assert.equal(g.expand([sample],true).length,1);
 assert.equal(g.expand([p(k,0,1)]).length,1);
}
const holdSetting=(value,area=0)=>g.describe(p('ID_DRIVE_AUTO_HOLD_STATE',value,area));
for(const activity of [null,0,1]){
 assert.equal(holdSetting([1,1,activity]).text,'Включён');
 assert.equal(holdSetting([1,0,activity]).text,'Выключен');
}
for(const bad of [0,1,null,[],[1,1],[1,1,0,0],[0,1,0],[2,1,0],[1,2,0],[1,null,0],[1,false,0],[1,-252,0]])assert(!holdSetting(bad).known);
assert(!holdSetting([1,1,0],1).known);
for(const key of ['ID_ESC_SWITCH','ID_DRIVE_TCS_FAIR_REASON']){
 for(const code of [0,1])assert(g.describe(p(key,code)).known);
 for(const bad of [2,-252,false,null,'',[1]])assert(!g.describe(p(key,bad)).known);
 assert(!g.describe(p(key,1,1)).known);
}
assert.equal(g.describe(p('ID_ESC_SWITCH',1)).text,'Включена');
assert.equal(g.describe(p('ID_DRIVE_TCS_FAIR_REASON',0)).text,'Нет сообщения о неисправности');
const hybrid=[903,828,112,36,0,60,940,0,0,94016,11216,0,0,0,0,0,0,0,0,0];
const hybridKey='ID_ENERGY_REEV_OPER_STATUS';
function hybridRead(a,key,area=0){
 const items=g.expand([p(hybridKey,a,area)]);
 return g.describe(items.find(x=>x.key===key)||{key});
}
assert.equal(hybridRead(hybrid,hybridKey).km,940);
assert.equal(hybridRead(hybrid,'part.fuel_liters').text,'≈ 36');
assert.equal(hybridRead(hybrid,'part.fuel_used').text,'90,3');
for(const key of [hybridKey,'part.fuel_liters','part.fuel_used']){
 for(const bad of [[],Array(20).fill(0),null,hybrid.slice(0,7)])assert(!hybridRead(bad,key).known);
 assert(!hybridRead(hybrid,key,1).known);
}
for(const [index,bad,key] of [[6,945,hybridKey],[1,-1,hybridKey],[3,255,'part.fuel_liters'],[3,0,'part.fuel_liters'],
 [5,-1,'part.fuel_liters'],[0,65535,'part.fuel_used'],[0,-1,'part.fuel_used']]){
 const a=hybrid.slice();a[index]=bad;assert(!hybridRead(a,key).known);
}
for(const [key,codes] of [['ID_DRIVE_ACC_MODE',{1:'Стандарт',2:'Спорт',3:'Комфорт'}],['ID_DRIVE_ENGINE_MODE_FEEDBACK_STATUS',{1:'Включён',2:'Выключен'}]]){
 for(const [code,t] of Object.entries(codes))assert.equal(g.describe(p(key,+code)).text,t);
 for(const code of [-252,0,255,false,[]])assert(!g.describe(p(key,code)).known);
 assert(!g.describe(p(key,1,1)).known);
}
for(const [code,t] of [[1,'Интеллектуальный'],[2,'Приоритет электротяги'],[3,'Гибридный']]){
 const a=Array(12).fill(0);a[3]=code;assert.equal(g.describe(p('ID_ENERGY_MANAGER_MODE',a)).text,t);
}
for(const a of [3,[80,18,50,3],Array(12).fill(255),null])assert(!g.describe(p('ID_ENERGY_MANAGER_MODE',a)).known);
for(const [key,values] of [
 ['ID_OTHER_BDW_FCT_SWITCH',['Выключена','Включена','Включена','Недоступна']],
 ['ID_DOOR_FRT_GATE_PHYSICS_STATUS',[null,'Открыт','Закрыт']],
 ['ID_DOOR_TAIL_GATE_LOCK_STATUS',['Выключена','Включена']]]){
 values.forEach((v,i)=>v?assert.equal(g.describe(p(key,i)).text,v):assert(!g.describe(p(key,i)).known));
 assert(!g.describe(p(key,255)).known);assert(!g.describe(p(key,1,1)).known);
}
const trunkPos=(n,area=536870912)=>g.describe(p('ID_DOOR_POS_VALUE',n,area));
for(const n of [1,51,101]){assert.equal(trunkPos(n).text,String(n-1));assert.equal(trunkPos(n).unit,'%');}
for(const n of [0,-1,102,null,1.5,[1]])assert(!trunkPos(n).known);
assert(!trunkPos(1,0).known);
const warningSample=(value,topic='0x8001')=>({source:'meter',key:'warn.warningidx',topic,status:'ok',value});
assert.equal(g.describe(warningSample(0)).text,'Нет активного сообщения');
assert.equal(g.describe(warningSample(2513)).text,'Ключ не обнаружен');
for(const n of [6001,6002,4567]){
 const a=warningSample(n),b=warningSample(n,'0x8007');
 assert(!g.describe(a).known);assert.equal(g.describe(a).text,'Сообщение № '+n);
 assert.equal(g.expand([a,b]).length,1);assert.equal(g.expand([a,b],true).length,2);
 assert.equal(g.expand([a,warningSample(0,'0x8007')]).length,2);
 assert.equal(g.expand([b]).length,1);
}
assert(!g.describe(warningSample(2513,'0x8002')).known);
for(const code of [0,1,2,3,4,5,6,255,-252,null]){
 const bcu=Array(32).fill(0);bcu[11]=code;
 const signal=g.expand([p('ID_ENERGY_BCU_STATUS',bcu)]).find(s=>s.key==='part.battery_heat');
 const status=g.describe(signal);
 assert(!status.known);
 assert.equal(status.text,Number.isInteger(code)&&code>=0&&code<=5?'Код режима '+code:'Нет данных');
 assert(!g.describe({...signal,origin:{...signal.origin,index:10}}).text.startsWith('Код режима'));
}
const addedLamps=[
 ['led.ipuerr','0x8002'],
 ...['fl','fr','rl','rr'].map(z=>['tpms'+z+'.w','0x8001']),
 ['led.tpms','0x8002'],['led.epbfail','0x801a'],['led.fcolloff','0x8002']
];
for(const [key,topic] of addedLamps){
 const s={source:'meter',key,topic,status:'ok',value:1};
 assert.deepStrictEqual(g.expand([s]),[s]);
 const code=x=>g.lampRows([x]).find(row=>row.key===key).lampCode;
 assert.equal(code(s),1);
 assert.equal(code({...s,value:0}),0);
 for(const bad of [{topic:'other'},{source:'property'},{value:255},{value:-200},{status:'deferred'}])
  assert.strictEqual(code({...s,...bad}),undefined);
}
const retainedSignals=[
 ...[0,1,255].map(value=>({source:'meter',topic:'0x8001',key:'FunSafe_WarningIdx',status:'ok',value})),
 {source:'meter',topic:'0x8002',key:'led.psg_seat_belt_sts',status:'ok',value:0},
 {source:'meter',topic:'0x8001',key:'super_eco',status:'ok',value:0},
 p('ID_DRIVE_ENGINE_RUN_STATUS',Array(24).fill(0)),p('ID_DRIVE_ENGINE_MODE_FEEDBACK_STATUS',2),
 p('ID_DRIVE_AUTO_HOLD_STATE',[1,1,1]),p('ID_ESC_SWITCH',1),p('ID_DRIVE_TCS_FAIR_REASON',0),
 {source:'meter',topic:'0x8002',key:'led.brksyserr',status:'ok',value:0},
 ...['led.front_seatbelt','led.rear_seatbelt','led.absfail','led.epbfail',
     'led.epb','led.airbag'].map(key=>({source:'meter',topic:'0x801a',key,status:'ok',value:1}))
];
assert.deepStrictEqual(g.expand(retainedSignals),retainedSignals);
assert.equal(g.describe(retainedSignals[0]).title,'Код предупреждения функциональной безопасности');
assert(!g.describe(retainedSignals[0]).known);
for(const [key,trip] of [['ID_ENERGY_VEHICLE_FUEL_STATUS','fuel_trip'],['ID_ENERGY_VEHICLE_CNSE_STATUS','electric_trip']]){
 const a=Array(28).fill(1);a[12]=61;
 for(const value of [a,a.map((v,i)=>i>=8&&i<=10?null:v)]){
  const items=g.expand([p(key,value)]);
  assert.equal(items.length,2);assert.equal(items[1].key,'part.'+trip);assert.equal(items[1].value,61);
 }
}
const derived=(parent,index,value,length=32)=>{let a=Array(length).fill(0);a[0]=42;a[index]=value;return g.expand([p(parent,a)]).find(x=>x.origin?.index===index);};
for(const [index,yes,unknown] of [[6,[1,2,3],[4,5]],[7,[1,3,4],[2,5]]]){
 const item=v=>derived('ID_ENERGY_BCU_STATUS',index,v);
 assert.strictEqual(g.describe(item(0)).connected,false);
 for(const v of yes)assert.strictEqual(g.describe(item(v)).connected,true);
 for(const v of [...unknown,255,-200,null,false,[]])assert(!g.describe(item(v)).known);
 for(const origin of [{key:'wrong',area:0,index},{key:'ID_ENERGY_BCU_STATUS',area:1,index},{key:'ID_ENERGY_BCU_STATUS',area:0,index:11}])
  assert(!g.describe({...item(1),origin}).known);
}
assert(!g.describe(derived('ID_ENERGY_BCU_STATUS',11,0)).known);
for(const key of ['led.bat12err','led.pwrbaterr']){
 const s={key,source:'meter',topic:'0x8002',status:'ok',value:0};
 assert.equal(g.expand([s]).length,1);
 assert(!g.describe(s).known && g.describe(s).title.includes('Предупреждение'));
}
assert.equal(g.describe(derived('ID_ENERGY_VEHICLE_FUEL_STATUS',12,61)).text,'6,1');
assert.equal(g.describe(derived('ID_ENERGY_VEHICLE_CNSE_STATUS',12,731)).text,'23,1');
assert.equal(g.describe(derived('ID_ENERGY_VEHICLE_CNSE_STATUS',12,495)).text,'-0,5');
for(const [parent,bad]of [['ID_ENERGY_VEHICLE_FUEL_STATUS',511],['ID_ENERGY_VEHICLE_CNSE_STATUS',1023]])assert(!g.describe(derived(parent,12,bad)).known);
assert(!g.describe(g.expand([p('ID_ENERGY_VEHICLE_FUEL_STATUS',Array(28).fill(0))]).find(x=>x.key==='part.fuel_trip')).known);
assert(!g.describe({...derived('ID_ENERGY_VEHICLE_CNSE_STATUS',12,731),origin:{key:'wrong',area:0,index:12}}).known);
for(const [key,pairs]of [['ID_SEAT_HEAT_LEVEL_VALUE',[[0,'Выключен'],[5,'Слабый'],[35,'Слабый'],[36,'Средний'],[70,'Средний'],[71,'Максимальный']]],['ID_SEAT_WIND_LEVEL_VALUE',[[0,'Выключена'],[75,'Слабая'],[85,'Средняя'],[90,'Максимальная']]]]){
 for(const [v,t]of pairs)assert.equal(g.describe(p(key,v,1)).text,t);
 for(const v of [-1,101,255,null,true,[],0.5])assert(!g.describe(p(key,v,1)).known);
 assert(!g.describe(p(key,35,0)).known);
}
assert(!g.describe(p('ID_SEAT_HEAT_LEVEL_VALUE',4,1)).known);
for(const [v,t]of [[0,'Нет активного статуса'],[2,'Идёт быстрая зарядка'],[3,'Идёт медленная зарядка'],[8,'Ожидание зарядки по расписанию']])assert.equal(g.describe(derived('ID_ENERGY_PTLAMP_STATUS',24,v,40)).text,t);
for(const v of [6,9,255,-1])assert(!g.describe(derived('ID_ENERGY_PTLAMP_STATUS',24,v,40)).known);
console.log('Vehicle mappings: trip units/ranges/sentinels, heating/ventilation boundaries, charging source and unresolved mode guards passed.');

const seats=g.seatStates([p('ID_SEAT_HEAT_LEVEL_VALUE',50,1),p('ID_SEAT_WIND_LEVEL_VALUE',0,4)]);
assert.equal(seats.length,12);assert.equal(seats[0].value,'Средний');assert.equal(seats[0].state,'on');
assert.equal(seats[1].value,'Нет данных');assert.equal(seats[1].state,'unknown');assert.equal(seats[5].value,'Выключена');
assert(g.seatStates([{...p('ID_SEAT_HEAT_LEVEL_VALUE',50,1),source:'meter'}]).every(s=>s.state==='unknown'));
assert.equal(g.seatStates([p('ID_SEAT_HEAT_LEVEL_VALUE',4,1)])[0].state,'unknown');

const massage=v=>p('ID_SEAT_MASSAGE_SWITCH',[...Array(15).fill(0),v],64);
assert.equal(g.describe(massage(2)).text,'Включён');
assert.equal(g.describe(massage(1)).level,0);
for(const v of [0,3,null,true,'2'])assert(!g.describe(massage(v)).known);
assert(!g.describe({...massage(2),value:2}).known);
assert.equal(g.describe(p('ID_SEAT_HEAT_LEVEL_VALUE',50,16)).level,2);
assert(!g.describe(p('ID_SEAT_WIND_LEVEL_VALUE',50,32)).known);

for(const zone of [1,4,16,64]){
 for(const [code,level] of [[0,0],[75,1],[85,2],[90,3]])
  assert.equal(g.describe(p('ID_SEAT_WIND_LEVEL_VALUE',code,zone)).level,level);
 assert(!g.describe(p('ID_SEAT_WIND_LEVEL_VALUE',80,zone)).known);
}

for(const [raw,shown] of [[0,'0'],[13.70,'14'],[71.40,'71'],[4.5,'5']]){
 const speed=g.describe(p('ID_DRIVE_SPEED_VALUE',raw));
 assert.equal(speed.text,shown);
 assert.equal(speed.unit,'км/ч');
}
for(const v of [-1,null,true,8191*0.05625,[1]])assert(!g.describe(p('ID_DRIVE_SPEED_VALUE',v)).known);
assert(!g.describe(p('ID_DRIVE_SPEED_VALUE',1,1)).known);
assert(!g.describe({...p('ID_DRIVE_SPEED_VALUE',1),source:'meter'}).known);

for(const [key,states] of [
 ['ID_OTHER_FMHCFG_STATUS',['Выключено','Включено']],
 ['ID_OTHER_FMHCFG_TIME_VALUE',['10 с','15 с','30 с','60 с']],
 ['ID_DRIVE_HDC_FUNC_STATE',['Выключена','Включена','Включена','Неактивна']]
]){
 states.forEach((text,code)=>assert.equal(g.describe(p(key,code)).text,text));
 for(const bad of [null,-200,states.length,1.5,true,[0]])assert(!g.describe(p(key,bad)).known);
 assert(!g.describe(p(key,1,2)).known);
 assert(!g.describe({...p(key,1),source:'meter'}).known);
}
const climate=[
 ['ID_AC_AUTO_MODE',2],['ID_AC_ECO_MODE',2],['ID_AC_MAX_HOT_MODE',0],
 ['ID_AC_IONIZER_STATUS',2],['ID_AC_AUTO_AIR_CLEAN_STATUS',2],['ID_AC_AUTO_DRY',0],
 ['ID_AC_AUTO_DEFROST_SWITCH',2],['ID_MIRROR_DEFROSTER_STATUS',2],['ID_MIRROR_DEFROSTER_STATUS',32],
 ['ID_AC_CIRCLE_MODE',0]
];
for(const [key,area] of climate){
 const values=key==='ID_AC_CIRCLE_MODE'?['Рециркуляция','С улицы','Рециркуляция','С улицы']:['Выключено','Включено'];
 values.forEach((text,i)=>{
  const d=g.describe({...p(key,i,area),group:key.startsWith('ID_MIRROR')?'body':'climate'});
  assert.equal(d.text,text);assert(d.known);assert.equal(d.group,'climate');assert(d.explanation.length>50);
 });
 for(const bad of [-200,-252,-255,null,true,false,[],[1],1.5,values.length,255,''])assert(!g.describe(p(key,bad,area)).known,key);
 assert(!g.describe(p(key,1,area+100)).known);
 assert(!g.describe({...p(key,1,area),source:'meter'}).known);
 assert(!g.describe({...p(key,1,area),status:'unavailable'}).known);
}
assert.equal(g.describe(p('ID_MIRROR_DEFROSTER_STATUS',1,2)).title,'Обдув лобового стекла');
assert.equal(g.describe(p('ID_MIRROR_DEFROSTER_STATUS',0,32)).title,'Обогрев заднего стекла');
console.log('Climate: ten zone-specific readings and unsupported values checked');

for(const [key,len] of [['ID_LIGHT_LOBEAM_STATUS',2],['ID_LIGHT_HIBEAM_STATUS',2],['ID_LIGHT_REVERSE_STATUS',2],['ID_LIGHT_BREAK_STATUS',3]]){
 for(const v of [0,1])assert.equal(g.describe(p(key,Array(len).fill(v))).text,v?'Включены':'Выключены');
 for(const bad of [[],0,Array(len-1).fill(1),Array(len).fill(-200),Array(len).fill(true),Array(len).fill(2),[1,...Array(len-1).fill(0)]])assert(!g.describe(p(key,bad)).known);
 assert(!g.describe(p(key,Array(len).fill(1),1)).known);
}
for(const side of ['LEFT','RIGHT']){
 const k='ID_LIGHT_DAY_RUNNING_'+side+'_STATUS';
 assert.equal(g.describe(p(k,1)).text,'Включён');assert.equal(g.describe(p(k,0)).text,'Выключен');assert(!g.describe(p(k,2)).known);
}
for(const [n,t] of ['Выключено','Габаритные огни','Ближний свет','Авто'].entries())assert.equal(g.describe(p('ID_LIGHT_FRONT_LIGHT_SWITCH',n)).text,t);
for(const key of ['led.lowbeam','led.highbeam']){
 const lamp={source:'meter',topic:'0x8002',status:'ok',key,value:1};
 assert.equal(g.describe(lamp).text,'Горит');assert.equal(g.describe(lamp).group,'lights');
 assert(!g.describe({...lamp,topic:'0x8001'}).known);assert(!g.describe({...lamp,value:2}).known);
}
for(const [v,t] of [[1,'P'],[2,'R'],[4,'D']]){
 assert(g.describe(p('ID_DRIVE_GEAR_VALUE',[v,0])).text.startsWith(t+' ·'));
 assert(!g.describe(p('ID_DRIVE_GEAR_VALUE',[v,1])).known);
 assert(g.describe({key:'gear.gear',topic:'0x8001',source:'meter',status:'ok',value:v}).text.startsWith(t+' ·'));
}
assert(!g.describe(p('ID_DRIVE_GEAR_VALUE',[3,0])).known);
console.log('Lights and selector: ten readings, array bounds and validity flags checked');

for(const [left,right,text] of [[1,1,'Оба выключены'],[2,1,'Включён слева'],[1,2,'Включён справа'],[2,2,'Включены с обеих сторон']]){
 assert.equal(g.describe(p('ID_DOOR_CHILD_LOCK_STATUS',[0,0,left,right],16)).text,text);
}
for(const bad of [[0,0,0,1],[0,0,2,-200],[0,0,1],[0,0,true,2]])assert(!g.describe(p('ID_DOOR_CHILD_LOCK_STATUS',bad,16)).known);
for(const [area,zone] of [[64,'передний пассажир'],[256,'сзади слева'],[1024,'сзади справа']]){
 const lock=g.describe(p('ID_WINDOW_LOCK_STATUS',1,area));
 assert(lock.title.includes(zone));
 assert.equal(lock.text,'Включена');
 assert.equal(g.describe(p('ID_WINDOW_LOCK_STATUS',0,area)).text,'Выключена');
}
for(const area of [0,1,65536])assert(!g.describe(p('ID_WINDOW_LOCK_STATUS',0,area)).known);
assert.equal(g.describe(p('ID_OTHER_WIRELESS_CHARGE_FEED_BACK',2,1)).text,'Идёт зарядка');
assert(!g.describe(p('ID_OTHER_WIRELESS_CHARGE_FEED_BACK',2,2)).known);
assert(!g.describe(p('ID_OTHER_WIRELESS_CHARGE_FEED_BACK',0,1)).known);
for(const [code,label] of ['Выключено','Включено','Включено','Недоступно'].entries())
 assert.equal(g.describe(p('ID_DRIVE_CST_MODE_SWITCH',code)).text,label);
assert(!g.describe(p('ID_DRIVE_CST_MODE_SWITCH',4)).known);
assert(g.describe(p('ID_LIGHT_POSNLI_STATUS',[1,1,0,0])).text.includes('2 из 4'));
for(const bad of [[1,1,1],[1,1,0,255],[true,0,0,0]])assert(!g.describe(p('ID_LIGHT_POSNLI_STATUS',bad)).known);

const regenKey='ID_ENERGY_RECYCLER_PERCENT_VALUE';
for(const [raw,pos] of [[1,50],[2,100],[3,0],[13,10],[53,50],[103,100],[104,0]]){
 const d=g.describe(p(regenKey,raw));assert(d.known);assert.equal(d.text,String(pos));assert.equal(d.unit,'%');
}
for(const [key,pairs] of [
 [regenKey,[[13,'10']]],['ID_DRIVE_BRAKING_MODE',[[1,'Стандарт'],[2,'Спорт']]],
 ['ID_DRAG_MODE_ACTIVATE_STATUS',[[1,'Выключен'],[2,'Включён']]]
]){
 for(const [v,t] of pairs)assert.equal(g.describe(p(key,v)).text,t);
 for(const bad of [0,1.5,105,255,-200,true,null,[1]])assert(!g.describe(p(key,bad)).known);
 assert(!g.describe(p(key,1,4)).known);assert(!g.describe({...p(key,1),source:'meter'}).known);
}
for(const key of ['ID_WIPER_HARD_REPAIR_STATUS','ID_WINDOW_LOCK_STATUS']){
 const lock=key==='ID_WINDOW_LOCK_STATUS',a=Array(lock?4:8).fill(0);a[1]=1;
 assert.equal(g.describe(p(key,a)).text,lock?'Блокировка не отмечена':'Выключено');
 a[0]=1;assert.equal(g.describe(p(key,a)).text,lock?'Блокировка отмечена':'Включено');
 for(const bad of [a.slice(1),a.concat(0),[],0,[null,...a.slice(1)],[2,...a.slice(1)]])assert(!g.describe(p(key,bad)).known);
 assert(!g.describe(p(key,a,65536)).known);
}
assert(g.describe(p('ID_WINDOW_LOCK_STATUS',0,65536)).title.includes('люка'));
for(const key of ['ID_ENERGY_VEHICLE_CNSE_STATUS','ID_ENERGY_VEHICLE_FUEL_STATUS','ID_ENERGY_BCU_STATUS','ID_ENERGY_PTLAMP_STATUS']){
 const packet=p(key,Array(40).fill(0));assert(g.isSourcePacket(packet));assert.equal(g.describe(packet).quality,'packet');
 assert(!g.isSourcePacket({...packet,status:'unavailable'}));assert(!g.isSourcePacket({...packet,area:1}));
 assert(g.expand([packet]).some(x=>x.origin?.key===key));
}
console.log('Drive settings, wiper service, window lock and source packets OK');

for(const manual of [false,true]){
 const original=[p('ID_WIPER_REAR_REPAIR_INFO',Array(8).fill(0)),p('ID_WIPER_HARD_REPAIR_STATUS',Array(8).fill(0))];
 const shown=g.expand(original,manual);
 assert.equal(shown.length,1);assert.equal(shown[0].key,'ID_WIPER_HARD_REPAIR_STATUS');
 assert.equal(g.describe(shown[0]).text,'Выключено');assert.equal(original.length,2);
}
assert(g.describe(p('ID_WINDOW_LOCK_STATUS',[0,1,1,1])).explanation.includes('три других стекла'));

const keyPacket='ID_DOOR_KEY_SET_STATUS';
for(const mode of [0,1,2,3])for(const trunk of [0,1]){
 const a=Array(19).fill(0);a[1]=mode;a[9]=trunk;a[10]=1-trunk;
 const source=p(keyPacket,a),out=g.expand([source]);
 assert.equal(out.length,4);assert.equal(g.describe(source).quality,'packet');
 const [near,leave,boot]=out.slice(1);
 assert(out.slice(1).every(s=>s.group==='body'&&g.describe(s).known));
 assert.equal(g.describe(near).text,mode>=2?'Включена':'Выключена');
 assert.equal(g.describe(leave).text,mode%2?'Включено':'Выключено');
 assert.equal(g.describe(boot).text,trunk?'Включено':'Выключено');
 assert.equal(boot.origin.index,9);assert.equal(a[10],1-trunk);
 for(const s of [near,leave,boot])for(const origin of [{...s.origin,index:10},{...s.origin,key:'wrong'},{...s.origin,area:4}])
  assert(!g.describe({...s,origin}).known);
}
for(const bad of [Array(18).fill(0),Array(20).fill(0),...[-200,4,255,null,false,'0',0.1].map(v=>Array(19).fill(v))])
 assert(g.expand([p(keyPacket,bad)]).slice(1).every(s=>!g.describe(s).known));
assert.equal(g.expand([p(keyPacket,Array(19).fill(0),4)]).length,1);
assert(g.expand([{...p(keyPacket,Array(19).fill(0)),status:'deferred'}]).slice(1).every(s=>!g.describe(s).known));
console.log('Key settings: all combinations, shifted slot, invalid packets and origin checks OK');

const onlyManual=[p('ID_TRAIL_MODE',0),p('ID_WINDOW_LOCK_STATUS',0,65536),
 ...['AD_AEBActive','AD_FCTBActive','AD_RCTBActive','ADS_OAStatus'].map(key=>({source:'meter',topic:'0x8009',key,status:'ok',value:0}))];
const stillVisible=[p('ID_DRAG_MODE_ACTIVATE_STATUS',1),p('ID_WINDOW_POSITION',1,65536),
 p('ID_WINDOW_LOCK_STATUS',[0,0,0,0]),...[64,256,1024].map(area=>p('ID_WINDOW_LOCK_STATUS',0,area))];
const mixed=[...onlyManual,...stillVisible];
assert.deepStrictEqual(g.expand(mixed),stillVisible);
assert.deepStrictEqual(g.expand(mixed,true),mixed);
assert.equal(g.describe(g.expand(mixed)[0]).text,'Выключен');
assert.equal(g.describe(g.expand(mixed)[1]).text,'Закрыто');
console.log('216–221: manual only, actual towing status and roof position retained');

const engineReady=v=>p('ID_DRIVE_READY_STATUS',v);
const lampReady=v=>({source:'meter',topic:'0x8002',key:'led.ready',status:'ok',value:v});
for(const manual of [true,false]){
 for(const [main,lampValue,expected] of [[1,1,'Готов к движению'],[0,'0','Не готов к движению'],[-200,1,'Готов к движению'],[0,255,'Не готов к движению'],[0,1,'Показания расходятся']]){
  const data=[lampReady(lampValue),engineReady(main)];
  const merged=g.expand(data,manual);
  assert.equal(merged.length,1);assert.equal(merged[0].group,'drive');
  const d=g.describe(merged[0]);assert.equal(d.text,expected);
  assert.equal(d.known,expected!=='Показания расходятся');
  assert(!data.some(x=>x.readyReading));
 }
 const fallback=g.expand([lampReady(0)],manual)[0];
 assert(fallback.readyReading);assert.equal(g.describe(fallback).title,'Готовность к движению');
 assert.equal(g.expand([engineReady(1),{...lampReady(0),topic:'0x8001'}],manual).length,2);
 assert(!g.describe(g.expand([engineReady(-200),lampReady(255)],manual)[0]).known);
}
console.log('READY: one reading, source fallback, conflicts and scope OK');
