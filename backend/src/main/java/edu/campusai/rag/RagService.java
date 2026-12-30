package edu.campusai.rag;

import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.rag.RagTypes.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Consumer;
import java.util.stream.Collectors;

@Service
public class RagService {
    private final RagAccess access;
    private final RagRepository repository;
    private final SmartRetrieval retrieval;
    private final ModelGateway model;
    private final boolean studyTools;
    private final MaterialTerms vocabulary;

    public RagService(RagAccess access, RagRepository repository, SmartRetrieval retrieval, ModelGateway model,
                      MaterialTerms vocabulary, @Value("${campusai.rag.study-tools:false}") boolean studyTools) {
        this.access = access;
        this.repository = repository;
        this.retrieval = retrieval;
        this.model = model;
        this.studyTools = studyTools;
        this.vocabulary = vocabulary;
    }

    public SearchResult search(Account account, long courseId, String question, int limit) {
        return search(account, courseId, new SmartRetrieval.Query(question, List.of()), limit,
                () -> access.read(account, courseId));
    }

    SearchResult search(Account account, long courseId, SmartRetrieval.Query query, int limit, Runnable check) {
        access.read(account, courseId);
        validateQuestion(query.question());
        if (limit < 1 || limit > 10) throw new RagException(400, "topK 必须在 1 到 10 之间");
        List<Source> sources = repository.activeSources(courseId);
        try {
            return retrieval.search(query, sources, limit, candidates -> {
                check.run();
                return repository.allCurrent(courseId, candidates);
            }, vocabulary.forSources(sources));
        } catch (IllegalArgumentException ex) {
            throw new RagException(400, ex.getMessage());
        }
    }

    public Capabilities capabilities(Account account, long courseId) {
        access.read(account, courseId);
        int budget = model.timeoutSeconds() + 15 + (retrieval.enabled() ? 6 : 0);
        return new Capabilities(model.isConfigured(), Math.min(75, Math.max(45, budget)), studyTools);
    }

    public Source source(Account account, long courseId, String chunkId) {
        access.read(account, courseId);
        return repository.source(courseId, chunkId)
                .orElseThrow(() -> new RagException(404, "来源不存在、已更新或已下架"));
    }

    public Answer ask(Account account, long courseId, String question) {
        return ask(account, courseId, new SmartRetrieval.Query(question, List.of()), () -> access.read(account, courseId));
    }

    Answer ask(Account account, long courseId, SmartRetrieval.Query query, Runnable check) {
        SearchResult search = search(account, courseId, query, 3, check);
        if (search.hits().isEmpty()) {
            return new Answer(search.status(), search.status().equals("sources_changed")
                    ? "资料状态已变化，请重新提问。" : "未在当前课程已发布资料中检索到有效依据，请补充术语或向教师反馈。",
                    List.of(), List.of(), search.status());
        }
        List<Source> sources = search.hits().stream().map(SearchHit::source).toList();
        var evidence = sources.stream().map(source -> new ModelGateway.ModelEvidence(source.chunkId(), source.text())).toList();
        ModelGateway.Generation generation = query.style().isEmpty() ? model.generate(query.generationQuestion(), evidence)
                : model.generate(query.generationQuestion(), evidence, query.style());
        return finishAnswer(account, courseId, search, generation);
    }

    public void validateStream(Account account, long courseId, String question) {
        access.read(account, courseId);
        validateQuestion(question);
    }

    public Answer askStream(Account account, long courseId, String question, Consumer<String> status,
                            Consumer<String> delta, ModelGateway.StreamCancellation cancellation) {
        return askStream(account, courseId, new SmartRetrieval.Query(question, List.of()),
                status, delta, cancellation, () -> access.read(account, courseId));
    }

    Answer askStream(Account account, long courseId, SmartRetrieval.Query query, Consumer<String> status,
                     Consumer<String> delta, ModelGateway.StreamCancellation cancellation, Runnable check) {
        status.accept("retrieving");
        SearchResult search = search(account, courseId, query, 3, check);
        if (search.hits().isEmpty()) {
            return new Answer(search.status(), search.status().equals("sources_changed")
                    ? "资料状态已变化，请重新提问。" : "未在当前课程已发布资料中检索到有效依据，请补充术语或向教师反馈。",
                    List.of(), List.of(), search.status());
        }
        List<Source> sources = search.hits().stream().map(SearchHit::source).toList();
        status.accept(model.isConfigured() ? "generating" : "validating");
        var evidence = sources.stream().map(source -> new ModelGateway.ModelEvidence(source.chunkId(), source.text())).toList();
        Consumer<String> send = text -> {
            access.read(account, courseId);
            if (!repository.allCurrent(courseId, sources)) throw new RagException(409, "资料状态已变化，请重新提问。");
            delta.accept(text);
        };
        var generation = query.style().isEmpty()
                ? model.generateStream(query.generationQuestion(), evidence, send, cancellation)
                : model.generateStream(query.generationQuestion(), evidence, send, cancellation, query.style());
        status.accept("validating");
        return finishAnswer(account, courseId, search, generation);
    }

    private Answer finishAnswer(Account account, long courseId, SearchResult search, ModelGateway.Generation generation) {
        List<Source> sources = search.hits().stream().map(SearchHit::source).toList();
        // A provider call can outlive a publication/version or enrollment change.
        // Never return its stale evidence, even in a fallback response.
        access.read(account, courseId);
        if (!repository.allCurrent(courseId, sources)) {
            return new Answer("sources_changed", "资料状态已变化，请重新提问。", List.of(), List.of(), "sources_changed");
        }
        if (!generation.generated()) {
            if (generation.reason().equals("insufficient_evidence")) {
                return new Answer("no_evidence", "检索到的相关原文不足以支持回答，请核对资料或向教师反馈。",
                        List.of(), search.hits(), generation.reason());
            }
            return new Answer("retrieval_only", "本次未生成回答，请查看下方相关原文并核对来源。",
                    List.of(), search.hits(), generation.reason());
        }
        Map<String, Source> byId = sources.stream().collect(Collectors.toMap(Source::chunkId, Function.identity()));
        List<Source> citations = generation.citationIds().stream().map(byId::get).toList();
        List<AnswerClaim> claims = generation.claims().stream().map(claim -> new AnswerClaim(
                claim.text(), generation.citationIds().indexOf(claim.chunkId()) + 1, claim.chunkId(),
                claim.quote(), claim.quoteStart(), claim.quoteEnd())).toList();
        return new Answer("generated", generation.answer(), citations, search.hits(), null, claims);
    }

    private static void validateQuestion(String question) {
        if (question == null || question.isBlank() || question.length() > Bm25Engine.MAX_QUERY_CHARS) {
            throw new RagException(400, "问题不能为空且不能超过 500 个字符");
        }
    }
}
