# Chat with PDFs — A RAG (Retrieval-Augmented Generation) System

Upload PDF documents and ask natural-language questions about their content. The system retrieves relevant excerpts via hybrid semantic + keyword search and generates grounded, cited answers using an LLM — with guardrails against hallucination, multi-turn conversation, cross-document synthesis, and a PDF viewer with clickable citations.

This is a classic RAG architecture, not an autonomous/agentic system: every request follows one fixed pipeline (embed question → retrieve → build prompt → call LLM once → return answer). There is no planning loop or tool-choosing agent.

---

## Tech Stack

| Layer | Technology |
|---|---|
| Backend | **Java 21**, **Spring Boot 4.1**, **Spring AI 2.0** |
| Database | PostgreSQL 16 + **pgvector** (vector search) + native full-text search (keyword search) |
| ORM / Migrations | Spring Data JPA (Document/Collection) + raw JDBC (Chunk, for the vector/tsvector columns Hibernate can't map) + **Flyway** |
| Caching | Redis (answer caching) |
| LLM / Embeddings | OpenAI `gpt-4o-mini` (chat) + `text-embedding-3-small` (embeddings), via Spring AI's OpenAI starter |
| PDF parsing | Spring AI's `PagePdfDocumentReader` (Apache PDFBox under the hood) |
| URL parsing | `jsoup` (static HTML fetch), with a headless Chromium (`Playwright`) fallback for client-side-rendered pages |
| Tokenization | `jtokkit` (Java port of OpenAI's `cl100k_base` tokenizer) |
| Frontend | Next.js 16 (App Router) + TypeScript + Tailwind CSS |
| PDF viewer | `react-pdf` |

> **Note:** An earlier version of the backend was built in NestJS/TypeScript; it has since been fully replaced by the Java/Spring Boot backend described here. No trace of the old backend remains in this repo.

---

## Architecture

```
┌─────────────┐      ┌──────────────────────┐      ┌─────────────────────┐
│   Next.js    │◄────►│   Spring Boot API     │◄────►│  Postgres (pgvector) │
│  Frontend    │ HTTP │   (port 8080)         │      │  + full-text search  │
│  (port 3000) │      │                       │      └─────────────────────┘
└─────────────┘      │                       │      ┌─────────────────────┐
                      │                       │◄────►│       Redis         │
                      │                       │      │  (answer cache)      │
                      │                       │      └─────────────────────┘
                      │                       │      ┌─────────────────────┐
                      │                       │◄────►│    OpenAI API        │
                      └──────────────────────┘      │ (chat + embeddings)  │
                                                      └─────────────────────┘
```

**Ingestion pipeline** (on upload): save file to disk → extract text per page (PDFBox) → chunk per page (token-aware recursive splitter, ~650 tokens/chunk, ~100 token overlap) → batch-embed chunks → store chunks + embeddings + generated full-text search vectors in Postgres → mark document `ready`. A URL follows the same pipeline with one substitution: instead of PDFBox extracting per-page text from a file, `jsoup` fetches the page and extracts its readable body text as a single "page" — everything downstream (chunking, embedding, hybrid retrieval, chat) is identical either way.

**Query pipeline** (on ask/chat): embed the question → hybrid retrieval (vector cosine search + Postgres full-text search, fused via Reciprocal Rank Fusion) → LLM listwise reranking of the fused candidate pool → similarity guardrail (skip the LLM entirely if nothing retrieved is actually relevant) → build a grounded prompt from the top-K chunks → call the LLM with structured output (answer + suggested follow-ups) → narrow citations down to only the pages the answer actually references → cache the result in Redis.

---

## Features Implemented

### Core RAG pipeline
- **PDF upload & async ingestion** — upload returns immediately (`202 Accepted`, status `processing`); parsing/chunking/embedding happens in the background on a dedicated thread pool. Client polls `GET /documents/:id/status` for progress.
- **Per-page text extraction** with page numbers preserved as first-class metadata (used for citations).
- **Token-aware chunking** — a Java port of LangChain's `RecursiveCharacterTextSplitter` algorithm: prefers paragraph → line → sentence → word boundaries before any arbitrary character cut, targets ~650 tokens/chunk with ~100 token overlap, and never lets a chunk cross a page boundary.
- **Hybrid retrieval** — combines pgvector cosine similarity (semantic matches) with Postgres full-text search (exact keyword matches), fused via **Reciprocal Rank Fusion**. This fixes a real, empirically-found weakness: pure vector search under-ranks short factual/named-entity questions (e.g. "who is X") when the answer sits in a chunk whose embedding is diluted by unrelated surrounding text — a keyword search finds it instantly regardless.
- **LLM listwise reranking** — RRF fusion only reasons about *rank position* in two lexically different signals; it has no notion of what the question is actually asking. After fusion, the full candidate pool (up to ~30 chunks) is sent to `gpt-4o-mini` in a single call, which scores every candidate's relevance to the question 0–10 via structured output (RankGPT-style). The pool is then re-sorted by that score and cut down to the top-K used in the answer prompt, instead of trusting RRF's rank-fusion score as final. Falls back to plain RRF order if the rerank call fails or the pool already fits within top-K (toggle: `app.retrieval.rerank.enabled`).
- **No-answer guardrail** — if nothing retrieved clears a cosine-similarity threshold, the LLM is never called; the system returns "I couldn't find this in the document" directly. Threshold was empirically tuned (0.2) against both genuinely off-topic questions (~0.03–0.15) and diluted-but-correct matches (~0.23).
- **Grounded answers with citations** — the LLM is instructed to answer strictly from the provided excerpts and cite page numbers. Citations returned to the client are narrowed down to only the pages the answer's own text actually mentions (not every chunk that was merely retrieved as context).
- **Structured output** — answers are returned as a schema-enforced JSON object (`{ answer, followUpQuestions }`) via Spring AI's structured output support (OpenAI function-calling/schema mode under the hood), not parsed out of free-text.
- **Suggested follow-up questions** — every real answer includes up to 3 AI-generated follow-up questions, shown as clickable chips in the UI; clicking one asks it immediately.

### URL ingestion
- **Add a URL instead of a PDF** (`POST /documents/upload-url`, `POST /collections/:id/upload-url`) — e.g. a portfolio site or personal page. `jsoup` fetches the page, strips non-content markup (`script`, `style`, `nav`, `header`, `footer`, `svg`, `iframe`), and extracts the body's readable text as page 1 of the document. From there it's the exact same chunking → embedding → hybrid retrieval → chat pipeline as a PDF; the document's `sourceType` (`pdf` vs `url`) is the only thing that changes downstream (e.g. whether the frontend shows a PDF viewer or a "visit source" link, and whether citations show a page number).
- **Headless-browser fallback for SPAs** — a plain HTTP GET only sees the pre-render HTML, which for a client-side-rendered site (React/Vite/Next without SSR) is often just an empty `<div id="root"></div>`. If the static fetch comes back with near-zero extractable text, a headless Chromium (via Playwright) loads the URL, waits for its JavaScript to render, and reads the actual rendered DOM's visible text instead. This is what makes a typical Vercel/Netlify-hosted portfolio SPA ingestable at all. The static path is tried first and is used whenever it already has enough text, since spinning up a browser is far more expensive than one HTTP request.
- The document's title (`<title>`) is used as its display name once ingestion succeeds, replacing the raw URL shown while it's still processing.
- **SSRF guard** — only `http`/`https` URLs are accepted, and any URL whose host resolves to a loopback, link-local, site-local/private, or wildcard address is rejected before either fetch path runs (blocks e.g. `http://localhost:8080/actuator` or cloud metadata endpoints like `169.254.169.254`), so the guard covers the headless-browser path too, not just the static one. Static fetches are also capped at 10s and 5MB of HTML.

### Multi-turn conversation
- **Session-based chat** (`POST /documents/:id/chat`) — an in-memory, per-session conversation history (last 6 turns, 1-hour idle eviction).
- **Standalone question rewriting** — before retrieval, a follow-up question ("what about that?", "was it better?") is rewritten by the LLM into a self-contained question using the prior conversation turns, so retrieval still finds the right content.
- The stateless single-question endpoint (`POST /documents/:id/ask`) remains available separately for simple one-off queries.

### Multi-document collections
- **Collections** group multiple PDFs for cross-document Q&A (`POST /collections`, `POST /collections/:id/upload`).
- Retrieval spans every ready document in the collection; when an answer draws on more than one document, the prompt instructs the model to synthesize a single coherent answer (not just answer from one source and ignore the rest), and citations carry both filename and page number to disambiguate sources.

### Frontend
- Drag-and-drop-style upload with live status polling ("Processing…" → "Ready").
- Sidebar listing both standalone documents and collections.
- Chat UI with streaming-free but fast round-trips, citation chips, and follow-up-question chips.
- **Inline PDF viewer** (`react-pdf`) side-by-side with the chat — clicking a citation jumps the viewer directly to the cited page.

### Hardening
- **Rate limiting** — sliding-window limiter (5 req/min on upload endpoints, 20 req/min on ask/chat endpoints), keyed by client IP.
- **Redis caching** — identical (scope + question) pairs are cached for 1 hour, including "not found" answers, to avoid repeat embedding/LLM calls.
- **Token/cost usage logging** — every embedding and chat call logs token counts and an estimated USD cost.
- **Consistent error responses** — a global exception handler normalizes all errors (validation, not-found, bad-request, rate-limited, unexpected) into `{ statusCode, message }`.
- **Automated tests** — JUnit test suite covering chunking correctness (page-boundary integrity, sequential indices, token-size limits, overlap behavior, empty-page handling).

---

## Known Limitations

- **Tables are not extracted cleanly.** Naive per-page text extraction flattens multi-column tables (e.g. a form with tick-box selections) into a linear text stream — row/column association and any visual-only signals (like a checkmark) are lost. A proper fix would route table-shaped pages through a dedicated table-extraction pass (e.g. detecting ruled/bordered tables via vector-graphics analysis) and serialize them as Markdown before chunking. Not implemented.
- **No OCR** — scanned/image-only PDF pages produce no extractable text and are silently skipped (logged, not chunked). This was an explicit non-goal from the start.
- **URL ingestion fetches a single page only** — even with the headless-rendering fallback for SPA content, only the one URL given is ingested; it doesn't follow links to other pages on the same site (e.g. a portfolio's separate "Projects" or "About" subpages).
- **Headless rendering needs Chromium installed** (`playwright install chromium`, or Playwright's own first-run auto-download) and adds real per-URL latency (seconds, vs. milliseconds for the static path) - it's only invoked as a fallback when the static fetch comes back near-empty, but if the browser binaries aren't present on a given deployment, SPA-style URLs will fail to ingest with a clear error rather than silently succeeding.
- **In-memory conversation sessions** — chat history is lost on backend restart. Fine for a single-instance dev/demo deployment; a production deployment would move this to Redis.
- **Single database engine** — Postgres only, by design.
- **No authentication** — no user accounts or multi-tenancy; anyone with network access to the API can use it.
- **Local disk storage only** — PDFs are stored on local disk (`/uploads-java`), not object storage. The storage layer is behind an interface (`StorageService`) specifically so swapping to S3 later is a small, isolated change.

---

## Project Structure

```
rag/
├── docker-compose.yml       # Postgres (pgvector) + Redis
├── backend-java/            # Spring Boot backend
│   ├── src/main/java/com/ragchat/
│   │   ├── document/        # Document entity, ingestion pipeline, controller
│   │   ├── chunking/         # Token-aware recursive text splitter
│   │   ├── pdf/              # Per-page PDF text extraction
│   │   ├── web/              # URL fetch + readable-text extraction (jsoup + headless-Chromium fallback), SSRF guard
│   │   ├── embedding/        # OpenAI embedding wrapper
│   │   ├── retrieval/        # Hybrid search (vector + keyword + RRF) + LLM reranking
│   │   ├── chat/             # LLM prompting, structured output, guardrail, citations
│   │   ├── conversation/     # In-memory multi-turn session store
│   │   ├── collection/       # Multi-document collections
│   │   ├── usage/            # Token/cost logging
│   │   ├── config/           # CORS, rate limiting, async executor
│   │   ├── common/           # Shared utilities, exceptions, error handling
│   │   └── health/           # Health check endpoint
│   └── src/main/resources/db/migration/  # Flyway SQL migrations
└── frontend/                # Next.js frontend
    ├── app/page.tsx           # Main chat UI
    ├── components/PdfViewer.tsx
    └── lib/api.ts              # Typed API client
```

---

## API Reference

| Method | Path | Description |
|---|---|---|
| `GET` | `/health` | Postgres + Redis connectivity check |
| `GET` | `/documents` | List all documents |
| `POST` | `/documents/upload` | Upload a PDF (multipart `file` field) |
| `POST` | `/documents/upload-url` | Add a document from a URL `{ url }` |
| `GET` | `/documents/:id/status` | Poll ingestion status |
| `GET` | `/documents/:id/file` | Stream the original PDF bytes (PDF-sourced documents only) |
| `POST` | `/documents/:id/ask` | Stateless single question `{ question }` |
| `POST` | `/documents/:id/chat` | Multi-turn question `{ sessionId, question }` |
| `POST` | `/collections` | Create a collection `{ name }` |
| `GET` | `/collections` | List collections |
| `GET` | `/collections/:id` | Collection detail + member documents |
| `POST` | `/collections/:id/upload` | Upload a PDF into a collection |
| `POST` | `/collections/:id/upload-url` | Add a URL-sourced document into a collection `{ url }` |
| `POST` | `/collections/:id/ask` | Stateless question across the collection |
| `POST` | `/collections/:id/chat` | Multi-turn question across the collection |

All ask/chat responses: `{ answer, citations: [{ documentId, filename, pageNumber, snippet }], followUpQuestions }` (`/chat` adds `standaloneQuestion`).

---

## Running Locally

```bash
# 1. Start Postgres + Redis
docker compose up -d

# 2. Start the backend (from backend-java/)
export OPENAI_API_KEY=sk-...
./mvnw spring-boot:run
# → http://localhost:8080

# 3. Start the frontend (from frontend/)
npm install
npm run dev
# → http://localhost:3000
```

Required environment variables (backend): `OPENAI_API_KEY`. Database/Redis connection defaults are in `backend-java/src/main/resources/application.properties`, pointing at a `ragjava` database on the Postgres container (created manually — not auto-provisioned by `docker-compose.yml`, which only creates the default `postgres`/`rag`-named service).

URL ingestion's SPA fallback needs a Chromium binary that Playwright doesn't ship inside the JAR. `Playwright.create()` downloads its browsers automatically the first time it runs (a one-off, ~200-400MB depending on platform); to pre-fetch it explicitly instead of waiting for that to happen on first request, run once from `backend-java/`: `mvn dependency:build-classpath -Dmdep.outputFile=cp.txt && java -cp "target/classes;$(cat cp.txt)" com.microsoft.playwright.CLI install chromium`. If this step is skipped and the binaries aren't present, static (non-SPA) URL ingestion still works fine — only client-side-rendered pages fail, with a clear error rather than a silent one.
