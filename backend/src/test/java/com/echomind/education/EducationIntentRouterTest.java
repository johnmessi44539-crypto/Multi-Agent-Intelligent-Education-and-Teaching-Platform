package com.echomind.education;

import org.junit.jupiter.api.Test;

import java.util.List;

import static com.echomind.education.EducationIntentRouter.Intent.EXPLAIN;
import static com.echomind.education.EducationIntentRouter.Intent.HINT;
import static com.echomind.education.EducationIntentRouter.Intent.QUIZ;
import static com.echomind.education.EducationIntentRouter.Intent.REVIEW;
import static com.echomind.education.EducationIntentRouter.Source.CLARIFICATION;
import static com.echomind.education.EducationIntentRouter.Source.CONTEXT;
import static com.echomind.education.EducationIntentRouter.Source.MANUAL;
import static com.echomind.education.EducationIntentRouter.Source.MODEL;
import static com.echomind.education.EducationIntentRouter.Source.RULE;
import static com.echomind.education.EducationIntentRouter.Source.TEMPLATE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EducationIntentRouterTest {
    private final StudyEngineClient engine = mock(StudyEngineClient.class);
    private final EducationIntentRouter router = new EducationIntentRouter(engine);

    @Test
    void writtenInstructionsDistinguishConstraintsFromActionsAndQuotedTerms() {
        assertEquals(EXPLAIN, auto("先别出题，讲解一下整数除法。").intent());
        assertEquals(HINT, auto("不要直接给我正确答案，帮我解释一下这个题。").intent());
        assertEquals(EXPLAIN, auto("“出题”是什么意思？").intent());
        assertEquals(EXPLAIN, auto("不复习错题，讲解整数除法。").intent());
        assertEquals(MANUAL, router.resolve("review", "给我出几道题", List.of()).source());
        verifyNoInteractions(engine);
    }

    @Test
    void seeksClarificationForMultipleIntentsAndEmptyRequests() {
        EducationIntentRouter.Decision mixed = auto("先讲解整数除法，再生成3道题。");
        assertEquals(CLARIFICATION, mixed.source());
        assertEquals(List.of(EXPLAIN, QUIZ), mixed.choices());
        assertNull(auto("你能帮我一下吗？").intent());
        verifyNoInteractions(engine);
    }

    @Test
    void inheritsAConfirmedModeOnlyForFollowUps() {
        List<EducationTutorController.TutorTurn> history = List.of(
                new EducationTutorController.TutorTurn("user", "给我一个提示"),
                new EducationTutorController.TutorTurn("assistant", "先判断运算的两边是什么类型。", "hint"));
        EducationIntentRouter.Decision followUp = router.resolve("auto", "再具体一点。", history);
        assertEquals(HINT, followUp.intent());
        assertEquals(CONTEXT, followUp.source());

        EducationIntentRouter.Decision newTask = router.resolve("auto", "帮我复习本课。", history);
        assertEquals(REVIEW, newTask.intent());
        assertEquals(RULE, newTask.source());
        assertNull(auto("再具体一点。").intent());
        assertNull(router.resolve("auto", "再具体一点。", List.of(
                new EducationTutorController.TutorTurn("assistant", "打开资料出题"))).intent());
        verifyNoInteractions(engine);
    }

    @Test
    void acceptsCloseLocalTemplatesWithoutCallingTheModel() {
        EducationIntentRouter.Decision result = auto("我卡在了第一步");
        assertEquals(HINT, result.intent());
        assertEquals(TEMPLATE, result.source());
        verifyNoInteractions(engine);
    }

    @Test
    void fallbackModelIsBoundedByLocallyAllowedActions() {
        String indirect = "想验证我的理解程度";
        when(engine.resolveIntent(indirect, List.of("explain", "hint", "review", "quiz", "mistakes")))
                .thenReturn("quiz");
        assertEquals(MODEL, auto(indirect).source());
        assertEquals(QUIZ, auto(indirect).intent());

        String denied = "不要出题，帮我整理成思考框架";
        when(engine.resolveIntent(denied, List.of("explain", "hint", "review", "mistakes"))).thenReturn("quiz");
        EducationIntentRouter.Decision result = auto(denied);
        assertEquals(CLARIFICATION, result.source());
        assertFalse(result.choices().contains(QUIZ));
        assertEquals(CLARIFICATION, auto("给我整理一个思考框架").source());
    }

    private EducationIntentRouter.Decision auto(String text) {
        return router.resolve("auto", text, List.of());
    }
}
