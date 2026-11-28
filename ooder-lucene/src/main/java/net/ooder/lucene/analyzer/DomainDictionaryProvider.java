package net.ooder.lucene.analyzer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 领域词典提供者 — 与LocalRagService.DOMAIN_DICT对齐。
 * 提供OODER平台专有的中文领域词汇，供Lucene分词器使用。
 */
public class DomainDictionaryProvider {

    private static final Logger log = LoggerFactory.getLogger(DomainDictionaryProvider.class);

    /** 默认词典位置（classpath 通配；★ 2026-10-01 起可由 ooder.lucene.domain-dict-path 覆盖）。 */
    public static final String DEFAULT_PATH = "classpath:skills/*/knowledge/domain-dictionary.txt";

    private final Set<String> domainWords = new LinkedHashSet<>();
    private final List<String> sortedWords = new CopyOnWriteArrayList<>();

    public DomainDictionaryProvider() {
        this(DEFAULT_PATH);
    }

    /**
     * ★ 2026-10-01（D7 修复）：词典路径改为可配置。
     *
     * <p>此前路径硬编码且不读 {@code ooder.lucene.domain-dict-path}（配置项成为死配置）；
     * 且仅支持 {@code classpath:} 前缀，独立部署的 lucene-server classpath 内没有词典文件，
     * 实际只加载到内置默认词表。现支持 {@code classpath:} / {@code file:} / 裸文件路径。</p>
     *
     * @param domainDictPath Spring Resource 通配路径；空则用 {@link #DEFAULT_PATH}
     */
    public DomainDictionaryProvider(String domainDictPath) {
        loadDefaultDomainDict();
        loadExternalDomainDict(domainDictPath);
    }

    /**
     * 加载外部领域词典（classpath 或文件系统）。
     */
    private void loadExternalDomainDict(String domainDictPath) {
        String pattern = (domainDictPath == null || domainDictPath.trim().isEmpty())
                ? DEFAULT_PATH : domainDictPath.trim();
        if (!pattern.startsWith("classpath:") && !pattern.startsWith("file:")) {
            pattern = "file:" + pattern;
        }
        try {
            org.springframework.core.io.support.PathMatchingResourcePatternResolver resolver =
                new org.springframework.core.io.support.PathMatchingResourcePatternResolver();
            org.springframework.core.io.Resource[] resources = resolver.getResources(pattern);
            int loaded = 0;
            for (org.springframework.core.io.Resource resource : resources) {
                try (java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(resource.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        line = line.trim();
                        if (!line.isEmpty() && !line.startsWith("#")) {
                            domainWords.add(line);
                        }
                    }
                    loaded++;
                }
            }
            if (loaded > 0) {
                rebuildSortedList();
                log.info("[DomainDictionaryProvider] 加载外部领域词典: pattern={}, {} 个文件, 总词数={}",
                    pattern, loaded, domainWords.size());
            } else {
                log.warn("[DomainDictionaryProvider] 外部领域词典未命中(pattern={})，仅使用内置默认词表({} 词)",
                    pattern, domainWords.size());
            }
        } catch (Exception e) {
            log.warn("[DomainDictionaryProvider] 加载外部领域词典失败: pattern={}, error={}", pattern, e.getMessage());
        }
    }

    private void loadDefaultDomainDict() {
        String[] defaultTerms = {
            "组件", "属性", "事件", "方法", "字段", "类型", "别名", "布局", "容器", "面板",
            "表单", "表格", "树形", "画廊", "导航", "标签页", "菜单栏", "图表",
            "流程图", "架构图", "思维导图", "画布", "模块", "页面", "工程",
            "数据展示", "数据录入", "导航交互", "布局容器", "图表可视化",
            "树形表格", "列表", "卡片", "内容块", "标题块", "意见框",
            "导航树", "折叠导航", "标签导航", "菜单导航", "卡片导航",
            "柱状图", "折线图", "饼图", "散点图", "雷达图", "漏斗图", "仪表盘",
            "组织架构图", "拓扑图", "甘特图", "时间线",
            "可编辑", "可选中", "可排序", "可关闭", "可折叠", "可拖拽",
            "默认值", "必填", "只读", "隐藏", "禁用",
            "停靠", "填充", "宽度", "高度", "边框", "背景", "图标", "标题",
            "输入框", "下拉选择", "复选框", "单选框", "日期选择", "文件上传",
            "保存", "删除", "新增", "刷新", "提交", "重置", "加载", "渲染",
            "验证", "校验", "绑定", "注册", "注销",
            "自然语言", "意图识别", "语义解析", "知识库", "向量搜索", "关键词搜索",
            "技能", "工具", "函数调用", "提示词", "上下文", "会话",
            "审批", "签字", "签批", "堆栈", "模态", "弹窗", "对话框",
            "编译", "构建", "部署", "矢量图", "绘图", "画图", "示意图", "结构图", "关系图",
            "请假类型", "请假天数", "请假原因", "审批人", "审批状态", "审批意见",
            "申请人", "申请类型", "申请日期", "采购物品", "采购数量", "预估金额",
            "出差天数", "出差原因", "报销金额", "工作流", "审批流程",
            "考勤规定", "出差规定", "报销规定", "请假规定", "加班规定"
        };
        for (String term : defaultTerms) {
            domainWords.add(term);
        }
        rebuildSortedList();
        log.info("[DomainDictionaryProvider] 加载默认领域词典: {} 个词", domainWords.size());
    }

    public void addWords(Collection<String> words) {
        domainWords.addAll(words);
        rebuildSortedList();
    }

    public Set<String> getDomainWords() {
        return Collections.unmodifiableSet(domainWords);
    }

    public List<String> getSortedWords() {
        return Collections.unmodifiableList(sortedWords);
    }

    public boolean contains(String word) {
        return domainWords.contains(word);
    }

    public int size() {
        return domainWords.size();
    }

    private void rebuildSortedList() {
        List<String> sorted = new ArrayList<>(domainWords);
        sorted.sort((a, b) -> Integer.compare(b.length(), a.length()));
        sortedWords.clear();
        sortedWords.addAll(sorted);
    }
}
