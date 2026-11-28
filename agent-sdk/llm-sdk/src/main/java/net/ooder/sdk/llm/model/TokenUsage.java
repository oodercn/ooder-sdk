package net.ooder.sdk.llm.model;

import lombok.Data;
import lombok.Builder;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

/**
 * Token使用量
 *
 * <p>对齐DeepSeek API返回的usage字段，支持缓存命中追踪。</p>
 *
 * <p>DeepSeek缓存规则：</p>
 * <ul>
 *   <li>缓存是前缀匹配（从第0个token开始完全相同）</li>
 *   <li>cache_hit_tokens按$0.014/百万计费（约90%折扣）</li>
 *   <li>cache_miss_tokens按正常输入价格计费</li>
 *   <li>最小缓存单位64 tokens</li>
 * </ul>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TokenUsage {

    /**
     * Prompt Token数（总计）
     */
    private Integer promptTokens;

    /**
     * 完成Token数
     */
    private Integer completionTokens;

    /**
     * 总Token数
     */
    private Integer totalTokens;

    /**
     * ★ 缓存命中的Prompt Token数 — DeepSeek API prompt_cache_hit_tokens
     * 按折扣价计费（约正常价格的10%），优化此值可大幅降低成本。
     */
    private Integer cacheHitTokens;

    /**
     * ★ 缓存未命中的Prompt Token数 — DeepSeek API prompt_cache_miss_tokens
     * 按正常输入价格计费。降低此值是缓存优化的核心目标。
     */
    private Integer cacheMissTokens;

    // ===== 便捷方法 =====

    /** 缓存命中率 */
    public double getCacheHitRate() {
        int total = (cacheHitTokens != null ? cacheHitTokens : 0) + (cacheMissTokens != null ? cacheMissTokens : 0);
        return total > 0 ? (double) (cacheHitTokens != null ? cacheHitTokens : 0) / total : 0;
    }

    /** 有效输入成本（缓存命中按0.1倍计算） */
    public double getEffectiveInputTokens() {
        return (cacheHitTokens != null ? cacheHitTokens * 0.1 : 0)
             + (cacheMissTokens != null ? cacheMissTokens : 0);
    }
}
