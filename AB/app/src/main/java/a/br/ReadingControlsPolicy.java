package a.br;

/** Pure Java state rules for the reading controls. */
final class ReadingControlsPolicy {
    static final int SPEED_MAX = 100;
    static final float MIN_SPEED = 0.5f;
    static final float MAX_SPEED = 1.5f;
    static final float DEFAULT_SPEED = MAX_SPEED;
    static final float MIN_ALLOWED_SPEED = 0f;
    static final float MAX_ALLOWED_SPEED = 100f;
    static final int DEFAULT_OPACITY = 90;
    static final int DEFAULT_WIDTH_DP = 320;
    static final int MIN_WIDTH_DP = 80;
    static final int MAX_WIDTH_DP = 600;
    static final int BUTTON_WIDTH_DP = 36;
    static final int MIN_SLIDER_WIDTH_DP = 80;
    static final int BAR_PADDING_DP = 8;
    static final int DEFAULT_BUTTONS_PER_ROW = 4;
    static final int MAX_BUTTONS_PER_ROW = 4;
    static final int DEFAULT_BUTTON_MASK = 0xF;
    static final int BUTTON_SCREEN = 1;
    static final int BUTTON_PLAY = 2;
    static final int BUTTON_DIRECTION = 4;
    static final int BUTTON_CLOSE = 8;
    static final int SLIDER_INLINE = 0;
    static final int SLIDER_TOP = 1;
    static final int SLIDER_BOTTOM = 2;

    private ReadingControlsPolicy() {}

    /** Maps the entire seek bar to the default reading-safe range. */
    static float speedForProgress(int progress) {
        return speedForProgress(progress, MIN_SPEED, MAX_SPEED);
    }

    /** Maps the entire seek bar to the user-selected speed range. */
    static float speedForProgress(int progress, float minSpeed, float maxSpeed) {
        float[] range = sanitizeSpeedRange(minSpeed, maxSpeed);
        int value = Math.max(0, Math.min(SPEED_MAX, progress));
        return range[0] + (range[1] - range[0]) * value / SPEED_MAX;
    }

    static int progressForSpeed(float speed) {
        return progressForSpeed(speed, MIN_SPEED, MAX_SPEED);
    }

    static int progressForSpeed(float speed, float minSpeed, float maxSpeed) {
        float[] range = sanitizeSpeedRange(minSpeed, maxSpeed);
        float safeSpeed = sanitizeSpeed(speed, range[0], range[1]);
        return Math.round((safeSpeed - range[0]) * SPEED_MAX / (range[1] - range[0]));
    }

    static float sanitizeSpeed(float speed) {
        return sanitizeSpeed(speed, MIN_SPEED, MAX_SPEED);
    }

    static float sanitizeSpeed(float speed, float minSpeed, float maxSpeed) {
        float[] range = sanitizeSpeedRange(minSpeed, maxSpeed);
        if (Float.isNaN(speed) || Float.isInfinite(speed)) {
            return Math.max(range[0], Math.min(range[1], DEFAULT_SPEED));
        }
        return Math.max(range[0], Math.min(range[1], speed));
    }

    static float[] sanitizeSpeedRange(float minSpeed, float maxSpeed) {
        if (!isValidSpeedRange(minSpeed, maxSpeed)) return new float[]{MIN_SPEED, MAX_SPEED};
        return new float[]{minSpeed, maxSpeed};
    }

    static boolean isValidSpeedValue(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value)
            && value >= MIN_ALLOWED_SPEED && value <= MAX_ALLOWED_SPEED;
    }

    static boolean isValidSpeedRange(float minSpeed, float maxSpeed) {
        return isValidSpeedValue(minSpeed) && isValidSpeedValue(maxSpeed) && maxSpeed > minSpeed;
    }

    static int sanitizeOpacity(int opacity) {
        return Math.max(0, Math.min(100, opacity));
    }

    static int sanitizeWidth(int width) {
        return Math.max(MIN_WIDTH_DP, Math.min(MAX_WIDTH_DP, width));
    }

    static int minimumWidthDp(int sliderPosition, int buttonsPerRow) {
        return minimumWidthDp(sliderPosition, buttonsPerRow, DEFAULT_BUTTON_MASK);
    }

    static int minimumWidthDp(int sliderPosition, int buttonsPerRow, int buttonMask) {
        int visibleButtons = Integer.bitCount(sanitizeButtonMask(buttonMask));
        if (sanitizeSliderPosition(sliderPosition) == SLIDER_INLINE) {
            return (visibleButtons + 1) * BUTTON_WIDTH_DP + MIN_SLIDER_WIDTH_DP + BAR_PADDING_DP;
        }
        int sliderRowMinimum = MIN_SLIDER_WIDTH_DP + BUTTON_WIDTH_DP + BAR_PADDING_DP;
        if (visibleButtons == 0) return sliderRowMinimum;
        int rowButtons = Math.min(sanitizeButtonsPerRow(buttonsPerRow), visibleButtons);
        return Math.max(sliderRowMinimum, rowButtons * BUTTON_WIDTH_DP + BAR_PADDING_DP);
    }

    static int sanitizeButtonMask(int buttonMask) {
        return buttonMask & DEFAULT_BUTTON_MASK;
    }

    static int sanitizeButtonsPerRow(int buttonsPerRow) {
        return Math.max(1, Math.min(MAX_BUTTONS_PER_ROW, buttonsPerRow));
    }

    static int sanitizeSliderPosition(int position) {
        return position >= SLIDER_INLINE && position <= SLIDER_BOTTOM ? position : SLIDER_INLINE;
    }
}
