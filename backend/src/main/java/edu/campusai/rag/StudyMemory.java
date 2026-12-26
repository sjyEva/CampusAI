package edu.campusai.rag;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campusai.auth.DemoAccounts.Account;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static edu.campusai.rag.MemorySuggestions.Suggestion;

/** Private course state. Never joined into teacher-visible QA or statistics. */
@Service
class StudyMemory {
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Set<String> KINDS = Set.of("difficulty","preference","minutes","exam","goal");
    private static final Set<String> SINGLE = Set.of("minutes","exam","goal");
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final QaHistoryService history;
    private final RagRepository materials;
    private final MemorySuggestions extractor;
    private final boolean tools;

    StudyMemory(JdbcTemplate db, ObjectMapper json, QaHistoryService history, RagRepository materials, MemorySuggestions extractor,
                @Value("${campusai.rag.study-tools:false}") boolean tools) {
        this.db = db;
        this.json = json;
        this.history = history;
        this.materials = materials;
        this.extractor = extractor;
        this.tools = tools;
    }

    record Item(String id, String kind, String text, String source, String state, String questionId,
                long updatedAt, Long chapterId, String quizKey) {}
    record View(boolean enabled, long revision, List<Item> items, List<Suggestion> suggestions,
                List<String> recommendations, Integer minutesPerDay, String examDate, String goal) {}
    record Snapshot(boolean enabled, long revision, List<Item> items) {
        static final Snapshot OFF = new Snapshot(false, 0, List.of());
        String first(String kind) {
            return items.stream().filter(i -> i.kind().equals(kind)).map(Item::text).findFirst().orElse("");
        }
        List<Item> difficulties() {
            return items.stream().filter(i -> i.kind().equals("difficulty") && !"verified".equals(i.state())).toList();
        }
        View view(List<Suggestion> suggestions) {
            String minutes = first("minutes"), exam = first("exam"), goal = first("goal");
            List<String> next = new ArrayList<>();
            if (enabled) {
                if (!exam.isBlank()) {
                    long days = ChronoUnit.DAYS.between(LocalDate.now(ZONE), LocalDate.parse(exam));
                    next.add(days == 0 ? "今天考试，优先回看尚未订正的错题。" : "距考试还有 " + days + " 天，先复习未确认的难点。");
                }
                for (var item : difficulties().stream().limit(3).toList()) {
                    next.add(("review".equals(item.state()) ? "自测答错，换一道题再试：" : "上次标记的难点，先独立做题验证：") + item.text());
                }
                if (!goal.isBlank()) next.add("围绕「" + goal + "」安排下一次复习。");
                if (!minutes.isBlank()) next.add("按每天 " + minutes + " 分钟分配复习任务。");
                if (difficulties().isEmpty() && items.stream().anyMatch(i -> "verified".equals(i.state()))) {
                    next.add("上次自测已答对，隔几天换一道同类题验证。");
                }
            }
            return new View(enabled, revision, items, suggestions, next, minutes.isEmpty() ? null : Integer.valueOf(minutes),
                    exam.isBlank() ? null : exam, goal);
        }
    }

    private Snapshot read(Account user, long course) {
        List<Snapshot> found = db.query("""
                SELECT enabled, revision, items_json FROM campus_study_memory
                WHERE course_id=? AND student_user_id=?
                """, (rs,n) -> new Snapshot(rs.getBoolean(1), rs.getLong(2), decode(rs.getString(3))), course, user.userId());
        return found.isEmpty() ? Snapshot.OFF : found.get(0);
    }

    private List<Item> decode(String data) {
        try {
            var today = LocalDate.now(ZONE);
            return Arrays.stream(json.readValue(data, Item[].class))
                    .filter(i -> !i.kind().equals("exam") || !LocalDate.parse(i.text()).isBefore(today)).toList();
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("学习记忆读取失败");
        }
    }

    Snapshot active(Account user, long course, boolean optIn) {
        if (!tools || !optIn || !"student".equals(user.role())) return Snapshot.OFF;
        Snapshot state = read(user, course);
        return state.enabled() ? state : Snapshot.OFF;
    }

