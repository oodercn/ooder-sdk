package net.ooder.sdk.nlp.context.skill;

import java.io.Serializable;

public class SkillContext implements Serializable {
    private static final long serialVersionUID = 1L;
    private IntentResult intentResult;
    private EntityResult entityResult;
    private DesignResult designResult;
    private QualityResult qualityResult;
    private IntegrationResult integrationResult;
    private Object skillRegistry;

    public SkillContext() {
        this.intentResult = new IntentResult();
        this.entityResult = new EntityResult();
        this.designResult = new DesignResult();
        this.qualityResult = new QualityResult();
        this.integrationResult = new IntegrationResult();
    }

    public IntentResult getIntentResult() { return intentResult; }
    public void setIntentResult(IntentResult v) { this.intentResult = v; }
    public EntityResult getEntityResult() { return entityResult; }
    public void setEntityResult(EntityResult v) { this.entityResult = v; }
    public DesignResult getDesignResult() { return designResult; }
    public void setDesignResult(DesignResult v) { this.designResult = v; }
    public QualityResult getQualityResult() { return qualityResult; }
    public void setQualityResult(QualityResult v) { this.qualityResult = v; }
    public IntegrationResult getIntegrationResult() { return integrationResult; }
    public void setIntegrationResult(IntegrationResult v) { this.integrationResult = v; }
    public Object getSkillRegistry() { return skillRegistry; }
    public void setSkillRegistry(Object v) { this.skillRegistry = v; }

    @Override
    public String toString() {
        return "SkillContext{intent=" + intentResult + ", entity=" + entityResult + "}";
    }
}
