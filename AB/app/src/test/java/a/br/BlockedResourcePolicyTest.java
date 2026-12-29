package a.br;

import org.junit.Test;
import static org.junit.Assert.*;

public class BlockedResourcePolicyTest {
    @Test public void fragmentsDoNotPreventResourceMatching() {
        assertEquals("https://cdn.example/ad.png?slot=1",
            BlockedResourcePolicy.canonicalize("https://cdn.example/ad.png?slot=1#preview"));
        assertEquals(BlockedResourcePolicy.canonicalize("https://cdn.example/ad.png#one"),
            BlockedResourcePolicy.canonicalize("https://cdn.example/ad.png#two"));
    }

    @Test public void hostCaseAndDefaultPortsAreCanonicalized() {
        assertEquals("https://cdn.example/ad.png",
            BlockedResourcePolicy.canonicalize("HTTPS://CDN.Example:443/ad.png"));
        assertEquals("http://cdn.example/ad.png",
            BlockedResourcePolicy.canonicalize("http://CDN.EXAMPLE:80/ad.png"));
    }

    @Test public void queryStringsRemainDistinct() {
        assertNotEquals(BlockedResourcePolicy.canonicalize("https://cdn.example/ad.png?a=1"),
            BlockedResourcePolicy.canonicalize("https://cdn.example/ad.png?a=2"));
    }

    @Test public void invalidAndNonHttpValuesAreHandledSafely() {
        assertEquals("", BlockedResourcePolicy.canonicalize(null));
        assertEquals("", BlockedResourcePolicy.canonicalize("   "));
        assertEquals("data:image/png;base64,abc",
            BlockedResourcePolicy.canonicalize("data:image/png;base64,abc"));
    }
}
