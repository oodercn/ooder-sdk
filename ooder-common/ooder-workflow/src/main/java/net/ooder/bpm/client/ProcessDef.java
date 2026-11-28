/**
 * $RCSfile: ProcessDef.java,v $
 * $Revision: 1.1 $
 * $Date: 2014/07/08 00:26:08 $
 *
 * Copyright (C) 2003 itjds, Inc. All rights reserved.
 *
 * This software is the proprietary information of itjds, Inc.
 * Use is subject to license terms.
 */
package net.ooder.bpm.client;

import net.ooder.annotation.MethodChinaName;
import net.ooder.annotation.Ref;
import net.ooder.annotation.RefType;
import net.ooder.annotation.ViewType;
import net.ooder.bpm.engine.BPMException;
import net.ooder.bpm.metadata.enums.process.ProcessDefAccess;

import java.util.List;

/**
 * <p>
 * Title: JDS系统管理系统
 * </p>
 * <p>
 * Description: 流程定义客户端接口
 * </p>
 * <p>
 * Copyright: Copyright (c) 2006
 * </p>
 * <p>
 * Company: www.justdos.net
 * </p>
 * 
 * @author wenzhang li
 * @version 1.0
 */
public interface ProcessDef extends java.io.Serializable {

    /**
     * 取得指定版本的流程定义
     *
     * @param version
     *            版本号
     * @return 如果不存在此版本，返回null
     */
    @MethodChinaName(cname = "取得指定版本的流程定义")
    public ProcessDefVersion getProcessDefVersion(int version) throws BPMException;

    /**
     * 返回此流程的所有版本的UUID
     * 
     * @return List内保存的是UUID。如果没有则List为空
     */
    @MethodChinaName(cname = "流程的所有版本的UUID")
    public List<String> getAllProcessDefVersionIds()  ;

    /**
     * 返回流程ID
     *
     * @return 流程ID
     */
    @MethodChinaName(cname = "流程ID")
    public String getProcessDefId();

    /**
     * 流程定义的名称
     *
     * @return 流程定义的名称
     */
    @MethodChinaName(cname = "流程定义的名称")
    public String getName();

    /**
     * 流程定义的描述
     *
     * @return 流程定义的描述
     */
    @MethodChinaName(cname = "流程定义的描述")
    public String getDescription();

    /**
     * 流程定义的分类
     *
     * @return 流程定义的分类
     */
    @MethodChinaName(cname = "流程定义的分类")
    public String getClassification();

    /**
     * 流程所属的应用系统代码
     *
     * @return 应用系统代码
     */
    @MethodChinaName(cname = "流程所属的应用系统代码")
    public String getSystemCode();

    /**
     * 流程的访问级别
     *
     * @return 访问级别
     */
    @MethodChinaName(cname = "流程的访问级别")
    public ProcessDefAccess getAccessLevel();

    /**
     * 返回此流程的所有版本
     *
     * @return 流程版本列表
     */
    @MethodChinaName(cname = "流程的所有版本")
    @Ref(ref = RefType.O2M, view = ViewType.GRID)
    public List<ProcessDefVersion> getAllProcessDefVersions() throws BPMException;

    /**
     * 返回当前激活的版本
     *
     * @return 当前激活的版本
     */
    @MethodChinaName(cname = "当前激活的版本")
    @Ref(ref = RefType.REF, view = ViewType.DIC)
    public ProcessDefVersion getActiveProcessDefVersion() throws BPMException;

}
