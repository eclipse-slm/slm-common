package org.eclipse.slm.common.access;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Component
public class AccessControlService {

    private final AccessControlPolicyRepository policyRepository;

    public AccessControlService(AccessControlPolicyRepository policyRepository) {
        this.policyRepository = policyRepository;
    }

    /** Policy that makes the subject owner ({@link AccessLevel#OWNER}) of the object. */
    public AccessControlPolicy createSingleObjectPolicy(
            String name, String subjectGroup,
            String objectType, UUID objectId) {
        return createSingleObjectPolicy(name, subjectGroup, objectType, objectId, AccessLevel.OWNER);
    }

    public AccessControlPolicy createSingleObjectPolicy(
            String name, String subject,
            String objectType, UUID objectId, AccessLevel accessLevel) {
        AccessControlPolicy policy = new AccessControlPolicy();
        policy.setName(name);
        policy.setAccessLevel(accessLevel);
        policy.getSubjects().add(subject);
        policy.getObjects().add(new AccessControlObjectRef(objectType, objectId));
        return policyRepository.save(policy);
    }

    /**
     * Who may access the object and how: the highest level per subject over all policies of the object, sorted by
     * subject.
     */
    public List<AccessGrant> getGrants(String objectType, UUID objectId) {
        var levels = new HashMap<String, AccessLevel>();
        for (var policy : policyRepository.findByObject(objectType, objectId)) {
            var level = AccessLevel.orOwner(policy.getAccessLevel());
            for (var subject : policy.getSubjects()) {
                levels.merge(subject, level, (a, b) -> a.compareTo(b) >= 0 ? a : b);
            }
        }
        var grants = new ArrayList<AccessGrant>();
        levels.forEach((subject, level) -> grants.add(new AccessGrant(subject, level)));
        grants.sort(Comparator.comparing(AccessGrant::getSubject));
        return grants;
    }

    /**
     * Gives the subject exactly this level on the object: its policies that cover only this subject and this object
     * are replaced by one with the level. Policies shared with other subjects or objects stay; through them the
     * subject may keep a higher level ({@link #getGrants}).
     */
    @Transactional
    public AccessControlPolicy grant(String name, String subject, String objectType, UUID objectId,
                                     AccessLevel accessLevel) {
        this.deleteSingleSubjectPolicies(subject, objectType, objectId);
        return this.createSingleObjectPolicy(name, subject, objectType, objectId, accessLevel);
    }

    /**
     * Removes the policies that cover only this subject and this object.
     * @return whether a policy was removed
     */
    @Transactional
    public boolean revoke(String subject, String objectType, UUID objectId) {
        return this.deleteSingleSubjectPolicies(subject, objectType, objectId);
    }

    private boolean deleteSingleSubjectPolicies(String subject, String objectType, UUID objectId) {
        var ref = new AccessControlObjectRef(objectType, objectId);
        var removed = false;
        for (var policy : policyRepository.findByObject(objectType, objectId)) {
            if (policy.getSubjects().equals(Set.of(subject)) && policy.getObjects().equals(Set.of(ref))) {
                policyRepository.delete(policy);
                removed = true;
            }
        }
        return removed;
    }

    /** Access to change or delete an object ({@link AccessMode#WRITE}): only admins bypass the policies. */
    public boolean hasAccess(
            String objectType, UUID objectId, UserContext userContext) {
        return hasAccess(objectType, objectId, userContext, AccessMode.WRITE);
    }

    /**
     * Access in the given mode: a policy for one of the subjects of the user ({@link UserContext#getSubjects()}) with a
     * level that allows the mode ({@link AccessLevel}; policies without level grant everything). Admins bypass the
     * policies for every mode, the system role ({@link UserContext#isSystem()}) only for {@link AccessMode#READ} and
     * {@link AccessMode#EXECUTE}.
     */
    public boolean hasAccess(
            String objectType, UUID objectId, UserContext userContext, AccessMode mode) {
        if (bypasses(userContext, mode)) {
            return true;
        }
        var subjects = userContext.getSubjects();
        if (subjects.isEmpty()) {
            return false;
        }
        return policyRepository.countAccessGranting(
                subjects, objectType, objectId, AccessLevel.allowing(mode)) > 0;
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
        var subjects = userContext.getSubjects();
        if (subjects.isEmpty()) {
            return Optional.of(Set.of());
        }
        return Optional.of(policyRepository.findAccessibleObjectIds(
                subjects, objectType, AccessLevel.allowing(mode)));
    }

    private static boolean bypasses(UserContext userContext, AccessMode mode) {
        return userContext.isAdmin()
                || (userContext.isSystem() && mode != AccessMode.WRITE);
    }

    /** All subjects with any access to the object (every level). */
    public Set<String> getSubjectsForObject(String objectType, UUID objectId) {
        return policyRepository.findSubjectsByObject(objectType, objectId);
    }

    /** The subjects with at least the given level on the object (e.g. {@link AccessLevel#OWNER}: its owners). */
    public Set<String> getSubjectsForObject(String objectType, UUID objectId, AccessLevel minimumLevel) {
        var levels = java.util.EnumSet.noneOf(AccessLevel.class);
        for (var level : AccessLevel.values()) {
            if (level.compareTo(minimumLevel) >= 0) {
                levels.add(level);
            }
        }
        return policyRepository.findSubjectsByObject(objectType, objectId, levels);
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
