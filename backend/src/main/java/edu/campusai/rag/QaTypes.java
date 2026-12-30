package edu.campusai.rag;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import edu.campusai.rag.RagTypes.Answer;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class QaTypes {
    private static final Pattern UUID_TEXT = Pattern.compile("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

    private QaTypes() {}

    static String uuid(String text, String field) {
        if (text == null || !UUID_TEXT.matcher(text).matches()) {
            throw new RagException(400, field + " 必须是 UUID");
        }
        return text.toLowerCase(Locale.ROOT);
    }

    record Question(JsonNode question, JsonNode requestId, JsonNode parentQuestionId, JsonNode useMemory) {
        static Request parse(Question input) {
            if (input == null || input.question() == null || !input.question().isTextual()) {
                throw new RagException(400, "question 必须是非空字符串");
            }
            String key = input.requestId() == null ? null : uuid(input.requestId().textValue(), "requestId");
            String parent = input.parentQuestionId() == null ? null
                    : uuid(input.parentQuestionId().textValue(), "parentQuestionId");
            if (input.useMemory() != null && !input.useMemory().isBoolean()) throw new RagException(400, "useMemory 必须是布尔值");
            return new Request(input.question().textValue(), key, parent,
                    input.useMemory() != null && input.useMemory().booleanValue());
        }
    }

    record Request(String question, String requestId, String parentQuestionId, boolean useMemory) {}

    record AskResult(@JsonUnwrapped Answer result,
                     @JsonInclude(JsonInclude.Include.NON_NULL) String questionId) {}

    record Summary(String questionId, String question, Instant createdAt, String originalStatus, String feedback,
                   @JsonInclude(JsonInclude.Include.NON_NULL) Long studentUserId,
                   @JsonInclude(JsonInclude.Include.NON_NULL) String studentName,
                   @JsonInclude(JsonInclude.Include.NON_NULL) String studentNo) {}

    record Detail(@JsonUnwrapped Summary summary, Answer result) {}

    record FeedbackResult(String questionId, String feedback) {}

    record Page(List<Summary> items, int page, int pageSize, long total) {}
}
