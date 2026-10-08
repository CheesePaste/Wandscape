package com.wsteam.wandscape.content.tourist.internal;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SleepTimeAdvanceTest {
    @Test void noSleepDoesNotAdvanceTourists() {
        assertEquals(0, new SleepTimeAdvance().consume(24000));
    }

    @Test void sleepConsumesTheActualClockJumpOnce() {
        SleepTimeAdvance advance = new SleepTimeAdvance();
        advance.capture(14001); // The server clock already advanced before the sleep event.
        assertEquals(9999, advance.consume(24000));
        assertEquals(0, advance.consume(24001));
    }

    @Test void cancelledSleepDoesNotFastForward() {
        SleepTimeAdvance advance = new SleepTimeAdvance();
        advance.capture(14001);
        assertEquals(0, advance.consume(14001));
        assertEquals(0, advance.consume(24000));
    }

    @Test void modifiedWakeTimeUsesAppliedResult() {
        SleepTimeAdvance advance = new SleepTimeAdvance();
        advance.capture(14001);
        assertEquals(4499, advance.consume(18500));
    }

    @Test void backwardAdjustmentDoesNotReverseTouristEconomy() {
        SleepTimeAdvance advance = new SleepTimeAdvance();
        advance.capture(14001);
        assertEquals(0, advance.consume(13000));
        advance.capture(13000);
        assertEquals(11000, advance.consume(24000));
    }

    @Test void repeatedEventKeepsFirstClockAndNegativeTimesRemainValid() {
        SleepTimeAdvance advance = new SleepTimeAdvance();
        advance.capture(-1000);
        advance.capture(-500);
        assertEquals(1500, advance.consume(500));
    }
}
