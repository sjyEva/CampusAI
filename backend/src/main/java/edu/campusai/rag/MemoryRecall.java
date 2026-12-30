package edu.campusai.rag;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Private reads and standalone answer preferences stay out of course retrieval and shared history. */
final class MemoryRecall {
    private MemoryRecall() {}

    private static final Pattern OTHER_SOURCE = Pattern.compile(
            "课件|讲义|大纲|文档|教材|资料|通知|教务|学校|官方|考试安排表|老师|同学|别人|其他人|他[的们]|她[的们]|(?i)pdf|ppt");
    private static final Pattern WHEN = Pattern.compile(
            "什么时候|什么时间|哪天|哪一天|何时|几号|几日|几月|哪日|周几|星期几|多少天|几天|多久|还剩|倒计时|日期是|时间是|哪一[天日]|礼拜几");
    private static final Pattern ASKS = Pattern.compile(
            "吗|呢|[？?]|多少|多久|几分钟|几小时|多长|什么|哪些|哪几个|怎样|怎么|还记得|告诉我|帮我查|回顾|总结|查看|列出|说说|提醒我|记住了|记了");
    private static final Pattern NEW_INFO = Pattern.compile(
            "(?:明天|后天|[下本这]周[一二三四五六日天]|[0-9一二三四五六七八九十]+[月号日]|\\d{1,2}[-/]\\d{1,2})|(?:\\d+|[一二两三四半])(?:个?小时|分钟)");
    private static final Pattern EXAM = Pattern.compile("考试|期末|期中|开考|要考|何时考|哪天考|什么时候考|几号考|几月.+考|周几考|星期几考");
    private static final Pattern OVERVIEW = Pattern.compile(
            "(?:记住|记得|记下|记录|保存).{0,10}(?:哪些|什么|多少)|(?:学习|我的|课程|本课)记忆(?:里|中|有|是|$|[？?])|(?:总结|回顾|列出|看看|查看|说说).{0,6}我的(?:学习情况|复习情况|记忆|学习记录)");
    private static final Pattern SCHEDULE = Pattern.compile(
            "我.{0,12}(?:怎么复习|先复习什么|先学什么|复习什么|安排复习|从哪里开始复习)|(?:根据|结合|基于).{0,8}(?:记忆|难点|学习情况).{0,8}(?:复习|建议|计划)");

    static boolean isLookup(String input) {
        return AnswerPreference.standalone(input) || !fields(input).isEmpty();
    }

    private static List<String> fields(String input) {
        String q = input.replaceAll("\\s+", "");
        if (q.length() > 140 || OTHER_SOURCE.matcher(q).find() || NEW_INFO.matcher(q).find()) return List.of();
        if (OVERVIEW.matcher(q).find() && !q.contains("考试") && !q.contains("期末")) return List.of("summary");
        List<String> keys = new ArrayList<>();
        // A saved date answers time UNTIL the exam, not the duration of the
        // exam, its registration window, or time needed to learn a topic.
        String end = "[了呢啊呀啦嘛吗吧?？。！!]*";
        if ((EXAM.matcher(q).find() || q.matches(".*考" + end))
                && !q.matches(".*(?:[他她]还|报名|成绩|查分|答题|交卷|结束|考完|考场|考试时长|考试用时).*")) {
            String span = "(?:多[长少]的?时间|多久|(?:几|多少)(?:天|周|个月))";
            String exam = "(?:(?:期中|期末)?(?:开考|考试|考)|期中|期末)";
            boolean countdown = q.matches(".*" + span + "(?:之后|以后|后|我|才|就|能|可以|会|要|到|开始|参加|准备){0,5}"
                            + exam + "(?:开始)?" + end)
                    || q.matches(".*" + exam + "(?:日期?|开始|之前|前)?(?:还(?:有|剩下?|差|要等|需等|要过|得等)|剩下?|倒数)" + span + ".*")
                    || q.matches(".*" + exam + "还(?:要|需|得)" + span + "(?:才|能|就|才能)?(?:开始|开考)" + end)
                    || q.matches(".*(?:距|距离|离|到)" + exam + "(?:日|开始)?(?:有|差|还要|还需|还得)?" + span + end);
            boolean calendar = WHEN.matcher(q).find() && !q.matches(".*(?:还剩|多长|多久|几天|多少天|多少时间|持续|几小时|几分钟).*");
            if (countdown || calendar || q.matches(".*(?:我的|记得|告诉我|查看|提醒我).{0,10}(?:考试|期末)(?:日期|时间|日子)(?:吗|呢)?[?？。]*")
                    || q.matches("(?:我的|本课|这门课)?(?:考试|期末考试)(?:日期|时间)[?？。]*")) keys.add("exam");
        }
        boolean ask = ASKS.matcher(q).find();
        if (ask && q.matches(".*(?:每天|每日|一天|复习时长|学习时长).*")
                && q.matches(".*(?:多久|多长|多少|几分钟|几小时|时长|时间|记得).*")) keys.add("minutes");
        if (ask && q.matches(".*(?:我的|我设置的|我之前的|我定的|我记录的|记得我).{0,8}目标.*")) keys.add("goal");
        // A question mark in a later clause does not make “我喜欢…” a memory lookup.
        if (ask && (q.matches(".*(?:我的.{0,5}(?:偏好|习惯)|我希望你怎么讲).*")
                || q.matches(".*我(?:喜欢|偏好)(?:什么|哪种|怎样|哪些|哪一类|怎么)[^，,。；;？?]*[?？]?")
                || q.matches("(?:你(?:还记得|知道))?我(?:喜欢|偏好)[^，,。；;？?]*(?:吗|呢|么)[?？]?"))) keys.add("preference");
        if (ask && q.matches(".*(?:我的.{0,6}(?:难点|薄弱|弱点|易错)|我.{0,10}(?:哪些|什么|哪几个).{0,8}(?:不会|不懂|没掌握|难点|薄弱|不理解|分不清)|我.{0,6}(?:分不清|不懂|不会|容易错)(?:什么|哪些)).*"))
            keys.add("difficulty");
        if (SCHEDULE.matcher(q).find()) keys.add("plan");
        return keys;
    }

