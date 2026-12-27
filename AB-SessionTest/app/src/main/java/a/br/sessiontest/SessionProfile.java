package a.br.sessiontest;

import java.util.UUID;

public final class SessionProfile {
    private SessionProfile() {}

    public static String ensureStableId(String existingId) {
        if (existingId != null && !existingId.trim().isEmpty()) return existingId;
        return UUID.randomUUID().toString();
    }

    public static String effectiveContextId(boolean separateSession, String stableContextId) {
        if (!separateSession) return null;
        if (stableContextId == null || stableContextId.trim().isEmpty()) {
            throw new IllegalArgumentException("A Separate tab requires a stable profile ID");
        }
        return stableContextId;
    }
}
