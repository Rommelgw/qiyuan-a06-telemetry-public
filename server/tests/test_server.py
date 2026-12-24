import copy,json,time,uuid,sqlite3,subprocess,sys
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime,timezone,timedelta
import jwt,pytest
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives import serialization
from fastapi.testclient import TestClient
from qiyuan.apps import ingest_app,view_app,AUD,verify,load_keys
from qiyuan.core import initialize,connect,save,metrics,Invalid

def uid():return str(uuid.uuid4())
def stamp():return datetime.now(timezone.utc).isoformat()
def packet():
    now=int(time.time())
    return dict(schema_version=1,iss='test-car',aud=AUD,jti=uid(),iat=now,exp=now+120,boot_session_id=uid(),session_id=uid(),event_seq=1,event_kind='resume',interval_seconds=300,ignition=4,observed_at=stamp(),sample={'sample_id':uid(),'captured_at':stamp(),'signals':[{'key':'soc.soc','source':'meter','topic':'0x8001','status':'ok','value':51}]})
@pytest.fixture
def setup(tmp_path):
    key=ec.generate_private_key(ec.SECP256R1());kp=tmp_path/'keys.json';db=tmp_path/'data.db'
    kp.write_text(json.dumps({'known':{'device_id':'test-car','public_key':key.public_key().public_bytes(serialization.Encoding.PEM,serialization.PublicFormat.SubjectPublicKeyInfo).decode()}}))
    def signed(p):return jwt.encode(p,key,algorithm='ES256',headers={'kid':'known'})
    with TestClient(ingest_app(db,kp)) as ingest,TestClient(view_app(db,['testserver'])) as view:
        yield db,kp,key,signed,ingest,view

def post(client,body):return client.post('/v1/ingest',content=body,headers={'Content-Type':'application/jose'})
def test_roundtrip_and_read_boundary(setup):
    db,kp,key,sign,ingest,view=setup;p=packet()
    assert post(ingest,sign(p)).status_code==204
    assert post(ingest,sign(p)).status_code==204
    with connect(db,True) as c:
        assert c.execute('SELECT count(*) FROM messages').fetchone()[0]==1
        assert c.execute('PRAGMA journal_mode').fetchone()[0]=='delete'
    for path in ['/','/api/latest?device=test-car','/api/history','/docs','/openapi.json','/data.db']:assert ingest.get(path).status_code==404
    d=view.get('/api/latest?device=test-car').json();assert d['sample']['metrics']['soc_pct']==51
    assert view.get('/api/samples/'+p['sample']['sample_id']+'?device=test-car').json()==p['sample']
    assert view.get('/api/latest?device=test-car',headers={'Host':'evil.example'}).status_code==400
    assert view.get('/api/latest?device=test-car',headers={'Origin':'https://evil.example'}).status_code==403
    with connect(db,True) as c:
        with pytest.raises(sqlite3.OperationalError):c.execute('DELETE FROM messages')

def test_map_config_uses_runtime_environment_only(setup,monkeypatch):
    *_,view=setup
    monkeypatch.delenv('YANDEX_MAPS_JS_API_KEY',raising=False)
    disabled=view.get('/api/map-config')
    assert disabled.json()=={'enabled':False,'key':''}
    monkeypatch.setenv('YANDEX_MAPS_JS_API_KEY','test-web-map-key')
    enabled=view.get('/api/map-config')
    assert enabled.json()=={'enabled':True,'key':'test-web-map-key'}
    csp=enabled.headers['content-security-policy']
    assert 'script-src' in csp and 'https://api-maps.yandex.ru' in csp

@pytest.mark.parametrize('change',[{'aud':'wrong'},{'iss':'other'},{'exp':1},{'iat':int(time.time())+10000,'exp':int(time.time())+10120},{'exp':int(time.time())+10000},{'schema_version':2},{'event_kind':'vehicle_off','ignition':4},{'interval_seconds':1},{'event_seq':True},{'jti':'bad'}])
def test_invalid_claims(setup,change):
    db,kp,key,sign,ingest,view=setup;p=packet();p.update(change)
    assert post(ingest,sign(p)).status_code==401
    with connect(db,True) as c:assert c.execute('SELECT count(*) FROM messages').fetchone()[0]==0

@pytest.mark.parametrize('interval_seconds',(60,120,180,240,300))
def test_supported_intervals_are_accepted(setup,interval_seconds):
    db,kp,key,sign,ingest,view=setup;p=packet();p['interval_seconds']=interval_seconds
    assert post(ingest,sign(p)).status_code==204



def test_bad_keys_and_body(setup):
    db,kp,key,sign,ingest,view=setup;p=packet()
    other=ec.generate_private_key(ec.SECP256R1())
    for body in [jwt.encode(p,other,algorithm='ES256',headers={'kid':'known'}),jwt.encode(p,key,algorithm='ES256',headers={'kid':'unknown'}),jwt.encode(p,'',algorithm='none',headers={'kid':'known'}),'invalid']:
        assert post(ingest,body).status_code==401
    assert post(ingest,b'x'*(512*1024+1)).status_code==413
    assert ingest.post('/v1/ingest',content=sign(p)).status_code==400
    assert ingest.post('/v1/ingest?x=1',content=sign(p),headers={'Content-Type':'application/jose'}).status_code==400
    assert ingest.get('/v1/ingest').status_code==405

def test_rejection_details_are_safe_categories(setup):
    db,kp,key,sign,ingest,view=setup;p=packet()
    other=ec.generate_private_key(ec.SECP256R1())
    cases=[
        ('malformed_jws','invalid'),
        ('invalid_signature',jwt.encode(p,other,algorithm='ES256',headers={'kid':'known'})),
        ('unknown_key',jwt.encode(p,key,algorithm='ES256',headers={'kid':'unknown'})),
    ]
    expired=copy.deepcopy(p);expired['exp']=1
    cases.append(('jwt_time_invalid',sign(expired)))
    invalid_payload=copy.deepcopy(p);invalid_payload['schema_version']=2
    cases.append(('payload_version',sign(invalid_payload)))
    for expected,body in cases:
        response=post(ingest,body)
        assert response.status_code==401
        assert response.json()=={'detail':expected}


def test_schema_v1_upgrade_backfills_retry_hash(tmp_path):
    from qiyuan.core import SCHEMA,canonical,digest,metrics,timestamp,initialize
    path=tmp_path/'legacy.db'
    legacy_schema=SCHEMA.replace(',payload_hash TEXT NOT NULL','').replace('PRAGMA user_version=2;','PRAGMA user_version=1;')
    raw=sqlite3.connect(path)
    raw.executescript(legacy_schema)
    raw.close()

    p=packet()
    sample=p['sample']
    metadata={k:v for k,v in p.items() if k!='sample'}
    with connect(path) as db:
        db.execute('INSERT INTO samples(device,sample_id,captured,received,raw,hash,metrics) VALUES(?,?,?,?,?,?,?)',
                   (p['iss'],sample['sample_id'],timestamp(sample['captured_at']),time.time(),
                    canonical(sample),digest(sample),canonical(metrics(sample))))
        db.execute('INSERT INTO messages(device,message_id,received,boot,seq,kind,observed,sample_id,hash,metadata) VALUES(?,?,?,?,?,?,?,?,?,?)',
                   (p['iss'],p['jti'],time.time(),p['boot_session_id'],p['event_seq'],p['event_kind'],
                    timestamp(p['observed_at']),sample['sample_id'],digest(p),canonical(metadata)))
        db.commit()

    initialize(path)
    retry=copy.deepcopy(p)
    retry['iat']=int(time.time())
    retry['exp']=retry['iat']+120
    assert save(path,retry) is False
    with connect(path,True) as db:
        assert db.execute('PRAGMA user_version').fetchone()[0]==2
        assert db.execute('SELECT count(*) FROM messages').fetchone()[0]==1
        assert db.execute('SELECT payload_hash FROM messages').fetchone()[0]

def test_retry_accepts_same_queued_event_with_fresh_claims(setup):
    db,kp,key,sign,ingest,view=setup
    p=packet()
    assert post(ingest,sign(p)).status_code==204
    # A network response can be lost after the transaction commits. The
    # uploader retries the stored event with a fresh 120-second JWS window.
    retry=copy.deepcopy(p)
    retry['iat']=int(time.time())
    retry['exp']=retry['iat']+120
    assert post(ingest,sign(retry)).status_code==204
    # Also tolerate a fresh message ID for the same stable boot/sequence.
    retry['jti']=uid()
    retry['iat']=int(time.time())
    retry['exp']=retry['iat']+120
    assert post(ingest,sign(retry)).status_code==204
    with connect(db,True) as c:
        assert c.execute('SELECT count(*) FROM messages').fetchone()[0]==1
        assert c.execute('SELECT count(*) FROM samples').fetchone()[0]==1

