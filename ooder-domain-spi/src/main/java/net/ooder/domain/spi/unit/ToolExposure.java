package net.ooder.domain.spi.unit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 工具暴露声明（SPI）—— 原 {@code net.ooder.domain.spi.unit.ToolExposure}。
 *
 * <h3>作用</h3>
 * <p>声明某个工具是否允许「跨场景按需装载」（进入场景发布的"可调用集"，
 * 即可被 {@code tools_index / tools_find / tools_load} 发现与装载）。</p>
 *
 * <h3>默认即最严</h3>
 * <p>只有显式标注 {@code @ToolExposure(crossScene = true)} 的**只读**工具才进入可调用集；
 * 未标注者保持「仅场景内可调用」。新增工具必须显式开口，避免"新加一个副作用工具就自动对所有场景可装载"。</p>
 *
 * <p>判据建议（标注前自问）：该工具是否**只读**（不改磁盘/库/流程定义、不执行外部命令、
 * 不驱动浏览器、不派发任务）？不确定就**不要标**。</p>
 *
 * <h3>★ P2-d 收尾（2026-10-30）上移到 SPI</h3>
 * <p>注解只含 {@code boolean}/{@code String} 属性、零内核引用，业务包可直接标注；
 * 内核读取方（{@code SceneToolHelper}）无需字符串转换，直接使用同一注解类型。</p>
 *
 * @author OODER Team
 * @since 2026-10-02（S3 二期）；2026-10-30 迁入 SPI
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface ToolExposure {

    /** 是否允许**跨场景按需装载**。默认 {@code false} = 仅场景内可调用。 */
    boolean crossScene() default false;

    /** 声明理由（审计用；请写明"为何只读 / 无副作用"）。 */
    String reason() default "";
}
