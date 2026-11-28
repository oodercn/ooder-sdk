package net.ooder.scene.flow.persistence;

import net.ooder.sdk.context.VfsSegment;

/**
 * VFS文件夹抽象 — 统一VFS路径访问和读写权限控制。
 *
 * <p>核心设计原则：</p>
 * <ul>
 *   <li>流程定义（ProcessDef）: 静态只读 — isWritable()=false</li>
 *   <li>流程实例（ProcessInst）: 所有流程参与者可读写 — isWritable()=true</li>
 *   <li>活动实例（ActivityInst）: 只有当前活动参与者可读写 — isWritable()取决于权限</li>
 *   <li>历史记录（History）: 可增量写和读 — isWritable()=true, isAppendOnly()=true</li>
 * </ul>
 *
 * <p>VFS目录结构对齐：</p>
 * <pre>
 * {vfsRoot}/
 *   process-def/{flowDefId}/                    — 流程定义（只读）
 *     definition.json
 *     tools.json
 *     prompt.md
 *     activities/{activityId}/prompt.md
 *   process-inst/{processInstId}/               — 流程实例（读写）
 *     context/
 *       system.json
 *       process.json
 *       working.json
 *     activities/{activityId}/                  — 活动实例（参与者读写）
 *       working.json
 *       history.json
 *       output.json
 *       scene-group/{sceneGroupId}/             — SG生命周期信息（v4新增）
 *         definition.json
 *         status.json
 *         audit-log.json
 *         snapshots/
 *     history/{historyId}/                      — 历史记录（增量写）
 *     knowledge/
 *       flow-knowledge.json
 *     archive/                                  — 归档
 *     .nlp-cache/
 *   shared/                                     — 共享区域
 * </pre>
 */
public class VfsFolder {

    // ===== T2-2：路径目录名常量（唯一来源；全仓不得再写字面量）=====

    /** 流程实例根目录名 */
    public static final String DIR_PROCESS_INST = "process-inst";
    /** 流程定义根目录名 */
    public static final String DIR_PROCESS_DEF = "process-def";
    /** 活动子目录名 */
    public static final String DIR_ACTIVITIES = "activities";
    /** 上下文子目录名 */
    public static final String DIR_CONTEXT = "context";
    /** 产出物子目录名 */
    public static final String DIR_ARTIFACTS = "artifacts";
    /** 知识缓存目录名 */
    public static final String DIR_KNOWLEDGE_CACHE = ".nlp-cache";
    /** 活动实例（旧命名，history 迁移期仍在用）目录名 */
    public static final String DIR_ACTIVITY_INST = "activity-inst";

    /**
     * VFS文件夹类型 — 决定读写权限，并**声明其唯一对应的地址段**。
     *
     * <p>T2-2（2026-09-12）：{@link VfsSegment} 由构造器强制传入 —— 新增文件夹类型必须
     * 显式声明段归属，**编译期即保证映射完备**（不可能漏项或返回 null）。</p>
     */
    public enum FolderType {
        /** 流程定义 — 静态只读 */
        PROCESS_DEF(false, false, VfsSegment.DEF),
        /** 活动定义 — 静态只读 */
        ACTIVITY_DEF(false, false, VfsSegment.DEF_ACT),
        /** 流程实例 — 所有参与者可读写 */
        PROCESS_INST(true, false, VfsSegment.INST),
        /** 活动实例 — 当前活动参与者可读写 */
        ACTIVITY_INST(true, false, VfsSegment.ACT),
        /** 活动历史 — 增量写和读 */
        ACTIVITY_HISTORY(true, true, VfsSegment.INST_SNAP),
        /** 知识缓存 — 可读写 */
        KNOWLEDGE_CACHE(true, false, VfsSegment.INST_KNOW),
        /** 归档 — 可读写 */
        ARCHIVE(true, false, VfsSegment.ARCH),
        /** 共享 — 可读写 */
        SHARED(true, false, VfsSegment.SHARED),
        /** 临时文件 — 可读写 */
        TEMP(true, false, VfsSegment.TMP),
        /** 场景组生命周期 — 可读写 */
        SCENE_GROUP(true, false, VfsSegment.SG),
        /** 产出物目录（按作用域）— 可读写 */
        ARTIFACTS(true, false, VfsSegment.INST_ART),
        /** 流程实例上下文目录（context/{layer}.json 的父目录）— 可读写 */
        INSTANCE_CONTEXT(true, false, VfsSegment.INST_CTX);

        private final boolean writable;
        private final boolean appendOnly;
        private final VfsSegment segment;

        FolderType(boolean writable, boolean appendOnly, VfsSegment segment) {
            this.writable = writable;
            this.appendOnly = appendOnly;
            this.segment = segment;
        }

        public boolean isWritable() { return writable; }
        public boolean isAppendOnly() { return appendOnly; }

