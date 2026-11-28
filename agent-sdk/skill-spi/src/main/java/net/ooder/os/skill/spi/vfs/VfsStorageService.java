package net.ooder.os.skill.spi.vfs;

import java.io.InputStream;
import java.util.List;

public interface VfsStorageService {

    String getSkillId();

    String getStorageRootPath();

    String createFolderPath();

    List<String> getServerURLList();

    boolean exists(String path);

    void mkdirs(String path);

    long write(String path, InputStream input);

    InputStream read(String path);

    long getLength(String path);

    boolean delete(String path);

    String getMD5Hash(String path);

    boolean testConnection(String path);
}
