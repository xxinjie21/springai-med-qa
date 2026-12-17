package com.med.qa.service;

import com.med.qa.rag.MedSourceReference;

import java.util.List;
import java.util.Objects;

/**
 * 一次流式问诊产生的有序事件：增量回答文本，或本轮检索命中的引用来源。
 *
 * <h2>为什么是类型化事件而不是裸字符串</h2>
 * <p>传输层（SSE）要区分 {@code message} 与 {@code sources} 两种载荷，而来源只在检索真的命中时
 * 出现一次。把它们建模成封闭的事件类型，控制器就能用穷尽 switch 映射成 SSE 事件名，
 * 服务层也不必知道任何传输细节；新增事件类型时编译器会点名每一处需要处理的地方。</p>
 *
 * <p>事件顺序有意义：{@link Sources} 先于任何 {@link Answer} 到达，客户端可以先渲染出处再逐字
 * 显示回答。没有检索结果时不会产生 {@link Sources} 事件。</p>
 */
public sealed interface ChatStreamEvent {

    /**
     * 一段增量回答文本。
     *
     * @param content 模型产出的文本块，不能为 {@code null}
     */
    record Answer(String content) implements ChatStreamEvent {

        /**
         * 校验并创建一段回答文本。
         *
         * @param content 模型产出的文本块，不能为 {@code null}
         * @throws NullPointerException 当 {@code content} 为 {@code null}
         */
        public Answer {
            Objects.requireNonNull(content, "content must not be null");
        }
    }

    /**
     * 本轮检索命中的引用来源，整个回答最多出现一次。
     *
     * @param sources 去重后的来源列表，不能为 {@code null} 或空
     */
    record Sources(List<MedSourceReference> sources) implements ChatStreamEvent {

        /**
         * 校验并冻结来源列表。
         *
         * @param sources 去重后的来源列表，不能为 {@code null} 或空
         * @throws NullPointerException     当列表或其中某项为 {@code null}
         * @throws IllegalArgumentException 当列表为空
         */
        public Sources {
            Objects.requireNonNull(sources, "sources must not be null");
            if (sources.isEmpty()) {
                throw new IllegalArgumentException("sources must not be empty");
            }
            sources = List.copyOf(sources);
        }
    }
}