def test_dedup_off_and_conflict(setup):
    db,kp,key,sign,ingest,view=setup;p=packet();assert post(ingest,sign(p)).status_code==204
    off=copy.deepcopy(p);off.update(jti=uid(),event_seq=2,event_kind='vehicle_off',ignition=2,observed_at=stamp())
    assert post(ingest,sign(off)).status_code==204
    latest=view.get('/api/latest?device=test-car').json();assert latest['event']['kind']=='vehicle_off'
    assert latest['sample']['sample_id']==p['sample']['sample_id']
    with connect(db,True) as c:assert c.execute('SELECT count(*) FROM samples').fetchone()[0]==1
    off['event_kind']='resume';off['ignition']=4
    assert post(ingest,sign(off)).status_code==409
    off.update(jti=uid(),event_seq=3);off['sample']['signals'][0]['value']=99
    assert post(ingest,sign(off)).status_code==409
    with connect(db,True) as c:assert c.execute('SELECT count(*) FROM messages').fetchone()[0]==2

def test_energy_sample_is_stored_without_replacing_latest_state(setup):
    db,kp,key,sign,ingest,view=setup
    today=datetime.now(timezone.utc).date()
    def at(day, clock): return f'{day.isoformat()}T{clock}:00+00:00'
    previous=packet()
    previous.update(observed_at=at(today-timedelta(days=1),'07:59'))
    previous['sample']['captured_at']=at(today-timedelta(days=1),'07:59')
    assert post(ingest,sign(previous)).status_code==204
    energy=copy.deepcopy(previous)
    boot=uid()
    energy.update(jti=uid(),boot_session_id=boot,session_id=uid(),event_seq=1,event_kind='energy',energy_session_id=uid(),observed_at=at(today,'08:00'))
    energy['sample']=dict(sample_id=uid(),captured_at=at(today,'08:00'),signals=[
        {'key':'ID_ENERGY_VEHICLE_CNSE_STATUS','source':'property','area':0,'status':'ok','value':[100,0,50]+[None]*9+[600]+[0]*11},
        {'key':'vehicle.drive.averageTemperature','source':'virtual','status':'ok','value':25.0},
    ])
    assert post(ingest,sign(energy)).status_code==204
    later=copy.deepcopy(energy)
    later.update(jti=uid(),boot_session_id=uid(),session_id=uid(),event_seq=1,observed_at=at(today,'08:01'))
    later['sample']=dict(sample_id=uid(),captured_at=at(today,'08:01'),signals=[
        {'key':'ID_ENERGY_VEHICLE_CNSE_STATUS','source':'property','area':0,'status':'ok','value':[110,0,58]+[None]*9+[600]+[0]*11},
        {'key':'vehicle.drive.averageTemperature','source':'virtual','status':'ok','value':27.0},
    ])
    assert post(ingest,sign(later)).status_code==204
    state=copy.deepcopy(previous)
    state.update(jti=uid(),boot_session_id=boot,session_id=energy['session_id'],event_seq=3,observed_at=at(today,'08:02'))
    state['sample']['sample_id']=uid()
    state['sample']['captured_at']=at(today,'08:02')
    assert post(ingest,sign(state)).status_code==204
    latest=view.get('/api/latest?device=test-car').json()
    assert latest['event']['seq']==3
    assert latest['sample']['sample_id']==state['sample']['sample_id']
    report=view.get('/api/trips',params={'device':'test-car','day':today.isoformat(),'period':'day','tz':'UTC'}).json()
    assert report['count']==1
    session=report['stationary_energy_sessions'][0]
    assert session['drive_kwh']==1 and session['aux_kwh']==.8 and session['energy_kwh']==1.8
    assert session['battery_temp_start_c']==25 and session['battery_temp_end_c']==27
    assert session['ending']=='last_observed'
    with connect(db,True) as c:
        assert c.execute("SELECT count(*) FROM messages WHERE kind='energy'").fetchone()[0]==2
        assert c.execute('SELECT count(*) FROM samples').fetchone()[0]==4


def test_battery_temperature_charging_series(setup):
    db,_,_,_,_,view=setup
    base=datetime(2026,1,1,tzinfo=timezone.utc)
    for i,(soc,temp) in enumerate([(40,25.0),(45,26.0),(50,27.0)]):
        p=packet()
        p['observed_at']=(base+timedelta(minutes=i*5)).isoformat()
        p['sample']['captured_at']=p['observed_at']
        p['event_kind']='energy'
        p['energy_session_id']=uid()
        p['sample']['signals']=[
            {'key':'ID_DRIVE_TOTAL_MILE_VALUE','source':'property','area':0,'status':'ok','value':10000},
            {'key':'ID_DRIVE_REEV_TOTAL_MILE_VALUE','source':'property','area':0,'status':'ok','value':[5000,5000]},
            {'key':'soc.soc','source':'meter','topic':'0x8001','status':'ok','value':soc},
            {'key':'vehicle.drive.averageTemperature','source':'virtual','status':'ok','value':temp},
        ]
        save(db,p)
    report=view.get('/api/trips',params={'device':'test-car','day':'2026-01-01','period':'day','tz':'UTC'}).json()
    charge=next(fill for fill in report['fills'] if fill['kind']=='charge')
    assert charge['battery_temp_start_c']==25 and charge['battery_temp_end_c']==27
    assert charge['battery_temp_points']==[
        {'time':1767225600.0,'value':25.0},
        {'time':1767225900.0,'value':26.0},
        {'time':1767226200.0,'value':27.0},
    ]


def test_stationary_energy_soc_uses_only_observations_within_session(setup):
    db,_,_,_,_,view=setup
    base=datetime(2026,1,1,8,tzinfo=timezone.utc)
    boot, identity, energy_id = uid(), uid(), uid()

    def add(seconds, soc=None, energy=None):
        p=packet()
        at=base+timedelta(seconds=seconds)
        p.update(observed_at=at.isoformat(),boot_session_id=boot,session_id=identity,event_seq=seconds+2)
        p['sample']['captured_at']=at.isoformat()
        if energy is not None:
            p.update(event_kind='energy',energy_session_id=energy_id)
            p['sample']['signals']=[dict(key='ID_ENERGY_VEHICLE_CNSE_STATUS',source='property',area=0,
                                         status='ok',value=[energy,0,0]+[0]*21)]
        else:
            p['sample']['signals'][0]['value']=soc
        save(db,p)

    add(-1,80)
    add(0,energy=100)
    add(20,73)
    add(40,72)
    add(60,energy=110)
    add(61,20)

    for seconds, soc, odometer in ((700,69,1000),(720,68,1001)):
        p=packet()
        at=base+timedelta(seconds=seconds)
        p.update(observed_at=at.isoformat(),boot_session_id=boot,session_id=identity,event_seq=seconds+2)
        p['sample']['captured_at']=at.isoformat()
        p['sample']['signals']=[
            dict(key='ID_DRIVE_TOTAL_MILE_VALUE',source='property',area=0,status='ok',value=odometer*10),
            dict(key='soc.soc',source='meter',topic='0x8001',status='ok',value=soc),
        ]
        save(db,p)

    route=packet()
    route.pop('sample')
    route.update(event_kind='route', observed_at=(base+timedelta(seconds=160)).isoformat(), route_points=[
        dict(captured_at=(base+timedelta(seconds=100)).isoformat(), latitude=55.7500, longitude=37.6100,
             accuracy_m=5, speed_kmh=18),
        dict(captured_at=(base+timedelta(seconds=160)).isoformat(), latitude=55.7510, longitude=37.6110,
             accuracy_m=5, speed_kmh=24),
    ])
    save(db,route)

    params=dict(device='test-car',day='2026-01-01',period='day',tz='UTC')
    session=view.get('/api/trips',params=params).json()['stationary_energy_sessions'][0]
    assert session['soc_start_pct']==73 and session['soc_end_pct']==69
    assert session['soc_start_time']==(base+timedelta(seconds=20)).timestamp()
    assert session['soc_end_from_trip'] is True
    assert session['soc_end_time']==(base+timedelta(seconds=700)).timestamp()

    with connect(db) as c:
        c.execute("DELETE FROM samples WHERE captured=?",((base+timedelta(seconds=40)).timestamp(),))
    session=view.get('/api/trips',params=params).json()['stationary_energy_sessions'][0]
    assert session['soc_start_pct']==73 and session['soc_end_pct']==69
    assert session['soc_end_from_trip'] is True
    assert session['soc_end_time']==(base+timedelta(seconds=700)).timestamp()
    with connect(db) as c:
        c.execute("DELETE FROM samples WHERE captured=?",((base+timedelta(seconds=20)).timestamp(),))
    session=view.get('/api/trips',params=params).json()['stationary_energy_sessions'][0]
    assert 'soc_start_pct' not in session and session['soc_end_pct']==69


