package org.qiyuan.community.telemetry;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Unknown dashboard fields stay in the local manual view. */
final class UploadFields {
    private UploadFields() {}
    private static final Set<String> METRICS = fields(
        "soc.soc mileage.dtedisplay fuel_left_percent fuel_left_dte temperature " +
        "tpmsfl.p tpmsfr.p tpmsrl.p tpmsrr.p tpmsfl.w tpmsfr.w tpmsrl.w tpmsrr.w " +
        "warn.warningidx FunSafe_WarningIdx super_eco");
    private static final Set<String> INDICATORS = fields(
        "led.lowbeam led.highbeam led.ready led.brksyserr led.powertrain led.epsfailr " +
        "led.epsfaily led.bat12err led.psg_seat_belt_sts led.pwrlim led.ipuerr led.syserrr " +
        "led.syserry led.tpms led.pwrbaterr led.fcolloff led.coolant led.oilpressure led.mil led.emscoolant");
    private static final Set<String> BRAKES = fields(
        "led.epb led.absfail led.front_seatbelt led.rear_seatbelt led.airbag led.epbfail");

    private static Set<String> fields(String s) { return new HashSet<>(Arrays.asList(s.split(" "))); }
    static boolean numeric(Object v) {
        if (v instanceof Number) return Double.isFinite(((Number)v).doubleValue());
        return v instanceof String && ((String)v).length() <= 16 &&
                ((String)v).matches("-?[0-9]+(\\.[0-9]+)?");
    }
    static boolean virtual(String key, Object value) {
        return "vehicle.drive.averageTemperature".equals(key) && numeric(value);
    }
    static boolean meter(String topic, String key, Object value) {
        if (!numeric(value)) return false;
        if ("0x8001".equals(topic)) return METRICS.contains(key);
        if ("0x8002".equals(topic)) return INDICATORS.contains(key);
        return "0x801a".equals(topic) && BRAKES.contains(key);
    }
}
