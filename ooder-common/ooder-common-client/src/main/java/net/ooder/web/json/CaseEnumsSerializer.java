package net.ooder.web.json;

import com.alibaba.fastjson2.JSONReader;
import com.alibaba.fastjson2.JSONWriter;
import com.alibaba.fastjson2.reader.ObjectReader;
import com.alibaba.fastjson2.writer.ObjectWriter;
import net.ooder.annotation.Enumstype;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Type;

public class CaseEnumsSerializer implements ObjectWriter, ObjectReader {
    public static final CaseEnumsSerializer instance = new CaseEnumsSerializer();

    public CaseEnumsSerializer() {
        super();
    }

    @Override
    public void write(JSONWriter jsonWriter, Object object, Object fieldName, Type fieldType, long features) {
        Enumstype enumstype = (Enumstype) object;
        if (enumstype != null && enumstype.getName() != null) {
            jsonWriter.writeString(enumstype.getName());
        } else {
            jsonWriter.writeNull();
        }
    }

    @Override
    public Object readObject(JSONReader jsonReader, Type fieldType, Object fieldName, long features) {
        String json = jsonReader.readAny().toString();
        if (fieldType instanceof Class) {
            Class enumClass = (Class) fieldType;
            if (enumClass.isEnum()) {
                try {
                    Enumstype[] enums = (Enumstype[]) enumClass.getMethod("values").invoke(null);
                    for (Enumstype enumstype : enums) {
                        if (enumstype.getType().toUpperCase().equals(json.toUpperCase())) {
                            return enumstype;
                        }
                    }
                } catch (IllegalAccessException e) {
                    e.printStackTrace();
                } catch (InvocationTargetException e) {
                    e.printStackTrace();
                } catch (NoSuchMethodException e) {
                    e.printStackTrace();
                }
            }
        }
        return null;
    }

    @Override
    public long getFeatures() {
        return 0;
    }

}
