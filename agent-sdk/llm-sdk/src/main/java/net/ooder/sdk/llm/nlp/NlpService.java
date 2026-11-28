package net.ooder.sdk.llm.nlp;

import java.util.List;
import java.util.Map;

public interface NlpService {

    String recognizeIntent(String query, List<String> intentOptions);

    Map<String, String> extractEntities(String query);

    String generateCode(String prompt);
}
