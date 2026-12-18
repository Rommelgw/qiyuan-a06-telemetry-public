from __future__ import annotations
import hashlib, json, math, sqlite3, time, uuid
from datetime import datetime
from pathlib import Path

MAX_BODY = 512 * 1024
MAX_LOCATION_AGE_SECONDS = 120
METRICS = ('odometer_km','ev_lifetime_km','ice_lifetime_km','soc_pct','ev_range_km','fuel_pct','fuel_range_km','battery_temp_c')

class Invalid(ValueError): pass
class Conflict(ValueError): pass

def canonical(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(',', ':'), allow_nan=False)

def digest(value): return hashlib.sha256(canonical(value).encode()).hexdigest()

def payload_digest(value):
    # JWT transport claims change on a retry; the queued event itself does not.
    return digest({k:v for k,v in value.items() if k not in ('jti','iat','exp')})

def timestamp(value):
    if not isinstance(value,str) or len(value)>40: raise Invalid('timestamp')
    try:
        d=datetime.fromisoformat(value.replace('Z','+00:00'))
        if d.tzinfo is None: raise ValueError()
        return d.timestamp()
    except (ValueError,OverflowError): raise Invalid('timestamp')

def identifier(value):
    if not isinstance(value,str): raise Invalid('identifier')
    try: uuid.UUID(value)
    except ValueError: raise Invalid('identifier')
    return value

def bounds(value, low, high):
    if isinstance(value,bool) or not isinstance(value,(int,float,str)): return None
    try: n=float(value)
    except (ValueError,OverflowError): return None
    return n if math.isfinite(n) and low<=n<=high else None

def validate_route_points(points, observed):
    if not isinstance(points,list) or not 1<=len(points)<=24: raise Invalid('route_points')
    previous=0.0; first=last=0.0
    for point in points:
        if not isinstance(point,dict) or set(point)!={'captured_at','latitude','longitude','accuracy_m','speed_kmh'}:
            raise Invalid('route_point')
        captured=timestamp(point.get('captured_at'))
        lat=bounds(point.get('latitude'),-90,90)
        lon=bounds(point.get('longitude'),-180,180)
        accuracy=bounds(point.get('accuracy_m'),0.1,30)
        speed=point.get('speed_kmh')
        if speed is not None and bounds(speed,0,250) is None: raise Invalid('route_speed')
        if None in (lat,lon,accuracy) or captured<=previous: raise Invalid('route_point')
        if not first: first=captured
        last=captured;previous=captured
    if last-first>180 or abs(observed-last)>300: raise Invalid('route_time')

def validate_tree(value, depth=0, count=None):
    count = [0] if count is None else count
    count[0]+=1
    if depth>12 or count[0]>16000: raise Invalid('structure')
    if isinstance(value,dict):
        for k,v in value.items():
            if not isinstance(k,str) or len(k)>256: raise Invalid('key')
            validate_tree(v,depth+1,count)
    elif isinstance(value,list):
        if len(value)>4096: raise Invalid('array')
        for v in value: validate_tree(v,depth+1,count)
    elif isinstance(value,str):
        if len(value)>16384: raise Invalid('string')
    elif isinstance(value,float) and not math.isfinite(value): raise Invalid('number')
    elif value is not None and not isinstance(value,(str,int,float,bool)): raise Invalid('value')

def validate(p):
    validate_tree(p)
    if p.get('schema_version')!=1: raise Invalid('version')
    for key in ('jti','boot_session_id','session_id'): identifier(p.get(key))
    if type(p.get('event_seq')) is not int or not 0<p['event_seq']<2**53: raise Invalid('sequence')
    if p.get('event_kind') not in ('vehicle_on','vehicle_off','periodic','resume','parked','route','energy'): raise Invalid('event')
    if 'energy_session_id' in p:
        if p['event_kind']!='energy': raise Invalid('energy session event')
        identifier(p['energy_session_id'])
    if p.get('interval_seconds') not in (60,120,180,240,300): raise Invalid('interval')
    if type(p.get('ignition')) is not int: raise Invalid('ignition')
    if p['event_kind']=='vehicle_off' and p['ignition'] not in (1,2,3): raise Invalid('off')
    if p['event_kind'] not in ('vehicle_off',) and p['ignition'] not in (4,5): raise Invalid('on')
    observed=timestamp(p.get('observed_at'))
    if 'startup_diagnostics' in p:
        from .diagnostics import validate_report
        if p['event_kind'] not in ('resume','vehicle_on'):raise Invalid('diagnostics event kind')
        validate_report(p['startup_diagnostics'],observed)
    s=p.get('sample')
    if s is not None:
        if not isinstance(s,dict): raise Invalid('sample')
        identifier(s.get('sample_id')); timestamp(s.get('captured_at'))
        if not isinstance(s.get('signals'),list) or len(s['signals'])>2048: raise Invalid('signals')
        if any(not isinstance(v,dict) for v in s['signals']): raise Invalid('signal')
    if p['event_kind']=='route':
        if s is not None: raise Invalid('route_sample')
        validate_route_points(p.get('route_points'),observed)
    elif 'route_points' in p:
        raise Invalid('route_points')
    return p

