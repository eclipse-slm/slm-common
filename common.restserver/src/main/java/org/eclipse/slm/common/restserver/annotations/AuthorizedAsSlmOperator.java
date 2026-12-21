package org.eclipse.slm.common.restserver.annotations;

import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.annotation.*;

/**
 * Checks that the caller may start jobs on targets: role 'slm-operator' or the 'API_KEY' authority, and never an agent
 * ('slm-agent'), a device ('slm-device') or a token of a configured agent client (see
 * {@link org.eclipse.slm.common.restserver.access.SlmOperatorAccess}).
 * This can be used on methods or classes to enforce this security requirement.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("@slmOperatorAccess.mayStartJobs(authentication)")
public @interface AuthorizedAsSlmOperator {
}
