from __future__ import annotations
import asyncio, json, os, time, re, sqlite3, hashlib
from collections import defaultdict, deque
from contextlib import asynccontextmanager
from pathlib import Path
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError
import jwt
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import ec
from fastapi import FastAPI, Request, HTTPException, Response, Query
from fastapi.responses import FileResponse
from starlette.middleware.trustedhost import TrustedHostMiddleware
from .core import *
from .diagnostics import report_view

AUD='qiyuan-telemetry-ingest-v1'
STATIC=Path(__file__).parent/'static'

def load_keys(path):
    data=json.loads(Path(path).read_text()); keys={}
    for kid,item in data.items():
        if not re.fullmatch(r'[A-Za-z0-9_-]{1,80}',kid): raise ValueError('key ID')
        if item.get('revoked'): continue
        key=serialization.load_pem_public_key(item['public_key'].encode())
        if not isinstance(key,ec.EllipticCurvePublicKey) or not isinstance(key.curve,ec.SECP256R1): raise ValueError('P-256 required')
        keys[kid]=(item['device_id'],key)
    return keys

def strict_json(raw):
    def pairs(items):
        d={}
        for k,v in items:
            if k in d: raise Invalid('duplicate JSON key')
            d[k]=v
        return d
    return json.loads(raw,object_pairs_hook=pairs,parse_constant=lambda s:(_ for _ in ()).throw(Invalid('number')))

PAYLOAD_REASONS={
    'version':'payload_version', 'identifier':'payload_identifier',
    'sequence':'payload_sequence', 'event':'payload_event',
    'interval':'payload_interval', 'ignition':'payload_ignition',
    'off':'payload_ignition', 'on':'payload_ignition',
    'timestamp':'payload_timestamp', 'sample':'payload_sample',
    'signals':'payload_signals', 'signal':'payload_signal',
    'route_sample':'payload_route', 'route_points':'payload_route',
    'route_point':'payload_route', 'route_speed':'payload_route',
    'route_time':'payload_route', 'diagnostics event kind':'payload_diagnostics',
}
REJECTION_CODES=frozenset({
    'malformed_jws', 'unknown_key', 'invalid_signature', 'jwt_time_invalid',
    'jwt_claims_invalid', 'payload_invalid', 'invalid_packet',
}) | frozenset(PAYLOAD_REASONS.values())

def reject(code):
    raise Invalid(code)

def verify(body,keys):
    try:
        text=body.decode('ascii'); parts=text.split('.')
        if len(parts)!=3 or any(not re.fullmatch(r'[A-Za-z0-9_-]+',x) for x in parts) or len(parts[0])>1024:
            reject('malformed_jws')
        header=strict_json(jwt.utils.base64url_decode(parts[0]))
        raw=jwt.utils.base64url_decode(parts[1])
        if (not isinstance(header,dict) or set(header)!={'alg','typ','kid'}
                or header['alg']!='ES256' or header['typ']!='JWT'
                or not isinstance(header['kid'],str) or len(raw)>384*1024):
            reject('malformed_jws')
    except Invalid:
        raise
    except (ValueError,TypeError,RecursionError,UnicodeError):
        reject('malformed_jws')
    try:
        dev,key=keys[header['kid']]
    except KeyError:
        reject('unknown_key')
    try:
        jwt.decode(text,key,algorithms=['ES256'],audience=AUD,issuer=dev,leeway=300,
                   options={'require':['iss','aud','jti','iat','exp']})
    except jwt.InvalidSignatureError:
        reject('invalid_signature')
    except (jwt.ExpiredSignatureError,jwt.ImmatureSignatureError):
        reject('jwt_time_invalid')
    except jwt.PyJWTError:
        reject('jwt_claims_invalid')
    except (ValueError,TypeError,UnicodeError):
        reject('jwt_claims_invalid')
    try:
        p=strict_json(raw)
        if type(p['iat']) is not int or type(p['exp']) is not int or not 0<p['exp']-p['iat']<=120:
            reject('payload_invalid')
        validate(p)
        return p
    except Invalid as error:
        reject(PAYLOAD_REASONS.get(str(error),'payload_invalid'))
    except (ValueError,KeyError,TypeError,RecursionError,UnicodeError):
        reject('payload_invalid')

class Rate:
    def __init__(self): self.times=defaultdict(deque)
    def allow(self,key):
        now=time.monotonic();q=self.times[key]
        while q and q[0]<now-60:q.popleft()
        if len(q)>=30:return False
        q.append(now);return True

