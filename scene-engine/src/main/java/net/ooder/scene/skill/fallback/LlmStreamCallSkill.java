package net.ooder.scene.skill.fallback;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.LlmFallbackStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.scene.skill.llm.LlmProvider;
import net.ooder.scene.skill.llm.StreamHandler;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class LlmStreamCallSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "lf_llm_stream_call"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        LlmFallbackStep step = getStep(LlmFallbackStep.class);
        if (step == null) {
            return failure("LlmFallbackStep not found");
        }
        LlmProvider provider = (LlmProvider) ctx.getExtensions().get("_llmProvider");
        String prompt = (String) ctx.getExtensions().get("_llmFallbackPrompt");

        String llmResponse;
        try {
            List<Map<String, Object>> messages = new ArrayList<>();
            Map<String, Object> userMsg = new HashMap<>();
            userMsg.put("role", "user");
            userMsg.put("content", prompt);
            messages.add(userMsg);

            Map<String, Object> options = new HashMap<>();
            Map<String, Object> pipelineConfig = step.resolveLlmConfig(ctx, "QUALITY");
            if (pipelineConfig != null && !pipelineConfig.isEmpty()) {
                options.putAll(pipelineConfig);
            } else {
                options.put("temperature", 0.7);
            }

            StringBuilder fullContent = new StringBuilder();
            CountDownLatch latch = new CountDownLatch(1);
            final Throwable[] errorHolder = new Throwable[1];

            provider.chatStream(null, messages, options, new StreamHandler() {
                @Override
                public void onContent(String content) {
                    if (fullContent.length() == 0 && content != null && !content.isEmpty()) {
                        ctx.putExtension("llmThinking", true);
                        ctx.putExtension("llmThinkingTime", System.currentTimeMillis());
                    }
                    if (content != null) {
                        fullContent.append(content);
                    }
                }

                @Override
                public void onChunk(String chunk) {
                    if (chunk != null) {
                        fullContent.append(chunk);
                    }
                }

                @Override
                public void onComplete(Map<String, Object> metadata) {
                    latch.countDown();
                }

                @Override
                public void onError(Throwable error) {
                    errorHolder[0] = error;
                    latch.countDown();
                }
            });

            boolean completed = latch.await(60, TimeUnit.SECONDS);
            if (!completed) {
                res.getQualityResult().setLlmFallbackSkipped(true);
                res.getQualityResult().setLlmFallbackReason("stream_timeout_60s");
                ctx.getExtensions().put("_llmStreamFailed", true);
                return success();
            }
            if (errorHolder[0] != null) {
                res.getQualityResult().setLlmFallbackSkipped(true);
                res.getQualityResult().setLlmFallbackReason("stream_error");
                ctx.getExtensions().put("_llmStreamFailed", true);
                return success();
            }

            llmResponse = fullContent.toString().trim();
        } catch (Exception e) {
            res.getQualityResult().setLlmFallbackSkipped(true);
            res.getQualityResult().setLlmFallbackReason("stream_exception");
            ctx.getExtensions().put("_llmStreamFailed", true);
            return success();
        }

        if (llmResponse == null || llmResponse.trim().isEmpty()) {
            res.getQualityResult().setLlmFallbackSkipped(true);
            res.getQualityResult().setLlmFallbackReason("empty_response");
            ctx.getExtensions().put("_llmStreamFailed", true);
            return success();
        }

        ctx.getExtensions().put("_llmResponse", llmResponse);
        return success();
    }
}
