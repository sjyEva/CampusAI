package edu.campusai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.regex.Pattern;

/** Only students' own statements can become suggestions. The model can choose
 * concise excerpts, never supply dates or overwrite confirmed memories. */
@Component
class MemorySuggestions {
    record Suggestion(String kind, String text, String questionId) {}

    private static final Pattern PRIVATE = Pattern.compile(
            "密码|密钥|验证码|学号|手机|电话|邮箱|住址|身份证|姓名|家庭地址|不记住|不要记|别记|不用记|不要保存|别保存|不保存|@|\\d{9,}|(?i)token|sk-|https?://|api[_ -]?key");
    private static final Pattern INDIRECT = Pattern.compile(
            "同学|室友|朋友|同桌|(?<!其)他|她|别人|老师说|假如|假设|如果|比如说|举个例子|据说|可能|不确定|「|“|\"");
    private static final Pattern QUESTION = Pattern.compile(
            "[?？]|[吗呢么]$|请问|能不能|会不会|可不可以|要不要|是不是|是否|还记得|你知道|什么时候|几号|哪天|多久|多少|为什么|如何|怎么");
    private static final Pattern RESOLVED = Pattern.compile(
            "之前|以前|过去|曾经|原来|已经(?:懂|明白|理解|掌握|会|学会|解决|弄清)|不再|再也不会|不会忘记|不会忘了|现在(?:懂了|会了|明白了)|取消考试|考完了|不考试|考试取消");
    private static final Pattern TIME = Pattern.compile(
            "(?:每天|每日|每晚|一天)(?:我|只|能|最多|可以|大概|有|可|花|用|复习|学习|学|安排|投入|约|留出|抽出|挤出|\\s){0,12}"
            + "(\\d{1,3}|[一二两三四五六七八九]?十[一二三四五六七八九]?|[一二两三四半])\\s*个?(半?小时半?|分钟)");
    private static final Pattern DATE = Pattern.compile(
            "(?:(\\d{4})[-年/])?(\\d{1,2})[-月/](\\d{1,2})[日号]?|((?:下|本|这)(?:周|星期))([一二三四五六日天])|明天|后天|今天");
    private static final Pattern BEFORE_DATE = Pattern.compile("(?:考试|期末|期中|开考)(?:日期|时间)?(?:[：:]|是|定|于|安排|改|到|在|为|\\s){0,6}$");
    private static final Pattern AFTER_DATE = Pattern.compile(
            "^\\s*(?:就|要|是|有|有一场|进行|参加|正式|开始|我们|这门课){0,4}(?:期中|期末)?(?:考试|开考|笔试|考(?!勤|虑|核|察|研|试|点|纲|题))(?!大纲|范围|题型|试题)");
    private static final Pattern STRUGGLE = Pattern.compile(
            "不懂|不(?:太)?(?:明白|理解|清楚)|没(?:有)?(?:搞|弄|学|看|听)?(?:明白|懂|理解|掌握|学会|学好)|搞不清|搞混|弄混|混淆|学不会|不会(?:区分|判断|写|画|做|用|分析|解|设计|计算|算|读|推导)|弄不清"
            + "|分不清|分不出|区分不开|难以理解|弄不懂|搞不懂|看不懂|听不懂|不太会|不(?:太)?熟悉|不太熟|不擅长|薄弱|卡在|卡住|卡壳"
            + "|总是?(?:做错|错|忘)|老是(?:错|忘)|容易(?:错|忘)|记不住|理不清|搞不明白|没思路|跟不上|想不通");
    private static final Pattern STYLE = Pattern.compile(
            "讲解|讲得|举例|例子|示例|实例|案例|代码|编程|程序|图示|图表|画图|图解|表格|对比|比较|分步|步骤|逐步|详细|简洁|简短|结论|实验|类比|推导|通俗");
    private static final Pattern PREFERENCE = Pattern.compile("喜欢|偏好|习惯|尽量|不用|少用|避免|别|不要|不需要|希望|以后|更容易|更好理解|请.*用");
    private static final Pattern TARGET = Pattern.compile("目标(?:是|为|[:：])|备考|打算|计划|准备|想(?:要)?(?:学会|掌握|复习|练习|弄懂|搞懂|理解|提高|学好|能独立)");
    private static final Pattern STUDY = Pattern.compile("学会|掌握|复习|练习|弄懂|搞懂|理解|提高|学好|独立|通过|及格|考到|考过|考研|备考|期末|\\d+分");
    private static final String INSTRUCTION = """
            从学生本人发言提取今后复习有用的学习难点 difficulty、讲解偏好 preference、课程目标 goal。
            每条摘录一个可单独读懂的最短连续原文片段，保留知识点、学习状态和否定词，不改写，不补全指代。
            忽略一次性请求、纯知识提问、举例假设、第三者信息、已解决的困难、重复内容和考试日期或时长。
            输出 {"items":[{"kind":"difficulty","quote":"分不清边界值和等价类"}]}，最多五条，无候选返回 {"items":[]}。
            """;
    private final StudyModel model;
    MemorySuggestions(StudyModel model) { this.model = model; }

