package a.br;

import org.junit.Test;
import static org.junit.Assert.*;

public class WebsiteSettingsPolicyTest {
    @Test public void siteOverrideTakesPrecedenceAndCanBeRemoved() {
        WebsiteSettingsPolicy policy = new WebsiteSettingsPolicy();
        policy.setDefault(WebsiteSettingsPolicy.Key.JAVASCRIPT, "true");
        policy.setSite("https://example.com/path", WebsiteSettingsPolicy.Key.JAVASCRIPT, "false");
        assertEquals("false", policy.resolve("example.com", WebsiteSettingsPolicy.Key.JAVASCRIPT, "true"));
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.JAVASCRIPT, null);
        assertEquals("true", policy.resolve("https://example.com/other", WebsiteSettingsPolicy.Key.JAVASCRIPT, "false"));
    }

    @Test public void wifiOnlyImageRuleIsStoredPerSite() {
        WebsiteSettingsPolicy policy = new WebsiteSettingsPolicy();
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.IMAGES_WIFI_ONLY, "true");
        assertEquals("true", policy.resolve("example.com", WebsiteSettingsPolicy.Key.IMAGES_WIFI_ONLY, "false"));
        assertEquals("false", policy.resolve("shop.example.com", WebsiteSettingsPolicy.Key.IMAGES_WIFI_ONLY, "false"));
    }

    @Test public void backWithoutReloadingIsAnExplicitPerSiteOptIn() {
        WebsiteSettingsPolicy policy = new WebsiteSettingsPolicy();
        assertEquals("false", policy.resolve("example.com", WebsiteSettingsPolicy.Key.GO_BACK_WITHOUT_RELOADING, "false"));
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.GO_BACK_WITHOUT_RELOADING, "true");
        assertEquals("true", policy.resolve("example.com", WebsiteSettingsPolicy.Key.GO_BACK_WITHOUT_RELOADING, "false"));
        assertEquals("false", policy.resolve("shop.example.com", WebsiteSettingsPolicy.Key.GO_BACK_WITHOUT_RELOADING, "false"));
    }

    @Test public void mobileAndDesktopUserAgentsRemainIndependentPerSite() {
        WebsiteSettingsPolicy policy = new WebsiteSettingsPolicy();
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.USER_AGENT, "Mobile UA");
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.DESKTOP_USER_AGENT, "Desktop UA");
        assertEquals("Mobile UA", policy.resolve("example.com", WebsiteSettingsPolicy.Key.USER_AGENT, ""));
        assertEquals("Desktop UA", policy.resolve("example.com", WebsiteSettingsPolicy.Key.DESKTOP_USER_AGENT, ""));
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.DESKTOP_USER_AGENT, null);
        assertEquals("Mobile UA", policy.resolve("example.com", WebsiteSettingsPolicy.Key.USER_AGENT, ""));
        assertEquals("", policy.resolve("example.com", WebsiteSettingsPolicy.Key.DESKTOP_USER_AGENT, ""));
    }

    @Test public void siteRulesAreHostSpecificAndDoNotLeakToSubdomains() {
        WebsiteSettingsPolicy policy = new WebsiteSettingsPolicy();
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.DESKTOP_SITE, "true");
        assertEquals("true", policy.resolve("example.com", WebsiteSettingsPolicy.Key.DESKTOP_SITE, "false"));
        assertEquals("false", policy.resolve("shop.example.com", WebsiteSettingsPolicy.Key.DESKTOP_SITE, "false"));
    }

    @Test public void normalizationIgnoresSchemePathCaseAndTrailingDot() {
        assertEquals("example.com", WebsiteSettingsPolicy.normalizeHost("HTTPS://Example.COM./page?q=1"));
    }

    @Test public void malformedHostsAreRejectedWithoutCreatingRules() {
        WebsiteSettingsPolicy policy = new WebsiteSettingsPolicy();
        try {
            policy.setSite("not a valid host", WebsiteSettingsPolicy.Key.IMAGES, "false");
            fail("Expected invalid host rejection");
        } catch (IllegalArgumentException expected) {
            assertTrue(policy.siteRules("example.com").isEmpty());
        }
    }

    @Test public void crossOriginRedirectModesSupportAskAllowAndBlockPerSite() {
        WebsiteSettingsPolicy policy = new WebsiteSettingsPolicy();
        assertEquals("ask", policy.resolve("example.com", WebsiteSettingsPolicy.Key.PAGE_REDIRECTION, "ask"));
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.PAGE_REDIRECTION, "allow");
        assertEquals("allow", policy.resolve("example.com", WebsiteSettingsPolicy.Key.PAGE_REDIRECTION, "ask"));
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.PAGE_REDIRECTION, "block");
        assertEquals("block", policy.resolve("example.com", WebsiteSettingsPolicy.Key.PAGE_REDIRECTION, "ask"));
        assertEquals("ask", policy.resolve("shop.example.com", WebsiteSettingsPolicy.Key.PAGE_REDIRECTION, "ask"));
    }

    @Test public void clipboardAndExternalAppPoliciesRemainIndependent() {
        WebsiteSettingsPolicy policy = new WebsiteSettingsPolicy();
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.CLIPBOARD, "block");
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.EXTERNAL_APPS, "allow");
        assertEquals("block", policy.resolve("example.com", WebsiteSettingsPolicy.Key.CLIPBOARD, "ask"));
        assertEquals("allow", policy.resolve("example.com", WebsiteSettingsPolicy.Key.EXTERNAL_APPS, "ask"));
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.CLIPBOARD, null);
        assertEquals("ask", policy.resolve("example.com", WebsiteSettingsPolicy.Key.CLIPBOARD, "ask"));
        assertEquals("allow", policy.resolve("example.com", WebsiteSettingsPolicy.Key.EXTERNAL_APPS, "ask"));
    }

    @Test public void adBlockingCanBeDisabledForOneSiteWithoutAffectingOtherHosts() {
        WebsiteSettingsPolicy policy = new WebsiteSettingsPolicy();
        assertEquals("true", policy.resolve("example.com", WebsiteSettingsPolicy.Key.AD_BLOCKING, "true"));
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.AD_BLOCKING, "false");
        assertEquals("false", policy.resolve("example.com", WebsiteSettingsPolicy.Key.AD_BLOCKING, "true"));
        assertEquals("true", policy.resolve("shop.example.com", WebsiteSettingsPolicy.Key.AD_BLOCKING, "true"));
    }

    @Test public void cameraMicrophoneAndLocationWebsitePoliciesRemainIndependent() {
        WebsiteSettingsPolicy policy = new WebsiteSettingsPolicy();
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.CAMERA, "allow");
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.MICROPHONE, "block");
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.LOCATION, "allow");
        assertEquals("allow", policy.resolve("example.com", WebsiteSettingsPolicy.Key.CAMERA, "ask"));
        assertEquals("block", policy.resolve("example.com", WebsiteSettingsPolicy.Key.MICROPHONE, "ask"));
        assertEquals("allow", policy.resolve("example.com", WebsiteSettingsPolicy.Key.LOCATION, "ask"));
        policy.setSite("example.com", WebsiteSettingsPolicy.Key.CAMERA, null);
        assertEquals("ask", policy.resolve("example.com", WebsiteSettingsPolicy.Key.CAMERA, "ask"));
        assertEquals("block", policy.resolve("example.com", WebsiteSettingsPolicy.Key.MICROPHONE, "ask"));
    }

    @Test public void userAgentClientHintsPlatformIsDerivedFromUserAgent() {
        assertEquals("Windows", WebsiteSettingsPolicy.platformForUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64)"));
        assertEquals("macOS", WebsiteSettingsPolicy.platformForUserAgent("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7)"));
        assertEquals("Chrome OS", WebsiteSettingsPolicy.platformForUserAgent("Mozilla/5.0 (X11; CrOS x86_64 14541.0.0)"));
        assertEquals("Linux", WebsiteSettingsPolicy.platformForUserAgent("Mozilla/5.0 (X11; Linux x86_64)"));
        assertEquals("iOS", WebsiteSettingsPolicy.platformForUserAgent("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X)"));
        assertEquals("iOS", WebsiteSettingsPolicy.platformForUserAgent("Mozilla/5.0 (iPad; CPU OS 17_0 like Mac OS X)"));
    }

    @Test public void userAgentClientHintsArchitectureAndBitnessAreDerivedSafely() {
        assertEquals("x86", WebsiteSettingsPolicy.architectureForUserAgent("X11; Linux x86_64"));
        assertEquals(64, WebsiteSettingsPolicy.bitnessForUserAgent("X11; Linux x86_64"));
        assertEquals("arm", WebsiteSettingsPolicy.architectureForUserAgent("Linux; Android 14; arm64"));
        assertEquals(64, WebsiteSettingsPolicy.bitnessForUserAgent("Linux; Android 14; arm64"));
        assertEquals("", WebsiteSettingsPolicy.architectureForUserAgent("Custom UA"));
        assertEquals(0, WebsiteSettingsPolicy.bitnessForUserAgent("Custom UA"));
    }

    @Test public void customUserAgentMobileModeIsDetected() {
        assertTrue(WebsiteSettingsPolicy.isMobileUserAgent("Mozilla/5.0 (Linux; Android 14; Pixel) Mobile"));
        assertTrue(WebsiteSettingsPolicy.isMobileUserAgent("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0)"));
        assertFalse(WebsiteSettingsPolicy.isMobileUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64)"));
    }

    @Test public void unknownValuesUseCallerFallback() {
        WebsiteSettingsPolicy policy = new WebsiteSettingsPolicy();
        assertEquals("fallback", policy.resolve("example.com", WebsiteSettingsPolicy.Key.POPUPS, "fallback"));
    }
}
