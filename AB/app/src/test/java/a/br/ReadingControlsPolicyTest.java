package a.br;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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

    @Test public void customSpeedRangeUsesTheWholeSlider() {
        assertEquals(2.0f, ReadingControlsPolicy.speedForProgress(0, 2.0f, 4.0f), 0.0001f);
        assertEquals(3.0f, ReadingControlsPolicy.speedForProgress(50, 2.0f, 4.0f), 0.0001f);
        assertEquals(4.0f, ReadingControlsPolicy.speedForProgress(100, 2.0f, 4.0f), 0.0001f);
        assertEquals(50, ReadingControlsPolicy.progressForSpeed(3.0f, 2.0f, 4.0f));
        assertEquals(2.0f, ReadingControlsPolicy.sanitizeSpeed(1.0f, 2.0f, 4.0f), 0.0001f);
        assertEquals(4.0f, ReadingControlsPolicy.sanitizeSpeed(10.0f, 2.0f, 4.0f), 0.0001f);
    }

    @Test public void speedRangeValidationRejectsInvalidInput() {
        assertTrue(ReadingControlsPolicy.isValidSpeedRange(0.5f, 1.5f));
        assertFalse(ReadingControlsPolicy.isValidSpeedRange(1.0f, 1.0f));
        assertFalse(ReadingControlsPolicy.isValidSpeedRange(2.0f, 1.0f));
        assertFalse(ReadingControlsPolicy.isValidSpeedValue(Float.NaN));
        assertFalse(ReadingControlsPolicy.isValidSpeedValue(-0.1f));
        assertFalse(ReadingControlsPolicy.isValidSpeedValue(101.0f));
    }

    @Test public void widthAndLayoutSettingsAreBounded() {
        assertEquals(80, ReadingControlsPolicy.sanitizeWidth(1));
        assertEquals(600, ReadingControlsPolicy.sanitizeWidth(1000));
        assertEquals(268, ReadingControlsPolicy.minimumWidthDp(ReadingControlsPolicy.SLIDER_INLINE, 5));
        assertEquals(124, ReadingControlsPolicy.minimumWidthDp(ReadingControlsPolicy.SLIDER_TOP, 1));
        assertEquals(152, ReadingControlsPolicy.minimumWidthDp(ReadingControlsPolicy.SLIDER_BOTTOM, 5));
        assertEquals(1, ReadingControlsPolicy.sanitizeButtonsPerRow(0));
        assertEquals(4, ReadingControlsPolicy.sanitizeButtonsPerRow(9));
        assertEquals(ReadingControlsPolicy.SLIDER_INLINE, ReadingControlsPolicy.sanitizeSliderPosition(99));
    }

    @Test public void settingsRemainsInSliderRowWhenOptionalButtonsAreHidden() {
        assertEquals(124, ReadingControlsPolicy.minimumWidthDp(ReadingControlsPolicy.SLIDER_INLINE, 1, 0));
        assertEquals(124, ReadingControlsPolicy.minimumWidthDp(ReadingControlsPolicy.SLIDER_TOP, 1, 0));
        assertEquals(124, ReadingControlsPolicy.minimumWidthDp(ReadingControlsPolicy.SLIDER_BOTTOM, 4, 0));
    }

    @Test public void optionalButtonMaskIsBoundedAndAffectsMinimumWidth() {
        int screenOnly = ReadingControlsPolicy.BUTTON_SCREEN;
        assertEquals(160, ReadingControlsPolicy.minimumWidthDp(ReadingControlsPolicy.SLIDER_INLINE, 1, screenOnly));
        assertEquals(124, ReadingControlsPolicy.minimumWidthDp(ReadingControlsPolicy.SLIDER_TOP, 1, screenOnly));
        assertEquals(152, ReadingControlsPolicy.minimumWidthDp(ReadingControlsPolicy.SLIDER_BOTTOM, 4, ReadingControlsPolicy.DEFAULT_BUTTON_MASK));
        assertEquals(0, ReadingControlsPolicy.sanitizeButtonMask(0x10));
        assertEquals(ReadingControlsPolicy.DEFAULT_BUTTON_MASK, ReadingControlsPolicy.sanitizeButtonMask(-1));
        assertEquals(4, Integer.bitCount(ReadingControlsPolicy.DEFAULT_BUTTON_MASK));
    }

    @Test public void opacityIsAlwaysUsable() {
        assertEquals(0, ReadingControlsPolicy.sanitizeOpacity(-1));
        assertEquals(90, ReadingControlsPolicy.sanitizeOpacity(90));
        assertEquals(100, ReadingControlsPolicy.sanitizeOpacity(101));
    }
}
