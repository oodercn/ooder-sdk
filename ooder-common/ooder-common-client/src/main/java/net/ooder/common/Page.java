/**
 * $RCSfile: Page.java,v $
 * $Revision: 1.0 $
 * $Date: 2025/08/25 $
 * <p>
 * Copyright (c) 2025 ooder.net
 * </p>
 * <p>
 * Company: ooder.net
 * </p>
 * <p>
 * License: MIT License
 * </p>
 */
package net.ooder.common;

import net.ooder.context.JDSActionContext;
import net.ooder.web.BaseParamsEnums;

public class Page {
    Integer pageIndex = 1;
    Integer pageSize = 20;

    /**
     * ★ A3(2026-09-07) 显式分页标记: Page() 默认构造(paged=false)不视为显式分页 —— 引擎内部大量
     * new BPMCondition() 默认即此, 若被误判分页会把全表查询截成默认 1/20; 仅显式 new Page(pageIndex,pageSize)
     * 的调用(paged=true)才触发引擎 DAO 层 LIMIT 下沉。
     */
    boolean paged = false;

    /**
     * ★ A3(2026-09-07) 引擎分页后回填的满足条件的记录总数(供 web/客户端翻页展示, 替代远端 web 层全量拉取后的 size 计算)。
     */
    Integer recordCount = 0;


    public Page(int pageIndex, int pageSize) {
        this.pageIndex = pageIndex;
        this.pageSize = pageSize;
        this.paged = true;
    }


    public Page() {
        Object npageIndex = JDSActionContext.getActionContext().getParams(BaseParamsEnums.pageIndex.toString());
        Object npageSize = JDSActionContext.getActionContext().getParams(BaseParamsEnums.pageSize.toString());

        if (npageIndex == null) {
            this.pageIndex = 1;
        } else {
            this.pageIndex = Integer.valueOf(npageIndex.toString());
        }
        if (npageSize == null) {
            this.pageSize = 20;
        } else {
            this.pageSize = Integer.valueOf(npageSize.toString());

        }
    }

    public boolean isPaged() {
        return paged;
    }

    public void setPaged(boolean paged) {
        this.paged = paged;
    }

    public Integer getRecordCount() {
        return recordCount;
    }

    public void setRecordCount(Integer recordCount) {
        this.recordCount = recordCount;
    }

    public Integer getPageIndex() {
        return pageIndex;
    }

    public void setPageIndex(Integer pageIndex) {
        this.pageIndex = pageIndex;
    }

    public Integer getPageSize() {
        return pageSize;
    }

    public void setPageSize(Integer pageSize) {
        this.pageSize = pageSize;
    }
}
