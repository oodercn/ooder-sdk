package net.ooder.scene.flow;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 活动执行器注册表契约测试（★ 2026-09-29 codeAgent 闭环修复）。
 *
 * <p>背景：{@code ActivityDispatcher} 是按活动自带的 {@code skillId} **精确**取执行器的，而宿主侧桥接器
 * 原来只注册了 {@code "nlp-design-service"} 一个键 —— 于是 {@code validate}/{@code deploy}/
 * {@code pi_integrate} 乃至一整族 {@code sandbox_*} 活动在流程里**永远找不到执行器**，
 * 落到 "No executor registered" 后仍被标成 COMPLETED（静默假成功，主界面上闭环看着跑完了、其实什么都没执行）。</p>
 *
 * <p>本测试钉死两条：① 精确键命中优先；② 精确未命中时可回退到默认执行器 {@code "*"}；
 * ③ 两者都没有时**必须返回 null**（由上方 ActivityDispatcher 显式判失败，而不是假装成功）。</p>
 */
@DisplayName("活动执行器注册表：精确优先 + 默认执行器(*)回退 + 缺失返回 null")
class ActivityExecutorRegistryTest {

    private static SkillFlowEngine.ActivityExecutor exec(String tag) {
        return context -> java.util.Collections.singletonMap("tag", tag);
    }

    @Test
    @DisplayName("精确注册的 skillId 命中自身（不串到默认执行器）")
    void exactRegistrationWins() {
        SkillFlowEngine engine = new SkillFlowEngine();
        engine.registerActivityExecutor("*", exec("default"));
        engine.registerActivityExecutor("pi_integrate", exec("exact"));

        SkillFlowEngine.ActivityExecutor got = engine.getActivityExecutor("pi_integrate");
        assertNotNull(got);
        assertEquals("exact", got.execute(null).get("tag"));
    }

    @Test
    @DisplayName("未精确注册时回退到默认执行器 \"*\"（沙箱 sandbox_* 一族靠它兜住）")
    void fallsBackToDefaultExecutor() {
        SkillFlowEngine engine = new SkillFlowEngine();
        engine.registerActivityExecutor("*", exec("default"));

        // sandbox_* 一族不必逐个精确注册
        assertEquals("default", engine.getActivityExecutor("sandbox_compile").execute(null).get("tag"));
        assertEquals("default", engine.getActivityExecutor("sandbox_read_logs").execute(null).get("tag"));
    }

    @Test
    @DisplayName("没有默认执行器时未知 skillId 必须返回 null（让上层显式判失败，不许假成功）")
    void unknownReturnsNullWithoutDefault() {
        SkillFlowEngine engine = new SkillFlowEngine();
        engine.registerActivityExecutor("nlp-design-service", exec("design"));
        assertNull(engine.getActivityExecutor("sandbox_trace"));
        assertNull(engine.getActivityExecutor(null));
    }

    @Test
    @DisplayName("默认执行器键是公开常量 \"*\"（宿主桥接器按它注册，改字即破坏约定）")
    void defaultExecutorKeyIsPublicContract() {
        assertEquals("*", SkillFlowEngine.DEFAULT_EXECUTOR_KEY);
    }
}
