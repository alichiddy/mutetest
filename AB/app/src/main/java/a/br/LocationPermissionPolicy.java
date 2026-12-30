package a.br;

/** Android 12+ approximate location is sufficient for a website geolocation grant. */
public final class LocationPermissionPolicy {
    private LocationPermissionPolicy() {}

    public static boolean hasLocationAccess(boolean coarseGranted, boolean fineGranted) {
        return coarseGranted || fineGranted;
    }
}
