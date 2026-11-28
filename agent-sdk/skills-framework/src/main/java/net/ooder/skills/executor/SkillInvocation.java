package net.ooder.skills.executor;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ★ S3-二期 三-2(2026-10-07)：**技能调用入参**（能力族门面 {@link SkillExecutor} 的入参）。
 *
 * <p>★ 本类由 {@code scene-engine} 的 {@code net.ooder.scene.skill.SkillInvocation} **原样上移**至
 * L0 技能契约模块（{@code skills-framework}）—— 其字段全为 JDK 类型，无宿主依赖，
 * 是"能力族契约上移 L0"的第一步（门面接口随后上移）。</p>
 *
 * <p>设计要点：门面必须能承载"某些载体需要**原生上下文**才能执行"这一事实
 * （典型：{@code NlpSkill} 是流程活动执行器，其执行必须由引擎在建流程实例时提供上下文）。
 * 因此 {@link #nativeContext()} 允许把载体原生上下文原样透传，门面不解析、只传递。</p>
 */
public final class SkillInvocation {

    private final String skillId;
    private final Map<String, Object> args;
    private final Object nativeContext;
    private final String conversationId;
    private final String userId;
    private final String sceneId;

    private SkillInvocation(Builder b) {
        this.skillId = b.skillId;
        this.args = b.args == null
                ? Collections.<String, Object>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(b.args));
        this.nativeContext = b.nativeContext;
        this.conversationId = b.conversationId;
        this.userId = b.userId;
        this.sceneId = b.sceneId;
    }

    public String skillId() {
        return skillId;
    }

    public Map<String, Object> args() {
        return args;
    }

    /** 载体原生上下文（如流程执行上下文）；门面不解释其内容。 */
    public Object nativeContext() {
        return nativeContext;
    }

    /** 原生上下文的类型化读取；类型不符返回 null（由适配器给出可读失败原因）。 */
    public <T> T nativeContextAs(Class<T> type) {
        return type != null && type.isInstance(nativeContext) ? type.cast(nativeContext) : null;
    }

    public String conversationId() {
        return conversationId;
    }

    public String userId() {
        return userId;
    }

    public String sceneId() {
        return sceneId;
    }

    public static Builder of(String skillId) {
        return new Builder().skillId(skillId);
    }

    public static final class Builder {
        private String skillId;
        private Map<String, Object> args;
        private Object nativeContext;
        private String conversationId;
        private String userId;
        private String sceneId;

        public Builder skillId(String v) {
            this.skillId = v;
            return this;
        }

        public Builder args(Map<String, Object> v) {
            this.args = v;
            return this;
        }

        public Builder nativeContext(Object v) {
            this.nativeContext = v;
            return this;
        }

        public Builder conversationId(String v) {
            this.conversationId = v;
            return this;
        }

        public Builder userId(String v) {
            this.userId = v;
            return this;
        }

        public Builder sceneId(String v) {
            this.sceneId = v;
            return this;
        }

        public SkillInvocation build() {
            return new SkillInvocation(this);
        }
    }
}
