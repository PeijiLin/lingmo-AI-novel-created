# AGENTS.md

Monorepo for a novel-creation platform: Spring Boot 3.4.5 / Java 17 backend in `lingmo-server/`; Vue 3 + Vite + TypeScript frontend in `lingmo-web/`. Single Maven module; no CI.

## Commands

Run Maven commands from `lingmo-server/` (the repo root has no `pom.xml`).

- `mvn test` — full suite; currently ~30s and self-contained (JUnit 5 + Mockito, no `@SpringBootTest`, no Postgres/Redis/Kafka). Negative-path tests print WARN/stack traces; trust the Maven summary.
- `mvn -Dtest=CreationPipelineServiceTest test` — one class. Add `#method` for one test.
- `mvn -DskipTests package`; `mvn spring-boot:run` for the app.
- Java 17 + Maven 3.9.x. There is no `mvnw`/`mvnw.cmd` (only `lingmo-server/.mvn/wrapper/maven-wrapper.properties`); use system/IDE Maven.
- `lingmo-server/pom.xml` sets source encoding to UTF-8. Keep it: on Chinese Windows the default GBK breaks compilation of Chinese comments/strings.

Frontend commands run from `lingmo-web/` (npm; on Windows PowerShell use `npm.cmd` because `npm.ps1` is blocked by execution policy):

- `npm ci` — install (Node `^20.19.0 || >=22.12.0`).
- `npm run dev` — Vite dev server on 5173, proxies `/api` to `localhost:8088`.
- `npm run build` — `vue-tsc --build` + `vite build`. `npm run type-check` alone for types.
- `npm run test:unit -- --run` — Vitest (jsdom) one-shot; plain `test:unit` is watch mode.
- `npx eslint .` — check only; `npm run lint` applies `--fix`.
- `lingmo-web/` was imported via `git subtree` from the `novel-creation-front` repo (remote `front`); update with `git subtree pull --prefix=lingmo-web front master`.

## Run / setup

- Defaults in `lingmo-server/src/main/resources/application.yml`: port `8088`, servlet context path `/api`, profile `dev`. `lingmo-server/src/main/resources/application-dev.yml` is gitignored and overrides the defaults; without it the checked-in values are used.
- `spring.ai.openai.*` keys are placeholders (`sk-xxxx`); AI/RAG calls fail until real chat + embedding keys are configured locally.
- Default infrastructure: single PostgreSQL `lingmo` at `192.168.220.138:5432` (business tables + world-state ledgers + knowledge base + pgvector); Redis at `192.168.220.138:6379` (db 15); Kafka at `192.168.220.138:9092`; MinIO at `192.168.220.138:9000`.
- No Flyway/Liquibase. `lingmo-server/sql/` is additive, not a full base schema: it contains character-card, v2 pipeline/world-state, Wiki/RAG and vector-KB DDL, but not `book_info`, `user_info`, or the other base tables. A fresh checkout needs an existing `lingmo` schema/dump.
- Apply `lingmo-server/sql/character_cards.sql`, `lingmo-server/sql/multi_agent.sql`, then `lingmo-server/sql/wiki_rag.sql` to `lingmo`; `sql/knowledge_base.psql` is obsolete (pre-pgvector single-DB design). Pipeline tables depend on `multi_agent.sql`.
- `lingmo-server/sql/multi_agent.sql` is GBK-encoded while the other SQL files are UTF-8; convert it to UTF-8 if psql rejects its Chinese comments.
- Apply `lingmo-server/sql/creation_task_result.sql` after `multi_agent.sql` and before deploying code that persists final chapter selections.
- Apply `lingmo-server/sql/chapter_content_revision.sql` before deploying the version-aware chapter editor.
- After that, apply `lingmo-server/sql/chapter_publication_identity.sql` with `psql -v ON_ERROR_STOP=1` before deploying versioned publishing. Resolve reported duplicate chapter identities before retrying. Existing publication rows have no known source revision until republished.
- Apply `lingmo-server/sql/whole_book_creation.sql` after the chapter publication and final-result migrations. It adds the execution-kind column used by the existing chapter worker. The whole-book outbox relay and Kafka topic are off by default (`novel.book-creation.enabled`).
- Apply `lingmo-server/sql/book_director.sql` after `whole_book_creation.sql`; it adds the A2 director decision ledger (`book_creation_director_decision`, one row per run round) and extends the book-task recovery index to `BOOK_DIRECTOR`. M11 settlement (`ChapterSettlementConsumer`/`ChapterSettlementCore`/`ChapterSettlementRecovery`) consumes `BOOK_CHAPTER_SETTLEMENT` from `novel.book.creation` and reads retry columns (`core_failure`, `rag/wiki_attempts`, `rag/wiki_retry_at`) added by the same script — re-run it when upgrading past the M10 deployment.
- Phase-2 increments after `book_director.sql`, in order: `book_author_requests.sql` (A4 author requests/plan proposals), `book_dialogue_hitl.sql` (HITL dialogue + decision-card options; apply right after author requests), `book_volumes.sql` (L1 plan volumes + `BOOK_VOLUME_PLANNING` task kind), `book_dependencies.sql` (L3 dependency ledger), `book_volume_review.sql` (L5 versioned volume reviews; partial unique index allows one `GENERATING` review per run), `user_model_config.sql` (per-user model configs by tier; missing table makes `GET /user/model-configs` fail with 50000), `book_test_flag.sql` (T5 display governance: adds `book_info.is_test`, backfills QA/probe books; discover/search/ranking exclude `is_test=1`), `book_visit_daily.sql` (T9 daily visit stats for day/week rankings), `password_reset_requests.sql` (T6 password-reset application queue; operator runbook in file header), `user_notification.sql` (T7 in-app notifications), `author_follow.sql` (T11 author follows). Apply each before deploying code that uses it; `WholeBookMigrationIT` (`mvn -Pwhole-book-integration verify`) applies the full chain idempotently on PostgreSQL 16.
- Apply `lingmo-server/sql/rag_warning.sql` after `whole_book_creation.sql` (adds book-level `rag_warning_code/message/at` on `book_creation_book_state` for the Embedding-auth-failure banner; included in the `WholeBookMigrationIT` chain). Deploy before code that reads/writes the warning columns.
- Apply `lingmo-server/sql/chapter_settlement_index.sql` any time after `whole_book_creation.sql` (additive `chapter_settlement(book_id, ordinal)` indexes for the settlement cascade/compensation hot path; idempotent, no data backfill).
- Kafka topics (`novel.creation.task`, `novel.chapter.finalized`) are created by `KafkaConfig`; no manual topic setup.

