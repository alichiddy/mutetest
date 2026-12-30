package a.br;

import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import io.github.edsuns.adblockclient.AdBlockClient;
import io.github.edsuns.adblockclient.MatchResult;
import io.github.edsuns.adblockclient.ResourceType;
import java.nio.charset.StandardCharsets;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.MethodSorters;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class NativeFilterEngineInstrumentedTest {
    private static final String TAG = "ABNativeTest";
    private static final String HEADER = "[Adblock Plus 2.0]\n";

    @Test public void test01CreateAndCloseNativeClient() {
        Log.i(TAG, "01 before constructor");
        AdBlockClient client = new AdBlockClient();
        Log.i(TAG, "01 after constructor; before close");
        client.close();
        Log.i(TAG, "01 after close");
    }

    @Test public void test02LoadBasicRulesAndCountThem() {
        Log.i(TAG, "02 before constructor");
        AdBlockClient client = new AdBlockClient();
        try {
            Log.i(TAG, "02 before loadBasicData");
            client.loadBasicData((HEADER + "||ads.example^\n").getBytes(StandardCharsets.UTF_8));
            Log.i(TAG, "02 after loadBasicData; before count");
            int count = client.getFiltersCount();
            Log.i(TAG, "02 filter count=" + count);
            assertTrue(count >= 1);
        } finally {
            Log.i(TAG, "02 before close");
            client.close();
            Log.i(TAG, "02 after close");
        }
    }

    @Test public void test03NetworkBlocking() {
        AdBlockClient client = new AdBlockClient();
        try {
            client.loadBasicData((HEADER + "||ads.example^\n").getBytes(StandardCharsets.UTF_8));
            assertTrue(client.matches("https://ads.example/banner.js",
                    "https://publisher.example", ResourceType.SCRIPT).shouldBlock);
        } finally { client.close(); }
    }

    @Test public void test04NetworkException() {
        AdBlockClient client = new AdBlockClient();
        try {
            client.loadBasicData((HEADER + "||ads.example^\n"
                    + "@@||trusted.ads.example^\n").getBytes(StandardCharsets.UTF_8));
            assertFalse(client.matches("https://trusted.ads.example/banner.js",
                    "https://publisher.example", ResourceType.SCRIPT).shouldBlock);
        } finally { client.close(); }
    }

    @Test public void test05ThirdPartyRule() {
        AdBlockClient client = new AdBlockClient();
        try {
            client.loadBasicData((HEADER + "||tracker.example^$third-party\n").getBytes(StandardCharsets.UTF_8));
            assertTrue(client.matches("https://tracker.example/pixel.png",
                    "https://publisher.example", ResourceType.IMAGE).shouldBlock);
        } finally { client.close(); }
    }

    @Test public void test06FirstPartyExclusion() {
        AdBlockClient client = new AdBlockClient();
        try {
            client.loadBasicData((HEADER + "||tracker.example^$third-party\n").getBytes(StandardCharsets.UTF_8));
            assertFalse(client.matches("https://tracker.example/pixel.png",
                    "https://tracker.example", ResourceType.IMAGE).shouldBlock);
        } finally { client.close(); }
    }

    @Test public void test07RegexRules() {
        AdBlockClient client = new AdBlockClient();
        try {
            String rules = HEADER + "/track[0-9]+\\.example/$script\n";
            client.loadBasicData(rules.getBytes(StandardCharsets.UTF_8));
            assertTrue(client.matches("https://track123.example/track.js",
                    "https://publisher.example", ResourceType.SCRIPT).shouldBlock);
        } finally { client.close(); }
    }

    @Test public void test08SiteScopedNetworkRules() {
        AdBlockClient client = new AdBlockClient();
        try {
            String block = SiteAdBlockRulePolicy.compile("publisher.example", "||ads.example^");
            String allow = SiteAdBlockRulePolicy.compile("publisher.example", "@@||trusted.ads.example^");
            client.loadBasicData((HEADER + block + "\n" + allow + "\n").getBytes(StandardCharsets.UTF_8));
            assertTrue(client.matches("https://ads.example/banner.js",
                    "https://publisher.example", ResourceType.SCRIPT).shouldBlock);
            assertFalse(client.matches("https://ads.example/banner.js",
                    "https://other.example", ResourceType.SCRIPT).shouldBlock);
            assertFalse(client.matches("https://trusted.ads.example/banner.js",
                    "https://publisher.example", ResourceType.SCRIPT).shouldBlock);
        } finally { client.close(); }
    }

    @Test public void test09SiteSpecificCosmeticSelectors() {
        AdBlockClient client = new AdBlockClient();
        try {
            String rules = HEADER + SiteAdBlockRulePolicy.compile("example.com", "##.ad-banner") + "\n"
                    + "other.example##.sponsor\n";
            client.loadBasicData(rules.getBytes(StandardCharsets.UTF_8));
            String selectors = client.getElementHidingSelectors("https://example.com/article");
            assertNotNull(selectors);
            assertTrue(selectors.contains(".ad-banner"));
            assertFalse(selectors.contains(".sponsor"));
        } finally { client.close(); }
    }
}
