package net.ooder.scene.context.kernel;

import net.ooder.scene.core.context.metrics.ContextAuditLog;
import net.ooder.scene.flow.persistence.UnifiedVFSManager;
import net.ooder.sdk.context.ContextStore;
import net.ooder.sdk.context.DefaultContextStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 上下文内核装配（批 1）。
 *
 * <p>四个 Bean：VFS 存储后端 → 统一迭代算法门面 → 大内容落盘 → 影子比对执行器。
 * 默认 {@code context.kernel.mode=legacy}，此时运行器完全惰性，
 * 既有服务行为零变化。</p>
 *
 * <table>
 *   <caption>配置项</caption>
 *   <tr><th>键</th><th>默认</th><th>说明</th></tr>
 *   <tr><td>{@code context.kernel.mode}</td><td>{@code legacy}</td>
 *       <td>{@code legacy|shadow|kernel}；未知值回落 {@code legacy}</td></tr>
 *   <tr><td>{@code context.kernel.vfs.root}</td><td>空</td>
 *       <td>内核地址段的 VFS 前缀；空 = 直接落在 VFS 命名空间根</td></tr>
 * </table>
 */
@Configuration
@ConditionalOnBean(UnifiedVFSManager.class)
public class ContextKernelAutoConfiguration {

    @Value("${context.kernel.mode:legacy}")
    private String kernelMode;

    @Value("${context.kernel.vfs.root:}")
    private String vfsRoot;

    @Bean
    public VfsContextStorage vfsContextStorage(UnifiedVFSManager unifiedVFSManager) {
        return new VfsContextStorage(unifiedVFSManager, vfsRoot);
    }

    @Bean
    public ContextStore contextStore(VfsContextStorage vfsContextStorage) {
        // T1-3：内核写入回执接入宿主审计日志（ContextAuditLog 即 ContextAuditSink 的唯一实现）
        return new DefaultContextStore(vfsContextStorage, ContextAuditLog.getInstance());
    }

    /** L5 大正文落盘（引用式语义的宿主实现，内容寻址）。 */
    @Bean
    public VfsBlobWriter vfsBlobWriter(UnifiedVFSManager unifiedVFSManager) {
        return new VfsBlobWriter(unifiedVFSManager, vfsRoot);
    }

    @Bean
    public ContextShadowRunner contextShadowRunner(ContextStore contextStore, VfsBlobWriter vfsBlobWriter) {
        return new ContextShadowRunner(contextStore, ContextKernelMode.from(kernelMode), vfsBlobWriter);
    }

    /** 批 3：内核权威网关（仅 {@code mode=kernel} 时被 {@code ContextLayerManager} 使用）。 */
    @Bean
    public ContextKernelGateway contextKernelGateway(ContextStore contextStore, VfsBlobWriter vfsBlobWriter) {
        return new ContextKernelGateway(contextStore, ContextKernelMode.from(kernelMode), vfsBlobWriter);
    }
}