def storage_health(path):
    # Read a bounded row from every required table; never manufacture telemetry.
    try:
        db=connect(path,True)
        try:
            for table in ('samples','messages','current_state','boots'):
                db.execute(f'SELECT * FROM {table} LIMIT 1').fetchone()
        finally:db.close()
    except (sqlite3.Error,OSError):
        raise HTTPException(503,'storage_unavailable') from None
    return {'status':'ok','database':'readable'}

def ingest_app(db_path=None,keys_path=None):
    path=db_path or os.environ['QIYUAN_DB']; keyfile=keys_path or os.environ['QIYUAN_KEYS']
    keys=load_keys(keyfile);rate=Rate()
    @asynccontextmanager
    async def lifespan(app):
        initialize(path)
        yield
    app=FastAPI(openapi_url=None,docs_url=None,redoc_url=None,lifespan=lifespan)
    @app.get('/health')
    def health(request:Request):
        if not request.client or request.client.host not in ('127.0.0.1','::1'):
            raise HTTPException(404,'not_found')
        return storage_health(path)
    @app.post('/v1/ingest')
    async def ingest(request:Request):
        if request.url.query or request.headers.get('content-type','').split(';')[0]!='application/jose' or request.headers.get('content-encoding','identity')!='identity': raise HTTPException(400,'invalid_request')
        body=bytearray()
        try:
            async with asyncio.timeout(5):
                async for chunk in request.stream():
                    body.extend(chunk)
                    if len(body)>MAX_BODY: raise HTTPException(413,'too_large')
        except TimeoutError: raise HTTPException(408,'request_timeout')
        try:p=await asyncio.to_thread(verify,bytes(body),keys)
        except Invalid as error:
            reason=str(error)
            raise HTTPException(401,reason if reason in REJECTION_CODES else 'invalid_packet')
        if not rate.allow(p['iss']):raise HTTPException(429,'rate_limit')
        try:await asyncio.to_thread(save,path,p)
        except Conflict:raise HTTPException(409,'conflict')
        except (sqlite3.Error,OSError):raise HTTPException(503,'storage_unavailable')
        return Response(status_code=204,headers={'Cache-Control':'no-store'})
    return app

def row_sample(row):
    if row is None:return None
    return {'sample_id':row['sample_id'],'captured_at':row['captured'],'received_at':row['received'],'metrics':json.loads(row['metrics'])}

