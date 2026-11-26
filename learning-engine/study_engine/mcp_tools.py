"""Read-only retrieval over evidence supplied by the EchoMind learning engine."""

from __future__ import annotations

import re
from collections import Counter
from dataclasses import dataclass
from math import fsum, log1p
from os import environ
from typing import Annotated, Iterator
from unicodedata import normalize

from mcp.server.fastmcp import FastMCP
from mcp.types import ToolAnnotations
from pydantic import Field
from typing_extensions import TypedDict


MAX_PASSAGE_LENGTH = 600
PARAGRAPH_BREAK = re.compile(r"\r?\n(?:[^\S\r\n]*\r?\n)+")
SENTENCE_END = re.compile(r"[。！？.!?]+(?=\s|[^\x00-\x7f]|$)|\r?\n")
TOKEN = re.compile(r"([\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]+)|([a-z0-9]+)")
STOP_WORDS = frozenset({
    "a", "an", "and", "are", "for", "how", "in", "is", "of", "on", "or", "the", "to", "what", "with",
    "什么", "么是", "是什", "请问", "关于", "怎么", "怎样", "如何", "哪些", "一下", "我的", "我们", "需要",
})

mcp = FastMCP(
    "EchoMind study sources",
    host="127.0.0.1",
    port=int(environ.get("STUDY_MCP_PORT", "8091")),
    streamable_http_path="/mcp",
    stateless_http=True,
    json_response=True,
)


class Source(TypedDict):
    id: Annotated[str, Field(min_length=1, max_length=120)]
    title: Annotated[str, Field(min_length=1, max_length=160)]
    content: Annotated[str, Field(max_length=30_000)]


class Evidence(TypedDict):
    source_id: str
    title: str
    excerpt: str
    passage_index: int


@dataclass(frozen=True)
class Passage:
    evidence: Evidence
    term_counts: Counter[str]
    length: int


def split_passages(content: str) -> Iterator[str]:
    """Split at source paragraphs, then sentence boundaries where possible."""
    for paragraph in PARAGRAPH_BREAK.split(content):
        remainder = paragraph.strip()
        while len(remainder) > MAX_PASSAGE_LENGTH:
            window = remainder[:MAX_PASSAGE_LENGTH]
            start = MAX_PASSAGE_LENGTH // 2
            end = max((match.end() for match in SENTENCE_END.finditer(window, start)), default=0)
            if not end:
                end = max((match.start() for match in re.finditer(r"\s+", window) if match.start() >= start),
                          default=MAX_PASSAGE_LENGTH)
            yield remainder[:end].rstrip()
            remainder = remainder[end:].lstrip()
        if remainder:
            yield remainder


def terms(text: str) -> Iterator[str]:
    """Use adjacent Han characters and case-folded Latin words as terms."""
    folded = normalize("NFKD", text).casefold()
    folded = "".join(character for character in folded if not "\u0300" <= character <= "\u036f")
    for match in TOKEN.finditer(folded):
        han, word = match.groups()
        if han and len(han) > 1:
            yield from (han[index:index + 2] for index in range(len(han) - 1)
                        if han[index:index + 2] not in STOP_WORDS)
        else:
            token = han or word
            if token not in STOP_WORDS:
                yield token


def make_passages(sources: list[Source]) -> list[Passage]:
    passages: list[Passage] = []
    for source in sources:
        title_terms = Counter(terms(source["title"]))
        for index, excerpt in enumerate(split_passages(source["content"]), start=1):
            counts = title_terms + Counter(terms(excerpt))
            evidence: Evidence = {
                "source_id": source["id"], "title": source["title"], "excerpt": excerpt, "passage_index": index,
            }
            passages.append(Passage(evidence, counts, counts.total()))
    return passages


def bm25(passages: list[Passage], query: set[str]) -> list[tuple[float, Passage]]:
    k1 = 1.2
    b = 0.75
    total = len(passages)
    average_length = sum(passage.length for passage in passages) / total or 1.0
    document_frequency = Counter(term for passage in passages for term in passage.term_counts if term in query)
    idf = {
        term: log1p((total - frequency + 0.5) / (frequency + 0.5))
        for term, frequency in sorted(document_frequency.items())
    }

    results: list[tuple[float, Passage]] = []
    for passage in passages:
        normalizer = k1 * (1 - b + b * passage.length / average_length)
        score = fsum(
            weight * frequency * (k1 + 1) / (frequency + normalizer)
            for term, frequency in passage.term_counts.items()
            if (weight := idf.get(term)) is not None
        )
        if score > 0:
            results.append((score, passage))
    return results


@mcp.tool(annotations=ToolAnnotations(readOnlyHint=True, openWorldHint=False))
def search_study_sources(
    sources: Annotated[list[Source], Field(max_length=26)],
    query: Annotated[str, Field(max_length=2_000)],
    limit: Annotated[int, Field(ge=1, le=32)] = 6,
) -> list[Evidence]:
    """Rank passages from supplied study sources using the learner's query.

    An empty query samples across sources in their supplied order. Excerpts are
    literal source text, and passage indices are one-based within a source.
    """
    passages = make_passages(sources)
    if not passages:
        return []

    query_terms = set(terms(query))
    if not query_terms:
        passages.sort(key=lambda passage: passage.evidence["passage_index"])
        return [passage.evidence for passage in passages[:limit]]

    ranked = sorted(bm25(passages, query_terms), key=lambda result: -result[0])
    return [passage.evidence for _, passage in ranked[:limit]]


def main() -> None:
    mcp.run(transport="streamable-http")


if __name__ == "__main__":
    main()
