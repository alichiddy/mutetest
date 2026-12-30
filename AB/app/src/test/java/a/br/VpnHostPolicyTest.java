package a.br;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import static org.junit.Assert.*;

public class VpnHostPolicyTest {
    private Map<String, Set<String>> hosts(Object... pairs) {
        Map<String, Set<String>> out = new HashMap<>();
        for (int i=0;i<pairs.length;i+=2) {
            out.put((String)pairs[i], new HashSet<>(Arrays.asList((String[])pairs[i+1])));
        }
        return out;
    }

    @Test public void sharedHostStaysDirectWhenHelperTabSelected() {
        Map<String, Set<String>> h = hosts(
            "vpn", new String[]{"example.com"},
            "local", new String[]{"example.com", "local-only.test"}
        );
        VpnHostPolicy.Plan p = VpnHostPolicy.build("local", true,
            Collections.singleton("local"), Collections.singleton("local"), h);
        assertEquals(VpnHostPolicy.ONLY_HELPER, p.mode);
        assertFalse(p.rules.contains("example.com"));
        assertTrue(p.rules.contains("local-only.test"));
        assertTrue(p.conflicts.contains("example.com"));
    }

    @Test public void sharedHostStaysDirectWhenRegularTabSelected() {
        Map<String, Set<String>> h = hosts(
            "vpn", new String[]{"example.com"},
            "local", new String[]{"example.com", "local-only.test"}
        );
        VpnHostPolicy.Plan p = VpnHostPolicy.build("vpn", false,
            Collections.singleton("local"), Collections.singleton("local"), h);
        assertEquals(VpnHostPolicy.ONLY_HELPER, p.mode);
        assertFalse(p.rules.contains("example.com"));
        assertTrue(p.rules.contains("local-only.test"));
        assertTrue(p.conflicts.contains("example.com"));
    }

    @Test public void claudeSeedAndSubdomainsUseHelper() {
        Map<String, Set<String>> h = hosts(
            "local", new String[]{"claude.ai", "chat.claude.ai", "ordinary.test"}
        );
        VpnHostPolicy.Plan p = VpnHostPolicy.build("vpn", false,
            Collections.singleton("local"), Collections.singleton("local"), h);
        assertTrue(p.rules.contains("ordinary.test"));
        assertTrue(p.rules.contains("claude.ai"));
        assertTrue(p.rules.contains("*.claude.ai"));
        assertTrue(p.rules.contains("anthropic.com"));
        assertFalse(p.conflicts.contains("claude.ai"));
    }

    @Test public void googleAiStudioAndItsApiHostsAlwaysUseHelper() {
        Map<String, Set<String>> h = hosts(
            "default", new String[]{"aistudio.google.com", "generativelanguage.googleapis.com", "www.gstatic.com"},
            "local", new String[]{"aistudio.google.com", "generativelanguage.googleapis.com", "www.gstatic.com"}
        );
        VpnHostPolicy.Plan p = VpnHostPolicy.build("local", true,
            Collections.singleton("local"), Collections.singleton("local"), h);
        assertTrue(p.rules.contains("aistudio.google.com"));
        assertTrue(p.rules.contains("*.googleapis.com"));
        assertTrue(p.rules.contains("*.gstatic.com"));
        assertTrue(p.rules.contains("*.googleusercontent.com"));
        assertTrue(p.rules.contains("apis.google.com"));
        assertTrue(p.rules.contains("ogs.google.com"));
        assertTrue(p.rules.contains("www.google.com"));
        assertFalse(p.conflicts.contains("aistudio.google.com"));
        assertFalse(p.conflicts.contains("generativelanguage.googleapis.com"));
    }

    @Test public void noHelperTabsMeansNoProxy() {
        VpnHostPolicy.Plan p = VpnHostPolicy.build("vpn", false,
            Collections.emptySet(), Collections.emptySet(), Collections.emptyMap());
        assertEquals(VpnHostPolicy.NONE, p.mode);
        assertFalse(p.needsProxy());
    }

    @Test public void helperTabUsesItsOwnKnownHostsAndDirectHostsWin() {
        Map<String, Set<String>> h = hosts(
            "vpn-one", new String[]{"one.test"},
            "vpn-two", new String[]{"two.test"},
            "local", new String[]{"local.test"}
        );
        VpnHostPolicy.Plan p = VpnHostPolicy.build("local", true,
            Collections.singleton("local"), Collections.singleton("local"), h);
        assertFalse(p.rules.contains("one.test"));
        assertFalse(p.rules.contains("two.test"));
        assertTrue(p.rules.contains("claude.ai"));
        assertTrue(p.rules.contains("local.test"));
    }
    @Test public void selectedHelperTabDoesNotBorrowOtherHelperTabsHosts() {
        Map<String, Set<String>> h = hosts(
            "local-one", new String[]{"one-local.test"},
            "local-two", new String[]{"two-local.test"}
        );
        Set<String> localIds = new HashSet<>(Arrays.asList("local-one", "local-two"));
        Set<String> live = new HashSet<>(localIds);
        VpnHostPolicy.Plan p = VpnHostPolicy.build("local-one", true, localIds, live, h);
        assertTrue(p.rules.contains("one-local.test"));
        assertFalse(p.rules.contains("two-local.test"));
    }

    @Test public void unknownHelperHostsAreNotAddedBeforeTheyAreLearned() {
        VpnHostPolicy.Plan p = VpnHostPolicy.build("local", true,
            Collections.singleton("local"), Collections.singleton("local"), Collections.emptyMap());
        assertEquals(VpnHostPolicy.ONLY_HELPER, p.mode);
        assertFalse(p.rules.contains("unknown.test"));
        assertTrue(p.rules.contains("claude.ai"));
    }

}