def metrics(sample):
    signals=sample.get('signals',[])
    def find(key,source):
        return next((x.get('value') for x in signals if x.get('key')==key and x.get('status')=='ok' and x.get('source')==source and (x.get('area')==0 if source=='property' else x.get('topic')=='0x8001' if source=='meter' else True)),None)
    m=dict.fromkeys(METRICS)
    raw=bounds(find('ID_DRIVE_TOTAL_MILE_VALUE','property'),0,4294967293)
    if raw is not None and raw.is_integer(): m['odometer_km']=raw/10
    for k,key,upper in [('soc_pct','soc.soc',100),('fuel_pct','fuel_left_percent',100),('ev_range_km','mileage.dtedisplay',65534),('fuel_range_km','fuel_left_dte',65534)]:
        m[k]=bounds(find(key,'meter'),0,upper)
    a=find('ID_DRIVE_REEV_TOTAL_MILE_VALUE','property')
    if isinstance(a,list) and len(a)==2 and all(type(x) is int and 0<=x<4294967294 for x in a):
        total=m['odometer_km']
        if total is not None and abs(sum(a)/10-total)<=1:
            m['ice_lifetime_km'],m['ev_lifetime_km']=a[0]/10,a[1]/10
    for k,key in [('ice_lifetime_km','vehicle.drive.totalMileageFuel'),('ev_lifetime_km','vehicle.drive.totalMileageElectricity')]:
        n=bounds(find(key,'virtual'),0,9999999)
        if n is not None and m['odometer_km'] is not None and n<=m['odometer_km']+1: m[k]=n
    bcu_code=find('ID_ENERGY_BCU_PARAMS_STATUS[16]','property')
    if type(bcu_code) is int and 0<=bcu_code<=125:
        m['battery_temp_c']=bounds(bcu_code-40,-50,100)
    else:
        m['battery_temp_c']=bounds(find('vehicle.drive.averageTemperature','virtual'),-50,100)
    if m['odometer_km'] and m['ice_lifetime_km']==m['ev_lifetime_km']==0: m['ice_lifetime_km']=m['ev_lifetime_km']=None
    m.update(lifetime_quality='owner_verified',charging_state=None,decoder_version=1)
    # No charging enum has been verified for this firmware. Preserve raw values, never guess.
    loc=sample.get('location'); fix=loc.get('fix') if isinstance(loc,dict) else None
    age=0 if not isinstance(loc,dict) or 'age_seconds' not in loc else bounds(loc.get('age_seconds'),0,MAX_LOCATION_AGE_SECONDS)
    if isinstance(fix,dict) and age is not None:
        lat=bounds(fix.get('latitude'),-90,90);lon=bounds(fix.get('longitude'),-180,180)
        acc=bounds(fix.get('accuracy_m'),0,100000); t=bounds(fix.get('time'),1,10**14)
        if None not in (lat,lon,acc,t) and not fix.get('mock'):
            m.update(latitude=lat,longitude=lon,accuracy_m=acc,fix_time=t/1000)
    return m

