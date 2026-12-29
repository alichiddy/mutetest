package a.br;

/** Keeps an intentionally empty user subscription list empty across restarts. */
public final class SubscriptionDefaultsPolicy {
    private SubscriptionDefaultsPolicy() {}
    public static boolean shouldInstallDefaults(boolean initialized,int subscriptionCount) {
        return !initialized && subscriptionCount==0;
    }
}
