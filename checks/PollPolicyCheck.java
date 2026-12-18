package org.qiyuan.community.telemetry;
public final class PollPolicyCheck {
    static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args){
        check(PollPolicy.timedCharge(2)&&PollPolicy.timedCharge(3));
        for(Object x:new Object[]{null,"3",0,1,4,5,7,8,255})check(!PollPolicy.timedCharge(x));
        check(PollPolicy.remainingMinutes(new Integer[]{0,0,0,0,0,46,125})==46);
        check(PollPolicy.remainingMinutes(new int[]{0,0,0,0,0,61})==61);
        for(Object x:new Object[]{null,0,new int[5],new Integer[6],new String[7],new int[6],new int[]{0,0,0,0,0,8191},new int[]{0,0,0,0,0,-255}})check(PollPolicy.remainingMinutes(x)==-1);
        int[] bcu=new int[21];bcu[14]=70;bcu[15]=60;bcu[16]=65;
        check(PollPolicy.batteryMeanCode(bcu)==65);
        Integer[] boxedBcu=new Integer[21];boxedBcu[14]=70;boxedBcu[15]=60;boxedBcu[16]=65;
        check(PollPolicy.batteryMeanCode(boxedBcu)==65);
        boxedBcu[16]=null;check(PollPolicy.batteryMeanCode(boxedBcu)==-1);
        bcu[14]=0;check(PollPolicy.batteryMeanCode(bcu)==-1);bcu[14]=126;check(PollPolicy.batteryMeanCode(bcu)==-1);
        bcu[14]=70;bcu[15]=-1;check(PollPolicy.batteryMeanCode(bcu)==-1);bcu[15]=60;bcu[16]=59;check(PollPolicy.batteryMeanCode(bcu)==-1);
        bcu[16]=71;check(PollPolicy.batteryMeanCode(bcu)==-1);
        for(Object x:new Object[]{null,new int[20],new String[21]})check(PollPolicy.batteryMeanCode(x)==-1);
        check(PollPolicy.skipMeterField(true,"0x8001","fatel_fault_msg",""));
        check(PollPolicy.skipMeterField(true,"0x8001","fatel_fault_msg","  "));
        check(!PollPolicy.skipMeterField(false,"0x8001","fatel_fault_msg",""));
        check(!PollPolicy.skipMeterField(true,"0x8001","fatel_fault_msg","warning"));
        check(!PollPolicy.skipMeterField(true,"0x8001","fatel_fault_msg",0));
        check(!PollPolicy.skipMeterField(true,"0x8002","fatel_fault_msg",""));
        check(!PollPolicy.skipMeterField(true,"0x8001","other",""));
        for(String key:new String[]{"led.oilpressure","led.mil","led.coolant","led.emscoolant","led.powertrain","led.pwrlim","led.epsfailr","led.epsfaily","led.syserrr","led.syserry"}){
            for(int code:new int[]{0,1,2})check(!PollPolicy.skipMeterField(true,"0x8002",key,code));
        }
        check(!PollPolicy.skipMeterField(true,"0x8003","door.new",1));
        check(!PollPolicy.skipMeterField(true,"0x800d","item_14",1));
        check(!PollPolicy.skipMeterField(true,"0x8001","level",1));
        check(!PollPolicy.skipMeterField(true,"0x8001","door.trunk",1));
        for(int i=0;i<14;i++){
            check(PollPolicy.skipMeterField(true,"0x800d","item_"+i,new Object()));
            check(!PollPolicy.skipMeterField(false,"0x800d","item_"+i,new Object()));
        }
        String[][] manualSignals = {
            {"0x8003", "color.lf"},
            {"0x8003", "color.lr"},
            {"0x8003", "color.rf"},
            {"0x8003", "color.rr"},
            {"0x8003", "color.hood"},
            {"0x8003", "color.trunk"},
            {"0x8003", "door.lf"},
            {"0x8003", "door.lr"},
            {"0x8003", "door.rf"},
            {"0x8003", "door.rr"},
            {"0x8003", "door.hood"},
            {"0x8003", "door.trunk"},
            {"0x8003", "door.trunkGlass"},
            {"0x8003", "door.tailgate_ntf"},
            {"0x8003", "door.config"},
            {"0x8003", "door.charge_port_cover"},
            {"0x8004", "display_num"},
            {"0x8004", "enable"},
            {"0x8004", "level"},
            {"0x8004", "err"},
            {"0x8001", "condition"}, {"0x8009", "AD_REWAlert"}, {"0x8009", "AD_REBActive"},
            {"0x8001", "gear.gear"}, {"0x8001", "speed.speedval"},
            {"0x8006", "speed.speedval"}, {"0x8002", "led.lowbeam"}, {"0x8002", "led.rfog"},
            {"0x8001", "ADS_SBUNCountDown"},
            {"0x8001", "ADS_LatProhibitCountDown"},
            {"0x8002", "led.ffog"},
            {"0x8002", "led.turnleft"},
            {"0x8002", "led.turnright"},
            {"0x8008", "led.turnleft"},
            {"0x8008", "led.turnright"},
            {"0x8009", "TrafficSign.ProhibitionSign"},
            {"0x8009", "TrafficSign.WarningSign"},
            {"0x8009", "TrafficSign.MandatorySign"},
            {"0x8009", "ACC_SetSpeed"},
            {"0x8009", "ACC_TimeGapSet"},
            {"0x8002", "led.autolight_green"},
            {"0x8002", "led.autolight_white"},
            {"0x8002", "led.creepsts_w"},
            {"0x8002", "led.creepsts_g"},
            {"0x8009", "ADS_PathShow_Status"},
            {"0x8009", "CrpTargetSpd"},
            {"0x8009", "C2_AutoTurnView"},
            {"0x8009", "ADS_OADirection"},
            {"0x8009", "ADS_OALatDistance"},
            {"0x8009", "ADS_OALngDistance"},
            {"0x8002", "led.posi"},
            {"0x8009", "ACC_Led"},
            {"0x8009", "IACC_Led"},
            {"0x8009", "NID_Led"},
            {"0x8009", "NID_Status"},
            {"0x8009", "AD_APASysEnaSta"},
            {"0x8009", "ADS_ToTargetLatDistance"},
            {"0x8009", "ACC_VehicleStartRemindSts"},
            {"0x8009", "AD_TrafficLightStartRemind"},
            {"0x8001", "key_untected_pop"},
            {"0x8002", "led.front_seatbelt_flash_sts"},
            {"0x8002", "led.rear_seatbelt_flash_sts"},
            {"0x8002", "led.abs_flash_sts"},
            {"0x8002", "led.epbfail_flash_sts"},
            {"0x8002", "led.hdcg_flash_sts"},
            {"0x8002", "led.esp_flash_sts"},
            {"0x8002", "led.airbag_flash_sts"},
            {"0x8002", "led.epbfun_flash_sts"},
            {"0x8002", "led.autoholdg"},
            {"0x8001", "limitspeed"},
            {"0x8001", "FunSafe_Led_NID"},
            {"0x8001", "FunSafe_Led_ACC"},
            {"0x8001", "FunSafe_Led_IACC"},
            {"0x8001", "pwrmode"}, {"0x8001", "drvmode"}, {"0x8001", "veh_pwr_cnse"},
            {"0x8009", "LAS_TSRHostSpdLimit"},
            {"0x8009", "ADS_SpdLimitedStatus"},
            {"0x8009", "LCDAR_BSD_LCAAlert"},
            {"0x8009", "LCDAR_Left_BSD_LCAAlert"},
            {"0x8009", "ACC_ADCNotice"},
            {"0x8009", "AD_LngTakeOverReq"},
            {"0x8009", "AD_LatTakeoverReq"},
            {"0x8009", "AD_RunRedLightWarning"},
            {"0x8001", "tpmsfl.t"},
            {"0x8001", "tpmsfr.t"},
            {"0x8001", "tpmsrl.t"},
            {"0x8001", "tpmsrr.t"},
            {"0x8001", "VMCActrDisLeftSec"},
            {"0x8001", "ads_nidoutdis"},
            {"0x8001", "c2_timeout_sts"},
            {"0x8002", "led.self_check_sts"},
            {"0x8009", "AD_ACCMode"},
            {"0x8009", "AD_IACCHWAMode"},
            {"0x8009", "LAS_OverspeedVisualWarning"},
            {"0x8009", "AD_FCWLatentWarning"},
            {"0x8009", "AD_FCWActive"},
            {"0x8009", "AD_FCTALeftAlert"},
            {"0x8009", "AD_FCTARightAlert"},
            {"0x8009", "AD_RCTALeftAlert"},
            {"0x8009", "AD_RCTARightAlert"},
            {"0x8009", "AD_ELKLeftInterventionMode"},
            {"0x8009", "AD_ELKRightInterventionMode"},
            {"0x8009", "AD_DOWLeftAlert"},
            {"0x8009", "AD_DOWRightAlert"},
            {"0x8009", "AD_RCWAlert"},
            {"0x8009", "AD_SEAleftAlert"}, {"0x8009", "AD_SEARightAlert"},
            {"0x801a", "led.seatbelt_status"},
            {"0x801a", "led.esp"}, {"0x8002", "led.espoff"},
            {"0x8002", "led.chrgcont"}, {"0x8002", "led.charge"},
            {"0x8002", "led.discharge"}, {"0x8002", "led.batheat"},
            {"0x8002", "led.fcoll"}, {"0x8002", "led.hdcy"}, {"0x801a", "led.hdcg"}
        };
        for (String[] signal : manualSignals) {
            check(PollPolicy.skipMeterField(true, signal[0], signal[1], 1));
            check(!PollPolicy.skipMeterField(false, signal[0], signal[1], 1));
        }
        for (String key : new String[]{
                "ADS_OAStatus",
                "AD_AEBActive", "AD_FCTBActive", "AD_RCTBActive"}) {
            for (int code : new int[]{0, 1, 255}) {
                check(PollPolicy.skipMeterField(true, "0x8009", key, code));
                check(!PollPolicy.skipMeterField(false, "0x8009", key, code));
                check(!PollPolicy.skipMeterField(true, "0x8001", key, code));
            }
        }
        check(!PollPolicy.skipMeterField(true, "0x8002", "led.hdcg", 1));
        check(!PollPolicy.skipMeterField(true, "0x8002", "led.fcolloff", 1));
        check(!PollPolicy.skipMeterField(true, "0x8001", "LAS_TSRHostSpdLimit", 1));
        check(!PollPolicy.skipMeterField(true, "0x8001", "led.turnleft", 1));
        check(!PollPolicy.skipMeterField(true, "0x8002", "led.highbeam", 1));
        check(!PollPolicy.skipMeterField(true, "0x8009", "limitspeed", 1));
        for(int code:new int[]{0,1,255})
            check(!PollPolicy.skipMeterField(true, "0x8001", "FunSafe_WarningIdx", code));
        for(String key:new String[]{"led.front_seatbelt","led.rear_seatbelt",
                "led.absfail","led.epbfail","led.epb","led.airbag"}){
            check(!PollPolicy.skipMeterField(true,"0x801a",key,1));
        }
        check(!PollPolicy.skipMeterField(true,"0x8001","led.autoholdg",1));
        check(!PollPolicy.skipMeterField(true,"0x8002","key_untected_pop",1));
        check(!PollPolicy.skipMeterField(true,"0x8002","led.psg_seat_belt_sts",0));
        check(!PollPolicy.skipMeterField(true,"0x8002","led.seatbelt_status",1));
        check(!PollPolicy.skipMeterField(true,"0x8002","led.brksyserr",1));
        check(!PollPolicy.skipMeterField(true,"0x8002","led.esp",1));
        check(PollPolicy.omitHoldActivity(true,"ID_DRIVE_AUTO_HOLD_STATE",0));
        check(!PollPolicy.omitHoldActivity(false,"ID_DRIVE_AUTO_HOLD_STATE",0));
        check(!PollPolicy.omitHoldActivity(true,"ID_DRIVE_AUTO_HOLD_STATE",1));
        check(!PollPolicy.omitHoldActivity(true,"ID_ESC_SWITCH",0));
        for (String key : new String[]{"led.bat12err","led.pwrbaterr","led.pwrlim","led.ipuerr"})
            check(!PollPolicy.skipMeterField(true,"0x8002",key,1));
        check(!PollPolicy.skipMeterField(true,"0x8009","led.charge",1));
        check(!PollPolicy.skipMeterField(true,"0x8001","super_eco",0));
        check(!PollPolicy.skipMeterField(true,"0x8002","drvmode",1));
        for(String wheel:new String[]{"tpmsfl","tpmsfr","tpmsrl","tpmsrr"}){
            check(!PollPolicy.skipMeterField(true,"0x8001",wheel+".p",1));
            check(!PollPolicy.skipMeterField(true,"0x8001",wheel+".w",1));
        }
        check(!PollPolicy.skipMeterField(true,"0x8002","led.tpms",1));
        for(String key:new String[]{"ID_ENERGY_VEHICLE_FUEL_STATUS","ID_ENERGY_VEHICLE_CNSE_STATUS"}){
            check(PollPolicy.omitRollingAverages(true,key,0));
            check(!PollPolicy.omitRollingAverages(false,key,0));
            check(!PollPolicy.omitRollingAverages(true,key,1));
        }
        check(!PollPolicy.omitRollingAverages(true,"ID_ENERGY_BCU_STATUS",0));
        for(int state:new int[]{-252,-1,0,1,2,3,6,255})check(!PollPolicy.ignitionOn(state));
        check(PollPolicy.ignitionOn(4)&&PollPolicy.ignitionOn(5));
        check(PollPolicy.minutes(1)==1&&PollPolicy.minutes(20)==5);
        check(PollPolicy.delay(5,1000,21000)==280000);
        check(PollPolicy.delay(2,1000,21000)==100000);
        check(PollPolicy.delay(2,1000,1000000)==1000); // One delayed read, never a catch-up burst.
        check(PollPolicy.locationWait(1000,131000,PollPolicy.locationInterval(5,false))==170000);
        check(PollPolicy.locationInterval(5,false)==300000);
        check(PollPolicy.locationInterval(1,false)==60000);
        check(PollPolicy.locationInterval(5,true)==0);
        check(PollPolicy.fixTime(1277000,1000000,300)==999700);
        check(PollPolicy.fixTime(990100,1000000,10000)==990100);
        check(PollPolicy.fixTime(0,1000000,119000)==881000);
        check(PollPolicy.locationDue(-1,0,600000));
        check(!PollPolicy.locationDue(0,599999,600000));check(PollPolicy.locationDue(0,600000,600000));
        check(!PollPolicy.locationDue(0,119999,120000));check(PollPolicy.locationDue(0,120000,120000));
        check(!PollPolicy.locationDue(0,299999,300000));check(PollPolicy.locationDue(0,300000,300000));
        // Regression: capture duration jitter must delay this cycle, not skip it for five minutes.
        check(PollPolicy.locationWait(11545,300000+10652,300000)==893);
        check(PollPolicy.locationDue(11545,300000+10652+893,300000));
        for(long interval:new long[]{120000,300000}){
            long last=-1;
            for(int cycle=0;cycle<100;cycle++){
                long ready=cycle*interval+(cycle%2==0?11545:10652);
                long wait=PollPolicy.locationWait(last,ready,interval),attempt=ready+wait;
                check(wait>=0&&wait<=893);check(PollPolicy.locationDue(last,attempt,interval));
                check(last<0||attempt-last>=interval);last=attempt;
            }
        }
        check(PollPolicy.locationWait(10000,10001,300000)==299999); // Manual request / process restart.
        check(PollPolicy.locationWait(10000,310000,300000)==0);
        check(PollPolicy.locationWait(10000,0,300000)==0); // Different elapsed clock after reboot.
        check(UploadFields.meter("0x8001","soc.soc",65));
        check(UploadFields.meter("0x8001","tpmsfl.p","2.5"));
        check(!UploadFields.meter("0x8002","soc.soc",65));
        check(!UploadFields.meter("0x8001","new_field",1));
        check(!UploadFields.meter("0x8001","soc.soc","free text"));
        check(!UploadFields.meter("0x8001","temperature",Double.NaN));
        check(PollPolicy.validFix(0,0,10,0));check(PollPolicy.validFix(12.25,-34.75,15,120000));
        check(!PollPolicy.validFix(12.25,-34.75,15,120001));check(!PollPolicy.validFix(91,0,10,0));
        check(!PollPolicy.validFix(0,181,10,0));check(!PollPolicy.validFix(0,0,-1,0));
        check(!PollPolicy.validFix(Double.NaN,0,10,0));check(!PollPolicy.validFix(0,0,Float.NaN,0));check(!PollPolicy.validFix(0,0,10,-1));
        check(ParkPolicy.fromManufacturer(new Integer[]{1,0})==4);
        check(ParkPolicy.fromManufacturer(new int[]{4,0})==8);
        check(ParkPolicy.fromManufacturer(new Integer[]{1,1})==-2);
        check(PollPolicy.locationWait(10000,10001,0)==0); // Parking fix starts now, not at the next regular GPS slot.
        for(Object bad:new Object[]{null,4,new Integer[]{1},new Integer[]{1,2},new Integer[]{0,0},new Integer[]{5,0},new String[]{"1","0"},new Object[]{1,null}})check(ParkPolicy.fromManufacturer(bad)==-1);
        ParkPolicy park=new ParkPolicy();
        check(!park.update(4)&&!park.pending()); // Initial P is not a transition.
        check(!park.update(8));check(park.update(4)&&park.pending());
        check(!park.update(4)&&park.pending());check(park.consume()&&!park.consume());
        check(!park.update(4));park.update(2);check(park.update(4));
        park.update(8);check(!park.pending()); // Do not send a delayed parked sample after leaving P.
        park.update(255);check(!park.update(4));park.reset();check(!park.pending());
        park.update(1);check(park.update(4));park.reset();check(!park.update(4));
        IgnitionGate gate=new IgnitionGate();check(!gate.allows());
        gate.update(4);check(gate.allows());gate.update(2);check(!gate.allows());gate.update(4);check(gate.allows());
        gate.sleep();check(!gate.allows());gate.update(4);check(!gate.allows());gate.wake();check(!gate.allows());
        gate.update(5);check(gate.allows());gate.invalidate();check(!gate.allows());gate.update(3);check(!gate.allows());
        check(PollPolicy.energyDelay(true,false,0,0)==10000); // Capture the baseline before the first regular snapshot.
        check(PollPolicy.energyDelay(false,false,1000,61000)==-1); // Do not add energy traffic while driving.
        check(PollPolicy.energyDelay(false,true,0,0)==60000);
        check(PollPolicy.energyDelay(false,true,1000,31000)==30000);
        check(PollPolicy.energyDelay(false,true,1000,62000)==1000); // Never schedule a catch-up burst.
        check(PollPolicy.powerRebindDelay(0)==1000&&PollPolicy.powerRebindDelay(1)==2000);
        check(PollPolicy.powerRebindDelay(2)==5000&&PollPolicy.powerRebindDelay(3)==15000);
        check(PollPolicy.powerRebindDelay(4)==30000&&PollPolicy.powerRebindDelay(99)==30000);
        System.out.println("Power gating, 1–5 minute bounds, energy baseline/parking rate, location rate, observer recovery and invalid/stale fix checks passed.");
    }
}