def vehicle_states(sample):
    """Decode the latest snapshot only. Missing/invalid states never become Off."""
    signals=sample.get('signals',[]) if sample else []
    def prop(key,area):
        x=next((x for x in signals if x.get('source')=='property' and x.get('key')==key and x.get('area')==area and x.get('status')=='ok'),{})
        v=x.get('value')
        return v if type(v) in (int,float) and math.isfinite(v) else None
    def meter(key):
        v=next((x.get('value') for x in signals if x.get('source')=='meter' and x.get('topic')=='0x8001' and x.get('key')==key and x.get('status')=='ok'),None)
        return bounds(v,-100000,100000)
    rows=[]
    def add(key,group,label,value=None,state='unknown'):
        rows.append(dict(key=key,group=group,label=label,value=value if value is not None else 'Нет данных',state=state if value is not None else 'unknown'))
    for area,label in [(16,'Переднее левое'),(64,'Переднее правое'),(256,'Заднее левое'),(1024,'Заднее правое'),(65536,'Люк')]:
        v=prop('ID_WINDOW_POSITION',area)
        if v is not None and v==int(v) and 1<=v<=101:
            if area==65536:v=1 if v<=5 else 101 if v>=95 else v
            n=int(v)-1;add('window_'+str(area),'windows',label,'Закрыто' if n==0 else 'Полностью открыто' if n==100 else 'Открыто на '+str(n)+'%','closed' if n==0 else 'open')
        else:add('window_'+str(area),'windows',label)
    for area,label in [(1,'Передняя левая'),(4,'Передняя правая'),(16,'Задняя левая'),(64,'Задняя правая')]:
        v=prop('ID_DOOR_OPEN_STATUS',area);add('door_'+str(area),'doors',label,{1:'Открыта',2:'Закрыта'}.get(v),'open' if v==1 else 'closed')
    # AirCarProperty GET_ZONED_AC_ON area 1 -> accOnOff, binary 0..1, no inverse conversion.
    v=prop('ID_AC_ON_SWITCH',1);add('ac','climate','Кондиционер · A/C',{0:'Выключен',1:'Включён'}.get(v),'on' if v==1 else 'off')
    for area,label in [(1,'Задано водителю'),(4,'Задано пассажиру')]:
        v=prop('ID_AC_TMP_VALUE',area);value=None
        if v is not None and v==int(v) and 0<=v<=30:value='Минимум' if v==0 else 'Максимум' if v==30 else f'{18+(v-1)*0.5:g} °C'
        add('temperature_'+str(area),'climate',label,value,'value')
    v=prop('ID_AC_FAN_SPEED_VALUE',1);add('fan','climate','Вентилятор',str(int(v))+' из 9' if v is not None and v==int(v) and 0<=v<=9 else None,'value')
    v=meter('temperature');add('outside_temperature','climate','Снаружи',f'{v:g} °C' if v is not None and -60<=v<=85 else None,'value')
    # No seat-heating signal exists in received snapshots. Do not infer Off from unrelated seat fields.
    for key,label in [('seat_heat_driver','Подогрев водителя'),('seat_heat_passenger','Подогрев пассажира')]:add(key,'seats',label)
    for key,label in [('tpmsfl.p','Переднее левое'),('tpmsfr.p','Переднее правое'),('tpmsrl.p','Заднее левое'),('tpmsrr.p','Заднее правое')]:
        v=meter(key);add(key,'tires',label,f'{v:g} бар' if v is not None and 0<=v<=10 else None,'value')
    return rows

SCHEMA='''
CREATE TABLE IF NOT EXISTS samples(id INTEGER PRIMARY KEY,device TEXT NOT NULL,sample_id TEXT NOT NULL,captured REAL NOT NULL,received REAL NOT NULL,raw TEXT NOT NULL,hash TEXT NOT NULL,metrics TEXT NOT NULL,UNIQUE(device,sample_id));
CREATE INDEX IF NOT EXISTS samples_time ON samples(device,captured,id);
CREATE TABLE IF NOT EXISTS messages(id INTEGER PRIMARY KEY,device TEXT NOT NULL,message_id TEXT NOT NULL,received REAL NOT NULL,boot TEXT NOT NULL,seq INTEGER NOT NULL,kind TEXT NOT NULL,observed REAL NOT NULL,sample_id TEXT,hash TEXT NOT NULL,metadata TEXT NOT NULL,payload_hash TEXT NOT NULL,UNIQUE(device,message_id),UNIQUE(device,boot,seq));
CREATE INDEX IF NOT EXISTS messages_time ON messages(device,received,id);
CREATE INDEX IF NOT EXISTS messages_route_time ON messages(device,observed,id) WHERE kind='route';
CREATE INDEX IF NOT EXISTS messages_startup ON messages(device,id) WHERE json_extract(metadata,'$.startup_diagnostics') IS NOT NULL;
CREATE TABLE IF NOT EXISTS current_state(device TEXT PRIMARY KEY,boot TEXT NOT NULL,seq INTEGER NOT NULL,message_row INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS boots(device TEXT NOT NULL,boot TEXT NOT NULL,PRIMARY KEY(device,boot));
PRAGMA user_version=2;
'''