    // No personal text goes into the answer request or the QA record.
    String style(Account user, long course, boolean optIn, String question) {
        var state = active(user, course, optIn);
        List<String> instructions = new ArrayList<>();
        // Newest applicable choice wins separately for examples and level of detail.
        boolean example = false, detail = false;
        for (Item item : state.items()) {
            if (!item.kind().equals("preference")) continue;
            String pref = item.text();
            if (!example && pref.matches(".*(例|代码|编程|程序|实际).*")) {
                example = true;
                if (pref.matches(".*(不喜欢|少用|不想|不需要|不要|不用|避免|请勿|别).*(例|代码|编程|程序).*")) {
                    instructions.add("直接解释原理，省略示例");
                } else if (pref.matches(".*(代码|编程|程序).*")) {
                    instructions.add("优先解释资料中的代码示例");
                } else instructions.add("结合资料中的实例讲解");
            }
            if (!detail) {
                String instruction = AnswerPreference.detail(pref);
                if (instruction.isEmpty()) continue;
                instructions.add(instruction);
                detail = true;
            }
        }
        if (state.difficulties().stream().anyMatch(i -> related(question, i.text()))) {
            instructions.add("先说明关键概念，再指出容易混淆的条件");
        }
        return String.join("。", instructions);
    }

    static boolean related(String a, String b) {
        return Arrays.stream(b.split("[，、。！？；：\\s]|和|与|我|不会|分不清|不懂|不理解|搞不懂|的区别|有什么区别"))
                .anyMatch(word -> word.length() >= 2 && a.contains(word));
    }

    View action(Account user, long course, JsonNode body) {
        String op = required(body, "action");
        switch (op) {
            case "read" -> fields(body, "action");
            case "enable","pause","clear" -> fields(body,"action","revision");
            case "delete" -> fields(body,"action","revision","id");
            case "extract" -> fields(body,"action","revision","questionId");
            case "confirmPreference" -> fields(body,"action","revision","text");
            case "save" -> fields(body,"action","revision","kind","text","id","questionId");
            case "quiz" -> fields(body,"action","revision","topic","correct","chapterId","chunkId","prompt");
            default -> throw invalid();
        }
        Snapshot old = read(user, course);
        if ("read".equals(op)) return old.view(List.of());
        JsonNode version = body.path("revision");
        if (!version.isIntegralNumber() || !version.canConvertToLong()) throw invalid();
        if (version.longValue() != old.revision()) throw stale();
        boolean enabled = old.enabled();
        List<Item> items = new ArrayList<>(old.items());
        if (!enabled && Set.of("extract","save","quiz","confirmPreference").contains(op)) throw new RagException(409, "请先开启课程记忆");
        switch (op) {
            case "enable" -> enabled = true;
            case "pause" -> enabled = false;
            case "clear" -> items.clear();
            case "delete" -> {
                String id = required(body, "id");
                if (!items.removeIf(i -> id.equals(i.id()))) throw missing();
            }
            case "extract" -> {
                var from = history.detail(user, course, required(body, "questionId"), false).summary();
                var suggestions = extractor.propose(from.question(), from.questionId(),
                        from.createdAt().atZone(ZONE).toLocalDate(), LocalDate.now(ZONE)).stream()
                        .filter(s -> items.stream().noneMatch(i -> i.kind().equals(s.kind()) && MemorySuggestions.equivalent(i.text(), s.text()))).toList();
                if (read(user, course).revision() != old.revision()) throw stale();
                return old.view(suggestions);
            }
            case "confirmPreference" -> {
                String text = required(body,"text");
                if (!AnswerPreference.standalone(text)) throw invalid();
                if (AnswerPreference.known(items, text)) return old.view(List.of());
                items.add(0, new Item(UUID.randomUUID().toString(), "preference", text, "对话", "active",
                        null, System.currentTimeMillis(), null, null));
            }
            case "save" -> save(user, course, body, items);
            case "quiz" -> quiz(course, body, items);
        }
        if (items.size() > 60) throw new RagException(400,"本课记忆已满 60 条，请先删除不再需要的内容");
        Snapshot next = new Snapshot(enabled, old.revision() + 1, List.copyOf(items));
        write(user, course, next);
        return next.view(List.of());
    }

