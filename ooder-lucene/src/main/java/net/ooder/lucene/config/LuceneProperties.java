package net.ooder.lucene.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "ooder.lucene")
public class LuceneProperties {

    private boolean enabled = true;

    /** 索引存储根目录 */
    private String indexBasePath = "${user.dir}/rag/lucene-index";

    /** 分词器类型: smart_chinese / icu */
    private String analyzerType = "smart_chinese";

    /** 领域词典路径(与LocalRagService共享) */
    private String domainDictPath = "classpath:skills/*/knowledge/domain-dictionary.txt";

    /** 索引线程数 */
    private int indexThreadCount = 2;

    /** 搜索线程数 */
    private int searchThreadCount = 4;

    /** 索引缓冲区大小(MB) */
    private int ramBufferSizeMb = 64;

    /** 启动时自动加载已有索引 */
    private boolean autoLoadOnStartup = true;

    /** 索引合并策略: concurrent / serial */
    private String mergeSchedulerType = "concurrent";

    /** 默认分块大小 */
    private int defaultChunkSize = 800;

    /** 默认分块重叠 */
    private int defaultChunkOverlap = 100;

    /** Lucene搜索权重(lucene-hybrid模式) */
    private double luceneWeight = 0.4;

    /** 向量搜索权重(lucene-hybrid模式) */
    private double vectorWeight = 0.6;

    // getters and setters
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getIndexBasePath() { return indexBasePath; }
    public void setIndexBasePath(String indexBasePath) { this.indexBasePath = indexBasePath; }
    public String getAnalyzerType() { return analyzerType; }
    public void setAnalyzerType(String analyzerType) { this.analyzerType = analyzerType; }
    public String getDomainDictPath() { return domainDictPath; }
    public void setDomainDictPath(String domainDictPath) { this.domainDictPath = domainDictPath; }
    public int getIndexThreadCount() { return indexThreadCount; }
    public void setIndexThreadCount(int indexThreadCount) { this.indexThreadCount = indexThreadCount; }
    public int getSearchThreadCount() { return searchThreadCount; }
    public void setSearchThreadCount(int searchThreadCount) { this.searchThreadCount = searchThreadCount; }
    public int getRamBufferSizeMb() { return ramBufferSizeMb; }
    public void setRamBufferSizeMb(int ramBufferSizeMb) { this.ramBufferSizeMb = ramBufferSizeMb; }
    public boolean isAutoLoadOnStartup() { return autoLoadOnStartup; }
    public void setAutoLoadOnStartup(boolean autoLoadOnStartup) { this.autoLoadOnStartup = autoLoadOnStartup; }
    public String getMergeSchedulerType() { return mergeSchedulerType; }
    public void setMergeSchedulerType(String mergeSchedulerType) { this.mergeSchedulerType = mergeSchedulerType; }
    public int getDefaultChunkSize() { return defaultChunkSize; }
    public void setDefaultChunkSize(int defaultChunkSize) { this.defaultChunkSize = defaultChunkSize; }
    public int getDefaultChunkOverlap() { return defaultChunkOverlap; }
    public void setDefaultChunkOverlap(int defaultChunkOverlap) { this.defaultChunkOverlap = defaultChunkOverlap; }
    public double getLuceneWeight() { return luceneWeight; }
    public void setLuceneWeight(double luceneWeight) { this.luceneWeight = luceneWeight; }
    public double getVectorWeight() { return vectorWeight; }
    public void setVectorWeight(double vectorWeight) { this.vectorWeight = vectorWeight; }
}
