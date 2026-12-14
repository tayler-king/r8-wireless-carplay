FROM docker:27.5-cli AS docker-cli
FROM debian:trixie-slim
RUN apt-get update \
  && apt-get install -y --no-install-recommends \
    bash binutils ca-certificates clang-19 curl file git jq lld-19 llvm-19 make patch \
    python3 python3-capstone python3-pyelftools unzip xxd zip \
  && rm -rf /var/lib/apt/lists/* \
  && ln -s /usr/bin/clang-19 /usr/local/bin/clang \
  && ln -s /usr/bin/ld.lld-19 /usr/local/bin/ld.lld \
  && ln -s /usr/bin/llvm-readelf-19 /usr/local/bin/llvm-readelf
COPY --from=docker-cli /usr/local/bin/docker /usr/local/bin/docker
