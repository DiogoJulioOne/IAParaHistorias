import asyncio
import json
import os
import unittest
from unittest.mock import patch

import httpx

from continuity import Generation
from gemini import Gemini
from main import generate, providers
from test_continuity import request


def packet(text="", reason=None, **extra):
    candidate = {"content": {"parts": [{"text": text}]}}
    if reason:
        candidate["finishReason"] = reason
    return {"candidates": [candidate], **extra}


def sse(*events):
    return "".join("data: " + json.dumps(event) + "\n\n" for event in events)


class GeminiTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        credentials = patch.dict(os.environ, GEMINI_API_KEY="fake-only", GEMINI_FREE_TIER_CONFIRMED="1",
                                 GEMINI_MODEL="gemini-3.8-flash")
        credentials.start()
        self.addCleanup(credentials.stop)
        self.calls = []
        self.response = httpx.Response(200, text=sse(packet("A ponte "), packet("se abriu.", "STOP",
            usageMetadata={"promptTokenCount": 35, "candidatesTokenCount": 8, "thoughtsTokenCount": 3})))

        def handler(req):
            self.calls.append(req)
            if isinstance(self.response, Exception):
                raise self.response
            return self.response

        self.fake = Gemini(httpx.MockTransport(handler))
        selected = patch.dict(providers, {"Gemini": self.fake, "Gemini 3.6 Flash": self.fake})
        selected.start()
        self.addCleanup(selected.stop)

    async def generate(self, **changes):
        data = request() | {"provider": "Gemini"} | changes
        return [event async for event in generate(Generation(**data))]

    async def test_stream_and_selection(self):
        events = await self.generate()
        self.assertEqual([e["type"] for e in events], ["meta", "delta", "delta", "state_patch", "done"])
        self.assertEqual(events[-1]["usage"], {"input": 35, "output": 11})
        req = self.calls[0]
        self.assertEqual(req.headers["x-goog-api-key"], "fake-only")
        self.assertNotIn("fake-only", str(req.url))
        self.assertEqual(req.url.path, "/v1beta/models/gemini-3.8-flash:streamGenerateContent")
        self.assertEqual(req.url.params["alt"], "sse")
        self.assertNotIn("fake-only", str(events))
        self.assertNotIn("Simulado", providers)
        self.assertEqual(len(self.calls), 1)

    async def test_credentials_and_opt_in(self):
        for setting, code in [("GEMINI_API_KEY", "MISSING_KEY"), ("GEMINI_FREE_TIER_CONFIRMED", "FREE_TIER")]:
            with patch.dict(os.environ, {setting: ""}):
                self.assertEqual((await self.generate())[-1]["code"], code)
        self.assertFalse(self.calls)

    async def test_error_paths(self):
        cases = [
            (httpx.Response(400, text="fake-only"), "AUTH"),
            (httpx.Response(403), "AUTH"),
            (httpx.Response(404), "MODEL"),
            (httpx.Response(429), "QUOTA"),
            (httpx.Response(503), "UNAVAILABLE"),
            (httpx.ReadTimeout("timeout"), "TIMEOUT"),
            (httpx.ReadError("disconnected"), "CONNECTION"),
            (httpx.Response(200, text=sse(packet("Parcial"))), "INCOMPLETE"),
            (httpx.Response(200, text=sse(packet("", "STOP"))), "EMPTY"),
            (httpx.Response(200, text=sse(packet("Parcial"), packet("", "MAX_TOKENS"))), "TOKEN_LIMIT"),
            (httpx.Response(200, text=sse(packet("", "SAFETY"))), "BLOCKED"),
            (httpx.Response(200, text=sse({"promptFeedback": {"blockReason": "SAFETY"}})), "BLOCKED"),
            (httpx.Response(200, text="data: {\n\n"), "INCOMPLETE"),
        ]
        for response, code in cases:
            with self.subTest(code=code):
                self.response = response
                events = await self.generate()
                self.assertEqual(events[-1]["code"], code)
                self.assertEqual(events[-1]["type"], "error")
                self.assertNotIn("fake-only", str(events))
                self.assertFalse(any(e["type"] in ("done", "state_patch") for e in events))
        self.assertEqual(len(self.calls), len(cases))

    async def test_cancel_and_disconnect(self):
        class Body(httpx.AsyncByteStream):
            closed = False

            async def __aiter__(self):
                yield sse(packet("Parcial")).encode()
                await asyncio.sleep(0)
                raise httpx.ReadError("desconectado")

            async def aclose(self):
                self.closed = True

        for cancel in (False, True):
            body = Body()
            self.response = httpx.Response(200, stream=body)
            stream = generate(Generation(**(request() | {"provider": "Gemini"})))
            self.assertEqual((await anext(stream))["type"], "meta")
            self.assertEqual((await anext(stream))["text"], "Parcial")
            if cancel:
                task = asyncio.create_task(anext(stream))
                await asyncio.sleep(0)
                task.cancel()
                with self.assertRaises(asyncio.CancelledError):
                    await task
            else:
                self.assertEqual((await anext(stream))["code"], "CONNECTION")
            with self.assertRaises(StopAsyncIteration):
                await anext(stream)
            self.assertTrue(body.closed)

    async def test_narrative_contract(self):
        def entry(kind, status, text):
            return dict(story_id=1, entry_id=4, kind=kind, text=text, status=status)

        first = await self.generate(mode="Imersivo", user_message="Cheguei ao castelo.")
        previous = "".join(e["text"] for e in first if e["type"] == "delta")
        self.response = httpx.Response(200, text=sse(packet("O guarda recua.", "STOP")))
        await self.generate(mode="Imersivo", user_message="Abram a ponte.",
                            recent_excerpts=[entry("Gemini", "Sugestão da IA", previous)],
                            memory_candidates=[entry("Personagens", "Aprovada", "Guarda ríspido e desconfiado"),
                                               entry("Planejamento", "Em discussão", "A futura coroação")])
        payload = json.loads(self.calls[-1].content)
        rules = payload["systemInstruction"]["parts"][0]["text"]
        content = json.loads(payload["contents"][0]["parts"][0]["text"])
        self.assertEqual(content["pedido_atual"], "Abram a ponte.")
        self.assertIn(previous, content["obra"])
        self.assertIn("Guarda ríspido", content["obra"])
        self.assertIn("Em discussão", content["obra"])
        self.assertIn("Nunca trate acontecimentos planejados", rules)
        self.assertIn("Nunca decida ações, falas, pensamentos, sentimentos", rules)
        self.assertIn("próxima ação ao jogador", rules)
        self.assertIn("Lia encontrou", content["obra"])
        self.assertEqual(content["estado"]["active_chapter_id"], 19)
        await self.generate(mode="Imersivo", user_message="Encaro o guarda em silêncio.")
        await self.generate(mode="Autor", user_message="Vamos discutir uma ideia.", task="Planejar")
        await self.generate(mode="Autor", task="Escrever", user_message="Escreva o capítulo")
        await self.generate(mode="Narrador", user_message="O rei chegou.")
        prompts = [json.loads(call.content)["systemInstruction"]["parts"][0]["text"] for call in self.calls]
        self.assertIn("sem redigir o capítulo", prompts[-3])
        self.assertIn("Redija o capítulo completo", prompts[-2])
        self.assertIn("terceira pessoa", prompts[-1])

    async def test_opening_and_explicit_model_selection(self):
        data = request()
        data["style"].update(opening="Uma bióloga recebe um envelope", title="Marés", summary="Mistério",
                             genre="Drama", writing="Frases curtas")
        data["scene_state"]["last_excerpt"] = ""
        data.update(task="Abertura", mode="Imersivo", provider="Gemini 3.6 Flash", user_message="Iniciar")
        events = await self.generate(**data)
        self.assertEqual(events[0]["intent"], "opening")
        self.assertEqual(events[0]["provider"], "Gemini 3.6 Flash")
        self.assertIn("gemini-3.6-flash", self.calls[-1].url.path)
        body = json.loads(self.calls[-1].content)
        text = body["contents"][0]["parts"][0]["text"]
        for field in data["style"].values():
            self.assertIn(field, text)
        self.assertIn("Aguarde a ação do jogador", body["systemInstruction"]["parts"][0]["text"])
        self.assertEqual(events[-1]["type"], "done")

    async def test_multiple_stories(self):
        for story, text in [(1, "Farol"), (2, "Castelo")]:
            await self.generate(**(request(story, text) | {"provider": "Gemini"}))
        self.assertNotIn("Farol", self.calls[1].content.decode())
        self.assertIn("Castelo", self.calls[1].content.decode())
