/**
 * $RCSfile: VFSEventControl.java,v $
 * $Revision: 1.2 $
 * $Date: 2025/10/30 12:28:24 $
 * <p>
 * Copyright (C) 2025 ooder, Inc. All rights reserved.
 * <p>
 * This software is the proprietary information of ooder, Inc.
 * Use is subject to license terms.
 */
package net.ooder.vfs.engine.event;

import net.ooder.common.*;
import net.ooder.common.cache.CacheManagerFactory;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;
import net.ooder.common.util.ClassUtility;
import net.ooder.context.JDSActionContext;
import net.ooder.engine.event.JDSEventDispatcher;
import net.ooder.esb.config.manager.EsbBeanFactory;
import net.ooder.esb.config.manager.ExpressionTempBean;
import net.ooder.esb.config.manager.ServiceBean;
import net.ooder.event.UnifiedEvent;
import net.ooder.event.UnifiedEventBus;
import net.ooder.server.JDSServer;
import net.ooder.vfs.VFSConstants;
import net.ooder.vfs.VFSException;
import net.ooder.vfs.enums.*;
import net.ooder.web.client.ListenerTempAnnotationProxy;

import java.util.*;
import java.util.Map.Entry;

/**
 * <p>
 * Title: JDS系统管理系统
 * </p>
 * <p>
 * Description: 虚拟文件存储系统事件控制核心，所有引擎事件都在这里中转处理
 * </p>
 * <p>
 * Copyright: Copyright (c) 2025
 * </p>
 * <p>
 * Company: raddev.cn
 * </p>
 *
 * @author wenzhang li
 * @version 2.0
 */
public class VFSEventControl implements JDSEventDispatcher {

    private static final Log logger = LogFactory.getLog(JDSConstants.CONFIG_KEY, VFSEventControl.class);
    // singleton instance
    private static VFSEventControl instance = null;

    /**
     * 统一事件总线（MQTT 桥）。2026-09-03 起 VFS 引擎事件的跨节点通道由旧 UDP 收口到
     * {@link UnifiedEventBus}（与 bpm 事件一致，主题 ooder/event/VFS/*），见
     * {@link #repeatEvent(VFSEvent, String)}；无总线（本地/离线）时不再走 UDP 广播。
     */
    private static volatile UnifiedEventBus unifiedEventBus;

    public static void setUnifiedEventBus(UnifiedEventBus bus) {
        unifiedEventBus = bus;
        if (bus != null) {
            logger.info("[VFSEventControl] 已接入 UnifiedEventBus: " + bus.getClass().getSimpleName());
        }
    }

    /**
     * 安全获取JDSServer实例，避免循环NPE。
     * 当JDSServer未初始化（如集群配置缺失）时返回null而不是抛出异常。
     */
    private static JDSServer getJDSServerSafely() {
        try {
            return JDSServer.getInstance();
        } catch (Exception e) {
            logger.warn("[VFSEventControl] JDSServer not available: " + e.getMessage());
            return null;
        }
    }

    public static Map<Class, List<ExpressionTempBean>> listenerMap = new HashMap<Class, List<ExpressionTempBean>>();

    public static Map<String, Long> dataEventMap = CacheManagerFactory.createCache(JDSConstants.ORGCONFIG_KEY, "dataEventTiemMap", 1 * 1024 * 1024, 60 * 60 * 1000);

    public static Map<String, ExpressionTempBean> listenerBeanMap = new HashMap<String, ExpressionTempBean>();

    public static VFSEventControl getInstance() {
        if (instance == null) {
            synchronized (VFSEventControl.class) {
                if (instance == null) {
                    instance = new VFSEventControl();
                }
            }
        }
        return instance;
    }

