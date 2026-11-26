"""Evidence retrieval, extractive quiz generation, and validation."""

from __future__ import annotations

import asyncio
import hashlib
import logging
import operator
import os
import re
from dataclasses import dataclass
from typing import Annotated, Literal, TypedDict

from langgraph.graph import END, START, StateGraph
from mcp import ClientSession
from mcp.client.streamable_http import streamable_http_client
from pydantic import BaseModel, ConfigDict, Field, TypeAdapter

from .quiz_model import ModelCall

logger = logging.getLogger(__name__)
DEFAULT_MCP_URL = "http://127.0.0.1:8091/mcp"
MAX_PASSAGES = 32
MAX_PROMPT = 500
BLANK = "____"
SENTENCES = re.compile(r"[。！？；!?;\n]+|(?<=[.])\s+")
CHINESE_CLAIM = re.compile(
    r"^(.{2,36}?)([：:]\s*|(?:主要)?(?:指的是|指代|适用于|用于|负责|表示|定义|保存|包含|支持|提供|执行|处理|涉及|是|指|由|会|把|将))(.+)$"
)
ENGLISH_CLAIM = re.compile(
    r"^([A-Za-z0-9][\w./+ -]{1,54}?)(\s+(?:is|are|has|have|uses?|allows?|provides?|stores?|"
    r"handles?|returns?|retrieves?|creates?|removes?|replaces?|deletes?|submits?|keeps?|checks?|defines?|"
    r"represents?|means|denotes|refers to)\s+|:\s+)(.+)$",
    re.IGNORECASE,
)
LEADING_MARKER = re.compile(r"^(?:[-*•#>]+\s*|(?:\d+|[一二三四五六七八九十]+)[、.)．]\s*)")
HAN = re.compile(r"[\u3400-\u9fff]")
GENERIC_START = re.compile(
    r"^(?:it|they|this|that|these|those|we|you|he|she|in|when|if|for|what|which|where|why|how)\b|"
    r"^(?:它|这个|这些|我们|这里|其中|如果|例如|因此|通常|当|什么|哪些|怎样|如何|为什么)",
    re.IGNORECASE,
)


class StudySource(BaseModel):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)

    id: str = Field(min_length=1, max_length=120)
    title: str = Field(min_length=1, max_length=160)
    content: str = Field(min_length=1, max_length=30_000)


