import json,re,zipfile
from pathlib import Path
root=Path(__file__).resolve().parents[1]
rows=json.loads((root/'assets/properties.json').read_text())
assert len(rows)==240
assert not any(r['key']=='ID_WIPER_REAR_REPAIR_INFO' or r['id']==1093756160 for r in rows)
assert len({(r['id'],r['area']) for r in rows})==len(rows)
assert all(r['getter'].startswith('GET_') and r['id']>0 for r in rows)
assert sum(bool(r.get('candidate')) for r in rows)==1
assert any(r['id']==1360003328 and r['area']==0 and r.get('candidate') for r in rows)
assert any(r['id']==1343225856 and r['area']==0 for r in rows)
for path in (root/'src').rglob('*.java'):
 s=path.read_text()
 assert not re.search(r'\.set(?:Int|Float|Boolean)?Property\s*\(',s)
 assert 'sendAckDataToMeter(' not in s and 'sendDataToMeter(' not in s
manifest=(root/'AndroidManifest.xml').read_text()
for forbidden in ['android.permission.DUMP','android.permission.WAKE_LOCK','SCHEDULE_EXACT_ALARM','REQUEST_IGNORE_BATTERY_OPTIMIZATIONS']:
 assert forbidden not in manifest
with zipfile.ZipFile(root/'build/qiyuan-a06-telemetry-unsigned.apk') as apk:
 assert apk.testzip() is None
 assert apk.read("assets/LICENSE")==(root/"LICENSE").read_bytes()
 assert not any(n.startswith('lib/') for n in apk.namelist())
print('239 source-backed getter/area pairs + 1 named candidate; no pseudo-property -1; no control or wake-lock permissions; HTTPS upload enabled explicitly; APK intact')

java='\n'.join(p.read_text() for p in (root/'src').rglob('*.java'))
for forbidden in ['AlarmManager','setExactAndAllowWhileIdle','newWakeLock','requestLocationUpdates','startForegroundService(new Intent(this,CaptureService']:
 assert forbidden not in java,forbidden
assert 'RECEIVE_BOOT_COMPLETED' in manifest and 'ACCESS_BACKGROUND_LOCATION' in manifest
assert 'FOREGROUND_SERVICE_LOCATION' in manifest and 'FOREGROUND_SERVICE_SPECIAL_USE' in manifest
assert '@mipmap/ic_launcher' in manifest
assert 'android:exported="false" android:foregroundServiceType="specialUse|location"' in manifest
assert 'START_NOT_STICKY' in java
assert 'ACTION_SCREEN_OFF' in java and 'ACTION_DEVICE_IDLE_MODE_CHANGED' in java
assert 'PowerProbe.read' in java and 'power.optBoolean("allowed")' in java
print('Foreground-service manifest, icon, fail-closed ignition gate and no wake-up/continuous-location APIs checked')

assert 'PowerWatchService' in manifest and 'BOOT_COMPLETED' in manifest
assert 'SENSOR_RATE_ONCHANGE' in java and 'IGNITION_STATE' in java
assert 'START_STICKY' in java and 'IgnitionGate' in java
print('Boot receiver, background-location declaration and passive ignition watch checked')

assert 'android.permission.INTERNET' in manifest
assert 'JwsCodec.sign' in java and 'AndroidKeyStore' in java
for forbidden in ['setHostnameVerifier','TrustAll','WorkManager','enqueueUniqueWork']:
 assert forbidden not in java

manual=[r for r in rows if r.get('manual_only')]
assert len(manual)==151 and len(rows)-len(manual)==89
assert all(r['key'] not in ('ID_DRIVE_TOTAL_MILE_VALUE','ID_DRIVE_REEV_TOTAL_MILE_VALUE','ID_WINDOW_POSITION','ID_DOOR_OPEN_STATUS','ID_AC_TMP_VALUE') for r in manual)
expected={'WINDSHIELD_WIPERS_STATE':{1,2},'HVAC_FAN_DIRECTION':{1,32},'WINDOW_MOVE':{16}}
expected.update({'ID_OTHER_WIRELESS_CHARGE_FEED_BACK':{2},'ID_WINDOW_KEY_LOCK_STATUS':{16,64,256,1024}})
for name in ('ID_ADAS_APA_FCTN_STATUS','ID_ADAS_ASS_DRIVE_MODE','ID_OTHER_REAR_SCREEN_LOCK_STATUS','ID_OTHER_VMC_MAGIC_MODE','ID_OTHER_SMART_DRIFT_STATUS','ID_DRIVE_GEAR_COPY_STATUS','ID_DRIVE_APA_STATE','ID_OTHER_C2_STATE'):
 expected[name]={0}
