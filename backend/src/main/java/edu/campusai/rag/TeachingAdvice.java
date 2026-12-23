package edu.campusai.rag;

import edu.campusai.rag.TeachingTopics.Group;
import org.springframework.stereotype.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
final class TeachingAdvice {
    private static final Map<String, String> METHODS = Map.of(
            "contrast", "并排给出两个容易混淆的例子，让学生指出决定答案的条件，再换一个反例验证。",
            "demo", "先示范一个完整步骤，再隐去关键一步，让学生独立补全并说明理由。",
            "recall", "让学生先用一句话解释核心概念，再举一个不符合定义的反例，最后用一道判断题复核。",
            "transfer", "用一个新情境改写例题，让学生先独立作答，再对照讲义解释选择。");
    private static final String PROMPT = """
            你是助教。为每个匿名主题从 allowed 中选一个下周课堂活动，保持输入顺序。
            contrast 是正反例对比，demo 是步骤示范，recall 是概念复述，transfer 是迁移练习。
            对反馈较差的主题优先换一种解释。只输出 {"methods":["方法代码",...]}，不写建议正文。
            """;
    private final StudyModel model;
    TeachingAdvice(StudyModel model) { this.model = model; }

    record Result(boolean assisted, List<String> actions) {}
    // Deliberately exclude labels, questions, material data, identifiers and free-form text from provider input.
    private record Signal(String intent, boolean missing, boolean changed, boolean negative,
                          boolean hasCandidate, List<String> allowed) {}
    private static Signal signal(Group group) {
        List<String> allowed = switch (group.intent()) {
            case "辨析" -> List.of("contrast", "transfer");
            case "方法" -> List.of("demo", "transfer");
            default -> List.of("recall", "contrast", "demo");
        };
        return new Signal(group.intent(), group.missing() > 0, group.changed() > 0, group.negative() > 0,
                group.candidate() != null, allowed);
    }

    Result choose(List<Group> groups, Runnable recheck) {
        var signals = groups.stream().map(TeachingAdvice::signal).toList();
        var fallback = new Result(false, signals.stream().map(s -> METHODS.get(s.allowed().get(0))).toList());
        if (signals.isEmpty() || !model.configured()) return fallback;
        recheck.run();
        var output = model.complete(PROMPT, signals, 300, 6);
        if (output == null || output.size() != 1) return fallback;
        var methods = output.path("methods");
        if (!methods.isArray() || methods.size() != groups.size()) return fallback;
        var actions = new ArrayList<String>();
        for (int i = 0; i < methods.size(); i++) {
            var choice = methods.get(i);
            if (!choice.isTextual() || !signals.get(i).allowed().contains(choice.textValue())) return fallback;
            actions.add(METHODS.get(choice.textValue()));
        }
        return new Result(true, actions);
    }
}
