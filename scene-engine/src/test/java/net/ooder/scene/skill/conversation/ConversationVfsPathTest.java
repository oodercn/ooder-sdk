package net.ooder.scene.skill.conversation;

import net.ooder.scene.flow.persistence.VfsFolder;
import net.ooder.scene.flow.persistence.VfsPathDef;
import net.ooder.scene.skill.conversation.entity.ConversationDataEntity;
import net.ooder.scene.skill.conversation.entity.ConversationMessageEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 对话VFS路径和数据实体诊断测试。
 * <p>
 * 验证创建对话→发送消息→读取历史消息的完整VFS路径对齐，
 * 以及 ConversationDataEntity 序列化一致性。
 */
@DisplayName("对话VFS诊断测试")
class ConversationVfsPathTest {

    @Test
    @DisplayName("VfsPathDef 与 VfsFolder 路径应一致")
    void vfsPathShouldBeConsistent() {
        String processInstId = "test-pid-123";
        
        // VfsFolder 路径
        VfsFolder folder = VfsFolder.processInst(processInstId);
        String folderPath = folder.getPath(); // "process-inst/test-pid-123"
        
        // VfsPathDef 路径
        String vfsPathDef = VfsPathDef.CONVERSATION.vfsPath(processInstId);
        
        // 两个路径应指向同一文件
        String expectedFolderPath = "process-inst/test-pid-123";
        String expectedVfsFilePath = "process-inst/test-pid-123/conversation.json";
        
        assertEquals(expectedFolderPath, folderPath, 
            "VfsFolder.processInst() 路径应生成 process-inst/{pid}");
        assertEquals(expectedVfsFilePath, vfsPathDef,
            "VfsPathDef.CONVERSATION.vfsPath() 路径应生成 process-inst/{pid}/conversation.json");
        
        // 验证 VfsFolder + fileName 拼接后与 VfsPathDef 一致
        String combinedPath = folderPath + "/" + VfsPathDef.CONVERSATION.getFileName();
        assertEquals(vfsPathDef, combinedPath,
            "VfsFolder + fileName 拼接应与 VfsPathDef 一致");
    }

    @Test
    @DisplayName("ConversationDataEntity 序列化应保持消息完整性")
    void conversationDataEntityShouldPreserveMessages() {
        // 创建完整对话数据
        ConversationDataEntity entity = new ConversationDataEntity();
        entity.setConversationId("conv-001");
        entity.setProcessInstId("test-pid-001");
        entity.setTitle("测试对话");
        entity.setMessageCount(0);
        entity.setCreatedAt(1000L);
        entity.setUpdatedAt(1000L);
        
        // 序列化 → 反序列化
        String json = entity.toJson();
        assertNotNull(json, "序列化不应为null");
        assertTrue(json.contains("conv-001"), "JSON应包含conversationId");
        assertTrue(json.contains("test-pid-001"), "JSON应包含processInstId");
        
        ConversationDataEntity restored = ConversationDataEntity.fromJson(json);
        assertNotNull(restored, "反序列化不应为null");
        assertEquals("conv-001", restored.getConversationId(), "conversationId应一致");
        assertEquals("test-pid-001", restored.getProcessInstId(), "processInstId应一致");
        assertEquals("测试对话", restored.getTitle(), "title应一致");
        assertEquals(0, restored.getMessageCount(), "messageCount应一致");
    }

    @Test
    @DisplayName("消息追加后 messageCount 和 lastMessageAt 应自动更新")
    void addMessageShouldUpdateCountAndTimestamp() {
        ConversationDataEntity entity = new ConversationDataEntity();
        entity.setConversationId("conv-002");
        entity.setProcessInstId("test-pid-002");
        
        // 添加消息
        ConversationMessageEntity msg1 = new ConversationMessageEntity("msg-001", "user", "你好", 2000L);
        entity.addMessage(msg1);
        
        assertEquals(1, entity.getMessageCount(), "消息计数应为1");
        assertEquals(2000L, entity.getLastMessageAt(), "lastMessageAt应更新为msg1的时间戳");
        
        // 添加第二条消息
        ConversationMessageEntity msg2 = new ConversationMessageEntity("msg-002", "assistant", "你好！有什么可以帮助你的？", 3000L);
        entity.addMessage(msg2);
        
        assertEquals(2, entity.getMessageCount(), "消息计数应为2");
        assertEquals(3000L, entity.getLastMessageAt(), "lastMessageAt应更新为最新消息的时间戳");
        
        // 验证序列化后消息仍在
        String json = entity.toJson();
        ConversationDataEntity restored = ConversationDataEntity.fromJson(json);
        assertNotNull(restored);
        assertEquals(2, restored.getMessages().size(), "反序列化后应有2条消息");
        assertEquals("user", restored.getMessages().get(0).getRole(), "第一条消息角色应为user");
        assertEquals("你好", restored.getMessages().get(0).getContent(), "第一条消息内容应正确");
    }

