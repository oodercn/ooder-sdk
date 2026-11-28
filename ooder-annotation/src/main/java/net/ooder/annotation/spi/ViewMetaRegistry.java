package net.ooder.annotation.spi;

import net.ooder.annotation.ui.ModuleViewType;

/**
 * ViewMeta 类注册 SPI 接口
 * 用于解耦 annotation 模块和具体的 ViewMeta 实现类
 */
public interface ViewMetaRegistry {
    
    /**
     * 注册 ViewMeta 类映射
     * 
     * @param moduleViewType 模块视图类型
     * @return ViewMeta 类的完整类名，如果无法处理则返回 null
     */
    String getViewMetaClassName(ModuleViewType moduleViewType);
    
    /**
     * 获取此注册器的优先级，数字越小优先级越高
     * 默认优先级为 100
     */
    default int getPriority() {
        return 100;
    }
}
