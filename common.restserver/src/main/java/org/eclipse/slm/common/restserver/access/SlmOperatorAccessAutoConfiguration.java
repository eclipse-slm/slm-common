package org.eclipse.slm.common.restserver.access;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.util.List;

/** Registers {@link SlmOperatorAccess} as bean {@code slmOperatorAccess} in every application using this module. */
@AutoConfiguration
public class SlmOperatorAccessAutoConfiguration {

    @Bean(name = "slmOperatorAccess")
    @ConditionalOnMissingBean(SlmOperatorAccess.class)
    public SlmOperatorAccess slmOperatorAccess(
            @Value("${change-management.agent-clients:}") List<String> agentClients) {
        return new SlmOperatorAccess(agentClients);
    }
}