        /** 本文件夹类型对应的唯一地址段（T2-2）。 */
        public VfsSegment segment() { return segment; }
    }

    /** VFS相对路径（不含根目录前缀） */
    private final String path;

    /** 文件夹类型 */
    private final FolderType folderType;

    /** 所属流程实例ID（可选，用于权限校验） */
    private final String processInstId;

    /** 所属活动实例ID（可选，用于权限校验） */
    private final String activityInstId;

    /** 所属流程定义ID（可选，用于只读定位） */
    private final String flowDefinitionId;

    private VfsFolder(Builder builder) {
        this.path = builder.path;
        this.folderType = builder.folderType;
        this.processInstId = builder.processInstId;
        this.activityInstId = builder.activityInstId;
        this.flowDefinitionId = builder.flowDefinitionId;
    }

    // ===== 路径访问 =====

    /** 获取VFS相对路径 */
    public String getPath() { return path; }

    /** 获取子文件VFS路径 */
    public String file(String fileName) {
        return path + "/" + fileName;
    }

    /** 获取子文件夹VfsFolder（继承权限） */
    public VfsFolder subFolder(String folderName, FolderType type) {
        return new Builder()
            .path(path + "/" + folderName)
            .folderType(type)
            .processInstId(processInstId)
            .activityInstId(activityInstId)
            .flowDefinitionId(flowDefinitionId)
            .build();
    }

    // ===== 权限检查 =====

    /** 是否可写 */
    public boolean isWritable() { return folderType.isWritable(); }

    /** 是否只允许追加 */
    public boolean isAppendOnly() { return folderType.isAppendOnly(); }

    /** 是否只读 */
    public boolean isReadOnly() { return !folderType.isWritable(); }

    // ===== 身份信息 =====

    public FolderType getFolderType() { return folderType; }
    public String getProcessInstId() { return processInstId; }
    public String getActivityInstId() { return activityInstId; }
    public String getFlowDefinitionId() { return flowDefinitionId; }

    // ===== 工厂方法 =====

    /**
     * 流程定义根目录 — 只读
     * 路径: process-def/{flowDefId}
     */
    public static VfsFolder processDef(String flowDefId) {
        // ★ 2026-08-28 路径修复: flowDefId 为空(读取流程注册表根目录)时不得带尾斜杠，
        //   否则 file("flow-registry.json") 会拼出 process-def//flow-registry.json 双斜杠路径，
        //   导致 VFS getFileByPath 查找失败(流程定义加载为 0)。
        String basePath = (flowDefId == null || flowDefId.isEmpty())
                ? DIR_PROCESS_DEF
                : DIR_PROCESS_DEF + "/" + flowDefId;
        return new Builder()
            .path(basePath)
            .folderType(FolderType.PROCESS_DEF)
            .flowDefinitionId(flowDefId)
            .build();
    }

    /**
     * 活动定义目录 — 只读
     * 路径: process-def/{flowDefId}/activities/{activityId}
     */
    public static VfsFolder activityDef(String flowDefId, String activityId) {
        return new Builder()
            .path(DIR_PROCESS_DEF + "/" + flowDefId + "/" + DIR_ACTIVITIES + "/" + activityId)
            .folderType(FolderType.ACTIVITY_DEF)
            .flowDefinitionId(flowDefId)
            .activityInstId(activityId)
            .build();
    }

    /**
     * 流程实例根目录 — 读写
     * 路径: process-inst/{processInstId}
     */
    public static VfsFolder processInst(String processInstId) {
        return new Builder()
            .path(DIR_PROCESS_INST + "/" + processInstId)
            .folderType(FolderType.PROCESS_INST)
            .processInstId(processInstId)
            .build();
    }

    /**
     * 活动实例目录 — 当前参与者读写
     * 路径: process-inst/{processInstId}/activities/{activityId}
     */
    public static VfsFolder activityInst(String processInstId, String activityId) {
        return new Builder()
            .path(DIR_PROCESS_INST + "/" + processInstId + "/" + DIR_ACTIVITIES + "/" + activityId)
            .folderType(FolderType.ACTIVITY_INST)
            .processInstId(processInstId)
            .activityInstId(activityId)
            .build();
    }

    /**
     * 活动历史目录 — 增量写
     * 路径: process-inst/{processInstId}/history/{historyId}
     */
    public static VfsFolder activityHistory(String processInstId, String historyId) {
        return new Builder()
            .path(DIR_PROCESS_INST + "/" + processInstId + "/history/" + historyId)
            .folderType(FolderType.ACTIVITY_HISTORY)
            .processInstId(processInstId)
            .activityInstId(historyId)
            .build();
    }

    /**
     * 知识缓存目录 — 读写
     * 路径: process-inst/{processInstId}/.nlp-cache
     */
    public static VfsFolder knowledgeCache(String processInstId) {
        return new Builder()
            .path(DIR_PROCESS_INST + "/" + processInstId + "/" + DIR_KNOWLEDGE_CACHE)
            .folderType(FolderType.KNOWLEDGE_CACHE)
            .processInstId(processInstId)
            .build();
    }

