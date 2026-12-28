package mc.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The simulated aircraft: trim, turns, climbs and fuel. */
class FlightModelTest {

    private static FlightModel level(double speed) {
        FlightModel m = new FlightModel();
        m.altitude = 3000.0;
        m.speed = speed;
        double ratio = speed / FlightModel.REFERENCE_SPEED;
        m.throttle = FlightModel.DRAG * ratio * ratio / FlightModel.THRUST;
        m.throttleCommand = m.throttle;
        m.fuelLeft = 500.0;
        m.fuelRight = 500.0;
        return m;
    }

    private static void run(FlightModel m, double seconds) {
        for (long i = Math.round(seconds / FlightModel.DT); i > 0; i--) {
            m.step();
        }
    }

    @Test
    void trimmedFlightIsStraightAndLevel() {
        FlightModel m = level(120.0);
        run(m, 60.0);
        assertEquals(3000.0, m.altitude, 1e-9);
        assertEquals(120.0, m.speed, 1e-6);
        assertEquals(0.0, m.heading, 1e-12);
        assertEquals(7200.0, m.north, 1e-3);
        assertEquals(0.0, m.east, 1e-9);
    }

    @Test
    void bankGivesTheRateOfACoordinatedTurn() {
        FlightModel m = level(120.0);
        m.bankCommand = Math.toRadians(30.0);
        run(m, 20.0);
        assertEquals(Math.toRadians(30.0), m.bank, 1e-6);
        double before = m.heading;
        double speed = m.speed;
        m.step();
        double rate = (m.heading - before) / FlightModel.DT;
        assertEquals(FlightModel.G * Math.tan(m.bank) / speed, rate, 1e-4);
        assertTrue(m.east > 0.0, "a bank to the right turns toward east");
    }

    @Test
    void bankCommandIsLimited() {
        FlightModel m = level(120.0);
        m.bankCommand = Math.toRadians(80.0);
        run(m, 20.0);
        assertEquals(FlightModel.MAX_BANK, m.bank, 1e-6);
    }

    @Test
    void climbFollowsTheCommandAndCostsSpeed() {
        FlightModel m = level(120.0);
        m.climbCommand = 10.0;
        run(m, 30.0);
        assertEquals(10.0, m.climb, 1e-3);
        assertTrue(m.altitude > 3250.0 && m.altitude < 3300.0, "altitude " + m.altitude);
        assertTrue(m.speed < 120.0, "a climb without more thrust loses speed");
    }

    @Test
    void windMovesTheAircraftOverTheGround() {
        FlightModel m = level(120.0);
        m.windEast = 10.0;
        run(m, 10.0);
        assertEquals(1200.0, m.north, 1e-3);
        assertEquals(100.0, m.east, 1e-6);
    }

    @Test
    void fuelFlowsFromBothTanksAndThroughTheCrossfeed() {
        FlightModel m = level(120.0);
        double flow = m.fuelFlow();
        run(m, 100.0);
        assertEquals(500.0 - flow * 50.0, m.fuelLeft, 1e-6);
        assertEquals(m.fuelLeft, m.fuelRight, 1e-9);
        double left = m.fuelLeft;
        m.crossfeed = 1;
        run(m, 10.0);
        assertEquals(left - flow * 5.0 - FlightModel.CROSSFEED_FLOW * 10.0, m.fuelLeft, 1e-6);
        assertEquals(left - flow * 5.0 + FlightModel.CROSSFEED_FLOW * 10.0, m.fuelRight, 1e-6);
    }

    @Test
    void withoutFuelTheAircraftGlidesToTheGround() {
        FlightModel m = level(120.0);
        m.fuelLeft = 0.0;
        m.fuelRight = 0.0;
        m.climbCommand = 5.0;
        run(m, 30.0);
        assertEquals(FlightModel.GLIDE, m.climb, 1e-3);
        run(m, 600.0);
        assertTrue(m.crashed);
        assertEquals(0.0, m.height(), 1e-9);
    }
}
