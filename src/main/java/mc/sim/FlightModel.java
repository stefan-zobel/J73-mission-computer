package mc.sim;

/**
 * The aircraft as a point mass. The flight control system reaches a commanded bank angle and a
 * commanded rate of climb with first-order lags; the engine follows the thrust lever likewise.
 * Turns are coordinated, the wind is constant, and fuel flows from two tanks.
 *
 * <p>All quantities are in SI units and radians; the heading is measured from north toward east.
 * The model computes with {@code double} and {@link StrictMath} only, so a flight is the same on
 * every platform.
 */
final class FlightModel {

    /** The length of a frame in seconds. */
    static final double DT = 0.02;
    static final double G = 9.80665;

    static final double MAX_BANK = Math.toRadians(45.0);
    static final double MAX_ROLL_RATE = Math.toRadians(30.0);
    static final double TAU_BANK = 0.6;
    static final double MAX_CLIMB = 25.0;
    static final double MAX_SINK = 25.0;
    static final double TAU_CLIMB = 1.5;
    static final double TAU_THROTTLE = 2.0;
    /** The acceleration of full thrust, and of the drag at the reference speed. */
    static final double THRUST = 6.0;
    static final double DRAG = 6.0;
    static final double REFERENCE_SPEED = 250.0;
    static final double MIN_SPEED = 50.0;
    /** The rate of sink without thrust. */
    static final double GLIDE = -8.0;
    static final double IDLE_FLOW = 0.05;
    static final double THRUST_FLOW = 0.45;
    static final double CROSSFEED_FLOW = 1.0;

    double north;
    double east;
    double altitude;
    double speed;
    double heading;
    double bank;
    double climb;
    double throttle;
    double fuelLeft;
    double fuelRight;
    double windNorth;
    double windEast;
    double leakLeft;
    double leakRight;

    /** The commands of the flight control system. */
    double bankCommand;
    double climbCommand;
    double throttleCommand;
    /** 0 off, 1 from the left tank to the right, 2 from the right tank to the left. */
    int crossfeed;

    boolean crashed;

    /** The elevation of the terrain in meters. */
    static double terrain(double north, double east) {
        return 200.0 + 150.0 * StrictMath.sin(north / 3000.0) * StrictMath.cos(east / 4000.0);
    }

    double pitch() {
        return StrictMath.asin(Math.max(-1.0, Math.min(1.0, climb / speed)));
    }

    double groundNorth() {
        return horizontal() * StrictMath.cos(heading) + windNorth;
    }

    double groundEast() {
        return horizontal() * StrictMath.sin(heading) + windEast;
    }

    double fuelFlow() {
        return fuelLeft + fuelRight > 0.0 ? IDLE_FLOW + THRUST_FLOW * throttle : 0.0;
    }

    double height() {
        return altitude - terrain(north, east);
    }

    private double horizontal() {
        return Math.sqrt(Math.max(0.0, speed * speed - climb * climb));
    }

    /** Advances the aircraft by one frame. */
    void step() {
        if (crashed) {
            return;
        }
        boolean power = fuelLeft + fuelRight > 0.0;
        double target = limit(bankCommand, -MAX_BANK, MAX_BANK);
        bank += limit((target - bank) / TAU_BANK, -MAX_ROLL_RATE, MAX_ROLL_RATE) * DT;
        heading = wrap(heading + G * StrictMath.tan(bank) / speed * DT);
        double rate = power ? limit(climbCommand, -MAX_SINK, MAX_CLIMB) : GLIDE;
        climb += (rate - climb) / TAU_CLIMB * DT;
        throttle += (limit(throttleCommand, 0.0, 1.0) - throttle) / TAU_THROTTLE * DT;
        double thrust = power ? THRUST * throttle : 0.0;
        double ratio = speed / REFERENCE_SPEED;
        speed = Math.max(MIN_SPEED, speed + (thrust - DRAG * ratio * ratio - G * climb / speed) * DT);
        north += groundNorth() * DT;
        east += groundEast() * DT;
        altitude += climb * DT;
        if (altitude <= terrain(north, east)) {
            altitude = terrain(north, east);
            crashed = true;
        }
        burn();
    }

    private void burn() {
        double flow = fuelFlow() * DT;
        if (fuelLeft > 0.0 && fuelRight > 0.0) {
            fuelLeft -= flow / 2;
            fuelRight -= flow / 2;
        } else if (fuelLeft > 0.0) {
            fuelLeft -= flow;
        } else {
            fuelRight -= flow;
        }
        fuelLeft -= leakLeft * DT;
        fuelRight -= leakRight * DT;
        double moved = CROSSFEED_FLOW * DT;
        if (crossfeed == 1 && fuelLeft > moved) {
            fuelLeft -= moved;
            fuelRight += moved;
        } else if (crossfeed == 2 && fuelRight > moved) {
            fuelRight -= moved;
            fuelLeft += moved;
        }
        fuelLeft = Math.max(0.0, fuelLeft);
        fuelRight = Math.max(0.0, fuelRight);
    }

    static double limit(double value, double low, double high) {
        return Math.max(low, Math.min(high, value));
    }

    /** An angle brought into the range from -pi up to pi. */
    static double wrap(double angle) {
        double turns = Math.floor((angle + Math.PI) / (2 * Math.PI));
        return angle - turns * 2 * Math.PI;
    }
}