def test_stationary_energy_bridges_only_continuous_service_restarts():
    from qiyuan.trips import stationary_energy_sessions
    def row(time, boot, session, drive, aux, energy_session=None, battery_temp=None):
        metadata=dict(session_id=session)
        if energy_session is not None: metadata['energy_session_id']=energy_session
        return dict(
            boot=boot,
            metadata=json.dumps(metadata),
            sample_id=uid(),
            captured=time,
            raw=json.dumps(dict(signals=[dict(
                key='ID_ENERGY_VEHICLE_CNSE_STATUS', source='property', area=0,
                status='ok', value=[drive,0,aux]+[0]*21)])),
            metrics=json.dumps({'battery_temp_c':battery_temp}),
        )
    first = row(0, uid(), uid(), 100, 50, battery_temp=25.0)
    restart = row(60, uid(), uid(), 110, 58, battery_temp=27.0)
    sessions = stationary_energy_sessions([first, restart])
    assert len(sessions)==1
    assert sessions[0]['samples']==2 and sessions[0]['energy_kwh']==1.8
    assert sessions[0]['battery_temp_start_c']==25 and sessions[0]['battery_temp_end_c']==27

    assert not stationary_energy_sessions([first, restart], [60])
    assert not stationary_energy_sessions([first, row(181, uid(), uid(), 110, 58)])
    assert not stationary_energy_sessions([first, row(60, uid(), uid(), 0, 58)])

    energy_session = uid()
    explicit_first = row(0, uid(), uid(), 100, 50, energy_session)
    explicit_second = row(60, uid(), uid(), 110, 58, energy_session)
    explicit_sessions = stationary_energy_sessions([explicit_first, explicit_second])
    assert len(explicit_sessions)==1
    assert explicit_sessions[0]['energy_session_id']==energy_session
    assert explicit_sessions[0]['energy_kwh']==1.8

    different = [explicit_first, row(60, uid(), uid(), 110, 58, uid())]
    assert not stationary_energy_sessions(different)

    legacy_same_session = [row(0, 'boot', 'drive', 100, 50), row(60, 'boot', 'drive', 110, 58)]
    assert not stationary_energy_sessions(legacy_same_session, [60])


def test_order_and_concurrent_replay(setup):
    db,kp,key,sign,ingest,view=setup;p=packet();p['event_seq']=5
    with ThreadPoolExecutor(max_workers=4) as pool:assert sum(pool.map(lambda _:save(db,p),range(4)))==1
    older=copy.deepcopy(p);older.update(jti=uid(),event_seq=2,event_kind='vehicle_off',ignition=2);save(db,older)
    assert view.get('/api/latest?device=test-car').json()['event']['seq']==5
    newer=packet();save(db,newer)
    older.update(jti=uid(),event_seq=6);save(db,older)
    assert view.get('/api/latest?device=test-car').json()['event']['boot']==newer['boot_session_id']

def test_late_old_boot_packet_does_not_replace_newer_current_state(setup):
    db,_,_,_,_,view=setup
    new=packet()
    new.update(boot_session_id=uid(),session_id=uid(),event_seq=1,
               observed_at='2026-01-01T12:00:00+00:00')
    new['sample'].update(sample_id=uid(),captured_at='2026-01-01T12:00:00+00:00')
    save(db,new)

    late_old=packet()
    late_old.update(boot_session_id=uid(),session_id=uid(),event_seq=1,
                    observed_at='2026-01-01T11:00:00+00:00')
    late_old['sample'].update(sample_id=uid(),captured_at='2026-01-01T11:00:00+00:00')
    save(db,late_old)

    current=view.get('/api/latest',params={'device':'test-car'}).json()['event']
    assert current['boot']==new['boot_session_id']
    assert current['seq']==new['event_seq']

def test_rate_and_history_limits(setup):
    db,kp,key,sign,ingest,view=setup
    for _ in range(30):assert post(ingest,sign(packet())).status_code==204
    assert post(ingest,sign(packet())).status_code==429
    now=time.time();r=view.get('/api/history',params={'device':'test-car','start':now-86400,'end':now+60,'points':10})
    assert r.status_code==200 and len(r.json())<=11
    assert view.get('/api/history',params={'device':'test-car','start':0,'end':now,'metric':'raw'}).status_code==400

def test_backup_restore(setup,tmp_path):
    db,kp,key,sign,ingest,view=setup;p=packet();save(db,p);backup=tmp_path/'backup.db'
    subprocess.run([sys.executable,'-m','qiyuan.cli','backup',str(db),str(backup)],check=True)
    with connect(backup,True) as c:
        assert c.execute('PRAGMA integrity_check').fetchone()[0]=='ok'
        assert c.execute('SELECT count(*) FROM messages').fetchone()[0]==1

def test_decode_guards():
    def sig(k,v,source='property',**kw):return dict(key=k,value=v,source=source,status='ok',area=0,**kw)
    virtual=sig('vehicle.drive.averageTemperature',31.5,'virtual')
    sample={'signals':[sig('ID_DRIVE_TOTAL_MILE_VALUE',26000),sig('ID_DRIVE_REEV_TOTAL_MILE_VALUE',[8000,18000]),sig('soc.soc',255,'meter',topic='0x8001'),sig('fuel_left_percent',72,'meter',topic='other'),virtual]}
    m=metrics(sample);assert m['odometer_km']==2600 and m['ev_lifetime_km']==1800 and m['ice_lifetime_km']==800
    assert m['soc_pct'] is None and m['fuel_pct'] is None and m['charging_state'] is None
    assert m['battery_temp_c']==31.5
    sample['signals'].append(sig('ID_ENERGY_BCU_PARAMS_STATUS[16]',65))
    assert metrics(sample)['battery_temp_c']==25
    sample['signals'][-1]['value']=126
    assert metrics(sample)['battery_temp_c']==31.5
    virtual['value']=255
    assert metrics(sample)['battery_temp_c'] is None
    sample['signals'][1]['value']=[0,0];assert metrics(sample)['ev_lifetime_km'] is None

def test_revocation(setup):
    db,kp,key,sign,ingest,view=setup;keys=json.loads(kp.read_text());keys['known']['revoked']=True;kp.write_text(json.dumps(keys))
    with pytest.raises(Invalid):verify(sign(packet()).encode(),load_keys(kp))

def test_storage_failure_is_not_acknowledged(setup,monkeypatch):
    db,kp,key,sign,ingest,view=setup
    def fail(*args):raise sqlite3.OperationalError('disk full')
    monkeypatch.setattr('qiyuan.apps.save',fail)
    assert post(ingest,sign(packet())).status_code==503

def test_null_sample_and_bad_shapes(setup):
    db,kp,key,sign,ingest,view=setup;p=packet();p.update(sample=None,event_kind='vehicle_off',ignition=2)
    assert post(ingest,sign(p)).status_code==204
    assert view.get('/api/latest?device=test-car').json()['sample'] is None
    for sample in [[],{'sample_id':uid(),'captured_at':stamp(),'signals':[[]]}, {'sample_id':uid(),'captured_at':'yesterday','signals':[]}]:
        p=packet();p['sample']=sample;assert post(ingest,sign(p)).status_code==401

def test_loopback_only_default_hosts(setup):
    db,kp,key,sign,ingest,view=setup
    with TestClient(view_app(db),base_url='http://127.0.0.1:8001') as local:
        assert local.get('/api/devices').status_code==200
        assert local.get('/api/devices',headers={'Host':'192.0.2.5'}).status_code==400
        assert local.get('/api/devices',headers={'Host':'localhost:8001'}).status_code==200
        assert local.get('/api/devices',headers={'Host':'ingest.example.org'}).status_code==400
        assert local.get('/api/devices',headers={'Origin':'http://attacker.example'}).status_code==403


