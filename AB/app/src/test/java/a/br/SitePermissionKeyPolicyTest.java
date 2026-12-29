package a.br;

import org.junit.Test;
import static org.junit.Assert.*;

public class SitePermissionKeyPolicyTest {
    @Test public void resetMatchesAllScopesForTheExactOriginHost() {
        assertTrue(SitePermissionKeyPolicy.belongsToHost("all|https://example.com|camera", "example.com"));
        assertTrue(SitePermissionKeyPolicy.belongsToHost("tab:42|http://example.com|location", "example.com"));
        assertTrue(SitePermissionKeyPolicy.belongsToHost("tab:7|https://example.com:8443|microphone", "example.com"));
        assertTrue(SitePermissionKeyPolicy.belongsToHost("all|example.com|ssl-fingerprint", "example.com"));
    }

    @Test public void resetDoesNotMatchSubdomainsOrOtherHosts() {
        assertFalse(SitePermissionKeyPolicy.belongsToHost("all|https://shop.example.com|camera", "example.com"));
        assertFalse(SitePermissionKeyPolicy.belongsToHost("all|https://example.net|camera", "example.com"));
    }

    @Test public void malformedKeysAreIgnored() {
        assertFalse(SitePermissionKeyPolicy.belongsToHost(null, "example.com"));
        assertFalse(SitePermissionKeyPolicy.belongsToHost("camera|example.com", "example.com"));
        assertFalse(SitePermissionKeyPolicy.belongsToHost("all||camera", "example.com"));
    }
}
