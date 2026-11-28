package net.ooder.scene.flow.internal;

import net.ooder.scene.todo.TaskSource;
import net.ooder.scene.todo.TodoDTO;
import net.ooder.scene.todo.TodoService;
import net.ooder.scene.todo.TodoStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ★ A2（D-W20 START 自动收口）守卫回归。
 *
 * <p><b>为什么用单测而不是真机</b>：该分支只在"START 待办已被同步器镜像、且本地引擎尚未离开 START"
 * 的竞态窗口内才会命中；{@code scene/start} 路径实测在 2s 内就离开 START，60s 的同步周期根本来不及建待办，
 * 因此无法用公共接口稳定复现。这里直接对该私有收口方法做行为断言。</p>
 *
 * <p><b>断言的是硬约束</b>：ASSIGNED 才可先取消再 endTask；ACCEPTED（已认领）**一律拒绝**，
 * 一个都不能取消，也不许当作"取消也算"放行；取消失败同样拒绝。</p>
 */
class AutomaticStartTodoGuardTest {

    private static final String AI = "ai-start-test";
    private static final String INST = "inst-a2-test";
    private static final String ACT = "fin-nlp-expense-approval__START";

    private TodoService todoService;
    private RemotePersistenceDelegator delegator;
    private Method clearMethod;

    @BeforeEach
    void setUp() throws Exception {
        todoService = mock(TodoService.class);
        delegator = new RemotePersistenceDelegator();
        Field f = RemotePersistenceDelegator.class.getDeclaredField("todoService");
        f.setAccessible(true);
        f.set(delegator, todoService);

        clearMethod = RemotePersistenceDelegator.class.getDeclaredMethod(
                "clearAssignedTodosForAutomaticStart", String.class, String.class, String.class);
        clearMethod.setAccessible(true);
    }

    private boolean invokeClear() throws Exception {
        return (Boolean) clearMethod.invoke(delegator, INST, ACT, AI);
    }

    private TodoDTO todo(String id, TodoStatus status) {
        TodoDTO dto = new TodoDTO();
        dto.setId(id);
        dto.setStatus(status);
        dto.setActivityInstId(AI);
        dto.setAssigneeId("admin");
        return dto;
    }

    @Test
    @DisplayName("ASSIGNED（未认领）⇒ 取消待办后放行 endTask")
    void assignedTodoIsCancelledThenAllowed() throws Exception {
        when(todoService.listByTaskSource(TaskSource.BPM_WORKFLOW))
                .thenReturn(List.of(todo("todo-a2-1", TodoStatus.ASSIGNED)));
        when(todoService.cancelTodo(eq("todo-a2-1"), anyString())).thenReturn(true);

        assertTrue(invokeClear(), "未认领待办被取消后应放行");
        verify(todoService).cancelTodo(eq("todo-a2-1"), anyString());
    }

    @Test
    @DisplayName("ACCEPTED（已认领）⇒ 一律拒绝：不取消、不放行")
    void acceptedTodoIsRefused() throws Exception {
        when(todoService.listByTaskSource(TaskSource.BPM_WORKFLOW))
                .thenReturn(List.of(todo("todo-a2-2", TodoStatus.ACCEPTED)));

        assertFalse(invokeClear(), "已认领待办必须拒绝收口");
        verify(todoService, never()).cancelTodo(anyString(), anyString());
    }

    @Test
    @DisplayName("取消失败 ⇒ 拒绝收口（不得盲目 endTask）")
    void cancelFailureIsRefused() throws Exception {
        when(todoService.listByTaskSource(TaskSource.BPM_WORKFLOW))
                .thenReturn(List.of(todo("todo-a2-3", TodoStatus.ASSIGNED)));
        when(todoService.cancelTodo(eq("todo-a2-3"), anyString())).thenReturn(false);

        assertFalse(invokeClear(), "取消失败必须拒绝收口");
    }
}
