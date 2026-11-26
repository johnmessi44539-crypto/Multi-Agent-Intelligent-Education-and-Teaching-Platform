"""FastAPI entry point for the local EchoMind learning engine."""

from typing import Literal

from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, ConfigDict, Field, model_validator

from .diagnosis import Mistake
from .intent_model import IntentChoice, IntentRequest, resolve_intent
from .quiz_model import InvalidModelOutput, ModelSettings, ModelUnavailable
from .reviewed_quiz import generate_reviewed_quiz
from .workflow import EvidenceUnavailable, InsufficientMaterial, Quiz, StudySource, generate_quiz


class QuizRequest(BaseModel):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)

    sources: list[StudySource] = Field(min_length=1, max_length=26)
    query: str = Field(max_length=2_000)
    count: int = Field(ge=1, le=8, strict=True)
    mode: Literal["rules", "reviewed", "mistakes"] = "rules"
    mistakes: list[Mistake] = Field(default_factory=list, max_length=26)

    @model_validator(mode="after")
    def unique_sources(self) -> "QuizRequest":
        source_ids = {source.id for source in self.sources}
        if len(source_ids) != len(self.sources):
            raise ValueError("来源 ID 不能重复")
        if self.mode == "mistakes":
            mistake_sources = {mistake.source_id for mistake in self.mistakes}
            if mistake_sources != source_ids or len(self.mistakes) != len(source_ids) or self.count > 3:
                raise ValueError("错题与复习资料必须一一对应，每轮可出 1–3 道题")
        elif self.mistakes:
            raise ValueError("错题记录用于错题复习模式")
        return self


app = FastAPI(title="EchoMind Learning Engine")


@app.get("/health")
def health() -> dict[str, str | bool]:
    return {"status": "ok", "reviewed_configured": ModelSettings.from_environment() is not None}


@app.post("/intents/resolve", response_model=IntentChoice)
async def intent(request: IntentRequest) -> IntentChoice:
    return await resolve_intent(request)


@app.post("/quizzes/generate", response_model=Quiz)
async def quiz(request: QuizRequest) -> Quiz:
    try:
        if request.mode == "reviewed":
            return await generate_reviewed_quiz(request.sources, request.query, request.count)
        if request.mode == "mistakes":
            return await generate_reviewed_quiz(request.sources, request.query, request.count, request.mistakes)
        return await generate_quiz(request.sources, request.query, request.count)
    except InsufficientMaterial as error:
        raise HTTPException(status_code=422, detail=str(error)) from error
    except (EvidenceUnavailable, InvalidModelOutput) as error:
        raise HTTPException(status_code=502, detail=str(error)) from error
    except ModelUnavailable as error:
        raise HTTPException(status_code=503, detail=str(error)) from error
