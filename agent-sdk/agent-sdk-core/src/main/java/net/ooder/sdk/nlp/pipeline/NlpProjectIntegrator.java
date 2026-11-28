package net.ooder.sdk.nlp.pipeline;

import java.util.List;
import java.util.Map;

public interface NlpProjectIntegrator {

    String getIntegratorType();

    NlpIntegrationResult integrate(net.ooder.sdk.nlp.context.PipelineResult designResult, String projectName, boolean autoSave);

    class NlpIntegrationResult {
        private boolean success;
        private String error;
        private String projectName;
        private String projectId;
        private List<String> savedModules;
        private boolean saved;
        private String modulePath;
        private String className;
        private String openMode;
        private boolean designerAvailable;
        private boolean viewClassExists;
        private String refreshStrategy;
        private Map<String, Object> debugResult;
        private Map<String, Object> postProcessResult;

        public static NlpIntegrationResult success(String projectName, String projectId, List<String> savedModules, boolean saved) {
            NlpIntegrationResult r = new NlpIntegrationResult();
            r.success = true;
            r.projectName = projectName;
            r.projectId = projectId;
            r.savedModules = savedModules;
            r.saved = saved;
            return r;
        }

        public static NlpIntegrationResult failure(String error) {
            NlpIntegrationResult r = new NlpIntegrationResult();
            r.success = false;
            r.error = error;
            return r;
        }

        public boolean isSuccess() { return success; }
        public String getError() { return error; }
        public String getProjectName() { return projectName; }
        public String getProjectId() { return projectId; }
        public List<String> getSavedModules() { return savedModules; }
        public boolean isSaved() { return saved; }
        public String getModulePath() { return modulePath; }
        public void setModulePath(String modulePath) { this.modulePath = modulePath; }
        public String getClassName() { return className; }
        public void setClassName(String className) { this.className = className; }
        public String getOpenMode() { return openMode; }
        public void setOpenMode(String openMode) { this.openMode = openMode; }
        public boolean isDesignerAvailable() { return designerAvailable; }
        public void setDesignerAvailable(boolean designerAvailable) { this.designerAvailable = designerAvailable; }
        public boolean isViewClassExists() { return viewClassExists; }
        public void setViewClassExists(boolean viewClassExists) { this.viewClassExists = viewClassExists; }
        public String getRefreshStrategy() { return refreshStrategy; }
        public void setRefreshStrategy(String refreshStrategy) { this.refreshStrategy = refreshStrategy; }
        public Map<String, Object> getDebugResult() { return debugResult; }
        public void setDebugResult(Map<String, Object> debugResult) { this.debugResult = debugResult; }
        public Map<String, Object> getPostProcessResult() { return postProcessResult; }
        public void setPostProcessResult(Map<String, Object> postProcessResult) { this.postProcessResult = postProcessResult; }
    }
}
