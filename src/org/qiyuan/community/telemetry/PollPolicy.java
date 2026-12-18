package org.qiyuan.community.telemetry;

import java.util.Arrays;
import java.util.List;

/** Pure scheduling rules. No timers capable of waking the device. */
final class PollPolicy {
    static final boolean DEFAULT_AUTOSTART=true, DEFAULT_LOCATION=true;
    static final int DEFAULT_MINUTES=2;
    static final long MAX_FIX_AGE_MILLIS=120000L;

    static boolean requestInitialLocation(boolean enabled,boolean granted,boolean asked){
        return enabled&&!granted&&!asked;
    }
    private static final List<String> MANUAL_INSTRUMENTS = Arrays.asList(
            "gear.gear", "speed.speedval", "ADS_SBUNCountDown", "ADS_LatProhibitCountDown",
            "tpmsfl.t", "tpmsfr.t", "tpmsrl.t", "tpmsrr.t",
            "VMCActrDisLeftSec", "ads_nidoutdis", "c2_timeout_sts", "key_untected_pop",
            "limitspeed", "FunSafe_Led_NID", "FunSafe_Led_ACC", "FunSafe_Led_IACC",
            "pwrmode", "drvmode", "veh_pwr_cnse", "condition");
    private static final List<String> MANUAL_INDICATORS = Arrays.asList(
            "led.lowbeam", "led.rfog", "led.ffog", "led.autolight_green",
            "led.autolight_white", "led.creepsts_w", "led.creepsts_g", "led.posi", "led.self_check_sts",
            "led.front_seatbelt_flash_sts", "led.rear_seatbelt_flash_sts", "led.abs_flash_sts",
            "led.epbfail_flash_sts", "led.hdcg_flash_sts", "led.esp_flash_sts",
            "led.airbag_flash_sts", "led.epbfun_flash_sts", "led.autoholdg", "led.espoff",
            "led.chrgcont", "led.charge", "led.discharge", "led.batheat", "led.fcoll", "led.hdcy");
    private static final List<String> MANUAL_BODY = Arrays.asList(
            "color.lf", "color.lr", "color.rf", "color.rr", "color.hood", "color.trunk",
            "door.lf", "door.lr", "door.rf", "door.rr", "door.hood", "door.trunk",
            "door.trunkGlass", "door.tailgate_ntf", "door.config", "door.charge_port_cover");
    private static final List<String> MANUAL_SCREEN = Arrays.asList("display_num", "enable", "level", "err");
    private static final List<String> MANUAL_KEY_ITEMS = Arrays.asList(
            "item_0", "item_1", "item_2", "item_3", "item_4", "item_5", "item_6",
            "item_7", "item_8", "item_9", "item_10", "item_11", "item_12", "item_13");
    private static final List<String> MANUAL_ASSISTANCE = Arrays.asList(
            "TrafficSign.ProhibitionSign", "TrafficSign.WarningSign", "TrafficSign.MandatorySign",
            "ACC_SetSpeed", "ACC_TimeGapSet", "ADS_PathShow_Status", "CrpTargetSpd",
            "C2_AutoTurnView", "ADS_OADirection", "ADS_OALatDistance", "ADS_OALngDistance",
            "ACC_Led", "IACC_Led", "NID_Led", "NID_Status", "AD_APASysEnaSta",
            "ADS_ToTargetLatDistance", "ACC_VehicleStartRemindSts", "AD_TrafficLightStartRemind",
            "AD_ACCMode", "AD_IACCHWAMode", "LAS_OverspeedVisualWarning",
            "LAS_TSRHostSpdLimit", "ADS_SpdLimitedStatus", "LCDAR_BSD_LCAAlert",
            "LCDAR_Left_BSD_LCAAlert", "ACC_ADCNotice", "AD_LngTakeOverReq",
            "AD_LatTakeoverReq", "AD_RunRedLightWarning",
            "AD_FCWLatentWarning", "AD_FCWActive", "AD_FCTALeftAlert", "AD_FCTARightAlert",
            "AD_RCTALeftAlert", "AD_RCTARightAlert", "AD_ELKLeftInterventionMode",
            "AD_ELKRightInterventionMode", "AD_DOWLeftAlert", "AD_DOWRightAlert", "AD_RCWAlert",
            "AD_SEAleftAlert", "AD_SEARightAlert", "AD_REWAlert", "AD_REBActive",
            "AD_AEBActive", "AD_FCTBActive", "AD_RCTBActive", "ADS_OAStatus");

