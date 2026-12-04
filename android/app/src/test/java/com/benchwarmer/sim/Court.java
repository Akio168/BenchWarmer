package com.benchwarmer.sim;

/**
 * Real-world sizes (metres) used by the shot simulator.
 *
 * Coordinates: the ORIGIN is the centre of the ring.
 *   x = across the court (sideline to sideline), y = away from the baseline towards the middle of
 *   the court, z = up, measured from the ring height (so the floor is at z = -3.05).
 */
final class Court {
    private Court() {
    }

    static final double G = 9.81;                         // gravity, m/s²
    static final double RIM_HEIGHT = 3.05;                // ring above the floor
    static final double RING_INNER_R = 0.2286;            // inner radius of the ring (inner diameter 45.7 cm)
    static final double TUBE_R = 0.0095;                  // thickness of the ring's steel tube
    static final double RING_R = RING_INNER_R + TUBE_R;   // radius of the tube's centre line
    static final double NET_LENGTH = 0.40;                // how far the net hangs below the ring
    static final double NET_BOTTOM_R = 0.14;              // the net narrows towards the bottom
    static final double BALL_R = 0.12;                    // size-7 basketball
    static final double BOARD_Y = -(0.15 + RING_INNER_R); // backboard face (ring edge is 15 cm from it)
    static final double BOARD_HALF_WIDTH = 0.90;          // 1.80 m wide
    static final double BOARD_BOTTOM = 2.90 - RIM_HEIGHT; // lower edge of the board, relative to the ring
    static final double BOARD_TOP = 3.95 - RIM_HEIGHT;
    static final double FLOOR = -RIM_HEIGHT;
    static final double SHOOTER_RADIUS = 0.30;            // the shooter's body as an upright cylinder
    static final double SHOOTER_TOP = 1.95 - RIM_HEIGHT;
    static final double DRAG = 0.0206;                    // air drag of a basketball: a = -DRAG·|v|·v (1/m)
}
