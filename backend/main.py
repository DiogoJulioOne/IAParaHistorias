"""Motor sem estado. O Android seleciona os dados da obra antes de cada chamada."""
import json
import os
from narrative import Request, Provider, instructions, user_content
from gemini import Gemini

import httpx
from fastapi import FastAPI, Request as HttpRequest, Body
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from contextlib import aclosing
import logging

from continuity import ContinuityManager, Generation
from fastapi.responses import StreamingResponse


app = FastAPI()
log = logging.getLogger("uvicorn.error")
MAX_BODY = 4 * 1024 * 1024


@app.middleware("http")
async def limit_body(request: HttpRequest, call_next):
    if request.method == "POST":
        if int(request.headers.get("content-length", "0")) > MAX_BODY or len(await request.body()) > MAX_BODY:
            return JSONResponse({"detail": "Solicitação muito grande"}, 413)
    return await call_next(request)


@app.exception_handler(RequestValidationError)
async def validation_error(request: HttpRequest, exc: RequestValidationError):
    errors = [{"campo": ".".join(map(str, e["loc"])), "tipo": e["type"]} for e in exc.errors()]
    log.warning("Contrato inválido em %s: %s", request.url.path, [e["tipo"] for e in errors])
    return JSONResponse({"detail": errors}, 422)
MODELS = {"Sonnet": "claude-sonnet-5-6", "Opus": "claude-opus-5-6", "Haiku": "claude-haiku-5-5"}


class Claude:
    async def stream(self, request: Request):
        key = os.getenv("ANTHROPIC_API_KEY")
        if not key:
            yield {"error": "Configure ANTHROPIC_API_KEY no servidor."}
            return
        system = instructions(request)
        content = user_content(request)
        payload = dict(model=MODELS[request.model], system=system, stream=True,
                       max_tokens=min(128000, max(4096, request.words * 4 + 2048)),
                       messages=[{"role": "user", "content": content}])
        headers = {"x-api-key": key, "anthropic-version": "2023-06-01"}
        usage = {"input": 0, "output": 0}
        async with httpx.AsyncClient(timeout=120) as client:
            async with client.stream("POST", "https://api.anthropic.com/v1/messages",
                                     headers=headers, json=payload) as response:
                if response.is_error:
                    yield {"error": f"Anthropic retornou HTTP {response.status_code}."}
                    return
                async for line in response.aiter_lines():
                    if not line.startswith("data: "):
                        continue
                    event = json.loads(line[6:])
                    kind = event["type"]
                    if kind == "message_start":
                        usage["input"] = event["message"]["usage"]["input_tokens"]
                    elif kind == "content_block_delta" and event["delta"]["type"] == "text_delta":
                        yield {"text": event["delta"]["text"]}
                    elif kind == "message_delta":
                        usage["output"] = event["usage"]["output_tokens"]
                        if event["delta"].get("stop_reason") == "max_tokens":
                            yield {"error": "Limite de saída atingido. Texto parcial preservado."}
                    elif kind == "error":
                        yield {"error": "Geração interrompida pelo provedor."}
                        return
                    elif kind == "message_stop":
                        yield usage
                        return
                yield {"error": "Conexão encerrada antes do fim."}


providers: dict[str, Provider] = {"Gemini": Gemini(), "Gemini 3.6 Flash": Gemini(), **dict.fromkeys(MODELS, Claude())}


@app.post("/stream")
async def stream(request: Request = Body(openapi_examples={"gemini": {"value": {
    "model": "Gemini", "mode": "Conversa", "prompt": "Teste de transporte",
    "context": "Registros de demonstração", "narrative": "Autor"
}}})):
    async def events():
        try:
            async for event in providers[request.model].stream(request):
                yield json.dumps(event, ensure_ascii=False) + "\n"
        except (httpx.HTTPError, ValueError, KeyError):
            yield '{"error":"Falha de comunicação com o provedor."}\n'
    return StreamingResponse(events(), media_type="application/x-ndjson")

manager = ContinuityManager()


async def generate(request: Generation):
    identity = {"generation_id": request.generation_id, "story_id": request.story_id}
    base = dict(identity, base_canon_rev=request.client_canon_rev,
                base_working_rev=request.client_working_rev)
    command, context = manager.prepare(request)
    yield dict(base, type="meta", intent=command, context=context, provider=request.provider)
    provider_request = Request(narrative=request.mode, mode=request.task, model=request.provider,
                               prompt=request.user_message, context=context, words=request.words,
                               source=request.source, viewer=request.viewer, intent=command,
                               scene=request.scene_state)
    emitted = False
    try:
        async with aclosing(providers[request.provider].stream(provider_request)) as stream:
            async for event in stream:
                if "error" in event:
                    yield dict(identity, type="error", code=event.get("code", "GENERATION_ERROR"),
                               message=event["error"], retryable=event.get("retryable", False))
                    return
                if event.get("text"):
                    emitted |= bool(event["text"].strip())
                    yield dict(identity, type="delta", text=event["text"])
                if "input" in event and emitted:
                    # O texto permanece no editor. Apenas metadados explícitos podem ser propostos.
                    yield dict(base, type="state_patch", scene_state={"story_id": request.story_id,
                               "active_chapter_id": request.scene_state.active_chapter_id})
                    yield dict(identity, type="done", finish_reason="stop", usage=event)
                    return
    except (httpx.HTTPError, ValueError, KeyError):
        yield dict(identity, type="error", code="GENERATION_ERROR", retryable=True)
        return
    yield dict(identity, type="error", code="INCOMPLETE", retryable=True)


EXAMPLE = {
    "version": 1, "story_id": 1, "generation_id": "b19e0dc9-5d1b-4a43-98ef-927daa7c1147",
    "mode": "Autor", "task": "Conversa", "provider": "Gemini", "user_message": "continue",
    "client_canon_rev": 0, "client_working_rev": 1,
    "scene_state": {"story_id": 1, "canon_rev": 0, "working_rev": 1, "last_excerpt": "A chuva parou."},
    "style": {"title": "Demonstração", "genre": "", "writing": "", "summary": "", "opening": ""},
    "memory_candidates": [], "recent_excerpts": [], "context_limit": 16000,
}


@app.post("/v1/stream")
async def versioned_stream(request: Generation = Body(openapi_examples={"gemini": {"value": EXAMPLE}})):
    async def events():
        async with aclosing(generate(request)) as stream:
            async for event in stream:
                yield json.dumps(event, ensure_ascii=False) + "\n"

    return StreamingResponse(events(), media_type="application/x-ndjson")
