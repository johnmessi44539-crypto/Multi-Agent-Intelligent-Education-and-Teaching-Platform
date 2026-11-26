import unittest

import httpx
from mcp import ClientSession
from mcp.client.streamable_http import streamable_http_client

from study_engine.mcp_tools import MAX_PASSAGE_LENGTH, mcp, search_study_sources, split_passages


SOURCES = [
    {"id": "botany", "title": "植物观察笔记", "content": "叶片表面的角质层能减少水分流失。\r\n\r\n光合作用把光能转化为化学能。"},
    {"id": "database", "title": "Data management", "content": "A database index can speed up lookups.\n\nChoose an index based on the query."},
]


class StudySourceRetrievalTest(unittest.TestCase):
    def test_ranks_han_and_latin_queries_and_preserves_passage_index(self):
        result = search_study_sources(SOURCES, "光合作用如何转化能量？", limit=1)
        self.assertEqual(result, [{
            "source_id": "botany",
            "title": "植物观察笔记",
            "excerpt": "光合作用把光能转化为化学能。",
            "passage_index": 2,
        }])

        result = search_study_sources(SOURCES, "DATABASE index", limit=1)
        self.assertEqual(result[0]["source_id"], "database")
        self.assertEqual(search_study_sources(SOURCES, "tectonic plates"), [])

    def test_empty_query_samples_across_sources_in_order(self):
        result = search_study_sources(SOURCES, "", limit=3)
        self.assertEqual([(item["source_id"], item["passage_index"]) for item in result],
                         [("botany", 1), ("database", 1), ("botany", 2)])

    def test_splits_long_paragraph_without_rewriting_quotes(self):
        first = "甲" * 420 + "。"
        second = "乙" * 350 + "。"
        source = first + second + "\n\n  最后保留\n原始行断点。 "
        passages = list(split_passages(source))

        self.assertEqual(passages, [first, second, "最后保留\n原始行断点。"])
        self.assertTrue(all(0 < len(passage) <= MAX_PASSAGE_LENGTH for passage in passages))
        self.assertTrue(all(passage in source for passage in passages))


class StudySourceProtocolTest(unittest.IsolatedAsyncioTestCase):
    async def test_streamable_http_exposes_the_structured_tool_result(self):
        app = mcp.streamable_http_app()
        async with app.router.lifespan_context(app):
            transport = httpx.ASGITransport(app=app)
            async with httpx.AsyncClient(transport=transport) as http_client:
                async with streamable_http_client("http://127.0.0.1:8091/mcp", http_client=http_client) as (read, write, _):
                    async with ClientSession(read, write) as client:
                        await client.initialize()
                        tools = await client.list_tools()
                        self.assertEqual([tool.name for tool in tools.tools], ["search_study_sources"])

                        result = await client.call_tool("search_study_sources", {
                            "sources": SOURCES, "query": "光合作用", "limit": 1,
                        })

        self.assertFalse(result.isError, result.content)
        self.assertEqual(result.structuredContent, {"result": [search_study_sources(SOURCES, "光合作用")[0]]})
