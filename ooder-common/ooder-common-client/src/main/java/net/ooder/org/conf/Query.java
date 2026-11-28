package net.ooder.org.conf;

import net.ooder.common.cache.CacheSizes;
import net.ooder.common.cache.Cacheable;
import net.ooder.common.util.CaselessStringKeyHashMap;

import java.io.Serializable;

/**
 * Query 类用于表示查询信息，实现了 Cacheable 和 Serializable 接口。
 */
public class Query implements Cacheable, Serializable {
    private String type;
    private CaselessStringKeyHashMap sqlClauses;

    public Query() {
    }

    public Query(String type, CaselessStringKeyHashMap sqlClauses) {
        this.type = type;
        this.sqlClauses = sqlClauses;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public CaselessStringKeyHashMap getSqlClauses() {
        return sqlClauses;
    }

    public void setSqlClauses(CaselessStringKeyHashMap sqlClauses) {
        this.sqlClauses = sqlClauses;
    }

    public SqlClause getSqlClause(String name) {
        return (SqlClause) sqlClauses.get(name);
    }


    public int getCachedSize() {
        int size = 0;
        size += CacheSizes.sizeOfString(type);
        size += CacheSizes.sizeOfMap(sqlClauses);
        return size;
    }
}