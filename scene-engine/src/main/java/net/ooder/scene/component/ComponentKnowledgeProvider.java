package net.ooder.scene.component;

import net.ooder.sdk.capability.model.ValidationRule;

import java.util.List;
import java.util.Map;

/**
 * 组件知识提供者接口 - 分层知识体系
 *
 * <p>提供组件从轻量到完整的四层知识：</p>
 * <ul>
 *   <li>L1 - Identity: 身份信息，用于意图识别</li>
 *   <li>L2 - Schema: 结构定义，用于配置生成</li>
 *   <li>L3 - Constraints: 约束规则，用于质量校验</li>
 *   <li>L4 - SourceInfo: 源码信息，用于代码级参考</li>
 * </ul>
 */
public interface ComponentKnowledgeProvider {

    /** 获取组件类型标识（如 "TreeGrid"） */
    String getComponentType();

    /** 获取UI Key（如 "ood.UI.TreeGrid"） */
    String getUiKey();

    /** L1: 获取组件身份信息 */
    ComponentIdentity getIdentity();

    /** L2: 获取组件Schema定义 */
    ComponentSchema getSchema();

    /** L3: 获取组件约束规则 */
    ComponentConstraints getConstraints();

    /** L4: 获取组件源码信息 */
    ComponentSourceInfo getSourceInfo();

    /** 按披露级别获取知识文档 */
    String getKnowledgeDocument(DisclosureLevel level);

    /** 获取校验规则列表 */
    List<ValidationRule> getValidationRules();

    /** 获取事件-动作模板映射（事件名 -> 动作列表） */
    Map<String, List<String>> getEventActionTemplates();

    /** 获取回调映射（事件名 -> 回调类名） */
    Map<String, String> getCallbackMapping();

    /** 获取动作映射列表（如 ["CustomTreeGridAction.RELOAD", "CustomTreeGridAction.EXPORT"]） */
    List<String> getActionMapping();

    /**
     * 组件分类枚举
     */
    enum ComponentCategory {
        VIEW("数据展示"),
        INPUT("数据录入"),
        CONTAINER("容器布局"),
        NAVIGATION("导航组件"),
        MEDIA("媒体组件"),
        EDITOR("编辑器"),
        CHART("图表"),
        SPECIAL("特殊组件");

        private final String label;

        ComponentCategory(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    /**
     * 知识披露级别 - 控制LLM可见的知识深度
     */
    enum DisclosureLevel {
        /** 仅身份信息，用于快速识别 */
        IDENTITY_ONLY,
        /** 身份 + Schema，用于配置生成 */
        WITH_SCHEMA,
        /** 完整知识（含约束和源码），用于深度调试 */
        FULL
    }
}
