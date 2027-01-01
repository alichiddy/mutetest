package a.br;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ReadingControlsPolicyTest {
    @Test public void fullSliderCoversOnlyTheReadingSafeRange() {
        assertEquals(0.5f, ReadingControlsPolicy.speedForProgress(0), 0.0001f);
        assertEquals(1.0f, ReadingControlsPolicy.speedForProgress(50), 0.0001f);
        assertEquals(1.5f, ReadingControlsPolicy.speedForProgress(100), 0.0001f);
        assertEquals(0.5f, ReadingControlsPolicy.speedForProgress(-20), 0.0001f);
        assertEquals(1.5f, ReadingControlsPolicy.speedForProgress(200), 0.0001f);
    }

    @Test public void speedAndSliderPositionRoundTripWithinPrecision() {
        assertEquals(50, ReadingControlsPolicy.progressForSpeed(1.0f));
        assertEquals(100, ReadingControlsPolicy.progressForSpeed(10.5f));
        assertEquals(0, ReadingControlsPolicy.progressForSpeed(0.1f));
        assertEquals(1.5f, ReadingControlsPolicy.sanitizeSpeed(10.5f), 0.0001f);
        assertEquals(1.5f, ReadingControlsPolicy.sanitizeSpeed(Float.NaN), 0.0001f);
    }

    @Test public void opacityIsAlwaysUsable() {
        assertEquals(0, ReadingControlsPolicy.sanitizeOpacity(-1));
        assertEquals(90, ReadingControlsPolicy.sanitizeOpacity(90));
        assertEquals(100, ReadingControlsPolicy.sanitizeOpacity(101));
    }
}
