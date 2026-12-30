package edu.campusai.rag;

import java.util.List;
import java.util.regex.Pattern;

/** Only a complete preference statement can bypass course retrieval. A preference
 * clause in a longer question is still eligible for extraction afterwards. */
final class AnswerPreference {
    private AnswerPreference() {}

    private static final String BRIEF = "简单|简明|简洁|简短|精简|简要|短|简练|言简意赅|简明扼要|简单明了";
    private static final String STYLE = "(?:" + BRIEF + "|通俗易懂|通俗|浅显|直白|详细|具体|分步骤?|逐步)";
    private static final String REPLY = "(?:回答|回复|答复|答案|讲解|解释|解答|说明|说|讲)";
    private static final String REMEMBER = "(?:请|帮我)?记(?:住|下|一下)[，,：:]?";
    private static final String INTENT = "(?:我?(?:比较|更|一直|特别|还是|不太|不)?(?:喜欢|偏好|习惯|希望)"
            + "|(?:请你?|我希望你|我想让你|希望你)?(?:以后|今后|往后|之后|每次)[，,]?)";
    private static final String FORMAT = "(?:先(?:说|讲|给出?)结论|(?:直接|只)(?:说|讲|给出?)(?:重点|结论|答案)"
            + "|(?:多|少|不要|不用)?(?:举例(?:子)?|(?:用|看|给)?(?:代码)?(?:例子|示例|实例|案例))"
            + "|(?:用)?(?:表格|图表|图解|代码)(?:对比|比较|说明|讲解|解释)?)";
    private static final Pattern STATEMENT = Pattern.compile(
            "(?:" + REMEMBER + INTENT + "?|" + INTENT + ")"
            + "(?:你|的|给我|以后|今后|都|请|尽量|用|能|可以|要|更|先|每次){0,6}"
            + "(?:" + STYLE + "(?:一点|点|一些|些)?(?:的|地|来)?" + REPLY + "(?:方式|风格)?"
            + "|" + REPLY + "(?:的时候|我|时|得|要|尽量|可以|能|更|别太|不要太){0,3}" + STYLE + "(?:一点|点|一些|些)?"
            + "|" + FORMAT + "(?:来)?" + REPLY + "?)(?:我的问题)?[。！!.]*");
    private static final Pattern ONE_OFF = Pattern.compile("这次|这回|本次|这一次|这道题|这个问题|这题|仅限|暂时|一下就好");
    private static final Pattern LENGTH = Pattern.compile("(" + BRIEF + "|详细|具体|冗长|啰嗦|太长|太短)");
    private static final Pattern NEGATIVE = Pattern.compile("不(?:太)?(?:喜欢|希望|要|用|想)|别|避免|无需|不需要");

    static boolean standalone(String text) {
        return text.length() <= 120 && !text.codePoints().anyMatch(Character::isISOControl)
                && STATEMENT.matcher(text.replaceAll("[\\p{Zs}]+", "")).matches();
    }

    static boolean oneOff(String clause) {
        return ONE_OFF.matcher(clause).find();
    }

    static boolean known(List<StudyMemory.Item> items, String text) {
        return items.stream().anyMatch(i -> i.kind().equals("preference")
                && MemorySuggestions.equivalent(i.text(), text));
    }

    static QaTypes.AskResult proposal(StudyMemory.Snapshot memory, String text) {
        boolean saved = known(memory.items(), text);
        var answer = new RagTypes.Answer("personal_memory",
                saved ? "这条讲解偏好已经记住了。" : "要把这条讲解偏好用于以后的课程问答吗？",
                List.of(), List.of(), saved ? "preference_saved" : "preference_suggestion");
        return new QaTypes.AskResult(answer, null);
    }

    /** Map confirmed wording to fixed model instructions. Never send the private note. */
    static String detail(String preference) {
        for (String clause : preference.split("[，,。；;]")) {
            var length = LENGTH.matcher(clause);
            if (length.find()) {
                boolean brief = !length.group().matches("详细|具体|冗长|啰嗦|太长");
                boolean negative = NEGATIVE.matcher(clause.substring(0, length.start())).find();
                if (brief != negative) return "先用一两句简明的话给出重点，保留必要条件和依据，避免无关展开";
                return "分步骤解释，说明关键条件和依据";
            }
            if (clause.matches(".*(?:结论|重点|(?:直接|只)(?:给|说|讲)答案).*")) return "先给简明结论，再解释依据";
            if (clause.matches(".*(?:通俗|浅显|直白).*")) return "用通俗易懂的语言解释术语";
            if (clause.matches(".*(?:表格|比较(?!喜欢|偏好)|对比|区分).*")) return "按要点对比";
            if (clause.matches(".*(?:步骤|逐步|分步).*")) return "分步骤解释";
        }
        return "";
    }
}
