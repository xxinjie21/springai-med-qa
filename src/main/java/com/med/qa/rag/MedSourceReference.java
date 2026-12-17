package com.med.qa.rag;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.ai.document.Document;
import org.springframework.lang.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一条可追溯的引用来源：检索命中的文档在流式回答里的最小表示。
 *
 * <h2>为什么只带这些字段</h2>
 * <p>回答必须能追溯到证据，但事件不需要复述整篇文档：{@code id} 是向量库里的文档标识，
 * {@code title} / {@code source} 来自入库时的同名元数据，{@code score} 是向量检索给出的相似度
 * （混合检索或关键词通道可能没有分数），{@code snippet} 是命中正文的截断片段，用来让人一眼
 * 认出是哪段材料。完整正文已经作为参考资料进入模型提示词，重复下发只会放大临床数据的暴露面。</p>
 *
 * <p>字段为空时不写入 JSON（{@link JsonInclude.Include#NON_NULL}），客户端按存在与否判断即可。
 * 实例不可变，列表工厂按文档 id 去重并保留检索顺序。</p>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MedSourceReference(String id,
                                 @Nullable String title,
                                 @Nullable String source,
                                 @Nullable Double score,
                                 @Nullable String snippet) {

    /** 命中片段的最大码点数；更长的正文截断并加省略号。 */
    private static final int MAX_SNIPPET_CODE_POINTS = 160;

    /**
     * 校验并创建一条来源。
     *
     * @param id      文档标识，不能为空白
     * @param title   文档标题元数据，可以为 {@code null}
     * @param source  文档来源元数据，可以为 {@code null}
     * @param score   相似度分数，可以为 {@code null}
     * @param snippet 命中片段，可以为 {@code null}
     * @throws IllegalArgumentException 当 {@code id} 为 {@code null} 或空白
     */
    public MedSourceReference {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("source id must not be blank");
        }
    }

    /**
     * 把一篇检索到的文档转成来源引用。
     *
     * @param document 检索返回的文档，不能为 {@code null}
     * @return 对应的来源引用，永远不为 {@code null}
     * @throws IllegalArgumentException 当文档或其 id 为空
     */
    public static MedSourceReference from(Document document) {
        if (document == null) {
            throw new IllegalArgumentException("document must not be null");
        }
        Map<String, Object> metadata = document.getMetadata();
        return new MedSourceReference(
                document.getId(),
                textMetadata(metadata, "title"),
                textMetadata(metadata, "source"),
                document.getScore(),
                snippet(document.getText()));
    }

    /**
     * 把一次检索返回的文档列表转成来源引用列表。
     *
     * <p>顺序与检索结果一致，按文档 id 去重（同一篇文档被两路召回时只保留第一次出现的位置）；
     * 空列表原样返回，没有检索结果就是没有引用。</p>
     *
     * @param documents 检索返回的文档，可以为 {@code null}
     * @return 不可变的来源列表，永远不为 {@code null}
     */
    public static List<MedSourceReference> from(@Nullable List<Document> documents) {
        if (documents == null || documents.isEmpty()) {
            return List.of();
        }
        Map<String, MedSourceReference> unique = new LinkedHashMap<>();
        for (Document document : documents) {
            if (document == null || document.getId() == null || document.getId().isBlank()) {
                continue;
            }
            unique.putIfAbsent(document.getId(), from(document));
        }
        return List.copyOf(unique.values());
    }

    /**
     * 读取一个字符串型元数据值，缺失或空白时返回 {@code null}。
     *
     * @param metadata 文档元数据，不能为 {@code null}
     * @param key      元数据键
     * @return 非空白的字符串值，或 {@code null}
     */
    @Nullable
    private static String textMetadata(Map<String, Object> metadata, String key) {
        Object value = metadata.get(key);
        if (value instanceof CharSequence text && !text.toString().isBlank()) {
            return text.toString();
        }
        return null;
    }

    /**
     * 截取文档正文的前 {@value #MAX_SNIPPET_CODE_POINTS} 个码点。
     *
     * <p>按码点而不是 {@code char} 截断，避免把代理对（emoji、罕见汉字）切成半个字符。</p>
     *
     * @param text 文档正文，可以为 {@code null}
     * @return 截断后的片段，正文为空时返回 {@code null}
     */
    @Nullable
    private static String snippet(@Nullable String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.strip();
        if (trimmed.codePointCount(0, trimmed.length()) <= MAX_SNIPPET_CODE_POINTS) {
            return trimmed;
        }
        int end = trimmed.offsetByCodePoints(0, MAX_SNIPPET_CODE_POINTS);
        return trimmed.substring(0, end) + "…";
    }
}