    List<Suggestion> propose(String question, String id, LocalDate asked, LocalDate today) {
        if (PRIVATE.matcher(question).find()) return List.of();
        if (AnswerPreference.standalone(question)) return List.of(new Suggestion("preference", question.strip(), id));
        Map<String, String> schedule = new LinkedHashMap<>();
        List<String> statements = new ArrayList<>();
        for (String sentence : question.split("[。；;！!\\n]|(?<=[?？])")) {
            if (INDIRECT.matcher(sentence).find()) continue;
            for (String clause : sentence.split("[，,]")) {
                String part = clause.strip().replaceFirst("^(?:请|帮我)?(?:记住|记一下|记下)[：:]?\\s*", "")
                        .replaceFirst("(?:该)?怎么办[？?]?$", "").strip();
                if (part.isEmpty() || QUESTION.matcher(part).find() || RESOLVED.matcher(part).find()
                        || part.codePoints().anyMatch(Character::isISOControl)) continue;
                readSchedule(part, asked, today, schedule);
                if (AnswerPreference.standalone(part) || STRUGGLE.matcher(part).find() || STYLE.matcher(part).find() || TARGET.matcher(part).find()
                        || part.contains("我")) statements.add(part);
            }
        }
        List<Suggestion> result = new ArrayList<>();
        schedule.forEach((kind, text) -> result.add(new Suggestion(kind, text, id)));
        List<JsonNode> quotes = new ArrayList<>();
        if (!statements.isEmpty() && !statements.stream().allMatch(AnswerPreference::standalone) && model.configured()) {
            JsonNode items = model.complete(INSTRUCTION, Map.of("question", String.join("，", statements)), 320).path("items");
            if (items.isArray() && items.size() <= 5) items.forEach(quotes::add);
        }
        for (String part : statements) {
            for (String kind : List.of("difficulty", "preference", "goal")) {
                if (kind.equals("preference") && AnswerPreference.oneOff(part)) continue;
                String text = quotes.stream().filter(q -> kind.equals(q.path("kind").asText()))
                        .map(q -> q.path("quote").asText("").strip())
                        .filter(q -> part.contains(q) && meaningful(kind, q, true) && preservesMeaning(part, q))
                        .findFirst().orElseGet(() -> meaningful(kind, part, false) ? part : "");
                if (text.isEmpty() || result.stream().anyMatch(s -> s.kind().equals(kind)
                        && (kind.equals("goal") || equivalent(s.text(), text)))) continue;
                result.add(new Suggestion(kind, text, id));
                if (result.size() == 5) return List.copyOf(result);
            }
        }
        return List.copyOf(result);
    }

