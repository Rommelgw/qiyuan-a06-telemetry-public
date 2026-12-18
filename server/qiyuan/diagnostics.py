"""Validate bounded startup diagnostics without accepting arbitrary log text."""
import hashlib,json,re
from .core import Invalid,identifier,timestamp,canonical
PACKAGES={'org.qiyuan.community.telemetry'}
STATUSES={'checked','permission_denied','unsupported','not_installed','error','timeout'}
KINDS={'crash','native_crash','anr','initialization_failure'}
JAVA_FRAME=re.compile(r'at [A-Za-z0-9_.$<>-]{1,180}\((?:Native Method|Unknown Source|[A-Za-z0-9_.$-]{1,120}(?::[0-9]{1,8})?)\)')
NATIVE_FRAME=re.compile(r'#[0-9]{2} pc 0x[0-9a-f]{1,16} [A-Za-z0-9_.$+-]{1,120}(?: \([A-Za-z0-9_.$+ -]{1,160}\))?')
EXCEPTION_TYPE=re.compile(r'[A-Za-z0-9_.$<>-]{1,180}')

def validate_report(d,observed):
    if not isinstance(d,dict):raise Invalid('diagnostics')
    version=d.get('schema_version')
    keys={'schema_version','report_id','window_start','checked_at','sources','events','truncated','telemetry_read_status'}
    if type(version) is not int or version not in {1,2}:raise Invalid('diagnostics version')
    if version==2:keys.add('crash_reports')
    if set(d)!=keys:raise Invalid('diagnostics')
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
        if not _process_matches(pkg,process):raise Invalid('diagnostics process')
        if not start<=timestamp(e['time'])<=end:raise Invalid('diagnostics event time')
    if version==2:_validate_crash_reports(d['crash_reports'],end)
    if len(canonical(d).encode())>65536:raise Invalid('diagnostics size')
    return d

def _process_matches(pkg,process):
    return isinstance(process,str) and re.fullmatch(r'[A-Za-z0-9_.:]{1,160}',process) is not None and (process==pkg or process.startswith(pkg+':'))

def _validate_crash_reports(rows,end):
    if not isinstance(rows,list) or len(rows)>4:raise Invalid('diagnostics crash reports')
    for report in rows:
        if not isinstance(report,dict) or set(report)!={'process_name','time','source','exception_type','frames'}:raise Invalid('diagnostics crash report')
        process=report['process_name'];source=report['source'];exception=report['exception_type'];frames=report['frames']
        if not _process_matches('org.qiyuan.community.telemetry',process):raise Invalid('diagnostics crash process')
        if not isinstance(source,str) or source not in {'uncaught','exit_trace'}:raise Invalid('diagnostics crash source')
        if not isinstance(exception,str) or (source=='uncaught' and EXCEPTION_TYPE.fullmatch(exception) is None) or (source=='exit_trace' and exception!=''):raise Invalid('diagnostics exception type')
        if timestamp(report['time'])>end or end-timestamp(report['time'])>90*86400:raise Invalid('diagnostics crash time')
        if not isinstance(frames,list) or len(frames)>60:raise Invalid('diagnostics frames')
        chars=0
        for frame in frames:
            if not isinstance(frame,str) or len(frame)>240 or not (JAVA_FRAME.fullmatch(frame) or NATIVE_FRAME.fullmatch(frame)):raise Invalid('diagnostics frame')
            chars+=len(frame)
        if chars>8192:raise Invalid('diagnostics trace size')

def report_view(d):
    out=json.loads(canonical(d));unique={}
    for e in out['events']:
        fingerprint=hashlib.sha256(canonical(e).encode()).hexdigest()
        unique[fingerprint]={**e,'fingerprint':fingerprint}
    out['events']=list(unique.values())
    if out['schema_version']==2:
        crashes={}
        for report in out['crash_reports']:
            fingerprint=hashlib.sha256(canonical(report).encode()).hexdigest()
            crashes[fingerprint]={**report,'fingerprint':fingerprint}
        out['crash_reports']=list(crashes.values())
    return out
