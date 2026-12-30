package a.br;

import org.junit.Test;
import static org.junit.Assert.*;

public class SiteAdBlockRulesPolicyTest {
    @Test public void wildcardMatchesAdsUrlPatterns() {
        assertTrue(SiteAdBlockRulesPolicy.matches("*://ads.example.com/*", "https://ads.example.com/banner.js"));
        assertTrue(SiteAdBlockRulesPolicy.matches("*doubleclick*", "https://secure.doubleclick.net/tag"));
    }

    @Test public void matchingIsCaseInsensitive() {
        assertTrue(SiteAdBlockRulesPolicy.matches("*://ADS.EXAMPLE.COM/*", "https://ads.example.com/ad.js"));
    }

    @Test public void exactPatternsAndMultipleWildcardsWork() {
        assertTrue(SiteAdBlockRulesPolicy.matches("https://cdn.example/ad.js", "https://cdn.example/ad.js"));
        assertTrue(SiteAdBlockRulesPolicy.matches("*://*.example.com/*/ad-*", "https://img.example.com/assets/ad-banner"));
    }

    @Test public void nonMatchingUrlsAreAllowed() {
        assertFalse(SiteAdBlockRulesPolicy.matches("*://ads.example.com/*", "https://content.example.com/article"));
        assertFalse(SiteAdBlockRulesPolicy.matches("*banner*", "https://cdn.example/logo.png"));
    }

    @Test public void invalidRulesAreRejected() {
        assertFalse(SiteAdBlockRulesPolicy.isValidPattern(""));
        assertFalse(SiteAdBlockRulesPolicy.isValidPattern(null));
        assertFalse(SiteAdBlockRulesPolicy.isValidPattern(new String(new char[513]).replace('\0','a')));
        assertFalse(SiteAdBlockRulesPolicy.isValidPattern("one\ntwo"));
    }

    @Test public void nullAndEmptyInputsNeverBlock() {
        assertFalse(SiteAdBlockRulesPolicy.matches(null, "https://ads.example.com/a.js"));
        assertFalse(SiteAdBlockRulesPolicy.matches("*ads*", null));
        assertFalse(SiteAdBlockRulesPolicy.matches("*ads*", ""));
    }
}
