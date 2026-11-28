package net.ooder.sdk.nlp.design;

import java.util.ArrayList;
import java.util.List;

/**
 * Nav容器的子视图定义。
 * 由LLM直接声明子视图结构，消除Controller侧从llmMeta/fieldConfigMap猜测childViewMetas的逻辑。
 *
 * moduleViewType使用String而非枚举，避免agent-sdk-core对ooder-annotation的依赖。
 * 合法值: GRIDCONFIG/FORMCONFIG/TREECONFIG/GALLERYCONFIG/BLOCKCONFIG/LAYOUTCONFIG等
 */
public class ChildViewDescriptor {

    /** 子视图的ModuleViewType(String形式) */
    private String moduleViewType;

    /** 子视图的字段列表 */
    private List<FieldDescriptor> fields = new ArrayList<>();

    /** 子视图名称 */
    private String viewName;

    public ChildViewDescriptor() {}

    public ChildViewDescriptor(String moduleViewType, String viewName) {
        this.moduleViewType = moduleViewType;
        this.viewName = viewName;
    }

    public String getModuleViewType() { return moduleViewType; }
    public void setModuleViewType(String moduleViewType) { this.moduleViewType = moduleViewType; }

    public List<FieldDescriptor> getFields() { return fields; }
    public void setFields(List<FieldDescriptor> fields) { this.fields = fields != null ? fields : new ArrayList<>(); }

    public String getViewName() { return viewName; }
    public void setViewName(String viewName) { this.viewName = viewName; }

    /** 便捷方法：提取字段名列表 */
    public List<String> extractFieldNames() {
        List<String> names = new ArrayList<>();
        for (FieldDescriptor fd : fields) {
            names.add(fd.getFieldName());
        }
        return names;
    }
}
