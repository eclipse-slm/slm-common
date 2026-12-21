package org.eclipse.slm.common.access;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Access levels against a real database (MariaDB via Testcontainers, as in the services). */
@DataJpaTest
@ActiveProfiles("test")
@EnableAutoConfiguration
@ContextConfiguration(classes = {AccessControlPolicyRepository.class, AccessControlService.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AccessControlPolicyRepositoryTest {

    private static final String TYPE = "SERVICE_INSTANCE";

    @Autowired
    private AccessControlPolicyRepository repository;

    @Autowired
    private AccessControlService service;

    private UUID object;

    @BeforeEach
    void setUp() {
        repository.deleteAll();
        object = UUID.randomUUID();
    }

    private static UserContext subject(String userId, String... groups) {
        return new UserContext(Set.of(groups), false, "", false, userId);
    }

    @Test
    void policyWithoutLevelGrantsEverything() {
        var legacy = new AccessControlPolicy();
        legacy.setName("legacy");
        legacy.getSubjects().add("/team");
        legacy.getObjects().add(new AccessControlObjectRef(TYPE, object));
        repository.save(legacy);

        var user = subject(null, "/team");
        for (var mode : AccessMode.values()) {
            assertThat(service.hasAccess(TYPE, object, user, mode)).as(mode.name()).isTrue();
        }
        assertThat(service.getAccessibleObjectIds(user, TYPE, AccessMode.WRITE)).contains(Set.of(object));
        assertThat(service.getGrants(TYPE, object)).containsExactly(new AccessGrant("/team", AccessLevel.OWNER));
    }

    @Test
    void levelsLimitTheModes() {
        service.grant("r", "/users/reader", TYPE, object, AccessLevel.READ);
        service.grant("o", "/users/operator", TYPE, object, AccessLevel.OPERATE);
        service.grant("w", "/users/owner", TYPE, object, AccessLevel.OWNER);

        var reader = subject("reader");
        var operator = subject("operator");
        var owner = subject("owner");

        assertThat(service.hasAccess(TYPE, object, reader, AccessMode.READ)).isTrue();
        assertThat(service.hasAccess(TYPE, object, reader, AccessMode.EXECUTE)).isFalse();
        assertThat(service.hasAccess(TYPE, object, reader, AccessMode.WRITE)).isFalse();

        assertThat(service.hasAccess(TYPE, object, operator, AccessMode.READ)).isTrue();
        assertThat(service.hasAccess(TYPE, object, operator, AccessMode.EXECUTE)).isTrue();
        assertThat(service.hasAccess(TYPE, object, operator, AccessMode.WRITE)).isFalse();

        for (var mode : AccessMode.values()) {
            assertThat(service.hasAccess(TYPE, object, owner, mode)).isTrue();
        }

        assertThat(service.getAccessibleObjectIds(reader, TYPE, AccessMode.READ)).contains(Set.of(object));
        assertThat(service.getAccessibleObjectIds(reader, TYPE, AccessMode.EXECUTE)).contains(Set.of());
        assertThat(service.getAccessibleObjectIds(operator, TYPE, AccessMode.WRITE)).contains(Set.of());

        assertThat(service.getSubjectsForObject(TYPE, object)).containsExactlyInAnyOrder(
                "/users/reader", "/users/operator", "/users/owner");
        assertThat(service.getSubjectsForObject(TYPE, object, AccessLevel.OWNER)).containsExactly("/users/owner");
        assertThat(service.getSubjectsForObject(TYPE, object, AccessLevel.OPERATE)).containsExactlyInAnyOrder(
                "/users/operator", "/users/owner");
    }

    @Test
    void personalSubjectWorksWithoutGroups() {
        service.grant("device", "/users/service-account-id", TYPE, object, AccessLevel.READ);

        assertThat(service.hasAccess(TYPE, object, subject("service-account-id"), AccessMode.READ)).isTrue();
        assertThat(service.hasAccess(TYPE, object, subject("someone-else"), AccessMode.READ)).isFalse();
        assertThat(service.hasAccess(TYPE, object, subject(null), AccessMode.READ)).isFalse();
    }

    @Test
    void grantReplacesTheLevelAndRevokeRemovesIt() {
        service.createSingleObjectPolicy("owner", "/team", TYPE, object);
        service.grant("a", "/users/agent", TYPE, object, AccessLevel.OWNER);
        service.grant("a", "/users/agent", TYPE, object, AccessLevel.READ);

        assertThat(service.getGrants(TYPE, object)).containsExactly(
                new AccessGrant("/team", AccessLevel.OWNER),
                new AccessGrant("/users/agent", AccessLevel.READ));
        assertThat(service.hasAccess(TYPE, object, subject("agent"), AccessMode.EXECUTE)).isFalse();

        assertThat(service.revoke("/users/agent", TYPE, object)).isTrue();
        assertThat(service.revoke("/users/agent", TYPE, object)).isFalse();
        assertThat(service.getGrants(TYPE, object)).containsExactly(new AccessGrant("/team", AccessLevel.OWNER));
    }

    @Test
    void revokeLeavesPoliciesSharedWithOthers() {
        var shared = new AccessControlPolicy();
        shared.setName("shared");
        shared.getSubjects().addAll(List.of("/users/agent", "/team"));
        shared.getObjects().add(new AccessControlObjectRef(TYPE, object));
        repository.save(shared);

        assertThat(service.revoke("/users/agent", TYPE, object)).isFalse();
        assertThat(service.hasAccess(TYPE, object, subject("agent"), AccessMode.WRITE)).isTrue();
    }
}
