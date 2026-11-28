package net.ooder.domain.spi.data;

import java.util.List;

/**
 * ★ 2026-10-18（P0 数据域查询契约）：专业域只读技能端口。
 *
 * <p>实现方（如 {@code ooder-biz-finance}）负责：</p>
 * <ol>
 *   <li>只查询 canonical 视图/mart，不对外暴露原始表；</li>
 *   <li>执行去重、零导入/测试主体剔除、日期范围与分页；</li>
 *   <li>返回 {@code canonical/authz/asOf/dataVersion} 元数据。</li>
 * </ol>
 *
 * <p>调用方（A 层/其他域）只依赖本接口，不依赖任何专业域实现。</p>
 */
public interface DomainQueryPort {

    /** 所属专业域 id（如 {@code finance}）。 */
    String domain();

    /** 本域对外技能契约清单。 */
    List<SkillContract> contracts();

    /** 执行一次只读查询（实现方必须校验参数与权限）。 */
    DomainQueryResponse query(DomainQueryRequest request);
}