def connect(path,readonly=False):
    path=Path(path).resolve()
    db=sqlite3.connect(path.as_uri()+'?mode=ro' if readonly else str(path),uri=readonly,timeout=2)
    db.row_factory=sqlite3.Row
    db.execute('PRAGMA foreign_keys=ON')
    if readonly: db.execute('PRAGMA query_only=ON')
    else: db.execute('PRAGMA synchronous=FULL')
    return db

def initialize(path):
    Path(path).parent.mkdir(parents=True,exist_ok=True)
    db=connect(path)
    try:
        version=db.execute('PRAGMA user_version').fetchone()[0]
        if version not in (0,1,2): raise RuntimeError('Unsupported database version')
        db.execute('PRAGMA journal_mode=DELETE')
        db.executescript(SCHEMA)
        columns={row['name'] for row in db.execute('PRAGMA table_info(messages)')}
        if 'payload_hash' not in columns:
            db.execute('ALTER TABLE messages ADD COLUMN payload_hash TEXT')
        # Backfill the stable event hash for databases created before offline
        # synchronization. Reconstruct the original sample from the samples table.
        pending=db.execute('SELECT id,device,sample_id,metadata FROM messages WHERE payload_hash IS NULL').fetchall()
        for row in pending:
            payload=json.loads(row['metadata'])
            for key in ('jti','iat','exp'):
                payload.pop(key,None)
            if row['sample_id'] is None:
                payload['sample']=None
            else:
                sample=db.execute('SELECT raw FROM samples WHERE device=? AND sample_id=?',
                                   (row['device'],row['sample_id'])).fetchone()
                payload['sample']=json.loads(sample['raw']) if sample else None
            db.execute('UPDATE messages SET payload_hash=? WHERE id=?',(digest(payload),row['id']))
        db.execute('PRAGMA user_version=2')
        db.commit()
    finally:db.close()

def save(path,p):
    dev=p['iss']; now=time.time(); h=digest(p); stable=payload_digest(p); s=p.get('sample')
    db=connect(path)
    try:
        db.execute('BEGIN IMMEDIATE')
        old=db.execute('SELECT hash,payload_hash FROM messages WHERE device=? AND message_id=?',(dev,p['jti'])).fetchone()
        if old:
            if (old['payload_hash'] or old['hash'])!=stable: raise Conflict('message ID reused')
            db.commit(); return False
        old=db.execute('SELECT payload_hash,hash FROM messages WHERE device=? AND boot=? AND seq=?',
                       (dev,p['boot_session_id'],p['event_seq'])).fetchone()
        if old:
            if (old['payload_hash'] or old['hash'])!=stable: raise Conflict('sequence reused')
            db.commit(); return False
        if s is not None:
            sh=digest(s)
            old=db.execute('SELECT hash FROM samples WHERE device=? AND sample_id=?',(dev,s['sample_id'])).fetchone()
            if old and old['hash']!=sh: raise Conflict('sample ID reused')
            db.execute('INSERT OR IGNORE INTO samples(device,sample_id,captured,received,raw,hash,metrics) VALUES(?,?,?,?,?,?,?)',(dev,s['sample_id'],timestamp(s['captured_at']),now,canonical(s),sh,canonical(metrics(s))))
        meta={k:v for k,v in p.items() if k!='sample'}
        row=db.execute('INSERT INTO messages(device,message_id,received,boot,seq,kind,observed,sample_id,hash,metadata,payload_hash) VALUES(?,?,?,?,?,?,?,?,?,?,?)',(dev,p['jti'],now,p['boot_session_id'],p['event_seq'],p['event_kind'],timestamp(p['observed_at']),s['sample_id'] if s else None,h,canonical(meta),stable))
        if p['event_kind'] not in ('route','energy'):
            current=db.execute('''SELECT c.boot,c.seq,m.observed
                                  FROM current_state c JOIN messages m ON m.id=c.message_row
                                  WHERE c.device=?''',(dev,)).fetchone()
            observed=timestamp(p['observed_at'])
            if current is None or (current['boot']==p['boot_session_id'] and current['seq']<p['event_seq']) or (current['boot']!=p['boot_session_id'] and observed>current['observed']):
                db.execute('INSERT INTO current_state VALUES(?,?,?,?) ON CONFLICT(device) DO UPDATE SET boot=excluded.boot,seq=excluded.seq,message_row=excluded.message_row',(dev,p['boot_session_id'],p['event_seq'],row.lastrowid))
        db.execute('INSERT OR IGNORE INTO boots VALUES(?,?)',(dev,p['boot_session_id']))
        db.commit(); return True
    except sqlite3.IntegrityError as e: raise Conflict('sequence reused') from e
    finally: db.close()
