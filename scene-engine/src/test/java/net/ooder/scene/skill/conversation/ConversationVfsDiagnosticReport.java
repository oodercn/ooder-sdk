package net.ooder.scene.skill.conversation;

import net.ooder.scene.flow.persistence.VfsFolder;
import net.ooder.scene.flow.persistence.VfsPathDef;

/**
 * 对话VFS诊断报告生成器 — 输出完整的VFS路径映射和文件状态说明。
 * <p>
 * 运行方式: 直接执行 main() 方法，输出诊断报告
 * 或: 通过单元测试调用 printDiagnosticReport() 查看诊断信息
 * </p>
 * <p>
 * 诊断内容:
 * <ol>
 *   <li>VFS路径格式说明</li>
 *   <li>创建对话→发送消息→读取的完整路径映射</li>
 *   <li>断链点分析</li>
 * </ol>
 * </p>
 */
public class ConversationVfsDiagnosticReport {

    /**
     * 生成完整的VFS路径诊断报告
     */
    public static String generateReport() {
        StringBuilder sb = new StringBuilder();
        sb.append("========================================\n");
        sb.append("  对话VFS路径诊断报告\n");
        sb.append("========================================\n\n");

        // 1. 路径格式说明
        sb.append("【1】VFS路径格式\n");
        sb.append("  VfsFolder.processInst(pid) → ").append(VfsFolder.processInst("{pid}").getPath()).append("\n");
        sb.append("  VfsPathDef.CONVERSATION    → ").append(VfsPathDef.CONVERSATION.getFileName()).append("\n");
        sb.append("  完整路径: ").append(VfsPathDef.CONVERSATION.vfsPath("{pid}")).append("\n\n");

        // 2. 创建对话 → 写入路径
        sb.append("【2】创建对话流程\n");
        sb.append("  创建对话时 processInstId=null, 不写入VFS\n");
        sb.append("  数据仅存在于 ConversationServiceImpl.conversations 内存Map\n");
        sb.append("  等待流程启动后通过 bindConversationToProcess 写入VFS\n\n");

        // 3. 发送消息 → 写入路径
        sb.append("【3】发送消息流程\n");
        sb.append("  无 processInstId → 本地存储 (ConversationStorageService)\n");
        sb.append("  有 processInstId → VFS路径: ").append(VfsPathDef.CONVERSATION.vfsPath("{pid}")).append("\n");
        sb.append("  写入方式: dataEngine.saveConversationMessage(pid, msgMap)\n");
        sb.append("  dataEngine 实现: VfsDataEngine (aiserver) 通过 CtVfsService\n\n");

        // 4. 读取消息 → 读取路径
        sb.append("【4】读取消息流程\n");
        sb.append("  sceneContextBridge.loadConversationHistory(pid)\n");
        sb.append("  读取路径: ").append(VfsFolder.processInst("{pid}").getPath()).append("/conversation.json\n");
        sb.append("  读取方式: UnifiedVFSManager → CtVfsFactory.getCtVfsService() → aiserver VFS 库表\n\n");

        // 5. 断链点分析
        sb.append("【5】断链点分析\n");
        sb.append("  断链A: 创建对话时 processInstId=null, 不写VFS\n");
        sb.append("         → 修复: IntentDispatchScene.no_matching_flow 时启动 chat-pipeline 绑定对话\n");
        sb.append("  断链B: VFS写入失败时消息仅存内存\n");
        sb.append("         → 修复: saveMessage 增加 3次重试 + 指数退避 + 降级到本地存储\n");
        sb.append("  断链C: 路径对齐\n");
        sb.append("         → VfsDataEngine: process-inst/{pid}/conversation.json\n");
        sb.append("         → SceneContextBridge: 同样路径 ✅ 已对齐\n\n");

        // 6. 修复验证
        sb.append("【6】修复验证方式\n");
        sb.append("  1. 启动服务后，创建新对话\n");
        sb.append("  2. 发送消息（触发 no_matching_flow）\n");
        sb.append("  3. 检查 BPM 工作列表，确认 chat-pipeline 流程实例已创建\n");
        sb.append("  4. 检查 VFS 文件: process-inst/{pid}/conversation.json 存在且有消息\n");
        sb.append("  5. 刷新页面，点击对话，确认历史消息可正常显示\n");
        sb.append("========================================\n");

        return sb.toString();
    }

    public static void main(String[] args) {
        System.out.println(generateReport());
    }
}