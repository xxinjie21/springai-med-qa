package com.med.qa.rag;

import org.springframework.ai.document.Document;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把多路召回的文档列表融合成一个排序。
 *
 * <p>混合检索里向量召回和关键词召回各自返回一批 {@link Document}，同一个文档可能在两路都出现。
 * 本类的职责是：按 id 去重、用 RRF 分数排序、截断到 Top-N，并保留第一次出现时的
 * {@link Document} 实例（它带着元数据）。</p>
 *
 * <p>无状态，线程安全。</p>
 */
public final class MedDocumentRankFusion {

    private MedDocumentRankFusion() {
    }

    /**
     * 融合并截断。
     *
     * @param rankings 各召回通道的文档列表，必须非 {@code null}
     * @param k        RRF 平滑常数，必须为正
     * @param topN     最多返回多少条，必须为正
     * @return 融合后的文档列表，永不 {@code null}
     * @throws IllegalArgumentException 入参为 {@code null}、含 {@code null} 元素、文档 id 为空、
     *                                  或 {@code k}/{@code topN} 非正
     */
    public static List<Document> fuse(List<List<Document>> rankings, int k, int topN) {
        if (rankings == null) {
            throw new IllegalArgumentException("rankings must not be null");
        }
        if (k < 1) {
            throw new IllegalArgumentException("k must be positive but is " + k);
        }
        if (topN < 1) {
            throw new IllegalArgumentException("topN must be positive but is " + topN);
        }

        // 1. 先校验并收集 id 序列；同一个 id 的文档实例只保留第一次出现的
        Map<String, Document> documentsById = new LinkedHashMap<>();
        List<List<String>> idRankings = new ArrayList<>(rankings.size());
        for (int listIndex = 0; listIndex < rankings.size(); listIndex++) {
            List<Document> ranking = rankings.get(listIndex);
            if (ranking == null) {
                throw new IllegalArgumentException(
                        "ranking at index " + listIndex + " must not be null");
            }
            List<String> ids = new ArrayList<>(ranking.size());
            for (Document document : ranking) {
                if (document == null) {
                    throw new IllegalArgumentException(
                            "ranking at index " + listIndex + " holds a null document");
                }
                String id = document.getId();
                if (id == null || id.isBlank()) {
                    throw new IllegalArgumentException(
                            "ranking at index " + listIndex + " holds a document with a blank id");
                }
                documentsById.putIfAbsent(id, document);
                ids.add(id);
            }
            idRankings.add(ids);
        }

        // 2. RRF 排序 → 映射回文档 → 截断
        return ReciprocalRankFusion.fuse(idRankings, k).stream()
                .map(documentsById::get)
                .limit(topN)
                .toList();
    }
}