    /**
     * 归档目录 — 读写
     * 路径: process-inst/{processInstId}/archive
     */
    public static VfsFolder archive(String processInstId) {
        return new Builder()
            .path(DIR_PROCESS_INST + "/" + processInstId + "/archive")
            .folderType(FolderType.ARCHIVE)
            .processInstId(processInstId)
            .build();
    }

    /**
     * 共享目录 — 读写
     * 路径: shared/{scope}
     */
    public static VfsFolder shared(String scope) {
        return new Builder()
            .path("shared/" + scope)
            .folderType(FolderType.SHARED)
            .build();
    }

    /**
     * 临时目录 — 读写
     * 路径: process-inst/{processInstId}/temp
     */
    public static VfsFolder temp(String processInstId) {
        return new Builder()
            .path(DIR_PROCESS_INST + "/" + processInstId + "/temp")
            .folderType(FolderType.TEMP)
            .processInstId(processInstId)
            .build();
    }

    /**
     * 场景组目录 — 读写
     * 路径: process-inst/{processInstId}/activities/{activityId}/scene-group/{sceneGroupId}
     */
    public static VfsFolder sceneGroup(String processInstId, String activityId, String sceneGroupId) {
        return new Builder()
            .path(DIR_PROCESS_INST + "/" + processInstId + "/" + DIR_ACTIVITIES + "/" + activityId + "/scene-group/" + sceneGroupId)
            .folderType(FolderType.SCENE_GROUP)
            .processInstId(processInstId)
            .activityInstId(activityId)
            .build();
    }

    // ===== T2-2：产出物 / 上下文 / 活动实例的权威工厂 =====

    /**
     * 产出物目录（按作用域）— 读写
     * 路径: process-inst/{scope}/artifacts
     *
     * <p>{@code scope} 是产出物归属域（如 designer / docview / bpm / nlp-build /
     * deep-design / svg-deep-design / page-debug / patent-review），
     * 与真实 processInstId 共用 {@code process-inst} 根目录前缀。</p>
     */
    public static VfsFolder artifacts(String scope) {
        return new Builder()
            .path(DIR_PROCESS_INST + "/" + scope + "/" + DIR_ARTIFACTS)
            .folderType(FolderType.ARTIFACTS)
            .processInstId(scope)
            .build();
    }

    /**
     * 流程实例上下文目录 — 读写
     * 路径: process-inst/{processInstId}/context
     */
    public static VfsFolder instanceContext(String processInstId) {
        return new Builder()
            .path(DIR_PROCESS_INST + "/" + processInstId + "/" + DIR_CONTEXT)
            .folderType(FolderType.INSTANCE_CONTEXT)
            .processInstId(processInstId)
            .build();
    }

    /**
     * 活动实例目录的**相对**路径名（用于 createSubFolder 等相对场景）。
     * 形如 {@code activities/{activityId}}
     */
    public static String relativeActivityInst(String activityId) {
        return DIR_ACTIVITIES + "/" + activityId;
    }

    /**
     * 活动实例上下文文件（旧 String 接口用）。
     * 路径: process-inst/{processInstId}/activity-inst/{activityId}/context.json
     */
    public static String activityInstContextFile(String processInstId, String activityId) {
        return DIR_PROCESS_INST + "/" + processInstId + "/" + DIR_ACTIVITY_INST
                + "/" + activityId + "/" + DIR_CONTEXT + ".json";
    }

    /**
     * 活动实例目录模板（供 LLM 路径索引展示，非真实地址）。
     * 路径: process-inst/{processInstId}/activities/{activityId}/
     */
    public static String activityInstPattern(String processInstId) {
        return DIR_PROCESS_INST + "/" + processInstId + "/" + DIR_ACTIVITIES + "/{activityId}/";
    }

    // ===== Builder =====

    public static class Builder {
        private String path;
        private FolderType folderType = FolderType.PROCESS_INST;
        private String processInstId;
        private String activityInstId;
        private String flowDefinitionId;

        public Builder path(String path) { this.path = path; return this; }
        public Builder folderType(FolderType folderType) { this.folderType = folderType; return this; }
        public Builder processInstId(String processInstId) { this.processInstId = processInstId; return this; }
        public Builder activityInstId(String activityInstId) { this.activityInstId = activityInstId; return this; }
        public Builder flowDefinitionId(String flowDefinitionId) { this.flowDefinitionId = flowDefinitionId; return this; }

        public VfsFolder build() {
            if (path == null || path.isEmpty()) {
                throw new IllegalArgumentException("VfsFolder path cannot be null or empty");
            }
            return new VfsFolder(this);
        }
    }

    @Override
    public String toString() {
        return "VfsFolder[" + folderType + ":" + path + "]";
    }
}
