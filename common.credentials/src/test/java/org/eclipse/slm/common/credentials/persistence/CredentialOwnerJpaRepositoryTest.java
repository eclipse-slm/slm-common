package org.eclipse.slm.common.credentials.persistence;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@ActiveProfiles("test")
@EnableAutoConfiguration
@ContextConfiguration(classes = {
        CredentialOwnerJpaRepository.class
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CredentialOwnerJpaRepositoryTest {

    @Autowired
    private CredentialOwnerJpaRepository repository;

    @BeforeEach
    void setUp() {
        repository.deleteAll();
    }

    @Test
    void findsAndCountsByOwnerGroup() {
        var a = repository.saveAndFlush(new CredentialOwner(UUID.randomUUID(), "/userGroups/a", "path-a"));
        var b = repository.saveAndFlush(new CredentialOwner(UUID.randomUUID(), "/userGroups/b", "path-b"));
        repository.saveAndFlush(new CredentialOwner(UUID.randomUUID(), "/userGroups/c", "path-c"));

        assertThat(repository.findByOwnerGroupIn(List.of("/userGroups/a", "/userGroups/b")))
                .extracting(CredentialOwner::getVaultPath).containsExactlyInAnyOrder("path-a", "path-b");
        assertThat(repository.countByOwnerGroup("/userGroups/a")).isEqualTo(1);
        repository.delete(repository.findById(a.getCredentialId()).orElseThrow());
        assertThat(repository.countByOwnerGroup("/userGroups/a")).isZero();
        assertThat(repository.existsById(b.getCredentialId())).isTrue();
    }

    @Test
    void secondOwnerOfTheSameCredentialIsRejected() {
        var id = UUID.randomUUID();
        repository.saveAndFlush(new CredentialOwner(id, "/userGroups/a", "path-a"));

        assertThatThrownBy(() -> repository.saveAndFlush(new CredentialOwner(id, "/userGroups/b", "path-b")))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(repository.findById(id).orElseThrow().getOwnerGroup()).isEqualTo("/userGroups/a");
    }
}
