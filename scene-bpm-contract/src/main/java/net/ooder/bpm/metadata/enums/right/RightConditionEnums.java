package net.ooder.bpm.metadata.enums.right;


import net.ooder.annotation.Enumstype;

public enum RightConditionEnums implements Enumstype {


    CONDITION_WAITEDWORK("CONDITION_WAITEDWORK", "待办工作"),

    CONDITION_CURRENTWORK("CONDITION_CURRENTWORK", "在办工作"),

    CONDITION_CURRENTWORK_NOTSTART("CONDITION_CURRENTWORK_NOTSTART", "草稿"),

    CONDITION_JOINWORK("CONDITION_JOINWORK", "我收到的"),

    CONDITION_OUTWORK("CONDITION_OUTWORK", "我发送的"),

    CONDITION_INWORK("CONDITION_INWORK", "我接收的"),

    CONDITION_DELETEWORK("CONDITION_DELETEWORK", "我删除的"),

    CONDITION_PERFORMWORK("CONDITION_PERFORMWORK", "我办理的"),

    CONDITION_MYWORK("CONDITION_MYWORK", "我的工作（包括了待办和在办工作）"),

    CONDITION_MYWORKNOTREAD("CONDITION_MYWORKNOTREAD", "我的工作（包括了待办和在办工作"),

    CONDITION_COMPLETEDWORK("CONDITION_COMPLETEDWORK", "已办工作"),

    CONDITION_ALLWORK("CONDITION_ALLWORK", "所有工作"),

    CONDITION_PPRCESSCOMPLETEDWORK("CONDITION_PPRCESSCOMPLETEDWORK", "已归档"),

    CONDITION_READ("CONDITION_READ", "阅办工作 "),

    CONDITION_ENDREAD("CONDITION_ENDREAD", "阅闭工作");

    // ★ A4(2026-09-07) COMMAND/EVENT 两族枚举已整体移除(OA 遗留死面, 仓内无任何写入方/真实调用方,
    //   且 IOTRightEngine 中对应 SQL 含拼写错误 ENENT_ID/COMMAND_ID=PERSON_ID 语义错乱/空分支)。
    //   如旧报文/调用方传入 "CONDITION_*COMMAND/EVENT" 字符串, 引擎 fromType 返回 null → 走受控
    //   "Unsupported right condition" 明确报错, 不再静默全量或执行错误 SQL。


    private String type;

    private String name;

    public String getType() {
	return type;
    }

    public String getName() {
	return name;
    }

    RightConditionEnums(String type, String name) {
	this.type = type;
	this.name = name;

    }

    @Override
    public String toString() {
	return type;
    }

    public static RightConditionEnums fromType(String typeName) {
	for (RightConditionEnums type : RightConditionEnums.values()) {
	    if (type.getType().equals(typeName)) {
		return type;
	    }
	}
	return null;
    }

}
