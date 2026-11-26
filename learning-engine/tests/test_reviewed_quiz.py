import json
import unittest
from contextlib import asynccontextmanager
from unittest.mock import patch

import httpx
from mcp.types import CallToolResult

from study_engine.diagnosis import Mistake
from study_engine.quiz_model import InvalidModelOutput, ModelUnavailable
from study_engine.reviewed_quiz import generate_reviewed_quiz
from study_engine.workflow import InsufficientMaterial, StudySource


NOTE = """GET 用于读取目标资源的表示形式。
POST 用于按目标资源定义的语义处理请求正文。
PUT 用于以请求内容替换目标资源的表示形式。
DELETE 用于移除目标位置上的资源。"""
SOURCE = StudySource(id="methods", title="HTTP 请求方法", content=NOTE)
EVIDENCE = dict(source_id=SOURCE.id, title=SOURCE.title, excerpt=SOURCE.content, passage_index=1)
ENV = {
    "EDUCATION_QUIZ_LLM_BASE_URL": "http://model.test/v1",
    "EDUCATION_QUIZ_LLM_MODEL": "quiz-test",
    "EDUCATION_QUIZ_LLM_OUTPUT": "json_schema",
}
FIRST = dict(slot=1, claim=1, distractors=["POST", "PUT", "PATCH"])
SECOND = dict(slot=2, claim=2, distractors=["HTTP POST", "PUT", "DELETE"])
REPAIRED = {**SECOND, "distractors": ["GET", "PUT", "DELETE"]}
PASS_FIRST = dict(slot=1, issue="ok", feedback="")
PASS_SECOND = dict(slot=2, issue="ok", feedback="")
AMBIGUITY = dict(slot=2, issue="ambiguous", feedback="HTTP POST 和 POST 等价。")


@asynccontextmanager
async def mcp_transport(_url):
    yield None, None, None


