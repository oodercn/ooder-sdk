package net.ooder.sdk.llm.model;

import lombok.Data;
import lombok.Builder;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmProviderInfo {

    private String id;
    private String name;
    private String type;
    private List<LlmModelInfo> models;

    public LlmProviderInfo(String id, String name, String type) {
        this.id = id;
        this.name = name;
        this.type = type;
    }
}