    protected VFSEventControl() {
        listenerBeanMap.putAll(ListenerTempAnnotationProxy.getListenerBeanMap());
        List<? extends ServiceBean> esbBeans = EsbBeanFactory.getInstance().loadAllServiceBean();
        for (ServiceBean esbBean : esbBeans) {
            if (esbBean instanceof ExpressionTempBean) {
                listenerBeanMap.put(esbBean.getId(), (ExpressionTempBean) esbBean);
            }

        }
        getListenerByType(FolderListener.class);
        getListenerByType(FileObjectListener.class);
        getListenerByType(FileListener.class);
        getListenerByType(FileVersionListener.class);
    }

    @Override
    public void dispatchEvent(JDSEvent event) throws JDSException {
        if (event instanceof FolderEvent) {
            dispatchFolderEvent((FolderEvent) event, false);
        } else if (event instanceof FileVersionEvent) {
            dispatchFileVersionEvent((FileVersionEvent) event, false);
        } else if (event instanceof FileObjectEvent) {
            dispatchFileObjectEvent((FileObjectEvent) event, false);
        } else if (event instanceof FileEvent) {
            dispatchFileEvent((FileEvent) event, false);
        }

    }

    /**
     * 分发文件夹事件
     *
     * @param event 核心活动事件
     */
    public void dispatchFolderEvent(final FolderEvent event, boolean isCluster) throws JDSException {
        JDSServer jdsServer = getJDSServerSafely();
        if (jdsServer == null) {
            logger.warn("[dispatchFolderEvent] JDSServer not available, skipping event dispatch");
            return;
        }
        if (isCluster) {
            List<FolderListener> listeners = getListenerByType(FolderListener.class);
            for (int k = 0; k < listeners.size(); k++) {
                FolderListener fileListener = listeners.get(k);
                if (!jdsServer.getCurrServerBean().getConfigCode().equals(ConfigCode.vfs)) {
                    dispatchFolderEvent(event, listeners.get(k));
                }
            }
        } else {
            event.setSystemCode(jdsServer.getCurrServerBean().getId());
            String folderpath = event.getFolderPath();
            String systemCode = event.getSystemCode();
            if (folderpath != null) {
                String key = event.getID().getMethod() + folderpath;
                Long checkOutTime = dataEventMap.get(key);
                if (checkOutTime == null || System.currentTimeMillis() - checkOutTime > 1000) {
                    dataEventMap.put(key, System.currentTimeMillis());
                    repeatEvent(event, key);
                    List<EIFolderListener> listeners = getListenerByType(EIFolderListener.class);
                    for (int k = 0; k < listeners.size(); k++) {
                        EIFolderListener folderListener = (EIFolderListener) listeners.get(k);
                        dispatchEIFolderEvent(event, listeners.get(k));
                    }
                }
            }

        }

    }

    public void dispatchFileEvent(final FileEvent event, boolean isCluster) throws JDSException {
        JDSServer jdsServer = getJDSServerSafely();
        if (jdsServer == null) {
            logger.warn("[dispatchFileEvent] JDSServer not available, skipping event dispatch");
            return;
        }

        if (isCluster) {
            event.setSystemCode(jdsServer.getCurrServerBean().getId());
            List<FileListener> listeners = getListenerByType(FileListener.class);
            for (int k = 0; k < listeners.size(); k++) {
                FileListener fileListener = listeners.get(k);
                if (!jdsServer.getCurrServerBean().getConfigCode().equals(ConfigCode.vfs)) {
                    dispatchFileEvent(event, listeners.get(k));
                }
            }

        } else {
            event.setSystemCode(jdsServer.getCurrServerBean().getId());
            String path = event.getFilePath();

            if (path != null && !path.equalsIgnoreCase("")) {
                String key = event.getID().getMethod() + path;
                Long checkOutTime = dataEventMap.get(key);
                if (checkOutTime == null || System.currentTimeMillis() - checkOutTime > 500) {
                    dataEventMap.put(key, System.currentTimeMillis());
                    repeatEvent(event, key);
                    List<EIFileListener> listeners = getListenerByType(EIFileListener.class);
                    for (int k = 0; k < listeners.size(); k++) {
                        EIFileListener fileListener = listeners.get(k);
                        dispatchEIFileEvent(event, listeners.get(k));
                    }
                    EIFileListener customerFileListener = (EIFileListener) event.getContextMap().get(VFSConstants.FileListener);
                    if (customerFileListener != null) {
                        dispatchEIFileEvent(event, customerFileListener);
                    }
                }
            }
        }


    }


