"""Read-only trip reconstruction from observed counters; no GPS or graph downsampling."""
from bisect import bisect_left, bisect_right
from datetime import date, datetime, timedelta, timezone
import json
import math

from .core import Invalid, bounds, timestamp

GAP = 20 * 60
PARK_PAUSE = 10 * 60
ENERGY_RESTART_GAP = 3 * 60
GPS_COUNTER_ENDPOINT_GAP = 5 * 60
EARTH_RADIUS_KM = 6371.0088


def calendar_bounds(day, period):
    if not 2000 <= day.year <= 2100:
        raise ValueError('date')
    if period == 'day':
        first, last = day, day + timedelta(days=1)
    elif period == 'week':
        first = day - timedelta(days=day.weekday())
        last = first + timedelta(days=7)
    elif period == 'month':
        first = day.replace(day=1)
        last = (first + timedelta(days=32)).replace(day=1)
    elif period == 'year':
        first, last = date(day.year, 1, 1), date(day.year + 1, 1, 1)
    else:
        raise ValueError('period')
    return first, last


def number(value):
    return type(value) in (int, float) and math.isfinite(value)


def delta(a, b, key):
    x, y = a.get(key), b.get(key)
    return round(y-x, 1) if number(x) and number(y) and y >= x >= 0 else None


def mileage(a, b):
    km = delta(a, b, 'odometer_km')
    ev = delta(a, b, 'ev_lifetime_km')
    ice = delta(a, b, 'ice_lifetime_km')
    if km is None or ev is None or ice is None or abs(ev+ice-km) > .21 or (km>0 and not ev+ice):
        ev = ice = None
    return dict(km=km, ev=ev, ice=ice)


def replenishments(rows, key, kind):
    # Combine small increments while stationary. A large change across a blind
    # interval is only a candidate and its timestamp is an interval, not a stop.
    found = []
    start = peak = None
    def finish():
        if peak and start and peak[key]-start[key] >= 5:
            found.append(dict(kind=kind, start=start['time'], end=peak['time'],
                              before=start[key], after=peak[key], sample_id=peak['sample_id']))
    for row in rows:
        v = row.get(key)
        if not number(v) or not 0 <= v <= 100:
            # A packet without a level cannot confirm or split a replenishment.
            continue
        if not number(row.get('odometer_km')):
            finish()
            start = peak = None
            continue
        if start is not None:
            dist = delta(start, row, 'odometer_km')
            elapsed = row['time'] - peak['time']
            # Allow a little driving to/from an offline garage, never a long drive.
            limit = 10 if elapsed >= GAP and peak is start else .5
            if dist is not None and dist <= limit and v >= peak[key] and row['time']>peak['time']:
                if v > peak[key]:
                    peak = row
                elif peak is start:
                    start = peak = row
                continue
            finish()
        start = peak = row
    finish()
    return found


