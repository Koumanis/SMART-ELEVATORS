package gr.aueb.dmst.elevator;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ElevatorModelTest {

    @Test
    void defaultConstructorSetsIdAndFloorZeroWithIdleState() {
        ElevatorModel elevator = new ElevatorModel("E1");

        assertEquals("E1", elevator.getId());
        assertEquals(0, elevator.getCurrentFloor());
        assertEquals("IDLE", elevator.getDirection());
        assertFalse(elevator.areDoorsOpen());
        assertFalse(elevator.isMoving());
    }

    @Test
    void parameterizedConstructorSetsCustomInitialFloor() {
        ElevatorModel elevator = new ElevatorModel("E2", 5);

        assertEquals("E2", elevator.getId());
        assertEquals(5, elevator.getCurrentFloor());
        assertEquals("IDLE", elevator.getDirection());
        assertFalse(elevator.areDoorsOpen());
        assertFalse(elevator.isMoving());
    }

    @Test
    void settersUpdateStateFieldsCorrectly() {
        ElevatorModel elevator = new ElevatorModel("E3");

        // Έλεγχος κίνησης με κλειστές πόρτες
        elevator.setCurrentFloor(8);
        elevator.setDirection("UP");
        elevator.setMoving(true);

        assertEquals(8, elevator.getCurrentFloor());
        assertEquals("UP", elevator.getDirection());
        assertFalse(elevator.areDoorsOpen());
        assertTrue(elevator.isMoving());

        // Έλεγχος ανοίγματος θυρών αφού σταματήσει
        elevator.setMoving(false);
        elevator.setDoorsOpen(true);

        assertFalse(elevator.isMoving());
        assertEquals("IDLE", elevator.getDirection());
        assertTrue(elevator.areDoorsOpen());
    }

    @Test
    void processTripMovesElevatorAndResetsStateWhenFinished() throws InterruptedException {
        ElevatorModel elevator = new ElevatorModel("E4", 0);

        elevator.processTrip(0, 1);

        // Περιμένουμε λίγο να ξεκινήσει το background thread
        Thread.sleep(50);
        // 0 -> 0 (0ms) + 1000ms πόρτες + 0 -> 1 (45ms) + 1000ms πόρτες ≈ 2045ms
        Thread.sleep(2600);

        assertEquals(1, elevator.getCurrentFloor());
        assertEquals("IDLE", elevator.getDirection());
        assertFalse(elevator.areDoorsOpen());
        assertFalse(elevator.isMoving());
    }
}
