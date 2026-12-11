package edu.campusai.rag;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.rag.QaRecordRepository.Record;
import edu.campusai.rag.QaTypes.*;
import edu.campusai.rag.RagTypes.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
class QaHistoryService {
    private static final Set<String> STATUSES = Set.of("generated", "retrieval_only", "no_evidence", "sources_changed");
    private static final Set<String> RATINGS = Set.of("helpful", "unhelpful");
    private static final Answer REDACTED = new Answer("sources_changed", "资料状态已变化，请重新提问。",
            List.of(), List.of(), "sources_changed");

    private final QaRecordRepository records;
    private final RagRepository sources;
    private final RagAccess access;
    private final ObjectMapper json;

    QaHistoryService(QaRecordRepository records, RagRepository sources, RagAccess access, ObjectMapper json) {
        this.records = records;
        this.sources = sources;
        this.access = access;
        this.json = json;
    }

    Page history(Account account, long courseId, int page, int pageSize) {
        student(account, courseId);
        Page results = records.page(courseId, account.userId(), null, null, page, pageSize(page, pageSize), false);
        access.read(account, courseId);
        return results;
    }

    Page management(Account account, long courseId, int page, int pageSize, String status, String feedback) {
        access.manage(account, courseId);
        if (status != null && !STATUSES.contains(status)) throw new RagException(400, "status 无效");
        if (feedback != null && !feedback.equals("unrated") && !RATINGS.contains(feedback)) {
            throw new RagException(400, "feedback 无效");
        }
        Page results = records.page(courseId, null, status, feedback, page, pageSize(page, pageSize), true);
        access.manage(account, courseId);
        return results;
    }

    Detail detail(Account account, long courseId, String id, boolean management) {
        if (management) access.manage(account, courseId);
        else student(account, courseId);
        Record record = records.detail(courseId, management ? null : account.userId(), QaTypes.uuid(id, "questionId"))
                .orElseThrow(QaHistoryService::missing);
        Answer answer = current(courseId, decode(record));
        access.read(account, courseId);
        return new Detail(record.summary(), answer);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public FeedbackResult feedback(Account account, long courseId, String id, JsonNode feedback) {
        student(account, courseId);
        if (feedback == null || !feedback.isTextual() || !RATINGS.contains(feedback.textValue())) {
            throw new RagException(400, "feedback 必须是 helpful 或 unhelpful");
        }
        Summary updated = records.feedback(courseId, account.userId(), QaTypes.uuid(id, "questionId"), feedback.textValue())
                .orElseThrow(QaHistoryService::missing);
        access.read(account, courseId);
        return new FeedbackResult(updated.questionId(), updated.feedback());
    }

    Optional<AskResult> previous(Account account, long courseId, Request request) {
        if (!account.role().equals("student") || request.requestId() == null) return Optional.empty();
        return records.byRequest(courseId, account.userId(), request.requestId()).map(record -> {
            if (!record.summary().question().equals(request.question())) {
                throw new RagException(409, "requestId 已用于其他问题");
            }
            return new AskResult(decode(record), record.summary().questionId());
        });
    }

    AskResult save(Account account, long courseId, Request request, Answer answer, Runnable checkAccess) {
        if (!account.role().equals("student")) return new AskResult(answer, null);
        Answer checked = current(courseId, answer);
        String id = UUID.randomUUID().toString();
        String encoded = encode(checked);
        checkAccess.run();
        try {
            // Each insert commits before resolving a duplicate, so the winning row is visible to this request.
            records.insert(courseId, account.userId(), request.requestId(), id, request.question(), checked.status(), encoded);
            return new AskResult(checked, id);
        } catch (DuplicateKeyException conflict) {
            checkAccess.run();
            return previous(account, courseId, request).orElseThrow(() -> conflict);
        } catch (DataIntegrityViolationException conflict) {
            checkAccess.run();
            throw conflict;
        }
    }

    Answer current(long courseId, Answer answer) {
        List<Source> referenced = new ArrayList<>(answer.citations());
        answer.evidence().stream().map(SearchHit::source).forEach(referenced::add);
        for (AnswerClaim claim : answer.claims()) {
            int index = claim.citationNumber() - 1;
            if (index < 0 || index >= answer.citations().size()
                    || !answer.citations().get(index).chunkId().equals(claim.chunkId())) return REDACTED;
        }
        return sources.allCurrent(courseId, referenced) ? answer : REDACTED;
    }

    private Answer decode(Record record) {
        try {
            return json.readValue(record.resultJson(), Answer.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to decode stored question result");
        }
    }

    private String encode(Answer answer) {
        try {
            return json.writeValueAsString(answer);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to encode question result");
        }
    }

    private void student(Account account, long courseId) {
        if (!account.role().equals("student")) throw new RagException(403, "只有学生可以访问个人问答历史");
        access.read(account, courseId);
    }

    private static int pageSize(int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw new RagException(400, "page 必须为正整数，pageSize 必须在 1 到 100 之间");
        return size;
    }

    private static RagException missing() {
        return new RagException(404, "问答记录不存在或无访问权限");
    }
}
