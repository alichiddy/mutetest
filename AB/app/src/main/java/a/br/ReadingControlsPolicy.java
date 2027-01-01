package a.br;

/** Pure Java state rules for the reading controls. */
final class ReadingControlsPolicy {
    static final int SPEED_MAX = 100;
    static final float MIN_SPEED = 0.5f;
    static final float MAX_SPEED = 1.5f;
    static final float DEFAULT_SPEED = MAX_SPEED;
    static final int DEFAULT_OPACITY = 90;

    private ReadingControlsPolicy() {}

    /** Maps the entire seek bar to the range formerly available in its first 10%. */
    static float speedForProgress(int progress) {
        int value = Math.max(0, Math.min(SPEED_MAX, progress));
        return MIN_SPEED + (MAX_SPEED - MIN_SPEED) * value / SPEED_MAX;
    }

    static int progressForSpeed(float speed) {
        float safeSpeed = sanitizeSpeed(speed);
        return Math.round((safeSpeed - MIN_SPEED) * SPEED_MAX / (MAX_SPEED - MIN_SPEED));
    }

    /** Old saved values above the reading-safe range are clamped rather than kept hidden. */
    static float sanitizeSpeed(float speed) {
        if (Float.isNaN(speed) || Float.isInfinite(speed)) return DEFAULT_SPEED;
        return Math.max(MIN_SPEED, Math.min(MAX_SPEED, speed));
    }

    static int sanitizeOpacity(int opacity) {
        return Math.max(0, Math.min(100, opacity));
    }
}
