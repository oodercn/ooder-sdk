package net.ooder.scene.skill.conversation.impl;

import net.ooder.scene.audit.AuditService;
import net.ooder.sdk.llm.service.UnifiedLlmService;
import net.ooder.sdk.llm.service.LlmService.ChatRequest;
import net.ooder.sdk.llm.service.LlmService.LlmResponse;
import net.ooder.sdk.llm.model.ChatMessage;
import net.ooder.scene.skill.conversation.*;
import net.ooder.scene.skill.conversation.storage.ConversationStorageService;
import net.ooder.scene.skill.knowledge.*;
import net.ooder.scene.skill.rag.RagApi;
import net.ooder.scene.skill.rag.RagContext;
import net.ooder.scene.skill.rag.RagResult;
import net.ooder.scene.skill.tool.*;
import net.ooder.scene.spi.SceneDataEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 对话服务实现
 *
 * <p>提供多轮对话能力实现。</p>
 *
 * <p>架构层次：应用层 - 智能增强</p>
 *
 * @author ooder
 * @since 2.3
 */
public class ConversationServiceImpl implements ConversationService {

    private static final Logger log = LoggerFactory.getLogger(ConversationServiceImpl.class);

    private static final int MAX_HISTORY_LENGTH = 1000;
    private static final int MAX_CONTEXT_TOKENS = 4000;

    private final KnowledgeBaseService knowledgeBaseService;
    private final RagApi ragPipeline;
    private final ToolRegistry toolRegistry;
    private final ToolOrchestrator toolOrchestrator;
    private final UnifiedLlmService llmService;
    private final AuditService auditService;
    private final ConversationStorageService storageService;
    private final InteractionFeedbackService feedbackService;

    private final Map<String, Conversation> conversations = new ConcurrentHashMap<>();
    private final Map<String, List<Message>> messageHistory = new ConcurrentHashMap<>();
    private final Map<String, ConversationStats> statsMap = new ConcurrentHashMap<>();
    private final Map<String, List<FunctionCallLog>> toolCallLogs = new ConcurrentHashMap<>();

    /** ★ 解耦方案1(2026-07-25): SceneDataEngine SPI — 通过引擎层统一管理对话历史（降级兜底已移除） */
    private SceneDataEngine dataEngine;

    private boolean autoLearn = false;

    public ConversationServiceImpl(KnowledgeBaseService knowledgeBaseService,
                                    RagApi ragPipeline,
                                    ToolRegistry toolRegistry,
                                    ToolOrchestrator toolOrchestrator,
                                    UnifiedLlmService llmService) {
        this(knowledgeBaseService, ragPipeline, toolRegistry, toolOrchestrator, llmService, null, null, null);
    }

    public ConversationServiceImpl(KnowledgeBaseService knowledgeBaseService,
                                    RagApi ragPipeline,
                                    ToolRegistry toolRegistry,
                                    ToolOrchestrator toolOrchestrator,
                                    UnifiedLlmService llmService,
                                    AuditService auditService,
                                    ConversationStorageService storageService,
                                    InteractionFeedbackService feedbackService) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.ragPipeline = ragPipeline;
        this.toolRegistry = toolRegistry;
        this.toolOrchestrator = toolOrchestrator;
        this.llmService = llmService;
        this.auditService = auditService;
        this.storageService = storageService;
        this.feedbackService = feedbackService;

