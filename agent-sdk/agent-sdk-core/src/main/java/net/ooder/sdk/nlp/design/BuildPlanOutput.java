package net.ooder.sdk.nlp.design;

import java.util.*;

/**
 * 构建计划输出（简化版）
 */
public class BuildPlanOutput {
    private String className;
    private String componentType;
    private String caption;
    private List<BuildStepInfo> steps = new ArrayList<>();
    private long estimatedTimeMs;
    private boolean hasChildViews;
    private List<String> childViewTypes = new ArrayList<>();

    public static class BuildStepInfo {
        private int index;
        private String name;
        private String label;
        private String description;
        private long estimatedTimeMs;

        public BuildStepInfo() {}
        public BuildStepInfo(int index, String name, String label, String description, long estimatedTimeMs) {
            this.index = index; this.name = name; this.label = label;
            this.description = description; this.estimatedTimeMs = estimatedTimeMs;
        }

        public int getIndex() { return index; }
        public void setIndex(int index) { this.index = index; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getLabel() { return label; }
        public void setLabel(String label) { this.label = label; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public long getEstimatedTimeMs() { return estimatedTimeMs; }
        public void setEstimatedTimeMs(long estimatedTimeMs) { this.estimatedTimeMs = estimatedTimeMs; }
    }

    public BuildPlanOutput() {}

    // getter/setter
    public String getClassName() { return className; }
    public void setClassName(String className) { this.className = className; }
    public String getComponentType() { return componentType; }
    public void setComponentType(String componentType) { this.componentType = componentType; }
    public String getCaption() { return caption; }
    public void setCaption(String caption) { this.caption = caption; }
    public List<BuildStepInfo> getSteps() { return steps; }
    public void setSteps(List<BuildStepInfo> steps) { this.steps = steps; }
    public long getEstimatedTimeMs() { return estimatedTimeMs; }
    public void setEstimatedTimeMs(long estimatedTimeMs) { this.estimatedTimeMs = estimatedTimeMs; }
    public boolean isHasChildViews() { return hasChildViews; }
    public void setHasChildViews(boolean hasChildViews) { this.hasChildViews = hasChildViews; }
    public List<String> getChildViewTypes() { return childViewTypes; }
    public void setChildViewTypes(List<String> childViewTypes) { this.childViewTypes = childViewTypes; }
}
