package a.br;

import org.junit.Test;
import static org.junit.Assert.*;

public class SubscriptionDefaultsPolicyTest {
    @Test public void defaultsAreAddedOnlyOnFirstRunWithNoSavedSubscriptions() {
        assertTrue(SubscriptionDefaultsPolicy.shouldInstallDefaults(false,0));
        assertFalse(SubscriptionDefaultsPolicy.shouldInstallDefaults(true,0));
        assertFalse(SubscriptionDefaultsPolicy.shouldInstallDefaults(false,2));
    }
}
