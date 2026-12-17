package com.med.qa.rag;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.AdvisorChain;
import org.springframework.ai.chat.client.advisor.api.BaseAdvisor;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link MedSourceCapturingAdvisor} 的单元测试。
 *
 * <p>前半段用真实的官方 {@link QuestionAnswerAdvisor} + mock 向量存储，证明回调收到的正是
 * advisor 检索并拼进提示词的那批文档；后半段用 mock 的 delegate 证明其余方法原样委托。</p>
 */
@DisplayName("MedSourceCapturingAdvisor")
class MedSourceCapturingAdvisorTest {

    @Test
    @DisplayName("捕获官方 advisor 检索到的文档，且列表与它写进上下文的一致")
    void capturesWhatTheQuestionAnswerAdvisorRetrieved() {
        VectorStore vectorStore = mock(VectorStore.class);
        Document first = new Document("doc-1", "指南正文", Map.of("title", "指南"));
        Document second = new Document("doc-2", "病历正文", Map.of());
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(first, second));
        QuestionAnswerAdvisor qa = QuestionAnswerAdvisor.builder(vectorStore)
                .searchRequest(SearchRequest.builder().query("ignored").topK(3).build())
                .build();
        List<List<Document>> captured = new ArrayList<>();
        MedSourceCapturingAdvisor advisor = new MedSourceCapturingAdvisor(qa, captured::add);
        ChatClientRequest request = ChatClientRequest.builder()
                .prompt(new Prompt("阿司匹林怎么吃"))
                .build();

        ChatClientRequest augmented = advisor.before(request, mock(AdvisorChain.class));

        assertThat(captured).containsExactly(List.of(first, second));
        assertThat(augmented.context().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS))
                .isEqualTo(List.of(first, second));
        assertThat(augmented.prompt().getUserMessage().getText())
                .contains("指南正文").contains("病历正文");
    }

    @Test
    @DisplayName("检索为空时回调收到空列表，而不是被跳过")
    void reportsAnEmptyRetrieval() {
        VectorStore vectorStore = mock(VectorStore.class);
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of());
        QuestionAnswerAdvisor qa = QuestionAnswerAdvisor.builder(vectorStore)
                .searchRequest(SearchRequest.builder().query("ignored").topK(3).build())
                .build();
        List<List<Document>> captured = new ArrayList<>();
        MedSourceCapturingAdvisor advisor = new MedSourceCapturingAdvisor(qa, captured::add);

        advisor.before(ChatClientRequest.builder().prompt(new Prompt("问题")).build(),
                mock(AdvisorChain.class));

        assertThat(captured).containsExactly(List.of());
    }

    @Test
    @DisplayName("after、顺序、调度器与名称都委托给被装饰的 advisor")
    void delegatesEverythingElse() {
        BaseAdvisor delegate = mock(BaseAdvisor.class);
        Scheduler scheduler = Schedulers.immediate();
        when(delegate.getOrder()).thenReturn(7);
        when(delegate.getScheduler()).thenReturn(scheduler);
        when(delegate.getName()).thenReturn("delegate");
        ChatClientResponse response = ChatClientResponse.builder()
                .chatResponse(ChatResponse.builder().generations(List.of()).build())
                .build();
        AdvisorChain chain = mock(AdvisorChain.class);
        when(delegate.after(response, chain)).thenReturn(response);
        MedSourceCapturingAdvisor advisor = new MedSourceCapturingAdvisor(delegate, documents -> { });

        assertThat(advisor.after(response, chain)).isSameAs(response);
        assertThat(advisor.getOrder()).isEqualTo(7);
        assertThat(advisor.getScheduler()).isSameAs(scheduler);
        assertThat(advisor.getName()).isEqualTo("delegate");
        verify(delegate).after(response, chain);
    }

    @Test
    @DisplayName("delegate 与回调都不能为空")
    void rejectsNullArguments() {
        BaseAdvisor delegate = mock(BaseAdvisor.class);

        assertThatThrownBy(() -> new MedSourceCapturingAdvisor(null, documents -> { }))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MedSourceCapturingAdvisor(delegate, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