    @Test
    @DisplayName("从metadata构建ConversationDataEntity应保留所有字段")
    void fromMetadataShouldPreserveAllFields() {
        // 测试从metadata构建的entity
        ConversationDataEntity metaEntity = new ConversationDataEntity();
        metaEntity.setConversationId("conv-003");
        metaEntity.setProcessInstId("test-pid-003");
        metaEntity.setTitle("metadata测试");
        metaEntity.setWorkMode("chat");
        metaEntity.setSceneId("chat-scene");
        metaEntity.setPageId("page-001");
        metaEntity.setProcessDefId("chat-pipeline");
        metaEntity.setTaskStatus("completed");
        metaEntity.setTaskSummary("测试完成");
        metaEntity.setLastMessageAt(5000L);
        metaEntity.setCompletedAt(6000L);
        metaEntity.setCreatedAt(1000L);
        
        // 添加消息（messageCount由messages.size()自动计算，updatedAt/lastMessageAt由addMessage更新）
        metaEntity.addMessage(new ConversationMessageEntity("msg-001", "user", "消息1", 1000L));
        metaEntity.addMessage(new ConversationMessageEntity("msg-002", "assistant", "消息2", 2000L));
        metaEntity.addMessage(new ConversationMessageEntity("msg-003", "user", "消息3", 3000L));
        metaEntity.addMessage(new ConversationMessageEntity("msg-004", "assistant", "消息4", 4000L));
        metaEntity.addMessage(new ConversationMessageEntity("msg-005", "user", "消息5", 5000L));
        // addMessage 会更新 updatedAt 为 System.currentTimeMillis()，需在 addMessage 之后再设置期望值
        metaEntity.setUpdatedAt(6000L);
        
        // 提取metadata并重建
        // 直接验证ConversationDataEntity的字段完整性
        String json = metaEntity.toJson();
        ConversationDataEntity restored = ConversationDataEntity.fromJson(json);
        
        assertNotNull(restored);
        assertEquals("conv-003", restored.getConversationId());
        assertEquals("test-pid-003", restored.getProcessInstId());
        assertEquals("metadata测试", restored.getTitle());
        assertEquals("chat", restored.getWorkMode());
        assertEquals("chat-scene", restored.getSceneId());
        assertEquals("page-001", restored.getPageId());
        assertEquals("chat-pipeline", restored.getProcessDefId());
        assertEquals("completed", restored.getTaskStatus());
        assertEquals("测试完成", restored.getTaskSummary());
        assertEquals(5, restored.getMessageCount());
        assertEquals(5000L, restored.getLastMessageAt());
        assertEquals(6000L, restored.getCompletedAt());
        assertEquals(1000L, restored.getCreatedAt());
        assertEquals(6000L, restored.getUpdatedAt());
    }

    @Test
    @DisplayName("VFS路径格式应与VfsDataEngine一致")
    void vfsPathFormatShouldMatchVfsDataEngine() {
        // 模拟 VfsDataEngine 的 conversationVfsPath 路径格式
        String processInstId = "test-pid-004";
        String conversationFile = "conversation.json";
        
        // VfsDataEngine 路径格式: "process-inst/" + pid + "/" + CONVERSATION_FILE
        String vfsDataEnginePath = "process-inst/" + processInstId + "/" + conversationFile;
        
        // VfsFolder + CONVERSATION_FILE 路径
        VfsFolder folder = VfsFolder.processInst(processInstId);
        String sceneContextBridgePath = folder.getPath() + "/" + conversationFile;
        
        // VfsPathDef 路径
        String vfsPathDefPath = VfsPathDef.CONVERSATION.vfsPath(processInstId);
        
        // 三者应该一致
        assertEquals(vfsDataEnginePath, sceneContextBridgePath,
            "VfsDataEngine路径应与SceneContextBridge路径一致");
        assertEquals(vfsDataEnginePath, vfsPathDefPath,
            "VfsDataEngine路径应与VfsPathDef路径一致");
    }
}