    public void dispatchFileObjectEvent(final FileObjectEvent event, boolean isCluster) throws JDSException {
        JDSServer jdsServer = getJDSServerSafely();
        if (jdsServer == null) {
            logger.warn("[dispatchFileObjectEvent] JDSServer not available, skipping event dispatch");
            return;
        }
        if (isCluster) {

            List<FileObjectListener> listeners = getListenerByType(FileObjectListener.class);
            for (int k = 0; k < listeners.size(); k++) {
                FileObjectListener fileObjectListener = (FileObjectListener) listeners.get(k);
                if (!jdsServer.getCurrServerBean().getConfigCode().equals(ConfigCode.vfs)) {
                    dispatchFileObjectEvent(event, (FileObjectListener) listeners.get(k));
                }
            }
        } else {
            event.setSystemCode(jdsServer.getCurrServerBean().getId());
            FileObjectEvent fe = event;
            String path = (String) event.getSource();
            if (path != null && !path.equalsIgnoreCase("")) {
                String key = event.getID().getMethod() + path;
                Long checkOutTime = dataEventMap.get(key);
                if (checkOutTime == null || System.currentTimeMillis() - checkOutTime > 500) {
                    dataEventMap.put(key, System.currentTimeMillis());
                    repeatEvent(event, key);
                    List<EIFileObjectListener> listeners = getListenerByType(EIFileObjectListener.class);
                    for (int k = 0; k < listeners.size(); k++) {
                        EIFileObjectListener fileListener = listeners.get(k);
                        dispatchEIFileObjectEvent(event, listeners.get(k));

                    }
                }
            }

        }
    }


    public void dispatchFileVersionEvent(final FileVersionEvent event, boolean isCluster) throws JDSException {
        JDSServer jdsServer = getJDSServerSafely();
        if (jdsServer == null) {
            logger.warn("[dispatchFileVersionEvent] JDSServer not available, skipping event dispatch");
            return;
        }
        FileVersionEvent fe = event;
        String path = (String) event.getSource();
        String systemCode = (String) event.getContextMap().get(VFSConstants.SYSTEM_CODE);
        if (isCluster) {

            List<FileVersionListener> listeners = getListenerByType(FileVersionListener.class);
            for (int k = 0; k < listeners.size(); k++) {
                FileVersionListener fileVersionListener = (FileVersionListener) listeners.get(k);
                if (!jdsServer.getCurrServerBean().getConfigCode().equals(ConfigCode.vfs)) {
                    dispatchFileVersionEvent(event, (FileVersionListener) listeners.get(k));
                }

            }


        } else {
            event.setSystemCode(jdsServer.getCurrServerBean().getId());
            if (path != null && !path.equalsIgnoreCase("")) {
                String key = event.getID().getMethod() + path;
                Long checkOutTime = dataEventMap.get(key);
                if (checkOutTime == null || System.currentTimeMillis() - checkOutTime > 500) {
                    dataEventMap.put(key, System.currentTimeMillis());
                    repeatEvent(event, key);
                    List<EIFileVersionListener> listeners = getListenerByType(EIFileVersionListener.class);
                    for (int k = 0; k < listeners.size(); k++) {
                        EIFileVersionListener fileListener = listeners.get(k);
                        dispatchEIFileVersionEvent(event, listeners.get(k));
                    }
                }
            }
        }
    }

    ;


