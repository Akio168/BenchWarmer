package com.benchwarmer.camera;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.util.Log;

import com.benchwarmer.tracking.ShakeDetector;

/**
 * Listens to the phone's gyroscope and tells whether the camera is moving too much to count shots.
 *
 * A "SensorEventListener" is Android's callback interface for sensors: after start(), Android calls
 * onSensorChanged() with every new gyroscope reading (here ~50 times per second). The actual
 * decision logic lives in the plain-Java {@link ShakeDetector} so it can be unit-tested.
 *
 * Call start() in the Activity's onResume() and stop() in onPause(), so the sensor doesn't drain
 * the battery while the app is in the background.
 */
public final class MotionMonitor implements SensorEventListener {

    private static final String TAG = "MotionMonitor";

    private final SensorManager sensorManager;
    private final Sensor gyroscope;                  // null if the phone has none
    private final ShakeDetector shake = new ShakeDetector();
    private volatile boolean moving = false;         // read from the camera thread → volatile

    public MotionMonitor(Context context) {
        sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        gyroscope = sensorManager == null ? null : sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if (gyroscope == null) Log.w(TAG, "No gyroscope: camera-movement warning disabled");
    }

    public void start() {
        if (gyroscope != null) {
            sensorManager.registerListener(this, gyroscope, SensorManager.SENSOR_DELAY_GAME);
        }
    }

    public void stop() {
        if (gyroscope != null) sensorManager.unregisterListener(this);
        moving = false;
    }

    /** True while the phone is moving too much (safe to call from any thread). */
    public boolean isMoving() {
        return moving;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        // event.timestamp is in nanoseconds; values[0..2] are rotation rates around x, y, z (rad/s).
        moving = shake.update(event.timestamp / 1e9, event.values[0], event.values[1], event.values[2]);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // Not needed.
    }
}
