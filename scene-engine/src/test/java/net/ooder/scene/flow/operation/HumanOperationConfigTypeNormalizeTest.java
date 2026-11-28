package net.ooder.scene.flow.operation;

import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.instance.SwimLaneInstance;
import net.ooder.scene.flow.operation.HumanOperationEngine.HumanOperation;
import net.ooder.scene.flow.operation.HumanOperationEngine.OperationResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ★ PA-17（2026-09-11 属性体系对齐）：集合语义 config 的引擎侧类型归一。
 *
 * <p>背景：面板写入路径依赖前端 {@code _parseListValue} 白名单把逗号串转数组，而引擎读的是
 * {@code instanceof List}。凡不经过面板的写入（设计器保存 / JSON 直写 / 外部导入 / 历史定义）
 * 若存成字符串，白名单校验与 DESIGNER 声明被整段静默跳过 —— 特送目标任意、操作集退回默认。</p>
 *
 * <p>本测试锁定归一后的行为：字符串形态的 {@code operations} / {@code specialSendTargets}
 * 与数组形态等价。</p>
 */
@DisplayName("PA-17 集合语义 config 类型归一：字符串与数组等价")
class HumanOperationConfigTypeNormalizeTest {

    private static final String INST_ID = "inst-pa17-001";
    private static final String ACT_ID = "act_pa17_1";

    private final HumanOperationEngine engine = new HumanOperationEngine();

    private ProcessInstance newFixture(Map<String, Object> actConfig) {
        ActivityDefinition actDef = new ActivityDefinition();
        actDef.setActivityId(ACT_ID);
        actDef.setDisplayName("特送节点");
        actDef.setType(ActivityType.HUMAN);
        actDef.setConfig(actConfig);

        ActivityInstance actInst = new ActivityInstance();
        actInst.setInstanceId(ACT_ID + "-inst");
        actInst.setActivityId(ACT_ID);
        actInst.setStatus(ActivityStatus.PAUSED);
        actInst.setActivityDefinition(actDef);

        ProcessInstance instance = new ProcessInstance();
        instance.setInstanceId(INST_ID);
        instance.setContext(new LinkedHashMap<>());
        SwimLaneInstance lane = new SwimLaneInstance();
        lane.setInstanceId("lane-1");
        lane.addActivity(actInst);
        instance.setSwimLaneInstances(new ArrayList<>(Collections.singletonList(lane)));
        return instance;
    }

    // ===== asStringList 纯函数 =====

    @Test
    @DisplayName("List 原样（含空项剔除）")
    void list_passthrough() {
        List<String> out = HumanOperationEngine.asStringList(
            Arrays.asList("SPECIAL_SEND", "", null, " RETURN "), "operations");
        assertEquals(Arrays.asList("SPECIAL_SEND", "RETURN"), out);
    }

    @Test
    @DisplayName("逗号分隔字符串 → 列表（去空白、剔空项）")
    void comma_string_normalized() {
        assertEquals(Arrays.asList("act_a", "act_b"),
            HumanOperationEngine.asStringList("act_a, act_b ", "specialSendTargets"));
        assertEquals(Collections.singletonList("only"),
            HumanOperationEngine.asStringList("  only  ", "x"));
        assertEquals(Arrays.asList("a", "b", "c"),
            HumanOperationEngine.asStringList("a,,b,  ,c", "x"));
    }

    @Test
    @DisplayName("null / 空白 / \"null\" / 非集合类型 → 空列表（不抛异常）")
    void unusable_values_yield_empty() {
        assertTrue(HumanOperationEngine.asStringList(null, "k").isEmpty());
        assertTrue(HumanOperationEngine.asStringList("   ", "k").isEmpty());
        assertTrue(HumanOperationEngine.asStringList("null", "k").isEmpty());
        assertTrue(HumanOperationEngine.asStringList(123, "k").isEmpty());
    }

    // ===== 行为等价：字符串形态与数组形态一致 =====

    @Test
    @DisplayName("operations 为字符串时 DESIGNER 声明仍生效（此前被静默忽略）")
    void string_operations_still_effective() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("operations", "SPECIAL_SEND");
        ProcessInstance instance = newFixture(config);

        List<HumanOperation> ops = engine.getAvailableOperations(instance, ACT_ID);
        assertTrue(ops.contains(HumanOperation.SPECIAL_SEND),
            "字符串形态的 operations 必须与数组等价，否则 DESIGNER 声明形同虚设");
    }

    @Test
    @DisplayName("specialSendTargets 为字符串时白名单仍然拦截（此前整段被跳过）")
    void string_special_send_targets_still_enforced() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("operations", "SPECIAL_SEND");
        config.put("specialSendTargets", "act_a, act_b");
        ProcessInstance instance = newFixture(config);

        Map<String, Object> allowed = new LinkedHashMap<>();
        allowed.put("targetActivityId", "act_b");
        OperationResult ok = engine.executeOperation(instance, ACT_ID, HumanOperation.SPECIAL_SEND, allowed);
        assertTrue(ok.isSuccess(), ok.getMessage());

        ProcessInstance instance2 = newFixture(config);
        Map<String, Object> denied = new LinkedHashMap<>();
        denied.put("targetActivityId", "act_evil");
        OperationResult fail = engine.executeOperation(instance2, ACT_ID, HumanOperation.SPECIAL_SEND, denied);
        assertFalse(fail.isSuccess(), "不在白名单内的特送目标必须被拒绝");
        assertTrue(fail.getMessage().contains("specialSendTargets"), fail.getMessage());
    }

    @Test
    @DisplayName("数组形态行为不变（零回归）")
    void array_form_unchanged() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("operations", Arrays.asList("SPECIAL_SEND"));
        config.put("specialSendTargets", Arrays.asList("act_a"));
        ProcessInstance instance = newFixture(config);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("targetActivityId", "act_a");
        OperationResult ok = engine.executeOperation(instance, ACT_ID, HumanOperation.SPECIAL_SEND, params);
        assertTrue(ok.isSuccess(), ok.getMessage());
    }
}
