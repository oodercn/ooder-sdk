package net.ooder.sdk.nlp.context;

import net.ooder.sdk.nlp.context.PageBinding;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

public class ConversationContext implements Serializable {
    private static final long serialVersionUID = 1L;
    private String query;
    private String originalQuery;
    private List<Object> conversationHistory;
    private List<PageBinding> pageBindings;
    private int turnCount;
    private java.util.Map<String, Object> previousResult;

    public ConversationContext() {
        this.pageBindings = new ArrayList<>();
    }

    public String getQuery() { return query; }
    public void setQuery(String v) { this.query = v; }
    public String getOriginalQuery() { return originalQuery; }
    public void setOriginalQuery(String v) { this.originalQuery = v; }
    public List<Object> getConversationHistory() { return conversationHistory; }
    public void setConversationHistory(List<Object> v) { this.conversationHistory = v; }
    public List<PageBinding> getPageBindings() { return pageBindings; }
    public void setPageBindings(List<PageBinding> v) { this.pageBindings = v; }
    public int getTurnCount() { return turnCount; }
    public void setTurnCount(int v) { this.turnCount = v; }
    public java.util.Map<String, Object> getPreviousResult() { return previousResult; }
    public void setPreviousResult(java.util.Map<String, Object> v) { this.previousResult = v; }

    public void addPageBinding(PageBinding binding) {
        if (this.pageBindings == null) this.pageBindings = new ArrayList<>();
        this.pageBindings.add(binding);
    }

    public PageBinding getPrimaryBinding() {
        if (pageBindings == null) return null;
        return pageBindings.stream()
            .filter(b -> b.getRole() == PageBinding.Role.PRIMARY)
            .findFirst().orElse(null);
    }

    @Override
    public String toString() {
        return "ConversationContext{query=" + query + ", bindings=" + (pageBindings != null ? pageBindings.size() : 0) + "}";
    }
}
