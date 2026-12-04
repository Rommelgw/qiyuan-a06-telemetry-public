package org.qiyuan.community.telemetry;
/** Resume never reuses a pre-sleep ON state. Display off is deliberately not a transition here. */
final class IgnitionGate {
    private int state=-1;private boolean suspended;
    void update(int value){state=value;}
    void invalidate(){state=-1;}
    void sleep(){suspended=true;state=-1;}
    void wake(){suspended=false;state=-1;}
    boolean allows(){return !suspended&&PollPolicy.ignitionOn(state);}
}
