import os
from pathlib import Path
import shutil
import subprocess
import tempfile

root = Path(__file__).resolve().parent.parent
source = (root / 'src/org/qiyuan/community/telemetry/TelemetryService.java').read_text(encoding='utf-8')


def method(name):
    start = source.index('    private void ' + name + '(')
    brace = source.index('{', start)
    depth = 0
    for index in range(brace, len(source)):
        if source[index] == '{':
            depth += 1
        elif source[index] == '}':
            depth -= 1
            if depth == 0:
                return source[start:index + 1]
    raise AssertionError('unterminated method: ' + name)


# Exercise the production failure branch with a deterministic service shell.
# A manual refresh does not use the automatic PowerProbe, so its failure must
# remain local and must not suspend an already active automatic session.
code = r'''
package org.qiyuan.community.telemetry;

public final class TelemetryFailureRecoveryCheck {
    static final class SystemClock {
        static long elapsedRealtime(){return 10000L;}
    }
    static final class JSONException extends Exception {}
    static final class JSONObject {
        JSONObject put(String key,Object value)throws JSONException{return this;}
    }
    static final class Ignition {
        boolean allowed=true, invalidated;
        boolean allows(){return allowed;}
        void invalidate(){invalidated=true; allowed=false;}
    }
    final Ignition ignition=new Ignition();
    static final class Diagnostics {void acknowledgeCrashReports(JSONObject report){}}
    final Diagnostics diagnostics=new Diagnostics();
    boolean automatic=true, cycleAutomatic, cycleEnergy, startupSent;
    boolean energyBaselinePending, awake=true, pauseCalled, cancelCalled, published;
    int scheduleCalls, energyScheduleCalls;
    long lastEnergyCapture;
    String message, nextEvent="resume",cycleEnergySessionId;
    JSONObject startupReport;
    boolean awake(){return awake;}
    void cancelRead(){cancelCalled=true; cycleEnergy=false;}
    void pauseCollection(String reason){pauseCalled=true; automatic=false;}
    void scheduleEnergy(){energyScheduleCalls++;}
    void schedule(){scheduleCalls++;}
    void publish(){published=true;}
    boolean sendEvent(String kind,int deadline,Object sample){return true;}
    static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);}

    public static void main(String[] args){
        TelemetryFailureRecoveryCheck manual=new TelemetryFailureRecoveryCheck();
        manual.cycleAutomatic=false;
        manual.fail("manual reader failed");
        check(manual.cancelCalled,"manual failure must finish its reader");
        check(manual.automatic,"manual failure must not disable automatic collection");
        check(!manual.pauseCalled,"manual failure must not pause collection");
        check(!manual.ignition.invalidated,"manual failure must not invalidate ignition");
        check(manual.scheduleCalls==1,"manual failure must restore automatic cadence");
        check(manual.published,"manual failure must update UI state");

        TelemetryFailureRecoveryCheck automatic=new TelemetryFailureRecoveryCheck();
        automatic.cycleAutomatic=true;
        automatic.fail("automatic reader failed");
        check(!automatic.automatic,"automatic failure must suspend collection pending fresh ignition");
        check(automatic.pauseCalled,"automatic failure must pause collection");
        check(automatic.ignition.invalidated,"automatic failure must invalidate stale ignition");
        System.out.println("Failure recovery: manual failures stay local; automatic failures fail closed.");
    }
'''
code += method('fail') + '\n}\n'
java_home = os.environ.get('JAVA_HOME')
javac = str(Path(java_home) / 'bin/javac') if java_home else shutil.which('javac')
java = str(Path(java_home) / 'bin/java') if java_home else shutil.which('java')
if not javac or not java:
    raise SystemExit('Set JAVA_HOME to a JDK or add java/javac to PATH')
with tempfile.TemporaryDirectory(prefix='a06-failure-check-') as temp:
    harness = Path(temp) / 'TelemetryFailureRecoveryCheck.java'
    harness.write_text(code, encoding='utf-8')
    subprocess.run([javac, '-encoding', 'UTF-8', '-d', temp, str(harness)], check=True)
    subprocess.run([java, '-cp', temp, 'org.qiyuan.community.telemetry.TelemetryFailureRecoveryCheck'], check=True)
