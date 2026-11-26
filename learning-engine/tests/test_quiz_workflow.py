import unittest
from contextlib import asynccontextmanager
from unittest.mock import patch

from mcp.types import CallToolResult

from study_engine.workflow import InsufficientMaterial, Passage, StudySource, compose, generate_quiz, valid_question


NOTE = (
    "GET 用于读取目标资源的表示形式。\n"
    "POST 用于按目标资源定义的语义处理请求正文。\n"
    "PUT 用于以请求内容替换目标资源的表示形式。\n"
    "DELETE 用于移除目标位置上的资源。"
)


def evidence(excerpt, index=1):
    return Passage(source_id="methods", title="HTTP 请求方法", excerpt=excerpt, passage_index=index)


@asynccontextmanager
async def fake_transport(_url):
    yield None, None, None


def tool_result(passages):
    return CallToolResult(content=[], structuredContent={"result": [item.model_dump() for item in passages]})


class QuizWorkflowTest(unittest.IsolatedAsyncioTestCase):
    def test_composition_preserves_spaces_and_rejects_an_incorrect_key(self):
        source = evidence(NOTE)
        state = {"passages": [source], "count": 3}
        questions = compose(state)["questions"]

        self.assertEqual(questions, compose(state)["questions"])
        self.assertEqual(len(questions), 3)
        for question in questions:
            self.assertTrue(valid_question(question, [source]))
            self.assertEqual(len({option.text for option in question.options}), 4)
            wrong = next(option.id for option in question.options if option.id != question.correct_option_id)
            self.assertFalse(valid_question(question.model_copy(update={"correct_option_id": wrong}), [source]))

    async def test_retrieves_more_passages_once_after_a_full_but_inadequate_result(self):
        filler = [f"课堂笔记第 {index} 页" for index in range(1, 9)]
        initial = [evidence(line, index) for index, line in enumerate(filler, start=1)]
        source = StudySource(id="methods", title="HTTP 请求方法", content="\n\n".join([*filler, NOTE]))

        with (
            patch("study_engine.workflow.streamable_http_client", new=fake_transport),
            patch("study_engine.workflow.ClientSession") as client_session,
        ):
            call_tool = client_session.return_value.__aenter__.return_value.call_tool
            call_tool.side_effect = [tool_result(initial), tool_result([*initial, evidence(NOTE, 9)])]
            quiz = await generate_quiz([source], "HTTP", 3)

        self.assertEqual([call.kwargs["arguments"]["limit"] for call in call_tool.await_args_list], [8, 32])
        self.assertEqual([step.name for step in quiz.steps], ["retrieve", "compose", "validate"] * 2)
        self.assertEqual(len(quiz.questions), 3)
        self.assertEqual({question.source.passage_index for question in quiz.questions}, {9})

    async def test_fails_closed_when_too_few_choices_can_be_supported(self):
        short = "GET 用于读取目标资源的表示形式。"
        source = StudySource(id="methods", title="HTTP 请求方法", content=short)
        with (
            patch("study_engine.workflow.streamable_http_client", new=fake_transport),
            patch("study_engine.workflow.ClientSession") as client_session,
        ):
            call_tool = client_session.return_value.__aenter__.return_value.call_tool
            call_tool.return_value = tool_result([evidence(short)])
            with self.assertRaises(InsufficientMaterial):
                await generate_quiz([source], "HTTP", 1)

        call_tool.assert_awaited_once()
