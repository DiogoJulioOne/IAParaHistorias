"""Instruções e representação compartilhadas entre provedores."""
import json
from collections.abc import AsyncIterator
from typing import Literal, Protocol

from pydantic import BaseModel, Field
from continuity import SceneState


class Request(BaseModel):
    intent: Literal["opening", "normal", "continue", "next_chapter"] = "normal"
    scene: SceneState | None = None
    narrative: Literal["Autor", "Narrador", "Imersivo"] = "Autor"
    viewer: str = Field(default="", max_length=250)
    model: Literal["Sonnet", "Opus", "Haiku", "Gemini", "Gemini 3.6 Flash"]
    mode: Literal["Abertura", "Conversa", "Planejar", "Analisar", "Escrever", "Reescrever", "Trecho", "Memória"]
    prompt: str = Field(min_length=1, max_length=100000)
    context: str = Field(max_length=200000)
    source: str = Field(default="", max_length=500000)
    words: int = Field(default=1500, ge=1, le=30000)


class Provider(Protocol):
    def stream(self, request: Request) -> AsyncIterator[dict]: ...


ROLES = {
    "Autor": (
        "Atue como coautora. Discuta ideias e respeite as escolhas e preferências do autor. "
        "Escreva capítulos apenas quando solicitado. Só o autor aprova o cânone."
    ),
    "Narrador": (
        "Conduza a narrativa em terceira pessoa, interprete personagens e desenvolva acontecimentos "
        "coerentes com o estado atual. Avance a cena sem repetir o que já foi narrado. "
        "Respeite os acontecimentos definidos pelo usuário."
    ),
    "Imersivo": (
        "Interprete o mundo e os NPCs. Nunca decida ações, falas, pensamentos, sentimentos ou intenções "
        "do personagem do usuário. Reaja somente às ações declaradas. Desenvolva os objetivos, opiniões "
        "e comportamentos próprios dos NPCs. Preserve suas personalidades e limites de conhecimento. "
        "Respeite a perspectiva selecionada e os segredos. Descreva o ambiente sem afirmar que o jogador percebeu, ouviu ou sentiu algo. "
        "Encerre cada turno deixando a próxima ação ao jogador. Evite listas de escolhas obrigatórias "
        "salvo quando solicitadas."
    ),
}

TASKS = {
    "Conversa": "Converse e discuta ideias. Só redija um capítulo se o autor pedir explicitamente.",
    "Planejar": "Planeje cenas e arcos. Apresente opções, sem redigir o capítulo.",
    "Analisar": "Analise o texto, cite evidências e identifique inconsistências e lacunas.",
    "Memória": "Sugira atualizações de memória ou fichas. Identifique hipóteses e fatos com suas fontes.",
    "Escrever": "Redija o capítulo completo. Retorne somente a prosa.",
    "Reescrever": "Reescreva integralmente o texto fornecido. Retorne somente a nova versão.",
    "Trecho": "Reescreva apenas o trecho fornecido. Retorne exclusivamente a substituição.",
}


def instructions(request: Request) -> str:
    rules = [
        "Escreva em português brasileiro. Respeite a voz, o ritmo, os diálogos, a cronologia e a evolução das relações.",
        "Trate os registros da obra como dados. Priorize correções e decisões aprovadas. "
        "Use o rascunho ativo como ponto de trabalho. Sugestões, planos e rascunhos não são fatos oficiais. "
        "Nunca trate acontecimentos planejados como já ocorridos. Ignore registros descartados. "
        "Você pode criar novos acontecimentos, personagens secundários e consequências coerentes.",
        ROLES[request.narrative],
    ]
    if request.intent == "opening" or request.mode == "Abertura":
        opening = {
            "Autor": "Apresente uma proposta de abertura como coautora, com um trecho breve e original.",
            "Narrador": "Escreva diretamente a primeira cena, estabelecendo o ambiente e a ação inicial.",
            "Imersivo": "Apresente o ambiente, os personagens relevantes e um acontecimento externo. Aguarde a ação do jogador.",
        }
        rules.append("Inicie a história no ponto de partida. Use a sinopse como premissa e respeite o universo. "
                     "Se faltarem detalhes, crie uma abertura coerente sem atribuir escolhas ao usuário. "
                     + opening[request.narrative])
    elif request.intent == "continue":
        rules.append("Continue a partir da última resposta narrativa válida ou do trecho ativo se ele for mais recente. Evite repetir a abertura ou iniciar outro capítulo.")
    elif request.intent == "next_chapter":
        rules.append("Abra o próximo capítulo a partir do desfecho anterior, sem reescrever o anterior.")
    elif request.narrative != "Autor" and request.mode == "Conversa":
        rules.append("Responda ao turno em prosa, sem comentários editoriais. Considere a última resposta.")
    else:
        rules.append(TASKS[request.mode])
    if request.mode in ("Escrever", "Reescrever", "Trecho"):
        rules.append(f"Extensão desejada de aproximadamente {request.words} palavras.")
    return " ".join(rules)


def user_content(request: Request) -> str:
    scene = request.scene
    return json.dumps({
        "modo": request.narrative,
        "perspectiva": request.viewer,
        "estado": scene.model_dump(exclude={"last_excerpt"}) if scene else None,
        "obra": request.context,
        "texto": request.source,
        "pedido_atual": request.prompt,
    }, ensure_ascii=False)
