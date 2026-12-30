package a.br;

import org.junit.Test;
import static org.junit.Assert.*;

public class LocationPermissionPolicyTest {
    @Test public void deniesWhenNeitherLocationPermissionIsGranted() {
        assertFalse(LocationPermissionPolicy.hasLocationAccess(false, false));
    }

    @Test public void acceptsApproximateLocation() {
        assertTrue(LocationPermissionPolicy.hasLocationAccess(true, false));
    }

    @Test public void acceptsPreciseLocation() {
        assertTrue(LocationPermissionPolicy.hasLocationAccess(false, true));
    }

    @Test public void acceptsBothLocationPermissions() {
        assertTrue(LocationPermissionPolicy.hasLocationAccess(true, true));
    }
}