## Knowledge base / RAG (v2, 2026-11)

- `service.ingest` is the only write path to RAG data: `ChunkingService` (paragraph chunks, ~400 chars, 50-char overlap), `EmbeddingIndexService` (chunk rows + vector projection + metadata contract: `bookId`/`chunkId`/`kind` as JSON numbers — writing strings breaks book-level filtering), `KbSourceService` (source CRUD; same-name file re-upload = replace).
- `novel_rag_chunk` is the authoritative record; `vector_store` (Spring AI-managed, do NOT alter columns — extensions go into `metadata` JSON) is a rebuildable projection. Chapter finalization back-fills CHAPTER chunks keyed by `(bookId, create_book.number)` — idempotent delete-then-insert.
- Wiki layer: `novel_wiki_page/alias/anchor` + `service.wiki` (canonical pages, alias-based entity location, provenance `[wiki:id]`), `service.retrieval.RetrievalRouter` (alias match → SETTING chunks → similarity fallback). Writer/Critic use `RagAdvisorFactory.routedForBook`; the plain `forBook` remains for ablation.
- `wiki.get` tool is on all three L2 gateway tool whitelists. Rules RC-W1/RC-W2 read CHARACTER page attrs (gender/age).
- Perf note: `vector_store.metadata` is `json` (not `jsonb`) by default; filtered kNN does a Seq Scan (~300ms at 10k rows, ~600ms end-to-end). Migration script `lingmo-server/sql/vector_store_metadata_jsonb.sql` (cast to jsonb + GIN index, idempotent, verified locally on `novel_system`) should be applied before scale grows past ~30k chunks — do not hand-alter the Spring AI managed table outside that script.

## Architecture

