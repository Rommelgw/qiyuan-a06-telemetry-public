"""Read-only observations of unresolved A06 codes, scoped to one private viewer."""
from collections import Counter, OrderedDict
from threading import Lock
import json

TOPICS = {
    '0x8001': 'tpmsrr.w tpmsrl.w tpmsfr.w tpmsfl.w FunSafe_WarningIdx super_eco warn.warningidx',
    '0x801a': 'led.absfail led.rear_seatbelt led.airbag led.epbfail',
    '0x8002': ('led.brksyserr led.powertrain led.epsfailr led.epsfaily led.bat12err '
               'led.psg_seat_belt_sts led.pwrlim led.ipuerr led.syserrr led.syserry led.tpms '
               'led.pwrbaterr led.fcolloff led.coolant led.oilpressure led.mil led.emscoolant')
}
CHANNEL = {key: topic for topic, keys in TOPICS.items() for key in keys.split()}
ENGINE = 'ID_DRIVE_ENGINE_RUN_STATUS'
CHASSIS = 'ID_OTHER_TANK_TURN_SWITCH'
BATTERY = 'ID_ENERGY_BCU_STATUS'
# Track discrete codes separately from continuous readings. Continuous values get ranges, never one alert per number.
PACKETS = {
    ENGINE: (24, {1: None, 2: (0,1,2), 14: (), 16: None}),
    CHASSIS: (45, {0: (0,1), 1: (0,1,2), 2: (0,1,2), 3: (0,1,2), 4: (0,1,2), 7: (0,1), 11: (0,1)})
}


def integer(v):
    if isinstance(v,str) and v.isascii() and v.isdecimal() and len(v)<=5:
        v=int(v)
    return v if type(v) is int and 0<=v<65535 else None


def readings(sample):
    for s in sample.get('signals',[]):
        k=s.get('key')
        if not isinstance(k,str) or s.get('status')!='ok':
            continue
        a=s.get('value')
        if s.get('source')=='meter' and k in CHANNEL and s.get('topic')==CHANNEL[k]:
            v=integer(a)
            if v is not None and (k=='warn.warningidx' or v<255):
                yield (k,None),v
        if s.get('source')!='property' or type(s.get('area')) is not int or s['area']!=0 or not isinstance(a,list):
            continue
        if k==BATTERY and len(a)>=30 and integer(a[11]) in range(6):
            yield (k,11),integer(a[11])
        if k in PACKETS and len(a)==PACKETS[k][0]:
            for i in PACKETS[k][1]:
                v=integer(a[i])
                if v is not None and (PACKETS[k][1][i] is None or v<255):
                    yield (k,i),v


class Observations:
    def __init__(self):
        self.cursor=0
        self.digest=None
        self.total=0
        self.codes={}
        self.fields={}
        self.overflow=False
        self.previous=None
        self.comparisons={k:[0,0] for k in ('ice0','ice1','ice2','same','slow','lights7','lights11')}

    def compare(self,point,signals,values,metrics):
        # Counters describe the interval before a sample. A packet describes one instant.
        c=self.comparisons
        def pair(name,match):
            c[name][0]+=int(match)
            c[name][1]+=1
        ice=metrics.get('ice_lifetime_km')
        mode=values.get((ENGINE,2))
        if self.previous is not None:
            t,prev=self.previous
            if (mode in (0,1,2) and 0<point[0]-t<=1200 and type(ice) in (float,int)
                    and type(prev) in (float,int) and 0<=ice-prev<=(point[0]-t)*260/3600+.3):
                pair('ice'+str(mode),ice>prev)
        self.previous=(point[0],ice)
        props={s['key']:s.get('value') for s in signals if s.get('source')=='property'
               and s.get('status')=='ok' and type(s.get('area')) is int and s['area']==0
               and s.get('key') in ('ID_DRIVE_SPEED_VALUE','ID_LIGHT_BREAK_STATUS')}
        wheels=[values.get((CHASSIS,i)) for i in range(1,5)]
        if None not in wheels:
            pair('same',len(set(wheels))==1)
        speed=props.get('ID_DRIVE_SPEED_VALUE')
        if type(speed) in (float,int) and 0<=speed<=460 and values.get((CHASSIS,0))==1:
            pair('slow',speed<=3)
        lamps=props.get('ID_LIGHT_BREAK_STATUS')
        if isinstance(lamps,list) and len(lamps)==3 and all(type(x) is int and x==lamps[0] and x in (0,1) for x in lamps):
            for i in (7,11):
                if values.get((CHASSIS,i))==1:
                    pair('lights'+str(i),lamps[0]==1)

    def add(self,row):
        point=(row['captured'],row['sample_id'])
        # Repeated fields in one sample count once.
        sample=json.loads(row['raw'])
        values=dict(readings(sample))
        self.compare(point,sample.get('signals',[]),values,json.loads(row['metrics']))
        for (k,i),v in values.items():
            if k in PACKETS:
                allowed=PACKETS[k][1][i]
                field=self.fields.setdefault((k,i),dict(key=k,index=i,count=0,low=v,high=v,values=Counter()))
                field['count']+=1
                field['low']=min(v,field['low'])
                field['high']=max(v,field['high'])
                if allowed is None:
                    continue
                field['values'][v]+=1
                if v in allowed:
                    continue
            elif v==0:
                continue
            key=(k,i,v)
            if key not in self.codes and len(self.codes)>=2048:
                self.overflow=True
                continue
            hit=self.codes.setdefault(key,dict(key=k,index=i,topic=CHANNEL.get(k),value=v,
                                               count=0,first=point,last=point))
            hit['count']+=1
            hit['first']=min(hit['first'],point)
            hit['last']=max(hit['last'],point)
        if row['id']>self.cursor:
            self.cursor=row['id']
            self.digest=row['hash']
        self.total+=1

    def result(self):
        return dict(count=self.total,overflow=self.overflow,
                    comparisons={k:list(pair) for k,pair in self.comparisons.items()},
                    codes=sorted((dict(c) for c in self.codes.values()),key=lambda c:c['first'],reverse=True),
                    fields=[dict(f,values=dict(f['values'])) for f in self.fields.values()])


def reader(query):
    # The samples table is append-only. Rebuild on restart or backup restore.
    cache=OrderedDict()
    lock=Lock()
    def read(device):
        with lock:
            state=cache.get(device)
            if state and not query('SELECT 1 FROM samples WHERE device=? AND id=? AND hash=?',
                                   (device,state.cursor,state.digest)):
                state=None
            high=query('SELECT max(id) AS n FROM samples WHERE device=?',(device,))[0]['n']
            if state and high==state.cursor:
                return state.result()
            # A delayed sample can change both neighboring intervals. Rebuild in that case.
            if state and query('SELECT 1 FROM samples WHERE device=? AND id>? AND id<=? AND captured<? LIMIT 1',
                               (device,state.cursor,high,state.previous[0])):
                state=None
            state=state or Observations()
            lower=state.cursor
            after=(state.previous[0] if state.previous else -1e15,lower)
            while high and lower<high:
                batch=query('SELECT id,sample_id,captured,raw,metrics,hash FROM samples WHERE device=? '
                            'AND (captured,id)>(?,?) AND id>? AND id<=? ORDER BY captured,id LIMIT 24',
                            (device,*after,lower,high))
                for row in batch:
                    state.add(row)
                if len(batch)<24:
                    break
                after=(row['captured'],row['id'])
            if state.total:
                cache[device]=state
                cache.move_to_end(device)
                if len(cache)>8:
                    cache.popitem(last=False)
            return state.result()
    return read
