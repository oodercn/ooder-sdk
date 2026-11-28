package net.ooder.bpm.client.api;

import net.ooder.annotation.EsbBeanAnnotation;
import net.ooder.annotation.MethodChinaName;
import net.ooder.bpm.client.data.SkillChangeBean;
import net.ooder.bpm.client.data.SkillDefBean;
import net.ooder.bpm.client.service.ISkillDefService;
import net.ooder.common.ContextType;
import net.ooder.common.TokenType;
import net.ooder.config.ResultModel;
import net.ooder.jds.core.esb.EsbUtil;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.List;

/**
 * ★ 技能定义 ESB 服务 API 面（P0 存储总线·下行）。
 *
 * <p>与 {@code IDSClientServiceAPI} / {@code FDTServiceAPI} 完全同构：本类既是
 * 客户端经 javassist 读取 {@code @RequestMapping} 生成远程代理的"契约类"
 * （因此**必须位于共享模块** ooder-workflow，否则客户端 {@code pool.getCtClass} 抛
 * {@code NotFoundException}），也是服务端接收 HTTP 的 Spring {@code @Controller}。</p>
 *
 * <p><b>路径刻意避开 {@code /api/skill}</b>：服务端已有 {@code SkillDefController}
 * 占用 {@code /api/skill/**}，若复用将产生映射冲突；故类级路径取
 * {@code /api/esb/skill/}。</p>
 *
 * <p><b>id 与地址</b>：{@code id="SkillDefService"}，dataType=Server ⇒ 客户端经
 * {@code ServiceAddressRegistry} 分路到 bpm-server（5340），而非回退全局
 * {@code user.serverUrl}（aiserver 9004，库不同）。</p>
 */
@Controller
@RequestMapping("/api/esb/skill/")
@MethodChinaName(cname = "技能定义服务")
@EsbBeanAnnotation(id = "SkillDefService", dataType = ContextType.Server, tokenType = TokenType.user)
public class SkillDefServiceAPI implements ISkillDefService {

    @Override
    @RequestMapping(method = RequestMethod.POST, value = "list")
    @MethodChinaName(cname = "技能定义列表")
    public @ResponseBody
    ResultModel<List<SkillDefBean>> listSkill(String form, String category, String provider) {
        return getService().listSkill(form, category, provider);
    }

    @Override
    @RequestMapping(method = RequestMethod.POST, value = "get")
    @MethodChinaName(cname = "技能定义详情")
    public @ResponseBody
    ResultModel<SkillDefBean> skillGet(String skillId) {
        return getService().skillGet(skillId);
    }

    @Override
    @RequestMapping(method = RequestMethod.POST, value = "changelog")
    @MethodChinaName(cname = "技能定义变更日志")
    public @ResponseBody
    ResultModel<List<SkillChangeBean>> skillChangelog(long since) {
        return getService().skillChangelog(since);
    }

    /** 服务端本地实现经 ESB 解析（{@code SkillDefApiServiceImpl}，id 同为 SkillDefService）。 */
    ISkillDefService getService() {
        return (ISkillDefService) EsbUtil.parExpression("$SkillDefService");
    }
}