def view_app(db_path=None,hosts=None):
    path=db_path or os.environ['QIYUAN_DB']
    hosts=hosts or os.environ.get('QIYUAN_VIEW_HOSTS','localhost,127.0.0.1').split(',')
    app=FastAPI(openapi_url=None,docs_url=None,redoc_url=None)
    app.add_middleware(TrustedHostMiddleware,allowed_hosts=hosts)
    @app.middleware('http')
    async def headers(request,call_next):
        origin=request.headers.get('origin')
        if origin and origin!=str(request.base_url).rstrip('/'):
            return Response(status_code=403)
        try:r=await call_next(request)
        except (sqlite3.Error,OSError):return Response('Временно нет доступа к базе',status_code=503)
        r.headers.update({'Cache-Control':'no-store','X-Content-Type-Options':'nosniff','Referrer-Policy':'strict-origin-when-cross-origin','Content-Security-Policy':"default-src 'self'; script-src 'self' 'wasm-unsafe-eval' https://api-maps.yandex.ru https://*.maps.yandex.net https://yastatic.net; style-src 'self' 'unsafe-inline' https://api-maps.yandex.ru https://yastatic.net; connect-src 'self' https://api-maps.yandex.ru https://*.maps.yandex.net https://yastatic.net; img-src 'self' data: blob: https://api-maps.yandex.ru https://*.maps.yandex.net; font-src 'self' data: https://api-maps.yandex.ru https://*.maps.yandex.net; worker-src 'self' blob: data:; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"})
        return r
    def route_timestamp(value):
        try:return timestamp(value)
        except Invalid:return None
    def query(sql,args=()):
        db=connect(path,True)
        try:
            db.create_function('route_timestamp',1,route_timestamp)
            return db.execute(sql,args).fetchall()
        finally:db.close()
    @app.get('/health')
    def health():return storage_health(path)
    @app.get('/')
    def index():return FileResponse(STATIC/'index.html')
    @app.get('/app.js')
    def js():return FileResponse(STATIC/'app.js',media_type='text/javascript')
    @app.get('/signal-guide.js')
    def guide_js():return FileResponse(STATIC/'signal-guide.js',media_type='text/javascript')
    @app.get('/startup-guide.js')
    def startup_guide_js():return FileResponse(STATIC/'startup-guide.js',media_type='text/javascript')
    @app.get('/style.css')
    def css():return FileResponse(STATIC/'style.css',media_type='text/css')
    @app.get('/api/devices')
    def devices():return [r[0] for r in query('SELECT device FROM current_state ORDER BY device')]
    @app.get('/api/map-config')
    def map_config():
        key=os.environ.get('YANDEX_MAPS_JS_API_KEY','').strip()
        return {'enabled':bool(key),'key':key}

    @app.get('/api/latest')
    def latest(device:str=Query(min_length=1,max_length=80)):
        rows=query('SELECT m.* FROM current_state c JOIN messages m ON m.id=c.message_row WHERE c.device=?',(device,))
        event=dict(rows[0]) if rows else None
        if event:event.pop('hash');event['metadata']=json.loads(event['metadata'])
        # Order samples by message observation sequence within the selected boot, not reception of a late old message.
        samples=query('SELECT s.* FROM samples s JOIN messages m ON m.device=s.device AND m.sample_id=s.sample_id JOIN current_state c ON c.device=m.device WHERE m.device=? AND m.boot=c.boot AND m.seq<=c.seq ORDER BY m.seq DESC LIMIT 1',(device,))
        if not samples:samples=query('SELECT * FROM samples WHERE device=? ORDER BY received DESC LIMIT 1',(device,))
        # A missing or cached fix must not displace the most recent real position.
        # Older clients sometimes reported GPS wall times ahead of server receipt.
        fixes=query("""
            SELECT metrics, received FROM samples
            WHERE device=?
              AND json_extract(metrics,'$.latitude') BETWEEN -90 AND 90
              AND json_extract(metrics,'$.longitude') BETWEEN -180 AND 180
              AND json_extract(metrics,'$.fix_time') > 0
            ORDER BY min(json_extract(metrics,'$.fix_time'), received) DESC, id DESC
            LIMIT 1
        """,(device,))
        location=None
        if fixes:
            location=json.loads(fixes[0]['metrics'])
            location['received_at']=fixes[0]['received']
        return {'event':event,'sample':row_sample(samples[0]) if samples else None,'location':location,'states':vehicle_states(json.loads(samples[0]['raw'])) if samples else vehicle_states(None),'server_time':time.time()}
    @app.get('/api/trips')
    def trips(device:str=Query(min_length=1,max_length=80),day:str=Query(min_length=10,max_length=10),
              period:str=Query(default='week',pattern='^(day|week|month|year)$'),
              tz:str=Query(default='UTC',min_length=1,max_length=64),economy:bool=Query(default=False)):
        from datetime import date
        from .trips import report
        try:
            anchor=date.fromisoformat(day)
            if not 2000 <= anchor.year <= 2100:raise ValueError
            zone=ZoneInfo(tz)
        except (ValueError,ZoneInfoNotFoundError):
            raise HTTPException(400,'invalid_date_or_timezone')
        return report(query,device,anchor,period,zone,economy=economy)

    @app.get('/api/route')
    def route(device:str=Query(min_length=1,max_length=80),start:float=Query(ge=0),end:float=Query(ge=0),
              points:int=Query(default=400,ge=2,le=1000)):
        """Compact GPS route projection; never exposes raw vehicle snapshots."""
        if not math.isfinite(start+end) or end<=start or end-start>366*86400:
            raise HTTPException(400,'invalid_range')
        dedicated=query("""WITH route_points AS (
            SELECT json_extract(point.value,'$.captured_at') AS captured_at,
                   json_extract(point.value,'$.latitude') AS latitude,
                   json_extract(point.value,'$.longitude') AS longitude,
                   json_extract(point.value,'$.accuracy_m') AS accuracy_m,
                   json_extract(point.value,'$.speed_kmh') AS speed_kmh,
                   route_timestamp(json_extract(point.value,'$.captured_at')) AS captured,
                   m.id AS message_id, CAST(point.key AS INTEGER) AS point_index
            FROM messages AS m, json_each(m.metadata,'$.route_points') AS point
            WHERE m.device=? AND m.kind='route' AND m.observed BETWEEN ? AND ?
        ), ordered AS (
            SELECT *, row_number() OVER (ORDER BY captured,message_id,point_index)-1 AS pos,
                   count(*) OVER () AS n
            FROM route_points WHERE captured BETWEEN ? AND ?
        ) SELECT captured_at,latitude,longitude,accuracy_m,speed_kmh,n FROM ordered
          WHERE n<=? OR pos=0 OR (pos*(?-1))/(n-1)>((pos-1)*(?-1))/(n-1)
          ORDER BY pos""",(device,start-300,end+480,start,end,points,points,points))
        if dedicated:
            route_points=[]
            for row in dedicated:
                try:
                    captured=timestamp(row['captured_at'])
                except Invalid:
                    continue
                latitude=bounds(row['latitude'],-90,90)
                longitude=bounds(row['longitude'],-180,180)
                accuracy=bounds(row['accuracy_m'],0.1,30)
                speed=row['speed_kmh']
                if speed is not None: speed=bounds(speed,0,250)
                if None in (latitude,longitude,accuracy) or row['speed_kmh'] is not None and speed is None:
                    continue
                route_points.append({'time':captured,'latitude':latitude,'longitude':longitude,
                                     'accuracy_m':accuracy,'speed_kmh':speed})
            return {'points':route_points,'total':dedicated[0]['n'],
                    'sampled':dedicated[0]['n']>points}

        ids=query("""WITH ordered AS (
            SELECT id, row_number() OVER (ORDER BY captured,id)-1 AS pos, count(*) OVER () AS n
            FROM samples WHERE device=? AND captured BETWEEN ? AND ?
        ) SELECT id,n FROM ordered WHERE n<=? OR pos=0 OR
          (pos*(?-1))/(n-1) > ((pos-1)*(?-1))/(n-1) ORDER BY pos""",
          (device,start,end,points,points,points))
        selected=[r['id'] for r in ids]
        rows=[]
        for i in range(0,len(selected),100):
            batch=selected[i:i+100]
            rows.extend(query('SELECT captured,metrics FROM samples WHERE device=? AND id IN ('+
                              ','.join('?' for _ in batch)+') ORDER BY captured,id',(device,*batch)))
        result=[]
        for row in rows:
            m=json.loads(row['metrics'])
            lat=m.get('latitude'); lon=m.get('longitude'); accuracy=m.get('accuracy_m'); fix_time=m.get('fix_time')
            if not all(type(v) in (int,float) and math.isfinite(v) for v in (lat,lon,accuracy,fix_time)):
                continue
            if not (-90<=lat<=90 and -180<=lon<=180 and 0<=accuracy<=30 and abs(fix_time-row['captured'])<=15*60):
                continue
            result.append({'latitude':lat,'longitude':lon,'accuracy_m':accuracy,'time':fix_time})
        return {'points':result,'total':ids[0]['n'] if ids else 0,'sampled':len(ids)<(ids[0]['n'] if ids else 0)}

    @app.get('/api/series')
    def series(device:str=Query(min_length=1,max_length=80),start:float=Query(ge=0),end:float=Query(ge=0),
               points:int=Query(default=800,ge=10,le=1000)):
        """Compact, read-only projection. The browser uses the same guide as individual samples."""
        if not math.isfinite(start+end) or end<=start or end-start>366*86400:
            raise HTTPException(400,'invalid_range')
        # Rank by observation order, so a few dense trips don't collapse into a single time bucket.
        ids=query("""WITH ordered AS (
            SELECT id, row_number() OVER (ORDER BY captured,id)-1 AS pos, count(*) OVER () AS n
            FROM samples WHERE device=? AND captured BETWEEN ? AND ?
        ) SELECT id,n FROM ordered WHERE n<=? OR pos=0 OR
          (pos*(?-1))/(n-1) > ((pos-1)*(?-1))/(n-1) ORDER BY pos""",
          (device,start,end,points,points,points))
        total=ids[0]['n'] if ids else 0
        fields={}; samples=[]
        def scalar(v):
            return (type(v) in (int,float) and -1e16<=v<=1e16 or
                    isinstance(v,str) and len(v)<=32 and re.fullmatch(r'-?\d+(?:\.\d+)?',v) is not None)
        # Short batches release the read lock before decoding the next set of samples.
        for i in range(0,len(ids),20):
            batch=[r['id'] for r in ids[i:i+20]]
            rows=query('SELECT sample_id,captured,raw,metrics FROM samples WHERE device=? AND id IN ('+
                       ','.join('?' for _ in batch)+') ORDER BY captured,id',(device,*batch))
            for row in rows:
                values={}
                for s in json.loads(row['raw']).get('signals',[]):
                    key=s.get('key'); src=s.get('source'); value=s.get('value')
                    if s.get('status')!='ok' or src not in ('property','meter') or not isinstance(key,str) or len(key)>128:continue
                    zone=s.get('area') if src=='property' else s.get('topic')
                    if src=='property' and type(zone)!=int:continue
                    if src=='meter' and (not isinstance(zone,str) or len(zone)>12):continue
                    if not scalar(value) and not (isinstance(value,list) and len(value)<=64 and
                            all(x is None or scalar(x) for x in value)):continue
                    group=s.get('group')
                    field=(src,key,zone,group if isinstance(group,str) and len(group)<24 else 'other')
                    if len(fields)>=4096 and field not in fields:continue
                    values.setdefault(fields.setdefault(field,len(fields)),value)
                m=json.loads(row['metrics'])
                samples.append([row['captured'],row['sample_id'],values,{k:m.get(k) for k in METRICS}])
        return Response(json.dumps({'fields':list(fields),'rows':samples,'total':total,
                                   'sampled':total>points},separators=(',',':'),allow_nan=False),media_type='application/json')
    @app.get('/api/history')
    def history(device:str=Query(min_length=1,max_length=80),start:float=Query(ge=0),end:float=Query(ge=0),metric:str='soc_pct',points:int=Query(default=600,ge=10,le=1000),details:bool=False):
        if metric not in METRICS or not math.isfinite(start+end) or end<=start or end-start>366*86400:raise HTTPException(400,'invalid_range')
        total=query('SELECT count(*) FROM samples WHERE device=? AND captured>=? AND captured<=?',(device,start,end))[0][0]
        if total<=points:
            rows=query('SELECT captured,metrics FROM samples WHERE device=? AND captured>=? AND captured<=? ORDER BY captured,id',(device,start,end))
        else:
            step=(end-start)/points
            rows=query("""WITH b AS (SELECT *,MIN(?,CAST((captured-?)/? AS INTEGER)) AS bucket FROM samples WHERE device=? AND captured>=? AND captured<=?), ranked AS (SELECT *,ROW_NUMBER() OVER(PARTITION BY bucket ORDER BY captured DESC,id DESC) AS rn FROM b) SELECT captured,metrics FROM ranked WHERE rn=1 ORDER BY captured""",(points-1,start,step,device,start,end))
        data=[{'time':r['captured'],'value':json.loads(r['metrics']).get(metric)} for r in rows]
        return {'points':data,'total':total,'aggregated':total>points} if details else data
    @app.get('/api/warning-texts')
    def warning_texts():
        # Optional vehicle-specific reference. No upload endpoint and no raw database access.
        catalog=Path(path).with_name('warning-texts.json')
        try:
            with catalog.open('rb') as f:
                items=json.loads(f.read(512*1024+1))
        except (OSError,ValueError,RecursionError):
            return {}
        if not isinstance(items,dict) or len(items)>5000:
            return {}
        return {k:v.strip() for k,v in items.items()
                if re.fullmatch(r'[1-9][0-9]{0,3}',k) and int(k)<9000
                and isinstance(v,str) and 0<len(v.strip())<=256}

    from .observations import reader
    observation_report=reader(query)
    @app.get('/api/observations')
    def observations(device:str=Query(min_length=1,max_length=80)):
        return observation_report(device)

    @app.get('/api/diagnostics')
    def diagnostics(device:str=Query(min_length=1,max_length=80),before:int=Query(default=2**63-1,ge=1),limit:int=Query(default=10,ge=1,le=20)):
        rows=query("SELECT id,observed,received,metadata FROM messages WHERE device=? AND id<? AND json_extract(metadata,'$.startup_diagnostics') IS NOT NULL ORDER BY id DESC LIMIT ?",(device,before,limit))
        reports=[];seen=set()
        for row in rows:
            report=report_view(json.loads(row['metadata'])['startup_diagnostics'])
            if report['report_id'] in seen:continue
            seen.add(report['report_id']);reports.append(dict(id=row['id'],received_at=row['received'],report=report))
        return {'reports':reports,'next_before':rows[-1]['id'] if len(rows)==limit else None}
    @app.get('/api/events')
    def events(device:str=Query(min_length=1,max_length=80),before:int=Query(default=2**63-1,ge=1),limit:int=Query(default=50,ge=1,le=200)):
        return [dict(r) for r in query('SELECT id,kind,observed,received,sample_id FROM messages WHERE device=? AND id<? ORDER BY id DESC LIMIT ?',(device,before,limit))]
    @app.get('/api/samples/{sample_id}')
    def sample(sample_id:str,device:str=Query(min_length=1,max_length=80)):
        try:identifier(sample_id)
        except Invalid:raise HTTPException(400,'invalid_id')
        rows=query('SELECT raw FROM samples WHERE device=? AND sample_id=?',(device,sample_id))
        if not rows:raise HTTPException(404,'not_found')
        return Response(rows[0]['raw'],media_type='application/json')
    return app
