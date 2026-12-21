package org.eclipse.slm.common.access;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccessControlServiceTest {

    private static final String TYPE = "RESOURCE";
    private final UUID id = UUID.randomUUID();
    private final AccessControlPolicyRepository repository = mock(AccessControlPolicyRepository.class);
    private final AccessControlService service = new AccessControlService(repository);

    private static UserContext user() {
        return new UserContext(Set.of("/group"), false, "", false);
    }

    private static UserContext admin() {
        return new UserContext(Set.of(), true, "", false);
    }

    private static UserContext system() {
        return new UserContext(Set.of(), false, "", true);
    }

    @Test
    void systemMayReadAndExecuteButNotChangeOrDelete() {
        assertTrue(service.hasAccess(TYPE, id, system(), AccessMode.READ));
        assertTrue(service.hasAccess(TYPE, id, system(), AccessMode.EXECUTE));
        assertFalse(service.hasAccess(TYPE, id, system(), AccessMode.WRITE));
        assertFalse(service.hasAccess(TYPE, id, system()), "the old method means WRITE");
    }

    @Test
    void systemListsEverythingForReadButNothingForWrite() {
        assertTrue(service.getAccessibleObjectIds(system(), TYPE, AccessMode.READ).isEmpty());
        assertEquals(Set.of(), service.getAccessibleObjectIds(system(), TYPE).orElseThrow());
        assertEquals(Set.of(), service.getAccessibleObjectIds(system(), TYPE, AccessMode.WRITE).orElseThrow());
    }

    @Test
    void adminBypassesEveryMode() {
        for (var mode : AccessMode.values()) {
            assertTrue(service.hasAccess(TYPE, id, admin(), mode));
        }
        assertTrue(service.hasAccess(TYPE, id, admin()));
    }

    @Test
    void userNeedsPolicyForEveryMode() {
        when(repository.countAccessGranting(any(), any(), any(), any())).thenReturn(1L);
        assertTrue(service.hasAccess(TYPE, id, user(), AccessMode.WRITE));

        when(repository.countAccessGranting(any(), any(), any(), any())).thenReturn(0L);
        for (var mode : AccessMode.values()) {
            assertFalse(service.hasAccess(TYPE, id, user(), mode));
        }
    }

    @Test
    void accessLevelsAreOrdered() {
        assertTrue(AccessLevel.READ.allows(AccessMode.READ));
        assertFalse(AccessLevel.READ.allows(AccessMode.EXECUTE));
        assertTrue(AccessLevel.OPERATE.allows(AccessMode.EXECUTE));
        assertFalse(AccessLevel.OPERATE.allows(AccessMode.WRITE));
        assertEquals(Set.of(AccessLevel.OWNER), AccessLevel.allowing(AccessMode.WRITE));
        assertEquals(AccessLevel.OWNER, AccessLevel.orOwner(null));
    }

    @Test
    void personalSubjectIsMatchedLikeAGroup() {
        var context = new UserContext(Set.of("/group"), false, "", false, "abc");
        assertEquals(Set.of("/group", "/users/abc"), context.getSubjects());
        assertEquals(Set.of("/group"), user().getSubjects());
    }
}
