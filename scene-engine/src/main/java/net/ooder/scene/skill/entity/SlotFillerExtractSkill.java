package net.ooder.scene.skill.entity;

import net.ooder.scene.SceneServiceLocator;
import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.SlotFiller;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.nlp.context.skill.EntityResult;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
public class SlotFillerExtractSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "ee_slot_filler_extract"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        ctx.getExtensions().put("_query", ctx.getQuery());
        ctx.getExtensions().put("_intent", res.getIntent());

        String query = ctx.getQuery();
        String intent = res.getIntent();
        EntityResult entityResult = res.getEntityResult();
        SceneServiceLocator pipeline = new SceneServiceLocator();
        SlotFiller slotFiller = pipeline.getBestSlotFiller();

        if (slotFiller != null && intent != null && !"unknown".equals(intent)) {
            Map<String, Object> slots = slotFiller.fill(query, intent);
            if (slots != null && !slots.isEmpty()) {
                if (entityResult.getEntities() == null) {
                    entityResult.setEntities(new HashMap<>());
                }
                entityResult.getEntities().putAll(slots);
            }
        }

        if (slotFiller != null && (intent == null || "unknown".equals(intent))) {
            Map<String, Object> slots = slotFiller.fill(query, "CREATE_FORM");
            if (slots != null && !slots.isEmpty()) {
                if (entityResult.getEntities() == null) {
                    entityResult.setEntities(new HashMap<>());
                }
                for (Map.Entry<String, Object> entry : slots.entrySet()) {
                    if (entry.getValue() != null && !entry.getValue().toString().isEmpty()) {
                        entityResult.getEntities().putIfAbsent(entry.getKey(), entry.getValue());
                    }
                }
            }
        }

        entityResult.setOriginalQuery(query);
        return success();
    }
}
