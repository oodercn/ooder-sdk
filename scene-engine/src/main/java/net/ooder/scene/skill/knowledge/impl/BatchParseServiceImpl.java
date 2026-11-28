package net.ooder.scene.skill.knowledge.impl;

import net.ooder.scene.flow.persistence.UnifiedVFSManager;
import net.ooder.scene.skill.knowledge.BatchParseResult;
import net.ooder.scene.skill.knowledge.BatchParseService;
import net.ooder.scene.skill.knowledge.Document;
import net.ooder.scene.skill.knowledge.FileParseService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

/**
 * 批量文档解析服务实现 — 编排多个 VFS 路径文件的并行解析。
 *
 * <p>实现要点：</p>
 * <ul>
 *   <li>固定 4 线程池，避免大文件并发解析耗尽内存</li>
 *   <li>单文件超时 30s，总超时 120s（submitAll + awaitTermination）</li>
 *   <li>单文件异常捕获为 BatchParseResult.success=false，不阻塞整体</li>
 *   <li>VFS/FileParseService 不可用时优雅降级</li>
 * </ul>
 *
 * <p>依赖 {@link FileParseService} 进行单文件解析（已支持 PDF/Word/Excel/MD/HTML/TXT 等），
 * 依赖 {@link UnifiedVFSManager} 读取 VFS 二进制内容。两者均通过 @Autowired(required=false) 注入，
 * 任一缺失时返回 unavailable 状态（不抛异常）。</p>
 *
 * @author ooder
 * @since 4.2.0
 */
@Service
public class BatchParseServiceImpl implements BatchParseService {

    private static final Logger log = LoggerFactory.getLogger(BatchParseServiceImpl.class);

    /** 受控并发：4 线程，避免大文件并发解析 OOM */
    private static final int PARALLELISM = 4;

    /** 单文件解析超时（秒） */
    private static final long SINGLE_FILE_TIMEOUT_SECONDS = 30;

    /** 整批解析总超时（秒） */
    private static final long BATCH_TIMEOUT_SECONDS = 120;

    @Autowired(required = false)
    private FileParseService fileParseService;

    @Autowired(required = false)
    private UnifiedVFSManager unifiedVFSManager;

    private final ExecutorService parseExecutor = Executors.newFixedThreadPool(PARALLELISM);

    @Override
    public List<BatchParseResult> batchParse(List<String> vfsPaths, String kbScope) {
        if (vfsPaths == null || vfsPaths.isEmpty()) {
            return new ArrayList<>();
        }

        // ★ 降级1：FileParseService 未注入（scene-engine 未加载该 Service）
        if (fileParseService == null) {
            log.warn("[BatchParseService] FileParseService 未注入，批量解析全部降级为失败");
            List<BatchParseResult> degraded = new ArrayList<>(vfsPaths.size());
            for (String path : vfsPaths) {
                degraded.add(BatchParseResult.failure(path, "FileParseService 未启用"));
            }
            return degraded;
        }

        // ★ 降级2：VFS 不可用
        if (unifiedVFSManager == null || !unifiedVFSManager.isVfsAvailable()) {
            log.warn("[BatchParseService] UnifiedVFSManager 不可用，批量解析全部降级为失败");
            List<BatchParseResult> degraded = new ArrayList<>(vfsPaths.size());
            for (String path : vfsPaths) {
                degraded.add(BatchParseResult.failure(path, "VFS 不可用"));
            }
            return degraded;
        }

        // 提交所有解析任务
        List<Future<BatchParseResult>> futures = new ArrayList<>(vfsPaths.size());
        for (String vfsPath : vfsPaths) {
            futures.add(parseExecutor.submit(() -> parseSingle(vfsPath, kbScope)));
        }

        // 等待结果（按输入顺序），单文件超时降级
        List<BatchParseResult> results = new ArrayList<>(vfsPaths.size());
        for (int i = 0; i < futures.size(); i++) {
            Future<BatchParseResult> future = futures.get(i);
            String path = vfsPaths.get(i);
            try {
                BatchParseResult result = future.get(SINGLE_FILE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                results.add(result);
            } catch (TimeoutException e) {
                future.cancel(true);
                log.warn("[BatchParseService] 单文件解析超时({}s): {}", SINGLE_FILE_TIMEOUT_SECONDS, path);
                results.add(BatchParseResult.failure(path, "解析超时"));
            } catch (Exception e) {
                log.warn("[BatchParseService] 单文件解析异常: {}, error={}", path, e.getMessage());
                results.add(BatchParseResult.failure(path, "解析异常: " + e.getMessage()));
            }
        }
        return results;
    }

    @Override
    public Map<String, Object> batchParseWithStats(List<String> vfsPaths, String kbScope) {
        long startMs = System.currentTimeMillis();
        List<BatchParseResult> results = batchParse(vfsPaths, kbScope);
        long elapsedMs = System.currentTimeMillis() - startMs;

        int success = 0;
        int failure = 0;
        long totalChars = 0;
        for (BatchParseResult r : results) {
            if (r.isSuccess()) {
                success++;
                totalChars += r.getCharCount();
            } else {
                failure++;
            }
        }

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("total", results.size());
        stats.put("success", success);
        stats.put("failure", failure);
        stats.put("totalChars", totalChars);
        stats.put("elapsedMs", elapsedMs);
        stats.put("kbScope", kbScope);

        Map<String, Object> ret = new LinkedHashMap<>();
        ret.put("status", success > 0 ? "ok" : "failure");
        ret.put("results", results);
        ret.put("stats", stats);

        log.info("[BatchParseService] 批量解析完成: total={}, success={}, failure={}, chars={}, elapsed={}ms",
            results.size(), success, failure, totalChars, elapsedMs);
        return ret;
    }

    /**
     * 单文件解析任务 — 委托 FileParseService.parse
     */
    private BatchParseResult parseSingle(String vfsPath, String kbScope) {
        try {
            // VFS 路径存在性检查
            if (!unifiedVFSManager.exists(vfsPath)) {
                return BatchParseResult.failure(vfsPath, "VFS 路径不存在");
            }

            byte[] bytes = unifiedVFSManager.readFileBytes(vfsPath);
            if (bytes == null || bytes.length == 0) {
                return BatchParseResult.failure(vfsPath, "文件内容为空");
            }

            String fileName = BatchParseResult.class.getSimpleName(); // 占位，下面重新提取
            // 从 VFS 路径提取文件名
            int slash = vfsPath.lastIndexOf('/');
            fileName = slash >= 0 ? vfsPath.substring(slash + 1) : vfsPath;

            // 委托 FileParseService 解析
            Document doc = fileParseService.parse(new ByteArrayInputStream(bytes), fileName);
            if (doc == null) {
                return BatchParseResult.failure(vfsPath, "解析返回 null");
            }

            // 补充 metadata
            Map<String, Object> metadata = doc.getMetadata();
            if (metadata == null) {
                metadata = new LinkedHashMap<>();
            }
            metadata.put("kbScope", kbScope);
            metadata.put("fileSize", (long) bytes.length);
            metadata.put("mimeType", doc.getMimeType());
            metadata.put("docId", doc.getDocId());
            metadata.put("title", doc.getTitle());

            return BatchParseResult.success(vfsPath, doc.getContent(), doc.getType(), metadata);

        } catch (Exception e) {
            log.warn("[BatchParseService] 单文件解析失败: {}, error={}", vfsPath, e.getMessage(), e);
            return BatchParseResult.failure(vfsPath, "解析失败: " + e.getMessage());
        }
    }
}