    private static boolean meaningful(String kind, String text, boolean fromModel) {
        if (text.length() < 3 || text.length() > (kind.equals("goal") ? 100 : 120)) return false;
        return switch (kind) {
            case "difficulty" -> {
                String topic = STRUGGLE.matcher(text).replaceAll("")
                        .replaceAll("我|总是|一直|还是|有点|经常|现在|这个|那个|这里|那里|完全|一点|真的|感觉|还|也|了|很|不太|太|都|的|\\s", "");
                yield topic.length() >= 2 && (STRUGGLE.matcher(text).find()
                        || fromModel && text.matches(".*(吃力|绕晕|头疼|犯难|一头雾水|没把握).*"));
            }
            case "preference" -> AnswerPreference.standalone(text) || STYLE.matcher(text).find() && (PREFERENCE.matcher(text).find()
                    || fromModel && text.matches(".*(理解|适合|容易|看得懂|听得懂|记得住|才懂).*"));
            case "goal" -> (TARGET.matcher(text).find() || fromModel && text.matches(".*(?:希望|争取|想要|力争).*"))
                    && STUDY.matcher(text).find()
                    && !text.matches(".*(?:复习|学习|测试|项目|开发)计划.*")
                    && !text.matches(".*(制定|生成|安排|帮我|做个|不想|不要|不打算).*计划.*")
                    && !text.matches(".*(不想|不打算|不准备|没有计划).*");
            default -> false;
        };
    }

    private static boolean preservesMeaning(String part, String quote) {
        String prefix = part.substring(0, part.indexOf(quote));
        return !prefix.matches(".*(?:不|别|不要|避免|不用|少用|不想|没|不太|不怎么|不再|并非)$");
    }

    static boolean equivalent(String a, String b) {
        return key(a).equals(key(b));
    }

    private static String key(String text) {
        return text.replaceAll("[\\s，。！、,.!]+", "").replaceFirst("^(?:我|本人)(?:也|还是|还|一直|总是)?", "")
                .toLowerCase(Locale.ROOT);
    }

    private static void readSchedule(String part, LocalDate asked, LocalDate today, Map<String, String> result) {
        var time = TIME.matcher(part);
        if (time.find()) {
            String amount = time.group(1).replace("两", "二");
            String unit = time.group(2);
            int value = duration(amount, unit);
            if (value >= 10 && value <= 240) result.put("minutes", Integer.toString(value));
        }
        var date = DATE.matcher(part);
        if (!date.find()) return;
        // "今天复习考试大纲" names a study day, not an exam date.
        if (!BEFORE_DATE.matcher(part.substring(0, date.start())).find()
                && !AFTER_DATE.matcher(part.substring(date.end())).find()) return;
        try {
            LocalDate when;
            if (date.group(2) != null) {
                int year = date.group(1) == null ? asked.getYear() : Integer.parseInt(date.group(1));
                when = LocalDate.of(year, Integer.parseInt(date.group(2)), Integer.parseInt(date.group(3)));
                if (date.group(1) == null && when.isBefore(asked)) when = when.plusYears(1);
            } else if (date.group(4) != null) {
                int day = Math.min(7, "一二三四五六日天".indexOf(date.group(5)) + 1);
                when = asked.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                        .plusDays(day - 1 + (date.group(4).startsWith("下") ? 7 : 0));
            } else when = asked.plusDays(switch (date.group()) { case "明天" -> 1; case "后天" -> 2; default -> 0; });
            if (!when.isBefore(today) && !date.find()) result.put("exam", when.toString());
        } catch (DateTimeException ignored) { /* Ignore impossible calendar dates. */ }
    }

    private static int duration(String amount, String unit) {
        if (amount.equals("半")) return unit.equals("小时") ? 30 : 0;
        String digits = "零一二三四五六七八九";
        int number;
        if (amount.contains("十")) {
            int tens = amount.startsWith("十") ? 1 : digits.indexOf(amount.charAt(0));
            number = tens * 10 + (amount.endsWith("十") ? 0 : digits.indexOf(amount.charAt(amount.length() - 1)));
        } else number = digits.contains(amount) ? digits.indexOf(amount) : Integer.parseInt(amount);
        return unit.equals("分钟") ? number : number * 60 + (unit.contains("半") ? 30 : 0);
    }
}
