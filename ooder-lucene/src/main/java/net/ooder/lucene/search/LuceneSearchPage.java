package net.ooder.lucene.search;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ 2026-10-01（D3 修复）：检索分页结果模型。
 *
 * <p>此前内核只有 {@code search(query, topK, kbId)}（仅 TopK 截断，无 offset、无命中总数），
 * 消费端无法做分页。本模型携带 {@code total}（命中总数）+ {@code offset/size}（本页窗口）
 * + {@code hits}（本页结果）。</p>
 *
 * <p><b>实现口径</b>：内核按 {@code offset + size} 拉取后切片（Lucene {@code searchAfter}
 * 需要跨请求传递 ScoreDoc 游标，而消费端（console 审计检索）是跨多库合并后再分页，
 * 游标无法跨库复用 ⇒ 采用窗口切片）。因此深分页成本随 {@code offset} 线性增长，
 * 内核以 {@code MAX_WINDOW} 封顶并在日志中如实提示。</p>
 */
public class LuceneSearchPage {

    /** 命中总数（≥ 返回条数；超过内核拉取上限时为「至少」语义，见 {@code capped}）。 */
    private int total;

    private int offset;

    private int size;

    /** 本次实际拉取窗口是否触及内核上限（true 表示 total 为下限、分页在深处不精确）。 */
    private boolean capped;

    private List<LuceneSearchResult> hits = new ArrayList<>();

    public int getTotal() { return total; }
    public void setTotal(int total) { this.total = total; }
    public int getOffset() { return offset; }
    public void setOffset(int offset) { this.offset = offset; }
    public int getSize() { return size; }
    public void setSize(int size) { this.size = size; }
    public boolean isCapped() { return capped; }
    public void setCapped(boolean capped) { this.capped = capped; }
    public List<LuceneSearchResult> getHits() { return hits; }
    public void setHits(List<LuceneSearchResult> hits) { this.hits = hits; }
}
