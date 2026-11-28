package net.ooder.lucene.search;

import net.ooder.lucene.index.LuceneIndexServiceImpl;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.index.IndexableField;

import java.util.*;

/**
 * Lucene ScoreDoc → LuceneSearchResult 映射器。
 */
public class SearchResultMapper {

    public LuceneSearchResult map(Document doc, float score) {
        LuceneSearchResult result = new LuceneSearchResult();
        result.setDocId(doc.get(LuceneIndexServiceImpl.F_DOC_ID));
        result.setKbId(doc.get(LuceneIndexServiceImpl.F_KB_ID));
        result.setTitle(doc.get(LuceneIndexServiceImpl.F_TITLE));
        result.setContent(truncate(doc.get(LuceneIndexServiceImpl.F_CONTENT), 1500));
        result.setFilePath(doc.get(LuceneIndexServiceImpl.F_FILE_PATH));
        result.setFileType(doc.get(LuceneIndexServiceImpl.F_FILE_TYPE));
        result.setCategory(doc.get(LuceneIndexServiceImpl.F_CATEGORY));
        result.setScore(score);

        // 收集metadata
        Map<String, Object> metadata = new HashMap<>();
        String summary = doc.get(LuceneIndexServiceImpl.F_SUMMARY);
        if (summary != null) metadata.put("summary", summary);
        String vfsPath = doc.get(LuceneIndexServiceImpl.F_VFS_PATH);
        if (vfsPath != null) metadata.put("vfsPath", vfsPath);
        String author = doc.get(LuceneIndexServiceImpl.F_AUTHOR);
        if (author != null) metadata.put("author", author);
        String fingerprint = doc.get(LuceneIndexServiceImpl.F_FINGERPRINT);
        if (fingerprint != null) metadata.put("fingerprint", fingerprint);

        // tags
        IndexableField[] tagFields = doc.getFields(LuceneIndexServiceImpl.F_TAGS);
        if (tagFields != null && tagFields.length > 0) {
            List<String> tags = new ArrayList<>();
            for (IndexableField f : tagFields) tags.add(f.stringValue());
            metadata.put("tags", tags);
        }

        // fileModified
        IndexableField modField = doc.getField(LuceneIndexServiceImpl.F_FILE_MODIFIED);
        if (modField != null) {
            metadata.put("fileModified", modField.numericValue().longValue());
        }

        // ★ 2026-10-01（D1）：回收写入侧 meta.<key> 业务 metadata（多值合并为 List）
        for (IndexableField f : doc.getFields()) {
            String name = f.name();
            if (name == null || !name.startsWith(LuceneIndexServiceImpl.F_META_PREFIX)) {
                continue;
            }
            String key = name.substring(LuceneIndexServiceImpl.F_META_PREFIX.length());
            String value = f.stringValue();
            if (key.isEmpty() || value == null) {
                continue;
            }
            Object prev = metadata.get(key);
            if (prev == null) {
                metadata.put(key, value);
            } else if (prev instanceof List) {
                @SuppressWarnings("unchecked")
                List<Object> list = (List<Object>) prev;
                list.add(value);
            } else {
                List<Object> list = new ArrayList<>();
                list.add(prev);
                list.add(value);
                metadata.put(key, list);
            }
        }

        result.setMetadata(metadata);
        return result;
    }

    private String truncate(String text, int maxLen) {
        if (text == null) return null;
        return text.length() > maxLen ? text.substring(0, maxLen) + "..." : text;
    }
}
