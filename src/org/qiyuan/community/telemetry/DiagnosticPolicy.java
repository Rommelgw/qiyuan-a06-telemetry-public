package org.qiyuan.community.telemetry;
import android.app.ApplicationExitInfo;
/** Whitelist only genuine process failures and names belonging to the requested package. */
final class DiagnosticPolicy {
    static final int EXIT_LIMIT=16;
    static boolean inWindow(long time,long since,long now){return time>=since&&time<=now;}
    static boolean processMatches(String pkg,String process){return process!=null&&process.length()<=160&&process.matches("[A-Za-z0-9_.:]+")&&(process.equals(pkg)||process.startsWith(pkg+":"));}
    static String kind(int reason){switch(reason){
        case ApplicationExitInfo.REASON_CRASH:return "crash";
        case ApplicationExitInfo.REASON_CRASH_NATIVE:return "native_crash";
        case ApplicationExitInfo.REASON_ANR:return "anr";
        case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE:return "initialization_failure";
        default:return null;
    }}
}
