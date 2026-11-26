"""Structured model calls and usage for the study engine."""

import json
import logging
import os
from dataclasses import dataclass, field
from time import monotonic
from typing import Literal, TypeVar
from urllib.parse import urlsplit

import httpx
from pydantic import BaseModel, ValidationError


logger = logging.getLogger(__name__)
Stage = Literal["author", "review", "revise", "intent", "diagnose"]
Output = TypeVar("Output", bound=BaseModel)


class ModelUnavailable(RuntimeError):
    """The configured quiz model could not be reached or used."""


class InvalidModelOutput(RuntimeError):
    """An agent response failed its output contract."""


class ModelCall(BaseModel):
    stage: Stage
    model: str
    latency_ms: int
    input_tokens: int | None
    output_tokens: int | None


@dataclass(frozen=True)
class ModelSettings:
    base_url: str
    model: str
    api_key: str = field(default="", repr=False)
    json_schema: bool = False
    api_style: Literal["chat_completions", "responses"] = "chat_completions"

    @classmethod
    def from_environment(cls) -> "ModelSettings | None":
        base_url = os.getenv("EDUCATION_QUIZ_LLM_BASE_URL", "").strip().rstrip("/")
        model = os.getenv("EDUCATION_QUIZ_LLM_MODEL", "").strip()
        api_style = os.getenv("EDUCATION_QUIZ_LLM_API", "").strip() or "chat_completions"
        if api_style not in {"chat_completions", "responses"}:
            return None
        try:
            url = urlsplit(base_url)
            if not model or url.scheme not in {"http", "https"} or not url.hostname:
                return None
            if url.username or url.password or url.query or url.fragment:
                return None
        except ValueError:
            return None
        return cls(
            base_url,
            model,
            os.getenv("EDUCATION_QUIZ_LLM_API_KEY", "").strip(),
            os.getenv("EDUCATION_QUIZ_LLM_OUTPUT", "").strip() == "json_schema",
            api_style,
        )


class QuizModel:
    def __init__(self, settings: ModelSettings, http: httpx.AsyncClient):
        self.settings = settings
        self.http = http

    async def complete(self, stage: Stage, system: str, payload: dict, schema: type[Output],
                       max_tokens: int, *, output_schema: dict | None = None) -> tuple[Output, ModelCall]:
        headers = {"Authorization": f"Bearer {self.settings.api_key}"} if self.settings.api_key else {}
        contract = (
            {"name": schema.__name__, "schema": output_schema or schema.model_json_schema()}
            if self.settings.json_schema else None
        )
        user_input = json.dumps(payload, ensure_ascii=False)
        uses_responses = self.settings.api_style == "responses"
        request: dict = {"model": self.settings.model, "stream": False, "temperature": 0.1}
        if uses_responses:
            endpoint = "responses"
            request.update(
                instructions=system,
                input=user_input,
                max_output_tokens=max_tokens,
                reasoning={"effort": "none"},
                text={"format": {"type": "json_schema", **contract} if contract else {"type": "json_object"}},
            )
        else:
            endpoint = "chat/completions"
            response_format = (
                {"type": "json_schema", "json_schema": contract} if contract else {"type": "json_object"}
            )
            request.update(
                messages=[
                    {"role": "system", "content": system},
                    {"role": "user", "content": user_input},
                ],
                response_format=response_format,
                max_tokens=max_tokens,
            )
        started = monotonic()
        try:
            response = await self.http.post(
                f"{self.settings.base_url}/{endpoint}",
                headers=headers,
                json=request,
            )
            response.raise_for_status()
        except httpx.HTTPError as error:
            status = error.response.status_code if isinstance(error, httpx.HTTPStatusError) else None
            logger.warning("Study model call failed stage=%s error=%s status=%s", stage, type(error).__name__, status)
            raise ModelUnavailable("出题模型暂时不可用，请检查学习引擎的模型配置。") from error

        elapsed = round((monotonic() - started) * 1_000)
        try:
            data = response.json()
            usage = data.get("usage") or {}
            if uses_responses:
                content = responses_text(data)
                input_field, output_field = "input_tokens", "output_tokens"
            else:
                choice = data["choices"][0]
                if choice.get("finish_reason") == "length":
                    raise ValueError("truncated response")
                content = choice["message"]["content"]
                input_field, output_field = "prompt_tokens", "completion_tokens"
            output = schema.model_validate_json(content)
            call = ModelCall(
                stage=stage,
                model=self.settings.model,
                latency_ms=elapsed,
                input_tokens=usage_count(usage, input_field),
                output_tokens=usage_count(usage, output_field),
            )
        except (ValidationError, ValueError, TypeError, AttributeError, IndexError, KeyError) as error:
            logger.warning("Study model output rejected stage=%s latency_ms=%s", stage, elapsed)
            raise InvalidModelOutput("出题或审题模型返回了无效结果，请重试。") from error

        logger.info("Study model stage=%s model=%s latency_ms=%s input_tokens=%s output_tokens=%s",
                    stage, call.model, call.latency_ms, call.input_tokens, call.output_tokens)
        return output, call


def responses_text(data: dict) -> str:
    if data.get("status") != "completed":
        raise ValueError("response did not complete")
    return "".join(
        part["text"]
        for item in data["output"]
        if item.get("type") == "message" and item.get("role") == "assistant"
        for part in item["content"]
        if part.get("type") == "output_text"
    )


def usage_count(usage: object, field_name: str) -> int | None:
    count = usage.get(field_name) if isinstance(usage, dict) else None
    return count if type(count) is int and count >= 0 else None
