"""Contratos de continuidade. Cada solicitação é autossuficiente."""
import re
import unicodedata
from typing import Annotated, Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, model_validator

Id = Annotated[int, Field(gt=0, le=2**63 - 1)]
Revision = Annotated[int, Field(ge=0, le=2**63 - 1)]
Short = Annotated[str, Field(max_length=250)]


class Scoped(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)
    story_id: Id


class SceneState(Scoped):
    active_chapter_id: Id | None = None
    scene_index: Revision = 0
    location: Short = ""
    pov_mode: Short = ""
    present_character_ids: list[Id] = Field(default_factory=list, max_length=32)
    immediate_goal: Short = ""
    open_conflicts: list[Short] = Field(default_factory=list, max_length=12)
    narrative_hooks: list[Short] = Field(default_factory=list, max_length=12)
    last_excerpt: str = Field(default="", max_length=4000)
    chapter_title: Short = ""
    chapter_status: Short = ""
    canon_rev: Revision
    working_rev: Revision
    updated_at: Revision = 0


class Candidate(Scoped):
    entry_id: Id
    kind: Short
    status: Short
    text: str = Field(max_length=1500)


class Style(BaseModel):
    model_config = ConfigDict(extra="forbid")
    title: Short
    genre: Short
    writing: str = Field(max_length=2000)
    summary: str = Field(max_length=2000)
    opening: str = Field(default="", max_length=4000)


class Generation(Scoped):
    version: Literal[1]
    generation_id: Annotated[str, Field(min_length=36, max_length=36)]
    mode: Literal["Autor", "Narrador", "Imersivo"]
    task: Literal["Abertura", "Conversa", "Planejar", "Analisar", "Escrever", "Reescrever", "Trecho", "Memória"]
    provider: Literal["Sonnet", "Opus", "Haiku", "Gemini", "Gemini 3.6 Flash"]
    user_message: str = Field(min_length=1, max_length=100000)
    client_canon_rev: Revision
    client_working_rev: Revision
    scene_state: SceneState
    style: Style
    recent_excerpts: list[Candidate] = Field(max_length=12)
    memory_candidates: list[Candidate] = Field(max_length=96)
    context_limit: int = Field(ge=2000, le=200000)
    source: str = Field(default="", max_length=500000)
    viewer: Short = ""
    words: int = Field(default=1500, ge=1, le=30000)

    @model_validator(mode="after")
    def verify_scope(self):
        if str(UUID(self.generation_id)) != self.generation_id or not self.user_message.strip():
            raise ValueError("Identificador ou mensagem inválida")
        state = self.scene_state
        if (state.canon_rev, state.working_rev) != (self.client_canon_rev, self.client_working_rev):
            raise ValueError("Revisões incompatíveis")
        for item in [state, *self.recent_excerpts, *self.memory_candidates]:
            if item.story_id != self.story_id:
                raise ValueError("Dados de outra história")
        return self


def intent(message: str, task: str) -> str:
    if task not in ("Conversa", "Escrever"):
        return "normal"
    normalized = unicodedata.normalize("NFD", message.lower())
    command = " ".join(re.findall("[a-z]+", re.sub(r"[\u0300-\u036f]", "", normalized)))
    if command in {"continue", "pode seguir", "escreva mais", "continue de onde paramos",
                   "faca ele responder", "faca ela responder", "prossiga", "continue a cena"}:
        return "continue"
    if command in {"proximo capitulo", "escreva o proximo capitulo", "novo capitulo"}:
        return "next_chapter"
    return "normal"


class ContinuityManager:
    def prepare(self, request: Generation):
        state = request.scene_state
        command = "opening" if request.task == "Abertura" else intent(request.user_message, request.task)
        limit = request.context_limit
        parts = []
        used = 0

        def add(value: str, ceiling: int):
            nonlocal used
            if value and used < ceiling:
                line = (value + "\n")[:ceiling - used]
                parts.append(line)
                used += len(line)

        style = request.style
        add(f"Obra: {style.title} · {request.mode} · {style.genre}", limit // 10)
        add(f"Ponto de partida: {style.opening}", limit * 3 // 10)
        add(f"Estilo e preferências: {style.writing}", limit * 4 // 10)
        add(f"Sinopse (premissa e planos, não fatos ocorridos): {style.summary}", limit // 2)
        if state.last_excerpt:
            add(f"Ponto de interrupção · {state.chapter_title} · cena {state.scene_index} [{state.chapter_status}]\n"
                + state.last_excerpt[-min(4000, limit // 4):], limit * 3 // 4)
        details = [state.location, state.pov_mode, state.immediate_goal, *state.open_conflicts,
                   *state.narrative_hooks]
        if state.present_character_ids:
            details.append("Personagens presentes " + str(state.present_character_ids))
        add(" · ".join(filter(None, details)), limit * 4 // 5)
        # Reserva espaço para os turnos mais recentes antes de preencher com memórias.
        history = [f"{item.kind} [{item.status}] {item.text}" for item in request.recent_excerpts]
        history_text = "\n".join(history)[-(limit // 5):]
        def priority(item):
            if item.kind in {"Universo", "Regras", "Meu personagem"}:
                return 0
            if item.kind in {"Personagens", "Relacionamentos", "Planejamento", "Arcos"}:
                return 1
            return 2

        for item in sorted(request.memory_candidates, key=priority):
            if item.status == "Descartada":
                continue
            label = "Plano futuro" if item.kind in ("Planejamento", "Arcos") else item.kind
            add(f"{label} #{item.entry_id} [{item.status}] {item.text}", limit - len(history_text) - 1)
        add(history_text, limit)
        return command, "".join(parts)