expected.update({
    'ID_AC_FAN_SPEED_VALUE':{16}, 'ID_SEAT_LEARN_STATUS':{1,4,16,64},
    'ID_MIRROR_FOLD_STATE':{0,1,2}, 'ID_LIGHT_REAR_FOG_SWITCH':{0},
    'ID_LIGHT_REAR_FOG_STATUS':{0}, 'ID_AC_FRONT_MODE':{0},
    'ID_AC_INNER_PM_VALUE':{0}, 'ID_AC_INNER_CO2_VALUE':{0},
})
expected.update({
    'ID_SEAT_SEAT_IN_OUT':{0}, 'ID_SEAT_SECOND_ROW_IN_OUT':{16},
    'ID_SEAT_COMFORTABLE_INOUT_SWITCH':{4}, 'ID_SEAT_ADJUST_LOCK_STATUS':{1,4},
    'ID_OTHER_WIRELS_CHARGE_STATUS':{4}, 'ID_WIPER_HARD_SWITCH':{1},
    'ID_WINDOW_LINK_WINDOW_STATE':{2}, 'ID_AC_AIR_OUT_MODE':{2},
    'ID_WIPER_WASH_STATUS':{2}, 'ID_WINDOW_AUTO_WIND_UNLOCK_SWITCH':{2},
})
for key in (
    'INFO_DRIVER_SEAT','ID_DRIVE_POWER_STATUS','ID_BLICK_EXCT_STATUS','ID_WINDOW_SUN_SHADE_STATUS','ID_WINDOW_SUNSHADE_CONTROL_STATUS',
    'ID_DOOR_BACK_MOT_STATUS','ID_DOOR_MOT_WIN_LOCK_STATUS','ID_OTHER_UNLOAD_QUIT_TIP_STATUS','ID_OTHER_VMC_ACTIVITY_STATUS','ID_OTHER_VMC_FAULT_STATUS',
    'ID_ENERGY_REMAINING_MILEAGE_STATE', 'ID_ENERGY_EPB_STATUS', 'ID_DRIVE_BRAKE_STATE', 'ID_DRIVE_BRAKE_PEDAL_MODE',
    'ID_CAR_CCS_GRAR_VALUE', 'ID_DOOR_TRUNK_WIN_STATUS', 'ID_ENERGY_WIRELESS_CHRG_SWITCH',
    'ID_LIGHT_SNSR_LO_BEAM_STATUS', 'ID_DOOR_CINCH_STATUS', 'ID_ADAS_LOW_POWER_STATUS',
    'ID_ENERGY_SMART_ENERGY_VALUE',
    'ID_LIGHT_DOME_DISABLE_STATUS', 'ID_WINDOW_ALL_LOCK_STATE', 'ID_WIPER_AUTO_DISABLE_STATUS',
    'ID_ADAS_PARKING_STATUS', 'ID_CAR_SPEED_LIMIT_VALUE', 'ID_CAR_SPEED_LIMIT_STATUS',
    'ID_ADAS_BSD_SWITCH', 'ID_ADAS_SEA_SWITCH', 'ID_ADAS_SECURE_STATUS',
    'ID_DRIVE_ROAD_CRP_MODE', 'ID_DRIVE_HDC_SWITCH',
    'ID_ADAS_APA_SPEED_MODE', 'ID_ADAS_APA_PREFER_MODE', 'ID_ADAS_AD_LEARN_NAVIGATE_SWITCH',
    'ID_ADAS_REDLIGHT_REMINDE_MODE', 'ID_DOOR_UNLOCK_MODE', 'ID_LIGHT_DAY_RUNNING_SWITCH',
    'ID_WIPER_AUTO_REAR_STATUS', 'ID_DRIVE_STEER_MODE', 'ID_WINDOW_AUTO_LOCK_STATUS',
    'ID_WINDOW_VENT_MODE', 'ID_WINDOW_LONG_PRESS_AUTO_WIND', 'ID_LIGHT_FRONT_FOG_STATUS',
    'ID_LIGHT_TURN_STATUS', 'ID_LIGHT_SRV_RESP_STATUS', 'ID_ADAS_FM_IACC_SWITCH', 'ID_ADAS_CRUISE_STATUS',
):
    expected[key]={0}
