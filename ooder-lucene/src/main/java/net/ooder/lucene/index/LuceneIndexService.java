package net.ooder.lucene.index;

import org.apache.lucene.index.DirectoryReader;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Lucene索引服务接口 — 提供全文索引的CRUD和批量操作。
 */
public interface LuceneIndexService {

    /** 单文档索引，返回docId */
    String indexDocument(IndexDocument doc);

    /** 批量索引 */
    List<String> batchIndex(List<IndexDocument> docs);

    /** 增量索引(基于文件指纹，只更新变更部分)，返回更新的文档数 */
    int incrementalIndex(String directoryPath, String kbId);

    /** 删除文档索引 */
    void deleteDocument(String docId, String kbId);

    /** 按kbId删除全部索引 */
    void deleteByKbId(String kbId);

    /** 重建知识库索引 */
    void rebuildIndex(String kbId);

    /** 优化索引(合并段) */
    void optimizeIndex(String kbId);

    /** 获取索引统计 */
    Map<String, Object> getIndexStats(String kbId);

    /**
     * ★ P0-AC修复: 获取 DirectoryReader（优先从 IndexWriter 获取，避免锁冲突）。
     * 调用方负责关闭返回的 reader。
     */
    DirectoryReader acquireReader(String kbId) throws IOException;

    /** 关闭所有索引写入器 */
    void closeAll();

    /** ★ P0-AD修复: 提交所有未commit的索引变更 */
    void flushAll();
}
