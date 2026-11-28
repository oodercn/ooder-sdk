package net.ooder.scene.llm.config.skillsmd;

import java.util.ArrayList;
import java.util.List;

public class ScenarioDefinition {

    private String name;
    private String description;
    private String triggerCapability;
    private String scenarioType;
    private List<String> validationChecklist = new ArrayList<>();
    private List<String> requiredComponents = new ArrayList<>();
    private List<String> requiredEvents = new ArrayList<>();

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getTriggerCapability() {
        return triggerCapability;
    }

    public void setTriggerCapability(String triggerCapability) {
        this.triggerCapability = triggerCapability;
    }

    public String getScenarioType() {
        return scenarioType;
    }

    public void setScenarioType(String scenarioType) {
        this.scenarioType = scenarioType;
    }

    public List<String> getValidationChecklist() {
        return validationChecklist;
    }

    public void setValidationChecklist(List<String> validationChecklist) {
        this.validationChecklist = validationChecklist;
    }

    public void addValidationCheck(String check) {
        this.validationChecklist.add(check);
    }

    public List<String> getRequiredComponents() {
        return requiredComponents;
    }

    public void setRequiredComponents(List<String> requiredComponents) {
        this.requiredComponents = requiredComponents;
    }

    public void addRequiredComponent(String component) {
        this.requiredComponents.add(component);
    }

    public List<String> getRequiredEvents() {
        return requiredEvents;
    }

    public void setRequiredEvents(List<String> requiredEvents) {
        this.requiredEvents = requiredEvents;
    }

    public void addRequiredEvent(String event) {
        this.requiredEvents.add(event);
    }

    public boolean hasValidationChecklist() {
        return validationChecklist != null && !validationChecklist.isEmpty();
    }
}
