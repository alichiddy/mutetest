package a.br.geckopoc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import org.junit.Test;

public class SessionProfileTest {
    @Test
    public void sharedModeUsesDefaultContext() {
        assertNull(SessionProfile.effectiveContextId(false, "stable-tab-profile"));
    }

    @Test
    public void separateModeUsesStableProfileId() {
        assertEquals("stable-tab-profile",
                SessionProfile.effectiveContextId(true, "stable-tab-profile"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void separateModeRejectsMissingProfileId() {
        SessionProfile.effectiveContextId(true, null);
    }

    @Test
    public void returningToSeparateCanReuseDormantProfileId() {
        String stableId = "tab-profile-123";
        assertNull(SessionProfile.effectiveContextId(false, stableId));
        assertEquals(stableId, SessionProfile.effectiveContextId(true, stableId));
    }
}