def summarize(rows, parked, off, previous=None, fill_rows=None):
    observed = [r for r in rows if number(r.get('odometer_km'))]
    trips = []
    begin = last = None
    broken = False
    def finish():
        if begin is not None and last is not None:
            a, b = observed[begin], observed[last]
            # P may be reported in a separate packet just after the last odometer increase.
            parked_at_end = b['sample_id'] in parked
            for j in range(last+1,len(observed)):
                r=observed[j]
                if r['time']-b['time']>=PARK_PAUSE or r['odometer_km']!=b['odometer_km']:
                    break
                if bisect_right(off,b['time'])<bisect_right(off,r['time']):
                    break
                if r['sample_id'] in parked:
                    parked_at_end=True
                    break
            trips.append(dict(start=a['time'], end=b['time'], first_id=a['sample_id'],
                              last_id=b['sample_id'], count=last-begin+1,
                              parked=parked_at_end, soc=[a.get('soc_pct'),b.get('soc_pct')],
                              fuel=[a.get('fuel_pct'),b.get('fuel_pct')], **mileage(a,b)))
    for i in range(1,len(observed)):
        a, b = observed[i-1], observed[i]
        dt = b['time'] - a['time']
        distance = delta(a,b,'odometer_km')
        if distance is None or distance > max(dt,0)*260/3600+.3 or (dt<=0 and distance>0):
            broken = True
            finish()
            begin = last = None
            continue
        stop = bisect_right(off, a['time']) < bisect_right(off, b['time'])
        if dt > GAP or stop:
            finish()
            begin = last = None
            continue
        if not distance:
            continue
        if last is not None:
            pause = a['time'] - observed[last]['time']
            parked_since = any(observed[j]['sample_id'] in parked for j in range(last,i))
            if pause >= (PARK_PAUSE if parked_since else GAP):
                finish()
                begin = last = None
        if begin is None:
            begin = i-1
        last = i
    finish()
    total = mileage(observed[0],observed[-1]) if len(observed)>1 and not broken else dict(km=None,ev=None,ice=None)
    covered = round(sum(t['km'] for t in trips),1)
    total['unassigned'] = round(max(0,total['km']-covered),1) if total['km'] is not None else None
    # An overnight charge belongs to the day it was first observed.
    levels = [previous, *(rows if fill_rows is None else fill_rows)] if previous else (rows if fill_rows is None else fill_rows)
    fills = replenishments(levels,'soc_pct','charge') + replenishments(levels,'fuel_pct','fuel')
    return dict(total=total, count=len(rows), broken=broken, trips=trips[::-1],
                first=observed[0]['time'] if observed else None, last=observed[-1]['time'] if observed else None,
                fills=sorted(fills,key=lambda f:f['end'],reverse=True))


def gps_distance_km(points):
    distance = 0.0
    for previous, current in zip(points, points[1:]):
        lat1, lon1 = math.radians(previous['latitude']), math.radians(previous['longitude'])
        lat2, lon2 = math.radians(current['latitude']), math.radians(current['longitude'])
        sin_lat = math.sin((lat2-lat1)/2)
        sin_lon = math.sin((lon2-lon1)/2)
        distance += EARTH_RADIUS_KM*2*math.asin(min(1,math.sqrt(
            sin_lat*sin_lat+math.cos(lat1)*math.cos(lat2)*sin_lon*sin_lon)))
    return round(distance, 3)


def recover_gps_trip_usage(trips, energy_points):
    """Attach bounded energy-counter deltas without treating GPS distance as odometer data."""
    points = sorted((point for point in energy_points if number(point.get('time'))
                     and point.get('counters')), key=lambda point: point['time'])
    for trip in trips:
        start, end = trip['start'], trip['end']
        before = [point for point in points if start-GPS_COUNTER_ENDPOINT_GAP <= point['time'] <= start]
        after = [point for point in points if end <= point['time'] <= end+GPS_COUNTER_ENDPOINT_GAP]
        if not before or not after:
            continue
        first, last = before[-1], after[0]
        if last['time'] <= first['time']:
            continue
        trip.update(trip_usage(first['counters'], last['counters']))


def gps_only_trips(points, trips):
    """Return route segments unsupported by odometer-bearing snapshots."""
    points = sorted((point for point in points
                     if number(point.get('time')) and number(point.get('latitude'))
                     and number(point.get('longitude'))), key=lambda point: point['time'])
    segments = []
    current = []
    for point in points:
        if current and point['time'] - current[-1]['time'] > GAP:
            segments.append(current)
            current = []
        if not current or (point['time'], point['latitude'], point['longitude']) != (
                current[-1]['time'], current[-1]['latitude'], current[-1]['longitude']):
            current.append(point)
    if current:
        segments.append(current)

    result = []
    for segment in segments:
        start, end = segment[0]['time'], segment[-1]['time']
        if len(segment) < 2 or start >= end:
            continue
        if all(point['latitude'] == segment[0]['latitude'] and point['longitude'] == segment[0]['longitude']
               for point in segment[1:]):
            continue
        if any(start < trip['end'] and end > trip['start'] for trip in trips):
            continue
        result.append(dict(
            start=start, end=end, count=len(segment), gps_only=True, parked=False,
            first_id=None, last_id=None, km=None, gps_km=gps_distance_km(segment), ev=None, ice=None,
            soc=[None, None], fuel=[None, None],
        ))
    return result


