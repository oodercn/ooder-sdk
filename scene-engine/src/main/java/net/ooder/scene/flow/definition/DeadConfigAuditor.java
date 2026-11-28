package net.ooder.scene.flow.definition;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * ★ DEAD-CONFIG-001 离线批量巡检（只读 CLI）。
 *
 * <p><b>为什么需要</b>：运行期审计是<b>懒触发</b>——只在某个定义首次被加载时响。
 * 从未被加载过的定义（平时没人跑的流程）里的死配置永远发现不了。本入口一次扫全量目录，
 * 让"没人跑的那几条"也能被看清。</p>
 *
 * <p><b>只读</b>：不修改 definition.json、不写回、不参与启动、不阻塞流程；平时零开销。</p>
 *
 * <p>判据与运行期完全一致（复用 {@link HumanConfigKeyAuditor#isTimeoutLike} /
 * {@link HumanConfigKeyAuditor#isConsumed}），不会出现"CLI 说有问题、线上不 WARN"。</p>
 *
 * <p>用法：</p>
 * <pre>
 * java -cp scene-engine.jar net.ooder.scene.flow.definition.DeadConfigAuditor \
 *      [定义根目录，默认 ./data/skillflow-vfs/process-def] [--log &lt;应用日志文件&gt;]
 * </pre>
 * <p>{@code --log} 用于判定"哪些定义从未被加载过"：读取日志里的
 * {@code [HumanConfigKeyAudit] audited definition=<id>} 留痕；不给则该段标注"未提供日志，不可判定"。</p>
 */
public final class DeadConfigAuditor {

    public static void main(String[] args) {
        String root = "./data/skillflow-vfs/process-def";
        String logFile = null;
        for (int i = 0; i < args.length; i++) {
            if ("--log".equals(args[i]) && i + 1 < args.length) {
                logFile = args[++i];
            } else if (!args[i].startsWith("--")) {
                root = args[i];
            }
        }

        Path rootPath = Paths.get(root);
        if (!Files.isDirectory(rootPath)) {
            System.out.println("[FAIL] 定义根目录不存在: " + rootPath.toAbsolutePath());
            System.exit(2);
            return;
        }

        List<Path> files = new ArrayList<>();
        try (Stream<Path> s = Files.walk(rootPath)) {
            s.filter(p -> p.getFileName().toString().equals("definition.json")).forEach(files::add);
        } catch (Exception e) {
            System.out.println("[FAIL] 遍历目录失败: " + e.getMessage());
            System.exit(3);
            return;
        }
        Collections.sort(files);

        Map<String, List<String>> deadTimeoutByDef = new LinkedHashMap<>();
        Map<String, List<String>> unknownByDef = new LinkedHashMap<>();
        Set<String> allIds = new LinkedHashSet<>();
        int parseErrors = 0;

        for (Path f : files) {
            JSONObject def;
            try (BufferedReader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                def = JSON.parseObject(r.lines().reduce("", (a, b) -> a + b));
            } catch (Exception e) {
                System.out.println("[WARN] 解析失败，已跳过: " + f + " (" + e.getMessage() + ")");
                parseErrors++;
                continue;
            }
            if (def == null) {
                continue;
            }
            String id = def.getString("definitionId");
            if (id == null || id.isEmpty()) {
                id = f.getParent() != null ? f.getParent().getFileName().toString() : f.toString();
            }
            allIds.add(id);
            // 与运行期 getAllActivities() 同口径：顶层 activities + swimLanes[].activities + 内嵌副本
            List<JSONObject> acts = new ArrayList<>();
            collectActivities(def, acts);
            for (JSONObject act : acts) {
                if (act == null || !isHumanActivity(act)) {
                    // 只审 HUMAN 活动：其它类型的 config 由各自执行器消费，套人工行为白名单会误报
                    continue;
                }
                JSONObject cfg = act.getJSONObject("config");
                if (cfg == null) {
                    continue;
                }
                String actId = act.getString("activityId");
                for (String key : cfg.keySet()) {
                    if (HumanConfigKeyAuditor.isConsumed(key)) {
                        continue;
                    }
                    if (HumanConfigKeyAuditor.isTimeoutLike(key)) {
                        deadTimeoutByDef.computeIfAbsent(id, k -> new ArrayList<>())
                            .add(actId + "." + key + "=" + cfg.get(key));
                    } else {
                        unknownByDef.computeIfAbsent(id, k -> new ArrayList<>())
                            .add(actId + "." + key);
                    }
                }
            }
        }

        // ---- 输出 ----
        System.out.println("===== DEAD-CONFIG-001 只读巡检 =====");
        System.out.println("根目录: " + rootPath.toAbsolutePath());
        System.out.println("定义文件: " + files.size() + " 个，解析失败 " + parseErrors + " 个");
        System.out.println();

        System.out.println("-- 一、死配置（超时类，命中即按不存在处理）--");
        int deadTotal = 0;
        for (String id : allIds) {
            List<String> d = deadTimeoutByDef.get(id);
            if (d == null || d.isEmpty()) {
                continue;
            }
            deadTotal += d.size();
            System.out.println("  " + id + "  (" + d.size() + ")");
            for (String x : d) {
                System.out.println("      - " + x);
            }
        }
        if (deadTotal == 0) {
            System.out.println("  （无）");
        }
        System.out.println("  死键合计: " + deadTotal);

        System.out.println();
        System.out.println("-- 二、其它白名单外键（可能由别处消费，仅列出供核对）--");
        int unknownTotal = 0;
        for (String id : allIds) {
            List<String> u = unknownByDef.get(id);
            if (u == null || u.isEmpty()) {
                continue;
            }
            unknownTotal += u.size();
            System.out.println("  " + id + "  (" + u.size() + "): " + u);
        }
        if (unknownTotal == 0) {
            System.out.println("  （无）");
        }
        System.out.println("  其它未识别键合计: " + unknownTotal);

        System.out.println();
        System.out.println("-- 三、加载状态（是否被运行期审计过）--");
        if (logFile == null) {
            System.out.println("  未提供 --log，不可判定。");
            System.out.println("  说明：运行期审计是懒触发，日志里没有 WARN 不等于定义干净，");
            System.out.println("        也可能是该定义从未被加载。");
        } else {
            Set<String> loaded = scanAuditedIds(Paths.get(logFile));
            if (loaded.isEmpty()) {
                System.out.println("  [WARN] 日志中未找到任何 audited 留痕（文件不对/轮转/级别过滤？）: " + logFile);
            }
            List<String> neverLoaded = new ArrayList<>();
            for (String id : allIds) {
                if (!loaded.contains(id)) {
                    neverLoaded.add(id);
                }
            }
            System.out.println("  已加载并审计: " + loaded.size());
            System.out.println("  从未加载: " + neverLoaded.size() + " -> " + neverLoaded);
            System.out.println("  提示：从未加载的定义，其死配置在运行期永远不会 WARN。");
        }
        System.out.println();
        System.out.println("===== 巡检结束（只读，未改动任何文件）=====");
    }

    /** 收集定义内全部活动（顶层 activities + swimLanes[].activities + embeddedActivities，深度≤3） */
    private static void collectActivities(JSONObject def, List<JSONObject> sink) {
        addActivities(def.getJSONArray("activities"), sink, 0);
        JSONArray lanes = def.getJSONArray("swimLanes");
        if (lanes != null) {
            for (int i = 0; i < lanes.size(); i++) {
                JSONObject lane = lanes.getJSONObject(i);
                if (lane != null) {
                    addActivities(lane.getJSONArray("activities"), sink, 0);
                }
            }
        }
    }

    private static void addActivities(JSONArray arr, List<JSONObject> sink, int depth) {
        if (arr == null || depth > 3) {
            return;
        }
        for (int i = 0; i < arr.size(); i++) {
            JSONObject act = arr.getJSONObject(i);
            if (act == null) {
                continue;
            }
            sink.add(act);
            addActivities(act.getJSONArray("embeddedActivities"), sink, depth + 1);
        }
    }

    /** HUMAN 活动判定（定义里既有 agentType=HUMAN，也有 type=HUMAN_AGENT 两种写法） */
    private static boolean isHumanActivity(JSONObject act) {
        String agentType = act.getString("agentType");
        if (agentType != null && !agentType.isEmpty()) {
            return "HUMAN".equalsIgnoreCase(agentType);
        }
        String type = act.getString("type");
        return type != null && type.toUpperCase().startsWith("HUMAN");
    }

    /** 从应用日志里提取 {@code [HumanConfigKeyAudit] audited definition=<id>} 的 id 集合 */
    private static Set<String> scanAuditedIds(Path logPath) {
        Set<String> ids = new LinkedHashSet<>();
        if (!Files.isRegularFile(logPath)) {
            System.out.println("  [WARN] 日志文件不存在: " + logPath.toAbsolutePath());
            return ids;
        }
        String marker = "[HumanConfigKeyAudit] audited definition=";
        try (BufferedReader r = Files.newBufferedReader(logPath, StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null) {
                int i = line.indexOf(marker);
                if (i < 0) {
                    continue;
                }
                String rest = line.substring(i + marker.length()).trim();
                int end = 0;
                while (end < rest.length() && !Character.isWhitespace(rest.charAt(end))) {
                    end++;
                }
                if (end > 0) {
                    ids.add(rest.substring(0, end));
                }
            }
        } catch (Exception e) {
            System.out.println("  [WARN] 读取日志失败: " + e.getMessage());
        }
        return ids;
    }

    private DeadConfigAuditor() {
    }
}
