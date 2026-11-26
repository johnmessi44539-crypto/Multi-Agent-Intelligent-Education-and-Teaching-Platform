package com.echomind.education;

import com.fasterxml.jackson.annotation.JsonValue;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

@Component
public class EducationIntentRouter {
    private static final double TEMPLATE_THRESHOLD = 0.40;
    private static final double TEMPLATE_MARGIN = 0.14;
    private static final int NEGATION_WINDOW = 16;
    private static final Pattern QUOTED = Pattern.compile("“[^”]*”|「[^」]*」|\"[^\"\\r\\n]*\"");
    private static final Pattern CLAUSES = Pattern.compile("[,，.。!?！？;；\\r\\n]+");
    private static final Pattern NEGATION = Pattern.compile(
            "(?:(?:先)?(?:别|不(?:要|用|需要|想|必)?)"
                    + "(?:\\s*(?:给我|帮我|直接|详细|继续|复习|回看|查看|回顾|再|先|看|给|做))*"
                    + "|\\b(?:do not|don['’]t|no))\\s*$");
    private static final Pattern HIDE_ANSWER = Pattern.compile(
            "(?:不要|别|不用|不想)(?:直接|马上|现在)?(?:把|告诉我|给我|给出|公布|揭晓|给|说)?(?:标准|正确)?答案");
    private static final Pattern FOLLOW_UP = Pattern.compile(
            "^(?:继续(?:吧)?|接着(?:说|呢)?|然后呢|再(?:详细|具体|深入)一点|"
                    + "再说(?:得)?(?:详细|具体)一点|说(?:详细|具体)点|下一步呢|还有(?:吗|呢)|为什么呢|"
                    + "go on|what next|more detail)[\\s.。!！?？]*$");
    private static final Pattern VAGUE = Pattern.compile(
            "^(?:请)?(?:你好|哈喽|hello|hi|帮我一下|帮帮我|你能帮我(?:一下)?吗|不知道|怎么学|我想学习)[\\s.。!！?？]*$");
    private static final Pattern CONCEPT_QUESTION = Pattern.compile(
            "(?:为什么|如何|怎么)(?:.{2,})|(?:.{2,})(?:是什么|怎么办)[\\s?？。]*$|\\b(?:how|why|what)\\s+\\w");

    private static final Map<Intent, Pattern> RULES = Map.of(
            Intent.EXPLAIN, Pattern.compile("讲解|解释|讲讲|讲一下|什么是|是什么意思|有什么区别|举(?:一个|个)例子|总结|概括|"
                    + "\\b(?:explain|what is|summari[sz]e|give an example)\\b"),
            Intent.HINT, Pattern.compile("提示|思路|从哪(?:儿)?下手|下一步(?:怎么|该)|\\b(?:hint|next step)\\b"),
            Intent.REVIEW, Pattern.compile("复习|温习|复盘|巩固|回顾(?:重点|知识点|本课|这节课)|\\b(?:review|recap|revise)\\b"),
            Intent.QUIZ, Pattern.compile(
                    "(?:出|生成|编|来|给(?:我)?)\\s*(?:[一二两三四五六七八九十几\\d]+\\s*(?:道|个|套)?\\s*)?"
                            + "(?:单选题|选择题|测试题|题目|题|小测|练习|测验)|再练\\s*[一二两三四五六七八几\\d]+\\s*(?:道|题)"
                            + "|考考我|测测我|\\b(?:quiz|practice questions)\\b"),
            Intent.MISTAKES, Pattern.compile("错题|(?:做错|答错|没答对)的.{0,18}?题|哪些题.{0,5}(?:错了|没答对)|"
                    + "\\b(?:wrong answers|incorrect answers|my mistakes)\\b"));

    private static final Map<Intent, List<Set<String>>> TEMPLATES = Map.of(
            Intent.EXPLAIN, templates("这个概念我没懂", "这个术语我看不懂", "我对这个概念没建立直觉"),
            Intent.HINT, templates("我卡在第一步", "我不知道从哪开始", "能不能指个方向"),
            Intent.REVIEW, templates("把关键点快速过一遍", "帮我把重点串起来", "把学到的内容再过一遍"),
            Intent.QUIZ, templates("想检验自己是否掌握", "我想试试自己会不会", "想做点自测"),
            Intent.MISTAKES, templates("我之前哪里老是做错", "看看哪些是我的薄弱点", "我之前哪些题没答对"));

    private final StudyEngineClient engine;

    EducationIntentRouter(StudyEngineClient engine) {
        this.engine = engine;
    }

