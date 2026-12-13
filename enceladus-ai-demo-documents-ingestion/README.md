# Documents ingestion service

This module loads the bundled PDF guides, creates embeddings, and stores them in PostgreSQL with pgvector. It stays running and polls `documents/inbox` every five minutes for new or changed PDFs.

The configured embedding model is `nomic-embed-text`.

## Run with Docker Compose

From the repository root:

```powershell
docker compose up --build -d documents-ingestion
```

With Compose, place completed `.pdf` files in `documents/inbox`. The directory is mounted read-only at `/data/documents`; symlinks are ignored. Files modified within the last minute are deferred until a later poll. The service stores a SHA-256 manifest in the `documents-ingestion-state` volume and only re-embeds a file when its contents change. Vector metadata records the relative source path and content hash. Revisions replace the old chunks; deleting a source file does not delete its vectors. Copy with a temporary extension and rename to `.pdf` after the copy finishes.

The service also preloads the bundled `capitals.pdf` and `spring-boot-guide.pdf` on each start, using stable chunk IDs. Compose waits for the initial scan to complete before starting the RAG API.

## API examples

```text
GET http://localhost:8080/api/rag?question=What%20is%20Spring%20Boot
GET http://localhost:8080/api/chat?message=Summarize%20Spring%20Boot
```

See the root README for local dependencies, full-stack startup, Maven verification, and JaCoCo reports.
