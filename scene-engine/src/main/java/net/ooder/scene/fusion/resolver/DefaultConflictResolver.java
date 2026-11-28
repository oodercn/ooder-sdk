package net.ooder.scene.fusion.resolver;

import net.ooder.sdk.api.fusion.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * 默认冲突解决器实现
 *
 * @author SE SDK Team
 * @version 3.0.1
 * @since 3.0.1
 */
public class DefaultConflictResolver {

    private static final Logger log = LoggerFactory.getLogger(DefaultConflictResolver.class);

    public void resolve(FusionConflict conflict, FusionStrategy strategy) {
        if (conflict == null) {
            return;
        }

        ConflictResolution resolution = determineResolution(conflict, strategy);
        conflict.setResolution(resolution);

        switch (resolution) {
            case USE_ENTERPRISE:
                conflict.setResolvedValue(conflict.getEnterpriseValue());
                break;
            case USE_SKILL:
                conflict.setResolvedValue(conflict.getSkillValue());
                break;
            case MERGE:
                conflict.setResolvedValue(mergeValues(conflict.getEnterpriseValue(), conflict.getSkillValue()));
                break;
            default:
                break;
        }

        log.debug("Resolved conflict {} with resolution {}", 
                conflict.getConflictId(), resolution);
    }

    private ConflictResolution determineResolution(FusionConflict conflict, FusionStrategy strategy) {
        FusionPriority priority = getPriorityForField(conflict.getField(), strategy);

        if (priority == null) {
            return ConflictResolution.USE_ENTERPRISE;
        }

        switch (priority) {
            case ENTERPRISE_FIRST:
                return ConflictResolution.USE_ENTERPRISE;
            case SKILL_FIRST:
                return ConflictResolution.USE_SKILL;
            case MERGE:
                return ConflictResolution.MERGE;
            default:
                return ConflictResolution.USE_ENTERPRISE;
        }
    }

    private FusionPriority getPriorityForField(String field, FusionStrategy strategy) {
        if (strategy == null) {
            return null;
        }

        switch (field) {
            case "roles":
            case "role":
                return strategy.getRolePriority();
            case "activationSteps":
            case "steps":
                return strategy.getActivationStepPriority();
            case "menus":
            case "menu":
                return strategy.getMenuPriority();
            case "capabilities":
            case "capability":
                return strategy.getCapabilityPriority();
            case "rules":
            case "rule":
                return strategy.getRulePriority();
            default:
                return null;
        }
    }

    private Object mergeValues(Object enterpriseValue, Object skillValue) {
        if (enterpriseValue == null) {
            return skillValue;
        }
        if (skillValue == null) {
            return enterpriseValue;
        }
        return enterpriseValue;
    }
}
