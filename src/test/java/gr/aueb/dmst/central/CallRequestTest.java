package gr.aueb.dmst.central;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CallRequestTest {

    @Test
    void defaultConstructorInitializesFloorsToZero() {
        CallRequest request = new CallRequest();
        assertEquals(0, request.getSourceFloor());
        assertEquals(0, request.getDestinationFloor());
    }

    @Test
    void parameterizedConstructorSetsSourceAndDestinationFloors() {
        CallRequest request = new CallRequest(2, 7);
        assertEquals(2, request.getSourceFloor());
        assertEquals(7, request.getDestinationFloor());
    }

    @Test
    void settersUpdateFloorsCorrectly() {
        CallRequest request = new CallRequest();
        request.setSourceFloor(1);
        request.setDestinationFloor(5);

        assertEquals(1, request.getSourceFloor());
        assertEquals(5, request.getDestinationFloor());
    }

    @Test
    void supportsNegativeFloorsForBasement() {
        CallRequest request = new CallRequest(-2, 0);
        assertEquals(-2, request.getSourceFloor());
        assertEquals(0, request.getDestinationFloor());
    }
}
