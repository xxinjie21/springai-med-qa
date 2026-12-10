package com.med.qa.rag;

import org.springframework.ai.document.Document;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 词法重排：在稠密召回结果上叠加关键词匹配，再用 RRF 融合两路排序。
 *
 * <h2>为什么不直接上 BM25</h2>
 * <p>本项目的关键词索引是 RediSearch，而中文默认分词不可控；先做「稠密召回 + 词法重排」
 * 不新增索引、不依赖分词器，对中文病历稳定可用。真正的 BM25 召回作为后续增量，
 * 接口不变、只换内部实现。</p>
 *
 * <h2>分词规则</h2>
 * <ul>
 *   <li>中文：字符二元组（单字成组时取单字），对「高血压」这类无空格术语有效；</li>
 *   <li>拉丁文/数字：连续字母数字转小写作为一个词；</li>
 *   <li>标点、空白：分隔符。</li>
 * </ul>
 *
 * <h2>无命中不重排</h2>
 * <p>词法得分为 0 的文档不进词法排序：否则会用一个任意顺序去污染稠密检索的好结果。</p>
 *
 * <p>无状态（配置只读），线程安全。</p>
 */
@Component
public class MedLexicalFusion {

    private final MedHybridProperties properties;

    /**
     * 创建融合器。
     *
     * @param properties 开关与参数，必须非 {@code null}
     * @throws IllegalArgumentException 参数为 {@code null}
     */
    public MedLexicalFusion(MedHybridProperties properties) {
        if (properties == null) {
            throw new IllegalArgumentException("properties must not be null");
        }
        this.properties = properties;
    }

    /**
     * 融合稠密召回与词法重排。
     *
     * @param query           用户问题，必须非 {@code null}
     * @param denseCandidates 稠密召回结果，必须非 {@code null}，不得含 {@code null} 元素
     * @param topK            最多返回多少条，必须为正
     * @return 融合后的文档，永不 {@code null}；关闭或无命中时原样返回
     * @throws IllegalArgumentException 任一参数为 {@code null}、列表含 {@code null}、或
     *                                  {@code topK} 非正
     */
    public List<Document> fuse(String query, List<Document> denseCandidates, int topK) {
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

        // 1. 关闭或没有可比较的排序：完全无行为，保证可回退
        if (!properties.isEnabled() || denseCandidates.size() < 2) {
            return denseCandidates;
        }
        Set<String> queryTokens = tokenize(query);
        if (queryTokens.isEmpty()) {
            return denseCandidates;
        }

        // 2. 逐条算词法得分，只把有命中的放进词法排序
        List<Integer> lexicalOrder = new ArrayList<>();
        Map<Integer, Double> scores = new LinkedHashMap<>();
        for (int index = 0; index < denseCandidates.size(); index++) {
            Document document = denseCandidates.get(index);
            Set<String> documentTokens = tokenize(document.getText());
            int matched = 0;
            for (String token : queryTokens) {
                if (documentTokens.contains(token)) {
                    matched++;
                }
            }
            if (matched > 0) {
                scores.put(index, (double) matched / queryTokens.size());
            }
        }
        lexicalOrder.addAll(scores.keySet());
        lexicalOrder.sort((left, right) -> {
            int byScore = Double.compare(scores.get(right), scores.get(left));
            return byScore != 0 ? byScore : Integer.compare(left, right);
        });
        if (lexicalOrder.isEmpty()) {
            return denseCandidates;
        }

        // 3. 两路 id 排序 → RRF → 映射回文档 → 截断
        List<String> denseIds = denseCandidates.stream().map(Document::getId).toList();
        List<String> lexicalIds = lexicalOrder.stream().map(index -> denseCandidates.get(index).getId()).toList();
        Map<String, Document> documentsById = new LinkedHashMap<>();
        for (Document document : denseCandidates) {
            documentsById.putIfAbsent(document.getId(), document);
        }
        return ReciprocalRankFusion.fuse(List.of(denseIds, lexicalIds), properties.getK()).stream()
                .map(documentsById::get)
                .limit(topK)
                .toList();
    }

    /**
     * 分词：中文二元组 + 拉丁词。
     *
     * @param text 待分词文本，必须非 {@code null}
     * @return 去重后的词集合，永不 {@code null}
     */
    static Set<String> tokenize(String text) {
        Set<String> tokens = new LinkedHashSet<>();
        StringBuilder cjkRun = new StringBuilder();
        StringBuilder latinRun = new StringBuilder();
        for (int offset = 0; offset < text.length(); ) {
            int codePoint = text.codePointAt(offset);
            if (isCjk(codePoint)) {
                flushLatin(latinRun, tokens);
                cjkRun.appendCodePoint(codePoint);
            } else if (Character.isLetterOrDigit(codePoint)) {
                flushCjk(cjkRun, tokens);
                latinRun.appendCodePoint(Character.toLowerCase(codePoint));
            } else {
                flushCjk(cjkRun, tokens);
                flushLatin(latinRun, tokens);
            }
            offset += Character.charCount(codePoint);
        }
        flushCjk(cjkRun, tokens);
        flushLatin(latinRun, tokens);
        return tokens;
    }

    private static void flushCjk(StringBuilder run, Set<String> tokens) {
        if (run.isEmpty()) {
            return;
        }
        int[] codePoints = run.toString().codePoints().toArray();
        if (codePoints.length == 1) {
            tokens.add(new String(codePoints, 0, 1));
        } else {
            for (int index = 0; index + 1 < codePoints.length; index++) {
                tokens.add(new String(codePoints, index, 2));
            }
        }
        run.setLength(0);
    }

    private static void flushLatin(StringBuilder run, Set<String> tokens) {
        if (!run.isEmpty()) {
            tokens.add(run.toString());
            run.setLength(0);
        }
    }

    private static boolean isCjk(int codePoint) {
        return (codePoint >= 0x4E00 && codePoint <= 0x9FFF)
                || (codePoint >= 0x3400 && codePoint <= 0x4DBF)
                || (codePoint >= 0xF900 && codePoint <= 0xFAFF);
    }
}
