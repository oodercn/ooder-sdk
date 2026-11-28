package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ 标准北向协议 v1.0 §2.1「nodeClient · {@code POST /api/sc/node/{id}/activate}」请求 DTO。
 *
 * <p>{@code keyword} 为激活口令（服务端配置 {@code skill.center.activation-keyword} 时必填匹配）；
 * 未配置口令 ⇒ 服务端不校验，本字段可缺省（§1.4：缺失 ≡ null ≡ 不做校验）。</p>
 */
public class ActivateRequest {

    @JSONField(name = "keyword")
    private String keyword;

    public String getKeyword() {
        return keyword;
    }

    public void setKeyword(String keyword) {
        this.keyword = keyword;
    }

    /** D5：口令无长度上限约定（协议 §2.1 未给），故仅返回空错误清单。 */
    public List<String> validate() {
        return new ArrayList<>();
    }
}
