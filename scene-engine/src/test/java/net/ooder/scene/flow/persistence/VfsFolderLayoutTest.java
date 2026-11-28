package net.ooder.scene.flow.persistence;

import net.ooder.sdk.context.VfsSegment;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * T2-2 物理布局锁定（非破坏性收敛的验收依据）。
 *
 * <p>T2-2 把全仓硬编码 VFS 路径字面量收敛到 {@link VfsFolder} / {@link VfsPathDef}
 * 这一唯一映射点，但**明确不改变磁盘上的既有路径字符串**（决策 A1）。
 * 因此本测试逐条断言工厂输出的完整字符串：任何一次"顺手改布局"都会在此失败。</p>
 *
 * <p>键模型决策（V1 实例级寻址）：实例级会话文件（{@code conversation*.json} /
 * {@code predecessor-ref.json}）继续由 {@code processInstId} 定位，
 * 不引入 piId→convId 解析依赖，也不新增段。</p>
 */
class VfsFolderLayoutTest {

    // ===== 目录名常量（唯一来源）=====

    @Test
    @DisplayName("目录名常量：与既有物理布局一致")
    void directoryNameConstants() {
        assertEquals("process-inst", VfsFolder.DIR_PROCESS_INST);
        assertEquals("process-def", VfsFolder.DIR_PROCESS_DEF);
        assertEquals("activities", VfsFolder.DIR_ACTIVITIES);
        assertEquals("context", VfsFolder.DIR_CONTEXT);
        assertEquals("artifacts", VfsFolder.DIR_ARTIFACTS);
        assertEquals(".nlp-cache", VfsFolder.DIR_KNOWLEDGE_CACHE);
        assertEquals("activity-inst", VfsFolder.DIR_ACTIVITY_INST);
    }

    // ===== 流程定义（只读）=====

    @Test
    @DisplayName("流程定义：process-def 根 / 版本目录 / 活动定义目录")
    void processDefinitionPaths() {
        assertEquals("process-def", VfsFolder.processDef(null).getPath());
        assertEquals("process-def", VfsFolder.processDef("").getPath());
        assertEquals("process-def/flow_a", VfsFolder.processDef("flow_a").getPath());
        assertEquals("process-def/flow_a/activities/act_1",
                VfsFolder.activityDef("flow_a", "act_1").getPath());
    }

    // ===== 流程实例（读写）=====

    @Test
    @DisplayName("流程实例：根目录 / 实例级文件 / 上下文目录")
    void processInstancePaths() {
        assertEquals("process-inst/pi_1", VfsFolder.processInst("pi_1").getPath());
        assertEquals("process-inst/pi_1/conversation.json",
                VfsFolder.processInst("pi_1").file("conversation.json"));
        assertEquals("process-inst/pi_1/context", VfsFolder.instanceContext("pi_1").getPath());
        assertEquals("process-inst/pi_1/context/working.json",
                VfsFolder.instanceContext("pi_1").file("working.json"));
        assertEquals("process-inst/pi_1/.nlp-cache", VfsFolder.knowledgeCache("pi_1").getPath());
        assertEquals("process-inst/pi_1/archive", VfsFolder.archive("pi_1").getPath());
        assertEquals("process-inst/pi_1/temp", VfsFolder.temp("pi_1").getPath());
    }

    // ===== 活动实例 / 历史 / 场景组 =====

    @Test
    @DisplayName("活动实例：目录 / 相对目录名 / 历史快照 / 场景组")
    void activityPaths() {
        assertEquals("process-inst/pi_1/activities/act_1",
                VfsFolder.activityInst("pi_1", "act_1").getPath());
        assertEquals("activities/act_1", VfsFolder.relativeActivityInst("act_1"));
        assertEquals("process-inst/pi_1/history/h_1",
                VfsFolder.activityHistory("pi_1", "h_1").getPath());
        assertEquals("process-inst/pi_1/activities/act_1/scene-group/sg_1",
                VfsFolder.sceneGroup("pi_1", "act_1", "sg_1").getPath());
    }

    // ===== T2-2 新增工厂（产出物 / 旧活动实例上下文 / 模板）=====

    @Test
    @DisplayName("产出物目录：process-inst/{scope}/artifacts")
    void artifactsPaths() {
        assertEquals("process-inst/designer/artifacts/a.json",
                VfsFolder.artifacts("designer").file("a.json"));
        assertEquals("process-inst/docview/artifacts/a.md",
                VfsFolder.artifacts("docview").file("a.md"));
        assertEquals("process-inst/nlp-build/artifacts/a.cls.json",
                VfsFolder.artifacts("nlp-build").file("a.cls.json"));
        assertEquals("process-inst/svg-deep-design/artifacts/a.svg",
                VfsFolder.artifacts("svg-deep-design").file("a.svg"));
    }

    @Test
    @DisplayName("旧 String 接口：activity-inst 上下文文件 / 活动目录模板")
    void legacyStringPaths() {
        assertEquals("process-inst/pi_1/activity-inst/act_1/context.json",
                VfsFolder.activityInstContextFile("pi_1", "act_1"));
        assertEquals("process-inst/pi_1/activities/{activityId}/",
                VfsFolder.activityInstPattern("pi_1"));
    }

    // ===== 段归属（语义分类，编译期已强制完善）=====

    @Test
    @DisplayName("FolderType 段归属：新增类型也必须声明段（映射完备）")
    void folderTypeSegmentMapping() {
        assertEquals(VfsSegment.INST, VfsFolder.FolderType.PROCESS_INST.segment());
        assertEquals(VfsSegment.DEF, VfsFolder.FolderType.PROCESS_DEF.segment());
        assertEquals(VfsSegment.ACT, VfsFolder.FolderType.ACTIVITY_INST.segment());
        assertEquals(VfsSegment.INST_ART, VfsFolder.FolderType.ARTIFACTS.segment());
        assertEquals(VfsSegment.INST_CTX, VfsFolder.FolderType.INSTANCE_CONTEXT.segment());
        assertEquals(VfsSegment.SG, VfsFolder.FolderType.SCENE_GROUP.segment());
    }

    // ===== V1 键模型：实例级会话文件仍由 processInstId 定位 =====

    @Test
    @DisplayName("V1 键模型：VfsPathDef 五个实例级文件路径不变")
    void instanceLevelConversationFiles() {
        assertEquals("process-inst/pi_1/conversation.json",
                VfsPathDef.CONVERSATION.vfsPath("pi_1"));
        assertEquals("process-inst/pi_1/conversation-context.json",
                VfsPathDef.CONVERSATION_CONTEXT.vfsPath("pi_1"));
        assertEquals("process-inst/pi_1/conversation-result.json",
                VfsPathDef.CONVERSATION_RESULT.vfsPath("pi_1"));
        assertEquals("process-inst/pi_1/conversation-history.json",
                VfsPathDef.CONVERSATION_HISTORY.vfsPath("pi_1"));
        assertEquals("process-inst/pi_1/predecessor-ref.json",
                VfsPathDef.PREDECESSOR_REF.vfsPath("pi_1"));
    }
}
