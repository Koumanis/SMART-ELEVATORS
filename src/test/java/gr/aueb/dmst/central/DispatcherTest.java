package gr.aueb.dmst.central;

import gr.aueb.dmst.elevator.ElevatorModel;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DispatcherTest {

    @Test
    void throwsExceptionWhenNoElevatorsAvailable() {
        Dispatcher emptyDispatcher = new Dispatcher(Collections.emptyList());
        CallRequest call = new CallRequest(0, 5);

        assertThrows(IllegalStateException.class, () -> emptyDispatcher.assignElevator(call));
    }

    @Test
    void selectsNearestIdleElevator() {
        ElevatorModel e1 = new ElevatorModel("E1", 1);
        ElevatorModel e2 = new ElevatorModel("E2", 8);
        Dispatcher dispatcher = new Dispatcher(List.of(e1, e2));

        CallRequest call = new CallRequest(7, 9);
        ElevatorModel chosen = dispatcher.assignElevator(call);

        assertEquals("E2", chosen.getId());
    }

    @Test
    void prefersElevatorMovingOnTheWayOverCloserOppositeDirectionElevator() {
        // E1 είναι πιο κοντά στον όροφο 5 (απόσταση 1), αλλά κατεβαίνει (προς τα κάτω)
        ElevatorModel e1 = new ElevatorModel("E1", 6);
        e1.setMoving(true);
        e1.setDirection("DOWN");

        // E2 είναι στον όροφο 2 (απόσταση 3), αλλά ανεβαίνει και η κλήση είναι 5 -> 8 (προς τα πάνω)
        // Σκορ E1: 1 + 120 = 121 | Σκορ E2: 3 + 10 = 13
        ElevatorModel e2 = new ElevatorModel("E2", 2);
        e2.setMoving(true);
        e2.setDirection("UP");

        Dispatcher dispatcher = new Dispatcher(List.of(e1, e2));
        CallRequest call = new CallRequest(5, 8);

        ElevatorModel chosen = dispatcher.assignElevator(call);
        assertEquals("E2", chosen.getId());
    }

    @Test
    void prefersIdleElevatorWhenMovingElevatorHasLargePenalty() {
        // E1 ανεβαίνει από όροφο 2, αλλά η κλήση ζητάει κάθοδο από 6 προς 1 -> πέναλτι +120
        ElevatorModel e1 = new ElevatorModel("E1", 2);
        e1.setMoving(true);
        e1.setDirection("UP");

        // E2 είναι αδρανές (IDLE) στον όροφο 10 -> απόσταση 4, σκορ 4
        ElevatorModel e2 = new ElevatorModel("E2", 10);

        Dispatcher dispatcher = new Dispatcher(List.of(e1, e2));
        CallRequest call = new CallRequest(6, 1);

        ElevatorModel chosen = dispatcher.assignElevator(call);
        assertEquals("E2", chosen.getId());
    }
}
