/**
 * RAG 层：组装 Spring AI 官方组件（PgVectorStore、QuestionAnswerAdvisor、
 * FilterExpressionBuilder）。检索只做向量相似度搜索，并按 dept/patient 元数据过滤——
 * 不解析文本内容。
 */
package com.med.qa.rag;
