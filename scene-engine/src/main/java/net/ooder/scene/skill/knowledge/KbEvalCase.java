package net.ooder.scene.skill.knowledge;

import java.util.List;

/**
 * 知识库评测单条用例 —— 由候选的 {@code qaPairs} 生成，或人工录入。
 *
 * @author ooder
 * @since 2.4 (T1-1)
 */
public class KbEvalCase {

    /** 用例 ID */
    private String caseId;

    /** 测试问题 */
    private String question;

    /** 期望命中的文档 ID 列表（可为空 → 只计相似度不判命中） */
    private List<String> expectedDocIds;

    /** 实际命中文档 ID 列表（检索返回，按分数降序） */
    private List<String> hitDocIds;

    /** 期望文档在结果中的排名（1-based；0=未命中） */
    private int hitRank;

    /** 最高相似度 */
    private double similarity;

    /** 是否通过（命中期望文档，或在无期望时相似度达标） */
    private boolean passed;

    public KbEvalCase() {}

    public KbEvalCase(String caseId, String question, List<String> expectedDocIds) {
        this.caseId = caseId;
        this.question = question;
        this.expectedDocIds = expectedDocIds;
    }

    public String getCaseId() { return caseId; }
    public void setCaseId(String caseId) { this.caseId = caseId; }

    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }

    public List<String> getExpectedDocIds() { return expectedDocIds; }
    public void setExpectedDocIds(List<String> expectedDocIds) { this.expectedDocIds = expectedDocIds; }

    public List<String> getHitDocIds() { return hitDocIds; }
    public void setHitDocIds(List<String> hitDocIds) { this.hitDocIds = hitDocIds; }

    public int getHitRank() { return hitRank; }
    public void setHitRank(int hitRank) { this.hitRank = hitRank; }

    public double getSimilarity() { return similarity; }
    public void setSimilarity(double similarity) { this.similarity = similarity; }

    public boolean isPassed() { return passed; }
    public void setPassed(boolean passed) { this.passed = passed; }
}
