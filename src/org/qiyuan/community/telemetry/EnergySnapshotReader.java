package org.qiyuan.community.telemetry;

import android.car.Car;
import android.car.hardware.CarPropertyValue;
import android.car.hardware.property.CarPropertyManager;
import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Array;
import java.time.Instant;

/**
 * Short, property-only sample used to bound energy consumed while the car is parked.
 * It intentionally avoids the dashboard Binder subscription and does not expose rolling averages.
 */
final class EnergySnapshotReader {
    private static final int ENERGY_CONSUMPTION = 1092636672; // GET_VEH_EGY_CNSE_INFO
    private static final int FUEL_CONSUMPTION = 1093739520;   // GET_ENERGY_VEHICLE_FUEL_STATUS
    private static final int BCU_PARAMS = 1100154624;

    JSONObject read(Context context) throws Exception {
        long started = android.os.SystemClock.elapsedRealtime();
        JSONObject report = new JSONObject()
                .put("version", AppVersion.read(context))
                .put("captured_at", Instant.now().toString())
                .put("read_mode", "energy")
                .put("signals", new JSONArray());
        Car car = null;
        try {
            car = Car.createCar(context, null, 2500, (connected, ready) -> {});
            if (car == null || !car.isConnected()) {
                throw new IllegalStateException("Служба свойств автомобиля недоступна");
            }
            CarPropertyManager manager = (CarPropertyManager) car.getCarManager(Car.PROPERTY_SERVICE);
            JSONArray signals = report.getJSONArray("signals");
            boolean counterRead = addArray(manager, signals, ENERGY_CONSUMPTION,
                    "ID_ENERGY_VEHICLE_CNSE_STATUS");
            addArray(manager, signals, FUEL_CONSUMPTION, "ID_ENERGY_VEHICLE_FUEL_STATUS");
            if (!counterRead) {
                throw new IllegalStateException("Счётчик электроэнергии недоступен");
            }
            addBatteryTemperature(manager, signals);
            report.put("status", "complete");
        } finally {
            if (car != null) try {
                car.disconnect();
            } catch (Exception ignored) {
            }
            report.put("duration_ms", android.os.SystemClock.elapsedRealtime() - started);
        }
        return report;
    }

    private static void addBatteryTemperature(CarPropertyManager manager, JSONArray signals) {
        try {
            CarPropertyValue<?> property = manager.getProperty(BCU_PARAMS, 0);
            if (property == null || property.getStatus() != CarPropertyValue.STATUS_AVAILABLE) return;
            int mean = PollPolicy.batteryMeanCode(property.getValue());
            if (mean >= 0) signals.put(new JSONObject().put("source", "property")
                    .put("key", "ID_ENERGY_BCU_PARAMS_STATUS[16]").put("group", "energy")
                    .put("id", BCU_PARAMS).put("area", 0).put("status", "ok")
                    .put("timestamp_ns", property.getTimestamp()).put("value", mean));
        } catch (Exception | LinkageError ignored) {
        }
    }

    private static boolean addArray(CarPropertyManager manager, JSONArray signals, int id, String key) {
        try {
            CarPropertyValue<?> property = manager.getProperty(id, 0);
            if (property == null || property.getStatus() != CarPropertyValue.STATUS_AVAILABLE) return false;
            JSONArray values = numericArray(property.getValue());
            if (values == null) return false;
            // Preserve the trip counters at slots 0, 2 and 12, but apply the same privacy policy
            // as SnapshotReader to rolling averages at slots 8 through 10.
            for (int index = 8; index <= 10 && index < values.length(); index++) values.put(index, JSONObject.NULL);
            signals.put(new JSONObject()
                    .put("source", "property")
                    .put("key", key)
                    .put("group", "energy")
                    .put("id", id)
                    .put("area", 0)
                    .put("status", "ok")
                    .put("timestamp_ns", property.getTimestamp())
                    .put("value", values));
            return true;
        } catch (Exception | LinkageError ignored) {
            return false;
        }
    }

    private static JSONArray numericArray(Object value) throws Exception {
        if (value == null || !value.getClass().isArray()) return null;
        int size = Array.getLength(value);
        if (size < 3 || size > 128) return null;
        JSONArray result = new JSONArray();
        for (int index = 0; index < size; index++) {
            Object item = Array.get(value, index);
            if (item == null) {
                result.put(JSONObject.NULL);
            } else if (item instanceof Number && Double.isFinite(((Number) item).doubleValue())) {
                result.put(item);
            } else {
                return null;
            }
        }
        return result;
    }
}
