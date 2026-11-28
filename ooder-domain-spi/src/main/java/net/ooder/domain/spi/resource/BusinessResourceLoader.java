package net.ooder.domain.spi.resource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;

/**
 * ★ 2026-10-07（G6 数据面外置）：{@link BusinessResourceSource} 的**容错装载器**。
 *
 * <h3>容错口径（与平台既有 {@code SpiLoader} 同范式）</h3>
 * <ol>
 *   <li><b>逐 provider 隔离</b>：{@code ServiceConfigurationError} 继承 {@link Error}，
 *       {@code catch (Exception)} 抓不住；单个实现失败不得影响其余；</li>
 *   <li><b>永不外抛</b>：任何异常只记入 {@link Result#failures()}；</li>
 *   <li><b>可诊断</b>：把"provider 数 / 命中来源 / 失败摘要"回传调用方自行落日志
 *       （本模块**零依赖**，不引入 slf4j）。</li>
 * </ol>
 *
 * <h3>典型用法</h3>
 * <pre>
 *   BusinessResourceLoader.Result r =
 *       BusinessResourceLoader.load(BusinessResourceSource.RESOURCE_DOMAIN_REGISTRY);
 *   if (!r.failures().isEmpty()) { log.warn("... {}", r.failures()); }
 *   for (String path : r.paths()) { ... }
 * </pre>
 */
public final class BusinessResourceLoader {

    private BusinessResourceLoader() {
    }

    /**
     * 装载某类型的全部业务资源路径（多实现取并集，去重保序）。
     *
     * @param resourceType 资源类型（见 {@link BusinessResourceSource} 常量）；{@code null}/空 → 空结果
     * @return 永不为 {@code null} 的装载结果
     */
    public static Result load(String resourceType) {
        if (resourceType == null || resourceType.trim().isEmpty()) {
            return new Result(Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), 0);
        }
        Set<String> paths = new LinkedHashSet<>();
        List<String> sources = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        int providers = 0;

        // ★ 2026-10-15：**逐 provider 手动迭代 + 单步隔离**。
        //   缺陷（实测 8098）：原 for-each 把整个 ServiceLoader 迭代包在一层 try 里，而
        //   ServiceLoader 的 hasNext()/next() 在某个 provider **实例化失败**时抛
        //   ServiceConfigurationError（如类缺失的 FinanceBusinessResourceSource 在未装载
        //   ooder-biz-finance 的宿主上）⇒ 被外层 catch 捕获 ⇒ **整轮迭代中止**，其余正常 provider
        //   （如表单域 module-build/form-convert/报销组的路由组）**全部丢失**
        //   （日志实证：`business sources=[]`，15 条全来自平台基线）。
        //   修法：每次 hasNext()/next() 单独守卫，坏 provider 只记失败并**继续下一个**，绝不整轮中止。
        java.util.ServiceLoader<BusinessResourceSource> serviceLoader =
            java.util.ServiceLoader.load(BusinessResourceSource.class);
        java.util.Iterator<BusinessResourceSource> iterator = serviceLoader.iterator();
        int guard = 0;
        while (guard++ < 1000) {
            BusinessResourceSource source;
            try {
                if (!iterator.hasNext()) {
                    break;
                }
                source = iterator.next();
            } catch (Throwable t) {
                failures.add("ServiceLoader.next: " + brief(t));
                continue;   // 跳过坏 provider，继续下一个
            }
            if (source == null) {
                continue;
            }
            providers++;
            try {
                Map<String, List<String>> reg = source.registerResources();
                if (reg == null) {
                    continue;
                }
                List<String> list = reg.get(resourceType);
                if (list == null || list.isEmpty()) {
                    continue;
                }
                boolean hit = false;
                for (String p : list) {
                    if (p != null && !p.trim().isEmpty()) {
                        paths.add(p.trim());
                        hit = true;
                    }
                }
                if (hit) {
                    sources.add(source.sourceId());
                }
            } catch (Throwable t) {
                failures.add(briefSourceId(source) + ": " + brief(t));
            }
        }