    /**
     * VFS 引擎事件跨节点转发 —— 统一收口到 MQTT 事件桥（与 bpm 事件一致）。
     *
     * <p><b>2026-09-03：旧 UDP 通道移除。</b>原实现把事件序列化为 {@code ClusterEvent} 后经
     * {@code UDPClient.send()} 广播；拆分部署（store/namenode/aiserver 各自独立、无 UDP 集群通道）下
     * 该发送持续失败并产生 "Socket closed" 5s 重试噪音。现改为：本进程接入 {@link UnifiedEventBus}
     * （store/namenode 为 VfsClusterEventBus → MQTT；aiserver 为 ClusterEventBusImpl → MQTT+Gossip）
     * 时以 {@code ooder/event/VFS/*} 主题发布（事件类型 Folder/File/FileObject/FileVersion，
     * action 归一为 {@link UnifiedEvent.VfsAction}，dedupKey 与业务层 VfsEventPublisher 一致防重复）；
     * 无总线（本地/离线模式）→ 返回 false，不再 UDP 广播。本地 EI 监听器分发与 dataEventMap 去重不受影响。</p>
     *
     * @param event VFS 引擎事件
     * @param msgId 消息去重 id（透传到 payload 供消费端溯源）
     * @return 是否已发布到统一事件总线
     */
    public boolean repeatEvent(VFSEvent event, String msgId) throws JDSException {
        UnifiedEventBus bus = unifiedEventBus;
        if (bus == null) {
            return false;
        }
        UnifiedEvent unifiedEvent = toUnifiedEvent(event);
        if (unifiedEvent == null) {
            // 仅对"目录树/内容变更"类事件上总线；生命周期类（下载/打开等）不跨节点广播
            return false;
        }
        if (msgId != null) {
            unifiedEvent.setPayloadEntry("msgId", msgId);
        }
        try {
            bus.publishCluster(unifiedEvent);
            return true;
        } catch (Throwable t) {
            logger.warn("[VFSEventControl] VFS 集群事件发布失败(非致命): " + t.getMessage());
            return false;
        }
    }

    /**
     * 旧引擎事件 method → {@link UnifiedEvent.VfsAction} 归一映射。
     * 只映射"目录树/内容变更"类（CREATE/UPDATE/DELETE/MOVE/版本）事件；
     * 生命周期类（beforeXxx/downLoad/open/send/clear/lock…）无树变更语义，不上总线。
     */
    private static final Map<String, String> VFS_ACTION_BY_METHOD = new HashMap<String, String>();

    static {
        // Folder / File
        VFS_ACTION_BY_METHOD.put("create", UnifiedEvent.VfsAction.CREATED);
        VFS_ACTION_BY_METHOD.put("copyEnd", UnifiedEvent.VfsAction.CREATED);
        VFS_ACTION_BY_METHOD.put("save", UnifiedEvent.VfsAction.UPDATED);
        VFS_ACTION_BY_METHOD.put("updateEnd", UnifiedEvent.VfsAction.UPDATED);
        VFS_ACTION_BY_METHOD.put("reNameEnd", UnifiedEvent.VfsAction.UPDATED);
        VFS_ACTION_BY_METHOD.put("upLoadEnd", UnifiedEvent.VfsAction.UPDATED);
        VFS_ACTION_BY_METHOD.put("reStore", UnifiedEvent.VfsAction.UPDATED);
        VFS_ACTION_BY_METHOD.put("deleteEnd", UnifiedEvent.VfsAction.DELETED);
        VFS_ACTION_BY_METHOD.put("cleanEnd", UnifiedEvent.VfsAction.DELETED);
        VFS_ACTION_BY_METHOD.put("moveEnd", UnifiedEvent.VfsAction.MOVED);
        // FileObject
        VFS_ACTION_BY_METHOD.put("befaultUpLoad", UnifiedEvent.VfsAction.CREATED);
        VFS_ACTION_BY_METHOD.put("append", UnifiedEvent.VfsAction.UPDATED);
        // FileVersion
        VFS_ACTION_BY_METHOD.put("addFileVersion", UnifiedEvent.VfsAction.VERSION_CREATED);
        VFS_ACTION_BY_METHOD.put("updateFileVersion", UnifiedEvent.VfsAction.VERSION_CREATED);
        VFS_ACTION_BY_METHOD.put("deleteFileVersion", UnifiedEvent.VfsAction.DELETED);
    }

