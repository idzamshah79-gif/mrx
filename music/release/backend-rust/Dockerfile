# Multi-stage build for MRX Music Rust backend on Render
FROM rust:1.100-slim-bookworm AS builder

WORKDIR /app
RUN apt-get update && apt-get install -y --no-install-recommends pkg-config ca-certificates && rm -rf /var/lib/apt/lists/*

# Cache dependencies cleanly before copying full source
COPY Cargo.toml Cargo.lock ./
RUN mkdir -p src && printf 'fn main() {}\n' > src/main.rs && cargo build --release --locked && rm -rf src

COPY migrations ./migrations
COPY src ./src
RUN touch src/main.rs && cargo build --release --locked

FROM debian:bookworm-slim AS runtime
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates curl && rm -rf /var/lib/apt/lists/* \
    && useradd --system --no-create-home --shell /usr/sbin/nologin mrxmusic

WORKDIR /app
COPY --from=builder /app/target/release/mrx-music-backend /app/mrx-music-backend
USER mrxmusic

ENV PORT=8000
EXPOSE 8000

CMD ["/app/mrx-music-backend"]
