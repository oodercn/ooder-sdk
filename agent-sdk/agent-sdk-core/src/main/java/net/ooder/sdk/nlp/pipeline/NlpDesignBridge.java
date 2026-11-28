package net.ooder.sdk.nlp.pipeline;

public interface NlpDesignBridge {

    String getBridgeType();

    NlpBridgeResult bridge(String genJson, net.ooder.sdk.nlp.context.PipelineResult designResult);

    class NlpBridgeResult {
        private boolean success;
        private String error;
        private String designerJson;
        private Object component;

        public static NlpBridgeResult success(String designerJson, Object component) {
            NlpBridgeResult r = new NlpBridgeResult();
            r.success = true;
            r.designerJson = designerJson;
            r.component = component;
            return r;
        }

        public static NlpBridgeResult failure(String error) {
            NlpBridgeResult r = new NlpBridgeResult();
            r.success = false;
            r.error = error;
            return r;
        }

        public boolean isSuccess() { return success; }
        public String getError() { return error; }
        public String getDesignerJson() { return designerJson; }
        public Object getComponent() { return component; }
    }
}