        if (storageService != null) {
            storageService.initialize();
            loadConversationsFromStorage();
        }
    }

    /**
     * ★ 解耦方案1(2026-07-25): 注入 SceneDataEngine — 通过引擎层统一管理对话历史。
     * 由 ooder-pro 集成层通过 ESB 获取 DBDataEngine 实例后注入（DBDataEngine 同时实现 DataEngine 与 SceneDataEngine）。
     * 对话历史通过 SceneDataEngine.saveConversationMessage/loadConversationHistory 统一管理。
     */
    public void setDataEngine(SceneDataEngine dataEngine) {
        this.dataEngine = dataEngine;
        log.info("[ConversationServiceImpl] SceneDataEngine已注入，对话历史通过引擎层管理");
    }

    private void loadConversationsFromStorage() {
        try {
            // ★ 优先通过 dataEngine 从 aiserver 加载对话列表
            if (dataEngine != null) {
                List<Conversation> remoteConversations = dataEngine.loadConversations();
                if (remoteConversations != null && !remoteConversations.isEmpty()) {
                    for (Conversation conv : remoteConversations) {
                        conversations.put(conv.getConversationId(), conv);
                        messageHistory.put(conv.getConversationId(), new ArrayList<>());
                        ConversationStats stats = new ConversationStats(conv.getConversationId());
                        stats.setCreatedAt(conv.getCreatedAt());
                        statsMap.put(conv.getConversationId(), stats);
                    }
                    log.info("Loaded {} conversations from dataEngine", remoteConversations.size());
                    return;
                }
            }
            // ★ 降级: 从本地存储加载（仅当 dataEngine 不可用或为空时）
            if (storageService != null) {
                List<Conversation> stored = storageService.listConversations(null);
                for (Conversation conv : stored) {
                    conversations.put(conv.getConversationId(), conv);
                    List<Message> messages = storageService.getMessages(conv.getConversationId());
                    if (messages != null && !messages.isEmpty()) {
                        messageHistory.put(conv.getConversationId(), new ArrayList<>(messages));
                    } else {
                        messageHistory.put(conv.getConversationId(), new ArrayList<>());
                    }
                    ConversationStats stats = new ConversationStats(conv.getConversationId());
                    stats.setCreatedAt(conv.getCreatedAt());
                    statsMap.put(conv.getConversationId(), stats);
                }
                log.info("Loaded {} conversations from storage (fallback)", stored.size());
            }
        } catch (Exception e) {
            log.error("Failed to load conversations", e);
        }
    }
    
    @Override
    public Conversation createConversation(String userId, ConversationCreateRequest request) {
        log.info("Creating conversation for user: {}", userId);
        
        String conversationId = "conv_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        
        Conversation conversation = new Conversation();
        conversation.setConversationId(conversationId);
        conversation.setUserId(userId);
        conversation.setTitle(request.getTitle() != null ? request.getTitle() : "新对话");
        conversation.setKbId(request.getKbId());
        conversation.setEnabledTools(request.getEnabledTools());
        conversation.setSettings(request.getSettings());
        conversation.setWorkMode(request.getWorkMode());
        // ★ T16(2026-09-16)：入口 profile（权威粘性键）随创建请求落库；未下发则留 null（读侧回退 workMode 推导）
        conversation.setEntryProfile(request.getEntryProfile());
        conversation.setPageId(request.getPageId());
        conversation.setProcessDefId(request.getProcessDefId());
        conversation.setCreatedAt(System.currentTimeMillis());
        conversation.setUpdatedAt(System.currentTimeMillis());
        conversation.setLastMessageAt(System.currentTimeMillis()); // 创建时即等于开始时间
        conversation.setMessageCount(0);
        conversation.setStatus(Conversation.STATUS_ACTIVE);
        
        conversations.put(conversationId, conversation);
        messageHistory.put(conversationId, new ArrayList<>());
        
        if (request.getSystemPrompt() != null) {
            Message systemMessage = Message.system(request.getSystemPrompt());
            systemMessage.setMessageId("msg_sys_" + System.currentTimeMillis());
            systemMessage.setConversationId(conversationId);
            messageHistory.get(conversationId).add(systemMessage);
        }
        
        ConversationStats stats = new ConversationStats(conversationId);
        stats.setCreatedAt(System.currentTimeMillis());
        statsMap.put(conversationId, stats);
        
        log.info("Conversation created: {}", conversationId);
        return conversation;
    }
    
    @Override
    public Conversation ensureConversation(String userId, String conversationId, ConversationCreateRequest request) {
        if (conversationId == null || conversationId.trim().isEmpty()) {
            return createConversation(userId, request);
        }
        Conversation existing = conversations.get(conversationId);
        if (existing != null) {
            return existing;
        }
        ConversationCreateRequest req = request != null ? request : new ConversationCreateRequest();
        Conversation conversation = new Conversation();
        conversation.setConversationId(conversationId);
        conversation.setUserId(userId);
        conversation.setTitle(req.getTitle() != null && !req.getTitle().isEmpty() ? req.getTitle() : "新对话");
        conversation.setEnabledTools(req.getEnabledTools());
        conversation.setSettings(req.getSettings());
        conversation.setWorkMode(req.getWorkMode());
        conversation.setEntryProfile(req.getEntryProfile());
        conversation.setPageId(req.getPageId());
        conversation.setProcessDefId(req.getProcessDefId());
        long now = System.currentTimeMillis();
        conversation.setCreatedAt(now);
        conversation.setUpdatedAt(now);
        conversation.setLastMessageAt(now);
        conversation.setMessageCount(0);
        conversation.setStatus(Conversation.STATUS_ACTIVE);

        conversations.put(conversationId, conversation);
        messageHistory.putIfAbsent(conversationId, new ArrayList<>());
        statsMap.putIfAbsent(conversationId, new ConversationStats(conversationId));
        if (storageService != null) {
            try {
                storageService.saveConversation(conversation);
            } catch (Exception e) {
                log.warn("[ConversationService] 显式ID会话落盘失败(非致命): convId={}, err={}",
                    conversationId, e.getMessage());
            }
        }
        log.info("[ConversationService] 按显式ID补建会话(幂等): convId={}, userId={}", conversationId, userId);
        return conversation;
    }

    @Override
    public Conversation getConversation(String conversationId) {
        return conversations.get(conversationId);
    }
    
    @Override
    public void deleteConversation(String conversationId) {
        log.info("Deleting conversation: {}", conversationId);
        
        conversations.remove(conversationId);
        messageHistory.remove(conversationId);
        statsMap.remove(conversationId);
        toolCallLogs.remove(conversationId);

        // ★ 归一 P1(2026-09-06): 本地文件缓存删除闭环（此前仅清内存 map）
        if (storageService != null) {
            try {
                storageService.deleteConversation(conversationId);
            } catch (Exception e) {
                log.warn("[ConversationService] 本地对话文件删除失败: convId={}, err={}", conversationId, e.getMessage());
            }
        }
    }

    @Override
    public void updateConversation(Conversation conversation) {
        if (conversation == null) return;
        conversations.put(conversation.getConversationId(), conversation);

        String processInstId = conversation.getProcessInstId();
        boolean hasVfsProcess = processInstId != null && !processInstId.isEmpty();

        if (hasVfsProcess && dataEngine != null) {
            // ★ 有processInstId → 仅写VFS（统一主数据源），跳过本地文件
            // 使用ConversationMetadataEntity构建元数据，确保实体Bean写入VFS
            try {
                Map<String, Object> metadata = new LinkedHashMap<>();
                metadata.put("conversationId", conversation.getConversationId());
                metadata.put("processInstId", conversation.getProcessInstId());
                metadata.put("title", conversation.getTitle() != null ? conversation.getTitle() : "");
                metadata.put("workMode", conversation.getWorkMode() != null ? conversation.getWorkMode() : "");
                // ★ T17(2026-09-16)：入口 profile（权威粘性键）随元数据持久化 —— 重启后完整保留"来自哪个入口"
                metadata.put("entryProfile", conversation.getEntryProfile() != null ? conversation.getEntryProfile() : "");
                metadata.put("sceneId", conversation.getSceneId() != null ? conversation.getSceneId() : "");
                metadata.put("pageId", conversation.getPageId() != null ? conversation.getPageId() : "");
                metadata.put("processDefId", conversation.getProcessDefId() != null ? conversation.getProcessDefId() : "");
                metadata.put("taskStatus", conversation.getTaskStatus() != null ? conversation.getTaskStatus() : "");
                metadata.put("taskSummary", conversation.getTaskSummary() != null ? conversation.getTaskSummary() : "");
                metadata.put("messageCount", conversation.getMessageCount());
                metadata.put("lastMessageAt", conversation.getLastMessageAt());
                metadata.put("completedAt", conversation.getCompletedAt());
                metadata.put("createdAt", conversation.getCreatedAt());
                metadata.put("updatedAt", conversation.getUpdatedAt());
                dataEngine.writeSceneContext(conversation.getProcessInstId(), "conversation", "metadata", metadata);
                log.debug("[ConversationServiceImpl] 对话元数据已同步到VFS: processInstId={}, conversationId={}",
                    conversation.getProcessInstId(), conversation.getConversationId());
            } catch (Exception e) {
                log.warn("[ConversationServiceImpl] 同步对话元数据到VFS失败(非致命): {}", e.getMessage());
            }
        } else if (storageService != null) {
            // ★ 无processInstId → 本地草稿，写本地文件
            storageService.saveConversation(conversation);
        }
    }

    // ===== P0修复: 持久化重试与降级 =====

    /** ★★★ P0修复(2026-08-12): VFS持久化重试 — 最多3次，指数退避(500ms/1000ms/2000ms) */
    private boolean saveMessageToVfsWithRetry(String processInstId, Map<String, Object> msgMap, int maxRetries) {
        long delay = 500;
        for (int i = 0; i < maxRetries; i++) {
            try {
                dataEngine.saveConversationMessage(processInstId, msgMap);
                return true;
            } catch (Exception e) {
                if (i < maxRetries - 1) {
                    log.warn("[ConversationServiceImpl] VFS持久化消息第{}次重试 ({}ms后): {}",
                        i + 1, delay, e.getMessage());
                    try {
                        Thread.sleep(delay);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    delay *= 2;
                } else {
                    log.warn("[ConversationServiceImpl] VFS持久化消息{}次重试全部失败: {}", maxRetries, e.getMessage());
                }
            }
        }
        return false;
    }

    @Override
    public void saveMessage(String conversationId, Message message) {
        if (conversationId == null || message == null) return;
        List<Message> history = messageHistory.computeIfAbsent(conversationId, k -> new ArrayList<>());
        history.add(message);
        trimHistory(history);

        Conversation conv = conversations.get(conversationId);
        if (conv != null) {
            String processInstId = conv.getProcessInstId();
            boolean hasVfsProcess = processInstId != null && !processInstId.isEmpty();

            if (hasVfsProcess && dataEngine != null) {
                // ★ 有processInstId → 写VFS（统一主数据源），失败降级到本地文件
                Map<String, Object> msgMap = new LinkedHashMap<>();
                msgMap.put("messageId", message.getMessageId());
                msgMap.put("role", message.getRole());
                msgMap.put("content", message.getContent());
                msgMap.put("timestamp", System.currentTimeMillis());
                // ★ 归一 P0(2026-09-06): MessageEnvelope 字段补写（对齐 person VFS/SQLite 信封并集 §6.2）
                msgMap.put("conversationId", conversationId);
                if (conv.getUserId() != null && !conv.getUserId().isEmpty()) {
                    msgMap.put("userId", conv.getUserId());
                }
                msgMap.put("channel", "chat");
                msgMap.put("status", "completed");
                if (message.getTokenCount() > 0) {
                    msgMap.put("tokenCount", message.getTokenCount());
                }
                // ★★★ 2026-08-16: 携带flowData(流程时间线JSON), 供历史对话跨刷新恢复完整时间线
                if (message.getFlowData() != null && !message.getFlowData().isEmpty()) {
                    msgMap.put("flowData", message.getFlowData());
                }

                boolean vfsOk = saveMessageToVfsWithRetry(processInstId, msgMap, 3);
                if (!vfsOk && storageService != null) {
                    // ★ VFS写入失败，降级到本地文件（防止内存数据丢失）
                    log.warn("[ConversationServiceImpl] VFS持久化失败，降级到本地存储: convId={}", conversationId);
                    try {
                        storageService.saveMessage(conversationId, message);
                    } catch (Exception e2) {
                        log.warn("[ConversationServiceImpl] 本地存储持久化也失败(非致命): {}", e2.getMessage());
                    }
                }
            } else if (storageService != null) {
                // ★ 无processInstId → 本地草稿，写本地文件
                try {
                    storageService.saveMessage(conversationId, message);
                } catch (Exception e) {
                    log.warn("[ConversationServiceImpl] 本地存储持久化消息失败(非致命): {}", e.getMessage());
                }
            }
        } else if (storageService != null) {
            // ★ 无对话上下文 → 尝试写本地文件
            try {
                storageService.saveMessage(conversationId, message);
            } catch (Exception e) {
                log.warn("[ConversationServiceImpl] 本地存储持久化消息失败(非致命): {}", e.getMessage());
            }
        }
    }
    
    @Override
    public List<Conversation> listConversations(String userId, int limit) {
        List<Conversation> result = new ArrayList<>();
        for (Conversation conv : conversations.values()) {
            // ★ 2026-10-17（域权限 P4 回归修复）：null-safe —— 本地/远端存量会话可能缺 userId，
            //   原写法 conv.getUserId().equals(userId) 会 NPE，导致调用方（worklist 入口归属回填）整批降级。
            if (userId == null || userId.equals(conv.getUserId())) {
                result.add(conv);
            }
        }
        result.sort((a, b) -> {
            // ★ 优先按 lastMessageAt（最后一轮对话开始时间）排序
            long aTime = a.getLastMessageAt() > 0 ? a.getLastMessageAt() : (a.getUpdatedAt() > 0 ? a.getUpdatedAt() : a.getCreatedAt());
            long bTime = b.getLastMessageAt() > 0 ? b.getLastMessageAt() : (b.getUpdatedAt() > 0 ? b.getUpdatedAt() : b.getCreatedAt());
            return Long.compare(bTime, aTime);
        });
        
        if (result.size() > limit) {
            result = result.subList(0, limit);
        }
        
        return result;
    }
    
    @Override
    public MessageResponse sendMessage(String conversationId, MessageRequest request) {
        log.info("Sending message to conversation: {}", conversationId);
        
        Conversation conversation = conversations.get(conversationId);
        if (conversation == null) {
            throw new IllegalArgumentException("Conversation not found: " + conversationId);
        }
        
        List<Message> history = messageHistory.get(conversationId);
        ConversationStats stats = statsMap.get(conversationId);
        
        Message userMessage = Message.user(request.getContent(), request.getUserId());
        userMessage.setMessageId("msg_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        userMessage.setConversationId(conversationId);
        history.add(userMessage);

        // ★ 持久化用户消息 — 有processInstId写VFS，失败降级到本地文件
        if (conversation.getProcessInstId() != null && !conversation.getProcessInstId().isEmpty()) {
            if (dataEngine != null) {
                Map<String, Object> msgMap = new LinkedHashMap<>();
                msgMap.put("messageId", userMessage.getMessageId());
                msgMap.put("role", userMessage.getRole());
                msgMap.put("content", userMessage.getContent());
                msgMap.put("timestamp", System.currentTimeMillis());
                // ★ M1 多用户协同(2026-09-08): 镜像补发送者标识（读取端区分 human1/human2）
                if (userMessage.getSenderUserId() != null && !userMessage.getSenderUserId().isEmpty()) {
                    msgMap.put("userId", userMessage.getSenderUserId());
                }

                boolean vfsOk = saveMessageToVfsWithRetry(conversation.getProcessInstId(), msgMap, 3);
                if (!vfsOk && storageService != null) {
                    // ★ VFS写入失败，降级到本地文件
                    log.warn("[ConversationServiceImpl] VFS持久化用户消息失败，降级到本地存储: convId={}", conversationId);
                    try {
                        storageService.saveMessage(conversationId, userMessage);
                    } catch (Exception e2) {
                        log.warn("[ConversationServiceImpl] 本地存储持久化用户消息也失败(非致命): {}", e2.getMessage());
                    }
                }
            }
        } else if (storageService != null) {
            try {
                storageService.saveMessage(conversationId, userMessage);
            } catch (Exception e) {
                log.warn("[ConversationServiceImpl] 本地存储持久化用户消息失败(非致命): {}", e.getMessage());
            }
        }

        stats.incrementUserMessages();
        stats.setLastMessageAt(System.currentTimeMillis());
        
        MessageResponse response = new MessageResponse();
        response.setConversationId(conversationId);
        response.setMessageId("msg_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        
        List<MessageResponse.SourceReference> sources = new ArrayList<>();
        List<MessageResponse.ToolExecution> toolExecutions = new ArrayList<>();
        
        try {
            if (request.isEnableRag() || (request.getKbIds() != null && !request.getKbIds().isEmpty())) {
                List<String> kbIds = request.getKbIds() != null ? request.getKbIds() : 
                        (conversation.getKbId() != null ? Arrays.asList(conversation.getKbId()) : new ArrayList<>());
                
                for (String kbId : kbIds) {
                    KnowledgeSearchRequest searchRequest = new KnowledgeSearchRequest();
                    searchRequest.setQuery(request.getContent());
                    searchRequest.setTopK(5);
                    
                    List<KnowledgeSearchResult> results = knowledgeBaseService.search(kbId, searchRequest);
                    
                    for (KnowledgeSearchResult kr : results) {
                        MessageResponse.SourceReference ref = new MessageResponse.SourceReference();
                        ref.setDocId(kr.getDocId());
                        ref.setTitle(kr.getTitle());
                        ref.setContent(kr.getContent());
                        ref.setScore(kr.getScore());
                        sources.add(ref);
                    }
                }
            }
            
            if (request.isEnableTools()) {
                List<ToolCall> toolCalls = detectToolCalls(request.getContent(), conversation);
                
                if (!toolCalls.isEmpty()) {
                    ToolExecutionContext toolContext = ToolExecutionContext.of(
                            conversation.getUserId(), conversation.getKbId());
                    toolContext.setConversationId(conversationId);
                    
                    List<ToolCallResult> toolResults = toolOrchestrator.executeToolCalls(toolCalls, toolContext);
                    
                    for (int i = 0; i < toolCalls.size(); i++) {
                        ToolCall tc = toolCalls.get(i);
                        ToolCallResult tcr = toolResults.get(i);
                        
                        MessageResponse.ToolExecution exec = new MessageResponse.ToolExecution();
                        exec.setToolName(tc.getName());
                        exec.setArguments(tc.getArguments());
                        exec.setResult(tcr.getToolResult().getData());
                        exec.setSuccess(tcr.isSuccess());
                        toolExecutions.add(exec);
                        
                        stats.incrementToolCalls();
                    }
                }
            }
            
            String responseContent = generateResponse(request.getContent(), history, sources, toolExecutions);
            response.setContent(responseContent);
            
            Message assistantMessage = Message.assistant(responseContent);
            assistantMessage.setMessageId(response.getMessageId());
            assistantMessage.setConversationId(conversationId);
            history.add(assistantMessage);

            // ★ 持久化助手消息 — 有processInstId写VFS，否则写本地文件
            if (conversation.getProcessInstId() != null && !conversation.getProcessInstId().isEmpty()) {
                if (dataEngine != null) {
                    try {
                        Map<String, Object> msgMap = new LinkedHashMap<>();
                        msgMap.put("messageId", assistantMessage.getMessageId());
                        msgMap.put("role", assistantMessage.getRole());
                        msgMap.put("content", assistantMessage.getContent());
                        msgMap.put("timestamp", System.currentTimeMillis());
                        dataEngine.saveConversationMessage(conversation.getProcessInstId(), msgMap);
                    } catch (Exception e) {
                        log.warn("[ConversationServiceImpl] 通过 DataEngine 持久化助手消息失败(非致命): {}", e.getMessage());
                    }
                }
            } else if (storageService != null) {
                try {
                    storageService.saveMessage(conversationId, assistantMessage);
                } catch (Exception e) {
                    log.warn("[ConversationServiceImpl] 本地存储持久化助手消息失败(非致命): {}", e.getMessage());
                }
            }

            stats.incrementAssistantMessages();
            
        } catch (Exception e) {
            log.error("Failed to process message", e);
            response.setContent("处理消息时发生错误: " + e.getMessage());
        }
        
        response.setSources(sources);
        response.setToolExecutions(toolExecutions);
        
        conversation.incrementMessageCount();
        conversation.setUpdatedAt(System.currentTimeMillis());
        
        trimHistory(history);
        
        // 记录交互反馈
        if (feedbackService != null) {
            Map<String, Object> context = new HashMap<>();
            context.put("userId", conversation.getUserId());
            context.put("conversationId", conversationId);
            context.put("enableRag", request.isEnableRag());
            context.put("enableTools", request.isEnableTools());
            context.put("sourceCount", sources.size());
            context.put("toolExecutionCount", toolExecutions.size());
            
            feedbackService.recordInteraction(conversationId, request.getContent(), response.getContent(), context);
            
            // 如果开启自动学习，触发知识库更新
            if (autoLearn && stats.getTotalMessages() % 10 == 0) {
                feedbackService.triggerKnowledgeBaseUpdate(conversation.getKbId());
            }
        }
        
        return response;
    }
    
    @Override
    public void sendMessageStream(String conversationId, MessageRequest request, StreamMessageHandler handler) {
        MessageResponse response = sendMessage(conversationId, request);
        handler.onContent(response.getContent());
        handler.onComplete(response);
    }
    
    @Override
    public List<Message> getHistory(String conversationId, int limit) {
        // ★ 优先通过 DataEngine 加载对话历史（引擎层统一管理，VFS为唯一主数据源）
        Conversation conversation = conversations.get(conversationId);
        if (conversation != null && conversation.getProcessInstId() != null
            && !conversation.getProcessInstId().isEmpty() && dataEngine != null) {
            try {
                List<Map<String, Object>> historyMaps = dataEngine.loadConversationHistory(conversation.getProcessInstId());
                if (historyMaps != null && !historyMaps.isEmpty()) {
                    List<Message> engineHistory = new ArrayList<>();
                    for (Map<String, Object> m : historyMaps) {
                        Message msg = new Message();
                        Object msgId = m.get("messageId");
                        if (msgId != null) msg.setMessageId(msgId.toString());
                        Object role = m.get("role");
                        if (role != null) msg.setRole(role.toString());
                        Object content = m.get("content");
                        if (content != null) msg.setContent(content.toString());
                        engineHistory.add(msg);
                    }
                    messageHistory.put(conversationId, new ArrayList<>(engineHistory));
                    log.info("[ConversationServiceImpl] getHistory从DataEngine读取: convId={}, processInstId={}, total={}, limit={}",
                        conversationId, conversation.getProcessInstId(), engineHistory.size(), limit);
                    if (engineHistory.size() <= limit) {
                        return new ArrayList<>(engineHistory);
                    }
                    return new ArrayList<>(engineHistory.subList(engineHistory.size() - limit, engineHistory.size()));
                }
            } catch (Exception e) {
                log.warn("[ConversationServiceImpl] 通过 DataEngine 加载历史失败: {}", e.getMessage());
            }
        }

        // ★ Fix(2026-08-08): 降级2 — 从本地存储加载（当 dataEngine 不可用或 VFS 无数据时）
        // 确保服务重启后仍能从本地文件恢复消息历史
        if (storageService != null) {
            try {
                List<Message> storedMessages = storageService.getMessages(conversationId);
                if (storedMessages != null && !storedMessages.isEmpty()) {
                    messageHistory.put(conversationId, new ArrayList<>(storedMessages));
                    log.info("[ConversationServiceImpl] getHistory从本地存储读取: convId={}, total={}, limit={}",
                        conversationId, storedMessages.size(), limit);
                    if (storedMessages.size() <= limit) {
                        return new ArrayList<>(storedMessages);
                    }
                    return new ArrayList<>(storedMessages.subList(storedMessages.size() - limit, storedMessages.size()));
                }
            } catch (Exception e) {
                log.warn("[ConversationServiceImpl] 从本地存储加载历史失败: {}", e.getMessage());
            }
        }

        // ★ 降级3: 从内存Map读取（仅当以上均不可用时）
        List<Message> history = messageHistory.get(conversationId);
        if (history == null) {
            return java.util.Collections.emptyList();
        }
        if (history.size() <= limit) {
            return new ArrayList<>(history);
        }
        return new ArrayList<>(history.subList(history.size() - limit, history.size()));
    }
    
    @Override
    public void clearHistory(String conversationId) {
        List<Message> history = messageHistory.get(conversationId);
        if (history != null) {
            history.clear();
        }
        
        Conversation conversation = conversations.get(conversationId);
        if (conversation != null) {
            conversation.setMessageCount(0);
        }
        
        log.info("History cleared for conversation: {}", conversationId);
    }
    
    @Override
    public ConversationStats getStats(String conversationId) {
        return statsMap.get(conversationId);
    }

    @Override
    public void recordToolCall(String conversationId, ToolCallResult result) {
        log.info("Recording tool call for conversation: {} - tool: {}", conversationId, result.getToolName());

        Conversation conversation = conversations.get(conversationId);
        if (conversation == null) {
            log.warn("Conversation not found: {}", conversationId);
            return;
        }

        // 创建工具调用日志
        String logId = "log_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        FunctionCallLog functionCallLog = new FunctionCallLog();
        functionCallLog.setLogId(logId);
        functionCallLog.setSessionId(conversationId);
        functionCallLog.setToolCallId(result.getToolCallId());
        functionCallLog.setToolName(result.getToolName());
        functionCallLog.setResult(result);
        functionCallLog.setExecutionTime(result.getExecutionTime());

        // 保存到内存
        toolCallLogs.computeIfAbsent(conversationId, k -> new ArrayList<>()).add(functionCallLog);

        // 保存到存储
        if (storageService != null) {
            storageService.saveToolCallLog(conversationId, functionCallLog);
        }

        // 记录审计日志
        if (auditService != null) {
            auditService.log(
                    conversation.getUserId(),
                    "TOOL_CALL",
                    result.getToolName(),
                    conversationId,
                    result.isSuccess() ? "SUCCESS" : "FAILURE",
                    "Tool call executed: " + result.getToolName() + ", success: " + result.isSuccess()
            );
        }

        // 如果开启自动学习，更新知识库
        if (autoLearn && result.isSuccess() && result.getToolResult() != null) {
            learnFromToolResult(conversation, result);
        }

        log.debug("Tool call recorded: {}", logId);
    }

    private void learnFromToolResult(Conversation conversation, ToolCallResult result) {
        // 从工具调用结果中学习
        // 实际应用中应该根据工具类型和结果内容决定如何更新知识库
        log.debug("Learning from tool result: {}", result.getToolName());

        // 示例：如果工具调用成功且返回了数据，可以考虑更新知识库
        if (result.getToolResult() != null && result.getToolResult().getData() != null) {
            // 这里可以实现具体的知识更新逻辑
            // 例如：将搜索结果添加到知识库
        }
    }

    @Override
    public List<FunctionCallLog> getToolCallHistory(String conversationId) {
        return getToolCallHistory(conversationId, Integer.MAX_VALUE);
    }

    @Override
    public List<FunctionCallLog> getToolCallHistory(String conversationId, int limit) {
        // 优先从存储服务获取
        if (storageService != null) {
            return storageService.getToolCallLogs(conversationId, limit);
        }

        // 从内存获取
        List<FunctionCallLog> logs = toolCallLogs.getOrDefault(conversationId, new ArrayList<>());
        if (logs.size() <= limit) {
            return new ArrayList<>(logs);
        }
        return new ArrayList<>(logs.subList(logs.size() - limit, logs.size()));
    }

    @Override
    public LearnResult learnFromConversation(String conversationId) {
        log.info("Learning from conversation: {}", conversationId);

        Conversation conversation = conversations.get(conversationId);
        if (conversation == null) {
            return new LearnResult(0, new ArrayList<>(), "Conversation not found");
        }

        List<Message> history = messageHistory.get(conversationId);
        if (history == null || history.isEmpty()) {
            return new LearnResult(0, new ArrayList<>(), "No messages to learn from");
        }

        List<String> updatedIds = new ArrayList<>();
        int updatedCount = 0;

        // 从对话中提取知识
        for (Message message : history) {
            if (Message.ROLE_USER.equals(message.getRole())) {
                // 这里可以实现从用户消息中提取知识的逻辑
                // 例如：提取实体、事实、偏好等
                String content = message.getContent();
                if (content.length() >= 50) { // 最小内容长度限制
                    // 简化示例：将用户消息作为知识存储
                    // 实际应用中应该使用 NLP 技术提取结构化知识
                    updatedCount++;
                }
            }
        }

        String message = String.format("Learned from conversation, updated %d entries", updatedCount);
        log.info(message);

        return new LearnResult(updatedCount, updatedIds, message);
    }

    @Override
    public void setAutoLearn(boolean autoLearn) {
        this.autoLearn = autoLearn;
        log.info("Auto learn set to: {}", autoLearn);
    }

    @Override
    public boolean isAutoLearn() {
        return autoLearn;
    }

    @Override
    public Message chat(String conversationId, String content) {
        MessageRequest request = new MessageRequest(content);
        MessageResponse response = sendMessage(conversationId, request);

        Message assistantMessage = Message.assistant(response.getContent());
        assistantMessage.setMessageId(response.getMessageId());
        assistantMessage.setConversationId(conversationId);

        return assistantMessage;
    }

    @Override
    public Message chatWithTools(String conversationId, String content, List<String> toolNames) {
        MessageRequest request = new MessageRequest(content);
        request.setEnableTools(true);
        request.setSpecificTools(toolNames);

        MessageResponse response = sendMessage(conversationId, request);

        Message assistantMessage = Message.assistant(response.getContent());
        assistantMessage.setMessageId(response.getMessageId());
        assistantMessage.setConversationId(conversationId);

        return assistantMessage;
    }

    @Override
    public void chatStream(String conversationId, String content, StreamMessageHandler handler) {
        MessageRequest request = new MessageRequest(content);
        sendMessageStream(conversationId, request, handler);
    }

    @Override
    public ConversationAnalysis analyze(String conversationId) {
        log.info("Analyzing conversation: {}", conversationId);

        Conversation conversation = conversations.get(conversationId);
        if (conversation == null) {
            return null;
        }

        List<Message> history = messageHistory.get(conversationId);
        ConversationAnalysis analysis = new ConversationAnalysis(conversationId);

        if (history == null || history.isEmpty()) {
            analysis.setIntent("unknown");
            analysis.setSentiment("neutral");
            return analysis;
        }

        // 简化分析逻辑
        // 实际应用中应该使用 LLM 或 NLP 技术进行分析
        int userMsgCount = 0;
        int assistantMsgCount = 0;
        StringBuilder allContent = new StringBuilder();

        for (Message msg : history) {
            if (Message.ROLE_USER.equals(msg.getRole())) {
                userMsgCount++;
                allContent.append(msg.getContent()).append(" ");
            } else if (Message.ROLE_ASSISTANT.equals(msg.getRole())) {
                assistantMsgCount++;
            }
        }

        // 简单意图识别
        String content = allContent.toString().toLowerCase();
        if (content.contains("搜索") || content.contains("查找") || content.contains("查询")) {
            analysis.setIntent("search");
        } else if (content.contains("帮助") || content.contains("怎么") || content.contains("如何")) {
            analysis.setIntent("help");
        } else {
            analysis.setIntent("chat");
        }

        // 简单情感分析
        if (content.contains("好") || content.contains("谢谢") || content.contains("赞")) {
            analysis.setSentiment("positive");
        } else if (content.contains("差") || content.contains("坏") || content.contains("错误")) {
            analysis.setSentiment("negative");
        } else {
            analysis.setSentiment("neutral");
        }

        analysis.setTopic("general");
        analysis.setConfidence(0.7);

        Map<String, Object> metadata = new HashMap<>();
        metadata.put("userMessageCount", userMsgCount);
        metadata.put("assistantMessageCount", assistantMsgCount);
        metadata.put("totalMessages", history.size());
        analysis.setMetadata(metadata);

        return analysis;
    }

    private List<ToolCall> detectToolCalls(String content, Conversation conversation) {
        List<ToolCall> toolCalls = new ArrayList<>();
        
        if (content.contains("搜索") || content.contains("查找") || content.contains("检索")) {
            if (toolRegistry.hasTool("search_knowledge")) {
                Map<String, Object> args = new HashMap<>();
                args.put("kbId", conversation.getKbId());
                args.put("query", extractQuery(content));
                args.put("topK", 5);
                
                toolCalls.add(new ToolCall("tc_" + System.currentTimeMillis(), "search_knowledge", args));
            }
        }
        
        return toolCalls;
    }
    
    private String extractQuery(String content) {
        String[] keywords = {"搜索", "查找", "检索", "查询", "找"};
        for (String keyword : keywords) {
            int idx = content.indexOf(keyword);
            if (idx >= 0) {
                return content.substring(idx + keyword.length()).trim();
            }
        }
        return content;
    }
    
    private String generateResponse(String query, List<Message> history,
                                    List<MessageResponse.SourceReference> sources,
                                    List<MessageResponse.ToolExecution> toolExecutions) {
        // 构建系统提示词
        StringBuilder systemPrompt = new StringBuilder();
        systemPrompt.append("你是一个智能助手，能够回答用户的问题。");
        
        // 添加知识库检索结果到上下文
        if (!sources.isEmpty()) {
            systemPrompt.append("\n\n参考信息：\n");
            for (int i = 0; i < Math.min(3, sources.size()); i++) {
                MessageResponse.SourceReference ref = sources.get(i);
                systemPrompt.append("[").append(i + 1).append("] ")
                           .append(ref.getTitle()).append(": ")
                           .append(ref.getContent().substring(0, Math.min(200, ref.getContent().length())))
                           .append("\n");
            }
        }
        
        // 添加工具执行结果到上下文
        if (!toolExecutions.isEmpty()) {
            systemPrompt.append("\n工具执行结果：\n");
            for (MessageResponse.ToolExecution exec : toolExecutions) {
                systemPrompt.append("- ").append(exec.getToolName()).append(": ");
                if (exec.isSuccess()) {
                    systemPrompt.append(exec.getResult() != null ? exec.getResult() : "执行成功");
                } else {
                    systemPrompt.append("执行失败");
                }
                systemPrompt.append("\n");
            }
        }
        
        // 使用 LLM 生成响应
        try {
            List<ChatMessage> chatMessages = new ArrayList<>();
            chatMessages.add(ChatMessage.system(systemPrompt.toString()));
            chatMessages.add(ChatMessage.user(query));

            for (Message msg : history) {
                if (msg.getRole().equals(Message.ROLE_USER)) {
                    chatMessages.add(ChatMessage.user(msg.getContent()));
                } else if (msg.getRole().equals(Message.ROLE_ASSISTANT)) {
                    chatMessages.add(ChatMessage.assistant(msg.getContent()));
                }
            }

            ChatRequest request = ChatRequest.builder()
                .messages(chatMessages)
                .build();

            LlmResponse response = llmService.chat(request);

            if (response != null && response.getContent() != null) {
                return response.getContent();
            }
        } catch (Exception e) {
            log.error("Failed to generate response using LLM: {}", e.getMessage(), e);
        }
        
        // 如果 LLM 调用失败，返回兜底响应
        return "抱歉，我暂时无法回答您的问题。请稍后再试。";
    }
    
    private void trimHistory(List<Message> history) {
        while (history.size() > MAX_HISTORY_LENGTH) {
            if (history.get(0).getRole().equals(Message.ROLE_SYSTEM)) {
                if (history.size() > 1) {
                    history.remove(1);
                } else {
                    break;
                }
            } else {
                history.remove(0);
            }
        }
    }
}
