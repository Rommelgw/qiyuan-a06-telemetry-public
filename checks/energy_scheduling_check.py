import os
from pathlib import Path
import shutil
import subprocess
import tempfile

root = Path(__file__).resolve().parent.parent
source = (root / 'src/org/qiyuan/community/telemetry/TelemetryService.java').read_text(encoding='utf-8')


def method(name):
    start = source.index('    private void ' + name + '(')
    return source[start:source.index('\n    }', start) + len('\n    }')]


# Execute production completion and scheduling methods with a deterministic clock and handler.
code = r'''
package org.qiyuan.community.telemetry;
import java.util.*;

public final class EnergySchedulingCheck {
    static final class SystemClock {
        static long now;
        static long elapsedRealtime(){return now;}
    }
    static final class Handler {
        final Map<Runnable,Long> due=new HashMap<>();
        void removeCallbacks(Runnable task){due.remove(task);}
        void postDelayed(Runnable task,long delay){due.put(task,SystemClock.now+delay);}
    }
    static final class JSONException extends Exception {}
    static final class JSONObject {
        JSONObject put(String key,Object value)throws JSONException{return this;}
    }
    static final class Startup {
        long remaining(long now){return 0;}
    }
    static final long INITIAL_SNAPSHOT_FALLBACK_MS=15000L;
    final Handler main=new Handler();
    final Runnable tick=()->{},energyTick=()->{};
    final Startup startup=new Startup();
    final ParkPolicy parking=new ParkPolicy();
    final Object uploader=new Object();
    final List<String> sent=new ArrayList<>();
    static final class Diagnostics {void acknowledgeCrashReports(JSONObject report){}}
    final Diagnostics diagnostics=new Diagnostics();
    boolean automatic=true,parked=true,startupSent,energyBaselinePending;
    boolean busy,cycleEnergy,cyclePark,cycleAutomatic=true;
    long lastEnergyCapture=10000,cycleStarted=20000,lastCaptureEnd=20000;
    int interval=2;
    String message,nextEvent="resume",energySessionId="energy-1",cycleEnergySessionId;
    JSONObject snapshot,lastAutomaticSnapshot,startupReport;
    boolean sendEvent(String kind,int deadline){sent.add(kind);return true;}
    boolean sendEvent(String kind,int deadline,JSONObject result){sent.add(kind);return true;}
    boolean sendEvent(String kind,int deadline,JSONObject result,String energyId){sent.add(kind);return true;}
    void publish(){}
    static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    void expectEnergy(long time){check(Objects.equals(main.due.get(energyTick),time),"energy timer: "+main.due);}

    public static void main(String[] args){
        EnergySchedulingCheck s=new EnergySchedulingCheck();
        SystemClock.now=20000;
        s.complete(new JSONObject());
        s.expectEnergy(70000);
        check(s.startupSent,"first full snapshot completes startup");
        check(s.sent.equals(Arrays.asList("resume")),"first full snapshot delivered");

        s.main.removeCallbacks(s.energyTick);
        s.cycleAutomatic=false;
        SystemClock.now=30000;
        s.complete(new JSONObject());
        s.expectEnergy(70000);
        check(s.sent.size()==1,"manual capture must not upload automatically");

        s.main.removeCallbacks(s.energyTick);
        s.cycleAutomatic=true;
        SystemClock.now=80000;
        s.complete(new JSONObject());
        s.expectEnergy(81000);

        s.main.removeCallbacks(s.energyTick);
        s.cycleEnergy=true;
        s.cycleEnergySessionId="energy-1";
        SystemClock.now=81000;
        s.complete(new JSONObject());
        s.expectEnergy(141000);
        check(s.sent.contains("energy"),"energy sample delivered");

        int sentBeforeCancelled=s.sent.size();
        s.main.removeCallbacks(s.energyTick);
        s.cycleEnergy=true;
        s.cycleEnergySessionId="stale";
        s.energySessionId=null;
        s.complete(new JSONObject());
        check(s.sent.size()==sentBeforeCancelled,"probe completed after gear change must be discarded");

        s.cycleEnergy=false;
        s.parked=false;
        s.complete(new JSONObject());
        check(!s.main.due.containsKey(s.energyTick),"no energy timer while driving");

        s.parked=true;
        s.energySessionId="energy-2";
        s.startupSent=false;
        s.energyBaselinePending=true;
        s.schedule();
        s.expectEnergy(91000);
        check(Objects.equals(s.main.due.get(s.tick),96000L),"startup fallback must not wait indefinitely");

        s.main.removeCallbacks(s.energyTick);
        check(Objects.equals(s.main.due.get(s.tick),96000L),
              "startup fallback must survive a cancelled energy probe");
        s.automatic=false;
        s.complete(new JSONObject());
        check(!s.main.due.containsKey(s.energyTick),"no sampling after collection stops");
        System.out.println("Energy scheduling: startup baseline fallback, manual/periodic completion, overdue probe, parked cadence and driving/off gates passed.");
    }
'''
code += '\n'.join(method(name) for name in ('complete', 'scheduleEnergy', 'schedule')) + '\n}\n'
java_home = os.environ.get('JAVA_HOME')
javac = str(Path(java_home) / 'bin/javac') if java_home else shutil.which('javac')
java = str(Path(java_home) / 'bin/java') if java_home else shutil.which('java')
if not javac or not java:
    raise SystemExit('Set JAVA_HOME to a JDK or add java/javac to PATH')
with tempfile.TemporaryDirectory(prefix='a06-energy-check-') as temp:
    harness = Path(temp) / 'EnergySchedulingCheck.java'
    harness.write_text(code, encoding='utf-8')
    package = root / 'src/org/qiyuan/community/telemetry'
    subprocess.run([javac, '-encoding', 'UTF-8', '-d', temp, str(package / 'PollPolicy.java'),
                    str(package / 'ParkPolicy.java'), str(harness)], check=True)
    subprocess.run([java, '-cp', temp, 'org.qiyuan.community.telemetry.EnergySchedulingCheck'], check=True)