def test_health_reads_storage_without_writing(setup):
    db,kp,key,sign,ingest,view=setup
    assert view.get('/health').json()=={'status':'ok','database':'readable'}
    assert ingest.get('/health').status_code==404
    with TestClient(ingest_app(db,kp),client=('127.0.0.1',12345)) as local:
        assert local.get('/health').status_code==200
        with connect(db,True) as c:
            assert c.execute('SELECT count(*) FROM messages').fetchone()[0]==0
        with connect(db) as c:c.execute('DROP TABLE boots')
        assert local.get('/health').status_code==503
        assert view.get('/health').status_code==503


def test_health_missing_database_is_not_created(tmp_path):
    db=tmp_path/'missing.db'
    with TestClient(view_app(db,['testserver'])) as client:
        assert client.get('/health').status_code==503
    assert not db.exists()


def test_sparse_history_keeps_every_sample_even_in_week_range(setup):
    db,kp,key,sign,ingest,view=setup
    first=time.time()-7200
    for i in range(13):
        p=packet();p['sample']['captured_at']=datetime.fromtimestamp(first+i*300,timezone.utc).isoformat();p['sample']['signals'][0]['value']=45-i
        save(db,p)
    params={'device':'test-car','start':first-7*86400,'end':first+7200,'points':600}
    rows=view.get('/api/history',params=params).json()
    assert len(rows)==13 and [r['value'] for r in rows]==list(range(45,32,-1))
    d=view.get('/api/history',params={**params,'details':True}).json()
    assert d['total']==13 and not d['aggregated'] and d['points']==rows
    d=view.get('/api/history',params={**params,'points':10,'details':True}).json()
    assert d['aggregated'] and len(d['points'])<=10 and d['points'][-1]['value']==33


def test_vehicle_states_are_scoped_and_missing_is_not_off(setup):
    from qiyuan.core import vehicle_states
    def prop(key,value,area,status='ok',source='property'):
        return {'key':key,'value':value,'area':area,'status':status,'source':source}
    sample={'signals':[prop('ID_WINDOW_POSITION',1,16),prop('ID_WINDOW_POSITION',51,64),prop('ID_WINDOW_POSITION',0,256),prop('ID_WINDOW_POSITION',101,1024),prop('ID_WINDOW_POSITION',95,65536),prop('ID_DOOR_OPEN_STATUS',2,1),prop('ID_DOOR_OPEN_STATUS',1,4),prop('ID_AC_ON_SWITCH',1,1),prop('ID_AC_TMP_VALUE',17,1),prop('ID_AC_TMP_VALUE',17,4,'unavailable')]}
    rows={r['key']:r for r in vehicle_states(sample)}
    assert rows['window_16']['value']=='Закрыто' and rows['window_64']['value']=='Открыто на 50%'
    assert rows['window_256']['state']=='unknown' and rows['window_1024']['state']=='open'
    assert rows['window_65536']['value']=='Полностью открыто'
    assert rows['door_1']['value']=='Закрыта' and rows['door_4']['value']=='Открыта'
    assert rows['ac']['value']=='Включён' and rows['temperature_1']['value']=='26 °C'
    assert rows['temperature_4']['state']=='unknown' and rows['seat_heat_driver']['value']=='Нет данных'
    for value,area,source in [(2,1,'property'),(True,1,'property'),(1,4,'property'),(1,1,'meter')]:
        assert next(r for r in vehicle_states({'signals':[prop('ID_AC_ON_SWITCH',value,area,source=source)]}) if r['key']=='ac')['state']=='unknown'
    assert next(r for r in vehicle_states({'signals':[prop('ID_AC_ON_SWITCH',0,1)]}) if r['key']=='ac')['value']=='Выключен'
    assert all(r['state']=='unknown' for r in vehicle_states(None))
    db,kp,key,sign,ingest,view=setup;p=packet();p['sample']['signals']=sample['signals'];save(db,p)
    data=view.get('/api/latest?device=test-car').json()
    assert data['states']==vehicle_states(p['sample'])


def test_reading_guide_stays_private(setup):
    db,kp,key,sign,ingest,view=setup
    assert view.get('/signal-guide.js').status_code==200
    assert 'SignalGuide' in view.get('/signal-guide.js').text
    assert ingest.get('/signal-guide.js').status_code==404
    page=view.get('/').text
    assert 'readingSearch' in page and 'readingFilter' in page
    assert page.index('/signal-guide.js') < page.index('/app.js')

def test_parked_event_is_on_only_and_does_not_accept_startup_diagnostics(setup):
    db,kp,key,sign,ingest,view=setup
    p=packet();p['event_kind']='parked'
    assert post(ingest,sign(p)).status_code==204
    assert view.get('/api/events',params={'device':'test-car'}).json()[0]['kind']=='parked'
    p=packet();p['event_kind']='parked';p['ignition']=2
    assert post(ingest,sign(p)).status_code==401
    p=packet();p['event_kind']='parked';p['startup_diagnostics']={}
    assert post(ingest,sign(p)).status_code==401

def test_latest_position_survives_missing_and_older_fixes(setup):
    db,_,_,_,_,view=setup
    def latest(device='test-car'):
        return view.get('/api/latest',params={'device':device}).json()
    def record(t=None,**fields):
        p=packet()
        if t is not None:
            p['sample']['location']={'fix':dict(latitude=0,longitude=0,accuracy_m=5,time=t,**fields)}
        save(db,p)
        return p['sample']['sample_id']

    record()
    assert latest()['location'] is None
    now=int(time.time()*1000)
    record(now-10000)
    record(now-20000)
    record(now,mock=True)
    last=record()
    state=latest()
    assert state['sample']['sample_id']==last
    assert state['sample']['metrics'].get('latitude') is None
    assert state['location']['latitude']==state['location']['longitude']==0
    assert state['location']['fix_time']==(now-10000)/1000
    assert latest('other-car')['location'] is None

    # An old receiver clock running ahead must not hide the next fix.
    record(now+300000)
    assert latest()['location']['received_at']<latest()['location']['fix_time']
    next_time=int(time.time()*1000)+1
    record(next_time)
    assert latest()['location']['fix_time']==next_time/1000

def test_stale_location_fix_is_not_stored_in_metrics(setup):
    db,_,_,_,_,_=setup
    now=int(time.time()*1000)
    p=packet()
    p['sample']['location']={'age_seconds':121,'fix':{'latitude':55.75,'longitude':37.61,'accuracy_m':5,'time':now}}
    save(db,p)
    with connect(db,True) as c:
        stored=json.loads(c.execute('SELECT metrics FROM samples').fetchone()['metrics'])
    assert stored.get('latitude') is None and stored.get('longitude') is None
    fresh=metrics({'location':{'age_seconds':120,'fix':{'latitude':55.75,'longitude':37.61,'accuracy_m':5,'time':now}}})
    assert fresh['latitude']==55.75 and fresh['longitude']==37.61