def consumption(sample):
    # Mirror the two trip counters in signal-guide.js. Ignore sentinels and empty packets.
    rates = {}
    for s in sample.get('signals',[]):
        if s.get('source')!='property' or s.get('area')!=0 or s.get('status')!='ok':
            continue
        a = s.get('value')
        if not isinstance(a,list) or len(a)<=12 or type(a[12]) is not int or not any(number(v) and v>0 for v in a):
            continue
        if s.get('key')=='ID_ENERGY_VEHICLE_FUEL_STATUS' and 0<=a[12]<=500:
            rates['liters'] = a[12]/10
        if s.get('key')=='ID_ENERGY_VEHICLE_CNSE_STATUS' and 0<=a[12]<=1000:
            rates['kwh'] = round(a[12]/10-50,1)
    return rates


def trip_counters(sample):
    """EnergyManager.calTripEnergyConsumption: slots 0 and 2, in tenths."""
    counters={}
    for s in sample.get('signals',[]):
        if (s.get('source')!='property' or type(s.get('area')) is not int
                or s['area']!=0 or s.get('status')!='ok'):
            continue
        if s.get('key')=='ID_ENERGY_VEHICLE_FUEL_STATUS':
            name,size='fuel',28
        elif s.get('key')=='ID_ENERGY_VEHICLE_CNSE_STATUS':
            name,size='energy',24
        else:
            continue
        a=s.get('value')
        if not isinstance(a,list) or len(a)!=size or not any(type(v) is int and v>0 for v in a):
            continue
        pair=(a[0],a[2])
        if all(type(v) is int and 0<=v<4294967294 and v not in (65535,16777215,2147483647) for v in pair):
            counters[name]=pair
    return counters


def trip_usage(start,end):
    usage={}
    for name in ('fuel','energy'):
        if name not in start or name not in end:
            continue
        drive,aux=(b-a for a,b in zip(start[name],end[name]))
        # Net traction energy can fall while the onboard generator is operating.
        # Fuel and accessory counters must be monotone. Reject reset packets.
        if aux<0 or (name=='fuel' and drive<0) or (name=='energy' and end[name][0]==0<start[name][0]):
            continue
        usage[name+'_delta']=(drive+aux)/10
        if name=='energy':
            usage.update(drive_kwh=drive/10,aux_kwh=aux/10)
    return usage


MAX_ECONOMY_INTERVALS = 25000


def economy_interval_pairs(rows):
    observed = [row for row in rows if number(row.get('odometer_km')) and row['odometer_km'] >= 0]
    return [(a, b) for a, b in zip(observed, observed[1:]) if b['time'] > a['time']]


def iter_economy_intervals(pairs, counters, start, end, zone):
    for a, b in pairs:
        elapsed = b['time'] - a['time']
        km = delta(a, b, 'odometer_km')
        if km is not None and km > elapsed*260/3600+.3:
            km = None
        usage = trip_usage(counters.get(a['sample_id'], {}), counters.get(b['sample_id'], {}))
        yield dict(start=a['time'], end=b['time'], km=km,
                   fuel_delta=usage.get('fuel_delta'), energy_delta=usage.get('energy_delta'),
                   period_boundary=a['time'] < start or b['time'] >= end,
                   crosses_day=datetime.fromtimestamp(a['time'], zone).date() !=
                               datetime.fromtimestamp(b['time'], zone).date())


def economy_intervals(pairs, counters, start, end, zone):
    """Project measured odometer intervals, including the preceding boundary sample."""
    return list(iter_economy_intervals(pairs, counters, start, end, zone))


