package net.ooder.common.util.json;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONReader;
import com.alibaba.fastjson2.JSONWriter;
import com.alibaba.fastjson2.reader.ObjectReader;
import com.alibaba.fastjson2.writer.ObjectWriter;

import java.lang.reflect.Type;
import net.ooder.common.util.json.Fastjson2Util;

public class JSONEditorSerializer implements ObjectWriter, ObjectReader {
    public static final JSONEditorSerializer instance = new JSONEditorSerializer();

    public JSONEditorSerializer() {
        super();
    }

    @Override
    public void write(JSONWriter jsonWriter, Object object, Object fieldName, Type fieldType, long features) {
        String json = JSON.toJSONString(object);
        jsonWriter.writeRaw(json);
    }

    @Override
    public Object readObject(JSONReader jsonReader, Type fieldType, Object fieldName, long features) {
        String json = jsonReader.readString();
        if (json == null) {
            return null;
        }
        return Fastjson2Util.parseObject(json, fieldType);
    }

    @Override
    public long getFeatures() {
        return 0;
    }
}
