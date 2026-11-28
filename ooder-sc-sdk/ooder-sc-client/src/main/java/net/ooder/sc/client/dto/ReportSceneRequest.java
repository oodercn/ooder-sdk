package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ 标准北向协议 v1.0 §2.1「nodeClient · 场景实体上报」请求 DTO（{@code scenes} → §2.1.6）。
 *
 * <p>语义（契约 §1.5）：{@code scenes} 字段缺失 ⇒ 不修改；{@code scenes: [] ⇒ 清空}；{@code scenes: [..]} ⇒ 全量覆盖。</p>
 *
 * <p>复用场景实体 DTO {@link SceneDTO}（含 {@code participants / capabilityBindings / knowledgeBindings}
 * 三类嵌套绑定），保证"场景是什么"可被完整上报与克隆重建（契约 §10.2）。</p>
 */
public class ReportSceneRequest {

    @JSONField(name = "scenes")
    private List<SceneDTO> scenes;

    public List<SceneDTO> getScenes() {
        return scenes;
    }

    public void setScenes(List<SceneDTO> scenes) {
        this.scenes = scenes;
    }

    /** D5：收全错误（§附B：{@code scenes[].sceneId} 必填）。 */
    public List<String> validate() {
        List<String> errs = new ArrayList<>();
        if (scenes != null) {
            for (int i = 0; i < scenes.size(); i++) {
                SceneDTO s = scenes.get(i);
                if (s != null) {
                    errs.addAll(s.validate());
                }
            }
        }
        return errs;
    }
}