class Passage(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    source_id: str
    title: str
    excerpt: str = Field(min_length=1)
    passage_index: int = Field(ge=1)


class Option(BaseModel):
    id: str
    text: str


class Question(BaseModel):
    id: str
    prompt: str
    options: list[Option]
    correct_option_id: str
    explanation: str
    source: Passage


class Step(BaseModel):
    name: str
    detail: str


class Quiz(BaseModel):
    questions: list[Question]
    steps: list[Step]
    mode: Literal["rules", "reviewed", "mistakes"] = "rules"
    model_calls: list[ModelCall] = Field(default_factory=list)
    focus_source_id: str | None = None


class EvidenceUnavailable(RuntimeError):
    """The MCP service failed or produced untrusted evidence."""


class InsufficientMaterial(ValueError):
    """The selected material cannot support the requested quiz."""


@dataclass(frozen=True)
class Claim:
    subject: str
    predicate: str
    source: Passage


class QuizState(TypedDict, total=False):
    sources: list[StudySource]
    query: str
    count: int
    limit: int
    passages: list[Passage]
    questions: list[Question]
    steps: Annotated[list[Step], operator.add]


def normalized(text: str) -> str:
    return " ".join(text.split()).casefold()


PASSAGES = TypeAdapter(list[Passage])


async def retrieve(state: QuizState) -> dict:
    sources = {source.id: source for source in state["sources"]}
    limit = state["limit"]
    try:
        async with asyncio.timeout(6):
            url = os.getenv("EDUCATION_MCP_URL", DEFAULT_MCP_URL)
            async with streamable_http_client(url) as (read, write, _):
                async with ClientSession(read, write) as session:
                    await session.initialize()
                    result = await session.call_tool("search_study_sources", arguments={
                        "sources": [source.model_dump() for source in sources.values()],
                        "query": state["query"],
                        "limit": limit,
                    })
        if result.isError or result.structuredContent is None:
            raise EvidenceUnavailable("MCP tool returned no structured evidence")
        passages = PASSAGES.validate_python(result.structuredContent["result"])
        if len(passages) > limit or any(
            passage.source_id not in sources
            or passage.title != sources[passage.source_id].title
            or " ".join(passage.excerpt.split()) not in " ".join(sources[passage.source_id].content.split())
            for passage in passages
        ):
            raise EvidenceUnavailable("MCP returned an invalid source passage")
    except Exception as error:
        logger.warning("Study evidence retrieval failed: %s", type(error).__name__)
        raise EvidenceUnavailable("资料检索服务暂时不可用，请稍后再试。") from error

    return {
        "passages": passages,
        "steps": [Step(
            name="retrieve",
            detail=f"已通过 MCP 检索 {len(passages)} 段资料（本轮上限 {limit} 段）。",
        )],
    }


def extract_claims(passages: list[Passage]) -> list[Claim]:
    claims = {}
    for passage in passages:
        for text in SENTENCES.split(passage.excerpt):
            sentence = LEADING_MARKER.sub("", " ".join(text.split())).rstrip("。. ")
            match = CHINESE_CLAIM.fullmatch(sentence) if HAN.search(sentence) else ENGLISH_CLAIM.fullmatch(sentence)
            if match is None or len(sentence) > MAX_PROMPT - 20 or BLANK in sentence:
                continue
            subject = match[1].strip()
            predicate = sentence[len(match[1].rstrip()):]
            if (
                not subject[0].isalnum()
                or GENERIC_START.search(subject)
                or len(match[3].strip()) < 5
                or normalized(subject) in normalized(predicate)
            ):
                continue
            claims.setdefault(normalized(subject), Claim(subject, predicate, passage))
    return list(claims.values())


def make_question(question_id: str, claim: Claim, distractors: list[str], correct_index: int) -> Question:
    choices = list(distractors)
    choices.insert(correct_index, claim.subject)
    return Question(
        id=question_id,
        prompt=f"根据资料，补全这句话：{BLANK}{claim.predicate}。",
        options=[Option(id=chr(65 + index), text=choice) for index, choice in enumerate(choices)],
        correct_option_id=chr(65 + correct_index),
        explanation=f"资料《{claim.source.title}》中说明：{claim.subject}{claim.predicate}。",
        source=claim.source,
    )


def source_distractors(claim: Claim, claims: list[Claim]) -> list[str]:
    subject_key = normalized(claim.subject)
    predicate_key = normalized(claim.predicate)
    distractors = [
        other.subject for other in claims
        if bool(HAN.search(other.subject)) == bool(HAN.search(claim.subject))
        and normalized(other.predicate) != predicate_key
        and normalized(other.subject) not in subject_key
        and subject_key not in normalized(other.subject)
        and normalized(other.subject) not in predicate_key
    ]
    return sorted(distractors, key=lambda other: abs(len(other) - len(claim.subject)))


def compose(state: QuizState) -> dict:
    claims = extract_claims(state["passages"])
    questions = []
    for claim in claims:
        distractors = source_distractors(claim, claims)
        if len(distractors) < 3:
            continue
        digest = hashlib.sha256(f"{claim.source.source_id}\n{claim.subject}\n{claim.predicate}".encode()).hexdigest()
        correct_index = int(digest[0], 16) % 4
        questions.append(make_question(f"question-{digest[:16]}", claim, distractors[:3], correct_index))
        if len(questions) == state["count"]:
            break
    return {
        "questions": questions,
        "steps": [Step(name="compose", detail=f"已使用资料中的陈述与术语构造 {len(questions)} 道题。")],
    }


def validate(state: QuizState) -> dict:
    questions = state["questions"]
    passages = state["passages"]
    if len(questions) < state["count"]:
        if state["limit"] < MAX_PASSAGES and len(passages) == state["limit"]:
            return {
                "limit": MAX_PASSAGES,
                "steps": [Step(name="validate", detail="有效题目不足，扩大资料检索范围后重试。")],
            }
        raise InsufficientMaterial("资料不足以生成指定数量、有引用且选项区分明确的题目。请补充资料、换个主题或减少题量。")

    if len({question.id for question in questions}) != len(questions) or any(
        not valid_question(question, passages) for question in questions
    ):
        raise InsufficientMaterial("生成的题目未通过来源和答案校验，请调整资料或换个主题。")
    return {"steps": [Step(name="validate", detail=f"已校验 {len(questions)} 道题的来源、选项和答案。")]}


def valid_question(question: Question, passages: list[Passage]) -> bool:
    options = {option.id: option.text for option in question.options}
    distinct_texts = {normalized(option) for option in options.values()}
    correct = options.get(question.correct_option_id)
    return (
        len(question.options) == len(options) == len(distinct_texts) == 4
        and "" not in distinct_texts
        and bool(correct)
        and question.source in passages
        and question.prompt.count(BLANK) == 1
        and normalized(question.prompt.removeprefix("根据资料，补全这句话：")
                       .replace(BLANK, correct, 1).removesuffix("。")) in normalized(question.source.excerpt)
    )


def after_validation(state: QuizState) -> Literal["retrieve", "__end__"]:
    return "retrieve" if len(state["questions"]) < state["count"] else END


builder = StateGraph(QuizState)
builder.add_node("retrieve", retrieve)
builder.add_node("compose", compose)
builder.add_node("validate", validate)
builder.add_edge(START, "retrieve")
builder.add_edge("retrieve", "compose")
builder.add_edge("compose", "validate")
builder.add_conditional_edges("validate", after_validation)
graph = builder.compile()


async def generate_quiz(sources: list[StudySource], query: str, count: int) -> Quiz:
    state = await graph.ainvoke({"sources": sources, "query": query, "count": count, "limit": max(8, count * 2)})
    return Quiz(questions=state["questions"], steps=state["steps"])