- Package root: `lingmo-server/src/main/java/com/linpj/novel/create`. Layout is business-module-first: shared infra under `common/` (`config`, `config.properties`, `config.web`, `gateway`, `constant`, `context`, `exception`, `interceptor`, `memory`, `utils`, `controller`, `dto`), business code under `module.<biz>/` (`user`, `book`, `creation`, `kb`, `worldstate`) with per-module `controller/service/mapper/pojo` (`dto`/`vo`/`entity` merged in `pojo`). One PostgreSQL datasource (`spring.datasource.novel-system` → `138/lingmo`) bound by `@MapperScan` listing the five `module.<biz>.mapper` packages in `common.config.NovelDataSourceConfig`; keep new mappers under the owning module's `mapper` package and don't add another `@MapperScan`. `PgVectorStore` uses the same DataSource (`VectorStoreConfig`), so chunk metadata and vectors share a transaction.
- `pipeline.CreationPipelineService` is the v2 core. `CreationMode` selects topology: FAST = Writer; STANDARD = Writer + Critic rewrite loop; REFINED = Planner + Writer + Critic + Polisher; PRECISE = REFINED + parallel dual draft. `maxRewriteRounds` is clamped to 1–3.
- App entrypoint is `NovelCreationPlatformApplication`; root `Main.java` is not the main class but a `/health` controller.
- Entry points: `CreationPipelineController` under `/api/book/create/ai` (`/pipeline` SSE, `/pipeline/async`, `/pipeline/task/{id}`, `/pipeline/run/{runId}`). `NovelAICreationController` keeps the legacy `/polish`, `/activate`, `/create`, `/continue`, `/dialogue` endpoints backed by `NovelAICreationService`; don't break them when editing the pipeline.
- `agent.runtime.AgentRuntime` is the opt-in L2 bounded step loop. Currently only Critic is wired through `CriticL2Gateway`; Writer/Planner stay L1 even if the autonomy matrix says L2.
- `PipelineFeatures` (`novel.pipeline.features.*`) defaults all five mechanisms to false; `AutonomyProperties` (`novel.pipeline.autonomy.enabled`) defaults false. Request `features` overrides only known keys. Keep flag-off behavior equivalent to the legacy path.
- Safety gates (`InputGuard`, `StreamSafetyGate`, `FinalDraftGate`) and budget-degradation rules are hard-coded, not feature flags; don't bypass them.
- World-state consistency lives in `module.worldstate` ledgers + `module.worldstate.rule` deterministic checks. Stage artifacts are persisted in `creation_stage_artifact` for resume/debug. Pipeline protocol types belong in `module.creation.pipeline.model`; REST DTOs/VOs/entities live in each module's `pojo` package (shared paging under `common.dto`).
- JSONB fields use `JsonbTypeHandler`: entities need `@TableName(..., autoResultMap = true)` and the field needs `@TableField(typeHandler = JsonbTypeHandler.class)`.

## Traps

- `server.servlet.context-path=/api` plus controllers that already declare `/api/...` doubles the prefix. Effective pipeline URL is `/api/api/book/create/ai/pipeline`; character-card, cost, review-queue, rule-exemption, and the legacy AI controller do the same. Check the controller mapping plus context path before testing with curl.
- Auth is default-deny: `AuthInterceptor` matches `/**`; only paths in `WebMvcConfig.excludePathPatterns` are public (login/register/refresh, public book reads, docs). `/health` is not exempt. Add an exclusion for any new public endpoint.
- Redisson (`RedissonConfig`) explicitly uses Redis DB 0, and the Jedis chat-memory repository is built without a database (default DB 0); only the Spring Data Redis connection behind `RedisTemplate` uses `spring.data.redis.database` (15). Don't look for chat memory or task locks in DB 15.
- Knife4j was upgraded to knife4j-next 5.9.1 (`com.baizhukui:knife4j-openapi3-jakarta-spring-boot-starter`), which pulls springdoc 2.9.1. That springdoc version needs spring-web >= 6.2.8, so Boot was bumped 3.4.5 -> 3.4.13; with 3.4.5 startup fails with `Invalid mapping pattern: /swagger-ui/**/*index.html`. Doc paths (`/doc.html`, `/v3/api-docs/**`, `/swagger-ui/**`, `/webjars/**`) are public via `WebMvcConfig`.
- okhttp is pinned to 4.12.0 for MinIO 8.6.0; Boot 3.4.5's BOM would select 5.1.0, which is incompatible. Don't remove the override.
- `lingmo-server/README.md` still lists some API paths (`/ai-chat`, `/knowledge-base`, ...) that don't match controller mappings. Trust `pom.xml`, `application.yml`, and controller mappings.
- `AI_CREATION_OPTIMIZATION.md` is a proposal, not an implemented spec (its `ContentQualityService`, `ChapterSummaryService`, `AiCreationVersion`, etc. do not exist). Use code as the source of truth.
- Design docs referenced from comments under `docs/` are gitignored and absent from a fresh clone.

## Verification

- No lint/formatter/static-analysis config for the backend and no CI. `cd lingmo-server && mvn test` is the backend gate. Frontend gate: `cd lingmo-web && npm.cmd run type-check && npm.cmd run test:unit -- --run && npm.cmd run build`.
- Integration gate (phase 2): `mvn -Pwhole-book-integration verify` runs `*IT.java` via failsafe with Testcontainers PostgreSQL 16 (Docker required; CI-only). It is opt-in: default `mvn test` stays self-contained and must not require Docker.