    static Optional<QaTypes.AskResult> answer(String question, StudyMemory.Snapshot memory, LocalDate today) {
        if (!memory.enabled()) return Optional.empty();
        if (AnswerPreference.standalone(question)) return Optional.of(AnswerPreference.proposal(memory, question));
        var query = fields(question);
        if (query.isEmpty()) return Optional.empty();
        var lines = new ArrayList<String>();
        boolean summary = query.contains("summary");
        boolean plan = query.contains("plan");
        for (String key : List.of("exam", "minutes", "goal", "difficulty", "preference")) {
            if (!summary && !plan && !query.contains(key)) continue;
            String value = memory.first(key);
            if (key.equals("difficulty") || key.equals("preference")) {
                value = memory.items().stream().filter(i -> i.kind().equals(key) && !"verified".equals(i.state()))
                        .map(StudyMemory.Item::text).distinct().limit(3).collect(Collectors.joining("、"));
            }
            if (key.equals("exam") && !value.isBlank() && LocalDate.parse(value).isBefore(today)) value = "";
            if (value.isBlank()) {
                if (query.contains(key)) lines.add("本课还没有已确认的" + label(key) + "，可以在「记忆」中添加。");
                continue;
            }
            if (key.equals("exam")) {
                LocalDate exam = LocalDate.parse(value);
                long days = ChronoUnit.DAYS.between(today, exam);
                String weekday = "一二三四五六日".substring(exam.getDayOfWeek().getValue()-1, exam.getDayOfWeek().getValue());
                lines.add("你记录的考试日期是 " + exam + "（周" + weekday + "），"
                        + (days == 0 ? "今天考试。" : days == 1 ? "明天考试，还剩 1 天。" : "距考试还有 " + days + " 天。"));
            } else if (key.equals("minutes")) {
                lines.add("你每天安排了 " + value + " 分钟复习。");
            } else {
                lines.add(label(key) + "：" + value);
            }
        }
        if (lines.isEmpty()) lines.add("本课还没有可用的学习记忆。可以在「记忆」中添加目标、难点或考试日期。");
        if (plan) {
            if (!memory.difficulties().isEmpty()) lines.add("建议先复习「" + memory.difficulties().get(0).text() + "」，再做一道自测检验。");
            lines.add("打开「智能复习 → 计划」可按天安排任务。");
        }
        var result = new RagTypes.Answer("personal_memory", String.join("\n", lines), List.of(), List.of(), null);
        return Optional.of(new QaTypes.AskResult(result, null));
    }

    private static String label(String key) {
        return switch (key) {
            case "exam" -> "考试日期";
            case "minutes" -> "每日复习时长";
            case "goal" -> "学习目标";
            case "difficulty" -> "学习难点";
            case "preference" -> "讲解偏好";
            default -> throw new IllegalArgumentException(key);
        };
    }
}