def economy_days(intervals, zone, first, last):
    """Group whole measured intervals by local end date; retain empty dates."""
    days = {}
    day = first
    while day < last:
        key = day.isoformat()
        days[key] = dict(date=key, start=None, end=None, km=None, fuel_delta=None, energy_delta=None,
                         coverage=dict(intervals=0, distance=0, fuel=0, energy=0,
                                       period_boundary_intervals=0, cross_day_intervals=0,
                                       partial=True, missing=[]))
        day += timedelta(days=1)
    for interval in intervals:
        day_key = datetime.fromtimestamp(interval['end'], zone).date().isoformat()
        item = days.get(day_key)
        if item is None:
            continue
        if item['start'] is None:
            item['start'] = interval['start']
        item['end'] = interval['end']
        coverage = item['coverage']
        coverage['intervals'] += 1
        coverage['period_boundary_intervals'] += int(interval['period_boundary'])
        coverage['cross_day_intervals'] += int(interval['crosses_day'])
        km = interval['km']
        if km is not None:
            item['km'] = (item['km'] or 0) + km
            coverage['distance'] += 1
        if interval['fuel_delta'] is not None:
            item['fuel_delta'] = (item['fuel_delta'] or 0) + interval['fuel_delta']
            coverage['fuel'] += 1
        if interval['energy_delta'] is not None:
            item['energy_delta'] = (item['energy_delta'] or 0) + interval['energy_delta']
            coverage['energy'] += 1
    for key, item in days.items():
        coverage = item['coverage']
        for field in ('km', 'fuel_delta', 'energy_delta'):
            if item[field] is not None:
                item[field] = round(item[field], 1)
        local_day = date.fromisoformat(key)
        day_start = datetime.combine(local_day, datetime.min.time(), tzinfo=zone).timestamp()
        day_end = datetime.combine(local_day+timedelta(days=1), datetime.min.time(), tzinfo=zone).timestamp()
        missing = []
        if not coverage['intervals']:
            missing.extend(('intervals', 'distance', 'fuel', 'energy', 'day_start', 'day_end'))
        else:
            for field in ('distance', 'fuel', 'energy'):
                if coverage[field] < coverage['intervals']:
                    missing.append(field)
            if item['start'] > day_start:
                missing.append('day_start')
            if item['end'] < day_end:
                missing.append('day_end')
        coverage['missing'] = missing
        coverage['partial'] = bool(missing)
    return list(days.values())


def stationary_energy_sessions(rows, boundaries=()):
    """Summarize property-only energy probes made while Park is confirmed.

    A service restart has a new boot/session identity, so bridge only adjacent
    probes within the normal sampling window and with no known trip or stop.
    """
    points = []
    for row in rows:
        try:
            metadata = json.loads(row['metadata'])
            session_id = metadata.get('session_id')
            energy_session_id = metadata.get('energy_session_id')
            counters = trip_counters(json.loads(row['raw']))
            battery_temp = bounds(json.loads(row['metrics']).get('battery_temp_c'), -50, 100)
        except (TypeError, ValueError, KeyError):
            continue
        if not isinstance(session_id, str) or (energy_session_id is not None and not isinstance(energy_session_id, str)) or 'energy' not in counters:
            continue
        points.append(dict(
            identity=(row['boot'], session_id),
            session_id=session_id,
            energy_session_id=energy_session_id,
            time=row['captured'],
            sample_id=row['sample_id'],
            counters=counters,
            battery_temp_c=battery_temp,
        ))
    points.sort(key=lambda point: (point['time'], point['sample_id']))
    boundaries = sorted(boundary for boundary in boundaries if number(boundary))
    grouped = []
    for point in points:
        if not grouped:
            grouped.append([point])
            continue
        previous = grouped[-1][-1]
        crossed_boundary = bisect_right(boundaries, previous['time']) != bisect_right(boundaries, point['time'])
        explicit_session = previous['energy_session_id'] is not None or point['energy_session_id'] is not None
        same_energy_session = (
            not crossed_boundary
            and previous['energy_session_id'] is not None
            and previous['energy_session_id'] == point['energy_session_id']
        )
        same_legacy_session = (
            not explicit_session
            and not crossed_boundary
            and previous['identity'] == point['identity']
        )
        restart_continues = (
            not explicit_session
            and point['time'] - previous['time'] <= ENERGY_RESTART_GAP
            and not crossed_boundary
            and trip_usage(previous['counters'], point['counters']).get('energy_delta') is not None
        )
        if same_energy_session or same_legacy_session or restart_continues:
            grouped[-1].append(point)
        else:
            grouped.append([point])
    sessions = []
    for session_points in grouped:
        if len(session_points) < 2:
            continue
        usage = trip_usage(session_points[0]['counters'], session_points[-1]['counters'])
        energy = usage.get('energy_delta')
        if energy is None:
            continue
        temperatures = [point['battery_temp_c'] for point in session_points if number(point['battery_temp_c'])]
        sessions.append(dict(
            session_id=session_points[0]['session_id'],
            energy_session_id=session_points[0]['energy_session_id'],
            start=session_points[0]['time'],
            end=session_points[-1]['time'],
            samples=len(session_points),
            observed_seconds=max(0, round(session_points[-1]['time'] - session_points[0]['time'])),
            drive_kwh=usage.get('drive_kwh'),
            aux_kwh=usage.get('aux_kwh'),
            energy_kwh=energy,
            battery_temp_start_c=temperatures[0] if temperatures else None,
            battery_temp_end_c=temperatures[-1] if temperatures else None,
            ending='last_observed',
        ))
    return sorted(sessions, key=lambda session: session['end'], reverse=True)


