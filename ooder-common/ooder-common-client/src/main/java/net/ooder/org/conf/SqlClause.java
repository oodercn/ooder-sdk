package net.ooder.org.conf;

import net.ooder.common.cache.CacheSizes;
import net.ooder.common.cache.Cacheable;
import net.ooder.common.util.CaselessStringKeyHashMap;

import java.io.Serializable;
import java.util.Map;

//SQL语句
	public class SqlClause implements Cacheable, Serializable {
		private String type;
		private String tableName;


		private String mainClause;
		private String topIds;
		private String whereClause;
		private String updataClause;
		private String insertClause;
		private String deleteClause;
		private String orderClause;
		private CaselessStringKeyHashMap columnMappings;

		public SqlClause() {
		}

		public SqlClause(String type, String mainClause, CaselessStringKeyHashMap columnMappings) {
			this.type = type;
			this.mainClause = mainClause;
			this.columnMappings = columnMappings;
		}


		public String getTableName() {
			return tableName;
		}

		public void setTableName(String tableName) {
			this.tableName = tableName;
		}

		public String getType() {
			return type;
		}
		public void setType(String type) {
			this.type = type;
		}
		public String getMainClause() {
			return mainClause;
		}
		public void setMainClause(String mainClause) {
			this.mainClause = mainClause;
		}
		public String getWhereClause() {
			return whereClause;
		}
		public void setWhereClause(String whereClause) {
			this.whereClause = whereClause;
		}
		public String getOrderClause() {
			return orderClause;
		}
		public void setOrderClause(String orderClause) {
			this.orderClause = orderClause;
		}
		public Map getColumnMappings() {
			return columnMappings;
		}
		public void setColumnMappings(CaselessStringKeyHashMap columnMappings) {
			this.columnMappings = columnMappings;
		}
		public String getUpdataClause() {
			return updataClause;
		}

		public void setUpdataClause(String updataClause) {
			this.updataClause = updataClause;
		}

		public String getInsertClause() {
			return insertClause;
		}

		public void setInsertClause(String insertClause) {
			this.insertClause = insertClause;
		}

		public int getCachedSize() {
			int size = 0;
		    size += CacheSizes.sizeOfString(type);
			size += CacheSizes.sizeOfString(tableName);
		    size += CacheSizes.sizeOfString(topIds);
		    size += CacheSizes.sizeOfString(mainClause);
		    size += CacheSizes.sizeOfString(whereClause);
		    size += CacheSizes.sizeOfString(orderClause);
		    size += CacheSizes.sizeOfString(updataClause);
		    size += CacheSizes.sizeOfString(insertClause);
		    size += CacheSizes.sizeOfString(deleteClause);
		    size += CacheSizes.sizeOfMap(columnMappings);
			return size;
		}

		public String getDeleteClause() {
			return deleteClause;
		}

		public void setDeleteClause(String deleteClause) {
			this.deleteClause = deleteClause;
		}

		public String getTopIds() {
			return topIds;
		}

		public void setTopIds(String topIds) {
			this.topIds = topIds;
		}

		
	}
