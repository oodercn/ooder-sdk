package net.ooder.sc.spi.address;

/**
 * 地址键口径（**双端共用**；契约层，零依赖）。
 *
 * <h3>为什么需要</h3>
 * 缓存键是 {@code nodeId|accountId|capability}（{@link AgentAddress#key()}），
 * 而中心侧"地址变更"事件的粒度是 **节点级** 或 **agent 级**（没有 capability 维度）。
 * 二者需一套**确定的匹配规则**，否则消费端无法从"变更事件"精准失效缓存条目。
 *
 * <h3>键形态</h3>
 * <pre>
 *   agent 级：  nodeId|accountId|*      （例：studio-8104|fin.bank-statement|*）
 *   节点级：    nodeId|*|*              （例：studio-8104|*|*）
 *   精确地址：  nodeId|accountId|capability
 * </pre>
 *
 * <h3>匹配规则（{@link #matches(String, String)}）</h3>
 * <ul>
 *   <li>变更键第 3 段为 {@code *} ⇒ **前缀失效**（该 node+account 下所有 capability）；</li>
 *   <li>变更键第 2 段为 {@code *} ⇒ **节点失效**（该 nodeId 下全部地址）；</li>
 *   <li>其余 ⇒ 精确相等。</li>
 * </ul>
 *
 * <p>该口径同时被中心（生成 {@code key} 字段）与消费端（精准失效）使用，**必须保持一致**。</p>
 */
public final class AddressKeys {

    private AddressKeys() {
    }

    /** agent 级变更键。 */
    public static String agent(String nodeId, String accountId) {
        return seg(nodeId) + "|" + seg(accountId) + "|*";
    }

    /** 节点级变更键（整节点失效）。 */
    public static String node(String nodeId) {
        return seg(nodeId) + "|*|*";
    }

    /**
     * 判断某缓存键是否受某变更键影响。
     *
     * @param cachedKey 缓存键（{@link AgentAddress#key()}）
     * @param changeKey 变更键（本类的 {@link #agent}/{@link #node}）
     */
    public static boolean matches(String cachedKey, String changeKey) {
        if (cachedKey == null || changeKey == null) {
            return false;
        }
        if (cachedKey.equals(changeKey)) {
            return true;
        }
        String[] c = cachedKey.split("\\|", -1);
        String[] k = changeKey.split("\\|", -1);
        if (c.length < 2 || k.length < 2) {
            return false;
        }
        // 第 1 段（nodeId）必须相等（除变更键为 *）
        if (!"*".equals(k[0]) && !c[0].equals(k[0])) {
            return false;
        }
        if (k.length >= 2) {
            if (!"*".equals(k[1]) && !c[1].equals(k[1])) {
                return false;
            }
        }
        if (k.length >= 3 && !"*".equals(k[2]) && c.length >= 3 && !c[2].equals(k[2])) {
            return false;
        }
        return true;
    }

    /** 变更键是否为节点级（第 2 段为 *）。 */
    public static boolean isNodeLevel(String changeKey) {
        String[] k = changeKey == null ? new String[0] : changeKey.split("\\|", -1);
        return k.length >= 2 && "*".equals(k[1]);
    }

    private static String seg(String s) {
        return (s == null || s.trim().isEmpty()) ? "*" : s.trim();
    }
}