def route_points(rows, start, end):
    points = []
    for row in rows:
        try:
            batch = json.loads(row['metadata']).get('route_points', [])
        except (TypeError, ValueError):
            continue
        if not isinstance(batch, list):
            continue
        for point in batch:
            if not isinstance(point, dict):
                continue
            try:
                captured = timestamp(point.get('captured_at'))
            except Invalid:
                continue
            latitude, longitude = point.get('latitude'), point.get('longitude')
            if start <= captured < end and number(latitude) and number(longitude):
                points.append(dict(time=captured, latitude=latitude, longitude=longitude))
    return points


def report(query, device, day, period, zone=timezone.utc, economy=False):
    first, last = calendar_bounds(day,period)
    start, end = [datetime.combine(d,datetime.min.time(),tzinfo=zone).timestamp() for d in (first,last)]
    args = (device,start,end)
    samples = query("""SELECT s.sample_id,s.captured,s.metrics FROM samples s
                     WHERE s.device=? AND s.captured>=? AND s.captured<?
                       AND NOT EXISTS (SELECT 1 FROM messages m WHERE m.device=s.device
                                       AND m.sample_id=s.sample_id AND m.kind='energy')
                     ORDER BY s.captured,s.id""",args)
    rows = [dict(json.loads(r['metrics']),time=r['captured'],sample_id=r['sample_id']) for r in samples]
    energy_samples = query("""SELECT s.sample_id,s.captured,s.metrics FROM samples s
                            JOIN messages m ON m.device=s.device AND m.sample_id=s.sample_id
                            WHERE s.device=? AND s.captured>=? AND s.captured<? AND m.kind='energy'
                            ORDER BY s.captured,s.id""",args)
    energy_fill_rows = [dict(json.loads(r['metrics']),time=r['captured'],sample_id=r['sample_id'])
                        for r in energy_samples]
    fill_rows = sorted([*rows,*energy_fill_rows],key=lambda row:(row['time'],row['sample_id']))
    temperatures = [(row['time'],row.get('battery_temp_c')) for row in fill_rows
                    if number(row.get('battery_temp_c'))]
    events = query("SELECT kind,sample_id,observed FROM messages WHERE device=? AND observed>=? AND observed<? AND kind IN ('parked','vehicle_off') ORDER BY observed",args)
    prior = query("""SELECT s.sample_id,s.captured,s.metrics FROM samples s
                   WHERE s.device=? AND s.captured<?
                   ORDER BY s.captured DESC,s.id DESC LIMIT 1""",(device,start)) if fill_rows else []
    previous = dict(json.loads(prior[0]['metrics']),time=prior[0]['captured'],sample_id=prior[0]['sample_id']) if prior else None
    data = summarize(rows,{e['sample_id'] for e in events if e['kind']=='parked'},
                     [e['observed'] for e in events if e['kind']=='vehicle_off'], previous, fill_rows)
    route_rows = query("""SELECT metadata FROM messages
                         WHERE device=? AND kind='route' AND observed>=? AND observed<?
                         ORDER BY observed,id LIMIT 3000""", args)
    gps_trips = gps_only_trips(route_points(route_rows, start, end), data['trips'])
    energy_rows = query("""SELECT m.boot,m.metadata,s.sample_id,s.captured,s.raw
                         FROM messages m JOIN samples s ON s.device=m.device AND s.sample_id=m.sample_id
                         WHERE m.device=? AND m.kind='energy' AND m.observed>=? AND m.observed<?
                         ORDER BY s.captured,s.id""", (device,start-GPS_COUNTER_ENDPOINT_GAP,end+GPS_COUNTER_ENDPOINT_GAP))
    energy_points = []
    for row in energy_rows:
        try:
            counters = trip_counters(json.loads(row['raw']))
        except (TypeError, ValueError):
            continue
        if counters:
            energy_points.append(dict(time=row['captured'], counters=counters))
    recover_gps_trip_usage(gps_trips, energy_points)
    if gps_trips:
        data['trips'] = sorted([*data['trips'], *gps_trips], key=lambda trip: trip['end'], reverse=True)
        times = [value for value in (data['first'], data['last']) if value is not None]
        times.extend(value for trip in gps_trips for value in (trip['start'], trip['end']))
        data['first'], data['last'] = min(times), max(times)
    trip_temperatures = [(row['time'],row.get('battery_temp_c')) for row in rows
                         if number(row.get('battery_temp_c'))]
    trip_temperature_values = []
    for trip in data['trips']:
        trip_points = [(time,value) for time,value in trip_temperatures if trip['start'] <= time <= trip['end']]
        trip_values = [value for _,value in trip_points]
        if trip_values:
            trip['battery_temp_avg_c'] = round(sum(trip_values)/len(trip_values),1)
            trip_temperature_values.extend(trip_values)
    if trip_temperature_values:
        data['battery_temp_avg_c'] = round(sum(trip_temperature_values)/len(trip_temperature_values),1)
    for fill in data['fills']:
        fill_points = [{'time':time,'value':value} for time,value in temperatures
                       if fill['start'] <= time <= fill['end']]
        if fill['kind'] == 'charge':
            fill['battery_temp_points'] = fill_points
            fill['battery_temp_start_c'] = fill_points[0]['value'] if fill_points else None
            fill['battery_temp_end_c'] = fill_points[-1]['value'] if fill_points else None
    # Economy is opt-in: ordinary trip views fetch only their existing endpoints.
    ordinary_trips = [trip for trip in data['trips'] if not trip.get('gps_only')]
    by_id = {t['last_id']:t for t in ordinary_trips}
    counters = {}
    pairs = []
    if economy:
        # This predecessor belongs only to economy, never trip or fill reconstruction.
        # Skip energy probes and rows without a valid odometer as in the period rows.
        economy_prior = query("""SELECT s.sample_id,s.captured,s.metrics FROM samples s
                               WHERE s.device=? AND s.captured<?
                                 AND json_type(s.metrics,'$.odometer_km') IN ('integer','real')
                                 AND json_extract(s.metrics,'$.odometer_km')>=0
                                 AND NOT EXISTS (SELECT 1 FROM messages m WHERE m.device=s.device
                                                 AND m.sample_id=s.sample_id AND m.kind='energy')
                               ORDER BY s.captured DESC,s.id DESC LIMIT 1""", (device,start))
        economy_rows = rows
        if economy_prior:
            r = economy_prior[0]
            economy_rows = [dict(json.loads(r['metrics']),time=r['captured'],sample_id=r['sample_id']), *rows]
        pairs = economy_interval_pairs(economy_rows)
    ids = list(dict.fromkeys([sid for trip in ordinary_trips
                              for sid in (trip['first_id'], trip['last_id'])] +
                             [row['sample_id'] for pair in pairs for row in pair]))
    for i in range(0,len(ids),200):
        batch = ids[i:i+200]
        for r in query('SELECT sample_id,raw FROM samples WHERE device=? AND sample_id IN ('+
                       ','.join('?' for _ in batch)+')',(device,*batch)):
            sid=r['sample_id']
            sample=json.loads(r['raw'])
            counters[sid]=trip_counters(sample)
            if sid in by_id:
                by_id[sid].update(consumption(sample))
    for trip in ordinary_trips:
        trip.update(trip_usage(counters.get(trip['first_id'],{}),counters.get(trip['last_id'],{})))
    economy_data = {}
    if economy:
        intervals = economy_intervals(pairs[-MAX_ECONOMY_INTERVALS:], counters, start, end, zone)
        daily_economy = economy_days(iter_economy_intervals(pairs, counters, start, end, zone), zone, first, last)
        economy_data = dict(economy_intervals=intervals, economy_interval_count=len(pairs),
                            economy_intervals_complete=len(pairs)<=MAX_ECONOMY_INTERVALS,
                            economy_intervals_omitted=len(pairs)-len(intervals),
                            economy_days=daily_economy)
    stationary_energy_rows = query("""SELECT m.boot,m.metadata,s.sample_id,s.captured,s.raw,s.metrics
                                    FROM messages m JOIN samples s ON s.device=m.device AND s.sample_id=m.sample_id
                                    WHERE m.device=? AND m.kind='energy' AND m.observed>=? AND m.observed<?
                                    ORDER BY s.captured,s.id""", args)
    energy_boundaries = query("""SELECT observed FROM messages
                               WHERE device=? AND kind IN ('vehicle_off','route')
                                 AND observed>=? AND observed<?
                               ORDER BY observed,id""", args)
    boundaries = [row['observed'] for row in energy_boundaries]
    boundaries.extend(trip['start'] for trip in data['trips'])
    stationary_energy = stationary_energy_sessions(stationary_energy_rows, boundaries)
    soc_points = [(row['time'], value) for row in fill_rows
                  if (value := bounds(row.get('soc_pct'), 0, 100)) is not None]
    soc_times = [point[0] for point in soc_points]
    for session in stationary_energy:
        first_soc = bisect_left(soc_times, session['start'])
        after_last_soc = bisect_right(soc_times, session['end'])
        if first_soc < after_last_soc:
            start_time, start_soc = soc_points[first_soc]
            session.update(soc_start_pct=start_soc, soc_start_time=start_time)
            if soc_points[after_last_soc - 1][0] > start_time:
                end_time, end_soc = soc_points[after_last_soc - 1]
                session.update(soc_end_pct=end_soc, soc_end_time=end_time)
        if 'soc_end_pct' not in session:
            following_trips = [trip for trip in data['trips']
                               if session['end'] <= trip['start'] <= session['end'] + PARK_PAUSE]
            if following_trips:
                trip = min(following_trips, key=lambda item: item['start'])
                trip_soc = trip.get('soc')
                level = bounds(trip_soc[0], 0, 100) if isinstance(trip_soc, list) and trip_soc else None
                intervening = any(session['end'] < boundary <= trip['start'] for boundary in boundaries
                                  if boundary != trip['start'])
                if level is not None and not intervening:
                    session.update(soc_end_pct=level, soc_end_time=trip['start'], soc_end_from_trip=True)
    return dict(data, **economy_data, stationary_energy_sessions=stationary_energy,
                stationary_energy_kwh=round(sum(session['energy_kwh'] for session in stationary_energy), 1),
                stationary_aux_kwh=round(sum(session['aux_kwh'] for session in stationary_energy
                                              if number(session.get('aux_kwh'))), 1),
                start=first.isoformat(), end=(last-timedelta(days=1)).isoformat(),
                previous=(first-timedelta(days=1)).isoformat(), following=last.isoformat())
