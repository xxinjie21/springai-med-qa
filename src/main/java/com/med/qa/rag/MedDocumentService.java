package com.med.qa.rag;

import com.med.qa.common.exception.BizException;
import com.med.qa.common.exception.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 把医疗文档写入 RAG 向量存储的入库服务。
 *
 * <h2>职责</h2>
 * <p>把 {@link MedDocumentRequest} 转成携带 {@link MedDocumentScope} 的 tenant / department /
 * patient 标签的 Spring AI {@link Document}，再按有界批次交给官方 {@link VectorStore}。
 * Embedding、向量编码、索引写入与 Top-K 检索完全属于向量存储；这个类没有向量数学、没有切块、
 * 也没有检索逻辑。</p>
 *
 * <p>同一个类负责删除的一半：{@link #deleteByScope(MedDocumentScope)} 通过与检索相同的元数据谓词
 * 删除整个隔离 scope。它刻意是唯一的删除原语——方法注释解释了为什么按 id 删除无法做到 scope 安全
 * （D42）。</p>
 *
 * <h2>硬约束：不分析内容</h2>
 * <p>文档文本原样传递。它从不被拆分、规范化、分词或扫描临床实体，也从不写进日志。之后的检索只按这里
 * 声明的元数据标签、通过官方 {@code FilterExpressionBuilder} 收窄。</p>
 *
 * <h2>失败语义</h2>
 * <ul>
 *   <li>{@link IllegalArgumentException} —— 调用方在契约禁止的地方传了 {@code null}；
 *       这是编程错误，绝不是业务结果。</li>
 *   <li>{@link BizException} 携带 {@link ErrorCode#BAD_REQUEST} —— 提交的数据违反配置的策略上限
 *       （文档过长、文档过多、元数据键与向量存储保留列冲突）。</li>
 *   <li>{@link BizException} 携带 {@link ErrorCode#LLM_SERVICE_ERROR} —— embedding 端点失败；
 *       Spring AI 以 {@link TransientAiException} / {@link NonTransientAiException} 报告。</li>
 *   <li>{@link BizException} 携带 {@link ErrorCode#STORAGE_ERROR} —— 向量存储写入失败。</li>
 * </ul>
 * <p>入库从不静默降级：没写进去的文档对检索不可见，医生会拿到基于不完整语料的答案而没有任何信号。</p>
 */
@Service
public class MedDocumentService {

    /** Metadata key holding the ingestion timestamp, in epoch milliseconds. */
    public static final String METADATA_INGESTED_AT = "ingested_at";

    /**
     * pgvector 表布局占用的元数据键。
     *
     * <p>{@code PgVectorStore} 把 {@code id}、{@code content}、{@code metadata} 与
     * {@code embedding} 写成表列，并把文档元数据序列化进 {@code metadata} JSON 列。调用方若用其中
     * 之一作元数据键，读取时会遮蔽列值或让文档语义含混，因此在入库时直接拒绝，而不是让它静默污染检索。</p>
     */
    public static final Set<String> RESERVED_METADATA_KEYS =
            Set.of("id", "content", "metadata", "embedding");

    private static final Logger log = LoggerFactory.getLogger(MedDocumentService.class);

    private static final int MAX_CAUSE_DEPTH = 16;

    private final VectorStore vectorStore;

    private final MedDocumentIngestionProperties ingestionProperties;

    private final Clock clock;

    /**
     * Creates the service used by the application context.
     *
     * <p>The vector store is injected {@link Lazy}: it opens a PostgreSQL connection and creates the
     * vector table on first use, which must not happen during context refresh.</p>
     *
     * @param vectorStore         official vector store, must not be {@code null}
     * @param ingestionProperties ingestion guard rails, must not be {@code null}
     */
    @Autowired
    public MedDocumentService(@Lazy VectorStore vectorStore,
                              MedDocumentIngestionProperties ingestionProperties) {
        this(vectorStore, ingestionProperties, Clock.systemUTC());
    }

    /**
     * Creates the service with an explicit clock, so ingestion timestamps are deterministic in tests.
     *
     * @param vectorStore         official vector store, must not be {@code null}
     * @param ingestionProperties ingestion guard rails, must not be {@code null}
     * @param clock               clock stamping {@value #METADATA_INGESTED_AT}, must not be
     *                            {@code null}
     * @throws IllegalArgumentException if any argument is {@code null}
     */
    public MedDocumentService(VectorStore vectorStore,
                              MedDocumentIngestionProperties ingestionProperties,
                              Clock clock) {
        if (vectorStore == null) {
            throw new IllegalArgumentException("vectorStore must not be null");
        }
        if (ingestionProperties == null) {
            throw new IllegalArgumentException("ingestionProperties must not be null");
        }
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.vectorStore = vectorStore;
        this.ingestionProperties = ingestionProperties;
        this.clock = clock;
    }

    /**
     * Indexes a single medical document.
     *
     * @param request document to index, must not be {@code null}
     * @return the identifier the document is stored under, never {@code null}
     * @throws IllegalArgumentException if {@code request} is {@code null}
     * @throws BizException             {@link ErrorCode#BAD_REQUEST} when the document violates a
     *                                  policy limit, {@link ErrorCode#LLM_SERVICE_ERROR} when
     *                                  embedding fails, {@link ErrorCode#STORAGE_ERROR} when the
     *                                  index write fails
     */
    public String ingest(MedDocumentRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
        }
        return ingestAll(List.of(request)).get(0);
    }

    /**
     * Indexes several medical documents, writing them in batches of the configured size.
     *
     * <p>An empty list is a no-op: the vector store is not contacted at all, so a bulk import with
     * nothing to do never triggers index creation.</p>
     *
     * @param requests documents to index, must not be {@code null} and must not contain
     *                 {@code null} entries
     * @return the identifiers of the indexed documents, in submission order, never {@code null}
     * @throws IllegalArgumentException if {@code requests} is {@code null} or holds a {@code null}
     *                                  entry
     * @throws BizException             {@link ErrorCode#BAD_REQUEST} when the call exceeds
     *                                  {@code med.rag.ingestion.max-documents-per-request} or a
     *                                  document violates a policy limit,
     *                                  {@link ErrorCode#LLM_SERVICE_ERROR} when embedding fails,
     *                                  {@link ErrorCode#STORAGE_ERROR} when the index write fails
     */
    public List<String> ingestAll(List<MedDocumentRequest> requests) {
        List<Document> documents = toDocuments(requests);
        if (documents.isEmpty()) {
            return List.of();
        }

        int batchSize = ingestionProperties.getBatchSize();
        List<String> ids = new ArrayList<>(documents.size());
        for (int from = 0; from < documents.size(); from += batchSize) {
            int to = Math.min(from + batchSize, documents.size());
            List<Document> batch = documents.subList(from, to);
            writeBatch(batch, from);
            for (Document document : batch) {
                ids.add(document.getId());
            }
        }
        log.debug("indexed {} medical document(s) into the medical vector store", ids.size());
        return ids;
    }

    /**
     * Converts ingestion requests into Spring AI documents without touching the vector store.
     *
     * @param requests documents to convert, must not be {@code null} and must not contain
     *                 {@code null} entries
     * @return the converted documents in submission order, never {@code null}
     * @throws IllegalArgumentException if {@code requests} is {@code null} or holds a {@code null}
     *                                  entry
     * @throws BizException             {@link ErrorCode#BAD_REQUEST} when the call carries more
     *                                  documents than allowed or a document violates a policy limit
     */
    public List<Document> toDocuments(List<MedDocumentRequest> requests) {
        if (requests == null) {
            throw new IllegalArgumentException("requests must not be null");
        }
        int maxDocuments = ingestionProperties.getMaxDocumentsPerRequest();
        if (requests.size() > maxDocuments) {
            throw new BizException(ErrorCode.BAD_REQUEST,
                    "at most " + maxDocuments + " documents may be ingested per call but "
                            + requests.size() + " were submitted");
        }
        List<Document> documents = new ArrayList<>(requests.size());
        for (MedDocumentRequest request : requests) {
            if (request == null) {
                throw new IllegalArgumentException("requests must not contain null entries");
            }
            documents.add(toDocument(request));
        }
        return documents;
    }

    /**
     * Converts one ingestion request into the {@link Document} that will be indexed.
     *
     * <p>Metadata is assembled in a stable order: caller attributes first, then the ingestion
     * timestamp, then the isolation tags — which are written last so they can never be shadowed.</p>
     *
     * @param request document to convert, must not be {@code null}
     * @return the document to hand to the vector store, never {@code null}
     * @throws IllegalArgumentException if {@code request} is {@code null}
     * @throws BizException             {@link ErrorCode#BAD_REQUEST} 当文本超过
     *                                  {@code med.rag.ingestion.max-content-length}，或元数据键与
     *                                  向量存储保留列冲突
     */
    public Document toDocument(MedDocumentRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
        }
        int maxContentLength = ingestionProperties.getMaxContentLength();
        if (request.getText().length() > maxContentLength) {
            throw new BizException(ErrorCode.BAD_REQUEST,
                    "document text must not exceed " + maxContentLength + " characters but has "
                            + request.getText().length());
        }

        Map<String, Object> metadata = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : request.getMetadata().entrySet()) {
            rejectReservedField(entry.getKey());
            metadata.put(entry.getKey(), entry.getValue());
        }
        metadata.put(METADATA_INGESTED_AT, clock.millis());
        metadata.putAll(request.getScope().toMetadata());

        Document.Builder builder = Document.builder().text(request.getText()).metadata(metadata);
        if (request.getId() != null) {
            builder.id(request.getId());
        }
        return builder.build();
    }

    /**
     * 删除一个隔离 scope 的全部文档。
     *
     * <h2>唯一的删除原语，以及为什么（D42）</h2>
     * <p>删除只以隔离三元组表达。早先的版本还提供按标识符删除，正是这个原语让任何 staff Key
     * 只要猜到一个文档 id 就能删掉别的科室的向量：过滤语言只作用于 metadata JSON，id 是独立列，
     * 因此「这批 id <em>且</em> 属于我的 scope」无法表达成一个过滤条件，而无界的
     * {@code VectorStore#delete(List)} 永远做不到 scope 安全。所以按 id 的方法被删除而不是加守卫；
     * 将来若真需要单文档删除，正确做法是刻意把文档 id 写进元数据，而不是绕过隔离模型。</p>
     *
     * <p>患者级删除只删该患者自己的文档（科室共享文档刻意保留）；科室级删除会删掉该科室的全部文档，
     * 包括共享文档。隔离过滤条件就是检索已在使用的同一个谓词，因此删除永远不会超出调用方有权访问的范围。</p>
     *
     * @param scope 要删除的文档标签，不能为 {@code null}
     * @throws BizException {@link ErrorCode#BAD_REQUEST} 当 scope 为 {@code null}，
     *                      {@link ErrorCode#STORAGE_ERROR} 当向量存储删除失败
     */
    public void deleteByScope(MedDocumentScope scope) {
        if (scope == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "document scope must not be null");
        }
        boolean includeShared = !scope.isPatientScoped();
        Filter.Expression filter = MedRetrievalFilters.scope(scope, includeShared);
        try {
            vectorStore.delete(filter);
        } catch (BizException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            ErrorCode errorCode = classifyFailure(ex);
            log.error("failed to delete documents of scope {} from the medical vector store",
                    scope, ex);
            throw new BizException(errorCode,
                    "failed to delete documents of scope " + scope + " from the medical vector store", ex);
        }
    }

    /**
     * 把向量存储的失败映射成调用方应看到的业务错误码。
     *
     * <p>Spring AI 把 embedding 端点的失败包装成 {@link TransientAiException} 或
     * {@link NonTransientAiException}；从 {@code VectorStore#add} 逃出来的其他异常都来自向量存储写入本身。
     * 区分两者在运维上很重要：一个指向模型网关，另一个指向 PostgreSQL。</p>
     *
     * @param failure 向量存储抛出的异常，可以为 {@code null}
     * @return embedding 端点失败时返回 {@link ErrorCode#LLM_SERVICE_ERROR}，否则
     *         {@link ErrorCode#STORAGE_ERROR}
     */
    public static ErrorCode classifyFailure(@Nullable Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof TransientAiException || current instanceof NonTransientAiException) {
                return ErrorCode.LLM_SERVICE_ERROR;
            }
            Throwable cause = current.getCause();
            if (cause == current) {
                break;
            }
            current = cause;
        }
        return ErrorCode.STORAGE_ERROR;
    }

    /**
     * Rejects a metadata key that would collide with a column owned by the pgvector table.
     *
     * <p>The store writes the identifier, the text, the embedding and the serialized metadata into
     * fixed columns. A metadata entry named like one of them would shadow a column value on read and
     * corrupt retrieval silently.</p>
     *
     * @param key caller-supplied metadata key
     * @throws BizException {@link ErrorCode#BAD_REQUEST} if the key is reserved by the store
     */
    private void rejectReservedField(String key) {
        if (RESERVED_METADATA_KEYS.contains(key)) {
            throw new BizException(ErrorCode.BAD_REQUEST,
                    "document metadata must not use '" + key + "', which is reserved by the vector store");
        }
    }

    private void writeBatch(List<Document> batch, int offset) {
        try {
            vectorStore.add(List.copyOf(batch));
        } catch (BizException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            ErrorCode errorCode = classifyFailure(ex);
            log.error("failed to index {} medical document(s) at offset {} into the medical vector store",
                    batch.size(), offset, ex);
            throw new BizException(errorCode,
                    "failed to index " + batch.size() + " document(s) at offset " + offset
                            + " into the medical vector store", ex);
        }
    }
}
