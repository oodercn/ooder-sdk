package net.ooder.scene;

/**
 * 场景路由器接口 — 根据 workMode + buildLevel 路由到对应的场景组
 * <p>
 * 替代硬编码的 WORK_MODE_STEP_ORDERS_FALLBACK 和 designerOnly 过滤逻辑。
 * 实现类从 scene-routing.json 配置读取路由规则，运行期按配置驱动。
 * <p>
 * 接口定义在 scene-engine 层，避免上层(ooder-pro)跨模块依赖。
 * 实现类在 ooder-pro 中注入 BuildLevel 枚举逻辑。
 *
 * @since 3.0
 */
public interface SceneRouter {

    /**
     * 路由结果
     */
    class RouteResult {
        private final String sceneGroupId;
        private final String effectiveBuildLevel;
        private final String routeId;
        private final String description;

        public RouteResult(String sceneGroupId, String effectiveBuildLevel, String routeId, String description) {
            this.sceneGroupId = sceneGroupId;
            this.effectiveBuildLevel = effectiveBuildLevel;
            this.routeId = routeId;
            this.description = description;
        }

        public String getSceneGroupId() { return sceneGroupId; }
        public String getEffectiveBuildLevel() { return effectiveBuildLevel; }
        public String getRouteId() { return routeId; }
        public String getDescription() { return description; }

        /** 是否包含 Repository/DAO 生成步骤 — 只有SCG-ARCHITECT-PREVIEW不包含 */
        public boolean includesRepository() {
            return !"SCG-ARCHITECT-PREVIEW".equals(sceneGroupId);
        }

        /** 是否包含发布步骤 — 只有SCG-ARCHITECT-PREVIEW不包含 */
        public boolean includesPublish() {
            return !"SCG-ARCHITECT-PREVIEW".equals(sceneGroupId);
        }

        /** 是否包含编译步骤 — 只有SCG-ARCHITECT-PREVIEW不包含 */
        public boolean includesCompile() {
            return !"SCG-ARCHITECT-PREVIEW".equals(sceneGroupId);
        }
    }

    /**
     * 根据工作模式和构建级别路由到对应的场景组
     *
     * @param workMode   工作模式: architect / business
     * @param buildLevel 构建级别名称(如 ENTITY_ONLY/FULL_BUILD)，可为null
     * @return 路由结果，不为null
     */
    RouteResult route(String workMode, String buildLevel);

    /**
     * 获取触发路由（编译失败->LLM增强 等）
     *
     * @param triggerCondition 触发条件关键词
     * @param sourceScene      来源场景
     * @return 目标场景组ID，null表示无匹配
     */
    String resolveTriggerRoute(String triggerCondition, String sourceScene);

    /**
     * 清除缓存（配置更新时调用）
     */
    void clearCache();
}