def test_private_chart_projection(setup):
    db,_,_,_,ingest,view=setup
    start=int(time.time())-9000
    for i in range(14):
        p=packet()
        if i==13:p['iss']='other'
        s=p['sample']
        s['captured_at']=datetime.fromtimestamp(start+i*60,timezone.utc).isoformat()
        s['location']={'fix':{'latitude':12.25,'longitude':-34.75,'accuracy_m':10,'time':start*1000}}
        s['signals']+=[dict(key='ID_WINDOW_POSITION',area=64,source='property',status='ok',group='body',value=i+1),
                       dict(key='ID_DOOR_KEY_SET_STATUS',area=0,source='property',status='ok',group='body',value=[1,None,2]),
                       dict(key='unavailable',area=0,source='property',status='unavailable',value=1),
                       dict(key='text',area=0,source='property',status='ok',value='skip text')]
        save(db,p)
    params=dict(device='test-car',start=start,end=start+900)
    assert ingest.get('/api/series',params=params).status_code==404
    resp=view.get('/api/series',params=params)
    assert resp.status_code==200 and 'latitude' not in resp.text and 'skip text' not in resp.text
    a=resp.json()
    assert a['total']==13 and not a['sampled'] and len(a['rows'])==13
    assert a['fields']==[['meter','soc.soc','0x8001','other'],['property','ID_WINDOW_POSITION',64,'body'],['property','ID_DOOR_KEY_SET_STATUS',0,'body']]
    assert a['rows'][0][2]=={'0':51,'1':1,'2':[1,None,2]}
    assert a['rows'][0][3]['soc_pct']==51
    b=view.get('/api/series',params={**params,'points':10}).json()
    assert b['total']==13 and b['sampled'] and len(b['rows'])==10
    assert b['rows'][0]==a['rows'][0] and b['rows'][-1]==a['rows'][-1]
    assert ingest.get('/api/route',params=params).status_code==404
    route=view.get('/api/route',params=params)
    assert route.status_code==200
    route_data=route.json()
    assert route_data['total']==13 and not route_data['sampled'] and len(route_data['points'])==13
    assert route_data['points'][0]=={'latitude':12.25,'longitude':-34.75,'accuracy_m':10,'time':start}
    sampled_route=view.get('/api/route',params={**params,'points':10}).json()
    assert sampled_route['total']==13 and sampled_route['sampled'] and len(sampled_route['points'])==10
    assert view.get('/api/route',params={**params,'end':start+367*86400}).status_code==400
    assert view.get('/api/route',params={**params,'points':1001}).status_code==422
    assert view.get('/api/series',params={**params,'device':'absent'}).json()['rows']==[]
    assert len(view.get('/api/series',params={**params,'end':start+1}).json()['rows'])==1
    assert view.get('/api/series',params={**params,'end':start+367*86400}).status_code==400
    assert view.get('/api/series',params={**params,'points':1001}).status_code==422

def test_route_prefers_dedicated_gps_points_with_speed(setup):
    db,_,_,_,_,view=setup
    now=int(time.time())
    route=packet()
    route.pop('sample')
    route.update(event_kind='route',observed_at=datetime.fromtimestamp(now,timezone.utc).isoformat(),route_points=[
        dict(captured_at=datetime.fromtimestamp(now-20,timezone.utc).isoformat(),latitude=55.7500,longitude=37.6100,accuracy_m=5,speed_kmh=42),
        dict(captured_at=datetime.fromtimestamp(now-10,timezone.utc).isoformat(),latitude=55.7510,longitude=37.6110,accuracy_m=6,speed_kmh=47),
    ])
    save(db,route)

    data=view.get('/api/route',params=dict(device='test-car',start=now-30,end=now+1)).json()
    assert data['total']==2 and not data['sampled']
    assert data['points']==[
        dict(time=now-20,latitude=55.7500,longitude=37.6100,accuracy_m=5,speed_kmh=42),
        dict(time=now-10,latitude=55.7510,longitude=37.6110,accuracy_m=6,speed_kmh=47),
    ]

def test_dedicated_route_sampling_preserves_endpoints(setup):
    db,_,_,_,_,view=setup
    start=int(time.time())-3600
    boot=uid();session=uid()
    for batch in range(3):
        captured=[start+(batch*8+index)*10 for index in range(8)]
        route=packet()
        route.pop('sample')
        route.update(boot_session_id=boot,session_id=session,event_seq=batch+1,event_kind='route',
                     observed_at=datetime.fromtimestamp(captured[-1],timezone.utc).isoformat(),
                     route_points=[
                         dict(captured_at=datetime.fromtimestamp(point,timezone.utc).isoformat(),
                              latitude=55.75+(point-start)/10000,longitude=37.61+(point-start)/10000,
                              accuracy_m=5,speed_kmh=30)
                         for point in captured
                     ])
        save(db,route)

    data=view.get('/api/route',params=dict(device='test-car',start=start,end=start+230,points=7)).json()
    assert data['total']==24 and data['sampled'] and len(data['points'])==7
    assert [point['time'] for point in data['points']]==sorted(point['time'] for point in data['points'])
    assert data['points'][0]['time']==start
    assert data['points'][-1]['time']==start+230

def test_dedicated_route_uses_validated_timestamp_parser(setup):
    db,kp,key,sign,ingest,view=setup
    now=int(time.time())
    route=packet()
    route.pop('sample')
    route.update(event_kind='route',observed_at=datetime.fromtimestamp(now,timezone.utc).isoformat(),
                 route_points=[
                     dict(captured_at=datetime.fromtimestamp(now-20,timezone.utc).strftime('%Y%m%dT%H%M%S+0000'),
                          latitude=55.75,longitude=37.61,accuracy_m=5,speed_kmh=30),
                     dict(captured_at=datetime.fromtimestamp(now-10,timezone.utc).strftime('%Y%m%dT%H%M%S+0000'),
                          latitude=55.76,longitude=37.62,accuracy_m=5,speed_kmh=31),
                 ])
    assert post(ingest,sign(route)).status_code==204
    data=view.get('/api/route',params=dict(device='test-car',start=now-30,end=now+1)).json()
    assert [point['time'] for point in data['points']]==[now-20,now-10]

