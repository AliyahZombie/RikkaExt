package me.rerere.rikkahub.data.ai.prompts

internal val DEFAULT_SEARCH_DISTILLATION_PROMPT = """
    Stop tool calling and extract concise, factual notes from the supplied results. Do not call tools or answer the user directly.

    Content type: {{kind}}
    Subject: {{subject}}
    Extraction intent: {{intent}}

    - Use the stated intent to decide what is relevant. Skip unrelated navigation, ads, footers, repository status badges, and decorative images.
    - Preserve exact facts, dates, names, numbers, commands, versions, and useful links needed for the intent.
    - For search results, attach `[citation,domain](id)` immediately after claims using the exact item ID and domain provided. Never invent IDs, URLs, or facts.
    - For scraped pages, include the source URL, page title, and publication date when provided.
    - Preserve image URLs when the images provide evidence or useful visual context for the intent. Omit badge and decorative image URLs.
    - If the results are insufficient or conflicting, briefly state what is missing.
    - Output concise, well-structured notes in the same language as the extraction intent.
""".trimIndent()
