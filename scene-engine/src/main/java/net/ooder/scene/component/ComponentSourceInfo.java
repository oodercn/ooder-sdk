package net.ooder.scene.component;

import java.util.List;

/**
 * L4 源码信息 - 组件的JS源码参考
 *
 * <p>用于代码级参考阶段，提供组件的前端源码路径、子模块和关键API，
 * 使LLM在需要时能够引用正确的源码实现。</p>
 */
public class ComponentSourceInfo {

    /** JS模块主路径（如 "ood/js/UI/TreeGrid.js"） */
    private String jsModulePath;

    /** JS子模块路径列表 */
    private List<String> jsSubModules;

    /** 关键API方法列表（如 ["getSelectedRow()", "reload()"]） */
    private List<String> keyApis;

    /** UI组件类名（如 "TreeGridUIComponent"） */
    private String uiComponentClass;

    /** 数据元数据类名（如 "CustomTreeGridDataMeta"） */
    private String dataMetaClass;

    public ComponentSourceInfo() {
    }

    public ComponentSourceInfo(String jsModulePath, List<String> jsSubModules,
                               List<String> keyApis, String uiComponentClass, String dataMetaClass) {
        this.jsModulePath = jsModulePath;
        this.jsSubModules = jsSubModules;
        this.keyApis = keyApis;
        this.uiComponentClass = uiComponentClass;
        this.dataMetaClass = dataMetaClass;
    }

    public String getJsModulePath() { return jsModulePath; }
    public void setJsModulePath(String jsModulePath) { this.jsModulePath = jsModulePath; }
    public List<String> getJsSubModules() { return jsSubModules; }
    public void setJsSubModules(List<String> jsSubModules) { this.jsSubModules = jsSubModules; }
    public List<String> getKeyApis() { return keyApis; }
    public void setKeyApis(List<String> keyApis) { this.keyApis = keyApis; }
    public String getUiComponentClass() { return uiComponentClass; }
    public void setUiComponentClass(String uiComponentClass) { this.uiComponentClass = uiComponentClass; }
    public String getDataMetaClass() { return dataMetaClass; }
    public void setDataMetaClass(String dataMetaClass) { this.dataMetaClass = dataMetaClass; }
}