    // EnergyRecycleModel reads the BCU estimate only in PTLAMP states 2 and 3.
    static boolean timedCharge(Object status) {
        return Integer.valueOf(2).equals(status) || Integer.valueOf(3).equals(status);
    }
    // The BCU reports maximum, minimum and mean cell temperatures with a +40 offset.
    // Reject empty packets, unavailable codes and inconsistent temperatures.
    static int batteryMeanCode(Object packet) {
        if (!(packet instanceof int[] || packet instanceof Integer[]) ||
                java.lang.reflect.Array.getLength(packet) <= 20) return -1;
        Object high=java.lang.reflect.Array.get(packet,14);
        Object low=java.lang.reflect.Array.get(packet,15);
        Object mean=java.lang.reflect.Array.get(packet,16);
        if (!(high instanceof Integer) || !(low instanceof Integer) || !(mean instanceof Integer)) return -1;
        int maximum=(Integer)high, minimum=(Integer)low, average=(Integer)mean;
        if (maximum<=0 || maximum>125 || minimum<0 || average<minimum || average>maximum) return -1;
        return average;
    }
    static int remainingMinutes(Object packet) {
        if (!(packet instanceof int[] || packet instanceof Integer[]) ||
                java.lang.reflect.Array.getLength(packet) <= 5) return -1;
        Object value = java.lang.reflect.Array.get(packet, 5);
        // 8191 is the OEM unavailable sentinel. Never display zero as completion.
        return value instanceof Integer && (int)value > 0 && (int)value < 8191 ? (int)value : -1;
    }
    static boolean omitHoldActivity(boolean automatic, String key, int area) {
        return automatic && area == 0 && "ID_DRIVE_AUTO_HOLD_STATE".equals(key);
    }

    static boolean omitRollingAverages(boolean automatic, String key, int area) {
        return automatic && area == 0 && ("ID_ENERGY_VEHICLE_FUEL_STATUS".equals(key)
                || "ID_ENERGY_VEHICLE_CNSE_STATUS".equals(key));
    }

    static boolean skipMeterField(boolean automatic, String topic, String key, Object value) {
        if (!automatic) return false;
        if (topic == null || key == null) return false;
        switch (topic) {
            case "0x8001":
                if ("fatel_fault_msg".equals(key)) {
                    return value instanceof String && ((String) value).trim().isEmpty();
                }
                return MANUAL_INSTRUMENTS.contains(key);
            case "0x8002":
                return MANUAL_INDICATORS.contains(key) || turnIndicator(key);
            case "0x8003":
                return MANUAL_BODY.contains(key);
            case "0x8004":
                return MANUAL_SCREEN.contains(key);
            case "0x800d":
                return MANUAL_KEY_ITEMS.contains(key);
            case "0x8006":
                return "speed.speedval".equals(key);
            case "0x8008":
                return turnIndicator(key);
            case "0x801a":
                return "led.seatbelt_status".equals(key) || "led.esp".equals(key) || "led.hdcg".equals(key);
            case "0x8009":
                return MANUAL_ASSISTANCE.contains(key);
            default:
                return false;
        }
    }
    private static boolean turnIndicator(String key) {
        return "led.turnleft".equals(key) || "led.turnright".equals(key);
    }
    static int minutes(int value){return Math.max(1,Math.min(5,value));}
    static boolean ignitionOn(int state){return state==4||state==5;}
    static long delay(int minutes,long started,long now){return Math.max(1000,minutes(minutes)*60000L-Math.max(0,now-started));}
    // A short baseline bounds the first minutes after ignition. Later samples run only while Park is confirmed.
    static long energyDelay(boolean baseline,boolean parked,long last,long now){
        if(baseline)return 10000L;
        if(!parked)return -1L;
        return last<=0?60000L:Math.max(1000L,60000L-Math.max(0L,now-last));
    }
    static long powerRebindDelay(int failures){
        return failures<=0?1000L:failures==1?2000L:failures==2?5000L:failures==3?15000L:30000L;
    }
    static long locationWait(long last,long now,long interval){return last<0||now<last?0:Math.max(0,interval-(now-last));}
    static long locationInterval(int minutes,boolean parked){
        return parked?0:minutes(minutes)*60000L;
    }
    // GPS wall time can run ahead of Android. Use the monotonic fix age if they disagree.
    static long fixTime(long providerTime,long wallTime,long ageMs){
        long estimated=wallTime-Math.max(0,ageMs);
        return providerTime<estimated-5000 || providerTime>estimated+5000 ? estimated : providerTime;
    }
    static boolean locationDue(long last,long now,long interval){return locationWait(last,now,interval)==0;}
    static boolean validFix(double lat,double lon,float accuracy,long age){return Double.isFinite(lat)&&Double.isFinite(lon)&&lat>=-90&&lat<=90&&lon>=-180&&lon<=180&&Float.isFinite(accuracy)&&accuracy>=0&&age>=0&&age<=MAX_FIX_AGE_MILLIS;}
}
