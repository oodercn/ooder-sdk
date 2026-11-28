package net.ooder.config;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PropertiesLoaderUtils;

import java.io.IOException;
import java.util.List;
import java.util.Properties;

/**
 * 独立配置读取器
 * 用于在非Spring环境中读取配置文件
 */
public class ConfigReader {
    
    private static final String DEFAULT_CONFIG_FILE = "application.properties";
    
    /**
     * 读取默认配置文件（application.properties）
     * @return DatabaseProperties 数据库配置属性
     */
    public static DatabaseProperties readDatabaseConfig() {
        return readDatabaseConfig(DEFAULT_CONFIG_FILE);
    }
    
    /**
     * 读取指定配置文件
     * @param configFile 配置文件路径
     * @return DatabaseProperties 数据库配置属性
     */
    public static DatabaseProperties readDatabaseConfig(String configFile) {
        try {
            Properties properties = loadProperties(configFile);
            return bindDatabaseProperties(properties);
        } catch (IOException e) {
            throw new RuntimeException("Failed to read database configuration", e);
        }
    }
    
    /**
     * 读取多个配置文件
     * @param configFiles 配置文件路径列表
     * @return DatabaseProperties 数据库配置属性
     */
    public static DatabaseProperties readDatabaseConfig(List<String> configFiles) {
        try {
            Properties properties = new Properties();
            for (String configFile : configFiles) {
                Properties fileProps = loadProperties(configFile);
                properties.putAll(fileProps);
            }
            return bindDatabaseProperties(properties);
        } catch (IOException e) {
            throw new RuntimeException("Failed to read database configuration", e);
        }
    }
    
    private static Properties loadProperties(String configFile) throws IOException {
        Properties properties = new Properties();
        Resource resource = new ClassPathResource(configFile);
        if (resource.exists()) {
            properties = PropertiesLoaderUtils.loadProperties(resource);
        }
        return properties;
    }
    
    private static DatabaseProperties bindDatabaseProperties(Properties properties) {
        DatabaseProperties dbProps = new DatabaseProperties();
        dbProps.setUrl(properties.getProperty("ooder.database.url", ""));
        dbProps.setUsername(properties.getProperty("ooder.database.username", ""));
        dbProps.setPassword(properties.getProperty("ooder.database.password", ""));
        dbProps.setDriver(properties.getProperty("ooder.database.driver", ""));
        return dbProps;
    }
    
    /**
     * 读取用户配置
     * @return UserProperties 用户配置属性
     */
    public static UserProperties readUserConfig() {
        return readUserConfig(DEFAULT_CONFIG_FILE);
    }
    
    /**
     * 读取指定配置文件的用户配置
     * @param configFile 配置文件路径
     * @return UserProperties 用户配置属性
     */
    public static UserProperties readUserConfig(String configFile) {
        try {
            Properties properties = loadProperties(configFile);
            return bindUserProperties(properties);
        } catch (IOException e) {
            throw new RuntimeException("Failed to read user configuration", e);
        }
    }
    
    /**
     * 读取多个配置文件的用户配置
     * @param configFiles 配置文件路径列表
     * @return UserProperties 用户配置属性
     */
    public static UserProperties readUserConfig(List<String> configFiles) {
        try {
            Properties properties = new Properties();
            for (String configFile : configFiles) {
                Properties fileProps = loadProperties(configFile);
                properties.putAll(fileProps);
            }
            return bindUserProperties(properties);
        } catch (IOException e) {
            throw new RuntimeException("Failed to read user configuration", e);
        }
    }
    
    private static UserProperties bindUserProperties(Properties properties) {
        UserProperties userProps = new UserProperties();
        userProps.setUsername(properties.getProperty("user.username"));
        userProps.setUserpassword(properties.getProperty("user.userpassword"));
        userProps.setPassword(properties.getProperty("user.password"));
        userProps.setPersonid(properties.getProperty("user.personid"));
        userProps.setSystemCode(properties.getProperty("user.systemCode"));
        userProps.setConfigName(properties.getProperty("user.configName"));
        userProps.setIndex(properties.getProperty("index"));
        userProps.setServerUrl(properties.getProperty("user.serverUrl"));
        userProps.setLoginUrl(properties.getProperty("user.loginUrl", "/api/sys/syslogin"));
        userProps.setClitentLoginUrl(properties.getProperty("user.clitentLoginUrl", "/api/sys/clientLogin"));
        userProps.setPanelDisplayName(properties.getProperty("user.panelDisplayName"));
        userProps.setTitle(properties.getProperty("user.title"));
        
        String filePort = properties.getProperty("user.filePort");
        if (filePort != null && !filePort.isEmpty()) {
            userProps.setFilePort(Integer.parseInt(filePort));
        }
        
        String proxyPort = properties.getProperty("user.proxyPort");
        if (proxyPort != null && !proxyPort.isEmpty()) {
            userProps.setProxyPort(Integer.parseInt(proxyPort));
        }
        
        userProps.setProxyHost(properties.getProperty("user.proxyHost", "http://127.0.0.1"));
        userProps.setEsdServerPort(properties.getProperty("user.esdServerPort", "8091"));
        userProps.setWebServerPort(properties.getProperty("user.webServerPort", "8081"));
        
        String msgport = properties.getProperty("user.msgport");
        if (msgport != null && !msgport.isEmpty()) {
            userProps.setMsgport(Integer.parseInt(msgport));
        }
        
        userProps.setUdpUrl(properties.getProperty("user.udpUrl"));
        userProps.setAutoLogin(Boolean.parseBoolean(properties.getProperty("user.autoLogin", "false")));
        userProps.setSavePassword(Boolean.parseBoolean(properties.getProperty("suser.avePassword", "false")));
        userProps.setOffLine(Boolean.parseBoolean(properties.getProperty("user.offLine", "true")));
        
        return userProps;
    }
}
