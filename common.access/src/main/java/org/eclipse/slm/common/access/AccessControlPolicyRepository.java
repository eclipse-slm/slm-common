package org.eclipse.slm.common.access;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@Repository
public interface AccessControlPolicyRepository extends JpaRepository<AccessControlPolicy, UUID> {

    @Query("SELECT o.objectId FROM AccessControlPolicy p " +
           "JOIN p.objects o JOIN p.subjects s " +
           "WHERE s IN :groups AND o.objectType = :objectType")
    Set<UUID> findAccessibleObjectIds(
            @Param("groups") Set<String> groups,
            @Param("objectType") String objectType);

    /** As above, only policies with one of the levels; a policy without level grants {@link AccessLevel#OWNER}, which allows every mode, so it always counts. */
    @Query("SELECT o.objectId FROM AccessControlPolicy p " +
           "JOIN p.objects o JOIN p.subjects s " +
           "WHERE s IN :groups AND o.objectType = :objectType " +
           "AND (p.accessLevel IN :levels OR p.accessLevel IS NULL)")
    Set<UUID> findAccessibleObjectIds(
            @Param("groups") Set<String> groups,
            @Param("objectType") String objectType,
            @Param("levels") Set<AccessLevel> levels);

    @Query("SELECT p FROM AccessControlPolicy p JOIN p.objects o " +
           "WHERE o.objectType = :objectType AND o.objectId = :objectId")
    List<AccessControlPolicy> findByObject(
            @Param("objectType") String objectType,
            @Param("objectId") UUID objectId);

    @Query("SELECT DISTINCT s FROM AccessControlPolicy p JOIN p.subjects s JOIN p.objects o " +
           "WHERE o.objectType = :objectType AND o.objectId = :objectId")
    Set<String> findSubjectsByObject(
            @Param("objectType") String objectType,
            @Param("objectId") UUID objectId);

    /** Subjects of the policies of the object with one of the levels (a policy without level grants OWNER). */
    @Query("SELECT DISTINCT s FROM AccessControlPolicy p JOIN p.subjects s JOIN p.objects o " +
           "WHERE o.objectType = :objectType AND o.objectId = :objectId " +
           "AND (p.accessLevel IN :levels OR p.accessLevel IS NULL)")
    Set<String> findSubjectsByObject(
            @Param("objectType") String objectType,
            @Param("objectId") UUID objectId,
            @Param("levels") Set<AccessLevel> levels);

    @Query("SELECT COUNT(p) FROM AccessControlPolicy p " +
           "JOIN p.objects o JOIN p.subjects s " +
           "WHERE s IN :groups AND o.objectType = :objectType AND o.objectId = :objectId")
    long countAccessGranting(
            @Param("groups") Set<String> groups,
            @Param("objectType") String objectType,
            @Param("objectId") UUID objectId);

    /** As above, only policies with one of the levels; a policy without level grants {@link AccessLevel#OWNER}, which allows every mode, so it always counts. */
    @Query("SELECT COUNT(p) FROM AccessControlPolicy p " +
           "JOIN p.objects o JOIN p.subjects s " +
           "WHERE s IN :groups AND o.objectType = :objectType AND o.objectId = :objectId " +
           "AND (p.accessLevel IN :levels OR p.accessLevel IS NULL)")
    long countAccessGranting(
            @Param("groups") Set<String> groups,
            @Param("objectType") String objectType,
            @Param("objectId") UUID objectId,
            @Param("levels") Set<AccessLevel> levels);
}
