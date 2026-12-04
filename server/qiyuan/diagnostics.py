"""Strict metadata-only startup reports. No arbitrary log text is accepted."""
import hashlib,json,re
from .core import Invalid,identifier,timestamp,canonical
PACKAGES={'org.qiyuan.community.telemetry'}
STATUSES={'checked','permission_denied','unsupported','not_installed','error','timeout'}
KINDS={'crash','native_crash','anr','initialization_failure'}

def validate_report(d,observed):
    if not isinstance(d,dict) or set(d)!={'schema_version','report_id','window_start','checked_at','sources','events','truncated','telemetry_read_status'}:raise Invalid('diagnostics')
    if type(d['schema_version']) is not int or d['schema_version']!=1:raise Invalid('diagnostics version')
    if not isinstance(d['telemetry_read_status'],str) or d['telemetry_read_status'] not in {'pending','complete','failed'}:raise Invalid('diagnostics collection')
    identifier(d['report_id']);start=timestamp(d['window_start']);end=timestamp(d['checked_at'])
    if not 0<=end-start<=900 or not 0<=observed-end<=900:raise Invalid('diagnostics time')
    if type(d['truncated']) is not bool:raise Invalid('diagnostics flag')
    if not isinstance(d['sources'],list) or not 1<=len(d['sources'])<=len(PACKAGES):raise Invalid('diagnostics sources')
    seen={}
    for s in d['sources']:
        if not isinstance(s,dict) or set(s)!={'package_name','status','limited'}:raise Invalid('diagnostics source')
        pkg=s['package_name']
        if not isinstance(pkg,str) or pkg not in PACKAGES or pkg in seen or (not isinstance(s['status'],str) or s['status'] not in STATUSES) or type(s['limited']) is not bool:raise Invalid('diagnostics source')
        seen[pkg]=s['status']
    if not isinstance(d['events'],list) or len(d['events'])>50:raise Invalid('diagnostics events')
    for e in d['events']:
        if not isinstance(e,dict) or set(e)!={'package_name','process_name','time','kind'}:raise Invalid('diagnostics event')
        pkg=e['package_name'];process=e['process_name']
        if not isinstance(pkg,str) or seen.get(pkg)!='checked' or (not isinstance(e['kind'],str) or e['kind'] not in KINDS):raise Invalid('diagnostics event source')
        if not isinstance(process,str) or not re.fullmatch(r'[A-Za-z0-9_.:]{1,160}',process) or not (process==pkg or process.startswith(pkg+':')):raise Invalid('diagnostics process')
        if not start<=timestamp(e['time'])<=end:raise Invalid('diagnostics event time')
    if len(canonical(d).encode())>65536:raise Invalid('diagnostics size')
    return d

def report_view(d):
    out=json.loads(canonical(d));unique={}
    for e in out['events']:
        fingerprint=hashlib.sha256(canonical(e).encode()).hexdigest()
        unique[fingerprint]={**e,'fingerprint':fingerprint}
    out['events']=list(unique.values())
    return out
