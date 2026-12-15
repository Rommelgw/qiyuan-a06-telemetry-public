package org.qiyuan.community.telemetry;
/** Tracks the ignition session so startup diagnostics are attached to the first capture. */
final class StartupPolicy {
    static final long WARMUP_MS=0;
    private long started=-1;
    void on(long now){if(started<0)started=now;}
    long remaining(long now){return started<0?WARMUP_MS:Math.max(0,WARMUP_MS-Math.max(0,now-started));}
    void reset(){started=-1;}
}
