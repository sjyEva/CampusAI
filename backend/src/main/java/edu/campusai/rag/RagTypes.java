package edu.campusai.rag;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

public final class RagTypes {
    private RagTypes() {}

    public record Material(String id, long courseId, String filename, String parseStatus,
                           boolean published, int version, int chunkCount, String errorMessage, Long chapterId) {
        public Material(String id, long courseId, String filename, String parseStatus,
                        boolean published, int version, int chunkCount, String errorMessage) {
            this(id, courseId, filename, parseStatus, published, version, chunkCount, errorMessage, null);
        }
    }

    public record Source(String chunkId, String materialId, long courseId, int version,
                         String filename, String text, Integer pageNumber,
                         Integer paragraphStart, Integer paragraphEnd, String heading,
                         Integer slideNumber, String sheetName, String cellRange) {
        public Source(String chunkId, String materialId, long courseId, int version,
                      String filename, String text, Integer pageNumber,
                      Integer paragraphStart, Integer paragraphEnd, String heading) {
            this(chunkId, materialId, courseId, version, filename, text, pageNumber,
                    paragraphStart, paragraphEnd, heading, null, null, null);
        }
    }

    public record SearchHit(Source source, double score, double coverage) {}
    public record SearchResult(String status, List<SearchHit> hits) {}
    public record AnswerClaim(String text, int citationNumber, String chunkId, String quote,
                              int quoteStart, int quoteEnd) {}
    public record Answer(String status, String answer, List<Source> citations,
                         List<SearchHit> evidence, String reason, List<AnswerClaim> claims) {
        public Answer(String status, String answer, List<Source> citations, List<SearchHit> evidence, String reason) {
            this(status, answer, citations, evidence, reason, List.of());
        }
    }
    public record Capabilities(boolean generationConfigured, int answerTimeoutSeconds,
                               @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean studyTools) {
        public Capabilities(boolean generationConfigured, int answerTimeoutSeconds) {
            this(generationConfigured, answerTimeoutSeconds, false);
        }
    }
    public record FileData(String filename, byte[] bytes, int version) {}
}
