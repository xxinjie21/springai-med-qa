package com.med.qa.rag;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 检索文本的轻量分词器，关键词通道用它把问题与文档切成可比较的词集合。
 *
 * <h2>规则</h2>
 * <ul>
 *   <li>中文：字符二元组（单字成组时取单字），对「高血压」这类无空格术语有效；</li>
 *   <li>拉丁文/数字：连续字母数字转小写作为一个词；</li>
 *   <li>标点、空白：分隔符。</li>
 * </ul>
 *
 * <h2>局限</h2>
 * <p>这不是语言学意义上的分词：没有词典、没有词性、没有停用词，也不做同义词扩展。
 * 它只服务于「按词命中计分」的关键词通道，不参与向量通道，也不改变文档原文。</p>
 *
 * <p>无状态，线程安全。</p>
 */
final class MedQueryTokenizer {

    private MedQueryTokenizer() {
        throw new AssertionError("MedQueryTokenizer is a utility class");
    }

    /**
     * 把文本切成去重后的词集合。
     *
     * @param text 待分词文本，必须非 {@code null}
     * @return 去重后的词集合，保持首次出现顺序，永不 {@code null}
     * @throws IllegalArgumentException {@code text} 为 {@code null}
     */
    static Set<String> tokenize(String text) {
        if (text == null) {
            throw new IllegalArgumentException("text must not be null");
        }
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