    Decision resolve(String mode, String message, List<EducationTutorController.TutorTurn> history) {
        Intent explicit = Intent.fromCode(mode);
        if (explicit != null) {
            return Decision.route(explicit, Source.MANUAL);
        }

        String text = normalizedMessage(message);
        String unquoted = QUOTED.matcher(text).replaceAll(" ");
        Set<Intent> requested = EnumSet.noneOf(Intent.class);
        Set<Intent> denied = EnumSet.noneOf(Intent.class);
        collectRules(unquoted, requested, denied);
        requested.removeAll(denied);
        List<Intent> allowed = Stream.of(Intent.values()).filter(intent -> !denied.contains(intent)).toList();
        if (requested.size() == 1) {
            return Decision.route(requested.iterator().next(), Source.RULE);
        }
        if (requested.size() > 1) {
            return Decision.clarify(List.copyOf(requested));
        }
        if (FOLLOW_UP.matcher(text).matches()) {
            Intent previous = previousTutoringIntent(history);
            return previous != null && allowed.contains(previous)
                    ? Decision.route(previous, Source.CONTEXT) : Decision.clarify(allowed);
        }
        if (VAGUE.matcher(text).matches() || allowed.isEmpty()) {
            return Decision.clarify(allowed);
        }

        Intent similar = matchTemplate(text, allowed);
        if (similar != null) {
            return Decision.route(similar, Source.TEMPLATE);
        }
        if (allowed.contains(Intent.EXPLAIN) && CONCEPT_QUESTION.matcher(unquoted).find()) {
            return Decision.route(Intent.EXPLAIN, Source.RULE);
        }

        Intent predicted = Intent.fromCode(engine.resolveIntent(message, allowed.stream().map(Intent::code).toList()));
        return predicted != null && allowed.contains(predicted)
                ? Decision.route(predicted, Source.MODEL) : Decision.clarify(allowed);
    }

    static boolean asksForQuiz(String message) {
        Set<Intent> requested = EnumSet.noneOf(Intent.class);
        Set<Intent> denied = EnumSet.noneOf(Intent.class);
        String unquoted = QUOTED.matcher(normalizedMessage(message)).replaceAll(" ");
        for (String clause : CLAUSES.split(unquoted)) {
            collectCue(Intent.QUIZ, clause, requested, denied);
        }
        return requested.contains(Intent.QUIZ) && !denied.contains(Intent.QUIZ);
    }

    private static String normalizedMessage(String message) {
        return Normalizer.normalize(message, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).strip();
    }

    private static void collectRules(String text, Set<Intent> requested, Set<Intent> denied) {
        for (String clause : CLAUSES.split(text)) {
            Set<Intent> local = EnumSet.noneOf(Intent.class);
            for (Intent intent : Intent.values()) {
                collectCue(intent, clause, local, denied);
            }
            if (local.contains(Intent.MISTAKES)) {
                local.remove(Intent.REVIEW);
                local.remove(Intent.QUIZ);
            }
            requested.addAll(local);
        }

        if (HIDE_ANSWER.matcher(text).find()
                && requested.stream().allMatch(intent -> intent == Intent.EXPLAIN || intent == Intent.HINT)) {
            denied.add(Intent.EXPLAIN);
            requested.add(Intent.HINT);
        }
    }

    private static void collectCue(Intent intent, String clause, Set<Intent> requested, Set<Intent> denied) {
        Matcher matches = RULES.get(intent).matcher(clause);
        while (matches.find()) {
            if (NEGATION.matcher(clause)
                    .region(Math.max(0, matches.start() - NEGATION_WINDOW), matches.start()).find()) {
                denied.add(intent);
            } else {
                requested.add(intent);
            }
        }
    }

    private static Intent previousTutoringIntent(List<EducationTutorController.TutorTurn> history) {
        if (history.isEmpty() || !"assistant".equals(history.getLast().role())) {
            return null;
        }
        Intent intent = Intent.fromCode(history.getLast().mode());
        return intent != null && intent.tutoring() ? intent : null;
    }

    private static Intent matchTemplate(String text, List<Intent> allowed) {
        Set<String> input = EducationTextSimilarity.characterNgrams(text);
        Intent best = null;
        double first = 0.0;
        double second = 0.0;
        for (Intent intent : allowed) {
            double score = TEMPLATES.get(intent).stream().mapToDouble(example -> EducationTextSimilarity.jaccard(input, example))
                    .max().orElse(0.0);
            if (score > first) {
                best = intent;
                second = first;
                first = score;
            } else {
                second = Math.max(second, score);
            }
        }
        return first >= TEMPLATE_THRESHOLD && first - second >= TEMPLATE_MARGIN ? best : null;
    }

    private static List<Set<String>> templates(String... phrases) {
        return Stream.of(phrases).map(EducationTextSimilarity::characterNgrams).toList();
    }

    public record Decision(Intent intent, Source source, List<Intent> choices) {
        static Decision route(Intent intent, Source source) {
            return new Decision(intent, source, List.of());
        }

        static Decision clarify(List<Intent> choices) {
            return new Decision(null, Source.CLARIFICATION, choices);
        }
    }

    public enum Intent {
        EXPLAIN, HINT, REVIEW, QUIZ, MISTAKES;

        @JsonValue
        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }

        boolean tutoring() {
            return this == EXPLAIN || this == HINT || this == REVIEW;
        }

        static Intent fromCode(String value) {
            return Stream.of(values()).filter(intent -> intent.code().equals(value)).findFirst().orElse(null);
        }
    }

    public enum Source {
        MANUAL, RULE, CONTEXT, TEMPLATE, MODEL, CLARIFICATION;

        @JsonValue
        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }
    }
}
