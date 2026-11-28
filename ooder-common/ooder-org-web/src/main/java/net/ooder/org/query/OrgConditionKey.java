package net.ooder.org.query;


import net.ooder.common.ConditionKey;

/**
 * <p>
 * Title: JDS系统管理系统
 * </p>
 * <p>
 * Description: 可以进行查询或排序的数据库字段。
 * </p>
 * <p>
 * Copyright: Copyright (c) 2017
 * </p>
 * <p>
 * Company:raddev.cn
 * </p>
 *
 * @author wenzhang li
 * @version 2.0
 * @see OrgConditionKey
 */
public enum OrgConditionKey implements ConditionKey {


    // P2-B3(2026-09-09): RO_* → ORG_* 归一。legacy 动态查询条件列名同步切到唯一权威栈，
    // 与 OrgSqlDialectProvider 模板重写保持一致（org-server ESB 面 + 各进程 CtOrgAdminManager 消费）。
    PERSON_PERSONID("ORG_PERSON.PERSON_ID"),

    PERSON_USERID("ORG_PERSON.USERID"),

    PERSON_STATUS("ORG_PERSON.STATUS"),

    PERSON_ACCOUNTYTPE("ORG_PERSON.ACCOUNT_TYPE"),

    PERSON_LASTLOGINDATE("ORG_PERSON.LAST_LOGIN_DATE"),

    PERSON_MOBILE("ORG_PERSON.MOBILE"),

    PERSON_NAME("ORG_PERSON.PERSON_NAME"),

    PERSON_CREATETIME("ORG_PERSON.CREATED_TIME"),

    ORG_ORGID("ORG_ORG.ORG_ID"),

    ORG_NAME("ORG_ORG.ORG_NAME"),

    ORG_PARENTID("ORG_ORG.PARENT_ORG_ID"),

    ROLE_ROLEID("ORG_ROLE.ROLE_ID"),

    ROLE_NAME("ORG_ROLE.ROLE_NAME"),

    ROLE_TYPE("ORG_ROLE.ROLE_TYPE");


    private OrgConditionKey(String conditionKey) {
        this.conditionKey = conditionKey;
    }

    private String conditionKey;

    public String toString() {
        return conditionKey;
    }

    @Override
    public String getValue() {
        return conditionKey;
    }
}
