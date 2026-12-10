package com.med.qa.rag;

import org.springframework.ai.document.Document;

import java.util.List;

/**
 * 重排接缝：检索之后、拼 prompt 之前，对候选文档重新排序并截断。
 *
 * <p>默认实现是 {@link MedIdentityReranker}（保持顺序、去重、截断）。接入 cross-encoder
 * 重排时只换实现，不动调用方。</p>
 */
@FunctionalInterface
public interface MedReranker {

    /**
     * 重排候选文档。
     *
     * @param query      用户问题，可为 {@code null}（无查询的重排器）
     * @param candidates 候选文档，必须非 {@code null}
     * @param topN       最多返回多少条，必须为正
     * @return 重排后的文档列表，永不 {@code null}
     */
    List<Document> rerank(String query, List<Document> candidates, int topN);
}
