package net.ooder.scene.skill.knowledge;

import java.util.List;
import java.util.Map;

/**
 * 批量文档解析服务 — 编排多个 VFS 路径文件的并行解析。
 *
 * <p>委托 {@link FileParseService} 进行单文件解析，提供：</p>
 * <ul>
 *   <li>并行解析（基于 ExecutorService，受控并发，避免大文件 OOM）</li>
 *   <li>容错（单文件失败不阻塞整体，结果标记 success=false）</li>
 *   <li>统计聚合（成功/失败数、总字符数、耗时）</li>
 * </ul>
 *
 * <p>典型用法：docview-knowledge-init 流程的 dki_batch_parse 活动调用 batch_parse_documents 工具，
 * 工具委托本服务完成批量解析，输出对齐 tools.json 期望格式 {path, content, format, metadata}。</p>
 *
 * @author ooder
 * @since 4.2.0
 */
public interface BatchParseService {

    /**
     * 批量解析 VFS 路径文件
     *
     * @param vfsPaths VFS 路径列表（如 ["attachments/xxx/file1.docx", ...]）
     * @param kbScope  知识库范围（personal/department），仅用于元数据标记，不参与解析逻辑
     * @return 解析结果列表（与输入顺序一致；每项含 path/content/format/metadata/success/error）
     */
    List<BatchParseResult> batchParse(List<String> vfsPaths, String kbScope);

    /**
     * 批量解析并返回聚合统计
     *
     * @param vfsPaths VFS 路径列表
     * @param kbScope  知识库范围
     * @return Map 含 {results: [...], stats: {total, success, failure, totalChars, elapsedMs}}
     */
    Map<String, Object> batchParseWithStats(List<String> vfsPaths, String kbScope);
}
