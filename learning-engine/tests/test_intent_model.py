import json
import unittest
from unittest.mock import patch

import httpx

from study_engine.intent_model import IntentRequest, resolve_intent


class IntentModelTest(unittest.IsolatedAsyncioTestCase):
    async def test_constrains_model_labels_and_rejects_excluded_results(self):
        message = "把学习内容整理成思考框架"

        def respond(request: httpx.Request) -> httpx.Response:
            body = json.loads(request.content)
            enum = body["response_format"]["json_schema"]["schema"]["properties"]["intent"]["enum"]
            self.assertEqual(enum, ["review", "unclear"])
            self.assertEqual(json.loads(body["messages"][1]["content"]), {"message": message, "allowed": ["review"]})
            return httpx.Response(200, json={"choices": [{"message": {"content": '{"intent":"quiz"}'}}]})

        client = httpx.AsyncClient(transport=httpx.MockTransport(respond))
        environment = {
            "EDUCATION_QUIZ_LLM_BASE_URL": "http://model.test/v1",
            "EDUCATION_QUIZ_LLM_MODEL": "intent-test",
            "EDUCATION_QUIZ_LLM_OUTPUT": "json_schema",
        }
        with (
            patch.dict("os.environ", environment, clear=True),
            patch("study_engine.intent_model.httpx.AsyncClient", return_value=client),
        ):
            self.assertEqual((await resolve_intent(IntentRequest(message=message, allowed=["review"]))).intent, "unclear")

    async def test_can_abstain_without_a_configured_model(self):
        with patch.dict("os.environ", {}, clear=True):
            result = await resolve_intent(IntentRequest(message="帮我安排练习", allowed=["quiz"]))
        self.assertEqual(result.intent, "unclear")
