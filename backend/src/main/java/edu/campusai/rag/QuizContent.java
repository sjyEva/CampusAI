package edu.campusai.rag;

import java.text.Normalizer;
import java.util.Set;
import java.util.regex.Pattern;

/** Select learning content before sending any candidates to the model or building offline choices. */
final class QuizContent {
    private QuizContent() {}

    private static final Pattern SPACE = Pattern.compile("(?U)\\s+");
    private static final Pattern ADMIN = Pattern.compile(
            "任课|授课|主讲|老师|讲师|助教|教授[:：]|课程组|教学团队|开课单位|教研室|学院|大学[:：]|"
            + "教学安排|教学大纲|课程(?:编号|代码|简介|介绍|性质|安排|目标|目的|任务|成绩|实践)|课程名称[:：是为]|"
            + "本课程|本门课|这门课|课程从|课程设计项目|毕业要求|专业核心课|适用专业|先修课|"
            + "学分|课时|学时|上课|下课|课表|授课地点|教学楼|开学|选课时间|"
            + "考核|考试(?:时间|地点|资格|安排|形式|范围)|期中|期末|签到|考勤|平时分|总评|"
            + "(?:平时|最终|实验|作业|卷面|考试)成绩|作业(?:提交|截止|占比)|"
            + "教材|出版社|教科书|参考书|主编|版权所有|联系方式|联系电话|邮箱|微信|办公室|答疑时间|"
            + "https?://|www\\.|@|\\d{8,}|(?:19|20)\\d{2}[年./-]\\d{1,2}[月./-]\\d{1,2}|"
            + "instructor|lecturer|professor|teachingassistant|officehours|coursegrade|examschedule|syllabus",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern BULLET = Pattern.compile(
            "^\\h*(?:[①-⑳•▪◆★*‧-]|[（(]?\\d{1,2}[）)、.]|[一二三四五六七八九十]+、)?\\h*"
            + "(?:一个|一种|通常)?");
    // Prefer the complete subject of a definition or procedure over individual tokenizer fragments.
    private static final Pattern FACT = Pattern.compile(
            "^([\\p{L}\\p{N}+#./_ -]{2,24}?)\\h*"
            + "(?:(?:通常|主要|一般|本质上就?|常|可以|应当|能够|必须|需要|可|应|能|既|就)\\h*)?"
            + "(?:是(?!否)|指的是|定义为|指\\h*[一在]|用于|用来|通过|包括|包含|分为|由|描述(?!中|语言)|"
            + "表示|反映|称为|具有|采用|负责|检查|验证(?!型)|确保|保证|选取|选择|"
            + "根据|写明|记录|说明(?!的)|衡量|计算(?!机)|区分|提供|将|把|允许|支持|"
            + "(?i:\\b(?:is|are|means|refers to|uses|consists of|defines|represents)\\b))");
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}+#./_ -]{2,24}");
    private static final Pattern CORE = Pattern.compile("^(?:是|指的是|定义为|用于|用来|通过|分为|由|把|应写|选取|通常|主要|描述)");
    private static final Pattern FRAGMENT = Pattern.compile(
            "^(?:该|这个|这些|它|这种|上述|本章|本节|下面|以下|其中|例如|比如|因此|如果|假设|当|如何|"
            + "可以|需要|为了|能够|通过|根据|使用|每个|每一|所有的|不能|应该|进行|然后|注意|要求|第\\d+[章节]|"
            + "从|在|能否|不是|介绍|描述|用它|同时|即|也称|大部分|\\d+[个种])"
            + "|(?:的|和|以及|与|或|及|对|在|将|把|了|有|为|是|通常|主要|应当|必须|大学|如何|被|总|就|角度|向用户)$");
    private static final Set<String> GENERIC = Set.of(
            "内容", "形式", "方式", "方面", "课程", "学生", "教师", "学习", "基本", "实际", "其他", "不同",
            "一种", "一个", "相关", "一定", "方法", "情况", "问题", "结果", "条件", "目标", "知识点",
            "名字", "故事", "用户", "系统", "选项内容", "列表", "几个", "具体", "过程", "可见",
            "通常", "一般", "主要", "用于", "包括", "描述", "表示", "检查", "选择", "记录", "应用", "说明",
            "正确", "错误", "以上都对", "以上都不对", "答案", "选项", "示例", "the", "this", "these", "that");

    static String subject(String sentence) {
        if (sentence.length() < 12 || sentence.length() > 180 || sentence.contains("____")
                || sentence.endsWith("？") || sentence.endsWith("?") || administrative(sentence)) return "";
        var match = FACT.matcher(BULLET.matcher(sentence).replaceFirst(""));
        if (!match.find()) return "";
        String subject = match.group(1).strip();
        if (subject.startsWith("同") && sentence.contains("是等价的")) return "";
        if (subject.length() > 10 && subject.matches(".*\\p{IsHan}.*")) return "";
        return validTerm(subject) && sentence.length() - subject.length() >= 8 ? subject : "";
    }

    static boolean validTerm(String term) {
        return WORD.matcher(term).matches() && term.codePoints().anyMatch(Character::isLetter)
                && !GENERIC.contains(term.toLowerCase(java.util.Locale.ROOT))
                && !FRAGMENT.matcher(term).find() && !administrative(term);
    }

    static int rank(String term, String quote) {
        String predicate = quote.substring(quote.indexOf(term) + term.length()).strip();
        int rank = CORE.matcher(predicate).find() ? 0 : 1;
        if (term.length() > 8) rank += 2;
        if (quote.length() > 80) rank += 2;
        return rank;
    }

    private static boolean administrative(String text) {
        String compact = SPACE.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC)).replaceAll("");
        return ADMIN.matcher(compact).find();
    }
}
