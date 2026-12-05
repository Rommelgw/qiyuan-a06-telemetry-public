/* Shared, source-bound reading guide. No vehicle calls. */
(function(root){'use strict';
const labels={
'soc.soc':['Заряд батареи','%'],'mileage.dtedisplay':['Запас хода на электричестве','км'],'fuel_left_dte':['Запас хода на бензине','км'],'fuel_left_percent':['Топливо в баке','%'],'speed.speedval':['Скорость','км/ч'],'temperature':['Наружная температура','°C'],'mileage_total':['Суммарный запас хода','км'],'mileage.odo':['Поле пробега приборки',''],'gear.gear':['Положение селектора',''],'drvmode':['Режим движения',''],'charge.soc':['Заряд в зарядном экране','%'],'charge.range':['Запас хода в зарядном экране','км'],
'ID_DRIVE_TOTAL_MILE_VALUE':['Общий пробег','км',0.1], 'ID_ENERGY_REMAINING_MILEAGE_STATE':['Запасы хода — исходный массив',''],
'ID_ENERGY_VEHICLE_FUEL_STATUS':['Состояние топливной системы',''],'ID_ENERGY_BCU_STATUS':['Состояние блока батареи',''],'ID_ENERGY_HV_BATT_STATUS':['Высоковольтная батарея',''],
'ID_AC_AUTO_MODE':['Автоматический режим климата',''],'ID_AC_CIRCLE_MODE':['Рециркуляция воздуха',''],'ID_AC_TMP_VALUE':['Заданная температура','°C'],'ID_AC_FAN_SPEED_VALUE':['Уровень вентилятора',''],'ID_AC_ON_SWITCH':['Состояние кондиционера',''],'ID_AC_FRONT_MODE':['Режим переднего климата',''],'ID_AC_TEMP_REGION_SYNC_MODE':['Синхронизация климатических зон',''],'ID_AC_MAX_REFRIGERATION_MODE':['Максимальное охлаждение',''],'ID_AC_MAX_HOT_MODE':['Максимальный обогрев',''],'ID_MIRROR_DEFROSTER_STATUS':['Обогрев / обдув стекла — исходный код',''],
'ID_DOOR_OPEN_STATUS':['Состояние дверей',''],'ID_WINDOW_LOCK_STATUS':['Блокировка стеклоподъёмников',''],'ID_DOOR_CHILD_LOCK_STATUS':['Детский замок',''],'ID_DOOR_UNLOCK_MODE':['Режим разблокировки дверей',''],'ID_DOOR_PARKING_LOCK_STATUS':['Автоматическое отпирание при парковке',''],'ID_MIRROR_AUTO_FOLD_STATUS':['Автоматическое складывание зеркал',''],
'ID_DRIVING_MODE':['Режим движения',''],'ID_DRIVE_GEAR_VALUE':['Состояние коробки передач',''],'ID_DRIVE_HDC_SWITCH':['Помощь при спуске',''],'ID_DRIVE_BRAKING_MODE':['Режим торможения',''],'ID_DRIVE_STEER_MODE':['Режим рулевого управления',''],'ID_ENERGY_EPB_STATUS':['Стояночный тормоз',''],'ID_ENERGY_RECYCLER_PERCENT_VALUE':['Рекуперация энергии',''],
'ID_LIGHT_FRONT_LIGHT_SWITCH':['Передние фары',''],'ID_LIGHT_LOBEAM_STATUS':['Ближний свет',''],'ID_LIGHT_HIBEAM_STATUS':['Дальний свет',''],'ID_LIGHT_REAR_FOG_SWITCH':['Задний противотуманный свет',''],'ID_LIGHT_DAY_RUNNING_SWITCH':['Дневные ходовые огни',''],'ID_LIGHT_TOP_TO_DOOR_SWITCH':['Свет салона при открытии дверей',''],
'ID_SEAT_LEARN_STATUS':['Калибровка сиденья',''],'ID_SEAT_SEAT_IN_OUT':['Комфортная посадка водителя',''],'ID_SEAT_SECOND_ROW_IN_OUT':['Комфортная посадка второго ряда',''],'ID_SEAT_COMFORTABLE_INOUT_SWITCH':['Комфортная посадка пассажира',''],'ID_SEAT_COMFORT_IN_OUT_RUN_STATUS':['Состояние комфортной посадки',''],
'ID_ENERGY_WIRELESS_CHRG_SWITCH':['Беспроводная зарядка',''],'ID_SCREEN_ROTATE_ADJUST_VALUE':['Положение экрана','']};
Object.assign(labels,{
'ID_DRIVE_REEV_TOTAL_MILE_VALUE':['Накопленные пробеги электро и ДВС',''],
'vehicle.drive.totalMileageElectricity':['Накопленный пробег на электро','км'],
'vehicle.drive.totalMileageFuel':['Накопленный пробег с ДВС','км'],
'vehicle.drive.totalVoltage':['Напряжение тяговой батареи','В'],
'vehicle.drive.totalCurrent':['Индикатор тока HMI — неполный диапазон','А'],
'vehicle.drive.averageTemperature':['Средняя температура батареи','°C'],
'ID_OTHER_TANK_TURN_SWITCH':['Шасси и система стабилизации ESP',''],
'ID_DRIVE_ENGINE_RUN_STATUS':['Состояние силовой установки',''],
'ENV_OUTSIDE_TEMPERATURE':['Наружная температура','°C'],
'HVAC_TEMPERATURE_CURRENT':['Температура салона — исходное значение',''],
'HVAC_TEMPERATURE_SET':['Заданная температура — исходное значение',''],
'ID_DOOR_TRUNK_STATUS':['Состояние багажника',''],
'ADS_OAStatus':['Подсказка ассистента движения · OA',''],
'AD_AEBActive':['Автоматическое экстренное торможение (AEB)',''],
'AD_FCTBActive':['Торможение при поперечном движении спереди (FCTB)',''],
'AD_RCTBActive':['Торможение при поперечном движении сзади (RCTB)',''],
'FunSafe_WarningIdx':['Код предупреждения функциональной безопасности',''],
'limitspeed':['Ограничение скорости — исходный код',''],
'front_calc_pvalue':['Опорное давление передней оси — не датчик колеса',''],
'rear_calc_pvalue':['Опорное давление задней оси — не датчик колеса',''],
'ID_AC_INNER_PM_VALUE':['Частицы в салоне — требует проверки датчика',''],
'ID_AC_INNER_CO2_VALUE':['CO₂ в салоне — требует проверки датчика','']});
const tireLabels={'tpmsfl.p':'Переднее левое','tpmsfr.p':'Переднее правое','tpmsrl.p':'Заднее левое','tpmsrr.p':'Заднее правое'};
for(const [k,v] of Object.entries(tireLabels))labels[k]=['Давление · '+v.toLowerCase(),'бар'];

Object.assign(labels,{
 'ID_WINDOW_POSITION':['Открытие окна',''],
 'ID_OTHER_WIRELS_CHARGE_STATUS':['Беспроводная зарядка · настройка',''],
 'ID_LIGHT_REAR_FOG_SWITCH':['Задний противотуманный свет · настройка','']
});
const explanations={
 'soc.soc':'Какую долю заряда показывает автомобиль. Это не здоровье батареи и не её ёмкость в кВт⋅ч.',
 'mileage.dtedisplay':'Оценка оставшегося пути на электричестве. Она меняется с условиями поездки и не гарантирует указанное расстояние.',
 'fuel_left_dte':'Оценка автомобиля, сколько ещё можно проехать на бензине. Это не пробег двигателя за всё время.',
 'fuel_left_percent':'Оставшееся топливо в процентах по данным машины. Литры по этому числу не вычисляются.',
 'ID_DRIVE_TOTAL_MILE_VALUE':'Накопленный общий пробег автомобиля. Не вычисляется нашим приложением и не зависит от GPS.',
 'ID_DRIVE_REEV_TOTAL_MILE_VALUE':'Накопленный пробег на электричестве и с ДВС за всё время. Автомобиль передаёт оба счётчика в десятых долях километра.',
 'ID_AC_TMP_VALUE':'Температура, которую попросили поддерживать настройкой климата. Это не измеренная температура воздуха в салоне.',
 'ID_AC_FAN_SPEED_VALUE':'Выбранная ступень вентилятора: 0–9. Это не обороты в минуту и не процент мощности.',
 'ID_DOOR_OPEN_STATUS':'Положение двери в момент замера. Замок и положение двери определяются отдельно.',
 'ID_WINDOW_POSITION':'Насколько открыто окно по шкале штатного приложения. 0% — закрыто, 100% — полностью открыто. Это не точный размер щели в сантиметрах.',
 'ID_LIGHT_REAR_FOG_SWITCH':'Положение переключателя заднего противотуманного света.',
 'ID_OTHER_WIRELS_CHARGE_STATUS':'Разрешена ли работа беспроводной зарядки. «Включена» не означает, что телефон лежит на площадке и получает энергию.',
 'temperature':'Температура снаружи по данным машины на момент чтения.',
 'ENV_OUTSIDE_TEMPERATURE':'Наружная температура из отдельного свойства автомобиля. Может обновляться не одновременно с приборкой.',
 'HVAC_TEMPERATURE_CURRENT':'Потенциальный датчик температуры салона. В штатном коде есть неоднозначный пересчёт; до сверки градусы не показываются.',
 'ID_ENERGY_BCU_STATUS':'Пакет нескольких сигналов блока батареи. Индексы массива ещё не расшифрованы: это не одно измерение и не список ошибок.',
 'ID_DRIVE_ENGINE_RUN_STATUS':'Пакет из 24 значений. Штатное приложение использует часть полей для проверки доступности специального режима ДВС. Единицы меняющихся полей пока неизвестны.',
 'ID_OTHER_TANK_TURN_SWITCH':'В пакете 45 полей. Штатная система использует одно из них для комфортного торможения CST. Его настройка уже показана отдельно. Остальные числа пока нельзя надёжно перевести в показания.',
 'speed.speedval':'Поле скорости приборки. Масштаб этого пути ещё не подтверждён, поэтому оно не используется как спидометр.',
 'ADS_OAStatus':'Статус подсказки на штатном экране. Вместе с ним система передаёт направление и расстояния. Какой манёвр обозначают коды, пока неизвестно.',
 'AD_AEBActive':'Сигнал экстренного торможения при угрозе столкновения. Коды A06 пока не подтверждены. Краткое срабатывание между замерами могло не попасть в снимок.',
 'AD_FCTBActive':'Сигнал автоматического торможения, когда кто-то пересекает путь перед автомобилем. Коды A06 пока не подтверждены. Краткое срабатывание между замерами могло не попасть в снимок.',
 'AD_RCTBActive':'Сигнал автоматического торможения, когда кто-то пересекает путь позади автомобиля. Коды A06 пока не подтверждены. Краткое срабатывание между замерами могло не попасть в снимок.',
 'FunSafe_WarningIdx':'Код предупреждения от системы функциональной безопасности автомобиля. Расшифровка кодов пока неизвестна. По нулю нельзя судить об исправности систем.',
 'limitspeed':'Исходный код ограничения скорости. Большие служебные числа не переводятся в км/ч.',
 'ID_AC_INNER_PM_VALUE':'Поле частиц в салоне. Наличие датчика зависит от комплектации. Единицы измерения неизвестны.',
 'ID_AC_INNER_CO2_VALUE':'Поле CO₂ в салоне. Нули без проверки датчика не означают чистый воздух.'
};

Object.assign(explanations,{
 ID_ENERGY_BCU_STATUS:'Пакет блока тяговой батареи. Ниже отдельно показаны найденные поля зарядки и подогрева. Сам массив не является одним измерением или списком ошибок.',
 ID_ENERGY_VEHICLE_FUEL_STATUS:'Пакет счётчиков и расхода топлива. Расход за текущую поездку рассчитан автомобилем и показан отдельно.',
 ID_ENERGY_VEHICLE_CNSE_STATUS:'Пакет электрического расхода. Для текущей поездки установлены отдельный элемент и шкала кВт⋅ч/100 км. Другие элементы массива могут иметь другую кодировку.',
 ID_EV_CHARGE_PORT_OPEN:'Положение крышки зарядного разъёма. Открытая крышка не означает подключённый кабель или начавшуюся зарядку.',
 ID_ENERGY_RECYCLER_PERCENT_VALUE:'Настройка рекуперации — замедления с возвратом энергии при отпускании педали. Это код режима, а не готовый процент.',
 ID_AC_ON_SWITCH:'При включённом A/C климатическая установка может охлаждать и осушать воздух.',
 ID_AC_TEMP_REGION_SYNC_MODE:'При включённой синхронизации климатические зоны используют связанную настройку температуры. Это настройка, а не измерение температуры.',
 ID_AC_MAX_REFRIGERATION_MODE:'Режим максимально интенсивного охлаждения салона. Показывает выбранный режим климата, а не фактическую мощность.',
 ID_ENERGY_EPB_STATUS:'Пакет состояний электрического стояночного тормоза. Отдельные элементы ещё не сопоставлены с состояниями «затянут» и «отпущен».',
 ID_SEAT_LEARN_STATUS:'Служебное состояние обучения крайним положениям кресла. Не показывает температуру или обогрев сиденья.',
 ID_SEAT_COMFORTABLE_INOUT_SWITCH:'Настройка перемещения кресла для удобного входа и выхода. Не означает, что кресло движется в момент снимка.',
 ID_SEAT_SEAT_IN_OUT:'Настройка комфортной посадки водителя: кресло может отъезжать при выходе. Таблица кодов пока не подтверждена.',
 ID_DRIVING_MODE:'Выбранный режим движения. Его кодировка зависит от штатного канала; не угадываем Eco/Comfort/Sport по номеру.',
 ID_LIGHT_FRONT_LIGHT_SWITCH:'Настройка переднего света, которая может включать автоматический режим. Не равна факту включения ближнего света.',
 ID_DOOR_CHILD_LOCK_STATUS:'Детский замок запрещает открывать заднюю дверь из салона. Для каждой стороны машина передаёт отдельное состояние.',
 ID_WINDOW_LOCK_STATUS:'При включённой блокировке пассажир не может управлять стеклом со своей двери.',
 ID_MIRROR_AUTO_FOLD_STATUS:'Настройка автоматического складывания зеркал. Это не текущее положение зеркал.',
});
Object.assign(labels,{ID_ENERGY_VEHICLE_FUEL_STATUS:['Расход топлива и счётчики',''],ID_ENERGY_VEHICLE_CNSE_STATUS:['Электрический расход и счётчики',''],ID_ENERGY_BCU_STATUS:['Тяговая батарея: составной пакет',''],ID_ENERGY_RECYCLER_PERCENT_VALUE:['Режим рекуперации','']});
const groups={energy:'Энергия и зарядка',drive:'Движение',body:'Двери, окна и кузов',climate:'Климат',seats:'Сиденья',tires:'Шины',lights:'Освещение',assist:'Помощники',other:'Другие сигналы'};
const windows={16:'Переднее левое окно',64:'Переднее правое окно',256:'Заднее левое окно',1024:'Заднее правое окно',65536:'Люк'};
const doors={1:'Передняя левая дверь',4:'Передняя правая дверь',16:'Задняя левая дверь',64:'Задняя правая дверь'};
const definitions={};
function def(key,source,areas,title,explanation,read,topic){definitions[key]={source,areas,title,explanation,read,topic};}
const num=v=>(typeof v==='number'||typeof v==='string'&&/^-?\d+(\.\d+)?$/.test(v))&&Number.isFinite(Number(v))?Number(v):null;
const enumRead=values=>n=>Number.isInteger(n)&&Object.hasOwn(values,n)?{text:values[n],unit:''}:null;
const measure=(lo,hi,unit,scale=1)=>n=>n!==null&&n>=lo&&n<=hi?{text:new Intl.NumberFormat('ru-RU',{maximumFractionDigits:2}).format(n*scale),unit}:null;
for(const [key,unit,lo,hi] of [['soc.soc','%',0,100],['fuel_left_percent','%',0,100],['mileage.dtedisplay','км',0,65534],['fuel_left_dte','км',0,65534],['temperature','°C',-60,85],...Object.keys(tireLabels).map(k=>[k,'бар',0,10])])def(key,'meter',null,labels[key][0],tireLabels[key]?'Давление в конкретном колесе на момент снимка. Не заменяет штатные предупреждения TPMS.':explanations[key],measure(lo,hi,unit),'0x8001');
def('ID_DRIVE_TOTAL_MILE_VALUE','property',[0],'Общий пробег',explanations.ID_DRIVE_TOTAL_MILE_VALUE,n=>Number.isInteger(n)?measure(0,4294967293,'км',0.1)(n):null);
def('ENV_OUTSIDE_TEMPERATURE','property',[0],'Наружная температура',explanations.ENV_OUTSIDE_TEMPERATURE,measure(-60,85,'°C'));
def('ID_DRIVE_REEV_TOTAL_MILE_VALUE','property',[0],'Пробег на электро и с ДВС',explanations.ID_DRIVE_REEV_TOTAL_MILE_VALUE,(_,s)=>{
 const a=s.value,total=s.odometerRaw;
 if(!Array.isArray(a)||a.length!==2||!a.every(x=>Number.isInteger(x)&&x>=0&&x<4294967294))return null;
 if(!Number.isInteger(total)||total<0||total>=4294967294||Math.abs(a[0]+a[1]-total)>10||(total>0&&a[0]+a[1]===0))return null;
 const miles=a.map(x=>x/10),format=x=>x.toLocaleString('ru-RU');
 return {miles,text:'Электро '+format(miles[1])+' км · ДВС '+format(miles[0])+' км',unit:''};
});
const ready=enumRead({0:'Не готов к движению',1:'Готов к движению'});
const readyHelp='READY показывает, готова ли силовая установка к движению. Автомобиль может стоять в P и быть готовым к движению.';
def('ID_DRIVE_READY_STATUS','property',[0],'Готовность к движению',readyHelp,ready);
def('led.ready','meter',null,'Готовность к движению',readyHelp,ready,'0x8002');
// Keep the selected source intact for inspection. Both original values stay in the raw snapshot.
function mergeReady(signals){
 const primary=s=>s.source==='property'&&s.key==='ID_DRIVE_READY_STATUS'&&s.area===0;
 const indicator=s=>s.source==='meter'&&s.key==='led.ready'&&s.topic==='0x8002';
 const main=signals.find(primary),lamp=signals.find(indicator);
 if(!main&&!lamp)return signals;
 const valid=s=>s?.status==='ok'&&ready(num(s.value))!==null;
 const selected=valid(main)?main:valid(lamp)?lamp:main||lamp;
 const conflict=valid(main)&&valid(lamp)&&num(main.value)!==num(lamp.value);
 const merged={...selected,group:'drive',readyReading:true,readyConflict:conflict};
 return signals.filter(s=>s===selected||(!primary(s)&&!indicator(s))).map(s=>s===selected?merged:s);
}
def('ID_SEAT_PERSON_DETECTION','property',[1,4,16,64],'Занятость кресла',
 'Датчик определяет нагрузку на кресло в момент снимка. Он может среагировать на вещи. По этому показанию нельзя определить, пристёгнут ли человек.',
 enumRead({0:'Занято',1:'Свободно'}));
def('led.front_seatbelt','meter',null,'Предупреждение о передних ремнях',
 'Общий индикатор переднего ряда на приборной панели. Не указывает, к какому именно креслу относится предупреждение.',
 enumRead({0:'Индикатор погашен',1:'Индикатор горит'}),'0x801a');
def('led.psg_seat_belt_sts','meter',null,'Индикатор ремня переднего пассажира',
 'Штатная система реагирует на ненулевой код этого индикатора. По нулю нельзя отличить свободное кресло от пристёгнутого пассажира.',null,'0x8002');
def('led.rear_seatbelt','meter',null,'Индикатор ремней заднего ряда',
 'Один из сигналов напоминания о ремнях заднего ряда. Для вывода предупреждения штатный экран дополнительно проверяет мигание индикатора. Отдельные ремни здесь не различаются.',null,'0x801a');
def('led.airbag','meter',null,'Индикатор подушек безопасности',
 'Сигнал контрольной лампы на приборной панели. По одному коду нельзя оценить исправность подушек безопасности.',null,'0x801a');
def('ID_DRIVE_AUTO_HOLD_STATE','property',[0],'Auto Hold',
 'Настройка автоматического удержания автомобиля после остановки. Показывает, включена ли функция.',(_,s)=>{
 const a=s.value;
 if(!Array.isArray(a)||a.length!==3||a[0]!==1||![0,1].includes(a[1]))return null;
 return {text:a[1]===1?'Включён':'Выключен',unit:''};
});
def('ID_ESC_SWITCH','property',[0],'Система стабилизации ESP',
 'Настройка системы, которая помогает сохранять устойчивость автомобиля.',enumRead({0:'Выключена',1:'Включена'}));
def('ID_DRIVE_TCS_FAIR_REASON','property',[0],'Предупреждение ESP и TCS',
 'Сообщение о неисправности системы стабилизации или противобуксовочной системы на момент снимка.',
 enumRead({0:'Нет сообщения о неисправности',1:'Есть сообщение о неисправности'}));
def('led.absfail','meter',null,'Индикатор неисправности ABS',
 'Контрольная лампа антиблокировочной системы. По нулевому коду нельзя подтвердить исправность ABS.',null,'0x801a');
def('led.brksyserr','meter',null,'Индикатор неисправности тормозной системы',
 'Предупреждение на приборной панели. По нулевому коду нельзя подтвердить исправность тормозов.',null,'0x8002');
def('ID_EV_CHARGE_PORT_OPEN','property',[0],'Крышка зарядного порта',
 explanations.ID_EV_CHARGE_PORT_OPEN,enumRead({1:'Открыта',2:'Закрыта'}));
// Names inferred from the instrument cluster keys. A nonzero value is a reason to check the cluster.
const clusterLamps=[
 ['led.oilpressure','Давление масла','Индикатор давления масла в двигателе. Само давление в этом поле не передаётся.'],
 ['led.mil','Двигатель · Check Engine','Контрольный индикатор двигателя. Причину предупреждения по нему определить нельзя.'],
 ['led.coolant','Система охлаждения','Общий индикатор охлаждения. Какой именно контур он отслеживает, пока неизвестно.'],
 ['led.emscoolant','Охлаждение ДВС','Предположительно относится к охлаждению двигателя. Температуру жидкости этот сигнал не показывает.'],
 ['led.powertrain','Силовая установка','Общий индикатор силовой установки. Конкретный узел в этом поле не указан.'],
 ['led.pwrlim','Ограничение мощности','Индикатор ограничения доступной мощности. Величина ограничения неизвестна.'],
 ['led.epsfailr','Усилитель руля · красный','Предположительно красный индикатор электроусилителя руля.'],
 ['led.epsfaily','Усилитель руля · жёлтый','Предположительно жёлтый индикатор электроусилителя руля.'],
 ['led.syserrr','Системное предупреждение · красное','Предположительно красный общий индикатор. Уточните сообщение на приборной панели.'],
 ['led.syserry','Системное предупреждение · жёлтое','Предположительно жёлтый общий индикатор. Уточните сообщение на приборной панели.']
];
for(const [pressureKey,position] of Object.entries(tireLabels)){
 const key=pressureKey.replace(/\.p$/,'.w');
 clusterLamps.push([key,position+' колесо · TPMS',
  'Индикатор предупреждения по давлению в этом колесе. Шкала кодов приборной панели пока неизвестна. Давление в барах показано отдельно.','0x8001']);
}
clusterLamps.push(
 ['led.ipuerr','Индикатор IPU','Сигнал приборной панели. Назначение блока IPU и значения кодов для этой комплектации пока неизвестны.'],
 ['led.tpms','Контроль давления в шинах · TPMS','Общий индикатор системы контроля шин. По нему нельзя определить, к какому колесу относится сообщение.'],
 ['led.epbfail','Неисправность стояночного тормоза · EPB','Предупреждение электрического стояночного тормоза. Включение самого тормоза отображается отдельно.','0x801a'],
 ['led.fcolloff','Отключение предупреждения о столкновении','Индикатор отключения предупреждения о фронтальном столкновении. Точное значение кода нужно сверить с приборной панелью.']
);
const lampKeys=new Set(clusterLamps.map(([key])=>key));
for(const [key,label,help,topic='0x8002'] of clusterLamps)def(key,'meter',null,label,help,null,topic);
function lampRows(signals){
 return clusterLamps.map(([key])=>{
  const sample=signals.find(s=>s.source==='meter'&&s.topic===definitions[key].topic&&s.key===key);
  return {key,...describe(sample||{key,status:'unavailable'})};
 });
}
def('led.bat12err','meter',null,'Предупреждение об аккумуляторе 12 В',
 'Индикатор низковольтного аккумулятора на приборной панели. По коду 0 нельзя оценить его заряд или исправность.',null,'0x8002');
def('led.pwrbaterr','meter',null,'Предупреждение о тяговой батарее',
 'Индикатор высоковольтной батареи на приборной панели. По коду 0 нельзя оценить её ёмкость или исправность.',null,'0x8002');
def('led.epb','meter',null,'Стояночный тормоз','Состояние индикатора электрического стояночного тормоза на приборной панели в момент замера.',enumRead({0:'Индикатор погашен',1:'Индикатор горит'}),'0x801a');
// DriveModel.getVehSpd -> speedValue. Replicate the stock float conversion and validity range.
def('ID_DRIVE_SPEED_VALUE','property',[0],'Скорость автомобиля',
 'Скорость в момент опроса по данным автомобиля. Значение округлено до целого километра в час.', n=>{
  if(n===null || n<0)return null;
  const step=Math.fround(0.05625);
  const code=Math.round(Math.fround(Math.fround(n)/step));
  if(code>8190)return null;
  return {text:String(Math.round(Math.fround(code*step))),unit:'км/ч'};
});
def('ID_OTHER_FMHCFG_STATUS','property',[0],'Проводи меня домой',
 'Когда функция включена, фары освещают путь после выхода из автомобиля. Длительность задаётся отдельно.',
 enumRead({0:'Выключено',1:'Включено'}));
def('ID_OTHER_FMHCFG_TIME_VALUE','property',[0],'Проводи меня домой · таймер',
 'Сохранённая длительность подсветки. Таймер действует при включённой функции «Проводи меня домой».',
 enumRead({0:'10 с',1:'15 с',2:'30 с',3:'60 с'}));
def('ID_DRIVE_HDC_FUNC_STATE','property',[0],'Помощь при спуске',
 'Штатный экран показывает, включена ли помощь при спуске. Система помогает поддерживать скорость на крутом уклоне.',
 enumRead({0:'Выключена',1:'Включена',2:'Включена',3:'Неактивна'}));
def('ID_DOOR_CHILD_LOCK_STATUS','property',[16],'Детские замки задних дверей',
 explanations.ID_DOOR_CHILD_LOCK_STATUS,(_,s)=>{
  const a=s.value;
  if(!Array.isArray(a)||a.length!==4||![1,2].includes(a[2])||![1,2].includes(a[3]))return null;
  if(a[2]===a[3])return {text:a[2]===2?'Включены с обеих сторон':'Оба выключены',unit:''};
  return {text:a[2]===2?'Включён слева':'Включён справа',unit:''};
});
// DriveVpTopFragment maps 3..103 to slider positions, plus three preset codes.
def('ID_ENERGY_RECYCLER_PERCENT_VALUE','property',[0],'Уровень рекуперации',
 'Положение регулятора замедления при отпускании педали газа. 0 % соответствует минимуму, 100 % — максимуму. Сколько энергии вернулось в батарею, по этой настройке определить нельзя.',
 n=>{
  if(!Number.isInteger(n))return null;
  const position=n>=3&&n<=103?n-3:({104:0,1:50,2:100})[n];
  return position===undefined?null:measure(0,100,'%')(position);
 });
def('ID_DRIVE_BRAKING_MODE','property',[0],'Режим торможения',
 'Выбранная настройка отклика тормозов. Смягчение остановки CST настраивается отдельно.',
 enumRead({1:'Стандарт',2:'Спорт'}));
def('ID_DRAG_MODE_ACTIVATE_STATUS','property',[0],'Режим буксировки',
 'Состояние режима буксировки по штатному экрану шасси. Подключение прицепа по этому сигналу определить нельзя.',
 enumRead({1:'Выключен',2:'Включён'}));
// The first entry is the service setting. The stalk has its own entry.
const firstCode=(a,length,read)=>Array.isArray(a)&&a.length===length?read(a[0]):null;
def('ID_WIPER_HARD_REPAIR_STATUS','property',[0],'Сервисное положение передних дворников',
 'Режим для обслуживания и замены щёток. Обычная работа дворников здесь не отображается.',
 (_,s)=>firstCode(s.value,8,enumRead({0:'Выключено',1:'Включено'})));
Object.assign(labels,{
 ID_TRAIL_MODE:['Переключатель буксировки',''],
 ID_DOOR_KEY_SET_STATUS:['Настройки ключа и замков',''],
 ID_ENERGY_PTLAMP_STATUS:['Зарядка и индикаторы силовой установки','']
});
Object.assign(explanations,{
 ID_TRAIL_MODE:'Сигнал переключателя. Фактический режим показан отдельно в разделе движения.',
 ID_DOOR_KEY_SET_STATUS:'Пакет настроек ключа и замков. Три переключателя показаны отдельно в разделе кузова. Остальные поля пакета доступны для диагностики.',
 ID_ENERGY_PTLAMP_STATUS:'Исходный пакет приборной панели. Из него отдельно выведен статус зарядки.'
});
const windowLocks={
 0:'Передний левый стеклоподъёмник · признак блокировки',
 65536:'Движение люка',
 64:'Блокировка стекла · передний пассажир',
 256:'Блокировка стекла · сзади слева',
 1024:'Блокировка стекла · сзади справа'
};
const lockRead=enumRead({0:'Выключена',1:'Включена'});
def('ID_WINDOW_LOCK_STATUS','property',[0,64,256,1024],'Блокировка стеклоподъёмников',
 explanations.ID_WINDOW_LOCK_STATUS,(n,s)=>s.area===0
  ?firstCode(s.value,4,enumRead({0:'Блокировка не отмечена',1:'Блокировка отмечена'})):lockRead(n));
def('ID_OTHER_WIRELESS_CHARGE_FEED_BACK','property',[1],'Зарядка телефона на площадке',
 'Состояние передней беспроводной площадки в момент опроса. Разрешение зарядки задаётся отдельной настройкой.',
 enumRead({1:'Зарядка не идёт',2:'Идёт зарядка'}));
def('ID_DRIVE_CST_MODE_SWITCH','property',[0],'Комфортное торможение CST',
 'Функция смягчает остановку автомобиля. Здесь показано состояние переключателя CST на штатном экране.',
 enumRead({0:'Выключено',1:'Включено',2:'Включено',3:'Недоступно'}));
def('ID_LIGHT_POSNLI_STATUS','property',[0],'Габаритные огни',
 'Автомобиль передаёт состояние четырёх каналов габаритного освещения. Число показывает, сколько каналов включено.',(_,s)=>{
  const a=s.value;
  if(!Array.isArray(a)||a.length!==4||!a.every(v=>v===0||v===1))return null;
  const count=a.filter(v=>v===1).length;
  if(count===0)return {text:'Все выключены',unit:''};
  if(count===4)return {text:'Все включены',unit:''};
  return {text:'Включено каналов '+count+' из 4',unit:''};
});
const gearRead=enumRead({1:'P · Парковка',2:'R · Задний ход',4:'D · Движение вперёд'});
def('ID_DRIVE_GEAR_VALUE','property',[0],'Положение коробки передач','Режим селектора в момент замера. В D машина может стоять на месте.',(_,s)=>{
 const a=s.value;
 return Array.isArray(a)&&a.length===2&&a[1]===0?gearRead(a[0]):null;
});
def('gear.gear','meter',null,'Передача на приборной панели','Положение селектора по данным приборной панели. Этот сигнал можно сопоставить с показанием коробки передач.',gearRead,'0x8001');
def('ID_LIGHT_FRONT_LIGHT_SWITCH','property',[0],'Переключатель наружного света','В режиме «Авто» машина сама выбирает, когда включать фары. Фактическое состояние ближнего света показано отдельно.',enumRead({0:'Выключено',1:'Габаритные огни',2:'Ближний свет',3:'Авто'}));
for(const [side,name] of [['LEFT','Левый'],['RIGHT','Правый']]){
 def('ID_LIGHT_DAY_RUNNING_'+side+'_STATUS','property',[0],name+' дневной ходовой огонь','Состояние дневного ходового огня с этой стороны автомобиля. Положение переключателя света определяется отдельно.',enumRead({0:'Выключен',1:'Включён'}));
}
// Only unanimous, complete binary frames. No assumed lamp ordering or bulb health.
for(const [key,len,name,help] of [
 ['ID_LIGHT_LOBEAM_STATUS',2,'Фары ближнего света','Автомобиль сообщает состояние обеих фар. Режим «Авто» сам по себе не означает, что фары включены.'],
 ['ID_LIGHT_HIBEAM_STATUS',2,'Фары дальнего света','Состояние двух каналов дальнего света. Индикатор приборной панели может обновиться в другой момент.'],
 ['ID_LIGHT_REVERSE_STATUS',2,'Фонари заднего хода','Состояние фонарей при выборе задней передачи. Автомобиль при этом может стоять.'],
 ['ID_LIGHT_BREAK_STATUS',3,'Стоп-сигналы','Состояние трёх каналов стоп-сигналов. По ним нельзя определить, нажимает ли водитель педаль тормоза.']
])def(key,'property',[0],name,help,(_,s)=>{
 const a=s.value;
 if(!Array.isArray(a)||a.length!==len||!a.every(v=>v===a[0]))return null;
 return enumRead({0:'Выключены',1:'Включены'})(a[0]);
});
for(const [key,beam] of [['led.lowbeam','ближнего'],['led.highbeam','дальнего']]){
 def(key,'meter',null,'Индикатор '+beam+' света','Значок '+beam+' света на приборной панели. Состояние фар приходит отдельным сигналом.',enumRead({0:'Погашен',1:'Горит'}),'0x8002');
}
def('ID_DOOR_PARKING_LOCK_STATUS','property',[0],'Автоотпирание дверей в P','Настройка автоматического отпирания при парковке. Фактическое положение замков определяется отдельно.',enumRead({0:'Выключено',1:'Включено'}));
// SDA 1.3.4, IncallAirConditioner. Decode only the documented area and observed UI conventions.
const switchRead=enumRead({0:'Выключено',1:'Включено'});
for(const [key,area,name,help] of [
 ['ID_AC_AUTO_MODE',2,'Автоматический режим климата','В режиме AUTO климат сам регулирует обдув, чтобы поддерживать заданную температуру.'],
 ['ID_AC_ECO_MODE',2,'Экономичный режим климата','Режим ECO ограничивает расход энергии на климат. Он действует отдельно от режима движения.'],
 ['ID_AC_MAX_HOT_MODE',0,'Максимальный обогрев салона','Режим быстрого прогрева салона. Обычное отопление может работать и при выключенном максимальном обогреве.'],
 ['ID_AC_IONIZER_STATUS',2,'Ионизация воздуха','Настройка ионизатора в салоне. По ней нельзя судить о качестве воздуха или наличии датчика загрязнения.'],
 ['ID_AC_AUTO_AIR_CLEAN_STATUS',2,'Автоматическая очистка воздуха','Разрешено ли климатической системе самой включать очистку воздуха. Текущая работа очистителя определяется отдельно.'],
 ['ID_AC_AUTO_DRY',0,'Автоматическая просушка кондиционера','Настройка просушки климатической системы для удаления остаточной влаги. Она не показывает, идёт ли просушка сейчас.'],
 ['ID_AC_AUTO_DEFROST_SWITCH',2,'Автоматическое устранение запотевания','Разрешено ли климату автоматически убирать запотевание стекла. Текущий обдув лобового стекла показан отдельно.']
])def(key,'property',[area],name,help,switchRead);
def('ID_AC_CIRCLE_MODE','property',[0],'Забор воздуха','При рециркуляции система повторно использует воздух салона. При наружном заборе воздух поступает с улицы.',enumRead({0:'Рециркуляция',1:'С улицы',2:'Рециркуляция',3:'С улицы'}));
// The same numeric property drives two distinct climate buttons, depending on its area.
def('ID_MIRROR_DEFROSTER_STATUS','property',[2,32],'Устранение запотевания стёкол','Режим устранения запотевания в штатной панели климата.',switchRead);
// SDA 1.3.4 CarBodyHardwareModel normalizes 0/1/2/3 to 1/2/2/3 before SpecialModeHolder.
def('ID_OTHER_BDW_FCT_SWITCH','property',[0],'Просушка и очистка тормозных дисков',
 'Настройка удаления влаги и ржавчины с дисков. Она не показывает, идёт ли очистка сейчас.',
 enumRead({0:'Выключена',1:'Включена',2:'Включена',3:'Недоступна'}));
def('ID_DOOR_FRT_GATE_PHYSICS_STATUS','property',[0],'Капот',
 'Положение капота по штатному индикатору.',enumRead({1:'Открыт',2:'Закрыт'}));
def('ID_DOOR_TAIL_GATE_LOCK_STATUS','property',[0],'Блокировка багажника',
 'Состояние переключателя блокировки в штатных настройках. Положение самой крышки показано отдельно.',
 enumRead({0:'Выключена',1:'Включена'}));
// DoorModel checks 1..101 and subtracts one. Keep the discrete trunk indicator independent.
def('ID_DOOR_POS_VALUE','property',[536870912],'Степень открытия багажника',
 'Положение крышки по шкале привода от 0 % до 100 %. На главной используется отдельный индикатор открытия.',
 n=>Number.isInteger(n)&&n>=1&&n<=101?measure(0,100,'%')(n-1):null);
// Generic descriptions only. A deployment may supply its own supplementary catalogue.
const warningTexts={
 0:'Нет активного сообщения',2001:'Низкий заряд тяговой батареи',
 2087:'Критически малый запас хода',2513:'Ключ не обнаружен',
 2515:'Подключён зарядный кабель',2614:'Подключено внешнее питание',
 3549:'Для внешнего питания недостаточно заряда',3819:'Мощность внешнего питания ограничена',
 3820:'Внешнее питание недоступно во время быстрой зарядки',3821:'Для внешнего питания переведи селектор в P',
 3822:'Ошибка системы внешнего питания',3823:'Ошибка подключения внешнего питания AC',
 3824:'Проверь заземление зарядной станции',3825:'Ошибка зарядной станции',
 3888:'Нестабильное напряжение снижает скорость зарядки',3889:'Мощность станции ограничивает скорость зарядки'
};
def('warn.warningidx','meter',null,'Сообщение приборной панели',
 'Номер текстового сообщения в момент снимка. По нему нельзя судить обо всех неисправностях автомобиля.',
 enumRead(warningTexts),'0x8001');
def('ID_DOOR_TRUNK_STATUS','property',[0],'Положение крышки багажника','Положение крышки по штатному индикатору. Состояние замка определяется отдельно.',enumRead({1:'Открыт',2:'Закрыт'}));
def('ID_WINDOW_POSITION','property',Object.keys(windows).map(Number),'Положение окна',explanations.ID_WINDOW_POSITION,(n,s)=>{if(!Number.isInteger(n)||n<1||n>101)return null;const p=(s.area===65536?(n>=95?101:n<=5?1:n):n)-1;return {text:p===0?'Закрыто':p===100?'Полностью открыто':'Открыто на '+p+'%',unit:'',percent:p};});
def('ID_DOOR_OPEN_STATUS','property',Object.keys(doors).map(Number),'Положение двери',explanations.ID_DOOR_OPEN_STATUS,enumRead({1:'Открыта',2:'Закрыта'}));
for(const [key,area,title] of [['ID_AC_ON_SWITCH',1,'Кондиционер A/C'],['ID_AC_TEMP_REGION_SYNC_MODE',0,'Синхронизация температуры'],['ID_AC_MAX_REFRIGERATION_MODE',0,'Максимальное охлаждение'],['ID_LIGHT_REAR_FOG_SWITCH',0,'Задний противотуманный свет']])def(key,'property',[area],title,explanations[key],enumRead({0:'Выключено',1:'Включено'}));
def('ID_OTHER_WIRELS_CHARGE_STATUS','property',[1],'Беспроводная зарядка телефона',explanations.ID_OTHER_WIRELS_CHARGE_STATUS,enumRead({1:'Выключена',2:'Включена'}));
def('ID_AC_TMP_VALUE','property',[1,4],'Заданная температура',explanations.ID_AC_TMP_VALUE,n=>!Number.isInteger(n)||n<0||n>30?null:n===0||n===30?{text:n===0?'Минимум':'Максимум',unit:''}:measure(18,32,'°C')(18+(n-1)*0.5));
def('ID_AC_FAN_SPEED_VALUE','property',[1],'Вентилятор спереди',explanations.ID_AC_FAN_SPEED_VALUE,n=>Number.isInteger(n)&&n>=0&&n<=9?{text:n===0?'Выключен':n+' из 9',unit:''}:null);
// Ventilation settings measured on both rows of A06 SDA 1.3.4.
const ventLevels={0:0,75:1,85:2,90:3};
for(const [key,kind]of [['ID_SEAT_HEAT_LEVEL_VALUE','Подогрев'],['ID_SEAT_WIND_LEVEL_VALUE','Вентиляция']])def(key,'property',[1,4,16,64],kind+' сиденья','Выбранная интенсивность. Одно деление — слабая, два — средняя, три — максимальная.',n=>{
 if(!Number.isInteger(n)||n<0||n>100)return null;
 const heat=key==='ID_SEAT_HEAT_LEVEL_VALUE';
 let level;
 if(heat){
  if(n>0&&n<5)return null;
  level=n===0?0:n<=35?1:n<=70?2:3;
 }else{
  level=ventLevels[n];
  if(level===undefined)return null;

 }
 return {level,text:(heat?['Выключен','Слабый','Средний','Максимальный']:['Выключена','Слабая','Средняя','Максимальная'])[level],unit:''};
});
def('ID_SEAT_MASSAGE_SWITCH','property',[1,4,16,64],'Массаж сиденья','Показывает, включён ли массаж на этом кресле.',(_,s)=>{
 const v=Array.isArray(s.value)?s.value[15]:null;
 return v===1||v===2?{level:v-1,text:v===2?'Включён':'Выключен',unit:''}:null;
});
const reevKey='ID_ENERGY_REEV_OPER_STATUS';
const energyModes=enumRead({1:'Интеллектуальный',2:'Приоритет электротяги',3:'Гибридный'});
def('ID_ENERGY_MANAGER_MODE','property',[0],'Режим управления энергией',
 'Выбранная стратегия использования батареи и бензина. В гибридном режиме двигатель может останавливаться.',
 (_,s)=>Array.isArray(s.value)&&s.value.length===12?energyModes(s.value[3]):null);
def('ID_DRIVE_ACC_MODE','property',[0],'Настройка разгона',
 'Выбранный отклик автомобиля на нажатие педали акселератора.',enumRead({3:'Комфорт',1:'Стандарт',2:'Спорт'}));
def('ID_DRIVE_ENGINE_MODE_FEEDBACK_STATUS','property',[0],'Специальный режим ДВС',
 'Положение переключателя специального режима двигателя. Фактическую работу ДВС по нему определить нельзя.',
 enumRead({1:'Включён',2:'Выключен'}));
def('super_eco','meter',null,'Индикатор Super ECO',
 'Сигнал экономичного режима на приборной панели.',null,'0x8001');
function reevPacket(a){
 return Array.isArray(a)&&a.length===20&&a.some(x=>Number.isInteger(x)&&x>0);
}
def(reevKey,'property',[0],'Суммарный запас хода по данным автомобиля',
 'Общий запас хода из блока гибридной установки. На главной складываются два показания приборной панели, поэтому возможна разница в 1 км.',
 (_,s)=>{
  const a=s.value;
  if(!reevPacket(a)||![1,2,6].every(i=>Number.isInteger(a[i])&&a[i]>=0&&a[i]<=2046)||a[1]+a[2]!==a[6])return null;
  return {...measure(0,2046,'км')(a[6]),km:a[6]};
 });
// CarLockVM reads slots 1 and 10 after CarServiceUtil inserts a zero at slot 4.
// The unmodified 19-element Android property therefore uses slots 1 and 9.
const keySettings='ID_DOOR_KEY_SET_STATUS';
const components=[
 [keySettings,1,'key_near','Автоматика замков при приближении','Настройка реакции замков на приближение ключа. Показывает положение переключателя. По нему нельзя определить, заперты ли сейчас двери.'],
 [keySettings,1,'key_leave','Запирание при уходе','Автомобиль может автоматически запирать двери, когда вы уходите с ключом. Здесь показано, включена ли эта функция.'],
 [keySettings,9,'trunk_independent','Исключать багажник при запирании','Штатная настройка раздельного управления багажником и замками дверей. По ней нельзя судить, открыта ли крышка или заперт ли багажник сейчас.'],
 [reevKey,3,'fuel_liters','Остаток бензина в литрах','Оценка из блока гибридной установки. Используй как приблизительное значение.'],
 [reevKey,0,'fuel_used','Накопленный расход бензина','Счётчик из блока гибридной установки. Момент начала отсчёта неизвестен. Расход за текущую поездку показан отдельно.'],
 ['ID_ENERGY_VEHICLE_FUEL_STATUS',12,'fuel_trip','Расход топлива за поездку','Средний расход топлива текущей поездки по расчёту автомобиля, в литрах на 100 км. Это не мгновенный расход и не среднее за последние 10 км. Обновляется во время движения; границы поездки задаёт автомобиль.'],
 ['ID_ENERGY_VEHICLE_CNSE_STATUS',12,'electric_trip','Расход электроэнергии за поездку','Средний электрический расход текущей поездки по расчёту автомобиля, в кВт⋅ч на 100 км. Отрицательные значения допустимы штатной шкалой; это не расход из розетки. Границы поездки задаёт автомобиль.'],
 ['ID_ENERGY_PTLAMP_STATUS',24,'charging_display','Статус зарядки на штатном экране','Отдельное состояние, которое штатный экран использует для зарядки. Оно отличается от подключения кабеля. Нулевой код не доказывает отсутствие кабеля.'],
 ['ID_ENERGY_BCU_STATUS',6,'charge_ac','Зарядный кабель AC','Подключение кабеля переменного тока по данным блока батареи. Кабель может быть подключён, пока автомобиль ждёт начала зарядки.'],
 ['ID_ENERGY_BCU_STATUS',7,'charge_dc','Зарядный кабель DC','Подключение кабеля постоянного тока по данным блока батареи. Начало передачи энергии определяется по отдельному статусу зарядки.'],
 ['ID_ENERGY_BCU_STATUS',11,'battery_heat','Подогрев тяговой батареи','Режим подогрева тяговой батареи. Автомобиль передаёт коды от 0 до 5. Значения отдельных режимов пока неизвестны.'],
];
for(const [parent,index,key,title,explanation]of components)def('part.'+key,'derived',null,title,explanation,null);
// Each decoder is bound to the exact source array and index; unrelated derived fields cannot match.
function partRead(parent,index,reader){return (n,s)=>s.origin?.key===parent&&s.origin.area===0&&s.origin.index===index?reader(n):null;}
definitions['part.key_near'].read=partRead(keySettings,1,enumRead({0:'Выключена',1:'Выключена',2:'Включена',3:'Включена'}));
definitions['part.key_leave'].read=partRead(keySettings,1,enumRead({0:'Выключено',1:'Включено',2:'Выключено',3:'Включено'}));
definitions['part.trunk_independent'].read=partRead(keySettings,9,enumRead({0:'Выключено',1:'Включено'}));
definitions['part.fuel_liters'].read=partRead(reevKey,3,n=>Number.isInteger(n)&&n>=0&&n<=60?{text:'≈ '+n,unit:'л',liters:n}:null);
definitions['part.fuel_used'].read=partRead(reevKey,0,n=>Number.isSafeInteger(n)&&n>=0&&n<4294967294&&![65535,16777215,2147483647].includes(n)?{text:new Intl.NumberFormat('ru-RU',{maximumFractionDigits:1}).format(n/10),unit:'л'}:null);
definitions['part.fuel_trip'].read=partRead('ID_ENERGY_VEHICLE_FUEL_STATUS',12,n=>Number.isInteger(n)?measure(0,500,'л/100 км',0.1)(n):null);
definitions['part.electric_trip'].read=partRead('ID_ENERGY_VEHICLE_CNSE_STATUS',12,n=>Number.isInteger(n)&&n>=0&&n<=1000?measure(-50,50,'кВт⋅ч/100 км')(n/10-50):null);
// SystemUI's initial AC read and its callback disagree on code 4. Decode only shared codes.
function cableRead(codes){
 return n=>n===0?{text:'Не обнаружен',unit:'',connected:false}
  :codes.includes(n)?{text:'Подключён',unit:'',connected:true}:null;
}
def('ID_ENERGY_BCU_PARAMS_STATUS[5]','property',[0],'До конца зарядки','Оценка автомобиля на момент снимка. Может измениться при изменении мощности или температуры.',(n,s)=>
 s.id===1100154624&&s.timedCharge===true&&Number.isInteger(s.value)&&n>0&&n<8191?{text:String(n),unit:'мин',minutes:n}:null);
definitions['part.charge_ac'].read=partRead('ID_ENERGY_BCU_STATUS',6,cableRead([1,2,3]));
definitions['part.charge_dc'].read=partRead('ID_ENERGY_BCU_STATUS',7,cableRead([1,3,4]));
definitions['part.charging_display'].read=partRead('ID_ENERGY_PTLAMP_STATUS',24,enumRead({0:'Нет активного статуса',1:'Разъём подключён',2:'Идёт быстрая зарядка',3:'Идёт медленная зарядка',4:'Разъём подключён',5:'Разъём подключён',7:'Идёт быстрая зарядка',8:'Ожидание зарядки по расписанию'}));
function glassZone(s){
 if(s.source!=='property'||s.key!=='ID_MIRROR_DEFROSTER_STATUS')return null;
 if(s.area===2)return ['Обдув лобового стекла','Режим направленного обдува лобового стекла для устранения запотевания и обмерзания.'];
 if(s.area===32)return ['Обогрев заднего стекла','Состояние кнопки обогрева заднего стекла. По этому сигналу нельзя отдельно определить, греются ли зеркала.'];
 return null;
}
function title(s){
 if(s.source==='property'&&s.key==='ID_WINDOW_LOCK_STATUS'&&Object.hasOwn(windowLocks,s.area))return windowLocks[s.area];
 if(s.key==='ID_WINDOW_POSITION'&&s.source==='property'&&windows[s.area])return windows[s.area];if(s.key==='ID_DOOR_OPEN_STATUS'&&s.source==='property'&&doors[s.area])return doors[s.area];let t=definitions[s.key]?.title||labels[s.key]?.[0]||'Сигнал без подтверждённого названия';if(['ID_SEAT_PERSON_DETECTION','ID_SEAT_HEAT_LEVEL_VALUE','ID_SEAT_WIND_LEVEL_VALUE','ID_SEAT_MASSAGE_SWITCH'].includes(s.key))t+=' · '+({1:'водитель',4:'пассажир',16:'сзади слева',64:'сзади справа'}[s.area]||'неизвестная зона');if(s.key==='ID_AC_TMP_VALUE')t+=' · '+({1:'водитель',4:'пассажир'}[s.area]||'неизвестная зона');return t;}
function description(s){
 if(s.key==='ID_WINDOW_LOCK_STATUS'&&s.source==='property'){
  if(s.area===65536)return 'Сигнал работы привода люка. Код 0 сам по себе не означает, что люк закрыт. Положение люка показано в разделе окон.';
  if(s.area===0)return 'Штатная система передаёт отдельный признак блокировки для водительского окна. Общая блокировка пассажирских окон учитывает только три других стекла. Открытие окна показано отдельно.';
 }
 if(definitions[s.key])return definitions[s.key].explanation;if(explanations[s.key])return explanations[s.key];if(/^tpms.*\.t$/.test(s.key))return 'Поле температуры шины. Нулевые значения пока не подтверждены как реальные 0 °C.';if(s.key?.startsWith('led.'))return 'Сигнал индикатора приборной панели. Это состояние лампы, а не диагноз узла. Таблица кодов этого индикатора пока не подтверждена.';if(labels[s.key])return 'Назначение поля указано по штатному интерфейсу. Таблица кодов и поддержка этого режима на данной машине пока не подтверждены; ноль не означает автоматически «выключено».';return 'Назначение этого сигнала ещё не установлено. Числа могут быть служебными кодами или составным пакетом; использовать их как измерение нельзя.';}
function describe(s){const glass=glassZone(s);const base={title:glass?.[0]||title(s),explanation:glass?.[1]||description(s),group:glass?'climate':s.source==='meter'&&s.topic==='0x8002'&&['led.lowbeam','led.highbeam'].includes(s.key)?'lights':groups[s.group]?s.group:'other',text:'Значение не расшифровано',unit:'',known:false,quality:'unknown',reason:'Исходное значение доступно в подробностях.'};
 if(s.status!=='ok')return {...base,text:'Нет данных',quality:'unavailable',reason:'Источник не передал доступное значение'};
 const d=definitions[s.key],n=num(s.value);if([-200,-252,-255].includes(n)||(Array.isArray(s.value)&&s.value.length>0&&s.value.every(x=>[-200,-252,-255].includes(x))))return {...base,text:'Нет данных',quality:'unavailable',reason:'Источник вернул служебный код недоступности'};
 if(s.readyConflict&&s.readyReading)return {...base,text:'Показания расходятся',quality:'conflict',reason:'Сигнал силовой установки и индикатор READY дают разные ответы.'};
 if(isSourcePacket(s))return {...base,text:'Исходный пакет',quality:'packet',reason:s.key===keySettings?'Настройки замков показаны в разделе кузова.':'Отдельные показания выведены в разделе энергии.'};
 if(s.key==='part.battery_heat'&&s.source==='derived'&&s.origin?.key==='ID_ENERGY_BCU_STATUS'&&s.origin.area===0&&s.origin.index===11){
  if(!Number.isInteger(n)||n<0||n>5)return {...base,text:'Нет данных',quality:'unavailable',reason:'Код вне шкалы подогрева батареи'};
  return {...base,text:'Код режима '+n,reason:'По этому коду нельзя определить, включён ли подогрев.'};
 }
 if(lampKeys.has(s.key)&&s.source==='meter'&&s.topic===d.topic){
  if(!Number.isSafeInteger(n)||n<0||n>=255)
   return {...base,text:'Нет данных',quality:'unavailable',reason:'Неподдерживаемый код индикатора'};
  return {...base,text:'Код '+n,lampCode:n,reason:'Для этого индикатора показан код приборной панели.'};
 }
 if(!d||d.source!==s.source||d.areas&&!d.areas.includes(s.area)||d.topic&&d.topic!==s.topic||!d.read)return base;
 if(s.key==='warn.warningidx'&&Number.isSafeInteger(n)&&n>0&&!Object.hasOwn(warningTexts,n))
  return {...base,text:'Сообщение № '+n,reason:'Этого номера нет в справочнике.'};
 const value=d.read(n,s);return value?{...base,...value,known:true,quality:'decoded',reason:''}:{...base,text:'Неизвестное состояние',quality:'invalid',reason:'Код не входит в подтверждённую шкалу'};
}
// Older snapshots still contain these fields. Keep the raw records intact.
const omittedMeterFields=new Map([
 ['0x8003',new Set(["color.lf","color.lr","color.rf","color.rr","color.hood","color.trunk","door.lf","door.lr","door.rf","door.rr","door.hood","door.trunk","door.trunkGlass","door.tailgate_ntf","door.config","door.charge_port_cover"])],
 ['0x8004',new Set(["display_num","enable","level","err"])],
 ['0x800d',new Set(["item_0","item_1","item_2","item_3","item_4","item_5","item_6","item_7","item_8","item_9","item_10","item_11","item_12","item_13"])],
 ['0x8001',new Set(["tpmsfl.t", "tpmsfr.t", "tpmsrl.t", "tpmsrr.t", "VMCActrDisLeftSec", "ads_nidoutdis", "c2_timeout_sts", "key_untected_pop", "limitspeed", "FunSafe_Led_NID", "FunSafe_Led_ACC", "FunSafe_Led_IACC", "pwrmode", "drvmode", "veh_pwr_cnse", "condition"])],
 ['0x8002',new Set(["led.self_check_sts", "led.front_seatbelt_flash_sts", "led.rear_seatbelt_flash_sts", "led.abs_flash_sts", "led.epbfail_flash_sts", "led.hdcg_flash_sts", "led.esp_flash_sts", "led.airbag_flash_sts", "led.epbfun_flash_sts", "led.autoholdg", "led.espoff",
  "led.chrgcont", "led.charge", "led.discharge", "led.batheat", "led.fcoll", "led.hdcy"])],
 ['0x8009',new Set(["AD_ACCMode", "AD_IACCHWAMode", "LAS_OverspeedVisualWarning", "LAS_TSRHostSpdLimit", "ADS_SpdLimitedStatus", "LCDAR_BSD_LCAAlert", "LCDAR_Left_BSD_LCAAlert", "ACC_ADCNotice", "AD_LngTakeOverReq", "AD_LatTakeoverReq", "AD_RunRedLightWarning",
  "AD_FCWLatentWarning", "AD_FCWActive", "AD_FCTALeftAlert", "AD_FCTARightAlert", "AD_RCTALeftAlert", "AD_RCTARightAlert",
  "AD_ELKLeftInterventionMode", "AD_ELKRightInterventionMode", "AD_DOWLeftAlert", "AD_DOWRightAlert", "AD_RCWAlert",
  "AD_SEAleftAlert", "AD_SEARightAlert", "AD_REWAlert", "AD_REBActive",
  "AD_AEBActive", "AD_FCTBActive", "AD_RCTBActive", "ADS_OAStatus"])],
 ['0x801a',new Set(["led.seatbelt_status", "led.esp", "led.hdcg"])],
]);
const omittedProperties=new Set(['INFO_DRIVER_SEAT','ID_DRIVE_POWER_STATUS','ID_BLICK_EXCT_STATUS','ID_WINDOW_SUN_SHADE_STATUS','ID_WINDOW_SUNSHADE_CONTROL_STATUS','ID_DOOR_BACK_MOT_STATUS','ID_DOOR_MOT_WIN_LOCK_STATUS','ID_OTHER_UNLOAD_QUIT_TIP_STATUS','ID_OTHER_VMC_ACTIVITY_STATUS','ID_OTHER_VMC_FAULT_STATUS','ID_ENERGY_REMAINING_MILEAGE_STATE','ID_ENERGY_EPB_STATUS','ID_DRIVE_BRAKE_STATE','ID_DRIVE_BRAKE_PEDAL_MODE','ID_TRAIL_MODE']);
function expand(signals,manual=false){
 // Older versions included a rear wiper even on cars without one.
 signals=signals.filter(s=>s.source!=='property'||s.key!=='ID_WIPER_REAR_REPAIR_INFO');
 signals=mergeReady(signals);
 const timedCharge=signals.some(s=>s.source==='property'&&s.key==='ID_ENERGY_PTLAMP_STATUS'&&s.area===0&&s.status==='ok'&&Array.isArray(s.value)&&[2,3].includes(s.value[24]));
 signals=signals.map(s=>s.key==='ID_ENERGY_BCU_PARAMS_STATUS[5]'?{...s,timedCharge}:s);
 const primaryWarning=signals.find(s=>s.source==='meter'&&s.topic==='0x8001'&&s.key==='warn.warningidx'&&s.status==='ok');
 if(!manual)signals=signals.filter(s=>{
  if(primaryWarning&&s.source==='meter'&&s.topic==='0x8007'&&s.key==='warn.warningidx'&&s.status==='ok'&&s.value===primaryWarning.value)return false;
  if(s.source==='meter')return !omittedMeterFields.get(s.topic)?.has(s.key);
  if(s.source==='property'&&s.key==='ID_WINDOW_LOCK_STATUS'&&s.area===65536)return false;
  return s.source!=='property'||s.area!==0||!omittedProperties.has(s.key);
 });
 const odometer=signals.find(s=>s.source==='property'&&s.key==='ID_DRIVE_TOTAL_MILE_VALUE'&&s.area===0&&s.status==='ok');
 const out=signals.map(s=>s.source==='property'&&s.key==='ID_DRIVE_REEV_TOTAL_MILE_VALUE'&&s.area===0
  ? {...s,odometerRaw:num(odometer?.value)} : s);
 for(const [parent,index,key]of components){
  const s=signals.find(s=>s.source==='property'&&s.key===parent&&s.area===0);
  if(!s)continue;
  const a=s.value;
  let valid=s.status==='ok'&&Array.isArray(a)&&index<a.length;
  if(valid&&parent===keySettings)valid=a.length===19&&Number.isInteger(a[index]);
  if(valid&&parent===reevKey){
   valid=reevPacket(a);
   if(key==='fuel_liters')valid=valid&&Number.isInteger(a[3])&&Number.isInteger(a[5])&&a[5]>=0&&a[5]<=100&&Math.abs(a[3]-0.6*a[5])<=2;
  }
  if(valid&&parent==='ID_ENERGY_BCU_STATUS')valid=a.length>=30;
  if(valid&&['fuel_trip','electric_trip'].includes(key))valid=a.some(v=>typeof v==='number'&&v>0);
  out.push({source:'derived',key:'part.'+key,status:valid?'ok':'unavailable',value:Array.isArray(a)?a[index]:null,group:parent===keySettings?'body':'energy',origin:{key:parent,area:0,index}});
 }
 return out;
}
function seatStates(signals){
 const zones=[[1,'driver','водителя'],[4,'passenger','пассажира'],[16,'rear_left','сзади слева'],[64,'rear_right','сзади справа']];
 const modes=[['ID_SEAT_HEAT_LEVEL_VALUE','seat_heat','Подогрев'],['ID_SEAT_WIND_LEVEL_VALUE','seat_vent','Вентиляция'],['ID_SEAT_MASSAGE_SWITCH','seat_massage','Массаж']];
 return modes.flatMap(([key,prefix,label])=>zones.map(([area,zone,name])=>{
  const s=signals.find(s=>s.source==='property'&&s.key===key&&s.area===area)||{source:'property',key,area,status:'unavailable'};
  const d=describe(s);
  return {key:prefix+'_'+zone,group:'seats',label:label+' '+name,value:d.text,level:d.level,state:d.known?(d.level?'on':'off'):'unknown',explanation:d.explanation};
 }));
}
// Keep parent packets in full diagnostics and in the original snapshot.
const sourcePackets=new Set(components.map(([key])=>key).filter(key=>key!==reevKey));
function isSourcePacket(s){
 return s.source==='property'&&s.area===0&&sourcePackets.has(s.key)&&s.status==='ok'&&Array.isArray(s.value);
}
function describeWithWarnings(s,warningBook){
 const d=describe(s);
 if(s.key!=='warn.warningidx'||s.source!=='meter'||s.topic!=='0x8001'||s.status!=='ok'||d.known)return d;
 const code=String(s.value);
 if(!['string','number'].includes(typeof s.value)||!Object.hasOwn(warningBook,code))return d;
 return {...d,known:true,quality:'decoded',reason:'',text:warningBook[code],
  explanation:'Сообщение № '+code+' из справочника мультимедиа. X обозначает подставляемое автомобилем значение. Показано на момент снимка.'};
}
root.SignalGuide={describe,describeWithWarnings,expand,groups,seatStates,lampRows,isSourcePacket};
})(typeof globalThis!=='undefined'?globalThis:this);