    /**
     * 引擎事件 → {@link UnifiedEvent}（Folder/File/FileVersion/FileObject，source=事件路径）。
     * 无法确定路径或 action 的事件返回 null（跳过上总线）。
     */
    private static UnifiedEvent toUnifiedEvent(VFSEvent event) {
        if (event == null) {
            return null;
        }
        String method = event.getID() != null ? event.getID().getMethod() : null;
        if (method == null) {
            return null;
        }
        String action = VFS_ACTION_BY_METHOD.get(method);
        if (action == null) {
            return null;
        }
        String path = null;
        if (event.getSource() instanceof String) {
            path = (String) event.getSource();
        } else if (event.getSource() != null) {
            path = String.valueOf(event.getSource());
        }
        if (path == null || path.isEmpty()) {
            return null;
        }
        String systemCode = event.getSystemCode();
        if (systemCode == null || systemCode.isEmpty()) {
            JDSServer jdsServer = getJDSServerSafely();
            if (jdsServer == null) {
                return null;
            }
            try {
                systemCode = jdsServer.getCurrServerBean().getId();
            } catch (Throwable t) {
                return null;
            }
        }
        UnifiedEvent unifiedEvent;
        if (event instanceof FolderEvent) {
            unifiedEvent = UnifiedEvent.folderEvent(systemCode, path, action);
        } else if (event instanceof FileVersionEvent) {
            unifiedEvent = UnifiedEvent.fileVersionEvent(systemCode, path, action);
        } else if (event instanceof FileObjectEvent) {
            unifiedEvent = UnifiedEvent.fileObjectEvent(systemCode, path, action);
        } else {
            unifiedEvent = UnifiedEvent.fileEvent(systemCode, path, action);
        }
        // 溯源字段：原始引擎事件方法名 + 归属系统码
        unifiedEvent.setPayloadEntry("method", method);
        unifiedEvent.setPayloadEntry("systemCode", systemCode);
        return unifiedEvent;
    }

    public <T> void dispatchClusterEvent(String objStr, String eventName, String event, String systemCode) throws JDSException {
        // if (systemCode != null && !systemCode.equals(getJDSServerSafely().getCurrServerBean().getId())) {
        VFSEventTypeEnums type = VFSEventTypeEnums.fromName(eventName);
        switch (type) {
            case FileEvent:
                String path = objStr;
                FileEvent fileEvent = new FileEvent(path, FileEventEnums.fromMethod(event), systemCode);
                this.dispatchFileEvent(fileEvent, true);
                break;

            case FolderEvent:
                String folderpath = objStr;
                FolderEvent folderEvent = new FolderEvent(folderpath, FolderEventEnums.fromMethod(event), systemCode);
                this.dispatchFolderEvent(folderEvent, true);

                break;

            case FileVersionEvent:
                FileVersionEvent fileVersionEvent = new FileVersionEvent(objStr, FileVersionEventEnums.fromMethod(event), systemCode);
                this.dispatchFileVersionEvent(fileVersionEvent, true);
                break;
            case FileObjectEvent:
                FileObjectEvent objectEvent = new FileObjectEvent(objStr, FileObjectEventEnums.fromMethod(event), systemCode);
                this.dispatchFileObjectEvent(objectEvent, true);
                break;
            default:
                break;
        }
        //     }


    }

