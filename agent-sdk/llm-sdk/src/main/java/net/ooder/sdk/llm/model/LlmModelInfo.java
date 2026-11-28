package net.ooder.sdk.llm.model;

import lombok.Data;
import lombok.Builder;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmModelInfo {

    private String id;
    private String name;
    private int contextLength;
    private boolean supportsFunctionCall;
    private boolean supportsVision;
    private boolean supportsStreaming;
    private boolean supportsEmbeddings;

    public LlmModelInfo(String id, String name) {
        this.id = id;
        this.name = name;
    }
}
