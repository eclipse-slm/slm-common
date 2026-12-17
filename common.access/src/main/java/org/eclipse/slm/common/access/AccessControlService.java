package org.eclipse.slm.common.access;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Component
public class AccessControlService {

    private final AccessControlPolicyRepository policyRepository;

    public AccessControlService(AccessControlPolicyRepository policyRepository) {
        this.policyRepository = policyRepository;
    }

    public AccessControlPolicy createSingleObjectPolicy(
            String name, String subjectGroup,
            String objectType, UUID objectId) {
        AccessControlPolicy policy = new AccessControlPolicy();
        policy.setName(name);
        policy.getSubjects().add(subjectGroup);
        policy.getObjects().add(new AccessControlObjectRef(objectType, objectId));
        return policyRepository.save(policy);
    }

    /** Access to change or delete an object ({@link AccessMode#WRITE}): only admins bypass the policies. */
    public boolean hasAccess(
            String objectType, UUID objectId, UserContext userContext) {
        return hasAccess(objectType, objectId, userContext, AccessMode.WRITE);
    }

    /**
     * Access in the given mode. The policies grant the same access for every mode; only the bypass differs: admins
     * bypass for every mode, the system role ({@link UserContext#isSystem()}) only for {@link AccessMode#READ} and
     * {@link AccessMode#EXECUTE}.
     */
    public boolean hasAccess(
            String objectType, UUID objectId, UserContext userContext, AccessMode mode) {
        if (bypasses(userContext, mode)) {
            return true;
        }
        if (userContext.getGroups().isEmpty()) {
            return false;
        }
        return policyRepository.countAccessGranting(
                userContext.getGroups(), objectType, objectId) > 0;
    }

    /**
     * @return Optional.empty() for admins (= no filtering / all objects accessible),
     *         otherwise the set of object ids the user's groups may access.
     */
    public Optional<Set<UUID>> getAccessibleObjectIds(
            UserContext userContext, String objectType) {
        return getAccessibleObjectIds(userContext, objectType, AccessMode.WRITE);
    }

    /** As {@link #hasAccess(String, UUID, UserContext, AccessMode)}, for lists of objects. */
    public Optional<Set<UUID>> getAccessibleObjectIds(
            UserContext userContext, String objectType, AccessMode mode) {
        if (bypasses(userContext, mode)) {
            return Optional.empty();
        }
        if (userContext.getGroups().isEmpty()) {
            return Optional.of(Set.of());
        }
        return Optional.of(policyRepository.findAccessibleObjectIds(
                userContext.getGroups(), objectType));
    }

    private static boolean bypasses(UserContext userContext, AccessMode mode) {
        return userContext.isAdmin()
                || (userContext.isSystem() && mode != AccessMode.WRITE);
    }

    public Set<String> getSubjectsForObject(String objectType, UUID objectId) {
        return policyRepository.findSubjectsByObject(objectType, objectId);
    }

    @Transactional
    public void removeObjectFromAllPolicies(
            String objectType, UUID objectId) {
        var policies = policyRepository.findByObject(objectType, objectId);
        for (AccessControlPolicy policy : policies) {
            policy.getObjects().removeIf(
                ref -> ref.getObjectType().equals(objectType) && ref.getObjectId().equals(objectId));
            if (policy.getObjects().isEmpty()) {
                policyRepository.delete(policy);
            } else {
                policyRepository.save(policy);
            }
        }
    }
}
