package net.ooder.domain.spi.data;

import java.util.Collections;
import java.util.List;

/**
 * ★ 2026-10-18（P0 数据域查询契约）：技能契约。
 *
 * <p>技能是**确定性查询**（不是让 LLM 自由写 SQL）：参数/返回/质量口径在契约中声明，
 * 调用方据此生成表单/提示词，专业域据此做参数校验与限流。</p>
 *
 * <h3>为什么是 JavaBean 而不是 record（★ P1 序列化修复）</h3>
 * <p>宿主 HTTP 层使用 fastjson2，并全局开启
 * {@code JSONWriter.Feature.IgnoreNonFieldGetter}（用于抑制"只有 getter、无对应字段"的计算属性）。
 * 该特性把 record 的访问器（{@code skillId()}）判定为无字段 getter ⇒ **整个 record 序列化成 {@code {}}**
 * （实测 fastjson2 2.0.47）。改为"私有 final 字段 + JavaBean getter"后，字段可被识别，
 * 同时 Jackson 也能正常输出；不引入任何序列化库依赖（本模块保持零依赖）。</p>
 *
 * <p>限制值使用 {@link Integer} 而非 {@code int}：宿主同时开启 {@code NotWriteDefaultValue}，
 * 基本类型 {@code 0} 会被当成默认值省略，导致契约缺键；包装类型的 {@code 0} 会正常输出。</p>
 *
 * @param skillId        技能 id（域前缀 + 业务名）
 * @param domain         所属专业域
 * @param description    业务描述（面向调用方/LLM）
 * @param requiredParams 必填参数名
 * @param optionalParams 可选参数名
 * @param defaultLimit   默认行数上限（0 表示不分页）
 * @param maxLimit       最大行数上限（0 表示不限）
 */
public final class SkillContract {

    private final String skillId;
    private final String domain;
    private final String description;
    private final List<String> requiredParams;
    private final List<String> optionalParams;
    private final Integer defaultLimit;
    private final Integer maxLimit;

    public SkillContract(String skillId, String domain, String description,
                         List<String> requiredParams, List<String> optionalParams,
                         int defaultLimit, int maxLimit) {
        this.skillId = skillId;
        this.domain = domain;
        this.description = description;
        this.requiredParams = requiredParams == null ? Collections.emptyList() : List.copyOf(requiredParams);
        this.optionalParams = optionalParams == null ? Collections.emptyList() : List.copyOf(optionalParams);
        this.defaultLimit = defaultLimit;
        this.maxLimit = maxLimit;
    }

    public String getSkillId() {
        return skillId;
    }

    public String getDomain() {
        return domain;
    }

    public String getDescription() {
        return description;
    }

    public List<String> getRequiredParams() {
        return requiredParams;
    }

    public List<String> getOptionalParams() {
        return optionalParams;
    }

    public Integer getDefaultLimit() {
        return defaultLimit;
    }

    public Integer getMaxLimit() {
        return maxLimit;
    }

    @Override
    public String toString() {
        return "SkillContract{" + skillId + ", domain=" + domain
                + ", required=" + requiredParams + ", optional=" + optionalParams
                + ", defaultLimit=" + defaultLimit + ", maxLimit=" + maxLimit + '}';
    }
}
