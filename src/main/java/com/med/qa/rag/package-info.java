/**
 * RAG layer: assembles Spring AI official components (PgVectorStore,
 * QuestionAnswerAdvisor, FilterExpressionBuilder). Retrieval is pure vector similarity
 * search with dept/patient metadata filtering only - no text content parsing.
 */
package com.med.qa.rag;
