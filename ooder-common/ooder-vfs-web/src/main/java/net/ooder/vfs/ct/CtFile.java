package net.ooder.vfs.ct;

import com.alibaba.fastjson2.annotation.JSONField;
import  net.ooder.common.JDSException;
import  net.ooder.common.md5.MD5InputStream;
import  net.ooder.vfs.*;

import java.util.*;

/**
 * CtFile 实现了 FileInfo 接口，用于表示文件信息。
 */
public class CtFile implements FileInfo {
    private String ID;
    private String name;
    private String path = "";
    private Integer fileType;
    private String personId;
    private Long createTime;
    private String description;
    private String folderId;
    private String right;
    private String oldFolderId;
    private String currentVersonId;
    private String currentVersonFileHash;
    private Set<String> fileIdVersionList;
    private Set<String> fileIdLinkList;
    private Set<String> currViewIdList;
    private Set<String> roleIds;
    public Long updateTime;
    boolean isModified = false;
    
    private FileInfo originalFileInfo;

    /**
     * 获取原始 FileInfo 对象（被 CtFile 包装的对象）。
     * 当需要将 FileInfo 强转为 LocalFile 等具体类型时，应使用此方法获取原始对象。
     * @return 原始 FileInfo 对象
     */
    public FileInfo getOriginalFileInfo() {
        return originalFileInfo;
    }

    /**
     * 构造函数，从 FileInfo 对象创建 CtFile。
     * @param file 原始文件信息对象
     */
    public CtFile(FileInfo file) {
        this.originalFileInfo = file;
        this.ID = file.getID();
        this.createTime = file.getCreateTime();
        this.name = file.getName();
        this.fileType = file.getFileType();
        this.description = file.getDescription();
        this.folderId = file.getFolderId();
        this.personId = file.getPersonId();
        this.fileIdLinkList = file.getLinkIds();
        this.fileIdVersionList = file.getVersionIds();
        this.currentVersonId = file.getCurrentVersonId();
        this.currentVersonFileHash = file.getCurrentVersonFileHash();
        this.currViewIdList = file.getCurrentViewIds();
        this.path = file.getPath();
        if (path == null) {
            path = getFolder().getPath() + name;
        }
    }

    public Long getUpdateTime() {
        return updateTime;
    }

    public void setUpdateTime(Long updateTime) {
        this.updateTime = updateTime;
    }

    public void setName(String name) {
        this.name = name;
    }

    public void setDescrition(String descrition) {
        this.description = descrition;
    }

    public void setID(String ID) {
        this.ID = ID;
    }

    public void setPath(String path) {
        this.path = path;
    }

    public void setFileType(Integer fileType) {
        this.fileType = fileType;
    }

    public void setPersonId(String personId) {
        this.personId = personId;
    }

    public void setCreateTime(Long createTime) {
        this.createTime = createTime;
    }

    public void setFolderId(String folderId) {
        this.folderId = folderId;
    }

    public void setRight(String right) {
        this.right = right;
    }

    public void setCurrentVersonId(String currentVersonId) {
        this.currentVersonId = currentVersonId;
    }

    public void setCurrentVersonFileHash(String currentVersonFileHash) {
        this.currentVersonFileHash = currentVersonFileHash;
    }

    public FileVersion createFileVersion() {
        // VFS远程模式下不支持本地创建文件版本，返回null
        return null;
    }

    @Override
    public int getCachedSize() {
        return 0;
    }

    @Override
    public String getID() {
        return this.ID;
    }

    @Override
    public String getName() {
        return this.name;
    }

    @Override
    public String getPath() {
        return this.path;
    }

    @Override
    public String getPersonId() {

        return this.personId;
    }

    @Override
    public Integer getFileType() {
        return this.fileType;
    }

    @Override
    public Long getCreateTime() {
        return this.createTime;
    }

    @Override
    public String getDescription() {

        return this.description == null ? this.name : this.description;
    }

    @Override
    public String getOldFolderId() {

        return this.oldFolderId;
    }

    public String getRight() {

        return right;
    }

    @Override
    public String getFolderId() {

        return this.folderId;
    }

    @Override
    public Set<String> getVersionIds() {
        return this.fileIdVersionList;
    }

    @Override
    @JSONField(serialize = false)
    public FileVersion getCurrentVersion() {
        try {
            FileVersion version = CtVfsFactory.getCtVfsService().getFileVersionById(this.getCurrentVersonId());
            if (version != null) {
                return version;
            }
        } catch (JDSException e) {
        }
        if (originalFileInfo != null) {
            try {
                return originalFileInfo.getCurrentVersion();
            } catch (Exception e) {
            }
        }
        return null;
    }

    @Override
    @JSONField(serialize = false)
    public List<FileVersion> getVersionList() {

        List<FileVersion> versions = new ArrayList<FileVersion>();
        try {
            versions = CtVfsFactory.getCtVfsService().loadVersionByIds(this.getVersionIds());
        } catch (JDSException e) {

            e.printStackTrace();
        }

        Collections.sort(versions, new Comparator<FileVersion>() {
            public int compare(FileVersion o1, FileVersion o2) {
                return o2.getIndex() - o1.getIndex();
            }
        });

        return versions;

    }

    @Override
    @JSONField(serialize = false)
    public List<FileView> getCurrentViews() {
        List<FileView> versions = new ArrayList<FileView>();
        try {
            Set<String> viewIds = this.getCurrentViewIds();

            for (String viewId : viewIds) {

                versions.add(CtVfsFactory.getCtVfsService().getFileViewById(viewId));
            }

        } catch (JDSException e) {

            e.printStackTrace();
        }
        return versions;
    }

    @Override
    @JSONField(serialize = false)
    public List<FileLink> getLinks() {
        List<FileLink> links = new ArrayList<FileLink>();
        try {
            Set<String> linkIds = this.getLinkIds();

            for (String linkId : linkIds) {

                links.add(CtVfsFactory.getCtVfsService().getFileLinkById(linkId));
            }

        } catch (JDSException e) {

            e.printStackTrace();
        }
        return links;
    }

    @Override

    @JSONField(serialize = false)
    public Folder getFolder() {
        try {
            Folder folder = CtVfsFactory.getCtVfsService().getFolderById(this.getFolderId());
            if (folder != null) {
                return folder;
            }
        } catch (JDSException e) {
        }
        if (originalFileInfo != null) {
            try {
                return originalFileInfo.getFolder();
            } catch (Exception e) {
            }
        }
        return null;
    }

    @Override
    @JSONField(serialize = false)
    public MD5InputStream getCurrentVersonInputStream() {
        try {
            return CtVfsFactory.getCtVfsService().downLoad(this.getPath());
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return null;
    }

    @Override
    public Set<String> getCurrentViewIds() {

        return this.currViewIdList;
    }

    @Override
    public Set<String> getLinkIds() {
        return this.fileIdLinkList;
    }

    @Override
    public void setOldFolderId(String oldFolderId) {
        this.oldFolderId = oldFolderId;

    }

    @Override
    public String getCurrentVersonId() {

        return this.currentVersonId;
    }

    @Override
    public String getCurrentVersonFileHash() {

        return this.currentVersonFileHash;
    }

    @Override
    public String toString() {
        return path;
    }
}
