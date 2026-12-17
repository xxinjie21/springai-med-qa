package com.med.qa.rag;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.AdvisorChain;
import org.springframework.ai.chat.client.advisor.api.BaseAdvisor;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.document.Document;
import org.springframework.util.Assert;
import reactor.core.scheduler.Scheduler;

import java.util.List;
import java.util.function.Consumer;

/**
 * 装饰一个 advisor，在它完成检索后把命中的文档交给回调。
 *
 * <h2>职责</h2>
 * <p>官方的 {@link QuestionAnswerAdvisor} 把相似度检索的结果写进 {@link ChatClientRequest} 的上下文
 * （键 {@link QuestionAnswerAdvisor#RETRIEVED_DOCUMENTS}），再把它们拼进提示词，但这份列表不会回到
 * 调用方。本类在 {@code before} 完成后读取同一个上下文键，因此回调看到的正是进入模型的那批证据，
 * 不多也不少；流式订阅时 {@code before} 先于第一个回答块执行，回调也就先于任何文本到达。</p>
 *
 * <p>其余行为（顺序、调度器、名称、{@code after}）全部原样委托给被装饰的 advisor，装饰器不改变
 * 检索或提示词语义。被装饰的 advisor 必须实现 {@link BaseAdvisor}，官方的
 * {@code QuestionAnswerAdvisor} 就是如此。</p>
 */
public final class MedSourceCapturingAdvisor implements BaseAdvisor {

    private final BaseAdvisor delegate;

    private final Consumer<List<Document>> onRetrieved;

    /**
     * 创建一个捕获检索结果的装饰器。
     *
     * @param delegate    被装饰的 advisor，不能为 {@code null}
     * @param onRetrieved 检索完成后接收文档列表的回调，不能为 {@code null}
     * @throws IllegalArgumentException 任一参数为 {@code null}
     */
    public MedSourceCapturingAdvisor(BaseAdvisor delegate, Consumer<List<Document>> onRetrieved) {
        Assert.notNull(delegate, "delegate must not be null");
        Assert.notNull(onRetrieved, "onRetrieved must not be null");
        this.delegate = delegate;
        this.onRetrieved = onRetrieved;
    }

    /**
     * 让被装饰的 advisor 完成检索与提示词增强，然后把命中的文档交给回调。
     *
     * @param request 进入本 advisor 的请求，不能为 {@code null}
     * @param chain   后续 advisor 链，不能为 {@code null}
     * @return 被装饰 advisor 增强后的请求，永远不为 {@code null}
     */
    @Override
    public ChatClientRequest before(ChatClientRequest request, AdvisorChain chain) {
        ChatClientRequest augmented = delegate.before(request, chain);
        Object retrieved = augmented.context().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS);
        if (retrieved instanceof List<?> documents) {
            onRetrieved.accept(documents.stream()
                    .filter(Document.class::isInstance)
                    .map(Document.class::cast)
                    .toList());
        }
        return augmented;
    }

    /**
     * 原样委托给被装饰的 advisor。
     *
     * @param response 模型响应，不能为 {@code null}
     * @param chain    advisor 链，不能为 {@code null}
     * @return 被装饰 advisor 处理后的响应，永远不为 {@code null}
     */
    @Override
    public ChatClientResponse after(ChatClientResponse response, AdvisorChain chain) {
        return delegate.after(response, chain);
    }

    /**
     * {@inheritDoc}
     *
     * @return 被装饰 advisor 的顺序
     */
    @Override
    public int getOrder() {
        return delegate.getOrder();
    }

    /**
     * {@inheritDoc}
     *
     * @return 被装饰 advisor 的调度器
     */
    @Override
    public Scheduler getScheduler() {
        return delegate.getScheduler();
    }

    /**
     * {@inheritDoc}
     *
     * @return 被装饰 advisor 的名称
     */
    @Override
    public String getName() {
        return delegate.getName();
    }
}
