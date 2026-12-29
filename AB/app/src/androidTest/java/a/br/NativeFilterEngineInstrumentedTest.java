package a.br;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import io.github.edsuns.adblockclient.AdBlockClient;
import io.github.edsuns.adblockclient.MatchResult;
import io.github.edsuns.adblockclient.ResourceType;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import android.util.Log;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class NativeFilterEngineInstrumentedTest {
    private static final String TAG = "ABNativeTest";
    @Test public void blocksNetworkRulesAndHonorsExceptionsAndThirdPartyOptions() {
        try (AdBlockClient client = new AdBlockClient()) {
            String rules = "[Adblock Plus 2.0]\n"
                    + "||ads.example^\n"
                    + "@@||trusted.ads.example^\n"
                    + "||tracker.example^$third-party\n";
            client.loadBasicData(rules.getBytes(StandardCharsets.UTF_8));
            assertTrue(client.getFiltersCount() >= 3);
            MatchResult blocked = client.matches("https://ads.example/banner.js",
                    "https://publisher.example", ResourceType.SCRIPT);
            assertTrue(blocked.shouldBlock);
            MatchResult exception = client.matches("https://trusted.ads.example/banner.js",
                    "https://publisher.example", ResourceType.SCRIPT);
            assertFalse(exception.shouldBlock);
            assertTrue(client.matches("https://tracker.example/pixel.png",
                    "https://publisher.example", ResourceType.IMAGE).shouldBlock);
            assertFalse(client.matches("https://tracker.example/pixel.png",
                    "https://tracker.example", ResourceType.IMAGE).shouldBlock);
        }
    }

    @Test public void matchesRegexRulesUsedByTheViaBundledList() {
        try (AdBlockClient client = new AdBlockClient()) {
            String rules = "[Adblock Plus 2.0]\n/track[0-9]+\\.example/$script\n";
            client.loadBasicData(rules.getBytes(StandardCharsets.UTF_8));
            assertTrue(client.matches("https://track123.example/track.js",
                    "https://publisher.example", ResourceType.SCRIPT).shouldBlock);
        }
    }

    @Test public void returnsSiteSpecificCosmeticSelectors() {
        try (AdBlockClient client = new AdBlockClient()) {
            String rules = "[Adblock Plus 2.0]\nexample.com##.ad-banner\nother.example##.sponsor\n";
            client.loadBasicData(rules.getBytes(StandardCharsets.UTF_8));
            String selectors = client.getElementHidingSelectors("https://example.com/article");
            assertNotNull(selectors);
            assertTrue(selectors.contains(".ad-banner"));
            assertFalse(selectors.contains(".sponsor"));
        }
    }
}
