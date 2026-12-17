package com.med.qa.rag;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 混合检索的融合层：把稠密向量召回与关键词召回用 RRF 合成一个排序。
 *
 * <h2>职责边界</h2>
 * <p>本类不执行任何一路召回：向量通道由 {@link MedRetrievalService} 调用官方
 * {@code VectorStore}，关键词通道是注入的 {@link MedKeywordSearch}。这里只决定
 * 「两路结果如何合并」以及「关键词通道不可用时怎么办」。</p>
 *
 * <h2>RRF</h2>
 * <p>{@code score(d) = Σ 1 / (k + rank_i(d))}，由 {@link ReciprocalRankFusion} 实现，
 * {@code k} 来自 {@code med.retrieval.hybrid.rrf-k}（默认 60）。只用名次，因此余弦分与
 * 词法分这两个量纲不同的分数不需要互相校准。</p>
 *
 * <h2>回退语义</h2>
 * <p>关闭、没有关键词通道、关键词通道抛异常（数据库不可用）、或没有词法命中时，
 * 都原样返回稠密结果，检索行为与纯向量检索完全一致。关键词通道只是增益，不能让一次问诊失败。</p>
 *
 * <p>无状态（配置只读），线程安全。</p>
 */
@Component
public class MedLexicalFusion {

    private static final Logger log = LoggerFactory.getLogger(MedLexicalFusion.class);

    private final MedHybridProperties properties;

    /** 关键词通道；为 {@code null} 时行为与纯向量检索完全一致，便于测试与回退。 */
    @Nullable
    private final MedKeywordSearch keywordSearch;

    /**
     * 创建融合层。
     *
     * @param properties    开关与 RRF 参数，必须非 {@code null}
     * @param keywordSearch 关键词通道，可以为 {@code null}（表示只做稠密检索）
     * @throws IllegalArgumentException {@code properties} 为 {@code null}
     */
    @Autowired
    public MedLexicalFusion(MedHybridProperties properties, @Nullable MedKeywordSearch keywordSearch) {
        if (properties == null) {
            throw new IllegalArgumentException("properties must not be null");
        }
        this.properties = properties;
        this.keywordSearch = keywordSearch;
    }

    /**
     * 不带关键词通道的便捷构造器，供测试与纯向量调用方使用。
     *
     * @param properties 开关与 RRF 参数，必须非 {@code null}
     * @throws IllegalArgumentException {@code properties} 为 {@code null}
     */
    public MedLexicalFusion(MedHybridProperties properties) {
        this(properties, null);
    }

    /**
     * 融合稠密召回与关键词召回。
     *
     * @param query           检索条件，必须非 {@code null}
     * @param denseCandidates 稠密召回结果，必须非 {@code null}，不得含 {@code null} 元素
     * @param topK            最多返回多少条，必须为正
     * @return 融合后的文档，永不 {@code null}；关闭、无通道、通道失败或无词法命中时原样返回稠密结果
     * @throws IllegalArgumentException 任一参数为 {@code null}、列表含 {@code null}、或
     *                                  {@code topK} 非正
     */
    public List<Document> fuse(MedRetrievalQuery query, List<Document> denseCandidates, int topK) {
        if (query == null) {
            throw new IllegalArgumentException("query must not be null");
        }
        if (denseCandidates == null) {
            throw new IllegalArgumentException("denseCandidates must not be null");
        }
        if (topK < 1) {
            throw new IllegalArgumentException("topK must be positive but is " + topK);
        }
        for (int index = 0; index < denseCandidates.size(); index++) {
            if (denseCandidates.get(index) == null) {
                throw new IllegalArgumentException(
                        "denseCandidates at index " + index + " holds a null document");
            }
        }

        // 1. 关闭或没有关键词通道：完全无行为，保证可回退
        if (!properties.isEnabled() || keywordSearch == null || denseCandidates.isEmpty()) {
            return denseCandidates;
        }

        // 2. 关键词通道是增益而非依赖：任何运行时失败都退回稠密结果
        List<Document> keywordCandidates;
        try {
            keywordCandidates = keywordSearch.search(query, topK);
        } catch (RuntimeException ex) {
            log.warn("keyword channel unavailable for scope {}; falling back to dense retrieval",
                    query.getScope(), ex);
            return denseCandidates;
        }
        if (keywordCandidates == null || keywordCandidates.isEmpty()) {
            return denseCandidates;
        }

        // 3. RRF 融合：同一 id 去重，按融合分排序，再截断到 topK
        return MedDocumentRankFusion.fuse(List.of(denseCandidates, keywordCandidates),
                properties.getRrfK(), topK);
    }
}
