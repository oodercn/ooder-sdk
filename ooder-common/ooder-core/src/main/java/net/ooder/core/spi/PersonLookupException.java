package net.ooder.core.spi;

/**
 * ★ P3-1 试点（2026-10-15）：**人员查找异常端口**（内核侧契约）。
 *
 * <h3>为什么存在</h3>
 * 内核 `net.ooder.server.JDSServer` 需要捕获"人员不存在"，但此前必须
 * `import net.ooder.org.PersonNotFoundException`（领域异常）—— 这同样是一条
 * 「内核 → 领域模型」的依赖边。
 *
 * 改为：领域侧 `net.ooder.org.PersonNotFoundException extends PersonLookupException`，
 * 内核只 `catch (PersonLookupException)`。由于运行时抛出的仍是
 * `PersonNotFoundException`（其子类），**捕获行为逐字不变**。
 */
public class PersonLookupException extends Exception {

    public PersonLookupException() {
        super();
    }

    public PersonLookupException(String message) {
        super(message);
    }
}
