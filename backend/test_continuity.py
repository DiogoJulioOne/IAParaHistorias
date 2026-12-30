import asyncio
from pathlib import Path
import json
import subprocess
import sys
import unittest
from uuid import uuid4

import httpx
from fastapi.testclient import TestClient
from continuity import Generation, ContinuityManager, intent
from main import app, generate, providers
from unittest.mock import patch


def request(story=1, text="Lia encontrou a chave de âmbar."):
    return dict(version=1, story_id=story, generation_id=str(uuid4()), mode="Autor",
                task="Conversa", provider="Gemini", user_message="continue",
                client_canon_rev=3, client_working_rev=8, context_limit=2000,
                scene_state=dict(story_id=story, active_chapter_id=19, chapter_title="A porta",
                                 location="Torre", last_excerpt=text, canon_rev=3, working_rev=8),
                style=dict(title="A ponte", genre="", writing="", summary=""),
                memory_candidates=[], recent_excerpts=[])


class TestTransport:
    async def stream(self, request):
        yield {"text": request.context}
        await asyncio.sleep(0.01)
        yield {"input": 0, "output": 0}


class ContinuityTests(unittest.TestCase):
    def test_swagger(self):
        with patch.dict(providers, Gemini=TestTransport()), TestClient(app) as client:
            for path in ("/stream", "/v1/stream"):
                body = app.openapi()["paths"][path]["post"]["requestBody"]["content"]["application/json"]
                example = body["examples"]["gemini"]["value"]
                self.assertEqual(client.post(path, json=example).status_code, 200)
                self.assertEqual(client.post(path, json={}).status_code, 422)

    def test_commands(self):
        for message in ("Continue.", "Pode seguir.", "Escreva mais.", "Continue de onde paramos.",
                        "Faça ele responder."):
            self.assertEqual(intent(message, "Conversa"), "continue")
        self.assertEqual(intent("Próximo capítulo.", "Escrever"), "next_chapter")
        self.assertEqual(intent("continue", "Planejar"), "normal")
        self.assertEqual(intent("O que você sugere?", "Conversa"), "normal")

    def test_isolation_and_limits(self):
        with TestClient(app) as client:
            for mutation in ({"story_id": 2}, {"client_canon_rev": 1}, {"client_working_rev": 7}, {"context_limit": 0},
                             {"memory_candidates": [dict(story_id=2, entry_id=3, kind="Memória",
                                                         status="Aprovada", text="Outro livro")]}):
                self.assertEqual(client.post("/v1/stream", json=request() | mutation).status_code, 422)
            self.assertEqual(client.post("/v1/stream", content=b"x" * (4 * 1024 * 1024 + 1)).status_code, 413)
        _, context = ContinuityManager().prepare(Generation(**request(text="x" * 3900 + "fim")))
        self.assertLessEqual(len(context), 2000)
        self.assertIn("fim", context)

    def test_restart_and_stream(self):
        script = """import sys, json
from fastapi.testclient import TestClient
from main import app, providers
from test_continuity import TestTransport
providers["Gemini"] = TestTransport()
with TestClient(app) as client:
    result = client.post('/v1/stream', json=json.load(sys.stdin))
    result.raise_for_status()
    sys.stdout.buffer.write(result.content)
"""
        def run(data):
            output = subprocess.check_output([sys.executable, "-c", script],
                                             cwd=Path(__file__).resolve().parent, input=json.dumps(data).encode())
            events = [json.loads(line) for line in output.splitlines()]
            self.assertEqual(events[0]["type"], "meta")
            self.assertEqual([e["type"] for e in events[-2:]], ["state_patch", "done"])
            self.assertTrue(all(e["story_id"] == data["story_id"] and
                                e["generation_id"] == data["generation_id"] for e in events))
            return "".join(e["text"] for e in events if e["type"] == "delta")
        first = run(request())
        self.assertIn("âmbar", first)
        self.assertIn("Torre", first)
        self.assertEqual(run(request()), first)
        second = run(request(2, "Pedro perdeu a bússola."))
        self.assertIn("bússola", second)
        self.assertNotIn("âmbar", second)


class StreamTests(unittest.IsolatedAsyncioTestCase):
    async def test_cancel(self):
        mock = patch.dict(providers, Gemini=TestTransport())
        mock.start()
        self.addCleanup(mock.stop)
        stream = generate(Generation(**request()))
        self.assertEqual((await anext(stream))["type"], "meta")
        self.assertEqual((await anext(stream))["type"], "delta")
        task = asyncio.create_task(anext(stream))
        await asyncio.sleep(0)
        task.cancel()
        with self.assertRaises(asyncio.CancelledError):
            await task
        with self.assertRaises(StopAsyncIteration):
            await anext(stream)