    public static List<ExpressionTempBean> getListenerTempBeanByType(Class<? extends EventListener> listenerClass) {

        // synchronized (listenerClass.getName().intern()) {
        List<JDSListener> listeners = new ArrayList<JDSListener>();
        Set<Entry<String, ExpressionTempBean>> tempEntry = listenerBeanMap.entrySet();

        List<ExpressionTempBean> tempLst = listenerMap.get(listenerClass);

        if (tempLst == null || tempLst.isEmpty()) {
            tempLst = new ArrayList<ExpressionTempBean>();
            for (Entry<String, ExpressionTempBean> entry : tempEntry) {
                ExpressionTempBean bean = entry.getValue();
                String classType = bean.getClazz();
                Class clazz = null;
                try {
                    clazz = ClassUtility.loadClass(classType);
                } catch (ClassNotFoundException e) {
                    continue;
                }

                if (listenerClass.isAssignableFrom(clazz)) {
                    tempLst.add(bean);
                }
                ;
            }
            listenerMap.put(listenerClass, tempLst);

        }
        return tempLst;
        //}
    }

    ;

    private static <T extends EventListener> List<T> getListenerByType(Class<T> listenerClass) {
        List<ExpressionTempBean> tempLst = getListenerTempBeanByType(listenerClass);
        List<T> listeners = new ArrayList<T>();
        for (ExpressionTempBean tempBean : tempLst) {
            T listener = JDSActionContext.getActionContext().Par("$" + tempBean.getId(), listenerClass);
            if (listener != null) {
                listeners.add(listener);
            }
        }
        return listeners;


    }


    private static void dispatchFileObjectEvent(final FileObjectEvent event, final FileObjectListener listener) {
        try {
            switch (event.getID()) {

                case append:
                    listener.append(event);
                    break;
                case share:
                    listener.share(event);
                    break;
                case beforDownLaod:
                    listener.beforDownLoad(event);
                    break;
                case downLaoding:
                    listener.downLoading(event);
                case downLaodEnd:
                    listener.downLoadEnd(event);
                    break;
                case befaultUpLoad:
                    listener.befaultUpLoad(event);
                    break;
                case upLoading:
                    listener.upLoading(event);
                    break;
                case upLoadEnd:
                    listener.upLoadEnd(event);
                    break;
                case upLoadError:
                    listener.upLoadError(event);
                    break;

                default:
                    throw new VFSException("Unsupport FileObjectListener event type: " + event.getID(), VFSException.UNSUPPORTPROCESSEVENTERROR);
            }
        } catch (Throwable e) {
            e.printStackTrace();
            logger.warn("Listener execute failed!", e);
        }
    }


    private static void dispatchEIFileObjectEvent(final FileObjectEvent event, final EIFileObjectListener listener) {
        try {
            switch (event.getID()) {

                case append:
                    listener.append(event);
                    break;
                case share:
                    listener.share(event);
                    break;
                case beforDownLaod:
                    listener.beforDownLoad(event);
                    break;
                case downLaoding:
                    listener.downLoading(event);
                case downLaodEnd:
                    listener.downLoadEnd(event);
                    break;
                case befaultUpLoad:
                    listener.befaultUpLoad(event);
                    break;
                case upLoading:
                    listener.upLoading(event);
                    break;
                case upLoadEnd:
                    listener.upLoadEnd(event);
                    break;
                case upLoadError:
                    listener.upLoadError(event);
                    break;

                default:
                    throw new VFSException("Unsupport FileObjectListener event type: " + event.getID(), VFSException.UNSUPPORTPROCESSEVENTERROR);
            }
        } catch (Throwable e) {
            e.printStackTrace();
            logger.warn("Listener execute failed!", e);
        }
    }

    private static void dispatchFileVersionEvent(final FileVersionEvent event, final FileVersionListener listener) {
        try {
            switch (event.getID()) {
                case lockVersion:
                    listener.lockVersion(event);
                    break;
                case addFileVersion:
                    listener.addFileVersion(event);
                    break;
                case updateFileVersion:
                    listener.updateFileVersion(event);
                    break;
                case deleteFileVersion:
                    listener.deleteFileVersion(event);
                    break;

                default:
                    throw new VFSException("Unsupport FileVersionEvent event type: " + event.getID(), VFSException.UNSUPPORTPROCESSEVENTERROR);
            }
        } catch (Throwable e) {
            e.printStackTrace();
            logger.warn("Listener execute failed!", e);
        }
    }


