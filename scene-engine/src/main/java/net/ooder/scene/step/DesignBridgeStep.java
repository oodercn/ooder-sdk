package net.ooder.scene.step;

import net.ooder.sdk.nlp.pipeline.NlpDesignBridge;
import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.scene.SceneServiceLocator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class DesignBridgeStep implements NlpPipelineStep {

    private static final Logger log = LoggerFactory.getLogger(DesignBridgeStep.class);

    @Override
    public String getStepName() {
        return "design_bridge";
    }

    @Override
    public int getOrder() {
        return 40;
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        return true;
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
        String genJson = previousResult.getGenJson();
        log.info("[DesignBridgeStep] 桥接到设计器: genJsonLength={}", genJson != null ? genJson.length() : 0);

        if (genJson == null || genJson.isEmpty()) {
            log.warn("[DesignBridgeStep] 无 genJson，跳过桥接");
            return previousResult;
        }

        SceneServiceLocator pipeline = new SceneServiceLocator();
        NlpDesignBridge bridge = pipeline.getDesignBridge();

        if (bridge == null) {
            log.warn("[DesignBridgeStep] 无可用设计器桥接");
            return previousResult;
        }

        NlpDesignBridge.NlpBridgeResult bridgeResult = bridge.bridge(genJson, previousResult);
        if (bridgeResult != null && bridgeResult.isSuccess()) {
            previousResult.setDesignerResult(bridgeResult);
            previousResult.setDesignerJson(bridgeResult.getDesignerJson());
            previousResult.setComponent(bridgeResult.getComponent());
        } else {
            log.warn("[DesignBridgeStep] 桥接失败: {}", bridgeResult != null ? bridgeResult.getError() : "null result");
        }

        return previousResult;
    }
}
