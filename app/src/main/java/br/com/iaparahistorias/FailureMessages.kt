package br.com.iaparahistorias

fun failureMessage(reason: Failure) = when (reason) {
        Failure.MISSING_KEY -> "Na tela inicial, toque em Conectar Gemini para configurar a chave."
        Failure.INVALID_KEY -> "Chave inválida. Confira a chave no Google AI Studio."
        Failure.PERMISSION -> "Este projeto não tem permissão para usar o Gemini."
        Failure.MODEL -> "Modelo indisponível. Valide a chave para consultar as alternativas."
        Failure.QUOTA -> "Limite de uso atingido. Aguarde antes de tentar novamente."
        Failure.UNAVAILABLE -> "Serviço temporariamente indisponível. Tente novamente mais tarde."
        Failure.CONNECTION -> "Não foi possível conectar. Confira a internet."
        Failure.TIMEOUT -> "O Gemini demorou para responder. Tente novamente."
        Failure.INTERRUPTED -> "A resposta foi interrompida."
        Failure.EMPTY -> "O Gemini não retornou texto."
        Failure.BLOCKED -> "O Gemini bloqueou a resposta."
        Failure.LIMIT -> "A resposta atingiu o limite de geração."
        Failure.STORAGE -> "Não foi possível acessar a chave protegida neste aparelho."
        Failure.INVALID_RESPONSE -> "O Gemini retornou uma resposta inválida."
    }