def test_gps_only_trips_recover_gps_distance_and_energy_counters(setup):
    from qiyuan.trips import GAP,gps_only_trips
    db,_,_,_,_,view=setup
    start=datetime(2026,1,1,tzinfo=timezone.utc).timestamp()

    def add_route(offset):
        route=packet()
        route.pop('sample')
        route.update(event_kind='route',observed_at=datetime.fromtimestamp(start+offset+60,timezone.utc).isoformat(),route_points=[
            dict(captured_at=datetime.fromtimestamp(start+offset,timezone.utc).isoformat(),latitude=55.7500,longitude=37.6100,accuracy_m=5,speed_kmh=18),
            dict(captured_at=datetime.fromtimestamp(start+offset+60,timezone.utc).isoformat(),latitude=55.7510,longitude=37.6110,accuracy_m=5,speed_kmh=24),
        ])
        save(db,route)

    def add_energy(offset,fuel,energy):
        probe=packet()
        probe.update(event_kind='energy',observed_at=datetime.fromtimestamp(start+offset,timezone.utc).isoformat())
        probe['sample']=dict(sample_id=uid(),captured_at=datetime.fromtimestamp(start+offset,timezone.utc).isoformat(),signals=[
            dict(key='ID_ENERGY_VEHICLE_FUEL_STATUS',source='property',area=0,status='ok',value=[fuel,0,fuel//2]+[0]*25),
            dict(key='ID_ENERGY_VEHICLE_CNSE_STATUS',source='property',area=0,status='ok',value=[energy,0,energy//2]+[0]*21),
        ])
        save(db,probe)

    add_energy(50,100,1000)
    add_route(60)
    add_energy(190,108,1020)
    add_route(120+GAP+1)
    response=view.get('/api/trips',params=dict(device='test-car',period='day',day='2026-01-01',tz='UTC'))
    report=response.json()
    assert report['count']==0 and len(report['trips'])==2 and 'latitude' not in response.text
    recovered=next(trip for trip in report['trips'] if trip['start']==start+60)
    assert recovered['gps_only'] and recovered['km'] is None and recovered['gps_km'] > 0
    assert recovered['fuel_delta']==1.2 and recovered['energy_delta']==3
    assert recovered['drive_kwh']==2 and recovered['aux_kwh']==1
    assert 'latitude' not in response.text and 'longitude' not in response.text
    points=[dict(time=start+60,latitude=55.75,longitude=37.61),dict(time=start+120,latitude=55.751,longitude=37.611)]
    assert not gps_only_trips(points,[dict(start=start+90,end=start+180)])


def test_economy_intervals_include_parking_cross_day_and_invalid_counter_deltas(setup):
    db,_,_,_,_,view=setup
    base=datetime(2026,1,5,23,50,tzinfo=timezone.utc)

    def add(minutes, km, fuel=None, energy=None, aux=None):
        p=packet()
        captured=base+timedelta(minutes=minutes)
        p['observed_at']=captured.isoformat()
        s=p['sample'];s['captured_at']=captured.isoformat()
        signals=[]
        if km is not None:
            raw_odo=round(km*10)
            signals.extend([
                dict(key='ID_DRIVE_TOTAL_MILE_VALUE',source='property',area=0,status='ok',value=raw_odo),
                dict(key='ID_DRIVE_REEV_TOTAL_MILE_VALUE',source='property',area=0,status='ok',value=[raw_odo//2,raw_odo-raw_odo//2]),
            ])
        if fuel is not None:
            signals.append(dict(key='ID_ENERGY_VEHICLE_FUEL_STATUS',source='property',area=0,status='ok',
                                value=[fuel,0,0]+[0]*25))
        if energy is not None:
            signals.append(dict(key='ID_ENERGY_VEHICLE_CNSE_STATUS',source='property',area=0,status='ok',
                                value=[energy,0,aux]+[0]*21))
        s['signals']=signals
        save(db,p)

    add(0,100,100,1000,100)
    add(5,101,110,990,105)
    add(9,101,115)  # Missing energy must not be treated as zero.
    add(10,None,116)  # No odometer: next valid odometer interval spans this sample.
    add(15,101,2,980,130)  # Fuel counter reset: it is unavailable, not zero.
    add(20,102,7,970,140)
    result=view.get('/api/trips',params=dict(device='test-car',day='2026-01-07',period='week',tz='UTC',economy='true'))
    assert result.status_code==200
    data=result.json()
    intervals=data['economy_intervals']
    assert len(intervals)==4
    assert intervals[0]==dict(start=base.timestamp(),end=(base+timedelta(minutes=5)).timestamp(),
                               km=1.0,fuel_delta=1.0,energy_delta=-0.5,
                               period_boundary=False,crosses_day=False)
    assert intervals[1]==dict(start=(base+timedelta(minutes=5)).timestamp(),
                               end=(base+timedelta(minutes=9)).timestamp(),km=0.0,
                               fuel_delta=0.5,energy_delta=None,period_boundary=False,crosses_day=False)
    assert intervals[2]==dict(start=(base+timedelta(minutes=9)).timestamp(),
                               end=(base+timedelta(minutes=15)).timestamp(),km=0.0,
                               fuel_delta=None,energy_delta=None,period_boundary=False,crosses_day=True)
    assert intervals[3]['km']==1.0 and intervals[3]['fuel_delta']==0.5 and intervals[3]['energy_delta']==0.0
    assert intervals[2]['start'] < datetime(2026,1,6,tzinfo=timezone.utc).timestamp() < intervals[2]['end']
    jan6=view.get('/api/trips',params=dict(device='test-car',day='2026-01-06',period='day',tz='UTC',economy='true')).json()
    assert jan6['economy_interval_count']==2
    assert jan6['economy_intervals']==[{**intervals[2], 'period_boundary':True},intervals[3]]
    assert jan6['economy_intervals'][0]['period_boundary'] and jan6['economy_intervals'][0]['crosses_day']
    assert not jan6['economy_intervals'][1]['period_boundary']
    assert jan6['economy_days'][0]['date']=='2026-01-06'
    assert jan6['economy_days'][0]['energy_delta']==0.0
    assert jan6['economy_days'][0]['coverage']['period_boundary_intervals']==1
    assert jan6['economy_days'][0]['coverage']['missing']==['fuel','energy','day_end']
    assert data['economy_interval_count']==4 and data['economy_intervals_complete']
    assert data['economy_intervals_omitted']==0
    assert len(data['economy_days'])==7
    assert data['economy_days'][:2]==[
        dict(date='2026-01-05',start=intervals[0]['start'],end=intervals[1]['end'],km=1.0,
             fuel_delta=1.5,energy_delta=-0.5,
             coverage=dict(intervals=2,distance=2,fuel=2,energy=1,period_boundary_intervals=0,
                           cross_day_intervals=0,partial=True,missing=['energy','day_start','day_end'])),
        dict(date='2026-01-06',start=intervals[2]['start'],end=intervals[3]['end'],km=1.0,
             fuel_delta=0.5,energy_delta=0.0,
             coverage=dict(intervals=2,distance=2,fuel=1,energy=1,period_boundary_intervals=0,
                           cross_day_intervals=1,partial=True,missing=['fuel','energy','day_end'])),
    ]
    assert data['economy_days'][2]['start'] is None and data['economy_days'][2]['coverage']['partial']
    for key in ('start','end','km','fuel_delta','energy_delta'):
        assert jan6['economy_days'][0][key]==data['economy_days'][1][key]
    assert 'signals' not in result.text and 'raw' not in result.text


def test_economy_intervals_are_partial_and_do_not_fabricate_counter_zeroes(setup):
    db,_,_,_,_,view=setup
    base=datetime(2026,2,1,tzinfo=timezone.utc)
    for minute,km in [(2,500),(8,501)]:
        p=packet();captured=base+timedelta(minutes=minute)
        p['observed_at']=captured.isoformat();p['sample']['captured_at']=captured.isoformat()
        p['sample']['signals']=[dict(key='ID_DRIVE_TOTAL_MILE_VALUE',source='property',area=0,status='ok',value=round(km*10))]
        save(db,p)
    report=view.get('/api/trips',params=dict(device='test-car',day='2026-02-01',period='day',tz='UTC',economy='true')).json()
    assert report['economy_intervals']==[dict(start=(base+timedelta(minutes=2)).timestamp(),
                                               end=(base+timedelta(minutes=8)).timestamp(),km=1.0,
                                               fuel_delta=None,energy_delta=None,
                                               period_boundary=False,crosses_day=False)]
    assert report['economy_days'][0]['coverage']['missing']==['fuel','energy','day_start','day_end']


def test_economy_rollups_are_complete_when_interval_output_is_capped(setup,monkeypatch):
    db,_,_,_,_,view=setup
    monkeypatch.setattr('qiyuan.trips.MAX_ECONOMY_INTERVALS',2)
    base=datetime(2026,1,5,20,58,tzinfo=timezone.utc)
    for i in range(4):
        p=packet();at=base+timedelta(minutes=i)
        p['observed_at']=at.isoformat();p['sample']['captured_at']=at.isoformat()
        p['sample']['signals']=[
            dict(key='ID_DRIVE_TOTAL_MILE_VALUE',source='property',area=0,status='ok',value=1000+i),
            dict(key='ID_ENERGY_VEHICLE_FUEL_STATUS',source='property',area=0,status='ok',value=[100+i,0,0]+[0]*25),
            dict(key='ID_ENERGY_VEHICLE_CNSE_STATUS',source='property',area=0,status='ok',value=[1000-i,0,100]+[0]*21),
        ]
        save(db,p)
    # Energy probes do not subdivide or double count ordinary odometer intervals.
    p=packet();p['event_kind']='energy';at=base+timedelta(seconds=90)
    p['observed_at']=at.isoformat();p['sample']['captured_at']=at.isoformat()
    p['sample']['signals']=[dict(key='ID_DRIVE_TOTAL_MILE_VALUE',source='property',area=0,status='ok',value=1001)]
    save(db,p)
    report=view.get('/api/trips',params=dict(device='test-car',day='2026-01-06',period='week',tz='Europe/Moscow',economy='true')).json()
    assert report['economy_interval_count']==3 and not report['economy_intervals_complete']
    assert report['economy_intervals_omitted']==1 and len(report['economy_intervals'])==2
    assert [day['date'] for day in report['economy_days'][:2]]==['2026-01-05','2026-01-06']
    assert [day['coverage']['intervals'] for day in report['economy_days'][:2]]==[1,2]
    assert all(day['coverage']['partial'] for day in report['economy_days'])
    assert sum(day['fuel_delta'] or 0 for day in report['economy_days'])==pytest.approx(.3)
    assert sum(day['energy_delta'] or 0 for day in report['economy_days'])==pytest.approx(-.3)


def test_economy_odometer_reset_does_not_erase_other_metrics(setup):
    db,_,_,_,_,view=setup
    base=datetime(2026,1,1,tzinfo=timezone.utc)
    for i,odo in enumerate([1000,900,901]):
        p=packet();at=base+timedelta(minutes=i)
        p['observed_at']=at.isoformat();p['sample']['captured_at']=at.isoformat()
        p['sample']['signals']=[
            dict(key='ID_DRIVE_TOTAL_MILE_VALUE',source='property',area=0,status='ok',value=odo),
            dict(key='ID_ENERGY_VEHICLE_FUEL_STATUS',source='property',area=0,status='ok',value=[100+i,0,0]+[0]*25),
        ]
        save(db,p)
    report=view.get('/api/trips',params=dict(device='test-car',day='2026-01-01',period='day',tz='UTC',economy='true')).json()
    assert [interval['km'] for interval in report['economy_intervals']]==[None,.1]
    assert [interval['fuel_delta'] for interval in report['economy_intervals']]==[.1,.1]
    assert report['economy_days'][0]['coverage']==dict(intervals=2,distance=1,fuel=2,energy=0,
                                                        period_boundary_intervals=0,cross_day_intervals=0,
                                                        partial=True,missing=['distance','energy','day_end'])
    assert report['economy_days'][0]['energy_delta'] is None


def test_economy_opt_in_avoids_decoding_all_raw_samples(setup, monkeypatch):
    import qiyuan.trips as trips
    db,_,_,_,_,view=setup
    base=datetime(2026,1,1,tzinfo=timezone.utc)
    for i in range(3):
        p=packet();at=base+timedelta(minutes=5*i)
        p['observed_at']=at.isoformat();p['sample']['captured_at']=at.isoformat()
        p['sample']['signals']=[dict(key='ID_DRIVE_TOTAL_MILE_VALUE',source='property',area=0,status='ok',value=1000+i)]
        save(db,p)
    seen=[]
    original=trips.trip_counters
    def count_decodes(sample):
        seen.append(sample['sample_id'])
        return original(sample)
    monkeypatch.setattr(trips,'trip_counters',count_decodes)
    params=dict(device='test-car',day='2026-01-01',period='day',tz='UTC')
    ordinary=view.get('/api/trips',params=params).json()
    assert 'economy_intervals' not in ordinary and len(seen)==2
    seen.clear()
    detailed=view.get('/api/trips',params={**params,'economy':'true'}).json()
    assert len(seen)==3 and len(detailed['economy_intervals'])==2
    for key in ('trips','fills','total','count'):
        assert detailed[key]==ordinary[key]


def test_economy_cross_boundary_day_week_totals_and_signed_energy(setup):
    db,_,_,_,_,view=setup
    base=datetime(2026,1,5,23,58,tzinfo=timezone.utc)
    for i,(fuel,energy) in enumerate([(100,1000),(101,999),(102,998),(103,997)]):
        p=packet();at=base+timedelta(minutes=i*2)
        p['observed_at']=at.isoformat();p['sample']['captured_at']=at.isoformat()
        p['sample']['signals']=[
            dict(key='ID_DRIVE_TOTAL_MILE_VALUE',source='property',area=0,status='ok',value=1000+i),
            dict(key='ID_ENERGY_VEHICLE_FUEL_STATUS',source='property',area=0,status='ok',value=[fuel,0,0]+[0]*25),
            dict(key='ID_ENERGY_VEHICLE_CNSE_STATUS',source='property',area=0,status='ok',value=[energy,0,100]+[0]*21),
        ]
        save(db,p)
    params=dict(device='test-car',tz='UTC',economy='true')
    daily=view.get('/api/trips',params={**params,'day':'2026-01-06','period':'day'}).json()
    weekly=view.get('/api/trips',params={**params,'day':'2026-01-06','period':'week'}).json()
    day=daily['economy_days'][0];week=weekly['economy_days'][1]
    assert (day['km'],day['fuel_delta'],day['energy_delta'])==(.3,.3,-.3)
    assert tuple(day[key] for key in ('km','fuel_delta','energy_delta'))==tuple(week[key] for key in ('km','fuel_delta','energy_delta'))
    assert day['coverage']['period_boundary_intervals']==1 and week['coverage']['period_boundary_intervals']==0
    assert day['coverage']['cross_day_intervals']==week['coverage']['cross_day_intervals']==1
    assert daily['economy_intervals'][0]['start']==base.timestamp()
    assert daily['economy_intervals'][0]['period_boundary']
    assert daily['trips'][0]['start']==(base+timedelta(minutes=2)).timestamp()
    assert daily['count']==3


def test_trips_private_calendar_and_consumption(setup):
    from datetime import timedelta
    db,_,_,_,ingest,view=setup
    p=packet()
    day=datetime.now(timezone.utc).date()
    start=datetime.combine(day,datetime.min.time(),tzinfo=timezone.utc)
    for i in range(3):
        p=packet();s=p['sample']
        s['captured_at']=(start+timedelta(minutes=i*5-1)).isoformat()
        s['signals'] += [dict(key=k,source='property',area=0,status='ok',value=v) for k,v in [
            ('ID_DRIVE_TOTAL_MILE_VALUE',10000+i*11),('ID_DRIVE_REEV_TOTAL_MILE_VALUE',[4000+i,6000+i*10]),
            ('ID_ENERGY_VEHICLE_FUEL_STATUS',[100+i,0,0]+[0]*9+[41]+[0]*15),
            ('ID_ENERGY_VEHICLE_CNSE_STATUS',[2010-i,0,200+2*i]+[0]*9+[563]+[0]*11)]]
        s['signals'].append(dict(key='vehicle.drive.averageTemperature',source='virtual',status='ok',value=20+i))
        save(db,p)
    params=dict(device='test-car',period='day',day=day.isoformat())
    assert ingest.get('/api/trips',params=params).status_code==404
    resp=view.get('/api/trips',params=params);d=resp.json()
    assert 'latitude' not in resp.text and 'signals' not in resp.text
    assert 'economy_intervals' not in d and 'economy_days' not in d
    assert d['count']==2 and d['total']==dict(km=1.1,ev=1,ice=.1,unassigned=0)
    assert len(d['trips'])==1 and d['trips'][0]['liters']==4.1 and d['trips'][0]['kwh']==6.3
    assert d['trips'][0]['fuel_delta']==.1 and d['trips'][0]['energy_delta']==.1
    assert d['trips'][0]['drive_kwh']==-.1 and d['trips'][0]['aux_kwh']==.2
    assert d['trips'][0]['battery_temp_avg_c']==21.5
    assert d['battery_temp_avg_c']==21.5
    assert view.get('/api/trips',params={**params,'device':'other'}).json()['count']==0
    assert view.get('/api/trips',params={**params,'tz':'Europe/Moscow'}).status_code==200
    assert view.get('/api/trips',params={**params,'tz':'not/a-real-timezone'}).status_code==400
    assert view.get('/api/trips',params={**params,'day':'2026-02-31'}).status_code==400
    assert view.get('/api/trips',params={**params,'period':'all'}).status_code==422

def test_trip_gaps_parking_and_charging():
    from qiyuan.trips import summarize,consumption
    def row(i,km,soc=40,fuel=50):
        return dict(time=i*60,sample_id=str(i),odometer_km=km,ev_lifetime_km=km-100,
                    ice_lifetime_km=100,soc_pct=soc,fuel_pct=fuel)
    rows=[row(0,100),row(5,102),row(10,102),row(15,103),row(75,105,94),row(80,108,92)]
    d=summarize(rows,{'5'},[])
    assert len(d['trips'])==2 and d['total']['unassigned']==2 and d['total']['km']==8
    day=summarize(rows[4:],set(),[],previous=rows[3])
    assert day['count']==2 and day['total']['km']==3 and day['fills'][0]['before']==40
    assert d['trips'][1]['end']==900 and d['fills'][0]['after']==94
    assert len(summarize(rows[:4],set(),[600])['trips'])==2
    assert not summarize([row(0,100),row(30,120,56)],set(),[])['fills']
    assert summarize([row(0,100),row(3,99)],set(),[])['broken']
    assert not summarize([row(0,100),row(5,100),row(9,100)],{'5'},[])['trips']
    assert len(summarize([row(0,100),row(5,101),row(15,101),row(20,102)],{'5'},[])['trips'])==2
    fills=summarize([row(0,100),row(5,100,42),row(10,100,45),row(15,100,47,60)],set(),[])['fills']
    assert len(fills)==2 and {f['kind'] for f in fills}=={'charge','fuel'}
    assert consumption({'signals':[dict(key=k,source='property',area=0,status='ok',value=[0]*12+[v])
      for k,v in [('ID_ENERGY_VEHICLE_FUEL_STATUS',511),('ID_ENERGY_VEHICLE_CNSE_STATUS',1023)]]})=={}
    assert summarize([row(0,101)],set(),[])['total']['km'] is None

def test_replenishment_ignores_packets_without_level_and_odometer():
    from qiyuan.trips import replenishments
    def row(seconds, soc=None, km=None, fuel=None):
        return dict(time=seconds, sample_id=str(seconds), soc_pct=soc, odometer_km=km, fuel_pct=fuel)

    rows = [row(0,17,2926.1), row(17), row(78), row(1992), row(1994,74,2926.1),
            row(2053), row(2115), row(2116,77,2926.1), row(2236,80,2926.1),
            row(2358,82,2926.1), row(2478,83,2926.1), row(2598,82,2926.5)]
    assert replenishments(rows,'soc_pct','charge') == [dict(
        kind='charge', start=0, end=2478, before=17, after=83, sample_id='2478')]
    assert not replenishments([row(0,17,100), row(60), row(1800,74,120)],'soc_pct','charge')
    assert not replenishments([row(0,17,100), row(60,20), row(1800,74,100)],'soc_pct','charge')
    assert replenishments([row(0,km=100,fuel=20), row(60), row(1800,km=100,fuel=30)],
                          'fuel_pct','fuel')[0]['after'] == 30

    fuel_rows = [row(0,km=2973.6,fuel=50), row(120,km=2974.2,fuel=50),
                 row(240,km=2975.0,fuel=50), row(1413,km=2976.8,fuel=100),
                 row(1587,km=2979.5,fuel=100)]
    assert replenishments(fuel_rows,'fuel_pct','fuel') == [dict(
        kind='fuel', start=240, end=1413, before=50, after=100, sample_id='1413')]
    assert not replenishments([row(0,km=100,fuel=50), row(1173,km=111,fuel=100)],
                              'fuel_pct','fuel')

def test_trip_calendar():
    from qiyuan.trips import calendar_bounds
    from datetime import date
    for period,first,end in [('week','2024-02-26','2024-03-04'),('month','2024-02-01','2024-03-01'),('year','2024-01-01','2025-01-01')]:
        assert calendar_bounds(date(2024,2,29),period)==(date.fromisoformat(first),date.fromisoformat(end))

def test_observations_incremental_private_and_per_device(setup):
    db,_,_,_,ingest,view=setup
    uri='/api/observations?device=test-car'
    assert ingest.get(uri).status_code==404
    assert view.get(uri).json()['count']==0
    def insert(t,code,dev='test-car'):
        p=packet();p['iss']=dev;s=p['sample']
        s['captured_at']=datetime.fromtimestamp(t,timezone.utc).isoformat()
        sig=dict(key='warn.warningidx',topic='0x8001',source='meter',value=code,status='ok')
        s['signals']=[sig,sig,{**sig,'topic':'0x8007','value':321},{**sig,'status':'error','value':322},
                      {**sig,'key':'tpmsfl.w','value':255},{**sig,'key':'led.epbfail','value':1},
                      {**sig,'key':'super_eco','value':False},{**sig,'key':'temperature','value':123},
                      dict(key='ID_DRIVE_ENGINE_RUN_STATUS',area=0,status='ok',source='property',value=[0,150,3]+[0]*11+[9,0,12000]+[0]*7),
                      dict(key='ID_ENERGY_BCU_STATUS',area=0,status='ok',source='property',value=[0]*11+[2]+[0]*18)]
        save(db,p)
        return s['sample_id']
    later=insert(2000,6001);insert(1000,23,'second')
    assert view.get(uri).json()['count']==1
    first=insert(1000,6001)
    insert(3000,0)
    data=view.get(uri).json()
    assert data==view.get(uri).json() and data['count']==3
    assert len(data['fields'])==4 and {r['value'] for r in data['codes']}=={6001,2,3,9}
    warning=next(c for c in data['codes'] if c['key']=='warn.warningidx')
    assert warning['count']==2 and warning['first']==[1000,first] and warning['last']==[2000,later]
    assert 'latitude' not in str(data) and 'signals' not in str(data)
    assert view.get('/api/observations?device=second').json()['count']==1
    assert view.get('/api/observations?device=absent').json()['codes']==[]

def test_observations_packet_guards():
    from qiyuan.observations import readings,CHASSIS,ENGINE,CHANNEL
    assert len(CHANNEL)==28
    s=dict(source='property',area=0,status='ok',key=CHASSIS,value=[1]*45)
    assert len(list(readings(dict(signals=[s]))))==7
    # No baseline is assumed for slot 14, including zero.
    from qiyuan.observations import Observations
    state=Observations()
    state.add(dict(id=1,hash='a',captured=1,sample_id='a',metrics='{}',raw=json.dumps(dict(signals=[{**s,'key':ENGINE,'value':[0]*24}]))))
    assert [(c['index'],c['value']) for c in state.result()['codes']]==[(14,0)]
    for bad in [dict(area=4),dict(source='meter'),dict(key=ENGINE),dict(value=[0]*44),dict(value=[-255]*45),dict(value=[True]*45),dict(value=[None]*45)]:
        assert not list(readings(dict(signals=[{**s,**bad}])))

def test_energy_manager_counters_and_resets():
    from qiyuan.trips import trip_counters,trip_usage
    def packet_for(key,values):
        return dict(source='property',key=key,area=0,status='ok',value=values)
    def counters(gas,power):
        return trip_counters(dict(signals=[
            packet_for('ID_ENERGY_REEV_OPER_STATUS',[999]+[0]*19),
            packet_for('ID_ENERGY_VEHICLE_FUEL_STATUS',[gas,0,0,30]+[0]*24),
            packet_for('ID_ENERGY_VEHICLE_CNSE_STATUS',[power,0,100,500]+[0]*20)]))
    assert counters(800,2000)==dict(fuel=(800,0),energy=(2000,100))
    for v in [-255,True,65535,16777215,4294967295,None]:
        assert counters(v,v)=={}
    assert trip_usage(counters(800,2000),dict(fuel=(809,1),energy=(1993,110)))==dict(
        fuel_delta=1,energy_delta=.3,drive_kwh=-.7,aux_kwh=1)
    assert trip_usage(counters(800,2000),counters(799,1994))==dict(energy_delta=-.6,drive_kwh=-.6,aux_kwh=0)
    assert trip_usage(counters(800,2000),counters(0,0))=={}
    assert trip_usage(counters(800,2000),dict(fuel=(900,-1),energy=(1993,90)))=={}
    assert trip_usage({},counters(800,2000))=={}
    assert trip_counters({'signals':[packet_for('ID_ENERGY_VEHICLE_FUEL_STATUS',[10]*24),
        packet_for('ID_ENERGY_VEHICLE_CNSE_STATUS',[0]*24)]})=={}

def test_park_after_last_motion():
    from qiyuan.trips import summarize
    rows=[dict(time=i*300,sample_id=str(i),odometer_km=d) for i,d in enumerate([100,102,102,102])]
    t=summarize(rows,{'2'},[])['trips'][0]
    assert t['parked'] and t['end']==300 and t['last_id']=='1'
    assert not summarize(rows,{'3'},[])['trips'][0]['parked']

def test_observations_samples_are_compared_in_capture_order(setup):
    db,_,_,_,_,view=setup
    url='/api/observations?device=test-car'
    def insert(t,ice,mode):
        p=packet(); s=p['sample']
        s['captured_at']=datetime.fromtimestamp(t,timezone.utc).isoformat()
        s['signals']=[dict(source='property',area=0,status='ok',key=k,value=v) for k,v in [
            ('ID_DRIVE_TOTAL_MILE_VALUE',1000+ice),('ID_DRIVE_REEV_TOTAL_MILE_VALUE',[ice,1000]),
            ('ID_DRIVE_ENGINE_RUN_STATUS',[0,140,mode]+[0]*11+[9,0,12000]+[0]*7),
            ('ID_OTHER_TANK_TURN_SWITCH',[1,2,2,2,2,0,1,1,0,0,0,1]+[0]*33),
            ('ID_DRIVE_SPEED_VALUE',1.5),('ID_LIGHT_BREAK_STATUS',[1,1,1])]]
        save(db,p)
    insert(1000,0,0);insert(1600,10,2)
    assert view.get(url).json()['comparisons']['ice2']==[1,1]
    insert(1300,10,0);insert(4000,11,2)
    c=view.get(url).json()['comparisons']
    assert c['ice2']==[0,1] and c['ice0']==[1,1]
    assert c['same']==c['slow']==c['lights7']==c['lights11']==[4,4]
    assert view.get(url).json()['count']==4

def test_optional_warning_book_private_only(setup):
    db,_,_,_,ingest,view=setup
    uri='/api/warning-texts'
    assert ingest.get(uri).status_code==404
    assert view.get(uri).json()=={}
    f=db.with_name('warning-texts.json')
    f.write_text(json.dumps({'17':'Сообщение X','0':'ignored','9100':'ignored','1234':None,
                             '007':'ignored','x':'ignored','18':'  '}))
    assert view.get(uri).json()=={'17':'Сообщение X'}
    assert view.get('/warning-texts.json').status_code==404
    f.write_text('invalid')
    assert view.get(uri).json()=={}
