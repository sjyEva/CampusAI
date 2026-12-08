package edu.campusai.rag;

import edu.campusai.auth.Accounts;
import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.auth.SessionTokens;
import edu.campusai.rag.QaTypes.*;
import edu.campusai.rag.RagTypes.Answer;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.function.Consumer;

@Service
class RagAsk {
    private final Accounts accounts;
    private final SessionTokens sessions;
    private final RagAccess access;
    private final RagService rag;
    private final QaHistoryService history;

    RagAsk(Accounts accounts, SessionTokens sessions, RagAccess access, RagService rag, QaHistoryService history) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.access = access;
        this.rag = rag;
        this.history = history;
    }

    Prepared prepare(Authentication principal, String authorization, long courseId, Question body) {
        Request request = Question.parse(body);
        Account account;
        try {
            account = accounts.find(principal.getName());
        } catch (UsernameNotFoundException exception) {
            throw new RagException(401, "登录状态已失效，请重新登录");
        }
        Runnable check = () -> {
            Authentication current = sessions.authenticate(authorization);
            if (current == null || !current.getName().equals(account.userName())
                    || current.getAuthorities().stream().noneMatch(role -> role.getAuthority().equals("ROLE_" + account.role()))) {
                throw new RagException(401, "登录状态已失效，请重新登录");
            }
            access.read(account, courseId);
        };
        check.run();
        rag.validateStream(account, courseId, request.question());
        return new Prepared(account, courseId, request, history.previous(account, courseId, request), check);
    }

    AskResult answer(Prepared ask) {
        return ask.previous().map(saved -> visible(ask, saved))
                .orElseGet(() -> finish(ask, rag.ask(ask.account(), ask.courseId(), ask.request().question()), ask.check()));
    }

    AskResult stream(Prepared ask, Consumer<String> status, Consumer<String> delta,
                     ModelGateway.StreamCancellation cancellation, Runnable checkClient) {
        checkClient.run();
        ask.check().run();
        if (ask.previous().isPresent()) return visible(ask, ask.previous().get());
        Answer answer = rag.askStream(ask.account(), ask.courseId(), ask.request().question(), status, delta, cancellation);
        return finish(ask, answer, () -> {
            checkClient.run();
            ask.check().run();
        });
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

    record Prepared(Account account, long courseId, Request request, Optional<AskResult> previous, Runnable check) {}
}
