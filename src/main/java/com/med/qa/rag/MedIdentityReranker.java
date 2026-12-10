package com.med.qa.rag;

import org.springframework.ai.document.Document;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 默认重排器：不改变相关性顺序，只做去重、稳定排序与截断。
 *
 * <p>它是接缝的「零行为」实现：没有配置 cross-encoder 时，系统行为与没有重排层完全一致，
 * 但调用方已经走同一条链路，换实现时不需要改代码。</p>
 *
 * <p>无状态，线程安全。</p>
 */
public final class MedIdentityReranker implements MedReranker {

    @Override
    public List<Document> rerank(String query, List<Document> candidates, int topN) {
        if (candidates == null) {
            throw new IllegalArgumentException("candidates must not be null");
        }
        if (topN < 1) {
            throw new IllegalArgumentException("topN must be positive but is " + topN);
        }

        // 1. 先全量校验：截断之后的脏数据也要报出来，不能因为 topN 小而漏检
        for (int index = 0; index < candidates.size(); index++) {
            Document document = candidates.get(index);
            if (document == null) {
                throw new IllegalArgumentException(
                        "candidates at index " + index + " holds a null document");
            }
            String id = document.getId();
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException(
                        "candidates at index " + index + " holds a document with a blank id");
            }
        }

        // 2. 稳定去重 + 截断
        Set<String> seen = new LinkedHashSet<>();
        List<Document> reranked = new ArrayList<>(Math.min(topN, candidates.size()));
        for (Document document : candidates) {
            if (seen.add(document.getId())) {
                reranked.add(document);
                if (reranked.size() == topN) {
                    break;
                }
            }
        }
        return List.copyOf(reranked);
    }
}
