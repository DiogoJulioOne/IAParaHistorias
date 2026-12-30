import os
import unittest
from unittest.mock import patch

import httpx
from main import Request, Claude
from pydantic import ValidationError


class EngineTests(unittest.IsolatedAsyncioTestCase):
    def request(self, **kwargs):
        return Request(prompt="Aproximo-me do portão", context="A ponte está fechada.",
                       mode="Conversa", model="Gemini", **kwargs)

    async def test_unknown_provider(self):
        with self.assertRaises(ValidationError):
            self.request().model_validate({**self.request().model_dump(), "model": "desconhecido"})

    async def test_connection_failure(self):
        from main import stream
        with patch.dict(os.environ, {"ANTHROPIC_API_KEY": "test"}):
            with patch.object(httpx.AsyncClient, "stream", side_effect=httpx.ConnectError("offline")):
                response = await stream(self.request().model_copy(update={"model": "Sonnet"}))
                events = [e async for e in response.body_iterator]
                self.assertEqual(len(events), 1)
                self.assertIn("error", events[0])

    async def test_missing_key(self):
        with patch.dict(os.environ, {"ANTHROPIC_API_KEY": ""}):
            events = [e async for e in Claude().stream(self.request().model_copy(update={"model": "Sonnet"}))]
            self.assertIn("error", events[0])