class ReviewedQuizTest(unittest.IsolatedAsyncioTestCase):
    async def run_agents(self, replies: list[dict], sources=None, mistakes=None):
        responses = iter(replies)

        def provider(request: httpx.Request) -> httpx.Response:
            request_body = json.loads(request.content)
            self.inputs.append(json.loads(request_body["messages"][1]["content"]))
            self.formats.append(request_body["response_format"]["json_schema"]["schema"])
            result = next(responses)
            if "focus" not in result:
                field, entries = next(iter(result.items()))
                result = {field: {
                    str(entry["slot"]): {key: value for key, value in entry.items() if key != "slot"}
                    for entry in entries
                }}
            return httpx.Response(200, json={
                "choices": [{"message": {"content": json.dumps(result)}}],
                "usage": {"prompt_tokens": 99, "completion_tokens": 17},
            })

        self.inputs = []
        self.formats = []
        client = httpx.AsyncClient(transport=httpx.MockTransport(provider))
        with (
            patch.dict("os.environ", ENV, clear=True),
            patch("study_engine.reviewed_quiz.httpx.AsyncClient", return_value=client),
            patch("study_engine.workflow.streamable_http_client", new=mcp_transport),
            patch("study_engine.workflow.ClientSession") as session,
        ):
            call = session.return_value.__aenter__.return_value.call_tool
            call.return_value = CallToolResult(content=[], structuredContent={"result": [EVIDENCE]})
            self.retrieval = call
            return await generate_reviewed_quiz(sources or [SOURCE], "HTTP", 2, mistakes)

    async def test_only_rejected_question_is_revised_and_usage_is_reported(self):
        quiz = await self.run_agents([
            {"questions": [FIRST, SECOND]}, {"reviews": [PASS_FIRST, AMBIGUITY]},
            {"questions": [REPAIRED]}, {"reviews": [PASS_SECOND]},
        ])

        self.assertEqual(quiz.mode, "reviewed")
        self.assertEqual([step.name for step in quiz.steps], ["retrieve", "author", "review", "revise", "review", "validate"])
        self.assertEqual([call.stage for call in quiz.model_calls], ["author", "review", "revise", "review"])
        self.assertTrue(all(call.input_tokens == 99 and call.output_tokens == 17 for call in quiz.model_calls))
        self.assertEqual(self.inputs[2]["slots"], [2])
        self.assertEqual(self.inputs[2]["feedback"], [AMBIGUITY])
        self.assertNotIn(1, {item["id"] for item in self.inputs[2]["claims"]})
        self.assertEqual([item["slot"] for item in self.inputs[3]["questions"]], [2])
        self.assertEqual(self.formats[0]["properties"]["questions"]["required"], ["1", "2"])
        self.assertEqual(self.formats[2]["properties"]["questions"]["required"], ["2"])
        self.assertEqual(self.formats[3]["properties"]["reviews"]["required"], ["2"])
        self.assertEqual({o.text for o in quiz.questions[0].options}, {"GET", "POST", "PUT", "PATCH"})
        self.assertEqual({o.text for o in quiz.questions[1].options}, {"GET", "POST", "PUT", "DELETE"})
        self.assertNotIn(AMBIGUITY["feedback"], quiz.model_dump_json())

    async def test_invalid_drafts_are_revised_before_semantic_review(self):
        duplicate = {**SECOND, "claim": FIRST["claim"]}
        quiz = await self.run_agents([
            {"questions": [FIRST, duplicate]},
            {"questions": [FIRST, REPAIRED]},
            {"reviews": [PASS_FIRST, PASS_SECOND]},
        ])

        self.assertEqual([call.stage for call in quiz.model_calls], ["author", "revise", "review"])
        self.assertEqual([item["issue"] for item in self.inputs[1]["feedback"]], ["duplicate_claim", "duplicate_claim"])
        self.assertEqual([item["slot"] for item in self.inputs[2]["questions"]], [1, 2])

    async def test_repeated_rejection_ends_the_workflow(self):
        with self.assertRaisesRegex(InsufficientMaterial, "返工后"):
            await self.run_agents([
                {"questions": [FIRST, SECOND]}, {"reviews": [PASS_FIRST, AMBIGUITY]},
                {"questions": [SECOND]}, {"reviews": [AMBIGUITY]},
            ])
        self.assertEqual(len(self.inputs), 4)

    async def test_review_cannot_skip_unchecked_questions(self):
        with self.assertRaisesRegex(InvalidModelOutput, "逐题"):
            await self.run_agents([{"questions": [FIRST, SECOND]}, {"reviews": [PASS_FIRST]}])

    async def test_learning_diagnosis_scopes_mcp_and_vets_distractors(self):
        other = StudySource(id="network", title="网络协议", content="TCP 用于可靠传输字节流。UDP 用于面向数据报的传输。")
        pool = ["HEAD", "OPTIONS", "PATCH", "TRACE"]
        mistakes = [
            Mistake(source_id=source.id, topic=source.title, question="选择正确协议", selected_answer="选错项",
                    correct_answer="正确项", times_missed=1, submitted_at="2026-11-26T00:00:00Z", distractors=pool)
            for source in (other, SOURCE)
        ]
        quiz = await self.run_agents(
            [{"focus": 2}, {"questions": [FIRST, SECOND]}, {"reviews": [PASS_FIRST, PASS_SECOND]}],
            sources=[other, SOURCE], mistakes=mistakes,
        )

        self.assertEqual(quiz.mode, "mistakes")
        self.assertEqual(quiz.focus_source_id, SOURCE.id)
        self.assertEqual(self.formats[0]["properties"]["focus"]["enum"], [0, 1, 2])
        self.assertEqual(self.retrieval.call_args.kwargs["arguments"]["sources"], [SOURCE.model_dump()])
        self.assertEqual([step.name for step in quiz.steps], ["diagnose", "retrieve", "author", "review", "validate"])
        self.assertEqual([call.stage for call in quiz.model_calls], ["diagnose", "author", "review"])
        for question in quiz.questions:
            self.assertEqual(question.source.source_id, SOURCE.id)
            actual = {option.text for option in question.options if option.id != question.correct_option_id}
            self.assertTrue(len(actual) == 3 and actual <= set(pool))

    async def test_reviewed_mode_requires_configured_model(self):
        with patch.dict("os.environ", {}, clear=True):
            with self.assertRaises(ModelUnavailable):
                await generate_reviewed_quiz([SOURCE], "HTTP", 1)
