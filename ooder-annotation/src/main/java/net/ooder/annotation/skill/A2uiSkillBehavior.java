package net.ooder.annotation.skill;

import com.alibaba.fastjson2.JSONObject;
import net.ooder.annotation.ui.ModuleViewType;

import java.util.List;
import java.util.Map;

public interface A2uiSkillBehavior {

    String getSkillId();

    String getComponentType();

    ModuleViewType getModuleViewType();

    String getCategory();

    String buildGenJson(String moduleName, String caption, List<String> fields, Map<String, Object> options);

    Map<String, Object> buildFromNaturalLanguage(String query);

    List<String> getKeywords();

    JSONObject toCardJson();
}
