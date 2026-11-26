import json
import unittest
from unittest.mock import patch

import httpx

from study_engine.diagnosis import FocusChoice
from study_engine.quiz_model import InvalidModelOutput, ModelSettings, QuizModel


RESPONSES_ENV = {
    "EDUCATION_QUIZ_LLM_BASE_URL": "https://model.test",
    "EDUCATION_QUIZ_LLM_MODEL": "deepseek-flash",
    "EDUCATION_QUIZ_LLM_API": "responses",
    "EDUCATION_QUIZ_LLM_OUTPUT": "json_schema",
}


class ResponsesQuizModelTest(unittest.IsolatedAsyncioTestCase):
    async def test_sends_round_schema_and_reports_usage(self):
        with patch.dict("os.environ", RESPONSES_ENV, clear=True):
            settings = ModelSettings.from_environment()
        contract = FocusChoice.model_json_schema()
        contract["properties"]["focus"] = {"type": "integer", "enum": [0, 1, 2]}

        def provider(request: httpx.Request) -> httpx.Response:
            self.assertEqual(request.url.path, "/responses")
            body = json.loads(request.content)
            self.assertEqual(body["instructions"], "Choose a candidate.")
            self.assertEqual(json.loads(body["input"]), {"candidates": [1, 2]})
            self.assertEqual(body["reasoning"], {"effort": "none"})
            self.assertEqual(body["max_output_tokens"], 40)
            self.assertEqual(body["text"]["format"], {
                "type": "json_schema", "name": "FocusChoice", "schema": contract,
            })
            return httpx.Response(200, json={
                "status": "completed",
                "output": [
                    {"type": "reasoning"},
                    {"type": "message", "role": "assistant", "content": [
                        {"type": "output_text", "text": '{"focus":2}'},
                    ]},
                ],
                "usage": {"input_tokens": 90, "output_tokens": 8},
            })

        async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as client:
            result, call = await QuizModel(settings, client).complete(
                "diagnose", "Choose a candidate.", {"candidates": [1, 2]}, FocusChoice, 40,
                output_schema=contract,
            )
        self.assertEqual(result.focus, 2)
        self.assertEqual((call.stage, call.input_tokens, call.output_tokens), ("diagnose", 90, 8))

    async def test_rejects_incomplete_response_even_with_valid_partial_json(self):
        settings = ModelSettings("https://model.test", "deepseek-flash", api_style="responses")
        response = {
            "status": "incomplete",
            "output": [{"type": "message", "role": "assistant", "content": [
                {"type": "output_text", "text": '{"focus":1}'},
            ]}],
        }
        transport = httpx.MockTransport(lambda _: httpx.Response(200, json=response))
        async with httpx.AsyncClient(transport=transport) as client:
            with self.assertRaises(InvalidModelOutput):
                await QuizModel(settings, client).complete("diagnose", "Choose a candidate.", {}, FocusChoice, 40)
