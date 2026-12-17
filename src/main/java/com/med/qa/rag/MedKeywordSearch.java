package com.med.qa.rag;

import org.springframework.ai.document.Document;

import java.util.List;

/**
 * 关键词召回通道：按词法命中从医疗文档语料里取回一批文档。
 *
 * <h2>契约</h2>
 * <ul>
 *   <li>实现必须套用与向量通道相同的隔离谓词（{@code tenant_id / dept_id / patient_id}
 *       以及 {@link MedRetrievalQuery#getAdditionalFilter()}），绝不能返回调用方 scope
 *       之外的文档；</li>
 *   <li>返回结果按相关度从高到低排列，同一文档最多出现一次；</li>
 *   <li>没有词法命中时返回空列表，而不是抛出异常；存储不可用时可以抛出运行时异常，
 *       由融合层决定是否退回纯向量检索。</li>
 * </ul>
 *
 * <p>实现必须是无状态或线程安全的：检索会并发调用它。</p>
 */
@FunctionalInterface
public interface MedKeywordSearch {

    /**
     * 在调用方有权访问的语料里执行一次关键词召回。
     *
     * @param query 检索条件（问题文本、隔离 scope、可选过滤），必须非 {@code null}
     * @param topK  最多返回多少条，必须为正
     * @return 按相关度降序排列的文档，永不 {@code null}，可能为空
     */
    List<Document> search(MedRetrievalQuery query, int topK);
}
