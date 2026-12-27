package a.br.sessiontest;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import org.junit.Test;

public class SessionProfileTest {
    @Test public void sharedTabsUseTheDefaultSharedContext() {
        assertNull(SessionProfile.effectiveContextId(false, "stable-tab-profile"));
    }
    @Test public void separateTabUsesItsOwnStableContext() {
        assertEquals("stable-tab-profile", SessionProfile.effectiveContextId(true, "stable-tab-profile"));
    }
    @Test public void returningToSeparateReusesTheSameProfileId() {
        String id = SessionProfile.ensureStableId("profile-123");
        assertNull(SessionProfile.effectiveContextId(false, id));
        assertEquals(id, SessionProfile.effectiveContextId(true, id));
    }
    @Test public void everyNewTabCanReceiveAnIndependentProfileId() {
        assertNotEquals(SessionProfile.ensureStableId(null), SessionProfile.ensureStableId(null));
    }
    @Test(expected = IllegalArgumentException.class) public void separateModeRejectsMissingProfileId() {
        SessionProfile.effectiveContextId(true, null);
    }
    @Test(expected = IllegalArgumentException.class) public void separateModeRejectsBlankProfileId() {
        SessionProfile.effectiveContextId(true, "  ");
    }
}
