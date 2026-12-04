package org.qiyuan.community.telemetry;
public final class StartupPolicyCheck {
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        check(PollPolicy.DEFAULT_MINUTES==5&&PollPolicy.DEFAULT_AUTOSTART&&PollPolicy.DEFAULT_LOCATION);
        check(PollPolicy.requestInitialLocation(true,false,false));
        check(!PollPolicy.requestInitialLocation(false,false,false));
        check(!PollPolicy.requestInitialLocation(true,true,false));
        check(!PollPolicy.requestInitialLocation(true,false,true));
        StartupPolicy p=new StartupPolicy();p.on(10000);
        check(p.remaining(10000)==120000);check(p.remaining(129999)==1);check(p.remaining(130000)==0);
        p.on(40000);check(p.remaining(130000)==0); // repeated ON does not postpone first read
        p.reset();p.on(200000);check(p.remaining(200000)==120000); // OFF / sleep restarts window
        p.on(220000);check(p.remaining(220000)==100000); // opening UI does not restart warm-up
        check(p.remaining(999999)==0); // overdue callback is one read, no catch-up
        for(int interval=2;interval<=5;interval++)check(PollPolicy.delay(interval,320000,340000)==interval*60000-20000);
        check(!DiagnosticPolicy.inWindow(99,100,200)&&!DiagnosticPolicy.inWindow(201,100,200));
        check(DiagnosticPolicy.inWindow(100,100,200)&&DiagnosticPolicy.inWindow(200,100,200));
        for(int reason:new int[]{0,1,2,3,8,9,10,11,12,13,14,15,16,255})check(DiagnosticPolicy.kind(reason)==null);
        check("crash".equals(DiagnosticPolicy.kind(4)));check("native_crash".equals(DiagnosticPolicy.kind(5)));check("anr".equals(DiagnosticPolicy.kind(6)));check("initialization_failure".equals(DiagnosticPolicy.kind(7)));
        check(DiagnosticPolicy.processMatches("org.qiyuan.community.telemetry","org.qiyuan.community.telemetry:service"));
        for(String name:new String[]{null,"android","com.other.app","org.qiyuan.community.telemetryX","org.qiyuan.community.telemetry:secret token"})check(!DiagnosticPolicy.processMatches("org.qiyuan.community.telemetry",name));
        System.out.println("Startup timing: 120s boundary, repeated ON, OFF/sleep reset, delayed callback and regular cadence passed.");
    }
}
