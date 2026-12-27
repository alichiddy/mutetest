package a.br.geckopoc;

/** Separates a tab's durable profile identity from its currently selected session mode. */
public final class SessionProfile {
    private SessionProfile() {}

    public static String effectiveContextId(boolean separateSession, String stableContextId) {
        if (!separateSession) return null;
        if (stableContextId == null || stableContextId.trim().isEmpty()) {
            throw new IllegalArgumentException("A separate session requires a stable context ID");
        }
        return stableContextId;
    }
}
