package net.ooder.bpm.client.data;

import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONReader;
import com.alibaba.fastjson2.reader.ObjectReader;
import net.ooder.common.database.dao.DAOException;
import net.ooder.common.database.dao.DAOFactory;
import net.ooder.common.database.metadata.MetadataFactory;
import net.ooder.common.database.metadata.TableInfo;
import net.ooder.jds.core.esb.EsbUtil;

import java.lang.reflect.Type;
import java.util.Set;

public class DataMapDeserializer implements ObjectReader<DataMap> {
    public static final DataMapDeserializer instance = new DataMapDeserializer();
    public static final String PAGECTXNAME = "PAGECTX";

    @Override
    public DataMap readObject(JSONReader jsonReader, Type fieldType, Object fieldName, long features) {
        JSONObject obj = jsonReader.read(JSONObject.class);
        if (obj == null) {
            return null;
        }
        Set<String> keySet = obj.keySet();
        DataMap componentMap = EsbUtil.parExpression("$DataMap", DataMap.class);
        for (String key : keySet) {
            if (!key.equals(PAGECTXNAME)) {
                JSONObject componenobj = obj.getJSONObject(key);
                String tableName = componenobj.getString("tableName");
                String configKey = componenobj.getString("configKey");
                try {
                    if (configKey != null && tableName != null && !configKey.equals("") && !tableName.equals("")) {
                        TableInfo info = this.getMetadataFactory(configKey).getTableInfo(tableName);
                        DAOFactory<Object> factory = new DAOFactory<>(info);
                        Object dbMap = JSONObject.parseObject(componenobj.toJSONString(), factory.getDAO().getBeanClass(true));
                        componentMap.put(key, dbMap);
                    }

                } catch (DAOException e) {
                    e.printStackTrace();
                }
            }
        }
        return componentMap;
    }

    public MetadataFactory getMetadataFactory(String configKey) throws DAOException {
        MetadataFactory factory = MetadataFactory.getInstance(configKey);
        if (factory == null) {
            throw new DAOException("Database connection failed! configKey[" + configKey + "]");
        }
        return factory;
    }

}
