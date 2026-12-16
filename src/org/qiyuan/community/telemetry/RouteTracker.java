package org.qiyuan.community.telemetry;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Criteria;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONObject;

import java.time.Instant;
import java.util.function.Consumer;

/** Collects compact GPS-only route points while the vehicle is moving. */
final class RouteTracker {
    private static final long MIN_INTERVAL_MS = 10_000L;
    private static final float MIN_DISTANCE_METERS = 5f;
    private static final double MAX_ACCURACY_METERS = 30.0;

    private final Context context;
    private final Handler main;
    private final Consumer<JSONObject> callback;
    private LocationManager manager;
    private String provider;
    private Location previous;
    private long previousTime;
    private boolean running;

    RouteTracker(Context context, Handler main, Consumer<JSONObject> callback) {
        this.context = context.getApplicationContext();
        this.main = main;
        this.callback = callback;
    }

    void start() {
        if (running) return;
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
                && context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) return;
        try {
            manager = context.getSystemService(LocationManager.class);
            if (manager == null || !manager.isLocationEnabled()) return;
            Criteria criteria = new Criteria();
            criteria.setAccuracy(Criteria.ACCURACY_FINE);
            String selectedProvider = manager.getBestProvider(criteria, true);
            if (selectedProvider == null) return;
            manager.requestLocationUpdates(selectedProvider, MIN_INTERVAL_MS, MIN_DISTANCE_METERS,
                    listener, main.getLooper());
            provider = selectedProvider;
            running = true;
            acceptLastKnown(false);
        } catch (SecurityException | IllegalArgumentException ignored) {
            running = false;
        }
    }

    void finish() {
        acceptLastKnown(true);
    }

    void stop() {
        if (manager != null) {
            try {
                manager.removeUpdates(listener);
            } catch (SecurityException ignored) {
            }
        }
        running = false;
        provider = null;
        previous = null;
        previousTime = 0;
    }

    private void acceptLastKnown(boolean terminal) {
        if (!running || manager == null || provider == null) return;
        try {
            accept(manager.getLastKnownLocation(provider), terminal);
        } catch (SecurityException | IllegalArgumentException ignored) {
        }
    }

    private final LocationListener listener = new LocationListener() {
        @Override public void onLocationChanged(Location location) {
            accept(location, false);
        }

        @Override public void onProviderEnabled(String provider) {}

        @Override public void onProviderDisabled(String provider) {}

        @Override public void onStatusChanged(String provider, int status, android.os.Bundle extras) {}
    };

    private void accept(Location location, boolean terminal) {
        if (!running || location == null || !location.hasAccuracy()
                || location.isFromMockProvider()
                || !Double.isFinite(location.getLatitude())
                || !Double.isFinite(location.getLongitude())
                || location.getLatitude() < -90 || location.getLatitude() > 90
                || location.getLongitude() < -180 || location.getLongitude() > 180
                || !Float.isFinite(location.getAccuracy())
                || location.getAccuracy() <= 0
                || location.getAccuracy() > MAX_ACCURACY_METERS) return;

        long age = SystemClock.elapsedRealtime() - location.getElapsedRealtimeNanos() / 1_000_000L;
        if (!PollPolicy.validFix(location.getLatitude(), location.getLongitude(),
                location.getAccuracy(), age)) return;
        long capturedAt = PollPolicy.fixTime(location.getTime(), System.currentTimeMillis(), age);
        if (previous != null) {
            long elapsed = capturedAt - previousTime;
            if (elapsed <= 0) return;
            float distance = previous.distanceTo(location);
            double maxSpeed = location.hasSpeed() ? location.getSpeed() : 70.0;
            double plausibleDistance = Math.max(80.0, maxSpeed * (elapsed / 1000.0) * 2.5 + 50.0);
            if (distance > plausibleDistance) return;
            if (!terminal && distance < 8.0f && elapsed < 20_000L) return;
        }

        Double speedKmh = location.hasSpeed()
                ? (double) location.getSpeed() * 3.6
                : null;
        if (speedKmh != null && (!Double.isFinite(speedKmh) || speedKmh < 0 || speedKmh > 250)) return;
        try {
            JSONObject point = new JSONObject()
                    .put("captured_at", Instant.ofEpochMilli(capturedAt).toString())
                    .put("latitude", location.getLatitude())
                    .put("longitude", location.getLongitude())
                    .put("accuracy_m", location.getAccuracy())
                    .put("speed_kmh", speedKmh == null ? JSONObject.NULL : speedKmh);
            callback.accept(point);
            previous = new Location(location);
            previousTime = capturedAt;
        } catch (Exception ignored) {
        }
    }
}
