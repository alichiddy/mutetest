package a.br;

import org.junit.Test;
import static org.junit.Assert.*;

public class SiteCookieDeletionPolicyTest {
    @Test public void preservesDomainAndPathForExactCookieDeletion() {
        assertEquals("sid=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/account; Domain=.example.com",
            SiteCookieDeletionPolicy.expiredCookieHeader("sid=abc; Domain=.example.com; Path=/account; SameSite=Lax"));
    }

    @Test public void preservesSecurityAndPartitionAttributes() {
        assertEquals("id=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/; Secure; HttpOnly; Partitioned",
            SiteCookieDeletionPolicy.expiredCookieHeader("id=abc; Path=/; Secure; HttpOnly; SameSite=None; Partitioned"));
    }

    @Test public void defaultsMissingPathToRoot() {
        assertEquals("token=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/",
            SiteCookieDeletionPolicy.expiredCookieHeader("token=value"));
    }

    @Test public void rejectsMalformedCookieRecords() {
        assertNull(SiteCookieDeletionPolicy.expiredCookieHeader(null));
        assertNull(SiteCookieDeletionPolicy.expiredCookieHeader("not-a-cookie"));
        assertNull(SiteCookieDeletionPolicy.expiredCookieHeader("=empty-name; Path=/"));
    }
}