    private void save(Account user, long course, JsonNode body, List<Item> items) {
        String kind = required(body,"kind"), text = required(body,"text");
        if (!KINDS.contains(kind) || text.length() > 120 || text.codePoints().anyMatch(Character::isISOControl)) throw invalid();
        if ("goal".equals(kind) && text.length() > 100) throw new RagException(400, "目标不能超过 100 字");
        if ("minutes".equals(kind) && (!text.matches("[1-9][0-9]{1,2}") || Integer.parseInt(text) > 240))
            throw new RagException(400,"每日复习时长应为 10～240 分钟");
        if ("exam".equals(kind)) {
            try {
                if (!text.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || LocalDate.parse(text).isBefore(LocalDate.now(ZONE)))
                    throw invalid();
            } catch (java.time.DateTimeException ex) { throw invalid(); }
        }
        String questionId = body.has("questionId") ? required(body,"questionId") : null;
        if (questionId != null) history.detail(user, course, questionId, false);
        String id = body.has("id") ? required(body,"id") : UUID.randomUUID().toString();
        if (body.has("id") && !items.removeIf(i -> i.id().equals(id))) throw missing();
        items.removeIf(i -> kind.equals(i.kind()) && (SINGLE.contains(kind) || text.equals(i.text())));
        items.add(0, new Item(id, kind, text, questionId == null ? "手动" : "对话", "active",
                questionId, System.currentTimeMillis(), null, null));
    }

    // Private self-reports are not practice grades. Only replace the same self-test topic.
    private void quiz(long course, JsonNode body, List<Item> items) {
        String topic = required(body, "topic");
        if (topic.length() > 120 || !body.path("correct").isBoolean()) throw invalid();
        Long chapter = body.hasNonNull("chapterId") ? body.path("chapterId").longValue() : null;
        if (chapter != null && (!body.path("chapterId").isIntegralNumber() || !body.path("chapterId").canConvertToLong()
                || db.queryForObject("SELECT COUNT(*) FROM campus_course_chapter WHERE course_id=? AND id=?",
                Long.class, course, chapter) != 1L)) throw invalid();
        // Same generated exercise in course-wide and chapter views must have the same key.
        // Do not merge two long questions just because the truncated display labels match.
        String key = null;
        if (body.has("chunkId") || body.has("prompt")) {
            String chunk = QaTypes.uuid(required(body, "chunkId"), "chunkId");
            String prompt = required(body, "prompt");
            if (prompt.length() > 2000) throw invalid();
            var source = materials.source(course, chunk)
                    .orElseThrow(() -> new RagException(404, "原题资料已变更，请重新生成自测"));
            var material = materials.material(course, source.materialId());
            if (!material.published() || source.version() != material.version())
                throw new RagException(404, "原题资料已变更，请重新生成自测");
            chapter = material.chapterId();
            key = quizKey(chunk, prompt);
        }
        var previous = Optional.<Item>empty();
        for (Item row : items) {
            if (!"自测".equals(row.source())) continue;
            if (key != null ? key.equals(row.quizKey()) :
                    row.quizKey() == null && topic.equals(row.text()) && Objects.equals(row.chapterId(), chapter)) {
                previous = Optional.of(row);
                break;
            }
        }
        previous.ifPresent(items::remove);
        String id = previous.map(Item::id).orElseGet(() -> UUID.randomUUID().toString());
        items.add(0, new Item(id,"difficulty",topic,"自测",body.path("correct").booleanValue() ? "verified" : "review",
                null, System.currentTimeMillis(), chapter, key));
    }

    static String quizKey(String chunk, String prompt) {
        return UUID.nameUUIDFromBytes((chunk + ":" + prompt).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    private void write(Account user, long course, Snapshot next) {
        try {
            var items = json.writeValueAsString(next.items());
            if (next.revision() == 1) {
                db.update("""
                        INSERT INTO campus_study_memory(course_id,student_user_id,revision,enabled,items_json)
                        VALUES(?,?,1,?,?)
                        """, course, user.userId(), next.enabled(), items);
            } else if (db.update("""
                    UPDATE campus_study_memory SET revision=?, enabled=?, items_json=?
                    WHERE course_id=? AND student_user_id=? AND revision=?
                    """, next.revision(), next.enabled(), items, course, user.userId(), next.revision()-1) != 1) {
                throw stale();
            }
        } catch (DuplicateKeyException e) {
            throw stale();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("学习记忆保存失败");
        }
    }

    private static void fields(JsonNode body, String... allowed) {
        var names = Set.of(allowed);
        body.fieldNames().forEachRemaining(key -> { if (!names.contains(key)) throw invalid(); });
    }
    private static String required(JsonNode body, String field) {
        String value = body.path(field).textValue();
        if (value == null || value.isBlank()) throw invalid();
        return value.strip();
    }
    private static RagException missing() { return new RagException(404, "未找到本课记忆"); }
    private static RagException stale() { return new RagException(409, "学习记忆已更新，请刷新后再操作"); }
    private static RagException invalid() { return new RagException(400, "请检查记忆类型、内容和日期"); }
}