    private static void dispatchEIFileVersionEvent(final FileVersionEvent event, final EIFileVersionListener listener) {
        try {
            switch (event.getID()) {
                case lockVersion:
                    listener.lockVersion(event);
                    break;
                case addFileVersion:
                    listener.addFileVersion(event);
                    break;
                case updateFileVersion:
                    listener.updateFileVersion(event);
                    break;
                case deleteFileVersion:
                    listener.deleteFileVersion(event);
                    break;

                default:
                    throw new VFSException("Unsupport FileVersionEvent event type: " + event.getID(), VFSException.UNSUPPORTPROCESSEVENTERROR);
            }
        } catch (Throwable e) {
            e.printStackTrace();
            logger.warn("Listener execute failed!", e);
        }
    }


    private static void dispatchFileEvent(final FileEvent event, final FileListener listener) {
        try {
            switch (event.getID()) {
                case beforeDownLoad:
                    listener.beforeDownLoad(event);
                    break;
                case downLoading:
                    listener.downLoading(event);
                    break;
                case downLoadEnd:
                    listener.downLoadEnd(event);
                    break;
                case beforeReName:
                    listener.reNameEnd(event);
                    break;
                case reStore:
                    listener.reStore(event);
                    break;
                case beforeMove:
                    listener.beforeMove(event);
                    break;
                case moveEnd:
                    listener.moveEnd(event);
                    break;
                case beforeDelete:
                    listener.beforeDelete(event);
                    break;
                case deleteEnd:
                    listener.deleteEnd(event);
                    break;
                case send:
                    listener.send(event);
                    break;
                case open:
                    listener.open(event);
                    break;
                case clear:
                    listener.clear(event);
                    break;
                case share:
                    listener.share(event);
                    break;
                case beforeUpLoad:
                    listener.beforeUpLoad(event);
                    break;
                case upLoading:
                    listener.upLoading(event);
                    break;
                case upLoadEnd:
                    listener.upLoadEnd(event);
                    break;
                case upLoadError:
                    listener.upLoadError(event);
                    break;
                case create:
                    listener.create(event);
                    break;
                case beforeCopy:
                    listener.beforeCopy(event);
                    break;
                case copyEnd:
                    listener.copyEnd(event);
                    break;
                case save:
                    listener.save(event);
                    break;
                case beforeUpdate:
                    listener.beforeUpdate(event);
                    break;
                case updateEnd:
                    listener.updateEnd(event);
                    break;


                default:
                    throw new VFSException("Unsupport file event type: " + event.getID(), VFSException.UNSUPPORTPROCESSEVENTERROR);
            }
        } catch (Throwable e) {
            e.printStackTrace();
            logger.warn("Listener execute failed!", e);
        }
    }


    private static void dispatchEIFileEvent(final FileEvent event, final EIFileListener listener) {
        try {
            switch (event.getID()) {
                case beforeDownLoad:
                    listener.beforeDownLoad(event);
                    break;
                case downLoading:
                    listener.downLoading(event);
                    break;
                case downLoadEnd:
                    listener.downLoadEnd(event);
                    break;
                case beforeReName:
                    listener.reNameEnd(event);
                    break;
                case reStore:
                    listener.reStore(event);
                    break;
                case beforeMove:
                    listener.beforeMove(event);
                    break;
                case moveEnd:
                    listener.moveEnd(event);
                    break;
                case beforeDelete:
                    listener.beforDelete(event);
                    break;
                case deleteEnd:
                    listener.deleteEnd(event);
                    break;
                case send:
                    listener.send(event);
                    break;
                case open:
                    listener.open(event);
                    break;
                case clear:
                    listener.clear(event);
                    break;
                case share:
                    listener.share(event);
                    break;
                case beforeUpLoad:
                    listener.beforeUpLoad(event);
                    break;
                case upLoading:
                    listener.upLoading(event);
                    break;
                case upLoadEnd:
                    listener.upLoadEnd(event);
                    break;
                case upLoadError:
                    listener.upLoadError(event);
                    break;
                case create:
                    listener.create(event);
                    break;
                case beforeCopy:
                    listener.beforeCopy(event);
                    break;
                case copyEnd:
                    listener.copyEnd(event);
                    break;
                case save:
                    listener.save(event);
                    break;
                case beforeUpdate:
                    listener.beforUpdate(event);
                    break;
                case updateEnd:
                    listener.updateEnd(event);
                    break;


                default:
                    throw new VFSException("Unsupport file event type: " + event.getID(), VFSException.UNSUPPORTPROCESSEVENTERROR);
            }
        } catch (Throwable e) {
            e.printStackTrace();
            logger.warn("Listener execute failed!", e);
        }
    }