        return new Result(new ArrayList<>(paths), sources, failures, providers);
    }

    /** 收集所有 provider 声明的资源类型（诊断用；用于发现"登记了但没人消费"的类型）。 */
    public static List<String> allTypes() {
        Set<String> types = new LinkedHashSet<>();
        try {
            for (BusinessResourceSource source : ServiceLoader.load(BusinessResourceSource.class)) {
                if (source == null) {
                    continue;
                }
                try {
                    Map<String, List<String>> reg = source.registerResources();
                    if (reg != null) {
                        types.addAll(reg.keySet());
                    }
                } catch (Throwable ignore) {
                    // 诊断接口容忍失败
                }
            }
        } catch (Throwable ignore) {
            // 诊断接口容忍失败
        }
        return new ArrayList<>(types);
    }

    /**
     * 收集各业务包声明的**知识分类目录名**（{@link BusinessResourceSource#knowledgeCategories()}，多实现取并集）。
     *
     * <p>供 RAG 索引器构建 kbId 白名单，避免 A 基线硬编码业务分类字面量。</p>
     *
     * @return 分类目录名（去重保序）；异常按"能力缺席"处理，永不为 {@code null}
     */
    public static List<String> knowledgeCategories() {
        Set<String> cats = new LinkedHashSet<>();
        try {
            for (BusinessResourceSource source : ServiceLoader.load(BusinessResourceSource.class)) {
                if (source == null) {
                    continue;
                }
                try {
                    List<String> list = source.knowledgeCategories();
                    if (list == null) {
                        continue;
                    }
                    for (String c : list) {
                        if (c != null && !c.trim().isEmpty()) {
                            cats.add(c.trim());
                        }
                    }
                } catch (Throwable ignore) {
                    // 单个 provider 失败已隔离
                }
            }
        } catch (Throwable ignore) {
            // 装载失败按能力缺席
        }
        return new ArrayList<>(cats);
    }

    /** 安全取 provider 标识（{@code sourceId()} 自身抛异常时回退类名，不掩盖原始失败）。 */
    private static String briefSourceId(BusinessResourceSource source) {
        try {
            String id = source.sourceId();
            if (id != null && !id.trim().isEmpty()) {
                return id;
            }
        } catch (Throwable ignore) {
            // 取标识失败 → 回退类名
        }
        return source.getClass().getName();
    }

    private static String brief(Throwable t) {
        String m = String.valueOf(t);
        m = m.replace('\r', ' ').replace('\n', ' ').trim();
        return m.length() > 160 ? m.substring(0, 160) + "…" : m;
    }

    /** 装载结果（不可变）。 */
    public static final class Result {
        private final List<String> paths;
        private final List<String> sources;
        private final List<String> failures;
        private final int providers;

        Result(List<String> paths, List<String> sources, List<String> failures, int providers) {
            this.paths = Collections.unmodifiableList(paths);
            this.sources = Collections.unmodifiableList(sources);
            this.failures = Collections.unmodifiableList(failures);
            this.providers = providers;
        }

        /** 合并后的资源路径（去重保序）。 */
        public List<String> paths() {
            return paths;
        }

        /** 真正登记了该类型的 provider 标识。 */
        public List<String> sources() {
            return sources;
        }

        /** 失败摘要（{@code providerId: 原因}）。 */
        public List<String> failures() {
            return failures;
        }

        /** 参与遍历的 provider 总数（不区分是否登记了该类型）。 */
        public int providerCount() {
            return providers;
        }

        public boolean isEmpty() {
            return paths.isEmpty();
        }

        @Override
        public String toString() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("paths", paths);
            m.put("sources", sources);
            m.put("providers", providers);
            m.put("failures", failures);
            return m.toString();
        }
    }
}
