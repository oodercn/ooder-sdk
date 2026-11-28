package net.ooder.bpm.client.service;

import net.ooder.bpm.client.data.SkillChangeBean;
import net.ooder.bpm.client.data.SkillDefBean;
import net.ooder.config.ResultModel;

import java.util.List;

/**
 * ★ 技能定义 ESB 服务（P0 存储总线·下行通道）。
 *
 * <h3>定位</h3>
 * <p>平台没有"按 serviceName 反射分发"的通用网关，跨 JVM 调用 = 「接口 + API 类 +
 * 地址注册」三件套的静态声明（与 {@link IDSClientService} / {@link FDTService} 同构）。
 * 本接口即 bpm-server 技能定义（{@code BPM_SKILL_DEF}）的 ESB 可调用面。</p>
 *
 * <h3>服务端业务复用</h3>
 * <p>服务端已有等价 REST 实现（{@code SkillDefController#/api/skill/list}、
 * {@code /api/skill/{id}}、{@code /api/skill/changelog}），本接口不新增业务，
 * 只补齐"ESB 可调用面"。</p>
 */
public interface ISkillDefService {

    /**
     * 全量技能定义列表（对应 {@code GET /api/skill/list}）。
     *
     * @param form     形态过滤（可空）
     * @param category 类别过滤（可空）
     * @param provider 提供者过滤（可空）
     */
    ResultModel<List<SkillDefBean>> listSkill(String form, String category, String provider);

    /**
     * 单个技能定义（对应 {@code GET /api/skill/{skillId}}）。
     *
     * @return 不存在时 {@code data} 为 {@code null}
     */
    ResultModel<SkillDefBean> skillGet(String skillId);

    /**
     * 增量变更（对应 {@code GET /api/skill/changelog?since=}）。
     *
     * @param since 上次同步时间戳（毫秒）
     */
    ResultModel<List<SkillChangeBean>> skillChangelog(long since);
}
