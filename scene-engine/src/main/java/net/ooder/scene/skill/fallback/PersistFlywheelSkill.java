package net.ooder.scene.skill.fallback;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.LlmFallbackStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class PersistFlywheelSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "lf_persist_flywheel"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        LlmFallbackStep step = getStep(LlmFallbackStep.class);
        if (step == null) {
            return failure("LlmFallbackStep not found");
        }
        try {
            CompletableFuture.runAsync(() -> {
                try {
                    step.persistFallbackToKnowledgeBase(ctx.getQuery(), res, ctx);
                } catch (Exception e) {
                    // non-fatal
                }
            }).get(5, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            // non-fatal
        } catch (Exception e) {
            // non-fatal
        }
        return success();
    }
}
