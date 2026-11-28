package net.ooder.lucene.config;

import net.ooder.lucene.analyzer.OoderAnalyzerWrapper;
import net.ooder.lucene.index.LuceneIndexService;
import net.ooder.lucene.index.LuceneIndexServiceImpl;
import net.ooder.lucene.search.LuceneSearchService;
import net.ooder.lucene.search.LuceneSearchServiceImpl;
import net.ooder.lucene.store.IndexBackupService;
import net.ooder.lucene.store.LuceneIndexDirectoryManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import jakarta.annotation.PostConstruct;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@Configuration
@ConditionalOnProperty(name = "ooder.lucene.enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(LuceneProperties.class)
public class LuceneConfig {

    private static final Logger log = LoggerFactory.getLogger(LuceneConfig.class);

    @Autowired
    private LuceneProperties properties;

    @PostConstruct
    public void init() {
        try {
            Path indexPath = resolveIndexBasePath();
            if (!Files.exists(indexPath)) {
                Files.createDirectories(indexPath);
                log.info("[LuceneConfig] 创建索引根目录: {}", indexPath);
            }
            log.info("[LuceneConfig] Lucene搜索引擎初始化: indexBasePath={}, analyzer={}, indexThreads={}, searchThreads={}",
                indexPath, properties.getAnalyzerType(), properties.getIndexThreadCount(), properties.getSearchThreadCount());
        } catch (Exception e) {
            log.warn("[LuceneConfig] 初始化失败: {}", e.getMessage());
        }
    }

    @Bean
    public OoderAnalyzerWrapper ooderAnalyzerWrapper() {
        // ★ 2026-10-01（D7）：领域词典路径改为可配置（此前 ooder.lucene.domain-dict-path 为死配置）
        return new OoderAnalyzerWrapper(properties.getAnalyzerType(), properties.getDomainDictPath());
    }

    @Bean
    public LuceneIndexDirectoryManager luceneIndexDirectoryManager() {
        return new LuceneIndexDirectoryManager(resolveIndexBasePath());
    }

    @Bean
    public LuceneIndexService luceneIndexService() {
        return new LuceneIndexServiceImpl();
    }

    @Bean
    public LuceneSearchService luceneSearchService() {
        return new LuceneSearchServiceImpl();
    }

    /** ★ P1-E修复: 注册IndexBackupService为Bean，供定时备份/手动备份调用 */
    @Bean
    public IndexBackupService indexBackupService() {
        return new IndexBackupService(luceneIndexDirectoryManager());
    }

    private Path resolveIndexBasePath() {
        String path = properties.getIndexBasePath();
        if (path.contains("${user.dir}")) {
            path = path.replace("${user.dir}", System.getProperty("user.dir"));
        }
        return Paths.get(path);
    }
}
