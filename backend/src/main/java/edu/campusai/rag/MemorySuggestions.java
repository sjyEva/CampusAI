package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.regex.Pattern;

/** Extract candidates only from this student's own question. The model selects
 * exact spans, never supplies a date, an assessment or arbitrary stored text. */
@Component
class MemorySuggestions {
    record Suggestion(String kind, String text, String questionId) {}
    private static final Pattern TIME = Pattern.compile("每天(?:只能|能|可以|大概|有|可|花|用|复习|学习|安排|投入|约|留出|抽出|\\s)*([0-9]{1,3}|[一二两三四半])\\s*(小时|分钟)");
    private static final Pattern DATE = Pattern.compile("(\\d{4})[-年/](\\d{1,2})[-月/](\\d{1,2})|((?:下|本|这)(?:周|星期))([一二三四五六日天])|明天|后天");
    private static final Pattern PRIVATE = Pattern.compile("密码|密钥|验证码|学号|电话|邮箱|住址|身份证|不记住|不要记|别记|不要保存|@|\\d{9,}|(?i)token|sk-|https?://");
    private static final Pattern STRUGGLE = Pattern.compile("不懂|不明白|不理解|没[有]?懂|没[有]?理解|搞不清|搞混|混淆|不会|弄不清|学不会|分不清|分不出|难以理解|弄不懂|总是错|总错|搞不懂|总是忘|老是忘|没[有]?掌握");
    private static final Pattern PREFERENCE = Pattern.compile("喜欢|偏好|习惯|尽量|(?:不用|别|不要|不需要).*(?:代码|例子|举例)|希望.*(讲|举例|代码|示例)|以后.*(用|讲|例|先|解释)|请.*用.*(代码|例子|图表)");
    private static final Pattern TARGET = Pattern.compile("目标|备考|打算|计划|准备.{0,10}(复习|考试|期末|考研)|想(?:学会|掌握|复习|练习)");
    private static final String INSTRUCTION = """
            从学生本人本次发言提取确切的学习难点 difficulty、学习偏好 preference、学习目标 goal。
            忽略闲聊、个人隐私、他人情况、已解决的困难和纯知识提问。只能逐字摘录原文的连续短语，不改写。
            输出 {"items":[{"kind":"difficulty","quote":"分不清边界值和等价类"}]}，无候选返回 {"items":[]}。
            """;
    private final StudyModel model;
    MemorySuggestions(StudyModel model) { this.model = model; }

    List<Suggestion> propose(String question, String id, LocalDate asked, LocalDate today) {
        if (PRIVATE.matcher(question).find()) return List.of();
        Map<String, String> candidates = new LinkedHashMap<>();
        for (String clause : question.split("[，,。；;！？!?\\n]")) {
            String part = clause.strip();
            if (part.isBlank() || part.length() > 120 || part.matches(".*(同学说|他说|她说|已经掌握|已经懂了|之前不懂).*")) continue;
            if (STRUGGLE.matcher(part).find()) candidates.putIfAbsent("difficulty", part);
            if (PREFERENCE.matcher(part).find()) candidates.putIfAbsent("preference", part);
            if (TARGET.matcher(part).find()) candidates.putIfAbsent("goal", part);
            var time = TIME.matcher(part);
            if (time.find()) {
                int value = switch (time.group(1)) {
                    case "一", "半" -> 1;
                    case "两", "二" -> 2;
                    case "三" -> 3;
                    case "四" -> 4;
                    default -> Integer.parseInt(time.group(1));
                };
                if (time.group(2).equals("小时")) value *= time.group(1).equals("半") ? 30 : 60;
                if (value >= 10 && value <= 240) candidates.put("minutes", Integer.toString(value));
            }
            var date = DATE.matcher(part);
            if (part.contains("考") && date.find()) {
                try {
                    LocalDate when;
                    if (date.group(1) != null) {
                        when = LocalDate.of(Integer.parseInt(date.group(1)), Integer.parseInt(date.group(2)), Integer.parseInt(date.group(3)));
                    } else if (date.group(4) != null) {
                        int day = Math.min(7, "一二三四五六日天".indexOf(date.group(5)) + 1);
                        when = asked.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                                .plusDays(day - 1 + (date.group(4).startsWith("下") ? 7 : 0));
                    } else when = asked.plusDays(date.group().equals("明天") ? 1 : 2);
                    if (!when.isBefore(today)) candidates.put("exam", when.toString());
                } catch (java.time.DateTimeException ignored) { /* Invalid calendar date. */ }
            }
        }
        if (model.configured()) {
            JsonNode items = model.complete(INSTRUCTION, Map.of("question", question), 320).path("items");
            if (items.isArray() && items.size() <= 5) for (var item : items) {
                String kind = item.path("kind").asText("");
                String quote = item.path("quote").asText("").strip();
                if (Set.of("preference", "goal", "difficulty").contains(kind)
                        && quote.length() >= 3 && quote.length() <= 120 && question.contains(quote)
                        && !quote.matches("(?s).*([\\p{Cntrl}]|已经掌握|已经懂了|同学说).*")) {
                    candidates.putIfAbsent(kind, quote);
                }
            }
        }
        if (candidates.getOrDefault("goal", "").length() > 100) candidates.remove("goal");
        return candidates.entrySet().stream().map(e -> new Suggestion(e.getKey(), e.getValue(), id)).toList();
    }
}
