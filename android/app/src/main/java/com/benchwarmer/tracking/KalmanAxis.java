package com.benchwarmer.tracking;

/**
 * A tiny Kalman filter for ONE axis (x or y) of the ball's position.
 *
 * What's a Kalman filter? It keeps a best guess of the ball's position, velocity and
 * acceleration, plus how unsure it is about each. Every frame it:
 *   1. predicts where the ball should be now (physics: position + velocity·dt + ½·accel·dt²),
 *   2. if the detector saw the ball, blends that measurement with the prediction, trusting
 *      whichever is less uncertain.
 * When the detector misses the ball for a few frames, step 1 alone keeps the track going.
 * Including acceleration matters because a ball in the air accelerates downward (gravity),
 * so its path is a curve, not a straight line.
 *
 * State = [position, velocity, acceleration]; we only ever measure position.
 * Units: pixels and seconds. Plain Java (no Android) → unit-testable.
 */
final class KalmanAxis {

    private double pos, vel, acc;
    private double[][] cov = new double[3][3];   // uncertainty ("covariance") of the state
    private final double jerkNoise;              // how quickly acceleration may change (q)
    private final double measNoise;              // measurement noise variance in px² (r)

    KalmanAxis(double firstPos, double jerkNoise, double measNoise,
               double initVelVar, double initAccVar) {
        this.pos = firstPos;
        this.jerkNoise = jerkNoise;
        this.measNoise = measNoise;
        cov[0][0] = measNoise;
        cov[1][1] = initVelVar;
        cov[2][2] = initAccVar;
    }

    /** Moves the state dt seconds forward using constant-acceleration physics. */
    void predict(double dt) {
        pos += vel * dt + 0.5 * acc * dt * dt;
        vel += acc * dt;

        double[][] f = {{1, dt, 0.5 * dt * dt}, {0, 1, dt}, {0, 0, 1}};
        cov = add(multiply(multiply(f, cov), transpose(f)), processNoise(dt));
    }

    /** Blends in a measured position z. */
    void update(double z) {
        double s = cov[0][0] + measNoise;                 // uncertainty of (z - predicted pos)
        double[] gain = {cov[0][0] / s, cov[1][0] / s, cov[2][0] / s};
        double innovation = z - pos;                      // how far off the prediction was
        pos += gain[0] * innovation;
        vel += gain[1] * innovation;
        acc += gain[2] * innovation;

        double[] row0 = cov[0].clone();                   // cov = (I - K·H)·cov, H = [1 0 0]
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                cov[i][j] -= gain[i] * row0[j];
            }
        }
    }

    double position() { return pos; }
    double velocity() { return vel; }
    double acceleration() { return acc; }
    /** Variance (uncertainty²) of the position estimate, px². */
    double positionVariance() { return cov[0][0]; }
    double measurementNoise() { return measNoise; }

    // Standard "white-noise jerk" process noise for a constant-acceleration model.
    private double[][] processNoise(double dt) {
        double dt2 = dt * dt, dt3 = dt2 * dt, dt4 = dt3 * dt, dt5 = dt4 * dt, q = jerkNoise;
        return new double[][]{
                {q * dt5 / 20, q * dt4 / 8, q * dt3 / 6},
                {q * dt4 / 8, q * dt3 / 3, q * dt2 / 2},
                {q * dt3 / 6, q * dt2 / 2, q * dt}};
    }

    private static double[][] multiply(double[][] a, double[][] b) {
        double[][] out = new double[3][3];
        for (int i = 0; i < 3; i++)
            for (int j = 0; j < 3; j++)
                for (int k = 0; k < 3; k++)
                    out[i][j] += a[i][k] * b[k][j];
        return out;
    }

    private static double[][] transpose(double[][] a) {
        double[][] out = new double[3][3];
        for (int i = 0; i < 3; i++)
            for (int j = 0; j < 3; j++)
                out[i][j] = a[j][i];
        return out;
    }

    private static double[][] add(double[][] a, double[][] b) {
        double[][] out = new double[3][3];
        for (int i = 0; i < 3; i++)
            for (int j = 0; j < 3; j++)
                out[i][j] = a[i][j] + b[i][j];
        return out;
    }
}
