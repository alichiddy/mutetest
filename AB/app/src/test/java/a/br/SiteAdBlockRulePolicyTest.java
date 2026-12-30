package a.br;

import org.junit.Test;
import static org.junit.Assert.*;

public class SiteAdBlockRulePolicyTest {
    @Test public void scopesBlockRuleToCurrentSite() {
        assertEquals("||ads.example^$domain=shop.example.com",
            SiteAdBlockRulePolicy.compile("https://shop.example.com/path", "||ads.example^"));
    }

    @Test public void scopesExceptionAndKeepsExistingOptions() {
        assertEquals("@@||cdn.example^$script,domain=example.com",
            SiteAdBlockRulePolicy.compile("example.com", "@@||cdn.example^$script"));
    }

    @Test public void rejectsRulesThatCouldEscapeSiteScope() {
        assertNull(SiteAdBlockRulePolicy.compile("example.com", "||ads.example^$domain=other.com"));
        assertNull(SiteAdBlockRulePolicy.compile("example.com", "##.advert"));
        assertNull(SiteAdBlockRulePolicy.compile("example.com", "! comment"));
        assertNull(SiteAdBlockRulePolicy.compile("example.com", "||x^\n||y^"));
    }
}