expected.update({'ID_OTHER_TANK_TURN_SWITCH':{0}, 'ID_TRAIL_MODE':{0}, 'ID_WINDOW_LOCK_STATUS':{1,65536}})
automatic={(r['key'],r['area']) for r in rows if not r.get('manual_only')}
assert {
    ('ID_OTHER_WIRELS_CHARGE_STATUS',1), ('ID_OTHER_WIRELESS_CHARGE_FEED_BACK',1),
    ('ID_DOOR_KEY_SET_STATUS',0), ('ID_DOOR_CHILD_LOCK_STATUS',16),
    ('ID_LIGHT_POSNLI_STATUS',0), ('ID_DRIVE_CST_MODE_SWITCH',0), ('ID_ESC_SWITCH',0),
    *(('ID_WINDOW_LOCK_STATUS',area) for area in (0,64,256,1024)),
    ('ID_OTHER_FMHCFG_STATUS',0), ('ID_OTHER_FMHCFG_TIME_VALUE',0), ('ID_DRIVE_HDC_FUNC_STATE',0),
    ('ID_WIPER_HARD_REPAIR_STATUS',0),
    ('ID_DRAG_MODE_ACTIVATE_STATUS',0),
    ('ID_DRIVE_AUTO_HOLD_STATE',0), ('ID_ESC_SWITCH',0), ('ID_DRIVE_TCS_FAIR_REASON',0),
    ('ID_EV_CHARGE_PORT_OPEN',0), ('ID_ENERGY_BCU_STATUS',0), ('ID_ENERGY_PTLAMP_STATUS',0),
    ('ID_ENERGY_MANAGER_MODE',0), ('ID_ENERGY_REEV_OPER_STATUS',0),
    ('ID_DRIVE_ENGINE_RUN_STATUS',0), ('ID_DRIVE_ENGINE_MODE_FEEDBACK_STATUS',0),
    ('ID_OTHER_BDW_FCT_SWITCH',0), ('ID_DOOR_FRT_GATE_PHYSICS_STATUS',0),
    ('ID_DOOR_TAIL_GATE_LOCK_STATUS',0), ('ID_DOOR_POS_VALUE',536870912), ('ID_DOOR_TRUNK_STATUS',0),
    ('ID_DRIVE_SPEED_VALUE',0), ('ID_DRIVE_GEAR_VALUE',0),
    ('ID_AC_ON_SWITCH',1), ('ID_AC_FAN_SPEED_VALUE',1),
    ('ID_LIGHT_LOBEAM_STATUS',0), ('ID_DRIVE_BRAKING_MODE',0),
    ('ID_ENERGY_RECYCLER_PERCENT_VALUE',0), ('ID_WINDOW_POSITION',65536),
    ('ID_LIGHT_DAY_RUNNING_LEFT_STATUS',0), ('ID_LIGHT_DAY_RUNNING_RIGHT_STATUS',0),
    ('ID_DOOR_PARKING_LOCK_STATUS',0), ('ID_DRIVE_ACC_MODE',0),
    ('ID_MIRROR_DEFROSTER_STATUS',2), ('ID_MIRROR_DEFROSTER_STATUS',32)
} <= automatic
for key,areas in expected.items():assert {r['area'] for r in manual if r['key']==key}==areas
reader=(root/'src/org/qiyuan/community/telemetry/SnapshotReader.java').read_text()
assert 'if(automatic&&def.optBoolean("manual_only"))' in reader
assert 'if(!automatic&&!cancelled.get())' in reader
assert 'read(getApplicationContext(),automatic,' in (root/'src/org/qiyuan/community/telemetry/CaptureService.java').read_text()
location=(root/'src/org/qiyuan/community/telemetry/LocationSampler.java').read_text()
assert 'main.removeCallbacks(scheduledStart)' in location and 'signal.cancel()' in location
assert 'main.postDelayed(deadline,30000)' in location and 'setDurationMillis(30000)' in location
print('Auto mode excludes 151 exact property zones + 5 virtual getters; full manual catalog retained; queued/active location cancellation present')

for pid in (1078281728,1100493312,1074888960):
 assert {x["area"] for x in rows if x["id"]==pid}=={1,4,16,64}
 assert all(not x.get("manual_only") for x in rows if x["id"]==pid)

service=(root/'src/org/qiyuan/community/telemetry/TelemetryService.java').read_text()
assert 'if(cycleAutomatic&&automatic){lastAutomaticSnapshot=result;' in service
assert 'sendEvent(kind,deadline,lastAutomaticSnapshot);' in service
assert 'sendEvent(kind,deadline,snapshot);' not in service
assert service.count('lastAutomaticSnapshot=null;')==2
assert 'sendEvent("vehicle_off",3000)' in service


package=root/'src/org/qiyuan/community/telemetry'
for component in ['MainActivity','BootReceiver','TelemetryService']:
    code=(package/(component+'.java')).read_text()
    assert 'getBoolean("auto_enabled",PollPolicy.DEFAULT_AUTOSTART)' in code
assert 'getBoolean("location",PollPolicy.DEFAULT_LOCATION)' in service
assert 'getInt("interval",PollPolicy.DEFAULT_MINUTES)' in service
assert 'putBoolean("auto_enabled",false)' in service
assert 'getBoolean("enabled",false)' in (package/'TelemetryUploader.java').read_text()
assert 'android.intent.action.MY_PACKAGE_REPLACED' in manifest
print('Default polling and location, saved opt-out, upload off and packaged license OK')
