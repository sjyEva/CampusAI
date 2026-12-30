package edu.campusai.rag;

import edu.campusai.auth.Accounts;
import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.auth.SessionTokens;
import edu.campusai.rag.QaTypes.*;
import edu.campusai.rag.RagTypes.Answer;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

@Service
class RagAsk {
    private final Accounts accounts;
    private final SessionTokens sessions;
    private final RagAccess access;
    private final RagService rag;
    private final QaHistoryService history;
    private final StudyMemory memory;

    RagAsk(Accounts accounts, SessionTokens sessions, RagAccess access, RagService rag, QaHistoryService history, StudyMemory memory) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.access = access;
        this.rag = rag;
        this.history = history;
        this.memory = memory;
    }

    private Runnable sessionCheck(Account account, String authorization, long courseId) {
        return () -> {
            Authentication current = sessions.authenticate(authorization);
            if (current == null || !current.getName().equals(account.userName())
                    || current.getAuthorities().stream().noneMatch(role -> role.getAuthority().equals("ROLE_" + account.role()))) {
                throw new RagException(401, "登录状态已失效，请重新登录");
            }
            access.read(account, courseId);
        };
    }

    RagTypes.SearchResult search(Authentication principal, String authorization, long courseId, String text, int topK) {
        Account account = accounts.authenticated(principal);
        return rag.search(account, courseId, new SmartRetrieval.Query(text, List.of()), topK,
                sessionCheck(account, authorization, courseId));
    }

    Prepared prepare(Authentication principal, String authorization, long courseId, Question body) {
        Request request = Question.parse(body);
        Account account = accounts.authenticated(principal);
        Runnable check = sessionCheck(account, authorization, courseId);
        check.run();
        rag.validateStream(account, courseId, request.question());
        Optional<AskResult> previous = history.previous(account, courseId, request);
        List<Detail> parents = previous.isPresent() ? List.of()
                : history.parents(account, courseId, request.parentQuestionId());
        var query = new SmartRetrieval.Query(request.question(),
                parents.stream().map(turn -> turn.summary().question()).toList(),
                memory.style(account, courseId, request.useMemory(), request.question()));
        Runnable checkContext = () -> {
            check.run();
            history.checkParents(courseId, parents);
        };
        return new Prepared(account, courseId, request, previous, query, check, checkContext);
    }

    AskResult answer(Prepared ask) {
        var personal = recall(ask);
        if (personal.isPresent()) return personal.get();
        return ask.previous().map(saved -> visible(ask, saved))
                .orElseGet(() -> finish(ask, rag.ask(ask.account(), ask.courseId(), ask.query(),
                        ask.checkContext()), ask.checkContext()));
    }

    AskResult stream(Prepared ask, Consumer<String> status, Consumer<String> delta,
                     ModelGateway.StreamCancellation cancellation, Runnable checkClient) {
        checkClient.run();
        ask.check().run();
        var personal = recall(ask);
        if (personal.isPresent()) return personal.get();
        if (ask.previous().isPresent()) return visible(ask, ask.previous().get());
        Runnable check = () -> {
            checkClient.run();
            ask.checkContext().run();
        };
        Answer answer = rag.askStream(ask.account(), ask.courseId(), ask.query(), status, delta, cancellation, check);
        return finish(ask, answer, check);
    }

    // Re-read on delivery instead of replaying a private value after pause, edit or clear.
    private Optional<AskResult> recall(Prepared ask) {
        var request = ask.request();
        if (!request.useMemory() || ask.previous().isPresent() || !MemoryRecall.isLookup(request.question()))
            return Optional.empty();
        var result = MemoryRecall.answer(request.question(), memory.active(ask.account(), ask.courseId(), true),
                LocalDate.now(StudyMemory.ZONE));
        ask.checkContext().run();
        return result;
    }

    private AskResult finish(Prepared ask, Answer answer, Runnable check) {
        check.run();
        AskResult saved = history.save(ask.account(), ask.courseId(), ask.request(), answer, check);
        return visible(ask, saved);
    }

    private AskResult visible(Prepared ask, AskResult saved) {
        Answer answer = history.current(ask.courseId(), saved.result());
        ask.check().run();
        return new AskResult(answer, saved.questionId());
    }

    record Prepared(Account account, long courseId, Request request, Optional<AskResult> previous,
                    SmartRetrieval.Query query, Runnable check, Runnable checkContext) {}
}
