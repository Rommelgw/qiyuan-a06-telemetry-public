import copy
from datetime import datetime,timezone
import pytest
from qiyuan.core import validate,save,connect,Invalid
from qiyuan.diagnostics import validate_report,report_view
from test_server import setup,packet,post,stamp,uid

def report():
    now=stamp()
    return dict(schema_version=1,report_id=uid(),window_start=now,checked_at=now,sources=[dict(package_name='org.qiyuan.community.telemetry',status='checked',limited=False)],events=[],truncated=False,telemetry_read_status='pending')

def with_report():
    p=packet();p['startup_diagnostics']=report();p['observed_at']=stamp();return p

def crash_report(source='uncaught',time=None):
    return dict(process_name='org.qiyuan.community.telemetry',time=time or stamp(),source=source,exception_type='java.lang.IllegalStateException' if source=='uncaught' else '',frames=['at org.qiyuan.community.telemetry.MainActivity.onCreate(MainActivity.java:42)'])

def report_v2():
    d=report();d['schema_version']=2;d['crash_reports']=[crash_report(time=d['checked_at'])];return d

def with_report_v2():
    p=packet();p['startup_diagnostics']=report_v2();p['observed_at']=stamp();return p

def test_report_roundtrip_private_and_pagination(setup):
    db,kp,key,sign,ingest,view=setup;p=with_report();assert post(ingest,sign(p)).status_code==204
    assert ingest.get('/api/diagnostics?device=test-car').status_code==404
    assert ingest.get('/startup-guide.js').status_code==404
    assert view.get('/startup-guide.js').status_code==200
    d=view.get('/api/diagnostics?device=test-car&limit=1').json();assert len(d['reports'])==1 and d['next_before']
    assert d['reports'][0]['report']==p['startup_diagnostics']
    assert view.get('/api/diagnostics',params={'device':'test-car','before':d['next_before']}).json()['reports']==[]
    assert view.get('/api/diagnostics?device=other').json()['reports']==[]
    assert view.get('/api/diagnostics?device=test-car',headers={'Origin':'https://evil.example'}).status_code==403
    with connect(db,True) as c:assert c.execute("select count(*) from sqlite_master where name='messages_startup'").fetchone()[0]==1

def test_report_dedup_without_losing_source_coverage():
    d=report();e=dict(package_name='org.qiyuan.community.telemetry',process_name='org.qiyuan.community.telemetry:capture',time=d['checked_at'],kind='crash');d['events']=[e,e]
    validate_report(d,datetime.fromisoformat(d['checked_at']).timestamp())
    out=report_view(d);assert len(out['events'])==1 and len(out['events'][0]['fingerprint'])==64
    assert len(d['events'])==2 and out['sources']==d['sources']

@pytest.mark.parametrize('case',['arbitrary_log','too_many','wrong_source','force_stop','false_source','future','boolean_version','list_status','list_kind','huge_process','outside_window','null_report','periodic_report'])
def test_reject_unsafe_or_misleading_report(setup,case):
    db,kp,key,sign,ingest,view=setup;p=with_report();d=p['startup_diagnostics'];e=dict(package_name='org.qiyuan.community.telemetry',process_name='org.qiyuan.community.telemetry',time=d['checked_at'],kind='crash')
    if case=='arbitrary_log':d['logcat']='secret'
    elif case=='too_many':d['events']=[e]*51
    elif case=='wrong_source':d['sources'][0]['package_name']='com.other.app'
    elif case=='force_stop':d['events']=[{**e,'kind':'user_requested'}]
    elif case=='false_source':d['sources'][0]['status']='permission_denied';d['events']=[e]
    elif case=='future':d['checked_at']='2099-01-01T00:00:00Z'
    elif case=='boolean_version':d['schema_version']=True
    elif case=='list_status':d['sources'][0]['status']=[]
    elif case=='list_kind':d['events']=[{**e,'kind':[]}]
    elif case=='huge_process':d['events']=[{**e,'process_name':'x'*161}]
    elif case=='outside_window':d['events']=[{**e,'time':'2020-01-01T00:00:00Z'}]
    elif case=='null_report':p['startup_diagnostics']=None
    elif case=='periodic_report':p['event_kind']='periodic'
    assert post(ingest,sign(p)).status_code==401
    with connect(db,True) as c:assert c.execute('select count(*) from messages').fetchone()[0]==0

def test_old_clients_and_unavailable_report_are_accepted(setup):
    db,kp,key,sign,ingest,view=setup;assert post(ingest,sign(packet())).status_code==204
    p=with_report();p['sample']=None;p['startup_diagnostics']['sources'][0]['status']='timeout';assert post(ingest,sign(p)).status_code==204
    assert view.get('/api/diagnostics?device=test-car').json()['reports'][0]['report']['sources'][0]['status']=='timeout'


def test_report_v2_roundtrip_and_filtered_trace(setup):
    db,kp,key,sign,ingest,view=setup;p=with_report_v2();assert post(ingest,sign(p)).status_code==204
    report=view.get('/api/diagnostics?device=test-car').json()['reports'][0]['report']
    assert report['schema_version']==2 and report['crash_reports'][0]['exception_type']=='java.lang.IllegalStateException'
    assert report['crash_reports'][0]['frames']==['at org.qiyuan.community.telemetry.MainActivity.onCreate(MainActivity.java:42)']
    filtered=report_view(report);assert filtered['crash_reports'][0]['fingerprint'] and len(filtered['crash_reports'][0]['fingerprint'])==64


def test_report_v2_rejects_unfiltered_or_unbounded_trace():
    d=report_v2();now=datetime.fromisoformat(d['checked_at']).timestamp();validate_report(d,now)
    for mutate in (
        lambda x:x['crash_reports'][0]['frames'].__setitem__(0,'at Example.run(Main.java:1)\\nSECRET'),
        lambda x:x['crash_reports'][0].__setitem__('exception_type','java.lang.Error: private message'),
        lambda x:x['crash_reports'][0].__setitem__('extra','logcat'),
        lambda x:x.__setitem__('crash_reports',[crash_report()]*5),
        lambda x:x['crash_reports'][0]['frames'].__setitem__(0,'x'*241),
    ):
        broken=copy.deepcopy(d);mutate(broken)
        with pytest.raises(Invalid):validate_report(broken,now)


def test_report_v2_accepts_android_trace_frames():
    d=report_v2();d['crash_reports']=[crash_report('exit_trace',time=d['checked_at'])]
    d['crash_reports'][0]['frames']=['#00 pc 0x1a2b libc.so (abort+12)']
    validate_report(d,datetime.fromisoformat(d['checked_at']).timestamp())
