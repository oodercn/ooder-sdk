package net.ooder.domain.spi.modeling;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ 2026-11-16（formAgent × DSM 重构 M5）：**表单规格**。
 *
 * <p>在 {@link ModelSpec}（有哪些字段）之上叠加"用户看到的表单"：栅格布局、校验规则、操作按钮。
 * 表单设计器（P5）以本结构为唯一编辑对象，{@code formSchema} 由它派生，生成产物再复用既有链路。</p>
 *
 * <p>落盘口径：{@code data/form/designer/<project>/<code>.json}；零依赖（仅 JDK）。</p>
 */
public class FormSpec {

    private String project;
    /** 表单编码（设计器主键，如 {@code LEAVE_APPLY_FORM}）。 */
    private String code;
    private String title;
    /** 可选：对应平台页面 className（{@code view.Leave}），供发布绑定使用。 */
    private String formRef;
    private ModelSpec model;
    private FormLayout layout = new FormLayout();
    private List<FormValidator> validators = new ArrayList<>();
    private List<FormAction> actions = new ArrayList<>();
    private long updatedAt;
    /** ★ 2026-11-27（STU-043）：表单规格版本，每次保存递增（0 表示历史规格未编号）。 */
    private long version;

    /** 栅格与展示口径。 */
    public static class FormLayout {

        /** 每行列数（1/2/3/4）。 */
        private int cols = 2;
        private String labelWidth = "6em";
        /** write / read；read 只影响预览。 */
        private String mode = "write";

        public int getCols() {
            return cols;
        }

        public void setCols(int cols) {
            this.cols = cols;
        }

        public String getLabelWidth() {
            return labelWidth;
        }

        public void setLabelWidth(String labelWidth) {
            this.labelWidth = labelWidth;
        }

        public String getMode() {
            return mode;
        }

        public void setMode(String mode) {
            this.mode = mode;
        }
    }

    /** 字段级校验：rule 采用 {@code required} / {@code min:N} / {@code max:N} / {@code pattern:...} / {@code after:field}。 */
    public static class FormValidator {

        private String field;
        private String rule;
        private String message;

        public String getField() {
            return field;
        }

        public void setField(String field) {
            this.field = field;
        }

        public String getRule() {
            return rule;
        }

        public void setRule(String rule) {
            this.rule = rule;
        }

        public String getMessage() {
            return message;
        }

        public void setMessage(String message) {
            this.message = message;
        }
    }

    /** 表单按钮（提交/暂存/重置…）。 */
    public static class FormAction {

        private String key;
        private String label;
        /** primary / default / danger。 */
        private String kind;

        public String getKey() {
            return key;
        }

        public void setKey(String key) {
            this.key = key;
        }

        public String getLabel() {
            return label;
        }

        public void setLabel(String label) {
            this.label = label;
        }

        public String getKind() {
            return kind;
        }

        public void setKind(String kind) {
            this.kind = kind;
        }
    }

    public String getProject() {
        return project;
    }

    public void setProject(String project) {
        this.project = project;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getFormRef() {
        return formRef;
    }

    public void setFormRef(String formRef) {
        this.formRef = formRef;
    }

    public ModelSpec getModel() {
        return model;
    }

    public void setModel(ModelSpec model) {
        this.model = model;
    }

    public FormLayout getLayout() {
        return layout;
    }

    public void setLayout(FormLayout layout) {
        this.layout = layout == null ? new FormLayout() : layout;
    }

    public List<FormValidator> getValidators() {
        return validators;
    }

    public void setValidators(List<FormValidator> validators) {
        this.validators = validators == null ? new ArrayList<>() : validators;
    }

    public List<FormAction> getActions() {
        return actions;
    }

    public void setActions(List<FormAction> actions) {
        this.actions = actions == null ? new ArrayList<>() : actions;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(long updatedAt) {
        this.updatedAt = updatedAt;
    }

    public long getVersion() {
        return version;
    }

    public void setVersion(long version) {
        this.version = version;
    }
}
