package net.ooder.org.conf;

import net.ooder.common.cache.CacheSizes;
import net.ooder.common.cache.Cacheable;

import java.io.Serializable;

//字段映射类
	public class ColumnMapping implements Cacheable, Serializable {
	//属性，与Org, Person等类的属性
	private String property;
	//字段的别名，用于ResultSet的getString()方法取数据时
	private String columnAlias;
	//字段名称，用于拼Where语句时用
	private String column;

	public String getProperty() {
		return property;
	}

	public void setProperty(String property) {
		this.property = property;
	}

	public String getColumnAlias() {
		return columnAlias;
	}

	public void setColumnAlias(String columnAlias) {
		this.columnAlias = columnAlias;
	}

	public String getColumn() {
		return column;
	}

	public void setColumn(String column) {
		this.column = column;
	}

	public String toString() {
		return getColumn();
	}

	public int getCachedSize() {
		int size = 0;
		size += CacheSizes.sizeOfString(property);
		size += CacheSizes.sizeOfString(columnAlias);
		size += CacheSizes.sizeOfString(column);
		return size;
	}
}