package net.ooder.scene.skill;

import net.ooder.scene.skill.unit.nlp.NlpSkill;

import net.ooder.scene.flow.SkillFlowEngine;
import net.ooder.scene.flow.distributed.McpAgentNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * NLP Skill注册表 - 自动发现并注册所有NlpSkill实现到SkillFlowEngine。
 *
 * <p>★★★ Loop修复#11 (2026-07-21): 添加 @Lazy(false) 强制立即初始化。
 * 根因: application.properties 设置 spring.main.lazy-initialization=true，
 * 导致 NlpSkillRegistry 没有任何 Bean 主动依赖时不被实例化，
 * 所有 NlpSkill 实现（如 ResolveLlmConfigSkill/IsFallbackNeededGatewaySkill 等）
 * 未注册到 SkillFlowEngine.activityExecutors，
 * 子流程 TASK 活动执行时 "No executor registered" 直接跳过，
 * 最终 enrichWithHistorySummary 读取 HISTORY 层 toolCalls=0, artifacts=0。</p>
 */
@Component
@Lazy(false)
public class NlpSkillRegistry {

    private static final Logger log = LoggerFactory.getLogger(NlpSkillRegistry.class);

    private final Map<String, NlpSkill> skills = new ConcurrentHashMap<>();

    /** ★ S3-二期(2026-10-07)：统一技能注册真源（唯一入表通道）。 */
    private final net.ooder.scene.skill.registry.SkillRegistrationTable skillRegistryTable;

    @Autowired
    public NlpSkillRegistry(List<NlpSkill> skillList, SkillFlowEngine engine,
                             McpAgentNode mcpAgentNode,
                             net.ooder.scene.skill.registry.SkillRegistrationTable skillRegistryTable) {
        this.skillRegistryTable = skillRegistryTable;
        for (NlpSkill skill : skillList) {
            String skillId = skill.getSkillId();
            skills.put(skillId, skill);
            engine.registerActivityExecutor(skillId, skill);
            // ★ 同步注册到McpAgentNode，用于向AiServer Agent网络上报
            mcpAgentNode.registerLocalSkill(skillId, "1.0.0");
            // ★ S3-二期(2026-10-07)：入统一注册真源（此前只写本表 + 引擎 + 节点，全平台无统一表达）
            registerUnified(skill, skillId);
            log.debug("[NlpSkillRegistry] Registered skill: {} → {}", skillId, skill.getClass().getSimpleName());
        }
        log.debug("[NlpSkillRegistry] Total skills registered: {} (local + mcpAgentNode)", skills.size());
    }

    /** 投影为统一 SkillDefinition 入表（载体专属信息进 metadata；冲突由注册表按优先级显式裁决）。 */
    private void registerUnified(NlpSkill skill, String skillId) {
        if (skillRegistryTable == null) {
            return;
        }
        try {
            skillRegistryTable.register(net.ooder.scene.skill.registry.SkillDefinitions.of(
                skillId,
                net.ooder.scene.skill.registry.SkillCarrierKind.NLP_SKILL,
                skillId, null, skill.getClass().getName(),
                "skillId", skillId));
        } catch (Throwable t) {
            log.warn("[NlpSkillRegistry] 统一入表失败(不影响既有注册): skillId={}, err={}", skillId, t.toString());
        }
    }

    public NlpSkill getSkill(String skillId) { return skills.get(skillId); }

    public Collection<NlpSkill> getAllSkills() { return Collections.unmodifiableCollection(skills.values()); }
}