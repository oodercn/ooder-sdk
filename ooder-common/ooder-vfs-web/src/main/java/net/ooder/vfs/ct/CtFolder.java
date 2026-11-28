package net.ooder.vfs.ct;

import com.alibaba.fastjson2.annotation.JSONField;
import  net.ooder.common.FolderState;
import  net.ooder.common.FolderType;
import  net.ooder.common.JDSException;
import  net.ooder.common.util.CnToSpell;
import  net.ooder.vfs.FileInfo;
import  net.ooder.vfs.Folder;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class CtFolder implements Folder {

    private String ID;

    private String name;

    private String path = "";

    private Integer hit;

    private String parentId;

    private String personId;

    private FolderType folderType;

    private Long size;

    private Integer orderNum;

    private FolderState state;

    private String systemCode;

    private String description;

    private Long createTime;

    public Integer index;

    public Long updateTime;

    public Integer recycle = 0;

    // 文件
    private volatile Set<String> fileIdList;

    // 子文件夹


    private volatile Set<String> childIdList;

    public void setUpdateTime(Long updateTime) {
        this.updateTime = updateTime;
    }

    public CtFolder(Folder folder) {
        this.ID = folder.getID();
        this.name = folder.getName();
        this.hit = folder.getHit();
        this.path = folder.getPath();
        this.parentId = folder.getParentId();
        this.personId = folder.getPersonId();
        this.folderType = folder.getFolderType();
        this.orderNum = folder.getOrderNum();
        this.state = folder.getState();
        this.description = folder.getDescription();
        this.createTime = folder.getCreateTime();
        this.index = folder.getIndex();
        this.updateTime = folder.getUpdateTime();
        // 创建新的集合，避免引用不可修改的集合（如 Collections.emptySet()）
        Set<String> srcFileIdList = folder.getFileIdList();
        this.fileIdList = (srcFileIdList != null) ? ConcurrentHashMap.newKeySet() : null;
        if (this.fileIdList != null) {
            this.fileIdList.addAll(srcFileIdList);
        }
        Set<String> srcChildIdList = folder.getChildrenIdList();
        this.childIdList = (srcChildIdList != null) ? ConcurrentHashMap.newKeySet() : null;
        if (this.childIdList != null) {
            this.childIdList.addAll(srcChildIdList);
        }
        this.recycle = folder.getRecycle();
        this.systemCode = folder.getSystemCode();
    }

    @Override
    public String getID() {
        return ID;
    }

    @Override
    public void setID(String id) {
        this.ID = id;
    }

    @Override
    public Set<String> getFileIdList() {
        return fileIdList;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public String getPath() {
        return path;
    }

    @Override
    public void setPath(String path) {
        this.path = path;
    }

    @Override
    public String getParentId() {
        return parentId;
    }

    @Override
    public String getPersonId() {
        return personId;
    }

    @Override
    public void setName(String name) {
        this.name = name;

    }

    @Override
    public void setParentId(String parentId) {
        this.parentId = parentId;
    }

    @Override
    public void setPersonId(String personId) {
        this.personId = personId;
    }

    @Override
    public void setFolderType(FolderType type) {
        this.folderType = type;
    }

    @Override
    public FolderType getFolderType() {
        return folderType;
    }

    @Override
    public Long getFolderSize() {
        return size;
    }

    @Override
    public int getOrderNum() {
        return this.orderNum;
    }

    @Override
    public void setOrderNum(int orderNum) {
        this.orderNum = orderNum;
    }

    @Override
    public int getRecycle() {

        return recycle;
    }

    @Override
    public void setState(FolderState state) {

        this.state = state;
    }

    @Override
    public FolderState getState() {
        return state;
    }

    @Override
    public long getCreateTime() {
        return this.createTime;
    }

    @Override
    public String getDescription() {
        return this.description == null ? this.name : this.description;
    }

    @Override
    public void setDescription(String description) {
        this.description = description;

    }

    @Override
    public String getSystemCode() {
        return this.systemCode;
    }

    @Override
    public void setSystemCode(String sysCode) {
        this.systemCode = sysCode;
    }

    @Override
    public void setIndex(int index) {
        this.index = index;
    }

    @Override
    public int getIndex() {

        return index;
    }

    @Override
    public Long getUpdateTime() {
        return updateTime;
    }

    @Override
    public int getCachedSize() {
        return 0;
    }

    @Override
    public void setHit(Integer hit) {
        this.hit = hit;

    }

    @Override
    public Integer getHit() {
        return hit;
    }

    @Override

    @JSONField(serialize = false)
    public Folder getParent() {
        Folder folder = null;
        try {
            folder = CtVfsFactory.getCtVfsService().getFolderById(this.parentId);
            if (folder != null) {
                folder = new CtFolder(folder);
            }

        } catch (JDSException e) {

            e.printStackTrace();
        }
        return folder;

    }


    @JSONField(serialize = false)
    public Set<String> getChildIdsRecursivelyList(Set<String> recursiveChildIdList, Folder folder) {
        return getChildIdsRecursivelyList(recursiveChildIdList, folder, new HashSet<String>());
    }

    /**
     * ★ 2026-10-04：带**环保护**的递归实现（原实现无 visited 集合，属真缺陷）。
     *
     * <p>原代码两个问题：</p>
     * <ol>
     *   <li><b>无环保护</b>：若父子关系出现环（脏数据、或并发改名期间的中间态），
     *       递归永不收敛 ⇒ {@code StackOverflowError}，且每一层都经
     *       {@link #getChildrenList()} → {@code loadFolers} **落一次远端**
     *       （放大成远端目录枚举风暴）；</li>
     *   <li><b>空指针</b>：直接 {@code folder.getChildrenIdList().isEmpty()}，
     *       {@code childIdList} 为 null 时 NPE（构造器允许该字段为 null，见 L80-84）。</li>
     * </ol>
     * <p>语义保持：仍为**深度优先 + 先序**收集子目录 ID，输入集合原地累积并原样返回；
     * 仅新增"同一 folder 只展开一次"的去重，正常树形结构下结果不变。</p>
     */
    private Set<String> getChildIdsRecursivelyList(Set<String> recursiveChildIdList, Folder folder, Set<String> visited) {
        if (folder == null || recursiveChildIdList == null) {
            return recursiveChildIdList;
        }
        if (!visited.add(folder.getID())) {
            return recursiveChildIdList;
        }
        Set<String> childIds = folder.getChildrenIdList();
        if (childIds == null || childIds.isEmpty()) {
            return recursiveChildIdList;
        }
        List<Folder> folderList = folder.getChildrenList();
        for (int i = 0; i < folderList.size(); i++) {
            Folder child = folderList.get(i);
            if (child == null) {
                continue;
            }
            recursiveChildIdList.add(child.getID());
            // 递归子文件夹
            getChildIdsRecursivelyList(recursiveChildIdList, child, visited);
        }
        return recursiveChildIdList;
    }


    @Override
    public Set<String> getChildrenIdList() {
        return this.childIdList;
    }

    @Override

    @JSONField(serialize = false)
    public List<Folder> getChildrenList() {
        List<Folder> folderList = new ArrayList<Folder>();
        Set<String> folderIdList = this.getChildrenIdList();
        try {
            folderList = CtVfsFactory.getCtVfsService().loadFolers(folderIdList);
        } catch (JDSException e) {
            e.printStackTrace();
        }
        Collections.sort(folderList, new Comparator<Folder>() {
            public int compare(Folder o1, Folder o2) {
                return o2.getCreateTime() - o1.getCreateTime() > 0 ? 0 : -1;
            }
        });

        return folderList;
    }

    @Override

    @JSONField(serialize = false)
    public List<Folder> getChildrenRecursivelyList() {
        Set<String> recursiveChildIdList = new LinkedHashSet<>();
        recursiveChildIdList = getChildIdsRecursivelyList(recursiveChildIdList, this);
        List<Folder> allChildList = new ArrayList<Folder>();
        try {
            allChildList = CtVfsFactory.getCtVfsService().loadFolers(recursiveChildIdList);
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return allChildList;
    }

    @Override

    @JSONField(serialize = false)
    public List<FileInfo> getFileList() {
        List<FileInfo> fileList = new ArrayList<FileInfo>();
        Set<String> paths = new LinkedHashSet<>();
        Set<String> fileIdList = this.getFileIdList();
        try {
            List<FileInfo> remotefileList = CtVfsFactory.getCtVfsService().loadFiles(fileIdList);
            for (FileInfo fileInfo : remotefileList) {
                if (fileInfo != null && !paths.contains(fileInfo.getPath())) {
                    fileList.add(fileInfo);
                    paths.add(fileInfo.getPath());
                }
            }
            Collections.sort(fileList, new Comparator<FileInfo>() {
                public int compare(FileInfo o1, FileInfo o2) {
                    return o2.getCreateTime() - o1.getCreateTime() > 0 ? 0 : -1;
                }
            });


        } catch (JDSException e) {
            e.printStackTrace();
        }
        return fileList;
    }

    @Override

    @JSONField(serialize = false)
    public List<FileInfo> getFileListRecursively() {
        Set<String> fileIds = getFileIdListRecursively();
        if (fileIds == null) {
            return new ArrayList<FileInfo>();
        }
        List<FileInfo> fileList = new ArrayList<FileInfo>();

        try {
            fileList = CtVfsFactory.getCtVfsService().loadFiles(fileIds);
        } catch (JDSException e) {
            e.printStackTrace();
        }

        return fileList;
    }


    @JSONField(serialize = false)
    private Set<String> getFileIdListRecursively() {
        Set<String> fileIdSet = new LinkedHashSet<String>();
        Set<String> fileList = getFileIdList();
        for (String fileId : fileList) {
            fileIdSet.add(fileId);
        }
        List<Folder> folderList = getChildrenRecursivelyList();
        for (int i = 0; i < folderList.size(); i++) {
            Folder folder = folderList.get(i);
            if (folder == null) {
                continue;
            }
            Set<String> cfileIdList = folder.getFileIdList();
            for (String cfileId : cfileIdList) {
                fileIdSet.add(cfileId);
            }
        }
        return fileIdSet;
    }


    @Override

    @JSONField(serialize = false)
    public FileInfo createFile(String name, String createPersonId) {
        return createFile(CnToSpell.getFullSpell(name), name, createPersonId);
    }

    @Override

    @JSONField(serialize = false)
    public FileInfo createFile(String name, String description, String createPersonId) {
        FileInfo fileInfo = null;
        try {
            CtVfsService vfsService = CtVfsFactory.getCtVfsService();
            if (vfsService == null) {
                throw new JDSException("VFS Service is not initialized. Cannot create file: " + name);
            }
            fileInfo = vfsService.createFile(this.getPath(), name, description);
            if (fileInfo == null) {
                throw new JDSException("Failed to create file: " + name + " at path: " + this.getPath() + 
                    ". VFS service returned null. Please check if the VFS server is running and accessible.");
            }
            String fileId = fileInfo.getID();
            if (fileId != null) {
                if (this.fileIdList == null) {
                    this.fileIdList = ConcurrentHashMap.newKeySet();
                }
                this.fileIdList.add(fileId);
            }
        } catch (JDSException e) {
            e.printStackTrace();
            throw new RuntimeException("Error creating file: " + name + " at path: " + this.getPath(), e);
        }
        return fileInfo;
    }

    @Override

    @JSONField(serialize = false)
    public Folder createChildFolder(String name, String createPersonId) {
        return createChildFolder(CnToSpell.getFullSpell(name), name, createPersonId);
    }

    @Override

    @JSONField(serialize = false)
    public Folder createChildFolder(String name, String description, String createPersonId) {
        Folder folder = null;
        name = CnToSpell.getFullSpell(name);
        try {
            // ★ 2026-09-27 VFS 性能修复：删除 getChildrenList 冗余调用。
            //   原 childNamelist/hasName 仅被下方注释掉的改名块引用（返回值无任何消费方），
            //   但每次 createChildFolder 都会远程拉取父目录全部子节点——对 form/myspace/BPM
            //   根（2807+ 子目录）单次 newProcess 即产生 ~3s 固定开销（线程栈实证：
            //   getChildrenList → loadFolers → getFolderById → RemoteResultModel.get 阻塞）；
            //   且该前缀属于 Tier-3 缓存跳过名单（DEFAULT_CACHE_SKIP_PREFIXES），客户端永不缓存，
            //   每次必回源。mkDir 本身幂等，删除此调用无任何行为变化。
            CtVfsService vfsService = CtVfsFactory.getCtVfsService();
            if (vfsService == null) {
                throw new JDSException("VFS Service is not initialized. Cannot create folder: " + name);
            }
            folder = vfsService.mkDir(this.getPath() + name, description, FolderType.folder);
            if (folder == null) {
                throw new JDSException("Failed to create folder: " + name + " at path: " + this.getPath() + 
                    ". VFS service returned null. Please check if the VFS server is running and accessible.");
            }
            String folderId = folder.getID();
            if (folderId != null) {
                if (this.childIdList == null) {
                    this.childIdList = ConcurrentHashMap.newKeySet();
                }
                this.childIdList.add(folderId);
            }

        } catch (JDSException e) {
            e.printStackTrace();
            throw new RuntimeException("Error creating folder: " + name + " at path: " + this.getPath(), e);
        }
        return folder;

    }

}
