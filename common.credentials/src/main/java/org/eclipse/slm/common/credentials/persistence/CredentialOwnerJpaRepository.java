package org.eclipse.slm.common.credentials.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface CredentialOwnerJpaRepository extends JpaRepository<CredentialOwner, UUID> {

    List<CredentialOwner> findByOwnerGroupIn(Collection<String> ownerGroups);

    long countByOwnerGroup(String ownerGroup);
}
