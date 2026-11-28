/**
 * $RCSfile: JSONUtil.java,v $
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
package net.ooder.web.json;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONWriter;
import net.ooder.annotation.EsbBeanAnnotation;
import net.ooder.common.util.json.Fastjson2Util;


@EsbBeanAnnotation(id = "JSON")
public class JSONUtil {

    public String toString(Object object) {
        return JSON.toJSONString(object, JSONWriter.Feature.PrettyFormat);
    }

    public JSONObject parseObject(String json) {
        JSONObject jsonObject = Fastjson2Util.parseObject(json);
        return jsonObject;
    }

    public JSONArray parseArray(String json) {
        JSONArray jsonObject = JSON.parseArray(json);
        return jsonObject;
    }


}