    private static void dispatchFolderEvent(final FolderEvent event, final FolderListener listener) {
        try {
            switch (event.getID()) {

                case create:
                    listener.create(event);
                    break;
                case lock:
                    listener.lock(event);
                    break;
                case beforeReName:
                    listener.beforeReName(event);
                    break;
                case reNameEnd:
                    listener.reNameEnd(event);
                    break;
                case beforeMove:
                    listener.beforeMove(event);
                    break;
                case moving:
                    listener.moving(event);
                    break;
                case moveEnd:
                    listener.moveEnd(event);
                    break;
                case beforeClean:
                    listener.beforeClean(event);
                    break;
                case cleanEnd:
                    listener.cleanEnd(event);
                    break;
                case reStore:
                    listener.reStore(event);
                    break;

                case beforeDelete:
                    listener.beforeDelete(event);
                    break;
                case deleteing:
                    listener.deleteing(event);
                    break;
                case deleteEnd:
                    listener.deleteEnd(event);
                    break;
                case save:
                    listener.save(event);
                    break;

                case beforeCopy:
                    listener.beforeCopy(event);
                    break;
                case copying:
                    listener.copying(event);
                    break;
                case copyEnd:
                    listener.copyEnd(event);
                    break;
                default:
                    throw new VFSException("Unsupport folder event type: " + event.getID(), VFSException.UNSUPPORTPROCESSEVENTERROR);
            }
        } catch (Throwable e) {
            logger.warn("Listener execute failed!", e);
        }
    }


    private static void dispatchEIFolderEvent(final FolderEvent event, final EIFolderListener listener) {
        try {
            switch (event.getID()) {

                case create:
                    listener.create(event);
                    break;
                case lock:
                    listener.lock(event);
                    break;
                case beforeReName:
                    listener.beforeReName(event);
                    break;
                case reNameEnd:
                    listener.reNameEnd(event);
                    break;
                case beforeMove:
                    listener.beforeMove(event);
                    break;
                case moving:
                    listener.moving(event);
                    break;
                case moveEnd:
                    listener.moveEnd(event);
                    break;
                case beforeClean:
                    listener.beforeClean(event);
                    break;
                case cleanEnd:
                    listener.cleanEnd(event);
                    break;
                case reStore:
                    listener.reStore(event);
                    break;

                case beforeDelete:
                    listener.beforeDelete(event);
                    break;
                case deleteing:
                    listener.deleteing(event);
                    break;
                case deleteEnd:
                    listener.deleteEnd(event);
                    break;
                case save:
                    listener.save(event);
                    break;

                case beforeCopy:
                    listener.beforeCopy(event);
                    break;
                case copying:
                    listener.copying(event);
                    break;
                case copyEnd:
                    listener.copyEnd(event);
                    break;
                default:
                    throw new VFSException("Unsupport folder event type: " + event.getID(), VFSException.UNSUPPORTPROCESSEVENTERROR);
            }
        } catch (Throwable e) {
            logger.warn("Listener execute failed!", e);
        }
    }
}
